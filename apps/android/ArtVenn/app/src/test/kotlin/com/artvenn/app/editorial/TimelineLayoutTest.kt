package com.artvenn.app.editorial

import com.artvenn.model.TimelineEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TimelineLayoutTest {
    @Test
    fun curatedGroupsFoldWithoutHidingUnrelatedOrUndatedRecords() {
        val records = listOf(
            entry("one", -950, true, "stone"),
            entry("other", -940),
            entry("two", -910, true, "stone"),
            entry("three", -900, true, "stone"),
            entry("undated", -900, false, "stone"),
            entry("pair-one", -890, true, "pair"),
            entry("pair-two", -885, true, "pair"),
        )
        val folded = timelineRows(records, emptySet())
        val group = folded.filterIsInstance<TimelineRow.Group>().single()
        assertEquals("stone", group.title)
        assertEquals(3, group.size)
        assertEquals(listOf("other", "undated", "pair-one", "pair-two"),
            folded.filterIsInstance<TimelineRow.Record>().map { it.entry.id })
        assertEquals(listOf("one", "two", "three", "other", "undated", "pair-one", "pair-two"),
            timelineRows(records, setOf(group.groupKey)).filterIsInstance<TimelineRow.Record>().map { it.entry.id })
    }

    @Test
    fun yearSearchNeverAnchorsToUndatedEntriesAndPreservesSignedYears() {
        val records = listOf(entry("before", -900), entry("unknown", 10, false), entry("after", 100))
        assertEquals(2, timelineNearestIndex(records, 10))
        assertEquals(0, timelineNearestIndex(records, -840))
        assertEquals("约前900", timelineYearText(-900))
        assertEquals("前841", timelineYearText(-841))
        assertEquals(-1150, timelineRequestedYear("前１１５０"))
        assertNull(timelineRequestedYear("-0"))
        assertNull(timelineRequestedYear("3001"))
    }

    private fun entry(id: String, year: Int, axis: Boolean = true, group: String? = null) = TimelineEntry(
        id, id, id, "商", "year", year, year, null, false, axis,
        null, group, group, null, null, null, null,
    )
}
