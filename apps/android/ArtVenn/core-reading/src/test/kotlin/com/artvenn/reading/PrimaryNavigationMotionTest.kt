package com.artvenn.reading

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Ported from apps/web/features/shell/primary-navigation-motion.test.ts. The Web's visual
 * viewport inset helpers have no Android counterpart (the bar follows the IME and
 * navigation insets through Compose), so their case is not ported.
 */
class PrimaryNavigationMotionTest {
    private fun PrimaryNavigationScrollState.to(top: Float) = PrimaryNavigationMotion.resolve(this, top)

    @Test
    fun accumulatesDownwardIntentTo12BeforeMinimizing() {
        var state = PrimaryNavigationMotion.create(100f)
        state = state.to(106f)
        assertFalse(state.minimized)
        state = state.to(111f)
        assertFalse(state.minimized)
        state = state.to(112f)
        assertTrue(state.minimized)
    }

    @Test
    fun uses24UpwardHysteresisAndAlwaysExpandsNearTheTop() {
        var state = PrimaryNavigationMotion.create(200f, minimized = true)
        state = state.to(188f)
        assertTrue(state.minimized)
        state = state.to(176f)
        assertFalse(state.minimized)

        state = PrimaryNavigationMotion.create(20f, minimized = true)
        assertFalse(state.to(8f).minimized)
    }

    @Test
    fun resetsIntentWhenScrollDirectionChanges() {
        var state = PrimaryNavigationMotion.create(100f)
        state = state.to(108f)
        state = state.to(104f)
        assertEquals(-4f, state.intent)
        assertFalse(state.minimized)
    }

    @Test
    fun preservesTheCanonical400msIdleExpansionPeriod() {
        assertEquals(400L, PrimaryNavigationMotion.IDLE_EXPAND_MS)
    }

    @Test
    fun clampsNegativePositionsAndIgnoresUnchangedOnes() {
        val created = PrimaryNavigationMotion.create(-40f, minimized = true)
        assertEquals(PrimaryNavigationScrollState(0f, 0f, true), created)
        val state = PrimaryNavigationMotion.create(100f).to(110f)
        assertEquals(state, state.to(110f))
        // A change of state resets the intent.
        assertEquals(0f, state.to(112f).intent)
        assertTrue(state.to(112f).minimized)
    }
}
