package com.artvenn.app.discover

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.actions.PostActionRow
import com.artvenn.app.actions.rememberPostDoubleTap
import com.artvenn.app.authors.PostAuthorHeader
import com.artvenn.app.data.LocalPostReads
import com.artvenn.app.data.PostBodyRead
import com.artvenn.app.discussion.CalligraphyColophonPresentation
import com.artvenn.app.discussion.LocalDiscussionSources
import com.artvenn.app.discussion.rememberFeedColophonPresentation
import com.artvenn.app.media.ContinuousPostImageStage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageSlotState
import com.artvenn.app.media.MediaFallback
import com.artvenn.app.media.PostImageStage
import com.artvenn.app.media.PostStripState
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennMotion
import com.artvenn.designsystem.ArtVennPostFrame
import com.artvenn.designsystem.ArtVennProvinceBadge
import com.artvenn.designsystem.MotionDuration
import com.artvenn.designsystem.MotionEasing
import com.artvenn.model.CatalogExcerptSource
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTargetType
import com.artvenn.model.ContributorAttribution
import com.artvenn.model.ContributorRole
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.model.isPublicUserId
import com.artvenn.reading.CardText
import com.artvenn.reading.CommunityIdentifiers
import com.artvenn.reading.CoverFit
import com.artvenn.reading.FeedPostMedia
import com.artvenn.reading.FeedPostParts
import com.artvenn.reading.FeedSlides
import com.artvenn.reading.PostBody
import com.artvenn.reading.PostHeading
import com.artvenn.reading.PostImage
import com.artvenn.reading.PostStage
import com.artvenn.reading.PostTrailing
import com.artvenn.reading.PublicationDate
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.launch

// The 书法模式 post (M12, N01, N08): apps/web/features/authors/feed-post.tsx, feed-post-author.tsx,
// feed-post-stage.tsx, feed-post-dots.tsx and feed-post-body.tsx with the styles of
// apps/web/features/home/home-screen.module.css (1 px = 1 dp). A work post has the author header
// and its title and body open the work's Detail; the body shows the work's full text once read.
// The action row has 喜欢, 评论, 分享 and 收藏 before the trailing action. 评论 advances the image
// stage to the 题跋 region, or opens Detail at its discussion for a post without a gallery.

// .actions min 44 x 44 px buttons (48 dp touch targets here), glyph 24 px, stroke 1.75.
private val ActionTarget = 48.dp
private val GlyphSize = 24.dp

// feed-post-actions.tsx: EXPAND_PATH (rotated 180° when expanded) and DETAIL_PATH, 24 px box,
// generated into ArtVennIcons.PostExpand and ArtVennIcons.PostDetail.

/**
 * One post. [onOpenContent] opens the post's Detail (a Catalog record's, or a work's) from the
 * title, a work's body and 查看详情; [onOpenProfile] opens the author's profile from a work's
 * header. [onOpenViewer] opens the feed Viewer on the tapped image (its index and media id), 300 ms
 * after a single tap; a double tap likes (B23). [viewerMediaId] is the image of the feed Viewer
 * open on this post, which the stage follows (M26: Back returns to the same image).
 */
@Composable
internal fun DiscoverPost(
    card: ContentCard,
    onOpenContent: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenViewer: (index: Int, mediaId: String) -> Unit,
    modifier: Modifier = Modifier,
    viewerMediaId: String? = null,
    active: Boolean = true,
    onOpenComments: () -> Unit = {},
    onSignInForColophon: () -> Unit = {},
    onReportColophon: ((String) -> Unit)? = null,
    onReportLiveWork: ((String) -> Unit)? = null,
) {
    val label = CardText.label(card) ?: stringResource(R.string.card_untitled_work)
    var expanded by rememberSaveable { mutableStateOf(false) }
    var overflow by remember { mutableStateOf(false) }
    val heading = remember(card) { FeedPostParts.heading(card) }
    val work = card.target.type == ContentTargetType.WORK
    val catalog = card.target.type == ContentTargetType.CATALOG
    val discussion = if (LocalDiscussionSources.current == null) null else remember(card.target) {
        when (card.target.type) {
            ContentTargetType.CATALOG -> if (isPublicUserId(card.target.id)) DiscussionTarget(DiscussionTargetType.CATALOG, card.target.id) else null
            ContentTargetType.WORK -> if (CommunityIdentifiers.isWorkId(card.target.id)) DiscussionTarget(DiscussionTargetType.WORK, card.target.id) else null
            ContentTargetType.UNKNOWN -> null
        }
    }
    val images = remember(card) { FeedPostMedia.images(card) }
    val hasColophon = discussion != null && images.isNotEmpty()
    val strip = if (images.size > 1 || hasColophon) {
        remember(card.target, images.size) { PostStripState(images.size) }
    } else null
    val scope = rememberCoroutineScope()
    val reducedMotion = ArtVennDesign.reducedMotion
    val commentAction: (() -> Unit)? = when {
        hasColophon && strip != null -> ({
            scope.launch { strip.moveTo(images.size, reducedMotion) }
        })
        discussion != null -> onOpenComments
        else -> null
    }
    val colophon = if (hasColophon && strip != null) {
        val approached by remember(strip) { derivedStateOf { strip.approachesColophons() } }
        val reading by remember(strip) { derivedStateOf { strip.inColophons() } }
        rememberFeedColophonPresentation(
            target = discussion,
            approached = active && approached,
            active = active && reading,
            onSignIn = onSignInForColophon,
            onReport = onReportColophon,
            onOpenProfile = onOpenProfile,
        )
    } else null
    ArtVennPostFrame(modifier) {
        val authorId = card.authorId
        if (work && authorId != null) PostAuthorHeader(authorId, onOpenProfile = { onOpenProfile(authorId) })
        when (FeedPostParts.stage(card)) {
            PostStage.IMAGES -> PostImages(
                card, label, images, strip, viewerMediaId, onOpenViewer,
                colophon = colophon,
            )
            PostStage.MISSING -> Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                MediaFallback(ImageSlotState.MISSING, label, Modifier.fillMaxSize())
                if (FeedPostParts.showsProvince(card)) ArtVennProvinceBadge(card.province)
            }
            PostStage.NONE -> Unit
        }
        when (heading) {
            // A work's title opens its Detail too (A2a, N08), as on the Web.
            is PostHeading.Title -> PostTitle(
                heading.text, label, expanded,
                minimumHeight = if (work) ActionTarget else 0.dp,
                onOpen = onOpenContent,
            )
            is PostHeading.Summary -> PostLine(heading.text, postTextStyle(), maxLines = 2)
            PostHeading.None -> Unit
        }
        if (catalog) CatalogPostMetadata(card)
        if (FeedPostParts.hasBody(card)) {
            val excerpt = CardText.excerpt(card)
            if (work) {
                WorkPostBody(card.target.id, excerpt, expanded, onOverflow = { overflow = it }, onOpen = onOpenContent)
            } else {
                Box(Modifier.fillMaxWidth()) {
                    PostBodyText(
                        excerpt, expanded, onOverflow = { overflow = it }, catalog = true,
                        isTranscription = card.excerptSource == CatalogExcerptSource.TRANSCRIPTION,
                    )
                    val openLabel = stringResource(R.string.catalog_post_excerpt_open, label)
                    Box(
                        Modifier.matchParentSize().clickable(role = Role.Button, onClick = onOpenContent)
                            .semantics { contentDescription = openLabel },
                    )
                }
            }
        }
        // The action row (N09, N10, B21): 喜欢, 分享 and 收藏, then the trailing action; a work without body
        // text ends in 查看详情, which opens its Detail (N08).
        val trailing: (@Composable () -> Unit)? = when (FeedPostParts.trailing(card, overflow)) {
            PostTrailing.EXPAND -> {
                {
                    val rotation by animateFloatAsState(
                        targetValue = if (expanded) 180f else 0f,
                        animationSpec = ArtVennMotion.spec(MotionDuration.FAST, MotionEasing.STANDARD, ArtVennDesign.reducedMotion),
                        label = "expand",
                    )
                    TrailingButton(
                        glyph = ArtVennIcons.PostExpand,
                        label = stringResource(if (expanded) R.string.post_collapse else R.string.post_expand),
                        rotation = rotation,
                        onClick = { expanded = !expanded },
                    )
                }
            }
            PostTrailing.DETAIL -> {
                { TrailingButton(ArtVennIcons.PostDetail, stringResource(R.string.post_detail), 0f, onOpenContent) }
            }
            PostTrailing.NONE -> null
        }
        val report = if (active && work && card.live == true && CommunityIdentifiers.isWorkId(card.target.id)) {
            onReportLiveWork?.let { open -> { open(card.target.id) } }
        } else null
        PostActionRow(
            card.target, label, trailing, onComment = commentAction,
            onReport = report, onSignIn = onSignInForColophon,
        )
        PostDay(card.firstPublishedAt)
    }
}

@Composable
private fun postTextStyle(): TextStyle = ArtVennDesign.type("body").copy(lineHeight = 1.5.em)

/** A full-width title button with its own touch area, like the Web post title. */
@Composable
private fun PostTitle(text: String, label: String, expanded: Boolean, minimumHeight: Dp, onOpen: () -> Unit) {
    val openLabel = stringResource(R.string.card_open, label)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minimumHeight)
            .clickable(role = Role.Button, onClick = onOpen)
            .semantics { contentDescription = openLabel },
        contentAlignment = Alignment.CenterStart,
    ) {
        PostLine(
            text = text,
            style = postTextStyle().copy(fontWeight = FontWeight.SemiBold),
            maxLines = if (expanded) Int.MAX_VALUE else 2,
        )
    }
}

@Composable
private fun PostLine(text: String, style: TextStyle, maxLines: Int) {
    Text(
        text = text,
        color = ArtVennDesign.colors.getValue("text-primary"),
        style = style,
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = ArtVennDesign.spacing.getValue(4), top = ArtVennDesign.spacing.getValue(2), end = ArtVennDesign.spacing.getValue(4)),
    )
}

/** Single-line Catalog metadata sits between the title and its excerpt. */
@Composable
private fun CatalogPostMetadata(card: ContentCard) {
    val spacing = ArtVennDesign.spacing
    val contributors = card.contributors.orEmpty()
    val credited = contributors.filter { it.role == ContributorRole.CALLIGRAPHER }
        .ifEmpty { contributors.filter { it.role == ContributorRole.TEXT_AUTHOR } }
    val names = credited.take(2).map { contributor ->
        if (contributor.attribution == ContributorAttribution.TRADITIONAL)
            stringResource(R.string.detail_traditional, contributor.name)
        else contributor.name
    }.joinToString("、")
    val credit = if (credited.size > 2) "${names}等" else names
    val lines = listOf(card.periodLabel.orEmpty().trim(), credit, card.scriptStyle.orEmpty().trim())
        .filter { it.isNotEmpty() }
    val fallback = if (card.kind == ContentKind.CALLIGRAPHY) R.string.catalog_kind_calligraphy else R.string.catalog_kind_inscription
    Text(
        lines.joinToString(" · ").ifEmpty { stringResource(fallback) },
        color = ArtVennDesign.colors.getValue("text-secondary"),
        style = ArtVennDesign.type("label").copy(fontWeight = FontWeight.Medium, lineHeight = 20.sp),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth().padding(start = spacing.getValue(4), top = spacing.getValue(2), end = spacing.getValue(4)),
    )
}

/**
 * A work's body (`FeedPostBody`, N08): the card's excerpt at once, then the work's full text,
 * read through `readExistingWork` once when the body first becomes visible (or is expanded), one
 * read per work for every post. While expanded and reading it shows 正文加载中…; a failed read
 * keeps the excerpt and shows 正文暂时无法加载 with 重试. The displayed text is covered by the
 * transparent 查看详情 opener ([onOpen]); only the trailing action expands it.
 */
@Composable
private fun WorkPostBody(workId: String, excerpt: String, expanded: Boolean, onOverflow: (Boolean) -> Unit, onOpen: () -> Unit) {
    val reads = LocalPostReads.current?.value
    val read = if (reads == null) {
        null
    } else {
        val flow = remember(reads, workId) { reads.body(workId) }
        flow.collectAsStateWithLifecycle(reads.bodyNow(workId)).value
    }
    // A text once shown stays while the post is composed, even when the bounded store drops it.
    var held by remember(workId) { mutableStateOf<String?>(null) }
    val loaded = (read as? PostBodyRead.Loaded)?.text
    LaunchedEffect(loaded) { if (loaded != null) held = loaded }
    val text = loaded ?: held
    var visible by remember(workId) { mutableStateOf(false) }
    val shouldRead = expanded || visible
    LaunchedEffect(reads, workId, shouldRead) {
        if (shouldRead && held == null) reads?.readBody(workId)
    }
    val displayed = text ?: excerpt
    Column(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coordinates ->
                // Visible once any of it lies within the window and its clipping parents (the
                // list's viewport, the Home pager's page): composing ahead does not count.
                if (!visible) {
                    val bounds = coordinates.boundsInWindow()
                    if (bounds.width > 0f && bounds.height > 0f) visible = true
                }
            },
    ) {
        Box(Modifier.fillMaxWidth()) {
            PostBodyText(displayed, expanded, onOverflow)
            if (displayed.isNotBlank()) {
                val openLabel = stringResource(R.string.post_detail)
                Box(
                    Modifier
                        .matchParentSize()
                        .clickable(role = Role.Button, onClick = onOpen)
                        .semantics { contentDescription = openLabel },
                )
            }
        }
        when {
            text != null -> Unit
            read == PostBodyRead.Failed -> PostBodyStatus(failed = true, onRetry = { reads?.retryBody(workId) })
            expanded -> PostBodyStatus(failed = false, onRetry = {})
        }
    }
}

/**
 * .postBodyStatus: min-height 44, gap --yoyi-space-2, body-small in text-secondary, padded as
 * .postBody; 正文加载中… (a polite status) or 正文暂时无法加载 (an assertive alert) with the
 * underlined 重试 (.postBodyRetry, text-primary, 48 dp target).
 */
@Composable
private fun PostBodyStatus(failed: Boolean, onRetry: () -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val style = ArtVennDesign.type("body-small")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = StatusMinHeight)
            .padding(horizontal = spacing.getValue(4)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
    ) {
        Text(
            text = stringResource(if (failed) R.string.post_body_failed else R.string.post_body_loading),
            color = colors.getValue("text-secondary"),
            style = style,
            modifier = Modifier.semantics { liveRegion = if (failed) LiveRegionMode.Assertive else LiveRegionMode.Polite },
        )
        if (failed) {
            Box(
                modifier = Modifier
                    .heightIn(min = ActionTarget)
                    .clickable(role = Role.Button, onClick = onRetry)
                    .padding(horizontal = spacing.getValue(2)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.retry),
                    color = colors.getValue("text-primary"),
                    style = style.copy(textDecoration = TextDecoration.Underline),
                )
            }
        }
    }
}

// .postBodyStatus min-height 44 px.
private val StatusMinHeight = 44.dp

/** A Catalog excerpt shows two lines; work text shows three. Only the rendered opening is read when clipped. */
@Composable
private fun PostBodyText(
    text: String,
    expanded: Boolean,
    onOverflow: (Boolean) -> Unit,
    catalog: Boolean = false,
    isTranscription: Boolean = false,
) {
    val colors = ArtVennDesign.colors
    val content = if (catalog) remember(text) { text.replace(CatalogExcerptWhitespace, " ") } else text
    val prefix = if (isTranscription) stringResource(R.string.detail_section_transcription) + "：" else ""
    val editorial = ArtVennDesign.type("body-small", editorial = true)
    val displayed = remember(content, prefix, editorial.fontFamily, colors) {
        AnnotatedString.Builder().apply {
            if (prefix.isNotEmpty()) {
                pushStyle(SpanStyle(color = colors.getValue("seal-red"), fontFamily = editorial.fontFamily, fontWeight = FontWeight.SemiBold))
                append(prefix)
                pop()
            }
            append(content)
        }.toAnnotatedString()
    }
    val lines = if (catalog) 2 else PostBody.COLLAPSED_LINES
    var fitting by remember(displayed) { mutableStateOf<Int?>(null) }
    var overflows by remember(displayed) { mutableStateOf<Boolean?>(null) }
    val opening = if (!expanded && overflows == true) {
        prefix + PostBody.collapsedOpening(content, fitting?.let { (it - prefix.length).coerceAtLeast(0) })
    } else null
    Text(
        text = displayed,
        color = colors.getValue(if (catalog) "text-secondary" else "text-primary"),
        style = if (catalog) ArtVennDesign.type("body-small").copy(lineHeight = 24.sp)
            else ArtVennDesign.type("body").copy(lineHeight = 1.8.em),
        maxLines = if (expanded) Int.MAX_VALUE else lines,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { layout ->
            if (!expanded) {
                val clipped = layout.hasVisualOverflow
                fitting = if (layout.lineCount > 0) layout.getLineEnd(minOf(lines, layout.lineCount) - 1, visibleEnd = catalog) else 0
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

private val CatalogExcerptWhitespace = Regex("[ \t\r\n\u000C]+")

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
 * The image stage (the shared right-to-left stage): a work's image is cropped at its framing when
 * taller than the stage (centred otherwise), else whole on the page color. Not saveable: a post
 * that leaves the list returns on its first image (the Web's reset on exit). The province badge
 * sits on the stage of a Catalog item, the LIVE badge on the first image of a live item. While the
 * feed Viewer is open on this post, the stage follows its image ([viewerMediaId]).
 */
@Composable
private fun PostImages(
    card: ContentCard,
    label: String,
    images: List<PostImage>,
    strip: PostStripState?,
    viewerMediaId: String?,
    onOpenViewer: (Int, String) -> Unit,
    colophon: CalligraphyColophonPresentation?,
) {
    val tap = rememberPostDoubleTap(card.target)
    if (strip != null) {
        LaunchedEffect(viewerMediaId, images, strip) {
            val index = images.indexOfFirst { it.id == viewerMediaId }
            if (index >= 0 && strip.progress() != index.toDouble()) strip.moveTo(index, instant = true)
        }
        ContinuousPostImageStage(
            images = images,
            strip = strip,
            framingOf = ::postFraming,
            labelOf = { label },
            onOpenViewer = onOpenViewer,
            live = card.live == true,
            doubleTap = tap,
            viewerOpen = viewerMediaId != null,
            colophon = colophon,
            overlay = { if (FeedPostParts.showsProvince(card)) ArtVennProvinceBadge(card.province) },
        )
    } else {
        PostImageStage(
            images = images,
            pager = null,
            framingOf = ::postFraming,
            labelOf = { label },
            onOpenViewer = onOpenViewer,
            live = card.live == true,
            doubleTap = tap,
            viewerOpen = viewerMediaId != null,
            overlay = { if (FeedPostParts.showsProvince(card)) ArtVennProvinceBadge(card.province) },
        )
    }
}

internal fun postFraming(image: PostImage, stageRatio: Double): ImageFraming {
    val width = image.responsive.width.toDouble()
    val height = image.responsive.height.toDouble()
    return if (FeedSlides.fit(width, height, stageRatio, image.feed) == CoverFit.COVER) {
        ImageFraming.Cover((FeedSlides.positionY(width, height, stageRatio, image.feed) ?: FeedSlides.CENTRE_Y).toFloat())
    } else {
        ImageFraming.Contain
    }
}
