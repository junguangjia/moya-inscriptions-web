package com.artvenn.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Settings right swipe's thresholds (B28), with settings-motion.ts as the oracle (Web px read as dp). */
class SettingsSwipeTest {
    @Test
    fun aTouchWithinTheLeftEdgeBelongsToTheSystem() {
        assertFalse(SettingsSwipe.startsInside(0f))
        assertFalse(SettingsSwipe.startsInside(23.9f))
        assertTrue(SettingsSwipe.startsInside(24f))
    }

    @Test
    fun theIntentWaitsForEightDpThenNeedsAMostlyRightwardMove() {
        assertEquals(SwipeIntent.PENDING, SettingsSwipe.intent(7.9f, 0f))
        assertEquals(SwipeIntent.PENDING, SettingsSwipe.intent(5f, -7f))
        assertEquals(SwipeIntent.BACK, SettingsSwipe.intent(8f, 0f))
        assertEquals(SwipeIntent.BACK, SettingsSwipe.intent(12.6f, 10f))
        assertEquals("dx must exceed 1.25·|dy|", SwipeIntent.CANCEL, SettingsSwipe.intent(12.5f, 10f))
        assertEquals(SwipeIntent.CANCEL, SettingsSwipe.intent(-20f, 0f))
        assertEquals(SwipeIntent.CANCEL, SettingsSwipe.intent(0f, 20f))
    }

    @Test
    fun aReleaseCommitsAtTheDistanceOrAFastShortFlick() {
        // min(120, 28 % of the width): 109.2 dp on a 390 dp phone, 120 dp on a tablet.
        assertFalse(SettingsSwipe.commits(109f, 390f, 10_000))
        assertTrue(SettingsSwipe.commits(109.2f, 390f, 10_000))
        assertFalse(SettingsSwipe.commits(119f, 768f, 10_000))
        assertTrue(SettingsSwipe.commits(120f, 768f, 10_000))
        // At least 32 dp at 0.5 dp/ms or faster.
        assertTrue(SettingsSwipe.commits(32f, 390f, 64))
        assertFalse(SettingsSwipe.commits(32f, 390f, 65))
        assertFalse(SettingsSwipe.commits(31f, 390f, 1))
        assertTrue("elapsed counts as at least 1 ms", SettingsSwipe.commits(40f, 390f, 0))
    }
}
