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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
