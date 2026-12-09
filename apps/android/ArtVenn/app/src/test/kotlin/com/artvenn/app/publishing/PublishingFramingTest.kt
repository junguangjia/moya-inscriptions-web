package com.artvenn.app.publishing

import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingFeed
import com.artvenn.model.PublishingFeedFit
import com.artvenn.model.StandardStillOutcome
import com.artvenn.model.StandardStillType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PublishingFramingTest {
    @Test
    fun defaultFeedIsOmittedAndExplicitPositionsUseFourDecimals() {
        val original = PublishingEdit(0, null)
        val cropped = original.copy(crop = PublishingCrop(0.0, 0.2, 1.0, 0.6))
        val whole = PublishingFeed(PublishingFeedFit.CONTAIN)
        val centered = PublishingFeed(PublishingFeedFit.COVER, 0.5)

        assertEquals(whole, original.effectivePublishingFeed())
        assertEquals(centered, cropped.effectivePublishingFeed())
        assertNull(original.withPublishingFeed(whole).feed)
        assertNull(cropped.withPublishingFeed(centered.copy(y = 0.50004)).feed)
        assertEquals(whole, cropped.withPublishingFeed(whole).feed)
        assertEquals(centered.copy(y = 0.3333), cropped.withPublishingFeed(centered.copy(y = 1.0 / 3)).feed)
    }

    @Test
    fun feedWindowUsesFirstPhotoStageAndPositionInsideTheEditedFrame() {
        val wide = tall.copy(prepared = tall.prepared.copy(key = "33333333-3333-4333-8333-333333333333", width = 1600, height = 800))
        val journal = PublishingJournal(emptyPublishingContent(), photos = listOf(wide, tall))
        assertEquals(1.0, journal.feedStageRatio, 0.0)
        assertTrue(tall.isTallerThanFeed(journal.feedStageRatio))
        assertFalse(wide.isTallerThanFeed(journal.feedStageRatio))
        assertEquals(PublishingCrop(0.0, 0.75, 1.0, 0.25), tall.feedWindow(1.0, PublishingFeed(PublishingFeedFit.COVER, 1.0)))
        assertNull(tall.feedWindow(1.0, PublishingFeed(PublishingFeedFit.CONTAIN)))
    }

    @Test
    fun coverCoordinatesAreRelativeToEditedPixelsAndIndependentFromFeed() {
        val edited = tall.copy(edit = PublishingEdit(0, PublishingCrop(0.0, 0.25, 1.0, 0.5)))
        val cover = requireNotNull(edited.coverWindow(PublishingCropPreset.SQUARE, 1.0))
        assertEquals(PublishingCrop(0.0, 0.5, 1.0, 0.5), cover)
        assertEquals(PublishingCrop(0.0, 0.5, 1.0, 0.25), composePublishingCrop(edited.edit.crop, cover))

        val journal = PublishingJournal(emptyPublishingContent(), photos = listOf(edited), coverPhotoCrop = cover)
        val withFeed = edited.copy(edit = edited.edit.withPublishingFeed(PublishingFeed(PublishingFeedFit.CONTAIN)))
        assertEquals(cover, journal.withPhotoEdits(listOf(withFeed)).coverPhotoCrop)
        val rotated = edited.copy(edit = edited.edit.copy(rotation = 90, crop = null))
        assertNull(journal.withPhotoEdits(listOf(rotated)).coverPhotoCrop)
    }

    private val tall = LocalPublishingPhoto(
        PreparedPublishingPhoto(
            "11111111-1111-4111-8111-111111111111", 800, 3200, 10,
            StandardStillType.JPEG, StandardStillOutcome.RETAINED, "a".repeat(64),
        ),
        "22222222-2222-4222-8222-222222222222",
    )
}
