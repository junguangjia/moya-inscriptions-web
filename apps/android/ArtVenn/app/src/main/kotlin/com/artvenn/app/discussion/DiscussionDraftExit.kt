package com.artvenn.app.discussion

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.settings.SettingsConfirmDialog
import kotlinx.coroutines.flow.first

/** Wait for an outstanding save before closing. A failed write must leave an option to stay. */
@Composable
internal fun rememberDiscussionExit(
    model: DiscussionPaneModel?,
    active: Boolean,
    leave: () -> Unit,
): () -> Unit {
    val exit by rememberUpdatedState(leave)
    var requested by remember(model, active) { mutableStateOf<DiscussionReader?>(null) }
    var confirm by remember(model, active) { mutableStateOf(false) }
    val reader = requested
    if (model != null && active && reader != null) {
        val state by model.state.collectAsStateWithLifecycle()
        LaunchedEffect(reader) {
            val latest = model.state.first { it.reader != reader || it.inputStatus != InputStatus.Saving }
            when {
                latest.reader != reader || latest.sending -> requested = null
                latest.inputStatus.unsaved -> confirm = true
                else -> {
                    requested = null
                    exit()
                }
            }
        }
        if (confirm && state.reader == reader) {
            SettingsConfirmDialog(
                text = stringResource(R.string.discussion_draft_leave),
                onDismiss = {
                    requested = null
                    confirm = false
                },
                onConfirm = {
                    requested = null
                    confirm = false
                    if (model.state.value.reader == reader && !model.state.value.sending) exit()
                },
            )
        }
    }
    return {
        model?.flushInput()
        val current = model?.state?.value
        if (current != null && current.inputStatus.unsaved) {
            confirm = false
            requested = current.reader
        } else leave()
    }
}

@Composable
internal fun DiscussionExitBackHandler(model: DiscussionPaneModel?, active: Boolean, leave: () -> Unit) {
    if (model != null) {
        val state by model.state.collectAsStateWithLifecycle()
        BackHandler(enabled = active && state.inputStatus.unsaved, onBack = leave)
    }
}
