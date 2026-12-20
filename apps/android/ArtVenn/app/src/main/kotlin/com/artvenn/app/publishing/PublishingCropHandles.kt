package com.artvenn.app.publishing

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.PublishingCrop
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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

/** Fits the selected window while keeping the whole image in that window's coordinate system. */
internal fun publishingCropViewport(area: Size, ratio: Float, focus: PublishingCrop, insetX: Float, insetY: Float): Rect {
    val field = Size(area.width - 2 * insetX, area.height - 2 * insetY)
    if (field.width <= 0f || field.height <= 0f) return fittedCropFrame(area, ratio)
    val target = fittedCropFrame(field, (ratio * focus.width / focus.height).toFloat())
        .translate(Offset(insetX, insetY))
    val width = (target.width / focus.width).toFloat()
    val height = (target.height / focus.height).toFloat()
    return Rect(
        Offset(target.left - (width * focus.x).toFloat(), target.top - (height * focus.y).toFloat()),
        Size(width, height),
    )
}

private fun interpolateViewport(start: Rect, end: Rect, position: Float): Rect = Rect(
    start.left + (end.left - start.left) * position,
    start.top + (end.top - start.top) * position,
    start.right + (end.right - start.right) * position,
    start.bottom + (end.bottom - start.bottom) * position,
)

/** Pin the source point under the fingers while the image moves inside the crop.
 * Focus and movement are fractions of the visible window, independent of density and rotation. */
internal fun PublishingCrop.transformWindow(zoom: Float, focus: Offset, movement: Offset): PublishingCrop {
    if (!zoom.isFinite() || zoom <= 0f || !focus.x.isFinite() || !focus.y.isFinite() ||
        !movement.x.isFinite() || !movement.y.isFinite()) return this
    val minimum = max(MIN_PUBLISHING_CROP / width, MIN_PUBLISHING_CROP / height)
    val maximum = min(1.0 / width, 1.0 / height)
    if (minimum > maximum) return this
    val scale = (1.0 / zoom).coerceIn(minimum, maximum)
    val w = (width * scale).coerceIn(MIN_PUBLISHING_CROP, 1.0)
    val h = (height * scale).coerceIn(MIN_PUBLISHING_CROP, 1.0)
    return PublishingCrop(
        (x + focus.x * (width - w) - movement.x * w).coerceIn(0.0, 1.0 - w),
        (y + focus.y * (height - h) - movement.y * h).coerceIn(0.0, 1.0 - h), w, h,
    )
}

@Composable
internal fun PublishingCropHandles(
    image: ImageBitmap,
    source: StandardPhotoSize,
    rotation: Int,
    crop: PublishingCrop,
    fixedRatio: Boolean,
    stageHeight: Dp,
    onCropFinished: (PublishingCrop) -> Unit,
    gesturesEnabled: Boolean,
) {
    val label = stringResource(R.string.publishing_editor_gestures)
    val latestFinish by rememberUpdatedState(onCropFinished)
    val ratio = if (rotation % 180 == 0) source.width.toFloat() / source.height else source.height.toFloat() / source.width
    var draft by remember(image, rotation, crop, fixedRatio, gesturesEnabled) { mutableStateOf<PublishingCrop?>(null) }
    var movingPhoto by remember(image, rotation, crop, fixedRatio, gesturesEnabled) { mutableStateOf(false) }
    var previous by remember(image, rotation) { mutableStateOf(crop) }
    val position = remember(image, rotation) { Animatable(1f) }
    val reducedMotion = ArtVennDesign.reducedMotion
    val duration = ArtVennDesign.durationMs.getValue("normal")
    val easing = ArtVennDesign.easing.getValue("emphasized")
    LaunchedEffect(crop) {
        if (previous != crop && !reducedMotion) {
            position.snapTo(0f)
            position.animateTo(1f, tween(duration, easing = easing))
        }
        previous = crop
    }
    Canvas(
        Modifier.fillMaxWidth().height(stageHeight).semantics { contentDescription = label }
            .pointerInput(image, rotation, crop, fixedRatio, gesturesEnabled) {
                if (!gesturesEnabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (position.isRunning) return@awaitEachGesture
                    val area = Size(size.width.toFloat(), size.height.toFloat())
                    val inset = 16.dp.toPx()
                    val frame = publishingCropViewport(area, ratio, crop, inset, inset)
                    val window = frame.window(crop)
                    if (window.width <= 0f || window.height <= 0f) return@awaitEachGesture
                    val corner = PublishingCropCorner.entries.minBy { (it.point(window) - down.position).getDistance() }
                    val fingerOffset = corner.point(window) - down.position
                    val resizing = fingerOffset.getDistance() <= 24.dp.toPx()
                    if (!resizing && !window.contains(down.position)) return@awaitEachGesture
                    down.consume()
                    var next = crop
                    val completed = if (resizing) {
                        drag(down.id) { change ->
                            val pointer = change.position + fingerOffset
                            next = corner.resize(
                                crop,
                                ((pointer.x - frame.left) / frame.width).toDouble(),
                                ((pointer.y - frame.top) / frame.height).toDouble(),
                                fixedRatio,
                            )
                            draft = next
                            change.consume()
                        }
                    } else {
                        movingPhoto = true
                        var active = true
                        var cancelled = false
                        while (active) {
                            val event = awaitPointerEvent()
                            if (event.changes.any { it.isConsumed }) {
                                cancelled = true
                                break
                            }
                            active = event.changes.any { it.pressed }
                            if (!event.changes.any { it.pressed && it.previousPressed }) continue
                            val center = event.calculateCentroid(useCurrent = false) - window.topLeft
                            val pan = event.calculatePan()
                            next = next.transformWindow(
                                event.calculateZoom(),
                                Offset(center.x / window.width, center.y / window.height),
                                Offset(pan.x / window.width, pan.y / window.height),
                            )
                            draft = next
                            event.changes.forEach { it.consume() }
                        }
                        !cancelled
                    }
                    if (completed && next != crop) {
                        if (movingPhoto) previous = next
                        latestFinish(next)
                    }
                    draft = null
                    movingPhoto = false
                }
            },
    ) {
        val inset = 16.dp.toPx()
        val selection = draft ?: crop
        val end = publishingCropViewport(size, ratio, if (movingPhoto) selection else crop, inset, inset)
        val frame = if (position.value == 1f) end else interpolateViewport(
            publishingCropViewport(size, ratio, previous, inset, inset), end, position.value,
        )
        val window = frame.window(selection)
        val shade = Color.Black.copy(alpha = 0.48f)
        clipRect {
            drawCropPhoto(image, frame, rotation)
            shadeCropArea(shade, frame.left, frame.top, frame.right, window.top)
            shadeCropArea(shade, frame.left, window.bottom, frame.right, frame.bottom)
            shadeCropArea(shade, frame.left, window.top, window.left, window.bottom)
            shadeCropArea(shade, window.right, window.top, frame.right, window.bottom)
            drawRect(Color.White, window.topLeft, window.size, style = Stroke(1.dp.toPx()))
            if (draft != null) for (i in 1..2) {
                val x = window.left + window.width * i / 3
                val y = window.top + window.height * i / 3
                val line = Color.White.copy(alpha = .5f)
                drawLine(line, Offset(x, window.top), Offset(x, window.bottom), 1.dp.toPx())
                drawLine(line, Offset(window.left, y), Offset(window.right, y), 1.dp.toPx())
            }
            if (gesturesEnabled && !position.isRunning) {
                for (corner in PublishingCropCorner.entries) {
                    val tip = corner.point(window)
                    val horizontal = min(window.width / 3, 16.dp.toPx()) * (if (tip.x == window.left) 1 else -1)
                    val vertical = min(window.height / 3, 16.dp.toPx()) * (if (tip.y == window.top) 1 else -1)
                    for (shadow in listOf(true, false)) {
                        val ink = if (shadow) shade else Color.White
                        val weight = if (shadow) 5.dp.toPx() else 3.dp.toPx()
                        drawLine(ink, tip, tip + Offset(horizontal, 0f), weight, StrokeCap.Round)
                        drawLine(ink, tip, tip + Offset(0f, vertical), weight, StrokeCap.Round)
                    }
                }
            }
        }
    }
}

private fun DrawScope.drawCropPhoto(image: ImageBitmap, frame: Rect, rotation: Int) {
    val turned = rotation % 180 != 0
    val width = if (turned) frame.height else frame.width
    val height = if (turned) frame.width else frame.height
    rotate(rotation.toFloat(), frame.center) {
        drawImage(
            image,
            dstOffset = IntOffset((frame.center.x - width / 2).roundToInt(), (frame.center.y - height / 2).roundToInt()),
            dstSize = IntSize(width.roundToInt().coerceAtLeast(1), height.roundToInt().coerceAtLeast(1)),
        )
    }
}

private fun DrawScope.shadeCropArea(color: Color, left: Float, top: Float, right: Float, bottom: Float) {
    if (right > left && bottom > top) drawRect(color, Offset(left, top), Size(right - left, bottom - top))
}
