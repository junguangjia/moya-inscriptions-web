package com.artvenn.app.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.GlassMode
import com.artvenn.designsystem.cssBlurToAndroidRadius
import com.artvenn.designsystem.paperBackground
import com.artvenn.designsystem.rememberGlassMode
import com.artvenn.reading.HomeFeed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

private const val BACKDROP_CAPTURE_EDGE_PX = 512

// The shared Web paper veil in packages/ui/src/styles.css.
internal const val TIMELINE_PAPER_VEIL_ALPHA = 0.76f

internal enum class TimelineBackdropSource { HOME_TIMELINE, CATALOG_DETAIL }

internal class TimelineBackdrop(val source: TimelineBackdropSource)

internal fun timelineBackdropSource(state: ShellState): TimelineBackdropSource? {
    if (state.topLayer !is ShellLayer.TimelineEntry) return null
    return when (state.layers.getOrNull(state.layers.lastIndex - 1)) {
        null -> if (state.destination == Destination.HOME && state.homeFeed == HomeFeed.TIMELINE) {
            TimelineBackdropSource.HOME_TIMELINE
        } else {
            null
        }
        is ShellLayer.Detail -> TimelineBackdropSource.CATALOG_DETAIL
        else -> null
    }
}

/**
 * Work, account and utility layers can contain private data. The captured sources are the
 * public timeline and Catalog Detail. Keep the key local to the foreground reader and entry.
 */
@Composable
internal fun rememberTimelineBackdrop(state: ShellState): TimelineBackdrop? {
    val source = timelineBackdropSource(state) ?: return null
    if (rememberGlassMode() != GlassMode.BLUR || !LocalView.current.isHardwareAccelerated) return null
    val reader = LocalImagePipeline.current
    val dark = ArtVennDesign.isDark
    // Neither the capture identity nor its pixels survive composition, account changes or restoration.
    return remember(reader, dark, state.topLayer?.identity, state.layers.dropLast(1).lastOrNull()?.identity, source) {
        TimelineBackdrop(source)
    }
}

internal fun timelineCaptureSize(source: IntSize): IntSize {
    val longEdge = maxOf(source.height, source.width)
    if (source.width <= 0 || source.height <= 0) return IntSize.Zero
    if (longEdge <= BACKDROP_CAPTURE_EDGE_PX) return source
    val scale = BACKDROP_CAPTURE_EDGE_PX.toFloat() / longEdge
    return IntSize((source.width * scale).roundToInt().coerceAtLeast(1), (source.height * scale).roundToInt().coerceAtLeast(1))
}

/** Takes a single small screenshot of the designated Compose source and caches its blurred pixels. */
@Composable
internal fun Modifier.timelineBackdropSource(backdrop: TimelineBackdrop): Modifier {
    val dark = ArtVennDesign.isDark
    var viewport by remember(backdrop) { mutableStateOf(IntSize.Zero) }
    val capture = key(backdrop, viewport) { rememberTimelineBackdropCapture(viewport) }
    return onSizeChanged { viewport = it }
        .paperBackground(dark)
        .then(capture)
}

@Composable
private fun rememberTimelineBackdropCapture(viewport: IntSize): Modifier {
    val captureSize = timelineCaptureSize(viewport)
    if (captureSize == IntSize.Zero) return Modifier.drawWithContent {}
    val blur = ArtVennDesign.blur.getValue("glassProminent")
    val deadline = ArtVennDesign.durationMs.getValue("fast").toLong()
    val layer = rememberGraphicsLayer()
    val recorded = remember { CompletableDeferred<Boolean>() }
    var image by remember { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(layer, recorded) {
        try {
            image = withTimeoutOrNull(deadline) {
                if (recorded.await()) layer.toImageBitmap() else null
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The canonical paper is drawn while capture is pending and on failure.
        } finally {
            if (!recorded.isCompleted) recorded.complete(false)
        }
    }
    return Modifier.drawWithContent {
        val snapshot = image
        if (snapshot != null) {
            drawImage(snapshot, dstSize = viewport, filterQuality = FilterQuality.Medium)
        } else if (!recorded.isCompleted) {
            val scaleX = captureSize.width.toFloat() / viewport.width
            val scaleY = captureSize.height.toFloat() / viewport.height
            try {
                val radius = cssBlurToAndroidRadius(blur.toPx()) * minOf(scaleX, scaleY)
                layer.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                layer.record(captureSize) {
                    scale(scaleX, scaleY, pivot = Offset.Zero) { this@drawWithContent.drawContent() }
                }
                recorded.complete(true)
            } catch (_: Exception) {
                recorded.complete(false)
            }
        }
    }
}
