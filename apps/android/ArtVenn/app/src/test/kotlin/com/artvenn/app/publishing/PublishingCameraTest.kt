package com.artvenn.app.publishing

import com.artvenn.model.PublishingLimits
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

    private val actor = PublishingActor("user-" + "1".repeat(32), 7)
    private val pending = PendingCameraPhoto(actor, photoKey)
    private val privateFiles by lazy { cache.newFolder("private") }
    private val storage by lazy { PublishingCameraFiles(cache.root, privateFiles) }

    @Test
    fun savedCaptureIncludesTheAccountAndItsExactIdentityRevision() {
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
        val target = storage.reserve(pending)
        assertEquals(cache.root, target.parentFile?.parentFile?.parentFile)
        assertEquals("publishing-camera", target.parentFile?.parentFile?.name)
        assertEquals(actor.id, target.parentFile?.name)
        assertTrue(target.isFile)
        assertEquals(0L, target.length())
        target.writeBytes(byteArrayOf(1))
        assertThrows(java.io.IOException::class.java) { storage.reserve(pending) }
        assertEquals(1L, target.length())
        assertThrows(IllegalArgumentException::class.java) { storage.file(pending.copy(key = "../outside")) }
    }

    @Test
    fun startingAnotherCapturePrunesOnlyExpiredCaptureFiles() {
        val expired = storage.reserve(pending)
        val now = System.currentTimeMillis()
        assertTrue(expired.setLastModified(now - 7_200_000))
        val unique = storage.reserve(pending.copy(key = "33333333-3333-4333-8333-333333333333"), now).apply {
            writeBytes(byteArrayOf(42))
            setLastModified(1L)
        }
        val unrelated = File(expired.parentFile, "unrelated.jpg").apply {
            writeBytes(byteArrayOf(42))
            setLastModified(1L)
        }
        val latest = storage.reserve(pending.copy(key = "22222222-2222-4222-8222-222222222222"), now)

        assertFalse(expired.exists())
        assertTrue(unique.exists())
        assertTrue(unrelated.exists())
        assertTrue(latest.exists())
    }

    @Test
    fun delayedIdentityOrLimitsNeverAuthorizeAutomaticImportAndDoNotEraseTheCapture() {
        val view = PublishingViewState(actor = actor, limits = PublishingLimits(50, 5000, 1000, 200, 10_000))
        val original = pending.copy(originalQuality = true)
        val output = storage.reserve(original)
        output.writeBytes(byteArrayOf(3, 7))
        storage.removeEmpty(original)
        assertFalse(original.canImport(null, view))
        assertFalse(original.canImport(actor, view.copy(limits = null)))
        assertFalse(original.canImport(actor, view.copy(busy = true)))
        assertFalse(original.canImport(actor.copy(revision = 8), view))
        assertFalse(original.canImport(actor, view.copy(temporary = true)))
        assertTrue(original.canImport(actor, view))
        assertEquals(2L, output.length())
        assertNull(storage.recover(actor.copy(id = "user-" + "2".repeat(32)), temporary = false))
        val afterRestart = PublishingCameraFiles(cache.root, privateFiles)
        assertEquals(original, afterRestart.recover(actor, temporary = false))
        assertTrue(output.delete())
        assertEquals(2L, afterRestart.readable(original).length())
        assertTrue(afterRestart.discard(original))
        assertNull(afterRestart.recover(actor, temporary = false))
        assertFalse(output.exists())
    }

    @Test
    fun addingFromTheDescriptionRequiresAnOwnedEditableJournalAndAnIdleTransfer() {
        val description = PublishingViewState(
            actor = actor, screen = PublishingScreen.EDIT,
            limits = PublishingLimits(50, 5000, 1000, 200, 10_000),
            journal = PublishingJournal(emptyPublishingContent()),
        )
        assertTrue(pending.canImport(actor, description))
        assertFalse(pending.canImport(actor, description.copy(journal = null)))
        assertFalse(pending.canImport(actor.copy(revision = actor.revision + 1), description))
        assertFalse(pending.canImport(actor, description.copy(uploading = true)))
        assertFalse(pending.canImport(actor, description.copy(queued = true)))
        assertFalse(pending.canImport(actor, description.copy(pendingRemoval = PublishingRemoval("item", 1))))
        assertFalse(pending.canImport(actor, description.copy(screen = PublishingScreen.PREVIEW)))
        assertFalse(pending.canImport(actor, description.copy(screen = PublishingScreen.DRAFTS)))
    }

    @Test
    fun temporaryCameraShotsNeverCreateAnOrdinaryDraftOrAProtectedLink() {
        val temporary = pending.copy(temporary = true, originalQuality = true)
        assertEquals(temporary, PendingCameraPhoto.restore(temporary.saved()))
        val file = storage.reserve(temporary)
        file.writeBytes(byteArrayOf(3, 4))
        assertFalse(storage.file(temporary, true).exists())
        assertNull(storage.recover(actor, temporary = false))
        assertEquals(temporary, storage.recover(actor, temporary = true))
        assertTrue(storage.discard(temporary))
        assertFalse(file.exists())
    }

    private companion object {
        const val photoKey = "11111111-1111-4111-8111-111111111111"
    }
}
