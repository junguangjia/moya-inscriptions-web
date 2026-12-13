package com.artvenn.app.storage

import coil3.disk.DiskCache
import coil3.network.NetworkClient
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.nio.file.Files
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext
import okio.Buffer
import okio.BufferedSink
import okio.FileSystem
import okio.ForwardingSink
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.buffer

/** A reservation belongs to exactly one request, across dispatcher changes. */
private class ImageWrite(val length: Long?) {
    val limit = length ?: MIB
    var uncached: Buffer? = null
}

private val currentWrite = ThreadLocal<ImageWrite?>()

internal class SizedImageClient(private val delegate: NetworkClient) : NetworkClient {
    override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (NetworkResponse) -> T): T =
        delegate.executeRequest(request) { response ->
            val encoding = response.headers["Content-Encoding"]
            val length = response.headers["Content-Length"]?.toLongOrNull()?.takeIf {
                encoding == null || encoding.equals("identity", ignoreCase = true)
            }
            val edit = ImageWrite(length).takeIf { it.limit in 1L..IMAGE_BYTES }
            val body = response.body
            val guarded = if (edit == null || body == null) response
                else response.copy(body = BoundedBody(body, edit))
            withContext(currentWrite.asContextElement(edit)) { block(guarded) }
        }

    private class BoundedBody(
        val body: NetworkResponseBody, val edit: ImageWrite,
    ) : NetworkResponseBody by body {
        override suspend fun writeTo(fileSystem: FileSystem, path: Path) {
            var remaining = edit.limit
            val sink = object : ForwardingSink(fileSystem.sink(path)) {
                override fun write(source: Buffer, byteCount: Long) {
                    if (byteCount <= remaining && edit.uncached == null) {
                        super.write(source, byteCount)
                        remaining -= byteCount
                        return
                    }
                    if (edit.length != null) throw IOException("Image exceeds declared length")
                    // Unknown-size display responses usually fit. On overflow, keep Coil's
                    // normal direct-decode path without writing past the reservation or
                    // requesting the image again. The failed edit releases the partial file.
                    if (edit.uncached == null) {
                        super.flush()
                        val prefix = Buffer()
                        fileSystem.source(path).use { prefix.writeAll(it) }
                        edit.uncached = prefix
                    }
                    val buffered = checkNotNull(edit.uncached)
                    if (byteCount > 16L * MIB - buffered.size) throw IOException("Unbounded image response")
                    buffered.write(source, byteCount)
                }
            }
            sink.buffer().use { body.writeTo(it) }
            if (edit.length != null && remaining != 0L) throw IOException("Incomplete image")
        }

        override suspend fun writeTo(sink: BufferedSink) {
            val buffer = edit.uncached
            if (buffer == null) body.writeTo(sink) else sink.writeAll(buffer)
        }
    }
}

/** The registry holds only live handles. A closed cache is cleaned through its exact flat file layout. */
internal object ImageDisks {
    private val open = mutableMapOf<File, WeakReference<ReaderDisk>>()
    private val files = Regex("(journal(\\.tmp|\\.bkp)?|[a-f0-9]{64}\\.[01](\\.tmp)?)")
    private var reserved = 0L

    @Synchronized
    fun attach(directory: File, active: () -> String): DiskCache {
        open.entries.removeAll { it.value.get() == null }
        val previous = open[directory]?.get()
        previous?.retire()
        val delegate = previous?.delegate ?: DiskCache.Builder()
            .directory(directory.toOkioPath())
            .maxSizeBytes(IMAGE_BYTES)
            .build()
        val disk = ReaderDisk(directory, active, delegate)
        open[directory] = WeakReference(disk)
        return disk
    }

    @Synchronized
    fun clear(directory: File, leaving: Boolean = false): Boolean {
        if (Files.isSymbolicLink(directory.parentFile!!.toPath()) || Files.isSymbolicLink(directory.toPath())) return false
        val current = open[directory]?.get()
        if (current != null) {
            current.clear()
            return current.size == 0L
        }
        var success = true
        if (!children(directory, 16_384) { file ->
                if (!file.isFile || (!leaving && !files.matches(file.name)) || !file.delete() && file.exists()) success = false
            }) return false
        return success && (directory.delete() || !directory.exists())
    }

    /** Once per activated cache, retire other readers before borrowing the installation's allowance. */
    private fun prepare(directory: File): Boolean {
        var safe = true
        val scanned = children(directory.parentFile!!, 64) {
            if (it != directory && (!readerName.matches(it.name) || !it.isDirectory || !clear(it))) safe = false
        }
        return safe && scanned
    }

    private class ReaderDisk(
        val root: File, val active: () -> String, val delegate: DiskCache,
    ) : DiskCache by delegate {
        private var generation = 0L
        private var writable: Boolean? = null
        private var retired = false
        fun retire() {
            retired = true
            generation++
        }
        private fun valid(): Boolean = !retired && active() == root.name

        override fun shutdown() = synchronized(ImageDisks) {
            if (!retired) {
                retire()
                open.remove(root)
                delegate.shutdown()
            }
        }

        override fun clear() = synchronized(ImageDisks) {
            generation++
            writable = null
            delegate.clear()
        }

        override fun openSnapshot(key: String): DiskCache.Snapshot? = synchronized(ImageDisks) {
            if (!valid()) null else delegate.openSnapshot(key)?.let { protect(it, generation) }
        }

        private fun protect(snapshot: DiskCache.Snapshot, version: Long): DiskCache.Snapshot =
            object : DiskCache.Snapshot by snapshot {
                override fun closeAndOpenEditor(): DiskCache.Editor? = synchronized(ImageDisks) {
                    // Recheck a revalidation edit exactly like a cache miss.
                    if (version != generation || !admit()) {
                        snapshot.close()
                        null
                    } else snapshot.closeAndOpenEditor()?.let { edit(it) }
                }
            }

        // Include room for the response metadata and file allocation rounding per live edit.
        private fun allowance(): Long = checkNotNull(currentWrite.get()).limit + 64L * 1024

        private fun admit(): Boolean {
            if (!valid() || currentWrite.get() == null) return false
            if (writable == null) writable = prepare(root)
            val bytes = allowance()
            return writable == true && delegate.size + reserved + bytes <= IMAGE_BYTES + 8 * MIB &&
                root.parentFile!!.parentFile!!.usableSpace >= MIN_FREE + reserved + bytes
        }

        override fun openEditor(key: String): DiskCache.Editor? = synchronized(ImageDisks) {
            if (!admit()) null else delegate.openEditor(key)?.let { edit(it) }
        }

        private fun edit(editor: DiskCache.Editor): DiskCache.Editor {
            val transfer = checkNotNull(currentWrite.get())
            val bytes = allowance()
            reserved += bytes
            val version = generation
            return object : DiskCache.Editor by editor {
                private var done = false
                private fun finish(commit: Boolean, read: Boolean): DiskCache.Snapshot? = synchronized(ImageDisks) {
                    if (done) return@synchronized null
                    done = true
                    reserved -= bytes
                    when {
                        !commit || !valid() || version != generation || transfer.uncached != null ||
                            editor.data.toFile().length() > transfer.limit ||
                            editor.data.toFile().length() + editor.metadata.toFile().length() > bytes -> {
                            editor.abort()
                            null
                        }
                        read -> editor.commitAndOpenSnapshot()?.let { protect(it, generation) }
                        else -> { editor.commit(); null }
                    }
                }
                override fun abort() { finish(false, false) }
                override fun commit() { finish(true, false) }
                override fun commitAndOpenSnapshot(): DiskCache.Snapshot? = finish(true, true)
            }
        }
    }
}
