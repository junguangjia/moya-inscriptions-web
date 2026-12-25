package com.artvenn.reading.media

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Crop geometry, ported from the "cover geometry" cases of
 * apps/web/features/authors/profile-cover.test.ts, the zoom cases of
 * apps/web/features/authors/crop-gestures.test.tsx, and the crop-mapping cases of
 * apps/web/features/authors/avatar-image.test.ts.
 */
class CropGeometryTest {
    private fun close(expected: Double, actual: Double) =
        assertTrue(abs(expected - actual) < 0.0005, "expected $expected, was $actual")

    @Test
    fun showsACentredFullHeightStripOnPortraitPhones() {
        val window = CoverGeometry.window(390.0 / 844.0)
        close(390.0 / 844.0 / CoverGeometry.ASPECT, window.width)
        close((1 - window.width) / 2, window.x)
        assertEquals(0.0, window.y)
        assertEquals(1.0, window.height)
    }

    @Test
    fun showsTheFullWidthFromTheTopOnWideDesktops() {
        val window = CoverGeometry.window(1366.0 / 657.0)
        close(CoverGeometry.ASPECT / (1366.0 / 657.0), window.height)
        assertEquals(0.0, window.x)
        assertEquals(0.0, window.y)
        assertEquals(1.0, window.width)
        assertEquals(CoverRect(0.0, 0.0, 1.0, 1.0), CoverGeometry.window(CoverGeometry.ASPECT))
        assertEquals(CoverRect(0.0, 0.0, 1.0, 1.0), CoverGeometry.window(0.0))
        assertEquals(CoverRect(0.0, 0.0, 1.0, 1.0), CoverGeometry.window(Double.NaN))
    }

    private class Measured(val width: Double, val height: Double, val panelTop: Double, val controls: List<PixelRect>)

    private fun phoneControls(right: Double) = listOf(
        PixelRect(12.0, 4.0, 44.0, 44.0),
        PixelRect(right, 4.0, 44.0, 44.0),
        PixelRect(right, 56.0, 44.0, 44.0),
    )

    private val desktopControls = listOf(PixelRect(904.0, 56.0, 44.0, 44.0))
    private val narrowDesktopControls = listOf(
        PixelRect(-20.0, 4.0, 44.0, 44.0),
        PixelRect(936.0, 4.0, 44.0, 44.0),
        PixelRect(904.0, 56.0, 44.0, 44.0),
    )

    // The measured covers of the Web test: portrait phones from 360 px and tablets with empty,
    // one- and three-line bios; desktop windows from 1024×768 and 1366×657.
    private val measured = listOf(
        Measured(360.0, 640.0, 304.0, phoneControls(304.0)),
        Measured(360.0, 648.8, 282.4, phoneControls(304.0)),
        Measured(360.0, 716.0, 282.4, phoneControls(304.0)),
        Measured(375.0, 667.0, 331.0, phoneControls(319.0)),
        Measured(375.0, 667.0, 300.6, phoneControls(319.0)),
        Measured(375.0, 725.7, 292.1, phoneControls(319.0)),
        Measured(390.0, 844.0, 508.0, phoneControls(334.0)),
        Measured(390.0, 844.0, 477.6, phoneControls(334.0)),
        Measured(390.0, 844.0, 410.4, phoneControls(334.0)),
        Measured(393.0, 852.0, 516.0, phoneControls(337.0)),
        Measured(393.0, 852.0, 485.6, phoneControls(337.0)),
        Measured(393.0, 852.0, 418.4, phoneControls(337.0)),
        Measured(430.0, 932.0, 596.0, phoneControls(374.0)),
        Measured(430.0, 932.0, 565.6, phoneControls(374.0)),
        Measured(430.0, 932.0, 498.4, phoneControls(374.0)),
        Measured(768.0, 1024.0, 688.0, phoneControls(712.0)),
        Measured(768.0, 1024.0, 657.6, phoneControls(712.0)),
        Measured(768.0, 1024.0, 612.8, phoneControls(712.0)),
        Measured(960.0, 768.0, 432.0, narrowDesktopControls),
        Measured(960.0, 768.0, 401.6, narrowDesktopControls),
        Measured(960.0, 800.0, 464.0, desktopControls),
        Measured(960.0, 800.0, 433.6, desktopControls),
        Measured(960.0, 657.0, 321.0, desktopControls),
        Measured(960.0, 657.0, 290.6, desktopControls),
        Measured(960.0, 900.0, 564.0, desktopControls),
        Measured(960.0, 900.0, 533.6, desktopControls),
        Measured(960.0, 1080.0, 744.0, desktopControls),
        Measured(960.0, 1080.0, 713.6, desktopControls),
    )

    @Test
    fun keepsTheSafeAreaVisibleClearOfEveryControlAndAboveTheIdentityPanel() {
        val safe = CoverGeometry.SAFE_RECT
        assertEquals(CoverRect(0.34, 0.16, 0.32, 0.23), safe)
        for (m in measured) {
            val guides = CoverGeometry.guidesFor(
                CoverGeometry.PHONE_HEADER.copy(width = m.width, height = m.height, panelTop = m.panelTop, controls = m.controls),
            )
            val window = guides.window
            val label = "${m.width}x${m.height} panel ${m.panelTop}"
            assertTrue(safe.x >= window.x, label)
            assertTrue(safe.x + safe.width <= window.x + window.width, label)
            assertTrue(safe.y + safe.height <= window.y + guides.panelTop * window.height, label)
            for (control in guides.controls) {
                val left = window.x + control.x * window.width
                val top = window.y + control.y * window.height
                val right = left + control.width * window.width
                val bottom = top + control.height * window.height
                assertTrue(
                    right <= safe.x || left >= safe.x + safe.width || bottom <= safe.y || top >= safe.y + safe.height,
                    label,
                )
            }
        }
    }

    @Test
    fun reportsTheMeasuredHeaderAsFractionsOfItself() {
        val phone = CoverGeometry.guidesFor(CoverGeometry.PHONE_HEADER)
        close(477.6 / 844, phone.panelTop)
        close(16.0 / 390, phone.avatar.x)
        close(573.6 / 844, phone.avatar.y)
        close(80.0 / 390, phone.avatar.width)
        close(80.0 / 844, phone.avatar.height)
        close(108.0 / 390, phone.name.x)
        close(587.7 / 844, phone.name.y)
        close(24.0 / 390, phone.name.size)
        assertEquals(3, phone.controls.size)
        close(334.0 / 390, phone.controls[2].x)
        close(56.0 / 844, phone.controls[2].y)
        val desktop = CoverGeometry.guidesFor(CoverGeometry.DESKTOP_HEADER)
        close(32.0 / 960, desktop.name.size)
        assertEquals(CoverDevice.PHONE, CoverGeometry.deviceForWidth(390.0))
        assertEquals(CoverDevice.PHONE, CoverGeometry.deviceForWidth(767.9))
        assertEquals(CoverDevice.DESKTOP, CoverGeometry.deviceForWidth(768.0))
        assertEquals(CoverGeometry.PHONE_HEADER, CoverGeometry.referenceHeader(CoverDevice.PHONE))
        assertEquals(960.0 to 800.0, CoverGeometry.referenceHeader(CoverDevice.DESKTOP).let { it.width to it.height })
        // The phone reference window is about x 0.327 to 0.673 of the master.
        close(0.3268, phone.window.x)
        close(0.6732, phone.window.x + phone.window.width)
    }

    @Test
    fun flagsLowResolutionAndToleratesSubPixelReReports() {
        val area = CropArea(10.0, 0.0, 25.0, 50.0)
        assertTrue(CoverGeometry.isLowResolution(area, 4000.0))
        assertFalse(CoverGeometry.isLowResolution(area, 4096.0))
        assertTrue(CoverGeometry.sameArea(area, area.copy(x = 10.02), 4000.0, 3000.0))
        assertFalse(CoverGeometry.sameArea(area, area.copy(x = 10.1), 4000.0, 3000.0))
        // ±1 source pixel on each edge, vertical edges against the height.
        assertTrue(CoverGeometry.sameArea(area, area.copy(height = 50.03), 4000.0, 3000.0))
        assertFalse(CoverGeometry.sameArea(area, area.copy(height = 50.04), 4000.0, 3000.0))
    }

    // exportProfileCover's source rectangle ("exports the widest rung …": 400, 600, 2000, 1500).
    @Test
    fun mapsTheCoverCropOntoTheBoundedSource() {
        assertEquals(SourceRect(400.0, 600.0, 2000.0, 1500.0), CoverGeometry.sourceRect(CropArea(10.0, 20.0, 50.0, 50.0), 4000.0, 3000.0))
        assertNull(CoverGeometry.sourceRect(CropArea(100.0, 0.0, 10.0, 10.0), 4000.0, 3000.0))
        assertNull(CoverGeometry.sourceRect(CropArea(Double.NaN, 0.0, 10.0, 10.0), 4000.0, 3000.0))
    }

    // avatar-image.test.ts: "maps the percent crop onto the bounded pixels as a 512px PNG".
    @Test
    fun mapsThePercentAvatarCropOntoTheBoundedPixels() {
        assertEquals(SourceRect(400.0, 600.0, 1200.0, 1200.0), AvatarCrop.sourceRect(CropArea(10.0, 20.0, 30.0, 40.0), 4000.0, 3000.0))
        assertEquals(512, AvatarCrop.EXPORT_SIZE)
    }

    // avatar-image.test.ts: "clamps rounding at the photo's edge and refuses a crop that is not ready".
    @Test
    fun clampsRoundingAtTheEdgeAndRefusesACropThatIsNotReady() {
        assertEquals(SourceRect(0.0, 0.0, 3000.0, 3000.0), AvatarCrop.sourceRect(CropArea(-0.01, 0.0, 75.0, 100.0), 4000.0, 3000.0))
        assertNull(AvatarCrop.sourceRect(CropArea(90.0, 0.0, 30.0, 40.0), 4000.0, 3000.0))
        assertNull(AvatarCrop.sourceRect(CropArea(0.0, 0.0, 50.0, 10.0), 4000.0, 3000.0))
        assertNull(AvatarCrop.sourceRect(CropArea(Double.NaN, 0.0, 0.0, 0.0), 4000.0, 3000.0))
        assertNull(AvatarCrop.sourceRect(CropArea(0.0, 0.0, 10.0, 10.0), 0.0, 3000.0))
        // One pixel plus one percent of tolerance for the cropper's rounding.
        // 1000 × 1011 px: 11 ≤ 1 + 10.11.
        val within = AvatarCrop.sourceRect(CropArea(0.0, 0.0, 25.0, 33.7), 4000.0, 3000.0)
        assertEquals(1000.0, within?.width)
        // 1000 × 1012.5 px: 12.5 > 1 + 10.125.
        assertNull(AvatarCrop.sourceRect(CropArea(0.0, 0.0, 25.0, 33.75), 4000.0, 3000.0))
    }

    // crop-gestures.test.tsx: "zooms with + − on the photo only, within 1–3, and 0 restores".
    @Test
    fun zoomsWithinOneToThreeAndZeroRestores() {
        var frame = CropFrame()
        frame = frame.key(CropKey.ZOOM_IN)
        close(1.1, frame.zoom)
        repeat(30) { frame = frame.key(CropKey.ZOOM_IN) }
        assertEquals(CropFrame.MAX_ZOOM, frame.zoom)
        assertTrue(frame.showsMaxZoomNote)
        frame = frame.key(CropKey.RESET)
        assertEquals(1.0, frame.zoom)
        assertTrue(frame.isPristine)
        assertFalse(frame.showsMaxZoomNote)
        repeat(5) { frame = frame.key(CropKey.ZOOM_OUT) }
        assertEquals(1.0, frame.zoom)
        assertFalse(frame.movedTo(8.0, 0.0).isPristine)
        assertEquals(8.0, CropFrame.KEYBOARD_STEP_PX)
    }

    // "takes only layout re-reports while saving" and "takes nothing while frozen".
    @Test
    fun takesOnlyLayoutReReportsWhileBlocked() {
        val frame = CropFrame()
        assertEquals(frame, frame.key(CropKey.ZOOM_IN, blocked = true))
        assertEquals(frame, frame.movedTo(10.0, 10.0, blocked = true))
        val moved = frame.movedTo(10.0, 10.0).zoomedTo(2.0)
        assertEquals(moved, moved.reset(blocked = true))
        assertEquals(1.4, frame.reported(0.0, 0.0, 1.4).zoom)
        // A new photo or frame restarts even while blocked.
        assertTrue(moved.restarted().isPristine)
    }

    // "zooms as far as the caller allows, and no further".
    @Test
    fun zoomsAsFarAsTheCallerAllows() {
        var frame = CropFrame(maxZoom = 5.0)
        repeat(60) { frame = frame.key(CropKey.ZOOM_IN) }
        assertEquals(5.0, frame.zoom)
        assertTrue(frame.showsMaxZoomNote)
        assertEquals(CropFrame.MAX_ZOOM, CropFrame().maxZoom)
        assertEquals(3.0, CropFrame().zoomedTo(9.0).zoom)
        assertEquals(1.0, CropFrame().zoomedTo(0.2).zoom)
    }
}
