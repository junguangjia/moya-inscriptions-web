package com.artvenn.app.messages

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.shell.DiscussionJump
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.SupportDestination
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennHeaderIconButton
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.model.DirectConversation
import com.artvenn.model.DirectMessageSendRefusal
import com.artvenn.model.DiscussionTargetType
import com.artvenn.model.NotificationFilter
import com.artvenn.model.NotificationItem
import com.artvenn.model.NotificationReason
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

@Composable
internal fun MessageCenterLayer(layer: ShellLayer.Messages, top: Boolean, onAction: (ShellAction) -> Unit) {
    val source = LocalMessageSources.current
    val close = { onAction(ShellAction.CloseLayer(layer.identity)) }
    if (source == null) {
        Column {
            MessageHeader(stringResource(R.string.messages_title), close)
            MessageStatus(stringResource(R.string.messages_unavailable))
        }
        return
    }

    val model: MessageCenterModel = viewModel(factory = remember(source) {
        viewModelFactory { initializer { MessageCenterModel(source.value) } }
    })
    val shown by model.state.collectAsStateWithLifecycle()
    val liveIdentity by model.identity.collectAsStateWithLifecycle()
    val state = shown
    val actor = state.actor?.takeIf { it == liveIdentity.messageActor() }
    val target = state.target
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val lifecycleState by lifecycle.currentStateFlow.collectAsStateWithLifecycle()
    val active = top && lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    DisposableEffect(model, active) {
        model.setActive(active)
        onDispose { model.setActive(false) }
    }
    LaunchedEffect(active, actor, layer.recipientId) {
        if (active && actor != null && layer.recipientId != null) {
            model.enterRecipient(actor, layer.recipientId, layer.recipientName.orEmpty())
        }
    }
    val back = {
        if (target != null && actor != null) model.closeConversation(actor, target)
        else close()
    }
    BackHandler(enabled = top && target != null && actor != null, onBack = back)
    Column(Modifier.fillMaxSize().imePadding()) {
        MessageHeader(target?.name?.takeIf { actor != null && it.isNotBlank() } ?: stringResource(R.string.messages_title), back)
        when {
            liveIdentity.accountId == null -> FooterButton(
                text = stringResource(R.string.messages_sign_in),
                enabled = true,
                onClick = { onAction(ShellAction.OpenSignIn()) },
                modifier = Modifier.padding(ArtVennDesign.spacing.getValue(4)),
            )
            actor == null -> MessageStatus(stringResource(R.string.command_unconfirmed))
            else -> key(actor) {
                val activityList = rememberLazyListState()
                val conversationList = rememberLazyListState()
                if (target == null) {
                    MessageSections(
                        state.section, onSelect = { model.changeSection(actor, it) },
                        onOwnComments = { onAction(ShellAction.OpenSupport(SupportDestination.OWN_COMMENTS)) },
                    )
                    if (state.section == MessageSection.ACTIVITY) {
                        FooterButton(stringResource(R.string.support_notices), !state.changing,
                            { onAction(ShellAction.OpenSupport(com.artvenn.app.shell.SupportDestination.CASES)) })
                        ActivityInbox(
                            state = state,
                            list = activityList,
                            model = model,
                            actor = actor,
                            open = { item ->
                                val destination = item.target
                                if (item.available && destination != null) {
                                    val jump = item.commentId?.let { id ->
                                        DiscussionJump(id, actor.accountId, actor.revision, item.observation)
                                    }
                                    onAction(ShellAction.OpenNotificationTarget(destination, jump))
                                }
                            },
                        )
                    } else {
                        ConversationInbox(state, conversationList, model, actor)
                    }
                } else {
                    ConversationPane(state, target, model, actor)
                }
            }
        }
    }
}

@Composable
internal fun MessageHeader(title: String, back: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(3)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArtVennHeaderIconButton(
            icon = ArtVennIcons.Back,
            contentDescription = stringResource(R.string.messages_back),
            onClick = back,
        )
        Text(
            title,
            modifier = Modifier.padding(start = ArtVennDesign.spacing.getValue(2)).semantics { heading() },
            style = ArtVennDesign.type("card-title"),
            color = ArtVennDesign.colors.getValue("text-primary"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MessageSections(selected: MessageSection, onSelect: (MessageSection) -> Unit, onOwnComments: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = ArtVennDesign.spacing.getValue(4))) {
        MessageTab(stringResource(R.string.messages_activity), selected == MessageSection.ACTIVITY,
            { onSelect(MessageSection.ACTIVITY) }, Modifier.weight(1f))
        MessageTab(stringResource(R.string.messages_direct), selected == MessageSection.DIRECT,
            { onSelect(MessageSection.DIRECT) }, Modifier.weight(1f))
        MessageTab(stringResource(R.string.own_comments_title), false, onOwnComments, Modifier.weight(1f))
    }
}

@Composable
internal fun MessageTab(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.heightIn(min = 48.dp).selectable(selected, role = Role.Tab, onClick = onClick)
            .background(
                ArtVennDesign.colors.getValue(if (selected) "background-muted" else "background-page"),
                RoundedCornerShape(ArtVennDesign.radii.getValue("lg")),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ArtVennDesign.type("body-small"), color = ArtVennDesign.colors.getValue("text-primary"))
    }
}

@Composable
private fun ActivityInbox(
    state: MessageCenterState,
    list: LazyListState,
    model: MessageCenterModel,
    actor: MessageActor,
    open: (NotificationItem) -> Unit,
) {
    val spacing = ArtVennDesign.spacing
    val labels = listOf(R.string.messages_all, R.string.messages_likes, R.string.messages_comments, R.string.messages_mentions)
    Column(Modifier.fillMaxSize().testTag("messages-activity")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = spacing.getValue(4))) {
            NotificationFilter.entries.forEachIndexed { i, filter ->
                MessageTab(stringResource(labels[i]), state.filter == filter,
                    { model.selectFilter(actor, filter) }, Modifier.weight(1f))
            }
        }
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(spacing.getValue(4)),
            verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
        ) {
            val rows = state.notifications
            val observation = state.observation
            if (rows.orEmpty().any(NotificationItem::unread) && observation != null) item("mark") {
                FooterButton(stringResource(R.string.messages_mark_read), !state.changing, { model.markNotifications(actor, observation) })
            }
            items(rows.orEmpty(), key = NotificationItem::id) { item ->
                val target = item.target
                val reachable = item.available && (target?.type == DiscussionTargetType.CATALOG || target?.type == DiscussionTargetType.WORK)
                MessageRow(
                    title = item.actors.firstOrNull()?.displayName.orEmpty(),
                    detail = item.text.ifBlank { reasonLabel(item.reason) },
                    timestamp = item.createdAt,
                    unread = item.unread,
                    onClick = if (reachable) ({ open(item) }) else null,
                )
            }
            if (rows?.isEmpty() == true && !state.loading && state.issue == null) {
                item("empty") { MessageStatus(stringResource(R.string.messages_empty)) }
            }
            item("controls") { MessagePageControl(state, actor, model, state.notificationCursor != null) }
        }
    }
}

@Composable
private fun ConversationInbox(
    state: MessageCenterState,
    list: LazyListState,
    model: MessageCenterModel,
    actor: MessageActor,
) {
    val spacing = ArtVennDesign.spacing
    LazyColumn(
        state = list,
        modifier = Modifier.fillMaxSize().testTag("direct-conversation-list"),
        contentPadding = PaddingValues(spacing.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
    ) {
        state.hiddenUndo?.let { id ->
            item("undo") {
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)), verticalAlignment = Alignment.CenterVertically) {
                    MessageStatus(stringResource(R.string.messages_hidden))
                    FooterButton(stringResource(R.string.messages_undo), !state.changing,
                        { model.updateConversation(actor, id, ConversationAction.RESTORE) })
                }
            }
        }
        items(state.conversations.orEmpty(), key = DirectConversation::id) { entry ->
            val last = entry.lastMessage
            val preview = when {
                last?.removed == true -> stringResource(R.string.messages_removed)
                last?.text != null -> last.text.orEmpty()
                else -> ""
            }
            MessageRow(
                title = entry.participant.displayName,
                detail = preview,
                timestamp = last?.createdAt,
                unread = entry.unreadCount > 0 && !entry.muted,
                onClick = { model.openConversation(actor, entry) },
            )
        }
        if (state.conversations?.isEmpty() == true && !state.loading && state.issue == null) {
            item("empty") { MessageStatus(stringResource(R.string.messages_no_conversations)) }
        }
        item("controls") { MessagePageControl(state, actor, model, state.conversationCursor != null) }
    }
}

@Composable
private fun ConversationPane(
    state: MessageCenterState,
    target: ConversationTarget,
    model: MessageCenterModel,
    actor: MessageActor,
) {
    val spacing = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    val peer = state.conversation
    val history = state.history
    val newest = history.orEmpty().maxOfOrNull { it.sequence }
    LaunchedEffect(actor, target, newest, peer?.readSequence) {
        if (newest != null && peer != null) model.markConversation(actor, target, newest)
    }
    Column(Modifier.fillMaxSize().testTag("direct-conversation")) {
        if (peer != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = spacing.getValue(4)),
                horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
            ) {
                FooterButton(
                    stringResource(if (peer.muted) R.string.messages_unmute else R.string.messages_mute),
                    !state.changing && !state.pendingSend,
                    { model.updateConversation(actor, peer.id, if (peer.muted) ConversationAction.UNMUTE else ConversationAction.MUTE) },
                )
                FooterButton(stringResource(R.string.messages_hide), !state.changing && !state.pendingSend,
                    { model.updateConversation(actor, peer.id, ConversationAction.HIDE) })
            }
        }
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            reverseLayout = true,
            contentPadding = PaddingValues(spacing.getValue(4)),
            verticalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
        ) {
            items(history.orEmpty(), key = { it.id }) { message ->
                val own = message.senderId == actor.accountId
                Box(Modifier.fillMaxWidth(), contentAlignment = if (own) Alignment.CenterEnd else Alignment.CenterStart) {
                    Column(
                        Modifier.fillMaxWidth(.83f).background(
                            colors.getValue(if (own) "background-muted" else "background-surface"),
                            RoundedCornerShape(ArtVennDesign.radii.getValue("lg")),
                        ).padding(spacing.getValue(3)),
                    ) {
                        Text(
                            if (message.removed) stringResource(R.string.messages_removed) else message.text.orEmpty(),
                            style = ArtVennDesign.type("body"), color = colors.getValue("text-primary"),
                        )
                        messageTime(message.createdAt)?.let {
                            Text(it, style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
                        }
                    }
                }
            }
            item("controls") { MessagePageControl(state, actor, model, state.nextBefore != null) }
            if (history?.isEmpty() == true && !state.loading && state.issue == null) {
                item("empty") {
                    MessageStatus(stringResource(if (target.conversationId == null) R.string.messages_first_message else R.string.messages_no_history))
                }
            }
        }
        if (state.canCompose()) {
            MessageComposer(state, actor, target, model)
        } else if (peer != null) {
            val reason = if (peer.sendRefusal == DirectMessageSendRefusal.REQUEST_PENDING) {
                R.string.messages_waiting
            } else {
                R.string.messages_cannot_send
            }
            Box(Modifier.padding(spacing.getValue(4))) { MessageStatus(stringResource(reason)) }
        }
    }
}

@Composable
private fun MessageComposer(state: MessageCenterState, actor: MessageActor, target: ConversationTarget, model: MessageCenterModel) {
    val spacing = ArtVennDesign.spacing
    val revision = state.draftRevision
    val field = remember(actor, target, revision) { TextFieldState(initialText = state.draft) }
    LaunchedEffect(actor, target, revision, field) {
        snapshotFlow { field.text.toString() }.collect { model.edit(actor, target, revision, it) }
    }
    Row(
        Modifier.fillMaxWidth().padding(spacing.getValue(4)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
    ) {
        PrivateCommunityTextField(
            field = field,
            label = stringResource(R.string.messages_draft),
            maximum = MESSAGE_TEXT_LIMIT,
            codePoints = true,
            enabled = !state.changing && !state.pendingSend,
            modifier = Modifier.weight(1f).testTag("direct-message-draft"),
        )
        FooterButton(
            stringResource(if (state.pendingSend && !state.changing) R.string.retry else R.string.messages_send),
            enabled = !state.changing && (state.pendingSend || field.text.isNotBlank()),
            onClick = {
                model.edit(actor, target, revision, field.text.toString())
                model.send(actor, target, revision)
            },
            modifier = Modifier.testTag("direct-message-send"),
        )
    }
}

@Composable
private fun MessagePageControl(state: MessageCenterState, actor: MessageActor, model: MessageCenterModel, more: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2))) {
        if (state.loading) {
            MessageStatus(stringResource(R.string.loading))
        } else {
            val message = when (state.issue) {
                MessageIssue.LOAD -> R.string.messages_load_error
                MessageIssue.ACCESS -> R.string.messages_unavailable
                MessageIssue.SEND -> R.string.messages_send_error
                MessageIssue.UNKNOWN_SEND -> R.string.messages_send_unknown
                MessageIssue.UPDATE -> R.string.messages_update_error
                null -> null
            }
            if (message != null) MessageStatus(stringResource(message))
            if (state.issue == MessageIssue.LOAD || state.issue == MessageIssue.ACCESS) {
                FooterButton(stringResource(R.string.retry), !state.changing, { model.retry(actor) })
            } else if (more) {
                FooterButton(stringResource(R.string.messages_more), !state.changing, { model.loadMore(actor) })
            }
        }
    }
}

@Composable
private fun MessageRow(title: String, detail: String, timestamp: String?, unread: Boolean, onClick: (() -> Unit)?) {
    val colors = ArtVennDesign.colors
    val modifier = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Column(
        modifier.fillMaxWidth().heightIn(min = 48.dp)
            .background(colors.getValue(if (unread) "background-muted" else "background-surface"),
                RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
            .padding(ArtVennDesign.spacing.getValue(3)),
    ) {
        if (title.isNotBlank()) Text(title, style = ArtVennDesign.type("body"), color = colors.getValue("text-primary"))
        if (detail.isNotBlank()) Text(detail, style = ArtVennDesign.type("body-small"),
            color = colors.getValue("text-secondary"), maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (unread) Text(stringResource(R.string.messages_unread), style = ArtVennDesign.type("body-small"),
            color = colors.getValue("seal-red"))
        timestamp?.let(::messageTime)?.let {
            Text(it, style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
        }
    }
}

@Composable
internal fun MessageStatus(text: String) {
    Text(
        text,
        modifier = Modifier.padding(ArtVennDesign.spacing.getValue(3)).semantics { liveRegion = LiveRegionMode.Polite },
        style = ArtVennDesign.type("body-small"),
        color = ArtVennDesign.colors.getValue("text-secondary"),
    )
}

@Composable
private fun reasonLabel(reason: NotificationReason): String = stringResource(when (reason) {
    NotificationReason.LIKE -> R.string.messages_likes
    NotificationReason.COMMENT -> R.string.messages_comments
    NotificationReason.REPLY -> R.string.messages_reply
    NotificationReason.MENTION -> R.string.messages_mentions
    NotificationReason.UNKNOWN -> R.string.messages_activity
})

private fun messageTime(value: String): String? =
    runCatching { OffsetDateTime.parse(value).format(DateTimeFormatter.ofPattern("MM-dd HH:mm")) }.getOrNull()
