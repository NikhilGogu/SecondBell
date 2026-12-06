plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.compose.compiler)
}

/**
 * True for `https://host` or `https://host:port` and nothing more. The client appends `/v1/desk`, the
 * only path the relay serves, and no proxy strips a prefix, so an address with a path would never reach it.
 */
fun isHttpsOrigin(address: String): Boolean {
    val origin = Regex("""https://[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*(:(\d{1,5}))?""").matchEntire(address) ?: return false
    val port = origin.groupValues[3]
    return port.isEmpty() || port.toInt() in 1..65535
}

// Live stays off unless the entrant approves a fixed HTTPS relay and builds with
// -PsecondBellRelayUrl=https://<relay host>. Without it the app has no relay and makes no network calls.
val relayOrigin: String = providers.gradleProperty("secondBellRelayUrl").getOrElse("")
// The message leaves the rejected value out of the build log, since a mistyped address can carry a token.
require(relayOrigin.isEmpty() || isHttpsOrigin(relayOrigin)) {
    "secondBellRelayUrl must be an https:// origin with an optional port and no path, " +
        "such as https://relay.example.com or https://relay.example.com:8443"
}

android {
    namespace = "phd.nikhil.secondbell"
    compileSdk = 35

    defaultConfig {
        applicationId = "phd.nikhil.secondbell"
        minSdk = 35
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk { abiFilters.add("arm64-v8a") }
        buildConfigField("String", "RELAY_ORIGIN", "\"$relayOrigin\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(platform(libs.spatial.bom))
    implementation(libs.spatial.core)
    implementation(libs.spatial.ui.platform)
    implementation(libs.spatial.ui.foundation)
    implementation(libs.spatial.ui.design)
    implementation(libs.spatial.ui.sense)
    implementation(libs.spatial.ui.tracking)
    implementation(libs.androidx.ui.tooling)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.appcompat)
    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    debugImplementation(libs.androidx.ui.tooling.preview)
}

configurations.all {
    resolutionStrategy {
        exclude("androidx.compose.ui", "ui")
        exclude("androidx.compose.ui", "ui-graphics")
        exclude("androidx.compose.ui", "ui-text")
        exclude("androidx.compose.foundation", "foundation")
    }
}
