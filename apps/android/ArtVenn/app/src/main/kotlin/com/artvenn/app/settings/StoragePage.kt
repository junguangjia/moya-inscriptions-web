package com.artvenn.app.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.artvenn.app.R
import com.artvenn.app.storage.CACHE_BYTES
import com.artvenn.app.storage.LocalDeviceStorage
import com.artvenn.app.storage.SpaceResult
import com.artvenn.app.storage.StorageAction
import com.artvenn.app.storage.spaceSize
import com.artvenn.designsystem.ArtVennDesign
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun StoragePage(onDrafts: (() -> Unit)? = null, active: Boolean = true) {
    val handle = LocalDeviceStorage.current
    if (handle == null) {
        SettingsError(stringResource(R.string.space_unknown))
        return
    }
    var result by remember(handle) { mutableStateOf<SpaceResult?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun refresh(action: StorageAction? = null) {
        if (busy || !active) return
        busy = true
        failed = false
        scope.launch {
            try {
                result = handle.value.refresh(action)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                result = null
                failed = true
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(handle, active) { if (active) refresh() }
    val usage = result?.usage
    if (usage != null) {
        SettingsGroup(stringResource(R.string.space_usage)) {
            RowsCard {
                val rows = listOf(
                    R.string.space_images to usage.images, R.string.space_reading to usage.reading,
                    R.string.space_inbox to usage.inbox, R.string.space_timeline to usage.timeline,
                    R.string.space_creation to usage.creation, R.string.space_other to usage.other,
                    R.string.space_app to usage.app,
                )
                rows.forEachIndexed { index, (label, bytes) ->
                    Row(Modifier.fillMaxWidth().rowRule(index > 0, ArtVennDesign.colors.getValue("border-subtle"))
                        .padding(ArtVennDesign.spacing.getValue(4))) {
                        RowLabel(stringResource(label), Modifier.weight(1f))
                        RowLabel(bytes?.let(::spaceSize) ?: stringResource(R.string.space_unknown))
                    }
                }
            }
            SettingsHelp(stringResource(R.string.space_summary, spaceSize(usage.disposable), spaceSize(CACHE_BYTES)),
                Modifier.padding(top = ArtVennDesign.spacing.getValue(3)))
            if (usage.disposable > CACHE_BYTES) SettingsError(stringResource(R.string.space_over))
        }
    }
    if (busy) SettingsStatus(stringResource(if (usage == null) R.string.space_loading else R.string.space_working))
    else result?.released?.let { SettingsStatus(stringResource(R.string.space_released, spaceSize(it))) }
    if (failed || result?.partial == true || usage?.complete == false) SettingsError(stringResource(R.string.space_failed))
    Column(Modifier.fillMaxWidth()) {
        SettingsAction(stringResource(R.string.space_clear), !busy, { refresh(StorageAction.READING) }, primary = true)
        SettingsHelp(stringResource(R.string.space_clear_note), Modifier.padding(vertical = ArtVennDesign.spacing.getValue(3)))
        SettingsAction(stringResource(R.string.space_clear_inbox), !busy, { confirm = true })
        if (onDrafts != null) SettingsAction(stringResource(R.string.space_drafts), !busy, onDrafts)
        SettingsAction(stringResource(R.string.space_refresh), !busy, { refresh() })
    }
    if (confirm) SettingsConfirmDialog(stringResource(R.string.space_confirm_inbox), { confirm = false }) {
        confirm = false
        refresh(StorageAction.INBOX)
    }
}
