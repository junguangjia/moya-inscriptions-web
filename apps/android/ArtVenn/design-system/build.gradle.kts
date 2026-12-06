plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.artvenn.designsystem"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }
    buildToolsVersion = "37.0.0"
    defaultConfig.minSdk = 29
    buildFeatures.compose = true
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isIncludeAndroidResources = true
}

// Robolectric runs offline: the instrumented Android 15 (API 35) runtime that Robolectric
// 4.18.1 loads for @Config(sdk = [35]) resolves through Gradle (into the task-owned Gradle
// home) and reaches the tests as a local dependency directory, so no test run fetches
// anything into a per-user Maven repository. The coordinate is Robolectric's own
// DefaultSdkProvider entry for API 35 with preinstrumented version 7.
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

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    api(libs.compose.animation.core)
    implementation(libs.compose.material3)
    implementation(libs.haze)
    // Haze depends on lifecycle-runtime-compose; this pins it to the catalog version.
    implementation(libs.lifecycle.runtime.compose)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.compose.ui.test.manifest)
    robolectricRuntime(libs.robolectric.android.all)
}
