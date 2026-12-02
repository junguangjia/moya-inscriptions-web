package com.artvenn.app.discover

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.artvenn.app.R
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.ImageSlotState
import com.artvenn.app.media.MediaFallback
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennLiveBadge
import com.artvenn.designsystem.ArtVennMotion
import com.artvenn.designsystem.ArtVennPostFrame
import com.artvenn.designsystem.ArtVennProvinceBadge
import com.artvenn.designsystem.MediaSlotSurface
import com.artvenn.designsystem.MotionDuration
import com.artvenn.designsystem.MotionEasing
import com.artvenn.model.ContentCard
import com.artvenn.reading.CardText
import com.artvenn.reading.CoverFit
import com.artvenn.reading.FeedPostMedia
import com.artvenn.reading.FeedPostParts
import com.artvenn.reading.FeedSlides
import com.artvenn.reading.PostBody
import com.artvenn.reading.PostDots
import com.artvenn.reading.PostHeading
import com.artvenn.reading.PostImage
import com.artvenn.reading.PostStage
import com.artvenn.reading.PostTrailing
import com.artvenn.reading.PublicationDate
import com.artvenn.reading.SlotDemand
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch

// The 书法模式 post (M12): apps/web/features/authors/feed-post.tsx, feed-post-stage.tsx,
// feed-post-dots.tsx and feed-post-body.tsx with the styles of
// apps/web/features/home/home-screen.module.css (1 px = 1 dp). A1 ruling 1: no author header,
// no actions but the trailing one, no colophons or seal, no double-tap like, no long press; a
// work's title and body are text.

// .postDots: min-height 24 px, padding-top --yoyi-space-2; .postDotTarget 22 x 22 px.
private val DotsMinHeight = 24.dp
private val DotTarget = 22.dp

// .actions min 44 x 44 px buttons (48 dp touch targets here), glyph 24 px, stroke 1.75.
private val ActionTarget = 48.dp
private val GlyphSize = 24.dp

// feed-post-actions.tsx: EXPAND_PATH (rotated 180° when expanded) and DETAIL_PATH, 24 px box.
private val ExpandGlyph: ImageVector by lazy { glyph("expand", "m6 9 6 6 6-6") }
private val DetailGlyph: ImageVector by lazy { glyph("detail", "m9.5 5 7 7-7 7") }

private fun glyph(name: String, path: String): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = GlyphSize,
    defaultHeight = GlyphSize,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    addPath(
        pathData = addPathNodes(path),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 1.75f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    )
}.build()

/**
 * One post. [onOpenDetail] is the Catalog opener (the title and 查看详情), null for a work;
 * [onOpenViewer] opens the feed Viewer on the tapped image (its index and media id), at once:
 * there is no double-tap like to wait for in A1.
 */
@Composable
internal fun DiscoverPost(
    card: ContentCard,
    onOpenDetail: (() -> Unit)?,
    onOpenViewer: (index: Int, mediaId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = CardText.label(card) ?: stringResource(R.string.card_untitled_work)
    var expanded by rememberSaveable { mutableStateOf(false) }
    var overflow by remember { mutableStateOf(false) }
    val heading = remember(card) { FeedPostParts.heading(card) }
    ArtVennPostFrame(modifier) {
        when (FeedPostParts.stage(card)) {
            PostStage.IMAGES -> PostImages(card, label, onOpenViewer)
            PostStage.MISSING -> Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                MediaFallback(ImageSlotState.MISSING, label, Modifier.fillMaxSize())
                if (FeedPostParts.showsProvince(card)) ArtVennProvinceBadge(card.province)
            }
            PostStage.NONE -> Unit
        }
        when (heading) {
            is PostHeading.Title -> PostTitle(heading.text, label, expanded, onOpenDetail.takeIf { heading.opensDetail })
            is PostHeading.Summary -> PostLine(heading.text, postTextStyle(), maxLines = 2)
            PostHeading.None -> Unit
        }
        if (FeedPostParts.hasBody(card)) {
            PostBodyText(CardText.excerpt(card), expanded, onOverflow = { overflow = it })
        }
        when (FeedPostParts.trailing(card, overflow)) {
            PostTrailing.EXPAND -> TrailingRow {
                val rotation by animateFloatAsState(
                    targetValue = if (expanded) 180f else 0f,
                    animationSpec = ArtVennMotion.spec(MotionDuration.FAST, MotionEasing.STANDARD, ArtVennDesign.reducedMotion),
                    label = "expand",
                )
                TrailingButton(
                    glyph = ExpandGlyph,
                    label = stringResource(if (expanded) R.string.post_collapse else R.string.post_expand),
                    rotation = rotation,
                    onClick = { expanded = !expanded },
                )
            }
            PostTrailing.DETAIL -> if (onOpenDetail != null) {
                TrailingRow { TrailingButton(DetailGlyph, stringResource(R.string.post_detail), 0f, onOpenDetail) }
            }
            PostTrailing.NONE -> Unit
        }
        PostDay(card.firstPublishedAt)
    }
}

@Composable
private fun postTextStyle(): TextStyle = ArtVennDesign.type("body").copy(lineHeight = 1.5.em)

/** .postTitle: padding 4 / 12 / 0, body size, line height 1.5, weight 600, two lines until expanded. */
@Composable
private fun PostTitle(text: String, label: String, expanded: Boolean, onOpen: (() -> Unit)?) {
    val openLabel = stringResource(R.string.card_open, label)
    val opener = if (onOpen == null) {
        Modifier
    } else {
        Modifier
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = openLabel }
    }
    PostLine(
        text = text,
        style = postTextStyle().copy(fontWeight = FontWeight.SemiBold),
        maxLines = if (expanded) Int.MAX_VALUE else 2,
        modifier = opener,
    )
}

@Composable
private fun PostLine(text: String, style: TextStyle, maxLines: Int, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-primary"),
        style = style,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = ArtVennDesign.spacing.getValue(4), top = ArtVennDesign.spacing.getValue(2), end = ArtVennDesign.spacing.getValue(4)),
    )
}

/**
 * A work's body (.postBody, .postBodyText): the card's excerpt (A1 does not read the full text,
 * which belongs to A2), body size, line height 1.8, three lines while collapsed. A collapsed body
 * that overflows exposes only its opening to accessibility (`collapsedOpening`).
 */
@Composable
private fun PostBodyText(text: String, expanded: Boolean, onOverflow: (Boolean) -> Unit) {
    var fitting by remember(text) { mutableStateOf<Int?>(null) }
    var overflows by remember(text) { mutableStateOf(false) }
    val opening = if (!expanded && overflows) PostBody.collapsedOpening(text, fitting) else null
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-primary"),
        style = ArtVennDesign.type("body").copy(lineHeight = 1.8.em),
        maxLines = if (expanded) Int.MAX_VALUE else PostBody.COLLAPSED_LINES,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { layout ->
            if (!expanded) {
                val clipped = layout.hasVisualOverflow
                fitting = if (layout.lineCount > 0) layout.getLineEnd(minOf(PostBody.COLLAPSED_LINES, layout.lineCount) - 1, visibleEnd = false) else 0
                if (clipped != overflows) {
                    overflows = clipped
                    onOverflow(clipped)
                }
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ArtVennDesign.spacing.getValue(4), top = ArtVennDesign.spacing.getValue(2), end = ArtVennDesign.spacing.getValue(4))
            .then(if (opening != null) Modifier.clearAndSetSemantics { this.text = AnnotatedString(opening) } else Modifier),
    )
}

/** The action row (.actions, padding 0 4 px) with only the trailing action at its end. */
@Composable
private fun TrailingRow(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(2)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.weight(1f))
        content()
    }
}

@Composable
private fun TrailingButton(glyph: ImageVector, label: String, rotation: Float, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(ActionTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = glyph,
            contentDescription = null,
            tint = ArtVennDesign.colors.getValue("text-primary"),
            modifier = Modifier.size(GlyphSize).rotate(rotation),
        )
    }
}

/** .postDate: padding 0 12 px, caption size, line height 1.5, text-tertiary; none without a day. */
@Composable
private fun PostDay(value: String?) {
    val day = remember(value) { PublicationDate.day(value, Instant.now(), ZoneId.systemDefault()) } ?: return
    val text = if (day.year == null) {
        stringResource(R.string.post_day, day.month, day.day)
    } else {
        stringResource(R.string.post_date, day.year!!, day.month, day.day)
    }
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-tertiary"),
        style = ArtVennDesign.type("caption").copy(lineHeight = 1.5.em),
        modifier = Modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(4)),
    )
}

/**
 * The image stage: one box for the post, 1:1 to 4:5 from the first image, on background-page.
 * Two or more images page right to left (the first at the right edge), one per fling, and swipes
 * never reach the Home pager; the dots follow below. The province badge sits on the stage of a
 * Catalog item, the LIVE badge on the first image of a live item.
 */
@Composable
private fun PostImages(card: ContentCard, label: String, onOpenViewer: (Int, String) -> Unit) {
    val images = remember(card) { FeedPostMedia.images(card) }
    val first = images.first().responsive
    val ratio = FeedSlides.stageAspect(first.width.toDouble(), first.height.toDouble())
    // Not saveable: a post that leaves the list returns on its first image (the Web's reset on exit).
    val pager = if (images.size > 1) remember(card.target, images.size) { PagerState(0, 0f) { images.size } } else null
    val live = card.live == true
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .aspectRatio((1.0 / ratio).toFloat())
            .background(ArtVennDesign.colors.getValue("background-page"))
            .clipToBounds(),
    ) {
        val demand = SlotDemand.postStage(constraints.maxWidth.toDouble())
        if (pager == null) {
            Slide(images[0], 0, 1, ratio, demand, label, live, onOpenViewer)
        } else {
            val mediaLabel = stringResource(R.string.post_media_label)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                HorizontalPager(
                    state = pager,
                    key = { images[it].id },
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(KeepSwipesLocal)
                        .semantics {
                            contentDescription = mediaLabel
                            isTraversalGroup = true
                        },
                ) { page ->
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Slide(images[page], page, images.size, ratio, demand, label, live, onOpenViewer)
                    }
                }
            }
        }
        if (FeedPostParts.showsProvince(card)) ArtVennProvinceBadge(card.province)
    }
    if (pager != null) PostDotRow(pager, images.size, label)
}

/** The strip consumes what is left of a horizontal swipe, so the Home pager never moves with it. */
private val KeepSwipesLocal = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = Velocity(available.x, 0f)
}

/**
 * One image: cropped at its framing when taller than the stage (a work's author framing, centred
 * otherwise), else whole on the page color. A tap opens the Viewer on it, unless it failed.
 */
@Composable
private fun Slide(
    image: PostImage,
    index: Int,
    count: Int,
    stageRatio: Double,
    demand: Double,
    label: String,
    live: Boolean,
    onOpenViewer: (Int, String) -> Unit,
) {
    val width = image.responsive.width.toDouble()
    val height = image.responsive.height.toDouble()
    val framing = remember(image, stageRatio) {
        if (FeedSlides.fit(width, height, stageRatio, image.feed) == CoverFit.COVER) {
            ImageFraming.Cover((FeedSlides.positionY(width, height, stageRatio, image.feed) ?: FeedSlides.CENTRE_Y).toFloat())
        } else {
            ImageFraming.Contain
        }
    }
    var slot by remember(image.id) { mutableStateOf(ImageSlotState.PLACEHOLDER) }
    val failed = slot == ImageSlotState.FAILED
    val viewLabel = stringResource(R.string.post_view_image, label)
    val slideLabel = if (count > 1) stringResource(R.string.post_slide_label, index + 1, count) else null
    val open = { onOpenViewer(index, image.id) }
    Box(Modifier.fillMaxSize()) {
        // The image button (`查看图像：label`); a failed image keeps its fallback and no button.
        val button = if (failed) {
            Modifier
        } else {
            Modifier
                .clickable(role = Role.Button, onClick = open)
                .clearAndSetSemantics {
                    contentDescription = viewLabel
                    if (slideLabel != null) stateDescription = slideLabel
                    role = Role.Button
                    onClick { open(); true }
                }
        }
        Box(Modifier.fillMaxSize().then(button)) {
            ArtVennImage(
                media = ImageMedia(image.id, image.responsive, image.placeholderColor),
                demandPx = demand,
                framing = framing,
                label = label,
                modifier = Modifier.fillMaxSize(),
                surface = MediaSlotSurface.STAGE,
                onStateChange = { slot = it },
            )
        }
        if (index == 0 && live && !failed) {
            ArtVennLiveBadge(
                text = stringResource(R.string.card_live_badge),
                contentDescription = stringResource(R.string.card_live_label),
            )
        }
    }
}

/**
 * The dots (.postDots): the first image's dot on the right, at most five with smaller edge dots
 * where more images continue; each grows from 6 to 8 dp and darkens from border-strong to
 * text-primary with the live swipe progress. A dot moves the strip to its image.
 */
@Composable
private fun PostDotRow(pager: PagerState, count: Int, label: String) {
    val colors = ArtVennDesign.colors
    val idle = colors.getValue("border-strong")
    val lit = colors.getValue("text-primary")
    val scope = rememberCoroutineScope()
    val reducedMotion = ArtVennDesign.reducedMotion
    val progress = { pager.currentPage + pager.currentPageOffsetFraction.toDouble() }
    val indicated by remember(pager, count) { derivedStateOf { PostDots.indicated(progress(), count) } }
    val settled = pager.settledPage
    val groupLabel = stringResource(R.string.post_dots_label)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = DotsMinHeight)
                .padding(top = ArtVennDesign.spacing.getValue(2))
                .semantics {
                    contentDescription = groupLabel
                    isTraversalGroup = true
                    collectionInfo = CollectionInfo(rowCount = 1, columnCount = count)
                },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (dot in PostDots.window(count, indicated)) {
                val dotLabel = stringResource(R.string.post_dot_label, dot.index + 1, label)
                Box(
                    modifier = Modifier
                        .size(DotTarget)
                        .clickable(role = Role.Button) {
                            scope.launch {
                                if (reducedMotion) pager.scrollToPage(dot.index) else pager.animateScrollToPage(dot.index)
                            }
                        }
                        .semantics {
                            contentDescription = dotLabel
                            selected = settled == dot.index
                        }
                        .drawBehind {
                            val near = PostDots.nearness(progress(), dot.index)
                            val radius = PostDots.size(dot.edge, near).dp.toPx() / 2f
                            drawCircle(lerp(idle, lit, near.toFloat()), radius)
                        },
                )
            }
        }
    }
}
