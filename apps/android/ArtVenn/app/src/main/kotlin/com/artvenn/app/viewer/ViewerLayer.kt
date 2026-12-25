package com.artvenn.app.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.reading.ViewerPaging

/**
 * The Viewer layer (M06, M25, M26) over its owner, a Detail or a 发现 post, showing [resolution]
 * (the owner's images). It opens on the layer's image; paging replaces the layer's image in place
 * (one layer, so Back closes it and the owner's stage, which follows the layer's image, shows the
 * same image); a tap closes it. Its session (refused upgrades, failed images) lives in the layer's
 * own store. When the owner settles without the image, the layer closes.
 */
@Composable
internal fun ViewerLayer(layer: ShellLayer.Viewer, resolution: ViewerResolution, onAction: (ShellAction) -> Unit, top: Boolean = true) {
    val close = remember(layer.identity) { { onAction(ShellAction.CloseLayer(layer.identity)) } }
    when (resolution) {
        ViewerResolution.Pending -> Box(Modifier.fillMaxSize())
        ViewerResolution.Unavailable -> LaunchedEffect(layer.identity) { close() }
        is ViewerResolution.Ready -> {
            val images = resolution.content.images
            val ids = remember(images) { images.map { it.media.id } }
            val index = ViewerPaging.indexOf(ids, layer.mediaId)
            if (index == null) {
                LaunchedEffect(layer.identity) { close() }
                return
            }
            val session: ViewerSession = viewModel()
            ImageViewer(
                content = resolution.content,
                index = index,
                session = session,
                onIndexChange = { page -> ids.getOrNull(page)?.let { onAction(ShellAction.ChangeViewerMedia(it)) } },
                onClose = close,
                top = top,
            )
        }
    }
}
