package com.artvenn.app.evidence

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.messages.MessageStatus
import com.artvenn.app.settings.RowChevron
import com.artvenn.app.settings.RowText
import com.artvenn.app.settings.RowsCard
import com.artvenn.app.settings.SettingsAction
import com.artvenn.app.settings.SettingsGroup
import com.artvenn.app.settings.SettingsRow
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.CommunityReportEvidence
import com.artvenn.model.CommunityReportEvidenceMimeType
import com.artvenn.model.CommunityReportEvidenceUploadRequest
import com.artvenn.network.PrivateReportEvidenceContent
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private class EvidencePreview(val name: String, val content: PrivateReportEvidenceContent)

internal data class EvidenceSelectionOwner(val caseId: String, val accountId: String, val revision: Long)

internal fun IdentityState.evidenceSelectionOwner(caseId: String): EvidenceSelectionOwner? =
    accountId?.takeIf { status != IdentityStatus.GUEST }?.let { EvidenceSelectionOwner(caseId, it, revision) }

/** The same account and case keep the in-memory draft while identity is rechecked or unavailable. */
internal class PrivateEvidenceSelection(private val owner: EvidenceSelectionOwner) {
    var choosing by mutableStateOf(false)
        private set
    var loading by mutableStateOf(false)
        private set
    var draft by mutableStateOf<CommunityReportEvidenceUploadRequest?>(null)
        private set
    var failed by mutableStateOf(false)
        private set

    fun begin(): Boolean {
        if (choosing || loading || draft != null) return false
        choosing = true
        failed = false
        return true
    }

    fun delivered(currentOwner: EvidenceSelectionOwner?, hasDocument: Boolean): Boolean {
        if (!choosing) return false
        choosing = false
        if (currentOwner != owner || !hasDocument) return false
        loading = true
        return true
    }

    fun launchFailed() {
        choosing = false
        failed = true
    }

    fun canRead(currentOwner: EvidenceSelectionOwner?, ready: Boolean): Boolean =
        loading && ready && currentOwner == owner

    fun finish(currentOwner: EvidenceSelectionOwner?, selected: CommunityReportEvidenceUploadRequest?) {
        loading = false
        if (currentOwner != owner) return
        draft = selected
        failed = selected == null
    }

    fun clearDraft() {
        draft = null
        failed = false
    }
}

internal class PrivateEvidencePicker(val selection: PrivateEvidenceSelection, val launch: () -> Unit)

/** A document activity outlives the confirmed-only UI while onStart rechecks the same account. */
@Composable
internal fun rememberPrivateEvidencePicker(owner: EvidenceSelectionOwner?, ready: Boolean): PrivateEvidencePicker? {
    val currentOwner by rememberUpdatedState(owner)
    if (owner == null) return null
    return key(owner) {
        val resolver = LocalContext.current.contentResolver
        val selection = remember { PrivateEvidenceSelection(owner) }
        var pendingUri by remember { mutableStateOf<Uri?>(null) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (selection.delivered(currentOwner, uri != null)) pendingUri = uri
        }
        LaunchedEffect(ready, pendingUri) {
            val uri = pendingUri ?: return@LaunchedEffect
            if (!selection.canRead(currentOwner, ready)) return@LaunchedEffect
            val selected = try {
                selectPrivateEvidence(resolver, uri)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            selection.finish(currentOwner, selected)
            pendingUri = null
        }
        PrivateEvidencePicker(selection) {
            if (ready && selection.begin()) {
                try {
                    picker.launch(CommunityReportEvidenceMimeType.entries.map { it.wire }.toTypedArray())
                } catch (_: Exception) {
                    selection.launchFailed()
                }
            }
        }
    }
}

/** User-selected evidence belongs to this case, in this composition only. */
@Composable
internal fun PrivateEvidencePanel(
    caseId: String,
    evidence: List<CommunityReportEvidence>,
    allowUpload: Boolean,
    enabled: Boolean,
    picker: PrivateEvidencePicker?,
    upload: suspend (CommunityReportEvidenceUploadRequest) -> Unit,
    read: suspend (CommunityReportEvidence) -> PrivateReportEvidenceContent,
) {
    if (evidence.isEmpty() && !allowUpload) return
    key(caseId) { EvidenceControls(evidence, allowUpload, enabled, picker, upload, read) }
}

@Composable
private fun EvidenceControls(
    evidence: List<CommunityReportEvidence>,
    allowUpload: Boolean,
    enabled: Boolean,
    picker: PrivateEvidencePicker?,
    upload: suspend (CommunityReportEvidenceUploadRequest) -> Unit,
    read: suspend (CommunityReportEvidence) -> PrivateReportEvidenceContent,
) {
    val scope = rememberCoroutineScope()
    val selection = picker?.selection
    var working by remember { mutableStateOf(false) }
    val busy = working || selection?.loading == true
    val choosing = selection?.choosing == true
    var notice by remember { mutableStateOf<Int?>(null) }
    var preview by remember { mutableStateOf<EvidencePreview?>(null) }
    val shown = preview
    DisposableEffect(shown) {
        onDispose { shown?.content?.close() }
    }
    SettingsGroup(stringResource(R.string.evidence_title)) {
        if (evidence.isNotEmpty()) {
            RowsCard {
                evidence.forEachIndexed { index, item ->
                    SettingsRow(
                        divided = index != 0,
                        enabled = enabled && !busy && !choosing,
                        onClick = {
                            working = true
                            notice = null
                            scope.launch {
                                try {
                                    preview = EvidencePreview(item.fileName, read(item))
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (_: Exception) {
                                    notice = R.string.evidence_read_failed
                                } finally {
                                    working = false
                                }
                            }
                        },
                    ) {
                        RowText(item.fileName, null)
                        RowChevron()
                    }
                }
            }
        }
        if (allowUpload && picker != null) {
            val activeSelection = picker.selection
            val draft = activeSelection.draft
            if (draft == null) {
                FooterButton(stringResource(R.string.evidence_choose), enabled && !busy && !choosing, {
                    notice = null
                    picker.launch()
                })
            } else {
                MessageStatus(draft.fileName)
                Row(horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3))) {
                    SettingsAction(stringResource(R.string.dialog_cancel), enabled && !busy, {
                        activeSelection.clearDraft()
                        notice = null
                    })
                    FooterButton(
                        stringResource(if (notice == R.string.evidence_upload_uncertain) R.string.retry else R.string.evidence_upload),
                        enabled && !busy,
                        {
                            working = true
                            notice = null
                            scope.launch {
                                try {
                                    upload(draft)
                                    activeSelection.clearDraft()
                                    notice = R.string.evidence_received
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: Exception) {
                                    val status = (failure as? PublicApiFailure)?.status
                                    val uncertain = status == null || status == 408 || status in listOf(409, 429) || status >= 500
                                    notice = if (uncertain) R.string.evidence_upload_uncertain else R.string.evidence_upload_failed
                                } finally {
                                    working = false
                                }
                            }
                        },
                    )
                }
            }
        }
        if (busy) MessageStatus(stringResource(R.string.loading))
        if (selection?.failed == true) MessageStatus(stringResource(R.string.evidence_select_failed))
        notice?.let { MessageStatus(stringResource(it)) }
    }
    if (shown != null) EvidenceDialog(shown) { preview = null }
}

@Composable
private fun EvidenceDialog(preview: EvidencePreview, close: () -> Unit) {
    val directory = LocalContext.current.cacheDir
    var index by remember(preview) { mutableStateOf(0) }
    var page by remember(preview) { mutableStateOf<EvidencePage?>(null) }
    var failed by remember(preview) { mutableStateOf(false) }
    LaunchedEffect(preview, index) {
        page = null
        failed = false
        try {
            page = renderPrivateEvidence(directory, preview.content, index)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    val spacing = ArtVennDesign.spacing
    Dialog(onDismissRequest = close, properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 680.dp)
                .background(ArtVennDesign.colors.getValue("background-surface"))
                .verticalScroll(rememberScrollState()).padding(spacing.getValue(4)),
            verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
        ) {
            MessageStatus(preview.name)
            val ready = page
            when {
                ready != null -> {
                    Image(ready.bitmap.asImageBitmap(), preview.name, Modifier.fillMaxWidth().heightIn(max = 450.dp))
                    if (ready.pageCount > 1) {
                        MessageStatus(stringResource(R.string.evidence_page, index + 1, ready.pageCount))
                        Row(horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
                            SettingsAction(stringResource(R.string.evidence_prev_page), index > 0, { index-- })
                            SettingsAction(stringResource(R.string.evidence_next_page), index < ready.pageCount - 1, { index++ })
                        }
                    }
                }
                failed -> MessageStatus(stringResource(R.string.evidence_read_failed))
                else -> MessageStatus(stringResource(R.string.loading))
            }
            SettingsAction(stringResource(R.string.evidence_close), true, close)
        }
    }
}
