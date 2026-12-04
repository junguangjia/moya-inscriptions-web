package com.artvenn.app.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.media.CropArea
import com.artvenn.reading.media.CropFrame
import kotlin.math.max
import kotlin.math.roundToInt

// The shared crop surface of the avatar and background editors (B31, B32): react-easy-crop with
// `objectFit="cover"` as the Web uses it (avatar-editor.tsx, profile-cover-stage.tsx) and the
// gestures of apps/web/features/authors/crop-gestures.ts: the crop area is the whole frame and the
// photo moves and scales beneath it, always covering it; drag moves, two fingers pinch, zoom from
// 1 to 3 with no slider; saving locks every input. The frame (offset and zoom) is core-reading's
// CropFrame; the area is reported in percent of the photo, as the cropper reports it. Frame
// radius 12 px (avatar-editor.module.css, profile-background-editor.module.css).
private val FrameRadius = 12.dp
private const val DISABLED_ALPHA = 0.5f

/** The cropper's geometry (pure, so it is tested on the JVM). Lengths are in one unit (px). */
object CropMath {
    /** The scale at zoom 1: the photo just covers the frame. */
    fun baseScale(frameWidth: Double, frameHeight: Double, imageWidth: Double, imageHeight: Double): Double =
        max(frameWidth / imageWidth, frameHeight / imageHeight)

    /** [frame] with its offset held so the photo still covers the frame at its zoom. */
    fun clamp(frame: CropFrame, frameWidth: Double, frameHeight: Double, imageWidth: Double, imageHeight: Double): CropFrame {
        val scale = baseScale(frameWidth, frameHeight, imageWidth, imageHeight) * frame.zoom
        val maxX = max(0.0, (imageWidth * scale - frameWidth) / 2)
        val maxY = max(0.0, (imageHeight * scale - frameHeight) / 2)
        val x = frame.x.coerceIn(-maxX, maxX)
        val y = frame.y.coerceIn(-maxY, maxY)
        return if (x == frame.x && y == frame.y) frame else frame.reported(x, y, frame.zoom)
    }

    /** The frame's area in percent of the photo (react-easy-crop's `croppedArea`). */
    fun area(frame: CropFrame, frameWidth: Double, frameHeight: Double, imageWidth: Double, imageHeight: Double): CropArea {
        val scale = baseScale(frameWidth, frameHeight, imageWidth, imageHeight) * frame.zoom
        val shownWidth = imageWidth * scale
        val shownHeight = imageHeight * scale
        val left = (shownWidth - frameWidth) / 2 - frame.x
        val top = (shownHeight - frameHeight) / 2 - frame.y
        return CropArea(
            x = left / shownWidth * PERCENT,
            y = top / shownHeight * PERCENT,
            width = frameWidth / shownWidth * PERCENT,
            height = frameHeight / shownHeight * PERCENT,
        )
    }

    private const val PERCENT = 100.0
}

/**
 * The crop frame of [aspect] (width / height) over [image]: [frame] places the photo; gestures
 * report the next frame through [onFrame] unless [locked]. Each laid-out frame reports its area
 * through [onArea]. [overlay] draws over the photo (the round mask, the cover guides).
 */
@Composable
internal fun CropStage(
    image: ImageBitmap,
    aspect: Float,
    frame: CropFrame,
    locked: Boolean,
    label: String,
    onFrame: (CropFrame) -> Unit,
    onArea: (CropArea) -> Unit,
    modifier: Modifier = Modifier,
    tag: String? = null,
    overlay: DrawScope.() -> Unit = {},
) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(FrameRadius)
    val latestFrame by rememberUpdatedState(frame)
    val latestLocked by rememberUpdatedState(locked)
    val latestOnFrame by rememberUpdatedState(onFrame)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .clip(shape)
            .background(colors.getValue("paper-dark"), shape)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .semantics { contentDescription = label },
    ) {
        val density = LocalDensity.current
        val width = with(density) { maxWidth.toPx().toDouble() }
        val height = with(density) { maxHeight.toPx().toDouble() }
        val imageWidth = image.width.toDouble()
        val imageHeight = image.height.toDouble()
        // The cropper re-reports after layout, and each change reports the area.
        LaunchedEffect(frame, width, height, image) {
            if (width <= 0 || height <= 0) return@LaunchedEffect
            val held = CropMath.clamp(frame, width, height, imageWidth, imageHeight)
            if (held != frame) {
                onFrame(held)
                return@LaunchedEffect
            }
            onArea(CropMath.area(held, width, height, imageWidth, imageHeight))
        }
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(image, width, height) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        if (latestLocked || width <= 0 || height <= 0) return@detectTransformGestures
                        val current = latestFrame
                        val zoomed = current.zoomedTo(current.zoom * zoom)
                        val moved = zoomed.movedTo(zoomed.x + pan.x, zoomed.y + pan.y)
                        val next = CropMath.clamp(moved, width, height, imageWidth, imageHeight)
                        if (next != current) latestOnFrame(next)
                    }
                },
        ) {
            val scale = CropMath.baseScale(width, height, imageWidth, imageHeight) * frame.zoom
            val shownWidth = imageWidth * scale
            val shownHeight = imageHeight * scale
            val left = (width - shownWidth) / 2 + frame.x
            val top = (height - shownHeight) / 2 + frame.y
            drawImage(
                image = image,
                dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(shownWidth.roundToInt(), shownHeight.roundToInt()),
                filterQuality = FilterQuality.High,
            )
            overlay()
        }
    }
}

/**
 * The tools row (crop-tools.tsx): the 还原 pill (disabled while [locked]; while [pristine] it has
 * nothing to undo, the Web's `aria-disabled`) and the touch hint.
 */
@Composable
internal fun CropTools(pristine: Boolean, locked: Boolean, onReset: () -> Unit) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    val inactive = locked || pristine
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .defaultMinSize(minWidth = PillTarget, minHeight = PillTarget)
                .clip(shape)
                .clickable(enabled = !inactive, role = Role.Button, onClick = onReset)
                .testTag(CROP_RESET_TAG),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(R.string.crop_reset),
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("body-small"),
                modifier = Modifier
                    .alpha(if (inactive) DISABLED_ALPHA else 1f)
                    .background(colors.getValue("background-muted"), shape)
                    .padding(horizontal = ArtVennDesign.spacing.getValue(5), vertical = ArtVennDesign.spacing.getValue(2)),
            )
        }
        Text(
            text = stringResource(R.string.crop_hint),
            color = colors.getValue("text-secondary"),
            style = ArtVennDesign.type("body-small"),
            modifier = Modifier.weight(1f).widthIn(min = 0.dp),
        )
    }
}

private val PillTarget = 48.dp

internal const val CROP_RESET_TAG = "crop-reset"
