package com.artvenn.app.discussion

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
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
import com.artvenn.app.messages.PrivateCommunityTextField
import com.artvenn.app.settings.SettingsAction
import com.artvenn.designsystem.ArtVennDesign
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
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
    val feed: ThreadFeed? = null,
    val feedLoading: Boolean = false,
    val failedFeedPage: Long? = null,
    val selectedId: String? = null,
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
internal class ThreadTopicModel(private val sources: ThreadSources) : ViewModel() {
    private val mutable = MutableStateFlow(ThreadPaneState(sources.identity.value.discussionReader()))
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
            sources.identity.map { it.discussionReader() }.distinctUntilChanged().collect { reader ->
                val old = mutable.value
                if (reader == old.reader) return@collect
                stopRequests()
                val sameOwner = old.reader.sameOwner(reader)
                if (!sameOwner) {
                    proposalJob?.cancel()
                    proposalCommand = null
                }
                // Unread flags and the rank anchor belong to the reader used on the first page.
                mutable.value = ThreadPaneState(
                    reader = reader,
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
        mutable.value = current.copy(selectedId = id, guestRead = read)
        loadDetail()
    }

    fun closeThread() {
        stopDetailRequests()
        mutable.value = mutable.value.copy(
            selectedId = null,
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
        if (current.posts?.items?.any { it.id == workId } == true) onOpen(workId)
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
                loadDetail()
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
        if (current.feed == null && current.failedFeedPage == null) loadFeed(1)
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
            try {
                val detail = sources.thread(current.reader, threadId)
                if (ownsDetail(current.reader, run, detailRun, threadId)) {
                    mutable.value = mutable.value.copy(detail = detail, detailLoading = false)
                    loadPosts(1)
                    markRead(current.reader, run, detailRun, detail)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!ownsDetail(current.reader, run, detailRun, threadId)) return@launch
                val issue = if ((failure as? PublicApiFailure)?.status == 404) ThreadDetailIssue.MISSING else ThreadDetailIssue.RETRY
                mutable.value = mutable.value.copy(detailLoading = false, detailIssue = issue)
            }
        }
    }

    private fun loadPosts(page: Long) {
        val current = mutable.value
        val threadId = current.selectedId ?: return
        val run = generation
        val detailRun = detailGeneration
        if (current.detail == null || current.postsLoading || !owns(current.reader, run)) return
        val previous = if (page == 1L) null else current.posts ?: return
        mutable.value = current.copy(postsLoading = true, failedPostsPage = null)
        postsJob = viewModelScope.launch {
            try {
                val result = sources.posts(current.reader, threadId, page)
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
                if ((failure as? PublicApiFailure)?.status == 404) {
                    // The thread/post collection is gone; do not retain now-inaccessible rows.
                    mutable.value = mutable.value.copy(posts = ThreadPosts(emptyList(), null), postsLoading = false)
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
        active && run == generation && reader == mutable.value.reader && sources.identity.value.discussionReader() == reader

    private fun ownsDetail(reader: DiscussionReader, run: Long, detailRun: Long, threadId: String): Boolean =
        owns(reader, run) && detailRun == detailGeneration && mutable.value.selectedId == threadId
}

@Composable
internal fun ThreadTopicPane(
    sources: Lazy<ThreadSources>,
    active: Boolean,
    padding: PaddingValues,
    onOpenWork: (String) -> Unit,
    onSignIn: () -> Unit,
    onPublishWork: ((String) -> Unit)? = null,
) {
    val factory = remember(sources) { viewModelFactory { initializer { ThreadTopicModel(sources.value) } } }
    val model: ThreadTopicModel = viewModel(key = "live-thread-topic-pane", factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val reader by sources.value.identity.collectAsStateWithLifecycle()
    val feedScroll = rememberLazyListState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsState()
    val exposed = active && lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    DisposableEffect(model, exposed) {
        model.setActive(exposed)
        onDispose { if (exposed) model.setActive(false) }
    }
    BackHandler(enabled = exposed && state.selectedId != null, onBack = model::closeThread)

    if (state.reader != reader.discussionReader()) {
        ThreadStatusText(stringResource(R.string.loading), Modifier.padding(padding))
    } else if (state.selectedId == null) {
        ThreadFeedPane(
            state, padding, feedScroll, model::openThread, model::nextFeedPage, model::retryFeed,
            onPropose = { if (state.reader.accountId == null) onSignIn() else model.openProposal() },
        )
        if (state.proposalOpen && exposed) {
            key(state.reader.accountId, state.reader.revision) {
                ThreadProposalDialog(state, model::closeProposal, model::propose)
            }
        }
    } else {
        key(state.selectedId) {
            ThreadDetailPane(
                state, padding, model::closeThread, model::retryDetail, model::nextPostsPage, model::retryPosts,
                onOpenWork = { model.openPost(it, onOpenWork) },
                onPublishWork = onPublishWork.takeIf { state.reader.confirmedAccountId != null && exposed },
            )
        }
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
    onPropose: () -> Unit,
) {
    val feed = state.feed
    LazyColumn(
        state = scroll, contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
        modifier = Modifier.fillMaxSize().testTag("thread-feed"),
    ) {
        item("propose") {
            SettingsAction(
                stringResource(R.string.thread_proposal_action),
                state.reader.accountId == null || state.reader.confirmedAccountId != null,
                onPropose,
                Modifier.fillMaxWidth(),
            )
        }
        if (feed != null) {
            items(feed.items, key = { it.id }) { thread ->
                val read = thread.unread?.not()
                    ?: (thread.id in state.guestRead).takeIf { state.reader.accountId == null }
                ThreadCard(thread, read, onOpen)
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
    }
}

@Composable
private fun ThreadProposalDialog(state: ThreadPaneState, close: () -> Unit, submit: (String, String) -> Unit) {
    val title = remember { TextFieldState() }
    val description = remember { TextFieldState() }
    val editable = !state.proposing && !state.proposalUncertain
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.thread_proposal_action), style = ArtVennDesign.type("body")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3))) {
                PrivateCommunityTextField(
                    title, stringResource(R.string.thread_proposal_title), 120, editable,
                    Modifier.fillMaxWidth(), singleLine = true,
                )
                PrivateCommunityTextField(
                    description, stringResource(R.string.thread_proposal_description), 2_000, editable, Modifier.fillMaxWidth(),
                )
                state.proposalNotice?.let { ThreadStatusText(stringResource(it)) }
            }
        },
        confirmButton = {
            SettingsAction(
                stringResource(if (state.proposalUncertain) R.string.retry else R.string.thread_proposal_submit),
                !state.proposing && state.reader.confirmedAccountId != null &&
                    (state.proposalUncertain || title.text.isNotBlank()),
                { submit(title.text.toString(), description.text.toString()) },
                color = "seal-red",
            )
        },
        dismissButton = {
            SettingsAction(stringResource(R.string.dialog_cancel), !state.proposing && !state.proposalUncertain, close)
        },
        containerColor = ArtVennDesign.colors.getValue("background-surface"),
    )
}

@Composable
private fun ThreadCard(thread: ThreadSummary, read: Boolean?, onOpen: (String) -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val label = when (read) {
        true -> stringResource(R.string.thread_read)
        false -> stringResource(R.string.thread_unread)
        null -> null
    }
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(colors.getValue("background-surface"), RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
            .clickable(role = Role.Button) { onOpen(thread.id) }
            .semantics { if (label != null) stateDescription = label }
            .testTag("thread-card-${thread.id}").padding(spacing.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
    ) {
        Text(
            thread.title, style = ArtVennDesign.type("card-title"),
            color = colors.getValue(if (read == true) "text-secondary" else "text-primary"),
        )
        if (thread.status == ThreadStatus.CLOSED) ThreadStatusText(stringResource(R.string.thread_closed))
        ThreadStatusText(stringResource(R.string.thread_post_count, thread.postCount))
    }
}

@Composable
private fun ThreadDetailPane(
    state: ThreadPaneState,
    padding: PaddingValues,
    onBack: () -> Unit,
    onRetryDetail: () -> Unit,
    onMorePosts: () -> Unit,
    onRetryPosts: () -> Unit,
    onOpenWork: (String) -> Unit,
    onPublishWork: ((String) -> Unit)?,
) {
    val detail = state.detail
    val posts = state.posts
    LazyColumn(
        contentPadding = padding,
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
        modifier = Modifier.fillMaxSize().testTag("thread-detail"),
    ) {
        item("thread-back") {
            FooterButton(stringResource(R.string.thread_back), enabled = true, onClick = onBack)
        }
        when {
            state.detailIssue == ThreadDetailIssue.MISSING ->
                item("missing") { ThreadStatusText(stringResource(R.string.thread_missing)) }
            state.detailIssue == ThreadDetailIssue.RETRY ->
                item("detail-error") { ThreadRetry(R.string.thread_unavailable, onRetryDetail) }
            detail == null -> item("detail-loading") { ThreadStatusText(stringResource(R.string.loading)) }
            else -> {
                item("thread-title") { ThreadHeading(detail.title) }
                if (detail.description.isNotBlank()) item("thread-description") { ThreadStatusText(detail.description) }
                if (detail.tags.isNotEmpty()) item("thread-tags") { ThreadStatusText(detail.tags.joinToString(" · ")) }
                if (detail.status == ThreadStatus.CLOSED) {
                    item("thread-closed") { ThreadStatusText(stringResource(R.string.thread_closed)) }
                }
                if (detail.status == ThreadStatus.OPEN && onPublishWork != null) {
                    item("publish-thread-work") {
                        FooterButton(stringResource(R.string.publishing_thread_entry), enabled = true, onClick = {
                            onPublishWork(detail.id)
                        })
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
            }
        }
    }
}

@Composable
private fun ThreadPost(work: UserWork, onOpen: (String) -> Unit) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(colors.getValue("background-surface"), RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
            .clickable(role = Role.Button) { onOpen(work.id) }
            .padding(spacing.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
    ) {
        Text(
            work.title.ifBlank { stringResource(R.string.card_untitled_work) },
            style = ArtVennDesign.type("card-title"), color = colors.getValue("text-primary"),
        )
        if (work.text.isNotBlank()) {
            Text(
                work.text, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = ArtVennDesign.type("body"), color = colors.getValue("text-primary"),
            )
        }
        ThreadStatusText(work.authorName)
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
private fun ThreadHeading(text: String) {
    Text(
        text, style = ArtVennDesign.type("card-title"), color = ArtVennDesign.colors.getValue("text-primary"),
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun ThreadStatusText(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = ArtVennDesign.type("body-small"), color = ArtVennDesign.colors.getValue("text-secondary"),
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}
