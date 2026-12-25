package com.artvenn.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

/** Geometry of the feed card and post shells (apps/web/features/home/home-screen.module.css). */
public object ArtVennCardDefaults {
    /** .card border-radius 16 px (not a token; the Web literal). */
    public val Radius: Dp = 16.dp

    /** .cardBody padding 9 px 10 px 11 px, gap --yoyi-space-1. */
    public val BodyPadding: PaddingValues = PaddingValues(start = 10.dp, top = 9.dp, end = 10.dp, bottom = 11.dp)

    /** .cardText (text-only card) padding 12 px 12 px 13 px, gap --yoyi-space-2. */
    public val TextPadding: PaddingValues = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 13.dp)

    /** The masonry gap and the gap between posts on phone (catalog-masonry.tsx). */
    public val FeedGap: Dp get() = GeneratedAndroidTokens.spacing.getValue(4)

    /** The feed panel's side padding, which a post bleeds through (--feed-bleed 8 px). */
    public val PostBleed: Dp get() = GeneratedAndroidTokens.spacing.getValue(3)

    /** A post's padding-bottom (12 px). */
    public val PostBottomPadding: Dp get() = GeneratedAndroidTokens.spacing.getValue(4)
}

private val CardFrameGeometry = GlassGeometry { size, density ->
    val radius = with(density) { ArtVennCardDefaults.Radius.toPx() }
    RoundRect(0f, 0f, size.width, size.height, CornerRadius(radius))
}

/** The two-column card container: 16 dp radius, surface background, subtle shadow. */
@Composable
public fun ArtVennCardFrame(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(ArtVennCardDefaults.Radius)
    Column(
        modifier = modifier
            .cssShadow(ArtVennDesign.shadows["shadow-subtle"], CardFrameGeometry)
            .clip(shape)
            .background(ArtVennDesign.colors.getValue("background-surface")),
        content = content,
    )
}

/** The card body under the media: padding 9 / 10 / 11 dp, 2 dp gap. */
@Composable
public fun ArtVennCardBody(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(ArtVennCardDefaults.BodyPadding),
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(1)),
        content = content,
    )
}

/**
 * The single-column post container: edge to edge across the feed panel's padding (it bleeds
 * [bleed] on each side), no radius, shadow or background, 12 dp bottom padding.
 */
@Composable
public fun ArtVennPostFrame(
    modifier: Modifier = Modifier,
    bleed: Dp = ArtVennCardDefaults.PostBleed,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .layout { measurable, constraints ->
                val extra = bleed.roundToPx() * 2
                val width = if (constraints.hasBoundedWidth) constraints.maxWidth + extra else Constraints.Infinity
                val placeable = measurable.measure(
                    constraints.copy(
                        minWidth = if (constraints.hasBoundedWidth) width else constraints.minWidth,
                        maxWidth = width,
                    ),
                )
                layout(constraints.constrainWidth(placeable.width - extra), placeable.height) {
                    placeable.place(-bleed.roundToPx(), 0)
                }
            }
            .padding(bottom = ArtVennCardDefaults.PostBottomPadding),
        content = content,
    )
}

/** Which surface shows around an image that does not cover its slot. */
public enum class MediaSlotSurface {
    /** Two-column card media: background-muted. */
    CARD,

    /** Single-column post stage letterbox: background-page. */
    STAGE,
}

/**
 * Accepts the API placeholder color only as `#rrggbb` lowercase hex, as the Web does
 * (apps/web/features/media/responsive-media.ts placeholderStyle); anything else is null.
 */
public fun parsePlaceholderColor(value: String?): Color? {
    if (value == null || !PlaceholderPattern.matches(value)) return null
    return Color(0xFF000000 or value.substring(1).toLong(16))
}

private val PlaceholderPattern = Regex("^#[0-9a-f]{6}$")

/**
 * The image slot (no image loading here): [aspectRatio] is width / height. The API
 * placeholder color fills the slot when the image will cover it ([covers]); otherwise the
 * [surface] color shows, as on the Web where a contain letterbox is never tinted.
 */
@Composable
public fun ArtVennMediaSlot(
    aspectRatio: Float,
    placeholderColor: String?,
    modifier: Modifier = Modifier,
    covers: Boolean = true,
    surface: MediaSlotSurface = MediaSlotSurface.CARD,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val colors = ArtVennDesign.colors
    val base = when (surface) {
        MediaSlotSurface.CARD -> colors.getValue("background-muted")
        MediaSlotSurface.STAGE -> colors.getValue("background-page")
    }
    val fill = parsePlaceholderColor(placeholderColor)?.takeIf { covers } ?: base
    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio.takeIf { it.isFinite() && it > 0f } ?: DefaultMediaRatio)
            .background(fill),
        content = content,
    )
}

private const val DefaultMediaRatio = 4f / 3f

/**
 * The province label: trimmed, a trailing 省 removed and 台湾地区 shortened to 台湾
 * (apps/web/features/home/card-media-parts.tsx CatalogProvinceBadge); blank means no badge.
 */
public fun provinceBadgeLabel(province: String?): String? =
    province?.trim()?.removeSuffix("省")?.let { if (it == "台湾地区") "台湾" else it }?.takeIf { it.isNotEmpty() }

// home-screen.module.css .provinceBadge / .liveBadge: inset --yoyi-space-3, padding
// --yoyi-space-1 x --yoyi-space-3, caption size, line height 1.2; the province badge keeps
// 24 px clear of the opposite edge.
private val BadgeClearance = 24.dp

/** The Catalog province badge in the top-end corner of a media slot (no pointer events). */
@Composable
public fun BoxScope.ArtVennProvinceBadge(province: String?, modifier: Modifier = Modifier) {
    val label = provinceBadgeLabel(province) ?: return
    BoxWithMaxWidth(modifier.align(Alignment.TopEnd)) { maxWidth ->
        Badge(text = label, bold = false, modifier = Modifier.widthIn(max = maxWidth))
    }
}

/**
 * The Live Photo badge in the top-start corner: visible [text] (LIVE) with the accessible
 * name [contentDescription] (实况照片) and the image role. The cover stays a still.
 */
@Composable
public fun BoxScope.ArtVennLiveBadge(text: String, contentDescription: String, modifier: Modifier = Modifier) {
    Badge(
        text = text,
        bold = true,
        modifier = modifier
            .align(Alignment.TopStart)
            .padding(ArtVennDesign.spacing.getValue(3))
            .clearAndSetSemantics {
                this.contentDescription = contentDescription
                role = Role.Image
            },
    )
}

@Composable
private fun BoxWithMaxWidth(modifier: Modifier, content: @Composable (Dp) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.padding(ArtVennDesign.spacing.getValue(3))) {
        // max-width: calc(100% - 24px) of the slot; maxWidth here is the slot minus both insets.
        content((maxWidth + ArtVennDesign.spacing.getValue(3) * 2 - BadgeClearance).coerceAtLeast(0.dp))
    }
}

@Composable
private fun Badge(text: String, bold: Boolean, modifier: Modifier) {
    val colors = ArtVennDesign.colors
    val caption = ArtVennDesign.type("caption")
    Text(
        text = text,
        color = colors.getValue("paper-light"),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        style = caption.copy(
            lineHeight = 1.2.em,
            fontWeight = if (bold) androidx.compose.ui.text.font.FontWeight.Bold else caption.fontWeight,
            letterSpacing = if (bold) 0.06.em else caption.letterSpacing,
        ),
        modifier = modifier
            .background(colors.getValue("overlay"), RoundedCornerShape(ArtVennDesign.radii.getValue("full")))
            .padding(
                horizontal = ArtVennDesign.spacing.getValue(3),
                vertical = ArtVennDesign.spacing.getValue(1),
            ),
    )
}
