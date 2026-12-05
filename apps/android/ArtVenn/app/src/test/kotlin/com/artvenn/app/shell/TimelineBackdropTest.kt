package com.artvenn.app.shell

import androidx.compose.ui.unit.IntSize
import com.artvenn.reading.HomeFeed
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class TimelineBackdropTest {
    @Test
    fun selectsOnlyThePublicTimelineOrCatalogBehindAnEntry() {
        val entry = ShellLayer.TimelineEntry("example")
        assertEquals(
            TimelineBackdropSource.HOME_TIMELINE,
            timelineBackdropSource(ShellState(homeFeed = HomeFeed.TIMELINE, layers = listOf(entry))),
        )
        assertEquals(
            TimelineBackdropSource.CATALOG_DETAIL,
            timelineBackdropSource(ShellState(layers = listOf(ShellLayer.Detail("example"), entry))),
        )
        assertNull(timelineBackdropSource(ShellState(layers = listOf(entry))))
        assertNull(timelineBackdropSource(ShellState(layers = listOf(ShellLayer.WorkDetail("example"), entry))))
        assertNull(timelineBackdropSource(ShellState(homeFeed = HomeFeed.TIMELINE, layers = listOf(entry, ShellLayer.SignIn()))))
    }

    @Test
    fun boundsCaptureInBothOrientations() {
        assertEquals(IntSize(108, 216), timelineCaptureSize(IntSize(108, 216)))
        assertEquals(IntSize(256, 512), timelineCaptureSize(IntSize(1080, 2160)))
        assertEquals(IntSize(512, 256), timelineCaptureSize(IntSize(2160, 1080)))
        assertEquals(IntSize.Zero, timelineCaptureSize(IntSize(100, 0)))
    }
}
