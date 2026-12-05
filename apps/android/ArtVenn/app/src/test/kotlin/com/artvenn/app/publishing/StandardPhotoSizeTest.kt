package com.artvenn.app.publishing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StandardPhotoSizeTest {
    @Test
    fun smallerImagesAreNeverUpscaled() {
        val source = StandardPhotoSize(1_920, 1_080)
        assertEquals(source, standardPhotoTarget(source, constrained = true))
    }

    @Test
    fun squareAndOrdinaryPhotosRespectBothPixelBudgets() {
        val square = StandardPhotoSize(10_000, 10_000)
        assertEquals(StandardPhotoSize(5_000, 5_000), standardPhotoTarget(square, constrained = false))
        assertEquals(StandardPhotoSize(4_096, 4_096), standardPhotoTarget(square, constrained = true))
        val atRatioBoundary = standardPhotoTarget(StandardPhotoSize(10_000, 4_000), constrained = false)
        assertTrue(atRatioBoundary.width <= 8_192 && atRatioBoundary.pixels <= 25_000_000)
    }

    @Test
    fun tallAndWidePhotosRespectIdenticalLongAndShortAxisLimits() {
        val wide = standardPhotoTarget(StandardPhotoSize(18_000, 2_000), constrained = false)
        val tall = standardPhotoTarget(StandardPhotoSize(2_000, 18_000), constrained = false)
        assertEquals(wide, StandardPhotoSize(tall.height, tall.width))
        assertTrue(wide.width <= 16_384 && wide.height <= 2_048 && wide.pixels <= 25_000_000)
    }
}
