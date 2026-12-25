package com.artvenn.app.messages

import java.io.File
import java.io.RandomAccessFile
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DraftBudgetTest {
    @get:Rule val folder = TemporaryFolder()
    private val mib = 1024 * 1024

    private fun file(reader: String, key: String) =
        File(folder.root, "local-drafts/$reader/$key").apply { parentFile!!.mkdirs() }

    private fun write(path: File, bytes: Int, pending: Boolean = false) =
        DraftBudget.write(folder.root, path, bytes, pending) {
            RandomAccessFile(path, "rw").use { it.setLength(bytes.toLong()) }
            true
        }

    @Test fun combinedWarningAdmissionReplacementAndPendingReserve() {
        val note = file("first", "note")
        val message = file("second", "message")
        assertEquals(DraftWrite.Saved, write(note, 8 * mib - 1))
        assertEquals(DraftWrite.Warning, write(message, 1))
        assertEquals(DraftWrite.Warning, write(message, 8 * mib + 1))
        assertEquals(DraftWrite.Full, write(file("third", "new"), 1))
        assertEquals(DraftWrite.Warning, write(note, 8 * mib + 50))
        assertEquals(DraftWrite.Full, write(note, 9 * mib))
        assertEquals(8L * mib + 50, note.length())
        assertEquals(DraftWrite.Warning, write(file("third", "pending"), 256, pending = true))
        assertEquals(DraftWrite.Warning, write(note, 10))
        assertEquals(DraftWrite.Saved, write(message, 10))
        assertEquals(DraftWrite.Failed, DraftBudget.write(folder.root, message, 20, false) { false })
        assertEquals(10L, message.length())
    }
}
