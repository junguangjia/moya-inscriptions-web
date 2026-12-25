package com.artvenn.app.shell

import android.app.Activity
import android.app.Application
import android.os.Looper
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class ReadingRefreshRateTest {
    @Test
    fun holdsTheObservedRateAcrossContinuousMotionAndReleasesItAtRest() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().windowFocusChanged(true)
        val window = activity.get().window
        var selectedRate = 120f
        val hint = ReadingRefreshRate(window) { selectedRate }
        val main = shadowOf(Looper.getMainLooper())

        hint.onPostScroll(Offset(0f, -12f), Offset.Zero, NestedScrollSource.UserInput)
        main.idleFor(100, TimeUnit.MILLISECONDS)
        assertEquals(120f, window.attributes.preferredRefreshRate, 0f)

        selectedRate = 60f
        hint.onPostScroll(Offset(0f, -6f), Offset.Zero, NestedScrollSource.SideEffect)
        main.idleFor(200, TimeUnit.MILLISECONDS)
        assertEquals(120f, window.attributes.preferredRefreshRate, 0f)
        main.idleFor(40, TimeUnit.MILLISECONDS)
        assertEquals(0f, window.attributes.preferredRefreshRate, 0f)
        activity.pause().stop().destroy()
    }

    @Test
    fun preservesAnotherWindowPreferenceAndCancelsAPendingHint() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().windowFocusChanged(true)
        val window = activity.get().window
        val hint = ReadingRefreshRate(window) { 120f }
        val main = shadowOf(Looper.getMainLooper())
        window.attributes = window.attributes.apply { preferredRefreshRate = 90f }
        hint.onPostScroll(Offset(0f, -10f), Offset.Zero, NestedScrollSource.UserInput)
        main.idleFor(120, TimeUnit.MILLISECONDS)
        assertEquals(90f, window.attributes.preferredRefreshRate, 0f)

        window.attributes = window.attributes.apply { preferredRefreshRate = 0f }
        hint.onPostScroll(Offset(0f, -10f), Offset.Zero, NestedScrollSource.UserInput)
        hint.release()
        main.idleFor(300, TimeUnit.MILLISECONDS)
        assertEquals(0f, window.attributes.preferredRefreshRate, 0f)
        activity.pause().stop().destroy()
    }

    @Test
    fun keepsTheRateThroughTheDelayedDockExpansion() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().windowFocusChanged(true)
        val window = activity.get().window
        val hint = ReadingRefreshRate(window, durationScale = { 1f }) { 120f }
        val main = shadowOf(Looper.getMainLooper())

        hint.onPostScroll(Offset(0f, -8f), Offset.Zero, NestedScrollSource.SideEffect)
        main.idleFor(100, TimeUnit.MILLISECONDS)
        assertEquals(0f, window.attributes.preferredRefreshRate, 0f)

        hint.onPostScroll(Offset(-8f, 0f), Offset.Zero, NestedScrollSource.UserInput)
        main.idleFor(100, TimeUnit.MILLISECONDS)
        assertEquals(0f, window.attributes.preferredRefreshRate, 0f)

        var dockMinimized = false
        hint.expectsDockSettle = { dockMinimized }
        hint.onPostScroll(Offset(0f, -12f), Offset.Zero, NestedScrollSource.UserInput)
        main.idleFor(100, TimeUnit.MILLISECONDS)
        dockMinimized = true
        hint.onPostScroll(Offset(0f, -6f), Offset.Zero, NestedScrollSource.SideEffect)
        main.idleFor(400, TimeUnit.MILLISECONDS)
        dockMinimized = false
        assertEquals(120f, window.attributes.preferredRefreshRate, 0f)
        main.idleFor(280, TimeUnit.MILLISECONDS)
        assertEquals(120f, window.attributes.preferredRefreshRate, 0f)
        main.idleFor(60, TimeUnit.MILLISECONDS)
        assertEquals(0f, window.attributes.preferredRefreshRate, 0f)
        activity.pause().stop().destroy()
    }

}
