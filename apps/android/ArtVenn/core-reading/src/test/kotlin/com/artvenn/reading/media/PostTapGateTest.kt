package com.artvenn.reading.media

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The image taps of a post stage, ported from the tap cases of
 * apps/web/features/authors/feed-post-stage.test.tsx ("opens the viewer after the double-tap
 * window on a single tap", "opens the viewer at once from the keyboard", "likes on a double tap
 * with a heart and never opens the viewer", "plays no heart for a reader who cannot like" (the
 * burst is the caller's), "treats a tap that moved the strip as part of the swipe", "ignores the
 * tap that closed the viewer", and the tap part of "resets comments, held snapping and pending
 * scrolling without reviving a tap").
 */
class PostTapGateTest {
    @Test
    fun opensTheViewerAfterTheDoubleTapWindowOnASingleTap() {
        val gate = PostTapGate()
        assertEquals(PostTapResult.PENDING, gate.tap(1000))
        assertEquals(1300L, gate.pendingDeadline)
        assertFalse(gate.takeDue(1299))
        assertTrue(gate.takeDue(1300))
        assertFalse(gate.takeDue(1400))
        assertNull(gate.pendingDeadline)
    }

    @Test
    fun opensTheViewerAtOnceFromAssistiveActivation() {
        val gate = PostTapGate()
        assertEquals(PostTapResult.OPEN_VIEWER_NOW, gate.tap(1000, assistive = true))
        assertNull(gate.pendingDeadline)
        // Assistive activation is never suppressed and never likes.
        gate.viewerClosed(2000)
        assertEquals(PostTapResult.OPEN_VIEWER_NOW, gate.tap(2001, assistive = true))
        gate.tap(3000)
        assertEquals(PostTapResult.OPEN_VIEWER_NOW, gate.tap(3050, assistive = true))
    }

    @Test
    fun likesOnADoubleTapAbsorbsTheBurstAndNeverOpensTheViewer() {
        val gate = PostTapGate()
        assertEquals(PostTapResult.PENDING, gate.tap(1000))
        assertEquals(PostTapResult.DOUBLE_TAP, gate.tap(1100))
        // A third tap of the same burst is still the double tap.
        assertEquals(PostTapResult.ABSORBED, gate.tap(1200))
        assertFalse(gate.takeDue(2000))
        // The absorption window slides with each absorbed tap.
        assertEquals(PostTapResult.ABSORBED, gate.tap(1499))
        assertEquals(PostTapResult.PENDING, gate.tap(1799))
    }

    @Test
    fun aSecondTapAfterTheWindowStartsANewSingleTap() {
        val gate = PostTapGate()
        gate.tap(0)
        assertTrue(gate.takeDue(300))
        assertEquals(PostTapResult.PENDING, gate.tap(310))
    }

    @Test
    fun treatsATapThatMovedTheStripAsPartOfTheSwipe() {
        val gate = PostTapGate()
        gate.tap(0)
        gate.stripMoved(100)
        assertFalse(gate.takeDue(1000))
        assertEquals(PostTapResult.SUPPRESSED, gate.tap(120))
        assertEquals(PostTapResult.SUPPRESSED, gate.tap(599))
        assertEquals(PostTapResult.PENDING, gate.tap(600))
        assertEquals(PostTapGate.TAP_TOLERANCE_PX, 10.0)
    }

    @Test
    fun ignoresTheTapThatClosedTheViewer() {
        val gate = PostTapGate()
        gate.tap(0)
        gate.viewerOpened()
        assertFalse(gate.takeDue(1000))
        gate.viewerClosed(5000)
        assertEquals(PostTapResult.SUPPRESSED, gate.tap(5000))
        assertEquals(PostTapResult.SUPPRESSED, gate.tap(5499))
        assertFalse(gate.takeDue(6000))
        assertEquals(PostTapResult.PENDING, gate.tap(5500))
    }

    @Test
    fun theExitResetRevivesNoTap() {
        val gate = PostTapGate()
        gate.tap(0)
        gate.tap(50)
        gate.reset()
        assertFalse(gate.takeDue(1000))
        // After the reset the burst is over: a tap within 300 ms of the double tap is a new one.
        assertEquals(PostTapResult.PENDING, gate.tap(100))
        gate.cancelPending()
        assertFalse(gate.takeDue(1000))
    }
}
