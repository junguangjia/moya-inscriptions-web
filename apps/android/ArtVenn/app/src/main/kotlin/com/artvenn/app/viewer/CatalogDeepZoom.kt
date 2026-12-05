package com.artvenn.app.viewer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import coil3.request.CachePolicy
import coil3.request.SuccessResult
import coil3.toBitmap
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.ImagePipeline
import com.artvenn.model.CatalogZoomBlocks
import com.artvenn.reading.CatalogZoomGeometry
import com.artvenn.reading.ResponsiveMedia
import com.artvenn.reading.RenditionSelection
import com.artvenn.reading.ZoomStageRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import me.saket.telephoto.zoomable.ZoomableState
import kotlin.math.roundToInt

internal fun Rect.zoomStageRect(): ZoomStageRect = ZoomStageRect(
    left.toDouble(), top.toDouble(), width.toDouble(), height.toDouble(),
)

/** Tiles are only requested as the transform rests and are drawn over the existing Viewer bitmap. */
@Composable
internal fun CatalogDeepZoom(
    image: ViewerImage,
    blocks: CatalogZoomBlocks,
    pipeline: ImagePipeline,
    zoom: ZoomableState,
    stageWidth: Int,
    stageHeight: Int,
    baseWidth: Int,
    fallback: () -> Unit,
) {
    val decoded = remember(image.media.id, blocks, pipeline) { mutableStateMapOf<Int, ImageBitmap>() }
    val failed = remember(image.media.id, blocks, pipeline) { mutableSetOf<Int>() }
    LaunchedEffect(decoded, zoom, baseWidth, stageWidth, stageHeight) {
        snapshotFlow { zoom.transformedContentBounds }.collectLatest { rect ->
            if (!rect.width.isFinite() || rect.width <= baseWidth * CatalogZoomGeometry.MOUNT_RATIO) return@collectLatest
            delay(RenditionSelection.VIEWER_UPGRADE_SETTLE_MS)
            val visible = CatalogZoomGeometry.visible(
                blocks.width, blocks.height, blocks.edge, blocks.overlap, rect.zoomStageRect(), stageWidth, stageHeight,
            )
            if (visible == null) {
                fallback()
                return@collectLatest
            }
            decoded.keys.toList().filterNot(visible::contains).forEach(decoded::remove)
            val missing = visible.filterNot { it in decoded || it in failed }
            for (group in missing.chunked(CatalogZoomGeometry.IN_FLIGHT)) {
                val completed = coroutineScope {
                    group.map { cell -> async { cell to loadTile(image, blocks, pipeline, cell) } }.awaitAll()
                }
                for ((cell, bitmap) in completed) {
                    if (bitmap == null) failed.add(cell)
                    else decoded[cell] = bitmap
                }
                if (failed.size >= CatalogZoomGeometry.FAILURE_LIMIT) {
                    fallback()
                    return@collectLatest
                }
            }
        }
    }

    Canvas(Modifier.fillMaxSize().clipToBounds()) {
        val rect = zoom.transformedContentBounds
        if (rect.width <= baseWidth * CatalogZoomGeometry.MOUNT_RATIO || !rect.width.isFinite() || !rect.height.isFinite()) return@Canvas
        val sx = rect.width / blocks.width
        val sy = rect.height / blocks.height
        for ((cell, bitmap) in decoded) {
            val tile = CatalogZoomGeometry.tile(blocks.width, blocks.height, blocks.edge, blocks.overlap, cell)
            val left = (rect.left + tile.left * sx).roundToInt()
            val top = (rect.top + tile.top * sy).roundToInt()
            val width = (rect.left + (tile.left + tile.width) * sx).roundToInt() - left
            val height = (rect.top + (tile.top + tile.height) * sy).roundToInt() - top
            if (width > 0 && height > 0 && left < stageWidth && top < stageHeight && left + width > 0 && top + height > 0) {
                drawImage(bitmap, dstOffset = IntOffset(left, top), dstSize = IntSize(width, height))
            }
        }
    }
}

private suspend fun loadTile(
    image: ViewerImage,
    blocks: CatalogZoomBlocks,
    pipeline: ImagePipeline,
    cell: Int,
): ImageBitmap? {
    val tile = CatalogZoomGeometry.tile(blocks.width, blocks.height, blocks.edge, blocks.overlap, cell)
    val media = ImageMedia(
        id = "${image.media.id}:zoom:$cell",
        responsive = ResponsiveMedia(blocks.srcs[cell], tile.width.toLong(), tile.height.toLong(), null),
        placeholderColor = null,
    )
    val request = pipeline.viewerRequest(media, media.responsive.anchor)?.newBuilder()
        ?.size(tile.width, tile.height)?.memoryCachePolicy(CachePolicy.DISABLED)?.build() ?: return null
    val result = pipeline.imageLoader.execute(request) as? SuccessResult ?: return null
    return withContext(Dispatchers.Default) { result.image.toBitmap().asImageBitmap() }
}
