import java.net.URI

plugins {
    id("com.android.application") version "9.0.1"
}

fun checkedHttps(value: String, originOnly: Boolean): String {
    val uri = URI(value)
    require(uri.scheme == "https" && uri.host != null && uri.userInfo == null &&
        uri.query == null && uri.fragment == null && (!originOnly || uri.path.isEmpty())) {
        "The relay origin and pairing page must be HTTPS URLs without credentials, queries, or fragments."
    }
    return uri.toASCIIString()
}

val relayOrigin = providers.gradleProperty("oxtakRelayOrigin").orNull?.trim()?.trimEnd('/')
    ?.takeIf { it.isNotEmpty() }?.let { checkedHttps(it, originOnly = true) }.orEmpty()
val relayPage = checkedHttps(
    providers.gradleProperty("oxtakRelayPage").getOrElse("https://oxtak.com/apps/keyboard"),
    originOnly = false,
)

android {
    namespace = "com.oxtak.keyboard"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.oxtak.keyboard"
        minSdk = 33
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "OXTAK_RELAY_ORIGIN", "\"$relayOrigin\"")
        buildConfigField("String", "OXTAK_RELAY_PAGE", "\"$relayPage\"")
    }

    buildFeatures {
        buildConfig = true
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

