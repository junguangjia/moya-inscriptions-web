package com.artvenn.app.data

import com.artvenn.reading.media.AvatarSaveIntent
import com.artvenn.reading.media.AvatarSaveRejection
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The avatar intent store (A2b ruling 23): app-private files beside, never inside, the credential store. */
class FileAvatarSaveStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val owner = "user-" + "a".repeat(32)
    private val png = byteArrayOf(9, 8, 7)

    private fun store(): Pair<FileAvatarSaveStore, File> {
        val dir = FileAvatarSaveStore.directory(folder.root)
        return FileAvatarSaveStore({ dir }, Dispatchers.Unconfined) to dir
    }

    @Test
    fun anIntentRoundTripsWithItsPngAndItsRejection() = runBlocking {
        val (store, dir) = store()
        assertNull(store.read(owner))
        val intent = AvatarSaveIntent(owner, "00000000-0000-4000-8000-000000000001", "00000000-0000-4000-8000-000000000002")
        store.create(intent, png)
        assertEquals(intent, store.read(owner))
        assertArrayEquals(png, store.png(owner))
        val updated = intent.copy(mediaId = "user-media-" + "1".repeat(32), rejection = AvatarSaveRejection.CONFLICT)
        store.update(updated)
        assertEquals(updated, store.read(owner))
        assertEquals("avatar-save", dir.name)
        assertTrue(File(dir, "$owner.json").isFile)
        assertFalse("no temporary file is left", dir.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
        store.delete(owner)
        assertNull(store.read(owner))
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun aDamagedRecordThrowsSoTheStatusSaysItCannotBeRead() = runBlocking {
        val (store, dir) = store()
        dir.mkdirs()
        File(dir, "$owner.json").writeText("{not json")
        try {
            store.read(owner)
            fail("an unreadable record must throw")
        } catch (_: Exception) {
            // Expected.
        }
        File(dir, "$owner.json").writeText("""{"accountId":"$owner","uploadId":"u","saveId":"s"}""")
        try {
            store.read(owner)
            fail("a record without its image must throw")
        } catch (_: IOException) {
            // Expected.
        }
    }

    @Test
    fun onlyTheAccountGrammarNamesAFile() = runBlocking {
        val (store, _) = store()
        try {
            store.read("../credentials/accounts")
            fail("a path outside the grammar must be refused")
        } catch (_: IOException) {
            // Expected.
        }
    }
}
