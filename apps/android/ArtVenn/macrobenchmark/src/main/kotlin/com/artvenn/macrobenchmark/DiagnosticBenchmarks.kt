package com.artvenn.macrobenchmark

import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiagnosticBenchmarks {
    @get:Rule
    val benchmark = MacrobenchmarkRule()

    @Test
    fun coldStartup() = benchmark.measureRepeated(
        packageName = APP_PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        iterations = 10,
        startupMode = StartupMode.COLD,
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait()
    }

    // A1 shell journey until slice 14 finalizes the journeys: page the Home feeds (the
    // 发现 list is a placeholder until the Discover slice).
    @Test
    fun shellPagerScroll() = benchmark.measureRepeated(
        packageName = APP_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        setupBlock = {
            pressHome()
            startActivityAndWait()
        },
    ) {
        val pager = checkNotNull(
            device.wait(Until.findObject(By.res(PAGER_ID)), SCREEN_TIMEOUT_MS),
        ) { "The Home feed pager did not appear" }
        check(pager.isScrollable) { "The Home feed pager must page on the benchmark device" }
        pager.setGestureMargin(device.displayWidth / 5)
        pager.scroll(Direction.RIGHT, 0.8f)
        pager.scroll(Direction.LEFT, 0.8f)
    }

    private companion object {
        const val APP_PACKAGE = "com.artvenn.app"
        const val PAGER_ID = "home-pager"
        const val SCREEN_TIMEOUT_MS = 5_000L
    }
}
