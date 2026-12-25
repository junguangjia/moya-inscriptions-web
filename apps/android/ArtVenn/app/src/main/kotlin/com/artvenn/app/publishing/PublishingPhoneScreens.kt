package com.artvenn.app.publishing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.discussion.DiscussionMentionButton
import com.artvenn.app.discussion.DiscussionMentionEditor
import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.app.discussion.LocalDiscussionSources
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.model.PublishingQuality
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.WorkAuthorship
import com.artvenn.model.WorkAuthorshipKind
import kotlin.math.abs
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect

private enum class StartChoice { PHOTOS, CAMERA }

@Composable
internal fun PublishingStartScreen(
    state: PublishingViewState,
    model: PublishingModel,
    camera: PublishingCamera,
    onBack: () -> Unit,
    onSelectPhotos: () -> Unit,
    onPastePhotos: () -> Unit,
    originalQuality: Boolean,
    onOriginalQualityChange: (Boolean) -> Unit,
    onWork: (String) -> Unit,
    fromTimeline: Boolean = false,
    requestedTimeline: String? = null,
    requestedThread: String? = null,
    active: Boolean = true,
    openingHome: Boolean = false,
) {
    val space = ArtVennDesign.spacing
    val actor = state.actor
    val otherDraft = model.needsOriginalDraft(state, requestedTimeline, requestedThread)
    val resumeOriginal = otherDraft || state.notice == PublishingNotice.OTHER_CONTEXT
    val canChoose = !otherDraft && active && actor != null && state.canReceivePhotos(actor) && (state.journal == null || state.reselecting ||
        (state.journal.photos.isEmpty() && state.journal.content.items.isEmpty() && !state.journal.commandPending))
    // The tile can be tapped on the first frame. Defer only the external action; a restored
    // journal, changed account, covered layer or a failed limits request cancels the tap.
    var requested by remember(model, actor, active) { mutableStateOf<StartChoice?>(null) }
    val acceptTap = openingHome && active && state.journal == null && requested == null
    LaunchedEffect(requested, openingHome, state, active) {
        val choice = requested ?: return@LaunchedEffect
        if (openingHome && state.journal == null) return@LaunchedEffect
        requested = null
        if (!active || actor == null || !canChoose || state.journal != null ||
            model.identity.value.publishingActor() != actor || model.state.value != state
        ) return@LaunchedEffect
        when (choice) {
            StartChoice.PHOTOS -> if (model.photoPickerAvailable) onSelectPhotos()
            StartChoice.CAMERA -> if (camera.available && !camera.pending) camera.launch()
        }
    }
    var more by rememberSaveable { mutableStateOf(false) }
    var timelineOpen by rememberSaveable(state.actor?.id) { mutableStateOf(false) }
    BackHandler(enabled = active && more && !timelineOpen) { more = false }
    val entry = model.journalAtEntry(state, requestedTimeline, requestedThread)
    val timeline = entry.content.timelineEntryId
    val thread = entry.threadId
    var timelineName by rememberSaveable(state.actor?.id, requestedTimeline, requestedThread) { mutableStateOf<String?>(null) }
    val showTimeline = thread == null && (fromTimeline || requestedTimeline != null || timeline != null)
    val count = if (thread != null) state.limits?.maxItems?.coerceAtMost(3) else state.limits?.maxItems
    PublishingPhoneFrame(
        title = stringResource(R.string.publishing_title),
        backLabel = stringResource(R.string.publishing_back),
        onBack = { if (more) more = false else onBack() },
        modifier = Modifier.testTag("publishing-start"),
        caption = count?.takeIf { thread != null }?.let { stringResource(R.string.publishing_web_select_caption, it) },
        action = {
            if (state.limits != null || openingHome) PublishingPhoneIcon(
                if (more) ArtVennIcons.Close else ArtVennIcons.ProfileMore,
                stringResource(if (more) R.string.publishing_collapse_more else R.string.publishing_web_more),
                { more = !more }, enabled = !state.busy && state.limits != null && requested == null,
            )
        },
        footer = {
            if (state.pendingRemoval != null && state.actor != null) {
                PublishingRemovalBar(state.pendingRemoval, state.actor, model)
            }
            if (more) PublishingQualityBar(originalQuality, canChoose, onOriginalQualityChange, concise = true)
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = space.getValue(5)),
            verticalArrangement = Arrangement.Center,
        ) {
            if (!openingHome) {
                PublishingStatus(state)
                if (otherDraft && state.notice != PublishingNotice.OTHER_CONTEXT) {
                    PublishingCaption(stringResource(R.string.publishing_other_context))
                }
            }
            if (state.limits == null && !openingHome) {
                if (state.localReady) {
                    PublishingCaption(stringResource(R.string.space_draft_local))
                    val label = when {
                        resumeOriginal -> R.string.publishing_resume_other
                        state.journal == null -> R.string.publishing_web_write_first
                        else -> R.string.publishing_resume
                    }
                    PublishingPhoneAction(stringResource(label), {
                        model.edit(resumeOther = resumeOriginal)
                    }, enabled = !state.busy)
                }
                if (!state.busy && !state.checkingLimits) PublishingPhoneAction(stringResource(R.string.retry), model::retryAccess)
                return@Column
            }
            state.receipt?.let { receipt ->
                PublishingCaption(stringResource(R.string.publishing_receipt_confirmed))
                PublishingPhoneAction(stringResource(R.string.publishing_view_work), { onWork(receipt.workId) })
            }
            val resume = state.journal?.let { it.photos.isNotEmpty() || it.content.items.isNotEmpty() ||
                it.content.title.isNotBlank() || it.content.body.isNotBlank() || it.origin != null } == true
            val startAction: () -> Unit = {
                if (state.reselecting) model.undoPhotoReselection()
                else model.edit(resumeOther = resumeOriginal)
            }
            val writing = when {
                state.reselecting -> R.string.publishing_web_undo_reselection
                resumeOriginal -> R.string.publishing_resume_other
                resume -> R.string.publishing_resume
                else -> R.string.publishing_web_write_first
            }
            PublishingStartChoices(
                more = more,
                onDrafts = if (state.reselecting || state.temporary) null else ({ model.drafts() }),
                camera = if (!openingHome) camera else camera.copy(launch = {
                    if (requested == null) requested = StartChoice.CAMERA
                }),
                chooseEnabled = acceptTap || canChoose && model.photoPickerAvailable && requested == null,
                cameraEnabled = (acceptTap || canChoose && requested == null) && !camera.pending,
                writing = writing,
                writingEnabled = !state.busy,
                timelineEnabled = !otherDraft && !state.busy && state.journal?.origin == null && state.journal?.commandPending != true,
                timelineCaption = if (timeline == null) null else timelineName ?: stringResource(R.string.publishing_timeline_linked),
                onSelect = {
                    if (!openingHome) onSelectPhotos() else if (requested == null) requested = StartChoice.PHOTOS
                },
                onPaste = onPastePhotos,
                onWrite = startAction,
                onTimeline = if (showTimeline) ({ timelineOpen = true }) else null,
            )
            if (more && state.journal == null) {
                PublishingPhoneAction(
                    stringResource(R.string.publishing_start_temporary), { more = false; model.edit(temporary = true) },
                    Modifier.align(Alignment.CenterHorizontally), enabled = !state.busy,
                )
            }
            if (camera.failed) PublishingCaption(stringResource(R.string.publishing_camera_failed))
        }
    }
    if (timelineOpen && actor != null) PublishingTimelinePicker(
        current = timeline,
        onClose = { timelineOpen = false },
        onEntryTitle = { timelineName = it },
    ) { entry ->
        timelineOpen = false
        model.selectStartTimeline(actor, entry)
    }
}

@Composable
private fun PublishingQualityBar(original: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit, concise: Boolean = false) {
    val space = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    PublishingRule()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = space.getValue(2), end = space.getValue(5)),
        horizontalArrangement = Arrangement.spacedBy(space.getValue(2)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = stringResource(R.string.publishing_web_original_quality)
        val hint = stringResource(
            if (original) R.string.publishing_web_original_quality_hint else R.string.publishing_web_standard_quality_hint,
        )
        Switch(
            original, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.getValue("background-surface"), checkedTrackColor = colors.getValue("seal-red"),
                checkedBorderColor = colors.getValue("seal-red"), uncheckedThumbColor = colors.getValue("text-secondary"),
                uncheckedTrackColor = colors.getValue("background-muted"), uncheckedBorderColor = colors.getValue("border-default"),
            ),
            modifier = Modifier.semantics { contentDescription = label; stateDescription = hint },
        )
        Column {
            Text(
                label,
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("body").copy(fontWeight = FontWeight.SemiBold),
            )
            if (!concise) PublishingCaption(hint)
        }
    }
}

/** The same actions stay reachable in a short window, or without a camera. */
@Composable
internal fun PublishingStartChoices(
    more: Boolean,
    onDrafts: (() -> Unit)?,
    camera: PublishingCamera,
    chooseEnabled: Boolean,
    cameraEnabled: Boolean,
    writing: Int,
    writingEnabled: Boolean,
    timelineEnabled: Boolean,
    timelineCaption: String?,
    onSelect: () -> Unit,
    onPaste: () -> Unit,
    onWrite: () -> Unit,
    onTimeline: (() -> Unit)?,
) {
    val space = ArtVennDesign.spacing
    val compact = LocalConfiguration.current.screenHeightDp <= 450
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 440.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(space.getValue(5)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                Modifier.widthIn(max = if (camera.available) 440.dp else 214.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(space.getValue(4)),
            ) {
                IllustratedChoice(
                    PublishingPrint.PHOTOS, stringResource(R.string.publishing_photos_short), Modifier.weight(1f), onSelect,
                    stringResource(R.string.publishing_choose_photos), enabled = chooseEnabled, compact = compact, large = true,
                )
                if (camera.available) IllustratedChoice(
                    PublishingPrint.CAMERA,
                    stringResource(if (camera.recoverable) R.string.space_camera_resume else R.string.publishing_take_photo),
                    Modifier.weight(1f), camera.launch,
                    enabled = cameraEnabled, compact = compact, large = true,
                )
            }
            // An existing journal can disable both media actions. Keep its original recovery
            // action in reach even when the optional new-work tools are collapsed.
            val newWork = writing == R.string.publishing_web_write_first
            if (!newWork) {
                PublishingPhoneAction(
                    stringResource(writing), onWrite, enabled = writingEnabled, style = PublishingActionStyle.OUTLINE,
                )
            } else if (!more && !compact) {
                // Resolve local recovery without moving a tile out from under a finger.
                Spacer(Modifier.height(48.dp))
            }
            if (more) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(space.getValue(3))) {
                    IllustratedChoice(
                        PublishingPrint.PASTE, stringResource(R.string.publishing_paste_short), Modifier.weight(1f), onPaste,
                        stringResource(R.string.publishing_paste_photos), enabled = chooseEnabled,
                    )
                    if (onTimeline != null) IllustratedChoice(
                        PublishingPrint.TIMELINE, stringResource(R.string.publishing_web_timeline_tile),
                        Modifier.weight(1f), onTimeline, enabled = timelineEnabled, caption = timelineCaption,
                    )
                    if (newWork) IllustratedChoice(
                        PublishingPrint.WRITE, stringResource(R.string.publishing_write_short), Modifier.weight(1f), onWrite,
                        stringResource(R.string.publishing_write_action), enabled = writingEnabled,
                    )
                    if (onDrafts != null) IllustratedChoice(
                        PublishingPrint.DRAFTS, stringResource(R.string.publishing_drafts), Modifier.weight(1f),
                        onDrafts, enabled = writingEnabled,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PublishingMediaScreen(
    state: PublishingViewState,
    model: PublishingModel,
    camera: PublishingCamera,
    onBack: () -> Unit,
    onPick: () -> Unit,
    onPastePhotos: () -> Unit,
    onSelected: (String) -> Unit,
    selected: String?,
    originalQuality: Boolean,
    onOriginalQualityChange: (Boolean) -> Unit,
) {
    val journal = state.journal ?: return
    val actor = state.actor ?: return
    val editable = model.canEditPhotos(state, journal)
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val album = journal.album
    val index = album.indexOfFirst { it.key == selected }.takeIf { it >= 0 }
        ?: state.pendingRemoval?.let { (it.position - 1).coerceAtMost(album.lastIndex) } ?: 0
    val entry = album.getOrNull(index)
    if (entry == null) {
        LaunchedEffect(album.size, state.busy) { if (!state.busy) model.showMedia() }
        return
    }
    val local = (entry as? PublishingAlbumPhoto.Local)?.photo
    val retained = (entry as? PublishingAlbumPhoto.Retained)?.item
    val still = if (retained == null) null else key(actor, retained.itemId) {
        rememberPublishingRetainedStill(retained, actor, model)
    }
    val ready = still as? RetainedStill.Ready
    val frame = if (local == null) ready?.image else key(actor, local.key) {
        rememberPublishingCropBitmap(model.photoFile(actor, local.key), local.key, maxEdge = 1600)
    }
    val source = local?.sourceSize ?: ready?.sourceSize
    val pixels = entry.canEditPixels && frame != null && source != null
    val allowAll = album.count { it.canEditPixels } > 1
    var add by rememberSaveable(actor.id) { mutableStateOf(false) }
    var coverOpen by rememberSaveable(actor.id, entry.key) { mutableStateOf(false) }
    var feedOpen by rememberSaveable(actor.id, entry.key) { mutableStateOf(false) }
    val limit = (state.limits?.maxItems ?: 0).coerceAtMost(if (journal.threadId == null) 50 else 3)
    val stageRatio = rememberPublishingAlbumStageRatio(journal, actor, model)
    val crop = entry.edit.crop
    val fixedPreset = source?.let { entry.edit.fixedPreset(it) }
    var freeMode by rememberSaveable(entry.key, entry.edit.rotation) { mutableStateOf(false) }
    val activePreset = when {
        freeMode -> null
        crop == null -> PublishingCropPreset.ORIGINAL
        else -> fixedPreset
    }
    val cropping = pixels && (freeMode || crop != null)
    val isCover = journal.albumCoverKey == entry.key
    if (coverOpen && isCover) {
        PublishingCoverFramingScreen(
            key = entry.key, edit = entry.edit, source = source, preview = frame, current = journal.albumCoverCrop,
            onBack = { coverOpen = false }, onApply = {
                coverOpen = false
                model.frameCover(actor, entry.key, it)
            },
            unavailable = still == RetainedStill.Unavailable, editable = editable,
        )
        return
    }
    if (feedOpen && pixels) {
        PublishingFeedPicker(
            frame, entry, source, stageRatio, editable,
            onDismiss = { feedOpen = false },
            onApply = { feedOpen = false; model.frameFeed(actor, entry.key, it, stageRatio, source) },
        )
        return
    }
    PublishingPhotoEditor(
        title = stringResource(R.string.publishing_web_media_count, index + 1, album.size),
        onBack = onBack, onDone = model::showDescription, next = true, enabled = !state.busy,
        modifier = Modifier.testTag("publishing-media"),
        tools = {
            val available = !state.uploading && state.pendingRemoval == null
            PublishingAlbumTools(
                enabled = editable,
                onRemove = if (available) ({ model.removePhoto(actor, entry.key) }) else null,
                onUpload = if (available && journal.photos.any { it.phase != PublishingPhotoPhase.READY && it.cancelId == null }) {
                    { model.uploadPhotos(actor) }
                } else null,
                onRetry = if (available && local?.phase == PublishingPhotoPhase.FAILED && local.itemId != null && local.cancelId == null) {
                    { model.retryProcessing(actor, entry.key) }
                } else null,
            ) { tool ->
                val undoLabel = if (state.cropUndo?.rotation == true) R.string.publishing_rotate_undo else R.string.publishing_crop_undo
                PublishingTool(
                    PublishingGlyph.UNDO, stringResource(undoLabel), { model.undoCrop(actor) }, tool,
                    enabled = editable && state.cropUndo != null, inverse = true,
                )
                PublishingTool(
                    PublishingGlyph.ROTATE, stringResource(R.string.publishing_photo_rotate),
                    { model.rotatePhoto(actor, entry.key, source, freeMode) }, tool, enabled = editable && pixels, inverse = true,
                )
                if (source != null && entry.canEditPixels && publishingEditedHeightRatio(source, entry.edit) > stageRatio + 0.001) {
                    PublishingTool(
                        PublishingGlyph.FEED, stringResource(R.string.publishing_feed_framing), { feedOpen = true }, tool,
                        enabled = editable && pixels, inverse = true, selected = entry.edit.feed != null,
                    )
                }
                if (isCover) PublishingTool(
                    PublishingGlyph.COVER, stringResource(R.string.publishing_cover_framing), { coverOpen = true },
                    tool.testTag("publishing-cover-framing"),
                    enabled = editable && frame != null && source != null, inverse = true, selected = journal.albumCoverCrop != null,
                ) else if (index == 0) PublishingTool(
                    PublishingGlyph.COVER, stringResource(R.string.publishing_photo_make_cover), { model.chooseCover(actor, entry.key) },
                    tool.testTag("publishing-album-make-cover"), enabled = editable, inverse = true,
                )
            }
        },
        stage = { height ->
            Box(
                Modifier.fillMaxSize().testTag("publishing-photo-stage")
                    .then(if (cropping && editable) Modifier else Modifier.publishingAlbumSwipe(album.map(PublishingAlbumPhoto::key), index, onSelected)),
                contentAlignment = Alignment.Center,
            ) {
                if (frame != null && source != null) {
                    if (cropping) {
                        PublishingCropHandles(
                            frame, source, entry.edit.rotation, crop ?: fullPublishingCrop,
                            fixedRatio = activePreset != null, stageHeight = height,
                            onCropFinished = { next ->
                                model.cropPhotos(actor, entry.key, activePreset, false, next, source)
                            },
                            gesturesEnabled = editable,
                        )
                    } else {
                        PublishingCropPreview(frame, source, entry.edit.rotation, crop, height = height)
                    }
                } else {
                    Text(
                        stringResource(if (still == RetainedStill.Unavailable) R.string.publishing_retained_image_unavailable
                            else R.string.publishing_web_photo_loading),
                        color = colors.getValue("paper-light"), style = ArtVennDesign.type("caption"),
                    )
                }
            }
        },
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = space.getValue(3))) {
            if (state.notice != null || state.importing) PublishingStatus(state)
            if (camera.failed) PublishingCaption(stringResource(R.string.publishing_camera_failed))
            if (retained?.qualityMode == PublishingQuality.LEGACY) {
                PublishingCaption(stringResource(R.string.publishing_legacy_read_only))
            }
            if (local != null && local.phase != PublishingPhotoPhase.PREPARED && local.phase != PublishingPhotoPhase.READY) {
                PublishingCaption(stringResource(local.phase.message))
            }
        }
        if (entry.canEditPixels) PublishingRatioBar(
            selected = activePreset, enabled = editable && pixels,
            supported = { source != null && it.supports(source, entry.edit.rotation) },
        ) { preset ->
            freeMode = preset == null
            if (preset != null) model.cropPhotos(actor, entry.key, preset, false, displayed = source)
        }
        PublishingAlbumStrip(
            journal, actor, model, entry.key, editable, onSelected,
            onAdd = if (album.size < limit && model.photoPickerAvailable) ({ add = true }) else null,
            showStack = allowAll, canApply = pixels && !freeMode && fixedPreset != null,
            onApply = { model.cropPhotos(actor, entry.key, fixedPreset, true, crop, source) },
        )
        when {
            state.pendingRemoval != null -> PublishingRemovalBar(state.pendingRemoval, actor, model)
            state.uploading -> Row(
                Modifier.fillMaxWidth().padding(horizontal = space.getValue(3)), verticalAlignment = Alignment.CenterVertically,
            ) { PublishingUploadProgress(state, model, Modifier.weight(1f)) }
        }
    }
    if (add) PublishingAlbumAddSheet(camera, originalQuality, editable, { add = false }, onPick, onPastePhotos,
        onOriginalQualityChange)
}

private fun Modifier.publishingAlbumSwipe(keys: List<String>, index: Int, select: (String) -> Unit): Modifier =
    pointerInput(keys, index, select) {
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = { if (abs(distance) >= 42.dp.toPx()) keys.getOrNull(index + if (distance > 0f) 1 else -1)?.let(select) },
        ) { change, drag -> change.consume(); distance += drag }
    }

@Composable
internal fun PublishingAlbumAddSheet(
    camera: PublishingCamera,
    originalQuality: Boolean,
    editable: Boolean,
    close: () -> Unit,
    onPick: () -> Unit,
    onPaste: () -> Unit,
    onOriginalQualityChange: (Boolean) -> Unit,
) {
    PublishingSheet(stringResource(R.string.publishing_web_add_photo), close) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                PublishingTool(
                    PublishingGlyph.PHOTO, stringResource(R.string.publishing_choose_photos),
                    { close(); onPick() }, enabled = editable,
                )
                if (camera.available) PublishingTool(
                    PublishingGlyph.CAMERA,
                    stringResource(if (camera.recoverable) R.string.space_camera_resume else R.string.publishing_take_photo),
                    { close(); camera.launch() }, enabled = editable && !camera.pending, selected = camera.recoverable,
                )
                PublishingTool(
                    PublishingGlyph.PASTE, stringResource(R.string.publishing_paste_photos),
                    { close(); onPaste() }, enabled = editable,
                )
            }
            PublishingQualityBar(originalQuality, editable, onOriginalQualityChange, concise = true)
        }
    }
}

/** Share the existing toolbar so the strip can end directly below the picture ratios. */
@Composable
internal fun PublishingAlbumTools(
    enabled: Boolean,
    onRemove: (() -> Unit)?,
    onUpload: (() -> Unit)?,
    onRetry: (() -> Unit)?,
    editTools: @Composable (Modifier) -> Unit,
) {
    val colors = ArtVennDesign.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).background(colors.getValue("paper-dark"))
            .padding(horizontal = ArtVennDesign.spacing.getValue(2)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val tool = Modifier.weight(1f, fill = false)
        editTools(tool)
        if (onUpload != null) PublishingTool(
            PublishingGlyph.UPLOAD, stringResource(R.string.publishing_upload_photos), onUpload,
            tool, enabled = enabled, inverse = true,
        )
        if (onRetry != null) PublishingTool(
            PublishingGlyph.RETRY, stringResource(R.string.publishing_photo_retry_processing), onRetry,
            tool, enabled = enabled, inverse = true,
        )
        if (onRemove != null) PublishingTool(
            PublishingGlyph.TRASH, stringResource(R.string.publishing_photo_remove), onRemove,
            tool.testTag("publishing-album-remove"), enabled = enabled, inverse = true,
        )
    }
}

@Composable
private fun PublishingRemovalBar(removal: PublishingRemoval, actor: PublishingActor, model: PublishingModel) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(3))
            .semantics { liveRegion = LiveRegionMode.Polite }.testTag("publishing-removal"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PublishingCaption(stringResource(R.string.publishing_item_removed, removal.position), Modifier.weight(1f))
        PublishingTool(PublishingGlyph.UNDO, stringResource(R.string.publishing_removal_undo), { model.undoRemoval(actor, removal) })
        PublishingTool(PublishingGlyph.CHECK, stringResource(R.string.publishing_web_done), { model.commitRemoval(actor, removal) })
    }
}

@Composable
private fun PublishingAlbumStrip(
    journal: PublishingJournal,
    actor: PublishingActor,
    model: PublishingModel,
    selected: String,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    onAdd: (() -> Unit)?,
    showStack: Boolean,
    canApply: Boolean,
    onApply: () -> Unit,
) {
    val space = ArtVennDesign.spacing
    Row(
        Modifier.fillMaxWidth().padding(horizontal = space.getValue(2), vertical = space.getValue(1)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onAdd != null) PublishingTool(
            PublishingGlyph.PLUS, stringResource(R.string.publishing_web_add_photo), onAdd,
            Modifier.testTag("publishing-album-add"), enabled = enabled,
        )
        PublishingAlbumTrack(journal, actor, model, selected, enabled, onSelect, Modifier.weight(1f))
        if (showStack) PublishingTool(
            PublishingGlyph.STACK, stringResource(R.string.publishing_crop_apply_all), onApply,
            Modifier.testTag("publishing-apply-all"), enabled = enabled && canApply,
        )
    }
}

@Composable
internal fun PublishingDescriptionScreen(
    state: PublishingViewState,
    model: PublishingModel,
    onBack: () -> Unit,
    onQueued: () -> Unit,
    onSelected: (String) -> Unit,
    camera: PublishingCamera,
    onPick: () -> Unit,
    onPastePhotos: () -> Unit,
    originalQuality: Boolean,
    onOriginalQualityChange: (Boolean) -> Unit,
) {
    val journal = state.journal ?: return
    val actor = state.actor ?: return
    val content = journal.content
    val editable = model.canEdit(state, journal)
    val space = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    val scroll = rememberScrollState()
    val focus = LocalFocusManager.current
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val field = remember(actor, journal.origin?.revision) { TextFieldState(content.body) }
    val tracking = remember(field) {
        DiscussionMentionEditor(
            content.body, content.mentions.orEmpty(), maxLength = 40_000,
            normalizeOnInsert = true, requireBoundary = false,
        )
    }
    val commitBody: () -> Unit = {
        val text = field.text.toString()
        model.changeBody(actor, text, tracking.referencesAt(text))
    }
    LaunchedEffect(actor, field, tracking) {
        combine(snapshotFlow { field.text.toString() }, tracking.draft) { text, tracked ->
            tracked.takeIf { it.text == text }
        }.collect { draft -> if (draft != null) model.changeBody(actor, draft.text, draft.references) }
    }
    var sheet by rememberSaveable(actor.id) { mutableStateOf<DescriptionSheet?>(null) }
    val available = state.limits
    val pending = journal.pendingSubmit != null
    val photoReady = journal.photos.all { it.phase == PublishingPhotoPhase.READY && it.cancelId == null }
    val background = model.canQueue(state)
    val canWrite = model.canWriteText(state, journal)
    val canSave = available != null && !state.busy && !state.uploading && photoReady
    val hasContent = content.title.isNotBlank() || content.body.isNotBlank() || journal.photos.isNotEmpty() || content.items.isNotEmpty()
    val reason = when {
        pending -> R.string.publishing_unknown
        content.title.isBlank() && journal.photos.isEmpty() && content.items.isEmpty() -> R.string.publishing_web_need_title_photo
        content.title.isBlank() -> R.string.publishing_web_need_title
        journal.photos.isEmpty() && content.items.isEmpty() -> R.string.publishing_web_need_photo
        available != null && !content.normalizedText().withinTextLimits(available) -> R.string.publishing_invalid
        !background && (!photoReady || state.uploading) -> R.string.publishing_web_media_wait
        else -> null
    }
    PublishingPhoneFrame(
        title = stringResource(R.string.publishing_title),
        backLabel = stringResource(R.string.publishing_back),
        onBack = { commitBody(); onBack() },
        modifier = Modifier.testTag("publishing-description"),
        caption = state.notice?.takeIf { it == PublishingNotice.SAVED }?.let { stringResource(it.message) },
        line = scroll.value > 2,
        action = {
            Row {
                if (!state.temporary && !pending) PublishingTool(
                    if (journal.pendingSnapshot != null) PublishingGlyph.RETRY else PublishingGlyph.SAVE,
                    stringResource(if (journal.pendingSnapshot != null) R.string.publishing_check_save else R.string.publishing_save),
                    { commitBody(); model.saveDraft() }, enabled = hasContent && canSave,
                )
                PublishingTool(PublishingGlyph.PREVIEW, stringResource(R.string.publishing_web_preview), {
                    focus.clearFocus()
                    commitBody()
                    model.preview()
                }, enabled = hasContent && editable)
                if (!pending) PublishingTool(PublishingGlyph.SEND, stringResource(R.string.publishing_web_publish), {
                    focus.clearFocus()
                    commitBody()
                    sheet = DescriptionSheet.CONFIRM
                }, primary = true, enabled = editable && reason == null)
            }
        },
        footer = {
            if (pending) PendingSubmission(state, model) else {
                PublishingRule()
                Row(Modifier.fillMaxWidth().padding(horizontal = space.getValue(3)),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (journal.dirty || journal.origin != null || state.temporary) PublishingTool(
                        PublishingGlyph.TRASH, stringResource(R.string.publishing_clear),
                        { sheet = DescriptionSheet.DISCARD }, enabled = !state.busy && !journal.commandPending,
                    )
                    if (reason != null) Text(
                        stringResource(reason), Modifier.weight(1f), color = colors.getValue("text-secondary"),
                        style = ArtVennDesign.type("caption"),
                    ) else Spacer(Modifier.weight(1f))
                    if (typing) PublishingTool(PublishingGlyph.DOWN, stringResource(R.string.publishing_web_done),
                        { focus.clearFocus() })
                    else if (journal.origin?.baseRevisionId == null && journal.threadId == null) PublishingTool(
                        PublishingGlyph.TIMELINE,
                        stringResource(if (content.timelineEntryId == null) R.string.publishing_web_timeline else R.string.publishing_timeline_linked),
                        { sheet = DescriptionSheet.TIMELINE }, enabled = editable, selected = content.timelineEntryId != null,
                    )
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            val inset = Modifier.padding(horizontal = space.getValue(5))
            Column(inset) {
                PublishingStatus(state)
                if (available == null) {
                    if (state.localReady) PublishingCaption(stringResource(R.string.space_draft_local))
                    if (!state.checkingLimits && !state.busy) PublishingTool(PublishingGlyph.RETRY,
                        stringResource(R.string.retry), model::retryAccess)
                }
            }
            val album = journal.album
            val canAdd = model.canEditPhotos(state, journal) && model.photoPickerAvailable &&
                album.size < (state.limits?.maxItems ?: 0).coerceAtMost(if (journal.threadId == null) 50 else 3)
            val add: () -> Unit = {
                focus.clearFocus()
                commitBody()
                sheet = DescriptionSheet.ADD
            }
            Row(inset.fillMaxWidth().padding(vertical = space.getValue(3)),
                horizontalArrangement = Arrangement.spacedBy(space.getValue(2)),
                verticalAlignment = Alignment.CenterVertically) {
                if (album.isNotEmpty()) {
                    PublishingPreviewStrip(journal, actor, model, Modifier.weight(1f), editable) { key ->
                        focus.clearFocus()
                        commitBody()
                        onSelected(key)
                        model.showMedia()
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = if (album.isEmpty()) Modifier.fillMaxWidth().heightIn(min = 96.dp)
                        .clip(RoundedCornerShape(ArtVennDesign.radii.getValue("md")))
                        .background(colors.getValue("background-muted"))
                    else Modifier,
                    verticalArrangement = Arrangement.Center) {
                    if (album.isEmpty()) {
                        Row {
                            PublishingTool(PublishingGlyph.PHOTO, stringResource(R.string.publishing_choose_photos),
                                { commitBody(); onPick() }, enabled = canAdd)
                            if (camera.available) PublishingTool(PublishingGlyph.CAMERA, stringResource(if (camera.recoverable) R.string.space_camera_resume else R.string.publishing_take_photo),
                                { commitBody(); camera.launch() }, enabled = canAdd && !camera.pending)
                            PublishingTool(PublishingGlyph.PASTE, stringResource(R.string.publishing_paste_photos),
                                { commitBody(); onPastePhotos() }, enabled = canAdd)
                        }
                        PublishingQualityBar(originalQuality, model.canEditPhotos(state, journal), onOriginalQualityChange, concise = true)
                    } else {
                        PublishingTool(PublishingGlyph.PLUS, stringResource(R.string.publishing_web_add_photo), add,
                            enabled = canAdd)
                        if (!state.uploading && journal.photos.any { it.phase != PublishingPhotoPhase.READY && it.cancelId == null }) PublishingTool(PublishingGlyph.UPLOAD,
                            stringResource(R.string.publishing_upload_photos), {
                                commitBody()
                                model.uploadPhotos(actor)
                            }, enabled = editable)
                    }
                }
            }
            if (state.uploading) Row(inset.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PublishingUploadProgress(state, model, Modifier.weight(1f)) {
                    commitBody()
                    model.pauseUpload()
                }
            }
            if (!content.canEditText()) {
                PublishingCaption(stringResource(R.string.publishing_existing_media), inset)
                return@Column
            }
            Column(inset.padding(bottom = space.getValue(4))) {
                PublishingBareField(
                    content.title, stringResource(R.string.publishing_work_title), stringResource(R.string.publishing_web_title_placeholder),
                    onChange = { title -> if (title.length <= 800) model.change(actor) { it.copy(title = title) } },
                    enabled = canWrite,
                    modifier = Modifier.testTag("publishing-work-title"), short = true,
                )
                PublishingRule()
                PublishingBodyEditor(actor, field, tracking, enabled = canWrite)
                PublishingRule()
                PublishingChoices(
                    listOf(
                        WorkAuthorshipKind.ORIGINAL to stringResource(R.string.publishing_original),
                        WorkAuthorshipKind.COPY_PRACTICE to stringResource(R.string.publishing_web_copy_practice),
                        WorkAuthorshipKind.MATERIAL_SHARING to stringResource(R.string.publishing_material_sharing),
                    ),
                    content.authorship?.kind, editable, stringResource(R.string.publishing_authorship),
                    listOf(PublishingGlyph.EDIT, PublishingGlyph.STACK, PublishingGlyph.BOOK),
                ) { kind ->
                    if (content.authorship?.kind != kind) model.change(actor) { it.copy(authorship = WorkAuthorship(kind)) }
                }
                if (content.authorship?.kind?.let { it != WorkAuthorshipKind.ORIGINAL } == true) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PublishingTool(PublishingGlyph.QUOTE, stringResource(R.string.publishing_web_references),
                            { sheet = DescriptionSheet.REFERENCES }, enabled = editable)
                        PublishingCaption(content.authorship?.referenceTitle ?: content.authorship?.originalAuthor
                            ?: stringResource(R.string.publishing_web_references))
                    }
                }
                PublishingRule()
                PublishingChoices(
                    listOf(
                        PublishingVisibility.PUBLIC to stringResource(R.string.publishing_public),
                        PublishingVisibility.SELF to stringResource(R.string.publishing_self),
                    ),
                    content.visibility, editable, stringResource(R.string.publishing_visibility),
                    listOf(PublishingGlyph.GLOBE, PublishingGlyph.LOCK),
                ) { visibility -> model.change(actor) { it.copy(visibility = visibility) } }
                if (journal.threadId != null) PublishingCaption(stringResource(R.string.publishing_thread_attached))
                if (state.notice == PublishingNotice.CONFLICT) PublishingTool(PublishingGlyph.DRAFTS,
                    stringResource(R.string.publishing_draft_history), model::showDraftConflict)
            }
        }
    }
    when (sheet) {
        DescriptionSheet.CONFIRM -> PublishingSheet(stringResource(R.string.publishing_submit), { sheet = null }) {
            PublishingCaption(stringResource(R.string.publishing_web_confirm, stringResource(content.visibility.title)))
            if (background) PublishingCaption(stringResource(R.string.publishing_queue_confirmation))
            PublishingPhoneAction(stringResource(R.string.publishing_submit), {
                sheet = null
                commitBody()
                model.confirmPublication(actor, onQueued)
            }, Modifier.fillMaxWidth(), enabled = editable && reason == null, style = PublishingActionStyle.SEAL)
            PublishingPhoneAction(stringResource(R.string.dialog_cancel), { sheet = null }, Modifier.fillMaxWidth())
        }
        DescriptionSheet.REFERENCES -> content.authorship?.let { authorship ->
            PublishingReferences(authorship, { sheet = null }) { changes ->
                sheet = null
                model.change(actor) { it.copy(authorship = changes) }
            }
        }
        DescriptionSheet.TIMELINE -> PublishingTimelinePicker(content.timelineEntryId, { sheet = null }) { entry ->
            sheet = null
            model.change(actor) { it.copy(timelineEntryId = entry) }
        }
        DescriptionSheet.ADD -> PublishingAlbumAddSheet(camera, originalQuality, model.canEditPhotos(state, journal),
            { sheet = null }, onPick, onPastePhotos, onOriginalQualityChange)
        DescriptionSheet.DISCARD -> PublishingConfirmation(R.string.publishing_confirm_clear, { sheet = null }) {
            sheet = null
            model.clearEditor()
        }
        null -> Unit
    }
}

private enum class DescriptionSheet { CONFIRM, REFERENCES, TIMELINE, ADD, DISCARD }

@Composable
private fun PublishingUploadProgress(
    state: PublishingViewState,
    model: PublishingModel,
    modifier: Modifier,
    onPause: () -> Unit = model::pauseUpload,
) {
    val transfer by model.transfer.collectAsStateWithLifecycle()
    val active = transfer?.takeIf { it.actor == state.actor }
    Column(modifier) {
        if (active == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            if (active.total > 1) PublishingCaption(
                stringResource(R.string.publishing_web_media_count, active.current, active.total),
            )
            val fraction = (active.bytesSent.toFloat() / active.length).coerceIn(0f, 1f)
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
        }
    }
    PublishingTool(PublishingGlyph.PAUSE,
        stringResource(R.string.publishing_pause_upload), onPause, enabled = !state.photoProgressPaused,
    )
}

@Composable
private fun PublishingBodyEditor(
    actor: PublishingActor,
    field: TextFieldState,
    tracking: DiscussionMentionEditor,
    enabled: Boolean,
) {
    val space = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    val label = stringResource(R.string.publishing_work_body)
    val style = ArtVennDesign.type("body")
    val mentionSources = LocalDiscussionSources.current?.value
    val focus = LocalFocusManager.current
    BasicTextField(
        state = field, inputTransformation = tracking, enabled = enabled,
        lineLimits = TextFieldLineLimits.MultiLine(),
        textStyle = style.copy(color = colors.getValue("text-primary")),
        cursorBrush = SolidColor(colors.getValue("seal-red")),
        modifier = Modifier.fillMaxWidth().testTag("publishing-work-body").semantics { contentDescription = label },
        decorator = { inner ->
            Box(Modifier.fillMaxWidth().heightIn(min = 92.dp).padding(vertical = space.getValue(3))) {
                if (field.text.isEmpty()) Text(
                    stringResource(R.string.publishing_web_body_placeholder), style = style,
                    color = colors.getValue("text-tertiary"),
                )
                inner()
            }
        },
    )
    if (mentionSources != null) {
        val reader = remember(actor) { DiscussionReader(actor.id, actor.revision, actor.id) }
        DiscussionMentionButton(
            reader, actor.revision, field, tracking,
            lookup = { requested, revision, query ->
                check(requested == reader && revision == actor.revision)
                mentionSources.lookupMentions(requested, query)
            },
            enabled = enabled,
        ) { available, open ->
            PublishingTool(PublishingGlyph.AT, stringResource(R.string.discussion_mention),
                { focus.clearFocus(); open() }, Modifier.testTag("publishing-mention"), enabled = available)
        }
    }
}

@Composable
private fun PublishingPreviewStrip(
    journal: PublishingJournal,
    actor: PublishingActor,
    model: PublishingModel,
    modifier: Modifier,
    editable: Boolean,
    onPhoto: (String) -> Unit,
) {
    val album = journal.album
    if (album.isEmpty()) return
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val stageRatio = rememberPublishingAlbumStageRatio(journal, actor, model)
    val ratio = stageRatio.toFloat()
    BoxWithConstraints(modifier) {
        val height = minOf(maxWidth * ratio, screenHeight * .31f).coerceAtLeast(112.dp)
        val width = if (album.size > 1) (height / ratio).coerceIn(maxWidth * .51f, maxWidth * .82f) else maxWidth
        val state = rememberPagerState { album.size }
        HorizontalPager(
            state = state, reverseLayout = true, pageSize = PageSize.Fixed(width), pageSpacing = space.getValue(2),
            key = { album[it].key },
        ) { index ->
            val photo = album[index]
            Box(
                Modifier.height(height).fillMaxWidth().testTag("publishing-preview-slot-$index").clip(RoundedCornerShape(ArtVennDesign.radii.getValue("md")))
                    .background(colors.getValue("background-muted"))
                    .clickable(enabled = editable, role = Role.Button) { onPhoto(photo.key) },
                contentAlignment = Alignment.Center,
            ) {
                when (photo) {
                    is PublishingAlbumPhoto.Local -> {
                        val local = photo.photo
                        val image = rememberPublishingCropBitmap(model.photoFile(actor, local.key), local.key, 768)
                        if (image != null) PublishingCropPreview(
                            image, local.sourceSize, local.edit.rotation,
                            local.feedWindow(stageRatio, local.edit.effectivePublishingFeed()),
                            height = height, stageRatio = stageRatio,
                        ) else PublishingCaption(stringResource(local.phase.message))
                    }
                    is PublishingAlbumPhoto.Retained -> PublishingRetainedStill(photo.item, actor, model, height, stageRatio = stageRatio)
                }
                if (album.size > 1) Text(
                    stringResource(R.string.detail_carousel_counter, index + 1, album.size),
                    Modifier.align(Alignment.BottomStart).padding(space.getValue(2))
                        .background(colors.getValue("overlay"), androidx.compose.foundation.shape.CircleShape)
                        .padding(horizontal = space.getValue(2), vertical = space.getValue(1)),
                    style = ArtVennDesign.type("caption"), color = colors.getValue("paper-light"),
                )
                if (index == state.currentPage) PublishingTool(PublishingGlyph.EDIT, stringResource(R.string.publishing_edit_album),
                    { onPhoto(photo.key) }, Modifier.align(Alignment.TopEnd).padding(space.getValue(2))
                        .background(colors.getValue("overlay"), androidx.compose.foundation.shape.CircleShape)
                        .testTag("publishing-edit-album"), enabled = editable, inverse = true)
            }
        }
    }
}

@Composable
private fun PublishingBareField(
    text: String, label: String, placeholder: String, onChange: (String) -> Unit,
    enabled: Boolean, modifier: Modifier = Modifier, short: Boolean = false,
) {
    val colors = ArtVennDesign.colors
    val style = ArtVennDesign.type(if (short) "card-title" else "body")
        .copy(color = colors.getValue("text-primary"))
    BasicTextField(
        value = text, onValueChange = onChange, singleLine = short, enabled = enabled, textStyle = style,
        cursorBrush = SolidColor(colors.getValue("seal-red")),
        modifier = modifier.fillMaxWidth().semantics { contentDescription = label },
        decorationBox = { inner ->
            Box(
                Modifier.fillMaxWidth().heightIn(min = if (short) 56.dp else 156.dp)
                    .padding(vertical = ArtVennDesign.spacing.getValue(3)),
                contentAlignment = if (short) Alignment.CenterStart else Alignment.TopStart,
            ) {
                if (text.isEmpty()) Text(placeholder, style = style.copy(color = colors.getValue("text-tertiary")))
                inner()
            }
        },
    )
}

@Composable
private fun <T> PublishingChoices(
    items: List<Pair<T, String>>, selected: T?, enabled: Boolean, label: String,
    icons: List<PublishingGlyph> = emptyList(), onSelect: (T) -> Unit,
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Row(Modifier.fillMaxWidth().padding(vertical = space.getValue(2)).semantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(space.getValue(1))) {
        items.forEachIndexed { index, (value, text) ->
            val checked = value == selected
            val ink = colors.getValue(if (checked) "seal-red" else "text-secondary")
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(ArtVennDesign.radii.getValue("md")))
                    .then(if (checked) Modifier.background(colors.getValue("seal-red-muted")) else Modifier)
                    .clickable(enabled = enabled, role = Role.RadioButton) { onSelect(value) }
                    .semantics { this.selected = checked },
                horizontalArrangement = Arrangement.spacedBy(space.getValue(1), Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                icons.getOrNull(index)?.let { PublishingGlyphView(it, Modifier.size(18.dp), ink) }
                Text(text, style = ArtVennDesign.type("metadata").copy(fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal), color = ink)
            }
        }
    }
}

@Composable
private fun PublishingReferences(authorship: WorkAuthorship, onDismiss: () -> Unit, onApply: (WorkAuthorship) -> Unit) {
    var author by rememberSaveable(authorship.kind) { mutableStateOf(authorship.originalAuthor.orEmpty()) }
    var title by rememberSaveable(authorship.kind) { mutableStateOf(authorship.referenceTitle.orEmpty()) }
    var note by rememberSaveable(authorship.kind) { mutableStateOf(authorship.sourceNote.orEmpty()) }
    PublishingSheet(stringResource(R.string.publishing_web_references), onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3))) {
            OutlinedTextField(author, { author = it.take(100) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.publishing_original_author)) }, singleLine = true)
            OutlinedTextField(title, { title = it.take(200) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.publishing_reference_title)) }, singleLine = true)
            OutlinedTextField(note, { note = it.take(500) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.publishing_source_note)) })
            PublishingTool(PublishingGlyph.CHECK, stringResource(R.string.publishing_web_done), {
                onApply(authorship.copy(originalAuthor = author.takeIf(String::isNotBlank),
                    referenceTitle = title.takeIf(String::isNotBlank), sourceNote = note.takeIf(String::isNotBlank)))
            }, Modifier.align(Alignment.End), primary = true)
        }
    }
}

@Composable
internal fun PublishingStatus(state: PublishingViewState) {
    val message = state.notice
    if (state.busy && state.pendingRemoval == null) PublishingCaption(stringResource(
        if (state.importing) R.string.space_import_working else R.string.publishing_working,
    ))
    if (message != null && message != PublishingNotice.SAVED) PublishingCaption(stringResource(message.message))
}
