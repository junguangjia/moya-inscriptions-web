package com.artvenn.app.detail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.catalog.FooterButton
import com.artvenn.app.data.DetailSources
import com.artvenn.app.data.LocalContentActions
import com.artvenn.app.data.historyRefused
import com.artvenn.app.discussion.CalligraphyColophonPresentation
import com.artvenn.app.discussion.calligraphyColophonPresentation
import com.artvenn.app.discussion.DiscussionPane
import com.artvenn.app.discussion.DiscussionPaneModel
import com.artvenn.app.discussion.DiscussionExitBackHandler
import com.artvenn.app.discussion.rememberDiscussionExit
import com.artvenn.app.discussion.LocalDiscussionSources
import com.artvenn.app.editorial.rememberTimelineRelation
import com.artvenn.app.messages.LocalSupportSources
import com.artvenn.app.messages.LocalMessageSources
import com.artvenn.app.messages.MessageActor
import com.artvenn.app.shell.DiscussionJump
import com.artvenn.app.settings.SettingsConfirmDialog
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.LocalCoordinatedInlineImages
import com.artvenn.app.viewer.CatalogViewerZoom
import com.artvenn.app.viewer.ViewerContent
import com.artvenn.app.viewer.ViewerImage
import com.artvenn.app.viewer.ViewerResolution
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.model.TimelineEntryLink
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.reading.DetailFailure
import com.artvenn.reading.FeedLayout
import kotlinx.coroutines.CancellationException

// The Detail frame (M22): apps/web/features/detail/catalog-detail-screen.tsx with the phone styles
// of catalog-detail.module.css (1 px = 1 dp). The header: min-height 56 px, padding 5 px 12 px,
// 1 px border-subtle rule, page background; the 返回 button 44 x 44 px round and transparent with
// the `back` icon (here a 48 dp target, so the header's paddings shrink by its extra 2 dp).
private val HeaderMinHeight = 56.dp
private val HeaderPaddingInline = 10.dp
private val HeaderPaddingBlock = 4.dp
private val HeaderTarget = 48.dp
private val HeaderIcon = 24.dp
private val Rule = 1.dp

// .message and .skeleton: width min(100%, 680 px), min-height 62dvh; h1 margin-bottom 12 px.
// .skeleton: gap 14 px, bars 18 px, the media bar min(42dvh, 360 px), the title bar 62 % x 34 px
// with margin-top 12 px.
private val MessageMaxWidth = 680.dp
private const val MESSAGE_MIN_HEIGHT = 0.62f
private val MessageTitleGap = 12.dp
private val SkeletonGap = 14.dp
private val SkeletonBar = 18.dp
private const val SKELETON_MEDIA_SHARE = 0.42f
private val SkeletonMediaMax = 360.dp
private const val SKELETON_TITLE_WIDTH = 0.62f
private val SkeletonTitle = 34.dp
private val SkeletonTitleGap = 12.dp
private val SkeletonPadding = 16.dp

/** The Detail reads and stores, as a lazy handle: nothing is built until a Detail opens. */
val LocalDetailSources = staticCompositionLocalOf<Lazy<DetailSources>?> { null }

/** The test tag (and UiAutomator resource id) of the Detail layer's root, for the P3 benchmark. */
internal const val DETAIL_LAYER_TAG = "detail-layer"

/**
 * The Detail layer of [layer] (M06, M22 to M24, M28, M33): its ViewModel lives in the layer's own
 * store, so it survives rotation and the Viewer above, and is cleared when the layer closes.
 * [viewerMediaId] is the image of the Viewer open above it, which the stage follows. The DetailOpen
 * trace ends in the layer's first drawn frame (P3).
 */
@Composable
internal fun DetailLayer(
    layer: ShellLayer.Detail,
    viewerMediaId: String?,
    onAction: (ShellAction) -> Unit,
    top: Boolean = true,
) {
    val sources = LocalDetailSources.current
    var writer by remember(layer.identity) { mutableStateOf<DiscussionPaneModel?>(null) }
    val close = rememberDiscussionExit(writer, top) { onAction(ShellAction.CloseLayer(layer.identity)) }
    DiscussionExitBackHandler(writer, top && viewerMediaId == null, close)
    val openViewer = remember(layer.catalogId) { { mediaId: String -> onAction(ShellAction.OpenDetailViewer(layer.catalogId, mediaId)) } }
    val traced = Modifier.testTag(DETAIL_LAYER_TAG).endTraceOnFirstFrame(layer.identity)
    if (sources == null) {
        DetailScreen(DetailUiState.Loading, FeedLayout.DEFAULT, viewerMediaId, close, openViewer, {}, traced)
        return
    }
    val model = detailViewModel(layer.catalogId, sources, LocalViewModelStoreOwner.current)
    val state by model.state.collectAsStateWithLifecycle()
    val layout by model.layout.collectAsStateWithLifecycle()
    val support = LocalSupportSources.current
    val target = DiscussionTarget(DiscussionTargetType.CATALOG, layer.catalogId)
    val render: @Composable ((() -> Unit)?, (@Composable (Boolean) -> CalligraphyColophonPresentation)?) -> Unit =
        { openDiscussion, colophon ->
            CompositionLocalProvider(LocalCoordinatedInlineImages provides (top && viewerMediaId == null)) {
                DetailScreen(
                    state, layout, viewerMediaId, close, openViewer, model::retry, traced,
                    onOpenDiscussion = openDiscussion,
                    more = {
                        val active = top && viewerMediaId == null
                        if (active) DetailMoreMenu(
                            entry = { requested ->
                                rememberTimelineRelation(ContentTarget(ContentTargetType.CATALOG, layer.catalogId), requested)
                            },
                            onOpenTimeline = { onAction(ShellAction.OpenTimelineEntry(it)) },
                            onReport = support?.let {
                                { onAction(ShellAction.OpenReport(CommunityReportTarget(CommunityReportTargetType.CATALOG, layer.catalogId))) }
                            },
                        )
                    },
                    colophon = colophon,
                    openColophon = layer.openComments || layer.jump != null,
                )
            }
        }
    if (layout == FeedLayout.SINGLE && LocalDiscussionSources.current != null) {
        render(null, { approached -> DetailColophon(target, top, approached, onAction, layer.jump) { writer = it } })
    } else {
        DetailDiscussion(target, top, traced, onAction, jump = layer.jump, initiallyOpen = layer.openComments) {
            render(it, null)
        }
    }
}

/** Scopes staged images to a discussion visit and preserves them during rotation. */
private class DiscussionAttachmentScope : ViewModel(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    fun release() = viewModelStore.clear()
    override fun onCleared() = release()
}

internal class DetailDiscussionVisit(
    val model: DiscussionPaneModel,
    val attachments: ViewModelStoreOwner,
    val releaseAttachments: () -> Unit,
)

@Composable
internal fun rememberDetailDiscussionVisit(
    target: DiscussionTarget,
    jump: DiscussionJump? = null,
    owner: ViewModelStoreOwner? = LocalViewModelStoreOwner.current,
): DetailDiscussionVisit? {
    val source = LocalDiscussionSources.current ?: return null
    if (owner == null) return null
    val model: DiscussionPaneModel = viewModel(
        viewModelStoreOwner = owner,
        key = "detail-discussion",
        factory = remember(source, target, jump) {
            viewModelFactory { initializer { DiscussionPaneModel(source.value, target, jump = jump) } }
        },
    )
    val scope: DiscussionAttachmentScope = viewModel(
        viewModelStoreOwner = owner,
        key = "detail-discussion-attachments",
        factory = viewModelFactory { initializer { DiscussionAttachmentScope() } },
    )
    return remember(model, scope) { DetailDiscussionVisit(model, scope, scope::release) }
}

/** The same authenticated visit opens inline once the reader approaches the first colophon. */
@Composable
internal fun DetailColophon(
    target: DiscussionTarget,
    top: Boolean,
    approached: Boolean,
    onAction: (ShellAction) -> Unit,
    jump: DiscussionJump?,
    onWrite: (DiscussionPaneModel) -> Unit = {},
): CalligraphyColophonPresentation {
    val visit = if (approached || jump != null) rememberDetailDiscussionVisit(target, jump) else null
    val support = LocalSupportSources.current
    val signals = LocalMessageSources.current
    val folio = calligraphyColophonPresentation(
        visit?.model, top, { onAction(ShellAction.OpenSignIn()) },
        onReport = support?.let { { id -> onAction(ShellAction.OpenReport(
            CommunityReportTarget(CommunityReportTargetType.COMMENT, id),
        )) } },
        onOpenProfile = { onAction(ShellAction.OpenProfile(it)) },
        onAbandonAttachments = visit?.releaseAttachments,
        onBeginWrite = { if (visit != null) onWrite(visit.model) },
    )
    val observation = jump?.observation
    val acknowledge: (suspend () -> Unit)? = if (top && visit != null && observation != null && signals != null) ({
        if (visit.model.hasUnmarkedObservation()) {
            try {
                signals.value.markNotifications(MessageActor(jump.accountId, jump.revision), observation)
                visit.model.observationMarked()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // An expired observation remains unread until the inbox refreshes it.
            }
        }
    }) else null
    return CalligraphyColophonPresentation(
        rows = folio.rows,
        writer = {
            if (visit != null) CompositionLocalProvider(LocalViewModelStoreOwner provides visit.attachments) {
                folio.writer()
            }
        },
        highlightOffset = folio.highlightOffset,
        onLocated = acknowledge,
        publishedReveal = folio.publishedReveal,
    )
}

/** Retains the underlay's reader state while a discussion is shown and across rotation. */
@Composable
internal fun DetailDiscussion(
    target: DiscussionTarget,
    top: Boolean,
    traced: Modifier,
    onAction: (ShellAction) -> Unit,
    jump: DiscussionJump? = null,
    initiallyOpen: Boolean = false,
    reader: @Composable ((() -> Unit)?) -> Unit,
) {
    val sources = LocalDiscussionSources.current
    val support = LocalSupportSources.current
    val messages = LocalMessageSources.current
    val readerState = rememberSaveableStateHolder()
    var open by rememberSaveable(target.id, target.type) { mutableStateOf(jump != null || initiallyOpen) }
    if ((open || jump != null) && sources != null) {
        val visit = requireNotNull(rememberDetailDiscussionVisit(target, jump))
        val discussion = visit.model
        var confirmLeave by remember { mutableStateOf(false) }
        val leave: () -> Unit = {
            visit.releaseAttachments()
            if (jump == null) open = false else onAction(ShellAction.Back)
        }
        val close = rememberDiscussionExit(discussion, top) {
            val status = discussion.state.value
            if (!status.sending) {
                if (status.attachmentSendPending) confirmLeave = true else leave()
            }
        }
        BackHandler(enabled = top, onBack = close)
        Column(traced.fillMaxSize()) {
            DetailHeader(onBack = close)
            CompositionLocalProvider(LocalViewModelStoreOwner provides visit.attachments) {
                DiscussionPane(
                    model = discussion,
                    onOpenProfile = { onAction(ShellAction.OpenProfile(it, fromComment = true)) },
                    onSignIn = { onAction(ShellAction.OpenSignIn()) },
                    onReport = support?.let { { id -> onAction(ShellAction.OpenReport(CommunityReportTarget(CommunityReportTargetType.COMMENT, id))) } },
                    modifier = Modifier.weight(1f),
                    active = top,
                    onLocated = jump?.observation?.let { observation ->
                        if (messages == null) null
                        else ({ messages.value.markNotifications(MessageActor(jump.accountId, jump.revision), observation) })
                    },
                )
            }
            if (top && confirmLeave) SettingsConfirmDialog(
                text = stringResource(R.string.discussion_confirm_leave_uncertain),
                onDismiss = { confirmLeave = false },
                onConfirm = {
                    confirmLeave = false
                    discussion.abandonAttachmentRetry()
                    leave()
                },
            )
        }
    } else {
        readerState.SaveableStateProvider("detail-reading") {
            reader(if (sources == null) null else ({ open = true }))
        }
    }
}

/**
 * The Detail ViewModel of [catalogId] in [owner] (the Detail layer's store): created there on
 * first use, then shared, so the Viewer above the Detail reads the same record.
 */
@Composable
internal fun detailViewModel(catalogId: String, sources: Lazy<DetailSources>, owner: ViewModelStoreOwner?): DetailViewModel {
    val notices = LocalContentActions.current
    val factory = remember(sources, catalogId, notices) {
        viewModelFactory { initializer { DetailViewModel(catalogId, sources.value, onHistoryRefused = notices.historyRefused()) } }
    }
    return if (owner == null) viewModel(factory = factory) else viewModel(viewModelStoreOwner = owner, factory = factory)
}

/**
 * The images of the Detail of [catalogId] for the Viewer above it, read from the Detail's own
 * ViewModel in [owner] (the Detail layer's store). 书法模式 pages right to left, 正常模式 left to
 * right, as the Web Detail Viewer. A Detail that failed or has no image closes the Viewer.
 */
@Composable
internal fun detailViewerResolution(catalogId: String, owner: ViewModelStoreOwner): ViewerResolution {
    val sources = LocalDetailSources.current ?: return ViewerResolution.Pending
    val model = detailViewModel(catalogId, sources, owner)
    val state by model.state.collectAsStateWithLifecycle()
    val layout by model.layout.collectAsStateWithLifecycle()
    return remember(state, layout) {
        when (val current = state) {
            is DetailUiState.Loaded -> {
                val media = current.detail.media
                if (media.isEmpty()) {
                    ViewerResolution.Unavailable
                } else {
                    ViewerResolution.Ready(
                        ViewerContent(
                            images = media.map { item ->
                                ViewerImage(
                                    ImageMedia(item.id, item.responsive, item.placeholderColor), item.alt,
                                    item.deepZoom?.takeIf { it.width > 0 && it.height > 0 }
                                        ?.let { CatalogViewerZoom(it.catalogId, it.width, it.height) },
                                )
                            },
                            rightToLeft = layout == FeedLayout.SINGLE,
                        ),
                    )
                }
            }
            is DetailUiState.Failed -> ViewerResolution.Unavailable
            DetailUiState.Opening, DetailUiState.Loading -> ViewerResolution.Pending
        }
    }
}

private class FirstFrame {
    var drawn = false
}

/** Ends the DetailOpen trace of [identity] in the first frame drawn (P3), for a Catalog or work Detail. */
@Composable
internal fun Modifier.endTraceOnFirstFrame(identity: String): Modifier {
    val frame = remember(identity) { FirstFrame() }
    return drawWithContent {
        drawContent()
        if (!frame.drawn) {
            frame.drawn = true
            DetailOpenTrace.end(identity)
        }
    }
}

/**
 * The stateless Detail: the header with 返回 in every state, then the page color while the stored
 * copy is read, the skeleton, one of the three truthful states (重试 on the unavailable and
 * unexpected-error states, M33), or the record in the composition of [layout]: 书法模式 the
 * Calligraphy Detail, 正常模式 the Hero.
 */
@Composable
internal fun DetailScreen(
    state: DetailUiState,
    layout: FeedLayout,
    viewerMediaId: String?,
    onBack: () -> Unit,
    onOpenViewer: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenDiscussion: (() -> Unit)? = null,
    more: (@Composable () -> Unit)? = null,
    colophon: (@Composable (Boolean) -> CalligraphyColophonPresentation)? = null,
    openColophon: Boolean = false,
) {
    Column(modifier.fillMaxSize()) {
        DetailHeader(
            onBack,
            onOpenDiscussion = onOpenDiscussion.takeIf { state is DetailUiState.Loaded },
            more = more.takeIf { state is DetailUiState.Loaded },
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (state) {
                DetailUiState.Opening -> Unit
                DetailUiState.Loading -> DetailSkeleton()
                is DetailUiState.Failed -> DetailMessage(state.failure, onRetry.takeIf { state.retryable })
                is DetailUiState.Loaded -> when (layout) {
                    FeedLayout.SINGLE -> CalligraphyDetail(state.detail, viewerMediaId, onOpenViewer, colophon, openColophon)
                    FeedLayout.DOUBLE -> HeroDetail(state.detail, viewerMediaId, onOpenViewer)
                }
            }
        }
    }
}

/** The header keeps the same height when optional actions become available. */
@Composable
internal fun DetailHeader(
    onBack: () -> Unit,
    onOpenDiscussion: (() -> Unit)? = null,
    more: (@Composable () -> Unit)? = null,
) {
    val colors = ArtVennDesign.colors
    val rule = colors.getValue("border-subtle")
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = HeaderMinHeight)
            .background(colors.getValue("background-page"))
            .drawBehind {
                val y = size.height - Rule.toPx() / 2f
                drawLine(rule, Offset(0f, y), Offset(size.width, y), Rule.toPx())
            }
            .padding(horizontal = HeaderPaddingInline, vertical = HeaderPaddingBlock),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderButton(
            ArtVennIcons.Back, stringResource(R.string.detail_back), onBack,
            tint = colors.getValue("text-primary"),
        )
        Spacer(Modifier.weight(1f))
        if (onOpenDiscussion != null) {
            HeaderButton(
                ArtVennIcons.PostComment, stringResource(R.string.discussion_title), onOpenDiscussion,
                modifier = Modifier.testTag("detail-comments-open"),
            )
        }
        more?.invoke()
    }
}

@Composable
private fun HeaderButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = ArtVennDesign.colors.getValue("text-secondary"),
) {
    Box(
        modifier.size(HeaderTarget).clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(HeaderIcon))
    }
}

@Composable
internal fun DetailMoreMenu(
    entry: @Composable (Boolean) -> TimelineEntryLink?,
    onOpenTimeline: (String) -> Unit,
    onReport: (() -> Unit)?,
    onManage: (() -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val link = entry(expanded || (onManage == null && onReport == null))
    if (link == null && onManage == null && onReport == null) return
    Box {
        HeaderButton(ArtVennIcons.ProfileMore, stringResource(R.string.profile_more_actions), { expanded = true })
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            containerColor = ArtVennDesign.colors.getValue("background-elevated"),
        ) {
            if (onManage != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.publishing_manage_work), style = ArtVennDesign.type("body-small")) },
                    onClick = {
                        expanded = false
                        onManage()
                    },
                )
            }
            if (onReport != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.support_report), style = ArtVennDesign.type("body-small")) },
                    onClick = {
                        expanded = false
                        onReport()
                    },
                )
            }
            // Append a late link without moving the action under a finger.
            if (link != null) {
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(R.string.detail_timeline_entry, link.fullTitle),
                            style = ArtVennDesign.type("body-small"), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                    },
                    onClick = {
                        expanded = false
                        onOpenTimeline(link.id)
                    },
                )
            }
        }
    }
}

/** The window height in dp, for the Web's `dvh`/`svh` shares. */
@Composable
internal fun windowHeight(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

/** The loading skeleton (the 正在加载资料 status): media, title and two text bars, static. */
@Composable
internal fun DetailSkeleton() {
    val colors = ArtVennDesign.colors
    val muted = colors.getValue("background-muted")
    val elevated = colors.getValue("background-elevated")
    val bar = Brush.horizontalGradient(0.25f to muted, 0.5f to elevated, 0.75f to muted)
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    val label = stringResource(R.string.detail_loading)
    val height = windowHeight()
    Column(
        Modifier
            .fillMaxWidth()
            .widthIn(max = MessageMaxWidth)
            .padding(SkeletonPadding)
            .clearAndSetSemantics {
                contentDescription = label
                liveRegion = LiveRegionMode.Polite
            },
        verticalArrangement = Arrangement.spacedBy(SkeletonGap),
    ) {
        Box(Modifier.fillMaxWidth().height(min(height * SKELETON_MEDIA_SHARE, SkeletonMediaMax)).clip(shape).background(bar))
        Box(Modifier.padding(top = SkeletonTitleGap).fillMaxWidth(SKELETON_TITLE_WIDTH).height(SkeletonTitle).clip(shape).background(bar))
        Box(Modifier.fillMaxWidth().height(SkeletonBar).clip(shape).background(bar))
        Box(Modifier.fillMaxWidth().height(SkeletonBar).clip(shape).background(bar))
    }
}

/**
 * `DetailMessage`: the title (h1) and description, a status, or an alert for the unexpected error;
 * [onRetry], when given, adds the 重试 button below (the list footer's button, M33).
 */
@Composable
internal fun DetailMessage(failure: DetailFailure, onRetry: (() -> Unit)?) {
    val colors = ArtVennDesign.colors
    val (title, text) = when (failure) {
        DetailFailure.NOT_FOUND -> R.string.detail_not_found_title to R.string.detail_not_found_text
        DetailFailure.UNAVAILABLE -> R.string.detail_unavailable_title to R.string.detail_unavailable_text
        DetailFailure.UNEXPECTED_ERROR -> R.string.detail_error_title to R.string.detail_error_text
    }
    val alert = failure == DetailFailure.UNEXPECTED_ERROR
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = MessageMaxWidth)
                .fillMaxWidth()
                .heightIn(min = windowHeight() * MESSAGE_MIN_HEIGHT)
                .padding(horizontal = SkeletonPadding)
                .semantics { liveRegion = if (alert) LiveRegionMode.Assertive else LiveRegionMode.Polite },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(title),
                color = colors.getValue("text-primary"),
                style = ArtVennDesign.type("page-title"),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(bottom = MessageTitleGap).semantics { heading() },
            )
            Text(
                text = stringResource(text),
                color = colors.getValue("text-secondary"),
                style = ArtVennDesign.type("body"),
                textAlign = TextAlign.Center,
            )
            if (onRetry != null) {
                FooterButton(
                    text = stringResource(R.string.retry),
                    enabled = true,
                    onClick = onRetry,
                    modifier = Modifier.padding(top = MessageTitleGap),
                )
            }
        }
    }
}
