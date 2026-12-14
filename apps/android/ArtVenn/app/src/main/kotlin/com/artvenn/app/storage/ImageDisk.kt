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
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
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

    // Closing/reopening an idle journal must not block other readers on the registry.
    private val gates = Array(32) { ReentrantLock() }
    private fun gate(root: File) = gates[root.hashCode() and (gates.size - 1)]
    private fun disk(root: File, limit: Long = IMAGE_BYTES) = DiskCache.Builder()
        .directory(root.toOkioPath()).maxSizeBytes(limit).build()

    private class Slot(var disk: DiskCache, var leases: Int = 0)

    fun attach(directory: File, pressure: CachePressure? = null, active: () -> String): DiskCache =
        gate(directory).withLock {
            synchronized(this) {
                open.entries.removeAll { it.value.get() == null }
                val previous = open[directory]?.get()
                previous?.retire()
                val slot = previous?.slot ?: Slot(disk(directory))
                ReaderDisk(directory, active, slot, pressure).also { open[directory] = WeakReference(it) }
            }
        }

    /**
     * Use Coil's own LRU, including keys not seen since restart. With no outstanding
     * snapshots or editors, close the journal, open at the lower bound, then let Coil
     * trim on shutdown. Restore the ordinary 128 MiB limit for future writes.
     */
    fun trim(directory: File, requested: Long): Long {
        if (requested <= 0 || Files.isSymbolicLink(directory.parentFile!!.toPath())) return 0
        var owned = true
        // Coil bounds bytes, not entries. Recovering from a walk that ran out of nodes needs
        // this check to cover every file of a cache of small renditions.
        if (!children(directory, Int.MAX_VALUE) {
                if (!files.matches(it.name) || !it.isFile) owned = false
            } || !owned || !File(directory, "journal").isFile) return 0
        val gate = gate(directory)
        if (!gate.tryLock()) return 0
        try {
            val slot = synchronized(this) {
                val current = open[directory]?.get()?.slot
                if (current != null && current.leases != 0) return 0
                current
            }
            val original = slot?.disk ?: disk(directory)
            val before: Long
            try {
                before = try {
                    original.size
                } finally {
                    original.shutdown()
                }
                if (before == 0L) return 0
                val temporary = disk(directory, (before - requested).coerceAtLeast(1))
                try {
                    temporary.size // Initialize the journal before shutdown.
                } finally {
                    temporary.shutdown()
                }
            } finally {
                if (slot != null) slot.disk = disk(directory)
            }
            val restored = slot?.disk ?: disk(directory)
            return try {
                (before - restored.size).coerceAtLeast(0L)
            } finally {
                if (slot == null) restored.shutdown()
            }
        } catch (_: IOException) {
            return 0
        } finally {
            gate.unlock()
        }
    }

    fun clear(directory: File, leaving: Boolean = false): Boolean = gate(directory).withLock {
        synchronized(this) { clearLocked(directory, leaving) }
    }

    private fun clearLocked(directory: File, leaving: Boolean): Boolean {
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

    /** Never wait for a second gate while activating an identity. */
    private fun prepare(directory: File): Boolean? {
        var safe = true
        var busy = false
        val scanned = children(directory.parentFile!!, 64) {
            if (it != directory) {
                val other = gate(it)
                if (!readerName.matches(it.name) || !it.isDirectory) safe = false
                else if (!other.tryLock()) busy = true
                else try {
                    if (!clearLocked(it, leaving = false)) safe = false
                } finally {
                    other.unlock()
                }
            }
        }
        return if (busy) null else safe && scanned
    }

    private class ReaderDisk(
        val root: File, val active: () -> String, val slot: Slot, val pressure: CachePressure?,
    ) : DiskCache {
        private inline fun <T> locked(action: () -> T): T = gate(root).withLock {
            synchronized(ImageDisks) { action() }
        }
        private val delegate get() = slot.disk
        override val directory = root.toOkioPath()
        override val fileSystem = delegate.fileSystem
        override val maxSize = IMAGE_BYTES
        override val size: Long get() = locked { delegate.size }
        override fun remove(key: String): Boolean = locked { !retired && delegate.remove(key) }

        private var generation = 0L
        private var writable: Boolean? = null
        private var retired = false
        fun retire() {
            retired = true
            generation++
        }
        private fun valid(): Boolean = !retired && active() == root.name

        override fun shutdown() = locked {
            if (!retired) {
                retire()
                open.remove(root)
                delegate.shutdown()
            }
        }

        override fun clear() = locked {
            generation++
            writable = null
            delegate.clear()
        }

        override fun openSnapshot(key: String): DiskCache.Snapshot? = locked {
            if (!valid()) null else delegate.openSnapshot(key)?.let { protect(it, generation) }
        }

        private fun protect(snapshot: DiskCache.Snapshot, version: Long): DiskCache.Snapshot {
            slot.leases++
            return object : DiskCache.Snapshot by snapshot {
                private var closed = false
                override fun close() = locked {
                    if (!closed) {
                        closed = true
                        slot.leases--
                        snapshot.close()
                    }
                }
                override fun closeAndOpenEditor(): DiskCache.Editor? = locked {
                    if (closed) return@locked null
                    closed = true
                    slot.leases--
                    // Recheck a revalidation edit exactly like a cache miss.
                    if (version != generation || !admit()) {
                        snapshot.close()
                        null
                    } else begin { snapshot.closeAndOpenEditor() }
                }
            }
        }

        private fun allowance(): Long = checkNotNull(currentWrite.get()).limit + 64L * 1024

        private fun admit(): Boolean {
            if (!valid() || currentWrite.get() == null) return false
            if (writable == null) writable = prepare(root)
            val bytes = allowance()
            return writable == true && delegate.size + reserved + bytes <= IMAGE_BYTES + 8 * MIB &&
                root.parentFile!!.parentFile!!.usableSpace >= MIN_FREE + reserved + bytes &&
                pressure?.reserve(bytes) != false
        }

        override fun openEditor(key: String): DiskCache.Editor? = locked {
            if (!admit()) null else begin { delegate.openEditor(key) }
        }

        private fun begin(create: () -> DiskCache.Editor?): DiskCache.Editor? {
            val transfer = checkNotNull(currentWrite.get())
            val bytes = allowance()
            var opened = false
            val editor = try {
                create()?.also { opened = true } ?: return null
            } finally {
                if (!opened) pressure?.finish(bytes, 0)
            }
            reserved += bytes
            slot.leases++
            val version = generation
            return object : DiskCache.Editor by editor {
                private var done = false
                private fun finish(commit: Boolean, read: Boolean): DiskCache.Snapshot? = locked {
                    if (done) return@locked null
                    done = true
                    reserved -= bytes
                    slot.leases--
                    var written = 0L
                    try {
                        if (!commit || !valid() || version != generation || transfer.uncached != null) {
                            editor.abort()
                            return@locked null
                        }
                        val data = editor.data.toFile().length()
                        val size = data + editor.metadata.toFile().length()
                        if (data > transfer.limit || size > bytes) {
                            editor.abort()
                            return@locked null
                        }
                        written = minOf(bytes, size + 16_384L)
                        if (read) editor.commitAndOpenSnapshot()?.let { protect(it, generation) }
                        else { editor.commit(); null }
                    } finally {
                        pressure?.finish(bytes, written)
                    }
                }
                override fun abort() { finish(false, false) }
                override fun commit() { finish(true, false) }
                override fun commitAndOpenSnapshot(): DiskCache.Snapshot? = finish(true, true)
            }
        }
    }
}
