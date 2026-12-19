# Android dependency ledger

The version catalog pins direct dependencies and Gradle plugins for this
project. BOM-managed entries list their resolved versions. Gradle resolves
transitive dependencies from Google Maven and Maven Central.

A2b (r7) adds no new dependencies: the version catalog and every dependency
declaration are unchanged from A2a (the only build-file change points the
benchmark build's manifest at its own source set). The credential store seals with the platform's
Android Keystore and `javax.crypto` (AES-GCM), the photo picker and image
decoding are platform APIs, and the benchmark build's signed-in seeding hook uses
the app's own classes.

| Dependency | Version | License | Purpose | Official source |
| --- | --- | --- | --- | --- |
| Gradle Wrapper and JVM build tool | 9.9.3 | Apache-2.0 | Reproducible build and validation | [Gradle](https://docs.gradle.org/9.9.3/release-notes.html) |
| Android Gradle Plugin | 9.5.3 | Apache-2.0 | Android assembly and lint | [Android Developers](https://developer.android.com/reference/tools/gradle-api) |
| Kotlin JVM and Compose compiler plugins | 2.4.21 | Apache-2.0 | Kotlin and Compose compilation | [Kotlin releases](https://kotlinlang.org/docs/releases.html) |
| Activity Compose | 1.13.0 | Apache-2.0 | The single activity: edge-to-edge, back handling, fully-drawn reporting | [AndroidX Activity](https://developer.android.com/jetpack/androidx/releases/activity) |
| Compose BOM | 2026.11.01 | Apache-2.0 | Aligned Compose versions | [Compose BOM](https://developer.android.com/develop/ui/compose/bom/bom-mapping) |
| Compose UI | 1.13.0 | Apache-2.0 | Native diagnostic UI | [Compose UI](https://developer.android.com/jetpack/androidx/releases/compose-ui) |
| Material 3 | 1.5.0 | Apache-2.0 | Diagnostic shell surfaces | [Compose Material 3](https://developer.android.com/jetpack/androidx/releases/compose-material3) |
| JUnit 4 | 4.13.2 | EPL-1.0 | Host-side debug identity smoke test | [JUnit 4](https://github.com/junit-team/junit4/releases/tag/r4.13.2) |
| Kotlin serialization plugin | 2.4.21 | Apache-2.0 | DTO serializers | [Kotlin](https://kotlinlang.org/docs/serialization.html) |
| kotlinx.serialization JSON | 1.13.0 | Apache-2.0 | Core DTO decoding. Publishes iOS device and simulator artifacts. | [Changelog](https://github.com/Kotlin/kotlinx.serialization/blob/master/CHANGELOG.md) |
| Ktor Client Core | 3.6.2 | Apache-2.0 | Public API client configuration. Publishes iOS device and simulator artifacts. | [Ktor](https://github.com/ktorio/ktor/releases/tag/3.6.2) |
| Ktor CIO | 3.6.2 | Apache-2.0 | Loopback HTTP test engine. Publishes iOS device and simulator artifacts. | [Ktor engines](https://ktor.io/docs/client-engines.html) |
| Kotlin Test JUnit | 2.4.21 | Apache-2.0 | JVM test adapter. The platform-independent Kotlin test APIs publish iOS artifacts. | [Kotlin testing](https://kotlinlang.org/api/core/kotlin-test/) |
| Compose Foundation | 1.13.0 | Apache-2.0 | Diagnostic layout and system dark-mode detection | [Compose Foundation](https://developer.android.com/jetpack/androidx/releases/compose-foundation) |
| Compose Animation Core | 1.13.0 | Apache-2.0 | Canonical easing accessors | [Compose Animation](https://developer.android.com/jetpack/androidx/releases/compose-animation) |
| AndroidX Baseline Profile Gradle plugin | 1.5.0 | Apache-2.0 | Profile producer and benchmark variants | [AndroidX Benchmark](https://developer.android.com/jetpack/androidx/releases/benchmark) |
| Macrobenchmark JUnit 4 | 1.5.0 | Apache-2.0 | Startup and scroll benchmark harness | [AndroidX Benchmark](https://developer.android.com/jetpack/androidx/releases/benchmark) |
| AndroidX Test JUnit extension | 1.3.0 | Apache-2.0 | Instrumented benchmark assertions | [AndroidX Test](https://developer.android.com/jetpack/androidx/releases/test) |
| AndroidJUnitRunner | 1.7.0 | Apache-2.0 | Transitive instrumented test runner. Usage analytics disabled. | [AndroidX Test](https://developer.android.com/jetpack/androidx/releases/test) |
| UI Automator | 2.4.1 | Apache-2.0 | Drives the diagnostic benchmark journeys | [UI Automator](https://developer.android.com/jetpack/androidx/releases/test-uiautomator) |
| Profile Installer | 1.4.1 | Apache-2.0 | Applies packaged baseline profiles when future journeys produce them | [Profile Installer](https://developer.android.com/jetpack/androidx/releases/profileinstaller) |
| Ktor Client Mock | 3.6.2 | Apache-2.0 | Hermetic JVM tests of the Public API client and its request counts. Publishes iOS device and simulator artifacts. | [Ktor testing](https://ktor.io/docs/client-testing.html) |
| Haze | 2.2.0 | Apache-2.0 | Backdrop capture for the navigation glass blur (design-system; the blur itself is a RenderEffect on API 31+) | [Haze](https://github.com/chrisbanes/haze/releases) |
| Media3 Transformer | 1.11.1 | Apache-2.0 | Android-only Standard Live Photo preprocessing through platform codecs. The app validates the resulting H.264 High video and preserves or encodes its audio. Platform diagnostics are disabled. | [Media3](https://developer.android.com/jetpack/androidx/releases/media3) |
| Lifecycle Runtime Compose | 2.11.1 | Apache-2.0 | Haze's lifecycle dependency, pinned to the catalog version in the design system; lifecycle-aware state collection in the app | [AndroidX Lifecycle](https://developer.android.com/jetpack/androidx/releases/lifecycle) |
| Robolectric | 4.18.1 | MIT | JVM Compose UI tests of the design system and the app shell (`@Config(sdk = [35])`) | [Robolectric](https://github.com/robolectric/robolectric/releases/tag/robolectric-4.18.1) |
| Robolectric Android runtime (android-all-instrumented) | 15-robolectric-14663667-2-i7 | Apache-2.0 | The API 35 framework Robolectric loads; resolved by Gradle and run offline | [Robolectric](https://robolectric.org/) |
| AndroidX Test Core | 1.7.0 | Apache-2.0 | Application context in JVM tests | [AndroidX Test](https://developer.android.com/jetpack/androidx/releases/test) |
| Compose UI Test JUnit 4 and test manifest | 1.13.0 | Apache-2.0 | Semantics-tree assertions in JVM tests | [Compose UI](https://developer.android.com/jetpack/androidx/releases/compose-ui) |
| Kotlinx Coroutines Android | 1.11.0 | Apache-2.0 | Main dispatcher for the app's coroutines (preference reads and writes run on the IO dispatcher) | [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines/releases/tag/1.11.0) |
| Lifecycle ViewModel Compose | 2.11.1 | Apache-2.0 | The shell ViewModel and its saved-state handle (rotation and process-death restoration) | [AndroidX Lifecycle](https://developer.android.com/jetpack/androidx/releases/lifecycle) |
| Core SplashScreen | 1.2.0 | Apache-2.0 | System splash with the brand mark, held only until the stored preferences are read | [AndroidX Core](https://developer.android.com/jetpack/androidx/releases/core) |
| DataStore Preferences | 1.3.0 | Apache-2.0 | The device preference file (theme, feed layout, recommendations) under the Web's keys, and the Discover queue progress record | [AndroidX DataStore](https://developer.android.com/jetpack/androidx/releases/datastore) |
| Kotlinx Coroutines Test | 1.11.0 | Apache-2.0 | Virtual-time JVM tests of the app's coroutines (bar idle timer, preference store) | [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines/releases/tag/1.11.0) |
| Ktor Client OkHttp engine | 3.6.2 | Apache-2.0 | The app's Public API and image Ktor clients, both on the one shared OkHttp client (`preconfigured`) | [Ktor engines](https://ktor.io/docs/client-engines.html#okhttp) |
| OkHttp (resolved by the Ktor OkHttp engine) | 5.5.1 | Apache-2.0 | The shared HTTP client and connection pool for API, protected media and legacy devices (no automatic retry, no logging interceptor); its androidx.startup initializer is removed and it is initialized on first use | [OkHttp](https://square.github.io/okhttp/changelogs/changelog/) |
| Coil Compose | 3.6.3 | Apache-2.0 | The image pipeline: memory and disk caches keyed by the stable cache identity, decoding off the main thread | [Coil](https://github.com/coil-kt/coil/releases/tag/3.6.3) |
| Coil Network Ktor 3 | 3.6.3 | Apache-2.0 | Coil's fallback network fetcher on the shared Ktor client (service loading is disabled, so no implicit client exists) | [Coil network](https://coil-kt.github.io/coil/network/) |
| Telephoto Zoomable Image for Coil 3 (`me.saket.telephoto:zoomable-image-coil3`) | 0.19.0 | Apache-2.0 | The full-screen Viewer: pinch zoom, pan and local sub-sampling of large images, loading through the app's single Coil image loader (so through the one OkHttp pool and the request-counting hook). Brings Telephoto's `zoomable`, `zoomable-image`, `sub-sampling-image` and `annotations` 0.19.0, and resolves the Apache-2.0 transitive libraries Poko annotations 0.18.7, kotlinx.collections.immutable 0.4.0 and the Kotlin parcelize runtime 2.1.21; no existing resolved version changes | [Telephoto](https://github.com/saket/telephoto/releases/tag/0.19.0) |
| kotlinx.coroutines core | 1.11.0 | Apache-2.0 | Flows and suspend logic in core-reading (plain JVM). Publishes iOS device and simulator artifacts. | [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines/releases/tag/1.11.0) |
| Lucide and Feather icon path data (vendored, generated) | as used by the Web settings icons | ISC (Lucide), MIT (Feather) | The Settings row icons, generated from the Web source by scripts/android-assets.mjs; the notices are kept verbatim in the generated file. Not a Gradle dependency. | [Lucide license](https://github.com/lucide-icons/lucide/blob/main/LICENSE) |

## Public Discover photo transport

Full-width Discover posts can use the Android 14+ system HttpEngine for anonymous,
versioned HTTPS display images approved by the existing media resolver. This
platform transport has its own connection pool with HTTP/3 negotiation and HTTP/2
fallback. It adds no dependency or permission. Coil keeps the same reader-scoped
memory cache, disk cache, decode limits and in-flight deduplication. All API
calls, uploads, private and signed media, other surfaces, older devices and test
interceptors retain the shared client. A connection failure before a response
allows one fallback to the shared client. HTTP errors and partial transfers
are not replayed.
