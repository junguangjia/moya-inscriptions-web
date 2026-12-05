package com.artvenn.app.editorial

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
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
) {
    val revision by sources.contentRevision.collectAsStateWithLifecycle()
    val first = rememberEditorialRequest(sources, reader, entry.id to revision, active) {
        sources.read(reader) { api, credential -> api.readTimelineEntryPosts(entry.id, pageSize = TimelinePostsPageSize, credential = credential) }
    }
    val loaded = (first.state as? EditorialRead.Ready)?.value
    var continuation by remember(entry.id, reader, loaded) { mutableStateOf<TimelineDeckPosts?>(null) }
    val posts = continuation ?: loaded?.let { TimelineDeckPosts(it.items, it.page, it.total) }
    var requested by remember(entry.id, reader, loaded) { mutableStateOf<Long?>(null) }
    var failed by remember(entry.id, reader, loaded) { mutableStateOf(false) }
    var sheet by rememberSaveable(entry.id, reader.revision) { mutableStateOf<DeckSheet?>(null) }
    LaunchedEffect(active, entry.id, reader, requested) {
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
    val isTerm = entry.catalogId == null && loaded != null && loaded.total == 0
    val openUpload: () -> Unit = {
        if (reader.confirmedAccountId == null) onPublish() else sheet = DeckSheet.UPLOAD
    }
    if (isTerm) {
        if (active && sheet == null) TimelineTermSheet(entry, onBack, openUpload)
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

private sealed interface DeckCard {
    val key: String
    data class Catalog(val entry: TimelineEntry) : DeckCard {
        override val key get() = "catalog:${entry.id}"
    }
    data class Work(val work: UserWork) : DeckCard {
        override val key get() = "work:${work.id}"
    }
}

@Composable
private fun TimelineMountedDeck(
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
    val pager = rememberPagerState { cards.size }
    val scope = rememberCoroutineScope()
    val selected = pager.currentPage.coerceAtMost((cards.size - 1).coerceAtLeast(0))
    val canAdvance = total > selected + 1
    fun move(index: Int) {
        if (index !in cards.indices) {
            if (index > selected) onNearEnd()
            return
        }
        scope.launch {
            if (reduced) pager.scrollToPage(index) else pager.animateScrollToPage(index)
        }
    }
    LaunchedEffect(active, pager.settledPage, cards.size, total, failed) {
        if (active && pager.settledPage >= cards.lastIndex - DeckWindow) onNearEnd()
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("timeline-entry")) {
        val short = maxHeight < 640.dp
        val veryShort = maxHeight < 448.dp
        val lead = if (short) space.getValue(3) else space.getValue(6)
        val caption = if (veryShort) 0.dp else 70.dp
        val mat = if (veryShort) space.getValue(3) else space.getValue(5)
        val cue = if (veryShort) 44.dp else 48.dp
        val feature = (maxHeight - lead - if (veryShort) 155.dp else 206.dp).coerceAtLeast(80.dp)
        val cardWidth = minOf(maxWidth * .76f, 340.dp, (feature - mat - caption) * .75f + mat * 2)
            .coerceAtLeast(if (veryShort) 80.dp else 140.dp)
        val cardHeight = mat + (cardWidth - mat * 2) * (4f / 3) + caption
        val edge = ((maxWidth - cardWidth) / 2).coerceAtLeast(0.dp)
        if (active) Box(
            Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClose)
                .clearAndSetSemantics {},
        )
        Column(
            Modifier.fillMaxSize().padding(top = lead, bottom = space.getValue(5)),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val inset = space.getValue(5)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = inset),
                horizontalArrangement = Arrangement.spacedBy(space.getValue(3)),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1f).timelineInkHalo(), verticalArrangement = Arrangement.spacedBy(space.getValue(2))) {
                    Text(entry.fullTitle, style = ArtVennDesign.type("section-title", editorial = true),
                        color = colors.getValue("text-primary"), maxLines = if (veryShort) 1 else 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() })
                    val detail = listOfNotNull(timelineEntryDate(entry), entry.province, entry.holder).joinToString(" · ")
                    if (detail.isNotEmpty()) Text(detail, style = ArtVennDesign.type("metadata"),
                        color = colors.getValue("text-secondary"), maxLines = if (veryShort) 1 else 2, overflow = TextOverflow.Ellipsis)
                }
                DeckIcon(ArtVennIcons.Close, stringResource(R.string.web_timeline_close), active, onClose)
            }
            Spacer(Modifier.height(space.getValue(if (short) 4 else 6)))
            if (cards.isEmpty()) {
                DeckBlank(entry, cardWidth, cardHeight, loading)
            } else {
                HorizontalPager(
                    state = pager,
                    modifier = Modifier.fillMaxWidth().height(cardHeight).testTag("timeline-deck"),
                    pageSize = PageSize.Fixed(cardWidth),
                    contentPadding = PaddingValues(horizontal = edge),
                    pageSpacing = if (reduced) 0.dp else -(cardWidth * .68f),
                    beyondViewportPageCount = DeckWindow,
                    key = { cards[it].key },
                    userScrollEnabled = active,
                ) { index ->
                    val front = index == selected
                    val focusOrder = Modifier.zIndex(-abs(index - selected).toFloat())
                    val pose = focusOrder.graphicsLayer {
                        val offset = (index - pager.currentPage - pager.currentPageOffsetFraction).coerceIn(-2f, 2f)
                        val distance = abs(offset)
                        transformOrigin = TransformOrigin(.5f, 1.12f)
                        rotationZ = if (reduced) 0f else offset * 9f
                        scaleX = if (reduced) 1f else 1 - .07f * distance
                        scaleY = scaleX
                        translationY = if (reduced) 0f else -size.height * .027f * distance
                        alpha = if (!reduced || distance < .5f) 1f else 0f
                    }
                    MountedTimelineCard(
                        card = cards[index], mat = mat, caption = caption, modifier = pose,
                        foreground = front, onClick = {
                            if (active) {
                                if (front) onCard(cards[index]) else move(index)
                            }
                        },
                    )
                }
            }
            Spacer(Modifier.height(space.getValue(if (short) 4 else 6)))
            Box(Modifier.fillMaxWidth().height(cue).padding(horizontal = space.getValue(5))) {
                if (total > 1) {
                    Row(
                        Modifier.align(Alignment.Center).timelineInkHalo(),
                        horizontalArrangement = Arrangement.spacedBy(space.getValue(2)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DeckIcon(
                            ArtVennSettingsIcons.ChevronRight, stringResource(R.string.web_timeline_previous_card),
                            active && selected > 0, { move(selected - 1) }, rotate = 180f,
                        )
                        Text(
                            "${selected + 1} / $total", style = ArtVennDesign.type("label"), color = colors.getValue("text-secondary"),
                            textAlign = TextAlign.Center, modifier = Modifier.width(58.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        DeckIcon(
                            ArtVennSettingsIcons.ChevronRight, stringResource(R.string.web_timeline_next_card),
                            active && canAdvance, { move(selected + 1) },
                        )
                    }
                }
                Box(Modifier.align(Alignment.CenterEnd)) { DeckUpload(onUpload, active) }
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
private fun DeckUpload(onClick: () -> Unit, enabled: Boolean) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        Modifier.height(44.dp).clip(shape).background(colors.getValue("seal-red"))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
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
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val work = (card as? DeckCard.Work)?.work
    val entry = (card as? DeckCard.Catalog)?.entry
    val title = entry?.title ?: work?.title?.takeIf(String::isNotBlank) ?: stringResource(R.string.a5_untitled_work)
    val cover = entry?.media?.let(ImageMedia::of) ?: work?.timelineWorkCover()
    val detail = if (entry != null) stringResource(R.string.web_timeline_caption_catalog)
        else listOfNotNull(stringResource(R.string.web_timeline_caption_post), work?.authorStudioName ?: work?.authorName).joinToString(" · ")
    Column(
        modifier.fillMaxWidth().clip(shape).background(colors.getValue("background-elevated"))
            .border(1.dp, colors.getValue("border-default"), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .then(if (foreground) Modifier else Modifier.clearAndSetSemantics {})
            .padding(start = mat, end = mat, top = mat),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val frame = RoundedCornerShape(ArtVennDesign.radii.getValue("sm"))
        BoxWithConstraints(
            Modifier.fillMaxWidth().weight(1f).aspectRatio(3f / 4).clip(frame).background(colors.getValue("background-muted"))
                .border(1.dp, colors.getValue("border-subtle"), frame),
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
            Text(title, style = ArtVennDesign.type("card-title", editorial = true), color = colors.getValue("text-primary"),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = ArtVennDesign.type("metadata"), color = colors.getValue("text-tertiary"),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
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
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { DeckUpload(onUpload, true) }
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
