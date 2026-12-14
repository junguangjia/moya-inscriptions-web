package com.artvenn.app.messages

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.R
import com.artvenn.app.data.SessionRequired
import com.artvenn.app.discussion.DiscussionSources
import com.artvenn.app.discussion.UnavailableDiscussionTarget
import com.artvenn.app.discussion.discussionReader
import com.artvenn.app.discussion.resolveDiscussion
import com.artvenn.app.shell.DiscussionJump
import com.artvenn.app.shell.ShellAction
import com.artvenn.model.AuthorPeoplePage
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscussionTargetType
import com.artvenn.model.DirectConversation
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectMessage
import com.artvenn.model.DirectMessagePage
import com.artvenn.model.DirectMessageSendRefusal
import com.artvenn.model.DirectMessageReadCommand
import com.artvenn.model.NotificationCursor
import com.artvenn.model.NotificationFilter
import com.artvenn.model.NotificationItem
import com.artvenn.model.NotificationObservation
import com.artvenn.model.NotificationUnread
import com.artvenn.model.RequestIdentity
import com.artvenn.model.SendDirectMessageCommand
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.CommunityIdentifiers
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private fun Exception.deniesMessages(): Boolean =
    this is SessionRequired || (this is PublicApiFailure && status in setOf(401, 403, 404, 410))

internal const val MESSAGE_TEXT_LIMIT = 2_000

internal enum class MessageSection { DIRECT, FOLLOWERS, REACTIONS, COMMENTS }
internal enum class MessageCommentTab { RECEIVED, SENT, MENTIONS }
internal enum class MessageIssue { LOAD, SEND, UNKNOWN_SEND, UPDATE, ACCESS }

internal data class ConversationTarget(
    val name: String,
    val conversationId: String? = null,
    val recipientId: String? = null,
) {
    override fun toString(): String = "ConversationTarget"
}

/** Presentation only. These rows never participate in cursor, permission or receipt decisions. */
internal class OpeningChat(
    val row: DirectConversation,
    val recent: List<DirectMessage>,
    val moreSaved: Boolean = false,
    val until: Long? = null,
) {
    val hasText get() = recent.isNotEmpty() || row.lastMessage != null
}

internal fun DirectMessagePage.matchesSummary(): Boolean {
    val last = conversation.lastMessage ?: return items.isEmpty()
    val head = items.firstOrNull() ?: return false
    return head.sequence == last.sequence && head.senderId == last.senderId &&
        head.removed == last.removed && head.text == last.text && head.createdAt == last.createdAt
}

internal fun DirectConversation.previewable(): Boolean =
    !hidden && participant.available && sendRefusal !in setOf(
        DirectMessageSendRefusal.UNAVAILABLE, DirectMessageSendRefusal.BLOCKED, DirectMessageSendRefusal.UNKNOWN,
    )

/** One visible account at a time; private rows, observations and drafts are never saved to a Bundle. */
internal data class MessageCenterState(
    val identity: IdentityState,
    val section: MessageSection = MessageSection.DIRECT,
    val commentTab: MessageCommentTab = MessageCommentTab.RECEIVED,
    val unread: NotificationUnread? = null,
    val followers: AuthorPeoplePage? = null,
    val notifications: List<NotificationItem>? = null,
    val notificationCursor: NotificationCursor? = null,
    val observation: NotificationObservation? = null,
    val categoryReadFailed: Boolean = false,
    val conversations: List<DirectConversation>? = null,
    val conversationCursor: String? = null,
    val target: ConversationTarget? = null,
    val conversation: DirectConversation? = null,
    val opening: OpeningChat? = null,
    val history: List<DirectMessage>? = null,
    val nextBefore: Long? = null,
    /** Oldest previously seen boundary still missing from a disjoint refresh. */
    val historyGap: Long? = null,
    val loading: Boolean = false,
    val changing: Boolean = false,
    val issue: MessageIssue? = null,
    val draft: String = "",
    val pendingSend: Boolean = false,
    val draftRevision: Long = 0,
    val hiddenUndo: String? = null,
    val savedGeneration: Long? = null,
    val inputChecked: Boolean = false,
    /** The device copy is being read again on return: typing may continue, sending waits. */
    val draftRechecking: Boolean = false,
    val inputProblem: Boolean = false,
    val inputWarning: Boolean = false,
    /** A Back could not save the draft: ask whether to leave without it. */
    val unsavedExit: Boolean = false,
    /** The stored draft of this conversation cannot be read: it can be discarded after a confirmation. */
    val draftUnreadable: Boolean = false,
    val visibilityRevision: Long = 0L,
) {
    val actor: MessageActor? get() = identity.messageActor()
    val filter: NotificationFilter? get() = when (section) {
        MessageSection.REACTIONS -> NotificationFilter.LIKES
        MessageSection.COMMENTS -> when (commentTab) {
            MessageCommentTab.RECEIVED -> NotificationFilter.COMMENTS
            MessageCommentTab.MENTIONS -> NotificationFilter.MENTIONS
            MessageCommentTab.SENT -> null
        }
        else -> null
    }
    override fun toString(): String = "MessageCenterState"
}

internal fun NotificationItem.canOpenActivity(): Boolean = available && when (target?.type) {
    DiscussionTargetType.CATALOG, DiscussionTargetType.WORK -> true
    DiscussionTargetType.ARTICLE -> commentId != null
    else -> false
}

internal fun NotificationItem.activityProfile(): String? =
    actors.firstOrNull()?.id?.takeIf { canOpenActivity() && CommunityIdentifiers.isAuthorId(it) }

internal fun NotificationItem.activityCountLabel(): Int? = when {
    !canOpenActivity() || actorCount <= actors.size -> null
    actors.isEmpty() -> R.string.activity_people
    else -> R.string.activity_more_people
}

private const val INBOX_LIMIT = 200
private const val MAX_REFRESH_PAGES = 10
private const val MAX_HISTORY_REFRESH_PAGES = 3
private const val REFRESH_MS = 10_000L
private const val REFRESH_MAX_MS = 60_000L
private const val OLDER_RECHECK_MS = 60_000L
private const val UNDO_MS = 4_000L

internal class MessageCenterModel(
    private val source: MessageSources,
    scope: CoroutineScope? = null,
    private val requestId: () -> String = RequestIdentity::next,
) : ViewModel() {
    private val work = scope ?: viewModelScope
    private fun initialState(identity: IdentityState): MessageCenterState {
        val previews = source.previews
        val revision = previews?.revalidations?.value ?: 0L
        val page = identity.messageActor()?.let { previews?.peek(it) }
        return MessageCenterState(
            identity, visibilityRevision = revision,
            conversations = page?.items, conversationCursor = page?.nextCursor,
        )
    }

    private val mutable = MutableStateFlow(initialState(source.identity.value))
    val state = mutable.asStateFlow()
    val identity: StateFlow<IdentityState> get() = source.identity

    private var allowLocalChat = true
    private var snapshotJob: Job? = null
    private var snapshotExpiry: Job? = null
    private var liveExpiry: Job? = null
    private var reviewedWindow: Job? = null
    private var visibleBefore: Long? = null
    private var draftLoad: Job? = null
    private var saveInput: Job? = null

    /** The text this model last read from or wrote to the device for the open conversation. */
    private var knownDraft: String? = null

    /** An unconfirmed account gets a completely separate read-only surface. */
    fun canUseInput(state: MessageCenterState) = source.archive == null || state.inputChecked || state.target?.recipientId == null

    fun openSaved(entry: DirectConversation?) {
        val state = mutable.value
        if (!active || state.actor != null || !mayDisplaySaved(state)) return
        if (entry != null && (state.conversations?.contains(entry) != true || !entry.previewable())) return
        if (state.changing) return
        cancelViewReads()
        pending = null
        allowLocalChat = true
        mutable.value = state.copy(
            draft = "", draftRevision = state.draftRevision + 1, inputChecked = false, inputProblem = false, inputWarning = false,
            pendingSend = false, historyGap = null, nextBefore = null, issue = null, conversation = null,
            target = entry?.let { ConversationTarget(it.participant.displayName, it.id, it.participant.id) },
            opening = entry?.let { OpeningChat(it, emptyList()) },
            conversations = null,
            history = null,
        )
        resume()
    }

    fun mayDisplaySaved(state: MessageCenterState): Boolean =
        state.savedGeneration != null && state.savedGeneration == source.archive?.changes?.value &&
            state.section == MessageSection.DIRECT && mayDisplay(state)

    private fun forgetSaved() {
        snapshotJob?.cancel()
        snapshotExpiry?.cancel()
        val state = mutable.value
        if (state.savedGeneration != null) mutable.value = state.copy(
            conversations = null, opening = null, savedGeneration = null,
        )
    }

    private fun restoreLocal() {
        val db = source.archive ?: return
        val initial = mutable.value
        val owner = initial.identity
        val account = owner.accountId ?: return
        val target = initial.target
        if (initial.section != MessageSection.DIRECT || initial.history != null ||
            initial.conversations != null || initial.issue == MessageIssue.ACCESS ||
            (target != null && (!allowLocalChat || target.conversationId == null)) || initialRecipient != null) return
        val ticket = epoch
        snapshotJob?.cancel()
        snapshotJob = work.launch {
            val actor = initial.actor
            val hot = if (actor != null && target?.conversationId != null) {
                db.alreadyOpened(actor, owner.sequence, target.conversationId, android.os.SystemClock.elapsedRealtime())
            } else null
            val saved = hot ?: db.restore(account, target?.conversationId) ?: return@launch
            val state = mutable.value
            if (!active || epoch != ticket || state.identity != owner || !mayDisplay(state) ||
                saved.generation != db.changes.value || state.target != target || state.conversation != null ||
                state.history != null || state.conversations != null || state.issue == MessageIssue.ACCESS) return@launch
            val left = saved.until - android.os.SystemClock.elapsedRealtime()
            if (left <= 0) return@launch
            when (val page = saved.value) {
                is DirectConversationPage -> {
                    if (page.items.isEmpty()) return@launch
                    mutable.value = state.copy(conversations = page.items, savedGeneration = saved.generation, loading = false)
                }
                is DirectMessagePage -> {
                    val row = page.conversation
                    if (row.participant.id != target?.recipientId || row.id != target.conversationId ||
                        state.opening?.row?.let { it.lastMessage != row.lastMessage || it.canSend != row.canSend } == true) return@launch
                    if (hot == null && actor != null) {
                        db.keepOpened(actor, owner.sequence, android.os.SystemClock.elapsedRealtime(), page, saved)
                    }
                    mutable.value = state.copy(
                        opening = OpeningChat(row, page.items, saved.moreSaved, saved.until),
                        savedGeneration = saved.generation,
                    )
                }
                else -> return@launch
            }
            expireSaved(saved.generation, left)
        }
    }

    private fun expireSaved(generation: Long, left: Long) {
        snapshotExpiry?.cancel()
        snapshotExpiry = work.launch {
            delay(left)
            if (mutable.value.savedGeneration == generation) forgetSaved()
        }
    }

    /** A local boundary belongs to this projection only. It is never sent to the
     * API or promoted to history, unread state, or a server cursor. */
    fun moreSaved(shown: OpeningChat) {
        val state = mutable.value
        if (!active || !mayDisplaySaved(state) || state.opening !== shown || !shown.moreSaved ||
            snapshotJob?.isActive == true) return
        val anchor = shown.recent.lastOrNull()?.sequence ?: return
        restoreOlder(state, anchor)
    }

    private fun restoreOlder(initial: MessageCenterState, before: Long) {
        val db = source.archive ?: return
        val account = initial.identity.accountId ?: return
        val target = initial.target ?: return
        val row = initial.conversation ?: initial.opening?.row ?: return
        val prior = initial.opening
        val ticket = epoch
        if (initial.historyGap != null || !row.previewable() || row.participant.id != target.recipientId ||
            (prior?.recent?.lastOrNull() ?: initial.history?.lastOrNull())?.sequence != before) return
        snapshotJob?.cancel()
        snapshotJob = work.launch {
            val saved = db.restore(account, row.id, before)
            val state = mutable.value
            if (!active || epoch != ticket || state.identity != initial.identity || !mayDisplay(state) ||
                state.target != target || state.opening !== prior || state.history !== initial.history ||
                state.conversation != initial.conversation || state.issue == MessageIssue.ACCESS) return@launch
            val page = saved?.value as? DirectMessagePage
            if (saved == null || page == null || saved.generation != db.changes.value ||
                page.conversation.participant.id != row.participant.id || page.conversation.lastMessage != row.lastMessage ||
                page.conversation.canSend != row.canSend || page.items.firstOrNull()?.sequence != before - 1) {
                if (prior != null) forgetSaved()
                return@launch
            }
            val deadline = minOf(prior?.until ?: saved.until, saved.until)
            val left = deadline - android.os.SystemClock.elapsedRealtime()
            if (left <= 0) return@launch
            mutable.value = state.copy(
                opening = OpeningChat(row, prior?.recent.orEmpty() + page.items, saved.moreSaved, deadline),
                savedGeneration = saved.generation,
            )
            expireSaved(saved.generation, left)
        }
    }

    private fun restoreDraft(actor: MessageActor, target: ConversationTarget) {
        val db = source.archive ?: return
        val peer = target.recipientId ?: return
        val before = mutable.value
        if (before.pendingSend || before.draft.isNotEmpty() || before.inputChecked) return
        draftLoad?.cancel()
        draftLoad = work.launch {
            val saved = db.readDraft(actor.accountId, peer)
            val value = saved?.value
            // A locked device or a changed session also reads as null: only a bad stored copy is unreadable.
            val unreadable = saved == null && db.draftUnreadable(actor.accountId, peer)
            val state = mutable.value
            if (!owns(actor) || state.target != target || state.pendingSend || state.inputChecked) return@launch
            if (saved == null) {
                mutable.value = state.copy(inputProblem = true, draftUnreadable = unreadable)
                return@launch
            }
            val retry = value?.command?.takeIf {
                (it.conversationId != null && it.conversationId == (target.conversationId ?: state.conversation?.id)) ||
                    it.recipientId == peer
            }
            if (value?.command?.conversationId != null && target.conversationId == null && state.history == null) return@launch
            if (value?.command != null && retry == null) {
                mutable.value = state.copy(inputProblem = true)
                return@launch
            }
            pending = retry
            knownDraft = value?.text.orEmpty()
            mutable.value = state.copy(
                draft = value?.text.orEmpty(), pendingSend = retry != null, inputChecked = true, draftUnreadable = false,
                draftRevision = state.draftRevision + if (value == null) 0 else 1,
                issue = if (retry != null) MessageIssue.UNKNOWN_SEND else state.issue,
            )
        }
    }

    /**
     * 舍弃无法读取的草稿, after the reader confirmed: deletes only this conversation's unreadable
     * draft file (never a readable one, so never a pending send's command), then the composer
     * starts empty. A copy that reads again is restored instead.
     */
    fun discardUnreadableDraft(actor: MessageActor, target: ConversationTarget) {
        val db = source.archive ?: return
        val peer = target.recipientId ?: return
        val state = mutable.value
        if (!owns(actor) || state.target != target || !state.draftUnreadable || state.inputChecked || state.pendingSend) return
        draftLoad?.cancel()
        draftLoad = work.launch {
            val removed = db.discardUnreadableDraft(actor.accountId, peer)
            val now = mutable.value
            if (!owns(actor) || now.target != target || now.inputChecked || now.pendingSend) return@launch
            if (removed) {
                pending = null
                knownDraft = ""
                mutable.value = now.copy(
                    draft = "", inputChecked = true, inputProblem = false, draftUnreadable = false,
                    draftRevision = now.draftRevision + 1,
                )
            } else {
                mutable.value = now.copy(draftUnreadable = false)
                restoreDraft(actor, target)
            }
        }
    }

    private suspend fun storeInput(
        actor: MessageActor, target: ConversationTarget, text: String, command: SendDirectMessageCommand? = null,
    ): Boolean {
        val db = source.archive ?: return true
        val peer = target.recipientId ?: return true
        val result = db.writeDraft(actor.accountId, peer, UnsentText(text, command)) { sameOwner(actor) }
        val state = mutable.value
        if (sameOwner(actor) && state.target == target && result.saved) {
            knownDraft = text
            mutable.value = state.copy(inputWarning = result == DraftWrite.Warning)
        }
        return result.saved
    }

    /**
     * Another conversation layer of the same peer may have sent, changed or cleared the stored
     * draft while this one was below it. On return, a composer without unsaved typing or a send in
     * flight reads the device copy again (an unknown send there becomes this composer's retry)
     * instead of writing its stale copy back or sending it a second time.
     */
    private fun rereadDraft() {
        val db = source.archive ?: return
        val state = mutable.value
        val actor = state.actor ?: return
        val target = state.target ?: return
        val peer = target.recipientId ?: return
        if (!state.inputChecked || state.pendingSend || pending != null) return
        val flush = saveInput
        draftLoad?.cancel()
        recheck?.cancel()
        val ticket = ++rechecks
        // Set before returning, so a send in the same frame cannot use the stale copy. View
        // changes do not cancel this check; only the next one replaces it.
        mutable.value = state.copy(draftRechecking = true)
        recheck = work.launch {
            try {
                flush?.join()
                val known = knownDraft ?: return@launch
                val stored = db.readDraft(actor.accountId, peer) ?: return@launch
                val now = mutable.value
                if (!owns(actor) || now.target != target || !now.inputChecked || now.pendingSend || pending != null ||
                    now.draft != state.draft || now.draft != known || saveInput?.isActive == true
                ) return@launch
                if (stored.value?.command == null && stored.value?.text.orEmpty() == known) return@launch
                knownDraft = null
                mutable.value = now.copy(draft = "", inputChecked = false, draftRevision = now.draftRevision + 1)
                restoreDraft(actor, target)
            } finally {
                if (rechecks == ticket) mutable.value = mutable.value.copy(draftRechecking = false)
            }
        }
    }

    private var recheck: Job? = null
    private var rechecks = 0L

    private fun scheduleInput(actor: MessageActor, target: ConversationTarget, text: String) {
        if (source.archive == null || target.recipientId == null) return
        saveInput?.cancel()
        saveInput = work.launch {
            delay(250)
            val saved = storeInput(actor, target, text)
            if (owns(actor) && mutable.value.target == target) mutable.value = mutable.value.copy(inputProblem = !saved)
        }
    }

    fun closeAfterSaving(close: () -> Unit) {
        val state = mutable.value
        val actor = state.actor
        val target = state.target
        if (source.archive == null || target == null || actor == null || !state.inputChecked || state.pendingSend ||
            (saveInput?.isActive != true && !state.inputProblem)) {
            close()
            return
        }
        saveInput?.cancel()
        saveInput = work.launch {
            val saved = storeInput(actor, target, state.draft)
            val now = mutable.value
            if (owns(actor) && now.target == target && now.draft == state.draft && !now.pendingSend) {
                mutable.value = now.copy(inputProblem = !saved, unsavedExit = !saved)
                if (saved) close()
            }
        }
    }

    /**
     * The answer to [MessageCenterState.unsavedExit]: leave without the unsaved text, or keep
     * editing. [close] is the layer's current close when Back closes the layer; without it the
     * conversation is left inside the inbox.
     */
    fun leaveUnsaved(confirmed: Boolean, close: (() -> Unit)? = null) {
        val asked = mutable.value.unsavedExit
        mutable.value = mutable.value.copy(unsavedExit = false)
        if (!confirmed || !asked) return
        if (close != null) close() else leaveConversation()
    }


    private var active = false
    private var readJob: Job? = null
    private var updates: Job? = null
    private var mutation: Job? = null
    private var seenJob: Job? = null
    private var undoJob: Job? = null
    private var pending: SendDirectMessageCommand? = null
    private var refreshRequested = false
    private var failedMore = false
    private var epoch = 0L
    // A single screen from a conversation the reader actually opened. Retained only while
    // this inbox stays in front. Never read older messages on behalf of a list or a warm-up.
    private var recent: OpeningChat? = null
    private var recentExpiry: Job? = null

    private fun forgetRecent() {
        recentExpiry?.cancel()
        recentExpiry = null
        recent = null
    }

    private fun rememberChat(page: DirectMessagePage) {
        forgetRecent()
        if (page.items.isEmpty() || !page.conversation.previewable() || !page.matchesSummary()) return
        val saved = OpeningChat(page.conversation, page.items.take(12))
        recent = saved
        recentExpiry = work.launch {
            delay(20_000L)
            if (recent !== saved) return@launch
            recent = null
            val current = mutable.value
            val old = current.opening
            if (old != null && old.recent === saved.recent) {
                mutable.value = current.copy(opening = OpeningChat(old.row, emptyList()))
            }
        }
    }

    private fun opening(row: DirectConversation?): OpeningChat? {
        if (row == null || !row.previewable()) return null
        val previous = recent?.takeIf {
            it.row.id == row.id && it.row.participant.id == row.participant.id &&
                it.row.lastMessage == row.lastMessage && it.row.canSend == row.canSend
        }
        return OpeningChat(row, previous?.recent.orEmpty())
    }

    private fun knownRecipient(actor: MessageActor, target: ConversationTarget): DirectConversation? {
        val recipient = target.recipientId ?: return null
        return source.previews?.peek(actor, freshOnly = true)?.items?.singleOrNull {
            it.participant.id == recipient && it.previewable()
        }
    }

    private var initialEntryHandled = false
    private var initialRecipient: ConversationTarget? = null
    private var badges: Job? = null
    private var notificationVisit: Job? = null
    private var openingActivity: Job? = null
    private var visitObservation: NotificationObservation? = null

    init {
        source.archive?.let { db ->
            val initialRefusal = db.refusals.value
            work.launch {
                db.refusals.collect {
                    if (it != initialRefusal && mutable.value.section == MessageSection.DIRECT) hidePrivateRows()
                }
            }
            work.launch {
                db.changes.collect { revision ->
                    if (mutable.value.savedGeneration?.let { it != revision } == true) forgetSaved()
                }
            }
        }
        source.previews?.let { previews ->
            work.launch {
                previews.revalidations.collect { next ->
                    if (next != mutable.value.visibilityRevision) invalidateDirectReads()
                }
            }
        }
        work.launch {
            source.identity.collect { next ->
                val old = mutable.value.identity
                if (next.accountId != old.accountId || next.revision != old.revision) {
                    cancelViewReads()
                    mutation?.cancel()
                    undoJob?.cancel()
                    pending = null
                    forgetRecent()
                    visitObservation = null
                    initialRecipient = null
                    mutable.value = initialState(next)
                    resume()
                } else {
                    mutable.value = mutable.value.copy(identity = next)
                    // A fast check can be conflated to CONFIRMED -> CONFIRMED.
                    if (old.sequence != next.sequence || (old.messageActor() != null && next.messageActor() == null)) {
                        invalidateDirectReads()
                        if (next.messageActor() != null && mutable.value.section != MessageSection.DIRECT) resume()
                    } else if (old.messageActor() != next.messageActor() ||
                        (old.status != next.status && next.messageActor() == null && source.archive != null)) resume()
                }
            }
        }
    }

    private fun hidePrivateRows() {
        cancelViewReads()
        forgetRecent()
        forgetSaved()
        source.previews?.clear()
        mutable.value = mutable.value.copy(
            conversations = null, conversation = null, history = null, opening = null,
            conversationCursor = null, nextBefore = null, historyGap = null, issue = MessageIssue.ACCESS,
        )
    }

    // The oldest page retained by this visit caps the lifetime. Polling the newest page
    // must not renew an old page when connectivity is lost.
    private fun protectVisit(actor: MessageActor) {
        val db = source.archive ?: return
        if (liveExpiry?.isActive == true) return
        val deadline = db.confirmedAt(actor.accountId)?.let { it.elapsed + ReadingStamp.DAY }
        liveExpiry = work.launch {
            delay(deadline?.minus(android.os.SystemClock.elapsedRealtime())?.coerceAtLeast(1L) ?: ReadingStamp.DAY)
            if (owns(actor) && mutable.value.section == MessageSection.DIRECT) hidePrivateRows()
        }
    }

    private fun invalidateDirectReads() {
        forgetSaved()
        forgetRecent()
        if (mutable.value.section == MessageSection.DIRECT || mutable.value.actor == null) cancelViewReads()
        val old = mutable.value
        // Retain only a sequence boundary across a same-account check. Never reuse its private rows.
        mutable.value = old.copy(
            conversations = null, conversationCursor = null, conversation = null, history = null, opening = null,
            nextBefore = null, historyGap = old.historyGap ?: old.history?.firstOrNull()?.sequence,
            visibilityRevision = source.previews?.revalidations?.value ?: 0L,
        )
        if (mutable.value.section == MessageSection.DIRECT) resume()
    }

    /** Declare a deep link before activation, so no default inbox or badge request is started. */
    fun startWithRecipient(id: String, name: String) {
        check(!active && !initialEntryHandled)
        initialRecipient = ConversationTarget(name, recipientId = id)
        mutable.value = mutable.value.copy(conversations = null, conversationCursor = null)
    }

    fun setActive(value: Boolean) {
        if (active == value) return
        active = value
        if (value) {
            rereadDraft()
            resume()
        } else {
            flushInput()
            cancelViewReads()
            forgetSaved()
            forgetRecent()
            mutable.value = mutable.value.copy(conversations = null, conversationCursor = null, opening = null)
        }
    }

    private fun flushInput() {
        val state = mutable.value
        val actor = state.actor ?: return
        val target = state.target ?: return
        if (state.pendingSend || !state.inputChecked || saveInput?.isActive != true) return
        saveInput?.cancel()
        saveInput = work.launch { storeInput(actor, target, state.draft) }
    }

    fun onBackground() {
        source.archive?.leaveForeground()
        setActive(false)
        invalidateDirectReads()
    }

    /** Also check the live source while lifecycle-aware UI collectors catch up. */
    fun mayDisplay(shown: MessageCenterState): Boolean =
        source.previews?.inForeground() != false && shown.identity == source.identity.value &&
            shown.visibilityRevision == (source.previews?.revalidations?.value ?: 0L)

    fun changeSection(actor: MessageActor, section: MessageSection) {
        val current = mutable.value
        if (!owns(actor) || current.section == section || current.changing || current.pendingSend) return
        cancelViewReads()
        visitObservation = null
        mutable.value = current.copy(section = section, issue = null, loading = false, hiddenUndo = null,
            conversations = null, conversationCursor = null,
            notifications = null, notificationCursor = null, observation = null, categoryReadFailed = false,
            followers = current.followers.takeUnless { section == MessageSection.FOLLOWERS })
        resume()
    }

    fun selectCommentTab(actor: MessageActor, tab: MessageCommentTab) {
        val current = mutable.value
        if (!owns(actor) || current.section != MessageSection.COMMENTS || current.commentTab == tab || current.changing) return
        cancelViewReads()
        visitObservation = null
        mutable.value = current.copy(commentTab = tab, notifications = null, notificationCursor = null,
            observation = null, issue = null, loading = false, categoryReadFailed = false)
        resume()
    }

    fun loadFollowerPage(actor: MessageActor, page: Long) {
        if (!owns(actor) || mutable.value.section != MessageSection.FOLLOWERS || page < 1) return
        load(actor, more = false, followerPage = page)
    }

    fun openConversation(actor: MessageActor, entry: DirectConversation) {
        if (!owns(actor) || mutable.value.section != MessageSection.DIRECT) return
        val row = mutable.value.conversations?.firstOrNull {
            it.id == entry.id && it.participant.id == entry.participant.id && !it.hidden
        } ?: return
        openTarget(actor, ConversationTarget(row.participant.displayName, row.id, row.participant.id), row)
    }

    fun enterRecipient(actor: MessageActor, recipient: String, name: String) {
        if (!owns(actor) || initialEntryHandled) return
        initialEntryHandled = true
        openTarget(actor, ConversationTarget(name, recipientId = recipient))
    }

    private fun openTarget(actor: MessageActor, target: ConversationTarget, row: DirectConversation? = null) {
        val current = mutable.value
        if (!owns(actor) || current.target != null || current.changing) return
        cancelViewReads()
        allowLocalChat = row == null || row.previewable()
        knownDraft = null
        mutable.value = current.copy(
            section = MessageSection.DIRECT,
            target = target,
            opening = opening(row ?: knownRecipient(actor, target)),
            savedGeneration = current.savedGeneration, inputChecked = false, inputProblem = false, inputWarning = false,
            unsavedExit = false, draftUnreadable = false,
            conversations = null, conversationCursor = null,
            conversation = null,
            history = null,
            nextBefore = null,
            historyGap = null,
            draft = "",
            issue = null,
            loading = false,
            hiddenUndo = null,
        )
        resume()
    }

    fun closeConversation(actor: MessageActor, target: ConversationTarget) {
        val current = mutable.value
        if (!owns(actor) || current.target != target || current.changing || (current.pendingSend && source.archive == null)) return
        closeAfterSaving { leaveConversation() }
    }

    private fun leaveConversation(undo: String? = null) {
        allowLocalChat = true
        cancelViewReads()
        pending = null
        knownDraft = null
        mutable.value = mutable.value.copy(
            target = null,
            savedGeneration = null, inputChecked = false, inputProblem = false, inputWarning = false,
            unsavedExit = false, draftUnreadable = false,
            opening = null,
            conversation = null,
            history = null,
            nextBefore = null,
            historyGap = null,
            draft = "",
            issue = null,
            loading = false,
            pendingSend = false, draftRevision = mutable.value.draftRevision + 1,
            hiddenUndo = undo,
        )
        resume()
    }

    fun edit(actor: MessageActor, target: ConversationTarget, revision: Long, value: String) {
        val current = mutable.value
        if (!owns(actor) || current.target != target || current.draftRevision != revision || current.changing || current.pendingSend) return
        if (value.length > MESSAGE_TEXT_LIMIT * 4 || value.codePointCount(0, value.length) > MESSAGE_TEXT_LIMIT) return
        if (current.draft == value || (source.archive != null && !current.inputChecked)) return
        mutable.value = current.copy(draft = value, issue = null)
        scheduleInput(actor, target, value)
    }

    fun send(actor: MessageActor, target: ConversationTarget, revision: Long) {
        val current = mutable.value
        if (!owns(actor) || current.target != target || current.draftRevision != revision || current.changing) return
        // Only the same explicitly retried command may reconcile an unknown send after access changed.
        if (source.archive != null &&
            (!current.inputChecked || current.draftRechecking || current.history == null || current.savedGeneration != null)
        ) return
        if (!current.canCompose() || (pending == null && (current.history == null || current.historyGap != null))) return
        val replay = pending
        val command = replay ?: runCatching {
            val conversation = current.conversation?.id ?: target.conversationId
            SendDirectMessageCommand(
                requestId = requestId(),
                text = current.draft,
                recipientId = target.recipientId.takeIf { conversation == null },
                conversationId = conversation,
            )
        }.getOrNull() ?: return
        if (command.recipientId != null && command.recipientId != target.recipientId) return
        if (command.conversationId != null && command.conversationId != (current.conversation?.id ?: target.conversationId)) return
        saveInput?.cancel()
        pending = command
        mutable.value = current.copy(pendingSend = true)
        mutate(actor, failed = { error ->
            val status = (error as? PublicApiFailure)?.status
            // Definitive business refusals can be corrected with a new intent. For an unknown
            // result keep exactly the original destination, body and request identity.
            val definite = status in setOf(400, 401, 403, 404, 409, 422, 429)
            if (definite) {
                pending = null
                scheduleInput(actor, target, current.draft)
            }
            mutable.value = mutable.value.copy(
                pendingSend = !definite,
                issue = if (definite) MessageIssue.SEND else MessageIssue.UNKNOWN_SEND,
            )
        }) {
            if (!storeInput(actor, target, current.draft, command)) {
                pending = replay
                if (sameOwner(actor)) mutable.value = mutable.value.copy(
                    pendingSend = replay != null, inputProblem = true,
                    issue = if (replay == null) null else MessageIssue.UNKNOWN_SEND,
                )
                return@mutate
            }
            if (!owns(actor) || mutable.value.target != target) return@mutate
            val sent = source.send(actor, command)
            val removed = storeInput(actor, target, "")
            if (!sameOwner(actor) || mutable.value.target != target) return@mutate
            pending = null
            val next = if (target.conversationId == sent.conversationId) target else {
                ConversationTarget(target.name, conversationId = sent.conversationId, recipientId = target.recipientId)
            }
            mutable.value = mutable.value.copy(
                target = next,
                conversation = null,
                history = mergeMessages(mutable.value.history.orEmpty(), listOf(sent)),
                draft = "",
                inputProblem = !removed, draftRevision = revision + 1,
                pendingSend = false,
            )
        }
    }

    fun currentRow(actor: MessageActor, item: NotificationItem): Boolean =
        owns(actor) && item.canOpenActivity() && item in mutable.value.notifications.orEmpty()

    fun openActivity(
        actor: MessageActor,
        item: NotificationItem,
        discussions: Lazy<DiscussionSources>? = null,
        open: (ShellAction.OpenNotificationTarget) -> Unit,
    ) {
        if (!currentRow(actor, item) || openingActivity?.isActive == true) return
        val target = item.target ?: return
        val comment = item.commentId
        val ticket = epoch
        fun stillVisible() = valid(actor, ticket) && mutable.value.notifications.orEmpty().any {
            it.id == item.id && it.target == target && it.commentId == comment && it.canOpenActivity()
        }
        openingActivity = work.launch {
            val jump = try {
                if (comment != null) {
                    val reads = checkNotNull(discussions).value
                    val reader = reads.identity.value.discussionReader()
                    check(reader.confirmedAccountId == actor.accountId && reader.revision == actor.revision)
                    val first = reads.read(target, reader, 1, null)
                    if (!stillVisible()) return@launch
                    val located = reads.resolveDiscussion(target, reader, comment, first)
                    // Only the visible discussion acknowledges the observation after a successful location.
                    DiscussionJump(comment, actor.accountId, actor.revision, item.observation.takeIf { item.unread })
                        .withLocation(located)
                } else {
                    val type = when (target.type) {
                        DiscussionTargetType.WORK -> ContentTargetType.WORK
                        DiscussionTargetType.CATALOG -> ContentTargetType.CATALOG
                        else -> return@launch
                    }
                    if (!source.confirmContent(actor, ContentTarget(type, target.id))) throw UnavailableDiscussionTarget()
                    null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!stillVisible()) return@launch
                if (error is UnavailableDiscussionTarget || (error as? PublicApiFailure)?.status in setOf(403, 404, 410)) {
                    val slot = com.artvenn.app.data.ListSlot.activity(mutable.value.filter)
                    mutable.value = mutable.value.copy(notifications = mutable.value.notifications?.map {
                        if (it.id == item.id) it.copy(available = false, actors = emptyList(), text = "", unread = false) else it
                    })
                    if (slot != null) source.recent?.deny(slot)
                } else {
                    mutable.value = mutable.value.copy(issue = MessageIssue.LOAD)
                }
                return@launch
            }
            if (!stillVisible()) return@launch
            if (jump == null && item.unread) {
                try {
                    source.markNotifications(actor, item.observation)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // The inbox rechecks read state on return, without inferring success or replaying this write.
                }
            }
            if (stillVisible()) open(ShellAction.OpenNotificationTarget(target, jump))
        }
    }

    fun markNotifications(actor: MessageActor, observation: NotificationObservation) {
        val current = mutable.value
        if (!owns(actor) || current.observation != observation) return
        mutate(actor) {
            source.markNotifications(actor, observation)
        }
    }

    fun markConversation(actor: MessageActor, target: ConversationTarget, observed: Long) {
        val current = mutable.value
        val conversation = current.conversation ?: return
        if (!owns(actor) || current.target != target || current.historyGap != null || seenJob?.isActive == true) return
        if (current.savedGeneration != null || observed <= conversation.readSequence ||
            current.history.orEmpty().none { it.sequence == observed }) return
        val ticket = epoch
        seenJob = work.launch {
            try {
                source.previews?.clear()
                val updated = source.markConversation(actor, conversation.id, DirectMessageReadCommand(requestId(), observed))
                if (valid(actor, ticket) && mutable.value.target == target) {
                    val latest = mutable.value
                    if ((latest.conversation?.readSequence ?: 0) < updated.readSequence) {
                        mutable.value = latest.copy(
                            conversation = updated,
                            conversations = latest.conversations?.map { if (it.id == updated.id) updated else it },
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (valid(actor, ticket) && source.archive != null && failure.deniesMessages()) hidePrivateRows()
            }
        }
    }

    fun updateConversation(actor: MessageActor, id: String, action: ConversationAction) {
        if (mutable.value.savedGeneration != null) return
        if (!owns(actor)) return
        val current = mutable.value
        val fromDetail = current.conversation?.id == id
        val fromList = current.target == null && current.conversations.orEmpty().any { it.id == id }
        val isUndo = current.target == null && current.hiddenUndo == id && action == ConversationAction.RESTORE
        if (!fromDetail && !fromList && !isUndo) return
        mutate(actor) {
            if (action == ConversationAction.HIDE) source.archive?.clear()
            val value = source.conversationAction(actor, id, requestId(), action)
            if (!sameOwner(actor)) return@mutate
            val latest = mutable.value
            if (action == ConversationAction.HIDE) {
                mutable.value = latest.copy(conversations = latest.conversations?.filterNot { it.id == id })
                leaveConversation(id)
                undoJob?.cancel()
                undoJob = work.launch {
                    delay(UNDO_MS)
                    val shown = mutable.value
                    if (shown.actor == actor && shown.hiddenUndo == id) mutable.value = shown.copy(hiddenUndo = null)
                }
            } else {
                mutable.value = latest.copy(
                    conversation = if (fromDetail) value else latest.conversation,
                    conversations = latest.conversations?.map { if (it.id == id) value else it },
                    hiddenUndo = null,
                )
            }
        }
    }

    /** Only the older page the user actually stopped on needs an extra read. */
    fun visibleOlderPage(actor: MessageActor, target: ConversationTarget, before: Long?) {
        val state = mutable.value
        if (source.archive == null || !owns(actor) || state.target != target || visibleBefore == before ||
            state.savedGeneration != null || (before != null && state.history.orEmpty().none { it.sequence == before })) return
        visibleBefore = before
        reviewedWindow?.cancel()
        if (before != null) recheckOlder(actor, target, before)
    }

    private fun recheckOlder(actor: MessageActor, target: ConversationTarget, before: Long) {
        val id = mutable.value.conversation?.id ?: return
        val ticket = epoch
        if (reviewedWindow?.isActive == true || !valid(actor, ticket)) return
        reviewedWindow = work.launch {
            try {
                val page = source.history(actor, id, before)
                val view = mutable.value
                if (!valid(actor, ticket) || view.target != target || visibleBefore != before ||
                    page.conversation.id != id || page.conversation.participant.id != view.conversation?.participant?.id) return@launch
                source.previews?.reconcile(actor, page, latest = false)
                if (!page.conversation.previewable()) {
                    forgetRecent()
                    forgetSaved()
                    mutable.value = mutable.value.copy(conversation = page.conversation)
                }
                val removed = page.items.filter { it.removed }.associateBy { it.id }
                if (removed.isNotEmpty()) {
                    mutable.value = mutable.value.copy(history = view.history?.map { removed[it.id] ?: it })
                    forgetRecent()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (valid(actor, ticket) && failure.deniesMessages()) hidePrivateRows()
            }
        }
    }

    fun refresh(actor: MessageActor) {
        if (owns(actor)) load(actor, more = false)
    }

    fun retry(actor: MessageActor) {
        if (owns(actor)) load(actor, more = failedMore)
    }

    fun loadMore(actor: MessageActor) {
        if (owns(actor)) load(actor, more = true)
    }

    fun retryVisit(actor: MessageActor) {
        val observation = visitObservation ?: return
        if (owns(actor) && mutable.value.categoryReadFailed && notificationVisit?.isActive != true) {
            mutable.value = mutable.value.copy(categoryReadFailed = false)
            markVisit(actor, observation, epoch)
        }
    }

    private fun resume(passive: Boolean = false) {
        if (!active || !mayDisplay(mutable.value)) return
        restoreLocal()
        val actor = mutable.value.actor ?: return
        initialRecipient?.let {
            initialRecipient = null
            initialEntryHandled = true
            mutable.value = mutable.value.copy(target = it, opening = opening(knownRecipient(actor, it)))
        }
        val current = mutable.value
        current.target?.let { restoreDraft(actor, it) }
        if (current.section == MessageSection.COMMENTS && current.commentTab == MessageCommentTab.SENT) return
        val inbox = current.section == MessageSection.DIRECT && current.target == null
        val previews = source.previews.takeIf { inbox }
        val cached = previews?.peek(actor)
        if ((current.conversations == null || current.savedGeneration != null) && cached != null) {
            mutable.value = current.copy(conversations = cached.items, conversationCursor = cached.nextCursor, savedGeneration = null)
        }
        // Show the memory page immediately. A recent foreground fetch needs no second GET;
        // older previews refresh silently. Explicit pulls always reach the server.
        val fresh = cached != null && previews.peek(actor, freshOnly = true) === cached
        if (!fresh || current.issue != null) {
            // Returning from the peer profile keeps the conversation mounted. Revalidate in
            // place without a second loading row or a jump in the reversed message list.
            val returning = current.target != null && current.history != null && current.issue == null
            load(actor, more = false, passive = passive || cached != null || returning)
        }
        if (current.section == MessageSection.DIRECT) protectVisit(actor)
        if (current.section == MessageSection.FOLLOWERS) return
        if (current.section == MessageSection.DIRECT && current.target == null) refreshUnread(actor)
        updates?.cancel()
        updates = work.launch {
            if (current.filter != null) {
                var interval = REFRESH_MS
                while (isActive && owns(actor)) {
                    try {
                        source.notificationSignals(actor).collect {
                            if (owns(actor)) {
                                interval = REFRESH_MS
                                refresh(actor)
                            }
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        // The already observed page stays visible; use foreground backoff.
                    }
                    delay(interval)
                    interval = (interval * 2).coerceAtMost(REFRESH_MAX_MS)
                    refresh(actor)
                }
            } else {
                var interval = REFRESH_MS
                var polls = 0L
                while (isActive && owns(actor)) {
                    delay(interval)
                    if (readJob?.isActive != true) {
                        load(actor, more = false, passive = true)?.join()
                        if (current.target == null) refreshUnread(actor)
                        // An older page the reader stays on is rechecked for withdrawals once a minute, not on every poll.
                        else if (!passiveFailure && ++polls % (OLDER_RECHECK_MS / REFRESH_MS) == 0L) {
                            visibleBefore?.let { recheckOlder(actor, current.target, it) }
                        }
                        interval = if (passiveFailure) (interval * 2).coerceAtMost(REFRESH_MAX_MS) else REFRESH_MS
                    }
                }
            }
        }
    }

    private var passiveFailure = false

    private fun refreshUnread(actor: MessageActor) {
        if (badges?.isActive == true) return
        val ticket = epoch
        badges = work.launch {
            try {
                val count = source.notificationUnread(actor)
                if (valid(actor, ticket)) mutable.value = mutable.value.copy(unread = count)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The inbox remains available while its independent count is rechecked.
            }
        }
    }

    private fun load(actor: MessageActor, more: Boolean, passive: Boolean = false, followerPage: Long? = null): Job? {
        val current = mutable.value
        val ticket = epoch
        if (!valid(actor, ticket) || current.changing) return null
        if (readJob?.isActive == true) {
            if (!more && !passive) refreshRequested = true
            return null
        }
        if (more && !hasMore(current)) return null
        if (more && current.target != null && current.opening == null) {
            current.nextBefore?.let { restoreOlder(current, it) }
        }
        if (!passive) mutable.value = current.copy(loading = true, issue = null)
        val job = work.launch {
            try {
                val filter = current.filter
                val changed = when {
                    filter != null -> {
                        var next = source.notifications(actor, filter, current.notificationCursor.takeIf { more })
                        if (!valid(actor, ticket)) return@launch
                        val loaded = current.notifications.orEmpty()
                        val preceding = loaded.takeIf { more }.orEmpty()
                        var combined = (preceding + next.items).distinctBy(NotificationItem::id)
                        // Resume at the same keyed row, revalidating private excerpts with fresh cursors.
                        val tail = loaded.lastOrNull()?.id
                        var pages = 1
                        while (!more && pages < MAX_REFRESH_PAGES && combined.size < INBOX_LIMIT && tail != null &&
                            (combined.size < loaded.size || combined.none { it.id == tail })
                        ) {
                            val cursor = next.nextCursor ?: break
                            next = source.notifications(actor, filter, cursor)
                            if (!valid(actor, ticket)) return@launch
                            combined = (combined + next.items).distinctBy(NotificationItem::id)
                            pages++
                        }
                        mutable.value.copy(
                            notifications = combined.take(INBOX_LIMIT),
                            notificationCursor = next.nextCursor.takeIf { combined.size < INBOX_LIMIT },
                            observation = next.observation,
                            unread = next.unread,
                        )
                    }
                    current.section == MessageSection.FOLLOWERS -> {
                        val next = source.followers(actor, followerPage ?: current.followers?.page ?: 1L)
                        if (!valid(actor, ticket)) return@launch
                        mutable.value.copy(followers = next)
                    }
                    current.target == null -> {
                        val preview = if (more) null else source.previews
                        val next = preview?.first(actor) { source.conversations(actor, null) }
                            ?: source.conversations(actor, current.conversationCursor.takeIf { more })
                        if (!valid(actor, ticket)) return@launch
                        val preceding = current.conversations.orEmpty().takeIf { more }.orEmpty()
                        mutable.value.copy(
                            conversations = (preceding + next.items).distinctBy(DirectConversation::id),
                            conversationCursor = next.nextCursor,
                        )
                    }
                    else -> loadHistory(actor, ticket, current, more) ?: return@launch
                }
                passiveFailure = false
                failedMore = false
                if (valid(actor, ticket)) {
                    // A passive refresh never discards a pending send/command error.
                    snapshotJob?.cancel()
                    snapshotExpiry?.cancel()
                    mutable.value = changed.copy(opening = null, savedGeneration = null, loading = false,
                        issue = if (changed.pendingSend && !changed.changing) MessageIssue.UNKNOWN_SEND
                            else if (passive) changed.issue else null)
                    if (changed.section == MessageSection.DIRECT) protectVisit(actor)
                    if (changed.target != null && !changed.inputChecked) restoreDraft(actor, changed.target)
                    if (filter != null && !more && !passive && visitObservation == null) {
                        val observation = changed.observation
                        visitObservation = observation
                        if (observation != null && changed.notifications.orEmpty().any(NotificationItem::unread)) {
                            markVisit(actor, observation, ticket)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                if (valid(actor, ticket)) mutable.value = mutable.value.copy(loading = false)
                throw cancelled
            } catch (error: Exception) {
                if (valid(actor, ticket)) {
                    if (current.target != null && mutable.value.savedGeneration == null) mutable.value = mutable.value.copy(opening = null)
                    if (current.section == MessageSection.DIRECT &&
                        (error is SessionRequired || (error as? PublicApiFailure)?.status in setOf(401, 403, 404, 410))
                    ) {
                        forgetSaved()
                        source.archive?.let { db ->
                            val generation = db.invalidate()
                            work.launch { db.clear(generation) }
                        }
                        forgetRecent()
                        source.previews?.clear()
                        failedMore = false
                        passiveFailure = true
                        mutable.value = mutable.value.copy(
                            conversations = null, conversationCursor = null, history = null, nextBefore = null, opening = null,
                            historyGap = current.historyGap ?: current.history?.firstOrNull()?.sequence,
                            conversation = null, loading = false,
                            issue = if (pending == null) MessageIssue.ACCESS else MessageIssue.UNKNOWN_SEND,
                        )
                    } else if (passive) {
                        passiveFailure = true
                    } else {
                        failedMore = more && (error as? PublicApiFailure)?.status != 422
                        val issue = if (error.deniesMessages()) {
                            MessageIssue.ACCESS
                        } else {
                            MessageIssue.LOAD
                        }
                        mutable.value = if (current.section == MessageSection.FOLLOWERS && issue == MessageIssue.ACCESS) {
                            mutable.value.copy(loading = false, issue = issue, followers = null)
                        } else if (current.filter != null && (!more || issue == MessageIssue.ACCESS)) {
                            mutable.value.copy(loading = false, issue = issue, notifications = null,
                                notificationCursor = null, observation = null)
                        } else mutable.value.copy(loading = false, issue = issue)
                    }
                }
            }
        }
        readJob = job
        // A refresh received during pagination is not lost.
        work.launch {
            job.join()
            if (readJob == job && refreshRequested && valid(actor, ticket)) {
                refreshRequested = false
                load(actor, more = false)
            }
        }
        return job
    }

    private suspend fun loadHistory(
        actor: MessageActor,
        ticket: Long,
        current: MessageCenterState,
        more: Boolean,
    ): MessageCenterState? {
        val target = current.target ?: return null
        val found = current.conversation ?: current.opening?.row
            ?: if (target.conversationId == null) target.recipientId?.let { source.lookup(actor, it) } else null
        val id = target.conversationId ?: found?.id
        if (!valid(actor, ticket) || mutable.value.target != target) return null
        if (id == null) return mutable.value.copy(history = emptyList(), historyGap = null, nextBefore = null)
        if (found != null) {
            check(target.recipientId == null || found.participant.id == target.recipientId)
            if (current.history == null && current.opening == null) {
                mutable.value = mutable.value.copy(opening = opening(found))
            }
        }
        suspend fun read(before: Long?): DirectMessagePage? {
            val page = source.history(actor, id, before)
            if (!valid(actor, ticket) || mutable.value.target != target) return null
            check(page.conversation.id == id && (target.recipientId == null || page.conversation.participant.id == target.recipientId))
            check(page.contiguous(before))
            source.previews?.reconcile(actor, page, latest = before == null)
            return page
        }
        var page = read(current.nextBefore.takeIf { more }) ?: return null
        val latest = page
        if (more) {
            val displayed = mutable.value
            check(displayed.history?.lastOrNull()?.sequence == current.nextBefore)
            val withdrawn = displayed.opening?.recent.orEmpty().filter { it.removed }.associateBy { it.id }
            val history = mergeMessages(displayed.history.orEmpty(), page.items.map { withdrawn[it.id] ?: it })
            check(history.size == displayed.history.orEmpty().size + page.items.size)
            return mutable.value.copy(
                conversation = page.conversation, history = history, nextBefore = page.nextBefore,
                historyGap = current.historyGap?.takeIf { page.nextBefore != null && checkNotNull(page.nextBefore) > it + 1 },
            )
        }

        // A first page can be entirely newer than the previous head. Bridge small gaps before
        // publishing the replacement. Never join disjoint runs using the old (possibly null)
        // cursor. For a long absence, expose normal paging with the fresh server cursor.
        val fresh = page.items.toMutableList()
        var pages = 1
        while (true) {
            // Visible older pages can be revalidated while any request above is waiting.
            // Always join the current tail, including withdrawals accepted during that wait.
            val old = mutable.value.history.orEmpty()
            val cutoff = fresh.lastOrNull()?.sequence
            val older = if (cutoff == null || page.nextBefore == null) emptyList() else old.filter { it.sequence < cutoff }
            val head = older.firstOrNull()?.sequence ?: current.historyGap?.takeIf { old.isEmpty() && page.nextBefore != null }
            val gap = if (cutoff != null && head != null && cutoff > head + 1) head else null
            if (gap == null || pages == MAX_HISTORY_REFRESH_PAGES) {
                val keepTail = gap == null && older.isNotEmpty()
                val cursor = if (keepTail) current.nextBefore else page.nextBefore
                val boundary = current.historyGap ?: gap
                val removals = (old.asSequence() + mutable.value.opening?.recent.orEmpty().asSequence())
                    .filter { it.removed }.associateBy { it.id }
                val safe = fresh.map { removals[it.id] ?: it }
                if (boundary == null && latest.conversation == page.conversation && safe == fresh) rememberChat(latest)
                else forgetRecent()
                return mutable.value.copy(
                    conversation = page.conversation,
                    history = mergeMessages(if (keepTail) older else emptyList(), safe),
                    nextBefore = cursor,
                    historyGap = boundary?.takeIf { cursor != null && cursor > it + 1 },
                )
            }
            page = read(checkNotNull(page.nextBefore)) ?: return null
            fresh.addAll(page.items)
            pages++
        }
    }

    private fun mutate(actor: MessageActor, failed: ((Exception) -> Unit)? = null, block: suspend () -> Unit) {
        val current = mutable.value
        if (!owns(actor) || mutation?.isActive == true || current.changing) return
        cancelViewReads()
        mutable.value = mutable.value.copy(changing = true, issue = null)
        if (current.section == MessageSection.DIRECT) {
            forgetRecent()
            source.previews?.clear()
        }
        mutation = work.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                if (sameOwner(actor) && pending != null) {
                    mutable.value = mutable.value.copy(pendingSend = true, issue = MessageIssue.UNKNOWN_SEND)
                }
                throw cancelled
            } catch (error: Exception) {
                if (sameOwner(actor)) {
                    if (failed != null) failed(error) else mutable.value = mutable.value.copy(issue = MessageIssue.UPDATE)
                }
            } finally {
                if (sameOwner(actor)) {
                    mutable.value = mutable.value.copy(changing = false)
                    resume(passive = true)
                }
            }
        }
    }

    private fun cancelViewReads() {
        epoch += 1
        liveExpiry?.cancel()
        reviewedWindow?.cancel()
        visibleBefore = null
        snapshotJob?.cancel()
        draftLoad?.cancel()
        readJob?.cancel()
        readJob = null
        updates?.cancel()
        updates = null
        seenJob?.cancel()
        seenJob = null
        badges?.cancel()
        badges = null
        openingActivity?.cancel()
        openingActivity = null
        notificationVisit?.cancel()
        notificationVisit = null
        refreshRequested = false
        failedMore = false
        mutable.value = mutable.value.copy(loading = false)
    }

    private fun sameOwner(actor: MessageActor): Boolean =
        source.identity.value.let { it.accountId == actor.accountId && it.revision == actor.revision }

    private fun owns(actor: MessageActor): Boolean =
        active && mutable.value.actor == actor && mayDisplay(mutable.value)

    private fun valid(actor: MessageActor, ticket: Long): Boolean = ticket == epoch && owns(actor)

    private fun hasMore(state: MessageCenterState): Boolean = when {
        state.filter != null -> state.notificationCursor != null
        state.section != MessageSection.DIRECT -> false
        state.target == null -> state.conversationCursor != null
        else -> state.nextBefore != null
    }

    private fun mergeMessages(earlier: List<DirectMessage>, latest: List<DirectMessage>): List<DirectMessage> =
        (earlier.filter { it.removed } + latest + earlier)
            .distinctBy(DirectMessage::id).sortedByDescending(DirectMessage::sequence)

    private fun markVisit(actor: MessageActor, observation: NotificationObservation, ticket: Long) {
        notificationVisit = work.launch {
            try {
                source.markNotifications(actor, observation)
                if (valid(actor, ticket)) refresh(actor)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (valid(actor, ticket)) mutable.value = mutable.value.copy(categoryReadFailed = true)
            }
        }
    }
}

/** An unresolved send keeps its exact command available for reconciliation and retry. */
internal fun MessageCenterState.canCompose(): Boolean =
    pendingSend || (history != null && (conversation?.canSend == true ||
        (conversation == null && target?.recipientId != null && target.conversationId == null)))
