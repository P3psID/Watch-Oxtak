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

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("com.google.zxing:core:3.5.3")
}

