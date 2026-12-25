package com.artvenn.reading

import com.artvenn.model.PublishedArticleBlockKind
import com.artvenn.model.PublishedArticleBlockProps

/** Preview geometry for the canonical image's normalized, unoriented crop. */
public data class ArticleCropPlacement(
    public val visibleLeft: Double,
    public val visibleTop: Double,
    public val visibleWidth: Double,
    public val visibleHeight: Double,
    public val scale: Double,
    public val translationX: Double,
    public val translationY: Double,
    public val sourceDemandWidth: Double,
)

public object ArticlePresentationGeometry {
    public fun imageShare(props: PublishedArticleBlockProps?): Float =
        props?.displayWidth?.takeIf { it in 0.15..1.0 }?.toFloat() ?: 1f

    public fun imageAspect(sourceWidth: Long, sourceHeight: Long, props: PublishedArticleBlockProps?): Float {
        if (sourceWidth <= 0 || sourceHeight <= 0) return 1f
        val crop = props?.usableCrop()
        val cropAspect = crop?.let { it.width / it.height } ?: 1.0
        return (sourceWidth.toDouble() / sourceHeight * cropAspect).toFloat()
    }

    public fun typeName(kind: PublishedArticleBlockKind, headingLevel: Int?): String =
        if (kind != PublishedArticleBlockKind.HEADING) "body"
        else if (headingLevel == 2) "section-title" else "card-title"

    /** Transform a centered Fit image to the crop viewport, without expanding layout constraints. */
    public fun placement(
        sourceWidth: Long,
        sourceHeight: Long,
        boxWidth: Double,
        boxHeight: Double,
        props: PublishedArticleBlockProps?,
    ): ArticleCropPlacement? {
        val crop = props?.usableCrop() ?: return null
        if (sourceWidth <= 0 || sourceHeight <= 0 || !boxWidth.isFinite() || !boxHeight.isFinite() ||
            boxWidth <= 0 || boxHeight <= 0
        ) return null
        val fit = minOf(boxWidth / sourceWidth, boxHeight / sourceHeight)
        val cropScale = minOf(boxWidth / (sourceWidth * crop.width), boxHeight / (sourceHeight * crop.height))
        val fullWidth = sourceWidth * cropScale
        val fullHeight = sourceHeight * cropScale
        val visibleWidth = fullWidth * crop.width
        val visibleHeight = fullHeight * crop.height
        val visibleLeft = (boxWidth - visibleWidth) / 2.0
        val visibleTop = (boxHeight - visibleHeight) / 2.0
        val relative = cropScale / fit
        val fitLeft = (boxWidth - sourceWidth * fit) / 2.0
        val fitTop = (boxHeight - sourceHeight * fit) / 2.0
        return ArticleCropPlacement(
            visibleLeft, visibleTop, visibleWidth, visibleHeight, relative,
            visibleLeft - crop.x * fullWidth - fitLeft * relative,
            visibleTop - crop.y * fullHeight - fitTop * relative,
            fullWidth,
        )
    }
}

private data class PreviewCrop(val x: Double, val y: Double, val width: Double, val height: Double)

private fun PublishedArticleBlockProps.usableCrop(): PreviewCrop? {
    val x = cropX ?: return null
    val y = cropY ?: return null
    val width = cropWidth ?: return null
    val height = cropHeight ?: return null
    if (x !in 0.0..1.0 || y !in 0.0..1.0 || width !in 0.01..1.0 || height !in 0.01..1.0 ||
        x + width > 1.0 + 1e-9 || y + height > 1.0 + 1e-9
    ) return null
    return PreviewCrop(x, y, minOf(width, 1.0 - x), minOf(height, 1.0 - y))
}
