package com.artvenn.app.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.artvenn.app.R
import com.artvenn.app.actions.ComposeContentState
import com.artvenn.app.actions.QuickActionCard
import com.artvenn.app.actions.cardOpener
import com.artvenn.app.actions.quickActionHolding
import com.artvenn.app.actions.rememberQuickActionCard
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.InlineImageFrame
import com.artvenn.app.media.LocalCoordinatedInlineImages
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.ImageSlotState
import com.artvenn.app.media.MediaFallback
import com.artvenn.designsystem.ArtVennCardBody
import com.artvenn.designsystem.ArtVennCardDefaults
import com.artvenn.designsystem.ArtVennCardFrame
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennLiveBadge
import com.artvenn.designsystem.ArtVennProvinceBadge
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogSearchItem
import com.artvenn.model.CatalogSummary
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.FeedFrame
import com.artvenn.reading.CardCover
import com.artvenn.reading.CardText
import com.artvenn.reading.CoverFit
import com.artvenn.reading.SlotDemand
import kotlin.math.roundToInt

// The two-column card (M12) of 碑刻 (apps/web/features/authors/content-card.tsx, variant feed)
// and 书帖 (apps/web/features/home/catalog-card.tsx CatalogCardPresentation, variant feed), with
// the styles of apps/web/features/home/home-screen.module.css. A card with an opener is a fan card
// (A2b B22): a long press opens the quick actions; the Search row card is not (the Web's
// `quickActions` apply to the feed variant only).

/** .cardTitle: 15 px (a Web literal, not a token), weight 600, line height 1.45, two lines. */
@Composable
private fun titleStyle(): TextStyle =
    ArtVennDesign.type("card-title").copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 1.45.em)

/** .cardMetadata and .cardSummary: the metadata size, weight 400, line height 1.45. */
@Composable
private fun secondaryStyle(): TextStyle =
    ArtVennDesign.type("metadata").copy(fontWeight = FontWeight.Normal, lineHeight = 1.45.em)

/**
 * The cover box (`CatalogCardMedia`, variant feed): the image's own shape within 3:4 and 3:2,
 * covered at the centre or kept in its author's framing, the API placeholder behind a covering
 * image, the LIVE badge on a live cover. Missing media shows the 4:3 暂无公开图像 box; a failed
 * image keeps the clamped box with 图像无法加载. [slotWidthPx] is the card's width in pixels. A
 * card placed across both columns ([span]) has a 3:2 box (home-screen.module.css, the full-span
 * `.feedMedia` and `.mediaFallback`); an ultra-wide 碑刻 image clamps to 3:2 anyway.
 */
@Composable
internal fun CardCoverBox(
    media: ImageMedia?,
    feed: FeedFrame?,
    label: String,
    slotWidthPx: Float,
    span: Boolean,
    live: Boolean,
    modifier: Modifier = Modifier,
) {
    if (media == null) {
        val box = if (span) SPAN_ASPECT else CardCover.DEFAULT_ASPECT
        MediaFallback(ImageSlotState.MISSING, label, modifier.fillMaxWidth().aspectRatio(box.toFloat()))
        return
    }
    val box = cardCoverAspect(media, span)
    val frame = remember(media.responsive, feed, slotWidthPx, span) { cardCoverFrame(media, feed, slotWidthPx, span) }
    val coordinated = LocalCoordinatedInlineImages.current
    Box(modifier.fillMaxWidth().aspectRatio(box.toFloat())) {
        ArtVennImage(
            media = media,
            demandPx = frame.demandPx(media.responsive),
            framing = frame.framing,
            label = label,
            modifier = Modifier.fillMaxSize(),
            wholeOnSurface = true,
            frame = frame.takeIf { coordinated },
        )
        if (live) {
            ArtVennLiveBadge(
                text = stringResource(R.string.card_live_badge),
                contentDescription = stringResource(R.string.card_live_label),
            )
        }
    }
}

private const val SPAN_ASPECT = 3.0 / 2.0

private fun cardCoverAspect(media: ImageMedia, span: Boolean): Double =
    if (span) SPAN_ASPECT else CardCover.aspectRatio(media.responsive.width, media.responsive.height)

/** The same cover rendition and decode frame for a displayed or prefetched masonry card. */
internal fun cardCoverFrame(media: ImageMedia, feed: FeedFrame?, slotWidthPx: Float, span: Boolean): InlineImageFrame {
    val responsive = media.responsive
    val box = cardCoverAspect(media, span)
    val presentation = CardCover.presentation(responsive.width, responsive.height, feed, span)
    val framing = if (presentation.fit == CoverFit.COVER) ImageFraming.Cover(presentation.y.toFloat()) else ImageFraming.Contain
    val demand = if (framing == ImageFraming.Contain) {
        framing.demandPx(slotWidthPx.toDouble(), slotWidthPx / box, responsive)
    } else {
        SlotDemand.feedCard(slotWidthPx.toDouble(), responsive.width, responsive.height)
    }
    val width = slotWidthPx.roundToInt().coerceAtLeast(1)
    val height = (width / box.toFloat()).roundToInt().coerceAtLeast(1)
    return InlineImageFrame(width, height, framing, renditionDemandPx = demand)
}

/**
 * The card shell: the frame, the province badge in its top-end corner and, when the card opens
 * something, the transparent full-card button `打开{label}` above everything ([openModifier]
 * applies to that button, before its click handling). With [quickActions] the button is a fan
 * card's (the long press, the TalkBack actions) and the card draws the holding border.
 */
@Composable
private fun CardShell(
    label: String,
    province: String?,
    onOpen: (() -> Unit)?,
    modifier: Modifier,
    openModifier: Modifier = Modifier,
    quickActions: QuickActionCard? = null,
    content: @Composable () -> Unit,
) {
    val openLabel = stringResource(R.string.card_open, label)
    Box(modifier.fillMaxWidth().quickActionHolding(quickActions)) {
        ArtVennCardFrame { content() }
        ArtVennProvinceBadge(province)
        if (onOpen != null) {
            Box(
                Modifier
                    .matchParentSize()
                    .then(openModifier)
                    .cardOpener(openLabel, onOpen, quickActions),
            )
        }
    }
}

/**
 * A 碑刻 card (`ContentCard`, variant feed). A Catalog card opens Detail through [onOpen]; a
 * work card has no opener in A1 (ruling 1: a work's Detail is a later increment), so [onOpen]
 * is null for it. No 碑刻 metadata line in the feed variant.
 */
@Composable
internal fun InscriptionCard(
    card: ContentCard,
    slotWidthPx: Float,
    span: Boolean,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
    showCalligraphyPeriod: Boolean = false,
) {
    val label = CardText.label(card) ?: stringResource(R.string.card_untitled_work)
    val body = remember(card) { CardText.body(card) }
    // Signed in, the card's own state is read while it is shown (A2b B21); it shows no control.
    ComposeContentState(card.target)
    val quickActions = if (onOpen != null) rememberQuickActionCard(card.target, label) else null
    CardShell(label, card.province.takeIf { CardText.showsProvince(card) }, onOpen, modifier, quickActions = quickActions) {
        if (body is CardText.Body.TextOnly) {
            TextOnlyBlock(body)
            return@CardShell
        }
        CardCoverBox(
            media = card.media?.let(ImageMedia::of),
            feed = card.media?.feed,
            label = label,
            slotWidthPx = slotWidthPx,
            span = span,
            live = CardText.showsLive(card),
        )
        when (body) {
            is CardText.Body.Title -> ArtVennCardBody {
                CardTitle(body.title)
                if (showCalligraphyPeriod && card.kind == ContentKind.CALLIGRAPHY) {
                    val kind = stringResource(R.string.catalog_kind_calligraphy)
                    val metadata = card.periodLabel?.let { stringResource(R.string.catalog_card_metadata, kind, it) } ?: kind
                    CardSecondary(metadata, maxLines = Int.MAX_VALUE)
                }
            }
            is CardText.Body.Excerpt -> ArtVennCardBody { CardSecondary(body.excerpt, maxLines = 2) }
            else -> Unit
        }
    }
}

// The row card of Search results (`CatalogCardPresentation`, variant inscription) with
// home-screen.module.css .inscriptionCard: at least 104 px tall, an 88 px media column whose image
// is 104 px tall and covered at the centre (the column keeps its own background when the body is
// taller), the body padded --yoyi-space-4 and centred vertically.
private val RowMediaWidth = 88.dp
private val RowMinHeight = 104.dp

/**
 * A Search result card (`CatalogCardPresentation`, variant inscription): the thumbnail, the title
 * (two lines), `{碑刻|书帖}` with ` · period` when present, the summary (two lines) when present,
 * the province badge and the full-card button `打开{title}`, which [openModifier] decorates.
 */
@Composable
internal fun CatalogRowCard(
    item: CatalogSearchItem,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    openModifier: Modifier = Modifier,
) {
    val kind = stringResource(
        when (item.kind) {
            CatalogKind.CALLIGRAPHY -> R.string.catalog_kind_calligraphy
            CatalogKind.INSCRIPTION -> R.string.catalog_kind_inscription
        },
    )
    val metadata = item.periodLabel?.let { stringResource(R.string.catalog_card_metadata, kind, it) } ?: kind
    val density = LocalDensity.current.density.toDouble()
    val media = item.representativeMedia
    // Signed in, the result's own state is read while it is shown, as the Web's live Catalog
    // card does in Search (A2b B21); the row shows no control.
    ComposeContentState(remember(item.id) { ContentTarget(ContentTargetType.CATALOG, item.id) })
    CardShell(item.title, item.province, onOpen, modifier, openModifier) {
        Box(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RowMinHeight)
                    .padding(start = RowMediaWidth)
                    .padding(ArtVennDesign.spacing.getValue(4)),
                verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(1), Alignment.CenterVertically),
            ) {
                CardTitle(item.title)
                CardSecondary(metadata, maxLines = Int.MAX_VALUE)
                item.summary?.let { CardSecondary(it, maxLines = 2) }
            }
            // Measured after the body with the card's size: the media column spans its height.
            Box(Modifier.matchParentSize()) {
                Box(
                    Modifier
                        .width(RowMediaWidth)
                        .fillMaxHeight()
                        .background(ArtVennDesign.colors.getValue("background-muted")),
                ) {
                    if (media == null) {
                        MediaFallback(ImageSlotState.MISSING, item.title, Modifier.fillMaxSize())
                    } else {
                        val demand = remember(density, media.width, media.height) {
                            SlotDemand.inscriptionThumbnail(density, media.width, media.height)
                        }
                        ArtVennImage(
                            media = ImageMedia.of(media),
                            demandPx = demand,
                            framing = ImageFraming.Cover(),
                            label = item.title,
                            modifier = Modifier.fillMaxWidth().height(RowMinHeight),
                        )
                    }
                }
            }
        }
    }
}

/** A 书帖 card (`CatalogCardPresentation`, variant feed): cover, title and `书帖 · period`. */
@Composable
internal fun CalligraphyCard(
    item: CatalogSummary,
    slotWidthPx: Float,
    span: Boolean,
    onOpen: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val kind = stringResource(
        when (item.kind) {
            CatalogKind.CALLIGRAPHY -> R.string.catalog_kind_calligraphy
            CatalogKind.INSCRIPTION -> R.string.catalog_kind_inscription
        },
    )
    val metadata = item.periodLabel?.let { stringResource(R.string.catalog_card_metadata, kind, it) } ?: kind
    // Signed in, the card's own state is read while it is shown (A2b B21, the Web's
    // live-catalog-cards.tsx); it shows no control, and the long press (slice 8) finds it known.
    val target = remember(item.id) { ContentTarget(ContentTargetType.CATALOG, item.id) }
    ComposeContentState(target)
    val quickActions = if (onOpen != null) rememberQuickActionCard(target, item.title) else null
    CardShell(item.title, item.province, onOpen, modifier, quickActions = quickActions) {
        CardCoverBox(
            media = item.representativeMedia?.let(ImageMedia::of),
            feed = null,
            label = item.title,
            slotWidthPx = slotWidthPx,
            span = span,
            live = false,
        )
        ArtVennCardBody {
            CardTitle(item.title)
            CardSecondary(metadata, maxLines = Int.MAX_VALUE)
        }
    }
}

@Composable
private fun CardTitle(text: String) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-primary"),
        style = titleStyle(),
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun CardSecondary(text: String, maxLines: Int) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-secondary"),
        style = secondaryStyle(),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * A work without media (.cardText): the title, then the excerpt in body-small with line height
 * 1.6, eight lines alone or six in the secondary color under a title. No cover is invented.
 */
@Composable
private fun TextOnlyBlock(body: CardText.Body.TextOnly) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(ArtVennCardDefaults.TextPadding),
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
    ) {
        body.title?.let { CardTitle(it) }
        body.excerpt?.let { excerpt ->
            Text(
                text = excerpt,
                color = ArtVennDesign.colors.getValue(if (body.title != null) "text-secondary" else "text-primary"),
                style = ArtVennDesign.type("body-small").copy(lineHeight = 1.6.em),
                maxLines = if (body.title != null) 6 else 8,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
