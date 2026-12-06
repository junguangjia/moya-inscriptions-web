import com.android.build.api.artifact.SingleArtifact
import java.util.Properties

plugins {
    alias(libs.plugins.androidx.baselineprofile)
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Origins come from untracked local configuration (apps/android/ArtVenn/local.properties),
// with separate keys per variant family so one never leaks into the other:
// - artvenn.developmentBackendOrigin and artvenn.developmentWebOrigin for the debug and
//   benchmark variants (HTTP or HTTPS), defaulting to Development loopback;
// - artvenn.releaseBackendOrigin and artvenn.releaseWebOrigin for the release variant
//   (HTTPS only), with no committed default.
val localConfig = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.isFile) file.inputStream().use(::load)
}
// The former shared keys set both families at once; refuse them rather than guess which one meant.
listOf("artvenn.backendOrigin", "artvenn.webOrigin").forEach { key ->
    require(localConfig.getProperty(key) == null) {
        "$key is no longer read: use artvenn.development* or artvenn.release* origin keys (apps/android/README.md)"
    }
}
fun origin(key: String, fallback: String): String =
    (localConfig.getProperty(key) ?: fallback).trim().trimEnd('/').also { value ->
        require(value.isEmpty() || Regex("^https?://[^/?#@\\s]+$").matches(value)) { "Invalid $key" }
    }
val developmentBackend = origin("artvenn.developmentBackendOrigin", "http://127.0.0.1:3001")
val developmentWeb = origin("artvenn.developmentWebOrigin", "http://127.0.0.1:3000")
// The debug and benchmark network security configs allow cleartext to 127.0.0.1 and localhost
// only, so an HTTP origin on any other host configures but is refused at runtime: say so now.
listOf("artvenn.developmentBackendOrigin" to developmentBackend, "artvenn.developmentWebOrigin" to developmentWeb)
    .filter { (_, value) -> value.startsWith("http://") && value.removePrefix("http://").substringBefore(':') !in setOf("127.0.0.1", "localhost") }
    .forEach { (key, _) ->
        logger.warn("$key is HTTP on a host other than 127.0.0.1 or localhost: cleartext to it is refused at runtime (apps/android/README.md)")
    }
// M30: the benchmark build blurs the navigation glass on eligible devices unless built with
// -Partvenn.benchmarkGlassBlur=false, which measures the opaque fallback on the same device
// (apps/android/PERFORMANCE.md). Every other variant keeps blur allowed.
val benchmarkGlassBlur = providers.gradleProperty("artvenn.benchmarkGlassBlur").orNull?.trim().let { value ->
    require(value == null || value == "true" || value == "false") { "artvenn.benchmarkGlassBlur must be true or false" }
    value != "false"
}
val releaseBackend = origin("artvenn.releaseBackendOrigin", "")
val releaseWeb = origin("artvenn.releaseWebOrigin", "")
require(listOf(releaseBackend, releaseWeb).all { it.isEmpty() || it.startsWith("https://") }) {
    "The release variant reaches HTTPS origins only (artvenn.releaseBackendOrigin, artvenn.releaseWebOrigin)"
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
            buildConfigField("boolean", "DEVELOPMENT_AUTH", "true")
            // The Development-only link scheme (A1 ruling 7); its intent filter lives in
            // src/debug/AndroidManifest.xml. Every other variant routes no link.
            buildConfigField("String", "LINK_SCHEME", "\"artvenn-dev\"")
            buildConfigField("boolean", "GLASS_BLUR_ALLOWED", "true")
        }
        release {
            signingConfig = null
            optimization {
                enable = true
            }
            buildConfigField("String", "BACKEND_ORIGIN", "\"$releaseBackend\"")
            buildConfigField("String", "WEB_ORIGIN", "\"$releaseWeb\"")
            buildConfigField("boolean", "LOOPBACK_CLEARTEXT", "false")
            buildConfigField("boolean", "DEVELOPMENT_AUTH", "false")
            buildConfigField("String", "LINK_SCHEME", "\"\"")
            buildConfigField("boolean", "GLASS_BLUR_ALLOWED", "true")
        }
        // The benchmark family measures the product against the Development runtime.
        create("benchmarkRelease") {
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "BACKEND_ORIGIN", "\"$developmentBackend\"")
            buildConfigField("String", "WEB_ORIGIN", "\"$developmentWeb\"")
            buildConfigField("boolean", "LOOPBACK_CLEARTEXT", "true")
            buildConfigField("boolean", "DEVELOPMENT_AUTH", "true")
            buildConfigField("String", "LINK_SCHEME", "\"\"")
            buildConfigField("boolean", "GLASS_BLUR_ALLOWED", "$benchmarkGlassBlur")
        }
        create("nonMinifiedRelease") {
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "BACKEND_ORIGIN", "\"$developmentBackend\"")
            buildConfigField("String", "WEB_ORIGIN", "\"$developmentWeb\"")
            buildConfigField("boolean", "LOOPBACK_CLEARTEXT", "true")
            buildConfigField("boolean", "DEVELOPMENT_AUTH", "true")
            buildConfigField("String", "LINK_SCHEME", "\"\"")
            buildConfigField("boolean", "GLASS_BLUR_ALLOWED", "true")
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

    testOptions.unitTests.isIncludeAndroidResources = true
}

// Robolectric runs offline (as in design-system/build.gradle.kts): the instrumented Android
// 15 (API 35) runtime that Robolectric 4.18.1 loads for @Config(sdk = [35]) resolves through
// Gradle into the task-owned Gradle home and reaches the tests as a local dependency
// directory, so no test run fetches anything into a per-user Maven repository.
val robolectricRuntime: Configuration = configurations.create("robolectricRuntime") {
    isCanBeConsumed = false
    isTransitive = false
}
val syncRobolectricRuntime = tasks.register<Sync>("syncRobolectricRuntime") {
    from(robolectricRuntime)
    into(layout.buildDirectory.dir("robolectric-runtime"))
}
tasks.withType<Test>().configureEach {
    val directory = syncRobolectricRuntime.map { it.destinationDir.absolutePath }
    dependsOn(syncRobolectricRuntime)
    systemProperty("robolectric.offline", "true")
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Drobolectric.dependency.dir=${directory.get()}") })
}

// Acceptance criterion 8: the release variant contains no QA code, data or media, no Development
// link scheme, no loopback default and no cleartext permission. ReleaseVariantContentTest inspects
// the assembled release APK and merged manifest; `testDebugUnitTest` (which verify-android runs)
// takes both as inputs, so it assembles the release variant first.
abstract class ReleaseVariantArtifacts : CommandLineArgumentProvider {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val apkDirectory: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val mergedManifest: RegularFileProperty

    override fun asArguments(): List<String> = listOf(
        "-Dartvenn.releaseApkDirectory=${apkDirectory.get().asFile.absolutePath}",
        "-Dartvenn.releaseMergedManifest=${mergedManifest.get().asFile.absolutePath}",
    )
}
val releaseVariantArtifacts = objects.newInstance<ReleaseVariantArtifacts>()
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        releaseVariantArtifacts.apkDirectory.set(variant.artifacts.get(SingleArtifact.APK))
        releaseVariantArtifacts.mergedManifest.set(variant.artifacts.get(SingleArtifact.MERGED_MANIFEST))
    }
}
tasks.withType<Test>().configureEach {
    if (name == "testDebugUnitTest") jvmArgumentProviders.add(releaseVariantArtifacts)
}

baselineProfile {
    automaticGenerationDuringBuild = false
    saveInSrc = true
}

// The Baseline Profile plugin points the benchmark build's manifest at src/release (the benchmark
// build mirrors release). The benchmark build alone adds the P1 signed-in seeding hook
// (src/benchmarkRelease/AndroidManifest.xml, apps/android/PERFORMANCE.md); src/release has no
// manifest, so nothing of release is lost. finalizeDsl runs after the plugin's own configuration.
androidComponents {
    finalizeDsl { extension ->
        extension.sourceSets.getByName("benchmarkRelease").manifest.srcFile("src/benchmarkRelease/AndroidManifest.xml")
    }
}

dependencies {
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))
    implementation(project(":design-system"))
    implementation(project(":core-model"))
    implementation(project(":core-reading"))
    implementation(project(":core-network"))
    implementation(libs.ktor.client.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.ktor3)
    implementation(libs.telephoto.zoomable.image.coil3)
    implementation(platform(libs.compose.bom))
    implementation(libs.activity.compose)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.core.splashscreen)
    implementation(libs.datastore.preferences)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    robolectricRuntime(libs.robolectric.android.all)
}
