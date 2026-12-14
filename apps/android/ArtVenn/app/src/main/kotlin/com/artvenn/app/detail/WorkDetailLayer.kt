package com.artvenn.app.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.artvenn.app.discussion.DiscussionPaneModel
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.discussion.CalligraphyColophonPresentation
import com.artvenn.app.discussion.DiscussionExitBackHandler
import com.artvenn.app.discussion.rememberDiscussionExit
import com.artvenn.app.discussion.LocalDiscussionSources
import com.artvenn.app.editorial.rememberTimelineRelation
import com.artvenn.app.publishing.WorkManagementMenu
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.app.data.LocalContentActions
import com.artvenn.app.data.LocalWorkDetailSources
import com.artvenn.app.data.historyRefused
import com.artvenn.app.data.WorkDetailSources
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.LocalCoordinatedInlineImages
import com.artvenn.app.media.LocalOwnerWorkImageReader
import com.artvenn.app.media.OwnerWorkImageReader
import com.artvenn.app.messages.LocalSupportSources
import com.artvenn.model.CommunityReportTarget
import com.artvenn.model.CommunityReportTargetType
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.viewer.ViewerContent
import com.artvenn.app.viewer.ViewerImage
import com.artvenn.app.viewer.ViewerResolution
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.DetailFailure
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.WorkDetailFailure

/** The test tag (and UiAutomator resource id) of the work Detail layer's root. */
internal const val WORK_DETAIL_LAYER_TAG = "work-detail-layer"

/**
 * The work Detail layer of [layer] (N05 to N07, N15): its ViewModel lives in the layer's own
 * store, so it survives rotation, the Viewer and a profile above it, and is cleared when the layer
 * closes. [viewerMediaId] is the image of the Viewer open above it, which the stage follows. The
 * author row opens the author's profile over it; an image opens the Viewer. The DetailOpen trace
 * ends in the layer's first drawn frame (P3).
 */
@Composable
internal fun WorkDetailLayer(
    layer: ShellLayer.WorkDetail,
    viewerMediaId: String?,
    onAction: (ShellAction) -> Unit,
    top: Boolean = true,
) {
    val sources = LocalWorkDetailSources.current
    var writer by remember(layer.identity) { mutableStateOf<DiscussionPaneModel?>(null) }
    val close = rememberDiscussionExit(writer, top) { onAction(ShellAction.CloseLayer(layer.identity)) }
    DiscussionExitBackHandler(writer, top && viewerMediaId == null, close)
    val openViewer = remember(layer.workId) { { mediaId: String -> onAction(ShellAction.OpenWorkDetailViewer(layer.workId, mediaId)) } }
    val openProfile = remember(onAction) { { authorId: String -> onAction(ShellAction.OpenProfile(authorId)) } }
    val traced = Modifier.testTag(WORK_DETAIL_LAYER_TAG).endTraceOnFirstFrame(layer.identity)
    if (sources == null) {
        WorkDetailScreen(WorkDetailUiState.Loading, FeedLayout.DEFAULT, viewerMediaId, close, openViewer, openProfile, {}, traced)
        return
    }
    val model = workDetailViewModel(layer.workId, sources, LocalViewModelStoreOwner.current, layer.preferOwner)
    val (state, concealed) = model.readerState()
    val layout by model.layout.collectAsStateWithLifecycle()
    val support = LocalSupportSources.current
    val target = DiscussionTarget(DiscussionTargetType.WORK, layer.workId)
    val render: @Composable ((() -> Unit)?, (@Composable (Boolean) -> CalligraphyColophonPresentation)?) -> Unit =
        { openDiscussion, colophon ->
            WorkDetailScreen(
                state, layout, viewerMediaId, close, openViewer, openProfile, model::retry, traced, top = top,
                concealed = concealed,
                onOpenDiscussion = openDiscussion,
                more = {
                    val active = top && viewerMediaId == null
                    val detail = (state as? WorkDetailUiState.Loaded)?.detail
                    if (detail != null) WorkManagementMenu(
                        layer.workId, detail.authorId, active = active,
                        onEditDraft = { onAction(ShellAction.OpenPublishing(editDraftId = it)) },
                        onDelete = close,
                    ) { manage ->
                        if (active) DetailMoreMenu(
                            entry = { requested ->
                                rememberTimelineRelation(ContentTarget(ContentTargetType.WORK, layer.workId), requested)
                            },
                            onOpenTimeline = { onAction(ShellAction.OpenTimelineEntry(it)) },
                            onManage = manage,
                            onReport = support?.let {
                                { onAction(ShellAction.OpenReport(CommunityReportTarget(CommunityReportTargetType.WORK, layer.workId))) }
                            },
                        )
                    }
                },
                colophon = colophon,
                openColophon = layer.openComments || layer.jump != null,
            )
        }
    if (layout == FeedLayout.SINGLE && LocalDiscussionSources.current != null) {
        render(null, { approached -> DetailColophon(target, top, approached, onAction, layer.jump) { writer = it } })
    } else {
        DetailDiscussion(target, top, traced, onAction, jump = layer.jump, initiallyOpen = layer.openComments) {
            render(it, null)
        }
    }
}

/** The work Detail ViewModel of [workId] in [owner] (the layer's store), shared with the Viewer above. */
@Composable
internal fun workDetailViewModel(
    workId: String, sources: Lazy<WorkDetailSources>, owner: ViewModelStoreOwner?, preferOwner: Boolean = false,
): WorkDetailViewModel {
    val notices = LocalContentActions.current
    val factory = remember(sources, workId, notices, preferOwner) {
        viewModelFactory {
            initializer { WorkDetailViewModel(workId, sources.value, onHistoryRefused = notices.historyRefused(), preferOwner = preferOwner) }
        }
    }
    return if (owner == null) viewModel(factory = factory) else viewModel(viewModelStoreOwner = owner, factory = factory)
}

/**
 * The state the current reader may see, and whether the owner's own revision is concealed: another
 * account or revision already fails in [forReader], so a concealed Detail is the same account
 * while its identity is re-checked or unanswered. It stays composed (its places and open state
 * survive the check) but is hidden until the account is confirmed again.
 */
@Composable
private fun WorkDetailViewModel.readerState(): Pair<WorkDetailUiState, Boolean> {
    val current by state.collectAsStateWithLifecycle()
    val reader = identity?.collectAsStateWithLifecycle()?.value
    val safe = current.forReader(reader)
    val concealed = safe is WorkDetailUiState.Loaded && safe.ownerRevision != null &&
        reader?.confirmedAccountId != safe.detail.authorId
    return safe to concealed
}

private fun WorkDetailUiState.Loaded.imageReader(): OwnerWorkImageReader? = ownerRevision?.let { revision ->
    // An owner's revision may mix public derivatives and private relay images.
    val restricted = detail.media.filter { it.responsive.src.startsWith("/api/community/") }.mapTo(mutableSetOf()) { it.id }
    OwnerWorkImageReader(detail.authorId, revision, restricted)
}

/**
 * The images of the work Detail of [workId] for the Viewer above it, from the Detail's own
 * ViewModel in [owner]: only the renditions the work lists (N07), each labelled with the work's
 * label. 书法模式 pages right to left, 正常模式 left to right. A Detail that failed or has no image
 * closes the Viewer.
 */
@Composable
internal fun workDetailViewerResolution(
    workId: String,
    owner: ViewModelStoreOwner,
    mediaId: String? = null,
): ViewerResolution {
    val sources = LocalWorkDetailSources.current ?: return ViewerResolution.Pending
    val model = workDetailViewModel(workId, sources, owner)
    val (safe, concealed) = model.readerState()
    val state = if (concealed) WorkDetailUiState.Loading else safe
    val layout by model.layout.collectAsStateWithLifecycle()
    val untitled = stringResource(R.string.card_untitled_work)
    return remember(state, layout, untitled, mediaId) {
        when (val current = state) {
            is WorkDetailUiState.Loaded -> {
                val detail = current.detail
                // A shared link can refer to a photo added after the cached revision.
                if (current.refreshing && mediaId != null && detail.media.none { it.id == mediaId }) {
                    ViewerResolution.Pending
                } else if (detail.media.isEmpty()) {
                    ViewerResolution.Unavailable
                } else {
                    val label = if (detail.untitled) untitled else detail.title
                    val reader = current.imageReader()
                    ViewerResolution.Ready(
                        ViewerContent(
                            images = detail.media.map { ViewerImage(ImageMedia(it.id, it.responsive, it.placeholderColor, reader?.takeIf { owner -> it.id in owner.mediaIds }), label, livePhoto = it.livePhoto) },
                            rightToLeft = layout == FeedLayout.SINGLE,
                        ),
                    )
                }
            }
            is WorkDetailUiState.Failed -> ViewerResolution.Unavailable
            WorkDetailUiState.Opening, WorkDetailUiState.Loading -> ViewerResolution.Pending
        }
    }
}

/**
 * The stateless work Detail: the header with 返回 in every state, then the page color while the
 * kept copy is read, the skeleton, 未找到这项资料, 暂时无法加载资料 with 重试, or the work in the
 * composition of [layout] (书法模式 the Calligraphy Detail, 正常模式 the Hero, r6 ruling 8).
 */
@Composable
internal fun WorkDetailScreen(
    state: WorkDetailUiState,
    layout: FeedLayout,
    viewerMediaId: String?,
    onBack: () -> Unit,
    onOpenViewer: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    top: Boolean = true,
    concealed: Boolean = false,
    onOpenDiscussion: (() -> Unit)? = null,
    more: (@Composable () -> Unit)? = null,
    colophon: (@Composable (Boolean) -> CalligraphyColophonPresentation)? = null,
    openColophon: Boolean = false,
) {
    Column(modifier.fillMaxSize()) {
        val shown = state is WorkDetailUiState.Loaded && !concealed
        DetailHeader(
            onBack,
            onOpenDiscussion = onOpenDiscussion.takeIf { shown },
            more = more.takeIf { shown },
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (state) {
                WorkDetailUiState.Opening -> Unit
                WorkDetailUiState.Loading -> DetailSkeleton()
                is WorkDetailUiState.Failed -> DetailMessage(
                    when (state.failure) {
                        WorkDetailFailure.NOT_FOUND -> DetailFailure.NOT_FOUND
                        WorkDetailFailure.UNAVAILABLE -> DetailFailure.UNAVAILABLE
                    },
                    onRetry.takeIf { state.retryable },
                )
                is WorkDetailUiState.Loaded -> CompositionLocalProvider(
                    LocalOwnerWorkImageReader provides state.imageReader(),
                    LocalCoordinatedInlineImages provides (top && viewerMediaId == null),
                ) {
                    ConcealableContent(concealed) {
                        when (layout) {
                            FeedLayout.SINGLE -> CalligraphyWorkDetail(
                                state.detail, viewerMediaId, onOpenViewer, onOpenProfile,
                                liveActive = top && !concealed, colophon = colophon, openColophon = openColophon,
                            )
                            FeedLayout.DOUBLE -> HeroWorkDetail(
                                state.detail, viewerMediaId, onOpenViewer, onOpenProfile, liveActive = top && !concealed,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Concealed: the same nodes stay composed, so the reading position survives the identity check,
 * but they are inert under the skeleton: out of the semantics tree, unreachable by pointer or by
 * focus traversal, and a field inside gives up its focus (and so the keyboard).
 */
@Composable
internal fun ConcealableContent(concealed: Boolean, content: @Composable () -> Unit) {
    val focus = LocalFocusManager.current
    var holdsFocus by remember { mutableStateOf(false) }
    LaunchedEffect(concealed) { if (concealed && holdsFocus) focus.clearFocus(force = true) }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize()
                .then(if (concealed) Modifier.clearAndSetSemantics { } else Modifier)
                .focusProperties { if (concealed) onEnter = { cancelFocusChange() } }
                .onFocusChanged { holdsFocus = it.hasFocus }
                .focusGroup(),
        ) { content() }
        if (concealed) {
            Box(
                Modifier
                    .matchParentSize()
                    .background(ArtVennDesign.colors.getValue("background-page"))
                    .pointerInput(Unit) {
                        awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
                    },
            ) { DetailSkeleton() }
        }
    }
}
