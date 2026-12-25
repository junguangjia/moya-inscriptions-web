package com.artvenn.reading

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

// The full-screen Viewer's geometry and paging rules (M25, M26), ported from the pure functions
// of apps/web/features/detail/catalog-viewer.tsx (resolveViewerAxis, shouldCommitViewerSwipe,
// viewerFit, viewerPanBounds, clampViewerTransform, zoomAt) and its constants. Lengths are the
// Web's CSS pixels, which the app reads as dp (1 px = 1 dp); velocities are px per millisecond.

/** A decisive drag axis. */
public enum class ViewerAxis { HORIZONTAL, VERTICAL }

/**
 * The media contained in the stage: the fitted size, the zoom ceiling and the stage it fits.
 * Every length is in the stage's unit (dp on Android).
 */
public data class ViewerFit(
    public val width: Double,
    public val height: Double,
    public val maxScale: Double,
    public val stageWidth: Double,
    public val stageHeight: Double,
)

/** How far the image centre may move from the stage centre on each axis at a scale. */
public data class ViewerPanBounds(public val x: Double, public val y: Double)

/**
 * The image transform: [x] and [y] translate the image centre from the stage centre, [scale]
 * multiplies the fitted size. The fit transform is scale 1 at the centre.
 */
public data class ViewerTransform(
    public val scale: Double = 1.0,
    public val x: Double = 0.0,
    public val y: Double = 0.0,
) {
    public companion object {
        public val FIT: ViewerTransform = ViewerTransform()
    }
}

public object ViewerGeometry {
    /** VIEWER_AXIS_LOCK_PX: a drag shorter than this has no axis yet (and an unmoved tap stays one). */
    public const val AXIS_LOCK_PX: Double = 10.0

    /** VIEWER_SWIPE_DISTANCE_PX: the shortest committing swipe. */
    public const val SWIPE_DISTANCE_PX: Double = 48.0

    /** A swipe also commits once it covers this share of the stage width. */
    public const val SWIPE_WIDTH_SHARE: Double = 0.18

    /** VIEWER_FLING_PX_PER_MS: a release at this speed commits whatever the distance. */
    public const val FLING_PX_PER_MS: Double = 0.55

    /** VIEWER_HORIZONTAL_RATIO: an axis wins once it exceeds the other by this factor. */
    public const val HORIZONTAL_RATIO: Double = 1.25

    /** VIEWER_EDGE_RUBBER: a drag past the first or last image moves this share of its distance. */
    public const val EDGE_RUBBER: Double = 0.32

    /** VIEWER_SETTLE_MS: a page change settles in this time. */
    public const val SETTLE_MS: Long = 220

    /** VIEWER_PAGER_HIDE_MS: the counter hides this long after the last paging movement. */
    public const val PAGER_HIDE_MS: Long = 2000

    /** Above this scale the image counts as zoomed (a drag pans instead of paging). */
    public const val ZOOMED_SCALE: Double = 1.05

    /** The zoom ceiling never falls below 4x nor rises above 8x. */
    public const val MIN_CEILING: Double = 4.0
    public const val MAX_CEILING: Double = 8.0

    /** `resolveViewerAxis`: the decisive axis of a drag, or null while it is short or diagonal. */
    public fun resolveAxis(dx: Double, dy: Double): ViewerAxis? = when {
        hypot(dx, dy) < AXIS_LOCK_PX -> null
        abs(dx) > abs(dy) * HORIZONTAL_RATIO -> ViewerAxis.HORIZONTAL
        abs(dy) > abs(dx) * HORIZONTAL_RATIO -> ViewerAxis.VERTICAL
        else -> null
    }

    /** The distance from which a horizontal swipe commits in a stage [width] wide. */
    public fun commitDistance(width: Double): Double = max(SWIPE_DISTANCE_PX, width * SWIPE_WIDTH_SHARE)

    /** [commitDistance] as a share of the page (the pager's positional snap threshold). */
    public fun commitFraction(width: Double): Double =
        if (width <= 0.0) 0.5 else (commitDistance(width) / width).coerceIn(0.0, 1.0)

    /** `shouldCommitViewerSwipe`: a horizontal release far or fast enough to change the image. */
    public fun shouldCommitSwipe(dx: Double, dy: Double, width: Double, velocity: Double): Boolean =
        abs(dx) > abs(dy) && (abs(dx) >= commitDistance(width) || abs(velocity) >= FLING_PX_PER_MS)

    /**
     * `viewerFit`: contains media of [mediaWidth] x [mediaHeight] in the stage (it may upscale).
     * [detailWidth] is the widest image the Viewer can show for it and sets the ceiling, from 4x
     * to 8x. Every input is floored at 1.
     */
    public fun fit(
        mediaWidth: Double,
        mediaHeight: Double,
        stageWidth: Double,
        stageHeight: Double,
        detailWidth: Double = mediaWidth,
    ): ViewerFit {
        val mw = max(1.0, mediaWidth)
        val mh = max(1.0, mediaHeight)
        val sw = max(1.0, stageWidth)
        val sh = max(1.0, stageHeight)
        val ratio = min(sw / mw, sh / mh)
        val width = mw * ratio
        return ViewerFit(
            width = width,
            height = mh * ratio,
            maxScale = min(MAX_CEILING, max(MIN_CEILING, max(1.0, detailWidth) / width)),
            stageWidth = sw,
            stageHeight = sh,
        )
    }

    /**
     * The width that sets the zoom ceiling: the widest usable rendition (the Viewer's widest
     * candidate, `full` included), else the media's own width.
     */
    public fun detailWidth(media: ResponsiveMedia): Double =
        RenditionSelection.viewerRenditions(media).lastOrNull()?.width?.toDouble() ?: media.width.toDouble()

    /** `viewerPanBounds`. */
    public fun panBounds(fit: ViewerFit, scale: Double): ViewerPanBounds = ViewerPanBounds(
        x = max(0.0, (fit.width * scale - fit.stageWidth) / 2),
        y = max(0.0, (fit.height * scale - fit.stageHeight) / 2),
    )

    /** `clampViewerTransform`: scale within 1 and the ceiling, the image kept over the stage. */
    public fun clamp(fit: ViewerFit, transform: ViewerTransform): ViewerTransform {
        val scale = min(fit.maxScale, max(1.0, transform.scale))
        val bounds = panBounds(fit, scale)
        return ViewerTransform(
            scale = scale,
            x = transform.x.coerceIn(-bounds.x, bounds.x),
            y = transform.y.coerceIn(-bounds.y, bounds.y),
        )
    }

    /**
     * `zoomAt`: zooms to [nextScale] keeping the image point under the focal point ([focalX],
     * [focalY], measured from the stage centre) in place, then clamps.
     */
    public fun zoomAt(fit: ViewerFit, current: ViewerTransform, focalX: Double, focalY: Double, nextScale: Double): ViewerTransform {
        val scale = min(fit.maxScale, max(1.0, nextScale))
        val imageX = (focalX - current.x) / current.scale
        val imageY = (focalY - current.y) / current.scale
        return clamp(fit, ViewerTransform(scale, focalX - imageX * scale, focalY - imageY * scale))
    }

    /** True above [ZOOMED_SCALE]. */
    public fun isZoomed(scale: Double): Boolean = scale > ZOOMED_SCALE

    /**
     * The track offset of a drag of [pageDx] on the image at [index] of [count]: dragging toward
     * a missing neighbour (before the first, after the last) moves only [EDGE_RUBBER] of it. In
     * [rightToLeft] order the next image lies to the left.
     */
    public fun dragOffset(pageDx: Double, index: Int, count: Int, rightToLeft: Boolean): Double {
        val step = if (rightToLeft) -1 else 1
        val towardPrevious = pageDx * step > 0 && index == 0
        val towardNext = pageDx * step < 0 && index == count - 1
        return if (towardPrevious || towardNext) pageDx * EDGE_RUBBER else pageDx
    }
}

/** Paging and the `n / N` counter of the Viewer (M25). */
public object ViewerPaging {
    /** The counter shows only for several images. */
    public fun showsCounter(count: Int): Boolean = count > 1

    /** The counter's 1-based position. */
    public fun position(index: Int): Int = index + 1

    /** 上一张图像: the image before [index], or null at the first. */
    public fun previous(index: Int): Int? = (index - 1).takeIf { it >= 0 }

    /** 下一张图像: the image after [index], or null at the last. */
    public fun next(index: Int, count: Int): Int? = (index + 1).takeIf { it < count }

    /** The index of [mediaId] among [ids], or null when the media is not there. */
    public fun indexOf(ids: List<String>, mediaId: String): Int? = ids.indexOf(mediaId).takeIf { it >= 0 }
}

/** The rendition the Viewer holds for its current image, and whether a zoom upgrade produced it. */
public data class HeldRendition(public val candidate: RenditionCandidate, public val upgraded: Boolean)

/**
 * Progressive display in the Viewer (M25, M27, P4), from catalog-viewer.tsx and
 * responsive-media.ts: the image opens on its fit candidate within the 4096² bound (or the
 * anchor when it has no usable list), a wider candidate loads after the transform rests when
 * the zoom demand exceeds the held width by the headroom, the held rendition never shrinks while
 * current, and a refused candidate is never offered again. Zoom upgrades are the only path to
 * `full`. Demands are physical pixels.
 */
public object ViewerProgression {
    /** True when the media has a usable rendition list (otherwise it shows its anchor only). */
    public fun isProgressive(media: ResponsiveMedia): Boolean = RenditionSelection.viewerRenditions(media).isNotEmpty()

    /**
     * The fitted width in physical pixels for a stage of [stageWidthPx] x [stageHeightPx]: the
     * demand of the fit candidate. The fit uses the media's own size, never the candidate's.
     */
    public fun fitDemand(media: ResponsiveMedia, stageWidthPx: Double, stageHeightPx: Double): Double =
        ViewerGeometry.fit(media.width.toDouble(), media.height.toDouble(), stageWidthPx, stageHeightPx).width

    /** The candidate an image shows at fit (and a peer always shows): the bounded fit candidate, else the anchor. */
    public fun fitCandidate(media: ResponsiveMedia, fitDemandPx: Double): RenditionCandidate =
        RenditionSelection.viewerInitial(media, fitDemandPx) ?: media.anchor

    /** What an image holds when it becomes current. */
    public fun initial(media: ResponsiveMedia, fitDemandPx: Double): HeldRendition =
        HeldRendition(fitCandidate(media, fitDemandPx), upgraded = false)

    /**
     * The upgrade due at a rested zoom demand of [demandPx] (fitted width times scale), or null.
     * Anchor-only media never upgrade.
     */
    public fun dueUpgrade(media: ResponsiveMedia, held: HeldRendition, demandPx: Double, refused: Set<String>): RenditionCandidate? =
        if (!isProgressive(media)) null else RenditionSelection.viewerUpgrade(media, held.candidate, demandPx, refused)

    /** A decoded upgrade replaces the held rendition only when wider: it never shrinks. */
    public fun accept(held: HeldRendition, decoded: RenditionCandidate): HeldRendition =
        if (decoded.width > held.candidate.width) HeldRendition(decoded, upgraded = true) else held

    /**
     * An upgraded image that fails on screen is refused and the image returns to its fit
     * candidate without a failure state; only a failing fit candidate is a failure.
     */
    public fun onShownFailure(held: HeldRendition, media: ResponsiveMedia, fitDemandPx: Double): HeldRendition? =
        if (held.upgraded) initial(media, fitDemandPx) else null
}
