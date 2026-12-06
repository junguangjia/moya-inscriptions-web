package com.artvenn.app.discussion

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.messages.MessageHeader
import com.artvenn.app.messages.MessageStatus
import com.artvenn.app.shell.DiscussionJump
import com.artvenn.app.shell.ShellAction
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.OwnComment
import com.artvenn.model.OwnCommentPage
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException

internal const val OWN_COMMENTS_PAGE_SIZE = 20

internal fun mergeOwnComments(previous: List<OwnComment>, page: OwnCommentPage): List<OwnComment> =
    if (page.page == 1L) page.items.distinctBy(OwnComment::id)
    else (previous + page.items).associateBy(OwnComment::id).values.toList()

@Composable
internal fun OwnCommentsLayer(top: Boolean, close: () -> Unit, onAction: (ShellAction) -> Unit) {
    Column(Modifier.fillMaxSize().testTag("own-comments")) {
        MessageHeader(stringResource(R.string.own_comments_title), close)
        OwnCommentsContent(top, onAction)
    }
}

@Composable
internal fun OwnCommentsContent(top: Boolean, onAction: (ShellAction) -> Unit, fromMessages: Boolean = false) {
    val source = LocalDiscussionSources.current
    if (source == null) {
        MessageStatus(stringResource(R.string.own_comments_failed))
    } else {
        val sources = source.value
        val identity by sources.identity.collectAsStateWithLifecycle()
        val reader = identity.discussionReader()
        val account = reader.confirmedAccountId
        when {
            reader.accountId == null -> FooterButton(
                stringResource(R.string.support_sign_in),
                enabled = top,
                onClick = { onAction(ShellAction.OpenSignIn()) },
                modifier = Modifier.padding(ArtVennDesign.spacing.getValue(4)),
            )
            account == null -> MessageStatus(stringResource(R.string.command_unconfirmed))
            else -> OwnCommentsList(sources, reader, account, top, onAction, fromMessages)
        }
    }
}

@Composable
private fun OwnCommentsList(
    sources: DiscussionSources,
    reader: DiscussionReader,
    account: String,
    top: Boolean,
    onAction: (ShellAction) -> Unit,
    fromMessages: Boolean,
) {
    var requested by remember(sources, reader) { mutableStateOf<Long?>(1) }
    var failed by remember(sources, reader) { mutableStateOf<Long?>(null) }
    var loaded by remember(sources, reader) { mutableStateOf<OwnCommentPage?>(null) }
    var comments by remember(sources, reader) { mutableStateOf(emptyList<OwnComment>()) }

    LaunchedEffect(sources, reader, top, requested) {
        val page = requested ?: return@LaunchedEffect
        if (!top) return@LaunchedEffect
        try {
            val answer = sources.ownComments(reader, page)
            check(sources.identity.value.discussionReader() == reader)
            check(answer.page == page && answer.pageSize == OWN_COMMENTS_PAGE_SIZE)
            comments = mergeOwnComments(comments, answer)
            loaded = answer
            failed = null
            requested = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = page
            requested = null
        }
    }

    val space = ArtVennDesign.spacing
    val colors = ArtVennDesign.colors
    val answer = loaded
    androidx.compose.runtime.key(reader) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(space.getValue(4)),
            verticalArrangement = Arrangement.spacedBy(space.getValue(3)),
        ) {
            if (!fromMessages) item("privacy") { MessageStatus(stringResource(R.string.own_comments_private)) }
            if (answer != null && comments.isEmpty()) {
                item("empty") { MessageStatus(stringResource(R.string.own_comments_empty)) }
            }
            items(comments, key = OwnComment::id) { comment ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(space.getValue(2))) {
                    val body = if (comment.deleted) stringResource(R.string.own_comments_deleted) else comment.text
                    if (body.isNotBlank()) {
                        Text(body, color = colors.getValue("text-primary"), style = ArtVennDesign.type("body"))
                    }
                    val images = comment.images.orEmpty().size
                    if (!comment.deleted && images > 0) {
                        Text(stringResource(R.string.own_comments_images, images),
                            color = colors.getValue("text-secondary"), style = ArtVennDesign.type("body-small"))
                    }
                    val created = remember(comment.createdAt) {
                        OffsetDateTime.parse(comment.createdAt).atZoneSameInstant(ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT))
                    }
                    Text(created, color = colors.getValue("text-secondary"), style = ArtVennDesign.type("body-small"))
                    val target = comment.target
                    if (target == null) {
                        MessageStatus(stringResource(R.string.own_comments_target_unavailable))
                    } else {
                        FooterButton(stringResource(R.string.own_comments_open), enabled = top, onClick = {
                            if (sources.identity.value.discussionReader() == reader) {
                                onAction(ShellAction.OpenOwnComment(target, DiscussionJump(comment.id, account, reader.revision)))
                            }
                        })
                    }
                    HorizontalDivider(color = colors.getValue("border-subtle"))
                }
            }
            if (requested != null) item("loading") { MessageStatus(stringResource(R.string.loading)) }
            if (failed != null) item("error") {
                MessageStatus(stringResource(R.string.own_comments_failed))
                FooterButton(stringResource(R.string.retry), enabled = top && requested == null, onClick = { requested = failed })
            } else if (answer != null && answer.page < answer.totalPages) {
                item("more") {
                    FooterButton(stringResource(R.string.a5_load_more), enabled = top && requested == null, onClick = {
                        requested = answer.page + 1L
                    })
                }
            }
        }
    }
}
