package com.artvenn.app.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.CatalogKind
import com.artvenn.reading.CatalogDetailPresentation
import com.artvenn.reading.CatalogDetailPresenter
import com.artvenn.reading.DetailReadingSection
import com.artvenn.reading.DetailSectionKey
import com.artvenn.reading.VerticalBlock
import com.artvenn.reading.VerticalText
import com.artvenn.reading.readingSection

/** A block can span many lazy columns. Adjacent blocks may share one fact grid or source frame. */
internal class StripBlock(
    val key: String,
    val section: DetailReadingSection,
    val style: StripStyle,
    val original: String,
    val gapAfter: Dp,
    val label: String? = null,
    val first: Boolean = true,
    val last: Boolean = true,
    val link: String? = null,
    val text: VerticalBlock = VerticalBlock(VerticalText.quotes(original)),
)

/** Inline runs preserve source offsets when vertical quotes are substituted for display. */
internal class BlockBuilder {
    private val text = StringBuilder()
    private val original = StringBuilder()

    fun run(value: String, vertical: Boolean) {
        text.append(if (vertical) VerticalText.quotes(value) else value)
        original.append(value)
    }

    fun build(key: String, style: StripStyle, gap: Dp, section: DetailReadingSection = DetailReadingSection.OVERVIEW) =
        StripBlock(key, section, style, original.toString(), gap, text = VerticalBlock(text.toString()))
}

@Composable
internal fun stripBlocks(detail: CatalogDetailPresentation): List<StripBlock> {
    val spacing = ArtVennDesign.spacing
    val kind = stringResource(
        when (detail.kind) {
            CatalogKind.INSCRIPTION -> R.string.catalog_kind_inscription
            CatalogKind.CALLIGRAPHY -> R.string.catalog_kind_calligraphy
        },
    )
    val aliases = stringResource(R.string.detail_aliases)
    val factsTitle = stringResource(R.string.detail_facts)
    val sourcesTitle = stringResource(R.string.detail_sources)
    val sourceLink = stringResource(R.string.detail_source_link)
    val facts = detail.facts.filter { it.value.isNotBlank() }.map { factLabel(it.label) to factValue(it) }
    val sections = detail.sections.filter { it.text.isNotBlank() }.map { Triple(it.key, sectionTitle(it.key), it.text) }
    val sources = detail.sourceCitations.map { it to scopeLine(it) }
    return remember(detail, kind, aliases, factsTitle, sourcesTitle, sourceLink, facts, sections, sources) {
        buildList {
            val lead = DetailReadingSection.OVERVIEW
            if (detail.title.isNotBlank()) add(StripBlock("title", lead, StripStyle.TITLE, detail.title, spacing.getValue(3)))
            add(StripBlock("kind", lead, StripStyle.KIND, detail.periodLabel?.takeIf { it.isNotBlank() }.orEmpty(),
                spacing.getValue(4), label = kind))
            detail.summary?.takeIf { it.isNotBlank() }?.let {
                add(StripBlock("summary", lead, StripStyle.SUMMARY, it, spacing.getValue(6)))
            }
            val names = detail.aliases.filter { it.isNotBlank() }.joinToString(CatalogDetailPresenter.JOINER)
            if (names.isNotEmpty()) add(StripBlock("aliases", lead, StripStyle.ALIASES, names, spacing.getValue(5), label = aliases))
            if (facts.isNotEmpty()) {
                val section = DetailReadingSection.FACTS
                add(StripBlock("facts", section, StripStyle.FACT_HEADING, factsTitle, 0.dp, last = false))
                facts.forEachIndexed { index, (label, value) ->
                    val last = index == facts.lastIndex
                    add(StripBlock("fact-$index", section, StripStyle.FACT, value, if (last) spacing.getValue(7) else 0.dp,
                        label = label, first = false, last = last))
                }
            }
            for ((key, title, text) in sections) {
                val section = key.readingSection
                add(StripBlock("section-$key-title", section, StripStyle.HEADING, title, 14.dp))
                val style = if (key == DetailSectionKey.TRANSCRIPTION) StripStyle.TRANSCRIPTION else StripStyle.PARAGRAPH
                add(StripBlock("section-$key", section, style, text, spacing.getValue(7)))
            }
            if (sources.isNotEmpty()) {
                val section = DetailReadingSection.SOURCES
                add(StripBlock("sources", section, StripStyle.HEADING, sourcesTitle, 14.dp))
                sources.forEachIndexed { index, (citation, scope) ->
                    val url = citation.openableUrl
                    val text = citation.citation?.takeIf { it.isNotBlank() }
                    fun part(suffix: String, style: StripStyle, value: String, last: Boolean, gap: Dp) {
                        add(StripBlock("source-$index$suffix", section, style, value,
                            if (last) spacing.getValue(4) else gap,
                            first = suffix.isEmpty(), last = last, link = url.takeIf { style == StripStyle.LINK }))
                    }
                    part("", StripStyle.SOURCE, citation.label, text == null && url == null && scope == null, 6.dp)
                    if (text != null) part("-text", StripStyle.CITATION, text, url == null && scope == null, 8.dp)
                    if (url != null) part("-link", StripStyle.LINK, sourceLink, scope == null, 8.dp)
                    if (scope != null) part("-scope", StripStyle.SCOPE, scope, true, 0.dp)
                }
            }
        }
    }
}
