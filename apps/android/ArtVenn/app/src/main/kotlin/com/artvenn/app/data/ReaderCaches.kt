package com.artvenn.app.data

import com.artvenn.app.media.ImagePipeline
import com.artvenn.app.storage.children
import com.artvenn.app.storage.ImageDisks
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The one clear operation per reader identity (M28): it removes that identity's content
 * snapshots (`filesDir/reader/<identity>/`) and its image caches (memory and
 * `cacheDir/images/<identity>/`). Stores and pipelines already open for the identity are
 * cleared through their own locks; for any other identity the directories are deleted.
 */
class ReaderCaches(
    private val filesDir: () -> File,
    private val cacheDir: () -> File,
    private val openSnapshots: (String) -> ReaderSnapshotStore?,
    private val openPipeline: (String) -> ImagePipeline?,
    private val io: CoroutineDispatcher,
) {
    /** Returns false when part of the identity's data could not be removed. */
    suspend fun clear(readerIdentity: String): Boolean {
        require(IDENTITY.matches(readerIdentity)) { "Invalid reader identity" }
        val snapshots = openSnapshots(readerIdentity)?.clear()
            ?: withContext(io) { ReaderSnapshotStore.directory(filesDir(), readerIdentity).deleteFully() }
        val images = withContext(io) {
            // An open disk cache is emptied through Coil, which keeps its journal consistent.
            val pipeline = openPipeline(readerIdentity)
            if (pipeline != null) {
                pipeline.clear()
                (pipeline.imageLoader.diskCache?.size ?: 0L) == 0L
            } else {
                ImageDisks.clear(File(cacheDir(), "images/$readerIdentity"), leaving = true)
            }
        }
        return snapshots && images
    }

    /**
     * The caches of an account that leaves the device's current place (A2b ruling 4): its content
     * snapshots (first pages, Details, the 发现 cards) and its images, memory and disk. Its device
     * history and the device favorites stay. Returns false when part could not be removed.
     */
    suspend fun clearContent(readerIdentity: String, leaving: Boolean = true): Boolean {
        require(IDENTITY.matches(readerIdentity)) { "Invalid reader identity" }
        val snapshots = openSnapshots(readerIdentity)?.clearContent(leaving)
            ?: ReaderSnapshotStore({ ReaderSnapshotStore.directory(filesDir(), readerIdentity) }, io).clearContent(leaving)
        val images = withContext(io) {
            val pipeline = openPipeline(readerIdentity)
            if (pipeline != null) {
                pipeline.clear()
                (pipeline.imageLoader.diskCache?.size ?: 0L) == 0L
            } else {
                ImageDisks.clear(File(cacheDir(), "images/$readerIdentity"), leaving = leaving)
            }
        }
        return snapshots && images
    }

    /** Manual space management never uses the account-erasure path. */
    internal suspend fun clearDownloaded(active: String): Boolean = withContext(io) {
        val readers = linkedSetOf(active)
        var ok = true
        for (root in listOf(File(filesDir(), "reader"), File(cacheDir(), "images"))) {
            if (!children(root, 64) { entry ->
                    if (entry.isDirectory && IDENTITY.matches(entry.name)) readers += entry.name else ok = false
                }) return@withContext false
        }
        for (identity in readers) {
            try {
                if (!clearContent(identity, leaving = false)) ok = false
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                ok = false
            }
        }
        ok
    }

    private fun File.deleteFully(): Boolean = deleteRecursively() || !exists()

    private companion object {
        /** A reader identity is a plain name (`guest`, or an account id in A2b), never a path. */
        val IDENTITY = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}
