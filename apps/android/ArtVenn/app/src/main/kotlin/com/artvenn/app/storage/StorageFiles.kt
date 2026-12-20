package com.artvenn.app.storage

import android.system.Os
import java.util.Locale
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes

internal const val MIB = 1_048_576L
internal const val CREATION_WARNING = 512 * MIB
internal const val MIN_FREE = 256 * MIB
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
    fun creation(meter: Meter): Long =
        meter.bytes(File(files, "avatar-save")) +
            listOf("standard-publishing", "standard-photo-cache", "local-drafts").sumOf { meter.bytes(File(privateFiles, it)) } +
            listOf("temporary-publishing-photos", "publishing-staging", "temporary-publishing-staging", "publishing-camera")
                .sumOf { meter.bytes(File(cache, it)) }
}

internal fun spaceSize(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < MIB -> String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0)
    else -> String.format(Locale.ROOT, "%.1f MiB", bytes / MIB.toDouble())
}
