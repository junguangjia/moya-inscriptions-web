package com.artvenn.app.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.artvenn.app.R
import com.artvenn.app.detail.DetailLayer
import com.artvenn.app.detail.detailViewerResolution
import com.artvenn.app.discover.feedViewerResolution
import com.artvenn.app.search.SearchLayer
import com.artvenn.app.viewer.ViewerLayer
import com.artvenn.app.viewer.ViewerResolution
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.paperBackground

// The Settings root title row: apps/web/features/authors/author-dialog.tsx header, 52 px.
private val LayerHeaderMinHeight = 52.dp

/**
 * The open layers, bottom to top, as full-screen state-driven surfaces above the shell.
 * Every layer stays composed under the one above it (Search keeps its results and scroll
 * beneath a Detail), but only the top one is drawn and exposed to accessibility. Each layer's
 * saveable state lives under its identity and is dropped once the layer closes, so the same
 * record opens fresh next time.
 */
@Composable
internal fun LayerHost(layers: List<ShellLayer>, onAction: (ShellAction) -> Unit) {
    val holder = rememberSaveableStateHolder()
    val stores: LayerViewModelStores = viewModel()
    // The shell's own store, where the 发现 feed keeps its ViewModel (the feed Viewer reads it).
    val shellOwner = LocalViewModelStoreOwner.current
    ForgetClosedLayers(holder, stores, layers)
    layers.forEachIndexed { index, layer ->
        key(layer.identity) {
            val top = index == layers.lastIndex
            holder.SaveableStateProvider(layer.identity) {
                // Each layer owns its ViewModels: they survive rotation and the layers above, and
                // are cleared when the layer closes.
                CompositionLocalProvider(LocalViewModelStoreOwner provides stores.ownerFor(layer.identity)) {
                    LayerSurface(layer, top) {
                        when (layer) {
                            // Search keeps its model in the shell's store: closing keeps its results.
                            ShellLayer.Search -> SearchLayer(top, shellOwner, onAction)
                            is ShellLayer.Settings -> SettingsLayerPlaceholder(layer)
                            is ShellLayer.Detail -> DetailLayer(layer, viewerMediaId(layers, index, layer), onAction)
                            is ShellLayer.Viewer -> ViewerLayer(layer, viewerResolution(layer.owner, shellOwner, stores), onAction)
                        }
                    }
                }
            }
        }
    }
}

/** The owner's images: the Detail's from the Detail layer's store, a post's from the shell's. */
@Composable
private fun viewerResolution(owner: ViewerOwner, shellOwner: ViewModelStoreOwner?, stores: LayerViewModelStores): ViewerResolution =
    when (owner) {
        is ViewerOwner.Detail -> detailViewerResolution(owner.catalogId, stores.ownerFor(owner.identity))
        is ViewerOwner.FeedPost -> feedViewerResolution(owner.target, shellOwner)
    }

/** The image of the Viewer open over the Detail at [index], so its Carousel follows the Viewer (M25). */
private fun viewerMediaId(layers: List<ShellLayer>, index: Int, detail: ShellLayer.Detail): String? {
    val viewer = layers.getOrNull(index + 1) as? ShellLayer.Viewer ?: return null
    return viewer.mediaId.takeIf { viewer.owner == ViewerOwner.Detail(detail.catalogId) }
}

@Composable
private fun ForgetClosedLayers(holder: SaveableStateHolder, stores: LayerViewModelStores, layers: List<ShellLayer>) {
    val open = layers.map(ShellLayer::identity)
    val seen = remember { mutableSetOf<String>() }
    LaunchedEffect(open) {
        // Runs after the closed layers left composition and saved their state.
        val closed = seen - open.toSet()
        closed.forEach(holder::removeState)
        stores.retain(open.toSet())
        seen.clear()
        seen.addAll(open)
    }
}

/** The ViewModel stores of the open layers, kept across configuration changes by the activity. */
internal class LayerViewModelStores : ViewModel() {
    private val owners = HashMap<String, ViewModelStoreOwner>()

    fun ownerFor(identity: String): ViewModelStoreOwner = owners.getOrPut(identity) {
        val store = ViewModelStore()
        object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
    }

    /** Clears the stores of layers that are no longer open. */
    fun retain(open: Set<String>) {
        val closed = owners.keys - open
        closed.forEach { owners.remove(it)?.viewModelStore?.clear() }
    }

    override fun onCleared() {
        owners.values.forEach { it.viewModelStore.clear() }
        owners.clear()
    }
}

@Composable
private fun LayerSurface(layer: ShellLayer, top: Boolean, content: @Composable () -> Unit) {
    // The Detail's pane title is the Web dialog's aria-label (catalog-detail-screen.tsx).
    val label = when (layer) {
        ShellLayer.Search -> stringResource(R.string.search_dialog_label)
        is ShellLayer.Settings -> stringResource(R.string.settings_title)
        is ShellLayer.Detail -> stringResource(R.string.detail_dialog_label)
        is ShellLayer.Viewer -> stringResource(R.string.viewer_label)
    }
    val exposure = if (top) {
        Modifier.semantics {
            paneTitle = label
            isTraversalGroup = true
        }
    } else {
        Modifier
            .clearAndSetSemantics { }
            .graphicsLayer { alpha = 0f }
    }
    Box(
        Modifier
            .fillMaxSize()
            .then(exposure)
            .paperBackground(ArtVennDesign.isDark)
            // A layer is modal: being hit, it keeps every touch from the shell beneath (a sibling
            // is hit-tested only when the one above is not). It does not consume: a consumption
            // in the Main pass would cancel every tap and drag of the layer's own content.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent()
                }
            }
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        content()
    }
}

// Settings lands in its own slice; until then it shows only its chrome.

@Composable
private fun SettingsLayerPlaceholder(layer: ShellLayer.Settings) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().heightIn(min = LayerHeaderMinHeight), contentAlignment = Alignment.Center) {
            Text(
                text = stringResource(R.string.settings_title),
                style = ArtVennDesign.type("section-title"),
                color = ArtVennDesign.colors.getValue("text-primary"),
                modifier = Modifier.semantics { heading() },
            )
        }
    }
}
