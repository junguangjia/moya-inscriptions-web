package com.artvenn.app.publishing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennToast
import kotlinx.coroutines.delay

internal class QueuedPublication(val model: PublishingModel, val actor: PublishingActor)

@Composable
internal fun QueuedPublicationStatus(
    queue: QueuedPublication,
    visible: Boolean,
    editorOpen: Boolean,
    onOpen: () -> Unit,
    onFinished: () -> Unit,
) {
    val state by queue.model.state.collectAsStateWithLifecycle()
    val identity by queue.model.identity.collectAsStateWithLifecycle()
    val sameLogin = identity.accountId == queue.actor.id && identity.revision == queue.actor.revision
    val current = identity.publishingActor() == queue.actor && state.actor == queue.actor
    val message = when {
        !current -> null
        state.queued -> R.string.publishing_queue_browsing
        state.receipt != null -> R.string.publishing_receipt_confirmed
        else -> state.notice?.message
    }
    // Neither temporary edits nor a failed disk write are recoverable from storage.
    // Reattach the exact failed session instead of reloading an older draft.
    val waitingForEditor = current && state.journal != null && !editorOpen
    LaunchedEffect(queue, sameLogin, current, state.queued, visible, message, waitingForEditor) {
        // Hide during revalidation, but keep the only copy of a failed draft until
        // this login is confirmed or actually changes.
        if (sameLogin && !current) return@LaunchedEffect
        if (!sameLogin || (!state.queued && !waitingForEditor)) {
            if (visible && message != null) delay(4_200)
            onFinished()
        }
    }
    if (visible && message != null) {
        Box(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 88.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            ArtVennToast(
                stringResource(message),
                actionLabel = stringResource(R.string.publishing_title),
                onAction = onOpen,
            )
        }
    }
}

@Composable
internal fun QueuedPublicationScreen(state: PublishingViewState, model: PublishingModel, onClose: () -> Unit) {
    val actor = state.actor ?: return
    val transfer by model.transfer.collectAsStateWithLifecycle()
    val space = ArtVennDesign.spacing
    PublishingPhoneFrame(
        title = stringResource(R.string.publishing_title),
        backLabel = stringResource(R.string.publishing_back),
        onBack = onClose,
        modifier = Modifier.testTag("publishing-queued"),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(space.getValue(5)),
            verticalArrangement = Arrangement.spacedBy(space.getValue(4)),
        ) {
            PublishingCaption(state.journal?.content?.title.orEmpty())
            PublishingCaption(stringResource(R.string.publishing_queue_browsing))
            val active = transfer?.takeIf { it.actor == actor }
            if (active == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                PublishingCaption(stringResource(R.string.publishing_web_media_count, active.current, active.total))
                LinearProgressIndicator(
                    progress = { (active.bytesSent.toFloat() / active.length).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            PublishingPhoneAction(stringResource(R.string.publishing_queue_continue), onClose,
                Modifier.fillMaxWidth(), style = PublishingActionStyle.SEAL)
            PublishingPhoneAction(stringResource(R.string.publishing_queue_cancel), { model.cancelQueuedPublication(actor) },
                Modifier.fillMaxWidth(), enabled = !state.busy)
        }
    }
}
