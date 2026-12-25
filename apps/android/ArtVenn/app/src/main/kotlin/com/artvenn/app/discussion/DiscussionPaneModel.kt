package com.artvenn.app.discussion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.messages.DraftWrite
import com.artvenn.app.shell.DiscussionJump
import com.artvenn.model.CommentLikeUpdate
import com.artvenn.model.CommentImageInput
import com.artvenn.model.MentionReference
import com.artvenn.app.feedback.StandardAttachmentUse
import com.artvenn.model.DiscussionComment
import com.artvenn.model.DiscussionCreateRequest
import com.artvenn.model.DiscussionPage
import com.artvenn.model.DiscussionReply
import com.artvenn.model.DiscussionReplyRequest
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.PublicUserProfile
import com.artvenn.model.RequestIdentity
import com.artvenn.network.PublicApiFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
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
internal enum class DiscussionPublishNotice { SENT, PENDING_REVIEW, RETRY, UNCONFIRMED }

internal data class DiscussionPaneState(
    val reader: DiscussionReader,
    val content: DiscussionRoots? = null,
    val loadingPage: Long? = null,
    val failedPage: Long? = null,
    val loadIssue: DiscussionLoadIssue? = null,
    val draft: String = "",
    val draftMentions: List<MentionReference> = emptyList(),
    val composerRevision: Long = 0,
    val inputStatus: InputStatus = InputStatus.Ready,
    val restoredReply: Boolean = false,
    val sending: Boolean = false,
    val replyingTo: DiscussionReplyTarget? = null,
    val replies: Map<String, DiscussionReplies> = emptyMap(),
    val publishNotice: DiscussionPublishNotice? = null,
    val highlight: DiscussionHighlight? = null,
    val publishedReveal: DiscussionHighlight? = null,
    val jumpFailed: Boolean = false,
    val changingComment: Boolean = false,
    val changeFailed: Boolean = false,
    val attachmentSendPending: Boolean = false,
    val attachmentReceipt: Long = 0L,
) {
    val unavailableReply: Boolean get() = replyingTo?.authorName?.isEmpty() == true

    override fun toString(): String = "DiscussionPaneState"
}

/** While a same-account recheck runs, keep unsaved edits out of the published state. */
private class PausedInput(state: DiscussionPaneState) {
    val draft = state.draft
    val mentions = state.draftMentions
    val reply = state.replyingTo
    val restoredReply = state.restoredReply
    val unconfirmed = state.publishNotice == DiscussionPublishNotice.UNCONFIRMED
}

private class PendingImageComment(
    val text: String,
    val id: String,
    val reply: DiscussionReplyTarget?,
    val images: List<CommentImageInput>,
    val mentions: List<MentionReference>,
    val revealPublished: Boolean,
)

private data class DiscussionEdit(
    val rootId: String,
    val commentId: String,
    val key: String,
    val like: Boolean?,
    val acknowledged: Boolean = false,
)

internal data class DiscussionHighlight(val rootId: String, val commentId: String)

internal data class DiscussionReplyTarget(val rootId: String, val authorName: String, val replyId: String? = null) {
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
    val visibleTotal: Long? = null,
    val loadedPage: Long = 1,
) {
    fun append(page: DiscussionPage): DiscussionRoots = copy(
        latest = mergeLatest(hot, latest + page.items),
        nextPage = page.nextDiscussionPage(),
        visibleTotal = page.visibleTotal,
        loadedPage = page.page,
    )

    override fun toString(): String = "DiscussionRoots"

    companion object {
        fun first(page: DiscussionPage): DiscussionRoots {
            val hot = page.hot.distinctBy(DiscussionComment::id)
            return DiscussionRoots(hot, mergeLatest(hot, page.items), page.nextDiscussionPage(), page.visibleTotal, page.page)
        }

        private fun mergeLatest(hot: List<DiscussionComment>, latest: List<DiscussionComment>): List<DiscussionComment> {
            val pinned = hot.mapTo(HashSet(), DiscussionComment::id)
            return latest.distinctBy(DiscussionComment::id).filterNot { it.id in pinned }
        }
    }
}

private fun DiscussionPage.nextDiscussionPage(): Long? = if (page < totalPages) page + 1 else null

/** A validated root/reply page, transferred once from the inbox to the matching reader. */
internal class LocatedDiscussion(
    val target: DiscussionTarget,
    val reader: DiscussionReader,
    val roots: DiscussionRoots,
    val replies: Map<String, DiscussionReplies>,
    val highlight: DiscussionHighlight,
)

internal class UnavailableDiscussionTarget : Exception()

internal suspend fun DiscussionSources.resolveDiscussion(
    target: DiscussionTarget,
    reader: DiscussionReader,
    commentId: String,
    first: DiscussionPage,
): LocatedDiscussion {
    fun requireReader() {
        check(reader.confirmedAccountId != null && identity.value.discussionReader() == reader)
    }
    requireReader()
    val pinned = first.hot.map(DiscussionComment::id)
    val location = locate(target, commentId, reader, pinned)
    requireReader()
    val roots = if (location.page == 1L || location.rootId in pinned) {
        DiscussionRoots.first(first)
    } else {
        val page = read(target, reader, location.page, pinned)
        requireReader()
        DiscussionRoots.first(page.copy(hot = first.hot))
    }
    val root = (roots.hot + roots.latest).firstOrNull { it.id == location.rootId && it.target == target }
        ?: throw UnavailableDiscussionTarget()
    val replies = if (root.id == commentId) {
        if (root.deleted) throw UnavailableDiscussionTarget()
        emptyMap()
    } else {
        val page = readReplies(target, root.id, reader, location.replyPage)
        requireReader()
        if (page.items.none { it.id == commentId && !it.deleted }) throw UnavailableDiscussionTarget()
        mapOf(root.id to DiscussionReplies(
            items = page.items,
            nextPage = if (page.page < page.totalPages) page.page + 1 else null,
            loaded = true,
        ))
    }
    return LocatedDiscussion(target, reader, roots, replies, DiscussionHighlight(root.id, commentId))
}

/** One Detail's discussion. Private state survives rotation in its ViewModelStore, never in a Bundle. */
internal class DiscussionPaneModel(
    private val sources: DiscussionSources,
    private val target: DiscussionTarget,
    scope: CoroutineScope? = null,
    private val newRequestId: () -> String = RequestIdentity::next,
    private val jump: DiscussionJump? = null,
) : ViewModel() {
    private val work = scope ?: viewModelScope
    val identity: StateFlow<com.artvenn.reading.account.IdentityState> get() = sources.identity
    private val mutable = MutableStateFlow(DiscussionPaneState(sources.identity.value.discussionReader()))
    val state: StateFlow<DiscussionPaneState> = mutable.asStateFlow()
    private var generation = 0L
    private var readerJob: Job? = null
    private var sendJob: Job? = null
    private var editJob: Job? = null
    private var pendingEdit: DiscussionEdit? = null
    private val replyJobs = mutableMapOf<String, Job>()
    private var requestId: String? = null
    private var pendingImages: PendingImageComment? = null
    private var observationMarked = false
    private var editor: DiscussionDraftStore.Editor? = null
    private var restoring: Job? = null
    private var pendingSave: Deferred<DraftWrite>? = null
    private var pausedInput: PausedInput? = null

    init {
        work.launch { watchReader() }
    }

    private suspend fun watchReader() {
        sources.identity.map { it.discussionReader() }.distinctUntilChanged().collect { reader ->
            val old = mutable.value
            generation += 1
            readerJob?.cancel()
            restoring?.cancel()
            restoring = null
            sendJob?.cancel()
            editJob?.cancel()
            clearReplyJobs()
            val sameOwner = old.reader.sameOwner(reader)
            if (!sameOwner) {
                requestId = null
                pendingImages = null
                pendingEdit = null
                editor = null
                pendingSave = null
            }
            val previous = if (sameOwner) pausedInput ?: PausedInput(old) else null
            val shown = previous.takeIf { reader.confirmedAccountId != null }
            pausedInput = previous.takeIf { reader.accountId != null && reader.confirmedAccountId == null }
            mutable.value = DiscussionPaneState(
                reader,
                draft = shown?.draft.orEmpty(),
                draftMentions = shown?.mentions.orEmpty(),
                composerRevision = old.composerRevision + 1,
                inputStatus = when {
                    editor != null -> old.inputStatus
                    sources.drafts != null && reader.confirmedAccountId != null -> InputStatus.Loading
                    else -> InputStatus.Ready
                },
                restoredReply = shown?.restoredReply == true,
                replyingTo = shown?.reply,
                publishNotice = if (shown?.unconfirmed == true) DiscussionPublishNotice.UNCONFIRMED else null,
                changeFailed = sameOwner && pendingEdit != null,
                attachmentSendPending = sameOwner && pendingImages != null,
                attachmentReceipt = old.attachmentReceipt,
            )
            val requested = jump
            if (requested == null) {
                loadPage(1)
            } else if (reader.accountId != requested.accountId || reader.revision != requested.revision) {
                // A notification captured by one account cannot be replayed under another one.
                requested.takeLocation()
                mutable.value = mutable.value.copy(jumpFailed = true)
                loadPage(1)
            } else if (reader.confirmedAccountId != null) {
                loadJump(reader, requested)
            }
        }
    }

    // Never persist a server-supplied display name. A missing parent may be on a later page
    // or no longer visible. Keep the binding, and require the reader to load or cancel it.
    private fun DiscussionPaneState.resolveReply(): DiscussionPaneState {
        val reply = replyingTo ?: return this
        val root = content?.let { (it.hot + it.latest).firstOrNull { row ->
            row.id == reply.rootId && row.target == target && !row.deleted
        } }
        val author = if (reply.replyId == null) root?.author else root?.let {
            val shown = replies[it.id]?.takeIf { page -> page.loaded }?.items ?: it.replies
            shown.firstOrNull { row -> row.id == reply.replyId && !row.deleted }?.author
        }
        return copy(replyingTo = reply.copy(authorName = author?.displayName.orEmpty()))
    }

    private fun restoreInput() {
        val store = sources.drafts ?: return
        val state = mutable.value
        val account = state.reader.confirmedAccountId ?: return
        if (state.content == null || restoring?.isActive == true) return
        if (editor != null) {
            mutable.value = state.resolveReply()
            return
        }
        val run = generation
        mutable.value = state.copy(inputStatus = InputStatus.Loading)
        restoring = work.launch {
            val handle = store.Editor(account, target)
            val record = handle.open()
            val latest = mutable.value
            if (!owns(state.reader, run) || latest.content == null) return@launch
            if (record == null) {
                mutable.value = latest.copy(inputStatus = InputStatus.Unreadable)
                return@launch
            }
            editor = handle
            requestId = record.requestId
            mutable.value = latest.copy(
                draft = record.text,
                draftMentions = record.mentions,
                replyingTo = record.rootId?.let { DiscussionReplyTarget(it, "", record.replyId) },
                restoredReply = record.rootId != null,
                publishNotice = if (record.requestId == null) null else DiscussionPublishNotice.UNCONFIRMED,
                composerRevision = latest.composerRevision + 1,
                inputStatus = InputStatus.Ready,
            ).resolveReply()
        }
    }

    /** Keystrokes settle in the store; every other save, including a cleared field, is written at once. */
    private fun saveInput(settle: Boolean = false): Deferred<DraftWrite>? {
        val handle = editor ?: return null
        val state = mutable.value
        val owner = state.reader
        if (owner.confirmedAccountId == null || !owns(owner, generation)) return null
        val input = DiscussionInput(
            state.draft, remapDiscussionMentions(state.draftMentions, emptyList(), state.draft).take(DISCUSSION_MENTION_LIMIT),
            state.replyingTo?.rootId, state.replyingTo?.replyId,
            requestId?.takeIf { pendingImages == null && RequestIdentity.isValid(it) },
        )
        val saved = handle.save(input, settle) { owner.sameOwner(sources.identity.value.discussionReader()) }
        pendingSave = saved
        mutable.value = state.copy(inputStatus = InputStatus.Saving)
        work.launch {
            val status = when (saved.await()) {
                DraftWrite.Saved -> InputStatus.Ready
                DraftWrite.Warning -> InputStatus.Warning
                DraftWrite.Full -> InputStatus.Full
                DraftWrite.Failed -> InputStatus.Failed
                DraftWrite.Conflict -> InputStatus.Conflict
            }
            if (editor === handle && (pendingSave === saved || status == InputStatus.Conflict)) {
                pendingSave = null
                mutable.value = mutable.value.copy(inputStatus = status)
                // Never write over the newer copy: drop this stale editor and open the stored draft.
                if (status == InputStatus.Conflict) {
                    editor = null
                    restoreInput()
                }
            }
        }
        return saved
    }

    /**
     * 舍弃无法读取的草稿, after the reader confirmed: deletes only an unreadable stored draft of this
     * target, then opens the input again (empty once the file is gone).
     */
    fun discardUnreadableDraft() {
        val store = sources.drafts ?: return
        val state = mutable.value
        val account = state.reader.confirmedAccountId ?: return
        if (!owns(state.reader, generation) || state.inputStatus != InputStatus.Unreadable || state.sending ||
            editor != null || restoring?.isActive == true
        ) return
        val run = generation
        mutable.value = state.copy(inputStatus = InputStatus.Loading)
        restoring = work.launch {
            store.discardUnreadable(account, target)
            if (!owns(state.reader, run)) return@launch
            restoring = null
            restoreInput()
        }
    }

    fun retryDraft() {
        val state = mutable.value
        if (state.reader.confirmedAccountId == null || !owns(state.reader, generation) || state.sending) return
        when (state.inputStatus) {
            InputStatus.Unreadable, InputStatus.Conflict -> restoreInput()
            InputStatus.Failed, InputStatus.Full -> saveInput()
            else -> Unit
        }
    }

    fun hasUnmarkedObservation(): Boolean = !observationMarked

    fun observationMarked() {
        observationMarked = true
    }

    fun canRetryJump(origin: DiscussionReader): Boolean =
        jump != null && origin.confirmedAccountId == jump.accountId && origin.revision == jump.revision

    fun retryJump(origin: DiscussionReader) {
        val requested = jump ?: return
        if (canRetryJump(origin)) loadJump(origin, requested)
    }

    private fun loadJump(origin: DiscussionReader, requested: DiscussionJump) {
        val run = generation
        if (!owns(origin, run) || mutable.value.loadingPage != null) return
        mutable.value = mutable.value.copy(loadingPage = 1, jumpFailed = false, loadIssue = null, failedPage = null)
        readerJob = work.launch {
            var first: DiscussionPage? = null
            try {
                val prepared = requested.takeLocation()?.takeIf {
                    it.reader == origin && it.target == target && it.highlight.commentId == requested.commentId
                }
                val location = prepared ?: kotlin.run {
                    val page = sources.read(target, origin, 1, null)
                    first = page
                    sources.resolveDiscussion(target, origin, requested.commentId, page)
                }
                if (!owns(origin, run)) return@launch
                mutable.value = mutable.value.copy(
                    content = location.roots, loadingPage = null, replies = location.replies, highlight = location.highlight,
                )
                restoreInput()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!owns(origin, run)) return@launch
                // A failed locate can still show the already read first page. A failed first read
                // must wait for an explicit retry. Never replay a denied account's cached page.
                val denied = (failure as? PublicApiFailure)?.status in setOf(401, 403, 410)
                val fallback = first?.takeUnless { denied }?.let { DiscussionRoots.first(it) }
                mutable.value = mutable.value.copy(
                    content = fallback, loadingPage = null, jumpFailed = true, highlight = null, replies = emptyMap(),
                    loadIssue = if (fallback == null) DiscussionLoadIssue.UNAVAILABLE else null,
                )
                if (fallback != null) restoreInput()
            }
        }
    }

    fun changeComment(origin: DiscussionReader, rootId: String, id: String, delete: Boolean) {
        val state = mutable.value
        if (!owns(origin, generation) || origin.confirmedAccountId == null ||
            state.changingComment || state.sending || state.attachmentSendPending || pendingEdit != null
        ) return
        val root = state.content?.let { (it.hot + it.latest).firstOrNull { row -> row.id == rootId } } ?: return
        val reply = if (id == rootId) null else {
            (state.replies[rootId]?.items.orEmpty() + root.replies).firstOrNull { it.id == id } ?: return
        }
        val author = reply?.author ?: root.author
        val deleted = reply?.deleted ?: root.deleted
        val liked = reply?.liked ?: root.liked
        if (deleted || (delete && author.id != origin.confirmedAccountId)) return
        val action = DiscussionEdit(rootId, id, newRequestId(), like = if (delete) null else !liked)
        pendingEdit = action
        applyCommentEdit(origin, action)
    }

    fun retryCommentChange(origin: DiscussionReader) {
        val action = pendingEdit ?: return
        if (mutable.value.changeFailed && !mutable.value.sending) applyCommentEdit(origin, action)
    }

    private fun applyCommentEdit(origin: DiscussionReader, action: DiscussionEdit) {
        val run = generation
        if (!owns(origin, run) || origin.confirmedAccountId == null || mutable.value.changingComment) return
        mutable.value = mutable.value.copy(changingComment = true, changeFailed = false)
        editJob = work.launch {
            try {
                val like = action.like
                val deletesBranch = like == null
                if (!action.acknowledged) {
                    if (like == null) {
                        sources.deleteBranch(reader = origin, commentId = action.commentId, key = action.key)
                    } else {
                        sources.setLike(origin, action.commentId, CommentLikeUpdate(action.key, like))
                    }
                    if (!owns(origin, run)) return@launch
                    pendingEdit = action.copy(acknowledged = true)
                }
                val current = mutable.value
                val oldRoots = current.content
                if (oldRoots != null) {
                    val pinned = oldRoots.hot.map(DiscussionComment::id)
                    val position = locateOrAbsent(origin, action.rootId, pinned)
                    val page = (position?.page ?: 1L.takeIf { deletesBranch })?.let {
                        sources.read(target, origin, it, if (it == 1L) null else pinned)
                    }
                    val root = page?.let { (it.hot + it.items).firstOrNull { row -> row.id == action.rootId } }
                    val replyTarget = current.replyingTo?.takeIf { deletesBranch && it.rootId == action.rootId }
                    val targetReplyId = replyTarget?.replyId
                    val replyTargetRemoved = replyTarget != null && (root == null || targetReplyId == action.commentId ||
                        (targetReplyId != null && locateOrAbsent(origin, targetReplyId, pinned) == null))
                    val existingReplies = current.replies[action.rootId]
                    val refreshedReplies = if (deletesBranch || root == null || existingReplies?.loaded != true || action.rootId == action.commentId) {
                        null
                    } else {
                        val replyLocation = locateOrAbsent(origin, action.commentId, pinned)
                        val reply = replyLocation?.let {
                            sources.readReplies(target, root.id, origin, it.replyPage).items.firstOrNull { row -> row.id == action.commentId }
                        }
                        existingReplies.copy(items = existingReplies.items.mapNotNull { if (it.id == action.commentId) reply else it })
                    }
                    if (!owns(origin, run)) return@launch
                    // A cached page may contain descendants of the deleted reply.
                    if (deletesBranch) replyJobs.remove(action.rootId)?.cancel()
                    val now = mutable.value
                    val available = now.content ?: oldRoots
                    val replies = if (refreshedReplies == null) now.replies - action.rootId
                        else now.replies + (action.rootId to refreshedReplies)
                    val clearReplyTarget = replyTargetRemoved && now.replyingTo == replyTarget
                    if (clearReplyTarget) requestId = null
                    mutable.value = now.copy(
                        content = available.copy(
                            hot = available.hot.mapNotNull { if (it.id == action.rootId) root else it },
                            latest = available.latest.mapNotNull { if (it.id == action.rootId) root else it },
                            visibleTotal = page?.visibleTotal ?: available.visibleTotal,
                        ),
                        replies = replies,
                        // A deleted parent cannot silently turn unsent text into a root post.
                        replyingTo = if (!clearReplyTarget) now.replyingTo else
                            now.replyingTo?.copy(authorName = "")?.takeIf { now.draft.isNotBlank() },
                        restoredReply = if (clearReplyTarget) now.draft.isNotBlank() else now.restoredReply,
                        composerRevision = if (clearReplyTarget) now.composerRevision + 1 else now.composerRevision,
                    )
                    if (clearReplyTarget) saveInput()
                }
                pendingEdit = null
                mutable.value = mutable.value.copy(changingComment = false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (!owns(origin, run)) return@launch
                val status = (failure as? PublicApiFailure)?.status
                val canRetry = pendingEdit?.acknowledged == true || status == null || status == 408 || status == 429 || status >= 500
                if (!canRetry) pendingEdit = null
                mutable.value = mutable.value.copy(changingComment = false, changeFailed = true)
            }
        }
    }

    private suspend fun locateOrAbsent(reader: DiscussionReader, id: String, pinned: List<String>) =
        try {
            sources.locate(target, id, reader, pinned)
        } catch (failure: PublicApiFailure) {
            if (failure.status == 404) null else throw failure
        }

    fun canRetryCommentChange(): Boolean = pendingEdit != null

    fun loadMore(origin: DiscussionReader) {
        val current = mutable.value
        if (current.reader != origin || current.failedPage != null) return
        current.content?.nextPage?.let(::loadPage)
    }

    fun retryPage(origin: DiscussionReader) {
        val current = mutable.value
        if (current.reader == origin) current.failedPage?.let(::loadPage)
    }

    suspend fun lookupMentions(origin: DiscussionReader, revision: Long, query: String): List<PublicUserProfile> {
        check(origin.confirmedAccountId != null && ownsComposer(origin, revision))
        val matches = sources.lookupMentions(origin, query)
        check(ownsComposer(origin, revision))
        return matches
    }

    fun edit(origin: DiscussionReader, revision: Long, text: String, mentions: List<MentionReference> = emptyList()) {
        val current = mutable.value
        if (!ownsComposer(origin, revision) || current.sending || current.attachmentSendPending || text.length > DISCUSSION_BODY_LIMIT) return
        if (origin.confirmedAccountId == null || current.inputStatus.blocked) return
        if (text == current.draft && mentions == current.draftMentions) return
        if (text.normalizedDiscussionBody() != current.draft.normalizedDiscussionBody() ||
            normalizeDiscussionMentions(text, mentions) != normalizeDiscussionMentions(current.draft, current.draftMentions)
        ) requestId = null
        mutable.value = current.copy(draft = text, draftMentions = mentions, publishNotice = null)
        saveInput(settle = text.isNotEmpty())
    }

    /** Leaving writes a settling keystroke save now instead of after the pause. */
    fun flushInput() {
        editor?.flush()
    }

    fun replyTo(origin: DiscussionReader, comment: DiscussionComment) {
        if (!comment.deleted) setReplyTarget(origin, DiscussionReplyTarget(comment.id, comment.author.displayName))
    }

    fun replyTo(origin: DiscussionReader, rootId: String, reply: DiscussionReply) {
        if (!reply.deleted) setReplyTarget(origin, DiscussionReplyTarget(rootId, reply.author.displayName, reply.id))
    }

    private fun setReplyTarget(origin: DiscussionReader, target: DiscussionReplyTarget) {
        val current = mutable.value
        if (!owns(origin, generation) || current.sending || current.changingComment ||
            current.attachmentSendPending || origin.confirmedAccountId == null
        ) return
        if (current.inputStatus.blocked || current.replyingTo == target) return
        requestId = null
        mutable.value = current.copy(
            replyingTo = target, restoredReply = false,
            composerRevision = current.composerRevision + 1,
            publishNotice = null,
        )
        if (current.draft.isNotEmpty()) saveInput()
    }

    fun cancelReply(origin: DiscussionReader, revision: Long) {
        val current = mutable.value
        if (!ownsComposer(origin, revision) || current.sending || current.attachmentSendPending || current.replyingTo == null) return
        requestId = null
        mutable.value = current.copy(
            replyingTo = null, composerRevision = current.composerRevision + 1,
            restoredReply = false, publishNotice = null,
        )
        if (current.draft.isNotEmpty()) saveInput()
    }

    fun loadReplies(origin: DiscussionReader, rootId: String) = loadReplies(origin, rootId, refresh = false)

    private fun loadReplies(
        origin: DiscussionReader,
        rootId: String,
        refresh: Boolean,
        reveal: DiscussionHighlight? = null,
    ) {
        val current = mutable.value
        val run = generation
        if (!owns(origin, run) || current.content == null) return
        val previous = current.replies[rootId] ?: DiscussionReplies()
        if (previous.loading && !refresh) return
        val page = if (refresh) 1L else previous.nextPage ?: return
        val starting = if (refresh && reveal == null) DiscussionReplies() else previous
        replyJobs.remove(rootId)?.cancel()
        mutable.value = current.copy(replies = current.replies + (rootId to starting.copy(loading = true, failed = false)))
        replyJobs[rootId] = work.launch {
            try {
                var result = sources.readReplies(target, rootId, current.reader, page)
                if (!isActive || !owns(origin, run)) return@launch
                val items = if (reveal != null) {
                    val replies = result.items.toMutableList()
                    if (replies.none { it.id == reveal.commentId } && result.totalPages > 1L) {
                        val pinned = current.content.hot.map(DiscussionComment::id)
                        val location = locateOrAbsent(origin, reveal.commentId, pinned)
                        if (!isActive || !owns(origin, run)) return@launch
                        if (location?.rootId == rootId) {
                            // Replies are oldest first. Retain every preceding page when revealing a new reply.
                            for (next in 2L..minOf(location.replyPage, result.totalPages)) {
                                result = sources.readReplies(target, rootId, origin, next)
                                if (!isActive || !owns(origin, run)) return@launch
                                replies.addAll(result.items)
                            }
                        }
                    }
                    replies
                } else starting.items + result.items
                val replies = DiscussionReplies(
                    items = items.distinctBy(DiscussionReply::id),
                    nextPage = if (result.page < result.totalPages) result.page + 1 else null,
                    loaded = true,
                )
                val latest = mutable.value
                val shouldReveal = reveal != null && latest.composerRevision == current.composerRevision && !latest.sending &&
                    replies.items.any { it.id == reveal.commentId }
                mutable.value = latest.copy(
                    replies = latest.replies + (rootId to replies),
                    publishedReveal = if (shouldReveal) reveal else latest.publishedReveal,
                ).resolveReply()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                if (isActive && owns(origin, run)) {
                    val status = (error as? PublicApiFailure)?.status
                    val state = if (status in setOf(401, 403, 404, 410)) {
                        DiscussionReplies(nextPage = null, loaded = true)
                    } else {
                        starting.copy(failed = true)
                    }
                    mutable.value = mutable.value.copy(replies = mutable.value.replies + (rootId to state)).resolveReply()
                }
            }
        }
    }

    fun send(
        origin: DiscussionReader,
        revision: Long,
        draft: String,
        mentions: List<MentionReference> = emptyList(),
        imageIds: List<String> = emptyList(),
        revealPublished: Boolean = false,
    ) {
        val current = mutable.value
        val run = generation
        if (!ownsComposer(origin, revision) || origin.confirmedAccountId == null ||
            current.content == null || current.loadingPage != null || current.sending || current.changingComment
        ) return

        if (current.inputStatus.blocked || current.unavailableReply) return
        val prepared = pendingImages
        val text = prepared?.text ?: draft.normalizedDiscussionBody()
        val images = prepared?.images ?: commentEndImages(text, imageIds) ?: return
        if (text.isEmpty() && images.isEmpty()) return
        if (prepared == null && draft.length > DISCUSSION_BODY_LIMIT) return
        val references = prepared?.mentions ?: normalizeDiscussionMentions(draft, mentions)
        if (prepared == null && (images.isNotEmpty() || text != current.draft.normalizedDiscussionBody() ||
                references != normalizeDiscussionMentions(current.draft, current.draftMentions))
        ) requestId = null
        val priorId = requestId
        val id = prepared?.id ?: requestId ?: newRequestId().also { requestId = it }
        val reply = if (prepared != null) prepared.reply else current.replyingTo
        if (images.isNotEmpty() && prepared == null) {
            pendingImages = PendingImageComment(text, id, reply, images, references, revealPublished)
        }
        mutable.value = current.copy(
            draft = if (prepared == null) draft else current.draft,
            draftMentions = if (prepared == null) mentions else current.draftMentions,
            sending = true, publishNotice = null, attachmentSendPending = pendingImages != null, publishedReveal = null,
        )
        val checkpoint = saveInput()
        sendJob = work.launch {
            try {
                if (checkpoint != null && !checkpoint.await().saved) {
                    if (owns(origin, run)) {
                        if (prepared == null) {
                            pendingImages = null
                            requestId = priorId
                        }
                        mutable.value = mutable.value.copy(sending = false, attachmentSendPending = pendingImages != null)
                    }
                    return@launch
                }
                if (!owns(origin, run)) return@launch
                val result = if (reply == null) {
                    sources.submit(
                        target, current.reader, DiscussionCreateRequest(
                            text = text, requestId = id, images = images.takeIf { it.isNotEmpty() },
                            mentions = references.takeIf { it.isNotEmpty() },
                        ),
                    )
                } else {
                    sources.submitReply(
                        target, reply.rootId, current.reader, DiscussionReplyRequest(
                            text = text, requestId = id, replyTo = reply.replyId, images = images.takeIf { it.isNotEmpty() },
                            mentions = references.takeIf { it.isNotEmpty() },
                        ),
                    )
                }
                if (!owns(current.reader, run)) return@launch
                requestId = null
                pendingImages = null
                val notice = if (result.awaitingApproval) DiscussionPublishNotice.PENDING_REVIEW else DiscussionPublishNotice.SENT
                mutable.value = mutable.value.copy(
                    draft = "",
                    draftMentions = emptyList(),
                    composerRevision = revision + 1,
                    sending = false,
                    publishNotice = notice,
                    replyingTo = null, restoredReply = false,
                    attachmentSendPending = false,
                    attachmentReceipt = mutable.value.attachmentReceipt + if (images.isEmpty()) 0 else 1,
                )
                saveInput()
                if (!result.awaitingApproval) {
                    val reveal = if (prepared?.revealPublished ?: revealPublished) {
                        DiscussionHighlight(result.rootId, result.id)
                    } else null
                    if (reply == null) loadPage(1, reveal) else loadReplies(origin, reply.rootId, refresh = true, reveal = reveal)
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (failure: Exception) {
                if (owns(current.reader, run)) {
                    val status = (failure as? PublicApiFailure)?.status
                    if (status in listOf(400, 403, 404, 422) && prepared == null) pendingImages = null
                    mutable.value = mutable.value.copy(
                        sending = false, publishNotice = DiscussionPublishNotice.RETRY,
                        attachmentSendPending = pendingImages != null,
                    )
                }
            }
        }
    }

    fun abandonAttachmentRetry() {
        val current = mutable.value
        if (current.sending || !current.attachmentSendPending) return
        pendingImages = null
        requestId = null
        mutable.value = current.copy(
            attachmentSendPending = false, draft = "", draftMentions = emptyList(),
            replyingTo = null, publishNotice = null, composerRevision = current.composerRevision + 1,
        )
        saveInput()
    }

    fun publishedColophonRevealed(origin: DiscussionReader, reveal: DiscussionHighlight) {
        val current = mutable.value
        if (owns(origin, generation) && current.publishedReveal == reveal) {
            mutable.value = current.copy(publishedReveal = null)
        }
    }

    private fun loadPage(page: Long, reveal: DiscussionHighlight? = null) {
        val current = mutable.value
        val run = generation
        if (!owns(current.reader, run) || current.loadingPage != null || current.sending || current.changingComment) return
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
            replies = when {
                page != 1L -> current.replies
                reveal != null -> current.replies.filterValues { it.loaded }
                    .mapValues { (_, replies) -> replies.copy(loading = false) }
                else -> emptyMap()
            },
        )
        readerJob = work.launch {
            try {
                val answer = sources.read(target, current.reader, page, pinned)
                if (!owns(current.reader, run)) return@launch
                var roots = if (page == 1L) DiscussionRoots.first(answer) else checkNotNull(current.content).append(answer)
                if (reveal != null && page == 1L) {
                    // Re-read the open pages in the same hot/latest order instead of shrinking the reading strip.
                    val depth = minOf(current.content?.loadedPage ?: 1L, answer.totalPages)
                    val refreshedPinned = roots.hot.map(DiscussionComment::id)
                    for (next in 2L..depth) {
                        val fresh = sources.read(target, current.reader, next, refreshedPinned)
                        if (!owns(current.reader, run)) return@launch
                        roots = roots.append(fresh)
                    }
                }
                val latest = mutable.value
                val shouldReveal = reveal != null && latest.composerRevision == current.composerRevision &&
                    (roots.hot + roots.latest).any { it.id == reveal.commentId }
                mutable.value = latest.copy(
                    content = roots, loadingPage = null,
                    publishedReveal = if (shouldReveal) reveal else latest.publishedReveal,
                )
                restoreInput()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                if (!owns(current.reader, run)) return@launch
                val status = (error as? PublicApiFailure)?.status
                val next = mutable.value
                mutable.value = if (status == 404 || status == 410) {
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

internal fun commentEndImages(text: String, ids: List<String>): List<CommentImageInput>? {
    if (ids.size > StandardAttachmentUse.COMMENT.limit || ids.toSet().size != ids.size ||
        text.length > DISCUSSION_BODY_LIMIT
    ) return null
    return runCatching { ids.map { CommentImageInput(it, text.length) } }.getOrNull()
}
