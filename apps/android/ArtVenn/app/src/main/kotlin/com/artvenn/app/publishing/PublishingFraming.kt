package com.artvenn.app.publishing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingFeed
import com.artvenn.model.PublishingFeedFit
import kotlin.math.roundToInt

internal val LocalPublishingPhoto.editedHeightRatio: Double
    get() = publishingEditedHeightRatio(sourceSize, edit)

internal fun publishingEditedHeightRatio(size: StandardPhotoSize, edit: PublishingEdit): Double {
    val turned = edit.rotation % 180 != 0
    val width = (if (turned) size.height else size.width) * (edit.crop?.width ?: 1.0)
    val height = (if (turned) size.width else size.height) * (edit.crop?.height ?: 1.0)
    return height / width
}

internal val PublishingJournal.coverPhoto: LocalPublishingPhoto?
    get() = photos.firstOrNull { it.key == albumCoverKey }

internal val PublishingJournal.feedStageRatio: Double
    get() = ((album.firstOrNull() as? PublishingAlbumPhoto.Local)?.photo?.editedHeightRatio ?: 1.0).coerceIn(1.0, 1.25)

internal fun LocalPublishingPhoto.isTallerThanFeed(stageRatio: Double): Boolean =
    editedHeightRatio > stageRatio + 0.001

private val wholeFeed = PublishingFeed(PublishingFeedFit.CONTAIN)
private val centeredFeed = PublishingFeed(PublishingFeedFit.COVER, 0.5)

internal fun PublishingEdit.effectivePublishingFeed(): PublishingFeed =
    feed ?: if (crop == null) wholeFeed else centeredFeed

internal fun PublishingEdit.withPublishingFeed(framing: PublishingFeed?): PublishingEdit {
    val canonical = when (framing?.fit) {
        PublishingFeedFit.COVER -> framing.copy(y = (requireNotNull(framing.y) * 10_000).roundToInt() / 10_000.0)
        PublishingFeedFit.CONTAIN -> wholeFeed
        else -> null
    }
    val default = if (crop == null) wholeFeed else centeredFeed
    return copy(feed = canonical.takeUnless { it == default })
}

internal fun composePublishingCrop(frame: PublishingCrop?, window: PublishingCrop?): PublishingCrop? = when {
    frame == null -> window
    window == null -> frame
    else -> PublishingCrop(
        frame.x + window.x * frame.width,
        frame.y + window.y * frame.height,
        window.width * frame.width,
        window.height * frame.height,
    )
}

internal fun LocalPublishingPhoto.feedWindow(stageRatio: Double, framing: PublishingFeed): PublishingCrop? {
    if (!isTallerThanFeed(stageRatio) || framing.fit != PublishingFeedFit.COVER) return edit.crop
    val height = (stageRatio / editedHeightRatio).coerceIn(0.0, 1.0)
    return composePublishingCrop(edit.crop, PublishingCrop(0.0, (1.0 - height) * (framing.y ?: 0.5), 1.0, height))
}

internal fun LocalPublishingPhoto.coverWindow(preset: PublishingCropPreset, along: Double): PublishingCrop? =
    publishingCoverWindow(editedHeightRatio, preset, along)

private fun publishingCoverWindow(editedHeightRatio: Double, preset: PublishingCropPreset, along: Double): PublishingCrop? {
    if (preset == PublishingCropPreset.ORIGINAL || preset == PublishingCropPreset.PORTRAIT_FOUR_FIVE) return null
    val placement = along.coerceIn(0.0, 1.0)
    val target = preset.width.toDouble() / preset.height
    val frame = 1.0 / editedHeightRatio
    val width = minOf(1.0, target / frame)
    val height = minOf(1.0, frame / target)
    if (width < 0.01 || height < 0.01) return null
    return PublishingCrop((1 - width) * placement, (1 - height) * placement, width, height)
}

internal fun PublishingJournal.withPhotoEdits(next: List<LocalPublishingPhoto>): PublishingJournal {
    val before = coverPhoto?.edit
    val updated = copy(photos = next, dirty = true)
    val after = updated.coverPhoto?.edit
    val sameCover = coverPhoto?.key == updated.coverPhoto?.key
    val samePixels = before?.rotation == after?.rotation && before?.crop == after?.crop
    return updated.copy(coverPhotoCrop = coverPhotoCrop.takeIf { sameCover && samePixels })
}

@Composable
internal fun PublishingCoverFramingScreen(
    key: String,
    edit: PublishingEdit,
    source: StandardPhotoSize?,
    preview: ImageBitmap?,
    current: PublishingCrop?,
    onBack: () -> Unit,
    onApply: (PublishingCrop?) -> Unit,
    unavailable: Boolean = false,
    editable: Boolean = true,
) {
    val editedRatio = source?.let { publishingEditedHeightRatio(it, edit) }
    fun coverWindow(preset: PublishingCropPreset, offset: Double) =
        editedRatio?.let { publishingCoverWindow(it, preset, offset) }
    val presets = PublishingCropPreset.entries.filterNot { it == PublishingCropPreset.PORTRAIT_FOUR_FIVE }
    var preset by rememberSaveable(key, current, editedRatio) {
        mutableStateOf(
            if (current == null) PublishingCropPreset.ORIGINAL
            else presets.firstOrNull {
                val window = coverWindow(it, 0.5)
                window != null && kotlin.math.abs(window.width - current.width) < 0.0001 &&
                    kotlin.math.abs(window.height - current.height) < 0.0001
            },
        )
    }
    var offset by rememberSaveable(key, current, editedRatio) {
        mutableStateOf(
            when {
                current == null -> 0.5f
                current.width < 0.99999 -> (current.x / (1 - current.width)).toFloat().coerceIn(0f, 1f)
                current.height < 0.99999 -> (current.y / (1 - current.height)).toFloat().coerceIn(0f, 1f)
                else -> 0.5f
            },
        )
    }
    val selected = preset
    var changed by rememberSaveable(key, current, editedRatio) { mutableStateOf(false) }
    val window = if (!changed || selected == null) current else coverWindow(selected, offset.toDouble())
    var confirmLeave by rememberSaveable(key) { mutableStateOf(false) }
    val close: () -> Unit = { if (window == current) onBack() else confirmLeave = true }
    BackHandler(onBack = close)
    val adjustable = selected != null && window != null && (window.width < 0.99999 || window.height < 0.99999)
    val ready = editable && preview != null && source != null
    PublishingPhotoEditor(
        title = stringResource(R.string.publishing_cover_framing),
        onBack = close, onDone = { onApply(window) }, enabled = ready,
        stage = { height ->
            if (preview != null && source != null) {
                PublishingFramingPreview(
                    preview, source, edit, window, height, offset, adjustable && ready,
                ) { offset = it; changed = true }
            } else Text(
                stringResource(if (unavailable) R.string.publishing_retained_image_unavailable else R.string.publishing_web_photo_loading),
                color = ArtVennDesign.colors.getValue("paper-light"),
            )
        },
    ) {
        PublishingRatioBar(
            selected = selected, enabled = ready, cover = true,
            supported = { it == PublishingCropPreset.ORIGINAL || coverWindow(it, 0.5) != null },
        ) { preset = it; offset = .5f; changed = true }
        if (adjustable) PublishingPositionSlider(offset, ready) { offset = it; changed = true }
    }
    if (confirmLeave) PublishingConfirmation(R.string.publishing_web_discard_cover, { confirmLeave = false }, onBack)
}

@Composable
internal fun PublishingFeedPicker(
    preview: ImageBitmap,
    photo: PublishingAlbumPhoto,
    source: StandardPhotoSize,
    stageRatio: Double,
    editable: Boolean,
    onDismiss: () -> Unit,
    onApply: (PublishingFeed) -> Unit,
) {
    val current = photo.edit.effectivePublishingFeed()
    var whole by rememberSaveable(photo.key, current) { mutableStateOf(current.fit != PublishingFeedFit.COVER) }
    var offset by rememberSaveable(photo.key, current) { mutableStateOf((current.y ?: 0.5).toFloat()) }
    val chosen = if (whole) wholeFeed else PublishingFeed(PublishingFeedFit.COVER, offset.toDouble())
    val fraction = (stageRatio / publishingEditedHeightRatio(source, photo.edit)).coerceIn(0.0, 1.0)
    val window = if (whole) null else PublishingCrop(0.0, (1 - fraction) * offset, 1.0, fraction)
    BackHandler(onBack = onDismiss)
    PublishingPhotoEditor(
        title = stringResource(R.string.publishing_feed_framing),
        onBack = onDismiss, onDone = { onApply(chosen) }, enabled = editable,
        stage = { height ->
            PublishingFramingPreview(
                preview, source, photo.edit, window, height, offset, !whole && editable, stageRatio,
            ) { offset = it }
        },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = ArtVennDesign.spacing.getValue(2)),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            PublishingTool(
                PublishingGlyph.FEED, stringResource(R.string.publishing_feed_window), { whole = false },
                enabled = editable, selected = !whole,
            )
            PublishingTool(
                PublishingGlyph.PHOTO, stringResource(R.string.publishing_feed_whole), { whole = true },
                enabled = editable, selected = whole,
            )
        }
        if (!whole) PublishingPositionSlider(offset, editable) { offset = it }
    }
}

@Composable
private fun PublishingPositionSlider(offset: Float, editable: Boolean, update: (Float) -> Unit) {
    val label = stringResource(R.string.publishing_framing_move)
    Slider(
        offset, update, Modifier.padding(horizontal = ArtVennDesign.spacing.getValue(5)).semantics { contentDescription = label },
        enabled = editable,
    )
}

/** Offsets are fractions of the part outside the frame, not fractions of the screen. */
@Composable
private fun PublishingFramingPreview(
    image: ImageBitmap,
    source: StandardPhotoSize,
    edit: PublishingEdit,
    window: PublishingCrop?,
    height: Dp,
    offset: Float,
    adjustable: Boolean,
    stageRatio: Double? = null,
    update: (Float) -> Unit,
) {
    val position by rememberUpdatedState(offset)
    val apply by rememberUpdatedState(update)
    val ratio = publishingEditedHeightRatio(source, edit)
    Box(
        Modifier.fillMaxSize().pointerInput(adjustable, window?.width, window?.height, ratio) {
            if (window == null || !adjustable) return@pointerInput
            val across = window.width < 0.99999
            val displayRatio = ratio * window.height / window.width
            val distance = if (across) {
                minOf(size.width.toDouble(), size.height / displayRatio) * (1 - window.width) / window.width
            } else {
                minOf(size.height.toDouble(), size.width * displayRatio) * (1 - window.height) / window.height
            }
            if (distance < 1.0) return@pointerInput
            var next = position
            detectDragGestures(onDragStart = { next = position }) { change, delta ->
                change.consume()
                next = (next - (if (across) delta.x else delta.y) / distance.toFloat()).coerceIn(0f, 1f)
                apply(next)
            }
        },
    ) {
        PublishingCropPreview(image, source, edit.rotation, composePublishingCrop(edit.crop, window), height, stageRatio)
    }
}
