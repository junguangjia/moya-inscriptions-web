package com.artvenn.app.editorial

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.shell.HomeReselect
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.detail.DetailHeader
import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.app.discussion.discussionReader
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennErrorLine
import com.artvenn.model.ContentTarget
import com.artvenn.model.TimelineEntry
import com.artvenn.model.TimelineEntryLink
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private enum class TimelineRefresh { INITIAL, IDLE, LOADING, FAILED }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimelinePanel(active: Boolean, padding: PaddingValues, linkedYear: Int?, onOpen: (String) -> Unit) {
    val sources = LocalEditorialSources.current?.takeIf { active || it.isInitialized() }?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val revision by sources.contentRevision.collectAsStateWithLifecycle()
    val session = sources.timelineOpening
    // Seed the first composition synchronously. Reactivating a mounted panel also checks cache age.
    var page by remember(session, reader, revision, active) { mutableStateOf(sources.cachedTimeline(reader, revision)) }
    var counts by remember(session, reader, revision, active) { mutableStateOf(sources.cachedCounts(reader, revision)) }
    var refresh by remember(session, reader, revision, active) {
        mutableStateOf(if (page == null) TimelineRefresh.INITIAL else TimelineRefresh.IDLE)
    }
    var attempt by remember(session, reader, revision, active) { mutableIntStateOf(0) }
    val refreshing = refresh == TimelineRefresh.LOADING
    LaunchedEffect(session, reader, revision, active, attempt) {
        if (!active) return@LaunchedEffect
        try {
            if (page == null && attempt == 0) {
                sources.restoreTimeline(reader, revision)?.let {
                    page = it
                    refresh = TimelineRefresh.IDLE
                }
            }
            // A pending account check does not prevent reading the public text. Its completion
            // changes the reader key and starts the live request with the correct authority.
            if (page?.index?.projected == true && reader.accountId != reader.confirmedAccountId && attempt == 0) {
                refresh = TimelineRefresh.IDLE
                return@LaunchedEffect
            }
            val next = sources.timelinePage(reader, revision, force = attempt > 0)
            currentCoroutineContext().ensureActive()
            page = next
            counts = sources.cachedCounts(reader, revision)
            refresh = TimelineRefresh.IDLE
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Live media may have expired during a long visit. Keep the public text available
            // on transport failures, without falling back after a definitive withdrawal.
            page = sources.restoreTimeline(reader, revision)
            counts = sources.cachedCounts(reader, revision)
            refresh = TimelineRefresh.FAILED
            return@LaunchedEffect
        }
        // The directory is already usable; an unknown count probes the selected entry on tap.
        if (counts == null && page?.index?.timeline?.entries?.isNotEmpty() == true) {
            try {
                counts = sources.timelinePostCounts(reader, revision)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                counts = null
            }
        }
    }
    // Also expire a page left mounted offline, without waiting for the next tab switch.
    LaunchedEffect(page, active) {
        val visible = page ?: return@LaunchedEffect
        if (!active || visible.index.projected) return@LaunchedEffect
        kotlinx.coroutines.delay(visible.mediaRemaining(android.os.SystemClock.elapsedRealtime()))
        if (page === visible) {
            page = sources.restoreTimeline(reader, revision)
            counts = sources.cachedCounts(reader, revision)
        }
    }
    val requestRefresh: () -> Unit = {
        if (active && refresh != TimelineRefresh.INITIAL && refresh != TimelineRefresh.LOADING) {
            refresh = TimelineRefresh.LOADING
            attempt++
        }
    }
    val list = rememberLazyListState()
    HomeReselect(active, list, requestRefresh)
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = requestRefresh,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(Modifier.fillMaxSize()) {
            val index = page?.index
            when {
                refresh == TimelineRefresh.INITIAL -> TimelinePositionBar(stringResource(R.string.web_timeline_loading), null)
                index == null || index.timeline.entries.isEmpty() -> TimelineUnavailable(padding, onRetry = requestRefresh.takeUnless { refreshing })
                else -> {
                    if (refresh == TimelineRefresh.FAILED) ArtVennErrorLine(
                        message = stringResource(if (index.projected) R.string.timeline_local_copy else R.string.web_timeline_unavailable),
                        retryLabel = stringResource(R.string.retry),
                        onRetry = requestRefresh,
                    )
                    TimelineRows(
                        sources, reader, revision, index, counts,
                        active, linkedYear, padding, list, onOpen,
                    )
                }
            }
        }
    }
}

/** Only a still-mounted row in the current reader's active list may finish an asynchronous tap. */
internal class TimelineRowOpen(
    private val current: () -> Boolean,
    private val show: (TimelineEntry, Boolean) -> Unit,
) {
    class Probe(val entry: TimelineEntry)

    var pending by mutableStateOf<Probe?>(null)
        private set

    fun select(entry: TimelineEntry, count: Long?) {
        if (!current()) return
        val deck = knownTimelineDeck(entry, count)
        if (deck != null) {
            pending = null
            show(entry, deck)
        } else if (pending?.entry?.id != entry.id) {
            pending = Probe(entry)
        }
    }

    fun cancel(attempt: Probe?) {
        if (pending === attempt) pending = null
    }

    suspend fun resolve(attempt: Probe, read: suspend (Int) -> Int) {
        if (pending !== attempt) return
        try {
            if (!current()) return
            val deck = timelineDeckOpens(attempt.entry, null, read)
            currentCoroutineContext().ensureActive()
            if (pending === attempt && current()) show(attempt.entry, deck)
        } finally {
            cancel(attempt)
        }
    }
}

@Composable
private fun TimelineRows(
    sources: EditorialSources,
    reader: DiscussionReader,
    revision: Long,
    index: TimelineIndex,
    counts: Map<String, Long>?,
    active: Boolean,
    linkedYear: Int?,
    padding: PaddingValues,
    list: LazyListState,
    onOpen: (String) -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val open by rememberUpdatedState(onOpen)
    val visible by rememberUpdatedState(active)
    val selection = remember(sources, reader, revision, lifecycle, index) {
        TimelineRowOpen(
            current = {
                visible && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                    reader == sources.identity.value.discussionReader() && revision == sources.contentRevision.value
            },
            show = { entry, deck ->
                sources.timelineOpening.stage(reader, revision, entry, deck)
                open(entry.id)
            },
        )
    }
    val attempt = selection.pending
    if (attempt != null) {
        BackHandler(enabled = active) { selection.cancel(attempt) }
        DisposableEffect(lifecycle, attempt, active) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE) selection.cancel(attempt)
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                selection.cancel(attempt)
            }
        }
        LaunchedEffect(attempt, active) {
            selection.resolve(attempt) { size ->
                sources.read(reader) { api, credential ->
                    api.readTimelineEntryPosts(attempt.entry.id, pageSize = size, credential = credential).total
                }
            }
        }
    }
    TimelinePhoneSurface(
        index, counts.orEmpty(), active, linkedYear, padding, list,
        opening = attempt, onCancel = selection::cancel,
        onOpen = { entry ->
            // A successful map omits zeroes. A failed or pending map never implies zero.
            // A local outline supplies text and layout only. Resolve a tapped entry against
            // the current server directory before trusting routing, media or interaction state.
            if (index.projected) open(entry.id)
            else selection.select(entry, sources.knownPostCount(reader, revision, entry.id))
        },
    )
}

@Composable
private fun TimelineUnavailable(padding: PaddingValues, onRetry: (() -> Unit)? = null) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Column(Modifier.fillMaxSize().testTag("timeline-unavailable")) {
        TimelinePositionBar(stringResource(R.string.web_timeline_title), null)
        val spine = colors.getValue("border-default")
        BoxWithConstraints(
            Modifier.fillMaxSize().drawBehind {
                val x = (space.getValue(5) + 53.dp).toPx()
                val bottom = (size.height - padding.calculateBottomPadding().toPx()).coerceAtLeast(0f)
                drawLine(spine, Offset(x, 0f), Offset(x, bottom), 1.dp.toPx())
            },
        ) {
            val stateY = ((maxHeight + 36.dp) * .40f - 36.dp).coerceAtLeast(0.dp)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(top = stateY).padding(horizontal = space.getValue(5)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(space.getValue(3)),
            ) {
                Text("!", color = colors.getValue("text-tertiary"), style = ArtVennDesign.type("page-title", editorial = true))
                Text(stringResource(R.string.web_timeline_unavailable), color = colors.getValue("text-primary"),
                    style = ArtVennDesign.type("list-title"))
                Text(stringResource(R.string.web_timeline_try_later), color = colors.getValue("text-secondary"),
                    style = ArtVennDesign.type("body-small"))
                if (onRetry != null) SheetAction(stringResource(R.string.retry), onRetry)
            }
        }
    }
}

internal fun timelineEntryDate(entry: TimelineEntry): String? {
    val year = if (entry.precision != "dynasty") timelineYearRange(entry.startYear, entry.endYear)
        else entry.polity.takeIf { entry.dateLabel == null }
    return listOfNotNull(year, entry.dateLabel).joinToString(" · ").ifEmpty { null }
}

@Composable
internal fun TimelineLayer(
    entryId: String,
    top: Boolean,
    onBack: () -> Unit,
    onCatalog: (String) -> Unit,
    onWork: (String) -> Unit,
    onPublish: () -> Unit,
) {
    val sources = LocalEditorialSources.current?.value ?: return
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val revision by sources.contentRevision.collectAsStateWithLifecycle()
    val session = sources.timelineOpening
    val selected = remember(session, reader, revision, entryId) {
        session.forLayer(reader, revision, entryId)
    }
    if (selected != null) SideEffect { session.consumed(selected) }
    // Restored layers and links from a detail may have no originating list.
    val result = rememberEditorialRequest(sources, reader, Triple(session, revision, entryId), top && selected == null) {
        sources.timeline(reader).entries.firstOrNull { it.id == entryId }
    }
    when (val state = selected?.let { EditorialRead.Ready(it.entry) } ?: result.state) {
        is EditorialRead.Ready -> {
            val entry = state.value
            if (entry != null) {
                TimelineEntryExperience(
                    entry, sources, reader, top, onBack, onCatalog, onWork, onPublish,
                    revision, selected?.takeIf { it.revision == revision }?.deck,
                )
            } else Column(Modifier.fillMaxSize().testTag("timeline-entry")) {
                DetailHeader(onBack)
                ReadingNotice(R.string.a5_entry_unavailable)
            }
        }
        else -> Column(Modifier.fillMaxSize().testTag("timeline-entry")) {
            DetailHeader(onBack)
            if (state is EditorialRead.Failed) ReadingNotice(R.string.web_timeline_unavailable, retry = result::retry)
            else ReadingNotice(R.string.web_timeline_loading)
        }
    }
}

@Composable
internal fun rememberTimelineRelation(target: ContentTarget, active: Boolean): TimelineEntryLink? {
    val sources = LocalEditorialSources.current?.takeIf { active || it.isInitialized() }?.value ?: return null
    val identity by sources.identity.collectAsStateWithLifecycle()
    val reader = identity.discussionReader()
    val revision by sources.contentRevision.collectAsStateWithLifecycle()
    val result = rememberEditorialRequest(sources, reader, target to revision, active) {
        sources.read(reader) { api, credential -> api.readContentTimelineEntry(target, credential).entry }
    }
    return (result.state as? EditorialRead.Ready)?.value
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
