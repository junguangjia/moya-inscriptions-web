package com.artvenn.app.media

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LivePhotoFrameGeometryTest {
    @Test
    fun followsTheContainFrameAndCountsOnlyTheVisibleStillArea() {
        val size = IntSize(200, 200)
        val frame = livePhotoImageFrame(size, 200L, 100L, ImageFraming.Contain)
        assertEquals(Rect(0f, 50f, 200f, 150f), frame)
        assertTrue(isLivePhotoFrameVisible(frame, size, Rect(0f, 0f, 200f, 100f)))
        assertFalse(isLivePhotoFrameVisible(frame, size, Rect(0f, 0f, 200f, 99f)))
    }

    @Test
    fun keepsPlaybackOnASufficientlyVisibleZoomedFrame() {
        val size = IntSize(200, 200)
        val zoomed = Rect(-200f, -200f, 400f, 400f)
        assertTrue(isLivePhotoFrameVisible(zoomed, size, Rect(0f, 2f, 200f, 198f)))
        assertFalse(isLivePhotoFrameVisible(zoomed, size, Rect(110f, 0f, 200f, 200f)))
    }

    @Test
    fun followsTheDeclaredVerticalCrop() {
        val size = IntSize(200, 100)
        assertEquals(Rect(0f, 0f, 200f, 200f), livePhotoImageFrame(size, 100L, 100L, ImageFraming.Cover(0f)))
        assertEquals(Rect(0f, -100f, 200f, 100f), livePhotoImageFrame(size, 100L, 100L, ImageFraming.Cover(1f)))
    }
}
