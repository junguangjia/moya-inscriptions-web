package com.artvenn.reading

import com.artvenn.model.WorkAuthorshipKind

/** The mobile Detail directory only. Comments remain a separate primary destination. */
public enum class DetailReadingSection {
    OVERVIEW, FACTS, DESCRIPTION, TRANSCRIPTION, HISTORICAL_CONTEXT, SCHOLARLY_RESEARCH, SOURCES,
    BODY, AUTHORSHIP,
}

public val DetailSectionKey.readingSection: DetailReadingSection
    get() = when (this) {
        DetailSectionKey.DESCRIPTION -> DetailReadingSection.DESCRIPTION
        DetailSectionKey.TRANSCRIPTION -> DetailReadingSection.TRANSCRIPTION
        DetailSectionKey.HISTORICAL_CONTEXT -> DetailReadingSection.HISTORICAL_CONTEXT
        DetailSectionKey.SCHOLARLY_RESEARCH -> DetailReadingSection.SCHOLARLY_RESEARCH
    }

/** Mirrors Web detail-reading-structure.ts. Never allocate a trimmed copy of a long transcription. */
public fun CatalogDetailPresentation.readingSections(): List<DetailReadingSection> = buildList {
    if (title.isNotBlank() || !periodLabel.isNullOrBlank() || !summary.isNullOrBlank() || aliases.any { it.isNotBlank() }) {
        add(DetailReadingSection.OVERVIEW)
    }
    if (facts.any { it.value.isNotBlank() }) add(DetailReadingSection.FACTS)
    for (section in sections) {
        if (section.text.isNotBlank()) add(section.key.readingSection)
    }
    if (sourceCitations.isNotEmpty()) add(DetailReadingSection.SOURCES)
}

public fun WorkDetailPresentation.readingSections(): List<DetailReadingSection> = buildList {
    if (title.isNotBlank() || !body.isNullOrBlank() || publication(java.time.ZoneId.systemDefault()) != null) add(DetailReadingSection.BODY)
    if (authorship != null && authorship.kind != WorkAuthorshipKind.UNKNOWN) add(DetailReadingSection.AUTHORSHIP)
}

/**
 * Anchors are first lazy column indices ordered from the right. The viewport can be midway
 * through a section, with its heading already out of view. A tapped short final section can
 * be fully visible even when its heading cannot reach the reading edge.
 */
public fun activeReadingSection(
    anchors: Map<DetailReadingSection, Int>,
    edgeColumn: Int,
    pinned: DetailReadingSection? = null,
): DetailReadingSection? {
    if (pinned != null && pinned in anchors) return pinned
    return anchors.entries.lastOrNull { it.value <= edgeColumn }?.key ?: anchors.keys.firstOrNull()
}
