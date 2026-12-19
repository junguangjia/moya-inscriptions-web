import com.android.build.api.artifact.SingleArtifact
import java.net.URI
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
val releaseVersionCodeInput = providers.gradleProperty("artvenn.releaseVersionCode").orNull
// Public data is produced in the private export, before the offline distribution build.
// Unconfigured source and CI builds require neither an origin nor production data.
val timelineRequired = releaseVersionCodeInput != null && releaseBackend.isNotEmpty()
if (timelineRequired) {
    val directory = layout.projectDirectory.file("src/release/assets/timeline-v1.json")
    require(directory.asFile.isFile && directory.asFile.length() in 1L..1_048_576L) {
        "Run prepare-timeline.mjs in a fresh private release export before packaging"
    }
}
val releaseVersionName = providers.gradleProperty("artvenn.releaseVersionName").orNull?.trim()
require((releaseVersionCodeInput == null) == (releaseVersionName == null)) {
    "Set artvenn.releaseVersionCode and artvenn.releaseVersionName together"
}
val releaseVersionCode = releaseVersionCodeInput?.let { input ->
    requireNotNull(input.toIntOrNull()?.takeIf { it in 1..2_100_000_000 }) {
        "Invalid artvenn.releaseVersionCode"
    }
}
require(releaseVersionName == null || Regex("[0-9A-Za-z][0-9A-Za-z.+-]{0,63}").matches(releaseVersionName)) {
    "Invalid artvenn.releaseVersionName"
}
require(listOf(releaseBackend, releaseWeb).all { it.isEmpty() || it.startsWith("https://") }) {
    "The release variant reaches HTTPS origins only (artvenn.releaseBackendOrigin, artvenn.releaseWebOrigin)"
}
val releaseArticleEditor = localConfig.getProperty("artvenn.releaseArticleEditorEnabled", "false")
    .trim().toBooleanStrictOrNull() ?: error("Invalid artvenn.releaseArticleEditorEnabled")
require(!releaseArticleEditor || (releaseBackend.startsWith("https://") && releaseWeb.startsWith("https://"))) {
    "Release Article authoring requires configured HTTPS Backend and Web origins"
}

val releaseAppLinksEnabled = localConfig.getProperty("artvenn.releaseAppLinksEnabled", "false")
    .trim().toBooleanStrictOrNull() ?: error("Invalid artvenn.releaseAppLinksEnabled")
val releaseAppLinksHost = if (releaseAppLinksEnabled) {
    val uri = runCatching { URI(releaseWeb) }.getOrNull()
        ?: error("Release App Links require artvenn.releaseWebOrigin to be a bare HTTPS DNS origin")
    val host = uri.host.orEmpty()
    val dnsLabel = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
    val labels = host.orEmpty().split('.')
    require(
        host.isNotEmpty() && uri.scheme == "https" && uri.rawAuthority == host &&
            uri.rawPath.isEmpty() && host.length <= 253 && labels.size >= 2 &&
            labels.all(dnsLabel::matches) && labels.last().any(Char::isLetter),
    ) { "Release App Links require artvenn.releaseWebOrigin to be a bare HTTPS DNS origin" }
    host
} else ""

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
        versionName = "0.1.0-internal.20261207.homeparity"
        buildConfigField("boolean", "APP_LINKS_ENABLED", "false")
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            buildConfigField("String", "BACKEND_ORIGIN", "\"$developmentBackend\"")
            buildConfigField("String", "WEB_ORIGIN", "\"$developmentWeb\"")
            buildConfigField("boolean", "LOOPBACK_CLEARTEXT", "true")
            buildConfigField("boolean", "DEVELOPMENT_AUTH", "true")
            buildConfigField("boolean", "ARTICLE_EDITOR_ENABLED", "true")
            // The Development-only link scheme (A1 ruling 7); its intent filter lives in
            // src/debug/AndroidManifest.xml. Formal App Links are a separate opt-in.
            buildConfigField("String", "LINK_SCHEME", "\"artvenn-dev\"")
            buildConfigField("boolean", "GLASS_BLUR_ALLOWED", "true")
        }
        release {
            signingConfig = null
            buildConfigField("boolean", "APP_LINKS_ENABLED", releaseAppLinksEnabled.toString())
            if (releaseAppLinksEnabled) manifestPlaceholders["artvennAppLinksHost"] = releaseAppLinksHost
            optimization {
                enable = true
            }
            buildConfigField("String", "BACKEND_ORIGIN", "\"$releaseBackend\"")
            buildConfigField("String", "WEB_ORIGIN", "\"$releaseWeb\"")
            buildConfigField("boolean", "LOOPBACK_CLEARTEXT", "false")
            buildConfigField("boolean", "DEVELOPMENT_AUTH", "false")
            buildConfigField("boolean", "ARTICLE_EDITOR_ENABLED", releaseArticleEditor.toString())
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
            buildConfigField("boolean", "ARTICLE_EDITOR_ENABLED", "true")
            buildConfigField("String", "LINK_SCHEME", "\"\"")
            buildConfigField("boolean", "GLASS_BLUR_ALLOWED", "$benchmarkGlassBlur")
        }
        create("nonMinifiedRelease") {
            signingConfig = signingConfigs.getByName("debug")
            buildConfigField("String", "BACKEND_ORIGIN", "\"$developmentBackend\"")
            buildConfigField("String", "WEB_ORIGIN", "\"$developmentWeb\"")
            buildConfigField("boolean", "LOOPBACK_CLEARTEXT", "true")
            buildConfigField("boolean", "DEVELOPMENT_AUTH", "true")
            buildConfigField("boolean", "ARTICLE_EDITOR_ENABLED", "true")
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

    @get:Input
    abstract val appLinksHost: Property<String>

    @get:Input
    abstract val requiresTimeline: Property<Boolean>

    override fun asArguments(): List<String> = listOf(
        "-Dartvenn.releaseApkDirectory=${apkDirectory.get().asFile.absolutePath}",
        "-Dartvenn.releaseMergedManifest=${mergedManifest.get().asFile.absolutePath}",
        "-Dartvenn.releaseAppLinksHost=${appLinksHost.get()}",
        "-Dartvenn.releaseTimelineRequired=${requiresTimeline.get()}",
    )
}
val releaseVariantArtifacts = objects.newInstance<ReleaseVariantArtifacts>()
releaseVariantArtifacts.appLinksHost.set(releaseAppLinksHost)
releaseVariantArtifacts.requiresTimeline.set(timelineRequired)
androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        if (releaseVersionCode != null) {
            variant.outputs.forEach { output ->
                output.versionCode.set(releaseVersionCode)
                output.versionName.set(requireNotNull(releaseVersionName))
            }
        }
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
// (src/benchmarkRelease/AndroidManifest.xml, apps/android/PERFORMANCE.md). Keep the optional
// App Links overlay exclusive to the formal release. finalizeDsl runs after the plugin's configuration.
androidComponents {
    finalizeDsl { extension ->
        if (releaseAppLinksEnabled) {
            extension.sourceSets.getByName("release").manifest.srcFile("src/releaseAppLinks/AndroidManifest.xml")
        }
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
    implementation(libs.media3.transformer)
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
