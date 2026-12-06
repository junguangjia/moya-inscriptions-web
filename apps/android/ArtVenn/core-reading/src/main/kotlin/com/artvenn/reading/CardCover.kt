package com.artvenn.reading

import com.artvenn.model.FeedFit
import com.artvenn.model.FeedFrame
import kotlin.math.max
import kotlin.math.min

// The cover geometry of two-column cards and the framing of feed images (M12), ported from
// apps/web/features/home/catalog-card.tsx (isUltraWideCatalogMedia, feedMediaAspectRatio,
// feedMediaBoxRatio, CatalogCardMedia) and apps/web/features/authors/feed-post-strip-geometry.ts
// (resolveStageAspect, slideFit, slidePositionY, slideFraming).

/** How an image fills its box: cropped to it, or shown whole on the box's surface. */
public enum class CoverFit { COVER, CONTAIN }

/** What an author's framing does in a box: shows the chosen region or the whole image. */
public enum class FeedFraming { REGION, WHOLE }

/**
 * An image's presentation in a box. [positionY] is the vertical position of a cropped image
 * (0 top, 1 bottom) when the author chose one other than the centre, else null (centred).
 * [framing] is null when the image shows as it would unframed.
 */
public data class CoverPresentation(
    public val fit: CoverFit,
    public val positionY: Double?,
    public val framing: FeedFraming?,
) {
    /** The vertical position actually drawn: [positionY], or the centre. */
    public val y: Double get() = positionY ?: FeedSlides.CENTRE_Y

    /** The API placeholder color paints only behind a covering image. */
    public val tinted: Boolean get() = fit == CoverFit.COVER

    public companion object {
        public val CENTRED_COVER: CoverPresentation = CoverPresentation(CoverFit.COVER, null, null)
    }
}

/** The geometry of feed images in a box (feed-post-strip-geometry.ts). Sizes are width and height. */
public object FeedSlides {
    /** The stage is never shorter than a square nor taller than 4:5 (height / width). */
    public const val STAGE_MIN_RATIO: Double = 1.0
    public const val STAGE_MAX_RATIO: Double = 1.25

    /** MEDIA_FEED_CENTRE (packages/contracts/src/work-publishing-schemas.ts). */
    public const val CENTRE_Y: Double = 0.5

    private const val TOLERANCE = 0.001

    /** `resolveStageAspect`: the stage's height / width from the first image; 1 when unusable. */
    public fun stageAspect(width: Double?, height: Double?): Double {
        if (width == null || height == null) return STAGE_MIN_RATIO
        val ratio = height / width
        return if (ratio.isFinite() && ratio > 0) min(STAGE_MAX_RATIO, max(STAGE_MIN_RATIO, ratio)) else STAGE_MIN_RATIO
    }

    private fun taller(width: Double, height: Double, boxRatio: Double): Boolean = height / width > boxRatio + TOLERANCE

    /**
     * The author's fit. An unfamiliar fit (D24) keeps the image whole, as the image slot does
     * for an unknown frame (`ImageFraming.of`).
     */
    private fun FeedFrame.keepsWhole(): Boolean = fit != FeedFit.COVER

    /** The author's region; a cover without `y` is centred. */
    private fun FeedFrame.regionY(): Double = (y ?: CENTRE_Y).coerceIn(0.0, 1.0)

    /**
     * `slideFit`: a taller image is cropped at the author's region (centred by default) unless
     * the author keeps it whole; any other is shown whole.
     */
    public fun fit(width: Double, height: Double, boxRatio: Double, feed: FeedFrame? = null): CoverFit =
        if (taller(width, height, boxRatio) && feed?.keepsWhole() != true) CoverFit.COVER else CoverFit.CONTAIN

    /** `slidePositionY`: the vertical position of a cropped image at the author's region, else null. */
    public fun positionY(width: Double, height: Double, boxRatio: Double, feed: FeedFrame? = null): Double? =
        if (feed != null && !feed.keepsWhole() && feed.regionY() != CENTRE_Y && fit(width, height, boxRatio, feed) == CoverFit.COVER) {
            feed.regionY()
        } else {
            null
        }

    /** `slideFraming`: null without a frame or when the image is not taller than the box. */
    public fun framing(width: Double, height: Double, boxRatio: Double, feed: FeedFrame? = null): FeedFraming? {
        if (feed == null || !taller(width, height, boxRatio)) return null
        if (feed.keepsWhole()) return FeedFraming.WHOLE
        return if (feed.regionY() == CENTRE_Y) null else FeedFraming.REGION
    }

    /** The Web's CSS percentage of [positionY] (`Math.round(y * 10000) / 100`), for parity checks. */
    public fun percent(positionY: Double): Double = Math.round(positionY * 10000) / 100.0
}

/** The cover box of a two-column card (`CatalogCardMedia`, variant feed). */
public object CardCover {
    /** `HOME_ULTRA_WIDE_RATIO`: an image this wide (width / height) asks to span every column. */
    public const val ULTRA_WIDE_RATIO: Double = 2.4

    /** The box of a missing image (`.mediaFallback` default) or an unusable size: 4:3. */
    public const val DEFAULT_ASPECT: Double = 4.0 / 3.0

    /** `isUltraWideCatalogMedia`. */
    public fun isUltraWide(width: Long, height: Long): Boolean =
        width > 0 && height > 0 && width.toDouble() / height.toDouble() >= ULTRA_WIDE_RATIO

    /** `feedMediaAspectRatio`: the box's width / height, the image's own within 3:4 and 3:2. */
    public fun aspectRatio(width: Long, height: Long): Double {
        val ratio = width.toDouble() / height.toDouble()
        return if (ratio.isFinite() && ratio > 0) min(3.0 / 2.0, max(3.0 / 4.0, ratio)) else DEFAULT_ASPECT
    }

    /** `feedMediaBoxRatio`: the box's height / width, 2:3 for a card covering every column. */
    public fun boxRatio(width: Long, height: Long, span: Boolean): Double =
        if (span) 2.0 / 3.0 else 1.0 / aspectRatio(width, height)

    /**
     * How a card's cover fills its box. A work cover taller than even the tallest feed stage
     * keeps its author's [feed] framing there (the chosen region, or the whole still); every
     * other cover, and every Catalog image (which never carries a frame), covers its box at
     * the centre. [span] is true for a card placed across every column.
     */
    public fun presentation(width: Long, height: Long, feed: FeedFrame?, span: Boolean): CoverPresentation {
        if (width <= 0 || height <= 0) return CoverPresentation.CENTRED_COVER
        val w = width.toDouble()
        val h = height.toDouble()
        val frame = feed?.takeIf { FeedSlides.fit(w, h, FeedSlides.STAGE_MAX_RATIO) == CoverFit.COVER }
        val box = boxRatio(width, height, span)
        val framing = FeedSlides.framing(w, h, box, frame) ?: return CoverPresentation.CENTRED_COVER
        return CoverPresentation(
            fit = FeedSlides.fit(w, h, box, frame),
            positionY = FeedSlides.positionY(w, h, box, frame),
            framing = framing,
        )
    }
}
