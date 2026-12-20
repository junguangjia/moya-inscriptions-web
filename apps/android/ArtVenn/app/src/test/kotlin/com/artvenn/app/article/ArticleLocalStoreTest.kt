package com.artvenn.app.article

import com.artvenn.app.data.KeystoreCredentialCipher
import com.artvenn.app.messages.DraftWrite
import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArticleLocalStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val owner = "user-" + "a".repeat(32)
    private val other = "user-" + "b".repeat(32)
    private var signedIn: String? = owner
    private var unlocked = true
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = KeystoreCredentialCipher { key }
    private val first = ArticleLocalDraft(UUID.randomUUID().toString(), "{\"title\":\"石刻考释\"}", 10L, 10L)
    private val second = ArticleLocalDraft(UUID.randomUUID().toString(), "{\"title\":\"题跋\"}", 20L, 20L)

    private fun TestScope.files() = ArticleDraftFiles(
        folder.root, "synthetic", { if (it == signedIn) "active" else null }, { unlocked },
        cipher, StandardTestDispatcher(testScheduler),
    )

    @Test fun restartListsIndependentDraftsNewestFirstAndErasureOnlyAffectsTheirOwner() = runTest {
        val archive = files()
        val drafts = ArticleLocalStore(archive)
        assertEquals(emptyList<ArticleLocalDraft>(), drafts.list(owner))
        assertTrue(drafts.save(owner, null, first) { true }.saved)
        assertTrue(drafts.save(owner, null, second) { true }.saved)
        val otherFile = folder.root.resolve("local-drafts").listFiles()!!.single().resolve("other-draft")
        val otherBytes = byteArrayOf(8, 9, 10)
        otherFile.writeBytes(otherBytes)
        assertEquals(listOf(second, first), ArticleLocalStore(files()).list(owner))
        assertFalse(folder.root.walk().filter(File::isFile).any {
            it.name.contains(first.id) || it.readBytes().decodeToString().contains("石刻考释")
        })
        assertFalse(first.toString().contains("石刻考释"))
        signedIn = other
        assertNull(drafts.list(owner))
        assertEquals(emptyList<ArticleLocalDraft>(), drafts.list(other))
        assertTrue(drafts.save(other, null, first) { true }.saved)
        assertTrue(archive.eraseDeleted(owner))
        assertArrayEquals(otherBytes, otherFile.readBytes())
        assertEquals(listOf(first), drafts.list(other))
        signedIn = owner
        assertEquals(emptyList<ArticleLocalDraft>(), drafts.list(owner))
    }

    @Test fun staleAutosaveAndDeleteCannotClobberOrResurrectANewerCopy() = runTest {
        val drafts = ArticleLocalStore(files())
        val latest = first.copy(payload = "{\"title\":\"新稿\"}", editedAt = 30L)
        assertTrue(drafts.save(owner, null, first) { true }.saved)
        assertTrue(drafts.save(owner, first, latest) { true }.saved)
        assertEquals(DraftWrite.Conflict, drafts.save(owner, null, first) { true })
        assertEquals(DraftWrite.Conflict, drafts.save(owner, first, latest) { true })
        assertEquals(DraftWrite.Conflict, drafts.save(owner, latest, second) { true })
        assertEquals(DraftWrite.Conflict, drafts.delete(owner, first) { true })
        assertEquals(DraftWrite.Failed, drafts.delete(owner, latest) { false })
        unlocked = false
        assertNull(drafts.list(owner))
        assertEquals(DraftWrite.Failed, drafts.save(owner, null, second) { true })
        unlocked = true
        assertEquals(listOf(latest), drafts.list(owner))
        assertTrue(drafts.delete(owner, latest) { true }.saved)
        assertEquals(DraftWrite.Conflict, drafts.save(owner, latest, latest) { true })
        assertEquals(emptyList<ArticleLocalDraft>(), drafts.list(owner))
    }

    @Test fun oneMiBOfEscapedJsonRoundTripsAndOversizedEditsKeepTheLastCopy() = runTest {
        val drafts = ArticleLocalStore(files())
        val escaped = first.copy(payload = "\"" + "\\\\".repeat(512 * 1024 - 1) + "\"")
        assertTrue(drafts.save(owner, null, escaped) { true }.saved)
        assertEquals(listOf(escaped), drafts.list(owner))
        val large = escaped.copy(payload = "字".repeat(710_000))
        assertEquals(DraftWrite.Failed, drafts.save(owner, escaped, large) { true })
        assertEquals(listOf(escaped), drafts.list(owner))
    }

    @Test fun unreadableDraftIsNeitherAnEmptyListNorAnEmptySlot() = runTest {
        val drafts = ArticleLocalStore(files())
        assertTrue(drafts.save(owner, null, first) { true }.saved)
        val path = folder.root.resolve("local-drafts").walk().single(File::isFile)
        val unreadable = byteArrayOf(1, 2, 3)
        path.writeBytes(unreadable)
        assertNull(drafts.list(owner))
        assertEquals(DraftWrite.Failed, drafts.save(owner, null, first) { true })
        assertEquals(DraftWrite.Failed, drafts.delete(owner, first) { true })
        assertArrayEquals(unreadable, path.readBytes())
    }
}
