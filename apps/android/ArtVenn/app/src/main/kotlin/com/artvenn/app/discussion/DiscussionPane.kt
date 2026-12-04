package com.artvenn.app.discussion

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.DiscussionComment
import kotlinx.coroutines.flow.collect

/** Text-only discussion. The same pane can be used for a work or article target. */
@Composable
internal fun DiscussionPane(
    model: DiscussionPaneModel,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val displayed by model.state.collectAsStateWithLifecycle()
    val state = displayed
    val reader = state.reader
    val identity by model.identity.collectAsStateWithLifecycle()
    val aligned = reader == identity.discussionReader()
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing

    Column(
        modifier.fillMaxSize().imePadding()
            .background(colors.getValue("background-page"))
            .testTag("discussion-pane"),
    ) {
        Text(
            text = stringResource(R.string.discussion_title),
            style = ArtVennDesign.type("card-title"),
            color = colors.getValue("text-primary"),
            modifier = Modifier.padding(spacing.getValue(4)).semantics { heading() },
        )
        if (!aligned) {
            DiscussionStatus(stringResource(R.string.discussion_loading), Modifier.padding(spacing.getValue(4)))
            return@Column
        }

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = spacing.getValue(4), vertical = spacing.getValue(3)),
            verticalArrangement = Arrangement.spacedBy(spacing.getValue(3)),
        ) {
            val roots = state.content
            if (roots == null && state.loadIssue == null) {
                item(key = "loading") { DiscussionStatus(stringResource(R.string.discussion_loading)) }
            }
            if (roots != null) {
                if (roots.hot.isNotEmpty()) {
                    item(key = "hot-label") { DiscussionHeading(stringResource(R.string.discussion_hot)) }
                    items(roots.hot, key = { "root:${it.id}" }) { comment ->
                        DiscussionRoot(
                            comment, state.replies[comment.id], { model.loadReplies(reader, comment.id) },
                            replyAction(state, { model.replyTo(reader, comment) }, onSignIn),
                        )
                    }
                }
                if (roots.hot.isNotEmpty() && roots.latest.isNotEmpty()) {
                    item(key = "latest-label") { DiscussionHeading(stringResource(R.string.discussion_latest)) }
                }
                items(roots.latest, key = { "root:${it.id}" }) { comment ->
                    DiscussionRoot(
                        comment, state.replies[comment.id], { model.loadReplies(reader, comment.id) },
                        replyAction(state, { model.replyTo(reader, comment) }, onSignIn),
                    )
                }
                if (roots.hot.isEmpty() && roots.latest.isEmpty()) {
                    item(key = "empty") { DiscussionStatus(stringResource(R.string.discussion_empty)) }
                }
                if (roots.nextPage != null && state.loadIssue == null) {
                    item(key = "more") {
                        FooterButton(
                            text = stringResource(if (state.loadingPage == null) R.string.discussion_load_more else R.string.loading),
                            enabled = state.loadingPage == null && !state.sending,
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
                        FooterButton(stringResource(R.string.retry), enabled = !state.sending, onClick = { model.retryPage(reader) })
                    }
                }
                null -> Unit
            }
        }
        if (state.content != null) {
            DiscussionComposer(state, model::edit, model::send, model::cancelReply, onSignIn)
        }
    }
}

private fun replyAction(state: DiscussionPaneState, reply: () -> Unit, onSignIn: () -> Unit): (() -> Unit)? = when {
    state.sending -> null
    state.reader.accountId == null -> onSignIn
    state.reader.confirmedAccountId != null -> reply
    else -> null
}

@Composable
private fun DiscussionRoot(
    comment: DiscussionComment,
    replies: DiscussionReplies?,
    onReplies: () -> Unit,
    onReply: (() -> Unit)?,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    Column(
        modifier = Modifier.fillMaxWidth().background(
            colors.getValue("background-surface"), RoundedCornerShape(ArtVennDesign.radii.getValue("lg")),
        ).padding(spacing.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
    ) {
        DiscussionLine(comment.author.displayName, comment.text)
        val displayedReplies = if (replies?.loaded == true) replies.items else comment.replies.take(2)
        for (reply in displayedReplies) {
            Column(Modifier.padding(start = spacing.getValue(3))) {
                DiscussionLine(reply.author.displayName, reply.text)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
            if (onReply != null && !comment.deleted) {
                FooterButton(stringResource(R.string.discussion_reply), enabled = true, onClick = onReply)
            }
            if ((replies == null && comment.replyPageTotal > displayedReplies.size) || replies?.nextPage != null) {
                val label = when {
                    replies?.loading == true -> R.string.loading
                    replies?.failed == true -> R.string.retry
                    else -> R.string.discussion_load_replies
                }
                FooterButton(stringResource(label), enabled = replies?.loading != true, onClick = onReplies)
            }
        }
    }
}

@Composable
private fun DiscussionLine(author: String, body: String) {
    val colors = ArtVennDesign.colors
    Text(author, style = ArtVennDesign.type("body-small"), color = colors.getValue("text-secondary"))
    Text(body, style = ArtVennDesign.type("body"), color = colors.getValue("text-primary"))
}

@Composable
private fun DiscussionHeading(text: String) {
    Text(
        text, style = ArtVennDesign.type("body"), color = ArtVennDesign.colors.getValue("text-primary"),
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun DiscussionStatus(text: String, modifier: Modifier = Modifier) {
    Text(
        text, style = ArtVennDesign.type("body-small"), color = ArtVennDesign.colors.getValue("text-secondary"),
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun DiscussionComposer(
    state: DiscussionPaneState,
    onEdit: (DiscussionReader, Long, String) -> Unit,
    onSend: (DiscussionReader, Long, String) -> Unit,
    onCancelReply: (DiscussionReader, Long) -> Unit,
    onSignIn: () -> Unit,
) {
    val spacing = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    val reader = state.reader
    val revision = state.composerRevision
    Column(
        Modifier.fillMaxWidth().background(colors.getValue("background-page")).padding(spacing.getValue(4)),
        verticalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
    ) {
        val notice = when (state.publishNotice) {
            DiscussionPublishNotice.SENT -> R.string.discussion_sent
            DiscussionPublishNotice.PENDING_REVIEW -> R.string.discussion_pending_review
            DiscussionPublishNotice.RETRY -> R.string.discussion_send_failed
            null -> null
        }
        if (notice != null) DiscussionStatus(stringResource(notice))
        state.replyingTo?.let { reply ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2))) {
                DiscussionStatus(stringResource(R.string.discussion_replying_to, reply.authorName), Modifier.weight(1f))
                FooterButton(stringResource(R.string.dialog_cancel), enabled = !state.sending, onClick = { onCancelReply(reader, revision) })
            }
        }
        when {
            state.reader.accountId == null ->
                FooterButton(stringResource(R.string.discussion_sign_in), enabled = true, onClick = onSignIn)
            state.reader.confirmedAccountId == null ->
                DiscussionStatus(stringResource(R.string.command_unconfirmed))
            else -> {
                val field = remember(reader, revision) { TextFieldState(state.draft) }
                LaunchedEffect(field) {
                    snapshotFlow { field.text.toString() }.collect { onEdit(reader, revision, it) }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val label = stringResource(R.string.discussion_title)
                    BasicTextField(
                        state = field,
                        inputTransformation = DiscussionInputLimit,
                        enabled = !state.sending,
                        lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 1),
                        textStyle = ArtVennDesign.type("input").copy(color = colors.getValue("text-primary")),
                        cursorBrush = SolidColor(colors.getValue("seal-red")),
                        modifier = Modifier.weight(1f).testTag("discussion-draft").semantics { contentDescription = label },
                        decorator = { inner ->
                            Box(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    .background(colors.getValue("background-muted"), RoundedCornerShape(ArtVennDesign.radii.getValue("lg")))
                                    .padding(horizontal = spacing.getValue(3), vertical = spacing.getValue(2)),
                                contentAlignment = Alignment.CenterStart,
                            ) { inner() }
                        },
                    )
                    FooterButton(
                        text = stringResource(if (state.sending) R.string.discussion_sending else R.string.discussion_send),
                        enabled = !state.sending && state.loadingPage == null && field.text.toString().normalizedDiscussionBody().isNotEmpty(),
                        onClick = { onSend(reader, revision, field.text.toString()) },
                        modifier = Modifier.testTag("discussion-send"),
                    )
                }
            }
        }
    }
}

private object DiscussionInputLimit : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        if (length > DISCUSSION_BODY_LIMIT) revertAllChanges()
    }
}
