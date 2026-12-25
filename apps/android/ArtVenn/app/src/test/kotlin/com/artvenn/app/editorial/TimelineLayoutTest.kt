package com.artvenn.app.editorial

import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.model.Timeline
import com.artvenn.model.TimelineEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineLayoutTest {
    @Test
    fun staleDirectoryCanBridgeARefreshOnlyForTheSameReaderAndContentRevision() {
        val reader = DiscussionReader("reader", 1, "reader")
        val page = TimelineSnapshot(reader, 8, TimelineIndex(Timeline(listOf(entry("row", 100)))), 1_000)
        assertTrue(page.isFresh(60_999))
        assertFalse(page.isFresh(61_000))
        assertTrue(page.canShow(reader, 8, 86_400_999))
        assertFalse(page.canShow(reader, 8, 86_401_000))
        assertFalse(page.canShow(reader, 8, 999))
        assertFalse(page.canShow(reader.copy(revision = 2), 8, 1_001))
        assertFalse(page.canShow(reader.copy(confirmedAccountId = null), 8, 1_001))
        assertFalse(page.canShow(reader, 9, 1_001))
    }

    @Test
    fun foldedRowsCanBeReusedWhenOpeningGroupsAndReturningToTheList() {
        val records = listOf(entry("a", 101, group = "group"), entry("b", 102, group = "group"),
            entry("c", 103, group = "group"), entry("other", 104))
        val index = TimelineIndex(Timeline(records))
        val group = index.folded.filterIsInstance<TimelineRow.Group>().single()
        val shown = expandTimelineGroups(index.folded, setOf(group.key))
        assertEquals(listOf("a", "b", "c", "other"), shown.entryIds())
        assertEquals(listOf("other"), index.folded.entryIds())
        assertSame(index.folded, expandTimelineGroups(index.folded, emptySet()))
        assertEquals(4, index.entryCounts["商"])
        assertEquals(2, index.rail.first().rowIndices.size)
        assertEquals(5, timelineRailCells(shown).first().rowIndices.size)
    }

    @Test
    fun countsAreSparseAndScopedToTheReaderAndContentRevision() {
        val reader = DiscussionReader("test", 1, "test")
        val counts = TimelineCountsSnapshot(reader, 4, mapOf("known" to 2L), readAt = 0)
        assertEquals(2L, counts.count(reader, 4, "known", 1))
        assertEquals(0L, counts.count(reader, 4, "absent", 1))
        assertNull(counts.count(reader, 5, "known", 1))
        assertNull(counts.count(reader, 4, "absent", 60_000))
        assertNull(counts.count(reader.copy(revision = 2), 4, "known", 1))
        assertNull(counts.count(reader.copy(confirmedAccountId = null), 4, "absent", 1))
    }

    @Test
    fun onlyAnUnknownCountWithoutACatalogProbesAndErrorsStillOpenTheEntry() = runTest {
        val term = entry("term", 900)
        val probes = mutableListOf<Int>()
        val probe: suspend (Int) -> Int = { probes.add(it); 2 }
        assertFalse(timelineDeckOpens(term, 0, probe))
        assertTrue(timelineDeckOpens(term, 1, probe))
        assertTrue(timelineDeckOpens(term.copy(catalogId = "catalog-one"), null, probe))
        assertTrue(probes.isEmpty())
        assertTrue(timelineDeckOpens(term, null, probe))
        assertEquals(listOf(1), probes)
        assertFalse(timelineDeckOpens(term, null) { 0 })
        assertFalse(timelineDeckOpens(term, null) { error("offline") })
        val cancelled = runCatching { timelineDeckOpens(term, null) { throw CancellationException() } }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
    }

    @Test
    fun pendingTapStaysOnTheListAndOnlyTheNewestRowCanOpen() = runTest {
        val shown = mutableListOf<Pair<String, Boolean>>()
        val open = TimelineRowOpen({ true }) { row, deck -> shown.add(row.id to deck) }
        val a = entry("a", 900)
        val b = entry("b", 901)
        open.select(a, null)
        val first = checkNotNull(open.pending)
        val delayed = CompletableDeferred<Int>()
        val call = launch(start = CoroutineStart.UNDISPATCHED) {
            open.resolve(first) { size ->
                assertEquals(1, size)
                delayed.await()
            }
        }
        open.select(a, null)
        assertSame(first, open.pending)
        assertTrue(shown.isEmpty())
        open.select(b, null)
        val second = checkNotNull(open.pending)
        delayed.complete(1)
        call.join()
        assertSame(second, open.pending)
        assertTrue(shown.isEmpty())
        open.resolve(second) { error("offline") }
        assertEquals(listOf("b" to false), shown)
        assertNull(open.pending)

        open.select(a, null)
        open.resolve(checkNotNull(open.pending)) { 3 }
        assertEquals("a" to true, shown.last())
        assertNull(open.pending)
    }

    @Test
    fun aKnownRowCancelsTheProbeAndBackOrReaderChangesDiscardLateAnswers() = runTest {
        var current = true
        val shown = mutableListOf<Pair<String, Boolean>>()
        val open = TimelineRowOpen({ current }) { row, deck -> shown.add(row.id to deck) }
        val row = entry("row", 900)
        open.select(row, null)
        open.resolve(checkNotNull(open.pending)) {
            open.select(entry("known", 902), 0L)
            12
        }
        assertEquals(listOf("known" to false), shown)
        assertNull(open.pending)

        open.select(row, null)
        val cancelled = checkNotNull(open.pending)
        open.resolve(cancelled) {
            open.cancel(cancelled)
            open.select(row, null)
            1
        }
        val retry = checkNotNull(open.pending)
        open.resolve(retry) {
            current = false
            error("reader or content revision changed")
        }
        assertNull(open.pending)
        open.select(row, 1L)
        assertEquals(listOf("known" to false), shown)
    }

    @Test
    fun rowHandoffIsScopedAndAnOldCompositionCannotConsumeANewerTap() {
        val opening = TimelineOpening()
        val reader = DiscussionReader("test", 1, "test")
        val row = entry("row", 900)
        opening.stage(reader, 5, row, deck = false)
        assertNull(opening.forLayer(reader.copy(revision = 2), 5, row.id))
        assertNull(opening.forLayer(reader, 6, row.id))
        assertNull(opening.forLayer(reader, 5, "another"))
        val first = checkNotNull(opening.forLayer(reader, 5, row.id))
        assertSame(row, first.entry)
        assertFalse(first.deck)
        opening.stage(reader, 5, row, deck = true)
        opening.consumed(first)
        val second = checkNotNull(opening.forLayer(reader, 5, row.id))
        assertTrue(second.deck)
        opening.consumed(second)
        assertNull(opening.forLayer(reader, 5, row.id))
    }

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
