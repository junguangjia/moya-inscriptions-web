package com.artvenn.app.publishing

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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
import kotlinx.coroutines.launch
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

@Composable
internal fun PublishingCropHandles(
    image: ImageBitmap,
    source: StandardPhotoSize,
    rotation: Int,
    crop: PublishingCrop,
    fixedRatio: Boolean,
    stageHeight: Dp = 220.dp,
    onCropFinished: ((PublishingCrop) -> Unit)? = null,
    reframeOnRelease: Boolean = false,
    committedCrop: PublishingCrop? = null,
    gesturesEnabled: Boolean = true,
    onCrop: (PublishingCrop) -> Unit,
) {
    val label = stringResource(R.string.publishing_crop_drag)
    val latestCrop by rememberUpdatedState(crop)
    val latestUpdate by rememberUpdatedState(onCrop)
    val latestFinish by rememberUpdatedState(onCropFinished)
    val canGesture by rememberUpdatedState(gesturesEnabled)
    val ratio = if (rotation % 180 == 0) source.width.toFloat() / source.height else source.height.toFloat() / source.width
    val focus = committedCrop ?: fullPublishingCrop
    var from by remember(image, rotation) { mutableStateOf(focus) }
    var to by remember(image, rotation) { mutableStateOf(focus) }
    val position = remember(image, rotation) { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val reducedMotion = ArtVennDesign.reducedMotion
    val duration = ArtVennDesign.durationMs.getValue("normal")
    val easing = ArtVennDesign.easing.getValue("emphasized")
    LaunchedEffect(focus, reframeOnRelease) {
        if (reframeOnRelease && focus != to) {
            position.snapTo(1f)
            from = focus
            to = focus
        }
    }
    fun viewport(area: Size, insetX: Float, insetY: Float, hasHandles: Boolean): Rect {
        if (!reframeOnRelease || !hasHandles) return fittedCropFrame(area, ratio)
        val end = publishingCropViewport(area, ratio, to, insetX, insetY)
        if (position.value == 1f) return end
        return interpolateViewport(publishingCropViewport(area, ratio, from, insetX, insetY), end, position.value)
    }
    Box(Modifier.fillMaxWidth().height(stageHeight)) {
        if (!reframeOnRelease) PublishingCropPreview(image, source, rotation, null, height = stageHeight)
        Canvas(
            Modifier.matchParentSize().semantics { contentDescription = label }
                .pointerInput(ratio, rotation, fixedRatio, reframeOnRelease, reducedMotion) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!canGesture || position.isRunning) return@awaitEachGesture
                    val area = Size(size.width.toFloat(), size.height.toFloat())
                    val insetX = 16.dp.toPx()
                    val insetY = 60.dp.toPx()
                    val minimum = 132.dp.toPx()
                    val hasHandles = !reframeOnRelease ||
                        (area.width - 2 * insetX >= minimum && area.height - 2 * insetY >= minimum)
                    if (!hasHandles) return@awaitEachGesture
                    val frame = viewport(area, insetX, insetY, hasHandles)
                    if (!reframeOnRelease && min(frame.width, frame.height) < minimum) return@awaitEachGesture
                    val initial = latestCrop
                    val window = frame.window(initial)
                    val corner = PublishingCropCorner.entries.minBy { (it.point(window) - down.position).getDistance() }
                    val fingerOffset = corner.point(window) - down.position
                    if (fingerOffset.getDistance() > 24.dp.toPx()) return@awaitEachGesture
                    down.consume()
                    var resized = initial
                    val completed = drag(down.id) { change ->
                        val pointer = change.position + fingerOffset
                        resized = corner.resize(
                            initial,
                            ((pointer.x - frame.left) / frame.width).toDouble(),
                            ((pointer.y - frame.top) / frame.height).toDouble(),
                            fixedRatio,
                        )
                        latestUpdate(resized)
                        change.consume()
                    }
                    if (completed && resized != initial) {
                        if (reframeOnRelease) {
                            val next = resized
                            val previous = to
                            scope.launch {
                                position.snapTo(if (reducedMotion) 1f else 0f)
                                from = previous
                                to = next
                                latestFinish?.invoke(next)
                                if (!reducedMotion) position.animateTo(1f, tween(duration, easing = easing))
                            }
                        } else latestFinish?.invoke(resized)
                    }
                    if (!completed) latestUpdate(initial)
                }
            },
        ) {
            val insetX = 16.dp.toPx()
            val insetY = 60.dp.toPx()
            val minimum = 132.dp.toPx()
            val hasHandles = !reframeOnRelease ||
                (size.width - 2 * insetX >= minimum && size.height - 2 * insetY >= minimum)
            val frame = viewport(size, insetX, insetY, hasHandles)
            val window = frame.window(crop)
            val shade = Color.Black.copy(alpha = 0.48f)
            clipRect {
                if (reframeOnRelease) drawCropPhoto(image, frame, rotation)
                shadeCropArea(shade, frame.left, frame.top, frame.right, window.top)
                shadeCropArea(shade, frame.left, window.bottom, frame.right, frame.bottom)
                shadeCropArea(shade, frame.left, window.top, window.left, window.bottom)
                shadeCropArea(shade, window.right, window.top, frame.right, window.bottom)
                drawRect(Color.White, window.topLeft, window.size, style = Stroke(1.dp.toPx()))
                if (hasHandles && min(frame.width, frame.height) >= minimum && !position.isRunning) {
                    for (corner in PublishingCropCorner.entries) {
                        drawCircle(Color.Black, 6.dp.toPx(), corner.point(window))
                        drawCircle(Color.White, 4.dp.toPx(), corner.point(window))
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
