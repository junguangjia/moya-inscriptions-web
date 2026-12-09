package com.artvenn.app.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.messages.LocalMessageSources
import com.artvenn.app.messages.MessageActor
import com.artvenn.app.messages.messageActor
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect

internal data class InboxBadgeCount(val activity: Long = 0, val conversations: Long = 0) {
    val total: Long get() = activity + conversations
}

/** Only the visible shell or the message panel owns a live notification subscription. */
@Composable
internal fun rememberInboxBadge(identity: IdentityState?, exposed: Boolean): InboxBadgeCount {
    val handle = LocalMessageSources.current
    val actor = identity?.messageActor()
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    var count by remember(handle, actor) { mutableStateOf(InboxBadgeCount()) }
    val active = exposed && lifecycle.isAtLeast(Lifecycle.State.STARTED)
    LaunchedEffect(handle, actor, active) {
        if (!active || handle == null || actor == null) return@LaunchedEffect
        withFrameNanos { }
        val sources = handle.value
        suspend fun refresh(reader: MessageActor) = coroutineScope {
            val activity = async { readUnread { sources.notificationUnread(reader).total } }
            val messages = async { readUnread { sources.directUnread(reader) } }
            val nextActivity = activity.await()
            val nextMessages = messages.await()
            if (sources.identity.value.messageActor() == reader) {
                count = InboxBadgeCount(nextActivity ?: count.activity, nextMessages ?: count.conversations)
            }
        }
        refresh(actor)
        try {
            sources.notificationSignals(actor).collect { refresh(actor) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The next ingress or foreground visit will refresh the counts.
        }
    }
    return count
}

private suspend fun readUnread(read: suspend () -> Long): Long? = try {
    read()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

@Composable
internal fun InboxBadge(count: Long) {
    val colors = ArtVennDesign.colors
    Box(
        Modifier.clearAndSetSemantics { }.defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
            .background(colors.getValue("seal-red"), CircleShape)
            .padding(horizontal = ArtVennDesign.spacing.getValue(1)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 99) "99+" else count.toString(),
            color = colors.getValue("paper-light"),
            style = ArtVennDesign.type("caption").copy(fontWeight = FontWeight.SemiBold),
        )
    }
}
