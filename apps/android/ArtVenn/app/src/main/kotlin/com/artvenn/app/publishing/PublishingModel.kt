package com.artvenn.app.publishing

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.discussion.DISCUSSION_MENTION_LIMIT
import com.artvenn.app.discussion.normalizeDiscussionMentions
import com.artvenn.app.discussion.normalizedDiscussionBody
import com.artvenn.model.CreatePublishingSession
import com.artvenn.model.DeletePublishingDraft
import com.artvenn.model.NewPublishingDraft
import com.artvenn.model.MentionReference
import com.artvenn.model.PublishingComponentState
import com.artvenn.model.PublishingConflictChoice
import com.artvenn.model.PublishingContent
import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingFeed
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingSnapshotPage
import com.artvenn.model.RegisterStandardImage
import com.artvenn.model.ResetPublishingComponent
import com.artvenn.model.PublishingDeviceClass
import com.artvenn.model.PublishingDraft
import com.artvenn.model.PublishingDraftKind
import com.artvenn.model.PublishingDraftSummary
import com.artvenn.model.PublishingHolder
import com.artvenn.model.PublishingItemKind
import com.artvenn.model.PublishingLimits
import com.artvenn.model.PublishingMediaProgress
import com.artvenn.model.PublishingNotReady
import com.artvenn.model.PublishingQuality
import com.artvenn.model.PublishingSaveStatus
import com.artvenn.model.PublishingSessionState
import com.artvenn.model.PublishingSubmissionCommand
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.RequestIdentity
import com.artvenn.model.ResolvePublishingConflict
import com.artvenn.model.RestorePublishingSnapshot
import com.artvenn.model.SavePublishingDraft
import com.artvenn.model.WorkAuthorshipKind
import com.artvenn.model.WorkSubmissionReceipt
import com.artvenn.network.PublicApiFailure
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

internal enum class PublishingScreen { START, MEDIA, EDIT, DRAFTS, PREVIEW }

internal enum class PublishingNotice {
    LOAD_FAILED, SAVE_FAILED, SAVED, CONFLICT, INVALID, UNSUPPORTED, NOT_READY, UNKNOWN_RESULT, FAILED, PHOTO_FAILED,
    OTHER_CONTEXT, IMAGE_REQUIRED, TITLE_REQUIRED,
}

internal data class PublishingTransferProgress(
    val actor: PublishingActor,
    val current: Int,
    val total: Int,
    val bytesSent: Long,
    val length: Long,
)

internal data class PublishingCropUndo(
    val before: Map<String, PublishingEdit>,
    val after: Map<String, PublishingEdit>,
)

internal data class PublishingViewState(
    val actor: PublishingActor? = null,
    val screen: PublishingScreen = PublishingScreen.START,
    val journal: PublishingJournal? = null,
    val limits: PublishingLimits? = null,
    val drafts: List<PublishingDraftSummary>? = null,
    val nextDraftPage: Long? = null,
    val selectedDraft: PublishingDraft? = null,
    val history: PublishingSnapshotPage? = null,
    val busy: Boolean = false,
    val uploading: Boolean = false,
    val photoProgressPaused: Boolean = false,
    val cropUndo: PublishingCropUndo? = null,
    val notice: PublishingNotice? = null,
    val receipt: WorkSubmissionReceipt? = null,
    val temporary: Boolean = false,
    val reselecting: Boolean = false,
    val selectedStartTimeline: Boolean = false,
) {
    override fun toString(): String = "PublishingViewState"
}

internal fun emptyPublishingContent(timelineEntryId: String? = null): PublishingContent = PublishingContent(
    title = "", body = "", authorship = null, visibility = PublishingVisibility.PUBLIC,
    items = emptyList(), coverKey = null, coverCrop = null, timelineEntryId = timelineEntryId,
)

/** Preserves existing media references and only offers text edits for recognized content. */
internal fun PublishingContent.canEditText(): Boolean =
    items.all { it.itemId != null && it.kind != PublishingItemKind.UNKNOWN && it.qualityMode != PublishingQuality.UNKNOWN } &&
        (coverKey == null || items.any { it.key == coverKey }) && (coverCrop == null || coverKey != null) &&
        hasValidPublishingMentions(body, mentions.orEmpty()) &&
        visibility != PublishingVisibility.UNKNOWN && authorship?.kind != WorkAuthorshipKind.UNKNOWN

internal fun PublishingContent.normalizedText(): PublishingContent =
    copy(
        title = title.normalizedDiscussionBody(),
        body = body.normalizedDiscussionBody(),
        mentions = normalizeDiscussionMentions(body, mentions.orEmpty(), requireBoundary = false).takeIf(List<MentionReference>::isNotEmpty),
    )

private fun hasValidPublishingMentions(body: String, references: List<MentionReference>): Boolean {
    if (references.size > DISCUSSION_MENTION_LIMIT) return false
    if (references.isEmpty()) return true
    var previousEnd = 0
    val people = HashSet<String>()
    return references.all { reference ->
        val handle = "@${reference.handle}"
        val valid = reference.start >= previousEnd && reference.end == reference.start + handle.length &&
            body.startsWith(handle, reference.start) && people.add(reference.userId)
        previousEnd = reference.end
        valid
    }
}

private fun validUnicode(value: String): Boolean {
    var index = 0
    while (index < value.length) {
        val char = value[index++]
        if (char == '\u0000' || char.isLowSurrogate()) return false
        if (char.isHighSurrogate() && (index >= value.length || !value[index++].isLowSurrogate())) return false
    }
    return true
}

internal fun PublishingContent.withinTextLimits(limits: PublishingLimits): Boolean =
    validUnicode(title) && validUnicode(body) && '\n' !in title && '\r' !in title &&
        title.codePointCount(0, title.length) <= limits.titleMax.coerceAtMost(200L) &&
        body.codePointCount(0, body.length) <= limits.bodyMax.coerceAtMost(10_000L)

internal fun PublishingContent.readyText(limits: PublishingLimits): Boolean =
    canEditText() && readyWithMedia(limits)

private fun PublishingContent.readyWithMedia(limits: PublishingLimits): Boolean =
    withinTextLimits(limits) && (title.isNotEmpty() || body.isNotEmpty() || items.isNotEmpty()) &&
        authorship?.kind != WorkAuthorshipKind.UNKNOWN &&
        items.size <= limits.maxItems.coerceAtMost(50)

internal class PublishingModel(
    private val sources: PublishingSources,
    scope: CoroutineScope? = null,
    private val newRequestId: () -> String = RequestIdentity::next,
    private val timelineEntryId: String? = null,
    private val editDraftId: String? = null,
    private val threadId: String? = null,
) : ViewModel() {
    private val work = scope ?: viewModelScope
    val identity = sources.identity
    val photoPickerAvailable: Boolean get() = activePhotoStore() != null
    private val mutable = MutableStateFlow(PublishingViewState())
    val state = mutable.asStateFlow()
    private val mutableTransfer = MutableStateFlow<PublishingTransferProgress?>(null)
    val transfer = mutableTransfer.asStateFlow()
    private var operation: Job? = null
    private var persistence: Job? = null

    init {
        work.launch {
            sources.identity.map { it.publishingActor() }.distinctUntilChanged().collect { actor ->
                val old = mutable.value
                val hiding = publishingViewFor(actor)
                // Never put the former account's rows or editor back on screen.
                mutable.value = hiding
                operation?.cancelAndJoin()
                persistence?.cancelAndJoin()
                if (old.temporary && old.actor != null) {
                    old.journal?.photos.orEmpty().forEach { removeLocalPhoto(old.actor, it, sources.temporaryPhotos) }
                }
                if (actor != null && sources.identity.value.publishingActor() == actor) restore(actor)
            }
        }
    }

    private fun publishingViewFor(actor: PublishingActor?): PublishingViewState =
        PublishingViewState(actor = actor, busy = actor != null)

    private fun restore(actor: PublishingActor) {
        operation = work.launch {
            try {
                val journal = sources.recovery.read(actor.id)
                if (isCurrent(actor)) {
                    mutable.value = PublishingViewState(
                        actor = actor,
                        journal = journal,
                        screen = if (journal?.commandPending == true) PublishingScreen.EDIT else PublishingScreen.START,
                        busy = true,
                    )
                }
                val limits = sources.limits(actor)
                val draft = editDraftId?.let { sources.draft(actor, it) }
                update(actor) {
                    if (draft == null || journal?.commandPending == true) it.copy(limits = limits, busy = false)
                    else it.copy(limits = limits, busy = false, selectedDraft = draft, screen = PublishingScreen.DRAFTS)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                update(actor) { it.copy(busy = false, notice = PublishingNotice.LOAD_FAILED) }
            }
        }
    }

    fun retryAccess() {
        val actor = state.value.actor ?: return
        if (!state.value.busy && isCurrent(actor)) {
            mutable.value = state.value.copy(busy = true, notice = null)
            restore(actor)
        }
    }

    fun edit(temporary: Boolean = false, resumeOther: Boolean = false) {
        val view = state.value
        if (view.actor == null || view.limits == null || view.busy) return
        if (!isCurrent(view.actor)) return
        val saved = view.journal
        if (temporary && saved != null) return
        if (!resumeOther && !view.selectedStartTimeline && saved != null &&
            view.isDifferentContext(saved) && !saved.isEmptyLocalDraft()
        ) {
            mutable.value = view.copy(notice = PublishingNotice.OTHER_CONTEXT)
            return
        }
        val journal = when {
            saved == null -> PublishingJournal(emptyPublishingContent(timelineEntryId), threadId = threadId)
            (timelineEntryId != null || threadId != null) && saved.isEmptyLocalDraft() ->
                saved.copy(content = saved.content.copy(timelineEntryId = timelineEntryId), threadId = threadId)
            else -> saved
        }
        mutable.value = view.copy(
            screen = if (journal.photos.any { it.phase != PublishingPhotoPhase.READY }) {
                PublishingScreen.MEDIA
            } else {
                PublishingScreen.EDIT
            },
            journal = journal,
            temporary = temporary,
            photoProgressPaused = false,
            notice = null,
            receipt = null,
            reselecting = false,
            selectedStartTimeline = false,
        )
    }

    fun selectStartTimeline(expectedActor: PublishingActor, timelineId: String?) =
        launch(PublishingNotice.SAVE_FAILED) { actor ->
            if (actor != expectedActor || state.value.screen != PublishingScreen.START) return@launch
            val journal = state.value.journal ?: PublishingJournal(emptyPublishingContent(timelineEntryId), threadId = threadId)
            if (journal.threadId != null || journal.commandPending || journal.origin != null) return@launch
            if (journal.content.timelineEntryId != timelineId) {
                persist(actor, journal.copy(content = journal.content.copy(timelineEntryId = timelineId), dirty = true))
                update(actor) { it.copy(selectedStartTimeline = true) }
            }
        }

    fun showMedia() {
        val view = state.value
        val journal = view.journal ?: return
        if (view.busy || journal.commandPending) return
        mutable.value = view.copy(
            screen = if (journal.photos.isEmpty()) PublishingScreen.START else PublishingScreen.MEDIA,
            notice = null,
        )
    }

    fun showDescription() {
        val view = state.value
        if (view.screen == PublishingScreen.MEDIA && !view.busy) {
            mutable.value = view.copy(screen = PublishingScreen.EDIT, notice = null)
        }
    }

    fun chooseNewPhotos() {
        val view = state.value
        val journal = view.journal ?: return
        if (view.screen != PublishingScreen.MEDIA || view.busy || journal.commandPending) return
        mutable.value = view.copy(screen = PublishingScreen.START, reselecting = true, notice = null)
    }

    fun undoPhotoReselection() {
        val view = state.value
        if (!view.reselecting || view.busy) return
        mutable.value = view.copy(screen = PublishingScreen.MEDIA, reselecting = false)
    }

    private fun PublishingViewState.isDifferentContext(journal: PublishingJournal): Boolean =
        screen == PublishingScreen.START && (timelineEntryId != null || threadId != null) &&
            (journal.content.timelineEntryId != timelineEntryId || journal.threadId != threadId)

    private fun PublishingJournal.isEmptyLocalDraft(): Boolean =
        origin == null && !commandPending && !dirty && photos.isEmpty() &&
            content.normalizedText() == emptyPublishingContent(content.timelineEntryId)

    fun shouldConfirmTemporaryExit(view: PublishingViewState): Boolean =
        view.temporary && (view.screen == PublishingScreen.EDIT || view.screen == PublishingScreen.MEDIA) &&
            view.journal?.commandPending == false

    fun change(expectedActor: PublishingActor, content: PublishingContent) {
        val view = state.value
        val actor = view.actor ?: return
        val journal = view.journal ?: return
        if (actor != expectedActor || !isCurrent(actor) || !canEdit(view, journal) ||
            !content.canEditText() || content == journal.content
        ) return
        // Preserve complete input, including unsupported characters, so the UI can explain limits.
        val next = journal.copy(content = content, dirty = true)
        mutable.value = view.copy(journal = next, notice = null)
        persistSoon(actor, next)
    }

    private fun persistSoon(actor: PublishingActor, journal: PublishingJournal) {
        persistence?.cancel()
        if (state.value.temporary) return
        persistence = work.launch {
            delay(300)
            try {
                if (isCurrent(actor) && state.value.journal == journal) sources.recovery.write(actor.id, journal)
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                update(actor) {
                    if (it.journal == journal) it.copy(notice = PublishingNotice.SAVE_FAILED) else it
                }
            }
        }
    }

    fun change(expectedActor: PublishingActor, edit: (PublishingContent) -> PublishingContent) {
        val current = state.value.journal?.content ?: return
        change(expectedActor, edit(current))
    }

    fun changeBody(expectedActor: PublishingActor, text: String, references: List<MentionReference>) {
        change(expectedActor) { it.copy(body = text, mentions = references.takeIf(List<MentionReference>::isNotEmpty)) }
    }

    fun drafts(append: Boolean = false) = launch(PublishingNotice.LOAD_FAILED) { actor ->
        val view = state.value
        val page = if (append) view.nextDraftPage ?: return@launch else 1L
        update(actor) { it.copy(screen = PublishingScreen.DRAFTS, selectedDraft = null) }
        val received = sources.drafts(actor, page)
        update(actor) { current ->
            val items = if (append) (current.drafts.orEmpty() + received.items).distinctBy(PublishingDraftSummary::id) else received.items
            current.copy(
                drafts = items,
                nextDraftPage = if (received.page < received.totalPages) received.page + 1 else null,
            )
        }
    }

    fun selectDraft(expectedActor: PublishingActor, id: String) = launch(PublishingNotice.LOAD_FAILED) { actor ->
        if (expectedActor != actor) return@launch
        val draft = sources.draft(actor, id)
        update(actor) { it.copy(selectedDraft = draft, history = null) }
    }

    fun closeDraftPreview() {
        val view = state.value
        if (view.screen == PublishingScreen.DRAFTS && !view.busy) mutable.value = view.copy(selectedDraft = null, history = null)
    }

    fun resumeDraft() = launch(PublishingNotice.SAVE_FAILED) { actor ->
        val draft = state.value.selectedDraft ?: return@launch
        if (state.value.journal?.commandPending == true || state.value.journal?.dirty == true || !draft.usableDraft()) {
            update(actor) { it.copy(notice = PublishingNotice.UNSUPPORTED) }
            return@launch
        }
        val next = PublishingJournal(draft.content, origin = DraftOrigin(draft.id, draft.revision, draft.baseRevisionId))
        persist(actor, next)
        update(actor) { it.copy(screen = PublishingScreen.EDIT, selectedDraft = null, history = null) }
    }

    fun draftHistory(page: Int = 1) = launch(PublishingNotice.LOAD_FAILED) { actor ->
        val management = sources.management ?: return@launch
        val draft = state.value.selectedDraft ?: return@launch
        val history = management.history(actor, draft.id, page)
        update(actor) { it.copy(history = history) }
    }

    fun restoreSnapshot(expectedDraft: String, snapshotId: String, requestId: String) =
        launch(PublishingNotice.SAVE_FAILED) { actor ->
            val management = sources.management ?: return@launch
            val view = state.value
            val selection = view.selectedDraft ?: return@launch
            if (selection.id != expectedDraft || view.history?.items?.none { it.id == snapshotId } != false ||
                view.journal?.let { it.commandPending || it.dirty } == true
            ) return@launch
            val restored = management.restore(actor, expectedDraft, RestorePublishingSnapshot(snapshotId, requestId))
            if (!restored.usableDraft()) {
                update(actor) { it.copy(selectedDraft = restored, history = null, notice = PublishingNotice.UNSUPPORTED) }
                return@launch
            }
            persist(actor, PublishingJournal(restored.content, origin = DraftOrigin(restored.id, restored.revision, restored.baseRevisionId)))
            update(actor) { it.copy(screen = PublishingScreen.EDIT, selectedDraft = null, history = null) }
        }

    fun resolveConflict(expectedDraft: String, choice: PublishingConflictChoice, requestId: String) =
        launch(PublishingNotice.SAVE_FAILED) { actor ->
            val management = sources.management ?: return@launch
            val view = state.value
            val draft = view.selectedDraft ?: return@launch
            val conflict = draft.conflict ?: return@launch
            if (draft.id != expectedDraft || view.journal?.pendingSubmit != null) return@launch
            val resolved = management.resolve(actor, draft.id, ResolvePublishingConflict(conflict.id, choice, requestId))
            if (view.journal?.origin?.id == draft.id && resolved.usableDraft()) {
                val local = view.journal.photos
                persist(actor, PublishingJournal(resolved.content, origin = DraftOrigin(resolved.id, resolved.revision, resolved.baseRevisionId)))
                for (photo in local) removeLocalPhoto(actor, photo)
            }
            update(actor) { it.copy(selectedDraft = resolved, history = null, notice = null) }
        }

    fun showDraftConflict() = launch(PublishingNotice.LOAD_FAILED) { actor ->
        val origin = state.value.journal?.origin ?: return@launch
        val draft = sources.draft(actor, origin.id)
        update(actor) { it.copy(selectedDraft = draft, history = null, screen = PublishingScreen.DRAFTS) }
    }

    fun deleteDraft() = launch(PublishingNotice.SAVE_FAILED) { actor ->
        val draft = state.value.selectedDraft ?: return@launch
        if (draft.id == state.value.journal?.origin?.id || state.value.journal?.commandPending == true) {
            update(actor) { it.copy(notice = PublishingNotice.UNSUPPORTED) }
            return@launch
        }
        sources.deleteDraft(actor, draft.id, DeletePublishingDraft(newRequestId(), draft.revision))
        update(actor) { view -> view.copy(drafts = view.drafts?.filterNot { it.id == draft.id }, selectedDraft = null) }
    }

    fun clearEditor() = launch(PublishingNotice.SAVE_FAILED) { actor ->
        val view = state.value
        val journal = view.journal
        if (journal?.commandPending == true) return@launch
        val photos = journal?.photos.orEmpty()
        if (view.temporary && journal?.sessionId != null) {
            try {
                sources.discardSession(actor, journal.sessionId, newRequestId())
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                // An unreachable backend will expire the lease. Clear the local content now.
            }
        }
        persist(actor, null)
        for (photo in photos) removeLocalPhoto(actor, photo)
        update(actor) { it.copy(screen = PublishingScreen.START, temporary = false) }
    }

    fun saveDraft(onSaved: (() -> Unit)? = null) = launch(PublishingNotice.SAVE_FAILED) { actor ->
        if (state.value.temporary) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.pendingSubmit != null) return@launch
        val limits = state.value.limits ?: return@launch
        val content = journal.readyContent()
        if (content == null || !content.withinTextLimits(limits) || !journal.content.canEditText() ||
            (content.title.isEmpty() && content.body.isEmpty() && content.items.isEmpty())
        ) {
            update(actor) { it.copy(notice = PublishingNotice.INVALID) }
            return@launch
        }
        val origin = journal.origin
        if (origin == null) {
            val command = journal.pendingCreate ?: NewPublishingDraft(newRequestId(), content, PublishingDeviceClass.PHONE)
            val locked = journal.copy(pendingCreate = command)
            persist(actor, locked)
            val saved = sources.createDraft(actor, command)
            completeSave(actor, locked, saved)
        } else if (journal.pendingSnapshot != null) {
            resolveDraftSave(actor, journal)
        } else {
            val command = SavePublishingDraft(origin.revision, content, PublishingDeviceClass.PHONE)
            val locked = journal.copy(pendingSnapshot = command)
            persist(actor, locked)
            val result = sources.saveDraft(actor, origin.id, command)
            if (result.status == PublishingSaveStatus.SAVED) {
                completeSave(actor, locked, result.draft)
            } else if (result.status == PublishingSaveStatus.CONFLICT) {
                completeConflict(actor, locked)
            } else {
                update(actor) { it.copy(notice = PublishingNotice.SAVE_FAILED) }
            }
        }
        if (isCurrent(actor) && state.value.notice == PublishingNotice.SAVED) onSaved?.invoke()
    }

    private suspend fun resolveDraftSave(actor: PublishingActor, journal: PublishingJournal) {
        val origin = requireNotNull(journal.origin)
        val command = requireNotNull(journal.pendingSnapshot)
        val read = sources.draft(actor, origin.id)
        when {
            read.conflict != null -> completeConflict(actor, journal)
            read.revision > command.baseRevision && read.content == command.content -> completeSave(actor, journal, read)
            read.revision == command.baseRevision -> {
                // Only a real read of the unchanged base allows another explicit save.
                persist(actor, journal.copy(pendingSnapshot = null))
                update(actor) { it.copy(notice = PublishingNotice.SAVE_FAILED) }
            }
            else -> {
                // The explicit retry keeps the original base. B2 creates a conflict copy when
                // the base changed, preserving the server version and this device's payload.
                val outcome = sources.saveDraft(actor, origin.id, command)
                if (outcome.status == PublishingSaveStatus.SAVED) completeSave(actor, journal, outcome.draft)
                else completeConflict(actor, journal)
            }
        }
    }

    private suspend fun completeSave(actor: PublishingActor, journal: PublishingJournal, draft: PublishingDraft) {
        check(draft.conflict == null && draft.kind != PublishingDraftKind.UNKNOWN)
        val text = if (journal.photos.isEmpty()) {
            check(draft.content.canEditText())
            draft.content
        } else {
            check(draft.content.items == journal.readyContent()?.items)
            draft.content.copy(items = emptyList(), coverKey = null, coverCrop = null)
        }
        persist(
            actor,
            journal.copy(
                content = text,
                origin = DraftOrigin(draft.id, draft.revision, draft.baseRevisionId),
                pendingCreate = null,
                pendingSnapshot = null,
                dirty = false,
            ),
        )
        update(actor) { it.copy(notice = PublishingNotice.SAVED, drafts = null) }
    }

    private fun completeConflict(actor: PublishingActor, journal: PublishingJournal) {
        // The conflict keeps the pending device version intact. Resolve from a dedicated
        // conflict flow rather than overwriting the new account revision with this editor.
        update(actor) { it.copy(journal = journal, notice = PublishingNotice.CONFLICT) }
    }

    fun preview() {
        val view = state.value
        val actor = view.actor ?: return
        val journal = view.journal ?: return
        if (view.busy || !isCurrent(actor)) return
        val content = journal.content.normalizedText()
        if (journal.commandPending || (content.title.isEmpty() && content.body.isEmpty() &&
                content.items.isEmpty() && journal.photos.isEmpty())) {
            mutable.value = view.copy(notice = PublishingNotice.INVALID)
        } else {
            mutable.value = view.copy(screen = PublishingScreen.PREVIEW, notice = null)
        }
    }

    fun publish() = launch(PublishingNotice.FAILED) { actor ->
        val journal = state.value.journal ?: return@launch
        val limits = state.value.limits ?: return@launch
        val content = journal.readyContent() ?: return@launch
        if (state.value.screen !in setOf(PublishingScreen.EDIT, PublishingScreen.PREVIEW) ||
            journal.commandPending || !content.readyWithMedia(limits)
        ) return@launch
        val holder = resolveHolder(actor, journal)
        val command = PublishingSubmissionCommand(
            requestId = newRequestId(),
            holder = holder,
            baseRevisionId = journal.origin?.baseRevisionId,
            content = content.copy(timelineEntryId = null),
            threadId = journal.threadId,
            timelineEntryId = content.timelineEntryId,
        )
        if (!sources.readiness(actor, command).ready) {
            update(actor) { it.copy(notice = PublishingNotice.NOT_READY) }
            return@launch
        }
        val locked = requireNotNull(state.value.journal).copy(pendingSubmit = command)
        persist(actor, locked)
        submit(actor, locked, command)
    }

    fun checkSubmission(retry: Boolean) = launch(PublishingNotice.UNKNOWN_RESULT) { actor ->
        val journal = state.value.journal ?: return@launch
        val command = journal.pendingSubmit ?: return@launch
        val received = sources.receipt(actor, command.requestId)
        if (received != null) confirmed(actor, received)
        else if (retry) submit(actor, journal, command)
        else update(actor) { it.copy(notice = PublishingNotice.UNKNOWN_RESULT) }
    }

    private suspend fun submit(actor: PublishingActor, journal: PublishingJournal, command: PublishingSubmissionCommand) {
        try {
            when (val result = sources.submit(actor, command)) {
                is WorkSubmissionReceipt -> confirmed(actor, result)
                is PublishingNotReady -> {
                    persist(actor, journal.copy(pendingSubmit = null))
                    update(actor) { it.copy(notice = PublishingNotice.NOT_READY) }
                }
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: PublicApiFailure) {
            if (failure.status == 422) {
                val issue = when (failure.reason) {
                    "image_required" -> PublishingNotice.IMAGE_REQUIRED
                    "title_required" -> PublishingNotice.TITLE_REQUIRED
                    else -> PublishingNotice.INVALID
                }
                persist(actor, journal.copy(pendingSubmit = null))
                update(actor) { it.copy(notice = issue, screen = PublishingScreen.EDIT) }
            } else {
                reconcileUnknownSubmission(actor, command)
            }
        } catch (_: Exception) {
            reconcileUnknownSubmission(actor, command)
        }
    }

    private suspend fun reconcileUnknownSubmission(actor: PublishingActor, command: PublishingSubmissionCommand) {
        // The server may already have committed. No automatic re-send.
        update(actor) { it.copy(notice = PublishingNotice.UNKNOWN_RESULT) }
        sources.receipt(actor, command.requestId)?.let { confirmed(actor, it) }
    }

    private suspend fun confirmed(actor: PublishingActor, receipt: WorkSubmissionReceipt) {
        val photos = state.value.journal?.photos.orEmpty()
        persist(actor, null)
        for (photo in photos) removeLocalPhoto(actor, photo)
        update(actor) { it.copy(receipt = receipt, notice = null, screen = PublishingScreen.START, drafts = null, temporary = false) }
    }

    fun photoFile(actor: PublishingActor, key: String): File? =
        if (isCurrent(actor)) activePhotoStore()?.file(actor.id, key) else null

    fun pickPhotos(
        expectedActor: PublishingActor,
        picked: List<Uri>,
        onCompletion: (() -> Unit)? = null,
    ) = launch(PublishingNotice.PHOTO_FAILED, onCompletion = onCompletion) { actor ->
        if (actor != expectedActor) return@launch
        val store = activePhotoStore() ?: return@launch
        val limits = state.value.limits ?: return@launch
        val view = state.value
        val current = view.journal ?: PublishingJournal(emptyPublishingContent(timelineEntryId), threadId = threadId)
        if (current.commandPending || current.content.items.isNotEmpty() || !current.content.canEditText()) return@launch
        val replacement = current.photos.takeIf { view.reselecting }.orEmpty()
        val retainedCount = current.photos.size - replacement.size
        val capacity = (limits.maxItems.coerceAtMost(if (current.threadId != null) 3 else 50) - retainedCount).coerceAtLeast(0)
        var rejected = false
        var accepted = false
        for (uri in picked.distinct().take(capacity)) {
            if (!isCurrent(actor)) break
            val prepared = try {
                store.prepare(actor.id, uri, limits.standardComponentMaxBytes)
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                rejected = true
                continue
            }
            try {
                val journal = state.value.journal ?: current
                val kept = if (accepted || replacement.isEmpty()) journal else journal.copy(
                    photos = emptyList(), coverPhotoKey = null, coverPhotoCrop = null,
                )
                persist(actor, kept.copy(photos = kept.photos + LocalPublishingPhoto(prepared, newRequestId()), dirty = true))
                update(actor) { it.copy(screen = PublishingScreen.MEDIA, reselecting = false) }
                if (!accepted) for (old in replacement) removeLocalPhoto(actor, old)
                accepted = true
            } catch (failure: Exception) {
                withContext(NonCancellable) {
                    // A cancelled UI job can finish the atomic write before returning.
                    val saved = if (state.value.temporary) state.value.journal?.photos?.any { it.key == prepared.key } == true
                    else sources.recovery.read(actor.id)?.photos?.any { it.key == prepared.key } == true
                    if (!saved) store.remove(actor.id, prepared.key)
                }
                throw failure
            }
        }
        if (rejected || picked.size > capacity) update(actor) { it.copy(notice = PublishingNotice.PHOTO_FAILED) }
    }

    fun movePhoto(expectedActor: PublishingActor, key: String, offset: Int) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.commandPending) return@launch
        val index = journal.photos.indexOfFirst { it.key == key }
        val destination = index + offset
        if (index < 0 || destination !in journal.photos.indices) return@launch
        val reordered = journal.photos.toMutableList()
        reordered.add(destination, reordered.removeAt(index))
        persist(actor, journal.withPhotoEdits(reordered))
    }

    fun rotatePhoto(expectedActor: PublishingActor, key: String) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.commandPending) return@launch
        val item = journal.photos.firstOrNull { it.key == key } ?: return@launch
        val rotated = item.edit.copy(rotation = (item.edit.rotation + 90) % 360, crop = null)
        replacePhoto(actor, item.copy(edit = rotated.withPublishingFeed(item.edit.feed)))
    }

    fun cropPhotos(
        expectedActor: PublishingActor,
        key: String,
        preset: PublishingCropPreset?,
        all: Boolean,
        selectedCrop: PublishingCrop? = null,
    ) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.commandPending || journal.photos.none { it.key == key }) return@launch
        if (all && (preset == null || preset == PublishingCropPreset.ORIGINAL)) return@launch
        if (selectedCrop != null && (
                selectedCrop.width < MIN_PUBLISHING_CROP || selectedCrop.height < MIN_PUBLISHING_CROP ||
                    selectedCrop.x + selectedCrop.width > 1.000000001 || selectedCrop.y + selectedCrop.height > 1.000000001
                )
        ) return@launch
        val targets = if (all) journal.photos else journal.photos.filter { it.key == key }
        if (targets.any { preset?.supports(it.sourceSize, it.edit.rotation) == false }) return@launch
        val before = targets.associate { it.key to it.edit }
        val after = targets.associate {
            val crop = if (it.key == key && selectedCrop != null) selectedCrop else preset?.centeredCrop(it.sourceSize, it.edit.rotation)
            it.key to it.edit.copy(crop = crop).withPublishingFeed(it.edit.feed)
        }
        if (before == after) return@launch
        val photos = journal.photos.map { photo -> after[photo.key]?.let { photo.copy(edit = it) } ?: photo }
        persist(actor, journal.withPhotoEdits(photos))
        update(actor) { it.copy(cropUndo = PublishingCropUndo(before, after)) }
    }

    fun undoCrop(expectedActor: PublishingActor) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val view = state.value
        val journal = view.journal ?: return@launch
        val undo = view.cropUndo ?: return@launch
        if (journal.commandPending) return@launch
        val restored = journal.photos.map { photo ->
            val previous = undo.before[photo.key]
            if (previous != null && undo.after[photo.key] == photo.edit) photo.copy(edit = previous) else photo
        }
        if (restored != journal.photos) persist(actor, journal.withPhotoEdits(restored))
        update(actor) { it.copy(cropUndo = null) }
    }

    fun chooseCover(expectedActor: PublishingActor, key: String) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.commandPending || journal.photos.none { it.key == key }) return@launch
        val currentCrop = journal.coverPhotoCrop.takeIf { journal.coverPhoto?.key == key }
        persist(actor, journal.copy(coverPhotoKey = key, coverPhotoCrop = currentCrop, dirty = true))
    }

    fun frameCover(expectedActor: PublishingActor, key: String, crop: PublishingCrop?) =
        launch(PublishingNotice.PHOTO_FAILED) { actor ->
            if (actor != expectedActor) return@launch
            val journal = state.value.journal ?: return@launch
            if (journal.commandPending || journal.coverPhoto?.key != key) return@launch
            if (crop != null && (crop.width < 0.01 || crop.height < 0.01)) return@launch
            persist(actor, journal.copy(coverPhotoKey = key, coverPhotoCrop = crop, dirty = true))
        }

    fun frameFeed(expectedActor: PublishingActor, key: String, framing: PublishingFeed) =
        launch(PublishingNotice.PHOTO_FAILED) { actor ->
            if (actor != expectedActor) return@launch
            val journal = state.value.journal ?: return@launch
            if (journal.commandPending) return@launch
            val photo = journal.photos.firstOrNull { it.key == key } ?: return@launch
            if (!photo.isTallerThanFeed(journal.feedStageRatio)) return@launch
            val edit = photo.edit.withPublishingFeed(framing)
            if (edit != photo.edit) replacePhoto(actor, photo.copy(edit = edit))
        }

    fun removePhoto(expectedActor: PublishingActor, key: String) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.commandPending) return@launch
        val item = journal.photos.firstOrNull { it.key == key } ?: return@launch
        if (item.itemId != null && journal.origin == null) {
            val cancelId = item.cancelId ?: newRequestId()
            replacePhoto(actor, item.copy(cancelId = cancelId))
            sources.cancelItem(actor, item.itemId, cancelId)
        }
        val latest = requireNotNull(state.value.journal)
        persist(actor, latest.withPhotoEdits(latest.photos.filterNot { it.key == key }).copy(
            coverPhotoKey = latest.coverPhotoKey.takeUnless { it == key },
        ))
        removeLocalPhoto(actor, item)
    }

    fun uploadPhotos(expectedActor: PublishingActor) = launch(PublishingNotice.PHOTO_FAILED, transferring = true) { actor ->
        if (actor != expectedActor) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.commandPending || journal.photos.isEmpty()) return@launch
        update(actor) { it.copy(photoProgressPaused = false) }
        val holder = resolveHolder(actor, journal)
        for ((index, queued) in journal.photos.withIndex()) {
            val photo = state.value.journal?.photos?.firstOrNull { it.key == queued.key } ?: continue
            if (photo.phase == PublishingPhotoPhase.READY || photo.cancelId != null) continue
            val progress = PublishingTransferProgress(actor, index + 1, journal.photos.size, 0, photo.prepared.length)
            mutableTransfer.value = progress
            transferPhoto(actor, holder, photo, progress)
        }
    }

    fun pauseUpload() {
        val view = state.value
        if (view.uploading) {
            mutable.value = view.copy(photoProgressPaused = true)
            operation?.cancel()
        }
    }

    fun retryProcessing(expectedActor: PublishingActor, key: String) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val photo = state.value.journal?.takeUnless(PublishingJournal::commandPending)?.photos?.firstOrNull {
            it.key == key && it.phase == PublishingPhotoPhase.FAILED && it.cancelId == null
        } ?: return@launch
        val id = photo.itemId ?: return@launch
        val result = sources.retryItemProcessing(actor, id, newRequestId())
        replacePhoto(actor, photo.observe(result))
        update(actor) { it.copy(photoProgressPaused = false) }
    }

    private suspend fun transferPhoto(
        actor: PublishingActor, holder: PublishingHolder, saved: LocalPublishingPhoto,
        progress: PublishingTransferProgress,
    ) {
        val local = saved.prepared
        val registered = saved.itemId?.let { sources.item(actor, it) } ?: sources.registerImage(
            actor, RegisterStandardImage(saved.registerId, holder, local.length, local.contentType, local.outcome),
        )
        var photo = saved.observe(registered)
        var component = photo.component(registered)
        replacePhoto(actor, photo)
        if (component.state == PublishingComponentState.RECEIVED || component.state == PublishingComponentState.VERIFIED) {
            settlePhoto(actor, photo)
            return
        }
        if (component.state == PublishingComponentState.RECEIVING) {
            val previous = photo.attemptId ?: error("The previous upload attempt is unknown")
            val resetId = photo.resetId ?: newRequestId()
            replacePhoto(actor, photo.copy(resetId = resetId))
            sources.resetStill(actor, requireNotNull(photo.itemId), ResetPublishingComponent(resetId, previous))
            // A replay can return an old reset result; re-read the component before re-sending.
            val current = sources.item(actor, requireNotNull(photo.itemId))
            photo = photo.observe(current)
            component = photo.component(current)
            replacePhoto(actor, photo)
        }
        if (component.state != PublishingComponentState.AWAITING) return
        val prepared = activePhotoStore()?.file(actor.id, photo.key) ?: error("Original photo access was lost")
        check(prepared.isFile && prepared.length() == local.length)
        val attemptId = newRequestId()
        photo = photo.copy(attemptId = attemptId, phase = PublishingPhotoPhase.UNCONFIRMED)
        replacePhoto(actor, photo)
        val sent = AtomicLong()
        val response = try {
            sources.uploadStill(
                actor, component.id, attemptId, local.length,
                open = { prepared.inputStream() },
                bytesSent = {
                    sent.set(it)
                    if (isCurrent(actor)) mutableTransfer.value = progress.copy(bytesSent = it)
                },
            )
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: PublicApiFailure) {
            if (failure.status < 500 || sent.get() != local.length) throw failure
            confirmSentPhoto(actor, photo)
            return
        } catch (failure: Exception) {
            if (sent.get() != local.length) throw failure
            confirmSentPhoto(actor, photo)
            return
        }
        check(response.sha256 == local.digest)
        val received = photo.observe(response.item)
        replacePhoto(actor, received)
        settlePhoto(actor, received)
    }

    private suspend fun confirmSentPhoto(actor: PublishingActor, photo: LocalPublishingPhoto) {
        val id = requireNotNull(photo.itemId)
        val confirmed = withTimeoutOrNull(30_000) {
            var result = photo.observe(sources.item(actor, id))
            while (result.phase == PublishingPhotoPhase.UNCONFIRMED && isCurrent(actor)) {
                delay(1_000)
                result = photo.observe(sources.item(actor, id))
            }
            result
        }
        if (confirmed != null) {
            replacePhoto(actor, confirmed)
            settlePhoto(actor, confirmed)
        }
    }

    private suspend fun settlePhoto(actor: PublishingActor, photo: LocalPublishingPhoto) {
        if (photo.phase != PublishingPhotoPhase.PROCESSING) return
        val id = requireNotNull(photo.itemId)
        val progress = try {
            sources.itemProgress(actor, id)
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            // The upload is already confirmed. The visible editor will retry the progress read.
            return
        }
        replacePhoto(actor, photo.observe(progress))
    }

    /** The visible editor monitors verified uploads without holding the editor's write operation. */
    suspend fun observePhotoProgress() {
        state.map { view ->
            val actor = view.actor ?: return@map null
            val journal = view.progressJournal() ?: return@map null
            val items = journal.photos.filter { it.needsProgress }.mapNotNull { it.itemId }
            if (items.isEmpty()) null else actor to items
        }.distinctUntilChanged().collectLatest { watched ->
            if (watched == null) return@collectLatest
            val (actor, items) = watched
            var healthy = 0
            var failures = 0
            while (isCurrent(actor)) {
                delay(if (failures == 0) PHOTO_PROGRESS_DELAYS[healthy] else PHOTO_PROGRESS_RETRY_DELAYS[failures - 1])
                var failed = false
                for (id in items) {
                    if (!isCurrent(actor)) break
                    try {
                        val progress = sources.itemProgress(actor, id)
                        currentCoroutineContext().ensureActive()
                        acceptPhotoProgress(actor, id, progress)
                    } catch (failure: CancellationException) {
                        throw failure
                    } catch (_: Exception) {
                        failed = true
                    }
                }
                if (failed) failures = (failures + 1).coerceAtMost(PHOTO_PROGRESS_RETRY_DELAYS.size)
                else {
                    healthy = if (failures > 0) 0 else (healthy + 1).coerceAtMost(PHOTO_PROGRESS_DELAYS.lastIndex)
                    failures = 0
                }
            }
        }
    }

    private fun acceptPhotoProgress(actor: PublishingActor, id: String, progress: PublishingMediaProgress) {
        val view = state.value
        val journal = view.progressJournal() ?: return
        if (!isCurrent(actor)) return
        val photo = journal.photos.firstOrNull { it.itemId == id && it.needsProgress } ?: return
        val updated = photo.observe(progress)
        if (photo == updated) return
        val next = journal.copy(photos = journal.photos.map { if (it.key == updated.key) updated else it })
        mutable.value = view.copy(journal = next)
        persistSoon(actor, next)
    }

    private fun PublishingViewState.progressJournal(): PublishingJournal? = journal?.takeIf {
        !busy && !photoProgressPaused && !it.commandPending &&
            screen != PublishingScreen.START && screen != PublishingScreen.DRAFTS
    }

    private suspend fun resolveHolder(actor: PublishingActor, journal: PublishingJournal): PublishingHolder {
        journal.origin?.let { return PublishingHolder(draftId = it.id) }
        if (journal.sessionId != null) {
            val renewed = sources.renewSession(actor, journal.sessionId)
            check(renewed.state == PublishingSessionState.ACTIVE)
            return PublishingHolder(sessionId = renewed.id)
        }
        val requestId = journal.sessionRequestId ?: newRequestId()
        persist(actor, journal.copy(sessionRequestId = requestId))
        val opened = sources.createSession(actor, CreatePublishingSession(requestId, null))
        check(opened.state == PublishingSessionState.ACTIVE)
        persist(actor, journal.copy(sessionRequestId = requestId, sessionId = opened.id))
        return PublishingHolder(sessionId = opened.id)
    }

    private fun PublishingJournal.readyContent(): PublishingContent? {
        if (photos.any { it.phase != PublishingPhotoPhase.READY || it.cancelId != null }) return null
        val content = content.normalizedText()
        if (photos.isEmpty()) return content
        return content.copy(
            items = photos.map(LocalPublishingPhoto::contentItem),
            coverKey = coverPhoto?.key,
            coverCrop = coverPhotoCrop,
        )
    }

    private suspend fun replacePhoto(actor: PublishingActor, photo: LocalPublishingPhoto) {
        val journal = requireNotNull(state.value.journal)
        check(journal.photos.any { it.key == photo.key })
        persist(actor, journal.withPhotoEdits(journal.photos.map { if (it.key == photo.key) photo else it }))
    }

    private fun activePhotoStore() = if (state.value.temporary) sources.temporaryPhotos else sources.photos

    private suspend fun removeLocalPhoto(
        actor: PublishingActor, photo: LocalPublishingPhoto, store: PublishingPhotoStore? = activePhotoStore(),
    ) {
        try {
            store?.remove(actor.id, photo.key)
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            // A failed local cleanup must not change a confirmed publishing result.
        }
    }

    fun back(onClose: () -> Unit) {
        val view = state.value
        if (view.busy) return
        when {
            view.selectedDraft != null -> closeDraftPreview()
            view.screen == PublishingScreen.PREVIEW -> mutable.value = view.copy(screen = PublishingScreen.EDIT, notice = null)
            view.screen == PublishingScreen.EDIT && view.journal?.photos?.isNotEmpty() == true &&
                view.journal.commandPending == false -> showMedia()
            view.reselecting -> undoPhotoReselection()
            view.temporary -> if (view.journal?.pendingSubmit != null) {
                mutable.value = view.copy(notice = PublishingNotice.UNKNOWN_RESULT)
            }
            view.screen != PublishingScreen.START -> {
                val actor = view.actor ?: return
                launch(PublishingNotice.SAVE_FAILED) {
                    val latest = state.value
                    persist(actor, latest.journal)
                    update(actor) { it.copy(screen = PublishingScreen.START, notice = null) }
                }
            }
            else -> onClose()
        }
    }

    fun canEdit(view: PublishingViewState, journal: PublishingJournal): Boolean =
        !view.busy && view.limits != null && !journal.commandPending && journal.content.canEditText()

    private fun PublishingDraft.usableDraft(): Boolean =
        (kind == PublishingDraftKind.NEW || kind == PublishingDraftKind.EDIT) && conflict == null && content.canEditText()

    private fun launch(
        error: PublishingNotice,
        transferring: Boolean = false,
        onCompletion: (() -> Unit)? = null,
        block: suspend (PublishingActor) -> Unit,
    ) {
        val view = state.value
        val actor = view.actor
        if (actor == null || !isCurrent(actor) || view.busy || view.limits == null) {
            onCompletion?.invoke()
            return
        }
        mutable.value = view.copy(busy = true, uploading = transferring, notice = null)
        val task = work.launch {
            try {
                persistence?.cancelAndJoin()
                check(isCurrent(actor))
                block(actor)
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                update(actor) {
                    val issue = if (it.journal?.pendingSubmit != null) PublishingNotice.UNKNOWN_RESULT else error
                    it.copy(notice = issue)
                }
            } finally {
                if (transferring) mutableTransfer.value = null
                update(actor) { it.copy(busy = false, uploading = false) }
            }
        }
        operation = task
        if (onCompletion != null) task.invokeOnCompletion { onCompletion() }
    }

    private suspend fun persist(actor: PublishingActor, journal: PublishingJournal?) {
        check(isCurrent(actor))
        if (!state.value.temporary) sources.recovery.write(actor.id, journal)
        check(isCurrent(actor))
        update(actor) { it.copy(journal = journal) }
    }

    private fun isCurrent(actor: PublishingActor): Boolean =
        mutable.value.actor == actor && sources.identity.value.publishingActor() == actor

    private inline fun update(actor: PublishingActor, change: (PublishingViewState) -> PublishingViewState) {
        if (isCurrent(actor)) mutable.value = change(mutable.value)
    }

    private companion object {
        val PHOTO_PROGRESS_DELAYS = longArrayOf(1_000, 2_000, 3_000, 5_000)
        val PHOTO_PROGRESS_RETRY_DELAYS = longArrayOf(5_000, 8_000, 13_000, 20_000, 30_000)
    }
}
