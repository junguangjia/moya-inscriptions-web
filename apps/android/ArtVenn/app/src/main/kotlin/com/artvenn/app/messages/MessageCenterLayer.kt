package com.artvenn.app.messages

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import com.artvenn.app.R
import com.artvenn.app.settings.SettingsConfirmDialog
import com.artvenn.app.data.ListSlot
import com.artvenn.app.data.recentList
import com.artvenn.app.authors.StudioPlaque
import com.artvenn.app.discussion.LocalDiscussionSources
import com.artvenn.app.discussion.OwnCommentsContent
import com.artvenn.app.media.ProfileImages
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.ArtVennSettingsIcons
import com.artvenn.model.DirectConversation
import com.artvenn.model.DirectMessageSendRefusal
import com.artvenn.model.NotificationItem
import com.artvenn.model.NotificationReason
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun MessageCenterLayer(layer: ShellLayer.Messages, top: Boolean, onAction: (ShellAction) -> Unit) {
    val close = { onAction(ShellAction.CloseLayer(layer.identity)) }
    val source = LocalMessageSources.current
    if (source == null) {
        Column(Modifier.fillMaxSize()) {
            MessageHeader(stringResource(R.string.messages_title), close)
            MessageStatus(stringResource(R.string.messages_unavailable))
        }
        return
    }
    val model: MessageCenterModel = viewModel(key = layer.recipientId?.let { "direct:$it" }, factory = remember(source, layer.recipientId) {
        viewModelFactory {
            initializer {
                MessageCenterModel(source.value).apply {
                    layer.recipientId?.let { startWithRecipient(it, layer.recipientName.orEmpty()) }
                }
            }
        }
    })
    val state by model.state.collectAsStateWithLifecycle()
    val liveIdentity by model.identity.collectAsStateWithLifecycle()
    val actor = state.actor?.takeIf { it == liveIdentity.messageActor() && model.mayDisplay(state) }
    val target = state.target
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LifecycleStartEffect(model, top) {
        model.setActive(top)
        onStopOrDispose {
            if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) model.onBackground()
            else if (top) model.setActive(false)
        }
    }
    val local = top && model.mayDisplaySaved(state)
    val back: () -> Unit = {
        when {
            actor == null && local && target != null -> model.openSaved(null)
            actor != null && target != null && layer.recipientId != null -> {
                if (!state.changing && (!state.pendingSend || source.value.archive != null)) model.closeAfterSaving(close)
            }
            actor != null && target != null -> model.closeConversation(actor, target)
            actor != null && state.section != MessageSection.DIRECT -> model.changeSection(actor, MessageSection.DIRECT)
            else -> close()
        }
    }
    BackHandler(enabled = top && (actor != null || local) && (target != null || state.section != MessageSection.DIRECT), onBack = back)
    if (top && state.unsavedExit && target != null) {
        SettingsConfirmDialog(
            text = stringResource(R.string.discussion_draft_leave),
            onDismiss = { model.leaveUnsaved(false) },
            // The same close Back would have used: the layer for a direct entry, else the conversation.
            onConfirm = { model.leaveUnsaved(true, close.takeIf { layer.recipientId != null }) },
        )
    }
    Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            val participant = (state.conversation ?: state.opening?.row)?.participant
            val openProfile = { id: String -> onAction(ShellAction.OpenProfile(id)) }
            val title = (participant?.displayName ?: target?.name)?.takeIf { (actor != null || local) && it.isNotBlank() }
                ?: stringResource(state.section.title)
            val participantId = if (actor != null && target != null) {
                participant?.id?.takeIf { participant.available } ?: target.recipientId.takeIf { participant == null && target.conversationId == null }
            } else null
            MessageHeader(title, back, titleContent = participantId?.let { id ->
                {
                    Row(
                        Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { openProfile(id) },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(3)),
                    ) {
                        // Reuse the 48 dp inbox rendition in the 32 dp header across the transition.
                        CommunityPersonAvatar(title, id, compact = true,
                            renditionSize = if (target?.conversationId != null) 48.dp else 32.dp)
                        Column {
                            MessageTitle(title)
                            StudioPlaque(participant?.studioName)
                        }
                    }
                }
            })
            when {
                liveIdentity.accountId == null -> MessageAction(
                    stringResource(R.string.messages_sign_in), enabled = top,
                    onClick = { onAction(ShellAction.OpenSignIn()) },
                )
                actor == null && local -> SavedMessages(state, model)
                actor == null -> MessageStatus(stringResource(R.string.command_unconfirmed))
                else -> key(actor) {
                    if (local && (state.issue == MessageIssue.LOAD || state.history != null)) {
                        MessageStatus(stringResource(R.string.local_messages_offline))
                    }
                    val conversationList = rememberLazyListState()
                    val reactions = rememberLazyListState()
                    val comments = rememberLazyListState()
                    val mentions = rememberLazyListState()
                    when {
                        target != null -> ConversationPane(state, target, model, actor)
                        state.section == MessageSection.DIRECT -> ConversationInbox(state, conversationList, model, actor, openProfile)
                        state.section == MessageSection.FOLLOWERS -> FollowersPane(state, model, actor, openProfile)
                        else -> {
                            if (state.section == MessageSection.COMMENTS) {
                                CommentTabs(state.commentTab) { model.selectCommentTab(actor, it) }
                            }
                            if (state.section == MessageSection.COMMENTS && state.commentTab == MessageCommentTab.SENT) {
                                OwnCommentsContent(top, onAction, fromMessages = true)
                            } else {
                                val list = if (state.section == MessageSection.REACTIONS) reactions
                                    else if (state.commentTab == MessageCommentTab.MENTIONS) mentions else comments
                                ActivityInbox(state, list, model, actor, openProfile, onAction)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The Web AuthorDialog top bar has equal side columns and a centered editorial title. */
@Composable
internal fun MessageHeader(
    title: String,
    back: () -> Unit,
    titleContent: (@Composable () -> Unit)? = null,
) {
    val colors = ArtVennDesign.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).background(colors.getValue("background-page"))
            .padding(horizontal = ArtVennDesign.spacing.getValue(4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clickable(role = Role.Button, onClick = back), contentAlignment = Alignment.Center) {
            Icon(ArtVennIcons.Back, stringResource(R.string.messages_back), Modifier.size(24.dp), colors.getValue("text-primary"))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (titleContent == null) MessageTitle(title) else titleContent()
        }
        Spacer(Modifier.size(48.dp))
    }
    MessageRule()
}

@Composable
private fun MessageTitle(title: String) {
    Text(title, Modifier.semantics { heading() }, style = ArtVennDesign.type("section-title", editorial = true),
        color = ArtVennDesign.colors.getValue("text-primary"), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

private val MessageSection.title: Int
    get() = when (this) {
        MessageSection.DIRECT -> R.string.messages_title
        MessageSection.FOLLOWERS -> R.string.messages_followers
        MessageSection.REACTIONS -> R.string.messages_likes
        MessageSection.COMMENTS -> R.string.messages_comments
    }

@Composable
private fun MessageRule(modifier: Modifier = Modifier) =
    HorizontalDivider(modifier, color = ArtVennDesign.colors.getValue("border-subtle"))

@Composable
private fun CategoryButtons(state: MessageCenterState, onSelect: (MessageSection) -> Unit) {
    val colors = ArtVennDesign.colors
    val gap = ArtVennDesign.spacing
    Row(Modifier.fillMaxWidth().padding(horizontal = gap.getValue(5), vertical = gap.getValue(4))) {
        CategoryButton(R.string.messages_followers, ArtVennSettingsIcons.UsersRound,
            colors.getValue("info"), colors.getValue("info").copy(alpha = .13f).compositeOver(colors.getValue("background-surface")),
            count = 0, modifier = Modifier.weight(1f)) { onSelect(MessageSection.FOLLOWERS) }
        CategoryButton(R.string.messages_likes, ArtVennIcons.PostLike, colors.getValue("seal-red"),
            colors.getValue("seal-red-muted"), count = state.unread?.likes ?: 0L,
            modifier = Modifier.weight(1f)) { onSelect(MessageSection.REACTIONS) }
        CategoryButton(R.string.messages_comments, ArtVennIcons.Discussion, colors.getValue("success"),
            colors.getValue("success").copy(alpha = .13f).compositeOver(colors.getValue("background-surface")),
            count = (state.unread?.comments ?: 0L) + (state.unread?.mentions ?: 0L),
            modifier = Modifier.weight(1f)) { onSelect(MessageSection.COMMENTS) }
    }
}

@Composable
private fun CategoryButton(
    title: Int,
    icon: ImageVector,
    foreground: Color,
    background: Color,
    count: Long,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val label = stringResource(title)
    val ink = ArtVennDesign.colors
    Column(
        modifier.clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(2)),
    ) {
        Box {
            Box(Modifier.size(44.dp).background(background, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(24.dp), tint = foreground)
            }
            UnreadBadge(count, Modifier.align(Alignment.TopEnd).graphicsLayer {
                translationX = 4.dp.toPx()
                translationY = -4.dp.toPx()
            })
        }
        Text(label, style = ArtVennDesign.type("button"), color = ink.getValue("text-primary"))
    }
}

@Composable
private fun CommentTabs(selected: MessageCommentTab, select: (MessageCommentTab) -> Unit) {
    val gap = ArtVennDesign.spacing
    Row(Modifier.fillMaxWidth().padding(horizontal = gap.getValue(5)), horizontalArrangement = Arrangement.spacedBy(gap.getValue(2))) {
        for (tab in MessageCommentTab.entries) {
            val title = when (tab) {
                MessageCommentTab.RECEIVED -> R.string.messages_comments_received
                MessageCommentTab.SENT -> R.string.messages_comments_sent
                MessageCommentTab.MENTIONS -> R.string.messages_comments_mention_me
            }
            MessageTab(stringResource(title), selected == tab, { select(tab) }, Modifier.weight(1f))
        }
    }
}

@Composable
internal fun MessageTab(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        modifier.heightIn(min = 48.dp).clip(shape).background(palette.getValue(
            if (selected) "seal-red-muted" else "background-page",
        )).selectable(selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ArtVennDesign.type("body-small"),
            color = palette.getValue(if (selected) "seal-red" else "text-secondary"))
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ActivityInbox(
    state: MessageCenterState,
    list: LazyListState,
    model: MessageCenterModel,
    actor: MessageActor,
    openProfile: (String) -> Unit,
    open: (ShellAction.OpenNotificationTarget) -> Unit,
) {
    val discussions = LocalDiscussionSources.current
    val preview = recentList(ListSlot.activity(state.filter),
        state.notifications == null && state.loading && state.issue == null && state.actor == actor)
    val gap = ArtVennDesign.spacing
    PullToRefreshBox(
        isRefreshing = state.loading && state.notifications != null && state.notificationCursor == null,
        onRefresh = { model.refresh(actor) },
        modifier = Modifier.fillMaxSize().testTag("messages-activity"),
    ) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = gap.getValue(5))) {
            val rows = state.notifications
            // Presentation only. Do not synthesize a read observation or a clickable target.
            items(preview?.activity.orEmpty()) { line ->
                Column(Modifier.fillMaxWidth().padding(vertical = gap.getValue(4))) {
                    Text(line.name, style = ArtVennDesign.type("body"))
                    Text(line.text.ifBlank { reasonLabel(line.reason) },
                        style = ArtVennDesign.type("body-small"), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                MessageRule()
            }
            items(rows.orEmpty(), key = NotificationItem::id) { item ->
                if (item.canOpenActivity()) {
                    ActivityRow(
                        item,
                        openProfile = { id -> if (model.currentRow(actor, item)) openProfile(id) },
                        open = { model.openActivity(actor, item, discussions, open) },
                    )
                    MessageRule(Modifier.padding(start = 60.dp))
                } else {
                    MessageStatus(stringResource(R.string.activity_unavailable))
                    MessageRule()
                }
            }
            if (rows?.isEmpty() == true && !state.loading && state.issue == null) {
                item("empty") { InboxEmpty(stringResource(R.string.messages_empty)) }
            }
            if (state.categoryReadFailed) {
                item("retry-read") {
                    MessageStatus(stringResource(R.string.messages_category_read_failed))
                    MessageAction(stringResource(R.string.retry), !state.loading, { model.retryVisit(actor) })
                }
            }
            item("controls") { MessagePageControl(state, actor, model, state.notificationCursor != null) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActivityRow(item: NotificationItem, openProfile: (String) -> Unit, open: () -> Unit) {
    val colors = ArtVennDesign.colors
    val gap = ArtVennDesign.spacing
    val name = item.actors.firstOrNull()?.displayName ?: stringResource(R.string.activity_user)
    val profile = item.activityProfile()
    Row(
        Modifier.fillMaxWidth().padding(vertical = gap.getValue(4)),
        horizontalArrangement = Arrangement.spacedBy(gap.getValue(4)),
    ) {
        CommunityPersonAvatar(name, profile, modifier = Modifier.communityProfile(name, profile, openProfile))
        Column(
            Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = open),
            verticalArrangement = Arrangement.spacedBy(gap.getValue(2)),
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap.getValue(1))) {
                item.actors.forEachIndexed { index, actor ->
                    val separator = if (index == 0) "" else stringResource(R.string.activity_separator)
                    Text(separator + actor.displayName, style = ArtVennDesign.type("list-title"),
                        color = colors.getValue("text-primary"))
                    StudioPlaque(actor.studioName)
                }
                val count = item.activityCountLabel()
                if (count != null) Text(stringResource(count, item.actorCount), style = ArtVennDesign.type("list-title"),
                    color = colors.getValue("text-primary"))
                else if (item.actors.isEmpty()) Text(name, style = ArtVennDesign.type("list-title"), color = colors.getValue("text-primary"))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(gap.getValue(3))) {
                Text(reasonLabel(item.reason), style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
                messageTime(item.createdAt)?.let {
                    Text(it, style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"))
                }
            }
            if (item.text.isNotBlank()) Text(item.text, style = ArtVennDesign.type("body-small"), color = colors.getValue("text-primary"))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(gap.getValue(2))) {
                val link = if (item.commentId == null) R.string.activity_open else R.string.activity_open_comment
                Text(stringResource(link), style = ArtVennDesign.type("caption"), color = colors.getValue("text-secondary"))
                if (item.unread) {
                    val unread = stringResource(R.string.messages_unread)
                    Box(Modifier.size(gap.getValue(3)).background(colors.getValue("seal-red"), CircleShape)
                        .semantics { contentDescription = unread })
                }
            }
        }
    }
}

@Composable
private fun FollowersPane(
    state: MessageCenterState,
    model: MessageCenterModel,
    actor: MessageActor,
    openProfile: (String) -> Unit,
) {
    val gap = ArtVennDesign.spacing
    val page = state.followers
    val preview = recentList(ListSlot.FOLLOWERS,
        page == null && state.loading && state.issue == null && state.actor == actor)
    LazyColumn(Modifier.fillMaxSize().testTag("messages-followers"), contentPadding = PaddingValues(horizontal = gap.getValue(5))) {
        items(page?.items ?: preview?.people.orEmpty(), key = { it.id }) { person ->
            MessageIdentityRow(
                name = person.displayName,
                studio = person.studioName,
                preview = "@${person.handle}",
                timestamp = null,
                leading = { CommunityPersonAvatar(person.displayName, avatar = person.avatar?.let(ProfileImages::avatarThumb)) },
                trailing = { Icon(ArtVennSettingsIcons.ChevronRight, null, tint = ArtVennDesign.colors.getValue("text-tertiary")) },
                onClick = if (page == null) null else ({ openProfile(person.id) }),
            )
            MessageRule()
        }
        if (page?.items?.isEmpty() == true && !state.loading) item("empty") {
            InboxEmpty(stringResource(R.string.messages_no_followers))
        }
        item("controls") {
            MessagePageControl(state, actor, model, more = false)
            if (page != null && (page.page > 1 || page.page * page.pageSize < page.total)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MessageAction(stringResource(R.string.messages_previous_page), page.page > 1 && !state.loading,
                        { model.loadFollowerPage(actor, page.page - 1) })
                    MessageAction(stringResource(R.string.messages_next_page), page.page * page.pageSize < page.total && !state.loading,
                        { model.loadFollowerPage(actor, page.page + 1) })
                }
            }
        }
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ConversationInbox(
    state: MessageCenterState,
    list: LazyListState,
    model: MessageCenterModel,
    actor: MessageActor,
    openProfile: (String) -> Unit,
) {
    val gap = ArtVennDesign.spacing
    var expanded by remember(actor) { mutableStateOf<String?>(null) }
    PullToRefreshBox(
        isRefreshing = state.loading && state.conversations != null && state.conversationCursor == null,
        onRefresh = { model.refresh(actor) },
        modifier = Modifier.fillMaxSize().testTag("direct-conversation-list"),
    ) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
            item("categories") { CategoryButtons(state) { model.changeSection(actor, it) } }
            item("heading") {
                MessageRule()
                Text(stringResource(R.string.messages_direct), Modifier.padding(
                    horizontal = gap.getValue(6), vertical = gap.getValue(3)),
                    style = ArtVennDesign.type("body-small"), color = ArtVennDesign.colors.getValue("text-primary"))
            }
            state.hiddenUndo?.let { id ->
                item("undo") {
                    val colors = ArtVennDesign.colors
                    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = gap.getValue(5))
                            .background(colors.getValue("background-elevated"), shape)
                            .border(1.dp, colors.getValue("border-subtle"), shape).padding(horizontal = gap.getValue(4)),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MessageStatus(stringResource(R.string.messages_hidden))
                        MessageAction(stringResource(R.string.messages_undo), !state.changing,
                            { model.updateConversation(actor, id, ConversationAction.RESTORE) })
                    }
                }
            }
            items(state.conversations.orEmpty(), key = DirectConversation::id) { entry ->
                ConversationRow(entry, expanded == entry.id, !state.changing && state.savedGeneration == null, { open -> expanded = entry.id.takeIf { open } },
                    onMute = {
                        expanded = null
                        model.updateConversation(actor, entry.id, if (entry.muted) ConversationAction.UNMUTE else ConversationAction.MUTE)
                    },
                    onHide = { expanded = null; model.updateConversation(actor, entry.id, ConversationAction.HIDE) },
                    onProfile = { expanded = null; openProfile(entry.participant.id) },
                    onConversation = {
                        if (expanded != null) expanded = null else model.openConversation(actor, entry)
                    },
                )
            }
            if (state.conversations?.isEmpty() == true && !state.loading && state.issue == null) {
                item("empty") { InboxEmpty(stringResource(R.string.messages_no_conversations)) }
            }
            item("controls") { MessagePageControl(state, actor, model, state.conversationCursor != null) }
        }
    }
}

@Composable
private fun ConversationRow(
    entry: DirectConversation, expanded: Boolean, enabled: Boolean, expand: (Boolean) -> Unit,
    onMute: () -> Unit, onHide: () -> Unit, onProfile: () -> Unit, onConversation: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val gap = ArtVennDesign.spacing
    val width = with(LocalDensity.current) { 136.dp.toPx() }
    val deleteSnap = with(LocalDensity.current) { 72.dp.toPx() }
    val revealStart = with(LocalDensity.current) { 8.dp.toPx() }
    val revealRange = with(LocalDensity.current) { 52.dp.toPx() }
    var displacement by remember(entry.id) { mutableFloatStateOf(0f) }
    var settled by remember(entry.id, width) { mutableFloatStateOf(width) }
    var dragging by remember(entry.id) { mutableStateOf(false) }
    val actionsVisible by remember(entry.id) { derivedStateOf { displacement < 0f } }
    val reducedMotion = ArtVennDesign.reducedMotion
    LaunchedEffect(expanded, dragging, settled, reducedMotion) {
        if (dragging) return@LaunchedEffect
        val end = if (expanded) -settled else 0f
        if (reducedMotion) displacement = end else animate(displacement, end) { value, _ -> displacement = value }
    }
    val dragState = rememberDraggableState { delta -> displacement = (displacement + delta).coerceIn(-width, 0f) }
    val deleteLabel = stringResource(R.string.messages_hide)
    val muteLabel = stringResource(if (entry.muted) R.string.messages_unmute else R.string.messages_mute)
    Box(Modifier.fillMaxWidth().clipToBounds().semantics {
        if (enabled) customActions = listOf(
            CustomAccessibilityAction(muteLabel) { onMute(); true },
            CustomAccessibilityAction(deleteLabel) { onHide(); true },
        )
    }) {
        if (actionsVisible) {
            Row(
                Modifier.align(Alignment.CenterEnd).padding(horizontal = gap.getValue(4)),
                horizontalArrangement = Arrangement.spacedBy(gap.getValue(3)),
            ) {
                SwipeAction(
                    label = muteLabel, background = colors.getValue("info"),
                    enabled = enabled && expanded && !dragging && settled == width,
                    glyph = if (entry.muted) MessageActionGlyph.BELL else MessageActionGlyph.MUTED,
                    reveal = { ((-displacement - deleteSnap) / revealRange).coerceIn(0f, 1f) }, onClick = onMute,
                )
                SwipeAction(
                    label = deleteLabel, background = colors.getValue("error"),
                    enabled = enabled && expanded && !dragging && settled >= deleteSnap, glyph = MessageActionGlyph.DELETE,
                    reveal = { ((-displacement - revealStart) / revealRange).coerceIn(0f, 1f) }, onClick = onHide,
                )
            }
        }
        Column(
            Modifier.fillMaxWidth().graphicsLayer { translationX = displacement }
                .background(colors.getValue("background-page")).draggable(
                    dragState, Orientation.Horizontal, enabled = enabled,
                    onDragStarted = {
                        dragging = true
                        if (!expanded) expand(true)
                    },
                    onDragStopped = {
                        val released = -displacement
                        val next = when {
                            released < deleteSnap / 2f -> 0f
                            released < (deleteSnap + width) / 2f -> deleteSnap
                            else -> width
                        }
                        if (next > 0f) settled = next
                        expand(next > 0f)
                        dragging = false
                    },
                ).padding(horizontal = gap.getValue(6)),
        ) {
            val last = entry.lastMessage
            MessageIdentityRow(
                name = entry.participant.displayName,
                studio = entry.participant.studioName.takeIf { entry.participant.available },
                preview = if (last?.removed == true) stringResource(R.string.messages_removed) else last?.text.orEmpty(),
                timestamp = last?.createdAt,
                leading = {
                    val avatarModifier = if (entry.participant.available && enabled)
                        Modifier.clickable(role = Role.Button, onClick = onProfile).semantics {
                            contentDescription = entry.participant.displayName
                        }
                    else Modifier
                    CommunityPersonAvatar(entry.participant.displayName, entry.participant.id.takeIf { entry.participant.available }, modifier = avatarModifier)
                },
                trailing = {
                    if (entry.muted) ActionGlyph(MessageActionGlyph.MUTED, colors.getValue("text-tertiary"), Modifier.size(16.dp))
                    else UnreadBadge(entry.unreadCount)
                },
                onClick = onConversation,
                separateAvatar = true,
            )
            MessageRule(Modifier.padding(start = 60.dp))
        }
    }
}

@Composable
private fun SwipeAction(
    label: String, background: Color, enabled: Boolean, glyph: MessageActionGlyph,
    reveal: () -> Float, onClick: () -> Unit,
) {
    val ink = ArtVennDesign.colors.getValue("paper-light")
    Box(Modifier.size(48.dp).graphicsLayer {
        val progress = reveal()
        alpha = progress
        scaleX = .55f + progress * .45f
        scaleY = scaleX
    }.clip(CircleShape).background(background).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        ActionGlyph(glyph, ink, Modifier.size(24.dp))
    }
}

private enum class MessageActionGlyph(val outline: String) {
    DELETE("M4 7h16M9 7V4h6v3M6 7l1 14h10l1-14M10 10v7M14 10v7"),
    MUTED("M9.7 4.5A5.5 5.5 0 0 1 17.5 10v3.1M6.5 6.5A5.5 5.5 0 0 0 6.5 10v4L4 17h13M10 20h4M3 3l18 18"),
    BELL("M6.5 10a5.5 5.5 0 0 1 11 0v4l2.5 3H4l2.5-3v-4ZM10 20h4M12 3v1.5"),
}

@Composable
private fun ActionGlyph(glyph: MessageActionGlyph, ink: Color, modifier: Modifier) {
    val outline = remember(glyph) { PathParser().parsePathString(glyph.outline).toPath() }
    Canvas(modifier) {
        val u = size.width / 24f
        scale(u, u, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            drawPath(outline, ink, style = Stroke(width = 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun UnreadBadge(count: Long, modifier: Modifier = Modifier) {
    if (count <= 0L) return
    val colors = ArtVennDesign.colors
    Box(modifier.defaultMinSize(minWidth = 19.dp, minHeight = 19.dp).background(colors.getValue("seal-red"), CircleShape)
        .padding(horizontal = ArtVennDesign.spacing.getValue(2)), contentAlignment = Alignment.Center) {
        Text(if (count > 99L) "99+" else count.toString(), style = ArtVennDesign.type("caption"),
            color = colors.getValue("paper-light"))
    }
}

@Composable
private fun MessageIdentityRow(
    name: String, preview: String, timestamp: String?, leading: @Composable () -> Unit,
    trailing: @Composable () -> Unit, onClick: (() -> Unit)?,
    separateAvatar: Boolean = false, studio: String? = null,
) {
    val colors = ArtVennDesign.colors
    val gap = ArtVennDesign.spacing
    val tap = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(
        (if (separateAvatar) Modifier else tap).fillMaxWidth().heightIn(min = 64.dp).padding(vertical = gap.getValue(4)),
        horizontalArrangement = Arrangement.spacedBy(gap.getValue(4)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Column(
            (if (separateAvatar) tap.heightIn(min = 48.dp) else Modifier).weight(1f),
            verticalArrangement = Arrangement.spacedBy(gap.getValue(2), Alignment.CenterVertically),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(gap.getValue(3))) {
                Text(name, Modifier.weight(1f), style = ArtVennDesign.type("list-title"), color = colors.getValue("text-primary"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                StudioPlaque(studio)
                timestamp?.let(::messageTime)?.let {
                    Text(it, style = ArtVennDesign.type("caption"), color = colors.getValue("text-tertiary"))
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(gap.getValue(3))) {
                Text(preview, Modifier.weight(1f), style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                trailing()
            }
        }
    }
}

/** No online actor, profile actions, delivery observations, or composer live in this view. */
@Composable
private fun SavedMessages(state: MessageCenterState, model: MessageCenterModel) {
    val gap = ArtVennDesign.spacing
    val opening = state.opening
    MessageStatus(stringResource(R.string.local_messages_offline))
    if (state.target != null && opening != null) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("direct-conversation-saved"),
            reverseLayout = true,
            contentPadding = PaddingValues(gap.getValue(5)),
            verticalArrangement = Arrangement.spacedBy(gap.getValue(3)),
        ) {
            if (opening.recent.isEmpty()) opening.row.lastMessage?.let { last ->
                item { MessageBubble(last.senderId == state.identity.accountId, last.removed, last.text, last.createdAt) }
            }
            items(opening.recent, key = { it.id }) { row ->
                MessageBubble(row.senderId == state.identity.accountId, row.removed, row.text, row.createdAt)
            }
            item("saved-controls") { SavedHistoryControl(opening, model) }
        }
    } else {
        LazyColumn(Modifier.fillMaxSize().testTag("direct-list-saved"), contentPadding = PaddingValues(gap.getValue(5))) {
            items(state.conversations.orEmpty(), key = { it.id }) { row ->
                val last = row.lastMessage
                MessageIdentityRow(
                    name = row.participant.displayName,
                    preview = if (last?.removed == true) stringResource(R.string.messages_removed) else last?.text.orEmpty(),
                    timestamp = last?.createdAt,
                    leading = { CommunityPersonAvatar(row.participant.displayName) },
                    trailing = {},
                    onClick = { model.openSaved(row) },
                )
            }
        }
    }
}

@Composable
private fun SavedHistoryControl(opening: OpeningChat, model: MessageCenterModel) {
    if (opening.moreSaved) {
        MessageAction(stringResource(R.string.local_history_older), true) { model.moreSaved(opening) }
    } else if ((opening.recent.lastOrNull()?.sequence ?: 0) > 1) {
        MessageStatus(stringResource(R.string.local_history_end))
    }
}

@Composable
private fun ConversationPane(state: MessageCenterState, target: ConversationTarget, model: MessageCenterModel, actor: MessageActor) {
    val gap = ArtVennDesign.spacing
    val peer = state.conversation
    val history = state.history
    val opening = state.opening.takeIf { history == null || model.mayDisplaySaved(state) }
    val rows = remember(history, opening) {
        if (opening == null) history.orEmpty() else history.orEmpty() + opening.recent
    }
    val stream = rememberLazyListState()
    val newest = history?.firstOrNull()?.sequence
    val observed by streamObservedSequence(stream, history.orEmpty())
    LaunchedEffect(actor, target, observed, peer?.readSequence, state.historyGap) {
        if (observed != null && peer != null) model.markConversation(actor, target, checkNotNull(observed))
    }
    LaunchedEffect(stream, actor, target, history?.size) {
        if (history == null || history.size <= 30) return@LaunchedEffect
        snapshotFlow {
            if (stream.isScrollInProgress) null else {
                val older = stream.layoutInfo.visibleItemsInfo.firstOrNull { it.index >= 30 }
                val index = older?.let { it.index / 30 * 30 }
                index?.let { history.getOrNull(it - 1)?.sequence }
            }
        }.collect { model.visibleOlderPage(actor, target, it) }
    }
    var priorNewest by remember(target) { mutableStateOf<Long?>(null) }
    LaunchedEffect(newest) {
        val followingEnd = !stream.canScrollBackward
        if (newest != null && (followingEnd || (priorNewest != null && history.firstOrNull()?.senderId == actor.accountId))) {
            stream.scrollToItem(0)
        }
        priorNewest = newest
    }
    Column(Modifier.fillMaxSize().testTag("direct-conversation")) {
        LazyColumn(state = stream, modifier = Modifier.weight(1f).fillMaxWidth(), reverseLayout = true,
            contentPadding = PaddingValues(horizontal = gap.getValue(5), vertical = gap.getValue(5)),
            verticalArrangement = Arrangement.spacedBy(gap.getValue(3)),
        ) {
            // The list projection has no message ID. It is never fed to streamObservedSequence.
            if (rows.isEmpty()) opening?.row?.lastMessage?.let { last ->
                item("opening") {
                    MessageBubble(last.senderId == actor.accountId, last.removed, last.text, last.createdAt)
                }
            }
            items(rows, key = { it.id }) { message ->
                MessageBubble(message.senderId == actor.accountId, message.removed, message.text, message.createdAt)
            }
            if (opening != null && opening.until != null) {
                item("saved-controls") { SavedHistoryControl(opening, model) }
            }
            if (opening?.hasText != true || state.issue == MessageIssue.LOAD) {
                item("controls") { MessagePageControl(state, actor, model, state.nextBefore != null) }
            }
            if (history?.isEmpty() == true && !state.loading && state.issue == null) item("empty") {
                InboxEmpty(stringResource(if (peer == null) R.string.messages_first_message else R.string.messages_no_history))
            }
        }
        if (state.historyGap != null && state.nextBefore != null && !state.pendingSend) {
            MessageAction(stringResource(R.string.messages_fill_gap), !state.loading && !state.changing) { model.loadMore(actor) }
        }
        if (state.draftUnreadable) UnreadableDraft { model.discardUnreadableDraft(actor, target) }
        else if (state.inputProblem) MessageStatus(stringResource(R.string.local_message_save_problem))
        else if (state.inputWarning) MessageStatus(stringResource(R.string.local_input_space_warning))
        if (state.canCompose() || opening?.row?.canSend == true) MessageComposer(state, actor, target, model)
        else if (peer != null) {
            MessageRule()
            InboxEmpty(stringResource(if (peer.sendRefusal == DirectMessageSendRefusal.REQUEST_PENDING)
                R.string.messages_waiting else R.string.messages_cannot_send))
        }
    }
}

@Composable
private fun MessageBubble(own: Boolean, removed: Boolean, text: String?, createdAt: String) {
    val gap = ArtVennDesign.spacing
    val palette = ArtVennDesign.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (own) Alignment.End else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(gap.getValue(1))) {
        Text(
            if (removed) stringResource(R.string.messages_removed) else text.orEmpty(),
            Modifier.widthIn(max = 450.dp).weightFreeBubbleWidth().background(
                palette.getValue(if (own) "seal-red-muted" else "background-elevated"),
                RoundedCornerShape(ArtVennDesign.radii.getValue("lg")),
            ).padding(horizontal = gap.getValue(5), vertical = gap.getValue(4)),
            style = ArtVennDesign.type("body-small"), color = palette.getValue("text-primary"),
        )
        messageTime(createdAt)?.let { Text(it, style = ArtVennDesign.type("caption"), color = palette.getValue("text-tertiary")) }
    }
}

/** Keep the bubble at its intrinsic width until it needs to wrap. */
private fun Modifier.weightFreeBubbleWidth(): Modifier =
    this.then(Modifier.layout { measurable, constraints ->
        val bubble = measurable.measure(constraints.copy(minWidth = 0, maxWidth = (constraints.maxWidth * .78f).toInt()))
        layout(bubble.width, bubble.height) { bubble.place(0, 0) }
    })

@Composable
private fun streamObservedSequence(
    stream: LazyListState, history: List<com.artvenn.model.DirectMessage>,
): androidx.compose.runtime.State<Long?> = remember(stream, history) {
    androidx.compose.runtime.derivedStateOf {
        stream.layoutInfo.visibleItemsInfo.mapNotNull { row ->
            history.getOrNull(row.index)?.takeIf { it.id == row.key }?.sequence
        }.maxOrNull()
    }
}

@Composable
private fun MessageComposer(state: MessageCenterState, actor: MessageActor, target: ConversationTarget, model: MessageCenterModel) {
    val gap = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    val revision = state.draftRevision
    val field = remember(actor, target, revision) { TextFieldState(initialText = state.draft) }
    LaunchedEffect(actor, target, revision, field) {
        snapshotFlow { field.text.toString() }.collect { model.edit(actor, target, revision, it) }
    }
    MessageRule()
    Row(
        Modifier.fillMaxWidth().background(colors.getValue("background-page"))
            .padding(horizontal = gap.getValue(4), vertical = gap.getValue(3)),
        verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(gap.getValue(3)),
    ) {
        val label = stringResource(R.string.messages_draft)
        BasicTextField(
            state = field,
            enabled = model.canUseInput(state) && !state.changing && !state.pendingSend,
            inputTransformation = InputTransformation {
                val input = asCharSequence().toString()
                if (input.codePointCount(0, input.length) > MESSAGE_TEXT_LIMIT) revertAllChanges()
            },
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
            textStyle = ArtVennDesign.type("input").copy(color = colors.getValue("text-primary")),
            cursorBrush = SolidColor(colors.getValue("seal-red")),
            modifier = Modifier.weight(1f).testTag("direct-message-draft").semantics { contentDescription = label },
            decorator = { inner ->
                CommunityComposerField {
                    if (field.text.isEmpty()) Text(label, style = ArtVennDesign.type("input"), color = colors.getValue("text-tertiary"))
                    inner()
                }
            },
        )
        CommunityComposerButton(
            stringResource(if (state.pendingSend && !state.changing) R.string.retry else R.string.messages_send),
            enabled = model.canUseInput(state) && state.canCompose() && !state.changing && state.history != null &&
                state.savedGeneration == null && !state.draftRechecking &&
                (state.pendingSend || (state.historyGap == null && field.text.isNotBlank())),
            onClick = {
                model.edit(actor, target, revision, field.text.toString())
                model.send(actor, target, revision)
            }, modifier = Modifier.testTag("direct-message-send"),
        )
    }
}

@Composable
private fun MessagePageControl(state: MessageCenterState, actor: MessageActor, model: MessageCenterModel, more: Boolean) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (state.loading) MessageStatus(stringResource(R.string.loading))
        else {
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
                MessageAction(stringResource(R.string.retry), !state.changing, { model.retry(actor) })
            } else if (more) {
                MessageAction(stringResource(R.string.messages_more), !state.changing, { model.loadMore(actor) })
            }
        }
    }
}

/** The unreadable stored draft's status, and 舍弃无法读取的草稿 behind a confirmation. */
@Composable
private fun UnreadableDraft(onDiscard: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    MessageStatus(stringResource(R.string.discussion_draft_unreadable))
    MessageAction(stringResource(R.string.local_draft_discard), true) { confirm = true }
    if (confirm) {
        SettingsConfirmDialog(
            text = stringResource(R.string.local_draft_discard_confirm),
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                onDiscard()
            },
        )
    }
}

@Composable
private fun MessageAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.defaultMinSize(minHeight = 48.dp).clickable(enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = ArtVennDesign.spacing.getValue(4)),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = ArtVennDesign.type("body-small"),
            color = ArtVennDesign.colors.getValue(if (enabled) "seal-red" else "text-disabled"))
    }
}

@Composable
private fun InboxEmpty(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(ArtVennDesign.spacing.getValue(9)).semantics { liveRegion = LiveRegionMode.Polite },
        style = ArtVennDesign.type("body"), color = ArtVennDesign.colors.getValue("text-secondary"), textAlign = TextAlign.Center)
}

@Composable
internal fun MessageStatus(text: String) {
    Text(text, Modifier.padding(ArtVennDesign.spacing.getValue(3)).semantics { liveRegion = LiveRegionMode.Polite },
        style = ArtVennDesign.type("body-small"), color = ArtVennDesign.colors.getValue("text-secondary"))
}

@Composable
private fun reasonLabel(reason: NotificationReason): String = stringResource(when (reason) {
    NotificationReason.LIKE -> R.string.activity_like
    NotificationReason.COMMENT -> R.string.activity_comment
    NotificationReason.REPLY -> R.string.messages_reply
    NotificationReason.MENTION -> R.string.activity_mention
    NotificationReason.UNKNOWN -> R.string.messages_activity
})

private val messageDate = DateTimeFormatter.ofPattern("MM-dd HH:mm")
internal fun messageTime(value: String): String? =
    runCatching { OffsetDateTime.parse(value).atZoneSameInstant(ZoneId.systemDefault()).format(messageDate) }.getOrNull()
