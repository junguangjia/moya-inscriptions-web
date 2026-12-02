import java.util.Properties

plugins {
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Origins come from untracked local configuration (apps/android/ArtVenn/local.properties):
// artvenn.backendOrigin and artvenn.webOrigin. The debug and benchmark variants fall back
// to Development loopback; the release variant has no committed default.
val localConfig = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use(::load)
}
fun origin(key: String, fallback: String): String =
    (localConfig.getProperty(key) ?: fallback).trim().trimEnd('/').also { value ->
        require(value.isEmpty() || Regex("^https?://[^/?#@\\s]+$").matches(value)) { "Invalid $key" }
    }
val developmentBackend = origin("artvenn.backendOrigin", "http://127.0.0.1:3001")
val developmentWeb = origin("artvenn.webOrigin", "http://127.0.0.1:3000")
val releaseBackend = origin("artvenn.backendOrigin", "")
val releaseWeb = origin("artvenn.webOrigin", "")
require(!releaseBackend.startsWith("http:") && !releaseWeb.startsWith("http:")) {
    "The release variant reaches HTTPS origins only"
}

android {
    namespace = "com.artvenn.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"

    defaultConfig {
        applicationId = "com.artvenn.app"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            buildConfigField("String", "BACKEND_ORIGIN", "\"$developmentBackend\"")
            buildConfigField("String", "WEB_ORIGIN", "\"$developmentWeb\"")
            buildConfigField("boolean", "LOOPBACK_CLEARTEXT", "true")
        }
        release {
            signingConfig = null
            buildConfigField("String", "BACKEND_ORIGIN", "\"$releaseBackend\"")
            buildConfigField("String", "WEB_ORIGIN", "\"$releaseWeb\"")
            buildConfigField("boolean", "LOOPBACK_CLEARTEXT", "false")
        }
        // The benchmark family measures the product against the Development runtime.
        create("benchmarkRelease") {
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "BACKEND_ORIGIN", "\"$developmentBackend\"")
            buildConfigField("String", "WEB_ORIGIN", "\"$developmentWeb\"")
            buildConfigField("boolean", "LOOPBACK_CLEARTEXT", "true")
        }
        create("nonMinifiedRelease") {
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "BACKEND_ORIGIN", "\"$developmentBackend\"")
            buildConfigField("String", "WEB_ORIGIN", "\"$developmentWeb\"")
            buildConfigField("boolean", "LOOPBACK_CLEARTEXT", "true")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

baselineProfile {
    automaticGenerationDuringBuild = false
    saveInSrc = true
}

dependencies {
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    implementation(project(":design-system"))
    implementation(project(":core-model"))
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    testImplementation(libs.junit)
}
