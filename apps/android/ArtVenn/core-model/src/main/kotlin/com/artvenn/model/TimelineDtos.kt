package com.artvenn.model

import kotlinx.serialization.Serializable

private val TIMELINE_ENTRY_ID = Regex("^[a-z0-9-]{1,64}$")
private const val MAX_TIMELINE_ENTRIES = 5_000

public fun isTimelineEntryId(value: String): Boolean = TIMELINE_ENTRY_ID.matches(value)

@Serializable
public data class Timeline(public val entries: List<TimelineEntry>) {
    init { require(entries.size <= MAX_TIMELINE_ENTRIES) }
}

/** The order, overlapping years, and off-axis entries are retained as sent by the server. */
@Serializable
public data class TimelineEntry(
    public val id: String,
    public val title: String,
    public val fullTitle: String,
    public val chapter: String,
    public val precision: String,
    public val startYear: Int,
    public val endYear: Int,
    public val dateLabel: String?,
    public val disputed: Boolean,
    public val onAxis: Boolean,
    public val catalogId: String?,
    public val groupId: String?,
    public val groupTitle: String?,
    public val holder: String?,
    public val polity: String?,
    public val province: String?,
    public val media: CatalogMedia?,
) {
    init {
        require(isTimelineEntryId(id) && !chapter.isBlank() && !precision.isBlank())
        require(startYear in -3_000..3_000 && startYear != 0)
        require(endYear in startYear..3_000 && endYear != 0)
        require((groupId == null) == (groupTitle == null))
        require(groupId == null || isTimelineEntryId(groupId))
        require(catalogId == null || (isPublicUserId(catalogId) && catalogId != "." && catalogId != ".."))
        require(listOfNotNull(title, fullTitle, dateLabel, groupTitle, holder, polity, province).all {
            it.isNotBlank() && it.length <= 200 && '\u0000' !in it
        })
    }

    // A catalog rendition can carry an opaque authorizing URL.
    override fun toString(): String = "TimelineEntry(id=$id)"
}

@Serializable
public data class TimelinePostCounts(public val counts: Map<String, Long>) {
    init {
        require(counts.size <= MAX_TIMELINE_ENTRIES && counts.all { (id, count) ->
            isTimelineEntryId(id) && count in 1..Int.MAX_VALUE.toLong()
        })
    }
}

@Serializable
public data class ContentTimelineEntry(public val entry: TimelineEntryLink?)

@Serializable
public data class TimelineEntryLink(public val id: String, public val title: String, public val fullTitle: String) {
    init {
        require(isTimelineEntryId(id))
        require(title.isNotBlank() && fullTitle.isNotBlank() && title.length <= 200 && fullTitle.length <= 200)
    }
}
