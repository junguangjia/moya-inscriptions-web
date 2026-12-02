package com.artvenn.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiagnosticProfile {
    @get:Rule
    val baseline = BaselineProfileRule()

    @Test
    fun shellStartup() = baseline.collect(
        packageName = APP_PACKAGE,
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait()
    }

    // A1 shell journey until slice 14 finalizes the journeys: page the Home feeds.
    @Test
    fun shellPagerScroll() = baseline.collect(packageName = APP_PACKAGE) {
        pressHome()
        startActivityAndWait()
        val pager = checkNotNull(
            device.wait(Until.findObject(By.res(PAGER_ID)), SCREEN_TIMEOUT_MS),
        ) { "The Home feed pager did not appear" }
        check(pager.isScrollable) { "The Home feed pager must page on the profile device" }
        pager.setGestureMargin(device.displayWidth / 5)
        pager.scroll(Direction.RIGHT, 0.8f)
    }

    private companion object {
        const val APP_PACKAGE = "com.artvenn.app"
        const val PAGER_ID = "home-pager"
        const val SCREEN_TIMEOUT_MS = 5_000L
    }
}
