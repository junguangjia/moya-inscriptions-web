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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.messages.MessageHeader
import com.artvenn.app.messages.MessageStatus
import com.artvenn.app.settings.SettingsConfirmDialog
import com.artvenn.app.shell.DiscussionJump
import com.artvenn.app.shell.ShellAction
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.OwnComment
import com.artvenn.model.OwnCommentPage
import com.artvenn.model.RequestIdentity
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal const val OWN_COMMENTS_PAGE_SIZE = 20

internal fun mergeOwnComments(previous: List<OwnComment>, page: OwnCommentPage): List<OwnComment> =
    if (page.page == 1L) page.items.distinctBy(OwnComment::id)
    else (previous + page.items).associateBy(OwnComment::id).values.toList()

private data class OwnCommentDeletion(val id: String, val requestId: String)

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
    var refreshThrough by remember(sources, reader) { mutableStateOf(1L) }
    var confirmDelete by remember(sources, reader) { mutableStateOf<OwnCommentDeletion?>(null) }
    var failedDelete by remember(sources, reader) { mutableStateOf<OwnCommentDeletion?>(null) }
    var deleting by remember(sources, reader) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(sources, reader, top) {
        if (top && requested == null && !deleting && loaded != null) {
            refreshThrough = checkNotNull(loaded).page
            requested = 1
        }
    }

    LaunchedEffect(sources, reader, top, requested) {
        val page = requested ?: return@LaunchedEffect
        if (!top) return@LaunchedEffect
        try {
            var items = comments
            val last = if (page == 1L) refreshThrough else page
            for (number in page..last) {
                val answer = sources.ownComments(reader, number)
                check(sources.identity.value.discussionReader() == reader)
                check(answer.page == number && answer.pageSize == OWN_COMMENTS_PAGE_SIZE)
                items = mergeOwnComments(items, answer)
                if (number == last || number >= answer.totalPages) {
                    loaded = answer
                    break
                }
            }
            comments = items
            refreshThrough = 1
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
    confirmDelete?.takeIf { top }?.let { deletion ->
        SettingsConfirmDialog(
            text = stringResource(R.string.discussion_delete_confirmation),
            onDismiss = { confirmDelete = null },
            onConfirm = {
                confirmDelete = null
                if (!deleting && requested == null && sources.identity.value.discussionReader() == reader) {
                    deleting = true
                    failedDelete = null
                    scope.launch {
                        try {
                            sources.deleteBranch(reader, deletion.id, deletion.requestId)
                            if (sources.identity.value.discussionReader() != reader) return@launch
                            comments = comments.filterNot { it.id == deletion.id || it.rootId == deletion.id }
                            refreshThrough = loaded?.page ?: 1
                            requested = 1
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            if (sources.identity.value.discussionReader() == reader) failedDelete = deletion
                        } finally {
                            deleting = false
                        }
                    }
                }
            },
        )
    }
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
                    DiscussionBodyWithPhotos(
                        comment.id, body, comment.images.orEmpty().takeUnless { comment.deleted }.orEmpty(), reader, top,
                    ) { text ->
                        if (text.isNotBlank()) Text(text, color = colors.getValue("text-primary"), style = ArtVennDesign.type("body"))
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
                        FooterButton(stringResource(R.string.own_comments_open), enabled = top && !deleting, onClick = {
                            if (sources.identity.value.discussionReader() == reader) {
                                onAction(ShellAction.OpenOwnComment(target, DiscussionJump(comment.id, account, reader.revision)))
                            }
                        })
                    }
                    if (!comment.deleted) FooterButton(
                        stringResource(R.string.discussion_delete_comment),
                        enabled = top && requested == null && !deleting && confirmDelete == null,
                        onClick = {
                            confirmDelete = failedDelete?.takeIf { it.id == comment.id }
                                ?: OwnCommentDeletion(comment.id, RequestIdentity.next())
                        },
                    )
                    if (failedDelete?.id == comment.id) MessageStatus(stringResource(R.string.own_comments_delete_failed))
                    HorizontalDivider(color = colors.getValue("border-subtle"))
                }
            }
            if (requested != null) item("loading") { MessageStatus(stringResource(R.string.loading)) }
            if (failed != null) item("error") {
                MessageStatus(stringResource(R.string.own_comments_failed))
                FooterButton(stringResource(R.string.retry), enabled = top && requested == null && !deleting, onClick = { requested = failed })
            } else if (answer != null && answer.page < answer.totalPages) {
                item("more") {
                    FooterButton(stringResource(R.string.a5_load_more), enabled = top && requested == null && !deleting, onClick = {
                        requested = answer.page + 1L
                    })
                }
            }
        }
    }
}
