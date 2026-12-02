package com.artvenn.macrobenchmark

import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.artvenn.journeys.APP_PACKAGE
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
 */
@RunWith(AndroidJUnit4::class)
class StartupBenchmark {
    @get:Rule
    val benchmark = MacrobenchmarkRule()

    private var cacheWarmed = false

    @Test
    fun coldStartWithCachedDiscover() = benchmark.measureRepeated(
        packageName = APP_PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = measuredCompilation,
        iterations = 10,
        startupMode = StartupMode.COLD,
        setupBlock = {
            if (!cacheWarmed) {
                startActivityAndWait()
                waitForDiscoverContent()
                // Leave time for the stored cards to be written off the main thread.
                device.waitForIdle()
                Thread.sleep(SNAPSHOT_SETTLE_MS)
                killProcess()
                dropKernelPageCache()
                cacheWarmed = true
            }
            pressHome()
        },
    ) {
        startActivityAndWait()
        waitForDiscoverFrame()
    }

    private companion object {
        const val SNAPSHOT_SETTLE_MS = 2_000L
    }
}
