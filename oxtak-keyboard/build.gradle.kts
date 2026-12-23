plugins {
    id("com.android.application") version "9.0.1"
}

android {
    namespace = "com.oxtak.keyboard"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.oxtak.keyboard"
        minSdk = 33
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    // Team key: every Watch-Oxtak app is signed with WatchAI\cles\debug.keystore (kept out of git),
    // so updates install over the watch's copy and signature permissions work. Absent: usual debug key.
    val teamKey = rootProject.file("../cles/debug.keystore")
    if (teamKey.exists()) {
        signingConfigs.getByName("debug") {
            storeFile = teamKey
            storePassword = "android" // public password of Android Studio debug keys
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.google.zxing:core:3.5.3")
}

