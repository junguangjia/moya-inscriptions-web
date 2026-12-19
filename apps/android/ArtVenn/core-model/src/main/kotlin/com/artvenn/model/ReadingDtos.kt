package com.artvenn.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// A1 reading DTOs. Every type follows D24: extra properties are ignored, an
// explicit null for an optional property is absent, and the comment on each
// enum states how an unfamiliar wire value is handled.

/** Search match labels. An unfamiliar value keeps the result and shows no match label. */
@Serializable
public enum class CatalogMatchKind {
    @SerialName("title-exact") TITLE_EXACT,
    @SerialName("alias-exact") ALIAS_EXACT,
    @SerialName("normalized-exact") NORMALIZED_EXACT,
    @SerialName("title-alias-partial") TITLE_ALIAS_PARTIAL,
    @SerialName("structured") STRUCTURED,
    @SerialName("body") BODY,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

/** Items with an unfamiliar Catalog kind are omitted, as in [CatalogPage]. */
@Serializable
public data class CatalogSearchPage(
    public val items: List<CatalogSearchItem>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Int,
    public val totalPages: Long,
)

@Serializable
public data class CatalogSearchItem(
    public val id: String,
    @OmitItemWhenUnknown public val kind: CatalogKind,
    public val title: String,
    public val aliases: List<String>,
    public val matchKind: CatalogMatchKind,
    public val periodLabel: String? = null,
    public val province: String? = null,
    public val representativeMedia: CatalogMedia? = null,
    public val summary: String? = null,
)

/** Contributor roles. An unfamiliar role is kept as UNKNOWN and not presented. */
@Serializable
public enum class ContributorRole {
    @SerialName("textAuthor") TEXT_AUTHOR,
    @SerialName("calligrapher") CALLIGRAPHER,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

/** Attribution marks. An unfamiliar mark shows the name without a prefix. */
@Serializable
public enum class ContributorAttribution {
    @SerialName("traditional") TRADITIONAL,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class CatalogContributor(
    public val name: String,
    public val role: ContributorRole,
    public val attribution: ContributorAttribution? = null,
)

/** Citation scopes. An unfamiliar scope is kept as UNKNOWN and not labeled. */
@Serializable
public enum class CitationScope {
    @SerialName("record") RECORD,
    @SerialName("description") DESCRIPTION,
    @SerialName("transcription") TRANSCRIPTION,
    @SerialName("historicalContext") HISTORICAL_CONTEXT,
    @SerialName("scholarlyResearch") SCHOLARLY_RESEARCH,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class CatalogCitation(
    public val label: String,
    public val citation: String? = null,
    public val url: String? = null,
    public val appliesTo: List<CitationScope>? = null,
)

@Serializable
public data class MediaZoom(public val width: Int, public val height: Int)

/** Detail media. The kind follows [MediaKind]; sources must be HTTP(S) URLs. */
@Serializable
public data class CatalogDetailMedia(
    public val id: String,
    public val kind: MediaKind,
    public val src: String,
    public val alt: String,
    public val width: Long,
    public val height: Long,
    public val placeholderColor: String? = null,
    public val renditions: List<CatalogRendition>? = null,
    public val zoom: MediaZoom? = null,
) {
    init {
        src.requireHttpUri()
    }
}

/** A detail whose kind is unfamiliar is an invalid response for this client. */
@Serializable
public data class CatalogDetail(
    public val id: String,
    public val kind: CatalogKind,
    public val title: String,
    public val aliases: List<String>,
    public val media: List<CatalogDetailMedia>,
    public val sourceCitations: List<CatalogCitation>,
    public val contributors: List<CatalogContributor>? = null,
    public val county: String? = null,
    public val currentCustodian: String? = null,
    public val currentLocation: String? = null,
    public val dateText: String? = null,
    public val description: String? = null,
    public val dynasty: String? = null,
    public val historicalContext: String? = null,
    public val periodLabel: String? = null,
    public val prefecture: String? = null,
    public val province: String? = null,
    public val representativeMedia: CatalogMedia? = null,
    public val scholarlyResearch: String? = null,
    public val scriptStyle: String? = null,
    public val summary: String? = null,
    public val transcription: String? = null,
)

/** Content kinds on cards. An unfamiliar kind is presented without a kind label. */
@Serializable
public enum class ContentKind {
    @SerialName("inscription") INSCRIPTION,
    @SerialName("calligraphy") CALLIGRAPHY,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

/**
 * Card targets. A card whose target type is unfamiliar is decoded as UNKNOWN so
 * that queue ordinals stay aligned with their items; the reading layer omits
 * it from the list and counts it as passed.
 */
@Serializable
public enum class ContentTargetType(public val pathValue: String) {
    @SerialName("catalog") CATALOG("catalog"),
    @SerialName("work") WORK("work"),
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN(""),
}

@Serializable
public data class ContentTarget(
    public val type: ContentTargetType,
    public val id: String,
)

/** Feed framing. An unfamiliar fit falls back to showing the whole image. */
@Serializable
public enum class FeedFit {
    @SerialName("contain") CONTAIN,
    @SerialName("cover") COVER,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class FeedFrame(public val fit: FeedFit, public val y: Double? = null)

/**
 * A card rendition. Its source is either an HTTP(S) URL or a same-origin relay
 * path; [MediaSources] resolves it under D25 and drops anything else.
 */
@Serializable
public data class CardRendition(
    public val src: String,
    public val width: Int,
    public val height: Int,
    public val contentType: CatalogRenditionType,
)

@Serializable
public data class CardMedia(
    public val id: String,
    public val src: String,
    public val width: Long,
    public val height: Long,
    public val placeholderColor: String? = null,
    public val renditions: List<CardRendition>? = null,
    public val feed: FeedFrame? = null,
)

@Serializable
public data class CardGalleryItem(
    public val id: String,
    public val src: String,
    public val width: Long,
    public val height: Long,
    public val placeholderColor: String? = null,
    public val renditions: List<CardRendition>? = null,
    public val feed: FeedFrame? = null,
    public val live: Boolean? = null,
)

/** Catalog excerpt origin. An unfamiliar value is shown as ordinary text. */
@Serializable
public enum class CatalogExcerptSource {
    @SerialName("summary") SUMMARY,
    @SerialName("description") DESCRIPTION,
    @SerialName("transcription") TRANSCRIPTION,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class ContentCard(
    public val target: ContentTarget,
    public val title: String,
    public val aliases: List<String>,
    public val authorId: String?,
    public val firstPublishedAt: String?,
    public val kind: ContentKind?,
    public val media: CardMedia?,
    public val excerpt: String? = null,
    public val gallery: List<CardGalleryItem>? = null,
    public val live: Boolean? = null,
    public val mediaCount: Long? = null,
    public val province: String? = null,
    public val periodLabel: String? = null,
    public val contributors: List<CatalogContributor>? = null,
    public val scriptStyle: String? = null,
    public val excerptSource: CatalogExcerptSource? = null,
)

/** The existing discovery endpoint uses these five fields for both catalog kinds. */
@Serializable
public data class CatalogFilters(
    public val dynasty: List<String> = emptyList(),
    public val textAuthor: List<String> = emptyList(),
    public val calligrapher: List<String> = emptyList(),
    public val originalRegion: List<String> = emptyList(),
    public val script: List<String> = emptyList(),
) {
    init {
        for (values in listOf(dynasty, textAuthor, calligrapher, originalRegion, script)) {
            require(values.size <= MAX_SELECTIONS && values.distinct().size == values.size)
            require(values.all { it.length in 1..80 && it == it.trim() && '\u0000' !in it })
        }
    }

    public companion object {
        public const val MAX_SELECTIONS: Int = 25
    }
}

@Serializable
public data class CatalogFilterDimension(
    public val values: List<String>,
    public val unknown: Long,
    public val unsupplied: Long,
)

@Serializable
public data class CatalogFilterOptions(
    public val dynasty: CatalogFilterDimension,
    public val textAuthor: CatalogFilterDimension,
    public val calligrapher: CatalogFilterDimension,
    public val originalRegion: CatalogFilterDimension,
    public val script: CatalogFilterDimension,
)

@Serializable
public data class DiscoveryPage(
    public val items: List<ContentCard>,
    public val hasMore: Boolean,
    public val nextAfter: Long,
    public val sequence: String,
)

/** Ranking versions. An unfamiliar version is served unchanged. */
@Serializable
public enum class RankingVersion {
    @SerialName("d1:open") OPEN,
    @SerialName("d1:tags") TAGS,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class DiscoverQueuePage(
    public val items: List<ContentCard>,
    public val ordinals: List<Long>,
    public val hasMore: Boolean,
    public val queue: String,
    public val rankingVersion: RankingVersion,
    public val token: String? = null,
) {
    override fun toString(): String =
        "DiscoverQueuePage(items=${items.size}, ordinals=${ordinals.size}, hasMore=$hasMore)"
}

/** Interest dimensions. An option with an unfamiliar dimension is omitted. */
@Serializable
public enum class InterestDimension(public val wireValue: String) {
    @SerialName("category") CATEGORY("category"),
    @SerialName("script") SCRIPT("script"),
    @SerialName("era") ERA("era"),
}

@Serializable
public data class DiscoverInterestOption(
    @OmitItemWhenUnknown public val dimension: InterestDimension,
    public val value: String,
    public val label: String,
    public val count: Long,
)

@Serializable
public data class DiscoverInterestOptions(public val options: List<DiscoverInterestOption>)

@Serializable
public data class DiscoverInterests(
    public val category: List<String>? = null,
    public val script: List<String>? = null,
    public val era: List<String>? = null,
)

/**
 * The queue request. The resume token travels only here, in the request body.
 * Optional fields that are null are not sent.
 */
@Serializable
public data class DiscoverQueueRequest(
    public val after: Long,
    public val pageSize: Int,
    public val passed: List<Long>,
    public val queue: String? = null,
    public val token: String? = null,
    public val interests: DiscoverInterests? = null,
    public val personalization: String? = null,
) {
    override fun toString(): String = "DiscoverQueueRequest(after=$after, pageSize=$pageSize, passed=${passed.size})"
}
