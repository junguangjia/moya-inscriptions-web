package com.artvenn.app.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.artvenn.app.R
import com.artvenn.app.reading.VerticalInkColumn
import com.artvenn.app.reading.VerticalLayout
import com.artvenn.app.actions.cardOpener
import com.artvenn.app.actions.quickActionHolding
import com.artvenn.app.actions.rememberQuickActionCard
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.ImageSlotState
import com.artvenn.app.media.MediaFallback
import com.artvenn.designsystem.ArtVennCardFrame
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.CardText
import com.artvenn.reading.ReadingCardText
import com.artvenn.reading.VerticalBlock
import com.artvenn.reading.VerticalText
import kotlin.math.ceil

// The 书法模式 profile card (N03): apps/web/features/authors/profile-reading-card.tsx with
// profile-reading.module.css (1 px = 1 dp). Works size the left panel to the cover and
// keep the title on the right. Other lists retain their original frame and caption column 3 × body-small + 2 × --yoyi-space-2 wide on
// background-elevated, padded --yoyi-space-3 × --yoyi-space-2, its title in the editorial face at
// body-small, 400, pitch 1.5, letter spacing 0.04em, at most two columns, set vertically right to
// left; an edition note in text-secondary at caption size. A Latin title runs horizontally under
// the image (padded --yoyi-space-2 × --yoyi-space-3, two lines at 1.4). A work without media is
// its text (title 600, then the opening at body-small / 1.8 in text-primary, 2 lines, 4 alone; 4
// and 6 on screens at least 760 dp tall). Badges sit --yoyi-space-2 in from the top-start corner.
// The card uses the shared card frame (16 dp radius and the subtle shadow; the Web's reading card
// has radius-lg): the design system keeps its shadow helper internal.
private val CaptionInset = 4.dp
private val CaptionPadding = 8.dp
private val BadgeIcon = 12.dp
private val RetryMinSize = 48.dp
private const val TALL_SCREEN_DP = 760
private const val TITLE_PITCH = 1.5f
private const val CELL_HEIGHT = 1.04f

/** The reading card's caption column: three caption sizes and two insets. */
internal fun captionWidth(captionSize: Float): Dp = (3 * captionSize).dp + CaptionInset * 2

/**
 * One 书法模式 card of [card] at [position] (1-based), [height] by default in a column [slotWidthPx]
 * wide: the whole card is its 打开{label} button ([onOpen]; none for an unfamiliar target), with the
 * hidden ordinal 第 n 项, the LIVE badge and the real image total (`{n} 张图像`) when above one. A
 * failed image offers 重试 (重试图像：{label}) that reloads the same source without opening the work.
 */
@Composable
internal fun ReadingCard(
    card: ContentCard,
    position: Int,
    height: Dp,
    slotWidthPx: Float,
    screenHeightDp: Float,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
    fitWorkCover: Boolean = false,
) {
    val label = CardText.label(card) ?: stringResource(R.string.card_untitled_work)
    val openLabel = stringResource(R.string.card_open, label)
    val excerpt = remember(card) { CardText.excerpt(card) }
    val textOnly = card.target.type == ContentTargetType.WORK && card.media == null
    val copy = card.title.ifEmpty { excerpt }
    val cover = card.media?.takeIf { fitWorkCover && card.target.type == ContentTargetType.WORK }
    val hasCaption = card.title.isNotEmpty() || excerpt.isNotEmpty()
    val vertical = hasCaption && (cover != null || remember(copy) { ReadingCardText.vertical(copy) })
    val body = ArtVennDesign.type("body-small", editorial = true)
    val density = LocalDensity.current
    val captionExtent = with(density) { if (vertical) captionWidth(body.fontSize.toDp().value) else 0.dp }
    val imageWidthPx = (slotWidthPx - with(density) { captionExtent.roundToPx() }).coerceAtLeast(1f)
    val fitted = cover?.let {
        workCoverHeight(with(density) { imageWidthPx.toDp() }, it.width, it.height, screenHeightDp.dp)
    }
    val count = remember(card) { ReadingCardText.imageCount(card) }
    // The whole card is the long-press target of the quick actions (A2b B22, profile-reading-card.tsx).
    val quickActions = if (onOpen != null) rememberQuickActionCard(card.target, label, card.authorId) else null
    Box(modifier.fillMaxWidth().height(fitted ?: height).quickActionHolding(quickActions)) {
        if (onOpen != null) {
            Box(
                Modifier
                    .matchParentSize()
                    .cardOpener(openLabel, onOpen, quickActions),
            )
        }
        ArtVennCardFrame(Modifier.fillMaxSize()) {
            when {
                textOnly -> TextOnlyLeaf(card, excerpt, hasCaption, screenHeightDp >= TALL_SCREEN_DP)
                !hasCaption -> ReadingMedia(card, label, slotWidthPx, Modifier.fillMaxSize(), fitted)
                vertical -> Row(Modifier.fillMaxSize()) {
                    ReadingMedia(card, label, imageWidthPx, Modifier.weight(1f).fillMaxHeight(), fitted)
                    VerticalCaption(card, excerpt, fitted ?: height, body, captionExtent)
                }
                else -> Column(Modifier.fillMaxSize()) {
                    ReadingMedia(card, label, slotWidthPx, Modifier.weight(1f).fillMaxWidth())
                    HorizontalCaption(card, excerpt)
                }
            }
        }
        Ordinal(position)
        Badges(live = card.media != null && card.live == true, count = count)
    }
}

@Composable
private fun Ordinal(position: Int) {
    val text = stringResource(R.string.reading_position, position)
    Box(Modifier.size(0.dp).clearAndSetSemantics { contentDescription = text })
}

// Natural aspect for ordinary pictures. Leave a usable touch target on panoramas
// and limit unusually long scrolls to two widths or two thirds of the viewport.
internal fun workCoverHeight(width: Dp, imageWidth: Long, imageHeight: Long, window: Dp): Dp {
    val minimum = 64.dp
    val maximum = minOf(width * 2f, window * (2f / 3f)).coerceAtLeast(minimum)
    val aspect = if (imageWidth > 0 && imageHeight > 0) imageHeight.toFloat() / imageWidth else 1f
    return (width * aspect).coerceIn(minimum, maximum)
}

/** A fitted work cover or a whole image on the surface color; 暂无公开图像 without media; 图像无法加载 with 重试 after a failure. */
@Composable
private fun ReadingMedia(card: ContentCard, label: String, slotWidthPx: Float, modifier: Modifier, fitted: Dp? = null) {
    val media = card.media
    if (media == null) {
        MediaFallback(ImageSlotState.MISSING, label, modifier)
        return
    }
    val image = remember(media) { ImageMedia.of(media) }
    var attempt by remember(media.src) { mutableIntStateOf(0) }
    var failed by remember(media.src) { mutableStateOf(false) }
    if (failed) {
        FailedImage(label, modifier, compact = fitted != null && fitted < 128.dp) {
            failed = false
            attempt += 1
        }
        return
    }
    val framing = if (fitted == null) ImageFraming.Contain else ImageFraming.Cover(
        media.feed?.y?.coerceIn(0.0, 1.0)?.toFloat() ?: ImageFraming.CENTRE,
    )
    val width = slotWidthPx.toDouble()
    val demand = if (fitted == null) ceil(width) else {
        val height = with(LocalDensity.current) { fitted.roundToPx().toDouble() }
        minOf(framing.demandPx(width, height, image.responsive), ceil(2 * width))
    }
    key(attempt) {
        ArtVennImage(
            media = image,
            demandPx = demand,
            framing = framing,
            label = label,
            modifier = modifier,
            wholeOnSurface = true,
            retry = attempt > 0,
            onStateChange = { if (it == ImageSlotState.FAILED) failed = true },
        )
    }
}

@Composable
private fun FailedImage(label: String, modifier: Modifier, compact: Boolean, onRetry: () -> Unit) {
    val colors = ArtVennDesign.colors
    val name = stringResource(R.string.media_failed_label, label)
    val retryName = stringResource(R.string.reading_image_retry, label)
    if (compact) {
        Box(
            modifier.background(colors.getValue("background-muted"))
                .clickable(role = Role.Button, onClick = onRetry)
                .clearAndSetSemantics {
                    contentDescription = retryName
                    role = Role.Button
                    onClick { onRetry(); true }
                },
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.retry), color = colors.getValue("text-primary"), style = ArtVennDesign.type("body-small"))
        }
        return
    }
    Column(
        modifier = modifier
            .background(colors.getValue("background-muted"))
            .padding(ArtVennDesign.spacing.getValue(2)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2), Alignment.CenterVertically),
    ) {
        Column(
            modifier = Modifier.clearAndSetSemantics {
                contentDescription = name
                role = Role.Image
            },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
        ) {
            Icon(ArtVennIcons.Error, contentDescription = null, tint = colors.getValue("text-secondary"))
            Text(stringResource(R.string.media_failed), color = colors.getValue("text-secondary"), style = ArtVennDesign.type("caption"), textAlign = TextAlign.Center)
        }
        val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
        Box(
            Modifier
                .defaultMinSize(minWidth = RetryMinSize, minHeight = RetryMinSize)
                .clearAndSetSemantics {
                    contentDescription = retryName
                    role = Role.Button
                    onClick { onRetry(); true }
                }
                .clickable(role = Role.Button, onClick = onRetry),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.retry),
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("caption"),
                modifier = Modifier
                    .background(colors.getValue("background-elevated"), shape)
                    .border(1.dp, colors.getValue("border-default"), shape)
                    .padding(horizontal = ArtVennDesign.spacing.getValue(3), vertical = ArtVennDesign.spacing.getValue(2)),
            )
        }
    }
}

/** The vertical caption: the title (and its note) or, untitled, the opening, two columns at most, right to left. */
@Composable
private fun VerticalCaption(card: ContentCard, excerpt: String, cardHeight: Dp, body: TextStyle, width: Dp) {
    val colors = ArtVennDesign.colors
    val captionSize = body.fontSize.value
    Box(
        Modifier
            .width(width)
            .fillMaxHeight()
            .background(colors.getValue("background-elevated"))
            .padding(horizontal = CaptionInset, vertical = CaptionPadding),
        contentAlignment = Alignment.TopEnd,
    ) {
        val available = cardHeight - CaptionPadding * 2
        if (card.title.isNotEmpty()) {
            val parts = remember(card.title) { ReadingCardText.titleParts(card.title) }
            VerticalLines(
                primary = parts.primary,
                suffix = parts.suffix,
                color = colors.getValue("text-primary"),
                suffixColor = colors.getValue("text-secondary"),
                suffixSize = ArtVennDesign.type("caption").fontSize.value,
                style = body.copy(fontWeight = FontWeight.Normal),
                available = available,
                modifier = Modifier.clearAndSetSemantics {
                    contentDescription = card.title
                    heading()
                },
            )
        } else if (excerpt.isNotEmpty()) {
            VerticalLines(
                primary = excerpt,
                suffix = "",
                color = colors.getValue("text-secondary"),
                suffixColor = colors.getValue("text-secondary"),
                suffixSize = captionSize,
                style = body,
                available = available,
                modifier = Modifier.clearAndSetSemantics { contentDescription = excerpt },
            )
        }
    }
}

/**
 * Two mixed-orientation columns at most, starting on the right. The card exposes the full
 * original title or excerpt to accessibility even when it exceeds the two-column preview.
 */
@Composable
private fun VerticalLines(
    primary: String,
    suffix: String,
    color: Color,
    suffixColor: Color,
    suffixSize: Float,
    style: TextStyle,
    available: Dp,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val resolver = LocalFontFamilyResolver.current
    val pitch = with(density) { (style.fontSize.toPx() * TITLE_PITCH).toDp() }
    val layout = remember(primary, suffix, color, suffixColor, suffixSize, style, resolver, density) {
        val shown = VerticalText.quotes(primary)
        val source = shown + VerticalText.quotes(suffix)
        val spans = if (suffix.isEmpty()) emptyList() else listOf(
            AnnotatedString.Range(SpanStyle(color = suffixColor, fontSize = suffixSize.sp), shown.length, source.length),
        )
        VerticalLayout(VerticalBlock(source), style.copy(color = color), density, resolver, spans)
    }
    val columns = remember(layout, available) {
        layout.columns(with(density) { available.toPx() }, spacing = CELL_HEIGHT, maxColumns = MAX_COLUMNS)
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Row(modifier) {
            for (column in columns) VerticalInkColumn(layout, column, Modifier.width(pitch))
        }
    }
}

private const val MAX_COLUMNS = 2

/** A Latin title (or opening) under the image: two lines at 1.4. */
@Composable
private fun HorizontalCaption(card: ContentCard, excerpt: String) {
    val colors = ArtVennDesign.colors
    val body = ArtVennDesign.type("body-small", editorial = true).copy(lineHeight = 1.4.em)
    Box(
        Modifier
            .fillMaxWidth()
            .background(colors.getValue("background-elevated"))
            .padding(horizontal = ArtVennDesign.spacing.getValue(3), vertical = ArtVennDesign.spacing.getValue(2)),
    ) {
        if (card.title.isNotEmpty()) {
            val parts = remember(card.title) { ReadingCardText.titleParts(card.title) }
            Text(
                text = titleText(parts, colors.getValue("text-secondary")),
                color = colors.getValue("text-primary"),
                style = body.copy(fontWeight = FontWeight.Normal),
                maxLines = 2,
                overflow = TextOverflow.Clip,
                modifier = Modifier.clearAndSetSemantics {
                    contentDescription = card.title
                    heading()
                },
            )
        } else if (excerpt.isNotEmpty()) {
            Text(text = excerpt, color = colors.getValue("text-secondary"), style = body, maxLines = 2, overflow = TextOverflow.Clip)
        }
    }
}

@Composable
private fun titleText(parts: ReadingCardText.TitleParts, suffixColor: Color): AnnotatedString {
    val caption = ArtVennDesign.type("caption").fontSize
    return remember(parts, suffixColor, caption) {
        buildAnnotatedString {
            append(parts.primary)
            if (parts.suffix.isNotEmpty()) withStyle(SpanStyle(color = suffixColor, fontSize = caption)) { append(parts.suffix) }
        }
    }
}

/** A work that is its text: the title, then the opening; 暂无可预览的内容 when it has neither. */
@Composable
private fun TextOnlyLeaf(card: ContentCard, excerpt: String, hasCaption: Boolean, tall: Boolean) {
    val colors = ArtVennDesign.colors
    if (!hasCaption) {
        Box(Modifier.fillMaxSize().padding(ArtVennDesign.spacing.getValue(4)), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.reading_empty),
                color = colors.getValue("text-tertiary"),
                style = ArtVennDesign.type("body-small", editorial = true),
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    val body = ArtVennDesign.type("body-small", editorial = true)
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.getValue("background-elevated"))
            .padding(ArtVennDesign.spacing.getValue(3)),
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
    ) {
        if (card.title.isNotEmpty()) {
            val parts = remember(card.title) { ReadingCardText.titleParts(card.title) }
            Text(
                text = titleText(parts, colors.getValue("text-secondary")),
                color = colors.getValue("text-primary"),
                style = body.copy(fontWeight = FontWeight.SemiBold, lineHeight = 1.5.em),
                maxLines = 2,
                overflow = TextOverflow.Clip,
                modifier = Modifier.clearAndSetSemantics {
                    contentDescription = card.title
                    heading()
                },
            )
        }
        if (excerpt.isNotEmpty()) {
            val alone = card.title.isEmpty()
            val lines = when {
                tall && alone -> 6
                tall || alone -> 4
                else -> 2
            }
            Text(
                text = excerpt,
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("body-small", editorial = true).copy(lineHeight = 1.8.em),
                maxLines = lines,
                overflow = TextOverflow.Clip,
            )
        }
    }
}

/** The LIVE badge and the image total, --yoyi-space-2 in from the top-start corner, under no pointer. */
@Composable
private fun Badges(live: Boolean, count: Long) {
    if (!live && count <= 1) return
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val caption = ArtVennDesign.type("caption")
    val pill = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    val liveText = stringResource(R.string.card_live_badge)
    val liveName = stringResource(R.string.card_live_label)
    val countName = stringResource(R.string.reading_image_count, count.toInt())
    Row(Modifier.padding(spacing.getValue(2)), horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
        if (live) {
            Text(
                text = liveText,
                color = colors.getValue("paper-light"),
                style = caption.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.06.em, lineHeight = 1.2.em),
                modifier = Modifier
                    .clearAndSetSemantics {
                        contentDescription = liveName
                        role = Role.Image
                    }
                    .background(colors.getValue("overlay"), pill)
                    .padding(horizontal = spacing.getValue(3), vertical = spacing.getValue(1)),
            )
        }
        if (count > 1) {
            Row(
                modifier = Modifier
                    .clearAndSetSemantics {
                        contentDescription = countName
                        role = Role.Image
                    }
                    .background(colors.getValue("background-elevated"), pill)
                    .padding(horizontal = spacing.getValue(2), vertical = spacing.getValue(1)),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing.getValue(1)),
            ) {
                Icon(ArtVennIcons.Image, contentDescription = null, tint = colors.getValue("text-secondary"), modifier = Modifier.size(BadgeIcon))
                Text(text = count.toString(), color = colors.getValue("text-secondary"), style = caption)
            }
        }
    }
}
