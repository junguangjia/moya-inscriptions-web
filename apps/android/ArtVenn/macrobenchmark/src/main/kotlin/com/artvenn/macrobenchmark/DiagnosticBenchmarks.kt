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

    @Test
    fun diagnosticScroll() = benchmark.measureRepeated(
        packageName = APP_PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        iterations = 5,
        setupBlock = {
            pressHome()
            startActivityAndWait()
        },
    ) {
        val list = checkNotNull(
            device.wait(Until.findObject(By.res(SCROLL_ID)), SCREEN_TIMEOUT_MS),
        ) { "Diagnostic scroll content did not appear" }
        check(list.isScrollable) { "Diagnostic content must scroll on the benchmark device" }
        list.setGestureMargin(device.displayWidth / 5)
        list.scroll(Direction.DOWN, 0.8f)
        list.scroll(Direction.UP, 0.8f)
    }

    private companion object {
        const val APP_PACKAGE = "com.artvenn.app"
        const val SCROLL_ID = "diagnostic-scroll"
        const val SCREEN_TIMEOUT_MS = 5_000L
    }
}
