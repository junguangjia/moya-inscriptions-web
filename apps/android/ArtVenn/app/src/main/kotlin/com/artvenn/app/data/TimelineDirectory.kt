package com.artvenn.app.data

import com.artvenn.model.Timeline
import java.io.IOException
import java.io.InputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The public, display-only part of GET /community/timeline. Use the same representation in
 * the release asset and its replacement. No media, navigation IDs, counts or viewer state.
 */
@Serializable
internal class TimelineDirectory private constructor(
    val savedAt: Long,
    val timeline: Timeline,
    val portraits: Map<String, Boolean>,
) {
    init {
        require(savedAt > 0 && timeline.entries.isNotEmpty())
        require(timeline.entries.none { it.media != null || it.catalogId != null })
        val ids = timeline.entries.mapTo(HashSet()) { it.id }
        require(ids.size == timeline.entries.size && ids.containsAll(portraits.keys))
    }

    companion object {
        const val ASSET = "timeline-v1.json"
        const val MAX_BYTES = 1024 * 1024

        fun from(timeline: Timeline, savedAt: Long): TimelineDirectory {
            val portraits = mutableMapOf<String, Boolean>()
            val text = timeline.entries.map { entry ->
                entry.media?.let { portraits[entry.id] = it.height > it.width }
                if (entry.media == null && entry.catalogId == null) entry else entry.copy(media = null, catalogId = null)
            }
            return TimelineDirectory(savedAt, Timeline(text), portraits)
        }

        /** Bound even a compressed or malformed asset, and do not expose decoder messages. */
        fun read(open: () -> InputStream): TimelineDirectory? = try {
            open().buffered().use { input ->
                val bytes = ByteArray(MAX_BYTES + 1)
                var size = 0
                while (size < bytes.size) {
                    val count = input.read(bytes, size, bytes.size - size)
                    if (count < 0) break
                    if (count == 0) return null
                    size += count
                }
                if (size !in 1..MAX_BYTES) return null
                val text = bytes.decodeToString(0, size, throwOnInvalidSequence = true)
                if ("://" in text) null else Json.decodeFromString(serializer(), text)
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
