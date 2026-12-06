package com.artvenn.app.discussion

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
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
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

internal const val COLOPHON_TAG = "calligraphy-colophon"
internal const val COLOPHON_HEAD_KEY = "colophon:head"
internal const val COLOPHON_ENTRY_PREFIX = "colophon:entry:"

/** Both the photo stage and the detail reading strip consume the same vertical discussion items. */
internal class CalligraphyColophonPresentation(
    val rows: LazyListScope.(Dp, Dp) -> Unit,
    val writer: @Composable () -> Unit,
    val highlightOffset: Int?,
    val onLocated: (suspend () -> Unit)? = null,
    val publishedReveal: PublishedColophonReveal? = null,
)

internal class PublishedColophonReveal(val id: String, val offset: Int, val onRevealed: () -> Unit)

private data class ColophonDeletion(val root: String, val id: String)

/** The post owns this visit across photo and colophon scroll positions. */
@Composable
internal fun rememberFeedColophonPresentation(
    target: DiscussionTarget,
    approached: Boolean,
    active: Boolean,
    onSignIn: () -> Unit,
    onReport: ((String) -> Unit)?,
    onOpenProfile: (String) -> Unit,
): CalligraphyColophonPresentation {
    val visits = LocalFeedColophonVisitStore.current
    var visited by remember(target, visits) { mutableStateOf(visits?.hasRetained(target) == true) }
    SideEffect { if (approached) visited = true }
    val visit = if (approached || visited) {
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
    val folio = calligraphyColophonPresentation(
        visit?.model, active, onSignIn, onReport, onOpenProfile, visit?.releaseAttachments,
        onBeginWrite = { visits?.retain(target) },
    )
    return CalligraphyColophonPresentation(
        rows = folio.rows,
        writer = {
            if (visit != null) CompositionLocalProvider(LocalViewModelStoreOwner provides visit.attachments) {
                folio.writer()
            }
        },
        highlightOffset = folio.highlightOffset,
        publishedReveal = folio.publishedReveal,
    )
}

internal val ColophonWriterWidth = 48.dp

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
    val canAct = active && reader != null && !state.sending &&
        !state.attachmentSendPending && !state.changingComment && state.loadingPage == null
    var writing by rememberSaveable(reader) { mutableStateOf(false) }
    var startWithPhotos by rememberSaveable(reader) { mutableStateOf(false) }
    var submittedRevision by rememberSaveable(reader) { mutableStateOf<Long?>(null) }
    var flashedPublish by remember(reader) { mutableStateOf<String?>(null) }
    LaunchedEffect(flashedPublish) {
        if (flashedPublish != null) {
            delay(1_800)
            flashedPublish = null
        }
    }
    var confirmAbandon by remember(reader) { mutableStateOf(false) }
    var deleting by remember(reader) { mutableStateOf<ColophonDeletion?>(null) }
    val count = roots?.visibleTotal
    fun beginWrite(withPhotos: Boolean = false) {
        if (!active) return
        if (reader?.accountId == null) onSignIn()
        else if (reader.confirmedAccountId != null && roots != null) {
            onBeginWrite()
            startWithPhotos = withPhotos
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
            startWithPhotos = false
            writing = true
        }
    }
    if (active) deleting?.let { selection ->
        SettingsConfirmDialog(stringResource(R.string.discussion_delete_confirmation),
            onDismiss = { deleting = null },
            onConfirm = {
                deleting = null
                if (reader != null && canAct) model.changeComment(reader, selection.root, selection.id, delete = true)
            },
        )
    }
    val rows: LazyListScope.(Dp, Dp) -> Unit = { width, height ->
        item(key = COLOPHON_HEAD_KEY, contentType = "colophon-header") {
            Box(Modifier.alpha(if (writing) 0.4f else 1f)) { ColophonHead(count) }
        }
        if (reader != null) {
            fun LazyListScope.entries(items: List<DiscussionComment>) {
                items.forEach { comment ->
                    item(key = "$COLOPHON_ENTRY_PREFIX${comment.id}", contentType = "colophon-entry") {
                        ColophonEntry(
                            comment.id, comment.text, comment.author, comment.createdAt, comment.likeCount,
                            comment.liked, comment.deleted, comment.images.orEmpty(), width, height, false, null,
                            state.highlight?.commentId == comment.id || flashedPublish == comment.id, reader, active,
                            onOpenProfile,
                            writing = writing,
                            focusOnPublish = flashedPublish == comment.id,
                            addressed = state.replyingTo?.let { it.rootId == comment.id && it.replyId == null } == true,
                            onReply = { if (!comment.deleted) reply(comment) },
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
                                state.highlight?.commentId == child.id || flashedPublish == child.id, reader, active,
                                onOpenProfile,
                                writing = writing,
                                focusOnPublish = flashedPublish == child.id,
                                addressed = state.replyingTo?.replyId == child.id,
                                onReply = { if (!child.deleted) reply(comment, child) },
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
            if (reader?.confirmedAccountId == null || roots == null) {
                val guest = reader?.accountId == null
                val label = stringResource(if (guest) R.string.colophon_guest else R.string.colophon_write)
                Box(Modifier.align(Alignment.TopEnd)) {
                    ColophonRail(
                        label = label,
                        enabled = guest,
                        guest = guest,
                        draft = "",
                        onTap = { beginWrite() },
                        onPhotos = null,
                    )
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
                    ColophonWriterFrame(editorWidth, editorHeight, writing, startWithPhotos, ::beginWrite, dismiss) { frame ->
                        DiscussionComposer(
                            state, model::edit,
                            { author, revision, text, mentions, images ->
                                submittedRevision = revision
                                model.send(author, revision, text, mentions, images, revealPublished = true)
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
    val notificationOffset = if (roots != null) {
        colophonOffset(roots, state, state.highlight?.commentId)
    } else null
    val publishedReveal = if (active && reader != null && roots != null && !writing) {
        state.publishedReveal?.let { published ->
            colophonOffset(roots, state, published.commentId)?.let { offset ->
                PublishedColophonReveal(published.commentId, offset) {
                    model.publishedColophonRevealed(reader, published)
                    flashedPublish = published.commentId
                }
            }
        }
    } else null
    return CalligraphyColophonPresentation(rows, writer, notificationOffset, publishedReveal = publishedReveal)
}

/** The feed dock yields while this inline column is open. */
internal val LocalColophonEditorPresence = staticCompositionLocalOf<((Boolean) -> Unit)?> { null }

/** Reveal the stage at the top of the outer 发现 feed when its editor opens. */
internal val LocalFeedColophonStageReveal = staticCompositionLocalOf<(suspend (Float) -> Unit)?> { null }

@Composable
private fun ColophonWriterFrame(
    width: Dp,
    height: Dp,
    expanded: Boolean,
    openWithPhotos: Boolean,
    open: (Boolean) -> Unit,
    dismiss: () -> Unit,
    content: @Composable (InlineColophonComposer) -> Unit,
) {
    val density = LocalDensity.current
    val keyboard = WindowInsets.ime.getBottom(density)
    val window = LocalWindowInfo.current.containerSize
    val reveal = remember { BringIntoViewRequester() }
    var frameTop by remember { mutableStateOf<Float?>(null) }
    val presence = LocalColophonEditorPresence.current
    val revealStage = LocalFeedColophonStageReveal.current
    DisposableEffect(presence, expanded) {
        if (expanded) presence?.invoke(true)
        onDispose { if (expanded) presence?.invoke(false) }
    }
    LaunchedEffect(expanded, revealStage) {
        if (expanded && revealStage != null) {
            revealStage(snapshotFlow { frameTop }.filterNotNull().first())
        }
    }
    LaunchedEffect(expanded, keyboard > 0, revealStage) {
        if (expanded && keyboard > 0 && revealStage == null) reveal.bringIntoView()
    }
    val visible = with(density) { (window.height - keyboard - (frameTop ?: 0f)).toDp() }
    val visibleHeight = if (expanded && keyboard > 0) visible.coerceIn(minOf(100.dp, height), height) else height
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.onGloballyPositioned { frameTop = it.positionInWindow().y }) {
            content(
                InlineColophonComposer(width, visibleHeight,
                    Modifier.bringIntoViewRequester(reveal),
                    dismiss = dismiss,
                    openWithPhotos = openWithPhotos,
                    expanded = expanded,
                    open = open,
                ),
            )
        }
    }
}

/** Index in the emitted lazy items, including the headings, replies and their continuation cells. */
private fun colophonOffset(roots: DiscussionRoots, state: DiscussionPaneState, requested: String?): Int? {
    if (requested == null) return null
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

internal fun Modifier.colophonLane(paper: Color, rule: Color): Modifier = background(paper).drawBehind {
    drawLine(rule, Offset(size.width, 0f), Offset(size.width, size.height), 1.dp.toPx())
    val fade = 16.dp.toPx()
    drawRect(Brush.horizontalGradient(listOf(paper, paper.copy(alpha = 0f)), startX = size.width, endX = size.width + fade),
        topLeft = Offset(size.width, 0f), size = androidx.compose.ui.geometry.Size(fade, size.height))
}

@Composable
internal fun ColophonRail(
    label: String,
    enabled: Boolean,
    guest: Boolean,
    draft: String,
    onTap: () -> Unit,
    onPhotos: (() -> Unit)?,
    send: (@Composable () -> Unit)? = null,
    notice: String? = null,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            Modifier.width(ColophonWriterWidth).fillMaxHeight()
                .colophonLane(colors.getValue("background-page"), colors.getValue("border-subtle"))
                .padding(top = spacing.getValue(3), bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(
                Modifier.weight(1f).width(ColophonWriterWidth)
                    .clickable(enabled = enabled, role = Role.Button, onClick = onTap)
                    .semantics { contentDescription = label }
                    .padding(top = spacing.getValue(2)),
                contentAlignment = Alignment.TopCenter,
            ) {
                val preview = if (guest) label else draft.lineSequence().firstOrNull().orEmpty()
                val shown = preview.ifEmpty { stringResource(R.string.colophon_write_hint) }
                ColophonCells(
                    colophonColumns(AnnotatedString(shown), maxHeight.coerceAtLeast(1.dp), "input").take(1),
                    "input",
                    modifier = Modifier.clearAndSetSemantics { },
                    secondary = preview.isEmpty() || guest,
                    accessibilityText = shown,
                )
            }
            if (!guest && enabled) {
                if (onPhotos != null) ColophonPhotoTrigger(onPhotos)
                if (notice != null) {
                    Box(Modifier.heightIn(max = 86.dp).clipToBounds().semantics { liveRegion = LiveRegionMode.Polite }) {
                        VerticalColophonText(notice, 86.dp, "caption", secondary = true)
                    }
                }
                if (send != null) send()
                else ColophonSendSeal(stringResource(R.string.discussion_send), enabled = false, onClick = {})
            }
        }
    }
}

@Composable
private fun ColophonHead(total: Long?) {
    val spacing = ArtVennDesign.spacing
    Row(Modifier.fillMaxHeight().padding(top = spacing.getValue(6), start = spacing.getValue(6), end = spacing.getValue(6)),
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(3))) {
        VerticalColophonText(stringResource(R.string.colophon_title), 150.dp, "page-title",
            modifier = Modifier.semantics { heading() }, weight = FontWeight.SemiBold)
        if (total != null) {
            val label = if (total == 0L) stringResource(R.string.colophon_empty)
                else stringResource(R.string.colophon_header_count, total)
            val visible = if (total == 0L) label else stringResource(R.string.colophon_short_count, total)
            VerticalColophonText(visible, 200.dp, "body-small", secondary = true, accessibilityText = label)
        }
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
    writing: Boolean,
    focusOnPublish: Boolean,
    addressed: Boolean,
    onReply: () -> Unit,
    onLike: (() -> Unit)?,
    onDelete: (() -> Unit)?,
    onReport: (() -> Unit)?,
) {
    val colors = ArtVennDesign.colors
    val spacing = ArtVennDesign.spacing
    var expanded by rememberSaveable(id) { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val bodyFocus = remember { FocusRequester() }
    LaunchedEffect(focusOnPublish, active) {
        if (focusOnPublish && active && !deleted) bodyFocus.requestFocus()
    }
    val typeRole = if (reply) "body-small" else "body"
    val run = if (replyTo != null) stringResource(R.string.colophon_reply_to, replyTo) + body else body
    val visibleBody = if (!deleted && body.isBlank() && images.isEmpty()) stringResource(R.string.discussion_empty) else run
    val inset = if (reply) 40.dp else spacing.getValue(6)
    val bodyHeight = (height - inset - spacing.getValue(7) - 34.dp).coerceAtLeast(44.dp)
    val limit = with(LocalDensity.current) {
        floor((viewportWidth - 150.dp).toPx() / (ArtVennDesign.type(typeRole).fontSize.toPx() * 1.8f))
            .toInt().coerceAtLeast(1)
    }
    val displayName = author.displayName
    val shortName = remember(displayName) {
        if (displayName.codePointCount(0, displayName.length) <= 12) displayName
        else displayName.substring(0, displayName.offsetByCodePoints(0, 11)) + "…"
    }
    val nameStyle = SpanStyle(color = colors.getValue("text-secondary"), fontWeight = FontWeight.SemiBold)
    val replyStyle = SpanStyle(color = colors.getValue("seal-red"))
    val bodyColumns = buildAnnotatedString {
        // The face sits at the head of the first text column, then its byline and prose.
        append("　　")
        withStyle(nameStyle) { append(shortName) }
        append('　')
        if (replyTo != null) {
            withStyle(replyStyle) { append(VerticalText.quotes(visibleBody.removeSuffix(body))) }
            append(VerticalText.quotes(body))
        } else {
            append(VerticalText.quotes(visibleBody))
        }
    }
    val columns = colophonColumns(bodyColumns, bodyHeight, typeRole)
    val canExpand = columns.size > limit
    Row(
        Modifier.fillMaxHeight()
            .alpha(if (writing && !addressed) 0.4f else 1f)
            .padding(top = inset, bottom = spacing.getValue(7), end = spacing.getValue(7))
            .then(if (highlight) Modifier.background(colors.getValue("background-muted")) else Modifier)
            .then(if (reply || addressed) Modifier.drawBehind {
                val color = colors.getValue(if (addressed) "seal-red" else "border-subtle")
                val line = if (addressed) 2.dp.toPx() else 1.dp.toPx()
                val x = size.width - line / 2
                drawLine(color, Offset(x, 0f), Offset(x, size.height), strokeWidth = line)
            }.padding(start = spacing.getValue(3)) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(spacing.getValue(1)),
    ) {
        Box {
            ColophonCells(
                if (expanded) columns else columns.take(limit), typeRole, secondary = deleted,
                modifier = if (deleted) Modifier else Modifier.focusRequester(bodyFocus)
                    .clickable(enabled = active, role = Role.Button, onClick = onReply),
                accessibilityText = visibleBody.ifBlank { stringResource(R.string.discussion_reply) },
            )
            CommunityPersonAvatar(
                displayName, author.id.takeIf { author.deleted != true }, size = if (reply) 17.dp else 20.dp,
                modifier = Modifier.align(Alignment.TopStart).padding(start = if (reply) 4.dp else 5.dp)
                    .then(
                        if (author.deleted != true && onOpenProfile != null && CommunityIdentifiers.isAuthorId(author.id))
                            Modifier.clickable(role = Role.Button) { onOpenProfile(author.id) }
                        else Modifier,
                    ),
            )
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
        Column(Modifier.fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!deleted && onLike != null) {
                val likeLabel = stringResource(if (liked) R.string.colophon_unlike else R.string.colophon_like)
                val description = if (likes == 0L) likeLabel
                    else stringResource(R.string.discussion_like_description, likeLabel, likes)
                Box(Modifier.size(width = 40.dp, height = 36.dp)
                    .clickable(role = Role.Button, onClick = onLike)
                    .semantics { contentDescription = description },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (liked) ArtVennIcons.PostLikeFilled else ArtVennIcons.PostLike, null,
                        Modifier.size(20.dp), tint = colors.getValue("seal-red"))
                }
            }
            if (!deleted && onDelete != null) {
                val deleteLabel = stringResource(R.string.colophon_delete)
                Box(Modifier.size(width = 40.dp, height = 36.dp).clickable(role = Role.Button, onClick = onDelete)
                    .semantics { contentDescription = deleteLabel }, contentAlignment = Alignment.Center) {
                    Icon(ArtVennIcons.ColophonDelete, null, Modifier.size(20.dp), tint = colors.getValue("text-secondary"))
                }
            }
            if (!deleted && onReport != null) {
                Box {
                    val menuLabel = stringResource(R.string.colophon_actions)
                    Box(Modifier.size(width = 40.dp, height = 36.dp).clickable(role = Role.Button) { menu = true }
                        .semantics { contentDescription = menuLabel }, contentAlignment = Alignment.Center) {
                        Text("⋮", style = ArtVennDesign.type("section-title"), color = colors.getValue("text-secondary"))
                    }
                    DropdownMenu(expanded = menu && active, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.support_report)) },
                            onClick = { menu = false; onReport() },
                        )
                    }
                }
            }
            Spacer(Modifier.weight(1f))
            author.studioName?.takeIf(String::isNotBlank)?.let { signature ->
                VerticalColophonText(signature, 120.dp, "caption", seal = true)
            }
            val date = colophonDateLabel(createdAt)
            val writtenDate = remember(date) {
                longDigitRun.replace(date) { run -> run.value.map { writtenDigits[it - '0'] }.joinToString("") }
            }
            VerticalColophonText(writtenDate, 152.dp, "caption", secondary = true, accessibilityText = date)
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
    val normalized = remember(text) { AnnotatedString(VerticalText.quotes(text)) }
    ColophonCells(colophonColumns(normalized, height, typeRole), typeRole, modifier, secondary, seal, weight, accessibilityText)
}

@Composable
private fun colophonColumns(text: AnnotatedString, height: Dp, typeRole: String): List<AnnotatedString> {
    val font = ArtVennDesign.type(typeRole, editorial = true).fontSize
    val capacity = with(LocalDensity.current) { floor(height.toPx() / font.toPx()).toInt().coerceAtLeast(1) }
    return remember(text, capacity) {
        if (text.isEmpty()) emptyList() else {
            val block = VerticalBlock(text.text, VerticalText.uprightRuns(text.text))
            block.columns(capacity).map { column ->
                buildAnnotatedString {
                    block.cells(column).forEachIndexed { index, cell ->
                        if (index > 0) append('\n')
                        val glyph = text.subSequence(cell.first, cell.last + 1)
                        if (glyph.length in 1..2 && glyph.text.all { it in '0'..'9' }) {
                            withStyle(ColophonUprightDigits) { append(glyph) }
                        } else {
                            append(glyph)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ColophonCells(
    columns: List<AnnotatedString>,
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
            MixedColophonColumn(
                text, modifier = Modifier.width(width).clearAndSetSemantics { },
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


private val ColophonUprightDigits = SpanStyle(fontFeatureSettings = "'vert' 0, 'vrt2' 0")
private val sidewaysLatin = Regex("[A-Za-z](?:\\n[A-Za-z0-9])+(?:\\n[!?])?")

/** Web vertical-rl keeps words sideways and ideographs upright within one column. */
@Composable
private fun MixedColophonColumn(text: AnnotatedString, modifier: Modifier, style: TextStyle) {
    val runs = remember(text) { sidewaysLatin.findAll(text.text).toList() }
    if (runs.isEmpty()) {
        Text(text, modifier = modifier, style = style, softWrap = false)
        return
    }
    val edited = remember(text, runs) {
        buildAnnotatedString {
            var next = 0
            runs.forEachIndexed { index, run ->
                append(text.subSequence(next, run.range.first))
                appendInlineContent(index.toString(), run.value.replace("\n", ""))
                next = run.range.last + 1
            }
            append(text.subSequence(next, text.length))
        }
    }
    val measurer = rememberTextMeasurer()
    val inline = remember(runs, style, measurer) {
        runs.mapIndexed { index, run ->
            val word = run.value.replace("\n", "")
            index.toString() to InlineTextContent(
                Placeholder(width = 1.em, height = (word.length * 0.69f).em, placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter),
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    // Shape the run horizontally before rotating the whole word. Vertical
                    // substitutions here would rotate individual Latin glyphs a second time.
                    val label = measurer.measure(
                        word, style.copy(fontFeatureSettings = null), maxLines = 1, softWrap = false,
                    )
                    val pivot = center
                    val at = pivot - Offset(label.size.width / 2f, label.size.height / 2f)
                    val fitted = minOf(1f, size.height / label.size.width.coerceAtLeast(1))
                    rotate(90f, pivot) {
                        scale(fitted, fitted, pivot) { drawText(label, color = style.color, topLeft = at) }
                    }
                }
            }
        }.toMap()
    }
    BasicText(edited, modifier = modifier, style = style, softWrap = false, inlineContent = inline)
}
