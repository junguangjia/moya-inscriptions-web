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
import com.artvenn.model.PublishingComponentRole
import com.artvenn.model.PublishingComponentState
import com.artvenn.model.PublishingConflictChoice
import com.artvenn.model.PublishingContent
import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingFeed
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingSnapshotPage
import com.artvenn.model.CompletePublishingDirectUpload
import com.artvenn.model.PUBLISHING_DIRECT_MAX_BYTES
import com.artvenn.model.PublishingDirectStatus
import com.artvenn.model.PublishingUploadReceipt
import com.artvenn.model.RegisterOriginalAppleLivePhoto
import com.artvenn.model.RegisterOriginalImage
import com.artvenn.model.RegisterOriginalMotionPhoto
import com.artvenn.model.RegisterStandardImage
import com.artvenn.model.RegisterStandardLivePhoto
import com.artvenn.model.SignPublishingDirectPart
import com.artvenn.model.StartPublishingDirectUpload
import com.artvenn.model.ResetPublishingComponent
import com.artvenn.model.PublishingDeviceClass
import com.artvenn.model.PublishingDraft
import com.artvenn.model.PublishingDraftKind
import com.artvenn.model.PublishingDraftSummary
import com.artvenn.model.PublishingHolder
import com.artvenn.model.PublishingItemKind
import com.artvenn.model.PublishingLimits
import com.artvenn.model.PublishingMediaItem
import com.artvenn.model.PublishingMediaProgress
import com.artvenn.model.PublishingMediaState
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
import com.artvenn.network.OriginalPartReceiptTimeout
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.PublicApiUnreachable
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

internal enum class PublishingScreen { START, MEDIA, EDIT, DRAFTS, PREVIEW }

internal enum class PublishingNotice {
    LOAD_FAILED, SAVE_FAILED, SAVED, CONFLICT, INVALID, UNSUPPORTED, NOT_READY, UNKNOWN_RESULT, FAILED, PHOTO_FAILED,
    DISK_LOW, OTHER_CONTEXT, IMAGE_REQUIRED, TITLE_REQUIRED, NO_CLIPBOARD_IMAGE, LIVE_COUNTERPART_REQUIRED, STANDARD_MOTION_UNAVAILABLE,
}

internal data class PublishingTransferProgress(
    val actor: PublishingActor,
    val current: Int,
    val total: Int,
    val bytesSent: Long,
    val length: Long,
    val transferToken: Any = Any(),
)

internal data class PublishingCropUndo(
    val before: Map<String, PublishingEdit>,
    val after: Map<String, PublishingEdit>,
    val coverKey: String?,
    val coverCrop: PublishingCrop?,
    val rotation: Boolean,
)

// Like the phone editor, hide one item while leaving its durable journal and upload untouched.
internal class PublishingRemoval(val key: String, val position: Int)

internal const val PUBLISHING_UNDO_MS = 4_200L

internal fun PublishingViewState.visibleAlbumState(): PublishingViewState {
    val removal = pendingRemoval ?: return this
    val saved = journal ?: return this
    val visible = saved.album.filterNot { it.key == removal.key }
    return copy(
        screen = if (visible.isEmpty()) PublishingScreen.START else PublishingScreen.MEDIA,
        pendingRemoval = removal.takeUnless { busy },
        journal = saved.withAlbum(visible),
        busy = true,
    )
}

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
    val queued: Boolean = false,
    val photoProgressPaused: Boolean = false,
    val cropUndo: PublishingCropUndo? = null,
    val pendingRemoval: PublishingRemoval? = null,
    val notice: PublishingNotice? = null,
    val receipt: WorkSubmissionReceipt? = null,
    val temporary: Boolean = false,
    val reselecting: Boolean = false,
    val selectedStartTimeline: Boolean = false,
    val localReady: Boolean = false,
    val checkingLimits: Boolean = false,
    val importing: Boolean = false,
    val importPrompt: ImportPrompt? = null,
) {
    override fun toString(): String = "PublishingViewState"
}

/** A completed external selection only lives as long as this editor's model. */
internal class PublishingPickerResult(
    val owner: PublishingActor,
    val target: List<String?>,
    val original: Boolean,
    val reselecting: Boolean,
    val images: List<Uri>,
)

internal fun emptyPublishingContent(timelineEntryId: String? = null): PublishingContent = PublishingContent(
    title = "", body = "", authorship = null, visibility = PublishingVisibility.PUBLIC,
    items = emptyList(), coverKey = null, coverCrop = null, timelineEntryId = timelineEntryId,
)

/** Unknown wire values cannot be written back as an edit. */
internal fun PublishingContent.canEditText(): Boolean =
    items.all {
        val label = if (it.kind == PublishingItemKind.LIVE) "live" else "photo"
        it.kind != PublishingItemKind.UNKNOWN && it.qualityMode != PublishingQuality.UNKNOWN &&
            (it.itemId != null || it.qualityMode != PublishingQuality.LEGACY && (it.pendingLabel == null || it.pendingLabel == label))
    } &&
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
    private var timelineEntryId: String? = null,
    private val editDraftId: String? = null,
    private var threadId: String? = null,
    private val receiptClock: TimeSource = TimeSource.Monotonic,
) : ViewModel() {
    private val work = scope ?: viewModelScope
    val identity = sources.identity
    val photoPickerAvailable: Boolean get() = activePhotoStore() != null
    private val mutable = MutableStateFlow(PublishingViewState())
    val state = mutable.asStateFlow()
    private val mutableTransfer = MutableStateFlow<PublishingTransferProgress?>(null)
    val transfer = mutableTransfer.asStateFlow()
    private val returnedPicker = MutableStateFlow<PublishingPickerResult?>(null)
    val pickerResult = returnedPicker.asStateFlow()
    private var operation: Job? = null
    private var access: Job? = null
    private var uploadOperation: Job? = null
    private var queuedPublication: Job? = null
    private var persistence: Job? = null
    private val journalWrites = Mutex()
    private var retainedItems: Map<String, PublishingMediaItem> = emptyMap()

    private data class PhotoUpload(
        val actor: PublishingActor,
        val origin: DraftOrigin?,
        val threadId: String?,
        val temporary: Boolean,
        val store: PublishingPhotoStore?,
    )

    init {
        work.launch {
            // Returning from the system picker or camera briefly withdraws confirmation.
            // Hide the editor during the check, retaining only an idle draft for the same
            // account and revision, including unsaved text and private temporary photos.
            var paused: PublishingViewState? = null
            sources.identity.map { login ->
                val owner = login.accountId?.let { PublishingActor(it, login.revision) }
                owner to login.publishingActor()
            }.distinctUntilChanged().collect { (owner, actor) ->
                val old = paused ?: mutable.value
                val sameOwner = owner != null && old.actor == owner
                val checking = sameOwner && actor == null
                val pendingReceipt = checking && old.temporary && old.journal?.pendingSubmit != null
                val hold = checking && old.journal != null && !old.busy && old.pendingRemoval == null &&
                    !old.journal.commandPending &&
                    (old.screen == PublishingScreen.START || old.screen == PublishingScreen.MEDIA ||
                        old.screen == PublishingScreen.EDIT || old.screen == PublishingScreen.PREVIEW)
                val resume = sameOwner && paused != null && actor != null
                // A resumed draft may outlive the operation, but consent to submit may not.
                paused = when {
                    // A temporary journal has no disk copy. Keep the existing request for
                    // an explicit receipt check, even if a submit was interrupted in flight.
                    pendingReceipt -> old.copy(
                        queued = false, uploading = false, busy = false,
                        screen = PublishingScreen.EDIT, notice = PublishingNotice.UNKNOWN_RESULT,
                    )
                    hold -> old.copy(
                        queued = false, uploading = false,
                        photoProgressPaused = old.uploading || old.photoProgressPaused,
                        notice = if (old.queued) PublishingNotice.NOT_READY else old.notice,
                    )
                    else -> null
                }
                if (returnedPicker.value?.owner != owner) returnedPicker.value = null
                val hiding = publishingViewFor(actor)
                // Never put the former account's rows or editor back on screen.
                mutable.value = hiding
                retainedItems = emptyMap()
                mutableTransfer.value = null
                queuedPublication?.cancelAndJoin()
                uploadOperation?.cancelAndJoin()
                access?.cancelAndJoin()
                operation?.cancelAndJoin()
                persistence?.cancelAndJoin()
                if (paused != null) return@collect
                if (!resume && old.temporary && old.actor != null) {
                    old.journal?.photos.orEmpty().forEach { removeLocalPhoto(old.actor, it, sources.temporaryPhotos) }
                }
                if (actor == null || sources.identity.value.publishingActor() != actor) return@collect
                if (resume) {
                    mutable.value = old.copy(limits = null, checkingLimits = true, busy = editDraftId != null)
                    if (old.journal?.dirty == true && !old.temporary) persistSoon(actor)
                }
                restore(actor, reload = !resume, resuming = resume)
            }
        }
    }

    private fun publishingViewFor(actor: PublishingActor?): PublishingViewState =
        PublishingViewState(actor = actor, busy = actor != null)

    private fun restore(actor: PublishingActor, reload: Boolean = true, resuming: Boolean = false) {
        access = work.launch {
            try {
                if (reload) {
                    val local = sources.recovery.read(actor.id)
                    if (!isCurrent(actor)) return@launch
                    val pending = local?.commandPending == true
                    // A cloud edit entry must still reconcile the requested draft before changing it.
                    mutable.value = PublishingViewState(
                        actor = actor, journal = local, localReady = editDraftId == null && !pending,
                        screen = if (pending) PublishingScreen.EDIT else PublishingScreen.START,
                        busy = editDraftId != null, checkingLimits = true,
                    )
                }
                val limits = sources.limits(actor)
                if (!isCurrent(actor)) return@launch
                val draft = editDraftId?.let { sources.draft(actor, it) }
                if (draft != null) rememberRetainedMedia(actor, draft)
                update(actor) {
                    val journal = it.journal
                    val loaded = it.copy(limits = limits, busy = if (editDraftId == null) it.busy else false, checkingLimits = false)
                    when {
                        draft == null || journal?.commandPending == true -> loaded
                        resuming && journal?.origin?.let { origin ->
                            origin.id == draft.id && origin.revision == draft.revision
                        } == true && canResumeDraft(loaded, draft) -> loaded
                        journal?.dirty == true && canResumeDraft(loaded, draft) ->
                            loaded.copy(screen = journal.editorScreen())
                        else -> loaded.copy(selectedDraft = draft, screen = PublishingScreen.DRAFTS)
                    }
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                update(actor) { it.copy(busy = it.localReady && it.busy, checkingLimits = false,
                    notice = it.notice ?: PublishingNotice.LOAD_FAILED) }
            }
        }
    }

    /** Reopening from the queue does not bind the next draft to the previous launch.
     * The already confirmed draft always uses its own immutable associations. */
    fun bindCreationEntry(timeline: String?, thread: String?) {
        timelineEntryId = timeline
        threadId = thread
    }

    fun retryAccess() {
        val actor = state.value.actor ?: return
        val view = state.value
        if (!view.busy && !view.checkingLimits && !view.uploading && view.pendingRemoval == null && isCurrent(actor)) {
            mutable.value = view.copy(busy = !view.localReady, checkingLimits = true, notice = null)
            restore(actor, reload = !view.localReady)
        }
    }

    fun edit(temporary: Boolean = false, resumeOther: Boolean = false) {
        val view = state.value
        if (view.actor == null || (view.limits == null && (!view.localReady || temporary)) || view.queued || view.busy || view.uploading || view.pendingRemoval != null) return
        if (!isCurrent(view.actor)) return
        val saved = view.journal
        if (temporary && saved != null) return
        if (!resumeOther && needsOriginalDraft(view)) {
            mutable.value = view.copy(notice = PublishingNotice.OTHER_CONTEXT)
            return
        }
        val journal = journalAtEntry(view)
        mutable.value = view.copy(
            screen = if (view.limits == null) PublishingScreen.EDIT else journal.editorScreen(),
            journal = journal,
            temporary = view.temporary || temporary,
            photoProgressPaused = false,
            notice = null,
            receipt = null,
            reselecting = false,
            selectedStartTimeline = false,
        )
    }

    private fun PublishingJournal.editorScreen(): PublishingScreen =
        if (photos.any { it.phase != PublishingPhotoPhase.READY }) PublishingScreen.MEDIA else PublishingScreen.EDIT

    fun selectStartTimeline(expectedActor: PublishingActor, timelineId: String?) =
        launch(PublishingNotice.SAVE_FAILED) { actor ->
            if (actor != expectedActor || state.value.screen != PublishingScreen.START) return@launch
            if (needsOriginalDraft(state.value)) {
                update(actor) { it.copy(notice = PublishingNotice.OTHER_CONTEXT) }
                return@launch
            }
            val journal = journalAtEntry(state.value)
            if (journal.threadId != null || journal.commandPending || journal.origin != null) return@launch
            if (journal.content.timelineEntryId != timelineId) {
                persist(actor, journal.copy(content = journal.content.copy(timelineEntryId = timelineId), dirty = true))
                update(actor) { it.copy(selectedStartTimeline = true) }
            }
        }

    fun showMedia() {
        val view = state.value
        val journal = view.journal ?: return
        if (view.queued || view.busy || view.pendingRemoval != null || journal.commandPending) return
        mutable.value = view.copy(
            screen = if (journal.album.isEmpty()) PublishingScreen.START else PublishingScreen.MEDIA,
            notice = null,
        )
    }

    fun showDescription() {
        val view = state.value
        if (view.screen == PublishingScreen.MEDIA && !view.busy && view.pendingRemoval == null) {
            mutable.value = view.copy(screen = PublishingScreen.EDIT, notice = null, cropUndo = null)
        }
    }

    fun chooseNewPhotos() {
        val view = state.value
        val journal = view.journal ?: return
        if (view.screen != PublishingScreen.MEDIA || !canEditPhotos(view, journal)) return
        mutable.value = view.copy(screen = PublishingScreen.START, reselecting = true, notice = null, cropUndo = null)
    }

    fun undoPhotoReselection() {
        val view = state.value
        if (!view.reselecting || view.busy) return
        mutable.value = view.copy(screen = PublishingScreen.MEDIA, reselecting = false)
    }

    // The launch and the eventual return from a picker must both agree with the draft.
    // An explicit resume or reselection inside the editor retains the original context.
    internal fun needsOriginalDraft(
        view: PublishingViewState,
        timeline: String? = timelineEntryId,
        thread: String? = threadId,
    ): Boolean {
        val saved = view.journal ?: return false
        return view.screen == PublishingScreen.START && !view.reselecting && !view.selectedStartTimeline &&
            (timeline != null || thread != null) && !saved.isEmptyLocalDraft() &&
            (saved.content.timelineEntryId != timeline || saved.threadId != thread)
    }

    internal fun journalAtEntry(
        view: PublishingViewState,
        timeline: String? = timelineEntryId,
        thread: String? = threadId,
    ): PublishingJournal {
        val saved = view.journal ?: return PublishingJournal(emptyPublishingContent(timeline), threadId = thread)
        return if (view.screen == PublishingScreen.START && !view.selectedStartTimeline &&
            (timeline != null || thread != null) && saved.isEmptyLocalDraft()
        ) saved.copy(content = saved.content.copy(timelineEntryId = timeline), threadId = thread)
        else saved
    }

    private fun PublishingJournal.isEmptyLocalDraft(): Boolean =
        origin == null && !commandPending && !dirty && photos.isEmpty() &&
            content.normalizedText() == emptyPublishingContent(content.timelineEntryId)

    fun shouldConfirmTemporaryExit(view: PublishingViewState): Boolean =
        view.temporary && (view.screen == PublishingScreen.EDIT || view.screen == PublishingScreen.MEDIA ||
            view.screen == PublishingScreen.START && !view.reselecting) &&
            view.journal?.commandPending == false

    fun change(expectedActor: PublishingActor, content: PublishingContent) {
        val view = state.value
        val actor = view.actor ?: return
        val journal = view.journal ?: return
        if (actor != expectedActor || !isCurrent(actor) || !canWriteText(view, journal) ||
            !content.canEditText() || content == journal.content
        ) return
        // Preserve complete input, including unsupported characters, so the UI can explain limits.
        val next = journal.copy(content = content, dirty = true)
        mutable.value = view.copy(journal = next, notice = null)
        persistSoon(actor)
    }

    private fun persistSoon(actor: PublishingActor) {
        persistence?.cancel()
        if (state.value.temporary) return
        persistence = work.launch {
            delay(300)
            try {
                writeCurrentJournal(actor)
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                update(actor) { it.copy(notice = PublishingNotice.SAVE_FAILED) }
            }
        }
    }

    private suspend fun writeCurrentJournal(actor: PublishingActor) {
        journalWrites.withLock {
            val view = state.value
            if (isCurrent(actor) && !view.temporary) sources.recovery.write(actor.id, view.journal)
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
        if (view.temporary) return@launch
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
        rememberRetainedMedia(actor, draft)
        update(actor) { it.copy(selectedDraft = draft, history = null) }
    }

    fun closeDraftPreview() {
        val view = state.value
        if (view.screen == PublishingScreen.DRAFTS && !view.busy) mutable.value = view.copy(selectedDraft = null, history = null)
    }

    fun canResumeDraft(view: PublishingViewState, draft: PublishingDraft): Boolean =
        draft.usableDraft() && view.journal?.let {
            !it.commandPending && (!it.dirty || it.origin?.id == draft.id)
        } != false

    fun resumeDraft() = launch(PublishingNotice.SAVE_FAILED) { actor ->
        val view = state.value
        val draft = view.selectedDraft ?: return@launch
        if (!canResumeDraft(view, draft)) {
            update(actor) { it.copy(notice = PublishingNotice.UNSUPPORTED) }
            return@launch
        }
        val next = view.journal?.takeIf { it.dirty }
            ?: draft.toJournal()
        persist(actor, next)
        update(actor) { it.copy(screen = next.editorScreen(), selectedDraft = null, history = null) }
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
            rememberRetainedMedia(actor, restored)
            persist(actor, restored.toJournal())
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
                val previous = view.journal
                rememberRetainedMedia(actor, resolved)
                persist(actor, resolved.toJournal())
                for (photo in previous.photos) removeLocalPhoto(actor, photo)
                discardEditUploadSession(actor, previous)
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

    fun clearEditor() = launch(PublishingNotice.SAVE_FAILED, allowDuringUpload = true) { actor ->
        pauseUpload()
        uploadOperation?.join()
        val view = state.value
        val journal = view.journal
        if (journal?.commandPending == true) return@launch
        val photos = journal?.photos.orEmpty()
        persist(actor, null)
        if (view.temporary) discardUploadSession(actor, journal?.sessionId)
        else if (journal != null) discardEditUploadSession(actor, journal)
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
        if (journal.pendingSnapshot == null && !renewStagedMedia(actor, journal)) return@launch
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
                // Replay the original base only while its staged photos still have a live holder.
                // A confirmed save was already handled above, even if that holder has expired.
                if (!renewStagedMedia(actor, journal)) return
                val outcome = sources.saveDraft(actor, origin.id, command)
                if (outcome.status == PublishingSaveStatus.SAVED) completeSave(actor, journal, outcome.draft)
                else completeConflict(actor, journal)
            }
        }
    }

    private suspend fun completeSave(actor: PublishingActor, journal: PublishingJournal, draft: PublishingDraft) {
        check(draft.conflict == null && draft.kind != PublishingDraftKind.UNKNOWN)
        check(draft.content.canEditText() && draft.content.items == journal.readyContent()?.items)
        val adoptAlbum = draft.kind == PublishingDraftKind.EDIT || journal.content.items.isNotEmpty()
        val content = if (journal.photos.isEmpty()) draft.content
            else draft.content.copy(items = emptyList(), coverKey = null, coverCrop = null)
        rememberRetainedMedia(actor, draft)
        persist(actor, if (adoptAlbum) draft.toJournal() else journal.copy(
            content = content, origin = draft.origin(), pendingCreate = null, pendingSnapshot = null, dirty = false,
        ))
        if (adoptAlbum) {
            for (photo in journal.photos) removeLocalPhoto(actor, photo)
            discardEditUploadSession(actor, journal)
        }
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
        if (view.queued || view.busy || view.pendingRemoval != null || !isCurrent(actor)) return
        val content = journal.content.normalizedText()
        if (journal.commandPending || (content.title.isEmpty() && content.body.isEmpty() &&
                content.items.isEmpty() && journal.photos.isEmpty())) {
            mutable.value = view.copy(notice = PublishingNotice.INVALID)
        } else {
            mutable.value = view.copy(screen = PublishingScreen.PREVIEW, notice = null)
        }
    }

    fun publish() = launch(PublishingNotice.FAILED) { actor -> submitReady(actor) }

    /** Queue only a user-confirmed new work. A failed or interrupted component needs
     * an explicit retry. The existing uploader still owns every byte and receipt. */
    fun canQueue(view: PublishingViewState): Boolean {
        // The queue reopens the default creation model. An edit-specific model must stay in front.
        if (editDraftId != null) return false
        val journal = view.journal ?: return false
        val limits = view.limits ?: return false
        val content = journal.content.normalizedText()
        return view.screen == PublishingScreen.EDIT && canEdit(view, journal) &&
            !journal.isEditDraft && !view.photoProgressPaused && content.title.isNotBlank() &&
            content.withinTextLimits(limits) && journal.album.size in 1..limits.maxItems.coerceAtMost(50) &&
            journal.content.items.all { it.itemId != null } &&
            journal.photos.all { it.cancelId == null && it.phase != PublishingPhotoPhase.FAILED &&
                (it.phase != PublishingPhotoPhase.UNCONFIRMED || view.uploading) }
    }

    fun confirmPublication(expected: PublishingActor, onQueued: () -> Unit) {
        val view = state.value
        if (!isCurrent(expected) || view.screen != PublishingScreen.EDIT || view.queued) return
        val confirmed = view.journal ?: return
        if (!canQueue(view)) {
            if (confirmed.readyContent() != null) publish()
            return
        }
        if (!view.uploading && confirmed.photos.any { it.phase == PublishingPhotoPhase.PREPARED }) {
            uploadPhotos(expected)
        }
        val current = state.value
        if (!isCurrent(expected) || current.notice != null && current.notice != view.notice) return
        mutable.value = current.copy(queued = true, notice = null, receipt = null)
        // Keep consent in this session. A killed process restores an editable draft
        // or the exact already-sent command, never an instruction to post on launch.
        queuedPublication = work.launch(start = CoroutineStart.LAZY) {
            val observer = launch { observePhotoProgress() }
            try {
                persistence?.cancelAndJoin()
                writeCurrentJournal(expected)
                val ready = state.first { snapshot ->
                    !snapshot.queued || snapshot.actor != expected || snapshot.notice != null ||
                        snapshot.photoProgressPaused || !snapshot.uploading &&
                        snapshot.journal?.photos?.none { it.phase == PublishingPhotoPhase.PROCESSING } != false
                }
                if (!ready.queued || !isCurrent(expected)) return@launch
                val latest = ready.journal
                if (ready.notice != null || ready.photoProgressPaused || latest == null ||
                    latest.readyContent() == null || latest.content != confirmed.content ||
                    latest.album.map { it.key } != confirmed.album.map { it.key }) {
                    update(expected) { it.copy(notice = it.notice ?: PublishingNotice.PHOTO_FAILED) }
                    return@launch
                }
                observer.cancelAndJoin()
                persistence?.cancelAndJoin()
                currentCoroutineContext().ensureActive()
                if (isCurrent(expected)) submitReady(expected, queued = true)
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                update(expected) {
                    it.copy(notice = if (it.journal?.pendingSubmit != null) PublishingNotice.UNKNOWN_RESULT else PublishingNotice.FAILED)
                }
            } finally {
                observer.cancel()
                if (queuedPublication === currentCoroutineContext()[Job]) {
                    update(expected) { it.copy(queued = false, busy = false) }
                }
            }
        }
        onQueued()
        queuedPublication?.start()
    }

    fun cancelQueuedPublication(expected: PublishingActor) {
        val view = state.value
        if (!isCurrent(expected) || !view.queued || view.busy) return
        val cancelled = queuedPublication
        queuedPublication = null
        cancelled?.cancel()
        mutable.value = view.copy(queued = false)
        persistSoon(expected)
    }

    private suspend fun submitReady(actor: PublishingActor, queued: Boolean = false) {
        val journal = state.value.journal ?: return
        val limits = state.value.limits ?: return
        val content = journal.readyContent() ?: return
        if (state.value.screen !in setOf(PublishingScreen.EDIT, PublishingScreen.PREVIEW) ||
            journal.commandPending || !content.readyWithMedia(limits)
        ) return
        if (content.items.any { it.itemId == null }) {
            update(actor) { it.copy(notice = PublishingNotice.NOT_READY) }
            return
        }
        if (!renewStagedMedia(actor, journal)) return
        val holder = resolveHolder(actor, journal)
        val command = PublishingSubmissionCommand(
            requestId = newRequestId(),
            holder = holder,
            baseRevisionId = journal.origin?.baseRevisionId,
            content = content.copy(timelineEntryId = null),
            threadId = journal.threadId,
            timelineEntryId = content.timelineEntryId,
        )
        // Confirmed bytes may still need rotated or cropped derivatives. Wait only
        // for pending work. A failure requires explicit action, never another submit.
        var poll = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!isCurrent(actor)) return
            val status = sources.readiness(actor, command)
            currentCoroutineContext().ensureActive()
            if (!isCurrent(actor) || (queued && !state.value.queued)) return
            if (status.ready) break
            if (!queued || status.pendingItemKeys.isEmpty() || status.failedItemKeys.isNotEmpty()) {
                update(actor) { it.copy(notice = PublishingNotice.NOT_READY) }
                return
            }
            delay(PHOTO_PROGRESS_DELAYS[poll])
            poll = (poll + 1).coerceAtMost(PHOTO_PROGRESS_DELAYS.lastIndex)
        }
        // This is the last cancellable point. Persist one request id before sending.
        update(actor) { it.copy(busy = true) }
        val locked = requireNotNull(state.value.journal).copy(pendingSubmit = command)
        persist(actor, locked)
        submit(actor, locked, command)
    }

    fun checkSubmission(retry: Boolean) = launch(PublishingNotice.UNKNOWN_RESULT) { actor ->
        val journal = state.value.journal ?: return@launch
        val command = journal.pendingSubmit ?: return@launch
        val received = sources.receipt(actor, command.requestId)
        if (!ownsSubmission(actor, command)) return@launch
        if (received != null) confirmed(actor, received)
        else if (retry) submit(actor, journal, command)
        else update(actor) { it.copy(notice = PublishingNotice.UNKNOWN_RESULT) }
    }

    // A transport can finish after cancellation. A stale response must not trigger a
    // receipt lookup, a retry, or a write into a newly restored draft.
    private suspend fun ownsSubmission(actor: PublishingActor, command: PublishingSubmissionCommand): Boolean {
        currentCoroutineContext().ensureActive()
        return isCurrent(actor) && state.value.journal?.pendingSubmit == command
    }

    private suspend fun submit(actor: PublishingActor, journal: PublishingJournal, command: PublishingSubmissionCommand) {
        if (!ownsSubmission(actor, command)) return
        try {
            val result = sources.submit(actor, command)
            if (!ownsSubmission(actor, command)) return
            when (result) {
                is WorkSubmissionReceipt -> confirmed(actor, result)
                is PublishingNotReady -> {
                    persist(actor, journal.copy(pendingSubmit = null))
                    update(actor) { it.copy(notice = PublishingNotice.NOT_READY) }
                }
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: PublicApiFailure) {
            if (!ownsSubmission(actor, command)) return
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
        if (!ownsSubmission(actor, command)) return
        update(actor) { it.copy(notice = PublishingNotice.UNKNOWN_RESULT) }
        val receipt = sources.receipt(actor, command.requestId) ?: return
        if (ownsSubmission(actor, command)) confirmed(actor, receipt)
    }

    private suspend fun confirmed(actor: PublishingActor, receipt: WorkSubmissionReceipt) {
        val journal = state.value.journal
        persist(actor, null)
        for (photo in journal?.photos.orEmpty()) removeLocalPhoto(actor, photo)
        if (journal != null) discardEditUploadSession(actor, journal)
        update(actor) { it.copy(receipt = receipt, notice = null, screen = PublishingScreen.START, drafts = null, temporary = false) }
    }

    fun photoFile(actor: PublishingActor, key: String): File? =
        if (isCurrent(actor)) activePhotoStore()?.file(actor.id, key) else null

    suspend fun retainedMedia(expectedActor: PublishingActor, itemId: String): PublishingMediaItem? {
        fun stillRetained() = isCurrent(expectedActor) &&
            state.value.journal?.content?.items?.any { it.itemId == itemId } == true
        if (!stillRetained()) return null
        val cached = retainedItems[itemId]
        if (cached?.state == PublishingMediaState.READY && stillRetained()) return cached
        return try {
            sources.item(expectedActor, itemId).takeIf { stillRetained() && it.id == itemId }?.also {
                if (it.state == PublishingMediaState.READY) retainedItems = retainedItems + (itemId to it)
            }
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            null
        }
    }

    private fun rememberRetainedMedia(actor: PublishingActor, draft: PublishingDraft) {
        if (isCurrent(actor)) retainedItems = draft.mediaItems.associateBy(PublishingMediaItem::id)
    }

    private fun PublishingDraft.origin() = DraftOrigin(id, revision, baseRevisionId, workId)

    private fun PublishingDraft.toJournal() = PublishingJournal(content, origin = origin())

    fun receivePickerResult(
        owner: String?, target: List<String?>?, original: Boolean, reselecting: Boolean, images: List<Uri>,
    ) {
        val login = identity.value
        val id = login.accountId ?: return
        if (images.isEmpty() || target == null || owner != "$id:${login.revision}") return
        returnedPicker.compareAndSet(null, PublishingPickerResult(
            PublishingActor(id, login.revision), target, original, reselecting, images,
        ))
    }

    fun takePickerResult(result: PublishingPickerResult): Boolean = returnedPicker.compareAndSet(result, null)

    fun pickPhotos(
        expectedActor: PublishingActor,
        picked: List<Uri>,
        fromClipboard: Boolean = false,
        originalQuality: Boolean = false,
        onStored: (suspend () -> Unit)? = null,
        onCompletion: (() -> Unit)? = null,
    ) = launch(PublishingNotice.PHOTO_FAILED, onCompletion = onCompletion, importing = true) { actor ->
        if (actor != expectedActor) return@launch
        val store = activePhotoStore() ?: return@launch
        val limits = state.value.limits ?: return@launch
        val view = state.value
        if (needsOriginalDraft(view)) {
            update(actor) { it.copy(notice = PublishingNotice.OTHER_CONTEXT) }
            return@launch
        }
        val current = journalAtEntry(view)
        if (current.commandPending || !current.content.canEditText()) return@launch
        if (fromClipboard && picked.isEmpty()) {
            update(actor) { it.copy(notice = PublishingNotice.NO_CLIPBOARD_IMAGE) }
            return@launch
        }
        val replacement = current.photos.takeIf { view.reselecting }.orEmpty()
        val replacementKeys = replacement.map(LocalPublishingPhoto::key).toSet()
        val retainedCount = current.album.size - replacement.size
        val capacity = (limits.maxItems.coerceAtMost(if (current.threadId != null) 3 else 50) - retainedCount).coerceAtLeast(0)
        val originalLimit = minOf(limits.originalItemMaxBytes, PUBLISHING_DIRECT_MAX_BYTES)
        if (capacity <= 0 || picked.size > 100) {
            update(actor) { it.copy(notice = PublishingNotice.PHOTO_FAILED) }
            return@launch
        }
        val peak = store.importPeak(picked.distinct(), originalQuality,
            if (originalQuality) originalLimit else limits.standardComponentMaxBytes)
        if (peak != null) {
            var free = store.availableForImport()
            if (!peak.fits(free) || peak.warn) {
                val prompt = ImportPrompt(peak, low = !peak.fits(free))
                update(actor) { it.copy(importPrompt = prompt) }
                if (!prompt.answer.await() || !isCurrent(actor)) return@launch
                update(actor) { it.copy(importPrompt = null) }
                free = store.availableForImport()
                if (!peak.fits(free)) throw ImportSpaceLost()
            }
        }
        update(actor) { it.copy(importing = true, journal = current) }
        val selection = when {
            fromClipboard -> null
            originalQuality -> store.prepareOriginalPairs(actor.id, picked, originalLimit, capacity)
            else -> store.prepareStandardSelection(actor.id, picked, limits.standardComponentMaxBytes, capacity)
        }
        val remaining = selection?.photos.orEmpty().toMutableSet()
        var rejected = selection?.rejected ?: (picked.size > capacity)
        var missingCounterpart = selection?.missingCounterpart == true
        var unsupportedMotion = selection?.unsupportedMotion == true
        var accepted = false
        suspend fun accept(prepared: PreparedPublishingPhoto) {
            remaining.remove(prepared)
            try {
                val journal = state.value.journal ?: current
                val kept = if (accepted) journal.album else journal.album.filterNot { it.key in replacementKeys }
                val photo = LocalPublishingPhoto(prepared, newRequestId(), fromClipboard = fromClipboard)
                persist(actor, journal.withAlbum(kept + PublishingAlbumPhoto.Local(photo)), preserveText = true)
                update(actor) { it.copy(
                    screen = if (it.screen == PublishingScreen.EDIT) it.screen else PublishingScreen.MEDIA,
                    reselecting = false, receipt = null,
                ) }
                if (!accepted) {
                    onStored?.invoke()
                    for (old in replacement) removeLocalPhoto(actor, old)
                }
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
        try {
            if (selection != null) {
                for (prepared in selection.photos) {
                    if (!isCurrent(actor)) break
                    accept(prepared)
                }
            } else for (uri in picked.distinct().take(capacity)) {
                if (!isCurrent(actor)) break
                val prepared = try {
                    when {
                        originalQuality -> store.prepareOriginal(actor.id, uri, originalLimit)
                        fromClipboard -> store.prepare(actor.id, uri, limits.standardComponentMaxBytes)
                        else -> store.prepareStandardPublishingPhoto(actor.id, uri, limits.standardComponentMaxBytes)
                    }
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: ImportSpaceLost) {
                    throw failure
                } catch (_: PublishingLiveCounterpartMissing) {
                    missingCounterpart = true
                    continue
                } catch (_: StandardMotionUnavailable) {
                    unsupportedMotion = true
                    continue
                } catch (_: Exception) {
                    rejected = true
                    continue
                }
                accept(prepared)
            }
        } finally {
            withContext(NonCancellable) {
                for (photo in remaining) store.remove(actor.id, photo.key)
            }
        }
        val notice = when {
            missingCounterpart -> PublishingNotice.LIVE_COUNTERPART_REQUIRED
            unsupportedMotion -> PublishingNotice.STANDARD_MOTION_UNAVAILABLE
            rejected -> PublishingNotice.PHOTO_FAILED
            else -> null
        }
        if (notice != null) update(actor) { it.copy(notice = notice) }
    }

    fun movePhoto(expectedActor: PublishingActor, key: String, offset: Int) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.commandPending) return@launch
        val album = journal.album
        val index = album.indexOfFirst { it.key == key }
        val destination = index + offset
        if (index < 0 || destination !in album.indices || destination == index) return@launch
        val reordered = album.toMutableList()
        reordered.add(destination, reordered.removeAt(index))
        persist(actor, journal.withAlbum(reordered))
    }

    // The same owner relay and item checks govern the visible bitmap and retained edits.
    // A decoded display size is a fallback only for the visible photo without a presentation.
    private suspend fun editSource(
        actor: PublishingActor, entry: PublishingAlbumPhoto, displayed: StandardPhotoSize?,
    ): StandardPhotoSize? {
        if (!entry.canEditPixels) return null
        return when (entry) {
            is PublishingAlbumPhoto.Local -> entry.photo.sourceSize
            is PublishingAlbumPhoto.Retained -> {
                val id = entry.item.itemId ?: return null
                val media = retainedMedia(actor, id) ?: return null
                retainedStillSource(actor, entry.item, media, thumbnail = false) ?: return null
                media.presentation?.let { StandardPhotoSize(it.width, it.height) } ?: displayed
            }
        }
    }

    private suspend fun commitPixelEdit(
        actor: PublishingActor,
        journal: PublishingJournal,
        after: Map<String, PublishingEdit>,
        rotation: Boolean = false,
    ) {
        val before = journal.album.filter { it.key in after }.associate { it.key to it.edit }
        if (before == after) return
        val undo = PublishingCropUndo(before, after, journal.albumCoverKey, journal.albumCoverCrop, rotation)
        persist(actor, journal.withAlbumEdits(after))
        update(actor) { it.copy(cropUndo = undo) }
        if (rotation) work.launch {
            delay(PUBLISHING_UNDO_MS)
            update(actor) { if (it.cropUndo === undo) it.copy(cropUndo = null) else it }
        }
    }

    fun rotatePhoto(
        expectedActor: PublishingActor, key: String, displayed: StandardPhotoSize? = null, free: Boolean = false,
    ) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.commandPending) return@launch
        val entry = journal.album.firstOrNull { it.key == key } ?: return@launch
        val source = editSource(actor, entry, displayed) ?: return@launch
        val rotation = (entry.edit.rotation + 90) % 360
        val crop = if (free) null else entry.edit.fixedPreset(source)?.centeredCrop(source, rotation)
        val rotated = entry.edit.copy(rotation = rotation, crop = crop).withPublishingFeed(entry.edit.feed)
        commitPixelEdit(actor, journal, mapOf(key to rotated), rotation = true)
    }

    fun cropPhotos(
        expectedActor: PublishingActor,
        key: String,
        preset: PublishingCropPreset?,
        all: Boolean,
        selectedCrop: PublishingCrop? = null,
        displayed: StandardPhotoSize? = null,
    ) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.commandPending) return@launch
        if (all && (preset == null || preset == PublishingCropPreset.ORIGINAL)) return@launch
        if (selectedCrop != null && (
                selectedCrop.width < MIN_PUBLISHING_CROP || selectedCrop.height < MIN_PUBLISHING_CROP ||
                    selectedCrop.x + selectedCrop.width > 1.000000001 || selectedCrop.y + selectedCrop.height > 1.000000001
                )
        ) return@launch
        val targets = journal.album.filter { it.canEditPixels && (all || it.key == key) }
        if (targets.none { it.key == key }) return@launch
        val after = mutableMapOf<String, PublishingEdit>()
        for (entry in targets) {
            val source = editSource(actor, entry, displayed.takeIf { entry.key == key })
            if (source == null || preset?.supports(source, entry.edit.rotation) == false) {
                if (entry.key != key) continue
                update(actor) { it.copy(notice = PublishingNotice.PHOTO_FAILED) }
                return@launch
            }
            if (all && entry.key != key && preset?.matches(source, entry.edit) == true) continue
            val crop = if (entry.key == key && selectedCrop != null) selectedCrop else preset?.centeredCrop(source, entry.edit.rotation)
            val updated = entry.edit.copy(crop = crop).withPublishingFeed(entry.edit.feed)
            if (updated != entry.edit) after[entry.key] = updated
        }
        commitPixelEdit(actor, journal, after)
    }

    fun undoCrop(expectedActor: PublishingActor) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val view = state.value
        val journal = view.journal ?: return@launch
        val undo = view.cropUndo ?: return@launch
        if (journal.commandPending || view.screen != PublishingScreen.MEDIA) return@launch
        val restored = mutableMapOf<String, PublishingEdit>()
        for (entry in journal.album) {
            val previous = undo.before[entry.key] ?: continue
            val after = undo.after.getValue(entry.key)
            if (entry.canEditPixels && entry.edit.rotation == after.rotation && entry.edit.crop == after.crop) {
                restored[entry.key] = if (entry.edit.feed == after.feed) previous
                    else previous.withPublishingFeed(entry.edit.effectivePublishingFeed())
            }
        }
        if (restored.isNotEmpty()) {
            val next = journal.withAlbumEdits(restored)
            val restoreCover = undo.coverCrop != null && undo.coverKey != null && undo.coverKey in restored &&
                journal.albumCoverKey == undo.coverKey && journal.albumCoverCrop == null
            persist(actor, if (restoreCover) next.withAlbumCover(undo.coverKey, undo.coverCrop) else next)
        }
        update(actor) { it.copy(cropUndo = null) }
    }

    fun chooseCover(expectedActor: PublishingActor, key: String) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.commandPending) return@launch
        val album = journal.album
        val photo = album.firstOrNull { it.key == key } ?: return@launch
        val crop = journal.albumCoverCrop.takeIf { journal.albumCoverKey == key }
        persist(actor, journal.withAlbum(listOf(photo) + album.filterNot { it.key == key }).withAlbumCover(key, crop))
    }

    fun frameCover(expectedActor: PublishingActor, key: String, crop: PublishingCrop?) =
        launch(PublishingNotice.PHOTO_FAILED) { actor ->
            if (actor != expectedActor) return@launch
            val journal = state.value.journal ?: return@launch
            if (journal.commandPending || journal.albumCoverKey != key) return@launch
            if (crop != null && (crop.width < 0.01 || crop.height < 0.01)) return@launch
            persist(actor, journal.withAlbumCover(key, crop))
        }

    fun frameFeed(
        expectedActor: PublishingActor, key: String, framing: PublishingFeed, stageRatio: Double? = null,
        displayed: StandardPhotoSize? = null,
    ) = launch(PublishingNotice.PHOTO_FAILED) { actor ->
        if (actor != expectedActor) return@launch
        val journal = state.value.journal ?: return@launch
        if (journal.commandPending) return@launch
        val entry = journal.album.firstOrNull { it.key == key } ?: return@launch
        val source = editSource(actor, entry, displayed) ?: return@launch
        val ratio = stageRatio?.takeIf { it in 1.0..1.25 } ?: journal.feedStageRatio
        if (publishingEditedHeightRatio(source, entry.edit) <= ratio + 0.001) return@launch
        val edit = entry.edit.withPublishingFeed(framing)
        if (edit != entry.edit) persist(actor, journal.withAlbumEdits(mapOf(key to edit)))
    }

    fun removePhoto(expectedActor: PublishingActor, key: String) {
        val view = state.value
        val journal = view.journal ?: return
        if (!isCurrent(expectedActor) || view.screen != PublishingScreen.MEDIA || !canEditPhotos(view, journal)) return
        val index = journal.album.indexOfFirst { it.key == key }
        if (index < 0) return
        val removal = PublishingRemoval(key, index + 1)
        mutable.value = view.copy(pendingRemoval = removal, cropUndo = null, notice = null)
        work.launch {
            delay(PUBLISHING_UNDO_MS)
            commitRemoval(expectedActor, removal)
        }
    }

    fun undoRemoval(expectedActor: PublishingActor, removal: PublishingRemoval) {
        val view = state.value
        if (!view.busy && isCurrent(expectedActor) && view.pendingRemoval === removal) {
            mutable.value = view.copy(pendingRemoval = null)
        }
    }

    fun commitRemoval(expectedActor: PublishingActor, removal: PublishingRemoval) {
        if (!isCurrent(expectedActor) || state.value.pendingRemoval !== removal) return
        launch(PublishingNotice.PHOTO_FAILED, committing = removal) { actor ->
            if (actor != expectedActor) return@launch
            val journal = state.value.journal ?: return@launch
            if (journal.commandPending) return@launch
            val key = removal.key
            val entry = journal.album.firstOrNull { it.key == key } ?: return@launch
            val item = (entry as? PublishingAlbumPhoto.Local)?.photo
            val itemId = item?.itemId
            val cancelUnfinishedStagedPhoto = journal.isEditDraft && journal.sessionId != null &&
                item?.phase != PublishingPhotoPhase.READY
            if (item != null && itemId != null && (journal.origin == null || cancelUnfinishedStagedPhoto)) {
                val cancelId = item.cancelId ?: newRequestId()
                replacePhoto(actor, item.copy(cancelId = cancelId))
                sources.cancelItem(actor, itemId, cancelId)
            }
            val latest = requireNotNull(state.value.journal)
            val next = latest.withAlbum(latest.album.filterNot { it.key == key })
            val release = latest.isEditDraft && latest.sessionId != null && next.photos.isEmpty()
            persist(actor, if (release) next.copy(sessionRequestId = null, sessionId = null) else next)
            if (item != null) removeLocalPhoto(actor, item)
            if (release) discardEditUploadSession(actor, latest)
            if (next.album.isEmpty()) update(actor) { it.copy(screen = PublishingScreen.START) }
        }
    }

    fun uploadPhotos(expectedActor: PublishingActor) {
        val view = state.value
        val journal = view.journal ?: return
        if (!isCurrent(expectedActor) || !canEditPhotos(view, journal) ||
            view.screen !in setOf(PublishingScreen.MEDIA, PublishingScreen.EDIT) ||
            journal.photos.none { it.phase != PublishingPhotoPhase.READY && it.cancelId == null }
        ) return
        val upload = PhotoUpload(expectedActor, journal.origin, journal.threadId, view.temporary, activePhotoStore())
        mutable.value = view.copy(uploading = true, photoProgressPaused = false, notice = null)
        val task = work.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (journal.isEditDraft && journal.sessionId != null && !renewStagedMedia(expectedActor, journal, upload)) {
                    return@launch
                }
                val holder = resolveHolder(expectedActor, upload.currentJournal(), forUpload = true) { requestId, sessionId ->
                    upload.persist { it.copy(sessionRequestId = requestId, sessionId = sessionId) }
                }
                for ((index, queued) in journal.photos.withIndex()) {
                    currentCoroutineContext().ensureActive()
                    val photo = upload.currentJournal().photos.first { it.registerId == queued.registerId }
                    if (photo.phase == PublishingPhotoPhase.READY || photo.cancelId != null) continue
                    val progress = PublishingTransferProgress(expectedActor, index + 1, journal.photos.size, 0, photo.totalLength)
                    mutableTransfer.value = progress
                    upload.transferPhoto(holder, photo, progress)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                update(expectedActor) { it.copy(notice = PublishingNotice.PHOTO_FAILED) }
            } finally {
                try {
                    val pendingText = persistence?.takeIf(Job::isActive)
                    if (isCurrent(expectedActor) && state.value.photoProgressPaused && pendingText != null) {
                        withContext(NonCancellable) {
                            pendingText.cancelAndJoin()
                            writeCurrentJournal(expectedActor)
                        }
                    }
                } catch (_: Exception) {
                    update(expectedActor) { it.copy(notice = PublishingNotice.SAVE_FAILED) }
                } finally {
                    mutableTransfer.value = null
                    update(expectedActor) { it.copy(uploading = false) }
                }
            }
        }
        uploadOperation = task
    }

    fun pauseUpload() {
        val view = state.value
        if (view.uploading && !view.photoProgressPaused) {
            mutable.value = view.copy(photoProgressPaused = true)
            mutableTransfer.value = null
            uploadOperation?.cancel()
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

    private suspend fun PhotoUpload.transferPhoto(
        holder: PublishingHolder, saved: LocalPublishingPhoto,
        progress: PublishingTransferProgress,
    ) {
        val local = saved.prepared
        val originalType = local.originalType
        val motionPhoto = local.motionPhoto.takeIf { saved.kind == PublishingItemKind.LIVE }
        val paired = local.liveMotion.takeIf { saved.hasMotionComponent }
        val registered = saved.itemId?.let { sources.item(actor, it) } ?: when {
            motionPhoto != null -> sources.registerOriginalMotionPhoto(actor, RegisterOriginalMotionPhoto(
                saved.registerId, holder, local.length, requireNotNull(originalType), motionPhoto.stillTimeMs,
            ))
            paired != null && originalType != null -> sources.registerOriginalAppleLivePhoto(actor, RegisterOriginalAppleLivePhoto(
                saved.registerId, holder, local.length, originalType,
                paired.length, paired.type, requireNotNull(paired.identifierSha256), paired.stillTimeMs,
            ))
            paired != null -> sources.registerStandardLivePhoto(actor, RegisterStandardLivePhoto(
                saved.registerId, holder, local.length, requireNotNull(local.contentType), requireNotNull(local.outcome),
                paired.length, paired.identifierSha256, paired.stillTimeMs,
            ))
            originalType != null -> sources.registerOriginal(actor, RegisterOriginalImage(
                saved.registerId, holder, local.length, originalType, fromClipboard = saved.fromClipboard,
            ))
            else -> sources.registerImage(actor, RegisterStandardImage(
                saved.registerId, holder, local.length, requireNotNull(local.contentType), requireNotNull(local.outcome),
                fromClipboard = saved.fromClipboard,
            ))
        }
        val photo = saved.observe(registered)
        replacePhoto(photo)
        // New originals use the same stream as Standard. A saved Start may have
        // reached storage even if the app never received its task ID.
        if (photo.directRequestId != null || photo.directTaskId != null) {
            check(originalType != null && motionPhoto == null && paired == null)
            val component = photo.component(registered)
            if (component.state in setOf(PublishingComponentState.AWAITING, PublishingComponentState.RECEIVING)) {
                resumeOriginalParts(photo, component.id, progress)
            }
            return
        }
        val primary = transferStreamedComponent(photo, registered, progress, motion = false) ?: return
        if (paired == null) settlePhoto(primary.first)
        else {
            val motion = transferStreamedComponent(primary.first, primary.second, progress, motion = true)
            motion?.first?.let { settlePhoto(it) }
        }
    }

    private suspend fun PhotoUpload.transferStreamedComponent(
        saved: LocalPublishingPhoto,
        registered: PublishingMediaItem,
        progress: PublishingTransferProgress,
        motion: Boolean,
    ): Pair<LocalPublishingPhoto, PublishingMediaItem>? {
        val local = saved.prepared
        val secondary = local.liveMotion.takeIf { motion }
        val length = secondary?.length ?: local.length
        val hash = secondary?.digest ?: local.digest
        val offset = if (motion) local.length else 0L
        val role = if (motion) PublishingComponentRole.MOTION else saved.componentRole
        var photo = saved
        var component = if (motion) photo.motionComponent(registered) else photo.component(registered)
        if (component.state == PublishingComponentState.RECEIVING) {
            val transfer = photo.transferState(motion)
            val previous = transfer.attemptId ?: error("The previous upload attempt is unknown")
            val resetId = transfer.resetId ?: newRequestId()
            replacePhoto(photo.withTransferState(motion, transfer.copy(resetId = resetId)))
            val id = requireNotNull(photo.itemId)
            val reset = ResetPublishingComponent(resetId, previous)
            when (role) {
                PublishingComponentRole.PACKAGE -> sources.resetMotionPhoto(actor, id, reset)
                PublishingComponentRole.MOTION -> sources.resetMotionComponent(actor, id, reset)
                else -> sources.resetStill(actor, id, reset)
            }
            // A replay can return an old reset result; re-read before sending any bytes again.
            currentCoroutineContext().ensureActive()
            currentJournal()
            val current = sources.item(actor, id)
            photo = photo.observe(current)
            component = if (motion) photo.motionComponent(current) else photo.component(current)
            replacePhoto(photo)
            if (component.hasBytes()) return photo to current
        } else if (component.hasBytes()) {
            reportBytes(progress, offset + length)
            return photo to registered
        }
        if (component.state != PublishingComponentState.AWAITING) return null
        val prepared = if (motion) store?.motionFile(actor.id, photo.key) else store?.file(actor.id, photo.key)
        check(prepared != null && prepared.isFile && prepared.length() == length)
        val attemptId = newRequestId()
        photo = photo.withTransferState(motion, photo.transferState(motion).copy(attemptId = attemptId))
            .copy(phase = PublishingPhotoPhase.UNCONFIRMED)
        replacePhoto(photo)
        val sent = AtomicLong()
        val completed = try {
            val response = sources.uploadStill(
                actor, component.id, attemptId, length,
                open = { prepared.inputStream() },
                bytesSent = {
                    sent.set(it)
                    reportBytes(progress, offset + it)
                },
            )
            check(response.sha256 == hash && response.componentId == component.id && response.receivedBytes == length)
            response.item
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: PublicApiFailure) {
            if (failure.status < 500 || sent.get() != length) throw failure
            confirmSentComponent(photo, motion)
        } catch (failure: Exception) {
            if (sent.get() != length || failure is IllegalStateException) throw failure
            confirmSentComponent(photo, motion)
        } ?: return null
        val received = photo.observe(completed)
        replacePhoto(received)
        val settled = if (motion) received.motionComponent(completed) else received.component(completed)
        return (received to completed).takeIf { settled.hasBytes() }
    }

    private fun LocalPublishingPhoto.transferState(motion: Boolean): PublishingComponentTransfer =
        if (motion) motionTransfer else PublishingComponentTransfer(componentId, attemptId, resetId)

    private fun LocalPublishingPhoto.withTransferState(
        motion: Boolean, state: PublishingComponentTransfer,
    ): LocalPublishingPhoto =
        if (motion) copy(motionTransfer = state)
        else copy(componentId = state.componentId, attemptId = state.attemptId, resetId = state.resetId)

    private suspend fun PhotoUpload.resumeOriginalParts(
        saved: LocalPublishingPhoto, componentId: String, progress: PublishingTransferProgress,
    ) {
        val local = saved.prepared
        val requestId = checkNotNull(saved.directRequestId)
        val preferred = try {
            sources.originalDirectCapabilities(actor).preferredPartBytesFor(local.length)
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            // The server already owns the plan for this request.
            null
        }
        currentCoroutineContext().ensureActive()
        currentJournal()
        var photo = saved.copy(phase = PublishingPhotoPhase.UNCONFIRMED)
        replacePhoto(photo)
        var request = StartPublishingDirectUpload(requestId, local.length, local.digest, preferred)
        val started = try {
            sources.startOriginal(actor, componentId, request)
        } catch (failure: PublicApiFailure) {
            // The previous task can no longer accept bytes. A lost answer or a live competing task
            // keeps the old request identity; only an explicit ended response permits a new one.
            if (failure.status != 409 || failure.reason != ENDED_DIRECT_UPLOAD) throw failure
            val replacement = newRequestId()
            photo = photo.copy(directRequestId = replacement, directTaskId = null)
            replacePhoto(photo)
            request = request.copy(requestId = replacement)
            sources.startOriginal(actor, componentId, request)
        }
        val taskId = when (started) {
            is PublishingDirectStatus.Committed -> {
                acceptOriginalReceipt(photo, started.result)
                return
            }
            is PublishingDirectStatus.Open -> started.taskId
            is PublishingDirectStatus.Finalizing -> started.taskId
        }
        check(photo.directTaskId == null || photo.directTaskId == taskId)
        photo = photo.copy(directTaskId = taskId)
        replacePhoto(photo)
        val reconciled = if (started is PublishingDirectStatus.Open) {
            uploadOriginalParts(photo, componentId, started, request, progress)
        } else null

        currentCoroutineContext().ensureActive()
        currentJournal()
        val completed = reconciled ?: try {
            sources.completeOriginal(actor, componentId, CompletePublishingDirectUpload(taskId))
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: PublicApiFailure) {
            if (failure.status < 500) throw failure
            confirmSentPhoto(photo)
            return
        } catch (_: PublicApiUnreachable) {
            confirmSentPhoto(photo)
            return
        }
        when (completed) {
            is PublishingDirectStatus.Committed -> acceptOriginalReceipt(photo, completed.result)
            is PublishingDirectStatus.Finalizing -> {
                check(completed.taskId == taskId)
                confirmSentPhoto(photo)
            }
            is PublishingDirectStatus.Open -> error("Original photo upload is incomplete")
        }
    }

    /** A non-null status means the server has already begun or finished finalization. */
    private suspend fun PhotoUpload.uploadOriginalParts(
        photo: LocalPublishingPhoto, componentId: String, task: PublishingDirectStatus.Open,
        request: StartPublishingDirectUpload, progress: PublishingTransferProgress,
    ): PublishingDirectStatus? {
        val local = photo.prepared
        val file = store?.file(actor.id, photo.key) ?: error("Original photo access was lost")
        check(file.isFile && file.length() == local.length)
        // A replay can retain an older part size even after the service advertises a new preference.
        check(task.partCount.toLong() == (local.length - 1) / task.partBytes + 1)
        fun offset(number: Int): Long = (number - 1) * task.partBytes
        fun size(number: Int): Long = minOf(task.partBytes, local.length - offset(number))
        val received = task.receivedParts.toMutableSet()
        var confirmedBytes = received.sumOf(::size)
        reportBytes(progress, confirmedBytes)
        for (number in 1..task.partCount) {
            if (number in received) continue
            currentCoroutineContext().ensureActive()
            currentJournal()
            val part = sources.signOriginalPart(actor, componentId, SignPublishingDirectPart(task.taskId, number))
            val beforePart = confirmedBytes
            currentCoroutineContext().ensureActive()
            currentJournal()
            try {
                sources.putOriginalPart(actor, part, file, local.length, offset(number), size(number), task.partBytes) { sent ->
                    reportBytes(progress, beforePart + sent)
                }
                received += number
                confirmedBytes += size(number)
            } catch (failure: OriginalPartReceiptTimeout) {
                val status = reconcileOriginalPart(photo, task, request, number) ?: throw failure
                if (status !is PublishingDirectStatus.Open) return status
                received.addAll(status.receivedParts)
                confirmedBytes = received.sumOf(::size)
                reportBytes(progress, confirmedBytes)
            }
        }
        return null
    }

    // Storage may finish accepting the request after its response times out. Replay only
    // the persisted Start, including a replacement identity if the old attempt ended.
    private suspend fun PhotoUpload.reconcileOriginalPart(
        photo: LocalPublishingPhoto, task: PublishingDirectStatus.Open, request: StartPublishingDirectUpload, number: Int,
    ): PublishingDirectStatus? = withTimeoutOrNull(30_000) {
        val started = receiptClock.markNow()
        val componentId = checkNotNull(photo.componentId)
        suspend fun checkActive() {
            currentCoroutineContext().ensureActive()
            check(currentJournal().photos.any {
                it.key == photo.key && it.registerId == photo.registerId && it.componentId == componentId &&
                    it.directTaskId == task.taskId && it.directRequestId == request.requestId && it.cancelId == null
            })
        }
        // Anchor all checks to the original timeout. A slow first reply must
        // leave time for storage to acknowledge the part near the deadline.
        for (offset in listOf(0L, 5_000L, 23_000L)) {
            delay((offset - started.elapsedNow().inWholeMilliseconds).coerceAtLeast(0L))
            checkActive()
            val status = try {
                sources.startOriginal(actor, componentId, request)
            } catch (_: PublicApiUnreachable) {
                continue
            }
            checkActive()
            if (status !is PublishingDirectStatus.Open) return@withTimeoutOrNull status
            check(status.taskId == task.taskId && status.partBytes == task.partBytes && status.partCount == task.partCount)
            if (number in status.receivedParts) return@withTimeoutOrNull status
        }
        null
    }

    private suspend fun PhotoUpload.acceptOriginalReceipt(photo: LocalPublishingPhoto, receipt: PublishingUploadReceipt) {
        check(receipt.componentId == photo.componentId && receipt.sha256 == photo.prepared.digest &&
            receipt.receivedBytes == photo.prepared.length)
        val received = photo.observe(receipt.item)
        check(received.phase in setOf(PublishingPhotoPhase.PROCESSING, PublishingPhotoPhase.READY))
        replacePhoto(received)
        settlePhoto(received)
    }

    private suspend fun PhotoUpload.confirmSentPhoto(photo: LocalPublishingPhoto) {
        val id = requireNotNull(photo.itemId)
        val confirmed = withTimeoutOrNull(30_000) {
            var result = photo.observe(sources.item(actor, id))
            while (result.phase == PublishingPhotoPhase.UNCONFIRMED) {
                delay(1_000)
                currentJournal()
                result = photo.observe(sources.item(actor, id))
            }
            result
        }
        if (confirmed != null) {
            replacePhoto(confirmed)
            settlePhoto(confirmed)
        }
    }

    private suspend fun PhotoUpload.confirmSentComponent(
        photo: LocalPublishingPhoto, motion: Boolean,
    ): PublishingMediaItem? = withTimeoutOrNull(30_000) {
        val id = requireNotNull(photo.itemId)
        var item = sources.item(actor, id)
        fun receiving(): Boolean {
            val component = if (motion) photo.motionComponent(item) else photo.component(item)
            return component.state !in setOf(PublishingComponentState.AWAITING, PublishingComponentState.RECEIVED,
                PublishingComponentState.VERIFIED) &&
                item.state !in setOf(PublishingMediaState.FAILED, PublishingMediaState.CANCELLED, PublishingMediaState.PURGED)
        }
        while (receiving()) {
            delay(1_000)
            currentJournal()
            item = sources.item(actor, id)
        }
        item
    }

    private suspend fun PhotoUpload.settlePhoto(photo: LocalPublishingPhoto) {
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
        replacePhoto(photo.observe(progress))
    }

    private fun reportBytes(progress: PublishingTransferProgress, bytesSent: Long) {
        mutableTransfer.update { active ->
            if (active != null && active.transferToken === progress.transferToken && isCurrent(progress.actor)) {
                active.copy(bytesSent = bytesSent.coerceIn(active.bytesSent, active.length))
            } else active
        }
    }

    private fun PhotoUpload.currentJournal(allowPaused: Boolean = false): PublishingJournal {
        val view = state.value
        val journal = requireNotNull(view.journal)
        check(isCurrent(actor) && view.uploading && (allowPaused || !view.photoProgressPaused) && temporary == view.temporary &&
            origin == journal.origin && threadId == journal.threadId && !journal.commandPending)
        return journal
    }

    private suspend fun PhotoUpload.persist(change: (PublishingJournal) -> PublishingJournal) {
        journalWrites.withLock {
            currentCoroutineContext().ensureActive()
            val previous = currentJournal()
            val saved = change(previous)
            // Complete this local write and its state update together. Pausing cancels the
            // next transfer request while preserving any photo or session step already saved.
            withContext(NonCancellable) {
                if (!temporary) sources.recovery.write(actor.id, saved)
                if (isCurrent(actor)) {
                    val current = currentJournal(allowPaused = true)
                    val next = if (current === previous) saved else change(current)
                    update(actor) { it.copy(journal = next) }
                }
            }
            currentCoroutineContext().ensureActive()
        }
    }

    private suspend fun PhotoUpload.replacePhoto(photo: LocalPublishingPhoto) = persist { journal ->
        check(journal.photos.any { it.key == photo.key && it.registerId == photo.registerId })
        journal.withPhotoEdits(journal.photos.map { if (it.key == photo.key) photo else it })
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
                if (failed && state.value.queued && failures + 1 >= PHOTO_PROGRESS_RETRY_DELAYS.size) {
                    update(actor) { it.copy(notice = PublishingNotice.PHOTO_FAILED, photoProgressPaused = true) }
                    return@collectLatest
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
        persistSoon(actor)
    }

    private fun PublishingViewState.progressJournal(): PublishingJournal? = journal?.takeIf {
        limits != null && !busy && !uploading && !photoProgressPaused && !it.commandPending &&
            screen != PublishingScreen.START && screen != PublishingScreen.DRAFTS
    }

    private suspend fun resolveHolder(
        actor: PublishingActor,
        journal: PublishingJournal,
        forUpload: Boolean = false,
        persistSession: suspend (String, String?) -> Unit = { requestId, sessionId ->
            persist(actor, journal.copy(sessionRequestId = requestId, sessionId = sessionId))
        },
    ): PublishingHolder {
        val origin = journal.origin
        val stageEdit = forUpload && journal.isEditDraft
        if (origin != null && !stageEdit) return PublishingHolder(draftId = origin.id)
        if (journal.sessionId != null) {
            if (stageEdit) return PublishingHolder(sessionId = journal.sessionId)
            val renewed = sources.renewSession(actor, journal.sessionId)
            check(renewed.state == PublishingSessionState.ACTIVE)
            return PublishingHolder(sessionId = renewed.id)
        }
        val workId = if (stageEdit) {
            val edit = checkNotNull(origin)
            edit.workId ?: checkNotNull(sources.draft(actor, edit.id).workId)
        } else null
        val requestId = journal.sessionRequestId ?: newRequestId()
        persistSession(requestId, null)
        val opened = sources.createSession(actor, CreatePublishingSession(requestId, workId))
        check(opened.state == PublishingSessionState.ACTIVE)
        persistSession(requestId, opened.id)
        return PublishingHolder(sessionId = opened.id)
    }

    private fun PublishingJournal.readyContent(): PublishingContent? {
        if (photos.any { it.phase != PublishingPhotoPhase.READY || it.cancelId != null }) return null
        val content = content.normalizedText()
        val items = album.map { entry ->
            when (entry) {
                is PublishingAlbumPhoto.Retained -> entry.item
                is PublishingAlbumPhoto.Local -> entry.photo.contentItem()
            }
        }
        val coverKey = if (content.items.isEmpty() && !isEditDraft) albumCoverKey else explicitAlbumCoverKey
        return content.copy(items = items, coverKey = coverKey, coverCrop = albumCoverCrop)
    }

    private val PublishingJournal.isEditDraft: Boolean get() = origin?.baseRevisionId != null

    private suspend fun renewStagedMedia(
        actor: PublishingActor, journal: PublishingJournal, upload: PhotoUpload? = null,
    ): Boolean {
        val id = journal.sessionId?.takeIf { journal.isEditDraft } ?: return true
        val lease = try {
            sources.renewSession(actor, id).state
        } catch (failure: PublicApiFailure) {
            if (failure.status != 404) throw failure
            PublishingSessionState.EXPIRED
        }
        check(lease != PublishingSessionState.UNKNOWN)
        if (lease == PublishingSessionState.ACTIVE) return true
        // The unchanged prepared file and edit can enter a new registration with the same album key.
        val reset: (PublishingJournal) -> PublishingJournal = { current ->
            current.copy(
                sessionId = null,
                sessionRequestId = null,
                pendingSnapshot = null,
                photos = current.photos.map { photo ->
                    LocalPublishingPhoto(photo.prepared, newRequestId(), edit = photo.edit, fromClipboard = photo.fromClipboard)
                },
            )
        }
        if (upload == null) persist(actor, reset(journal)) else upload.persist(reset)
        update(actor) { it.copy(notice = PublishingNotice.NOT_READY) }
        return false
    }

    private suspend fun discardEditUploadSession(actor: PublishingActor, journal: PublishingJournal) {
        if (journal.isEditDraft) discardUploadSession(actor, journal.sessionId)
    }

    private suspend fun discardUploadSession(actor: PublishingActor, id: String?) {
        if (id == null || !isCurrent(actor)) return
        try {
            sources.discardSession(actor, id, newRequestId())
        } catch (failure: CancellationException) {
            throw failure
        } catch (_: Exception) {
            // The server's lease expires even if its discard response is lost.
        }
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
        if (view.busy || view.pendingRemoval != null) return
        if (view.limits == null) {
            if (!view.localReady || view.screen == PublishingScreen.START) onClose()
            else launch(PublishingNotice.SAVE_FAILED, local = true) { actor ->
                persist(actor, state.value.journal)
                update(actor) { it.copy(screen = PublishingScreen.START) }
            }
            return
        }
        when {
            view.selectedDraft != null -> closeDraftPreview()
            view.screen == PublishingScreen.PREVIEW -> mutable.value = view.copy(screen = PublishingScreen.EDIT, notice = null)
            view.screen == PublishingScreen.EDIT && view.journal?.album?.isNotEmpty() == true &&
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

    fun closeEditor(onClose: () -> Unit) = launch(PublishingNotice.SAVE_FAILED, allowDuringUpload = true) { actor ->
        pauseUpload()
        uploadOperation?.join()
        persist(actor, state.value.journal)
        if (isCurrent(actor)) onClose()
    }

    fun writeDuringImport() {
        val view = state.value
        if (view.importing && view.journal != null && view.actor?.let(::isCurrent) == true) {
            mutable.value = view.copy(screen = PublishingScreen.EDIT)
        }
    }

    fun canWriteText(view: PublishingViewState, journal: PublishingJournal): Boolean =
        !view.queued && (!view.busy || view.importing) && view.pendingRemoval == null &&
            (view.localReady || view.limits != null) && !journal.commandPending && journal.content.canEditText()

    fun canEdit(view: PublishingViewState, journal: PublishingJournal): Boolean =
        !view.queued && !view.busy && view.pendingRemoval == null && view.limits != null && !journal.commandPending && journal.content.canEditText()

    fun canEditPhotos(view: PublishingViewState, journal: PublishingJournal): Boolean =
        !view.uploading && canEdit(view, journal)

    private fun PublishingDraft.usableDraft(): Boolean =
        (kind == PublishingDraftKind.NEW || kind == PublishingDraftKind.EDIT) && conflict == null && content.canEditText()

    private fun launch(
        error: PublishingNotice,
        allowDuringUpload: Boolean = false,
        committing: PublishingRemoval? = null,
        importing: Boolean = false,
        local: Boolean = false,
        onCompletion: (() -> Unit)? = null,
        block: suspend (PublishingActor) -> Unit,
    ) {
        val view = state.value
        val actor = view.actor
        if (actor == null || !isCurrent(actor) || view.busy || view.queued || (view.limits == null && !local) ||
            view.pendingRemoval !== committing || view.uploading && !allowDuringUpload
        ) {
            onCompletion?.invoke()
            return
        }
        mutable.value = view.copy(busy = true, notice = null)
        val task = work.launch {
            try {
                persistence?.cancelAndJoin()
                check(isCurrent(actor))
                if (importing) {
                    // Persist pending prose before the picker can fail or spend time preparing media.
                    if (state.value.journal?.dirty == true) writeCurrentJournal(actor)
                    creationImports.withLock { if (isCurrent(actor)) block(actor) }
                } else block(actor)
            } catch (_: ImportSpaceLost) {
                update(actor) { it.copy(notice = PublishingNotice.DISK_LOW) }
            } catch (failure: CancellationException) {
                throw failure
            } catch (_: Exception) {
                update(actor) {
                    val issue = if (it.journal?.pendingSubmit != null) PublishingNotice.UNKNOWN_RESULT else error
                    it.copy(notice = issue)
                }
            } finally {
                update(actor) { it.copy(busy = false, pendingRemoval = null, importing = false, importPrompt = null) }
            }
        }
        operation = task
        if (onCompletion != null) task.invokeOnCompletion { onCompletion() }
    }

    private suspend fun persist(actor: PublishingActor, journal: PublishingJournal?, preserveText: Boolean = false) {
        journalWrites.withLock {
            check(isCurrent(actor))
            fun merged(): PublishingJournal? {
                val latest = state.value.journal
                if (!preserveText || journal == null || latest == null) return journal
                return journal.copy(content = journal.content.copy(
                    title = latest.content.title, body = latest.content.body, mentions = latest.content.mentions,
                ), dirty = journal.dirty || latest.dirty)
            }
            val written = merged()
            if (!state.value.temporary) sources.recovery.write(actor.id, written)
            currentCoroutineContext().ensureActive()
            check(isCurrent(actor))
            update(actor) {
                val sameDraft = journal != null && journal.origin == it.journal?.origin && !journal.commandPending
                it.copy(journal = merged(), cropUndo = it.cropUndo.takeIf { sameDraft })
            }
        }
    }

    private fun isCurrent(actor: PublishingActor): Boolean =
        mutable.value.actor == actor && sources.identity.value.publishingActor() == actor

    private inline fun update(actor: PublishingActor, change: (PublishingViewState) -> PublishingViewState) {
        if (isCurrent(actor)) mutable.value = change(mutable.value)
    }

    private companion object {
        const val ENDED_DIRECT_UPLOAD = "The direct upload attempt has ended"
        val PHOTO_PROGRESS_DELAYS = longArrayOf(1_000, 2_000, 3_000, 5_000)
        val PHOTO_PROGRESS_RETRY_DELAYS = longArrayOf(5_000, 8_000, 13_000, 20_000, 30_000)
    }
}
