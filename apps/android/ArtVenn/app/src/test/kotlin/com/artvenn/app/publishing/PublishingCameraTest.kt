package com.artvenn.app.publishing

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PublishingCameraTest {
    @get:Rule val cache = TemporaryFolder()

    @Test
    fun savedCaptureIncludesTheAccountAndItsExactIdentityRevision() {
        val actor = PublishingActor("user-" + "1".repeat(32), 7)
        val pending = PendingCameraPhoto(actor, photoKey)
        val restored = PendingCameraPhoto.restore(pending.saved())

        assertEquals(pending, restored)
        val original = pending.copy(originalQuality = true)
        assertEquals(original, PendingCameraPhoto.restore(original.saved()))
        assertFalse(actor.copy(revision = 8) == restored?.actor)
        assertNull(PendingCameraPhoto.restore("${actor.id}:7:../image"))
        assertNull(PendingCameraPhoto.restore("${actor.id}:-1:$photoKey"))
        assertNull(PendingCameraPhoto.restore("unknown:7:$photoKey"))
    }

    @Test
    fun eachCaptureGetsOneEmptyCacheFileAndNeverClobbersAnExistingPhoto() {
        val storage = PublishingCameraFiles(cache.root)
        val target = storage.reserve(photoKey)
        assertEquals(cache.root, target.parentFile?.parentFile)
        assertEquals("publishing-camera", target.parentFile?.name)
        assertTrue(target.isFile)
        assertEquals(0L, target.length())
        target.writeBytes(byteArrayOf(1))
        assertThrows(java.io.IOException::class.java) { storage.reserve(photoKey) }
        assertEquals(1L, target.length())
        assertThrows(IllegalArgumentException::class.java) { storage.file("../outside") }
    }

    @Test
    fun startingAnotherCapturePrunesOnlyExpiredCaptureFiles() {
        val storage = PublishingCameraFiles(cache.root)
        val expired = storage.reserve(photoKey)
        val now = System.currentTimeMillis()
        assertTrue(expired.setLastModified(now - 7_200_000))
        val unrelated = File(expired.parentFile, "unrelated.jpg").apply {
            writeBytes(byteArrayOf(42))
            setLastModified(1L)
        }
        val latest = storage.reserve("22222222-2222-4222-8222-222222222222", now)

        assertFalse(expired.exists())
        assertTrue(unrelated.exists())
        assertTrue(latest.exists())
    }

    private companion object {
        const val photoKey = "11111111-1111-4111-8111-111111111111"
    }
}
