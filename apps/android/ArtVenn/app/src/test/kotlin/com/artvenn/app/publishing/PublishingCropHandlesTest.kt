package com.artvenn.app.publishing

import com.artvenn.model.PublishingCrop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PublishingCropHandlesTest {
    private fun PublishingCropCorner.opposite(crop: PublishingCrop): Pair<Double, Double> = when (this) {
        PublishingCropCorner.TOP_LEFT -> crop.x + crop.width to crop.y + crop.height
        PublishingCropCorner.TOP_RIGHT -> crop.x to crop.y + crop.height
        PublishingCropCorner.BOTTOM_LEFT -> crop.x + crop.width to crop.y
        PublishingCropCorner.BOTTOM_RIGHT -> crop.x to crop.y
    }

    @Test
    fun freeCornersKeepTheOppositeCornerFixed() {
        val original = PublishingCrop(0.25, 0.25, 0.5, 0.5)
        val upper = PublishingCropCorner.TOP_LEFT.resize(original, 0.1, 0.2, fixedRatio = false)
        assertEquals(0.75, upper.x + upper.width, 1e-9)
        assertEquals(0.75, upper.y + upper.height, 1e-9)
        assertEquals(0.1, upper.x, 1e-9)
        assertEquals(0.2, upper.y, 1e-9)
        val lower = PublishingCropCorner.BOTTOM_RIGHT.resize(original, 0.6, 0.8, fixedRatio = false)
        assertEquals(0.25, lower.x, 1e-9)
        assertEquals(0.25, lower.y, 1e-9)
        assertEquals(0.6, lower.x + lower.width, 1e-9)
        assertEquals(0.8, lower.y + lower.height, 1e-9)
    }

    @Test
    fun cornersCannotFlipOrLeaveTheImage() {
        val original = PublishingCrop(0.25, 0.25, 0.5, 0.5)
        val expanded = PublishingCropCorner.TOP_LEFT.resize(original, -2.0, -2.0, fixedRatio = false)
        assertEquals(PublishingCrop(0.0, 0.0, 0.75, 0.75), expanded)
        val crossed = PublishingCropCorner.BOTTOM_RIGHT.resize(original, -1.0, -1.0, fixedRatio = false)
        assertEquals(MIN_PUBLISHING_CROP, crossed.width, 1e-9)
        assertEquals(MIN_PUBLISHING_CROP, crossed.height, 1e-9)
    }

    @Test
    fun fixedPresetKeepsItsRatioAndOppositeCornerAgainstBothBounds() {
        val crop = PublishingCrop(0.2, 0.25, 0.6, 0.4)
        for (corner in PublishingCropCorner.entries) {
            for (move in listOf(-0.3 to -0.4, 0.5 to 0.6, 1.4 to 1.2)) {
                val result = corner.resize(crop, move.first, move.second, fixedRatio = true)
                assertEquals(1.5, result.width / result.height, 1e-9)
                assertTrue(result.x >= 0.0 && result.y >= 0.0)
                assertTrue(result.x + result.width <= 1.000000001 && result.y + result.height <= 1.000000001)
                val originalCorner = corner.opposite(crop)
                val resultCorner = corner.opposite(result)
                assertEquals(originalCorner.first, resultCorner.first, 1e-9)
                assertEquals(originalCorner.second, resultCorner.second, 1e-9)
            }
        }
    }
}
