package com.artvenn.app.data

import com.artvenn.app.media.ImagePipeline
import java.io.File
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
                true
            } else {
                File(cacheDir(), "images/$readerIdentity").deleteFully()
            }
        }
        return snapshots && images
    }

    /**
     * The caches of an account that leaves the device's current place (A2b ruling 4): its content
     * snapshots (first pages, Details, the 发现 cards) and its images, memory and disk. Its device
     * history and the device favorites stay. Returns false when part could not be removed.
     */
    suspend fun clearContent(readerIdentity: String): Boolean {
        require(IDENTITY.matches(readerIdentity)) { "Invalid reader identity" }
        val snapshots = openSnapshots(readerIdentity)?.clearContent()
            ?: ReaderSnapshotStore({ ReaderSnapshotStore.directory(filesDir(), readerIdentity) }, io).clearContent()
        val images = withContext(io) {
            val pipeline = openPipeline(readerIdentity)
            if (pipeline != null) {
                pipeline.clear()
                true
            } else {
                File(cacheDir(), "images/$readerIdentity").deleteFully()
            }
        }
        return snapshots && images
    }

    private fun File.deleteFully(): Boolean = deleteRecursively() || !exists()

    private companion object {
        /** A reader identity is a plain name (`guest`, or an account id in A2b), never a path. */
        val IDENTITY = Regex("^[A-Za-z0-9_-]{1,64}$")
    }
}
