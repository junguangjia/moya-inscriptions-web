package com.artvenn.app.editorial

import com.artvenn.model.Timeline
import com.artvenn.model.TimelineEntry
import java.time.Year

internal data class TimelineChapter(
    val id: String,
    val firstYear: Int,
    val lastYear: Int?,
    val title: String = id,
    val shortTitle: String = id,
    val note: String? = null,
)

internal val timelineChapters = listOf(
    TimelineChapter("商", -1250, -1046, "晚商", "晚商", "甲骨文与金文并见"),
    TimelineChapter("西周", -1046, -771, note = "金文鼎盛"),
    TimelineChapter("春秋", -770, -476),
    TimelineChapter("战国", -475, -221),
    TimelineChapter("秦", -221, -207),
    TimelineChapter("西汉", -206, 23, "西汉 · 新莽"),
    TimelineChapter("东汉", 25, 220),
    TimelineChapter("三国", 220, 280),
    TimelineChapter("两晋", 265, 420),
    TimelineChapter("南北朝", 420, 589),
    TimelineChapter("隋", 581, 618),
    TimelineChapter("唐", 618, 907),
    TimelineChapter("五代十国", 907, 979),
    TimelineChapter("宋辽金夏", 960, 1279),
    TimelineChapter("元", 1271, 1368),
    TimelineChapter("明", 1368, 1644),
    TimelineChapter("清", 1644, 1911),
    TimelineChapter("民国", 1912, 1949),
    TimelineChapter("当代", 1949, null),
)

private val timelineChapterById = timelineChapters.associateBy(TimelineChapter::id)

internal enum class TimelineAxisMark { YEAR, RANGE, MULTI, DISPUTE, NONE }

internal sealed interface TimelineRow {
    val key: String
    val chapter: TimelineChapter

    data class Chapter(override val chapter: TimelineChapter, val count: Int) : TimelineRow {
        override val key: String get() = "chapter:${chapter.id}"
    }
    data class Gap(override val chapter: TimelineChapter, val nextYear: Int, val elapsed: Int) : TimelineRow {
        override val key: String get() = "gap:${chapter.id}:$nextYear"
    }
    data class Undated(override val chapter: TimelineChapter) : TimelineRow {
        override val key: String get() = "undated:${chapter.id}"
    }
    data class Today(override val chapter: TimelineChapter, val year: Int) : TimelineRow {
        override val key: String = "timeline:now"
    }
    data class Entry(
        override val chapter: TimelineChapter,
        val entry: TimelineEntry,
        val years: List<String>,
        val mark: TimelineAxisMark,
        val inGroup: Boolean = false,
        val projectedPortrait: Boolean? = null,
    ) : TimelineRow {
        override val key: String get() = "entry:${entry.id}"
    }
    data class Group(
        override val chapter: TimelineChapter,
        override val key: String,
        val members: List<TimelineEntry>,
        val years: List<String>,
        val mark: TimelineAxisMark,
        val open: Boolean,
    ) : TimelineRow
}

internal data class TimelineRailCell(val glyph: String, val chapters: List<TimelineChapter>, val rowIndices: List<Int>) {
    val label: String get() = chapters.joinToString("、", transform = TimelineChapter::shortTitle)
}

internal data class TimelinePosition(val chapterId: String, val name: String, val year: Int?, val yearLabel: String?) {
    val label: String get() = if (year == null) listOfNotNull(name, yearLabel).joinToString(" · ")
        else listOfNotNull(yearLabel, name).joinToString(" · ")
}

private fun plainTimelineYear(year: Int): String = if (year < 0) "前${-year}" else "$year"

internal fun timelineYearText(year: Int): String = (if (year < -841) "约" else "") + plainTimelineYear(year)

private fun yearLines(first: Int, last: Int): List<String> =
    if (first == last) listOf(timelineYearText(first)) else listOf(timelineYearText(first), "–${plainTimelineYear(last)}")

internal fun timelineYearRange(first: Int, last: Int?): String =
    if (last == null) "${timelineYearText(first)}–" else yearLines(first, last).joinToString("")

private val timelineYearInput = Regex("^([前−-])?([0-9]{1,4})$")
internal fun timelineRequestedYear(value: String): Int? {
    val normalized = value.trim().map { digit ->
        if (digit in '０'..'９') '0' + (digit - '０') else digit
    }.joinToString("")
    val match = timelineYearInput.matchEntire(normalized) ?: return null
    val year = match.groupValues[2].toInt().takeIf { it in 1..3000 } ?: return null
    return if (match.groupValues[1].isNotEmpty()) -year else year
}

private fun TimelineEntry.mark(): TimelineAxisMark = when {
    disputed -> TimelineAxisMark.DISPUTE
    precision == "multi" -> TimelineAxisMark.MULTI
    precision == "year" -> TimelineAxisMark.YEAR
    else -> TimelineAxisMark.RANGE
}

private fun elapsedTimelineYears(previous: Int, next: Int): Int =
    next - previous - if (previous < 0 && next > 0) 1 else 0

/** Keep the expensive chapter and date grouping once per loaded directory. */
internal class TimelineIndex(val timeline: Timeline, val projectedMedia: Map<String, Boolean>? = null) {
    val projected = projectedMedia != null
    val folded = timelinePhoneRows(timeline.entries, emptySet(), projectedMedia = projectedMedia.orEmpty())
    val rail = timelineRailCells(folded)
    val entryCounts = timeline.entries.groupingBy(TimelineEntry::chapter).eachCount()
}

internal fun expandTimelineGroups(folded: List<TimelineRow>, expanded: Set<String>): List<TimelineRow> {
    if (expanded.isEmpty()) return folded
    return buildList {
        for (row in folded) {
            if (row is TimelineRow.Group && row.key in expanded) {
                add(row.copy(open = true))
                for (member in row.members) {
                    add(TimelineRow.Entry(row.chapter, member, emptyList(), TimelineAxisMark.NONE, inGroup = true))
                }
            } else add(row)
        }
    }
}

internal fun timelinePhoneRows(
    entries: List<TimelineEntry>,
    expanded: Set<String>,
    currentYear: Int = Year.now().value,
    projectedMedia: Map<String, Boolean> = emptyMap(),
): List<TimelineRow> {
    val byChapter = entries.sortedBy(TimelineEntry::startYear).groupBy(TimelineEntry::chapter)
    val extra = byChapter.filterKeys { it !in timelineChapterById }.map { (id, items) ->
        TimelineChapter(id, items.first().startYear, items.maxOf(TimelineEntry::endYear))
    }
    val folded = buildList<TimelineRow> {
        for (chapter in timelineChapters + extra) {
            val members = byChapter[chapter.id].orEmpty()
            add(TimelineRow.Chapter(chapter, members.size))
            val (axis, undated) = members.partition(TimelineEntry::onAxis)
            appendTimelineEntries(chapter, axis, "axis", true, projectedMedia)
            if (undated.isNotEmpty()) {
                add(TimelineRow.Undated(chapter))
                appendTimelineEntries(chapter, undated, "undated", false, projectedMedia)
            }
            if (chapter.id == "当代") add(TimelineRow.Today(chapter, currentYear))
        }
    }
    return expandTimelineGroups(folded, expanded)
}

private data class TimelineClusterItem(val group: String?, val entries: List<TimelineEntry>) {
    val year: Int get() = entries.first().startYear
    fun rank(projectedMedia: Map<String, Boolean>): Int =
        if (group != null) 1 else if (entries.first().media != null || entries.first().id in projectedMedia) 0 else 2
}

private fun MutableList<TimelineRow>.appendTimelineEntries(
    chapter: TimelineChapter,
    entries: List<TimelineEntry>,
    scope: String,
    dated: Boolean,
    projectedMedia: Map<String, Boolean>,
) {
    val groups = entries.filter { it.groupId != null }.groupBy(TimelineEntry::groupId).filterValues { it.size >= 3 }
    val emitted = HashSet<String>()
    val items = buildList {
        for (entry in entries) {
            val id = entry.groupId
            if (id == null || id !in groups) add(TimelineClusterItem(null, listOf(entry)))
            else if (emitted.add(id)) add(TimelineClusterItem("$scope:${chapter.id}:$id", groups.getValue(id)))
        }
    }
    val clusters = if (dated) items.groupBy(TimelineClusterItem::year).values else items.map { listOf(it) }
    var previous: Int? = null
    for (cluster in clusters) {
        val year = cluster.first().year
        if (dated) {
            val gap = previous?.let { elapsedTimelineYears(it, year) }
            if (gap != null && gap >= 20) add(TimelineRow.Gap(chapter, year, gap))
            previous = year
        }
        val printed = HashSet<List<String>>()
        for (item in if (dated) cluster.sortedBy { it.rank(projectedMedia) } else cluster) {
            val first = item.entries.first()
            val lastYear = item.entries.maxOf(TimelineEntry::endYear)
            val lines = if (dated) yearLines(first.startYear, lastYear).takeIf { printed.add(it) }.orEmpty() else emptyList()
            if (item.group == null) {
                val mark = if (!dated || (lines.isEmpty() && !first.disputed)) TimelineAxisMark.NONE else first.mark()
                add(TimelineRow.Entry(chapter, first, lines, mark, projectedPortrait = projectedMedia[first.id]))
                continue
            }
            val mark = when {
                lines.isEmpty() -> TimelineAxisMark.NONE
                first.startYear == lastYear -> TimelineAxisMark.YEAR
                else -> TimelineAxisMark.RANGE
            }
            add(TimelineRow.Group(chapter, item.group, item.entries, lines, mark, open = false))
        }
    }
}

internal fun timelineRailCells(rows: List<TimelineRow>): List<TimelineRailCell> {
    val glyphs = listOf("商", "周", "春", "战", "秦", "汉", "三", "晋", "南", "隋", "唐", "五", "宋", "元", "明", "清", "民", "今")
    val groups = timelineChapters.map(::listOf).toMutableList()
    groups[5] = groups[5] + groups.removeAt(6)
    val indices = HashMap<String, MutableList<Int>>()
    rows.forEachIndexed { at, row ->
        if (row is TimelineRow.Entry || row is TimelineRow.Group) {
            indices.getOrPut(row.chapter.id) { mutableListOf() }.add(at)
        }
    }
    return glyphs.zip(groups) { glyph, chapters ->
        TimelineRailCell(glyph, chapters, chapters.flatMap { indices[it.id].orEmpty() })
    }
}

internal fun timelineRowAtFraction(cell: TimelineRailCell, fraction: Float): Int? {
    if (cell.rowIndices.isEmpty()) return null
    val index = (fraction.coerceIn(0f, 1f) * cell.rowIndices.size).toInt().coerceAtMost(cell.rowIndices.lastIndex)
    return cell.rowIndices[index]
}

internal fun timelineNearestRow(rows: List<TimelineRow>, year: Int, chapterId: String? = null): Int? {
    var best: Int? = null
    var bestYear = Int.MAX_VALUE
    var last: Int? = null
    for ((index, row) in rows.withIndex()) {
        if (chapterId != null && row.chapter.id != chapterId) continue
        val date = when (row) {
            is TimelineRow.Entry -> row.entry.startYear.takeIf { row.entry.onAxis && !row.inGroup }
            is TimelineRow.Group -> row.members.first().startYear.takeIf { row.members.first().onAxis }
            else -> null
        } ?: continue
        last = index
        if (date >= year && date < bestYear) {
            best = index
            bestYear = date
        }
    }
    return best ?: if (chapterId == null) last else rows.indexOfFirst { it.chapter.id == chapterId }.takeIf { it >= 0 }
}

internal fun timelinePositionAt(rows: List<TimelineRow>, rowIndex: Int): TimelinePosition? {
    val row = rows.getOrNull(rowIndex) ?: return null
    val chapter = row.chapter
    val candidate = when (row) {
        is TimelineRow.Chapter -> rows.getOrNull(rowIndex + 1)?.takeIf { it.chapter == chapter } ?: row
        is TimelineRow.Gap -> rows.getOrNull(rowIndex + 1) ?: row
        else -> row
    }
    val entry = when (candidate) {
        is TimelineRow.Entry -> candidate.entry
        is TimelineRow.Group -> candidate.members.first()
        else -> null
    }
    return when {
        candidate is TimelineRow.Today -> TimelinePosition(chapter.id, "今", candidate.year, candidate.year.toString())
        candidate is TimelineRow.Undated || entry?.onAxis == false -> TimelinePosition(chapter.id, chapter.shortTitle, null, "年代不详")
        entry != null -> TimelinePosition(chapter.id, entry.polity ?: chapter.shortTitle, entry.startYear, timelineYearText(entry.startYear))
        else -> TimelinePosition(chapter.id, chapter.title, chapter.firstYear, timelineYearText(chapter.firstYear))
    }
}

internal fun timelineReignMatches(entries: List<TimelineEntry>, query: String): List<TimelineEntry> =
    query.trim().takeIf(String::isNotBlank)?.let { searched ->
        val candidates = entries.sortedBy(TimelineEntry::startYear)
            .filter { it.onAxis && it.dateLabel?.startsWith(searched) == true }
            .groupBy(TimelineEntry::chapter)
        (timelineChapters.map(TimelineChapter::id) + candidates.keys).distinct()
            .mapNotNull { candidates[it]?.firstOrNull() }
    }.orEmpty()
