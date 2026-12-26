package com.artvenn.app.discussion

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.authors.StudioPlaque
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.feedback.FeedbackPhotoPanel
import com.artvenn.app.feedback.FeedbackPhotoState
import com.artvenn.app.feedback.FeedbackPhotos
import com.artvenn.app.feedback.StandardAttachmentUse
import com.artvenn.app.messages.CommunityComposerButton
import com.artvenn.app.messages.CommunityComposerField
import com.artvenn.app.messages.CommunityPersonAvatar
import com.artvenn.app.messages.communityProfile
import com.artvenn.app.messages.messageTime
import com.artvenn.app.publishing.LocalPublishingSources
import com.artvenn.app.publishing.PublishingActor
import com.artvenn.model.MentionReference
import com.artvenn.app.settings.SettingsAction
import com.artvenn.app.settings.SettingsConfirmDialog
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.model.CommentAuthor
import com.artvenn.model.CommentImage
import com.artvenn.reading.CommunityIdentifiers
import com.artvenn.model.DiscussionComment
import com.artvenn.model.DiscussionReply
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import com.artvenn.model.PublicUserProfile
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine

/** Discussion for a Catalog entry, work or article. */
private data class CommentBodySelection(val rootId: String, val commentId: String)

internal class DiscussionPresentation(
    val header: @Composable () -> Unit,
    val rows: LazyListScope.() -> Unit,
    val composer: (@Composable () -> Unit)?,
)

@Composable
internal fun DiscussionPane(
    model: DiscussionPaneModel,
    onSignIn: () -> Unit,
    onOpenProfile: (String) -> Unit,
    modifier: Modifier = Modifier,
    onReport: ((String) -> Unit)? = null,
    onLocated: (suspend () -> Unit)? = null,
    active: Boolean = true,
) {
    val list = rememberLazyListState()
    val presentation = discussionPresentation(model, onSignIn, onOpenProfile, onReport, active, list, onLocated)
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    Column(
        modifier.fillMaxSize().imePadding()
            .background(colors.getValue("background-page"))
            .testTag("discussion-pane"),
    ) {
        presentation.header()
        LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = spacing.getValue(4), vertical = spacing.getValue(3)),
            verticalArrangement = Arrangement.spacedBy(spacing.getValue(5)),
            content = presentation.rows,
        )
        presentation.composer?.invoke()
    }
}

/** Shared rows and composer for the standalone pane and the article's single vertical scroll owner. */
@Composable
internal fun discussionPresentation(
    model: DiscussionPaneModel,
    onSignIn: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onReport: ((String) -> Unit)?,
    active: Boolean,
    list: LazyListState? = null,
    onLocated: (suspend () -> Unit)? = null,
): DiscussionPresentation {
    val displayed by model.state.collectAsStateWithLifecycle()
    val state = displayed
    val reader = state.reader
    val identity by model.identity.collectAsStateWithLifecycle()
    val aligned = reader == identity.discussionReader()
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val highlight = state.highlight.takeIf { aligned }
    val roots = state.content
    var deleting by remember(reader) { mutableStateOf<CommentBodySelection?>(null) }
    val retryComment = state.changeFailed && model.canRetryCommentChange()
    val commentActionsReady = !state.attachmentSendPending && !state.changingComment && !retryComment && !state.sending && state.loadingPage == null
    val rootCard: @Composable (DiscussionComment) -> Unit = { comment ->
        val replies = state.replies[comment.id]
        DiscussionRoot(
            comment = comment,
            replies = replies,
            onReplies = { model.loadReplies(reader, comment.id) },
            onOpenProfile = { id ->
                if (active && reader == model.identity.value.discussionReader()) onOpenProfile(id)
            },
            onReply = replyAction(state, { model.replyTo(reader, comment) }, onSignIn),
            onReplyToChild = { child -> replyAction(state, { model.replyTo(reader, comment.id, child) }, onSignIn) },
            onReport = onReport,
            onLike = { id ->
                if (reader.accountId == null) onSignIn() else model.changeComment(reader, comment.id, id, delete = false)
            },
            onDelete = { id -> deleting = CommentBodySelection(comment.id, id) },
            viewer = reader.confirmedAccountId,
            allowLike = reader.accountId == null || reader.confirmedAccountId != null,
            actionsEnabled = commentActionsReady && replies?.loading != true,
            highlight = highlight?.commentId?.takeIf { highlight.rootId == comment.id },
            reader = reader,
            photosActive = active && aligned,
        )
    }
    LaunchedEffect(highlight) {
        if (highlight != null && roots != null && list != null) {
            val hotIndex = roots.hot.indexOfFirst { it.id == highlight.rootId }
            val latestIndex = roots.latest.indexOfFirst { it.id == highlight.rootId }
            when {
                hotIndex >= 0 -> list.scrollToItem(hotIndex + 1)
                latestIndex >= 0 -> list.scrollToItem(latestIndex + if (roots.hot.isEmpty()) 0 else roots.hot.size + 2)
            }
        }
    }
    val onLocatedNow by rememberUpdatedState(onLocated)
    LaunchedEffect(highlight) {
        val mark = onLocatedNow
        if (highlight != null && mark != null && model.hasUnmarkedObservation()) {
            try {
                mark()
                model.observationMarked()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The raw row observation expired. The message center can refresh it.
            }
        }
    }

    if (aligned) deleting?.let { selection ->
        SettingsConfirmDialog(
            text = stringResource(R.string.discussion_delete_confirmation),
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                if (commentActionsReady) {
                    model.changeComment(reader, selection.rootId, selection.commentId, delete = true)
                }
            },
        )
    }
    val header: @Composable () -> Unit = {
        Column {
            Text(
                text = stringResource(R.string.discussion_title),
                style = ArtVennDesign.type("section-title"),
                color = colors.getValue("text-primary"),
                modifier = Modifier.padding(spacing.getValue(4)).semantics { heading() },
            )
            if (!aligned) {
                DiscussionStatus(stringResource(R.string.discussion_loading), Modifier.padding(spacing.getValue(4)))
            }

            if (aligned && (state.changingComment || state.changeFailed)) {
                CommentChangeStatus(state, retryComment) { model.retryCommentChange(reader) }
            }
            if (aligned && state.jumpFailed) {
                DiscussionStatus(stringResource(R.string.discussion_jump_unavailable), Modifier.padding(spacing.getValue(4)))
                if (model.canRetryJump(reader)) {
                    FooterButton(stringResource(R.string.retry), state.loadingPage == null, { model.retryJump(reader) })
                }
            }
        }
    }
    val rows: LazyListScope.() -> Unit = {
        if (aligned) {
            val roots = state.content
            if (roots == null && state.loadIssue == null) {
                item(key = "loading") { DiscussionStatus(stringResource(R.string.discussion_loading)) }
            }
            if (roots != null) {
                if (roots.hot.isNotEmpty()) {
                    item(key = "hot-label") { DiscussionHeading(stringResource(R.string.discussion_hot)) }
                    items(roots.hot, key = { "root:${it.id}" }) { rootCard(it) }
                }
                if (roots.hot.isNotEmpty() && roots.latest.isNotEmpty()) {
                    item(key = "latest-label") { DiscussionHeading(stringResource(R.string.discussion_latest)) }
                }
                items(roots.latest, key = { "root:${it.id}" }) { rootCard(it) }
                if (roots.hot.isEmpty() && roots.latest.isEmpty()) {
                    item(key = "empty") { DiscussionStatus(stringResource(R.string.discussion_empty)) }
                }
                if (roots.nextPage != null && state.loadIssue == null) {
                    item(key = "more") {
                        FooterButton(
                            text = stringResource(if (state.loadingPage == null) R.string.discussion_load_more else R.string.loading),
                            enabled = commentActionsReady,
                            onClick = { model.loadMore(reader) },
                        )
                    }
                }
            }
            when (state.loadIssue) {
                DiscussionLoadIssue.UNAVAILABLE -> item(key = "unavailable") {
                    DiscussionStatus(stringResource(R.string.discussion_not_open))
                }
                DiscussionLoadIssue.RETRY -> item(key = "retry") {
                    Column(verticalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
                        DiscussionStatus(stringResource(R.string.discussion_read_failed))
                        FooterButton(stringResource(R.string.retry), enabled = commentActionsReady, onClick = { model.retryPage(reader) })
                    }
                }
                null -> Unit
            }
        }
    }
    val composer: (@Composable () -> Unit)? = if (aligned && state.content != null) {
        {
            DiscussionComposer(
                state, model::edit, model::send, model::cancelReply, onSignIn,
                canSubmit = state.attachmentSendPending || commentActionsReady, lookup = model::lookupMentions,
                retryDraft = model::retryDraft,
                flushDraft = model::flushInput,
                discardDraft = model::discardUnreadableDraft,
            )
        }
    } else null
    return DiscussionPresentation(header, rows, composer)
}

private fun replyAction(state: DiscussionPaneState, reply: () -> Unit, onSignIn: () -> Unit): (() -> Unit)? = when {
    state.sending || state.attachmentSendPending || state.inputStatus.blocked -> null
    state.reader.accountId == null -> onSignIn
    state.reader.confirmedAccountId != null -> reply
    else -> null
}

@Composable
private fun DiscussionRoot(
    comment: DiscussionComment,
    replies: DiscussionReplies?,
    onReplies: () -> Unit,
    onOpenProfile: (String) -> Unit,
    onReply: (() -> Unit)?,
    onReplyToChild: (DiscussionReply) -> (() -> Unit)?,
    onReport: ((String) -> Unit)?,
    onLike: (String) -> Unit,
    onDelete: (String) -> Unit,
    viewer: String?,
    allowLike: Boolean,
    actionsEnabled: Boolean,
    highlight: String?,
    reader: DiscussionReader,
    photosActive: Boolean,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val displayedReplies = if (replies?.loaded == true) replies.items else comment.replies.take(2)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing.getValue(5))) {
        Row(
            Modifier.fillMaxWidth().then(if (highlight == comment.id) Modifier.background(colors.getValue("background-muted")) else Modifier),
            horizontalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
        ) {
            val profile = comment.author.profileId(comment.deleted)
            CommunityPersonAvatar(comment.author.displayName, profile, size = 40.dp,
                modifier = Modifier.communityProfile(comment.author.displayName, profile, onOpenProfile))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
                DiscussionLine(
                    comment.author, comment.replyTo, comment.text, comment.id, comment.images.takeUnless { comment.deleted }.orEmpty(),
                    reader, photosActive, profile, onOpenProfile, onReply.takeIf { !comment.deleted && actionsEnabled },
                )
                CommentTime(comment.createdAt)
                if (!comment.deleted) {
                    CommentActions(
                        liked = comment.liked,
                        count = comment.likeCount,
                        enabled = actionsEnabled,
                        onLike = if (allowLike) ({ onLike(comment.id) }) else null,
                        onDelete = if (viewer == comment.author.id) ({ onDelete(comment.id) }) else null,
                        onReport = onReport?.let { report -> { report(comment.id) } },
                        onReply = onReply,
                    )
                }
                if (displayedReplies.isNotEmpty()) Column(
                    Modifier.fillMaxWidth()
                        .background(colors.getValue("background-muted").copy(alpha = .58f),
                            RoundedCornerShape(ArtVennDesign.radii.getValue("md")))
                        .padding(spacing.getValue(4)),
                    verticalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
                ) {
                    for (reply in displayedReplies) key(reply.id) {
                        val highlighted = highlight == reply.id
                        val bringIntoView = remember { BringIntoViewRequester() }
                        LaunchedEffect(highlighted) {
                            if (highlighted) bringIntoView.bringIntoView()
                        }
                        Row(
                            Modifier.fillMaxWidth().bringIntoViewRequester(bringIntoView)
                                .then(if (highlighted) Modifier.background(colors.getValue("background-muted")) else Modifier),
                            horizontalArrangement = Arrangement.spacedBy(spacing.getValue(4)),
                        ) {
                            val childProfile = reply.author.profileId(reply.deleted)
                            CommunityPersonAvatar(reply.author.displayName, childProfile, compact = true,
                                modifier = Modifier.communityProfile(reply.author.displayName, childProfile, onOpenProfile))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
                                val childReply = onReplyToChild(reply)
                                DiscussionLine(
                                    reply.author, reply.replyTo, reply.text, reply.id, reply.images.takeUnless { reply.deleted }.orEmpty(),
                                    reader, photosActive, childProfile, onOpenProfile, childReply.takeIf { !reply.deleted && actionsEnabled },
                                )
                                CommentTime(reply.createdAt)
                                if (!reply.deleted) {
                                    CommentActions(
                                        liked = reply.liked,
                                        count = reply.likeCount,
                                        enabled = actionsEnabled,
                                        onLike = if (allowLike) ({ onLike(reply.id) }) else null,
                                        onDelete = if (viewer == reply.author.id) ({ onDelete(reply.id) }) else null,
                                        onReport = onReport?.let { report -> { report(reply.id) } },
                                        onReply = childReply,
                                    )
                                }
                            }
                        }
                    }
                }
                if ((replies == null && comment.replyPageTotal > displayedReplies.size) || replies?.nextPage != null) {
                    val label = when {
                        replies?.loading == true -> R.string.loading
                        replies?.failed == true -> R.string.retry
                        else -> R.string.discussion_load_replies
                    }
                    SettingsAction(stringResource(label), enabled = actionsEnabled, onClick = onReplies)
                }
            }
        }
        HorizontalDivider(color = colors.getValue("border-subtle"))
    }
}

@Composable
private fun CommentTime(timestamp: String) {
    messageTime(timestamp)?.let {
        Text(it, style = ArtVennDesign.type("caption"), color = ArtVennDesign.colors.getValue("text-tertiary"))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommentActions(
    liked: Boolean,
    count: Long,
    enabled: Boolean,
    onLike: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onReport: (() -> Unit)?,
    onReply: (() -> Unit)? = null,
) {
    val spacing = ArtVennDesign.spacing
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(1)),
    ) {
        val action = stringResource(if (liked) R.string.quick_action_unlike else R.string.content_action_like)
        SettingsAction(
            label = count.toString(),
            enabled = enabled && onLike != null,
            onClick = { onLike?.invoke() },
            icon = if (liked) ArtVennIcons.PostLikeFilled else ArtVennIcons.PostLike,
            color = if (liked) "seal-red" else null,
            description = stringResource(R.string.discussion_like_description, action, count),
        )
        if (onReply != null) SettingsAction(stringResource(R.string.discussion_reply), enabled, onReply)
        if (onReport != null) SettingsAction(stringResource(R.string.support_report), enabled, onReport)
        if (onDelete != null) SettingsAction(stringResource(R.string.discussion_delete_comment), enabled, onDelete)
    }
}

@Composable
private fun CommentChangeStatus(state: DiscussionPaneState, retry: Boolean, onRetry: () -> Unit) {
    val spacing = ArtVennDesign.spacing
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.getValue(4)),
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val label = when {
            state.changingComment -> R.string.loading
            retry -> R.string.support_result_unknown
            else -> R.string.people_action_failed
        }
        DiscussionStatus(stringResource(label), Modifier.weight(1f))
        if (retry) FooterButton(stringResource(R.string.retry), !state.sending && state.reader.confirmedAccountId != null, onRetry)
    }
}

internal fun CommentAuthor.profileId(bodyDeleted: Boolean): String? =
    id.takeIf { !bodyDeleted && deleted != true && CommunityIdentifiers.isAuthorId(it) }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscussionLine(
    author: CommentAuthor, respondent: CommentAuthor?, body: String, id: String, images: List<CommentImage>,
    reader: DiscussionReader, active: Boolean, profile: String?, open: (String) -> Unit, reply: (() -> Unit)?,
) {
    val colors = ArtVennDesign.colors
    val gap = ArtVennDesign.spacing.getValue(2)
    FlowRow(
        modifier = Modifier.communityProfile(author.displayName, profile, open),
        horizontalArrangement = Arrangement.spacedBy(gap),
    ) {
        Text(author.displayName, style = ArtVennDesign.type("body-small").copy(fontWeight = FontWeight(650)),
            color = colors.getValue("text-primary"))
        if (profile != null) StudioPlaque(author.studioName)
    }
    val replyTap = if (!active || reply == null) Modifier else Modifier.clickable(
        role = Role.Button, onClickLabel = stringResource(R.string.discussion_replying_to, author.displayName), onClick = reply,
    )
    if (respondent != null) {
        FlowRow(modifier = replyTap, horizontalArrangement = Arrangement.spacedBy(gap)) {
            Text(stringResource(R.string.discussion_replying_to, respondent.displayName),
                style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
            if (respondent.deleted != true) StudioPlaque(respondent.studioName)
        }
    }
    // The image viewer and its retry button are siblings, never descendants of a reply gesture.
    DiscussionBodyWithPhotos(id, body, images, reader, active, tapThumbnail = true) { segment ->
        if (segment.isNotEmpty()) Text(segment, modifier = replyTap, style = ArtVennDesign.type("body"),
            color = colors.getValue("text-primary"))
    }
}

@Composable
private fun DiscussionHeading(text: String) {
    Text(
        text, style = ArtVennDesign.type("caption").copy(fontWeight = FontWeight(650)),
        color = ArtVennDesign.colors.getValue("text-tertiary"),
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun DiscussionStatus(text: String, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text, style = ArtVennDesign.type("body-small"), color = ArtVennDesign.colors.getValue("text-secondary"),
        maxLines = maxLines,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
internal fun DiscussionComposer(
    state: DiscussionPaneState,
    onEdit: (DiscussionReader, Long, String, List<MentionReference>) -> Unit,
    onSend: (DiscussionReader, Long, String, List<MentionReference>, List<String>) -> Unit,
    onCancelReply: (DiscussionReader, Long) -> Unit,
    onSignIn: () -> Unit,
    canSubmit: Boolean,
    lookup: suspend (DiscussionReader, Long, String) -> List<PublicUserProfile>,
    retryDraft: () -> Unit,
    inlineColophon: InlineColophonComposer? = null,
    flushDraft: () -> Unit = {},
    onPublishConfirmed: ((Long) -> Unit)? = null,
    discardDraft: (() -> Unit)? = null,
) {
    val spacing = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    // A keystroke save waits for a short pause: write it at once when the app stops or the
    // composer leaves, so Home or a recents swipe cannot lose the last characters.
    val flush by rememberUpdatedState(flushDraft)
    LifecycleStartEffect(Unit) { onStopOrDispose { flush() } }
    val reader = state.reader
    val revision = state.composerRevision
    val sources = LocalPublishingSources.current?.value?.takeIf { it.temporaryPhotos != null }
    val account = reader.confirmedAccountId
    if (account == null && reader.accountId != null) {
        DiscussionStatus(stringResource(R.string.command_unconfirmed))
        return
    }
    if (state.inputStatus.blocked) {
        val unreadable = state.inputStatus == InputStatus.Unreadable
        var confirmDiscard by remember(reader) { mutableStateOf(false) }
        val discard = discardDraft?.takeIf { unreadable }
        if (inlineColophon != null) {
            val label = stringResource(if (unreadable) R.string.colophon_draft_unreadable else R.string.discussion_loading)
            ColophonRail(
                label = label, enabled = unreadable, guest = false,
                draft = if (unreadable) label + stringResource(R.string.retry) else label,
                onTap = retryDraft, onPhotos = null,
                send = discard?.let { { ColophonSendSeal(stringResource(R.string.local_draft_discard), true) { confirmDiscard = true } } },
            )
        } else {
            DiscussionStatus(stringResource(if (unreadable) R.string.discussion_draft_unreadable else R.string.discussion_loading))
            if (unreadable) FooterButton(stringResource(R.string.retry), true, retryDraft)
            if (discard != null) FooterButton(stringResource(R.string.local_draft_discard), true, onClick = { confirmDiscard = true })
        }
        if (confirmDiscard && discard != null) {
            SettingsConfirmDialog(
                text = stringResource(R.string.local_draft_discard_confirm),
                onDismiss = { confirmDiscard = false },
                onConfirm = {
                    confirmDiscard = false
                    discard()
                },
            )
        }
        return
    }
    val attachments = if (account == null || sources == null) null else {
        viewModel<FeedbackPhotos>(
            key = "comment-photos:$account:${reader.revision}",
            factory = remember(sources, account, reader.revision) {
                viewModelFactory {
                    initializer { FeedbackPhotos(sources, PublishingActor(account, reader.revision), StandardAttachmentUse.COMMENT) }
                }
            },
        )
    }
    val photoState = attachments?.state?.collectAsStateWithLifecycle()?.value
    val editable = !state.sending && !state.attachmentSendPending
    var showAttachments by remember(reader) { mutableStateOf(false) }
    LaunchedEffect(inlineColophon?.expanded, inlineColophon?.openWithPhotos, attachments) {
        if (inlineColophon?.expanded == false) showAttachments = false
        else if (inlineColophon?.openWithPhotos == true && attachments != null) showAttachments = true
    }
    LaunchedEffect(attachments, state.attachmentReceipt, revision) {
        if (state.attachmentReceipt > 0) attachments?.confirmedCommentReceipt(state.attachmentReceipt)
        if (state.publishNotice == DiscussionPublishNotice.SENT || state.publishNotice == DiscussionPublishNotice.PENDING_REVIEW) {
            onPublishConfirmed?.invoke(revision)
        }
    }
    if (inlineColophon == null && attachments != null && photoState != null && showAttachments) {
        Dialog(onDismissRequest = { showAttachments = false }) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 440.dp).background(colors.getValue("background-page"))
                    .verticalScroll(rememberScrollState()).padding(spacing.getValue(4)),
                verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
            ) {
                FeedbackPhotoPanel(photoState, attachments, editable)
                SettingsAction(stringResource(R.string.discussion_done_images), true, { showAttachments = false })
            }
        }
    }
    val draftNotice = when (state.inputStatus) {
        InputStatus.Warning -> if (inlineColophon != null) R.string.colophon_draft_warning else R.string.discussion_draft_warning
        InputStatus.Full -> if (inlineColophon != null) R.string.colophon_draft_full else R.string.discussion_draft_full
        InputStatus.Failed -> if (inlineColophon != null) R.string.colophon_draft_failed else R.string.discussion_draft_failed
        else -> null
    }
    val notice = when (state.publishNotice) {
        DiscussionPublishNotice.UNCONFIRMED -> R.string.discussion_draft_uncertain
        DiscussionPublishNotice.SENT -> R.string.discussion_sent
        DiscussionPublishNotice.PENDING_REVIEW -> R.string.discussion_pending_review
        DiscussionPublishNotice.RETRY -> if (state.attachmentSendPending) R.string.discussion_image_submit_unknown else R.string.discussion_send_failed
        null -> null
    }
    val draft = if (account == null) null else rememberDiscussionDraft(state, onEdit)
    if (inlineColophon != null && draft != null) {
        val send: @Composable () -> Unit = {
            val inspect = state.restoredReply || state.publishNotice == DiscussionPublishNotice.UNCONFIRMED
            DiscussionSend(state, draft, canSubmit && (!inspect || inlineColophon.expanded), attachments, photoState, onSend, vertical = true)
        }
        if (!inlineColophon.expanded) {
            ColophonRail(
                label = stringResource(R.string.colophon_write),
                enabled = true,
                guest = false,
                draft = state.draft,
                onTap = { if (editable || state.attachmentSendPending) inlineColophon.open(false) },
                onPhotos = photoState?.takeIf { editable }?.let { { inlineColophon.open(true) } },
                send = send,
                notice = (draftNotice ?: notice)?.let { stringResource(it) },
            )
        } else {
            Row(verticalAlignment = Alignment.Bottom) {
                ColophonComposerContent(
                    inlineColophon,
                    state,
                    draft,
                    editable,
                    draftNotice ?: notice,
                    showAttachments || state.attachmentSendPending || state.sending || state.inputStatus.unsaved,
                    showAttachments,
                    photoState?.let { { showAttachments = !showAttachments } },
                    onDismissReply = {
                        val text = draft.field.text.toString()
                        onEdit(reader, revision, text, draft.tracking.referencesAt(text))
                        onCancelReply(reader, revision)
                    },
                    onDismiss = {
                        val text = draft.field.text.toString()
                        onEdit(reader, revision, text, draft.tracking.referencesAt(text))
                        inlineColophon.dismiss()
                    },
                    send = {
                        if (state.inputStatus == InputStatus.Full || state.inputStatus == InputStatus.Failed) {
                            FooterButton(stringResource(R.string.retry), !state.sending, retryDraft)
                        } else send()
                    },
                )
                if (attachments != null && photoState != null && showAttachments) {
                    Column(
                        Modifier.width(196.dp).heightIn(max = minOf(280.dp, inlineColophon.height))
                            .background(colors.getValue("background-page"))
                            .verticalScroll(rememberScrollState()).padding(spacing.getValue(3)),
                        verticalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
                    ) {
                        FeedbackPhotoPanel(photoState, attachments, editable)
                        SettingsAction(stringResource(R.string.discussion_done_images), true, { showAttachments = false })
                    }
                }
            }
        }
        return
    }
    HorizontalDivider(color = colors.getValue("border-subtle"))
    Column(
        Modifier.fillMaxWidth().background(colors.getValue("background-page")).padding(
            horizontal = spacing.getValue(4), vertical = spacing.getValue(3)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
    ) {
        if (notice != null) DiscussionStatus(stringResource(notice))
        if (draftNotice != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                DiscussionStatus(stringResource(draftNotice), Modifier.weight(1f))
                if (state.inputStatus.unsaved) FooterButton(stringResource(R.string.retry), !state.sending, retryDraft)
            }
        }
        state.replyingTo?.let { reply ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
                val label = if (state.unavailableReply) stringResource(R.string.discussion_draft_parent)
                    else stringResource(R.string.discussion_replying_to, reply.authorName)
                DiscussionStatus(label, Modifier.weight(1f))
                FooterButton(stringResource(R.string.dialog_cancel), enabled = editable, onClick = { onCancelReply(reader, revision) })
            }
        }
        when {
            state.reader.accountId == null ->
                FooterButton(stringResource(R.string.discussion_sign_in), enabled = true, onClick = onSignIn)
            draft == null -> DiscussionStatus(stringResource(R.string.command_unconfirmed))
            else -> {
                val field = draft.field
                val tracking = draft.tracking
                if (attachments != null && photoState != null) {
                    val count = photoState.items.size
                    val label = if (count == 0) stringResource(R.string.discussion_images)
                        else stringResource(R.string.discussion_images_attached, count)
                    SettingsAction(label, editable, { showAttachments = true }, icon = ArtVennIcons.Image)
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    val label = stringResource(R.string.discussion_title)
                    val replyFocus = remember { FocusRequester() }
                    LaunchedEffect(state.replyingTo) {
                        if (state.replyingTo != null && editable && !state.restoredReply) replyFocus.requestFocus()
                    }
                    BasicTextField(
                        state = field,
                        inputTransformation = tracking,
                        enabled = editable,
                        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                        textStyle = ArtVennDesign.type("input").copy(color = colors.getValue("text-primary")),
                        cursorBrush = SolidColor(colors.getValue("seal-red")),
                        modifier = Modifier.weight(1f)
                            .focusRequester(replyFocus).testTag("discussion-draft").semantics { contentDescription = label },
                        decorator = { inner ->
                            CommunityComposerField {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.weight(1f)) {
                                        if (field.text.isEmpty()) Text(label, style = ArtVennDesign.type("input"),
                                            color = colors.getValue("text-tertiary"))
                                        inner()
                                    }
                                    DiscussionMentionButton(reader, revision, field, tracking, lookup, enabled = canSubmit && editable)
                                }
                            }
                        },
                    )
                    DiscussionSend(state, draft, canSubmit, attachments, photoState, onSend)
                }
            }
        }
    }
}


internal class InlineColophonComposer(
    val maxWidth: Dp,
    val height: Dp,
    val modifier: Modifier = Modifier,
    val dismiss: () -> Unit,
    val openWithPhotos: Boolean = false,
    val expanded: Boolean = true,
    val open: (Boolean) -> Unit = {},
)

private class DiscussionDraft(val field: TextFieldState, val tracking: DiscussionMentionEditor)

@Composable
private fun rememberDiscussionDraft(
    state: DiscussionPaneState,
    onEdit: (DiscussionReader, Long, String, List<MentionReference>) -> Unit,
): DiscussionDraft {
    val reader = state.reader
    val revision = state.composerRevision
    val draft = remember(reader, revision) {
        DiscussionDraft(
            TextFieldState(state.draft, TextRange(state.draft.length)),
            DiscussionMentionEditor(state.draft, state.draftMentions),
        )
    }
    DisposableEffect(draft) {
        onDispose {
            // Navigation may remove the field before snapshotFlow consumes its final edit.
            val text = draft.field.text.toString()
            onEdit(reader, revision, text, draft.tracking.referencesAt(text))
        }
    }
    LaunchedEffect(draft) {
        combine(snapshotFlow { draft.field.text.toString() }, draft.tracking.draft) { text, tracked ->
            tracked.takeIf { it.text == text }
        }.collect { it?.let { onEdit(reader, revision, it.text, it.references) } }
    }
    return draft
}

@Composable
private fun DiscussionSend(
    state: DiscussionPaneState,
    draft: DiscussionDraft,
    canSubmit: Boolean,
    attachments: FeedbackPhotos?,
    photos: FeedbackPhotoState?,
    onSend: (DiscussionReader, Long, String, List<MentionReference>, List<String>) -> Unit,
    vertical: Boolean = false,
) {
    val ready = photos?.readyIds()
    val hasBody = draft.field.text.toString().normalizedDiscussionBody().isNotEmpty()
    val hasContent = hasBody || !ready.isNullOrEmpty()
    val label = stringResource(when {
        state.sending -> if (vertical) R.string.colophon_sending else R.string.discussion_sending
        state.attachmentSendPending -> R.string.retry
        else -> R.string.discussion_send
    })
    val enabled = canSubmit && !state.sending && !state.unavailableReply &&
        (state.attachmentSendPending || (hasContent && (attachments == null || ready != null)))
    val action: () -> Unit = {
        val ids = if (state.attachmentSendPending || attachments == null) emptyList()
            else attachments.canSubmit()
        val text = draft.field.text.toString()
        if (ids != null) onSend(state.reader, state.composerRevision, text, draft.tracking.referencesAt(text), ids)
    }
    if (vertical) {
        ColophonSendSeal(label, enabled, action)
    } else {
        CommunityComposerButton(label, enabled, action, Modifier.testTag("discussion-send"))
    }
}

@Composable
internal fun ColophonSendSeal(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    Box(
        Modifier.size(width = 44.dp, height = 60.dp).testTag("discussion-send")
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(width = 22.dp, height = 60.dp)
                .background(colors.getValue(if (enabled) "seal-red" else "background-muted"), RoundedCornerShape(4.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label.toVerticalLine(),
                style = ArtVennDesign.type("label").copy(textAlign = TextAlign.Center, lineHeight = 15.sp),
                color = colors.getValue(if (enabled) "text-inverse" else "text-disabled"),
                modifier = Modifier.clearAndSetSemantics { },
            )
        }
    }
}

@Composable
internal fun ColophonPhotoTrigger(onPhotos: () -> Unit) {
    IconButton(onClick = onPhotos, modifier = Modifier.size(44.dp)) {
        Icon(
            ArtVennIcons.Image, stringResource(R.string.discussion_images),
            Modifier.size(20.dp), tint = ArtVennDesign.colors.getValue("text-secondary"),
        )
    }
}

private fun String.toVerticalLine(): String =
    codePoints().toArray().joinToString("\n") { String(Character.toChars(it)) }

@Composable
private fun ColophonComposerContent(
    frame: InlineColophonComposer,
    state: DiscussionPaneState,
    draft: DiscussionDraft,
    editable: Boolean,
    notice: Int?,
    holdOpen: Boolean,
    attachmentsOpen: Boolean,
    onPhotos: (() -> Unit)?,
    onDismissReply: () -> Unit,
    onDismiss: () -> Unit,
    send: @Composable () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    val density = LocalDensity.current
    var columns by remember { mutableIntStateOf(1) }
    val reply = state.replyingTo
    val leadWidth = if (reply == null) 0.dp else 28.dp
    val pitch = with(density) { ColophonColumnPitch.toDp() }
    val width = ColophonWriterWidth + pitch * (columns - 1) + leadWidth
    val minimum = minOf(ColophonWriterWidth, frame.maxWidth)
    val keyboard = LocalSoftwareKeyboardController.current
    val keyboardUp = WindowInsets.ime.getBottom(density) > 0
    val dismiss = {
        keyboard?.hide()
        onDismiss()
    }
    var appeared by remember { mutableStateOf(false) }
    val finish by rememberUpdatedState(onDismiss)
    LaunchedEffect(keyboardUp, holdOpen, attachmentsOpen) {
        if (attachmentsOpen) {
            appeared = false
        } else if (keyboardUp) {
            appeared = true
        } else if (appeared && !holdOpen) {
            delay(250)
            finish()
        }
    }
    BackHandler(enabled = !keyboardUp && !state.sending, onBack = dismiss)
    val write = stringResource(R.string.colophon_write)
    val hint = stringResource(R.string.colophon_write_hint)
    val fieldLabel = if (state.unavailableReply) stringResource(R.string.discussion_draft_parent)
        else reply?.let { stringResource(R.string.discussion_replying_to, it.authorName) } ?: write
    Column(
        frame.modifier.width(width.coerceIn(minimum, frame.maxWidth)).height(frame.height)
            .colophonLane(colors.getValue("background-page"), colors.getValue("seal-red").copy(alpha = 0.48f))
            .padding(top = spacing.getValue(3), bottom = if (keyboardUp) spacing.getValue(3) else 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.weight(1f).fillMaxWidth()) {
            VerticalColophonField(
                draft.field, draft.tracking, hint, fieldLabel, editable,
                onLineCount = { columns = it },
                modifier = Modifier.weight(1f).fillMaxHeight().padding(horizontal = spacing.getValue(3)),
                autoFocus = !frame.openWithPhotos,
            )
            if (reply != null) {
                val cancel = stringResource(R.string.colophon_cancel_reply)
                val points = remember(reply.authorName) { reply.authorName.trim().codePoints().toArray() }
                val name = if (points.size <= 6) String(points, 0, points.size) else String(points, 0, 5) + "…"
                val lead = if (state.unavailableReply) stringResource(R.string.discussion_draft_parent_short)
                    else stringResource(R.string.colophon_reply_to, name)
                Box(
                    Modifier.width(leadWidth).fillMaxHeight()
                        .clickable(enabled = editable, role = Role.Button, onClick = onDismissReply)
                        .semantics { contentDescription = "$fieldLabel，$cancel" },
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Text(
                        "$lead×".toVerticalLine(),
                        style = ArtVennDesign.type("caption").copy(textAlign = TextAlign.Center),
                        color = colors.getValue("seal-red"),
                        modifier = Modifier.clearAndSetSemantics { },
                    )
                }
            }
        }
        if (onPhotos != null && editable && frame.height >= 166.dp) ColophonPhotoTrigger(onPhotos)
        if (notice != null) DiscussionStatus(stringResource(notice), maxLines = 2)
        send()
    }
}
