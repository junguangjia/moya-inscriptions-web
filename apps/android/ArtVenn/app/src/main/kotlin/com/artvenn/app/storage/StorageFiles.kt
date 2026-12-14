package com.artvenn.app.storage

import android.system.Os
import com.artvenn.app.data.ReaderSnapshotStore
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

internal const val MIB = 1_048_576L
internal const val IMAGE_BYTES = 128 * MIB
internal const val READING_BYTES = 24 * MIB
internal const val INBOX_BYTES = 32 * MIB
internal const val CACHE_BYTES = IMAGE_BYTES + READING_BYTES + INBOX_BYTES + 8 * MIB
internal const val CREATION_WARNING = 512 * MIB
internal const val MIN_FREE = 256 * MIB
internal val readerName = Regex("[A-Za-z0-9_-]{1,64}")

/** Stream bounded app-owned directories without following symbolic links. */
internal fun children(directory: File, limit: Int, visit: (File) -> Unit): Boolean {
    if (Files.isSymbolicLink(directory.toPath())) return false
    return try {
        Files.newDirectoryStream(directory.toPath()).use { rows ->
            var seen = 0
            for (entry in rows) {
                if (++seen > limit || Files.isSymbolicLink(entry)) return false
                visit(entry.toFile())
            }
        }
        true
    } catch (_: NoSuchFileException) {
        true
    } catch (_: IOException) {
        false
    } catch (_: java.nio.file.DirectoryIteratorException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

internal const val PORTRAIT_FILE = "profile-display.v1.json"
private val snapshots = setOf(
    PORTRAIT_FILE,
    ReaderSnapshotStore.DISCOVER_FILE, ReaderSnapshotStore.INSCRIPTIONS_FILE, ReaderSnapshotStore.CALLIGRAPHY_FILE,
)
private val detail = Regex("[0-9a-f]{64}\\.json")
internal fun snapshotName(name: String, insideDetails: Boolean): Boolean {
    val base = if (name.endsWith(".tmp")) {
        if (!name.substringAfter(".json", "").removeSuffix(".tmp").let { it.isNotEmpty() && it.all(Char::isDigit) }) return false
        name.substringBefore(".json") + ".json"
    } else name
    return if (insideDetails) detail.matches(base) else base in snapshots
}

internal class Meter(private var remaining: Int = 16_384) {
    var complete = true
        private set

    // A link, a special file or a failed read: trimming cannot make such a walk complete.
    private var blocked = false

    /** The walk stopped only at its node budget, never at a link or a failed read. */
    val exhausted: Boolean get() = !complete && !blocked
    private val seen = HashSet<Any>()

    fun bytes(root: File, depth: Int = 3, include: (File) -> Boolean = { true }): Long {
        if (remaining <= 0) {
            complete = false
            return 0
        }
        val attrs = try {
            Files.readAttributes(root.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return 0
        } catch (_: IOException) {
            complete = false
            blocked = true
            return 0
        }
        remaining--
        if (attrs.isDirectory && depth > 0) {
            var sum = 0L
            val limit = remaining
            var visited = 0
            if (!children(root, limit) { visited++; sum += bytes(it, depth - 1, include) }) {
                complete = false
                // children() stops after exactly [limit] entries only when there are more of them.
                if (visited < limit) blocked = true
            }
            return sum
        }
        if (!attrs.isRegularFile) {
            complete = false
            blocked = true
            return 0
        }
        if (!include(root) || attrs.fileKey()?.let { !seen.add(it) } == true) return 0
        val allocated = runCatching { Os.lstat(root.path).st_blocks * 512L }.getOrDefault(0L)
        return maxOf(attrs.size(), allocated)
    }
}

internal class StorageFiles(val files: File, val cache: File, val privateFiles: File) {
    val readers = File(files, "reader")
    val images = File(cache, "images")
    val inbox = File(privateFiles, "local-inbox")
    val directory = File(privateFiles, "public-timeline")

    fun reading(meter: Meter): Long = meter.bytes(readers) {
        val parent = it.parentFile
        val nested = parent?.name == ReaderSnapshotStore.DETAILS_DIRECTORY
        val reader = if (nested) parent?.parentFile else parent
        reader != null && reader.parentFile == readers && readerName.matches(reader.name) && snapshotName(it.name, nested)
    }

    fun creation(meter: Meter): Long =
        meter.bytes(File(files, "avatar-save")) +
            listOf("standard-publishing", "standard-photo-cache", "local-drafts").sumOf { meter.bytes(File(privateFiles, it)) } +
            listOf("temporary-publishing-photos", "publishing-staging", "temporary-publishing-staging", "publishing-camera")
                .sumOf { meter.bytes(File(cache, it)) }
}
