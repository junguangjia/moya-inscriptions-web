package com.artvenn.app.publishing

import android.content.Context
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.artvenn.model.OriginalStillType
import com.artvenn.model.StandardStillOutcome
import com.artvenn.model.StandardStillType
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PublishingOriginalSourceTest {
    @Test
    fun theOriginalCopyKeepsEverySelectedByteInThePrivateStore() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val account = "user-" + "e".repeat(32)
        val camera = PublishingCameraFiles(context.cacheDir, context.noBackupFilesDir)
        val pending = PendingCameraPhoto(PublishingActor(account, 1), "11111111-1111-4111-8111-111111111111")
        val capture = camera.reserve(pending)
        val store = PlatformPublishingPhotoStore(context, Dispatchers.IO)
        val image = Bitmap.createBitmap(16, 8, Bitmap.Config.ARGB_8888)
        try {
            capture.outputStream().use { output -> image.compress(Bitmap.CompressFormat.PNG, 100, output) }
            val original = capture.readBytes()
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.publishing-camera", capture)
            val prepared = store.prepareOriginal(account, uri, original.size.toLong())
            try {
                assertArrayEquals(original, store.file(account, prepared.key).readBytes())
                assertEquals(16, prepared.width)
                assertEquals(8, prepared.height)
                assertEquals(OriginalStillType.PNG, prepared.originalType)
                assertNull(prepared.outcome)
                assertEquals(MessageDigest.getInstance("SHA-256").digest(original).joinToString("") { "%02x".format(it) }, prepared.digest)
            } finally {
                store.remove(account, prepared.key)
            }
        } finally {
            image.recycle()
            camera.discard(pending)
        }
    }

    @Test
    fun olderStandardJournalPhotoStillReadsWithoutDirectFields() {
        val photo = Json.decodeFromString<PreparedPublishingPhoto>(
            """{"key":"11111111-1111-4111-8111-111111111111","width":16,"height":8,"length":3,"contentType":"image/jpeg","outcome":"retained","digest":"${"a".repeat(64)}"}""",
        )
        assertEquals(StandardStillType.JPEG, photo.contentType)
        assertEquals(StandardStillOutcome.RETAINED, photo.outcome)
        assertNull(photo.originalType)
    }
}
