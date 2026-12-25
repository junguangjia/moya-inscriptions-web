package com.artvenn.macrobenchmark

import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.benchmark.macro.MacrobenchmarkScope
import com.artvenn.journeys.APP_PACKAGE
import com.artvenn.journeys.dropBenchmarkShaderCache
import com.artvenn.journeys.requireGuestReader
import com.artvenn.journeys.seedSignedInAccount
import com.artvenn.journeys.waitForDiscoverContent
import com.artvenn.journeys.waitForDiscoverFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * P1 cold start (r5 Part 7, M01): the median `timeToFullDisplayMs` of 10 cold starts with cached 发现
 * content present. The app reports fully drawn in the frame that first shows the cached cards. Before
 * the first measured start, one normal launch against the Development runtime fills the cache (the
 * stored 发现 cards); the process is then killed so every measured start is cold.
 *
 * A2b r7 criterion 5 re-measures P1 on the signed-in cold start ([coldStartSignedIn]): before each
 * measured start the benchmark build's seeding hook stores a synthetic current account with the
 * guest's cached cards, so the first frame reads the stored account and its public profile and shows
 * its cached cards. The Backend refuses the synthetic credential after the first frame (the app
 * becomes a guest, ruling 3), which is why every iteration seeds again.
 *
 * [coldStartWithCachedDiscover] is the guest start: before its warm-up launch it checks that no account
 * is current and fails otherwise, so a device left signed in (for `ownProfileGridScroll`) never yields a
 * signed-in number under the guest name. PERFORMANCE.md fixes the order of the device runs.
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private var cacheWarmed = false

    private val explicitShaderCacheDrop: Boolean
        get() {
            val arguments = InstrumentationRegistry.getArguments()
            val explicit = arguments.getString("artvenn.explicitShaderCacheDrop") == "true"
            check(explicit || arguments.getString("androidx.benchmark.dropShaders.enable") != "false") {
                "Cold start requires a verified shader cache drop"
            }
            check(!explicit || arguments.getString("androidx.benchmark.dropShaders.enable") == "false") {
                "The explicit shader cache drop should run in place of AndroidX's drop"
            }
            return explicit
        }

    /** The guest cold start (A1 P1 gate): no current account, the guest's cached 发现 cards. */
    @Test
    fun coldStartWithCachedDiscover() = measureColdStart(beforeWarmUp = { requireGuestReader() }) { pressHome() }

    /** The signed-in cold start: a stored (synthetic) current account with cached 发现 cards. */
    @Test
    fun coldStartSignedIn() = measureColdStart {
        pressHome()
        // A previous rejection can leave a guest session in the application graph.
        // Seed in a fresh process. Cold startup kills that process again before timing.
        killProcess()
        seedSignedInAccount()
    }

    private fun measureColdStart(
        beforeWarmUp: MacrobenchmarkScope.() -> Unit = {},
        setup: MacrobenchmarkScope.() -> Unit,
    ) = benchmark.measureRepeated(
        packageName = APP_PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = measuredCompilation,
        iterations = 10,
        startupMode = StartupMode.COLD,
        setupBlock = {
            if (!cacheWarmed) {
                beforeWarmUp()
                startActivityAndWait()
                waitForDiscoverContent()
                // Leave time for the stored cards to be written off the main thread.
                device.waitForIdle()
                Thread.sleep(SNAPSHOT_SETTLE_MS)
                killProcess()
                dropKernelPageCache()
                cacheWarmed = true
            }
            setup()
            if (explicitShaderCacheDrop) dropBenchmarkShaderCache()
        },
    ) {
        startActivityAndWait()
        waitForDiscoverFrame()
    }

    private companion object {
        const val SNAPSHOT_SETTLE_MS = 2_000L
    }
}
