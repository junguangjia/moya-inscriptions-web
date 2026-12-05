package com.artvenn.app.editorial

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.detail.DetailHeader
import com.artvenn.app.discussion.discussionReader
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.ContentTarget
import com.artvenn.model.TimelineEntry
import com.artvenn.model.UserWork
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.ResponsiveMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val TIMELINE_POSTS_PAGE_SIZE = 20

private data class TimelineFeed(val entries: List<TimelineEntry>, val counts: Map<String, Long>?)

internal fun timelineYearText(year: Int): String {
    val signed = if (year < 0) "前${-year.toLong()}" else year.toString()
    return if (year < -841) "约$signed" else signed
}

private fun timelineDate(entry: TimelineEntry): String = entry.dateLabel ?: when {
    entry.startYear == entry.endYear -> timelineYearText(entry.startYear)
    else -> "${timelineYearText(entry.startYear)}–${timelineYearText(entry.endYear).removePrefix("约")}"
}

internal fun timelineRequestedYear(value: String): Int? {
    val digits = value.trim().map { if (it in '０'..'９') '0' + (it - '０') else it }.joinToString("")
    val match = Regex("""^(前|[-−])?([0-9]{1,4})$""").matchEntire(digits) ?: return null
    val year = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..3000 } ?: return null
    return if (match.groupValues[1].isEmpty()) year else -year
}

/** Ties stay in published order. Undated entries never become a year anchor. */
internal fun timelineNearestIndex(entries: List<TimelineEntry>, year: Int): Int? =
    entries.indices.filter { entries[it].onAxis }.minByOrNull { index ->
        val entry = entries[index]
        when {
            year < entry.startYear -> entry.startYear - year
            year > entry.endYear -> year - entry.endYear
            else -> 0
        }
    }

internal sealed interface TimelineRow {
    val key: String
    val entry: TimelineEntry

    data class Record(override val entry: TimelineEntry) : TimelineRow {
        override val key: String get() = "entry:${entry.id}"
    }

    data class Group(override val entry: TimelineEntry, val groupKey: String, val title: String, val size: Int) : TimelineRow {
        override val key: String get() = "group:$groupKey"
    }
}

private fun TimelineEntry.timelineGroup(): String? = groupId?.let { "$chapter:$onAxis:$it" }

/** Only curated groups of three or more fold. Axis and undated members are kept separate. */
internal fun timelineRows(entries: List<TimelineEntry>, expanded: Set<String>): List<TimelineRow> {
    val groups = entries.mapNotNull { entry -> entry.timelineGroup()?.let { it to entry } }.groupBy({ it.first }, { it.second })
    val shown = HashSet<String>()
    return buildList {
        for (entry in entries) {
            val groupId = entry.timelineGroup()
            val members = groupId?.let(groups::get)
            if (groupId == null || members == null || members.size < 3) {
                add(TimelineRow.Record(entry))
            } else if (shown.add(groupId)) {
                add(TimelineRow.Group(entry, groupId, entry.groupTitle ?: entry.title, members.size))
                if (groupId in expanded) members.forEach { add(TimelineRow.Record(it)) }
            }
        }
    }
}

@Composable
internal fun TimelinePanel(active: Boolean, padding: PaddingValues, linkedYear: Int?, onOpen: (String) -> Unit) {
    val sources = LocalEditorialSources.current?.takeIf { active || it.isInitialized() }?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val revision by sources.contentRevision.collectAsStateWithLifecycle()
    val data = rememberEditorialRequest(sources, reader, revision, active) {
        val timeline = sources.timeline(reader)
        val counts = try {
            sources.read(reader) { api, credential -> api.readTimelinePostCounts(credential).counts }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: PublicApiFailure) {
            // The entry is still usable when counts are temporarily unavailable.
            if (failure.status == 401 || failure.status == 403) throw failure
            null
        } catch (_: Exception) {
            null
        }
        TimelineFeed(timeline.entries, counts)
    }
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val scroll = rememberLazyListState()
    var year by rememberSaveable(linkedYear) { mutableStateOf(linkedYear?.toString().orEmpty()) }
    var openedLinkedYear by rememberSaveable(linkedYear) { mutableStateOf(false) }
    var expandedGroups by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var pendingScroll by remember { mutableStateOf<String?>(null) }
    when (val state = data.state) {
        EditorialRead.Loading -> ReadingNotice(R.string.loading, padding)
        is EditorialRead.Failed -> ReadingNotice(R.string.a5_timeline_failed, padding, data::retry)
        is EditorialRead.Ready -> {
            val entries = state.value.entries
            if (entries.isEmpty()) {
                ReadingNotice(R.string.a5_timeline_empty, padding)
                return
            }
            val rows = remember(entries, expandedGroups) { timelineRows(entries, expandedGroups.toSet()) }
            fun jumpTo(yearValue: Int) {
                val target = timelineNearestIndex(entries, yearValue)?.let(entries::get) ?: return
                target.timelineGroup()?.let { group ->
                    if (group !in expandedGroups) expandedGroups = expandedGroups + group
                }
                pendingScroll = target.id
            }
            LaunchedEffect(entries, linkedYear, active) {
                if (active && linkedYear != null && !openedLinkedYear) {
                    jumpTo(linkedYear)
                    openedLinkedYear = true
                }
            }
            LaunchedEffect(rows, pendingScroll) {
                val id = pendingScroll ?: return@LaunchedEffect
                val index = rows.indexOfFirst { it is TimelineRow.Record && it.entry.id == id }
                if (index >= 0) {
                    scroll.scrollToItem(index + 1)
                    pendingScroll = null
                }
            }
            LazyColumn(
                state = scroll, modifier = Modifier.fillMaxSize().testTag("timeline-feed"),
                contentPadding = padding, verticalArrangement = Arrangement.spacedBy(space.getValue(3)),
            ) {
                item("year") {
                    Row(
                        Modifier.fillMaxWidth().padding(space.getValue(2)),
                        horizontalArrangement = Arrangement.spacedBy(space.getValue(2)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val requested = timelineRequestedYear(year)
                        OutlinedTextField(
                            value = year, onValueChange = { if (it.length <= 5) year = it }, singleLine = true,
                            label = { Text(stringResource(R.string.a5_timeline_year)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                            modifier = Modifier.weight(1f),
                        )
                        FooterButton(stringResource(R.string.a5_timeline_jump), enabled = requested != null, onClick = {
                            if (requested != null) jumpTo(requested)
                        })
                    }
                }
                itemsIndexed(rows, key = { _, row -> row.key }) { index, row ->
                    val entry = row.entry
                    val previous = rows.getOrNull(index - 1)?.entry
                    val count = state.value.counts?.get(entry.id)
                    Column(Modifier.padding(horizontal = space.getValue(2))) {
                        if (previous == null || previous.chapter != entry.chapter || previous.onAxis != entry.onAxis) {
                            Text(
                                if (entry.onAxis) entry.chapter else stringResource(R.string.a5_timeline_undated),
                                style = ArtVennDesign.type("card-title"), color = colors.getValue("text-primary"),
                                modifier = Modifier.padding(vertical = space.getValue(2)).semantics { heading() },
                            )
                        }
                        if (row is TimelineRow.Group) {
                            val open = row.groupKey in expandedGroups
                            FooterButton(
                                stringResource(if (open) R.string.a5_group_close else R.string.a5_group_open, row.title, row.size),
                                enabled = true,
                                onClick = { expandedGroups = if (open) expandedGroups - row.groupKey else expandedGroups + row.groupKey },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { onOpen(entry.id) }
                                    .padding(vertical = space.getValue(2)),
                                horizontalArrangement = Arrangement.spacedBy(space.getValue(3)),
                            ) {
                                if (entry.onAxis) Text(
                                    timelineDate(entry), style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"),
                                    modifier = Modifier.weight(.28f),
                                )
                                entry.media?.let { media ->
                                    val size = space.getValue(12)
                                    val demand = with(LocalDensity.current) { size.toPx().toDouble() }
                                    ArtVennImage(
                                        ImageMedia.of(media), demand, ImageFraming.Contain, media.alt.ifBlank { entry.title },
                                        Modifier.size(size),
                                    )
                                }
                                Column(Modifier.weight(.72f)) {
                                    Text(entry.title, style = ArtVennDesign.type("card-title"), color = colors.getValue("text-primary"))
                                    if (entry.disputed) Text(
                                        stringResource(R.string.a5_timeline_disputed),
                                        style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"),
                                    )
                                    if (count != null && count > 0L) Text(
                                        stringResource(R.string.a5_timeline_post_count, count),
                                        style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun TimelineLayer(
    entryId: String,
    top: Boolean,
    onBack: () -> Unit,
    onCatalog: (String) -> Unit,
    onWork: (String) -> Unit,
    onEntry: (String) -> Unit,
    onPublish: () -> Unit,
) {
    val sources = LocalEditorialSources.current?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val result = rememberEditorialRequest(sources, reader, entryId, top) {
        sources.timeline(reader).entries
    }
    Column(Modifier.fillMaxSize().testTag("timeline-entry")) {
        DetailHeader(onBack)
        when (val state = result.state) {
            EditorialRead.Loading -> ReadingNotice(R.string.loading)
            is EditorialRead.Failed -> ReadingNotice(R.string.a5_timeline_failed, retry = result::retry)
            is EditorialRead.Ready -> {
                val entries = state.value
                val index = entries.indexOfFirst { it.id == entryId }
                val entry = entries.getOrNull(index)
                if (entry == null) ReadingNotice(R.string.a5_entry_unavailable)
                else {
                    val gap = ArtVennDesign.spacing.getValue(2)
                    Row(Modifier.fillMaxWidth().padding(horizontal = gap), horizontalArrangement = Arrangement.SpaceBetween) {
                        val previous = entries.getOrNull(index - 1)
                        val next = entries.getOrNull(index + 1)
                        FooterButton(stringResource(R.string.a5_previous_entry), enabled = previous != null, onClick = {
                            previous?.let { onEntry(it.id) }
                        })
                        FooterButton(stringResource(R.string.a5_next_entry), enabled = next != null, onClick = {
                            next?.let { onEntry(it.id) }
                        })
                    }
                    if (reader.confirmedAccountId != null) {
                        FooterButton(stringResource(R.string.publishing_select_from_timeline), enabled = top, onClick = onPublish)
                    }
                    TimelineDeck(entry, sources, top, onCatalog, onWork)
                }
            }
        }
    }
}

private data class TimelinePosts(val items: List<UserWork>, val page: Long, val total: Int) {
    val hasMore: Boolean get() = page * TIMELINE_POSTS_PAGE_SIZE < total
}

@Composable
private fun TimelineDeck(
    entry: TimelineEntry,
    sources: EditorialSources,
    active: Boolean,
    onCatalog: (String) -> Unit,
    onWork: (String) -> Unit,
) {
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val revision by sources.contentRevision.collectAsStateWithLifecycle()
    val first = rememberEditorialRequest(sources, reader, entry.id to revision, active) {
        sources.read(reader) { api, credential -> api.readTimelineEntryPosts(entry.id, pageSize = TIMELINE_POSTS_PAGE_SIZE, credential = credential) }
    }
    val loaded = (first.state as? EditorialRead.Ready)?.value
    var continuation by remember(entry.id, reader, loaded) { mutableStateOf<TimelinePosts?>(null) }
    val posts = continuation ?: loaded?.let { TimelinePosts(it.items, it.page, it.total) }
    var loadingMore by remember(reader, entry.id) { mutableStateOf(false) }
    var failedMore by remember(reader, entry.id) { mutableStateOf(false) }
    var nextPage by remember(reader, entry.id) { mutableStateOf<Long?>(null) }
    LaunchedEffect(active, reader, entry.id, nextPage) {
        val page = nextPage ?: return@LaunchedEffect
        if (!active) return@LaunchedEffect
        loadingMore = true
        failedMore = false
        try {
            val answer = sources.read(reader) { api, credential ->
                api.readTimelineEntryPosts(entry.id, page, TIMELINE_POSTS_PAGE_SIZE, credential)
            }
            check(answer.page == page)
            continuation = TimelinePosts(((posts?.items ?: emptyList()) + answer.items).distinctBy(UserWork::id), page, answer.total)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failedMore = true
        } finally {
            loadingMore = false
            nextPage = null
        }
    }
    val cards = (if (entry.catalogId != null) listOf<TimelineCard>(TimelineCard.Catalog(entry)) else emptyList()) +
        posts?.items.orEmpty().filter(UserWork::available).map(TimelineCard::Work)
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(Modifier.fillMaxSize().padding(space.getValue(4))) {
        Column(Modifier.timelineInkHalo()) {
            Text(entry.fullTitle, style = ArtVennDesign.type("page-title"), color = colors.getValue("text-primary"), maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
            Text(listOfNotNull(timelineDate(entry), entry.province, entry.holder).joinToString(" · "),
                style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
        }
        if (cards.isEmpty()) {
            when (first.state) {
                EditorialRead.Loading -> ReadingNotice(R.string.loading)
                is EditorialRead.Failed -> ReadingNotice(R.string.a5_entries_posts_failed, retry = first::retry)
                is EditorialRead.Ready -> ReadingNotice(R.string.a5_entries_posts_empty)
            }
        } else {
            val pager = rememberPagerState { cards.size }
            val scope = rememberCoroutineScope()
            val reducedMotion = ArtVennDesign.reducedMotion
            val selected = pager.currentPage.coerceIn(cards.indices)
            HorizontalPager(
                state = pager, contentPadding = PaddingValues(horizontal = space.getValue(6)),
                pageSpacing = space.getValue(2), key = { cards[it].id },
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("timeline-deck"),
            ) { index ->
                val offset = (pager.currentPage - index + pager.currentPageOffsetFraction).coerceIn(-2f, 2f)
                MountedTimelineCard(
                    cards[index],
                    Modifier.graphicsLayer { if (!reducedMotion) rotationZ = -offset * 9f },
                    onCatalog, onWork,
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = space.getValue(3)),
                horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically,
            ) {
                FooterButton(stringResource(R.string.a5_deck_previous), selected > 0, {
                    scope.launch { pager.animateScrollToPage(selected - 1) }
                })
                Text("${selected + 1} / ${cards.size}", style = ArtVennDesign.type("body-small"),
                    color = colors.getValue("text-secondary"), modifier = Modifier.timelineInkHalo())
                FooterButton(stringResource(R.string.a5_deck_next), selected < cards.lastIndex, {
                    scope.launch { pager.animateScrollToPage(selected + 1) }
                })
            }
            if (first.state is EditorialRead.Failed) {
                FooterButton(stringResource(R.string.retry), true, first::retry)
            } else if (posts?.hasMore == true) {
                FooterButton(
                    stringResource(if (failedMore) R.string.retry else if (loadingMore) R.string.loading else R.string.a5_more_posts),
                    enabled = !loadingMore,
                    onClick = { nextPage = posts.page + 1 },
                )
            }
        }
    }
}

/** The paper tone under the Web header and position ink prevents a dark rubbing from reducing contrast. */
@Composable
private fun Modifier.timelineInkHalo(): Modifier {
    val paper = ArtVennDesign.colors.getValue("background-page").copy(alpha = 0.70f)
    val inline = ArtVennDesign.spacing.getValue(4)
    val block = ArtVennDesign.spacing.getValue(2)
    val radius = ArtVennDesign.radii.getValue("lg")
    return drawBehind {
        val x = inline.toPx()
        val y = block.toPx()
        drawRoundRect(
            color = paper,
            topLeft = Offset(-x, -y),
            size = Size(size.width + x * 2, size.height + y * 2),
            cornerRadius = CornerRadius(radius.toPx()),
        )
    }
}

private sealed interface TimelineCard {
    val id: String
    data class Catalog(val entry: TimelineEntry) : TimelineCard {
        override val id: String get() = "catalog:${entry.id}"
    }
    data class Work(val work: UserWork) : TimelineCard {
        override val id: String get() = work.id
    }
}

@Composable
private fun MountedTimelineCard(card: TimelineCard, modifier: Modifier, onCatalog: (String) -> Unit, onWork: (String) -> Unit) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("lg"))
    val work = (card as? TimelineCard.Work)?.work
    val entry = (card as? TimelineCard.Catalog)?.entry
    val title = entry?.title ?: work?.title?.takeIf(String::isNotBlank) ?: stringResource(R.string.a5_untitled_work)
    val catalogMedia = entry?.media
    val workMedia = work?.let { value -> value.media.firstOrNull { it.id == value.coverMediaId } ?: value.media.firstOrNull() }
    val media = catalogMedia?.let(ImageMedia::of) ?: workMedia?.let {
        ImageMedia(it.id, ResponsiveMedia(it.src, it.width.toLong(), it.height.toLong(),
            it.renditions?.map { rendition -> RenditionCandidate(rendition.src, rendition.width, rendition.height) }), it.placeholderColor)
    }
    Column(
        modifier.fillMaxWidth().background(colors.getValue("background-surface"), shape)
            .border(1.dp, colors.getValue("border-subtle"), shape)
            .clickable(role = Role.Button) {
                if (entry != null) entry.catalogId?.let(onCatalog) else work?.id?.let(onWork)
            }.padding(space.getValue(4)),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (media != null) {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val demand = with(LocalDensity.current) { maxWidth.toPx().toDouble() }
                ArtVennImage(media, demand, ImageFraming.Contain, catalogMedia?.alt?.ifBlank { title } ?: title, Modifier.fillMaxSize())
            }
        } else {
            Box(Modifier.fillMaxWidth().weight(1f).padding(space.getValue(3)), contentAlignment = Alignment.Center) {
                Text(work?.text?.takeIf(String::isNotBlank) ?: title, style = ArtVennDesign.type("body"),
                    color = colors.getValue("text-primary"), maxLines = 6, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(title, style = ArtVennDesign.type("card-title"), color = colors.getValue("text-primary"), maxLines = 1,
            overflow = TextOverflow.Ellipsis)
        Text(work?.authorStudioName ?: work?.authorName ?: stringResource(R.string.a5_open_catalog),
            style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
    }
}

@Composable
internal fun TimelineRelation(target: ContentTarget, active: Boolean, onOpen: (String) -> Unit) {
    val sources = LocalEditorialSources.current?.takeIf { active || it.isInitialized() }?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val revision by sources.contentRevision.collectAsStateWithLifecycle()
    val result = rememberEditorialRequest(sources, reader, target to revision, active) {
        sources.read(reader) { api, credential -> api.readContentTimelineEntry(target, credential).entry }
    }
    val entry = (result.state as? EditorialRead.Ready)?.value ?: return
    FooterButton(stringResource(R.string.a5_timeline_relation, entry.title), true, { onOpen(entry.id) })
}

@Composable
internal fun ReadingNotice(label: Int, padding: PaddingValues = PaddingValues(), retry: (() -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().padding(padding).padding(ArtVennDesign.spacing.getValue(4)),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
    ) {
        Text(stringResource(label), style = ArtVennDesign.type("body"), color = ArtVennDesign.colors.getValue("text-secondary"))
        if (retry != null) FooterButton(stringResource(R.string.retry), enabled = true, onClick = retry)
    }
}
