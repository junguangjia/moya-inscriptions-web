package com.artvenn.reading.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The bounded fan layout and hit testing, ported from
 * apps/web/features/quick-actions/quick-action-layout.test.ts (all cases), and the gesture timing
 * from the timing cases of apps/web/features/quick-actions/quick-action-card-action.test.tsx.
 */
class QuickActionsTest {
    /** `Number(value.toFixed(6))`. */
    private fun rounded(value: Double) = String.format(java.util.Locale.ROOT, "%.6f", value).toDouble()

    // "keeps targets visible and selectable in a %sx visual viewport" (3 and 5).
    @Test
    fun keepsTargetsVisibleAndSelectableInAZoomedVisualViewport() {
        for (scale in listOf(3.0, 5.0)) {
            val viewport = QuickActionViewport(width = 390 / scale, height = 844 / scale, scale = scale, offsetLeft = 50.0, offsetTop = 80.0)
            val layout = QuickActionGeometry.layout(QuickActionPoint(50 + viewport.width / 2, 80 + viewport.height / 2), viewport)
            for (position in layout.positions) {
                assertTrue(position.x - layout.hitRadius >= 50 + 16 / scale)
                assertTrue(position.x + layout.hitRadius <= 50 + viewport.width - 16 / scale)
                assertTrue(position.y - layout.hitRadius >= 80 + 16 / scale)
                assertTrue(position.y + layout.hitRadius <= 80 + viewport.height - 16 / scale)
                for (previous in layout.positions) {
                    assertEquals(position.action, QuickActionGeometry.candidate(QuickActionPoint(position.x, position.y), layout, previous.action))
                }
            }
            assertEquals(32.0, layout.hitRadius * scale)
        }
    }

    private val sizes = listOf(390.0 to 844.0, 834.0 to 1194.0, 1194.0 to 834.0, 1280.0 to 720.0)
    private val insets = QuickActionInsets(top = 44.0, right = 20.0, bottom = 34.0, left = 20.0)

    // "keeps all hit targets within safe visual bounds at {width}x{height}" (four sizes).
    @Test
    fun keepsAllHitTargetsWithinSafeVisualBounds() {
        for ((width, height) in sizes) {
            val viewport = QuickActionViewport(width, height, offsetLeft = 30.0, offsetTop = 50.0, insets = insets)
            for (x in listOf(31.0, 30 + width / 2, 29 + width)) {
                for (y in listOf(51.0, 50 + height / 2, 49 + height)) {
                    val layout = QuickActionGeometry.layout(QuickActionPoint(x, y), viewport)
                    assertEquals(listOf(QuickAction.LIKE, QuickAction.FAVORITE, QuickAction.SHARE), layout.positions.map { it.action })
                    for (p in layout.positions) {
                        assertTrue(p.x - 32 >= 50, "left at ${width}x$height ($x, $y)")
                        assertTrue(p.y - 32 >= 94, "top at ${width}x$height ($x, $y)")
                        assertTrue(p.x + 32 <= 30 + width - 20, "right at ${width}x$height ($x, $y)")
                        assertTrue(p.y + 32 <= 50 + height - 34, "bottom at ${width}x$height ($x, $y)")
                        val point = QuickActionPoint(p.x, p.y)
                        assertEquals(p.action, QuickActionGeometry.candidate(point, layout, null))
                        for (previous in layout.positions) {
                            assertEquals(p.action, QuickActionGeometry.candidate(point, layout, previous.action))
                        }
                    }
                }
            }
        }
    }

    // "keeps safe insets and hit geometry at {width}x{height}, %sx" (four sizes, 3 and 5).
    @Test
    fun keepsSafeInsetsAndHitGeometryWhenZoomed() {
        for ((width, height) in sizes) {
            for (scale in listOf(3.0, 5.0)) {
                val viewport = QuickActionViewport(width / scale, height / scale, scale, offsetLeft = 30.0, offsetTop = 50.0, insets = insets)
                for (px in listOf(1.0, width / 2, width - 1)) {
                    for (py in listOf(1.0, height / 2, height - 1)) {
                        val layout = QuickActionGeometry.layout(QuickActionPoint(30 + px / scale, 50 + py / scale), viewport)
                        for (position in layout.positions) {
                            assertTrue(rounded((position.x - 30 - layout.hitRadius) * scale) >= 20)
                            assertTrue(rounded((position.x - 30 + layout.hitRadius) * scale) <= width - 20)
                            assertTrue(rounded((position.y - 50 - layout.hitRadius) * scale) >= 44)
                            assertTrue(rounded((position.y - 50 + layout.hitRadius) * scale) <= height - 34)
                            for (previous in layout.positions) {
                                assertEquals(
                                    position.action,
                                    QuickActionGeometry.candidate(QuickActionPoint(position.x, position.y), layout, previous.action),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // "prioritizes the 24px center and retains an existing candidate within hysteresis".
    @Test
    fun prioritizesTheCenterAndRetainsAnExistingCandidateWithinHysteresis() {
        val layout = QuickActionGeometry.layout(QuickActionPoint(195.0, 500.0), QuickActionViewport(390.0, 844.0))
        val favorite = layout.positions[1]
        assertNull(QuickActionGeometry.candidate(QuickActionPoint(219.0, 500.0), layout, QuickAction.FAVORITE))
        assertEquals(QuickAction.FAVORITE, QuickActionGeometry.candidate(QuickActionPoint(favorite.x + 39, favorite.y), layout, QuickAction.FAVORITE))
        assertNull(QuickActionGeometry.candidate(QuickActionPoint(0.0, 0.0), layout, QuickAction.FAVORITE))
        // Without a current candidate, 39 from a target is beyond the 32 hit radius; with it, inside 32 + 10.
        assertNull(QuickActionGeometry.candidate(QuickActionPoint(favorite.x, favorite.y - 39), layout, null))
        assertEquals(QuickAction.FAVORITE, QuickActionGeometry.candidate(QuickActionPoint(favorite.x, favorite.y - 39), layout, QuickAction.FAVORITE))
        assertNull(QuickActionGeometry.candidate(QuickActionPoint(favorite.x, favorite.y - 43), layout, QuickAction.FAVORITE))
        assertEquals(QuickAction.FAVORITE, QuickActionGeometry.candidate(QuickActionPoint(favorite.x, favorite.y - 32), layout, null))
    }

    @Test
    fun prefersTheFanAboveInTheLowerHalfAndBelowOtherwise() {
        val viewport = QuickActionViewport(390.0, 844.0)
        assertEquals(QuickActionFan.ABOVE, QuickActionGeometry.layout(QuickActionPoint(195.0, 500.0), viewport).fan)
        assertEquals(QuickActionFan.BELOW, QuickActionGeometry.layout(QuickActionPoint(195.0, 300.0), viewport).fan)
        val above = QuickActionGeometry.layout(QuickActionPoint(195.0, 500.0), viewport)
        assertEquals(listOf(139.0 to 432.0, 195.0 to 418.0, 251.0 to 432.0), above.positions.map { it.x to it.y })
        // A corner press takes a corner fan and translates it whole.
        val corner = QuickActionGeometry.layout(QuickActionPoint(20.0, 20.0), viewport)
        assertEquals(QuickActionFan.LOWER_RIGHT, corner.fan)
        assertTrue(corner.positions.all { it.x - 32 >= 16 && it.y - 32 >= 16 })
    }

    private val viewport = QuickActionViewport(390.0, 844.0)
    private val layoutFor = { anchor: QuickActionPoint -> QuickActionGeometry.layout(anchor, viewport) }
    private val press = QuickActionPoint(180.0, 400.0)

    // "opens at 400ms, never 399ms" (with the holding feedback from 220 ms).
    @Test
    fun opensAt400MsNever399AndHoldsFrom220() {
        val gesture = QuickActionGesture()
        gesture.press(press, atMillis = 1000)
        assertEquals(1220L, gesture.nextDeadline)
        assertEquals(QuickActionPhase.PRESSED, gesture.advance(1219, layoutFor))
        assertEquals(QuickActionPhase.HOLDING, gesture.advance(1220, layoutFor))
        assertEquals(1400L, gesture.nextDeadline)
        assertEquals(QuickActionPhase.HOLDING, gesture.advance(1399, layoutFor))
        assertNull(gesture.layout)
        assertEquals(QuickActionPhase.MENU_OPEN, gesture.advance(1400, layoutFor))
        assertNotNull(gesture.layout)
        assertNull(gesture.nextDeadline)
        assertEquals(QuickActionTiming.LONG_PRESS_MS, 400L)
        assertEquals(QuickActionTiming.HOLDING_FEEDBACK_MS, 220L)
        assertEquals(QuickActionTiming.MOVEMENT_TOLERANCE, 10.0)
    }

    // "keeps short taps and cancels movement beyond the 10px tolerance".
    @Test
    fun keepsShortTapsAndCancelsMovementBeyondTheTolerance() {
        val gesture = QuickActionGesture()
        gesture.press(press, 0)
        assertEquals(QuickActionRelease.Tap, gesture.release(press))
        gesture.press(press, 0)
        gesture.move(QuickActionPoint(190.0, 400.0))
        assertEquals(QuickActionPhase.PRESSED, gesture.phase)
        gesture.move(QuickActionPoint(191.0, 400.0))
        assertEquals(QuickActionPhase.IDLE, gesture.phase)
        assertEquals(QuickActionPhase.IDLE, gesture.advance(400, layoutFor))
        assertEquals(QuickActionRelease.None, gesture.release(QuickActionPoint(191.0, 400.0)))
    }

    // "commits %s once on release, not on candidate selection" (like, favorite and share).
    @Test
    fun commitsOnceOnReleaseNotOnCandidateSelection() {
        for (action in QuickAction.entries) {
            val gesture = QuickActionGesture()
            gesture.press(press, 0)
            gesture.advance(400, layoutFor)
            val target = gesture.layout!!.positions.first { it.action == action }
            val point = QuickActionPoint(target.x, target.y)
            assertEquals(action, gesture.move(point))
            assertEquals(action, gesture.candidate)
            assertEquals(QuickActionRelease.Act(action), gesture.release(point))
            assertEquals(QuickActionRelease.None, gesture.release(point))
            assertEquals(QuickActionPhase.IDLE, gesture.phase)
            assertNull(gesture.layout)
        }
    }

    // "cancels release in center/outside".
    @Test
    fun cancelsAReleaseInTheCentreOrOutside() {
        for (release in listOf(press, QuickActionPoint(0.0, 0.0))) {
            val gesture = QuickActionGesture()
            gesture.press(press, 0)
            gesture.advance(400, layoutFor)
            val favorite = gesture.layout!!.positions[1]
            gesture.move(QuickActionPoint(favorite.x, favorite.y))
            assertEquals(QuickActionRelease.None, gesture.release(release))
            assertEquals(QuickActionPhase.IDLE, gesture.phase)
        }
    }

    // "cancels %s at {200, 450}ms" and "cleans %s at {200, 450}ms": every interruption is a cancel.
    @Test
    fun cancelsAndCleansAt200And450Ms() {
        for (time in listOf(200L, 450L)) {
            val gesture = QuickActionGesture()
            gesture.press(press, 0)
            gesture.advance(time, layoutFor)
            gesture.cancel()
            assertEquals(QuickActionPhase.IDLE, gesture.advance(time + 400, layoutFor))
            assertNull(gesture.nextDeadline)
            assertNull(gesture.layout)
            assertEquals(QuickActionRelease.None, gesture.release(press))
        }
    }

    @Test
    fun aNewPressDropsTheEarlierSession() {
        val gesture = QuickActionGesture()
        gesture.press(press, 0)
        gesture.advance(400, layoutFor)
        gesture.press(QuickActionPoint(100.0, 100.0), 1000)
        assertEquals(QuickActionPhase.PRESSED, gesture.phase)
        assertNull(gesture.layout)
        // The tolerance follows the visual zoom: 10 / 2 at scale 2.
        gesture.press(press, 2000, scale = 2.0)
        gesture.move(QuickActionPoint(185.5, 400.0))
        assertEquals(QuickActionPhase.IDLE, gesture.phase)
    }
}
