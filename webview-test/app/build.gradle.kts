plugins {
    id("com.android.application")
}

android {
    namespace = "com.watchai.webtest"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.watchai.webtest"
        // On n'utilise rien de plus récent que l'API 27 (Android 8.1), comme les autres modules WatchAI.
        minSdk = 27
        // La montre de test (Joystar) est en Android 13 = API 33.
        targetSdk = 33
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Seule dépendance : permet d'exécuter notre script AVANT ceux du site (addDocumentStartJavaScript),
    // ce que la WebView seule ne sait pas faire sans course de vitesse.
    implementation("androidx.webkit:webkit:1.12.1")
}
