# Android performance harness

A0 builds two test APKs for the diagnostic screen. The Gradle Baseline Profile
plugin derives a profileable benchmark variant and a profile-generation
variant from the unsigned release build. Both test targets use Gradle's debug
signing key. App launch and scrolling use local diagnostic content. The
instrumentation runner has usage analytics disabled in both modules.

## Compile on a prepared workstation

From the Gradle project root:

```sh
./gradlew --offline --no-scan --no-daemon \
    :app:assembleBenchmarkRelease \
    :macrobenchmark:assembleBenchmarkRelease \
    :baselineprofile:assembleNonMinifiedRelease
```

Full Android validation also compiles these variants. Compilation requires no
connected phone or emulator.

## Measure on the assigned device

Select the task's authorized USB device by setting `ANDROID_SERIAL` locally.
Keep the device identity and the Gradle reports in the private evidence
directory. Use a physical device for acceptance. Diagnostic benchmark tests
launch the activity ten times for cold-start timing and record frame timing
during five scroll iterations. The device commands can resolve additional
Gradle dependencies on first use.

```sh
./gradlew --no-configuration-cache --no-scan --no-daemon \
    :macrobenchmark:connectedBenchmarkReleaseAndroidTest
```

Baseline Profile generation requires a compatible connected device, generally
an unrooted Android 13 or newer device or a rooted Android 9 or newer test
device. Use the task's assigned device only.

```sh
./gradlew --no-configuration-cache --no-scan --no-daemon \
    :app:generateReleaseBaselineProfile
```

The generation test marks cold launch as a startup path and captures the
diagnostic scroll as a separate compilation path. Explicit generation can
write profile rules to the app sources. Run it in a task-owned checkout and
keep A0 diagnostic rules private. A later accepted increment can promote
profiles built from real user journeys. The benchmark uses the default compilation mode, which uses an
installed profile when one is available.

## Acceptance gates

Use the P1–P6 thresholds and evidence requirements in the
[Android native client plan](../../docs/development/android-native-client-v1.md#7-performance-gate)
once the corresponding product journeys are present. The A0 diagnostic
benchmarks exercise the measurement infrastructure. Product performance,
device runs and profile generation remain unmeasured until their evidence is
recorded. Measure P4 from the synthetic transport's request count. Record
method and fixture path only, with no session material or response data.
