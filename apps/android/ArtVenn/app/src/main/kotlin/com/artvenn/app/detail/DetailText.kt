package com.artvenn.app.detail

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.artvenn.app.R
import com.artvenn.model.CatalogKind
import com.artvenn.model.CitationScope
import com.artvenn.reading.CatalogDetailPresentation
import com.artvenn.reading.DetailCitation
import com.artvenn.reading.DetailFact
import com.artvenn.reading.DetailFactLabel
import com.artvenn.reading.DetailSectionKey

// The Detail's visible copy for the presentation's enum labels, from the string resources copied
// from apps/web/features/detail/catalog-detail-presentation.ts and catalog-detail-screen.tsx.

/** The kind/period line: `碑刻` or `书帖`, then ` · {periodLabel}` when present. */
@Composable
internal fun kindLine(detail: CatalogDetailPresentation): String {
    val kind = stringResource(
        when (detail.kind) {
            CatalogKind.CALLIGRAPHY -> R.string.catalog_kind_calligraphy
            CatalogKind.INSCRIPTION -> R.string.catalog_kind_inscription
        },
    )
    return detail.periodLabel?.let { stringResource(R.string.catalog_card_metadata, kind, it) } ?: kind
}

@Composable
internal fun factLabel(label: DetailFactLabel): String = stringResource(
    when (label) {
        DetailFactLabel.DYNASTY -> R.string.detail_fact_dynasty
        DetailFactLabel.DATE -> R.string.detail_fact_date
        DetailFactLabel.TEXT_AUTHOR -> R.string.detail_fact_text_author
        DetailFactLabel.CALLIGRAPHER -> R.string.detail_fact_calligrapher
        DetailFactLabel.SCRIPT_STYLE -> R.string.detail_fact_script_style
        DetailFactLabel.REGION -> R.string.detail_fact_region
        DetailFactLabel.CURRENT_LOCATION -> R.string.detail_fact_location
        DetailFactLabel.CURRENT_CUSTODIAN -> R.string.detail_fact_custodian
    },
)

/** A fact's value; a traditionally attributed contributor reads 传{name}. */
@Composable
internal fun factValue(fact: DetailFact): String =
    if (fact.traditional) stringResource(R.string.detail_traditional, fact.value) else fact.value

@Composable
internal fun sectionTitle(key: DetailSectionKey): String = stringResource(
    when (key) {
        DetailSectionKey.DESCRIPTION -> R.string.detail_section_description
        DetailSectionKey.TRANSCRIPTION -> R.string.detail_section_transcription
        DetailSectionKey.HISTORICAL_CONTEXT -> R.string.detail_section_historical_context
        DetailSectionKey.SCHOLARLY_RESEARCH -> R.string.detail_section_scholarly_research
    },
)

/** `适用于：{scopes joined with 、}`, or null when no familiar scope remains (D24). */
@Composable
internal fun scopeLine(citation: DetailCitation): String? {
    val labels = citation.scopes.mapNotNull { scope ->
        when (scope) {
            CitationScope.RECORD -> R.string.detail_scope_record
            CitationScope.DESCRIPTION -> R.string.detail_section_description
            CitationScope.TRANSCRIPTION -> R.string.detail_section_transcription
            CitationScope.HISTORICAL_CONTEXT -> R.string.detail_section_historical_context
            CitationScope.SCHOLARLY_RESEARCH -> R.string.detail_section_scholarly_research
            CitationScope.UNKNOWN -> null
        }
    }.map { stringResource(it) }
    if (labels.isEmpty()) return null
    return stringResource(R.string.detail_source_scope, labels.joinToString(stringResource(R.string.detail_scope_separator)))
}
