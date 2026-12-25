package com.artvenn.app.publishing

import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import com.artvenn.app.storage.LocalDeviceStorage
import com.artvenn.app.storage.spaceSize
import com.artvenn.app.settings.StoragePage
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.PublishingContent
import com.artvenn.model.PublishingConflictChoice
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.RequestIdentity

/** A picker may return before the foreground identity check and local recovery finish. */
internal fun PublishingViewState.canReceivePhotos(actor: PublishingActor): Boolean =
    this.actor == actor && !busy && !uploading && !queued && pendingRemoval == null && limits != null &&
        journal?.commandPending != true && journal?.content?.canEditText() != false &&
        (screen == PublishingScreen.START || screen == PublishingScreen.MEDIA || screen == PublishingScreen.EDIT)

// Keep only identifiers in saved instance state. No selected URIs, captions or draft text.
internal fun PublishingViewState.pickerTarget(layer: ShellLayer.Publishing): List<String?> = buildList {
    add(layer.editDraftId)
    add(layer.threadId)
    add(layer.timelineEntryId)
    add(temporary.toString())
    add((journal != null).toString())
    add(journal?.origin?.id)
    add(journal?.origin?.revision?.toString())
    add(journal?.threadId)
    add(journal?.content?.timelineEntryId)
    add(journal?.sessionId)
    journal?.album?.forEach { add(it.key) }
}

internal fun PublishingViewState.openingHome(): Boolean =
    screen == PublishingScreen.START && limits == null && (checkingLimits || busy && !localReady) &&
        !queued && !uploading && !importing && pendingRemoval == null && journal?.commandPending != true

@Composable
internal fun PublishingLayer(
    layer: ShellLayer.Publishing,
    top: Boolean,
    onAction: (ShellAction) -> Unit,
    fromTimeline: Boolean = false,
    queueActive: Boolean = false,
    queueFailed: Boolean = false,
    onQueued: (PublishingModel, PublishingActor) -> Unit,
) {
    val sources = LocalPublishingSources.current
    val onClose = { onAction(ShellAction.CloseLayer(layer.identity)) }
    if (sources == null) {
        PublishingPhoneFrame(stringResource(R.string.publishing_title), stringResource(R.string.publishing_back), onClose) {}
        return
    }
    // The queued new work owns this layer's store and the account's recovery journal until it is
    // published: an edit waits, and never attaches to that model.
    if (layer.editDraftId != null && queueActive) {
        BackHandler(enabled = top, onBack = onClose)
        PublishingPhoneFrame(stringResource(R.string.publishing_title), stringResource(R.string.publishing_back), onClose) {
            Text(
                stringResource(if (queueFailed) R.string.publishing_edit_after_failed_queue else R.string.publishing_edit_after_queue),
                Modifier.padding(ArtVennDesign.spacing.getValue(4)),
                color = ArtVennDesign.colors.getValue("text-secondary"),
                style = ArtVennDesign.type("body"),
            )
            // A failed queue no longer runs in the background: open it in place of this wait.
            if (queueFailed) {
                PublishingPhoneAction(
                    stringResource(R.string.publishing_open_draft), { onAction(ShellAction.OpenPublishing()) },
                    Modifier.padding(horizontal = ArtVennDesign.spacing.getValue(4)),
                )
            }
        }
        return
    }
    val factory = remember(sources, layer.timelineEntryId, layer.editDraftId, layer.threadId) {
        viewModelFactory {
            initializer {
                PublishingModel(
                    sources.value, timelineEntryId = layer.timelineEntryId, editDraftId = layer.editDraftId, threadId = layer.threadId,
                )
            }
        }
    }
    // An edit has its own model even in a store the finished queue left behind.
    val model: PublishingModel = viewModel(key = layer.editDraftId?.let { "edit:$it" }, factory = factory)
    SideEffect { model.bindCreationEntry(layer.timelineEntryId, layer.threadId) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val identity by model.identity.collectAsStateWithLifecycle()
    val current by model.state.collectAsStateWithLifecycle()
    LaunchedEffect(model, top, lifecycle, current.queued) {
        if (top && !current.queued) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.observePhotoProgress()
        }
    }
    val actor = identity.publishingActor()
    var chooseOriginalQuality by rememberSaveable(identity.accountId, identity.revision) { mutableStateOf(false) }
    val originalQuality = chooseOriginalQuality && actor != null && current.actor == actor && current.limits != null
    val setOriginalQuality: (Boolean) -> Unit = { chooseOriginalQuality = it }
    val camera = rememberPublishingCamera(actor, model, originalQuality, current, top)
    val pickerOwner = identity.accountId?.let { "$it:${identity.revision}" }
    var pendingPickerOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPickerOriginal by rememberSaveable { mutableStateOf(false) }
    var pendingTarget by rememberSaveable { mutableStateOf<ArrayList<String?>?>(null) }
    var pendingReselection by rememberSaveable { mutableStateOf(false) }
    val picked by model.pickerResult.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        // Clear the in-flight marker in this callback, even if the layer rotates before
        // it resumes. The model holds a delivered URI list in memory only.
        model.receivePickerResult(pendingPickerOwner, pendingTarget, pendingPickerOriginal, pendingReselection, uris)
        pendingPickerOwner = null
        pendingTarget = null
        pendingPickerOriginal = false
        pendingReselection = false
    }
    val lifecycleState by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    LaunchedEffect(picked, identity, current, lifecycleState, top) {
        val result = picked ?: return@LaunchedEffect
        val sameOwner = result.owner.id == identity.accountId && result.owner.revision == identity.revision
        val waiting = model.identity.value != identity || model.state.value != current || identity.checking ||
            actor != null && (current.actor != actor || current.openingHome() || current.checkingLimits)
        if (sameOwner && top && (waiting || lifecycleState != Lifecycle.State.RESUMED)) {
            return@LaunchedEffect
        }
        if (!model.takePickerResult(result) || !top || !sameOwner || actor == null || model.identity.value.publishingActor() != actor ||
            !current.canReceivePhotos(actor) || model.needsOriginalDraft(current) || model.state.value != current || !model.photoPickerAvailable ||
            result.target != current.pickerTarget(layer)
        ) return@LaunchedEffect
        // A recreated process can restore the journal at START, without its transient replacement mode.
        // Re-enter that mode only for a matching album. Never append a replacement as a new item.
        if (result.reselecting && !current.reselecting && current.screen == PublishingScreen.START) {
            model.showMedia()
            model.chooseNewPhotos()
        }
        if (result.reselecting == model.state.value.reselecting) {
            model.pickPhotos(actor, result.images, originalQuality = result.original)
        }
    }
    val onPick: () -> Unit = {
        val view = model.state.value
        if (top && actor != null && model.identity.value.publishingActor() == actor && view.screen == current.screen &&
            view.canReceivePhotos(actor) && !model.needsOriginalDraft(view) && model.photoPickerAvailable && pendingPickerOwner == null && model.pickerResult.value == null &&
            view.pickerTarget(layer) == current.pickerTarget(layer)
        ) {
            pendingPickerOwner = pickerOwner
            pendingPickerOriginal = originalQuality
            pendingTarget = ArrayList(view.pickerTarget(layer))
            pendingReselection = view.reselecting
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }
    }
    val context = LocalContext.current
    val onPaste: () -> Unit = {
        if (top && actor != null && current.canReceivePhotos(actor) && !model.needsOriginalDraft(current) &&
            current == model.state.value && model.identity.value.publishingActor() == actor
        ) {
            val clip = runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip }.getOrNull()
            model.pickPhotos(actor, publishingClipboardImages(clip), fromClipboard = true, originalQuality = originalQuality)
        }
    }
    val home = layer.editDraftId == null && layer.timelineEntryId == null && layer.threadId == null && !queueActive
    val state = current.takeIf { actor != null && it.actor == actor }?.visibleAlbumState()
        ?: if (home && actor != null) PublishingViewState(actor = actor, busy = true) else null
    val openingHome = home && state?.openingHome() == true
    var selected by rememberSaveable(identity.accountId, identity.revision) { mutableStateOf<String?>(null) }
    val albumKeys = current.takeIf { it.actor == actor }?.journal?.album.orEmpty().map(PublishingAlbumPhoto::key)
    var previousAlbum by remember(actor) { mutableStateOf(emptyList<String>()) }
    LaunchedEffect(actor, current.actor, albumKeys) {
        if (actor == null || actor != current.actor) return@LaunchedEffect
        val previousIndex = previousAlbum.indexOfFirst { it == selected }
        if (selected != null && selected !in albumKeys) {
            selected = albumKeys.getOrNull(previousIndex.coerceIn(0, (albumKeys.size - 1).coerceAtLeast(0)))
        }
        previousAlbum = albumKeys
    }
    var backSheet by rememberSaveable(actor?.id) { mutableStateOf(false) }
    var discardTemporary by remember(actor) { mutableStateOf(false) }
    val onBack = {
        when {
            state == null || state.queued || openingHome -> onClose()
            actor != null && state.pendingRemoval != null -> model.undoRemoval(actor, state.pendingRemoval)
            !state.busy && model.shouldConfirmTemporaryExit(state) -> discardTemporary = true
            !state.busy && state.screen == PublishingScreen.MEDIA && state.journal?.origin?.baseRevisionId != null ->
                model.closeEditor(onClose)
            !state.busy && state.screen == PublishingScreen.MEDIA -> backSheet = true
            else -> model.back(onClose)
        }
    }
    BackHandler(enabled = top, onBack = onBack)
    Box(Modifier.fillMaxSize().imePadding().testTag("publishing-layer")) {
        if (actor == null || state == null) {
            PublishingPhoneFrame(stringResource(R.string.publishing_title), stringResource(R.string.publishing_back), onClose) {
                val space = ArtVennDesign.spacing
                Box(Modifier.fillMaxSize().padding(space.getValue(5)), contentAlignment = Alignment.Center) {
                    if (identity.accountId == null) {
                        PublishingPhoneAction(
                            stringResource(R.string.publishing_sign_in), { onAction(ShellAction.OpenSignIn()) },
                            style = PublishingActionStyle.OUTLINE,
                        )
                    } else PublishingCaption(stringResource(R.string.publishing_confirming_account))
                }
            }
        } else key(actor, state.screen) {
            when (state.screen) {
                PublishingScreen.START -> PublishingStartScreen(
                    state, model, camera, onBack, onPick, onPaste,
                    originalQuality = originalQuality, onOriginalQualityChange = setOriginalQuality,
                    onWork = { onAction(ShellAction.OpenPublishedWork(it)) },
                    fromTimeline = fromTimeline,
                    requestedTimeline = layer.timelineEntryId,
                    requestedThread = layer.threadId,
                    active = top && pendingPickerOwner == null && picked == null,
                    openingHome = openingHome,
                )
                PublishingScreen.MEDIA -> PublishingMediaScreen(
                    state, model, camera, onBack, onPick, onPaste, { selected = it }, selected,
                    originalQuality = originalQuality, onOriginalQualityChange = setOriginalQuality,
                )
                PublishingScreen.EDIT -> if (state.queued) {
                    QueuedPublicationScreen(state, model, onClose)
                } else {
                    PublishingDescriptionScreen(state, model, onBack, onQueued = {
                        onQueued(model, actor)
                        onClose()
                    }, onSelected = { selected = it }, camera = camera, onPick = onPick,
                        onPastePhotos = onPaste, originalQuality = originalQuality,
                        onOriginalQualityChange = setOriginalQuality,
                    )
                }
                PublishingScreen.PREVIEW -> PublishingPreviewScreen(state, model, onBack)
                PublishingScreen.DRAFTS -> {
                    val space = ArtVennDesign.spacing
                    val scroll = rememberScrollState()
                    val draftsScroll = rememberLazyGridState()
                    val listScrolled = draftsScroll.firstVisibleItemIndex > 0 ||
                        draftsScroll.firstVisibleItemScrollOffset > 2
                    PublishingPhoneFrame(
                        stringResource(R.string.publishing_drafts), stringResource(R.string.publishing_back), onBack,
                        modifier = Modifier.testTag("publishing-drafts"),
                        line = if (state.selectedDraft == null) listScrolled else scroll.value > 2,
                    ) {
                        if (state.selectedDraft == null) {
                            PublishingDraftGrid(state, model, draftsScroll)
                        } else {
                            Column(
                                Modifier.fillMaxSize().verticalScroll(scroll).padding(space.getValue(5)),
                                verticalArrangement = Arrangement.spacedBy(space.getValue(3)),
                            ) {
                                PublishingStatus(state)
                                PublishingDrafts(state, model)
                            }
                        }
                    }
                }
            }
        }
        if (top && state?.importing == true && state.screen != PublishingScreen.EDIT) {
            PublishingPhoneAction(stringResource(R.string.publishing_web_write_first), model::writeDuringImport,
                Modifier.align(Alignment.BottomCenter).padding(ArtVennDesign.spacing.getValue(5)),
                style = PublishingActionStyle.SEAL)
        }
        if (top) state?.importPrompt?.let { ImportSpaceDialog(it) }
        if (backSheet && state?.screen == PublishingScreen.MEDIA) PublishingSheet(
            stringResource(R.string.publishing_web_edit_exit), { backSheet = false },
        ) {
            PublishingPhoneAction(stringResource(R.string.publishing_web_reselect), {
                backSheet = false
                model.chooseNewPhotos()
            }, Modifier.fillMaxWidth(), enabled = !state.busy && !state.uploading)
            if (!state.temporary) PublishingPhoneAction(
                stringResource(R.string.publishing_web_save_exit), { model.saveDraft(onSaved = onClose) },
                Modifier.fillMaxWidth(), enabled = !state.busy && !state.uploading &&
                    state.journal?.photos?.all { it.phase == PublishingPhotoPhase.READY && it.cancelId == null } == true,
            )
            if (state.notice != null) PublishingStatus(state)
            PublishingPhoneAction(stringResource(R.string.publishing_resume), { backSheet = false }, Modifier.fillMaxWidth())
        }
        if (discardTemporary) PublishingConfirmation(R.string.publishing_confirm_discard_temporary, { discardTemporary = false }) {
            discardTemporary = false
            model.clearEditor()
        }
    }
}

internal val PublishingPhotoPhase.message: Int
    get() = when (this) {
        PublishingPhotoPhase.PREPARED -> R.string.publishing_photo_prepared
        PublishingPhotoPhase.UNCONFIRMED -> R.string.publishing_photo_unconfirmed
        PublishingPhotoPhase.PROCESSING -> R.string.publishing_photo_processing
        PublishingPhotoPhase.READY -> R.string.publishing_photo_ready
        PublishingPhotoPhase.FAILED -> R.string.publishing_photo_failed
    }

@Composable
internal fun PendingSubmission(state: PublishingViewState, model: PublishingModel) {
    FooterButton(stringResource(R.string.publishing_check_receipt), enabled = !state.busy, onClick = {
        model.checkSubmission(retry = false)
    })
    FooterButton(stringResource(R.string.publishing_retry_same_submission), enabled = !state.busy, onClick = {
        model.checkSubmission(retry = true)
    })
}

@Composable
private fun PublishingDrafts(state: PublishingViewState, model: PublishingModel) {
    val selected = state.selectedDraft
    var confirmDelete by remember(selected?.id) { mutableStateOf(false) }
    var snapshot by remember(selected?.id) { mutableStateOf<String?>(null) }
    var conflictChoice by remember(selected?.id) { mutableStateOf<PublishingConflictChoice?>(null) }
    if (selected != null) {
        PublishingText(selected.content.title.ifBlank { stringResource(R.string.publishing_untitled_draft) })
        if (selected.content.body.isNotBlank()) PublishingText(selected.content.body)
        if (!selected.content.canEditText()) PublishingText(stringResource(R.string.publishing_existing_media))
        val conflict = selected.conflict
        if (conflict != null) {
            PublishingText(stringResource(R.string.publishing_conflict))
            conflict.device?.let {
                PublishingText(stringResource(R.string.publishing_device_revision, it.baseRevision))
                PublishingDraftComparison(it.content, it.savedAt)
            }
            FooterButton(stringResource(R.string.publishing_conflict_device), enabled = !state.busy, onClick = {
                conflictChoice = PublishingConflictChoice.DEVICE
            })
            conflict.account?.let {
                PublishingText(stringResource(R.string.publishing_account_revision, it.revision))
                PublishingDraftComparison(it.content, it.updatedAt)
            }
            FooterButton(stringResource(R.string.publishing_conflict_account), enabled = !state.busy, onClick = {
                conflictChoice = PublishingConflictChoice.ACCOUNT
            })
        }
        if (selected.conflict == null && selected.content.canEditText()) {
            FooterButton(
                stringResource(R.string.publishing_open_draft),
                enabled = !state.busy && model.canResumeDraft(state, selected),
                onClick = { model.resumeDraft() },
            )
        }
        FooterButton(
            stringResource(R.string.publishing_delete_draft),
            enabled = !state.busy && state.journal?.origin?.id != selected.id && state.journal?.commandPending != true,
            onClick = { confirmDelete = true },
        )
        val history = state.history
        if (history == null) {
            FooterButton(stringResource(R.string.publishing_draft_history), enabled = !state.busy, onClick = { model.draftHistory() })
        } else {
            if (history.items.isEmpty()) PublishingText(stringResource(R.string.publishing_draft_history_empty))
            for (item in history.items) {
                PublishingText(item.createdAt)
                if (item.content.title.isNotBlank()) PublishingText(item.content.title)
                FooterButton(
                    stringResource(R.string.publishing_restore_version),
                    enabled = !state.busy && selected.conflict == null && state.journal?.let { it.commandPending || it.dirty } != true,
                    onClick = { snapshot = item.id },
                )
            }
            if (history.page > 1) FooterButton(stringResource(R.string.a5_previous_entry), !state.busy, onClick = {
                model.draftHistory(history.page.toInt() - 1)
            })
            if (history.page < history.totalPages && history.page < 10_000) {
                FooterButton(stringResource(R.string.publishing_more_drafts), !state.busy, onClick = {
                    model.draftHistory(history.page.toInt() + 1)
                })
            }
        }
        snapshot?.let { id ->
            val requestId = remember(selected.id, id) { RequestIdentity.next() }
            PublishingConfirmation(R.string.publishing_confirm_restore_version, { snapshot = null }) {
                snapshot = null
                model.restoreSnapshot(selected.id, id, requestId)
            }
        }
        conflictChoice?.let { choice ->
            val requestId = remember(selected.id, selected.conflict?.id, choice) { RequestIdentity.next() }
            PublishingConfirmation(R.string.publishing_confirm_conflict, { conflictChoice = null }) {
                conflictChoice = null
                model.resolveConflict(selected.id, choice, requestId)
            }
        }
        if (confirmDelete) {
            PublishingConfirmation(R.string.publishing_confirm_delete, { confirmDelete = false }) {
                confirmDelete = false
                model.deleteDraft()
            }
        }
        return
    }
}

@Composable
private fun PublishingDraftComparison(content: PublishingContent, savedAt: String) {
    PublishingText(savedAt)
    if (content.title.isNotBlank()) PublishingText(content.title)
    if (content.body.isNotBlank()) PublishingText(content.body.lineSequence().take(4).joinToString("\n").take(280))
    if (content.items.isNotEmpty()) PublishingText(stringResource(R.string.publishing_draft_photo_count, content.items.size))
}

@Composable
private fun PublishingText(value: String) {
    Text(value, style = ArtVennDesign.type("body"), color = ArtVennDesign.colors.getValue("text-primary"))
}

@Composable
internal fun PublishingConfirmation(message: Int, cancel: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        text = { PublishingText(stringResource(message)) },
        dismissButton = { FooterButton(stringResource(R.string.dialog_cancel), enabled = true, onClick = cancel) },
        confirmButton = { FooterButton(stringResource(R.string.dialog_confirm), enabled = true, onClick = confirm) },
    )
}

internal val PublishingVisibility.title: Int
    get() = when (this) {
        PublishingVisibility.PUBLIC -> R.string.publishing_public
        PublishingVisibility.SELF -> R.string.publishing_self
        PublishingVisibility.UNKNOWN -> R.string.publishing_visibility
    }

internal val PublishingNotice.message: Int
    get() = when (this) {
        PublishingNotice.DISK_LOW -> R.string.space_import_low
        PublishingNotice.LOAD_FAILED -> R.string.publishing_load_failed
        PublishingNotice.SAVE_FAILED -> R.string.publishing_save_failed
        PublishingNotice.SAVED -> R.string.publishing_saved
        PublishingNotice.CONFLICT -> R.string.publishing_conflict
        PublishingNotice.INVALID -> R.string.publishing_invalid
        PublishingNotice.UNSUPPORTED -> R.string.publishing_unsupported_draft
        PublishingNotice.NOT_READY -> R.string.publishing_not_ready
        PublishingNotice.UNKNOWN_RESULT -> R.string.publishing_unknown
        PublishingNotice.FAILED -> R.string.publishing_failed
        PublishingNotice.PHOTO_FAILED -> R.string.publishing_photos_failed
        PublishingNotice.LIVE_COUNTERPART_REQUIRED -> R.string.publishing_live_counterpart_required
        PublishingNotice.STANDARD_MOTION_UNAVAILABLE -> R.string.publishing_standard_motion_unavailable
    PublishingNotice.NO_CLIPBOARD_IMAGE -> R.string.publishing_clipboard_empty
    PublishingNotice.OTHER_CONTEXT -> R.string.publishing_other_context
    PublishingNotice.IMAGE_REQUIRED -> R.string.publishing_requires_photo
    PublishingNotice.TITLE_REQUIRED -> R.string.publishing_requires_title
    }

@Composable
private fun ImportSpaceDialog(prompt: ImportPrompt) {
    var manage by remember(prompt) { mutableStateOf(false) }
    val cancel = { prompt.answer.complete(false); Unit }
    AlertDialog(
        onDismissRequest = { if (manage) manage = false else cancel() },
        title = { Text(stringResource(when {
            manage -> R.string.space_title
            prompt.low -> R.string.space_import_low
            else -> R.string.space_import_title
        })) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (manage) StoragePage() else {
                    Text(stringResource(
                        if (prompt.peak.uncertain) R.string.space_import_uncertain else R.string.space_import_body,
                        spaceSize(prompt.peak.held), spaceSize(prompt.peak.extra),
                    ))
                    if (LocalDeviceStorage.current != null) {
                        PublishingPhoneAction(stringResource(R.string.space_manage), { manage = true })
                    }
                }
            }
        },
        confirmButton = {
            if (manage) PublishingPhoneAction(stringResource(R.string.publishing_back), { manage = false })
            else PublishingPhoneAction(stringResource(if (prompt.low) R.string.retry else R.string.space_import_continue),
                { prompt.answer.complete(true) })
        },
        dismissButton = { PublishingPhoneAction(stringResource(R.string.space_import_reduce), cancel) },
    )
}
