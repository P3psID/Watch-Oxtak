plugins {
    id("com.android.application") version "9.0.1"
}

android {
    namespace = "com.oxtak.grokaudit"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.oxtak.grokaudit"
        minSdk = 33
        targetSdk = 34
        versionCode = 2
        versionName = "1.0.1"
    }
    // Team key: Oxtak and the watchface MUST be signed with the same key (WARM_GROK is a signature
    // permission), and an update must keep the installed app's key. WatchAI\cles\debug.keystore stays out
    // of git; without it, the PC's usual debug key is used.
    val teamKey = rootProject.file("../../cles/debug.keystore")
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
