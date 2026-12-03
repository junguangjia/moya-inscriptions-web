package com.artvenn.app.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.artvenn.app.shell.InterimLayer
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer

/**
 * The work Detail layer of [layer] (N05 to N07). Its content arrives in A2a slice 5; until then
 * the layer shows the interim state, with 返回 and the shell's layer rules (N15).
 */
@Composable
internal fun WorkDetailLayer(layer: ShellLayer.WorkDetail, onAction: (ShellAction) -> Unit) {
    val close = remember(layer.identity) { { onAction(ShellAction.CloseLayer(layer.identity)) } }
    InterimLayer(onBack = close)
}
