package com.artvenn.app.editorial

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.artvenn.app.R
import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.model.TimelineEntry
import com.artvenn.model.UserWork
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.ResponsiveMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val TimelinePostsPageSize = 12
private const val DeckWindow = 2

private data class TimelineDeckPosts(val items: List<UserWork>, val page: Long, val total: Int) {
    val more: Boolean get() = page * TimelinePostsPageSize < total
}

private enum class DeckSheet { UPLOAD, ATTACH }

internal fun knownTimelineDeck(entry: TimelineEntry, count: Long?): Boolean? =
    if (entry.catalogId != null) true else count?.let { it > 0 }

/** The one-item read is a count probe only. More pages always use the deck's normal page size. */
internal suspend fun timelineDeckOpens(entry: TimelineEntry, count: Long?, probe: suspend (Int) -> Int): Boolean {
    knownTimelineDeck(entry, count)?.let { return it }
    return try {
        probe(1) > 0
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}

@Composable
internal fun TimelineEntryExperience(
    entry: TimelineEntry,
    sources: EditorialSources,
    reader: DiscussionReader,
    active: Boolean,
    onBack: () -> Unit,
    onCatalog: (String) -> Unit,
    onWork: (String) -> Unit,
    onPublish: () -> Unit,
    revision: Long,
    selectedDeck: Boolean?,
) {
    // List taps have already resolved their destination. Other entry points and new revisions
    // may still need a probe. The deck is visible as soon as that probe resolves.
    val known = remember(sources, reader, entry.id, revision, selectedDeck) {
        selectedDeck ?: knownTimelineDeck(entry, sources.knownPostCount(reader, revision, entry.id))
    }
    val probe = rememberEditorialRequest(sources, reader, entry.id to revision, active && known == null) {
        timelineDeckOpens(entry, null) { size ->
            sources.read(reader) { api, credential ->
                api.readTimelineEntryPosts(entry.id, pageSize = size, credential = credential).total
            }
        }
    }
    val deck = known ?: (probe.state as? EditorialRead.Ready)?.value
    val first = rememberEditorialRequest(sources, reader, entry.id to revision, active && deck == true) {
        sources.read(reader) { api, credential ->
            api.readTimelineEntryPosts(entry.id, pageSize = TimelinePostsPageSize, credential = credential)
        }
    }
    val loaded = (first.state as? EditorialRead.Ready)?.value
    var continuation by remember(entry.id, reader, loaded) { mutableStateOf<TimelineDeckPosts?>(null) }
    val posts = continuation ?: loaded?.let { TimelineDeckPosts(it.items, it.page, it.total) }
    var requested by remember(entry.id, reader, loaded) { mutableStateOf<Long?>(null) }
    var failed by remember(entry.id, reader, loaded) { mutableStateOf(false) }
    var sheet by rememberSaveable(entry.id, reader.revision) { mutableStateOf<DeckSheet?>(null) }
    LaunchedEffect(active, entry.id, reader, revision, requested) {
        val page = requested ?: return@LaunchedEffect
        if (!active) return@LaunchedEffect
        try {
            val response = sources.read(reader) { api, credential ->
                api.readTimelineEntryPosts(entry.id, page, TimelinePostsPageSize, credential)
            }
            check(response.page == page)
            continuation = TimelineDeckPosts((posts?.items.orEmpty() + response.items).distinctBy(UserWork::id), page, response.total)
            failed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            requested = null
        }
    }
    val cards = remember(entry, posts?.items) {
        val catalog = if (entry.catalogId == null) emptyList() else listOf(DeckCard.Catalog(entry))
        catalog + posts?.items.orEmpty().filter(UserWork::available).map(DeckCard::Work)
    }
    val isTerm = entry.catalogId == null && (deck == false || loaded?.total == 0)
    val openUpload: () -> Unit = {
        if (reader.confirmedAccountId == null) onPublish() else sheet = DeckSheet.UPLOAD
    }
    if (isTerm) {
        if (active && sheet == null) TimelineTermSheet(entry, onBack, openUpload)
    } else if (deck == null) {
        ReadingNotice(R.string.web_timeline_loading_posts)
    } else {
        TimelineMountedDeck(
            entry, cards, posts?.total?.plus(if (entry.catalogId == null) 0 else 1) ?: cards.size,
            loading = first.state == EditorialRead.Loading,
            failed = failed || first.state is EditorialRead.Failed,
            active = active && sheet == null,
            retry = {
                if (first.state is EditorialRead.Failed) first.retry()
                else posts?.let { requested = it.page + 1 }
            },
            onNearEnd = {
                if (posts?.more == true && requested == null && !failed) requested = posts.page + 1
            },
            onClose = onBack,
            onCard = { card ->
                when (card) {
                    is DeckCard.Catalog -> card.entry.catalogId?.let(onCatalog)
                    is DeckCard.Work -> onWork(card.work.id)
                }
            },
            onUpload = openUpload,
        )
    }
    if (!active) return
    when (sheet) {
        DeckSheet.UPLOAD -> TimelinePaperSheet({ sheet = null }) {
            TimelineUploadChoices(
                onNew = { sheet = null; onPublish() },
                onAttach = { sheet = DeckSheet.ATTACH },
            )
        }
        DeckSheet.ATTACH -> TimelinePaperSheet({ sheet = DeckSheet.UPLOAD }) {
            TimelineWorkAttachment(entry, sources, reader) { sheet = null }
        }
        null -> Unit
    }
}

internal sealed interface DeckCard {
    val key: String
    data class Catalog(val entry: TimelineEntry) : DeckCard {
        override val key get() = "catalog:${entry.id}"
    }
    data class Work(val work: UserWork) : DeckCard {
        override val key get() = "work:${work.id}"
    }
}

@Composable
internal fun TimelineMountedDeck(
    entry: TimelineEntry,
    cards: List<DeckCard>,
    total: Int,
    loading: Boolean,
    failed: Boolean,
    active: Boolean,
    retry: () -> Unit,
    onNearEnd: () -> Unit,
    onClose: () -> Unit,
    onCard: (DeckCard) -> Unit,
    onUpload: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val reduced = ArtVennDesign.reducedMotion
    // Pager may keep its key and content providers across the asynchronous posts update.
    // All three providers read the same snapshot so a new page count never indexes an old list.
    val mountedCards = rememberUpdatedState(cards)
    val pager = rememberPagerState { mountedCards.value.size }
    val scope = rememberCoroutineScope()
    val selectedPage = remember(pager, mountedCards) {
        derivedStateOf(structuralEqualityPolicy()) {
            pager.currentPage.coerceAtMost(mountedCards.value.lastIndex.coerceAtLeast(0))
        }
    }
    val loadNearEnd by rememberUpdatedState(onNearEnd)
    fun move(index: Int) {
        if (index !in mountedCards.value.indices) {
            if (index > selectedPage.value) loadNearEnd()
            return
        }
        scope.launch {
            if (reduced) pager.scrollToPage(index) else pager.animateScrollToPage(index)
        }
    }
    LaunchedEffect(pager, active, cards.size, total, failed) {
        if (!active) return@LaunchedEffect
        snapshotFlow { pager.settledPage }.collect { page ->
            if (page >= cards.lastIndex - DeckWindow) loadNearEnd()
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("timeline-entry")) {
        val short = maxHeight < 640.dp
        val veryShort = maxHeight < 448.dp
        val inset = space.getValue(5)
        val top = space.getValue(if (veryShort) 3 else 4) + space.getValue(if (short) 2 else 4)
        val bottom = space.getValue(if (veryShort) 3 else 5)
        val gap = space.getValue(if (veryShort) 3 else if (short) 4 else 6)
        val caption = if (veryShort) 0.dp else 70.dp
        val mat = if (veryShort) space.getValue(3) else space.getValue(5)
        val cue = if (veryShort) 48.dp else 56.dp
        val titleLine = 28.dp
        val metaLine = 18.dp
        val headerReserve = if (veryShort) 0.dp else titleLine + metaLine
        val room = maxHeight - top - bottom - titleLine - metaLine - space.getValue(2) - headerReserve - gap * 2 - cue
        val cardWidth = minOf(maxWidth * .76f, 340.dp, (room - mat - caption) * .75f + mat * 2)
            .coerceAtLeast(if (veryShort) 80.dp else 160.dp)
        val cardHeight = mat + (cardWidth - mat * 2) * (4f / 3) + caption
        val spare = (room + headerReserve - cardHeight).coerceAtLeast(0.dp)
        val lead = (spare * .25f).coerceAtMost((spare - headerReserve).coerceAtLeast(0.dp))
        val edge = ((maxWidth - cardWidth) / 2).coerceAtLeast(0.dp)
        if (active) Box(
            Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose)
                .clearAndSetSemantics {},
        )
        Column(
            Modifier.fillMaxSize().padding(top = top + lead, bottom = bottom),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = inset),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 44.dp + inset),
                    verticalArrangement = Arrangement.spacedBy(space.getValue(2)),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(entry.fullTitle, style = ArtVennDesign.type("section-title", editorial = true)
                        .copy(fontWeight = FontWeight.Medium, letterSpacing = .06.em, lineHeight = 28.sp),
                        color = colors.getValue("text-primary"), maxLines = if (veryShort) 1 else 2, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center, modifier = Modifier.timelineInkHalo().semantics { heading() })
                    val detail = listOfNotNull(timelineEntryDate(entry), entry.province, entry.holder).joinToString(" · ")
                    if (detail.isNotEmpty()) Text(detail, style = ArtVennDesign.type("metadata").copy(letterSpacing = .04.em, lineHeight = 18.sp),
                        color = colors.getValue("text-secondary"), maxLines = if (veryShort) 1 else 2, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center, modifier = Modifier.timelineInkHalo())
                }
                Box(Modifier.align(Alignment.TopEnd)) {
                    DeckIcon(ArtVennIcons.Close, stringResource(R.string.web_timeline_close), active, onClose)
                }
            }
            Spacer(Modifier.height(gap))
            if (cards.isEmpty()) {
                DeckBlank(entry, cardWidth, cardHeight, loading)
            } else {
                // Use a viewport-wide stride so one finger drag cannot skip a card.
                // Only the visual pose overlaps. Pager still handles flings and accessibility.
                val stride = with(LocalDensity.current) { (cardWidth.roundToPx() + (edge * 2).roundToPx()).toFloat() }
                val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f
                HorizontalPager(
                    state = pager,
                    flingBehavior = PagerDefaults.flingBehavior(state = pager, snapPositionalThreshold = .2f),
                    modifier = Modifier.fillMaxWidth().height(cardHeight).testTag("timeline-deck"),
                    pageSize = PageSize.Fixed(cardWidth),
                    contentPadding = PaddingValues(horizontal = edge),
                    pageSpacing = edge * 2,
                    beyondViewportPageCount = DeckWindow,
                    key = { index -> mountedCards.value.getOrNull(index)?.key ?: "transition:$index" },
                    userScrollEnabled = active,
                ) { index ->
                    val card = mountedCards.value.getOrNull(index) ?: return@HorizontalPager
                    val front = remember(index, selectedPage) {
                        derivedStateOf(structuralEqualityPolicy()) { index == selectedPage.value }
                    }.value
                    // Stacking can change in placement. Only the two cards whose foreground
                    // status changes need to recompose at the midpoint of a swipe.
                    val focusOrder = Modifier.layout { measurable, constraints ->
                        val cardPlaceable = measurable.measure(constraints)
                        layout(cardPlaceable.width, cardPlaceable.height) {
                            cardPlaceable.place(0, 0, zIndex = -abs(index - selectedPage.value).toFloat())
                        }
                    }
                    val pose = focusOrder.graphicsLayer {
                        // MountedTimelineCard already clips all content to its bounds. Rasterize
                        // the moving card there so each pose can reuse the same texture size.
                        compositingStrategy = if (reduced) CompositingStrategy.Auto else CompositingStrategy.Offscreen
                        val pageOffset = index - pager.currentPage - pager.currentPageOffsetFraction
                        val offset = pageOffset.coerceIn(-2f, 2f)
                        translationX = if (reduced) 0f else direction * (offset * size.width * .32f - pageOffset * stride)
                        val distance = abs(offset)
                        transformOrigin = TransformOrigin(.5f, 1.12f)
                        rotationZ = if (reduced) 0f else offset * 9f
                        scaleX = if (reduced) 1f else 1 - .07f * distance
                        scaleY = scaleX
                        translationY = if (reduced) 0f else -size.height * .027f * distance
                        alpha = if (!reduced || distance < .5f) 1f else 0f
                    }
                    MountedTimelineCard(
                        card = card, mat = mat, caption = caption, modifier = pose,
                        foreground = front, onClick = {
                            if (active) {
                                if (front) onCard(card) else move(index)
                            }
                        },
                    )
                }
            }
            Spacer(Modifier.height(gap))
            Box(Modifier.fillMaxWidth().height(cue).padding(horizontal = space.getValue(5))) {
                if (total > 1) {
                    DeckNavigation(selectedPage, total, active, ::move, Modifier.align(Alignment.Center))
                }
                Box(Modifier.align(Alignment.CenterEnd)) { DeckUpload(onUpload, active, cue) }
            }
            if (failed) Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.a5_entries_posts_failed), style = ArtVennDesign.type("metadata"),
                    color = colors.getValue("text-secondary"))
                SheetAction(stringResource(R.string.retry), retry, enabled = active)
            }
        }
    }
}

@Composable
private fun DeckNavigation(
    selectedPage: State<Int>,
    total: Int,
    active: Boolean,
    move: (Int) -> Unit,
    modifier: Modifier,
) {
    val selected = selectedPage.value
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DeckIcon(
            ArtVennSettingsIcons.ChevronRight, stringResource(R.string.web_timeline_previous_card),
            active && selected > 0, { move(selected - 1) }, rotate = 180f,
        )
        Text(
            "${selected + 1} / $total", style = ArtVennDesign.type("label"), color = ArtVennDesign.colors.getValue("text-secondary"),
            textAlign = TextAlign.Center, modifier = Modifier.width(58.dp).timelineInkHalo().semantics { liveRegion = LiveRegionMode.Polite },
        )
        DeckIcon(
            ArtVennSettingsIcons.ChevronRight, stringResource(R.string.web_timeline_next_card),
            active && total > selected + 1, { move(selected + 1) },
        )
    }
}

@Composable
private fun DeckIcon(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit, rotate: Float = 0f) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        Modifier.size(44.dp).clip(shape).background(colors.getValue("background-elevated").copy(alpha = .9f))
            .border(1.dp, colors.getValue("border-subtle"), shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(22.dp).rotate(rotate), tint = colors.getValue(if (enabled) "text-primary" else "text-disabled"))
    }
}

@Composable
private fun DeckUpload(onClick: () -> Unit, enabled: Boolean, diameter: Dp) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    val label = stringResource(R.string.web_timeline_upload)
    Box(
        Modifier.size(diameter).clip(shape).background(colors.getValue("seal-red"))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(27.dp)) {
            val arm = 8.dp.toPx()
            val width = 1.8.dp.toPx()
            val ink = colors.getValue("text-inverse")
            val across = Offset(arm, 0f)
            val down = Offset(0f, arm)
            drawLine(ink, center - across, center + across, width, StrokeCap.Round)
            drawLine(ink, center - down, center + down, width, StrokeCap.Round)
        }
    }
}

@Composable
private fun TimelineTermUpload(onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        Modifier.height(44.dp).clip(shape).background(colors.getValue("seal-red"))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = ArtVennDesign.spacing.getValue(4)), contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.web_timeline_upload), style = ArtVennDesign.type("label"), color = colors.getValue("paper-light"))
    }
}

@Composable
private fun DeckBlank(entry: TimelineEntry, width: Dp, height: Dp, loading: Boolean) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    Box(
        Modifier.size(width, height).background(colors.getValue("background-elevated"), shape)
            .border(1.dp, colors.getValue("border-subtle"), shape).padding(ArtVennDesign.spacing.getValue(5)),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (loading) stringResource(R.string.web_timeline_loading_posts) else entry.title,
            style = ArtVennDesign.type(if (loading) "body-small" else "section-title", editorial = !loading),
            color = colors.getValue(if (loading) "text-tertiary" else "text-primary"), textAlign = TextAlign.Center)
    }
}

@Composable
private fun MountedTimelineCard(
    card: DeckCard,
    mat: Dp,
    caption: Dp,
    modifier: Modifier,
    foreground: Boolean,
    onClick: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    val work = (card as? DeckCard.Work)?.work
    val entry = (card as? DeckCard.Catalog)?.entry
    val title = entry?.title ?: work?.title?.takeIf(String::isNotBlank) ?: stringResource(R.string.a5_untitled_work)
    val cover = entry?.media?.let(ImageMedia::of) ?: work?.timelineWorkCover()
    val detail = if (entry != null) stringResource(R.string.web_timeline_caption_catalog)
        else listOfNotNull(stringResource(R.string.web_timeline_caption_post), work?.authorStudioName ?: work?.authorName).joinToString(" · ")
    Column(
        modifier.fillMaxWidth().clip(shape).background(colors.getValue("background-elevated"))
            .border(1.dp, colors.getValue("border-subtle"), shape)
            .then(if (foreground) Modifier else Modifier.clearAndSetSemantics {})
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = mat, end = mat, top = mat),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val frame = RoundedCornerShape(ArtVennDesign.radii.getValue("xs"))
        val framePaper = if (entry == null) Modifier.background(colors.getValue("background-muted"))
            .border(1.dp, colors.getValue("border-subtle"), frame) else Modifier
        BoxWithConstraints(
            Modifier.fillMaxWidth().weight(1f).aspectRatio(3f / 4).clip(frame).then(framePaper),
            contentAlignment = Alignment.Center,
        ) {
            if (cover != null) {
                val demand = with(LocalDensity.current) { maxWidth.toPx().toDouble() }
                ArtVennImage(cover, demand, ImageFraming.Contain, title, Modifier.fillMaxSize())
            } else {
                Text(work?.text?.takeIf(String::isNotBlank) ?: title, style = ArtVennDesign.type("body", editorial = true),
                    color = colors.getValue("text-primary"), maxLines = 6, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(ArtVennDesign.spacing.getValue(3)))
            }
            if (!foreground) Box(Modifier.fillMaxSize().background(colors.getValue("background-page").copy(alpha = .22f)))
        }
        if (caption > 0.dp) Column(
            Modifier.fillMaxWidth().height(caption),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Text(title, style = ArtVennDesign.type("card-title", editorial = true).copy(fontWeight = FontWeight.Medium, letterSpacing = .04.em),
                color = colors.getValue("text-primary"),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(space.getValue(3)), verticalAlignment = Alignment.CenterVertically) {
                if (entry != null) Box(Modifier.size(space.getValue(3)).background(colors.getValue("seal-red"), frame))
                Text(detail, style = ArtVennDesign.type("caption").copy(letterSpacing = .04.em), color = colors.getValue("text-secondary"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

internal fun UserWork.timelineWorkCover(): ImageMedia? =
    (media.firstOrNull { it.id == coverMediaId } ?: media.firstOrNull())?.let { image ->
        ImageMedia(
            image.id, ResponsiveMedia(image.src, image.width.toLong(), image.height.toLong(),
                image.renditions?.map { RenditionCandidate(it.src, it.width, it.height) }), image.placeholderColor,
        )
    }

@Composable
private fun Modifier.timelineInkHalo(): Modifier {
    val paper = ArtVennDesign.colors.getValue("background-page").copy(alpha = .70f)
    val spacing = ArtVennDesign.spacing
    val radius = ArtVennDesign.radii.getValue("lg")
    return drawBehind {
        val horizontal = spacing.getValue(3).toPx()
        val vertical = spacing.getValue(2).toPx()
        drawRoundRect(paper, Offset(-horizontal, -vertical), Size(size.width + horizontal * 2, size.height + vertical * 2),
            CornerRadius(radius.toPx()))
    }
}

@Composable
private fun TimelineTermSheet(entry: TimelineEntry, onClose: () -> Unit, onUpload: () -> Unit) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    TimelinePaperSheet(onClose) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = space.getValue(6)).padding(bottom = space.getValue(7)),
            verticalArrangement = Arrangement.spacedBy(space.getValue(4)),
        ) {
            Text(entry.fullTitle, style = ArtVennDesign.type("section-title", editorial = true),
                color = colors.getValue("text-primary"), modifier = Modifier.semantics { heading() })
            for ((label, value) in listOf(
                R.string.web_timeline_fact_date to timelineEntryDate(entry),
                R.string.web_timeline_fact_place to entry.province,
                R.string.web_timeline_fact_holder to entry.holder,
                R.string.web_timeline_fact_period to entry.polity,
            )) if (!value.isNullOrBlank()) Row {
                Text(stringResource(label), Modifier.width(52.dp), style = ArtVennDesign.type("label"),
                    color = colors.getValue("text-tertiary"))
                Text(value, style = ArtVennDesign.type("body-small"), color = colors.getValue("text-primary"))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TimelineTermUpload(onUpload) }
        }
    }
}

@Composable
private fun TimelineUploadChoices(onNew: () -> Unit, onAttach: () -> Unit) {
    val space = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = space.getValue(6)).padding(bottom = space.getValue(6)),
        verticalArrangement = Arrangement.spacedBy(space.getValue(2)),
    ) {
        Text(stringResource(R.string.web_timeline_upload_options), style = ArtVennDesign.type("section-title", editorial = true),
            color = colors.getValue("text-primary"), modifier = Modifier.semantics { heading() })
        SheetAction(stringResource(R.string.web_timeline_new_work), onNew)
        SheetAction(stringResource(R.string.web_timeline_attach_existing), onAttach)
    }
}
