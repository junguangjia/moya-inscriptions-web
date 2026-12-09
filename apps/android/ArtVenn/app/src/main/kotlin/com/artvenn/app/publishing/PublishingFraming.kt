package com.artvenn.app.publishing

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingFeed
import com.artvenn.model.PublishingFeedFit
import java.io.File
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
internal fun PublishingPhoneCoverScreen(
    file: File?,
    photo: LocalPublishingPhoto,
    current: PublishingCrop?,
    onBack: () -> Unit,
    onApply: (PublishingCrop?) -> Unit,
) {
    PublishingCoverFramingScreen(
        key = photo.key, edit = photo.edit, source = photo.sourceSize,
        preview = rememberPublishingCropBitmap(file, photo.key, maxEdge = 512), current = current,
        onBack = onBack, onApply = onApply,
    )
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
) {
    val editedRatio = source?.let { publishingEditedHeightRatio(it, edit) }
    fun coverWindow(preset: PublishingCropPreset, offset: Double) =
        editedRatio?.let { publishingCoverWindow(it, preset, offset) }
    val presets = PublishingCropPreset.entries.filterNot { it == PublishingCropPreset.PORTRAIT_FOUR_FIVE }
    var preset by remember(key, current, editedRatio) {
        mutableStateOf(
            if (current == null) PublishingCropPreset.ORIGINAL
            else presets.firstOrNull {
                val window = coverWindow(it, 0.5)
                window != null && kotlin.math.abs(window.width - current.width) < 0.0001 &&
                    kotlin.math.abs(window.height - current.height) < 0.0001
            },
        )
    }
    var offset by remember(key, current, editedRatio) {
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
    val window = if (selected == null) current else coverWindow(selected, offset.toDouble())
    var confirmLeave by remember(key) { mutableStateOf(false) }
    val close: () -> Unit = { if (window == current) onBack() else confirmLeave = true }
    BackHandler(onBack = close)
    val colors = ArtVennDesign.colors
    val space = ArtVennDesign.spacing
    PublishingPhoneFrame(
        title = stringResource(R.string.publishing_cover_framing),
        backLabel = stringResource(R.string.publishing_back),
        onBack = close,
        action = {
            PublishingPhoneAction(stringResource(R.string.publishing_web_done), { onApply(window) },
                enabled = preview != null, style = PublishingActionStyle.OUTLINE)
        },
    ) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(colors.getValue("paper-dark"))) {
            if (preview != null && source != null) PublishingCropPreview(
                preview, source, edit.rotation, composePublishingCrop(edit.crop, window),
                height = maxHeight,
            ) else Text(
                stringResource(if (unavailable) R.string.publishing_retained_image_unavailable else R.string.publishing_web_photo_loading),
                color = colors.getValue("paper-light"), modifier = Modifier.align(androidx.compose.ui.Alignment.Center),
            )
        }
        PublishingRule()
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = space.getValue(4)),
            horizontalArrangement = Arrangement.spacedBy(space.getValue(1)),
        ) {
            for (option in presets) PublishingPhoneAction(
                stringResource(option.label), { preset = option; offset = .5f },
                enabled = option == PublishingCropPreset.ORIGINAL || coverWindow(option, 0.5) != null,
                style = if (selected == option) PublishingActionStyle.OUTLINE else PublishingActionStyle.TEXT,
            )
        }
        if (window != null && selected != null && (window.width < 0.99999 || window.height < 0.99999)) {
            val label = stringResource(R.string.publishing_framing_move)
            Slider(offset, { offset = it }, Modifier.padding(horizontal = space.getValue(5)).semantics { contentDescription = label })
        }
    }
    if (confirmLeave) PublishingConfirmation(R.string.publishing_web_discard_cover, { confirmLeave = false }, onBack)
}

@Composable
internal fun PublishingFeedPicker(
    file: File?,
    photo: LocalPublishingPhoto,
    stageRatio: Double,
    onDismiss: () -> Unit,
    onApply: (PublishingFeed) -> Unit,
) {
    val current = photo.edit.effectivePublishingFeed()
    var whole by remember(photo.key, current) { mutableStateOf(current.fit != PublishingFeedFit.COVER) }
    var offset by remember(photo.key, current) { mutableStateOf((current.y ?: 0.5).toFloat()) }
    val chosen = if (whole) wholeFeed else PublishingFeed(PublishingFeedFit.COVER, offset.toDouble())
    val preview = rememberPublishingCropBitmap(file, photo.key, maxEdge = 512)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.publishing_feed_framing)) },
        text = {
            Column {
                if (preview != null) PublishingCropPreview(
                    preview, photo.sourceSize, photo.edit.rotation, photo.feedWindow(stageRatio, chosen),
                    stageRatio = stageRatio,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(1))) {
                    FilterChip(selected = whole, onClick = { whole = true }, label = { Text(stringResource(R.string.publishing_feed_whole)) })
                    FilterChip(selected = !whole, onClick = { whole = false }, label = { Text(stringResource(R.string.publishing_feed_window)) })
                }
                if (!whole) {
                    val label = stringResource(R.string.publishing_framing_move)
                    Slider(offset, { offset = it }, Modifier.semantics { contentDescription = label })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = preview != null, onClick = { onApply(chosen) }) {
                Text(stringResource(R.string.publishing_crop_apply))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}
