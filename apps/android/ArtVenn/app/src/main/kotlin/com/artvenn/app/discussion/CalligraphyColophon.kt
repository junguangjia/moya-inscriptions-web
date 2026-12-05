package com.artvenn.app.discussion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.artvenn.app.R
import com.artvenn.app.detail.rememberDetailDiscussionVisit
import com.artvenn.app.messages.CommunityPersonAvatar
import com.artvenn.app.settings.SettingsConfirmDialog
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.model.CommentAuthor
import com.artvenn.model.CommentImage
import com.artvenn.model.DiscussionComment
import com.artvenn.model.DiscussionReply
import com.artvenn.model.DiscussionTarget
import com.artvenn.reading.CommunityIdentifiers
import com.artvenn.reading.VerticalBlock
import com.artvenn.reading.VerticalText
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.math.floor

internal const val COLOPHON_TAG = "calligraphy-colophon"
internal const val COLOPHON_HEAD_KEY = "colophon:head"
internal const val COLOPHON_ENTRY_PREFIX = "colophon:entry:"

/** Both the photo stage and the detail reading strip consume the same vertical discussion items. */
internal class CalligraphyColophonPresentation(
    val rows: LazyListScope.(Dp, Dp) -> Unit,
    val writer: @Composable () -> Unit,
    val highlightOffset: Int?,
    val onLocated: (suspend () -> Unit)? = null,
)

private data class ColophonDeletion(val root: String, val id: String)

/** The post owns this visit even when its pager recycles the last page. */
@Composable
internal fun rememberFeedColophon(
    target: DiscussionTarget,
    active: Boolean,
    onSignIn: () -> Unit,
    onReport: ((String) -> Unit)?,
    onOpenProfile: (String) -> Unit,
): @Composable () -> Unit {
    val visits = LocalFeedColophonVisitStore.current
    var visited by remember(target, visits) { mutableStateOf(visits?.hasRetained(target) == true) }
    SideEffect { if (active) visited = true }
    val visit = if (active || visited) {
        val owner = remember(target, visits) {
            visits?.ownerFor(target) ?: object : ViewModelStoreOwner {
                override val viewModelStore = ViewModelStore()
            }
        }
        DisposableEffect(owner) {
            onDispose {
                if (visits == null) owner.viewModelStore.clear() else visits.release(target)
            }
        }
        rememberDetailDiscussionVisit(target, owner = owner)
    } else null
    val list = rememberLazyListState()
    val scenes = rememberSaveableStateHolder()
    val folio = calligraphyColophonPresentation(
        visit?.model, active, onSignIn, onReport, onOpenProfile, visit?.releaseAttachments,
        onBeginWrite = { visits?.retain(target) },
    )
    return {
        scenes.SaveableStateProvider(target.id) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                BoxWithConstraints(Modifier.fillMaxSize().testTag(COLOPHON_TAG)) {
                    val width = maxWidth
                    val height = maxHeight
                    val spacing = ArtVennDesign.spacing
                    LazyRow(
                        state = list,
                        contentPadding = PaddingValues(start = spacing.getValue(6), end = ColophonWriterWidth),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        folio.rows(this, width, height)
                    }
                    if (active && visit != null) {
                        CompositionLocalProvider(LocalViewModelStoreOwner provides visit.attachments) {
                            Box(Modifier.matchParentSize()) { folio.writer() }
                        }
                    }
                }
            }
        }
    }
}

private val ColophonWriterWidth = 40.dp

@Composable
internal fun calligraphyColophonPresentation(
    model: DiscussionPaneModel?,
    active: Boolean,
    onSignIn: () -> Unit,
    onReport: ((String) -> Unit)? = null,
    onOpenProfile: ((String) -> Unit)? = null,
    onAbandonAttachments: (() -> Unit)? = null,
    onBeginWrite: () -> Unit = {},
): CalligraphyColophonPresentation {
    val state = model?.state?.collectAsStateWithLifecycle()?.value
    val actor = model?.identity?.collectAsStateWithLifecycle()?.value?.discussionReader()
    val reader = state?.reader?.takeIf { it == actor }
    val roots = state?.content?.takeIf { reader != null }
    val canAct = active && reader != null && state != null && !state.sending &&
        !state.attachmentSendPending && !state.changingComment && state.loadingPage == null
    var writing by rememberSaveable(reader) { mutableStateOf(false) }
    var submittedRevision by rememberSaveable(reader) { mutableStateOf<Long?>(null) }
    var confirmAbandon by remember(reader) { mutableStateOf(false) }
    var deleting by remember(reader) { mutableStateOf<ColophonDeletion?>(null) }
    val count = roots?.visibleTotal
    fun beginWrite() {
        if (!active) return
        if (reader?.accountId == null) onSignIn()
        else if (reader.confirmedAccountId != null && roots != null) {
            onBeginWrite()
            writing = true
        }
    }
    fun reply(root: DiscussionComment, child: DiscussionReply? = null) {
        if (model == null || reader == null || !canAct) return
        if (reader.accountId == null) {
            onSignIn()
        } else if (reader.confirmedAccountId != null) {
            if (child == null) model.replyTo(reader, root) else model.replyTo(reader, root.id, child)
            onBeginWrite()
            writing = true
        }
    }
    if (active) deleting?.let { selection ->
        SettingsConfirmDialog(stringResource(R.string.discussion_delete_confirmation),
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                if (reader != null && canAct) model?.changeComment(reader, selection.root, selection.id, delete = true)
            },
        )
    }
    val rows: LazyListScope.(Dp, Dp) -> Unit = { width, height ->
        item(key = COLOPHON_HEAD_KEY, contentType = "colophon-header") { ColophonHead(count) }
        if (reader != null && model != null && state != null) {
            fun LazyListScope.entries(items: List<DiscussionComment>) {
                items.forEach { comment ->
                    item(key = "$COLOPHON_ENTRY_PREFIX${comment.id}", contentType = "colophon-entry") {
                        ColophonEntry(
                            comment.id, comment.text, comment.author, comment.createdAt, comment.likeCount,
                            comment.liked, comment.deleted, comment.images.orEmpty(), width, height, false, null,
                            state.highlight?.commentId == comment.id, reader, active,
                            onOpenProfile, onReply = { if (!comment.deleted) reply(comment) },
                            onLike = if (canAct && !comment.deleted) ({
                                if (reader.accountId == null) onSignIn()
                                else model.changeComment(reader, comment.id, comment.id, delete = false)
                            }) else null,
                            onDelete = if (canAct && !comment.deleted && reader.confirmedAccountId == comment.author.id)
                                ({ deleting = ColophonDeletion(comment.id, comment.id) }) else null,
                            onReport = if (canAct && !comment.deleted && reader.accountId != comment.author.id)
                                onReport?.let { report -> { report(comment.id) } } else null,
                        )
                    }
                    val replyState = state.replies[comment.id]
                    val shown = if (replyState?.loaded == true) replyState.items else comment.replies
                    shown.forEach { child ->
                        item(key = "$COLOPHON_ENTRY_PREFIX${child.id}", contentType = "colophon-reply") {
                            ColophonEntry(
                                child.id, child.text, child.author, child.createdAt, child.likeCount,
                                child.liked, child.deleted, child.images.orEmpty(), width, height, true,
                                child.replyTo?.displayName ?: comment.author.displayName,
                                state.highlight?.commentId == child.id, reader, active,
                                onOpenProfile, onReply = { if (!child.deleted) reply(comment, child) },
                                onLike = if (canAct && !child.deleted) ({
                                    if (reader.accountId == null) onSignIn()
                                    else model.changeComment(reader, comment.id, child.id, delete = false)
                                }) else null,
                                onDelete = if (canAct && !child.deleted && reader.confirmedAccountId == child.author.id)
                                    ({ deleting = ColophonDeletion(comment.id, child.id) }) else null,
                                onReport = if (canAct && !child.deleted && reader.accountId != child.author.id)
                                    onReport?.let { report -> { report(child.id) } } else null,
                            )
                        }
                    }
                    val remaining = (comment.replyPageTotal - shown.size).coerceAtLeast(0)
                    if (remaining > 0 && (replyState == null || replyState.nextPage != null)) {
                        item(key = "colophon:replies:${comment.id}", contentType = "colophon-control") {
                            val text = when {
                                replyState?.loading == true -> stringResource(R.string.discussion_loading)
                                replyState?.failed == true -> stringResource(R.string.retry)
                                else -> stringResource(R.string.colophon_more_replies, remaining)
                            }
                            ColophonControl(text, height, canAct && replyState?.loading != true) {
                                model.loadReplies(reader, comment.id)
                            }
                        }
                    }
                }
            }
            if (roots != null) {
                if (roots.hot.isNotEmpty()) {
                    item(key = "colophon:hot") {
                        ColophonGroup(stringResource(R.string.discussion_hot), height)
                    }
                    entries(roots.hot)
                }
                if (roots.hot.isNotEmpty() && roots.latest.isNotEmpty()) {
                    item(key = "colophon:latest") {
                        ColophonGroup(stringResource(R.string.discussion_latest), height)
                    }
                }
                entries(roots.latest)
                if (roots.nextPage != null && state.loadIssue == null) {
                    item(key = "colophon:more") {
                        ColophonControl(
                            stringResource(if (state.loadingPage == null) R.string.discussion_load_more else R.string.loading),
                            height, canAct, { model.loadMore(reader) },
                        )
                    }
                }
            } else if (state.loadIssue == null) {
                item(key = "colophon:loading") { ColophonGroup(stringResource(R.string.discussion_loading), height) }
            }
            if (state.changeFailed && model.canRetryCommentChange()) {
                item(key = "colophon:edit-retry") {
                    ColophonControl(stringResource(R.string.retry), height, canAct, { model.retryCommentChange(reader) })
                }
            }
            when (state.loadIssue) {
                DiscussionLoadIssue.RETRY -> item(key = "colophon:read-retry") {
                    ColophonControl(stringResource(R.string.colophon_retry_read), height, canAct, { model.retryPage(reader) })
                }
                DiscussionLoadIssue.UNAVAILABLE -> item(key = "colophon:unavailable") {
                    ColophonGroup(stringResource(R.string.discussion_not_open), height)
                }
                null -> Unit
            }
            if (state.jumpFailed && model.canRetryJump(reader)) {
                item(key = "colophon:jump-retry") {
                    ColophonControl(stringResource(R.string.discussion_jump_unavailable), height, canAct, { model.retryJump(reader) })
                }
            }
        }
        item(key = "colophon:end") {
            // Keep the head reachable at the right of the strip even when the discussion is empty.
            Box(Modifier.width(width).fillMaxHeight().padding(top = 24.dp)) {
                if (roots != null && (roots.hot.isNotEmpty() || roots.latest.isNotEmpty())) {
                    VerticalColophonText(stringResource(R.string.colophon_end), height, "body-small", secondary = true)
                }
            }
        }
    }
    val writer: @Composable () -> Unit = {
        if (active) BoxWithConstraints(Modifier.fillMaxSize()) {
            if (!writing || reader?.confirmedAccountId == null || model == null || state == null) {
                val label = stringResource(if (reader?.accountId == null) R.string.colophon_guest else R.string.colophon_write)
                Box(Modifier.align(Alignment.CenterEnd)) {
                    ColophonRail(label, reader?.accountId == null || (reader.confirmedAccountId != null && roots != null), ::beginWrite)
                }
            } else {
                val dismiss = {
                    val current = model.state.value
                    if (!current.sending) {
                        if (current.attachmentSendPending) {
                            confirmAbandon = true
                        } else {
                            submittedRevision = null
                            writing = false
                        }
                    }
                }
                val editorWidth = maxWidth * 0.6f
                val editorHeight = maxHeight
                Box(Modifier.align(Alignment.TopEnd)) {
                    ColophonWriterFrame(editorWidth, editorHeight, dismiss) { frame ->
                        DiscussionComposer(
                            state, model::edit,
                            { author, revision, text, mentions, images ->
                                submittedRevision = revision
                                model.send(author, revision, text, mentions, images)
                            },
                            model::cancelReply,
                            onSignIn,
                            canSubmit = state.attachmentSendPending || canAct,
                            lookup = model::lookupMentions,
                            inlineColophon = frame,
                            onPublishConfirmed = { revision ->
                                if (submittedRevision == revision - 1) {
                                    submittedRevision = null
                                    writing = false
                                }
                            },
                        )
                    }
                }
                if (confirmAbandon) SettingsConfirmDialog(
                    text = stringResource(R.string.discussion_confirm_leave_uncertain),
                    onDismiss = { confirmAbandon = false },
                    onConfirm = {
                        confirmAbandon = false
                        val current = model.state.value
                        if (current.reader == reader && !current.sending && current.attachmentSendPending) {
                            model.abandonAttachmentRetry()
                            onAbandonAttachments?.invoke()
                            submittedRevision = null
                            writing = false
                        }
                    },
                )
            }
        }
    }
    return CalligraphyColophonPresentation(rows, writer, if (reader != null && roots != null && state != null) highlightOffset(roots, state) else null)
}

/** The feed dock yields while this inline column is open. */
internal val LocalColophonEditorPresence = staticCompositionLocalOf<((Boolean) -> Unit)?> { null }

@Composable
private fun ColophonWriterFrame(
    width: Dp,
    height: Dp,
    dismiss: () -> Unit,
    content: @Composable (InlineColophonComposer) -> Unit,
) {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime.getBottom(density)
    val window = LocalWindowInfo.current.containerSize
    val reveal = remember { BringIntoViewRequester() }
    var frameTop by remember { mutableStateOf(0f) }
    val presence = LocalColophonEditorPresence.current
    DisposableEffect(presence) {
        presence?.invoke(true)
        onDispose { presence?.invoke(false) }
    }
    LaunchedEffect(keyboard > 0) {
        if (keyboard > 0) reveal.bringIntoView()
    }
    val visible = with(density) { (window.height - keyboard - frameTop).toDp() }
    val visibleHeight = if (keyboard > 0) visible.coerceIn(minOf(100.dp, height), height) else height
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        content(
            InlineColophonComposer(width, visibleHeight,
                Modifier.bringIntoViewRequester(reveal).onGloballyPositioned { frameTop = it.positionInWindow().y },
                dismiss,
            ),
        )
    }
}

/** Index in the emitted lazy items, including the headings, replies and their continuation cells. */
private fun highlightOffset(roots: DiscussionRoots, state: DiscussionPaneState): Int? {
    val requested = state.highlight?.commentId ?: return null
    var index = 1 // The head is always the first item.
    for (group in listOf(roots.hot, roots.latest)) {
        if (roots.hot.isNotEmpty() && group.isNotEmpty()) index++
        for (root in group) {
            if (root.id == requested) return index
            index++
            val replyState = state.replies[root.id]
            val shown = if (replyState?.loaded == true) replyState.items else root.replies
            for (reply in shown) {
                if (reply.id == requested) return index
                index++
            }
            if (root.replyPageTotal > shown.size && (replyState == null || replyState.nextPage != null)) index++
        }
    }
    return null
}

@Composable
private fun ColophonRail(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = ArtVennDesign.colors
    Box(Modifier.width(ColophonWriterWidth).fillMaxHeight()
        .background(colors.getValue("background-page").copy(alpha = 0.96f))
        .drawBehind { drawLine(colors.getValue("border-subtle"), Offset(0f, 0f), Offset(0f, size.height), strokeWidth = 1.dp.toPx()) }
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        VerticalColophonText(label, 168.dp, "body-small", secondary = true, modifier = Modifier.clearAndSetSemantics { })
    }
}

@Composable
private fun ColophonHead(total: Long?) {
    val spacing = ArtVennDesign.spacing
    Row(Modifier.fillMaxHeight().padding(top = spacing.getValue(6), end = spacing.getValue(6)),
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
        VerticalColophonText(stringResource(R.string.colophon_title), 150.dp, "page-title",
            modifier = Modifier.semantics { heading() }, weight = FontWeight.SemiBold)
        if (total != null) VerticalColophonText(
            if (total == 0L) stringResource(R.string.colophon_empty) else stringResource(R.string.colophon_header_count, total),
            200.dp, "body-small", secondary = true,
        )
    }
}

@Composable
private fun ColophonGroup(label: String, height: Dp) {
    val spacing = ArtVennDesign.spacing
    VerticalColophonText(label, height - spacing.getValue(6), "body-small", seal = true,
        modifier = Modifier.padding(top = spacing.getValue(6), end = spacing.getValue(4)).semantics { heading() })
}

@Composable
private fun ColophonControl(label: String, height: Dp, enabled: Boolean, action: () -> Unit) {
    val spacing = ArtVennDesign.spacing
    Box(Modifier.padding(top = spacing.getValue(6), end = spacing.getValue(6)).width(44.dp)
        .heightIn(min = 44.dp).clickable(enabled = enabled, role = Role.Button, onClick = action),
        contentAlignment = Alignment.TopCenter) {
        VerticalColophonText(label, height - 24.dp, "body-small", secondary = true)
    }
}

@Composable
private fun ColophonEntry(
    id: String,
    body: String,
    author: CommentAuthor,
    createdAt: String,
    likes: Long,
    liked: Boolean,
    deleted: Boolean,
    images: List<CommentImage>,
    viewportWidth: Dp,
    height: Dp,
    reply: Boolean,
    replyTo: String?,
    highlight: Boolean,
    reader: DiscussionReader,
    active: Boolean,
    onOpenProfile: ((String) -> Unit)?,
    onReply: () -> Unit,
    onLike: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onReport: (() -> Unit)?,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    var expanded by rememberSaveable(id) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val typeRole = if (reply) "body-small" else "body"
    val run = if (replyTo != null) stringResource(R.string.colophon_reply_to, replyTo) + body else body
    val visibleBody = if (!deleted && body.isBlank() && images.isEmpty()) stringResource(R.string.discussion_empty) else run
    val inset = if (reply) 40.dp else spacing.getValue(6)
    val bodyHeight = (height - inset - spacing.getValue(7) - 34.dp).coerceAtLeast(44.dp)
    val limit = with(LocalDensity.current) {
        floor((viewportWidth - 150.dp).toPx() / (ArtVennDesign.type(typeRole).fontSize.toPx() * 1.8f))
            .toInt().coerceAtLeast(1)
    }
    val columns = colophonColumns(visibleBody, bodyHeight, typeRole)
    val canExpand = columns.size > limit
    Row(
        Modifier.fillMaxHeight().padding(top = inset, bottom = spacing.getValue(7), end = spacing.getValue(7))
            .then(if (highlight) Modifier.background(colors.getValue("background-muted")) else Modifier)
            .then(if (reply) Modifier.drawBehind {
                drawLine(colors.getValue("border-subtle"), Offset(size.width - 0.5.dp.toPx(), 0f),
                    Offset(size.width - 0.5.dp.toPx(), size.height), strokeWidth = 1.dp.toPx())
            }.padding(start = spacing.getValue(3)) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(1)),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.getValue(2)),
            modifier = Modifier.width(32.dp),
        ) {
            CommunityPersonAvatar(author.displayName, author.id.takeIf { author.deleted != true }, size = 26.dp,
                modifier = if (author.deleted != true && onOpenProfile != null && CommunityIdentifiers.isAuthorId(author.id)) {
                    Modifier.clickable(role = Role.Button) { onOpenProfile(author.id) }
                } else Modifier)
            val displayName = author.displayName
            val shortName = remember(displayName) {
                if (displayName.codePointCount(0, displayName.length) <= 12) displayName
                else displayName.substring(0, displayName.offsetByCodePoints(0, 11)) + "…"
            }
            VerticalColophonText(shortName, bodyHeight, "caption", secondary = true, accessibilityText = displayName)
        }
        if (columns.isNotEmpty()) {
            ColophonCells(
                if (expanded) columns else columns.take(limit), typeRole, secondary = deleted,
                modifier = if (deleted) Modifier else Modifier.clickable(enabled = active, role = Role.Button, onClick = onReply),
                accessibilityText = visibleBody,
            )
        } else if (!deleted) {
            val label = stringResource(R.string.discussion_reply)
            Box(
                Modifier.width(44.dp).heightIn(min = 44.dp)
                    .clickable(enabled = active, role = Role.Button, onClick = onReply),
                contentAlignment = Alignment.TopCenter,
            ) {
                VerticalColophonText(label, bodyHeight, "caption", secondary = true)
            }
        }
        if (!deleted && active) images.take(6).forEach { image ->
            Box(Modifier.width(96.dp)) {
                DiscussionBodyWithPhotos(id, "", listOf(image), reader, true) { }
            }
        }
        if (canExpand) {
            val label = stringResource(if (expanded) R.string.colophon_fold else R.string.colophon_expand)
            Box(Modifier.width(44.dp).heightIn(min = 44.dp).clickable(role = Role.Button) { expanded = !expanded }) {
                VerticalColophonText(label, 120.dp, "caption", secondary = true)
            }
        }
        Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.Bottom,
            horizontalAlignment = Alignment.CenterHorizontally) {
            author.studioName?.takeIf(String::isNotBlank)?.let { signature ->
                VerticalColophonText(signature, 120.dp, "caption", seal = true)
            }
            val date = colophonDateLabel(createdAt)
            val writtenDate = remember(date) {
                longDigitRun.replace(date) { run -> run.value.map { writtenDigits[it - '0'] }.joinToString("") }
            }
            VerticalColophonText(writtenDate, 152.dp, "caption", secondary = true, accessibilityText = date)
        }
        if (!deleted && (onLike != null || onDelete != null || onReport != null)) {
            Column(Modifier.fillMaxHeight(), verticalArrangement = Arrangement.Bottom,
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (onLike != null) {
                    val likeLabel = stringResource(if (liked) R.string.colophon_unlike else R.string.colophon_like)
                    Box(Modifier.width(44.dp).heightIn(min = 44.dp)
                        .clickable(role = Role.Button, onClick = onLike)
                        .semantics {
                            contentDescription = likeLabel
                        }, contentAlignment = Alignment.Center) {
                        Icon(if (liked) ArtVennIcons.PostLikeFilled else ArtVennIcons.PostLike, null,
                            Modifier.width(19.dp), tint = colors.getValue(if (liked) "seal-red" else "text-secondary"))
                    }
                    if (likes > 0) VerticalColophonText(likes.toString(), 72.dp, "caption", secondary = true)
                }
                if (onReport != null || onDelete != null) {
                    Box {
                        val menuLabel = stringResource(R.string.colophon_actions)
                        Box(Modifier.width(44.dp).heightIn(min = 44.dp).clickable(role = Role.Button) { menu = true }
                            .semantics { contentDescription = menuLabel }, contentAlignment = Alignment.Center) {
                            Text("⋮", style = ArtVennDesign.type("section-title"), color = colors.getValue("text-secondary"))
                        }
                        DropdownMenu(expanded = menu && active, onDismissRequest = { menu = false }) {
                            if (onReport != null) DropdownMenuItem(
                                text = { Text(stringResource(R.string.support_report)) },
                                onClick = { menu = false; onReport() },
                            )
                            if (onDelete != null) DropdownMenuItem(
                                text = { Text(stringResource(R.string.colophon_delete)) },
                                onClick = { menu = false; onDelete() },
                            )
                        }
                    }
                }
            }
        }
    }
}

private val longDigitRun = Regex("[0-9]{3,}")
private const val writtenDigits = "〇一二三四五六七八九"

@Composable
private fun colophonDateLabel(value: String): String {
    val created = remember(value) { runCatching { OffsetDateTime.parse(value) }.getOrNull() } ?: return value
    val now = OffsetDateTime.now(ZoneOffset.UTC)
    val elapsed = Duration.between(created, now)
    val date = created.toLocalDate()
    return when {
        elapsed.toMinutes() < 1 -> stringResource(R.string.colophon_just_now)
        elapsed.toHours() < 1 -> stringResource(R.string.colophon_minutes_ago, elapsed.toMinutes())
        elapsed.toDays() < 1 -> stringResource(R.string.colophon_hours_ago, elapsed.toHours())
        elapsed.toDays() < 7 -> stringResource(R.string.colophon_days_ago, elapsed.toDays())
        date.year == now.year -> stringResource(R.string.colophon_month_day, date.monthValue, date.dayOfMonth)
        else -> stringResource(R.string.colophon_year_month_day, date.year, date.monthValue, date.dayOfMonth)
    }
}

@Composable
private fun VerticalColophonText(
    text: String,
    height: Dp,
    typeRole: String,
    modifier: Modifier = Modifier,
    secondary: Boolean = false,
    seal: Boolean = false,
    weight: FontWeight? = null,
    accessibilityText: String = text,
) {
    ColophonCells(colophonColumns(text, height, typeRole), typeRole, modifier, secondary, seal, weight, accessibilityText)
}

@Composable
private fun colophonColumns(text: String, height: Dp, typeRole: String): List<String> {
    val font = ArtVennDesign.type(typeRole, editorial = true).fontSize
    val capacity = with(LocalDensity.current) { floor(height.toPx() / font.toPx()).toInt().coerceAtLeast(1) }
    return remember(text, capacity) {
        if (text.isEmpty()) emptyList() else {
            val shown = VerticalText.quotes(text)
            val block = VerticalBlock(shown, VerticalText.uprightRuns(shown))
            block.columns(capacity).map { column ->
                block.cells(column).joinToString("\n") { shown.substring(it.first, it.last + 1) }
            }
        }
    }
}

@Composable
private fun ColophonCells(
    columns: List<String>,
    typeRole: String,
    modifier: Modifier = Modifier,
    secondary: Boolean = false,
    seal: Boolean = false,
    weight: FontWeight? = null,
    accessibilityText: String,
) {
    if (columns.isEmpty()) return
    val colors = ArtVennDesign.colors
    val type = ArtVennDesign.type(typeRole, editorial = true)
    val width = with(LocalDensity.current) { (type.fontSize.toPx() * 1.8f).toDp() }
    Row(modifier.semantics { contentDescription = accessibilityText }) {
        columns.forEach { text ->
            Text(
                text, modifier = Modifier.width(width).clearAndSetSemantics { }, softWrap = false,
                style = type.copy(
                    lineHeight = 1.em,
                    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
                    textAlign = TextAlign.Center, fontFeatureSettings = "vert", fontWeight = weight ?: type.fontWeight,
                    color = colors.getValue(if (seal) "seal-red" else if (secondary) "text-secondary" else "text-primary"),
                ),
            )
        }
    }
}
