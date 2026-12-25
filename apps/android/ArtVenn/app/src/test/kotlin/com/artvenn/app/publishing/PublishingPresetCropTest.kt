package com.artvenn.app.publishing

import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublishingPresetCropTest {
    @Test
    fun batchCropKeepsAnExistingOffCentreCropInTheRotatedFrame() {
        val source = StandardPhotoSize(1600, 800)
        val crop = PublishingCrop(0.1, 0.0, 0.5, 1.0)
        assertTrue(PublishingCropPreset.SQUARE.matches(source, PublishingEdit(0, crop)))
        assertFalse(PublishingCropPreset.SQUARE.matches(source, PublishingEdit(90, crop)))
        assertTrue(PublishingCropPreset.SQUARE.matches(source, PublishingEdit(90, PublishingCrop(0.0, 0.4, 1.0, 0.5))))
    }

    @Test
    fun originalAspectLeavesOriginalPixelsUnrestricted() {
        val size = StandardPhotoSize(1, 16_384)
        val original = PublishingCropPreset.ORIGINAL
        assertTrue(original.supports(size, 270))
        assertNull(original.centeredCrop(size, 270))
        assertFalse(PublishingCropPreset.SQUARE.supports(size, 270))
    }

    @Test
    fun presetCropsAreCenteredInsideTheRotatedFrame() {
        val size = StandardPhotoSize(4_000, 3_000)
        val square = requireNotNull(PublishingCropPreset.SQUARE.centeredCrop(size, 0))
        val rotated = requireNotNull(PublishingCropPreset.SQUARE.centeredCrop(size, 90))
        assertEquals(0.125, square.x, 1e-9)
        assertEquals(0.0, square.y, 1e-9)
        assertEquals(0.75, square.width, 1e-9)
        assertEquals(1.0, square.height, 1e-9)
        assertEquals(square.x, rotated.y, 1e-9)
        assertEquals(square.width, rotated.height, 1e-9)
    }

    @Test
    fun eachNonOriginalPresetProducesItsAdvertisedRatio() {
        val size = StandardPhotoSize(3_000, 4_000)
        for (preset in PublishingCropPreset.entries.drop(1)) {
            for (rotation in listOf(0, 90, 180, 270)) {
                val crop = requireNotNull(preset.centeredCrop(size, rotation))
                val width = if (rotation % 180 == 0) size.width else size.height
                val height = if (rotation % 180 == 0) size.height else size.width
                assertEquals(preset.width.toDouble() / preset.height, width * crop.width / (height * crop.height), 1e-9)
                assertEquals(0.5, crop.x + crop.width / 2, 1e-9)
                assertEquals(0.5, crop.y + crop.height / 2, 1e-9)
            }
        }
    }
}
