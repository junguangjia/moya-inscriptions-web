package com.artvenn.app.editorial

import com.artvenn.model.TimelineEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineLayoutTest {
    @Test
    fun chapterOrderFoldsCuratedGroupsAndPlacesUndatedEntriesAfterDatedEntries() {
        val records = listOf(
            entry("one", -950, group = "stone"),
            entry("other", -940),
            entry("two", -910, group = "stone"),
            entry("three", -900, group = "stone"),
            entry("undated", -941, axis = false, group = "stone"),
            entry("pair-one", -890, group = "pair"),
            entry("pair-two", -885, group = "pair"),
        )
        val folded = timelinePhoneRows(records, emptySet(), 2026)
        val group = folded.filterIsInstance<TimelineRow.Group>().single()
        assertEquals("stone", group.members.first().groupTitle)
        assertEquals(3, group.members.size)
        assertEquals(listOf("other", "pair-one", "pair-two", "undated"), folded.entryIds())
        assertEquals(listOf("one", "two", "three", "other", "pair-one", "pair-two", "undated"),
            timelinePhoneRows(records, setOf(group.key), 2026).entryIds())
        assertEquals("商", folded.filterIsInstance<TimelineRow.Undated>().single().chapter.id)
    }

    @Test
    fun yearSearchNeverAnchorsToUndatedEntriesAndPreservesSignedYears() {
        val rows = timelinePhoneRows(listOf(entry("before", -900), entry("unknown", 10, axis = false), entry("after", 100)), emptySet())
        assertEquals("after", (rows[timelineNearestRow(rows, 10)!!] as TimelineRow.Entry).entry.id)
        assertEquals("after", (rows[timelineNearestRow(rows, -840)!!] as TimelineRow.Entry).entry.id)
        assertEquals("before", (rows[timelineNearestRow(rows, -1000)!!] as TimelineRow.Entry).entry.id)
        assertEquals("约前900", timelineYearText(-900))
        assertEquals("前841", timelineYearText(-841))
        assertEquals(-1150, timelineRequestedYear("前１１５０"))
        assertNull(timelineRequestedYear("-0"))
        assertNull(timelineRequestedYear("3001"))
    }

    @Test
    fun theHanRailCellScrubsBothChaptersAndClampsAtEitherEnd() {
        val rows = timelinePhoneRows(listOf(entry("west", 1, chapter = "西汉"), entry("east", 96, chapter = "东汉")), emptySet())
        val cells = timelineRailCells(rows)
        assertEquals(18, cells.size)
        val han = cells.single { it.glyph == "汉" }
        assertEquals(listOf("西汉", "东汉"), han.chapters.map(TimelineChapter::id))
        assertEquals("west", (rows[timelineRowAtFraction(han, -1f)!!] as TimelineRow.Entry).entry.id)
        assertEquals("east", (rows[timelineRowAtFraction(han, 1f)!!] as TimelineRow.Entry).entry.id)
        assertNull(timelineRowAtFraction(cells.first(), 0.2f))
    }

    @Test
    fun duplicateDatesPrintOnceButEachDisputeKeepsItsRedCircle() {
        val rows = timelinePhoneRows(listOf(entry("ordinary", -800), entry("variant", -800, disputed = true)), emptySet())
        val entries = rows.filterIsInstance<TimelineRow.Entry>()
        assertEquals(listOf("前800"), entries[0].years)
        assertTrue(entries[1].years.isEmpty())
        assertEquals(TimelineAxisMark.DISPUTE, entries[1].mark)
    }

    @Test
    fun theReignInputMatchesBeginningOfLabelOncePerChapter() {
        val entries = listOf(
            entry("early", 713, label = "开元元年", chapter = "唐"),
            entry("later", 720, label = "开元八年", chapter = "唐"),
            entry("prefix", 917, label = "乾亨·开元", chapter = "五代十国"),
            entry("unknown", 1000, label = "开元", chapter = "宋辽金夏", axis = false),
        )
        assertEquals(listOf("early"), timelineReignMatches(entries, " 开元 ").map(TimelineEntry::id))
    }

    private fun List<TimelineRow>.entryIds() = filterIsInstance<TimelineRow.Entry>().map { it.entry.id }

    private fun entry(
        id: String, year: Int, axis: Boolean = true, group: String? = null, disputed: Boolean = false,
        label: String? = null, chapter: String = "商",
    ) = TimelineEntry(id, id, id, chapter, "year", year, year, label, disputed, axis,
        null, group, group, null, null, null, null)
}
