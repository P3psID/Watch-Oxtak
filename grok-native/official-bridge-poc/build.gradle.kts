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
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
