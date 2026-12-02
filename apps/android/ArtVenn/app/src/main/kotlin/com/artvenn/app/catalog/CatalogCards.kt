package com.artvenn.app.catalog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.artvenn.app.R
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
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
import com.artvenn.model.CatalogSummary
import com.artvenn.model.ContentCard
import com.artvenn.model.FeedFrame
import com.artvenn.reading.CardCover
import com.artvenn.reading.CardText
import com.artvenn.reading.CoverFit
import com.artvenn.reading.SlotDemand

// The two-column card (M12) of 碑刻 (apps/web/features/authors/content-card.tsx, variant feed)
// and 书帖 (apps/web/features/home/catalog-card.tsx CatalogCardPresentation, variant feed), with
// the styles of apps/web/features/home/home-screen.module.css.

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
    val width = media.responsive.width
    val height = media.responsive.height
    val presentation = remember(width, height, feed, span) { CardCover.presentation(width, height, feed, span) }
    val framing = if (presentation.fit == CoverFit.COVER) ImageFraming.Cover(presentation.y.toFloat()) else ImageFraming.Contain
    val demand = remember(slotWidthPx, width, height) { SlotDemand.feedCard(slotWidthPx.toDouble(), width, height) }
    val box = if (span) SPAN_ASPECT else CardCover.aspectRatio(width, height)
    Box(modifier.fillMaxWidth().aspectRatio(box.toFloat())) {
        ArtVennImage(
            media = media,
            demandPx = demand,
            framing = framing,
            label = label,
            modifier = Modifier.fillMaxSize(),
            wholeOnSurface = true,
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

/**
 * The card shell: the frame, the province badge in its top-end corner and, when the card opens
 * something, the transparent full-card button `打开{label}` above everything.
 */
@Composable
private fun CardShell(
    label: String,
    province: String?,
    onOpen: (() -> Unit)?,
    modifier: Modifier,
    content: @Composable () -> Unit,
) {
    val openLabel = stringResource(R.string.card_open, label)
    Box(modifier.fillMaxWidth()) {
        ArtVennCardFrame { content() }
        ArtVennProvinceBadge(province)
        if (onOpen != null) {
            Box(
                Modifier
                    .matchParentSize()
                    .semantics { contentDescription = openLabel }
                    .clickable(role = Role.Button, onClick = onOpen),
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
) {
    val label = CardText.label(card) ?: stringResource(R.string.card_untitled_work)
    val body = remember(card) { CardText.body(card) }
    CardShell(label, card.province.takeIf { CardText.showsProvince(card) }, onOpen, modifier) {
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
            is CardText.Body.Title -> ArtVennCardBody { CardTitle(body.title) }
            is CardText.Body.Excerpt -> ArtVennCardBody { CardSecondary(body.excerpt, maxLines = 2) }
            else -> Unit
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
    CardShell(item.title, item.province, onOpen, modifier) {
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
