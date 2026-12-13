package com.artvenn.app.data

import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogPage
import com.artvenn.model.ContentTarget
import com.artvenn.model.DiscoveryPage
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PublicApiDtoCodec
import com.artvenn.model.UserWork
import com.artvenn.reading.DeviceFavorites
import com.artvenn.reading.DeviceFavoritesCodec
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
 * The content snapshots of one reader identity (M01, M28, N05, N10, N12), under
 * `filesDir/reader/<identity>/`: the delivered 发现 cards, the last successful first page of 碑刻
 * and of 书帖 全部, the opened Catalog and work Details (one least-recently-used set with one set of
 * bounds), the device history and the device favorites. Every file is written atomically (a
 * temporary file in the same directory, synced, then renamed over the old one) and read and decoded
 * on [io] with the tolerant Public API codec (the device lists with their own tolerant codecs). A
 * snapshot that cannot be read back is deleted silently. [clear] removes them all, the device
 * history and the device favorites included.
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

    /** The device favorites once read (null before). */
    private val favoritesState = MutableStateFlow<DeviceFavorites?>(null)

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

    /**
     * An installed update always wins over the APK. An empty file is an intentional withdrawal.
     * Even a corrupt update must never silently resurrect a previously withdrawn package row.
     */
    internal suspend fun readTimelineDirectory(
        bundled: (() -> java.io.InputStream)? = null,
    ): TimelineDirectory? = locked {
        val file = File(root(), TIMELINE_FILE)
        when {
            file.exists() -> if (file.length() in 1L..TimelineDirectory.MAX_BYTES.toLong()) {
                TimelineDirectory.read { file.inputStream() }
            } else null
            bundled != null -> TimelineDirectory.read(bundled)
            else -> null
        }
    }

    internal suspend fun saveTimelineDirectory(value: TimelineDirectory?, current: () -> Boolean) = withContext(io) {
        val bytes = value?.let {
            val text = writer.encodeToString(TimelineDirectory.serializer(), it)
            if ("://" in text) null else text.toByteArray(Charsets.UTF_8).takeIf { data -> data.size <= TimelineDirectory.MAX_BYTES }
        } ?: byteArrayOf()
        locked {
            if (!current()) return@locked
            val target = File(root(), TIMELINE_FILE)
            if (!writeAtomically(target, bytes)) {
                // A full disk cannot leave a previously allowed version visible.
                try {
                    FileOutputStream(target).use { it.fd.sync() }
                } catch (_: IOException) {
                    // The in-memory state stays authoritative even when storage is unavailable.
                }
            }
        }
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
     * A blocked author (A2b B26): removes every stored work Detail of [authorId] and their cards
     * from the stored 发现 snapshot, whichever process stored them. The bounded Detail set (at most
     * [MAX_DETAILS] files) is scanned on [io]; Catalog Details and entries that do not read as a
     * work are left as they are. Answers the removed work ids.
     */
    suspend fun forgetAuthor(authorId: String): List<String> = locked {
        val index = detailIndex()
        val removed = mutableListOf<String>()
        for (name in index.keys.toList()) {
            val file = File(root(), "$DETAILS_DIRECTORY/$name")
            val work = peek(file, UserWork.serializer(), MAX_DETAIL_BYTES) ?: continue
            if (work.authorId != authorId || name != workName(work.id)) continue
            // The index follows the disk: an entry whose file could not be deleted stays indexed,
            // so this process still sees it and a later call tries again.
            if (file.delete() || !file.exists()) {
                index.remove(name)
                removed += work.id
            }
        }
        val discover = File(root(), DISCOVER_FILE)
        peek(discover, DiscoverSnapshot.serializer(), MAX_DISCOVER_BYTES)?.let { snapshot ->
            val kept = snapshot.entries.filterNot { it.card.authorId == authorId }
            if (kept.size != snapshot.entries.size) {
                writeAtomically(discover, encode(DiscoverSnapshot.serializer(), snapshot.copy(entries = kept)))
            }
        }
        removed
    }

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

    /**
     * The device favorites (N10): read from their file on first collection, then every change;
     * empty after [clear].
     */
    val favorites: Flow<DeviceFavorites> = flow {
        if (favoritesState.value == null) readFavorites()
        emitAll(favoritesState.filterNotNull())
    }

    suspend fun readFavorites(): DeviceFavorites = locked { loadFavorites() }

    /**
     * Apply [change] to the device favorites and store the result (bounded by the
     * [DeviceFavorites] rules), all under the store's lock, so concurrent toggles never lose one.
     * Returns the stored favorites, or null (keeping them as they were) when the device refused
     * the write.
     */
    suspend fun updateFavorites(change: (DeviceFavorites) -> DeviceFavorites): DeviceFavorites? = locked {
        val current = loadFavorites()
        val next = change(current)
        if (next == current) return@locked current
        val bytes = DeviceFavoritesCodec.encode(next).toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_FAVORITES_BYTES || !writeAtomically(File(root(), FAVORITES_FILE), bytes)) return@locked null
        favoritesState.value = next
        next
    }

    /** Remove every content snapshot of this identity, its device history and its device favorites. */
    suspend fun clear(): Boolean = locked {
        details = null
        val root = root()
        val removed = root.deleteRecursively() || !root.exists()
        historyState.value = emptyList()
        favoritesState.value = DeviceFavorites.EMPTY
        removed
    }

    /**
     * Remove this identity's content caches (the 发现 cards, the first pages and the Details) and
     * keep its device history and device favorites (A2b ruling 4: an account that leaves keeps its
     * history on the device).
     */
    suspend fun clearContent(): Boolean = locked {
        details = null
        val root = root()
        val kept = setOf(HISTORY_FILE, FAVORITES_FILE)
        root.listFiles().orEmpty().filter { it.name !in kept }.fold(true) { all, file ->
            (file.deleteRecursively() || !file.exists()) && all
        }
    }

    private fun loadFavorites(): DeviceFavorites {
        favoritesState.value?.let { return it }
        val favorites = DeviceFavoritesCodec.decode(readSmallText(File(root(), FAVORITES_FILE), MAX_FAVORITES_BYTES.toLong()))
        favoritesState.value = favorites
        return favorites
    }

    /** The text of [file] when it exists and holds at most [maxBytes], else null. */
    private fun readSmallText(file: File, maxBytes: Long): String? {
        if (!file.isFile || file.length() > maxBytes) return null
        return try {
            file.readText(Charsets.UTF_8)
        } catch (_: IOException) {
            null
        }
    }

    private fun loadHistory(): List<ContentTarget> {
        historyState.value?.let { return it }
        val history = DeviceHistory.decode(readSmallText(File(root(), HISTORY_FILE), MAX_HISTORY_BYTES))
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

    /** Reads [file] as a [serializer] value without deleting anything: null when it does not read as one. */
    private fun <T> peek(file: File, serializer: KSerializer<T>, maxBytes: Int): T? {
        if (!file.isFile || file.length() > maxBytes) return null
        return try {
            PublicApiDtoCodec.decodeWith(file.readText(Charsets.UTF_8), serializer)
        } catch (_: IOException) {
            null
        } catch (_: InvalidPublicApiPayload) {
            null
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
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
        private const val TIMELINE_FILE = "timeline-text.v1.json"
        const val DISCOVER_FILE: String = "discover.v1.json"
        const val INSCRIPTIONS_FILE: String = "inscriptions-first-page.v1.json"
        const val CALLIGRAPHY_FILE: String = "calligraphy-first-page.v1.json"
        const val DETAILS_DIRECTORY: String = "details.v1"
        const val HISTORY_FILE: String = "history.v1.json"
        const val FAVORITES_FILE: String = "favorites.v1.json"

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

        /**
         * The device favorites file: at most 512 KiB is read or written (500 entries of the longest
         * ids, each also reserved in a merge batch, fit).
         */
        const val MAX_FAVORITES_BYTES: Int = 512 * 1024

        private const val TEMP_SUFFIX = ".tmp"
        private val DETAIL_NAME = Regex("^[0-9a-f]{64}\\.json$")
        private val writer = Json

        /** `filesDir/reader/<identity>/`. */
        fun directory(filesDir: File, readerIdentity: String): File = File(filesDir, "reader/$readerIdentity")
    }
}
