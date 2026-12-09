package com.artvenn.reading

import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogDetailMedia
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogMedia
import com.artvenn.model.CatalogRendition
import com.artvenn.model.CitationScope
import com.artvenn.model.ContributorAttribution
import com.artvenn.model.ContributorRole
import com.artvenn.model.MediaKind
import java.net.URI
import java.net.URISyntaxException

// Catalog Detail Content V1 (M22 to M24), ported from
// apps/web/features/detail/catalog-detail-presentation.ts (toCatalogDetailPresentation),
// lib/public-api/catalog-detail-client.ts (the status mapping and the id check) and
// features/detail/catalog-detail-screen.tsx (hasReadingFlow). Labels are enum values here; the
// app shows each through its string resource, copied from the same Web source.

/** The 基本资料 labels in the Web's fixed order (朝代, 年代, contributors, 书体, 地区, 现址, 现藏单位). */
public enum class DetailFactLabel {
    /** 朝代 */
    DYNASTY,

    /** 年代 */
    DATE,

    /** 撰文者 */
    TEXT_AUTHOR,

    /** 书者 */
    CALLIGRAPHER,

    /** 书体 */
    SCRIPT_STYLE,

    /** 地区 */
    REGION,

    /** 现址 */
    CURRENT_LOCATION,

    /** 现藏单位 */
    CURRENT_CUSTODIAN,
}

/** One 基本资料 row. [traditional] marks a contributor shown as 传{name} (`attribution = traditional`). */
public data class DetailFact(
    public val label: DetailFactLabel,
    public val value: String,
    public val traditional: Boolean = false,
)

/** The content sections in the Web's order: 简介, 释文, 历史背景, 学术研究. */
public enum class DetailSectionKey {
    DESCRIPTION,
    TRANSCRIPTION,
    HISTORICAL_CONTEXT,
    SCHOLARLY_RESEARCH,
}

public data class DetailSection(public val key: DetailSectionKey, public val text: String)

/**
 * One 资料来源 entry. [scopes] are the 适用于 scopes in order: `[RECORD]` (整体资料) when the
 * record names none; an unfamiliar scope is not shown (D24), so a list of unfamiliar scopes only
 * leaves [scopes] empty and the 适用于 line absent.
 */
public data class DetailCitation(
    public val label: String,
    public val citation: String?,
    public val url: String?,
    public val scopes: List<CitationScope>,
) {
    /** The 查看来源 target: only an absolute HTTP(S) URL opens, in the reader's browser. */
    public val openableUrl: String? get() = url?.takeIf(CitationLinks::isOpenable)
}

/** Opening a citation's source outside the app. */
public object CitationLinks {
    public fun isOpenable(url: String): Boolean {
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return false
        }
        val scheme = uri.scheme?.lowercase()
        return (scheme == "https" || scheme == "http") && !uri.rawAuthority.isNullOrEmpty()
    }
}

/** The deep-zoom frame of an image (A5 uses it); present only when the media names its zoom size. */
public data class DeepZoomFrame(public val width: Int, public val height: Int, public val catalogId: String)

/** A Detail image: the media as received, plus its deep-zoom frame. */
public data class DetailMedia(
    public val id: String,
    public val kind: MediaKind,
    public val src: String,
    public val alt: String,
    public val width: Long,
    public val height: Long,
    public val placeholderColor: String? = null,
    public val renditions: List<CatalogRendition>? = null,
    public val deepZoom: DeepZoomFrame? = null,
) {
    public val responsive: ResponsiveMedia
        get() = ResponsiveMedia(src, width, height, renditions?.map { RenditionCandidate(it.src, it.width, it.height) })
}

/** What the Detail layer presents for a loaded record. */
public data class CatalogDetailPresentation(
    public val id: String,
    public val kind: CatalogKind,
    public val title: String,
    public val aliases: List<String>,
    public val periodLabel: String?,
    public val summary: String?,
    public val facts: List<DetailFact>,
    public val sections: List<DetailSection>,
    public val sourceCitations: List<DetailCitation>,
    public val media: List<DetailMedia>,
) {
    /** `又名`: the aliases joined with " · ", or null without aliases (no 又名 block). */
    public val aliasesText: String?
        get() = aliases.takeIf { it.isNotEmpty() }?.joinToString(CatalogDetailPresenter.JOINER)

    /** `hasReadingFlow`: a content section or a source; otherwise no reading flow at all. */
    public val hasReadingFlow: Boolean get() = sections.isNotEmpty() || sourceCitations.isNotEmpty()
}

/** `toCatalogDetailPresentation` for the formal runtime (Android has no Development rewrite). */
public object CatalogDetailPresenter {
    /** The region, alias and kind/period joiner (space U+00B7 space). */
    public const val JOINER: String = " · "

    public fun present(detail: CatalogDetail): CatalogDetailPresentation = CatalogDetailPresentation(
        id = detail.id,
        kind = detail.kind,
        title = detail.title,
        aliases = detail.aliases,
        periodLabel = detail.periodLabel,
        summary = detail.summary,
        facts = facts(detail),
        sections = sections(detail),
        sourceCitations = detail.sourceCitations.map { citation ->
            DetailCitation(
                label = citation.label,
                citation = citation.citation,
                url = citation.url,
                scopes = (citation.appliesTo ?: listOf(CitationScope.RECORD)).filter { it != CitationScope.UNKNOWN },
            )
        },
        media = media(detail),
    )

    /** `regionLabel`: province, prefecture and county as present, joined; null when none is. */
    public fun region(detail: CatalogDetail): String? =
        listOfNotNull(detail.province, detail.prefecture, detail.county).joinToString(JOINER).ifEmpty { null }

    private fun facts(detail: CatalogDetail): List<DetailFact> = buildList {
        // A period label already names the chronology: 朝代 and 年代 are not repeated.
        if (detail.periodLabel == null) {
            detail.dynasty?.let { add(DetailFact(DetailFactLabel.DYNASTY, it)) }
            detail.dateText?.let { add(DetailFact(DetailFactLabel.DATE, it)) }
        }
        // Contributors in input order; an unfamiliar role is not presented (D24).
        for (contributor in detail.contributors.orEmpty()) {
            val label = when (contributor.role) {
                ContributorRole.CALLIGRAPHER -> DetailFactLabel.CALLIGRAPHER
                ContributorRole.TEXT_AUTHOR -> DetailFactLabel.TEXT_AUTHOR
                ContributorRole.UNKNOWN -> continue
            }
            add(DetailFact(label, contributor.name, traditional = contributor.attribution == ContributorAttribution.TRADITIONAL))
        }
        detail.scriptStyle?.let { add(DetailFact(DetailFactLabel.SCRIPT_STYLE, it)) }
        region(detail)?.let { add(DetailFact(DetailFactLabel.REGION, it)) }
        detail.currentLocation?.let { add(DetailFact(DetailFactLabel.CURRENT_LOCATION, it)) }
        detail.currentCustodian?.let { add(DetailFact(DetailFactLabel.CURRENT_CUSTODIAN, it)) }
    }

    private fun sections(detail: CatalogDetail): List<DetailSection> = listOfNotNull(
        detail.description?.let { DetailSection(DetailSectionKey.DESCRIPTION, it) },
        detail.transcription?.let { DetailSection(DetailSectionKey.TRANSCRIPTION, it) },
        detail.historicalContext?.let { DetailSection(DetailSectionKey.HISTORICAL_CONTEXT, it) },
        detail.scholarlyResearch?.let { DetailSection(DetailSectionKey.SCHOLARLY_RESEARCH, it) },
    )

    /** The record's images, else its representative image, else none (the missing presentation). */
    private fun media(detail: CatalogDetail): List<DetailMedia> =
        if (detail.media.isNotEmpty()) {
            detail.media.map { of(it, detail.id) }
        } else {
            listOfNotNull(detail.representativeMedia?.let { of(it) })
        }

    private fun of(media: CatalogDetailMedia, catalogId: String) = DetailMedia(
        id = media.id,
        kind = media.kind,
        src = media.src,
        alt = media.alt,
        width = media.width,
        height = media.height,
        placeholderColor = media.placeholderColor,
        renditions = media.renditions,
        deepZoom = media.zoom?.let { DeepZoomFrame(it.width, it.height, catalogId) },
    )

    private fun of(media: CatalogMedia) = DetailMedia(
        id = media.id,
        kind = media.kind,
        src = media.src,
        alt = media.alt,
        width = media.width,
        height = media.height,
        placeholderColor = media.placeholderColor,
        renditions = media.renditions,
    )
}

/** The Detail's non-loaded outcomes, with the Web's titles and descriptions in the app. */
public enum class DetailFailure {
    /** 未找到这项资料: 404, or an id that cannot name a record (no request is made). */
    NOT_FOUND,

    /** 暂时无法加载资料: 503, and under A1 ruling 8 also 401, 403 and an absent Backend origin. */
    UNAVAILABLE,

    /** 暂时无法显示此页面: any other status, an invalid payload, an id mismatch or no answer. */
    UNEXPECTED_ERROR,
}

/** The read rules of `catalog-detail-client.ts` and the overlay's cache rules (M22, M28, M33). */
public object CatalogDetailReading {
    /** `catalogIdSchema`: 1 to 128 characters without whitespace. Anything else is not found. */
    public fun isValidId(catalogId: String): Boolean = PlatformIdentity.isValid(catalogId)

    /** A 200 answer for another record is an unexpected error, as on the Web. */
    public fun answers(requested: String, detail: CatalogDetail): Boolean = detail.id == requested

    /** The state a failed read shows. The Web maps a thrown fetch (no answer) to the unexpected error. */
    public fun failureOf(failure: ReadingFailure): DetailFailure = when (failure) {
        ReadingFailure.NOT_FOUND -> DetailFailure.NOT_FOUND
        ReadingFailure.UNAVAILABLE -> DetailFailure.UNAVAILABLE
        ReadingFailure.CONFLICT,
        ReadingFailure.INVALID_RESPONSE,
        ReadingFailure.NETWORK,
        ReadingFailure.UNEXPECTED,
        -> DetailFailure.UNEXPECTED_ERROR
    }

    /**
     * Whether a failed background refresh replaces a cached Detail on screen: only a 404 does
     * (the record is gone); every other failure keeps the cached content visible (M33).
     */
    public fun replacesCached(failure: DetailFailure): Boolean = failure == DetailFailure.NOT_FOUND
}
