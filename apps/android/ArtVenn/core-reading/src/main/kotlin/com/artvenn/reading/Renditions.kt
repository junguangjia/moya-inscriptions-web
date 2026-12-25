package com.artvenn.reading

import com.artvenn.model.CardGalleryItem
import com.artvenn.model.CardMedia
import com.artvenn.model.CatalogDetailMedia
import com.artvenn.model.CatalogMedia
import com.artvenn.model.MediaSources
import kotlin.math.ceil

// Rendition selection and cache identity (M24, M25, M27, P4), ported from
// apps/web/features/media/responsive-media.ts. Sources stay raw strings here;
// the app fetches a chosen source only through MediaSources.resolve (D25).

/** One rendition candidate: a source and its pixel size. */
public data class RenditionCandidate(
    public val src: String,
    public val width: Int,
    public val height: Int,
)

/** The media fields rendition selection reads; [src] is the anchor (the display derivative). */
public data class ResponsiveMedia(
    public val src: String,
    public val width: Long,
    public val height: Long,
    public val renditions: List<RenditionCandidate>?,
) {
    /** The anchor as a candidate, used when no listed candidate applies. */
    public val anchor: RenditionCandidate
        get() = RenditionCandidate(src, width.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), height.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())

    public companion object {
        public fun of(media: CardMedia): ResponsiveMedia =
            ResponsiveMedia(media.src, media.width, media.height, media.renditions?.map { RenditionCandidate(it.src, it.width, it.height) })

        public fun of(media: CardGalleryItem): ResponsiveMedia =
            ResponsiveMedia(media.src, media.width, media.height, media.renditions?.map { RenditionCandidate(it.src, it.width, it.height) })

        public fun of(media: CatalogMedia): ResponsiveMedia =
            ResponsiveMedia(media.src, media.width, media.height, media.renditions?.map { RenditionCandidate(it.src, it.width, it.height) })

        public fun of(media: CatalogDetailMedia): ResponsiveMedia =
            ResponsiveMedia(media.src, media.width, media.height, media.renditions?.map { RenditionCandidate(it.src, it.width, it.height) })
    }
}

/** Load priority of a list image (`listMediaPriority`). */
public enum class MediaPriority { HIGH, EAGER }

/** Choosing a rendition for a slot. Demands are in physical pixels. */
public object RenditionSelection {
    /** The initial Viewer image stays one bounded bitmap (4096² pixels). */
    public const val VIEWER_INITIAL_MAX_PIXELS: Long = 16_777_216L

    /** A wider candidate loads only when zoom demand exceeds the current width by this factor. */
    public const val VIEWER_UPGRADE_HEADROOM: Double = 1.15

    /** The transform must rest this long before an upgrade is requested. */
    public const val VIEWER_UPGRADE_SETTLE_MS: Long = 120

    /**
     * `usableRenditions`: every candidate ascending by width (then height) with
     * one per width, or none when the list is absent, holds a candidate without a
     * source or positive size, or does not contain the anchor.
     */
    public fun usable(media: ResponsiveMedia): List<RenditionCandidate> {
        val list = media.renditions ?: return emptyList()
        if (!list.all { it.src.isNotEmpty() && it.width > 0 && it.height > 0 }) return emptyList()
        if (list.none { it.src == media.src }) return emptyList()
        return list.sortedWith(compareBy<RenditionCandidate> { it.width }.thenBy { it.height }).distinctBy { it.width }
    }

    /** `pickRendition`: the smallest candidate at least [demandPx] wide, else the widest. */
    public fun pick(list: List<RenditionCandidate>, demandPx: Double): RenditionCandidate? =
        list.firstOrNull { it.width >= demandPx } ?: list.lastOrNull()

    /** `inlineRenditions`: candidates up to and including the anchor; never a zoom level. */
    public fun inline(media: ResponsiveMedia): List<RenditionCandidate> {
        val list = usable(media)
        val anchor = list.firstOrNull { it.src == media.src } ?: return emptyList()
        return list.filter { it.width <= anchor.width }
    }

    /**
     * The candidate a card, post or Detail slot requests: the smallest inline
     * candidate covering [demandPx]. As on the Web, which offers a choice only
     * through `srcset`, the anchor is used when fewer than two inline candidates
     * exist or when any of them has whitespace or a comma in its source.
     */
    public fun inlineRendition(media: ResponsiveMedia, demandPx: Double): RenditionCandidate {
        val inline = inline(media)
        if (inline.size < 2 || inline.any { candidate -> candidate.src.any { JsText.isWhitespace(it) || it == ',' } }) {
            return media.anchor
        }
        return pick(inline, demandPx) ?: media.anchor
    }

    /** Every candidate the Viewer may show, zoom levels included, ascending. */
    public fun viewerRenditions(media: ResponsiveMedia): List<RenditionCandidate> = usable(media)

    /**
     * The candidate the Viewer opens on: the smallest at least [demandPx] (the
     * fitted width in physical pixels) among candidates within
     * [VIEWER_INITIAL_MAX_PIXELS], else the largest of them. Null without a usable
     * list; the Viewer then shows the anchor.
     */
    public fun viewerInitial(media: ResponsiveMedia, demandPx: Double): RenditionCandidate? =
        pick(viewerRenditions(media).filter { it.width.toLong() * it.height <= VIEWER_INITIAL_MAX_PIXELS }, demandPx)

    /**
     * The next candidate once zoom demand ([demandPx]: fitted width times scale,
     * in physical pixels) exceeds [current] by the headroom: the smallest wider
     * candidate covering it, else the widest. Null when no upgrade is due. A
     * candidate in [refused] (it failed before) is never offered again. This is
     * the only path to `full`, and it is called only from Viewer zoom.
     */
    public fun viewerUpgrade(
        media: ResponsiveMedia,
        current: RenditionCandidate,
        demandPx: Double,
        refused: Set<String> = emptySet(),
    ): RenditionCandidate? =
        if (demandPx > current.width * VIEWER_UPGRADE_HEADROOM) {
            pick(viewerRenditions(media).filter { it.width > current.width && it.src !in refused }, demandPx)
        } else {
            null
        }

    /** Index 0 loads first at high priority, index 1 eagerly, the rest when near; none while the list is inactive. */
    public fun listPriority(index: Int, active: Boolean = true): MediaPriority? = when {
        !active -> null
        index == 0 -> MediaPriority.HIGH
        index == 1 -> MediaPriority.EAGER
        else -> null
    }
}

/**
 * Slot demands in physical pixels: the Android counterpart of the Web's `sizes`
 * values for the A1 phone surfaces (`MEDIA_SIZES`), computed from measured boxes
 * instead of viewport formulas.
 */
public object SlotDemand {
    /** The aspect ratio, or 1 when the size is not usable. */
    public fun aspect(width: Long, height: Long): Double =
        if (width > 0 && height > 0) width.toDouble() / height.toDouble() else 1.0

    /**
     * `coverFitFactor`: a feed box is clamped to 3:2 at most and covered, so an
     * image wider than 3:2 draws wider than its box; bounded at 2.
     */
    public fun coverFitFactor(width: Long, height: Long): Double = minOf(2.0, maxOf(1.0, aspect(width, height) / 1.5))

    /** A masonry feed card of [slotWidthPx]. */
    public fun feedCard(slotWidthPx: Double, width: Long, height: Long): Double =
        roundUp(slotWidthPx * coverFitFactor(width, height))

    /** The single-column post stage: the full stage width. */
    public fun postStage(stageWidthPx: Double): Double = roundUp(stageWidthPx)

    /** The width needed to show a complete image within the measured stage. */
    public fun contain(stageWidthPx: Double, stageHeightPx: Double, width: Long, height: Long): Double =
        roundUp(minOf(stageWidthPx, stageHeightPx * aspect(width, height)))

    /**
     * An image covering a [slotWidthPx] x [slotHeightPx] box (`object-fit: cover`, the profile
     * cover): it draws at the larger of the box width and the box height times its aspect ratio.
     */
    public fun cover(slotWidthPx: Double, slotHeightPx: Double, width: Long, height: Long): Double =
        roundUp(maxOf(slotWidthPx, slotHeightPx * aspect(width, height)))

    /** The Search result thumbnail: an 88 × 104 dp box covered by the image. */
    public fun inscriptionThumbnail(density: Double, width: Long, height: Long): Double =
        roundUp(maxOf(88.0, 104.0 * aspect(width, height)) * density)

    /** Whole pixels rounded up, ignoring floating-point noise as the Web's `roundUp` does. */
    private fun roundUp(value: Double): Double = ceil(value - 1e-9)
}

/** `placeholderStyle`: only a lowercase `#rrggbb` paints; returns the opaque ARGB value. */
public object PlaceholderColor {
    private val pattern = Regex("^#[0-9a-f]{6}$")

    public fun parse(color: String?): Int? =
        if (color != null && pattern.matches(color)) (0xFF000000L or color.substring(1).toLong(16)).toInt() else null
}

/**
 * Image cache identities (M27), scoped to the reader identity ([ReaderIdentity]).
 * The usual identity is the fetched URL without its query and fragment, so a
 * volatile signature does not split one image; when two candidates of one media
 * differ only by query, the media id plus the rendition size is used instead.
 */
public object MediaCacheIdentity {
    /** The identity of a fetched (resolved) URL. */
    public fun ofUrl(readerIdentity: String, resolvedUrl: String): String =
        "$readerIdentity|url:${MediaSources.cacheIdentity(resolvedUrl)}"

    /** The identity of [candidate] of the media [mediaId]. */
    public fun ofRendition(readerIdentity: String, mediaId: String, candidate: RenditionCandidate): String =
        "$readerIdentity|media:$mediaId@${candidate.width}x${candidate.height}"

    /** True when the URL identity would merge two different candidates of [candidates]. */
    public fun needsMediaIdentity(candidates: List<RenditionCandidate>): Boolean =
        candidates.distinctBy { it.width to it.height }
            .groupBy { MediaSources.cacheIdentity(it.src) }
            .any { it.value.size > 1 }

    /** The identity of [candidate] within its media's [candidates], following the rule above. */
    public fun of(
        readerIdentity: String,
        mediaId: String,
        candidate: RenditionCandidate,
        candidates: List<RenditionCandidate>,
        resolvedUrl: String,
    ): String =
        if (needsMediaIdentity(candidates)) ofRendition(readerIdentity, mediaId, candidate)
        else ofUrl(readerIdentity, resolvedUrl)
}
