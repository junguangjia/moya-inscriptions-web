package com.artvenn.app.viewer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The `n / N` counter's visibility against catalog-viewer.tsx `revealPager` (M25): hidden on open,
 * shown while paging, hidden 2000 ms after the last paging movement, each movement restarting
 * the timer.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ViewerCounterRevealTest {
    private val scope = TestScope()
    private val counter = ViewerCounterReveal(scope)

    private fun advance(ms: Long) {
        scope.advanceTimeBy(ms)
        scope.runCurrent()
    }

    @Test
    fun showsWhilePagingAndHidesTwoSecondsAfterTheLastMovement() {
        assertFalse(counter.visible)
        counter.reveal(scrolling = true)
        assertTrue(counter.visible)
        // A long drag keeps it shown.
        advance(5_000)
        assertTrue(counter.visible)
        counter.reveal(scrolling = false)
        advance(1_999)
        assertTrue(counter.visible)
        advance(1)
        assertFalse(counter.visible)
    }

    @Test
    fun eachMovementRestartsTheTimer() {
        counter.reveal(scrolling = false)
        advance(1_500)
        counter.reveal(scrolling = false)
        advance(1_500)
        assertTrue(counter.visible)
        advance(500)
        assertFalse(counter.visible)
    }
}
