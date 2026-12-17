package cl.chicostv.tvlive

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import android.util.Xml
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

private data class Channel(val name: String, val url: String, val epgId: String = "", val logo: String = "")
private data class Program(val start: Long, val stop: Long, val title: String, val desc: String = "")

class MainActivity : Activity() {
    private val navy = Color.rgb(20, 43, 86)
    private val bg = Color.rgb(21, 29, 36)
    private val blue = Color.rgb(40, 86, 111)
    private val accent = Color.rgb(37, 133, 220)
    private val io = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var player: ExoPlayer
    private lateinit var playerView: PlayerView
    private lateinit var guideRows: FrameLayout
    private lateinit var status: TextView
    private lateinit var channelTitle: TextView
    private lateinit var clock: TextView
    private val guideTimeLabels = mutableListOf<TextView>()
    private lateinit var previewFrame: FrameLayout
    private lateinit var fullOverlay: LinearLayout
    private lateinit var noSignalFull: FrameLayout
    private lateinit var noSignalPreview: FrameLayout
    private lateinit var fullControls: LinearLayout
    private lateinit var fullTitle: TextView
    private lateinit var fullClock: TextView
    private val playerFocusControls = mutableListOf<View>()
    private lateinit var pauseButton: TextView
    private lateinit var liveButton: TextView
    private var controlsVisible = false
    private var controlChoice = 1
    private var pausedAt = 0L
    private var bufferingSince = 0L
    private var bounceX = 0f
    private var bounceY = 0f
    private var bounceDx = 5f
    private var bounceDy = 4f
    private var bounceRunnable: Runnable? = null
    private var signalActive = false
    private lateinit var root: FrameLayout
    private lateinit var pageContent: FrameLayout
    private lateinit var prefs: android.content.SharedPreferences
    private var channels = mutableListOf<Channel>()
    private var programs = mutableMapOf<String, MutableList<Program>>()
    private var selected = 0
    private var playing = -1
    private var fullscreen = false
    private var pairCode = ""
    private var pairUrl = ""
    private var pairActive = false
    private var pairDialog: AlertDialog? = null
    private var pairQrView: ImageView? = null
    private val logoCache = mutableMapOf<String, Bitmap>()
    private var logoResourceMap: Map<String, String>? = null
    private lateinit var zapOverlay: LinearLayout
    private lateinit var zapOverlayText: TextView
    private val hideZapOverlay = Runnable { if (::zapOverlay.isInitialized) zapOverlay.visibility = View.GONE }
    private var backHoldTriggered = false
    private val backHoldAction = Runnable {
        backHoldTriggered = true
        if (fullscreen) leaveFullscreen()
        if (pairActive) { pairDialog?.dismiss(); pairActive = false }
        showSettings()
    }
    private val tick = object : Runnable { override fun run() { clock.text = nowText() + "   |   Canales"; if (fullscreen) updateOverlay(); if (playing >= 0 && player.playbackState == Player.STATE_BUFFERING && bufferingSince > 0 && System.currentTimeMillis() - bufferingSince > 15000) showNoSignal(); handler.postDelayed(this, 1000) } }
    private val hideControls = Runnable { if (fullscreen && player.isPlaying) { fullOverlay.visibility = View.GONE; controlsVisible = false } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        prefs = getSharedPreferences("tv_live", MODE_PRIVATE)
        player = ExoPlayer.Builder(this).build()
        val subtitlesEnabled = prefs.getBoolean("subtitles_enabled", true)
        val savedAudioLanguage = prefs.getString("audio_language", "") ?: ""
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !subtitlesEnabled)
            .setPreferredAudioLanguages(*if (savedAudioLanguage.isBlank()) emptyArray() else arrayOf(savedAudioLanguage))
            .build()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> { bufferingSince = System.currentTimeMillis(); if (playing >= 0) status.text = "Cargando señal..." }
                    Player.STATE_READY -> { bufferingSince = 0L; clearNoSignal(); if (playing >= 0) status.text = "EN VIVO" }
                    Player.STATE_IDLE -> if (player.playerError != null) showNoSignal()
                }
                if (fullscreen && controlsVisible) updateOverlay()
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) { showNoSignal() }
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (fullscreen && controlsVisible) updateOverlay() }
        })
        buildInterface()
        handler.post(tick)
        val saved = prefs.getString("playlist_url", null)
        if (!saved.isNullOrBlank()) loadPlaylist(saved) else beginPairing()
    }

    private fun buildInterface() {
        root = FrameLayout(this).apply { setBackgroundColor(bg); isFocusableInTouchMode = true }
        // Roku's PlayerScene is authored at 1280x720. Keep those exact coordinates
        // and scale the whole guide uniformly for the TiVo's output resolution.
        pageContent = FrameLayout(this).apply { setBackgroundColor(bg) }
        // Las medidas de la interfaz están expresadas en dp. El contenedor ocupa
        // toda la pantalla y se escala desde su esquina superior izquierda para
        // evitar el recorte/desplazamiento causado por mezclar dp con píxeles.
        pageContent.pivotX = 0f
        pageContent.pivotY = 0f
        root.addView(pageContent, FrameLayout.LayoutParams(-1, -1))
        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            applyDisplayProfile(v.width, v.height)
        }
        pageContent.layoutParams = FrameLayout.LayoutParams(1280, 720).apply { gravity = Gravity.TOP or Gravity.LEFT }

        previewFrame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playerView = PlayerView(this).apply {
            player = this@MainActivity.player
            useController = false
            resizeMode = androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
            setShutterBackgroundColor(Color.BLACK)
        }
        previewFrame.addView(playerView, FrameLayout.LayoutParams(400, 225))
        noSignalPreview = createSignalLayer(400, 225, preview = true)
        previewFrame.addView(noSignalPreview, FrameLayout.LayoutParams(400, 225))
        pageContent.addView(previewFrame, FrameLayout.LayoutParams(400, 225).apply { leftMargin = 20; topMargin = 15 })

        channelTitle = label("TV Live", 26, Color.WHITE, true).apply { gravity = Gravity.CENTER }
        pageContent.addView(channelTitle, FrameLayout.LayoutParams(810, 50).apply { leftMargin = 445; topMargin = 25 })
        status = label("Escanea el código QR o mantén BACK para abrir Ajustes de app.", 17, Color.LTGRAY, false).apply { maxLines = 4; gravity = Gravity.CENTER }
        pageContent.addView(status, FrameLayout.LayoutParams(810, 110).apply { leftMargin = 445; topMargin = 85 })

        val header = View(this).apply { setBackgroundColor(Color.rgb(53, 70, 80)) }
        pageContent.addView(header, FrameLayout.LayoutParams(1280, 42).apply { topMargin = 250 })
        clock = label(nowText() + "   |   Canales", 16, Color.WHITE, false)
        pageContent.addView(clock, FrameLayout.LayoutParams(345, 42).apply { leftMargin = 12; topMargin = 250 })
        repeat(4) { index ->
            val timeLabel = label("", 15, Color.WHITE, false)
            pageContent.addView(timeLabel, FrameLayout.LayoutParams(225, 42).apply { leftMargin = 360 + index * 230; topMargin = 250 })
            guideTimeLabels.add(timeLabel)
        }
        guideRows = FrameLayout(this)
        pageContent.addView(guideRows, FrameLayout.LayoutParams(1280, 680))
        val hint = label("OK: reproducir / pantalla completa     CH+/CH−: cambiar canal     Mantén BACK: Ajustes de app", 14, Color.LTGRAY, false).apply { gravity = Gravity.CENTER }
        pageContent.addView(hint, FrameLayout.LayoutParams(1240, 35).apply { leftMargin = 20; topMargin = 681 })

        fullOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setBackgroundColor(0x99081020.toInt()); visibility = View.GONE; isFocusable = true
        }
        root.addView(fullOverlay, FrameLayout.LayoutParams(-1, -1))
        noSignalFull = createSignalLayer(1280, 720, preview = false).apply { visibility = View.GONE }
        root.addView(noSignalFull, FrameLayout.LayoutParams(-1, -1))
        zapOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(22, 12, 28, 12)
            background = rounded(0xDD101820.toInt(), 16)
            elevation = 30f
            visibility = View.GONE
            isClickable = false
        }
        zapOverlayText = label("", 21, Color.WHITE, true).apply { maxLines = 2 }
        zapOverlay.addView(zapOverlayText, LinearLayout.LayoutParams(-2, -2))
        root.addView(zapOverlay, FrameLayout.LayoutParams(-2, 82, Gravity.BOTTOM or Gravity.LEFT).apply {
            leftMargin = 38
            bottomMargin = 42
        })
        setContentView(root)
        root.requestFocus()
    }

    private fun applyDisplayProfile(width: Int, height: Int) {
        if (width <= 0 || height <= 0 || !::pageContent.isInitialized) return
        val designWidth = 1280f
        val designHeight = 720f
        val profile = prefs.getString("display_profile", "1280x720")
        val targetAspect = when (profile) {
            "720x480" -> 720f / 480f
            "1920x1080" -> 1920f / 1080f
            else -> designWidth / designHeight
        }
        if (profile != "1280x720") {
            // Adapta la interfaz a la proporción del perfil seleccionado.
            val profileWidth = designHeight * targetAspect
            val scale = minOf(width / profileWidth, height / designHeight)
            pageContent.scaleX = scale * (profileWidth / designWidth)
            pageContent.scaleY = scale
            pageContent.translationX = (width - profileWidth * scale) / 2f
            pageContent.translationY = (height - designHeight * scale) / 2f
        } else {
            val scale = minOf(width / designWidth, height / designHeight)
            pageContent.scaleX = scale
            pageContent.scaleY = scale
            pageContent.translationX = (width - designWidth * scale) / 2f
            pageContent.translationY = (height - designHeight * scale) / 2f
        }
    }

    private fun label(text: String, size: Int, color: Int, bold: Boolean): TextView = TextView(this).apply {
        this.text = text; textSize = size.toFloat(); setTextColor(color); gravity = Gravity.CENTER_VERTICAL
        if (bold) setTypeface(typeface, Typeface.BOLD)
        setPadding(6, 2, 6, 2)
    }
    private fun solid(color: Int) = GradientDrawable().apply { setColor(color) }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = radius.toFloat() }

    // Reproduce exactamente la composición de PlayerScene.xml de Roku Beta 12.
    private fun createSignalLayer(width: Int, height: Int, preview: Boolean): FrameLayout {
        val layer = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        val moving = FrameLayout(this)
        val logoW = if (preview) 58 else 182
        val logoH = if (preview) 35 else 110
        val groupW = if (preview) 140 else 240
        val groupH = if (preview) 60 else 152
        val logoLeft = if (preview) 41 else 29
        val logo = ImageView(this).apply {
            setImageResource(resources.getIdentifier("tv_live_bounce_logo", "drawable", packageName))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        moving.addView(logo, FrameLayout.LayoutParams(logoW, logoH).apply { leftMargin = logoLeft })
        val text = label("SIN SEÑAL", if (preview) 11 else 18, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
        }
        moving.addView(text, FrameLayout.LayoutParams(groupW, if (preview) 25 else 42).apply {
            topMargin = logoH
        })
        layer.addView(moving, FrameLayout.LayoutParams(groupW, groupH))
        layer.tag = moving
        return layer
    }

    private fun startBounce() {
        stopBounce()
        // Roku inicia el grupo en [10,10] y usa velocidades distintas en preview/fullscreen.
        bounceX = 10f
        bounceY = 10f
        bounceDx = if (fullscreen) 5f else 2f
        bounceDy = if (fullscreen) 4f else 1.5f
        val runner = object : Runnable {
            override fun run() {
                if (!signalActive) return
                val layer = if (fullscreen) noSignalFull else noSignalPreview
                val moving = layer.tag as? View ?: return
                // Límites idénticos a bounceStep() de Roku PlayerScene.brs.
                val maxX = if (fullscreen) 1040f else 260f
                val maxY = if (fullscreen) 610f else 190f
                bounceX += bounceDx
                bounceY += bounceDy
                if (bounceX >= maxX) { bounceX = maxX; bounceDx = -kotlin.math.abs(bounceDx) }
                else if (bounceX <= 0f) { bounceX = 0f; bounceDx = kotlin.math.abs(bounceDx) }
                if (bounceY >= maxY) { bounceY = maxY; bounceDy = -kotlin.math.abs(bounceDy) }
                else if (bounceY <= 0f) { bounceY = 0f; bounceDy = kotlin.math.abs(bounceDy) }
                moving.translationX = bounceX
                moving.translationY = bounceY
                handler.postDelayed(this, 50)
            }
        }
        bounceRunnable = runner
        handler.post(runner)
    }

    private fun stopBounce() {
        bounceRunnable?.let { handler.removeCallbacks(it) }
        bounceRunnable = null
    }

    private fun showNoSignal() {
        if (playing < 0) return
        signalActive = true
        status.text = "SIN SEÑAL"
        if (fullscreen) {
            noSignalFull.visibility = View.VISIBLE
            noSignalPreview.visibility = View.GONE
        } else {
            noSignalPreview.visibility = View.VISIBLE
            noSignalFull.visibility = View.GONE
        }
        startBounce()
    }

    private fun clearNoSignal() {
        signalActive = false
        stopBounce()
        if (::noSignalFull.isInitialized) noSignalFull.visibility = View.GONE
        if (::noSignalPreview.isInitialized) noSignalPreview.visibility = View.GONE
    }

    private fun nowText(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    private fun loadPlaylist(url: String) {
        status.text = "Cargando lista..."
        io.execute {
            try {
                val text = URL(url).openConnection().apply { connectTimeout = 15000; readTimeout = 20000 }.getInputStream().bufferedReader().use { it.readText() }
                if (!text.contains("#EXTM3U")) throw Exception("La respuesta no es una lista M3U")
                val parsed = mutableListOf<Channel>()
                if (text.contains("#EXT-X-")) {
                    parsed.add(Channel("Canal en vivo", url))
                }
                var name = ""; var id = ""; var logo = ""
                if (parsed.isEmpty()) text.lineSequence().forEach { raw ->
                    val line = raw.trim()
                    if (line.startsWith("#EXTINF:")) {
                        name = line.substringAfterLast(',').trim().ifBlank { "Canal" }
                        id = Regex("tvg-id=\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1) ?: ""
                        logo = Regex("tvg-logo=\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1) ?: ""
                    } else if (line.startsWith("http://") || line.startsWith("https://")) {
                        val key = normalize(name)
                        if (name.isNotBlank() && key !in setOf("tnt sports", "tnt sports premium sd")) parsed.add(Channel(name, line, id, logo))
                        name = ""; id = ""; logo = ""
                    }
                }
                handler.post {
                    channels = parsed; selected = 0; playing = -1
                    if (channels.isEmpty()) status.text = "No se encontraron canales compatibles." else status.text = "Selecciona un canal con OK."
                    drawGuide()
                    prefs.edit().putString("playlist_url", url).apply()
                    prefs.getString("epg_url", null)?.let { loadEpg(it) }
                }
            } catch (e: Exception) { handler.post { status.text = "Error al cargar la lista: ${e.message}" } }
        }
    }

    private fun normalize(s: String): String = java.text.Normalizer.normalize(s.trim().lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD).replace("\\p{Mn}+".toRegex(), "").replace(Regex("\\s+"), " ")

    // NTV usa el logo de la M3U; los otros cinco usan las imágenes indicadas por el usuario.
    // Solo se fuerzan estos seis canales; los demás conservan sus logos actuales.
    private val preferredChannelLogos = mapOf(
        "ntv" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/1/18/Logotipo_de_NTV.svg/1280px-Logotipo_de_NTV.svg.png?utm_source=es.wikipedia.org&utm_campaign=index&utm_content=thumbnail",
        "nick jr" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/c/c5/Nick_Jr._logo_2023_%28outline%29.svg/1280px-Nick_Jr._logo_2023_%28outline%29.svg.png?utm_source=es.wikipedia.org&utm_campaign=index&utm_content=thumbnail",
        "nickelodeon teen" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/5/55/TeenNick_logo_2023.svg/1920px-TeenNick_logo_2023.svg.png?utm_source=commons.wikimedia.org&utm_campaign=index&utm_content=thumbnail",
        "bob esponja 24/7" to "https://static.wikia.nocookie.net/doblaje/images/3/39/Bob_Esponja_logo.png/revision/latest?cb=20210627192448&path-prefix=es",
        "icarly 24/7" to "https://static.wikia.nocookie.net/samcat/images/6/63/Icarly-logo-2.png/revision/latest?cb=20130210003102&path-prefix=es",
        "mr. bean 24/7" to "https://static.wikia.nocookie.net/logopedia/images/7/78/Mr._Bean_%28animated_series%2C_stacked%29.svg/revision/latest/scale-to-width-down/250?cb=20260201140906",
        "mr. bean an 24/7" to "https://raw.githubusercontent.com/Benjaruiz026/TV-Live-Android1/beta2-androidtv-fixes/app/src/main/res/drawable-nodpi/mr_bean_an.webp",
        "hbo xtreme" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/f/fc/HBO_Xtreme.svg/3840px-HBO_Xtreme.svg.png?utm_source=es.wikipedia.org&utm_campaign=index&utm_content=thumbnail",
        "hbo xtreme sd" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/f/fc/HBO_Xtreme.svg/3840px-HBO_Xtreme.svg.png?utm_source=es.wikipedia.org&utm_campaign=index&utm_content=thumbnail",
        "warner channel" to "https://static.wikia.nocookie.net/logopedia/images/7/7e/Warner_%282018%29.png/revision/latest?cb=20190208204234&path-prefix=es",
        "nickelodeon hd" to "https://thumb.wikimedia.org/wikipedia/commons/thumb/7/71/Nickelodeon_2023_logo.svg/1280px-Nickelodeon_2023_logo.svg.png?utm_source=es.wikipedia.org&utm_campaign=index&utm_content=thumbnail"
    )

    private fun channelLogoUrl(channel: Channel): String =
        preferredChannelLogos[normalize(channel.name)] ?: channel.logo

    private fun logoResource(channel: Channel): Int {
        // logos.json se procesa una sola vez; drawGuide() puede ejecutarse muchas veces.
        val map = logoResourceMap ?: run {
            val parsed = assets.open("logos.json").bufferedReader().use { JSONObject(it.readText()) }
            parsed.keys().asSequence().associate { key -> normalize(key) to parsed.getString(key) }
                .also { logoResourceMap = it }
        }
        val key = normalize(channel.name)
        val candidates = linkedSetOf(key)
        if (key.endsWith(" cl")) candidates.add(key.removeSuffix(" cl").trim())
        candidates.add(key.replace(" hd", "").trim())
        candidates.add(key.replace(" televisión", " television"))
        for (candidate in candidates) {
            val resourceName = map[candidate] ?: continue
            val resourceId = resources.getIdentifier(resourceName, "drawable", packageName)
            if (resourceId != 0) return resourceId
        }
        return resources.getIdentifier("channel_default", "drawable", packageName)
    }

    private fun showZapOverlay() {
        if (!::zapOverlay.isInitialized) return
        val channelIndex = if (fullscreen) playing else selected
        if (channelIndex !in channels.indices) return
        val channel = channels[channelIndex]
        zapOverlayText.text = "${channelIndex + 1}  ·  ${channel.name}\nCAMBIANDO CANAL"
        zapOverlay.visibility = View.VISIBLE
        zapOverlay.bringToFront()
        if (fullscreen && controlsVisible) fullOverlay.bringToFront()
        handler.removeCallbacks(hideZapOverlay)
        handler.postDelayed(hideZapOverlay, 1800)
    }

    private fun loadChannelLogo(view: ImageView, logoUrl: String) {
        if (!logoUrl.startsWith("https://") && !logoUrl.startsWith("http://")) return
        synchronized(logoCache) { logoCache[logoUrl] }?.let { view.setImageBitmap(it); return }
        io.execute {
            try {
                val connection = URL(logoUrl).openConnection() as HttpURLConnection
                connection.connectTimeout = 10000; connection.readTimeout = 10000; connection.instanceFollowRedirects = true
                val bitmap = connection.inputStream.use { BitmapFactory.decodeStream(it) }
                connection.disconnect()
                if (bitmap != null) {
                    synchronized(logoCache) { logoCache[logoUrl] = bitmap }
                    handler.post { if (view.tag == logoUrl) view.setImageBitmap(bitmap) }
                }
            } catch (_: Exception) { /* Bundled logo remains as fallback. */ }
        }
    }

    private fun drawGuide() {
        guideRows.removeAllViews()
        val now = System.currentTimeMillis() / 1000L
        val beginTime = now - (now % 1800L)
        val endTime = beginTime + 7200L
        clock.text = nowText() + "   |   Canales"
        guideTimeLabels.forEachIndexed { index, view ->
            view.text = if (index < 4) SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date((beginTime + index * 1800L) * 1000L)) else ""
        }
        val first = (selected / 8) * 8
        for (i in first until minOf(first + 8, channels.size)) {
            val c = channels[i]
            val y = 292 + (i - first) * 48
            val rowBg = View(this).apply { setBackgroundColor(if (i == selected) Color.rgb(40, 86, 111) else Color.rgb(32, 40, 46)) }
            guideRows.addView(rowBg, FrameLayout.LayoutParams(1280, 47).apply { topMargin = y })
            guideRows.addView(label("${i + 1}", 15, Color.WHITE, false), FrameLayout.LayoutParams(48, 46).apply { leftMargin = 12; topMargin = y })
            val logo = ImageView(this).apply {
                setImageResource(logoResource(c)); scaleType = ImageView.ScaleType.FIT_CENTER; tag = channelLogoUrl(c)
            }
            guideRows.addView(logo, FrameLayout.LayoutParams(54, 38).apply { leftMargin = 62; topMargin = y + 4 })
            loadChannelLogo(logo, channelLogoUrl(c))
            val prefix = if (i == playing) "> " else ""
            guideRows.addView(label(prefix + c.name, 15, Color.WHITE, i == selected), FrameLayout.LayoutParams(230, 46).apply { leftMargin = 124; topMargin = y })

            var found = false
            programs[c.epgId]?.forEach { program ->
                if (program.start < endTime && program.stop > beginTime && program.stop > program.start) {
                    val a = maxOf(program.start, beginTime)
                    val b = minOf(program.stop, endTime)
                    val x = 360 + (((a - beginTime) * 920L) / 7200L).toInt()
                    val w = (((b - a) * 920L) / 7200L).toInt()
                    if (w > 4) {
                        val cell = View(this).apply { setBackgroundColor(if (i == selected) Color.rgb(54, 92, 112) else Color.rgb(48, 58, 66)) }
                        guideRows.addView(cell, FrameLayout.LayoutParams(w - 2, 45).apply { leftMargin = x; topMargin = y + 1 })
                        guideRows.addView(label(program.title, 14, Color.WHITE, false), FrameLayout.LayoutParams((w - 4).coerceAtLeast(1), 45).apply { leftMargin = x + 4; topMargin = y })
                        found = true
                    }
                }
            }
            if (!found) guideRows.addView(label("Sin datos", 14, Color.LTGRAY, false), FrameLayout.LayoutParams(900, 46).apply { leftMargin = 365; topMargin = y })
        }
        val markerX = 360 + (((now - beginTime) * 920L) / 7200L).toInt()
        val marker = View(this).apply { setBackgroundColor(Color.rgb(104, 184, 234)) }
        guideRows.addView(marker, FrameLayout.LayoutParams(2, 396).apply { leftMargin = markerX; topMargin = 280 })
        if (playing in channels.indices) {
            val current = currentProgram(channels[playing])
            if (current != null && player.isPlaying) status.text = "${current.title}\n${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(current.start * 1000))} - ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(current.stop * 1000))}\n${current.desc}"
        }
    }

    private fun playSelected() {
        if (channels.isEmpty()) return
        val c = channels[selected]
        val item = MediaItem.fromUri(c.url)
        clearNoSignal(); bufferingSince = System.currentTimeMillis()
        player.setMediaItem(item); player.prepare(); player.playWhenReady = true
        playing = selected; channelTitle.text = c.name; status.text = currentProgram(c)?.title ?: "Sin datos"
        drawGuide()
    }

    private fun enterFullscreen() {
        if (fullscreen || playing < 0) return
        fullscreen = true
        previewFrame.removeView(playerView)
        root.addView(playerView, 0, FrameLayout.LayoutParams(-1, -1))
        fullOverlay.elevation = 40f
        fullOverlay.bringToFront()
        pageContent.visibility = View.GONE
        noSignalFull.visibility = if (signalActive) View.VISIBLE else View.GONE
        noSignalPreview.visibility = View.GONE
        fullOverlay.removeAllViews()
        playerFocusControls.clear()
        fullOverlay.orientation = LinearLayout.VERTICAL
        fullOverlay.setPadding(20, 18, 20, 18)
        fullOverlay.setBackgroundColor(Color.TRANSPARENT)

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.rgb(12, 83, 145))
        }
        val back = playerControl("‹ Volver").apply {
            textSize = 19f
            background = rounded(Color.rgb(105, 166, 218), 14)
            setOnClickListener { leaveFullscreen() }
        }
        header.addView(back, LinearLayout.LayoutParams(182, 70).apply { setMargins(0, 0, 28, 0) })
        val audioButton = playerControl("文  A").apply {
            textSize = 22f
            setTextColor(Color.BLACK)
            background = rounded(Color.TRANSPARENT, 8)
            setOnClickListener { showAudioSettings() }
        }
        header.addView(audioButton, LinearLayout.LayoutParams(92, 70))
        fullTitle = label("", 24, Color.WHITE, false).apply { gravity = Gravity.CENTER }
        header.addView(fullTitle, LinearLayout.LayoutParams(0, 70, 1f))
        fullClock = label(nowText(), 22, Color.WHITE, false).apply { gravity = Gravity.CENTER }
        header.addView(fullClock, LinearLayout.LayoutParams(110, 70))
        fullOverlay.addView(header, LinearLayout.LayoutParams(-1, 82))

        fullOverlay.addView(Space(this), LinearLayout.LayoutParams(1, 0, 1f))
        fullControls = LinearLayout(this).apply { gravity = Gravity.CENTER; orientation = LinearLayout.VERTICAL }
        pauseButton = TextView(this).apply {
            text = if (player.isPlaying) "Ⅱ" else "▶"
            textSize = 28f
            setTextColor(Color.rgb(35, 42, 48))
            gravity = Gravity.CENTER
            isFocusable = true
            isFocusableInTouchMode = true
            background = rounded(Color.WHITE, 16)
            elevation = 8f
            setOnClickListener { togglePlayback(); showControls() }
        }
        fullControls.addView(pauseButton, LinearLayout.LayoutParams(180, 82))
        liveButton = playerControl("↻  VOLVER AL EN VIVO").apply {
            textSize = 18f
            visibility = if (pausedAt > 0L) View.VISIBLE else View.GONE
            background = rounded(Color.rgb(20, 83, 145), 14)
            setOnClickListener { pausedAt = 0L; player.seekToDefaultPosition(); player.play(); showControls() }
        }
        fullControls.addView(liveButton, LinearLayout.LayoutParams(250, 64).apply { topMargin = 14 })
        fullOverlay.addView(fullControls, LinearLayout.LayoutParams(-1, 170))
        playerFocusControls.addAll(listOf(back, pauseButton, audioButton, liveButton))
        playerFocusControls.forEachIndexed { index, control -> control.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) controlChoice = index } }
        controlChoice = 1
        val delay = label("", 15, Color.WHITE, false).apply { gravity = Gravity.CENTER }
        fullOverlay.addView(delay, LinearLayout.LayoutParams(-1, 42))
        fullOverlay.tag = delay
        showControls()
        pauseButton.requestFocus()
    }

    private fun playerControl(caption: String): TextView = TextView(this).apply {
        text = caption
        textSize = 18f
        setTextColor(Color.WHITE)
        gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        isFocusable = true
        isFocusableInTouchMode = true
        minWidth = 190
        minHeight = 66
        setPadding(30, 18, 30, 18)
        background = rounded(Color.rgb(25, 42, 62), 18)
        elevation = 6f
        setOnFocusChangeListener { view, focused ->
            view.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (focused) intArrayOf(Color.rgb(49, 153, 238), Color.rgb(24, 103, 190))
                else intArrayOf(Color.rgb(49, 67, 88), Color.rgb(25, 42, 62))
            ).apply { cornerRadius = 18f; setStroke(if (focused) 3 else 1, if (focused) Color.WHITE else Color.rgb(80, 105, 130)) }
            view.scaleX = if (focused) 1.08f else 1f
            view.scaleY = if (focused) 1.08f else 1f
            view.alpha = if (focused) 1f else .88f
        }
    }

    private fun focusControl() {
        playerFocusControls.getOrNull(controlChoice)?.takeIf { it.visibility == View.VISIBLE }?.requestFocus()
    }

    private fun showAudioSettings() {
        val audioTracks = linkedMapOf<String, String>()
        player.currentTracks.groups
            .filter { it.type == C.TRACK_TYPE_AUDIO }
            .forEach { group ->
                for (index in 0 until group.length) {
                    if (!group.isTrackSupported(index)) continue
                    val format = group.getTrackFormat(index)
                    val language = format.language?.takeIf { it.isNotBlank() } ?: continue
                    val languageName = Locale.forLanguageTag(language).getDisplayLanguage(Locale("es")).ifBlank { language }
                    val label = format.label?.takeIf { it.isNotBlank() } ?: languageName
                    audioTracks.putIfAbsent(language, "$label ($languageName)")
                }
            }
        if (audioTracks.isEmpty()) {
            Toast.makeText(this, "Este canal no informa idiomas de audio disponibles.", Toast.LENGTH_LONG).show()
            return
        }
        val languages = listOf("") + audioTracks.keys.toList()
        val labels = listOf("Automático / predeterminado") + audioTracks.values.toList()
        val savedLanguage = prefs.getString("audio_language", "") ?: ""
        val selectedIndex = languages.indexOf(savedLanguage).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Idioma de audio")
            .setSingleChoiceItems(labels.toTypedArray(), selectedIndex) { dialog, which ->
                val language = languages[which]
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setPreferredAudioLanguages(*if (language.isBlank()) emptyArray() else arrayOf(language))
                    .build()
                prefs.edit().putString("audio_language", language).apply()
                Toast.makeText(this, "Audio: " + labels[which], Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                showControls()
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun togglePlayback() {
        if (player.isPlaying) {
            pausedAt = System.currentTimeMillis()
            player.pause()
        } else {
            player.play()
            pausedAt = 0L
        }
        if (::pauseButton.isInitialized) pauseButton.text = if (player.isPlaying) "Ⅱ  PAUSAR" else "▶  REPRODUCIR"
        updateOverlay()
        showControls()
    }

    private fun showControls() {
        if (!fullscreen) return
        controlsVisible = true
        fullOverlay.visibility = View.VISIBLE
        // La capa de "SIN SEÑAL" debe quedar sobre el video, pero debajo
        // de los controles para que nunca tape los botones del reproductor.
        if (signalActive) noSignalFull.bringToFront()
        fullOverlay.bringToFront()
        updateOverlay()
        handler.removeCallbacks(hideControls)
        if (player.isPlaying) handler.postDelayed(hideControls, 10000)
    }

    private fun updateOverlay() {
        if (!fullscreen || !::fullOverlay.isInitialized) return
        if (::fullTitle.isInitialized) fullTitle.text = "${channels.getOrNull(playing)?.name ?: "TV Live"} | ${if (signalActive) "SIN SEÑAL" else if (player.isPlaying) "EN VIVO" else "PAUSADO"}"
        if (::fullClock.isInitialized) fullClock.text = nowText()
        if (::pauseButton.isInitialized) pauseButton.text = if (player.isPlaying) "Ⅱ" else "▶"
        if (::liveButton.isInitialized) liveButton.visibility = if (pausedAt > 0L) View.VISIBLE else View.GONE
        val delay = fullOverlay.tag as? TextView
        if (delay != null) delay.text = if (pausedAt > 0) "Desde la primera pausa: ${((System.currentTimeMillis()-pausedAt)/60000)}:${(((System.currentTimeMillis()-pausedAt)/1000)%60).toString().padStart(2,'0')}" else ""
    }

    private fun leaveFullscreen() {
        handler.removeCallbacks(hideControls)
        fullscreen = false; controlsVisible = false
        fullOverlay.visibility = View.GONE
        root.removeView(playerView)
        previewFrame.addView(playerView, FrameLayout.LayoutParams(400, 225))
        pageContent.visibility = View.VISIBLE
        noSignalFull.visibility = View.GONE
        noSignalPreview.visibility = if (signalActive) View.VISIBLE else View.GONE
        if (signalActive) startBounce() else stopBounce()
        root.requestFocus()
    }

    private fun epgUrlDialog() {
        val input = EditText(this).apply { hint = "https://.../guide.xml"; setSingleLine(true); setText(prefs.getString("epg_url", "")) }
        AlertDialog.Builder(this).setTitle("URL de guía EPG / XMLTV").setView(input).setPositiveButton("Guardar") { _, _ ->
            val url = input.text.toString().trim()
            if (url.startsWith("http://") || url.startsWith("https://")) { prefs.edit().putString("epg_url", url).apply(); loadEpg(url) }
            else if (url.isBlank()) { prefs.edit().remove("epg_url").apply(); programs.clear(); drawGuide() }
            else Toast.makeText(this, "URL no válida", Toast.LENGTH_LONG).show()
        }.setNegativeButton("Cancelar", null).show()
    }

    private fun loadEpg(url: String) {
        io.execute {
            try {
                val stream = URL(url).openConnection().apply { connectTimeout = 15000; readTimeout = 20000 }.getInputStream()
                val parser = Xml.newPullParser(); parser.setInput(stream, "UTF-8")
                val parsed = mutableMapOf<String, MutableList<Program>>()
                var event = parser.eventType
                var channelId = ""; var start = 0L; var stop = 0L; var title = ""; var desc = ""
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG) when (parser.name) {
                        "programme" -> { channelId = parser.getAttributeValue(null, "channel") ?: ""; start = xmlTime(parser.getAttributeValue(null, "start") ?: ""); stop = xmlTime(parser.getAttributeValue(null, "stop") ?: ""); title = ""; desc = "" }
                        "title" -> title = parser.nextText()
                        "desc" -> desc = parser.nextText()
                    }
                    if (event == XmlPullParser.END_TAG && parser.name == "programme" && channelId.isNotBlank() && title.isNotBlank()) parsed.getOrPut(channelId) { mutableListOf() }.add(Program(start, stop, title, desc))
                    event = parser.next()
                }
                stream.close()
                handler.post { programs = parsed; drawGuide() }
            } catch (e: Exception) { handler.post { status.text = "No se pudo cargar la guía EPG: ${e.message}" } }
        }
    }

    private fun xmlTime(value: String): Long = try {
        val base = value.take(14)
        val sdf = SimpleDateFormat("yyyyMMddHHmmss", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        val millis = sdf.parse(base)?.time ?: 0L
        val offset = Regex("([+-])(\\d{2})(\\d{2})$").find(value)?.let { m -> (m.groupValues[2].toInt() * 3600 + m.groupValues[3].toInt() * 60) * if (m.groupValues[1] == "+") 1 else -1 } ?: 0
        millis / 1000 - offset
    } catch (_: Exception) { 0L }

    private fun currentProgram(c: Channel): Program? = programs[c.epgId]?.firstOrNull { it.start <= System.currentTimeMillis()/1000 && it.stop > System.currentTimeMillis()/1000 }
    private fun nextProgram(c: Channel): Program? = programs[c.epgId]?.filter { it.start > System.currentTimeMillis()/1000 }?.minByOrNull { it.start }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event?.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                backHoldTriggered = false
                handler.removeCallbacks(backHoldAction)
                handler.postDelayed(backHoldAction, 850)
            }
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_CHANNEL_UP || keyCode == KeyEvent.KEYCODE_PAGE_UP) {
            zap(1)
            return true
        }
        if (keyCode == KeyEvent.KEYCODE_CHANNEL_DOWN || keyCode == KeyEvent.KEYCODE_PAGE_DOWN) {
            zap(-1)
            return true
        }
        if (fullscreen) {
            when (keyCode) {
                KeyEvent.KEYCODE_BACK -> { if (controlsVisible) { handler.removeCallbacks(hideControls); leaveFullscreen() } else leaveFullscreen(); return true }
                KeyEvent.KEYCODE_DPAD_UP -> { zap(1); return true }
                KeyEvent.KEYCODE_DPAD_DOWN -> { zap(-1); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { togglePlayback(); showControls(); return true }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (!controlsVisible) showControls() else when (controlChoice) {
                        0 -> leaveFullscreen()
                        2 -> showAudioSettings()
                        3 -> if (pausedAt > 0) { pausedAt = 0; player.seekToDefaultPosition(); player.play(); showControls() }
                        else -> togglePlayback()
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> { if (!controlsVisible) showControls() else { controlChoice = (controlChoice - 1).coerceAtLeast(0); focusControl(); showControls() }; return true }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { if (!controlsVisible) showControls() else { controlChoice = (controlChoice + 1).coerceAtMost(if (pausedAt > 0) 3 else 2); focusControl(); showControls() }; return true }
            }
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> { if (channels.isNotEmpty()) { selected = (selected - 1).coerceAtLeast(0); drawGuide() }; return true }
            KeyEvent.KEYCODE_DPAD_DOWN -> { if (channels.isNotEmpty()) { selected = (selected + 1).coerceAtMost(channels.lastIndex); drawGuide() }; return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> { if (playing == selected && playing >= 0) enterFullscreen() else playSelected(); return true }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_SETTINGS -> { showSettings(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            handler.removeCallbacks(backHoldAction)
            if (!backHoldTriggered) {
                if (pairActive) {
                    pairDialog?.dismiss()
                    pairActive = false
                } else if (fullscreen) {
                    leaveFullscreen()
                } else {
                    super.onBackPressed()
                }
            }
            backHoldTriggered = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun zap(direction: Int) {
        if (channels.isEmpty()) return
        selected = ((playing.coerceAtLeast(0) + direction) + channels.size) % channels.size
        if (fullscreen) {
            playSelected()
            channelTitle.text = channels[selected].name
            updateOverlay()
        } else {
            drawGuide()
        }
        showZapOverlay()
    }

    private fun showSettings() {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 18, 28, 8)
        }
        val subtitles = CheckBox(this).apply {
            text = "Activar subtítulos"
            textSize = 18f
            setTextColor(Color.WHITE)
            isChecked = prefs.getBoolean("subtitles_enabled", true)
        }
        panel.addView(subtitles)

        panel.addView(label("Formato de interfaz", 16, Color.LTGRAY, true))
        val modes = arrayOf("1280×720 (Predeterminado)", "720×480 (CRT)", "1920×1080 (Full HD)")
        val modeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, modes)
            setSelection(when (prefs.getString("display_profile", "1280x720")) {
                "720x480" -> 1
                "1920x1080" -> 2
                else -> 0
            })
        }
        panel.addView(modeSpinner, LinearLayout.LayoutParams(-1, 56))
        panel.addView(label("El formato adapta la interfaz; la salida HDMI se configura en Android TV.", 13, Color.LTGRAY, false))

        val changeList = Button(this).apply { text = "Cambiar lista M3U" }
        val pair = Button(this).apply { text = "Vincular lista mediante QR" }
        val epg = Button(this).apply { text = "Configurar guía EPG" }
        panel.addView(changeList)
        panel.addView(pair)
        panel.addView(epg)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Ajustes de app")
            .setView(panel)
            .setPositiveButton("Guardar", null)
            .setNegativeButton("Cerrar", null)
            .create()
        changeList.setOnClickListener { dialog.dismiss(); manualUrlDialog() }
        pair.setOnClickListener { dialog.dismiss(); beginPairing() }
        epg.setOnClickListener { dialog.dismiss(); epgUrlDialog() }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val enabled = subtitles.isChecked
                prefs.edit()
                    .putBoolean("subtitles_enabled", enabled)
                    .putString("display_profile", when (modeSpinner.selectedItemPosition) {
                        1 -> "720x480"
                        2 -> "1920x1080"
                        else -> "1280x720"
                    })
                    .apply()
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !enabled)
                    .build()
                root.post { applyDisplayProfile(root.width, root.height) }
                Toast.makeText(this, "Ajustes guardados", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    private fun manualUrlDialog() {
        val input = EditText(this).apply { hint = "https://..."; setSingleLine(true); setText(prefs.getString("playlist_url", "")) }
        AlertDialog.Builder(this).setTitle("Introduce la URL M3U").setView(input).setPositiveButton("Vincular") { _, _ ->
            val url = input.text.toString().trim()
            if (url.startsWith("http://") || url.startsWith("https://")) loadPlaylist(url) else Toast.makeText(this, "URL no válida", Toast.LENGTH_LONG).show()
        }.setNegativeButton("Cancelar", null).show()
    }

    private fun beginPairing() {
        pairActive = true
        val layout = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(30, 24, 30, 24); setBackgroundColor(navy) }
        val qr = ImageView(this).apply { setImageBitmap(qrBitmap("https://tinyurl.com/tvlive-connect")); adjustViewBounds = true }
        pairQrView = qr
        layout.addView(qr, LinearLayout.LayoutParams(300, 300))
        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(28, 0, 0, 0) }
        right.addView(label("TV Live | Vincula tu lista M3U", 24, Color.WHITE, true))
        right.addView(label("Desde tu celular: tinyurl.com/tvlive-connect", 17, Color.WHITE, false))
        val pin = label("Código: conectando...", 22, Color.WHITE, true); right.addView(pin)
        val manual = Button(this).apply { text = "Introducir URL manualmente"; setOnClickListener { pairDialog?.dismiss(); pairActive = false; manualUrlDialog() } }
        right.addView(manual); layout.addView(right)
        pairDialog = AlertDialog.Builder(this).setView(layout).setOnCancelListener { pairActive = false }.create()
        pairDialog?.window?.setBackgroundDrawableResource(android.R.color.transparent)
        pairDialog?.show()
        pairDialog?.window?.setLayout((resources.displayMetrics.widthPixels * .92).toInt(), (resources.displayMetrics.heightPixels * .78).toInt())
        requestPair("create", pin)
    }

    private fun requestPair(action: String, pinView: TextView) {
        io.execute {
            try {
                var endpoint = "https://script.google.com/macros/s/AKfycbyh9YVlA0we5-GPM7LpwdM5Y8KSL4O6DR-3IVmK4F5VmEZ081h1VCbB6hHnCHHnkXWI/exec?action=$action"
                if (action == "poll") endpoint += "&code=$pairCode"
                val conn = URL(endpoint).openConnection() as HttpURLConnection
                conn.connectTimeout = 12000; conn.readTimeout = 12000
                val result = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(result)
                handler.post {
                    when (json.optString("status")) {
                        "ok" -> { pairCode = json.optString("code"); pairUrl = json.optString("url"); pairQrView?.setImageBitmap(qrBitmap(pairUrl)); pinView.text = "Código: ${json.optString("pin", pairCode)}"; handler.postDelayed({ if (pairActive) requestPair("poll", pinView) }, 3000) }
                        "waiting" -> {
                            // El PIN debe permanecer visible mientras el teléfono guarda la M3U.
                            handler.postDelayed({ if (pairActive) requestPair("poll", pinView) }, 3000)
                        }
                        "ready" -> {
                            val u = json.optString("url")
                            if (u.startsWith("http")) {
                                pairDialog?.dismiss()
                                pairActive = false
                                loadPlaylist(u)
                            } else {
                                pinView.text = "La vinculación no devolvió una URL válida."
                            }
                        }
                        "expired" -> { pairCode = ""; requestPair("create", pinView) }
                        "invalid" -> { pinView.text = "Código de vinculación no válido. Generando otro..."; pairCode = ""; handler.postDelayed({ if (pairActive) requestPair("create", pinView) }, 1000) }
                        else -> { pinView.text = "No se pudo conectar. Puedes introducir la URL manualmente." }
                    }
                }
            } catch (_: Exception) {
                handler.post {
                    if (pairActive) {
                        if (action == "create") pinView.text = "No se pudo conectar. Reintentando..."
                        handler.postDelayed({ if (pairActive) requestPair(if (action == "create") "create" else "poll", pinView) }, 3000)
                    }
                }
            }
        }
    }

    private fun qrBitmap(text: String): Bitmap? = try {
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 300, 300)
        Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).also { b -> for (x in 0 until 300) for (y in 0 until 300) b.setPixel(x, y, if (matrix[x, y]) Color.BLACK else Color.WHITE) }
    } catch (_: Exception) { null }

    // Detener el audio inmediatamente cuando la actividad deja de estar visible.
    // onStop cubre la salida de la app y el cambio a otra aplicación en Android TV.
    override fun onStop() {
        if (::player.isInitialized) {
            player.playWhenReady = false
            player.pause()
            player.stop()
        }
        super.onStop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopBounce()
        if (::player.isInitialized) {
            player.playWhenReady = false
            player.stop()
            player.release()
        }
        io.shutdownNow()
        super.onDestroy()
    }
}
