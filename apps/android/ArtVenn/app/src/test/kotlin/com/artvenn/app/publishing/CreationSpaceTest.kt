package com.artvenn.app.publishing

import com.artvenn.app.storage.CREATION_WARNING
import com.artvenn.app.storage.MIB
import com.artvenn.app.storage.MIN_FREE
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CreationSpaceTest {
    @Test
    fun warningCountsPreviousDraftsAndOnlyTriggersAboveTheBoundary() {
        val initial = estimateImport(100 * MIB, List(10) { 30 * MIB }, true, 128 * MIB, true)
        assertFalse(initial.warn)
        assertTrue(initial.copy(held = 213 * MIB).warn)
        assertFalse(ImportPeak(0, CREATION_WARNING).warn)
        assertTrue(ImportPeak(0, CREATION_WARNING + 1).warn)
        assertTrue(initial.fits(initial.extra + MIN_FREE))
        assertFalse(initial.fits(initial.extra + MIN_FREE - 1))
    }

    @Test
    fun unknownStreamsRequireConsentAndCanStartWithoutReservingTheTransportMaximum() {
        for (size in listOf(null, 0L, -1L)) {
            val standard = estimateImport(0, listOf(size), false, 20 * MIB, true)
            assertTrue(standard.warn)
            assertTrue(standard.fits(MIN_FREE + 32 * MIB))
            assertFalse(standard.fits(MIN_FREE))
            val original = estimateImport(0, listOf(size), true, 4096 * MIB, true)
            assertTrue(original.warn)
            assertTrue(original.fits(MIN_FREE + MIB))
            assertFalse(original.fits(MIN_FREE + MIB - 1))
        }
    }

    @Test
    fun missingLengthsInterruptedInventoryAndMotionScratchAreConservative() {
        assertTrue(estimateImport(0, listOf(null), true, 2 * MIB, true).warn)
        assertTrue(estimateImport(0, listOf(1L), false, MIB, false).warn)
        assertTrue(estimateImport(250 * MIB, listOf(120 * MIB, 90 * MIB), false, 20 * MIB, true).warn)
    }
}
