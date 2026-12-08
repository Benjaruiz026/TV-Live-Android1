# TV Live para Android TV — v1.0 Beta 1 (proyecto fuente)

Proyecto Android nativo en Kotlin, preparado para Android 10 (API 29) o superior y orientado al TiVo Stream 4K.

## Base de esta versión

Se tomaron los recursos y equivalencias del paquete Roku `TV_Live_Roku_v1.9_Beta12.zip`: 52 imágenes de logotipos y el catálogo `logos.json`. La lista de canales sigue siendo suministrada por el usuario mediante M3U. Se mantienen excluidos `TNT SPORTS` y `TNT Sports Premium SD`.

## Funciones implementadas en esta primera base

- Interfaz replicada sobre el lienzo 1280×720 de Roku PlayerScene: vista previa en (20,15), información a la derecha, cabecera de guía en y=250, filas de 48 px, columnas de programación y pie de controles en y=681. El lienzo se escala proporcionalmente a la resolución del televisor.
- Navegación por D-pad y selección con OK/Enter.
- Reproducción HLS y DASH con AndroidX Media3 (ExoPlayer).
- Pantalla completa, pausa/reanudación y cambio de canal con arriba/abajo.
- Entrada manual de URL M3U.
- Vinculación mediante el mismo servicio de emparejamiento utilizado por la versión Roku, con QR generado a partir de la URL que devuelve el servicio.
- Persistencia de la URL M3U en preferencias locales.
- Reconocimiento de logotipos sin distinguir mayúsculas, acentos y sufijo `CL`.

## Compilar

Requisitos: Android Studio reciente, JDK 17, Android SDK Platform 35 y conexión a Internet para descargar dependencias Gradle.

1. Descomprime el proyecto.
2. En Android Studio, selecciona **Open** y abre la carpeta `TVLiveAndroid`.
3. Espera la sincronización de Gradle.
4. Selecciona **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
5. El APK de depuración se genera en `app/build/outputs/apk/debug/app-debug.apk`.

También se incluye `.github/workflows/build-apk.yml` para generar el APK en GitHub Actions al subir el proyecto a un repositorio y ejecutar el workflow.

## Notas de Beta

Este paquete es el proyecto fuente, no un APK ya compilado. La compilación y la reproducción deben probarse en el TiVo Stream 4K real. La disposición principal de la guía ahora utiliza las mismas coordenadas y proporciones de Roku v1.9 Beta 12. La animación de rebote del logotipo y el contador de pausa todavía requieren una iteración posterior; la equivalencia visual no debe considerarse terminada hasta probar capturas en el TiVo.

## Alcance que aún debe verificarse

El diseño y las funciones están implementados como una primera base funcional, pero este entorno no dispone de Android SDK ni de Gradle para ejecutar una compilación local. El APK debe generarse mediante Android Studio o el workflow incluido y luego instalarse en el TiVo. La Beta no se considera validada hasta probar reproducción real, enfoque con el control remoto y vinculación QR en ese equipo.

## Equivalencia Roku añadida en esta revisión
- Animación de señal perdida igualada a PlayerScene.xml/PlayerScene.brs de Roku Beta 12: mismo recurso bounceLogo.png (182×110), fondo negro, composición y posiciones del logotipo/texto, inicio [10,10], velocidades y límites de rebote (preview 260×190; pantalla completa 1040×610).
- Texto SIN SEÑAL durante la pérdida de reproducción y recuperación automática al volver a STATE_READY.
- Controles de pantalla completa: Volver, Pausar/Reproducir y Volver al en vivo cuando corresponde.
- Barra de controles se oculta tras 5 segundos mientras reproduce; se vuelve a mostrar con OK o flechas.
- Flechas arriba/abajo cambian de canal; Atrás sale de pantalla completa; Play/Pause del control remoto alterna reproducción.
- Indicador de tiempo desde la primera pausa.

Esta entrega es código fuente. El APK aún debe generarse mediante GitHub Actions; no se pudo compilar localmente porque este entorno no tiene Gradle ni Android SDK.
