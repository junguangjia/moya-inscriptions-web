package com.artvenn.reading

import com.artvenn.model.CatalogKind
import com.artvenn.model.WorkAuthorshipKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DetailReadingSectionTest {
    private val catalog = CatalogDetailPresentation(
        "record", CatalogKind.INSCRIPTION, "", emptyList(), null, null,
        emptyList(), emptyList(), emptyList(), emptyList(),
    )
    private val work = WorkDetailPresentation(
        "work", "author", "name", null, "", null, null, null, true, null, emptyList(),
    )

    @Test
    fun emptyAndSparseRecordsHaveNoExtraDestinations() {
        assertTrue(catalog.readingSections().isEmpty())
        val blank = catalog.copy(
            title = "  ", aliases = listOf("\t"), summary = "\n", periodLabel = "　",
            facts = listOf(DetailFact(DetailFactLabel.REGION, "  ")),
            sections = listOf(DetailSection(DetailSectionKey.TRANSCRIPTION, "　\n")),
        )
        assertTrue(blank.readingSections().isEmpty())
        for (lead in listOf(catalog.copy(title = "题"), catalog.copy(aliases = listOf("别名")),
            catalog.copy(periodLabel = "唐"), catalog.copy(summary = "导语"))) {
            assertEquals(listOf(DetailReadingSection.OVERVIEW), lead.readingSections())
        }
    }

    @Test
    fun catalogKeepsTheFullWebOrderAndSkipsWhitespaceSections() {
        val full = catalog.copy(
            title = "题", facts = listOf(DetailFact(DetailFactLabel.REGION, "地区")),
            sections = DetailSectionKey.entries.map { DetailSection(it, "长".repeat(100_000)) },
            sourceCitations = listOf(DetailCitation("来源", null, null, emptyList())),
        )
        val expected = listOf(
            DetailReadingSection.OVERVIEW, DetailReadingSection.FACTS, DetailReadingSection.DESCRIPTION,
            DetailReadingSection.TRANSCRIPTION, DetailReadingSection.HISTORICAL_CONTEXT,
            DetailReadingSection.SCHOLARLY_RESEARCH, DetailReadingSection.SOURCES,
        )
        assertEquals(expected, full.readingSections())
        val partial = full.copy(sections = full.sections.map {
            if (it.key == DetailSectionKey.TRANSCRIPTION) it.copy(text = "\n \t") else it
        })
        assertEquals(expected - DetailReadingSection.TRANSCRIPTION, partial.readingSections())
    }

    @Test
    fun worksCanHaveOnlyAuthorshipOrOnlyAPublicationDate() {
        assertTrue(work.copy(body = "\n ").readingSections().isEmpty())
        val signed = work.copy(authorship = WorkAuthorshipPresentation(WorkAuthorshipKind.ORIGINAL, emptyList()))
        assertEquals(listOf(DetailReadingSection.AUTHORSHIP), signed.readingSections())
        assertEquals(listOf(DetailReadingSection.BODY), work.copy(firstPublishedAt = "2026-01-01T00:00:00Z").readingSections())
        assertEquals(listOf(DetailReadingSection.AUTHORSHIP), signed.copy(firstPublishedAt = "invalid").readingSections())
        val both = listOf(DetailReadingSection.BODY, DetailReadingSection.AUTHORSHIP)
        assertEquals(both, signed.copy(title = "作品").readingSections())
        assertEquals(both, signed.copy(body = "正文").readingSections())
    }

    @Test
    fun rtlReadingEdgeTracksOffscreenHeadingsAndHonorsOnlyCurrentPins() {
        val intro = DetailReadingSection.OVERVIEW
        val text = DetailReadingSection.TRANSCRIPTION
        val end = DetailReadingSection.SOURCES
        val anchors = linkedMapOf(intro to 0, text to 7, end to 6_000)
        assertNull(activeReadingSection(emptyMap(), 0))
        assertEquals(intro, activeReadingSection(anchors, -1))
        assertEquals(intro, activeReadingSection(anchors, 6))
        assertEquals(text, activeReadingSection(anchors, 7))
        assertEquals(text, activeReadingSection(anchors, 5_998))
        assertEquals(end, activeReadingSection(anchors, 5_998, pinned = end))
        assertEquals(text, activeReadingSection(anchors - end, 5_998, pinned = end))
        assertEquals(end, activeReadingSection(anchors, 6_000))
    }
}
