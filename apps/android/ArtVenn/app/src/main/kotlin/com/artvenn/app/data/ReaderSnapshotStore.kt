package com.artvenn.app.data

import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogPage
import com.artvenn.model.ContentTarget
import com.artvenn.model.DiscoveryPage
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PublicApiDtoCodec
import com.artvenn.model.UserWork
import com.artvenn.reading.DeviceHistory
import com.artvenn.reading.DiscoverSnapshot
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * The content snapshots of one reader identity (M01, M28, N05, N12), under
 * `filesDir/reader/<identity>/`: the delivered 发现 cards, the last successful first page of 碑刻
 * and of 书帖 全部, the opened Catalog and work Details (one least-recently-used set with one set of
 * bounds) and the device history. Every file is written atomically (a temporary file in the same
 * directory, synced, then renamed over the old one) and read and decoded on [io] with the tolerant
 * Public API codec. A snapshot that cannot be read back is deleted silently. [clear] removes them
 * all, the device history included.
 *
 * [directory] is resolved on [io] only, so creating the store touches no disk.
 */
class ReaderSnapshotStore(
    private val directory: () -> File,
    private val io: CoroutineDispatcher,
) {
    private val lock = Mutex()

    /** Detail file name to its size, least recently used first; loaded on first Detail access. */
    private var details: LinkedHashMap<String, Long>? = null

    /** The device history once read (null before), newest first. */
    private val historyState = MutableStateFlow<List<ContentTarget>?>(null)

    suspend fun readDiscover(): DiscoverSnapshot? = read(DISCOVER_FILE, DiscoverSnapshot.serializer(), MAX_DISCOVER_BYTES)

    /**
     * Store the 发现 cards for the next cold start, or remove them ([snapshot] null). At most
     * [MAX_DISCOVER_ENTRIES] entries and [MAX_DISCOVER_BYTES] are kept, the list's first entries
     * first. Returns false when the device refused the write.
     */
    suspend fun writeDiscover(snapshot: DiscoverSnapshot?): Boolean = locked {
        val target = File(root(), DISCOVER_FILE)
        if (snapshot == null) return@locked target.delete() || !target.exists()
        var entries = snapshot.entries.take(MAX_DISCOVER_ENTRIES)
        var bytes = encode(DiscoverSnapshot.serializer(), snapshot.copy(entries = entries))
        while (bytes.size > MAX_DISCOVER_BYTES && entries.isNotEmpty()) {
            entries = entries.take(entries.size / 2)
            bytes = encode(DiscoverSnapshot.serializer(), snapshot.copy(entries = entries))
        }
        writeAtomically(target, bytes)
    }

    suspend fun readInscriptionsFirstPage(): DiscoveryPage? = read(INSCRIPTIONS_FILE, DiscoveryPage.serializer(), MAX_LIST_BYTES)

    suspend fun writeInscriptionsFirstPage(page: DiscoveryPage): Boolean = write(INSCRIPTIONS_FILE, DiscoveryPage.serializer(), page, MAX_LIST_BYTES)

    suspend fun readCalligraphyFirstPage(): CatalogPage? = read(CALLIGRAPHY_FILE, CatalogPage.serializer(), MAX_LIST_BYTES)

    suspend fun writeCalligraphyFirstPage(page: CatalogPage): Boolean = write(CALLIGRAPHY_FILE, CatalogPage.serializer(), page, MAX_LIST_BYTES)

    /** The stored Detail of [catalogId], which becomes the most recently used one. */
    suspend fun readDetail(catalogId: String): CatalogDetail? = locked {
        readEntry(detailName(catalogId), CatalogDetail.serializer()) { it.id == catalogId }
    }

    /**
     * Store an opened Detail. A Detail larger than [MAX_DETAIL_BYTES] is not stored; beyond
     * [MAX_DETAILS] files or [MAX_DETAILS_TOTAL_BYTES] the least recently used are removed.
     */
    suspend fun writeDetail(detail: CatalogDetail): Boolean = locked {
        writeEntry(detailName(detail.id), encode(CatalogDetail.serializer(), detail))
    }

    /** Remove the stored Detail of [catalogId] (the record answered 404). */
    suspend fun removeDetail(catalogId: String): Boolean = locked { removeEntry(detailName(catalogId)) }

    /** The stored work Detail of [workId], which becomes the most recently used Detail. */
    suspend fun readWork(workId: String): UserWork? = locked {
        readEntry(workName(workId), UserWork.serializer()) { it.id == workId }
    }

    /** Store an opened work Detail, in the same least-recently-used set and bounds as Catalog Details. */
    suspend fun writeWork(work: UserWork): Boolean = locked { writeEntry(workName(work.id), encode(UserWork.serializer(), work)) }

    /** Remove the stored work of [workId] (its read answered 401, 403 or 404). */
    suspend fun removeWork(workId: String): Boolean = locked { removeEntry(workName(workId)) }

    /**
     * The device history (N12), newest first: read from its file on first collection, then every
     * recorded change; empty after [clear].
     */
    val history: Flow<List<ContentTarget>> = flow {
        if (historyState.value == null) readHistory()
        emitAll(historyState.filterNotNull())
    }

    suspend fun readHistory(): List<ContentTarget> = locked { loadHistory() }

    /**
     * `recordLocalHistory`: [target] first, an earlier entry for it removed, at most
     * [DeviceHistory.MAX_WRITTEN] kept. Returns false (and keeps the history as it was) when the
     * device refused the write.
     */
    suspend fun recordHistory(target: ContentTarget): Boolean = locked {
        val current = loadHistory()
        val next = DeviceHistory.record(current, target)
        if (next == current) return@locked true
        val written = writeAtomically(File(root(), HISTORY_FILE), DeviceHistory.encode(next).toByteArray(Charsets.UTF_8))
        if (written) historyState.value = next
        written
    }

    /** Remove every content snapshot of this identity, and its device history. */
    suspend fun clear(): Boolean = locked {
        details = null
        val root = root()
        val removed = root.deleteRecursively() || !root.exists()
        historyState.value = emptyList()
        removed
    }

    private fun loadHistory(): List<ContentTarget> {
        historyState.value?.let { return it }
        val file = File(root(), HISTORY_FILE)
        val text = if (file.isFile && file.length() <= MAX_HISTORY_BYTES) {
            try {
                file.readText(Charsets.UTF_8)
            } catch (_: IOException) {
                null
            }
        } else {
            null
        }
        val history = DeviceHistory.decode(text)
        historyState.value = history
        return history
    }

    /** Reads a Detail entry; one that cannot be read back, or is for another id, is deleted. */
    private fun <T> readEntry(name: String, serializer: KSerializer<T>, answers: (T) -> Boolean): T? {
        val index = detailIndex()
        val file = File(root(), "$DETAILS_DIRECTORY/$name")
        val value = decode(file, serializer, MAX_DETAIL_BYTES)?.takeIf(answers)
        if (value == null) {
            if (index.remove(name) != null || file.exists()) file.delete()
            return null
        }
        index[name] = index.remove(name) ?: file.length()
        file.setLastModified(System.currentTimeMillis())
        return value
    }

    private fun writeEntry(name: String, bytes: ByteArray): Boolean {
        val index = detailIndex()
        val size = bytes.size.toLong()
        if (size > MAX_DETAIL_BYTES) return false
        if (!writeAtomically(File(root(), "$DETAILS_DIRECTORY/$name"), bytes)) return false
        index.remove(name)
        index[name] = size
        while (index.size > MAX_DETAILS || (index.size > 1 && index.values.sum() > MAX_DETAILS_TOTAL_BYTES)) {
            val eldest = index.keys.first()
            index.remove(eldest)
            File(root(), "$DETAILS_DIRECTORY/$eldest").delete()
        }
        return true
    }

    private fun removeEntry(name: String): Boolean {
        val index = detailIndex()
        index.remove(name)
        val file = File(root(), "$DETAILS_DIRECTORY/$name")
        return file.delete() || !file.exists()
    }

    private suspend fun <T> read(name: String, serializer: KSerializer<T>, maxBytes: Int): T? = locked {
        decode(File(root(), name), serializer, maxBytes)
    }

    private suspend fun <T> write(name: String, serializer: KSerializer<T>, value: T, maxBytes: Int): Boolean = locked {
        val bytes = encode(serializer, value)
        if (bytes.size > maxBytes) return@locked false
        writeAtomically(File(root(), name), bytes)
    }

    private fun <T> encode(serializer: KSerializer<T>, value: T): ByteArray =
        writer.encodeToString(serializer, value).toByteArray(Charsets.UTF_8)

    private suspend fun <R> locked(block: () -> R): R = withContext(io) { lock.withLock { block() } }

    private fun root(): File = directory()

    /** Reads [file]; anything unreadable as a snapshot is deleted and reads as absent. */
    private fun <T> decode(file: File, serializer: KSerializer<T>, maxBytes: Int): T? {
        if (!file.isFile) return null
        if (file.length() > maxBytes) {
            file.delete()
            return null
        }
        val text = try {
            file.readText(Charsets.UTF_8)
        } catch (_: IOException) {
            return null
        }
        return try {
            PublicApiDtoCodec.decodeWith(text, serializer)
        } catch (_: InvalidPublicApiPayload) {
            file.delete()
            null
        } catch (_: SerializationException) {
            file.delete()
            null
        } catch (_: IllegalArgumentException) {
            file.delete()
            null
        }
    }

    private fun writeAtomically(target: File, bytes: ByteArray): Boolean {
        val parent = target.parentFile ?: return false
        var temp: File? = null
        return try {
            if (!parent.isDirectory && !parent.mkdirs()) return false
            temp = File.createTempFile(target.name, TEMP_SUFFIX, parent)
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            temp = null
            true
        } catch (_: IOException) {
            false
        } finally {
            temp?.delete()
        }
    }

    private fun detailIndex(): LinkedHashMap<String, Long> {
        details?.let { return it }
        val directory = File(root(), DETAILS_DIRECTORY)
        val files = directory.listFiles().orEmpty()
        // Leftovers of an interrupted write are never valid snapshots.
        files.filter { it.name.endsWith(TEMP_SUFFIX) }.forEach { it.delete() }
        val index = LinkedHashMap<String, Long>()
        files.filter { it.isFile && DETAIL_NAME.matches(it.name) }
            .sortedBy { it.lastModified() }
            .forEach { index[it.name] = it.length() }
        details = index
        return index
    }

    /** The file name of a Detail: the SHA-256 of its id, so any id is a safe name. */
    private fun detailName(catalogId: String): String = hashedName(catalogId)

    /** A work Detail's file name: the SHA-256 of `work:` and its id, apart from Catalog names. */
    private fun workName(workId: String): String = hashedName("work:$workId")

    private fun hashedName(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) } + ".json"
    }

    companion object {
        const val DISCOVER_FILE: String = "discover.v1.json"
        const val INSCRIPTIONS_FILE: String = "inscriptions-first-page.v1.json"
        const val CALLIGRAPHY_FILE: String = "calligraphy-first-page.v1.json"
        const val DETAILS_DIRECTORY: String = "details.v1"
        const val HISTORY_FILE: String = "history.v1.json"

        /** The 发现 snapshot: 240 entries (20 pages of 12) and 2 MiB of UTF-8 JSON at most. */
        const val MAX_DISCOVER_ENTRIES: Int = 240
        const val MAX_DISCOVER_BYTES: Int = 2 * 1024 * 1024

        /** A stored first page: 1 MiB of UTF-8 JSON at most. */
        const val MAX_LIST_BYTES: Int = 1024 * 1024

        /** Details: 60 files, 512 KiB each and 8 MiB in all at most. */
        const val MAX_DETAILS: Int = 60
        const val MAX_DETAIL_BYTES: Int = 512 * 1024
        const val MAX_DETAILS_TOTAL_BYTES: Long = 8L * 1024 * 1024

        /** The device history file: at most 256 KiB is read (500 entries of the longest ids fit). */
        const val MAX_HISTORY_BYTES: Long = 256L * 1024

        private const val TEMP_SUFFIX = ".tmp"
        private val DETAIL_NAME = Regex("^[0-9a-f]{64}\\.json$")
        private val writer = Json

        /** `filesDir/reader/<identity>/`. */
        fun directory(filesDir: File, readerIdentity: String): File = File(filesDir, "reader/$readerIdentity")
    }
}
