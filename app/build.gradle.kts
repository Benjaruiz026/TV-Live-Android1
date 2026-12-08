plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "cl.chicostv.tvlive"
    compileSdk = 35

    defaultConfig {
        applicationId = "cl.chicostv.tvlive"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0-beta1"
    }
}

dependencies {
    implementation("androidx.media3:media3-exoplayer:1.5.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.5.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.5.1")
    implementation("androidx.media3:media3-ui:1.5.1")
    implementation("com.google.zxing:core:3.5.3")
}
