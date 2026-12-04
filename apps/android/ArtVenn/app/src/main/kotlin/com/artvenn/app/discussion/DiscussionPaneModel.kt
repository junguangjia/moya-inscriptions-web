package com.artvenn.app.discussion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.model.DiscussionComment
import com.artvenn.model.DiscussionCreateRequest
import com.artvenn.model.DiscussionPage
import com.artvenn.model.DiscussionReply
import com.artvenn.model.DiscussionReplyRequest
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.RequestIdentity
import com.artvenn.network.PublicApiFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal const val DISCUSSION_BODY_LIMIT = 1_000

internal enum class DiscussionLoadIssue { UNAVAILABLE, RETRY }
internal enum class DiscussionPublishNotice { SENT, PENDING_REVIEW, RETRY }

internal data class DiscussionPaneState(
    val reader: DiscussionReader,
    val content: DiscussionRoots? = null,
    val loadingPage: Long? = null,
    val failedPage: Long? = null,
    val loadIssue: DiscussionLoadIssue? = null,
    val draft: String = "",
    val composerRevision: Long = 0,
    val sending: Boolean = false,
    val replyingTo: DiscussionReplyTarget? = null,
    val replies: Map<String, DiscussionReplies> = emptyMap(),
    val publishNotice: DiscussionPublishNotice? = null,
) {
    override fun toString(): String = "DiscussionPaneState"
}

internal data class DiscussionReplyTarget(val rootId: String, val authorName: String) {
    override fun toString(): String = "DiscussionReplyTarget"
}

internal data class DiscussionReplies(
    val items: List<DiscussionReply> = emptyList(),
    val nextPage: Long? = 1,
    val loaded: Boolean = false,
    val loading: Boolean = false,
    val failed: Boolean = false,
) {
    override fun toString(): String = "DiscussionReplies"
}

internal data class DiscussionRoots(
    val hot: List<DiscussionComment>,
    val latest: List<DiscussionComment>,
    val nextPage: Long?,
) {
    fun append(page: DiscussionPage): DiscussionRoots = copy(
        latest = mergeLatest(hot, latest + page.items),
        nextPage = page.nextDiscussionPage(),
    )

    override fun toString(): String = "DiscussionRoots"

    companion object {
        fun first(page: DiscussionPage): DiscussionRoots {
            val hot = page.hot.distinctBy(DiscussionComment::id)
            return DiscussionRoots(hot, mergeLatest(hot, page.items), page.nextDiscussionPage())
        }

        private fun mergeLatest(hot: List<DiscussionComment>, latest: List<DiscussionComment>): List<DiscussionComment> {
            val pinned = hot.mapTo(HashSet(), DiscussionComment::id)
            return latest.distinctBy(DiscussionComment::id).filterNot { it.id in pinned }
        }
    }
}

private fun DiscussionPage.nextDiscussionPage(): Long? = if (page < totalPages) page + 1 else null

/** One Detail's discussion. Private state survives rotation in its ViewModelStore, never in a Bundle. */
internal class DiscussionPaneModel(
    private val sources: DiscussionSources,
    private val target: DiscussionTarget,
    scope: CoroutineScope? = null,
    private val newRequestId: () -> String = RequestIdentity::next,
) : ViewModel() {
    private val work = scope ?: viewModelScope
    val identity: StateFlow<com.artvenn.reading.account.IdentityState> get() = sources.identity
    private val mutable = MutableStateFlow(DiscussionPaneState(sources.identity.value.discussionReader()))
    val state: StateFlow<DiscussionPaneState> = mutable.asStateFlow()
    private var generation = 0L
    private var readerJob: Job? = null
    private var sendJob: Job? = null
    private val replyJobs = mutableMapOf<String, Job>()
    private var requestId: String? = null

    init {
        work.launch { watchReader() }
    }

    private suspend fun watchReader() {
        sources.identity.map { it.discussionReader() }.distinctUntilChanged().collect { reader ->
            val old = mutable.value
            generation += 1
            readerJob?.cancel()
            sendJob?.cancel()
            clearReplyJobs()
            val sameOwner = old.reader.sameOwner(reader)
            if (!sameOwner) requestId = null
            mutable.value = DiscussionPaneState(
                reader,
                draft = old.draft.takeIf { sameOwner }.orEmpty(),
                composerRevision = old.composerRevision + 1,
                replyingTo = old.replyingTo.takeIf { sameOwner },
            )
            loadPage(1)
        }
    }

    fun loadMore(origin: DiscussionReader) {
        val current = mutable.value
        if (current.reader != origin || current.failedPage != null) return
        current.content?.nextPage?.let(::loadPage)
    }

    fun retryPage(origin: DiscussionReader) {
        val current = mutable.value
        if (current.reader == origin) current.failedPage?.let(::loadPage)
    }

    fun edit(origin: DiscussionReader, revision: Long, text: String) {
        val current = mutable.value
        if (!ownsComposer(origin, revision) || current.sending || text == current.draft || text.length > DISCUSSION_BODY_LIMIT) return
        if (text.normalizedDiscussionBody() != current.draft.normalizedDiscussionBody()) requestId = null
        mutable.value = current.copy(draft = text, publishNotice = null)
    }

    fun replyTo(origin: DiscussionReader, comment: DiscussionComment) {
        val current = mutable.value
        if (!owns(origin, generation) || current.sending || origin.confirmedAccountId == null) return
        if (current.replyingTo?.rootId == comment.id) return
        requestId = null
        mutable.value = current.copy(
            replyingTo = DiscussionReplyTarget(comment.id, comment.author.displayName),
            composerRevision = current.composerRevision + 1,
            publishNotice = null,
        )
    }

    fun cancelReply(origin: DiscussionReader, revision: Long) {
        val current = mutable.value
        if (!ownsComposer(origin, revision) || current.sending || current.replyingTo == null) return
        requestId = null
        mutable.value = current.copy(replyingTo = null, composerRevision = current.composerRevision + 1)
    }

    fun loadReplies(origin: DiscussionReader, rootId: String, refresh: Boolean = false) {
        val current = mutable.value
        val run = generation
        if (!owns(origin, run) || current.content == null) return
        val previous = current.replies[rootId] ?: DiscussionReplies()
        if (previous.loading && !refresh) return
        val page = if (refresh) 1L else previous.nextPage ?: return
        val starting = if (refresh) DiscussionReplies() else previous
        replyJobs.remove(rootId)?.cancel()
        mutable.value = current.copy(replies = current.replies + (rootId to starting.copy(loading = true, failed = false)))
        replyJobs[rootId] = work.launch {
            try {
                val result = sources.readReplies(target, rootId, current.reader, page)
                if (!isActive || !owns(origin, run)) return@launch
                val replies = DiscussionReplies(
                    items = (starting.items + result.items).distinctBy(DiscussionReply::id),
                    nextPage = if (page < result.totalPages) page + 1 else null,
                    loaded = true,
                )
                mutable.value = mutable.value.copy(replies = mutable.value.replies + (rootId to replies))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                if (isActive && owns(origin, run)) {
                    val status = (error as? PublicApiFailure)?.status
                    val state = if (status == 401 || status == 403 || status == 404) {
                        DiscussionReplies(nextPage = null, loaded = true)
                    } else {
                        starting.copy(failed = true)
                    }
                    mutable.value = mutable.value.copy(replies = mutable.value.replies + (rootId to state))
                }
            }
        }
    }

    fun send(origin: DiscussionReader, revision: Long, draft: String) {
        val current = mutable.value
        val run = generation
        val text = draft.normalizedDiscussionBody()
        if (
            !ownsComposer(origin, revision) || origin.confirmedAccountId == null ||
            current.content == null || current.loadingPage != null || current.sending ||
            text.isEmpty() || draft.length > DISCUSSION_BODY_LIMIT
        ) return
        if (text != current.draft.normalizedDiscussionBody()) requestId = null
        val id = requestId ?: newRequestId().also { requestId = it }
        val reply = current.replyingTo
        mutable.value = current.copy(draft = draft, sending = true, publishNotice = null)
        sendJob = work.launch {
            try {
                val result = if (reply == null) {
                    sources.submit(target, current.reader, DiscussionCreateRequest(text = text, requestId = id))
                } else {
                    sources.submitReply(target, reply.rootId, current.reader, DiscussionReplyRequest(text = text, requestId = id))
                }
                if (!owns(current.reader, run)) return@launch
                requestId = null
                val notice = if (result.awaitingApproval) DiscussionPublishNotice.PENDING_REVIEW else DiscussionPublishNotice.SENT
                mutable.value = mutable.value.copy(
                    draft = "",
                    composerRevision = revision + 1,
                    sending = false,
                    publishNotice = notice,
                    replyingTo = null,
                )
                if (!result.awaitingApproval) {
                    if (reply == null) loadPage(1) else loadReplies(origin, reply.rootId, refresh = true)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                if (owns(current.reader, run)) {
                    mutable.value = mutable.value.copy(sending = false, publishNotice = DiscussionPublishNotice.RETRY)
                }
            }
        }
    }

    private fun loadPage(page: Long) {
        val current = mutable.value
        val run = generation
        if (!owns(current.reader, run) || current.loadingPage != null || current.sending) return
        val pinned = if (page == 1L) {
            null
        } else {
            current.content?.hot?.map(DiscussionComment::id) ?: return
        }
        if (page == 1L) clearReplyJobs()
        mutable.value = current.copy(
            loadingPage = page,
            failedPage = null,
            loadIssue = null,
            replies = if (page == 1L) emptyMap() else current.replies,
        )
        readerJob = work.launch {
            try {
                val answer = sources.read(target, current.reader, page, pinned)
                if (!owns(current.reader, run)) return@launch
                val roots = if (page == 1L) DiscussionRoots.first(answer) else checkNotNull(current.content).append(answer)
                mutable.value = mutable.value.copy(content = roots, loadingPage = null)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                if (!owns(current.reader, run)) return@launch
                val status = (error as? PublicApiFailure)?.status
                val next = mutable.value
                mutable.value = if (status == 404) {
                    clearReplyJobs()
                    next.copy(content = null, loadingPage = null, loadIssue = DiscussionLoadIssue.UNAVAILABLE, replies = emptyMap())
                } else if (status == 401 || status == 403) {
                    clearReplyJobs()
                    next.copy(content = null, loadingPage = null, failedPage = 1, loadIssue = DiscussionLoadIssue.RETRY, replies = emptyMap())
                } else {
                    next.copy(loadingPage = null, failedPage = page, loadIssue = DiscussionLoadIssue.RETRY)
                }
            }
        }
    }

    private fun clearReplyJobs() {
        replyJobs.values.forEach { it.cancel() }
        replyJobs.clear()
    }

    private fun ownsComposer(reader: DiscussionReader, revision: Long): Boolean =
        owns(reader, generation) && mutable.value.composerRevision == revision

    private fun owns(reader: DiscussionReader, run: Long): Boolean =
        run == generation && mutable.value.reader == reader && sources.identity.value.discussionReader() == reader
}

internal fun String.normalizedDiscussionBody(): String =
    replace("\r\n", "\n").replace('\r', '\n').trim {
        it in '\t'..'\r' || it.category == CharCategory.SPACE_SEPARATOR || it in '\u2028'..'\u2029' || it == '\ufeff'
    }
