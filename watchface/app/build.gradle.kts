plugins {
    id("com.android.application")
}

android {
    namespace = "com.watchai.watchface"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.watchai.watchface"
        // 27 = Android 8.1 : la vieille montre de test. La nouvelle (Android 12, API 31) et Grok Bot
        // (qui exige Android 9, API 28) fonctionnent aussi : on n'utilise rien de plus récent que l'API 27.
        minSdk = 27
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
    }

    // Clé d'équipe : la watchface et Oxtak DOIVENT être signées avec la même clé (permission WARM_GROK).
    // Le fichier WatchAI\cles\debug.keystore reste hors de git. Absent : clé de test habituelle du PC.
    val teamKey = rootProject.file("../cles/debug.keystore")
    if (teamKey.exists()) {
        signingConfigs.getByName("debug") {
            storeFile = teamKey
            storePassword = "android" // mot de passe public des clés de test d'Android Studio
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
