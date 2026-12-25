# Android performance harness

A1 measures the product against the Development runtime. Two test modules
drive the `benchmarkRelease` build of the app (Gradle's debug signing key,
loopback origins, no Development link scheme):

- `macrobenchmark` measures gates P1 to P3.
- `baselineprofile` produces the Baseline Profile from the same journeys.

Both modules compile the shared UiAutomator journeys in
`ArtVenn/macrobenchmark/src/journeys/kotlin`. The journeys find screens by the
app's test tags, which the shell root exposes as resource ids. Untagged
design-system bars are found by their zh-Hans copy. The 首页布局 setting is
changed through Settings, as a reader would. No test-only product setting
exists. The instrumentation runner has usage analytics disabled.

P4 and P5 are JVM tests and need no device.

## Budgets and how each is measured

The budgets are those of the
[Android native client plan](../../docs/development/android-native-client-v1.md#7-performance-gate).
r5 Part 7 fixes how A1 measures them. Measure on the acceptance device with the
baseline-profiled benchmark build. Emulator numbers are development evidence
only.

| Gate | Budget | Measurement |
| --- | --- | --- |
| P1 Cold start | Median `timeToFullDisplayMs` at most 1200 ms over 10 cold starts with cached content | `StartupBenchmark.coldStartWithCachedDiscover` (`StartupTimingMetric`). The app reports fully drawn in the frame that first shows the cached 发现 cards. Before the first measured start, the journey launches the app once against the Development runtime to fill the cache, then kills the process. It is the guest start: no account is current, and it fails before its warm-up launch when one is. From A2b (r7 criterion 5) also `StartupBenchmark.coldStartSignedIn`: the same start with a stored synthetic signed-in account and its copy of the guest's cached cards (see below). Record each number with the account state it was measured in: guest for `coldStartWithCachedDiscover`, seeded synthetic account for `coldStartSignedIn`. |
| P2 Scrolling and paging | 99th percentile of `frameOverrunMs` at most 0 ms; on a device without overrun, 99th percentile of `frameDurationCpuMs` within the display's frame budget | `FrameTimingBenchmarks` (`FrameTimingMetric`), five iterations each: `discoverCalligraphyModeScroll` (发现 in 书法模式), `discoverNormalModeScroll` (发现 in 正常模式), `inscriptionsScroll` (碑刻), `calligraphyAllScroll` (书帖 全部), `viewerPaging` (feed Viewer over a 书法模式 post with several images), `profileGridScroll` (an author profile grid opened from a 发现 post header), `ownProfileGridScroll` (the signed-in 用户 page's own 作品 grid), and `timelineDeckPaging` (A5 时间轴 cards). |
| P3 Opening Detail | Median at most 150 ms from the tap to the Detail layer's first frame | `DetailOpenBenchmark.detailOpen` (`TraceSectionMetric` on the asynchronous `DetailOpen` section, `Mode.First`), 10 taps on the first 碑刻 card. The section begins in `ShellViewModel.dispatch` and ends in the Detail layer's first drawn frame (`detail/DetailOpenTrace.kt`). |
| P4 Image requests | One rendition request per visible slot on first view, none on a warm revisit, `full` only from Viewer zoom | JVM tests on the request-counting hook: `ImageRequestCountTest` (all three cases), `ImageViewerTest.opensFittedWithoutFullAndAZoomThatNeedsItRequestsFullExactlyOnce`, `ImageViewerTest.peersLoadOnlyTheirFitCandidate`, `ImageSourcesTest.neverRequestsAZoomLevelInline`. From A2b `ProfileImageRequestTest`: the post header avatar requests the smallest rendition, the profile header avatar the smallest rendition that covers its slot, the cover the largest rendition (the Web's `coverSrc`), and only the background editor's header replica requests the original. |
| P5 Startup isolation | Process start creates only what the first frame needs | JVM tests (Robolectric, `StartupTestApplication` with a request observer and a fake network): `StartupIsolationTest` checks two launches (a fresh reader, then the interest card settled). It also checks first use of Search, Settings with its interest options, Detail and the Viewer. `QaStartupIsolationTest` (debug unit tests) checks that no QA source is created. From A2b `StartupIsolationTest` also checks two signed-in launches: a stored account the Backend accepts, and one it refuses (the P1 signed-in case). Before the first frame the app reads only the stored account and its public profile: no request, no cipher use and no Keystore key; the identity check runs after it, and a refused account leaves silently. |

P6 (memory while preparing a Standard batch) moves to A4, where its feature
lands.

`coldStartSignedIn` seeds its account through a hook that only the benchmark
build contains (`app/src/benchmarkRelease`: a broadcast receiver that only the
shell can reach, through `am broadcast`). Before each measured start it stores a
synthetic current account, sealed by the product's own credential store and
Keystore key, and gives it the cached 发现 cards of the warm-up launch. The
Backend refuses the synthetic credential after the first frame, so the app is a
guest again and the next iteration seeds again. Accounts already held on the
device are kept, but none of them is current after the run: sign in again or
switch back in 设置 › 切换账号 before journeys that need an account.

`coldStartWithCachedDiscover` is the guest P1 number. Before its warm-up launch
it asks the same benchmark-only receiver whether an account is current (a read
of the store's public part; it stores nothing) and fails when one is, so a
device left signed in never produces a signed-in number under the guest name.

If the device suppresses the receiver broadcast to a stopped package, the
runner tries once more after launching a benchmark-only, no-display activity.
Both components require the shell's DUMP permission. This activation runs in
setup, without opening the product activity or revalidating its account.

`ownProfileGridScroll` needs a real Development account with works, signed in
by hand on the benchmark build (a test account the Owner registers through
Mailpit, r7 criterion 7). It fails and says so when no account is signed in or
the account has no works.

These three journeys depend on the account state, so the measured run is three
separate invocations in a fixed order (step 3 of the device session), never one
invocation of the whole suite: the runner does not fix the order of classes or
methods within one invocation.

From A2b a single tap on a 书法模式 stage image opens the Viewer only after the
300 ms double-tap window (B23). `openGalleryViewer` taps once, on a settled feed,
and waits for the window on top of the screen wait; it never taps twice, which
would like the post.

`profileGridScroll` needs a 发现 work post whose author has public works. `viewerPaging` needs a 书法模式 发现 post with two or more images within twelve
scrolls of the top. It fails and says so when the Development data has none.
`DetailOpenBenchmark` taps the first 碑刻 card. Its first tap opens the record
fresh and later taps open it from the Detail cache. Both cases fall under P3.

`timelineDeckPaging` needs a published 时间轴 entry with two cards, such as a
linked 碑刻 and a public work attached to the same entry. It opens the first
eligible entry within the initial view and twelve scrolls, then measures two
round trips between its first and second cards. It fails if the Development
runtime has no eligible entry or a swipe fails to change the selected card.

## Compile on a prepared workstation

From the Gradle root `apps/android/ArtVenn`:

```sh
./gradlew --offline --no-scan --no-daemon \
    :app:assembleBenchmarkRelease \
    :macrobenchmark:assembleBenchmarkRelease \
    :baselineprofile:assembleNonMinifiedRelease
```

Full Android validation also compiles these variants. Compilation needs no
phone or emulator.

## Device session

Run everything below on the Owner's acceptance device. Select it with
`ANDROID_SERIAL`. Keep the model, Android version, RAM and the Gradle reports in
the private evidence directory. Device commands can resolve more Gradle
dependencies on first use.

1. Start the Development runtime
   ([docs/development.md](../../docs/development.md)). Map the device loopback
   ports to it:

   ```sh
   adb reverse tcp:3001 tcp:3001   # Backend (Public API)
   adb reverse tcp:3002 tcp:3002   # Admin-origin Development media
   adb reverse tcp:3000 tcp:3000   # Web origin (policy links)
   ```

2. Generate the Baseline Profile from the A1 journeys. `ArtVennProfile.startup`
   is the startup profile. `ArtVennProfile.readingJourneys` covers 发现 in both
   layouts, the feed Viewer, 碑刻 with Detail and 书帖 全部. It leaves 书法模式
   selected.

   ```sh
   ./gradlew --no-configuration-cache --no-scan --no-daemon \
       :app:generateReleaseBaselineProfile
   ```

   Generation needs a compatible device: generally an unrooted Android 13 or
   newer device, or a rooted Android 9 or newer test device. The rules are
   written into the app sources (`saveInSrc`) under
   `app/src/release/generated/baselineProfiles/`. The benchmark build packages
   them. Commit them only from the acceptance-device run. No profile is
   committed before that run.

   When the device appends extras to a successful SAVE_PROFILE broadcast and
   AndroidX cannot read the result, capture the startup and reading journeys
   with the [Android manual profile procedure](https://developer.android.com/topic/performance/baselineprofiles/manually-create-measure).
   Package the captured profile in the benchmark APK, install it with
   ProfileInstaller, and confirm `speed-profile` compilation for
   `com.artvenn.app`. In that case pass
   `-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.compilation.enabled=false`
   to retain the verified compilation. Keep the same journeys, metrics,
   iteration counts and budgets.

3. Measure P1 to P3 with the profile in place, in three invocations in this
   order. The order matters (see above); do not replace them with one
   invocation of the whole suite.

   a. Sign in by hand on the benchmark build with a Development account that
      has works, then run only `ownProfileGridScroll`:

      ```sh
      ./gradlew --no-configuration-cache --no-scan --no-daemon \
          :macrobenchmark:connectedBenchmarkReleaseAndroidTest \
          -Pandroid.testInstrumentationRunnerArguments.class=com.artvenn.macrobenchmark.FrameTimingBenchmarks#ownProfileGridScroll
      ```

   b. Sign out on the benchmark build (退出登录) until the reader is a guest.
      Then run every other journey except `coldStartSignedIn`: the guest P1
      start `coldStartWithCachedDiscover`, the other P2 journeys and P3. The
      guest start fails if an account is still current.

      ```sh
      ./gradlew --no-configuration-cache --no-scan --no-daemon \
          :macrobenchmark:connectedBenchmarkReleaseAndroidTest \
          -Pandroid.testInstrumentationRunnerArguments.notClass=com.artvenn.macrobenchmark.FrameTimingBenchmarks#ownProfileGridScroll,com.artvenn.macrobenchmark.StartupBenchmark#coldStartSignedIn
      ```

   c. Last, the signed-in P1 start. It seeds its own synthetic account and
      leaves no account current:

      ```sh
      ./gradlew --no-configuration-cache --no-scan --no-daemon \
          :macrobenchmark:connectedBenchmarkReleaseAndroidTest \
          -Pandroid.testInstrumentationRunnerArguments.class=com.artvenn.macrobenchmark.StartupBenchmark#coldStartSignedIn
      ```

      Copy each invocation's results before the next one: every run of the
      task writes to the same output directory and can replace what is there.

   For a development run of one class or method, add
   `-Pandroid.testInstrumentationRunnerArguments.class=com.artvenn.macrobenchmark.StartupBenchmark`
   (or `...FrameTimingBenchmarks#viewerPaging`). Measured runs require the
   Baseline Profile (`BaselineProfileMode.Require`). A development run without
   one adds
   `-Pandroid.testInstrumentationRunnerArguments.artvenn.baselineProfile=optional`.
   Its numbers are not evidence. Results are written under
   `macrobenchmark/build/outputs/connected_android_test_additional_output/`.
   Copy them to the private evidence directory and record method and fixture
   only, with no session material or response data.

   Some devices append extras to the ordered ProfileInstaller broadcast result.
   If AndroidX 1.5 cannot parse the result, give the two cold-start runs both
   instrumentation arguments:

   ```sh
   -Pandroid.testInstrumentationRunnerArguments.artvenn.explicitShaderCacheDrop=true
   -Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.dropShaders.enable=false
   ```

   In each iteration the runner then activates the benchmark package without
   opening the product activity, clears the shader cache through the same
   ProfileInstaller operation, and requires result 14 before AndroidX kills
   the process and drops its kernel page cache. Keep the usual profile
   requirement and cold-start timing budgets.

4. Decide blur against the opaque fallback (M30). `ArtVennTheme(glassBlurAllowed
   = …)` is the single switch. The product passes `BuildConfig.GLASS_BLUR_ALLOWED`,
   which is `true` in every variant, so eligible devices blur: API 31 and above,
   not low-RAM, high-contrast text off. Only the benchmark build can be made
   with the fallback, through a Gradle property. Measure the 发现 scroll
   journeys both ways on the same device:

   ```sh
   ./gradlew --no-configuration-cache --no-scan --no-daemon \
       :macrobenchmark:connectedBenchmarkReleaseAndroidTest \
       -Pandroid.testInstrumentationRunnerArguments.class=com.artvenn.macrobenchmark.FrameTimingBenchmarks#discoverCalligraphyModeScroll,com.artvenn.macrobenchmark.FrameTimingBenchmarks#discoverNormalModeScroll
   ./gradlew --no-configuration-cache --no-scan --no-daemon \
       :macrobenchmark:connectedBenchmarkReleaseAndroidTest \
       -Partvenn.benchmarkGlassBlur=false \
       -Pandroid.testInstrumentationRunnerArguments.class=com.artvenn.macrobenchmark.FrameTimingBenchmarks#discoverCalligraphyModeScroll,com.artvenn.macrobenchmark.FrameTimingBenchmarks#discoverNormalModeScroll
   ```

   If blur holds P2, blur stays. If blur misses P2 and the fallback holds it,
   the device class gets the opaque fallback: the product passes
   `glassBlurAllowed = false` there. Record that decision and its evidence. The
   budget stays unchanged. Until a device run decides, eligible devices blur
   and the decision stays open.

P4 and P5 run with the JVM tests (`:app:testDebugUnitTest`); report them from
that run.
