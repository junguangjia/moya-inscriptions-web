package com.artvenn.app.publishing

import android.content.ClipData
import android.content.ClipDescription
import android.net.Uri
import com.artvenn.model.StandardStillOutcome
import com.artvenn.model.StandardStillType
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PublishingClipboardTest {
    @Test
    fun anImageClipAddsOnlyDistinctContentUris() {
        val image = Uri.parse("content://sample/images/1")
        val clip = ClipData(ClipDescription("Image", arrayOf("image/png")), ClipData.Item(image))
        clip.addItem(ClipData.Item(image))
        clip.addItem(ClipData.Item("Plain text"))
        clip.addItem(ClipData.Item(Uri.parse("https://example.invalid/image.png")))

        assertEquals(listOf(image), publishingClipboardImages(clip))
        assertEquals(emptyList<Uri>(), publishingClipboardImages(ClipData.newPlainText("Text", image.toString())))
    }

    @Test
    fun restoredClipboardPhotoKeepsItsDraftOriginAndOlderPhotosDefaultToNoOrigin() {
        val photo = LocalPublishingPhoto(
            PreparedPublishingPhoto(
                "12345678-0000-4000-8000-000000000001", 640, 480, 500, StandardStillType.JPEG,
                StandardStillOutcome.OPTIMIZED, "a".repeat(64),
            ),
            "12345678-0000-4000-8000-000000000002",
            itemId = "media-item-" + "a".repeat(32),
            phase = PublishingPhotoPhase.READY,
        )
        fun restore(value: LocalPublishingPhoto): LocalPublishingPhoto =
            Json.decodeFromString(Json.encodeToString(value))

        assertEquals("clipboard", restore(photo.copy(fromClipboard = true)).contentItem().origin)
        assertNull(restore(photo).contentItem().origin)
    }
}
