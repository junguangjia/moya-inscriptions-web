package com.artvenn.app.publishing

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import coil3.compose.AsyncImage
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennHeaderIconButton
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.model.PublishingContent
import com.artvenn.model.PublishingConflictChoice
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.RequestIdentity
import com.artvenn.model.WorkAuthorship
import com.artvenn.model.WorkAuthorshipKind

@Composable
internal fun PublishEntry(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.publishing_entry)
    androidx.compose.foundation.layout.Box(
        modifier.size(48.dp)
            .background(ArtVennDesign.colors.getValue("background-page"), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .testTag("publishing-entry"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "＋",
            style = ArtVennDesign.type("card-title"),
            color = ArtVennDesign.colors.getValue("text-primary"),
        )
    }
}

@Composable
internal fun PublishingLayer(layer: ShellLayer.Publishing, top: Boolean, onAction: (ShellAction) -> Unit) {
    val sources = LocalPublishingSources.current
    val onClose = { onAction(ShellAction.CloseLayer(layer.identity)) }
    if (sources == null) {
        PublishingHeader(onBack = onClose)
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
    val model: PublishingModel = viewModel(factory = factory)
    val identity by model.identity.collectAsStateWithLifecycle()
    val current by model.state.collectAsStateWithLifecycle()
    val actor = identity.publishingActor()
    val camera = rememberPublishingCamera(actor, model)
    val state = current.takeIf { actor != null && it.actor == actor }
    var discardTemporary by remember(actor) { mutableStateOf(false) }
    val onBack = {
        when {
            state == null -> onClose()
            !state.busy && model.shouldConfirmTemporaryExit(state) -> discardTemporary = true
            else -> model.back(onClose)
        }
    }
    BackHandler(enabled = top) { onBack() }
    if (discardTemporary) {
        PublishingConfirmation(R.string.publishing_confirm_discard_temporary, { discardTemporary = false }) {
            discardTemporary = false
            model.clearEditor()
        }
    }

    val spacing = ArtVennDesign.spacing.getValue(4)
    Column(Modifier.fillMaxSize().imePadding().testTag("publishing-layer")) {
        PublishingHeader(onBack)
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(spacing),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            if (identity.accountId == null) {
                FooterButton(stringResource(R.string.publishing_sign_in), enabled = true, onClick = {
                    onAction(ShellAction.OpenSignIn())
                })
            } else if (state == null || actor == null) {
                PublishingText(stringResource(R.string.publishing_confirming_account))
            } else {
                key(actor) {
                    PublishingBody(
                        state, model, camera,
                        openWork = { onAction(ShellAction.OpenPublishedWork(it)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PublishingHeader(onBack: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
        modifier = Modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(3)),
    ) {
        ArtVennHeaderIconButton(
            icon = ArtVennIcons.Back,
            contentDescription = stringResource(R.string.publishing_back),
            onClick = onBack,
        )
        Text(
            stringResource(R.string.publishing_title),
            style = ArtVennDesign.type("card-title"),
            color = ArtVennDesign.colors.getValue("text-primary"),
        )
    }
}

@Composable
private fun PublishingBody(
    state: PublishingViewState,
    model: PublishingModel,
    camera: PublishingCamera,
    openWork: (String) -> Unit,
) {
    val notice = state.notice
    if (state.busy) PublishingText(stringResource(R.string.publishing_working))
    if (notice != null) PublishingText(stringResource(notice.message))
    if (state.limits == null) {
        if (!state.busy) FooterButton(stringResource(R.string.retry), enabled = true, onClick = model::retryAccess)
        return
    }
    when (state.screen) {
        PublishingScreen.START -> {
            state.receipt?.let {
                PublishingText(stringResource(R.string.publishing_receipt_confirmed))
                FooterButton(stringResource(R.string.publishing_view_work), enabled = true, onClick = { openWork(it.workId) })
            }
            FooterButton(
                stringResource(if (state.journal != null) R.string.publishing_resume else R.string.publishing_write),
                enabled = !state.busy,
                onClick = { model.edit() },
            )
            if (state.notice == PublishingNotice.OTHER_CONTEXT) {
                FooterButton(stringResource(R.string.publishing_resume_other), enabled = !state.busy, onClick = {
                    model.edit(resumeOther = true)
                })
            }
            if (state.journal == null) {
                FooterButton(stringResource(R.string.publishing_start_temporary), enabled = !state.busy, onClick = {
                    model.edit(temporary = true)
                })
            }
            FooterButton(stringResource(R.string.publishing_drafts), enabled = !state.busy, onClick = { model.drafts() })
        }
        PublishingScreen.EDIT -> PublishingEditor(state, model, camera)
        PublishingScreen.DRAFTS -> PublishingDrafts(state, model)
        PublishingScreen.PREVIEW -> {
            val journal = state.journal ?: return
            PublishingText(journal.content.title)
            PublishingText(journal.content.body)
            val actor = state.actor ?: return
            val cover = journal.coverPhoto
            if (cover != null && journal.coverPhotoCrop != null) {
                PublishingText(stringResource(R.string.publishing_photo_cover))
                PublishingLocalCropPreview(
                    model.photoFile(actor, cover.key),
                    cover,
                    composePublishingCrop(cover.edit.crop, journal.coverPhotoCrop),
                )
            }
            for (photo in journal.photos) {
                PublishingLocalCropPreview(
                    model.photoFile(actor, photo.key), photo,
                    crop = photo.feedWindow(journal.feedStageRatio, photo.edit.effectivePublishingFeed()),
                    stageRatio = journal.feedStageRatio,
                )
            }
            PublishingText(stringResource(journal.content.visibility.title))
            FooterButton(
                stringResource(R.string.publishing_submit),
                enabled = !state.busy && !journal.commandPending,
                onClick = { model.publish() },
            )
            if (journal.pendingSubmit != null) PendingSubmission(state, model)
        }
    }
}

@Composable
private fun PublishingEditor(state: PublishingViewState, model: PublishingModel, camera: PublishingCamera) {
    val journal = state.journal ?: return
    val content = journal.content
    val actor = state.actor ?: return
    val editable = model.canEdit(state, journal)
    if (state.temporary) PublishingText(stringResource(R.string.publishing_temporary_description))
    var confirmDiscard by remember(journal.origin?.id) { mutableStateOf(false) }
    var chooseTimeline by remember(actor) { mutableStateOf(false) }
    if (!content.canEditText()) {
        PublishingText(stringResource(R.string.publishing_existing_media))
        return
    }
    if (content.timelineEntryId != null) PublishingText(stringResource(R.string.publishing_timeline_linked))
    OutlinedTextField(
        value = content.title,
        onValueChange = { if (it.length <= 800) model.change(actor, content.copy(title = it)) },
        label = { PublishingText(stringResource(R.string.publishing_work_title)) },
        enabled = editable,
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("publishing-work-title"),
    )
    OutlinedTextField(
        value = content.body,
        onValueChange = { if (it.length <= 40_000) model.change(actor, content.copy(body = it)) },
        label = { PublishingText(stringResource(R.string.publishing_work_body)) },
        enabled = editable,
        minLines = 4,
        modifier = Modifier.fillMaxWidth().testTag("publishing-work-body"),
    )
    PublishingPhotos(state, model, journal, actor, editable, camera)
    PublishingText(stringResource(R.string.publishing_authorship))
    for ((kind, label) in authorshipOptions) {
        Choice(
            title = stringResource(label),
            enabled = editable,
            selected = content.authorship?.kind == kind,
            onSelect = { model.change(actor, content.copy(authorship = WorkAuthorship(kind))) },
        )
    }
    content.authorship?.takeIf { it.kind != WorkAuthorshipKind.ORIGINAL }?.let { authorship ->
        OutlinedTextField(
            value = authorship.originalAuthor.orEmpty(),
            onValueChange = { if (it.length <= 100) model.change(actor, content.copy(authorship = authorship.copy(originalAuthor = it.takeIf(String::isNotBlank)))) },
            label = { PublishingText(stringResource(R.string.publishing_original_author)) },
            enabled = editable, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = authorship.referenceTitle.orEmpty(),
            onValueChange = { if (it.length <= 200) model.change(actor, content.copy(authorship = authorship.copy(referenceTitle = it.takeIf(String::isNotBlank)))) },
            label = { PublishingText(stringResource(R.string.publishing_reference_title)) },
            enabled = editable, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = authorship.sourceNote.orEmpty(),
            onValueChange = { if (it.length <= 500) model.change(actor, content.copy(authorship = authorship.copy(sourceNote = it.takeIf(String::isNotBlank)))) },
            label = { PublishingText(stringResource(R.string.publishing_source_note)) },
            enabled = editable, modifier = Modifier.fillMaxWidth(),
        )
    }
    PublishingText(stringResource(R.string.publishing_visibility))
    for (visibility in listOf(PublishingVisibility.PUBLIC, PublishingVisibility.SELF)) {
        Choice(
            title = stringResource(visibility.title),
            enabled = editable,
            selected = content.visibility == visibility,
            onSelect = { model.change(actor, content.copy(visibility = visibility)) },
        )
    }

    if (journal.threadId != null) PublishingText(stringResource(R.string.publishing_thread_attached))
    if (journal.origin?.baseRevisionId == null && journal.threadId == null) {
        FooterButton(stringResource(R.string.publishing_change_timeline), enabled = editable, onClick = { chooseTimeline = true })
    }
    if (chooseTimeline) PublishingTimelinePicker(
        current = content.timelineEntryId,
        onClose = { chooseTimeline = false },
        onSelect = {
            chooseTimeline = false
            model.change(actor, content.copy(timelineEntryId = it))
        },
    )
    if (state.notice == PublishingNotice.CONFLICT) {
        FooterButton(stringResource(R.string.publishing_draft_history), enabled = !state.busy, onClick = model::showDraftConflict)
    }
    if (journal.pendingSubmit != null) {
        PendingSubmission(state, model)
    } else {
        if (!state.temporary) {
            FooterButton(
                stringResource(if (journal.pendingSnapshot != null) R.string.publishing_check_save else R.string.publishing_save),
                enabled = !state.busy,
                onClick = { model.saveDraft() },
            )
        }
        FooterButton(
            stringResource(R.string.publishing_preview),
            enabled = editable,
            onClick = model::preview,
        )
        if (!journal.commandPending) {
            FooterButton(stringResource(R.string.publishing_clear), enabled = !state.busy, onClick = { confirmDiscard = true })
        }
    }
    if (confirmDiscard) {
        PublishingConfirmation(R.string.publishing_confirm_clear, { confirmDiscard = false }) {
            confirmDiscard = false
            model.clearEditor()
        }
    }
}

@Composable
private fun PublishingPhotos(
    state: PublishingViewState,
    model: PublishingModel,
    journal: PublishingJournal,
    actor: PublishingActor,
    editable: Boolean,
    camera: PublishingCamera,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        if (uris.isNotEmpty()) model.pickPhotos(actor, uris)
    }
    var cropPhotoKey by remember(actor) { mutableStateOf<String?>(null) }
    var coverOpen by remember(actor) { mutableStateOf(false) }
    var feedPhotoKey by remember(actor) { mutableStateOf<String?>(null) }
    val cover = journal.coverPhoto
    if (cover != null && coverOpen) {
        PublishingCoverPicker(
            file = model.photoFile(actor, cover.key), photo = cover, current = journal.coverPhotoCrop,
            onDismiss = { coverOpen = false },
            onApply = { crop ->
                coverOpen = false
                model.frameCover(actor, cover.key, crop)
            },
        )
    }
    val feedPhoto = journal.photos.firstOrNull { it.key == feedPhotoKey }
    if (feedPhoto != null) {
        PublishingFeedPicker(
            file = model.photoFile(actor, feedPhoto.key), photo = feedPhoto, stageRatio = journal.feedStageRatio,
            onDismiss = { feedPhotoKey = null },
            onApply = { framing ->
                feedPhotoKey = null
                model.frameFeed(actor, feedPhoto.key, framing)
            },
        )
    }
    val cropPhoto = journal.photos.firstOrNull { it.key == cropPhotoKey }
    if (cropPhoto != null) {
        PublishingCropPicker(
            file = model.photoFile(actor, cropPhoto.key),
            photo = cropPhoto,
            photos = journal.photos,
            onDismiss = { cropPhotoKey = null },
            onApply = { preset, all, crop ->
                cropPhotoKey = null
                model.cropPhotos(actor, cropPhoto.key, preset, all, crop)
            },
        )
    }
    PublishingText(stringResource(R.string.publishing_photos))
    if (cover != null) {
        TextButton(enabled = editable, onClick = { coverOpen = true }) {
            Text(stringResource(R.string.publishing_cover_framing))
        }
    }
    if (journal.content.items.isNotEmpty()) PublishingText(stringResource(R.string.publishing_remote_media_preserved))
    val photoLimit = (state.limits?.maxItems ?: 0).coerceAtMost(if (journal.threadId != null) 3 else 50)
    if (model.photoPickerAvailable && journal.content.items.isEmpty() && journal.photos.size < photoLimit) {
        FooterButton(
            stringResource(R.string.publishing_choose_photos),
            enabled = editable,
            onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
        )
        if (camera.available) {
            FooterButton(
                stringResource(R.string.publishing_take_photo),
                enabled = editable && !camera.pending,
                onClick = camera.launch,
            )
        }
        if (camera.failed) PublishingText(stringResource(R.string.publishing_camera_failed))
    }
    journal.photos.forEachIndexed { index, photo ->
        key(photo.key) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PublishingThumbnail(photo, index, actor, model)
                Column(Modifier.padding(horizontal = ArtVennDesign.spacing.getValue(2))) {
                    PublishingText(stringResource(photo.phase.message))
                    if (photo.edit.crop != null) PublishingText(stringResource(R.string.publishing_crop_applied))
                    if (journal.coverPhotoKey == photo.key || journal.coverPhotoKey == null && index == 0) {
                        PublishingText(stringResource(R.string.publishing_photo_cover))
                    }
                }
            }
            if (!journal.commandPending) {
                Row {
                    TextButton(onClick = { model.movePhoto(actor, photo.key, -1) }, enabled = editable && index > 0) {
                        Text(stringResource(R.string.publishing_photo_move_up))
                    }
                    TextButton(onClick = { model.movePhoto(actor, photo.key, 1) }, enabled = editable && index < journal.photos.lastIndex) {
                        Text(stringResource(R.string.publishing_photo_move_down))
                    }
                    TextButton(onClick = { model.rotatePhoto(actor, photo.key) }, enabled = editable) {
                        Text(stringResource(R.string.publishing_photo_rotate))
                    }
                }
                if (photo.isTallerThanFeed(journal.feedStageRatio)) {
                    TextButton(onClick = { feedPhotoKey = photo.key }, enabled = editable) {
                        Text(stringResource(R.string.publishing_feed_framing))
                    }
                }
                Row {
                    TextButton(onClick = { cropPhotoKey = photo.key }, enabled = editable) {
                        Text(stringResource(R.string.publishing_crop_photo))
                    }
                    TextButton(onClick = { model.chooseCover(actor, photo.key) }, enabled = editable) {
                        Text(stringResource(R.string.publishing_photo_make_cover))
                    }
                    TextButton(onClick = { model.removePhoto(actor, photo.key) }, enabled = editable) {
                        Text(stringResource(R.string.publishing_photo_remove))
                    }
                    if (photo.phase == PublishingPhotoPhase.FAILED && photo.itemId != null && photo.cancelId == null) {
                        TextButton(onClick = { model.retryProcessing(actor, photo.key) }, enabled = editable) {
                            Text(stringResource(R.string.publishing_photo_retry_processing))
                        }
                    }
                }
            }
        }
    }
    if (state.cropUndo?.after?.keys?.any { key -> journal.photos.any { it.key == key } } == true) {
        TextButton(onClick = { model.undoCrop(actor) }, enabled = editable) {
            Text(stringResource(R.string.publishing_crop_undo))
        }
    }
    if (state.uploading) {
        val transfer by model.transfer.collectAsStateWithLifecycle()
        transfer?.takeIf { it.actor == actor }?.let {
            val fraction = (it.bytesSent.toFloat() / it.length).coerceIn(0f, 1f)
            PublishingText(stringResource(R.string.publishing_photo_progress, it.current, it.total, (fraction * 100).toInt()))
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        }
        FooterButton(stringResource(R.string.publishing_pause_upload), enabled = true, onClick = model::pauseUpload)
    } else if (journal.photos.any { it.phase != PublishingPhotoPhase.READY }) {
        FooterButton(stringResource(R.string.publishing_upload_photos), enabled = editable, onClick = { model.uploadPhotos(actor) })
    }
}

@Composable
private fun PublishingThumbnail(
    photo: LocalPublishingPhoto,
    index: Int,
    actor: PublishingActor,
    model: PublishingModel,
) {
    AsyncImage(
        model = model.photoFile(actor, photo.key),
        contentDescription = stringResource(R.string.publishing_photo_description, index + 1),
        modifier = Modifier.size(92.dp).rotate(photo.edit.rotation.toFloat()),
        contentScale = ContentScale.Fit,
    )
}

private val PublishingPhotoPhase.message: Int
    get() = when (this) {
        PublishingPhotoPhase.PREPARED -> R.string.publishing_photo_prepared
        PublishingPhotoPhase.UNCONFIRMED -> R.string.publishing_photo_unconfirmed
        PublishingPhotoPhase.PROCESSING -> R.string.publishing_photo_processing
        PublishingPhotoPhase.READY -> R.string.publishing_photo_ready
        PublishingPhotoPhase.FAILED -> R.string.publishing_photo_failed
    }

@Composable
private fun PendingSubmission(state: PublishingViewState, model: PublishingModel) {
    FooterButton(stringResource(R.string.publishing_check_receipt), enabled = !state.busy, onClick = {
        model.checkSubmission(retry = false)
    })
    FooterButton(stringResource(R.string.publishing_retry_same_submission), enabled = !state.busy, onClick = {
        model.checkSubmission(retry = true)
    })
}

@Composable
private fun PublishingDrafts(state: PublishingViewState, model: PublishingModel) {
    val drafts = state.drafts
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
                enabled = !state.busy && state.journal?.dirty != true && state.journal?.commandPending != true,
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
    if (drafts == null && !state.busy) {
        FooterButton(stringResource(R.string.retry), enabled = true, onClick = { model.drafts() })
    } else if (drafts?.isEmpty() == true) {
        PublishingText(stringResource(R.string.publishing_no_drafts))
    } else {
        drafts.orEmpty().forEach { draft ->
            val actor = state.actor
            FooterButton(
                text = draft.title.ifBlank { draft.excerpt.ifBlank { stringResource(R.string.publishing_untitled_draft) } },
                enabled = !state.busy,
                onClick = { if (actor != null) model.selectDraft(actor, draft.id) },
            )
        }
        if (state.nextDraftPage != null) {
            FooterButton(stringResource(R.string.publishing_more_drafts), enabled = !state.busy, onClick = { model.drafts(append = true) })
        }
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
private fun Choice(title: String, enabled: Boolean, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.RadioButton, onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, enabled = enabled, onClick = null, modifier = Modifier.size(48.dp))
        PublishingText(title)
    }
}

@Composable
private fun PublishingText(value: String) {
    Text(value, style = ArtVennDesign.type("body"), color = ArtVennDesign.colors.getValue("text-primary"))
}

@Composable
private fun PublishingConfirmation(message: Int, cancel: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = cancel,
        text = { PublishingText(stringResource(message)) },
        dismissButton = { FooterButton(stringResource(R.string.dialog_cancel), enabled = true, onClick = cancel) },
        confirmButton = { FooterButton(stringResource(R.string.dialog_confirm), enabled = true, onClick = confirm) },
    )
}

private val authorshipOptions = listOf(
    WorkAuthorshipKind.ORIGINAL to R.string.publishing_original,
    WorkAuthorshipKind.COPY_PRACTICE to R.string.publishing_copy_practice,
    WorkAuthorshipKind.MATERIAL_SHARING to R.string.publishing_material_sharing,
)

private val PublishingVisibility.title: Int
    get() = when (this) {
        PublishingVisibility.PUBLIC -> R.string.publishing_public
        PublishingVisibility.SELF -> R.string.publishing_self
        PublishingVisibility.UNKNOWN -> R.string.publishing_visibility
    }

private val PublishingNotice.message: Int
    get() = when (this) {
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
    PublishingNotice.OTHER_CONTEXT -> R.string.publishing_other_context
    PublishingNotice.IMAGE_REQUIRED -> R.string.publishing_requires_photo
    PublishingNotice.TITLE_REQUIRED -> R.string.publishing_requires_title
    }
