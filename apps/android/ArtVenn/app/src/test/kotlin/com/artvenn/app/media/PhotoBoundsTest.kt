package com.artvenn.app.media

import com.artvenn.app.profile.CropMath
import com.artvenn.app.profile.OwnHeaders
import com.artvenn.reading.media.CoverGeometry
import com.artvenn.reading.media.CropFrame
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The photo source bounds and the crop geometry (A2b rulings 21, 22 and 24), with profile-cover.ts
 * (`readProfileCoverImage`, `decodeBounded`, the display copy, `canvasIsEmpty`,
 * `canvasLooksBlank`, `canvasHasTransparency`) and react-easy-crop's cover crop as the oracle.
 */
class PhotoBoundsTest {
    @Test
    fun theGuardRefusesMoreThan256MiPixels() {
        assertFalse(PhotoBounds.exceedsGuard(16384, 16384))
        assertTrue(PhotoBounds.exceedsGuard(16384, 16385))
        assertTrue(PhotoBounds.exceedsGuard(40000, 7000))
    }

    @Test
    fun theDecodeIsBoundedTo16MiPixelsAndKeepsTheShape() {
        assertNull("a small photo decodes at full size", PhotoBounds.decodeSize(4000, 3000))
        assertNull(PhotoBounds.decodeSize(4096, 4096))
        val large = PhotoBounds.decodeSize(12000, 9000)!!
        assertEquals(4729, large.width) // floor(12000 · sqrt(16Mi / 108M))
        val pixels = large.width.toLong() * large.height
        assertTrue(pixels <= PhotoBounds.DECODE_PIXELS * 1.05 && pixels >= PhotoBounds.DECODE_PIXELS * 0.8)
        assertTrue(abs(large.width.toDouble() / large.height - 12000.0 / 9000) < PhotoBounds.ASPECT_TOLERANCE)
        val tall = PhotoBounds.decodeSize(3000, 20000)!!
        assertTrue(tall.height > tall.width)
    }

    @Test
    fun theDisplayCopyIsAtMost2048AcrossAndNeverUpscaled() {
        assertEquals(PhotoSize(2048, 1536), PhotoBounds.displaySize(4000, 3000))
        assertEquals(PhotoSize(1152, 2048), PhotoBounds.displaySize(2250, 4000))
        assertEquals(PhotoSize(800, 600), PhotoBounds.displaySize(800, 600))
    }

    @Test
    fun aDecodedShapeThatDriftsIsADecodeError() {
        assertFalse(PhotoBounds.aspectDrifted(4000, 3000, 2000, 1500))
        assertTrue("rotated before resizing", PhotoBounds.aspectDrifted(4000, 3000, 1500, 2000))
    }

    @Test
    fun heicIsOnlyRecognisedToWordTheRefusalAndJpegIsOpaque() {
        assertTrue(PhotoBounds.looksHeic("image/heic", null))
        assertTrue(PhotoBounds.looksHeic("image/heif", null))
        assertTrue(PhotoBounds.looksHeic(null, "IMG_0001.HEIC"))
        assertFalse(PhotoBounds.looksHeic("image/jpeg", "photo.jpg"))
        assertTrue(PhotoBounds.opaque("image/jpeg"))
        assertFalse(PhotoBounds.opaque("image/png"))
    }

    @Test
    fun thePixelChecksFindEmptyBlankAndTransparentCanvases() {
        val clear = 0x00000000
        val opaque = 0xFF336699.toInt()
        val half = 0x80336699.toInt()
        fun rows(fill: (Int, Int) -> Int) = { y: Int, into: IntArray -> for (x in into.indices) into[x] = fill(x, y) }
        assertTrue(PhotoPixels.isEmpty(4, 10, rows { _, _ -> clear }))
        assertFalse(PhotoPixels.isEmpty(4, 10, rows { x, y -> if (x == 3 && y == 9) half else clear }))
        // Blank samples five rows only: a stripe between them still reads as blank.
        assertTrue(PhotoPixels.looksBlank(4, 10, rows { _, y -> if (y == 0) opaque else clear }))
        assertFalse(PhotoPixels.looksBlank(4, 10, rows { _, y -> if (y == 5) opaque else clear }))
        assertFalse(PhotoPixels.hasTransparency(4, 10, rows { _, _ -> opaque }))
        assertTrue(PhotoPixels.hasTransparency(4, 10, rows { x, _ -> if (x == 2) half else opaque }))
    }

    @Test
    fun theCropCoversTheFrameAndReportsItsAreaInPercent() {
        // A 4:3 photo in a square frame: at zoom 1 the photo's height fills the frame.
        val centred = CropMath.area(CropFrame(), 300.0, 300.0, 400.0, 300.0)
        assertEquals(12.5, centred.x, 1e-9)
        assertEquals(0.0, centred.y, 1e-9)
        assertEquals(75.0, centred.width, 1e-9)
        assertEquals(100.0, centred.height, 1e-9)
        // A drag beyond the photo's edge is held at the edge.
        val held = CropMath.clamp(CropFrame(x = 500.0, y = 40.0), 300.0, 300.0, 400.0, 300.0)
        assertEquals(50.0, held.x, 1e-9)
        assertEquals(0.0, held.y, 1e-9)
        assertEquals(0.0, CropMath.area(held, 300.0, 300.0, 400.0, 300.0).x, 1e-9)
        // Zoom 2 halves the area around the centre.
        val zoomed = CropMath.area(CropFrame(zoom = 2.0), 300.0, 300.0, 400.0, 300.0)
        assertEquals(37.5, zoomed.width, 1e-9)
        assertEquals(50.0, zoomed.height, 1e-9)
        assertEquals(25.0, zoomed.y, 1e-9)
    }

    @Test
    fun theMeasuredOwnHeaderKeepsThePanelOffsetsAndTheEdgeControls() {
        val reference = CoverGeometry.PHONE_HEADER
        val same = OwnHeaders.measured(reference.width, reference.height, reference.panelTop)
        assertEquals(reference.avatar.y, same.avatar.y, 1e-9)
        assertEquals(reference.name.y, same.name.y, 1e-9)
        assertEquals(reference.controls, same.controls)
        val wide = OwnHeaders.measured(412.0, 900.0, 500.0)
        assertEquals(596.0, wide.avatar.y, 1e-9)
        assertEquals(356.0, wide.controls[1].x, 1e-9)
        assertEquals(12.0, wide.controls[0].x, 1e-9)
        assertEquals(CoverGeometry.window(412.0 / 900.0), CoverGeometry.guidesFor(wide).window)
    }
}
