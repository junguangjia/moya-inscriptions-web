package com.artvenn.app.profile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.artvenn.app.shell.InterimLayer
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer

/**
 * The author profile layer of [layer] (N02 to N04). Its content arrives in A2a slice 6; until then
 * the layer shows the interim state, with 返回 and the shell's layer rules (N02, N15).
 */
@Composable
internal fun ProfileLayer(layer: ShellLayer.Profile, onAction: (ShellAction) -> Unit) {
    val close = remember(layer.identity) { { onAction(ShellAction.CloseLayer(layer.identity)) } }
    InterimLayer(onBack = close)
}
