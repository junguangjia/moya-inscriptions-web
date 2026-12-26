package com.artvenn.app.storage

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.storage.StorageManager
import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.app.data.ReaderCaches
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal val LocalDeviceStorage = staticCompositionLocalOf<Lazy<DeviceStorage>?> { null }
internal enum class StorageAction { READING, INBOX }

internal data class SpaceUsage(
    val images: Long,
    val reading: Long,
    val inbox: Long,
    val creation: Long,
    val timeline: Long,
    val other: Long?,
    val app: Long?,
    val complete: Boolean,
) {
    val disposable: Long get() = images + reading + inbox + timeline
    fun selected(action: StorageAction): Long = if (action == StorageAction.READING) reading + images else inbox
}

internal data class SpaceResult(val usage: SpaceUsage, val released: Long? = null, val partial: Boolean = false)

internal fun spaceSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < MIB -> String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0)
    else -> String.format(Locale.ROOT, "%.1f MiB", bytes / MIB.toDouble())
}

internal class DeviceStorage(
    private val context: Context,
    private val caches: ReaderCaches,
    private val active: () -> String,
    private val io: CoroutineDispatcher,
    private val clearInbox: suspend () -> Boolean,
) {
    private val lock = Mutex()

    private fun measure(): SpaceUsage {
        val roots = StorageFiles(context.filesDir, context.cacheDir, context.noBackupFilesDir)
        val meter = Meter()
        val images = meter.bytes(roots.images)
        val reading = roots.reading(meter)
        val inbox = meter.bytes(roots.inbox)
        val creation = roots.creation(meter)
        // Even a zero-byte update can be an authoritative withdrawal.
        val timeline = meter.bytes(roots.directory)
        val system = runCatching {
            val uuid = context.getSystemService(StorageManager::class.java)!!.getUuidForPath(context.filesDir)
            context.getSystemService(StorageStatsManager::class.java)!!.queryStatsForUid(uuid, android.os.Process.myUid())
        }.getOrNull()
        val measured = images + reading + inbox + creation + timeline
        val other = system?.dataBytes?.minus(measured)?.takeIf { it >= 0L && meter.complete }
        return SpaceUsage(images, reading, inbox, creation, timeline, other, system?.appBytes, meter.complete)
    }

    suspend fun refresh(action: StorageAction? = null): SpaceResult = withContext(io) {
        lock.withLock {
            val before = measure()
            if (action == null) return@withLock SpaceResult(before)
            val success = when (action) {
                StorageAction.READING -> caches.clearDownloaded(active())
                StorageAction.INBOX -> clearInbox()
            }
            val after = measure()
            val released = (before.selected(action) - after.selected(action)).coerceAtLeast(0L)
                .takeIf { before.complete && after.complete }
            SpaceResult(after, released, partial = !success || released == null ||
                (action == StorageAction.READING && after.reading != 0L))
        }
    }
}
