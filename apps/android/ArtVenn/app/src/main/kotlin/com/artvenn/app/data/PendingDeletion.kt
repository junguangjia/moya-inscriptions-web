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

    suspend fun resume() {
        if (!root.isDirectory) return
        root.listFiles()?.filter { it.isFile && id.matches(it.name) }?.take(8)?.forEach { finish(it.name) }
    }
}
