package com.artvenn.app.shell

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bar's minimize wiring against product-shell.test.tsx ("minimize + idle"): scroll 6
 * keeps it expanded, 18 minimizes it, it stays minimized 399 ms after the last scroll and
 * expands at 400 ms.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NavigationMinimizerTest {
    private val scope = TestScope()
    private val minimizer = NavigationMinimizer(scope, { 2f }) { scope.testScheduler.currentTime }
        .apply { attach("home:discover") }

    /** A finger drag that scrolls the content down by [dp] (nested scroll deltas are negative). */
    private fun scrollDown(dp: Float) {
        minimizer.connection.onPostScroll(Offset(0f, -dp * 2f), Offset.Zero, NestedScrollSource.UserInput)
    }

    @Test
    fun minimizesAfterIntentAndExpandsWhenIdle() {
        scrollDown(6f)
        assertFalse(minimizer.minimized)
        scrollDown(12f)
        assertTrue(minimizer.minimized)
        scope.advanceTimeBy(399)
        scope.runCurrent()
        assertTrue(minimizer.minimized)
        scope.advanceTimeBy(1)
        scope.runCurrent()
        assertFalse(minimizer.minimized)
    }

    @Test
    fun ongoingScrollExtendsTheDeadlineWithTheSameIdleJob() {
        scrollDown(30f)
        scope.runCurrent()
        val idle = scope.coroutineContext.job.children.single()
        repeat(5) {
            scope.advanceTimeBy(110)
            scrollDown(4f)
            scope.runCurrent()
            assertSame(idle, scope.coroutineContext.job.children.single())
        }
        scope.advanceTimeBy(399)
        scope.runCurrent()
        assertTrue(minimizer.minimized)
        scope.advanceTimeBy(1)
        scope.runCurrent()
        assertFalse(minimizer.minimized)
    }

    @Test
    fun scrollLeftOverTowardsTheTopExpands() {
        scrollDown(30f)
        assertTrue(minimizer.minimized)
        minimizer.connection.onPostScroll(Offset.Zero, Offset(0f, 10f), NestedScrollSource.UserInput)
        assertFalse(minimizer.minimized)
    }

    @Test
    fun staysExpandedWhileDisabledByALayer() {
        minimizer.enabled = false
        scrollDown(40f)
        assertFalse(minimizer.minimized)
    }

    @Test
    fun eachScrollOwnerKeepsItsPosition() {
        scrollDown(100f)
        minimizer.expand()
        minimizer.attach("home:inscriptions")
        // A fresh owner starts at its top: a small scroll stays within the top band.
        scrollDown(5f)
        assertFalse(minimizer.minimized)
        minimizer.attach("home:discover")
        // Back on 发现 (at 100 dp), 12 dp more is a downward intent that minimizes.
        scrollDown(12f)
        assertTrue(minimizer.minimized)
    }

    @Test
    fun aTapOnTheMinimizedCapsuleExpands() {
        scrollDown(30f)
        assertTrue(minimizer.minimized)
        minimizer.expand()
        assertFalse(minimizer.minimized)
    }
}
