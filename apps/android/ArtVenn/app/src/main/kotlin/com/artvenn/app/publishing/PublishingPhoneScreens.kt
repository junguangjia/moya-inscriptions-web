package com.artvenn.app.publishing

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.artvenn.app.R
import com.artvenn.app.discussion.DiscussionMentionButton
import com.artvenn.app.discussion.DiscussionMentionEditor
import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.app.discussion.LocalDiscussionSources
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.WorkAuthorship
import com.artvenn.model.WorkAuthorshipKind
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect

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
) {
    val space = ArtVennDesign.spacing
    val canChoose = !state.busy && state.limits != null && (state.journal == null || state.reselecting ||
        (state.journal.photos.isEmpty() && state.journal.content.items.isEmpty() && !state.journal.commandPending))
    var more by rememberSaveable { mutableStateOf(false) }
    var timelineOpen by rememberSaveable(state.actor?.id) { mutableStateOf(false) }
    var timelineName by rememberSaveable(state.actor?.id) { mutableStateOf<String?>(null) }
    val timeline = if (state.journal == null) requestedTimeline else state.journal.content.timelineEntryId
    val thread = state.journal?.threadId ?: requestedThread
    val showTimeline = thread == null && (fromTimeline || requestedTimeline != null || timeline != null)
    val count = if (thread != null) state.limits?.maxItems?.coerceAtMost(3) else state.limits?.maxItems
    PublishingPhoneFrame(
        title = stringResource(R.string.publishing_title),
        backLabel = stringResource(R.string.publishing_back),
        onBack = onBack,
        modifier = Modifier.testTag("publishing-start"),
        caption = count?.let { stringResource(R.string.publishing_web_select_caption, it) },
        action = {
            if (state.limits != null && !state.reselecting) {
                PublishingPhoneAction(
                    stringResource(R.string.publishing_drafts), { model.drafts() }, enabled = !state.busy,
                    style = PublishingActionStyle.OUTLINE,
                )
            }
        },
        footer = {
            PublishingQualityBar(originalQuality, state.originalDirectUploadAvailable && canChoose, onOriginalQualityChange)
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = space.getValue(5)),
            verticalArrangement = Arrangement.Center,
        ) {
            PublishingStatus(state)
            if (state.limits == null) {
                if (!state.busy) PublishingPhoneAction(stringResource(R.string.retry), model::retryAccess)
                return@Column
            }
            state.receipt?.let { receipt ->
                PublishingCaption(stringResource(R.string.publishing_receipt_confirmed))
                PublishingPhoneAction(stringResource(R.string.publishing_view_work), { onWork(receipt.workId) })
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(space.getValue(3))) {
                PublishingChoiceTile(
                    stringResource(R.string.publishing_choose_photos), Modifier.weight(1f),
                    enabled = canChoose && model.photoPickerAvailable, onClick = onSelectPhotos,
                    glyph = { Icon(ArtVennIcons.Image, null, Modifier.size(28.dp), tint = ArtVennDesign.colors.getValue("text-secondary")) },
                )
                if (camera.available) {
                    PublishingChoiceTile(
                        stringResource(R.string.publishing_take_photo), Modifier.weight(1f),
                        enabled = canChoose && !camera.pending, onClick = camera.launch,
                        glyph = {
                            Icon(
                                painterResource(R.drawable.ic_publishing_camera), null, Modifier.size(28.dp),
                                tint = ArtVennDesign.colors.getValue("text-secondary"),
                            )
                        },
                    )
                }
                if (showTimeline) PublishingChoiceTile(
                    stringResource(R.string.publishing_web_timeline_tile), Modifier.weight(1f),
                    enabled = !state.busy && state.journal?.origin == null && state.journal?.commandPending != true,
                    onClick = { timelineOpen = true },
                    caption = if (timeline == null) null else timelineName ?: stringResource(R.string.publishing_timeline_linked),
                    glyph = { Icon(ArtVennIcons.Timeline, null, Modifier.size(28.dp), tint = ArtVennDesign.colors.getValue("text-secondary")) },
                )
            }
            PublishingCaption(
                stringResource(
                    if (originalQuality) R.string.publishing_select_original_hint else R.string.publishing_web_select_hint,
                ),
                Modifier.align(Alignment.CenterHorizontally).padding(top = space.getValue(4)),
            )
            PublishingPhoneAction(
                stringResource(R.string.publishing_paste_photos), onPastePhotos,
                Modifier.align(Alignment.CenterHorizontally),
                enabled = canChoose && model.photoPickerAvailable, style = PublishingActionStyle.LINK,
            )
            if (camera.failed) PublishingCaption(stringResource(R.string.publishing_camera_failed))
            val resume = state.journal?.let { it.photos.isNotEmpty() || it.content.title.isNotBlank() ||
                it.content.body.isNotBlank() || it.origin != null } == true
            val startAction: () -> Unit = {
                if (state.reselecting) model.undoPhotoReselection()
                else model.edit(resumeOther = state.notice == PublishingNotice.OTHER_CONTEXT)
            }
            PublishingPhoneAction(
                stringResource(
                    when {
                        state.reselecting -> R.string.publishing_web_undo_reselection
                        state.notice == PublishingNotice.OTHER_CONTEXT -> R.string.publishing_resume_other
                        resume -> R.string.publishing_resume
                        else -> R.string.publishing_web_write_first
                    },
                ),
                startAction, Modifier.align(Alignment.CenterHorizontally).padding(top = space.getValue(3)),
                enabled = !state.busy, style = PublishingActionStyle.LINK,
            )
            if (state.journal == null) {
                PublishingPhoneAction(
                    stringResource(R.string.publishing_web_more), { more = true },
                    Modifier.align(Alignment.CenterHorizontally), enabled = !state.busy,
                )
            }
        }
    }
    if (more) PublishingSheet(stringResource(R.string.publishing_web_more), { more = false }) {
        PublishingPhoneAction(stringResource(R.string.publishing_start_temporary), {
            more = false
            model.edit(temporary = true)
        }, Modifier.fillMaxWidth())
    }
    val actor = state.actor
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
private fun PublishingQualityBar(original: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val space = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    PublishingRule()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = space.getValue(2), end = space.getValue(5)),
        horizontalArrangement = Arrangement.spacedBy(space.getValue(2)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Switch(original, onCheckedChange = onChange, enabled = enabled)
        Column {
            Text(
                stringResource(R.string.publishing_web_original_quality),
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("body").copy(fontWeight = FontWeight.SemiBold),
            )
            PublishingCaption(stringResource(
                if (original) R.string.publishing_web_original_quality_hint else R.string.publishing_web_standard_quality_hint,
            ))
        }
    }
}

@Composable
private fun PublishingChoiceTile(
    title: String,
    modifier: Modifier,
    enabled: Boolean,
    onClick: () -> Unit,
    caption: String? = null,
    glyph: @Composable () -> Unit,
) {
    val colors = ArtVennDesign.colors
    Column(
        modifier.heightIn(min = 132.dp)
            .clip(RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
            .background(colors.getValue("background-surface"))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(ArtVennDesign.spacing.getValue(3)),
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3), Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        glyph()
        Text(
            title, color = colors.getValue(if (enabled) "text-primary" else "text-tertiary"),
            style = ArtVennDesign.type("input").copy(fontWeight = FontWeight.SemiBold),
        )
        if (caption != null) Text(
            caption, color = colors.getValue("text-secondary"), style = ArtVennDesign.type("caption"),
            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        )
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
    val index = album.indexOfFirst { it.key == selected }.coerceAtLeast(0)
    val entry = album.getOrNull(index)
    if (entry is PublishingAlbumPhoto.Retained) {
        PublishingRetainedMediaScreen(state, model, camera, entry, onBack, onPick, onPastePhotos,
            onSelected, originalQuality, onOriginalQualityChange)
        return
    }
    val photo = (entry as? PublishingAlbumPhoto.Local)?.photo
    var menu by rememberSaveable(actor.id) { mutableStateOf(false) }
    var add by rememberSaveable(actor.id) { mutableStateOf(false) }
    var cropId by rememberSaveable(actor.id) { mutableStateOf<String?>(null) }
    var coverOpen by rememberSaveable(actor.id) { mutableStateOf(false) }
    var feedId by rememberSaveable(actor.id) { mutableStateOf<String?>(null) }
    val limit = (state.limits?.maxItems ?: 0).coerceAtMost(if (journal.threadId == null) 50 else 3)
    val covers = journal.coverPhoto
    if (photo == null) {
        LaunchedEffect(album.size, state.busy) { if (!state.busy) model.showMedia() }
        return
    }
    val stageRatio = rememberPublishingAlbumStageRatio(journal, actor, model)
    val crop = photo.edit.crop
    val fixedPreset = remember(photo.key, photo.edit) {
        if (crop == null) null else PublishingCropPreset.entries.firstOrNull { preset ->
            val centered = preset.centeredCrop(photo.sourceSize, photo.edit.rotation)
            centered != null && abs(centered.width / centered.height - crop.width / crop.height) < .0001
        }
    }
    var freeMode by rememberSaveable(photo.key, photo.edit.rotation) { mutableStateOf(false) }
    var cropWindow by remember(photo.key, photo.edit.rotation, crop) { mutableStateOf(crop ?: fullPublishingCrop) }
    val cover = covers?.takeIf { coverOpen }
    if (cover != null) {
        PublishingPhoneCoverScreen(
            file = model.photoFile(actor, cover.key), photo = cover, current = journal.coverPhotoCrop,
            onBack = { coverOpen = false }, onApply = {
                coverOpen = false
                model.frameCover(actor, cover.key, it)
            },
        )
        return
    }
    PublishingPhoneFrame(
        title = stringResource(R.string.publishing_web_media_count, index + 1, album.size),
        backLabel = stringResource(R.string.publishing_back),
        onBack = onBack,
        modifier = Modifier.testTag("publishing-media"),
        caption = stringResource(photo.phase.message),
        action = {
            PublishingPhoneAction(
                stringResource(R.string.publishing_web_next), model::showDescription,
                enabled = !state.busy, style = PublishingActionStyle.OUTLINE,
            )
        },
    ) {
        val frame = rememberPublishingCropBitmap(model.photoFile(actor, photo.key), photo.key, maxEdge = 1600)
        BoxWithConstraints(
            Modifier.fillMaxWidth().weight(1f).background(colors.getValue("paper-dark"))
                .publishingAlbumSwipe(album.map(PublishingAlbumPhoto::key), index, onSelected),
            contentAlignment = Alignment.Center,
        ) {
            if (frame != null) {
                if (freeMode || crop != null) {
                    PublishingCropHandles(
                        frame, photo.sourceSize, photo.edit.rotation, cropWindow,
                        fixedRatio = !freeMode && fixedPreset != null, stageHeight = maxHeight,
                        onCropFinished = { next ->
                            model.cropPhotos(actor, photo.key, fixedPreset.takeUnless { freeMode }, false, next)
                        },
                        reframeOnRelease = true, committedCrop = crop, gesturesEnabled = editable,
                    ) { cropWindow = it }
                } else {
                    PublishingCropPreview(frame, photo.sourceSize, photo.edit.rotation, crop, height = maxHeight)
                }
            } else {
                Text(stringResource(R.string.publishing_web_photo_loading), color = colors.getValue("paper-light"))
            }
            Row(
                Modifier.align(Alignment.TopEnd).background(colors.getValue("background-page")),
            ) {
                PublishingPhoneAction(stringResource(R.string.publishing_photo_rotate), {
                    model.rotatePhoto(actor, photo.key)
                }, enabled = editable)
                PublishingPhoneIcon(ArtVennIcons.ProfileMore, stringResource(R.string.publishing_web_more), {
                    menu = true
                }, enabled = editable)
            }
        }
        PublishingRule()
        Column(Modifier.fillMaxWidth().padding(vertical = space.getValue(2))) {
            PublishingStatus(state)
            if (photo.prepared.originalType != null) PublishingCaption(
                stringResource(R.string.publishing_web_original_quality),
                Modifier.padding(horizontal = space.getValue(3)),
            )
            if (photo.fromClipboard) PublishingCaption(
                stringResource(R.string.publishing_clipboard_origin),
                Modifier.padding(horizontal = space.getValue(3)),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = space.getValue(3)),
                horizontalArrangement = Arrangement.spacedBy(space.getValue(1)),
            ) {
                for (preset in (PublishingCropPreset.entries + listOf(null))) {
                    val chosen = when {
                        freeMode -> preset == null
                        crop == null -> preset == PublishingCropPreset.ORIGINAL
                        else -> fixedPreset == preset
                    }
                    PublishingPhoneAction(
                        stringResource(preset?.label ?: R.string.publishing_crop_free),
                        {
                            freeMode = preset == null
                            if (preset != null) model.cropPhotos(actor, photo.key, preset, false)
                        },
                        enabled = editable && preset?.supports(photo.sourceSize, photo.edit.rotation) != false,
                        style = if (chosen) PublishingActionStyle.OUTLINE else PublishingActionStyle.TEXT,
                    )
                }
            }
            PublishingAlbumStrip(journal, actor, model, photo.key, editable, onSelected,
                onAdd = if (album.size < limit && model.photoPickerAvailable) ({ add = true }) else null)
            Row(Modifier.fillMaxWidth().padding(horizontal = space.getValue(3)), verticalAlignment = Alignment.CenterVertically) {
                if (state.uploading) {
                    PublishingUploadProgress(state, model, Modifier.weight(1f))
                } else {
                    if (!freeMode && fixedPreset != null && journal.photos.size > 1) {
                        PublishingPhoneAction(
                            stringResource(R.string.publishing_crop_apply_all),
                            { model.cropPhotos(actor, photo.key, fixedPreset, true, crop) },
                            enabled = editable && journal.photos.all { fixedPreset.supports(it.sourceSize, it.edit.rotation) },
                        )
                    }
                    if (journal.photos.any { it.phase != PublishingPhotoPhase.READY }) {
                        PublishingPhoneAction(stringResource(R.string.publishing_upload_photos), {
                            model.uploadPhotos(actor)
                        }, enabled = editable)
                    }
                    Spacer(Modifier.weight(1f))
                    if (state.cropUndo != null) {
                        PublishingPhoneAction(stringResource(R.string.publishing_crop_undo), {
                            model.undoCrop(actor)
                        }, enabled = editable)
                    }
                }
            }
        }
    }
    if (add) PublishingAlbumAddSheet(state, camera, originalQuality, editable, { add = false }, onPick, onPastePhotos,
        onOriginalQualityChange)
    if (menu) PublishingSheet(stringResource(R.string.publishing_web_more), { menu = false }) {
        PublishingPhoneAction(stringResource(R.string.publishing_crop_photo), { menu = false; cropId = photo.key }, Modifier.fillMaxWidth())
        if (covers?.key == photo.key) PublishingPhoneAction(stringResource(R.string.publishing_cover_framing), {
            menu = false
            coverOpen = true
        }, Modifier.fillMaxWidth())
        if (photo.isTallerThanFeed(stageRatio)) PublishingPhoneAction(stringResource(R.string.publishing_feed_framing), {
            menu = false
            feedId = photo.key
        }, Modifier.fillMaxWidth())
        if (photo.phase == PublishingPhotoPhase.FAILED && photo.itemId != null && photo.cancelId == null) {
            PublishingPhoneAction(stringResource(R.string.publishing_photo_retry_processing), {
                menu = false
                model.retryProcessing(actor, photo.key)
            }, Modifier.fillMaxWidth())
        }
        PublishingAlbumActions(journal, actor, model, photo.key) { menu = false }
    }
    val cropPhoto = journal.photos.firstOrNull { it.key == cropId }
    if (cropPhoto != null) PublishingCropPicker(model.photoFile(actor, cropPhoto.key), cropPhoto, journal.photos,
        { cropId = null },
        { preset, all, crop -> cropId = null; model.cropPhotos(actor, cropPhoto.key, preset, all, crop) },
    )
    val feed = journal.photos.firstOrNull { it.key == feedId }
    if (feed != null) PublishingFeedPicker(model.photoFile(actor, feed.key), feed, stageRatio,
        onDismiss = { feedId = null },
        onApply = { feedId = null; model.frameFeed(actor, feed.key, it, stageRatio) },
    )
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
private fun PublishingAlbumAddSheet(
    state: PublishingViewState,
    camera: PublishingCamera,
    originalQuality: Boolean,
    editable: Boolean,
    close: () -> Unit,
    onPick: () -> Unit,
    onPaste: () -> Unit,
    onOriginalQualityChange: (Boolean) -> Unit,
) {
    PublishingSheet(stringResource(R.string.publishing_web_add_photo), close) {
        PublishingQualityBar(originalQuality, state.originalDirectUploadAvailable && editable, onOriginalQualityChange)
        PublishingPhoneAction(stringResource(R.string.publishing_choose_photos), { close(); onPick() }, Modifier.fillMaxWidth(), enabled = editable)
        PublishingPhoneAction(stringResource(R.string.publishing_paste_photos), { close(); onPaste() }, Modifier.fillMaxWidth(), enabled = editable)
        if (camera.available) PublishingPhoneAction(stringResource(R.string.publishing_take_photo), {
            close()
            camera.launch()
        }, Modifier.fillMaxWidth(), enabled = editable && !camera.pending)
    }
}

@Composable
private fun PublishingAlbumActions(
    journal: PublishingJournal,
    actor: PublishingActor,
    model: PublishingModel,
    key: String,
    close: () -> Unit,
) {
    val album = journal.album
    val index = album.indexOfFirst { it.key == key }
    if (index < 0) return
    if (index > 0) PublishingPhoneAction(stringResource(R.string.publishing_web_make_first), {
        close()
        model.movePhoto(actor, key, -index)
    }, Modifier.fillMaxWidth().testTag("publishing-album-make-first"))
    if (index > 1) PublishingPhoneAction(stringResource(R.string.publishing_photo_move_before), {
        close()
        model.movePhoto(actor, key, -1)
    }, Modifier.fillMaxWidth())
    if (index < album.lastIndex) PublishingPhoneAction(stringResource(R.string.publishing_photo_move_after), {
        close()
        model.movePhoto(actor, key, 1)
    }, Modifier.fillMaxWidth())
    if (index == 0 && journal.albumCoverKey != key) PublishingPhoneAction(stringResource(R.string.publishing_photo_make_cover), {
        close()
        model.chooseCover(actor, key)
    }, Modifier.fillMaxWidth().testTag("publishing-album-make-cover"))
    PublishingPhoneAction(stringResource(R.string.publishing_photo_remove), {
        close()
        model.removePhoto(actor, key)
    }, Modifier.fillMaxWidth().testTag("publishing-album-remove"))
}

@Composable
private fun PublishingRetainedMediaScreen(
    state: PublishingViewState,
    model: PublishingModel,
    camera: PublishingCamera,
    entry: PublishingAlbumPhoto.Retained,
    onBack: () -> Unit,
    onPick: () -> Unit,
    onPastePhotos: () -> Unit,
    onSelected: (String) -> Unit,
    originalQuality: Boolean,
    onOriginalQualityChange: (Boolean) -> Unit,
) {
    val journal = state.journal ?: return
    val actor = state.actor ?: return
    val album = journal.album
    val index = album.indexOfFirst { it.key == entry.key }
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val editable = model.canEditPhotos(state, journal)
    val limit = (state.limits?.maxItems ?: 0).coerceAtMost(if (journal.threadId == null) 50 else 3)
    var menu by rememberSaveable(actor.id) { mutableStateOf(false) }
    var add by rememberSaveable(actor.id) { mutableStateOf(false) }
    var coverOpen by rememberSaveable(actor.id, entry.key) { mutableStateOf(false) }
    if (coverOpen) {
        val still = rememberPublishingRetainedStill(entry.item, actor, model)
        val bitmap = (still as? RetainedStill.Ready)?.image
        PublishingCoverFramingScreen(
            key = entry.key, edit = entry.item.edit,
            source = bitmap?.let { StandardPhotoSize(it.width, it.height) }, preview = bitmap,
            current = journal.albumCoverCrop,
            onBack = { coverOpen = false },
            onApply = { crop -> coverOpen = false; model.frameCover(actor, entry.key, crop) },
            unavailable = still == RetainedStill.Unavailable,
        )
        return
    }
    PublishingPhoneFrame(
        title = stringResource(R.string.publishing_web_media_count, index + 1, album.size),
        backLabel = stringResource(R.string.publishing_back), onBack = onBack,
        modifier = Modifier.testTag("publishing-media"),
        action = {
            PublishingPhoneAction(stringResource(R.string.publishing_web_next), model::showDescription,
                enabled = !state.busy, style = PublishingActionStyle.OUTLINE)
        },
    ) {
        BoxWithConstraints(
            Modifier.fillMaxWidth().weight(1f).background(colors.getValue("paper-dark"))
                .publishingAlbumSwipe(album.map(PublishingAlbumPhoto::key), index, onSelected),
            contentAlignment = Alignment.Center,
        ) {
            PublishingRetainedStill(entry.item, actor, model, maxHeight, darkStage = true)
            Row(Modifier.align(Alignment.TopEnd).background(colors.getValue("background-page"))) {
                PublishingPhoneIcon(ArtVennIcons.ProfileMore, stringResource(R.string.publishing_web_more), {
                    menu = true
                }, enabled = editable)
            }
        }
        PublishingRule()
        Column(Modifier.fillMaxWidth().padding(vertical = space.getValue(2))) {
            PublishingStatus(state)
            PublishingAlbumStrip(journal, actor, model, entry.key, editable, onSelected,
                onAdd = if (album.size < limit && model.photoPickerAvailable) ({ add = true }) else null)
            Row(Modifier.fillMaxWidth().padding(horizontal = space.getValue(3)), verticalAlignment = Alignment.CenterVertically) {
                if (state.uploading) {
                    PublishingUploadProgress(state, model, Modifier.weight(1f))
                } else if (journal.photos.any { it.phase != PublishingPhotoPhase.READY && it.cancelId == null }) {
                    PublishingPhoneAction(stringResource(R.string.publishing_upload_photos), { model.uploadPhotos(actor) }, enabled = editable)
                }
            }
        }
    }
    if (add) PublishingAlbumAddSheet(state, camera, originalQuality, editable, { add = false }, onPick, onPastePhotos,
        onOriginalQualityChange)
    if (menu) PublishingSheet(stringResource(R.string.publishing_web_more), { menu = false }) {
        if (journal.albumCoverKey == entry.key) PublishingPhoneAction(stringResource(R.string.publishing_cover_framing), {
            menu = false
            coverOpen = true
        }, Modifier.fillMaxWidth().testTag("publishing-cover-framing"))
        PublishingAlbumActions(journal, actor, model, entry.key) { menu = false }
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
) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    val width = 54.dp
    val interval = with(LocalDensity.current) { (width + space.getValue(2)).toPx() }
    val addLabel = stringResource(R.string.publishing_web_add_photo)
    val strip = rememberLazyListState()
    val album = journal.album
    LaunchedEffect(selected, album.size) {
        val index = album.indexOfFirst { it.key == selected }
        if (index >= 0 && strip.layoutInfo.visibleItemsInfo.none { it.index == index }) strip.scrollToItem(index)
    }
    LazyRow(
        modifier = Modifier.fillMaxWidth().testTag("publishing-album"),
        state = strip, reverseLayout = true, contentPadding = PaddingValues(horizontal = space.getValue(4)),
        horizontalArrangement = Arrangement.spacedBy(space.getValue(2)),
    ) {
        itemsIndexed(album, key = { _, photo -> photo.key }) { index, photo ->
            val name = stringResource(R.string.publishing_photo_description, index + 1)
            val onReorder by rememberUpdatedState<(Int) -> Unit> { offset ->
                model.movePhoto(actor, photo.key, offset.coerceIn(-index, album.lastIndex - index))
            }
            Box(
                Modifier.size(width).clip(shape).background(colors.getValue("background-muted")).testTag("publishing-album-slot-$index")
                    .then(if (photo.key == selected) Modifier.border(2.dp, colors.getValue("seal-red"), shape) else Modifier)
                    .pointerInput(photo.key, enabled, interval) {
                        if (!enabled) return@pointerInput
                        var drag = 0f
                        detectDragGesturesAfterLongPress(
                            onDragStart = { drag = 0f },
                            onDragEnd = { val shift = (-drag / interval).roundToInt(); if (shift != 0) onReorder(shift) },
                        ) { change, delta -> change.consume(); drag += delta.x }
                    }
                    .clickable(role = Role.Button) { onSelect(photo.key) }
                    .semantics { contentDescription = name; this.selected = selected == photo.key },
                contentAlignment = Alignment.Center,
            ) {
                when (photo) {
                    is PublishingAlbumPhoto.Local -> AsyncImage(
                        model.photoFile(actor, photo.key), null,
                        Modifier.fillMaxSize().rotate(photo.photo.edit.rotation.toFloat()), contentScale = ContentScale.Crop,
                    )
                    is PublishingAlbumPhoto.Retained -> PublishingRetainedStill(photo.item, actor, model, width,
                        thumbnail = true, showCaption = false)
                }
                if (index == 0 || journal.albumCoverKey == photo.key) Text(
                    stringResource(if (index == 0) R.string.publishing_web_first_photo else R.string.publishing_photo_cover),
                    Modifier.align(Alignment.BottomEnd).background(colors.getValue("background-inverse"))
                        .padding(horizontal = space.getValue(1)),
                    style = ArtVennDesign.type("caption"), color = colors.getValue("text-inverse"),
                )
            }
        }
        if (onAdd != null) item("add-photo") {
            PublishingPhoneAction("+", onAdd, Modifier.size(width).testTag("publishing-album-add").semantics {
                contentDescription = addLabel
            }, enabled = enabled, style = PublishingActionStyle.OUTLINE)
        }
    }
}

@Composable
internal fun PublishingDescriptionScreen(
    state: PublishingViewState,
    model: PublishingModel,
    onBack: () -> Unit,
    onSelected: (String) -> Unit,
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
    val canSave = !state.busy && !state.uploading && photoReady
    val hasContent = content.title.isNotBlank() || content.body.isNotBlank() || journal.photos.isNotEmpty() || content.items.isNotEmpty()
    val reason = when {
        pending -> R.string.publishing_unknown
        content.title.isBlank() && journal.photos.isEmpty() && content.items.isEmpty() -> R.string.publishing_web_need_title_photo
        content.title.isBlank() -> R.string.publishing_web_need_title
        journal.photos.isEmpty() && content.items.isEmpty() -> R.string.publishing_web_need_photo
        available != null && !content.normalizedText().withinTextLimits(available) -> R.string.publishing_invalid
        !photoReady || state.uploading -> R.string.publishing_web_media_wait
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
            if (typing) PublishingPhoneAction(stringResource(R.string.publishing_web_done), { focus.clearFocus() })
            else if (journal.dirty || journal.origin != null || state.temporary) PublishingPhoneIcon(
                ArtVennIcons.ProfileMore, stringResource(R.string.publishing_web_more), {
                sheet = DescriptionSheet.MORE
            }, enabled = !state.busy)
        },
        footer = if (typing) null else ({
            Column(Modifier.fillMaxWidth().padding(horizontal = space.getValue(5), vertical = space.getValue(3))) {
                if (reason != null) Text(
                    stringResource(reason), color = colors.getValue("seal-red"), style = ArtVennDesign.type("caption"),
                )
                if (pending) {
                    PendingSubmission(state, model)
                } else {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        PublishingPhoneAction(stringResource(R.string.publishing_web_preview), {
                            commitBody()
                            model.preview()
                        }, enabled = hasContent && editable)
                        if (!state.temporary) PublishingPhoneAction(
                            stringResource(if (journal.pendingSnapshot != null) R.string.publishing_check_save else R.string.publishing_save),
                            { commitBody(); model.saveDraft() }, enabled = hasContent && canSave,
                        )
                        PublishingPhoneAction(
                            stringResource(R.string.publishing_web_publish),
                            { sheet = DescriptionSheet.CONFIRM }, enabled = editable && reason == null,
                            modifier = Modifier.weight(1f), style = PublishingActionStyle.SEAL,
                        )
                    }
                }
            }
        }),
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            val inset = Modifier.padding(horizontal = space.getValue(5))
            Column(inset.padding(top = space.getValue(3))) { PublishingStatus(state) }
            if (journal.album.isNotEmpty()) {
                Row(
                    inset.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (state.uploading) {
                        PublishingUploadProgress(state, model, Modifier.weight(1f)) {
                            commitBody()
                            model.pauseUpload()
                        }
                    } else if (journal.photos.any { it.phase != PublishingPhotoPhase.READY && it.cancelId == null }) {
                        PublishingPhoneAction(
                            stringResource(R.string.publishing_upload_photos), {
                                commitBody()
                                model.uploadPhotos(actor)
                            }, enabled = editable,
                        )
                    }
                }
                PublishingPhoneAction(stringResource(R.string.publishing_edit_album), {
                    commitBody()
                    model.showMedia()
                }, inset.testTag("publishing-edit-album"), enabled = editable, style = PublishingActionStyle.OUTLINE)
                PublishingPreviewStrip(journal, actor, model, onPhoto = { key ->
                    focus.clearFocus()
                    commitBody()
                    onSelected(key)
                    model.showMedia()
                })
            } else {
                Box(inset.padding(top = space.getValue(3))) {
                    PublishingPhoneAction(
                        stringResource(R.string.publishing_web_add_photo), { commitBody(); model.showMedia() },
                        Modifier.size(96.dp), enabled = editable,
                        style = PublishingActionStyle.MUTED_TILE,
                    )
                }
            }
            if (!content.canEditText()) {
                PublishingCaption(stringResource(R.string.publishing_existing_media), inset)
                return@Column
            }
            Column(inset.padding(vertical = space.getValue(4))) {
                PublishingBareField(
                    content.title, stringResource(R.string.publishing_work_title), stringResource(R.string.publishing_web_title_placeholder),
                    onChange = { title -> if (title.length <= 800) model.change(actor) { it.copy(title = title) } },
                    enabled = editable,
                    modifier = Modifier.testTag("publishing-work-title"), short = true,
                )
                PublishingRule()
                PublishingBodyEditor(actor, field, tracking, enabled = editable)
                PublishingRule()
                PublishingSectionTitle(stringResource(R.string.publishing_authorship), optional = true)
                PublishingAuthorshipPills(
                    listOf(
                        WorkAuthorshipKind.ORIGINAL to stringResource(R.string.publishing_original),
                        WorkAuthorshipKind.COPY_PRACTICE to stringResource(R.string.publishing_web_copy_practice),
                        WorkAuthorshipKind.MATERIAL_SHARING to stringResource(R.string.publishing_material_sharing),
                    ),
                    content.authorship?.kind, editable,
                ) { kind -> model.change(actor) { it.copy(authorship = WorkAuthorship(kind)) } }
                if (content.authorship == null) PublishingCaption(
                    stringResource(R.string.publishing_web_unset), Modifier.padding(top = space.getValue(2)),
                )
                if (content.authorship?.kind?.let { it != WorkAuthorshipKind.ORIGINAL } == true) {
                    PublishingOptionRow(stringResource(R.string.publishing_web_references), onClick = { sheet = DescriptionSheet.REFERENCES }, enabled = editable)
                }
                Spacer(Modifier.height(space.getValue(5)))
                PublishingSectionTitle(stringResource(R.string.publishing_visibility))
                PublishingSegments(
                    listOf(
                        PublishingVisibility.PUBLIC to stringResource(R.string.publishing_public),
                        PublishingVisibility.SELF to stringResource(R.string.publishing_self),
                    ),
                    content.visibility, editable,
                ) { visibility -> model.change(actor) { it.copy(visibility = visibility) } }
                PublishingCaption(stringResource(
                    if (content.visibility == PublishingVisibility.SELF) R.string.publishing_web_self_hint else R.string.publishing_web_public_hint,
                ), Modifier.padding(top = space.getValue(2)))
                if (journal.threadId != null) PublishingCaption(stringResource(R.string.publishing_thread_attached))
                if (journal.origin?.baseRevisionId == null && journal.threadId == null) {
                    Spacer(Modifier.height(space.getValue(5)))
                    PublishingSectionTitle(stringResource(R.string.publishing_web_timeline), optional = true)
                    PublishingOptionRow(
                        stringResource(if (content.timelineEntryId == null) R.string.publishing_web_choose_entry else R.string.publishing_timeline_linked),
                        onClick = { sheet = DescriptionSheet.TIMELINE }, enabled = editable,
                    )
                    PublishingCaption(stringResource(R.string.publishing_web_timeline_hint))
                }
                if (state.notice == PublishingNotice.CONFLICT) PublishingPhoneAction(
                    stringResource(R.string.publishing_draft_history), model::showDraftConflict,
                )
            }
        }
    }
    when (sheet) {
        DescriptionSheet.CONFIRM -> PublishingSheet(stringResource(R.string.publishing_submit), { sheet = null }) {
            PublishingCaption(stringResource(R.string.publishing_web_confirm, stringResource(content.visibility.title)))
            PublishingPhoneAction(stringResource(R.string.publishing_submit), { sheet = null; commitBody(); model.publish() },
                Modifier.fillMaxWidth(), style = PublishingActionStyle.SEAL)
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
        DescriptionSheet.MORE -> PublishingSheet(stringResource(R.string.publishing_web_more), { sheet = null }) {
            PublishingPhoneAction(stringResource(R.string.publishing_clear), { sheet = DescriptionSheet.DISCARD },
                Modifier.fillMaxWidth(), enabled = !journal.commandPending)
        }
        DescriptionSheet.DISCARD -> PublishingConfirmation(R.string.publishing_confirm_clear, { sheet = null }) {
            sheet = null
            model.clearEditor()
        }
        null -> Unit
    }
}

private enum class DescriptionSheet { CONFIRM, REFERENCES, TIMELINE, MORE, DISCARD }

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
    PublishingPhoneAction(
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
            Box(Modifier.fillMaxWidth().heightIn(min = 128.dp).padding(vertical = space.getValue(3))) {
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
            Box(
                Modifier.heightIn(min = 48.dp)
                    .clickable(enabled = available, role = Role.Button) { focus.clearFocus(); open() }
                    .testTag("publishing-mention"),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    stringResource(R.string.discussion_mention),
                    style = style.copy(fontWeight = FontWeight.SemiBold),
                    color = colors.getValue(if (available) "seal-red" else "text-tertiary"),
                )
            }
        }
    }
}

@Composable
internal fun PublishingPreviewScreen(state: PublishingViewState, model: PublishingModel, onBack: () -> Unit) {
    val journal = state.journal ?: return
    val actor = state.actor ?: return
    val space = ArtVennDesign.spacing
    PublishingPhoneFrame(
        title = stringResource(R.string.publishing_web_preview),
        backLabel = stringResource(R.string.publishing_back), onBack = onBack,
        modifier = Modifier.testTag("publishing-preview"),
    ) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            PublishingPreviewStrip(journal, actor, model)
            Column(
                Modifier.fillMaxWidth().padding(space.getValue(5)),
                verticalArrangement = Arrangement.spacedBy(space.getValue(3)),
            ) {
                if (journal.content.title.isNotBlank()) Text(
                    journal.content.title, style = ArtVennDesign.type("card-title"),
                    color = ArtVennDesign.colors.getValue("text-primary"),
                )
                if (journal.content.body.isNotBlank()) Text(
                    journal.content.body, style = ArtVennDesign.type("body"),
                    color = ArtVennDesign.colors.getValue("text-primary"),
                )
            }
        }
    }
}

@Composable
private fun PublishingPreviewStrip(
    journal: PublishingJournal,
    actor: PublishingActor,
    model: PublishingModel,
    onPhoto: ((String) -> Unit)? = null,
) {
    val album = journal.album
    if (album.isEmpty()) return
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    val stageRatio = rememberPublishingAlbumStageRatio(journal, actor, model)
    val ratio = stageRatio.toFloat()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = space.getValue(3))) {
        val width = minOf((maxWidth - space.getValue(5)) * .74f, screenHeight * .4f / ratio).coerceAtLeast(1.dp)
        val height = width * ratio
        val state = rememberPagerState { album.size }
        HorizontalPager(
            state = state, reverseLayout = true, pageSize = PageSize.Fixed(width), pageSpacing = space.getValue(3),
            contentPadding = PaddingValues(start = space.getValue(5), end = space.getValue(3)),
            key = { album[it].key },
        ) { index ->
            val photo = album[index]
            Box(
                Modifier.height(height).fillMaxWidth().testTag("publishing-preview-slot-$index").clip(RoundedCornerShape(ArtVennDesign.radii.getValue("md")))
                    .background(colors.getValue("background-muted"))
                    .then(if (onPhoto == null) Modifier else Modifier.clickable(role = Role.Button) { onPhoto(photo.key) }),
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
                if (index == 0 || journal.albumCoverKey == photo.key) Text(
                    stringResource(if (index == 0) R.string.publishing_web_first_photo else R.string.publishing_photo_cover),
                    Modifier.align(Alignment.BottomEnd).background(colors.getValue("background-inverse"))
                        .padding(space.getValue(2)),
                    style = ArtVennDesign.type("caption"), color = colors.getValue("text-inverse"),
                )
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
private fun PublishingSectionTitle(title: String, optional: Boolean = false) {
    val space = ArtVennDesign.spacing
    Row(Modifier.padding(vertical = space.getValue(3)), horizontalArrangement = Arrangement.spacedBy(space.getValue(3)),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = ArtVennDesign.colors.getValue("text-primary"),
            style = ArtVennDesign.type("body").copy(fontWeight = FontWeight.SemiBold))
        if (optional) PublishingCaption(stringResource(R.string.publishing_web_optional))
    }
}

@Composable
private fun <T> PublishingAuthorshipPills(items: List<Pair<T, String>>, selected: T?, enabled: Boolean, onSelect: (T) -> Unit) {
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(space.getValue(3))) {
        for ((value, label) in items) {
            val checked = value == selected
            Box(
                Modifier.heightIn(min = 44.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(colors.getValue(if (checked) "seal-red-muted" else "background-muted"))
                    .clickable(enabled = enabled, role = Role.RadioButton) { onSelect(value) }
                    .semantics { this.selected = checked }.padding(horizontal = space.getValue(4)),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = ArtVennDesign.type("body"), color = colors.getValue("text-primary"))
            }
        }
    }
}

@Composable
private fun <T> PublishingSegments(items: List<Pair<T, String>>, selected: T?, enabled: Boolean, onSelect: (T) -> Unit) {
    val colors = ArtVennDesign.colors
    val shape = androidx.compose.foundation.shape.CircleShape
    val space = ArtVennDesign.spacing
    Row(Modifier.widthIn(max = 320.dp).fillMaxWidth().clip(shape)
        .background(colors.getValue("background-muted")).padding(space.getValue(1))) {
        for ((value, label) in items) {
            val checked = value == selected
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(shape)
                    .then(if (checked) Modifier.background(colors.getValue("background-surface")) else Modifier)
                    .clickable(enabled = enabled, role = Role.RadioButton) { onSelect(value) }
                    .semantics { this.selected = checked }.padding(space.getValue(1)),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = ArtVennDesign.type("body"), color = colors.getValue("text-primary"))
            }
        }
    }
}

@Composable
private fun PublishingOptionRow(title: String, value: String? = null, onClick: () -> Unit, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
    ) {
        Text(title, Modifier.weight(1f), style = ArtVennDesign.type("body"), color = ArtVennDesign.colors.getValue("text-primary"))
        if (value != null) PublishingCaption(value)
        Icon(ArtVennSettingsIcons.ChevronRight, null, Modifier.size(18.dp), tint = ArtVennDesign.colors.getValue("text-secondary"))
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
            PublishingPhoneAction(stringResource(R.string.publishing_web_done), {
                onApply(authorship.copy(originalAuthor = author.takeIf(String::isNotBlank),
                    referenceTitle = title.takeIf(String::isNotBlank), sourceNote = note.takeIf(String::isNotBlank)))
            }, Modifier.fillMaxWidth(), style = PublishingActionStyle.OUTLINE)
        }
    }
}

@Composable
internal fun PublishingStatus(state: PublishingViewState) {
    val message = state.notice
    if (state.busy) PublishingCaption(stringResource(R.string.publishing_working))
    if (message != null && message != PublishingNotice.SAVED) PublishingCaption(stringResource(message.message))
}
