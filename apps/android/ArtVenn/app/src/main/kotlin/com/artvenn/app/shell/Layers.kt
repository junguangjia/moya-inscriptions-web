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
import com.artvenn.app.R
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
    ForgetClosedLayers(holder, layers)
    layers.forEachIndexed { index, layer ->
        key(layer.identity) {
            val top = index == layers.lastIndex
            holder.SaveableStateProvider(layer.identity) {
                LayerSurface(layer, top) {
                    when (layer) {
                        ShellLayer.Search -> SearchLayerPlaceholder()
                        is ShellLayer.Settings -> SettingsLayerPlaceholder(layer)
                        is ShellLayer.Detail -> DetailLayerPlaceholder(layer)
                        is ShellLayer.Viewer -> ViewerLayerPlaceholder(layer)
                    }
                }
            }
        }
    }
}

@Composable
private fun ForgetClosedLayers(holder: SaveableStateHolder, layers: List<ShellLayer>) {
    val open = layers.map(ShellLayer::identity)
    val seen = remember { mutableSetOf<String>() }
    LaunchedEffect(open) {
        // Runs after the closed layers left composition and saved their state.
        val closed = seen - open.toSet()
        closed.forEach(holder::removeState)
        seen.clear()
        seen.addAll(open)
    }
}

@Composable
private fun LayerSurface(layer: ShellLayer, top: Boolean, content: @Composable () -> Unit) {
    // The Detail's pane title is its record title, which its slice provides.
    val label = when (layer) {
        ShellLayer.Search -> stringResource(R.string.search_dialog_label)
        is ShellLayer.Settings -> stringResource(R.string.settings_title)
        is ShellLayer.Detail -> null
        is ShellLayer.Viewer -> stringResource(R.string.viewer_label)
    }
    val exposure = if (top) {
        Modifier.semantics {
            if (label != null) paneTitle = label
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
            // A layer is modal: nothing beneath it receives touches.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        content()
    }
}

// The layers' content lands in their own slices; until then each shows only its chrome.

@Composable
private fun SearchLayerPlaceholder() {
    Box(Modifier.fillMaxSize())
}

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

@Composable
private fun DetailLayerPlaceholder(layer: ShellLayer.Detail) {
    Box(Modifier.fillMaxSize())
}

@Composable
private fun ViewerLayerPlaceholder(layer: ShellLayer.Viewer) {
    Box(Modifier.fillMaxSize())
}
