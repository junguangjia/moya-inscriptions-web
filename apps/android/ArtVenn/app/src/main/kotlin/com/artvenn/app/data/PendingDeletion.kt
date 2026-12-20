package com.artvenn.app.data

import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A server-confirmed account deletion is irreversible. Only retry its local, idempotent steps. */
internal class PendingDeletion(
    private val root: File,
    private val wipe: List<suspend (String) -> Boolean>,
) {
    private val lock = Mutex()
    private val id = Regex("user-[0-9a-f]{32}")

    fun record(account: String) {
        if (!id.matches(account)) return
        runCatching {
            if (root.isDirectory || root.mkdirs()) File(root, account).createNewFile()
        }
    }

    suspend fun finish(account: String): Boolean = lock.withLock {
        if (!id.matches(account)) return@withLock false
        record(account)
        var success = true
        for (step in wipe) {
            try {
                if (!step(account)) success = false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                success = false
            }
        }
        val marker = File(root, account)
        success && (marker.delete() || !marker.exists())
    }

    suspend fun resume(sharedMarkers: File? = null) {
        val own = pending(root)
        val shared = sharedMarkers?.let(::pending).orEmpty()
        // The combined client may have already received a deletion receipt. Repeat
        // only our cleanup step, never acknowledge work that other stores still own.
        (own + shared).distinct().forEach { finish(it) }
    }

    private fun pending(folder: File): List<String> =
        if (!folder.isDirectory || java.nio.file.Files.isSymbolicLink(folder.toPath())) emptyList()
        else folder.listFiles().orEmpty().filter {
            id.matches(it.name) && it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath())
        }.map { it.name }
}
