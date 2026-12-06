package com.artvenn.app.publishing

import android.graphics.ImageDecoder
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.PublishingCrop
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val cropDecoding = Dispatchers.IO.limitedParallelism(2)

internal enum class PublishingCropPreset(val label: Int, val width: Int, val height: Int) {
    ORIGINAL(R.string.publishing_crop_original, 0, 0),
    PORTRAIT_FOUR_FIVE(R.string.publishing_crop_four_five, 4, 5),
    PORTRAIT_THREE_FOUR(R.string.publishing_crop_three_four, 3, 4),
    SQUARE(R.string.publishing_crop_square, 1, 1),
    LANDSCAPE_FOUR_THREE(R.string.publishing_crop_four_three, 4, 3),
    ;

    fun supports(size: StandardPhotoSize, rotation: Int): Boolean =
        this == ORIGINAL || centeredCrop(size, rotation) != null

    fun centeredCrop(size: StandardPhotoSize, rotation: Int): PublishingCrop? {
        if (this == ORIGINAL) return null
        val source = size.rotated(rotation)
        val sourceRatio = source.width.toDouble() / source.height
        val targetRatio = width.toDouble() / height
        val normalizedWidth = minOf(1.0, targetRatio / sourceRatio)
        val normalizedHeight = minOf(1.0, sourceRatio / targetRatio)
        if (normalizedWidth < 0.01 || normalizedHeight < 0.01) return null
        return PublishingCrop(
            (1.0 - normalizedWidth) / 2,
            (1.0 - normalizedHeight) / 2,
            normalizedWidth,
            normalizedHeight,
        )
    }
}

internal val LocalPublishingPhoto.sourceSize: StandardPhotoSize
    get() = StandardPhotoSize(prepared.width, prepared.height)

private fun StandardPhotoSize.rotated(rotation: Int): StandardPhotoSize =
    if (rotation % 180 == 0) this else StandardPhotoSize(height, width)

@Composable
internal fun PublishingCropPicker(
    file: File?,
    photo: LocalPublishingPhoto,
    photos: List<LocalPublishingPhoto>,
    onDismiss: () -> Unit,
    onApply: (PublishingCropPreset?, Boolean, PublishingCrop?) -> Unit,
) {
    val shape = photo.sourceSize
    val rotation = photo.edit.rotation
    val current = photo.edit.crop
    var selected by remember(photo.key, current, rotation) {
        mutableStateOf(
            if (current == null) PublishingCropPreset.ORIGINAL
            else PublishingCropPreset.entries.firstOrNull {
                val centered = it.centeredCrop(shape, rotation)
                centered != null && abs(centered.width / centered.height - current.width / current.height) < 0.00001
            },
        )
    }
    var window by remember(photo.key, current, rotation) { mutableStateOf(current ?: fullPublishingCrop) }
    val preview = rememberPublishingCropBitmap(file, photo.key, maxEdge = 512)
    val chosen = selected
    val appliedCrop = when {
        chosen == PublishingCropPreset.ORIGINAL -> null
        chosen == null && window == fullPublishingCrop -> null
        else -> window
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.publishing_crop_photo)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val image = preview
                if (image != null) {
                    if (chosen == PublishingCropPreset.ORIGINAL) {
                        PublishingCropPreview(image, shape, rotation, null)
                    } else {
                        PublishingCropHandles(image, shape, rotation, window, fixedRatio = chosen != null) { window = it }
                        PublishingCropPreview(image, shape, rotation, appliedCrop, height = 80.dp)
                    }
                }
                for (row in (PublishingCropPreset.entries + listOf(null)).chunked(3)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(1))) {
                        for (preset in row) {
                            FilterChip(
                                selected = chosen == preset,
                                enabled = preset?.supports(shape, rotation) != false,
                                onClick = {
                                    selected = preset
                                    if (preset != null) window = preset.centeredCrop(shape, rotation) ?: fullPublishingCrop
                                },
                                label = { Text(stringResource(preset?.label ?: R.string.publishing_crop_free)) },
                            )
                        }
                    }
                }
                if (chosen != null && chosen != PublishingCropPreset.ORIGINAL && photos.size > 1) {
                    TextButton(
                        enabled = image != null && photos.all { chosen.supports(it.sourceSize, it.edit.rotation) },
                        onClick = { onApply(chosen, true, appliedCrop) },
                    ) { Text(stringResource(R.string.publishing_crop_apply_all)) }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = preview != null, onClick = { onApply(chosen, false, appliedCrop) }) {
                Text(stringResource(R.string.publishing_crop_apply))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) }
        },
    )
}

@Composable
internal fun PublishingLocalCropPreview(
    file: File?,
    photo: LocalPublishingPhoto,
    crop: PublishingCrop? = photo.edit.crop,
    stageRatio: Double? = null,
) {
    val preview = rememberPublishingCropBitmap(file, photo.key, maxEdge = 256)
    if (preview != null) {
        PublishingCropPreview(preview, photo.sourceSize, photo.edit.rotation, crop, height = 92.dp, stageRatio = stageRatio)
    }
}

@Composable
internal fun rememberPublishingCropBitmap(file: File?, key: String, maxEdge: Int): ImageBitmap? {
    val image by produceState<ImageBitmap?>(initialValue = null, file, key, maxEdge) {
        value = withContext(cropDecoding) {
            if (file == null || !file.isFile) return@withContext null
            try {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val longest = maxOf(info.size.width, info.size.height)
                    val scale = minOf(1.0, maxEdge.toDouble() / longest)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setTargetSize(
                        (info.size.width * scale).roundToInt().coerceAtLeast(1),
                        (info.size.height * scale).roundToInt().coerceAtLeast(1),
                    )
                }.asImageBitmap()
            } catch (_: java.io.IOException) {
                null
            }
        }
    }
    return image
}

@Composable
internal fun PublishingCropPreview(
    image: ImageBitmap,
    source: StandardPhotoSize,
    rotation: Int,
    crop: PublishingCrop?,
    height: Dp = 176.dp,
    stageRatio: Double? = null,
) {
    val label = stringResource(R.string.publishing_crop_preview)
    val oriented = source.rotated(rotation)
    Canvas(Modifier.fillMaxWidth().height(height).semantics { contentDescription = label }) {
        val cropWidth = crop?.width?.toFloat() ?: 1f
        val cropHeight = crop?.height?.toFloat() ?: 1f
        val ratio = oriented.width * cropWidth / (oriented.height * cropHeight)
        val stageWidth = if (stageRatio == null) size.width else minOf(size.width, size.height / stageRatio.toFloat())
        val stageHeight = if (stageRatio == null) size.height else minOf(size.height, size.width * stageRatio.toFloat())
        val shownWidth = minOf(stageWidth, stageHeight * ratio)
        val shownHeight = minOf(stageHeight, stageWidth / ratio)
        val left = (size.width - shownWidth) / 2
        val top = (size.height - shownHeight) / 2
        val frameWidth = shownWidth / cropWidth
        val frameHeight = shownHeight / cropHeight
        val centerX = left + frameWidth * (0.5f - (crop?.x?.toFloat() ?: 0f))
        val centerY = top + frameHeight * (0.5f - (crop?.y?.toFloat() ?: 0f))
        val width = if (rotation % 180 == 0) frameWidth else frameHeight
        val height = if (rotation % 180 == 0) frameHeight else frameWidth
        clipRect(left, top, left + shownWidth, top + shownHeight) {
            rotate(rotation.toFloat(), Offset(centerX, centerY)) {
                drawImage(
                    image,
                    dstOffset = IntOffset((centerX - width / 2).roundToInt(), (centerY - height / 2).roundToInt()),
                    dstSize = IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1)),
                )
            }
        }
    }
}
