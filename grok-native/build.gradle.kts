plugins {
    id("com.android.application") version "9.0.1"
}

android {
    namespace = "com.watchai.groknative"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.watchai.groknative"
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

dependencies {
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
