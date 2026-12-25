package com.artvenn.app.discussion

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.messages.CommunityPersonAvatar
import com.artvenn.app.messages.PrivateCommunityTextField
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.ImageFraming
import com.artvenn.reading.ResponsiveMedia
import com.artvenn.reading.RenditionCandidate
import com.artvenn.app.settings.SettingsAction
import com.artvenn.app.settings.SettingsConfirmDialog
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennHeaderIconButton
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.HeaderIconButtonStyle
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.model.ProposeThreadCommand
import com.artvenn.model.RequestIdentity
import com.artvenn.model.ThreadPage
import com.artvenn.model.ThreadStatus
import com.artvenn.model.ThreadSummary
import com.artvenn.model.UserWork
import com.artvenn.model.WorkPage
import com.artvenn.model.isThreadId
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.CommunityIdentifiers
import java.time.OffsetDateTime
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

internal data class ThreadFeed(
    val items: List<ThreadSummary>,
    val anchor: String?,
    val next: Long?,
) {
    companion object {
        fun from(page: ThreadPage, previous: ThreadFeed?): ThreadFeed =
            ThreadFeed(
                (previous?.items.orEmpty() + page.items).distinctBy(ThreadSummary::id),
                page.anchor,
                (page.page + 1).takeIf { page.page < page.totalPages },
            )
    }
}

internal data class ThreadPosts(
    val items: List<UserWork>,
    val next: Long?,
) {
    companion object {
        fun from(page: WorkPage, previous: ThreadPosts?): ThreadPosts =
            ThreadPosts(
                (previous?.items.orEmpty() + page.items.filter { it.available && CommunityIdentifiers.isWorkId(it.id) })
                    .distinctBy(UserWork::id),
                (page.page + 1).takeIf { page.page * page.pageSize < page.total },
            )
    }
}

internal enum class ThreadDetailIssue { MISSING, RETRY }

internal data class ThreadPaneState(
    val reader: DiscussionReader,
    val visibility: Long,
    val feed: ThreadFeed? = null,
    val feedLoading: Boolean = false,
    val failedFeedPage: Long? = null,
    val selectedId: String? = null,
    val previewTitle: String? = null,
    val detail: ThreadSummary? = null,
    val detailLoading: Boolean = false,
    val detailIssue: ThreadDetailIssue? = null,
    val posts: ThreadPosts? = null,
    val postsLoading: Boolean = false,
    val failedPostsPage: Long? = null,
    val guestRead: Set<String> = emptySet(),
    val proposalOpen: Boolean = false,
    val proposing: Boolean = false,
    val proposalNotice: Int? = null,
    val proposalUncertain: Boolean = false,
)

/** The Activity-owned model retains the current rank anchor when Detail covers the tab. */
internal class ThreadTopicModel(private val sources: ThreadSources, private val readsFeed: Boolean = true) : ViewModel() {
    private val mutable = MutableStateFlow(ThreadPaneState(sources.identity.value.discussionReader(), sources.visibility.value))
    val state: StateFlow<ThreadPaneState> = mutable.asStateFlow()

    private var active = false
    private var generation = 0L
    private var detailGeneration = 0L
    private var listJob: Job? = null
    private var detailJob: Job? = null
    private var postsJob: Job? = null
    private var markJob: Job? = null
    private var proposalJob: Job? = null
    private var proposalCommand: ProposeThreadCommand? = null

    init {
        viewModelScope.launch {
            combine(sources.identity, sources.visibility) { identity, visibility ->
                identity.discussionReader() to visibility
            }.distinctUntilChanged().collect { (reader, visibility) ->
                val old = mutable.value
                if (reader == old.reader && visibility == old.visibility) return@collect
                stopRequests()
                val sameOwner = old.reader.sameOwner(reader)
                if (!sameOwner) {
                    proposalJob?.cancel()
                    proposalCommand = null
                }
                // Unread flags and the rank anchor belong to the reader used on the first page.
                mutable.value = ThreadPaneState(
                    reader = reader,
                    visibility = visibility,
                    selectedId = old.selectedId.takeIf { sameOwner },
                    guestRead = if (sameOwner) old.guestRead else emptySet(),
                    proposalOpen = sameOwner && old.proposalOpen,
                    proposing = sameOwner && old.proposing,
                    proposalNotice = old.proposalNotice.takeIf { sameOwner },
                    proposalUncertain = sameOwner && old.proposalUncertain,
                )
                resumeReads()
            }
        }
    }

    fun setActive(enabled: Boolean) {
        if (active == enabled) return
        active = enabled
        if (enabled) {
            resumeReads()
        } else {
            stopRequests()
            mutable.value = mutable.value.copy(feedLoading = false, detailLoading = false, postsLoading = false)
        }
    }

    fun nextFeedPage() {
        val current = mutable.value
        if (current.failedFeedPage == null) current.feed?.next?.let(::loadFeed)
    }

    fun retryFeed() {
        mutable.value.failedFeedPage?.let(::loadFeed)
    }

    fun openThread(id: String) {
        val current = mutable.value
        if (!isThreadId(id) || !owns(current.reader, generation) || current.selectedId != null) return
        val read = if (current.reader.accountId == null) current.guestRead + id else current.guestRead
        mutable.value = current.copy(
            selectedId = id, guestRead = read,
            previewTitle = sources.firstPage.title(current.reader, id),
        )
        loadDetail()
    }

    fun closeThread() {
        stopDetailRequests()
        mutable.value = mutable.value.copy(
            selectedId = null,
            previewTitle = null,
            detail = null,
            detailLoading = false,
            detailIssue = null,
            posts = null,
            postsLoading = false,
            failedPostsPage = null,
        )
    }

    fun retryDetail() = loadDetail()

    fun nextPostsPage() {
        val current = mutable.value
        if (current.failedPostsPage == null) current.posts?.next?.let(::loadPosts)
    }

    fun retryPosts() {
        mutable.value.failedPostsPage?.let(::loadPosts)
    }

    fun openPost(workId: String, onOpen: (String) -> Unit) {
        val current = mutable.value
        if (!owns(current.reader, generation) || current.selectedId == null) return
        val post = current.posts?.items?.firstOrNull { it.id == workId } ?: return
        if (current.detail?.id != current.selectedId) return
        sources.rememberPost(post)
        onOpen(workId)
    }

    fun openProposal() {
        val current = mutable.value
        if (!owns(current.reader, generation) || current.reader.confirmedAccountId == null || current.selectedId != null) return
        mutable.value = current.copy(proposalOpen = true)
    }

    fun closeProposal() {
        val current = mutable.value
        if (current.proposing || current.proposalUncertain) return
        proposalCommand = null
        mutable.value = current.copy(proposalOpen = false, proposalNotice = null)
    }

    fun abandonProposal() {
        if (mutable.value.proposing) return
        proposalCommand = null
        mutable.value = mutable.value.copy(proposalOpen = false, proposalUncertain = false, proposalNotice = null)
    }

    fun propose(title: String, description: String) {
        val current = mutable.value
        val reader = current.reader
        if (!current.proposalOpen || current.proposing || !owns(reader, generation) || reader.confirmedAccountId == null) return
        val command = proposalCommand ?: runCatching {
            ProposeThreadCommand(RequestIdentity.next(), title, description.takeIf(String::isNotBlank))
        }.getOrNull()
        if (command == null) {
            mutable.value = current.copy(proposalNotice = R.string.thread_proposal_invalid)
            return
        }
        proposalCommand = command
        mutable.value = current.copy(proposing = true, proposalNotice = null)
        proposalJob = viewModelScope.launch {
            try {
                val thread = sources.propose(reader, command)
                if (!reader.sameOwner(sources.identity.value.discussionReader())) return@launch
                proposalCommand = null
                mutable.value = mutable.value.copy(
                    proposalOpen = false, proposing = false, proposalUncertain = false, proposalNotice = null,
                    // Read the actual returned topic. Keep the original list order and anchor.
                    selectedId = thread.id,
                )
                if (readsFeed) loadDetail()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!reader.sameOwner(sources.identity.value.discussionReader())) return@launch
                val status = (failure as? PublicApiFailure)?.status
                val uncertain = current.proposalUncertain || status == null || status == 408 || status >= 500
                if (!uncertain) proposalCommand = null
                mutable.value = mutable.value.copy(
                    proposing = false, proposalUncertain = uncertain,
                    proposalNotice = if (uncertain) R.string.thread_proposal_unknown else R.string.thread_proposal_failed,
                )
            }
        }
    }

    private fun resumeReads() {
        val current = mutable.value
        if (!owns(current.reader, generation)) return
        if (readsFeed && current.feed == null && current.failedFeedPage == null) loadFeed(1)
        if (current.selectedId != null && current.detail == null && current.detailIssue == null) {
            loadDetail()
        } else if (current.detail != null && current.posts == null && current.failedPostsPage == null) {
            loadPosts(1)
        }
    }

    private fun loadFeed(page: Long) {
        val current = mutable.value
        val run = generation
        if (current.feedLoading || !owns(current.reader, run)) return
        val previous = if (page == 1L) null else current.feed ?: return
        if (previous == null) {
            sources.firstPage.peek(current.reader)?.let {
                mutable.value = current.copy(feed = ThreadFeed.from(it, null), failedFeedPage = null)
                return
            }
        }
        mutable.value = current.copy(feedLoading = true, failedFeedPage = null)
        listJob = viewModelScope.launch {
            try {
                val result = sources.list(current.reader, page, previous?.anchor)
                if (owns(current.reader, run)) {
                    mutable.value = mutable.value.copy(
                        feed = ThreadFeed.from(result, previous),
                        feedLoading = false,
                    )
                }
            } catch (cancelled: CancellationException) {
                if (owns(current.reader, run)) {
                    mutable.value = mutable.value.copy(feedLoading = false, failedFeedPage = page)
                }
                throw cancelled
            } catch (failure: Exception) {
                if (!owns(current.reader, run)) return@launch
                val now = mutable.value
                mutable.value = if (page == 1L && (failure as? PublicApiFailure)?.status == 404) {
                    now.copy(feed = ThreadFeed(emptyList(), null, null), feedLoading = false)
                } else {
                    now.copy(feedLoading = false, failedFeedPage = page)
                }
            }
        }
    }

    private fun loadDetail() {
        val current = mutable.value
        val threadId = current.selectedId ?: return
        val run = generation
        val detailRun = detailGeneration
        if (current.detailLoading || !owns(current.reader, run)) return
        mutable.value = current.copy(detailLoading = true, detailIssue = null)
        detailJob = viewModelScope.launch {
            // This is an explicit visit. Start both independent reads now, but publish no
            // posts and enable no actions until this exact topic has been confirmed.
            val first = async {
                try {
                    Result.success(sources.posts(current.reader, threadId, 1L))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Result.failure(failure)
                }
            }
            try {
                val detail = sources.thread(current.reader, threadId)
                check(detail.id == threadId)
                if (ownsDetail(current.reader, run, detailRun, threadId)) {
                    sources.firstPage.confirm(current.reader, threadId)
                    mutable.value = mutable.value.copy(detail = detail, previewTitle = null, detailLoading = false)
                    loadPosts(1, first)
                    markRead(current.reader, run, detailRun, detail)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                first.cancel()
                if (!ownsDetail(current.reader, run, detailRun, threadId)) return@launch
                val status = (failure as? PublicApiFailure)?.status
                val denied = status in setOf(401, 403, 404, 410) || failure is com.artvenn.app.data.SessionRequired
                if (denied) sources.firstPage.withdraw(current.reader, threadId)
                val issue = if (status == 404 || status == 410) ThreadDetailIssue.MISSING else ThreadDetailIssue.RETRY
                mutable.value = mutable.value.copy(
                    detailLoading = false, detailIssue = issue,
                    previewTitle = if (denied) null else current.previewTitle,
                )
            }
        }
    }

    private fun loadPosts(page: Long, first: Deferred<Result<WorkPage>>? = null) {
        val current = mutable.value
        val threadId = current.selectedId ?: return
        val run = generation
        val detailRun = detailGeneration
        if (current.detail == null || current.postsLoading || !owns(current.reader, run)) return
        val previous = if (page == 1L) null else current.posts ?: return
        mutable.value = current.copy(postsLoading = true, failedPostsPage = null)
        postsJob = viewModelScope.launch {
            try {
                val result = first?.await()?.getOrThrow() ?: sources.posts(current.reader, threadId, page)
                if (ownsDetail(current.reader, run, detailRun, threadId)) {
                    mutable.value = mutable.value.copy(
                        posts = ThreadPosts.from(result, previous),
                        postsLoading = false,
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!ownsDetail(current.reader, run, detailRun, threadId)) return@launch
                if ((failure as? PublicApiFailure)?.status in setOf(401, 403, 404, 410) ||
                    failure is com.artvenn.app.data.SessionRequired
                ) {
                    // Access failure is not a successful empty collection.
                    sources.firstPage.withdraw(current.reader, threadId)
                    mutable.value = mutable.value.copy(
                        detail = null, detailIssue = ThreadDetailIssue.RETRY, previewTitle = null,
                        posts = null, failedPostsPage = null, postsLoading = false,
                    )
                } else {
                    mutable.value = mutable.value.copy(postsLoading = false, failedPostsPage = page)
                }
            }
        }
    }

    private fun markRead(reader: DiscussionReader, run: Long, detailRun: Long, detail: ThreadSummary) {
        if (reader.confirmedAccountId == null || detail.unread != true) return
        markJob = viewModelScope.launch {
            try {
                val result = sources.markRead(reader, detail.id)
                if (!ownsDetail(reader, run, detailRun, detail.id)) return@launch
                val current = mutable.value
                val feed = current.feed ?: return@launch
                // Do not mark a newer list row read if the server observed a different activity.
                val items = feed.items.map { row ->
                    if (row.id == detail.id && row.latestActivityAt == result.observedActivityAt) {
                        row.copy(unread = false)
                    } else row
                }
                mutable.value = current.copy(feed = feed.copy(items = items))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The read flag stays unchanged. A later open can read it again.
            }
        }
    }

    private fun stopRequests() {
        generation += 1
        listJob?.cancel()
        stopDetailRequests()
    }

    private fun stopDetailRequests() {
        detailGeneration += 1
        detailJob?.cancel()
        postsJob?.cancel()
        markJob?.cancel()
    }

    private fun owns(reader: DiscussionReader, run: Long): Boolean =
        active && run == generation && reader == mutable.value.reader && sources.identity.value.discussionReader() == reader &&
            sources.visibility.value == mutable.value.visibility

    private fun ownsDetail(reader: DiscussionReader, run: Long, detailRun: Long, threadId: String): Boolean =
        owns(reader, run) && detailRun == detailGeneration && mutable.value.selectedId == threadId
}

@Composable
internal fun ThreadTopicPane(
    sources: Lazy<ThreadSources>,
    active: Boolean,
    padding: PaddingValues,
    onOpenThread: (String) -> Unit,
) {
    val factory = remember(sources) { viewModelFactory { initializer { ThreadTopicModel(sources.value) } } }
    val model: ThreadTopicModel = viewModel(key = "live-thread-topic-pane", factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val reader by sources.value.identity.collectAsStateWithLifecycle()
    val visibility by sources.value.visibility.collectAsStateWithLifecycle()
    val feedScroll = rememberLazyListState()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val exposed = active && lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val guestRead = rememberSaveable { mutableStateOf(emptyList<String>()) }
    DisposableEffect(model, exposed) {
        model.setActive(exposed)
        onDispose { if (exposed) model.setActive(false) }
    }
    if (state.reader != reader.discussionReader() || state.visibility != visibility) {
        ThreadStatusText(stringResource(R.string.loading), Modifier.padding(padding))
    } else {
        // The activation effect runs after composition. Bind a ready first page on this frame.
        val first = if (exposed && state.feed == null && state.failedFeedPage == null) {
            sources.value.firstPage.peek(state.reader)
        } else null
        val refusal by sources.value.firstPage.refusals.collectAsStateWithLifecycle()
        val refused = refusal?.takeIf { it.first.sameOwner(state.reader) }?.second.orEmpty()
        val feed = if (first == null) state.feed else ThreadFeed.from(first, null)
        val shown = if (feed == null || refused.isEmpty()) state.copy(feed = feed)
            else state.copy(feed = feed.copy(items = feed.items.filterNot { it.id in refused }))
        ThreadFeedPane(shown, padding, feedScroll, { id ->
            if (reader.accountId == null) guestRead.value = (guestRead.value + id).distinct()
            shown.feed?.items?.firstOrNull { it.id == id }?.let {
                sources.value.firstPage.select(shown.reader, shown.visibility, it)
            }
            onOpenThread(id)
        }, model::nextFeedPage, model::retryFeed, guestRead.value)
    }
}

@Composable
internal fun ThreadDetailLayer(layer: ShellLayer.ThreadDetail, top: Boolean, onAction: (ShellAction) -> Unit) {
    val sources = LocalThreadSources.current ?: return
    val factory = remember(sources) { viewModelFactory { initializer { ThreadTopicModel(sources.value, readsFeed = false) } } }
    val model: ThreadTopicModel = viewModel(factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val identity by sources.value.identity.collectAsStateWithLifecycle()
    val visibility by sources.value.visibility.collectAsStateWithLifecycle()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val exposed = top && lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val spacing = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    var reportMenu by remember { mutableStateOf(false) }
    DisposableEffect(model, exposed, layer.id) {
        model.setActive(exposed)
        if (exposed) model.openThread(layer.id)
        onDispose { if (exposed) model.setActive(false) }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).background(colors.getValue("background-surface"))
                .padding(horizontal = spacing.getValue(4)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtVennHeaderIconButton(
                ArtVennIcons.Back, stringResource(R.string.thread_back),
                { onAction(ShellAction.CloseLayer(layer.identity)) }, style = HeaderIconButtonStyle.PLAIN,
            )
            Text(
                stringResource(R.string.discussion_tab_threads), Modifier.weight(1f),
                style = ArtVennDesign.type("section-title"),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            androidx.compose.foundation.layout.Box {
                ArtVennHeaderIconButton(
                    ArtVennIcons.ProfileMore, stringResource(R.string.profile_more_actions),
                    { reportMenu = true }, style = HeaderIconButtonStyle.PLAIN,
                )
                DropdownMenu(expanded = reportMenu && top, onDismissRequest = { reportMenu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.support_report)) }, onClick = {
                        reportMenu = false
                        onAction(ShellAction.OpenReport(CommunityReportTarget(CommunityReportTargetType.THREAD, layer.id)))
                    })
                }
            }
        }
        HorizontalDivider(color = colors.getValue("border-subtle"))
        if (state.reader != identity.discussionReader() || state.visibility != visibility) return@Column
        ThreadDetailPane(
            state,
            PaddingValues(spacing.getValue(4)),
            model::retryDetail, model::nextPostsPage, model::retryPosts,
            onOpenWork = { id -> model.openPost(id) { onAction(ShellAction.OpenWorkDetail(it)) } },
            onPublishWork = {
                if (identity.confirmedAccountId == null) onAction(ShellAction.OpenSignIn())
                else onAction(ShellAction.OpenPublishing(threadId = it))
            },
        )
    }
}

@Composable
private fun ThreadFeedPane(
    state: ThreadPaneState,
    padding: PaddingValues,
    scroll: androidx.compose.foundation.lazy.LazyListState,
    onOpen: (String) -> Unit,
    onMore: () -> Unit,
    onRetry: () -> Unit,
    guestRead: List<String>,
) {
    val feed = state.feed
    LazyColumn(
        state = scroll, contentPadding = padding,
        modifier = Modifier.fillMaxSize().testTag("thread-feed"),
    ) {
        if (feed != null) {
            itemsIndexed(feed.items, key = { _, item -> item.id }) { index, thread ->
                val read = thread.unread?.not()
                    ?: (thread.id in guestRead).takeIf { state.reader.accountId == null }
                ThreadCard(thread, index, read, onOpen)
            }
        }
        if (state.failedFeedPage != null) {
            item("feed-error") { ThreadRetry(R.string.thread_unavailable, onRetry) }
        } else if (feed == null) {
            item("feed-loading") { ThreadStatusText(stringResource(R.string.loading)) }
        } else if (feed.items.isEmpty()) {
            item("feed-empty") { ThreadStatusText(stringResource(R.string.thread_empty)) }
        }
        if (feed?.next != null && state.failedFeedPage == null) {
            item("feed-more") { ThreadMore(state.feedLoading, onMore) }
        }
        if (feed?.items?.isNotEmpty() == true) item("heat-note") {
            ThreadStatusText(stringResource(R.string.thread_heat_notice), Modifier.padding(ArtVennDesign.spacing.getValue(3)))
        }
    }
}

/** The dock opens an author surface over the current discussion tab. */
@Composable
internal fun ThreadProposalLayer(top: Boolean, onAction: (ShellAction) -> Unit) {
    val sources = LocalThreadSources.current ?: return
    val factory = remember(sources) { viewModelFactory { initializer { ThreadTopicModel(sources.value, readsFeed = false) } } }
    val model: ThreadTopicModel = viewModel(factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val title = remember { TextFieldState() }
    val description = remember { TextFieldState() }
    val spacing = ArtVennDesign.spacing
    var confirmation by remember { mutableStateOf(false) }
    val close: () -> Unit = { onAction(ShellAction.CloseLayer(ShellLayer.ThreadProposal.identity)) }
    val requestClose: () -> Unit = {
        if (!state.proposing) {
            if (state.proposalUncertain || title.text.isNotBlank() || description.text.isNotBlank()) confirmation = true
            else close()
        }
    }
    DisposableEffect(model, top) {
        model.setActive(top)
        onDispose { model.setActive(false) }
    }
    LaunchedEffect(top, state.reader) {
        if (top) model.openProposal()
    }
    LaunchedEffect(state.selectedId) {
        state.selectedId?.let { onAction(ShellAction.OpenProposedThread(it)) }
    }
    BackHandler(enabled = top, onBack = requestClose)

    val editable = !state.proposing && !state.proposalUncertain && state.reader.confirmedAccountId != null
    Column(Modifier.fillMaxSize().imePadding().testTag("thread-proposal")) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = spacing.getValue(4)).heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThreadHeading(stringResource(R.string.thread_proposal_action), Modifier.weight(1f))
            if (!state.proposing) ArtVennHeaderIconButton(
                ArtVennIcons.Close, stringResource(R.string.dialog_cancel), requestClose, style = HeaderIconButtonStyle.PLAIN,
            )
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(spacing.getValue(4)),
            verticalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
        ) {
            PrivateCommunityTextField(
                title, stringResource(R.string.thread_proposal_title), 120, editable, Modifier.fillMaxWidth(), singleLine = true,
            )
            if (title.text.length >= 96) ThreadStatusText(stringResource(R.string.thread_field_length, title.text.length, 120))
            PrivateCommunityTextField(
                description, stringResource(R.string.thread_proposal_description), 2_000, editable, Modifier.fillMaxWidth(),
            )
            if (description.text.length >= 1600) ThreadStatusText(
                stringResource(R.string.thread_field_length, description.text.length, 2000),
            )
            ThreadStatusText(stringResource(R.string.thread_proposal_public_hint))
            state.proposalNotice?.let { ThreadStatusText(stringResource(it)) }
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
                SettingsAction(
                    stringResource(when {
                        state.proposing -> R.string.support_submitting
                        state.proposalUncertain -> R.string.thread_proposal_retry
                        else -> R.string.thread_proposal_submit
                    }),
                    !state.proposing && state.reader.confirmedAccountId != null &&
                        (state.proposalUncertain || title.text.isNotBlank()),
                    { model.propose(title.text.toString(), description.text.toString()) },
                    color = "seal-red",
                )
                if (state.proposalUncertain && !state.proposing) {
                    SettingsAction(stringResource(R.string.thread_proposal_abandon), true, requestClose)
                }
            }
        }
    }
    if (confirmation) SettingsConfirmDialog(
        text = stringResource(if (state.proposalUncertain) R.string.thread_proposal_abandon_unknown else R.string.thread_proposal_abandon_draft),
        onDismiss = { confirmation = false },
        onConfirm = { confirmation = false; model.abandonProposal(); close() },
    )
}

@Composable
private fun ThreadCard(thread: ThreadSummary, index: Int, read: Boolean?, onOpen: (String) -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val label = when (read) {
        true -> stringResource(R.string.thread_read)
        false -> stringResource(R.string.thread_unread)
        null -> null
    }
    Column(Modifier.padding(horizontal = spacing.getValue(3))) {
        if (index > 0) HorizontalDivider(color = colors.getValue("border-subtle"))
        Row(
            modifier = Modifier.fillMaxWidth()
                .clickable(role = Role.Button) { onOpen(thread.id) }
                .semantics { if (label != null) stateDescription = label }
                .testTag("thread-card-${thread.id}").padding(vertical = spacing.getValue(6)),
            horizontalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
        ) {
            Text(
                (index + 1).toString(), Modifier.width(28.dp),
                style = ArtVennDesign.type("page-title").copy(fontWeight = FontWeight.Light),
                color = colors.getValue(if (index < 3) "seal-red" else "text-tertiary"), textAlign = TextAlign.Center,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.getValue(4))) {
                Text(thread.title, style = ArtVennDesign.type("card-title", editorial = true),
                    color = colors.getValue(if (read == true) "text-secondary" else "text-primary"))
                ThreadMeta(thread)
            }
        }
    }
}

@Composable
private fun ThreadMeta(thread: ThreadSummary, includeCount: Boolean = true) {
    Row(horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3))) {
        ThreadStatusText(stringResource(R.string.thread_heat_count, (thread.heat * 100).roundToLong()))
        if (includeCount) ThreadStatusText(stringResource(R.string.thread_post_count, thread.postCount))
        if (thread.status == ThreadStatus.CLOSED) ThreadStatusText(stringResource(R.string.thread_closed))
    }
}

@Composable
private fun ThreadDetailPane(
    state: ThreadPaneState,
    padding: PaddingValues,
    onRetryDetail: () -> Unit,
    onMorePosts: () -> Unit,
    onRetryPosts: () -> Unit,
    onOpenWork: (String) -> Unit,
    onPublishWork: (String) -> Unit,
) {
    val detail = state.detail
    val posts = state.posts
    val spacing = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    LazyColumn(
        contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
        modifier = Modifier.fillMaxSize().testTag("thread-detail"),
    ) {
        state.previewTitle?.let { title ->
            item("thread-intro") {
                Text(title, style = ArtVennDesign.type("page-title", editorial = true),
                    color = colors.getValue("text-primary"), modifier = Modifier.semantics { heading() })
            }
        }
        when {
            state.detailIssue == ThreadDetailIssue.MISSING ->
                item("missing") { ThreadStatusText(stringResource(R.string.thread_missing)) }
            state.detailIssue == ThreadDetailIssue.RETRY ->
                item("detail-error") { ThreadRetry(R.string.thread_unavailable, onRetryDetail) }
            detail == null -> item("detail-loading") { ThreadStatusText(stringResource(R.string.loading)) }
            else -> {
                item("thread-intro") {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
                        Text(detail.title, style = ArtVennDesign.type("page-title", editorial = true),
                            color = colors.getValue("text-primary"), modifier = Modifier.semantics { heading() })
                        if (detail.description.isNotBlank()) ThreadDescription(detail)
                        if (detail.tags.isNotEmpty()) ThreadStatusText(detail.tags.joinToString(" · "))
                        ThreadMeta(detail, includeCount = false)
                    }
                }
                item("posts-heading") { ThreadHeading(stringResource(R.string.thread_posts)) }
                if (posts != null) items(posts.items, key = { "post-${it.id}" }) { ThreadPost(it, onOpenWork) }
                when {
                    state.failedPostsPage != null ->
                        item("posts-error") { ThreadRetry(R.string.thread_posts_unavailable, onRetryPosts) }
                    posts == null -> item("posts-loading") { ThreadStatusText(stringResource(R.string.thread_posts_loading)) }
                    posts.items.isEmpty() && posts.next == null ->
                        item("posts-empty") { ThreadStatusText(stringResource(R.string.thread_posts_empty)) }
                    posts.next != null -> item("posts-more") { ThreadMore(state.postsLoading, onMorePosts) }
                }
                if (detail.status == ThreadStatus.OPEN) item("publish-thread-work") {
                    FooterButton(stringResource(R.string.thread_join), enabled = true, onClick = { onPublishWork(detail.id) })
                }
            }
        }
    }
}

@Composable
private fun ThreadDescription(detail: ThreadSummary) {
    var expanded by rememberSaveable(detail.id) { mutableStateOf(false) }
    var overflow by remember(detail.id) { mutableStateOf(false) }
    Text(detail.description, maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis, style = ArtVennDesign.type("body"),
        onTextLayout = { if (!expanded) overflow = it.hasVisualOverflow })
    if (expanded || overflow) SettingsAction(
        stringResource(if (expanded) R.string.thread_description_collapse else R.string.thread_description_expand),
        true, { expanded = !expanded },
    )
}

@Composable
private fun ThreadPost(work: UserWork, onOpen: (String) -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val thumbSize = 72.dp
    val demand = with(LocalDensity.current) { thumbSize.toPx().toDouble() }
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(colors.getValue("background-elevated"), RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
            .clickable(role = Role.Button) { onOpen(work.id) }.padding(spacing.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
            CommunityPersonAvatar(work.authorName, authorId = work.authorId, compact = true)
            Text(work.authorStudioName ?: work.authorName, Modifier.weight(1f), style = ArtVennDesign.type("body-small"))
            work.firstPublishedAt?.substringBefore('T')?.let { ThreadStatusText(it) }
        }
        if (work.title.isNotBlank()) Text(work.title, style = ArtVennDesign.type("card-title"))
        if (work.text.isNotBlank()) Text(work.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = ArtVennDesign.type("body"), color = colors.getValue("text-primary"))
        if (work.media.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
            work.media.take(3).forEach { item ->
                val image = ImageMedia(item.id, ResponsiveMedia(item.src, item.width.toLong(), item.height.toLong(),
                    item.renditions?.map { RenditionCandidate(it.src, it.width, it.height) }), item.placeholderColor)
                ArtVennImage(image, demand, ImageFraming.Contain, work.title, Modifier.size(thumbSize))
            }
            if (work.media.size > 3) ThreadStatusText(stringResource(R.string.thread_photo_overflow, work.media.size - 3))
        }
        ThreadStatusText(stringResource(R.string.thread_read_post))
    }
}

@Composable
private fun ThreadRetry(message: Int, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        ThreadStatusText(stringResource(message))
        FooterButton(stringResource(R.string.retry), enabled = true, onClick = onRetry)
    }
}

@Composable
private fun ThreadMore(loading: Boolean, onMore: () -> Unit) {
    FooterButton(
        stringResource(if (loading) R.string.loading else R.string.thread_more),
        enabled = !loading,
        onClick = onMore,
    )
}

@Composable
private fun ThreadHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = ArtVennDesign.type("card-title"), color = ArtVennDesign.colors.getValue("text-primary"),
        modifier = modifier.semantics { heading() },
    )
}

@Composable
private fun ThreadStatusText(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = ArtVennDesign.type("body-small"), color = ArtVennDesign.colors.getValue("text-secondary"),
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}
