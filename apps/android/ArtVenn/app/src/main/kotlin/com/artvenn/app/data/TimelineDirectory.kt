package com.artvenn.app.data

import com.artvenn.model.Timeline
import kotlinx.serialization.Serializable

/**
 * Display-only public directory. No viewer counts, credential-bearing media or routing authority.
 * A Boolean per illustrated entry keeps the two stage shapes and same-year ordering stable.
 */
@Serializable
internal class TimelineDirectory private constructor(
    val savedAt: Long,
    val timeline: Timeline,
    val portraits: Map<String, Boolean>,
) {
    init {
        require(savedAt > 0 && timeline.entries.isNotEmpty())
        require(timeline.entries.none { it.media != null })
        val ids = timeline.entries.mapTo(HashSet()) { it.id }
        require(ids.size == timeline.entries.size && ids.containsAll(portraits.keys))
    }

    fun age(now: Long): Long? = (now - savedAt).takeIf { it in 0L until MAX_AGE_MS }

    companion object {
        const val MAX_AGE_MS = 30 * 60_000L

        fun from(timeline: Timeline, savedAt: Long): TimelineDirectory {
            val portraits = mutableMapOf<String, Boolean>()
            val text = timeline.entries.map { entry ->
                val media = entry.media ?: return@map entry
                portraits[entry.id] = media.height > media.width
                entry.copy(media = null)
            }
            return TimelineDirectory(savedAt, Timeline(text), portraits)
        }
    }
}
