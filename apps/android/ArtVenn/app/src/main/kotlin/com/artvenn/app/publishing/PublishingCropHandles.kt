package com.artvenn.app.publishing

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.model.PublishingCrop
import kotlin.math.max
import kotlin.math.min

internal const val MIN_PUBLISHING_CROP = 0.01
internal val fullPublishingCrop = PublishingCrop(0.0, 0.0, 1.0, 1.0)

internal enum class PublishingCropCorner(private val movesLeft: Boolean, private val movesTop: Boolean) {
    TOP_LEFT(true, true),
    TOP_RIGHT(false, true),
    BOTTOM_LEFT(true, false),
    BOTTOM_RIGHT(false, false),
    ;

    fun resize(crop: PublishingCrop, x: Double, y: Double, fixedRatio: Boolean): PublishingCrop {
        if (!x.isFinite() || !y.isFinite()) return crop
        val anchorX = if (movesLeft) crop.x + crop.width else crop.x
        val anchorY = if (movesTop) crop.y + crop.height else crop.y
        val limitWidth = if (movesLeft) anchorX else 1.0 - anchorX
        val limitHeight = if (movesTop) anchorY else 1.0 - anchorY
        if (limitWidth < MIN_PUBLISHING_CROP || limitHeight < MIN_PUBLISHING_CROP) return crop
        val movedWidth = if (movesLeft) anchorX - x else x - anchorX
        val movedHeight = if (movesTop) anchorY - y else y - anchorY
        val width: Double
        val height: Double
        if (fixedRatio) {
            val minimum = max(MIN_PUBLISHING_CROP / crop.width, MIN_PUBLISHING_CROP / crop.height)
            val maximum = min(limitWidth / crop.width, limitHeight / crop.height)
            if (minimum > maximum) return crop
            val scale = ((movedWidth * crop.width + movedHeight * crop.height) /
                (crop.width * crop.width + crop.height * crop.height)).coerceIn(minimum, maximum)
            width = (crop.width * scale).coerceIn(MIN_PUBLISHING_CROP, limitWidth)
            height = (crop.height * scale).coerceIn(MIN_PUBLISHING_CROP, limitHeight)
        } else {
            width = movedWidth.coerceIn(MIN_PUBLISHING_CROP, limitWidth)
            height = movedHeight.coerceIn(MIN_PUBLISHING_CROP, limitHeight)
        }
        return PublishingCrop(
            if (movesLeft) (anchorX - width).coerceAtLeast(0.0) else anchorX,
            if (movesTop) (anchorY - height).coerceAtLeast(0.0) else anchorY,
            width, height,
        )
    }

    fun point(rect: Rect): Offset = Offset(
        if (movesLeft) rect.left else rect.right,
        if (movesTop) rect.top else rect.bottom,
    )
}

private fun fittedCropFrame(area: Size, ratio: Float): Rect {
    val width = min(area.width, area.height * ratio)
    val height = min(area.height, area.width / ratio)
    val topLeft = Offset((area.width - width) / 2, (area.height - height) / 2)
    return Rect(topLeft, Size(width, height))
}

private fun Rect.window(crop: PublishingCrop): Rect = Rect(
    left + (width * crop.x).toFloat(),
    top + (height * crop.y).toFloat(),
    left + (width * (crop.x + crop.width)).toFloat(),
    top + (height * (crop.y + crop.height)).toFloat(),
)

@Composable
internal fun PublishingCropHandles(
    image: ImageBitmap,
    source: StandardPhotoSize,
    rotation: Int,
    crop: PublishingCrop,
    fixedRatio: Boolean,
    onCrop: (PublishingCrop) -> Unit,
) {
    val label = stringResource(R.string.publishing_crop_drag)
    val latestCrop by rememberUpdatedState(crop)
    val latestUpdate by rememberUpdatedState(onCrop)
    val ratio = if (rotation % 180 == 0) source.width.toFloat() / source.height else source.height.toFloat() / source.width
    val stageHeight = 220.dp
    Box(Modifier.fillMaxWidth().height(stageHeight)) {
        PublishingCropPreview(image, source, rotation, null, height = stageHeight)
        Canvas(
            Modifier.matchParentSize().semantics { contentDescription = label }.pointerInput(ratio, fixedRatio) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val frame = fittedCropFrame(Size(size.width.toFloat(), size.height.toFloat()), ratio)
                    if (min(frame.width, frame.height) < 132.dp.toPx()) return@awaitEachGesture
                    val initial = latestCrop
                    val window = frame.window(initial)
                    val corner = PublishingCropCorner.entries.minBy { (it.point(window) - down.position).getDistance() }
                    val fingerOffset = corner.point(window) - down.position
                    if (fingerOffset.getDistance() > 24.dp.toPx()) return@awaitEachGesture
                    down.consume()
                    drag(down.id) { change ->
                        val pointer = change.position + fingerOffset
                        latestUpdate(corner.resize(
                            initial,
                            ((pointer.x - frame.left) / frame.width).toDouble(),
                            ((pointer.y - frame.top) / frame.height).toDouble(),
                            fixedRatio,
                        ))
                        change.consume()
                    }
                }
            },
        ) {
            val frame = fittedCropFrame(size, ratio)
            val window = frame.window(crop)
            val shade = Color.Black.copy(alpha = 0.48f)
            shadeCropArea(shade, frame.left, frame.top, frame.right, window.top)
            shadeCropArea(shade, frame.left, window.bottom, frame.right, frame.bottom)
            shadeCropArea(shade, frame.left, window.top, window.left, window.bottom)
            shadeCropArea(shade, window.right, window.top, frame.right, window.bottom)
            drawRect(Color.White, window.topLeft, window.size, style = Stroke(1.dp.toPx()))
            if (min(frame.width, frame.height) >= 132.dp.toPx()) {
                for (corner in PublishingCropCorner.entries) {
                    drawCircle(Color.Black, 6.dp.toPx(), corner.point(window))
                    drawCircle(Color.White, 4.dp.toPx(), corner.point(window))
                }
            }
        }
    }
}

private fun DrawScope.shadeCropArea(color: Color, left: Float, top: Float, right: Float, bottom: Float) {
    if (right > left && bottom > top) drawRect(color, Offset(left, top), Size(right - left, bottom - top))
}
