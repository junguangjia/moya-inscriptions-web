package com.artvenn.app.publishing

import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import com.artvenn.app.storage.CREATION_WARNING
import com.artvenn.app.storage.MIN_FREE
import com.artvenn.app.storage.MIB
import com.artvenn.app.storage.Meter
import com.artvenn.app.storage.StorageFiles
import com.artvenn.model.PUBLISHING_DIRECT_MAX_BYTES
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex

internal class ImportPrompt(val peak: ImportPeak, val low: Boolean) {
    val answer = CompletableDeferred<Boolean>()
}

internal data class ImportPeak(val held: Long, val extra: Long, val uncertain: Boolean = false) {
    val warn: Boolean get() = uncertain || held > CREATION_WARNING - extra
    fun fits(free: Long): Boolean = free >= MIN_FREE && extra <= free - MIN_FREE
}

internal fun estimateImport(
    held: Long, lengths: List<Long?>, original: Boolean, maximum: Long, complete: Boolean,
): ImportPeak {
    val cap = maximum.coerceAtMost(PUBLISHING_DIRECT_MAX_BYTES)
    // An unknown stream is admitted one chunk at a time. The transport maximum (4 GiB)
    // is not a measurement. Always ask before proceeding with an uncertain selection.
    val sizes = lengths.map { it?.takeIf { n -> n > 0 }?.coerceAtMost(PUBLISHING_DIRECT_MAX_BYTES) ?: MIB }
    val originals = sizes.sum()
    // Prepared images move by rename. Standard can temporarily keep the source and a motion split.
    val extra = if (original) sizes.sumOf { minOf(it, cap) } else
        originals + (sizes.maxOrNull() ?: 0L) + sizes.sumOf { minOf(it, cap) } + cap
    return ImportPeak(held, extra, !complete || lengths.any { it == null || it <= 0L })
}

/** Serialize whole selections, including their journal commit, across editors and temporary mode. */
internal val creationImports = Mutex()

internal fun Context.importPeak(uris: List<Uri>, original: Boolean, maximum: Long): ImportPeak {
    val meter = Meter()
    val creation = StorageFiles(filesDir, cacheDir, noBackupFilesDir).creation(meter)
    val lengths = uris.map { uri ->
        runCatching { contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()?.takeIf { it >= 0 }
    }
    return estimateImport(creation, lengths, original, maximum, meter.complete)
}

/** Android's allocatable estimate discounts its own system reserve. Never count potential evictions as free. */
internal fun Context.importFreeSpace(): Long {
    val free = cacheDir.usableSpace
    val allocatable = runCatching {
        val manager = getSystemService(StorageManager::class.java)!!
        manager.getAllocatableBytes(manager.getUuidForPath(cacheDir))
    }.getOrNull() ?: return free
    return minOf(free, allocatable.coerceIn(0L, Long.MAX_VALUE - MIN_FREE) + MIN_FREE)
}

internal class ImportSpaceLost : IOException()

internal fun checkImportSpace(root: File, count: Long) {
    if (root.usableSpace - count < MIN_FREE) throw ImportSpaceLost()
}
