package com.artvenn.app.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.artvenn.app.R
import com.artvenn.app.article.ArticleEditorEntry
import com.artvenn.app.article.ArticleEditorLayer
import com.artvenn.app.editorial.EditorialDetailLayer
import com.artvenn.app.editorial.articleViewerResolution
import com.artvenn.app.editorial.TimelineLayer
import com.artvenn.app.actions.LocalSignInEntry
import com.artvenn.app.detail.DetailLayer
import com.artvenn.app.detail.WorkDetailLayer
import com.artvenn.app.profile.AvatarEditorLayer
import com.artvenn.app.profile.BackgroundEditorLayer
import com.artvenn.app.profile.ProfileLayer
import com.artvenn.app.detail.detailViewerResolution
import com.artvenn.app.detail.workDetailViewerResolution
import com.artvenn.app.discover.feedViewerResolution
import com.artvenn.app.publishing.PublishingLayer
import com.artvenn.app.publishing.QueuedPublication
import com.artvenn.app.publishing.QueuedPublicationStatus
import com.artvenn.app.discussion.ThreadProposalLayer
import com.artvenn.app.discussion.ThreadDetailLayer
import com.artvenn.app.messages.CommunitySupportLayer
import com.artvenn.app.messages.MessageCenterLayer
import com.artvenn.app.messages.title
import com.artvenn.app.search.SearchLayer
import com.artvenn.app.settings.SettingsLayer
import com.artvenn.app.signin.SignInLayer
import com.artvenn.app.viewer.ViewerLayer
import com.artvenn.app.viewer.ViewerResolution
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.isArtVennTabletWindow

/**
 * The open layers, bottom to top, as full-screen state-driven surfaces above the shell.
 * Every layer stays composed under the one above it (Search keeps its results and scroll
 * beneath a Detail), but only the top one is drawn and exposed to accessibility. Each layer's
 * saveable state lives under its identity and is dropped once the layer closes, so the same
 * record opens fresh next time.
 */
@Composable
internal fun LayerHost(
    layers: List<ShellLayer>,
    onAction: (ShellAction) -> Unit,
    backdrop: TimelineBackdrop? = null,
    fromHomeTimeline: Boolean = false,
) {
    val holder = rememberSaveableStateHolder()
    val stores: LayerViewModelStores = viewModel()
    // The shell's own store, where the 发现 feed keeps its ViewModel (the feed Viewer reads it).
    val shellOwner = LocalViewModelStoreOwner.current
    val queued = stores.queued
    ForgetClosedLayers(holder, stores, layers)
    if (queued != null) {
        QueuedPublicationStatus(
            // An edit layer only shows a wait notice while a queue is held, never the queued model.
            queued, visible = layers.isEmpty(), editorOpen = layers.any { it is ShellLayer.Publishing && it.editDraftId == null },
            onOpen = { onAction(ShellAction.OpenPublishing()) },
            onFinished = { if (stores.queued === queued) stores.queued = null },
        )
    }
    // A held queue that stopped without a receipt failed and waits for its editor.
    val queueFailed = queued?.let { held ->
        val queue by held.model.state.collectAsStateWithLifecycle()
        !queue.queued && queue.receipt == null
    } == true
    // The Detail like and double tap of a guest open the sign-in layer over the Detail (A2b B01).
    val signIn = remember(onAction) { { onAction(ShellAction.OpenSignIn()) } }
    layers.forEachIndexed { index, layer ->
        key(layer.identity) {
            val top = index == layers.lastIndex
            holder.SaveableStateProvider(layer.identity) {
                // Each layer owns its ViewModels: they survive rotation and the layers above, and
                // are cleared when the layer closes.
                CompositionLocalProvider(
                    LocalViewModelStoreOwner provides stores.ownerFor(layer.identity),
                    LocalSignInEntry provides signIn,
                ) {
                    val capture = backdrop?.takeIf {
                        index == layers.lastIndex - 1 && layer is ShellLayer.Detail &&
                            it.source == TimelineBackdropSource.CATALOG_DETAIL
                    }
                    val timelineFrosted = top && layer is ShellLayer.TimelineEntry && backdrop != null
                    LayerSurface(layer, top, capture, timelineFrosted) {
                        when (layer) {
                            is ShellLayer.ArticleAuthoring -> ArticleEditorLayer(
                                layer.entry, top, openPublic = { onAction(ShellAction.OpenEditorialDetail(it)) },
                            ) {
                                onAction(ShellAction.CloseLayer(layer.identity))
                            }
                            // Search keeps its model in the shell's store: closing keeps its results.
                            ShellLayer.Search -> SearchLayer(top, shellOwner, onAction)
                            is ShellLayer.Messages -> MessageCenterLayer(layer, top, onAction)
                            is ShellLayer.Support -> CommunitySupportLayer(layer, top, onAction)
                            is ShellLayer.Settings -> SettingsLayer(layer, onAction, top)
                            is ShellLayer.Detail -> DetailLayer(layer, viewerMediaId(layers, index, layer), onAction, top = top)
                            is ShellLayer.WorkDetail -> WorkDetailLayer(layer, workViewerMediaId(layers, index, layer), onAction, top = top)
                            is ShellLayer.Profile -> ProfileLayer(layer, top, onAction, shellOwner)
                            is ShellLayer.Viewer -> ViewerLayer(layer, viewerResolution(layer, shellOwner, stores), onAction, top = top)
                            is ShellLayer.SignIn -> SignInLayer(layer, onAction)
                            is ShellLayer.TimelineEntry -> TimelineLayer(
                                layer.entryId, top, { onAction(ShellAction.CloseLayer(layer.identity)) },
                                { onAction(ShellAction.OpenDetail(it)) }, { onAction(ShellAction.OpenWorkDetail(it)) },
                                onPublish = { onAction(ShellAction.OpenPublishing(timelineEntryId = layer.entryId)) },
                            )
                            is ShellLayer.EditorialDetail -> {
                                val next = layers.getOrNull(index + 1) as? ShellLayer.Viewer
                                val viewer = next?.owner as? ViewerOwner.EditorialArticle
                                EditorialDetailLayer(layer, top, onAction, viewerOpen = viewer?.identity == layer.identity)
                            }
                            is ShellLayer.AvatarEditor -> AvatarEditorLayer(layer, onAction)
                            is ShellLayer.Publishing -> PublishingLayer(
                                layer, top, onAction, fromTimeline = fromHomeTimeline && index == 0, queueActive = queued != null,
                                queueFailed = queueFailed,
                            ) { model, actor -> stores.queued = QueuedPublication(model, actor) }
                            ShellLayer.ThreadProposal -> ThreadProposalLayer(top, onAction)
                            is ShellLayer.ThreadDetail -> ThreadDetailLayer(layer, top, onAction)
                            ShellLayer.BackgroundEditor -> BackgroundEditorLayer(onAction)
                        }
                    }
                }
            }
        }
    }
}

/** The owner's images: a Detail's from its Detail layer's store, a post's from the shell's. */
@Composable
private fun viewerResolution(layer: ShellLayer.Viewer, shellOwner: ViewModelStoreOwner?, stores: LayerViewModelStores): ViewerResolution =
    when (val owner = layer.owner) {
        is ViewerOwner.Detail -> detailViewerResolution(owner.catalogId, stores.ownerFor(owner.identity))
        is ViewerOwner.WorkDetail -> workDetailViewerResolution(owner.workId, stores.ownerFor(owner.identity), layer.mediaId)
        is ViewerOwner.EditorialArticle -> articleViewerResolution(owner, stores.ownerFor(owner.identity))
        is ViewerOwner.FeedPost -> feedViewerResolution(owner.target, shellOwner)
    }

/** The image of the Viewer open over the Detail at [index], so its Carousel follows the Viewer (M25). */
private fun viewerMediaId(layers: List<ShellLayer>, index: Int, detail: ShellLayer.Detail): String? {
    val viewer = layers.getOrNull(index + 1) as? ShellLayer.Viewer ?: return null
    return viewer.mediaId.takeIf { viewer.owner == ViewerOwner.Detail(detail.catalogId) }
}

/** The image of the Viewer open over the work Detail at [index], so its stage follows the Viewer (N07). */
private fun workViewerMediaId(layers: List<ShellLayer>, index: Int, detail: ShellLayer.WorkDetail): String? {
    val viewer = layers.getOrNull(index + 1) as? ShellLayer.Viewer ?: return null
    return viewer.mediaId.takeIf { viewer.owner == ViewerOwner.WorkDetail(detail.workId) }
}

@Composable
private fun ForgetClosedLayers(holder: SaveableStateHolder, stores: LayerViewModelStores, layers: List<ShellLayer>) {
    val open = layers.map(ShellLayer::identity)
    val seen = remember { mutableSetOf<String>() }
    LaunchedEffect(open, stores.queued) {
        // Runs after the closed layers left composition and saved their state.
        val closed = seen - open.toSet()
        closed.forEach(holder::removeState)
        stores.retain(open.toSet())
        seen.clear()
        seen.addAll(open)
    }
}

/** The ViewModel stores of the open layers, kept across configuration changes by the activity. */
internal class LayerViewModelStores : ViewModel() {
    private val owners = HashMap<String, ViewModelStoreOwner>()

    // Reopening the composer attaches to the same model while a confirmed upload runs.
    var queued by mutableStateOf<QueuedPublication?>(null)

    /** The identities of the layers that have a store (the P5 startup test reads it: none at launch). */
    internal val storeIdentities: Set<String> get() = owners.keys.toSet()

    fun ownerFor(identity: String): ViewModelStoreOwner = owners.getOrPut(identity) {
        val store = ViewModelStore()
        object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = store
        }
    }

    /** Clears the stores of layers that are no longer open. */
    fun retain(open: Set<String>) {
        val retained = if (queued != null) open + ShellLayer.Publishing().identity else open
        val closed = owners.keys - retained
        closed.forEach { owners.remove(it)?.viewModelStore?.clear() }
    }

    override fun onCleared() {
        owners.values.forEach { it.viewModelStore.clear() }
        owners.clear()
    }
}

@Composable
private fun LayerSurface(
    layer: ShellLayer,
    top: Boolean,
    capture: TimelineBackdrop?,
    timelineFrosted: Boolean,
    content: @Composable () -> Unit,
) {
    // The Detail's pane title is the Web dialog's aria-label (catalog-detail-screen.tsx, also for
    // a work); the profile's is the author profile's region label (author-profile.tsx).
    val label = when (layer) {
        is ShellLayer.ArticleAuthoring -> stringResource(when (layer.entry) {
            ArticleEditorEntry.NEW -> R.string.article_editor_create
            ArticleEditorEntry.DRAFTS -> R.string.article_editor_drafts
            ArticleEditorEntry.CONNECTIONS -> R.string.article_agent_connections
        })
        ShellLayer.Search -> stringResource(R.string.search_dialog_label)
        is ShellLayer.Messages -> stringResource(R.string.messages_title)
        is ShellLayer.Support -> stringResource(layer.destination.title)
        is ShellLayer.Settings -> stringResource(R.string.settings_title)
        is ShellLayer.Detail, is ShellLayer.WorkDetail -> stringResource(R.string.detail_dialog_label)
        is ShellLayer.Profile -> stringResource(R.string.profile_dialog_label)
        is ShellLayer.Viewer -> stringResource(R.string.viewer_label)
        is ShellLayer.SignIn ->
            stringResource(if (layer.addAccount) R.string.signin_title_add_account else R.string.signin_title_sign_in)
        is ShellLayer.AvatarEditor -> stringResource(R.string.avatar_change)
        is ShellLayer.Publishing -> stringResource(R.string.publishing_title)
        ShellLayer.ThreadProposal -> stringResource(R.string.thread_proposal_action)
        is ShellLayer.ThreadDetail -> stringResource(R.string.discussion_tab_threads)
        ShellLayer.BackgroundEditor -> stringResource(R.string.background_title)
        is ShellLayer.TimelineEntry -> stringResource(R.string.home_tab_timeline)
        is ShellLayer.EditorialDetail -> stringResource(if (layer.collection) R.string.a5_collection else R.string.a5_article)
    }
    val exposure = if (top) {
        Modifier.semantics {
            paneTitle = label
            isTraversalGroup = true
        }
    } else {
        Modifier.clearAndSetSemantics { }.then(
            if (capture != null) Modifier.clipToBounds().timelineBackdropSource(capture)
            else Modifier.graphicsLayer { alpha = 0f },
        )
    }
    val readingWidth = isArtVennTabletWindow() &&
        (layer is ShellLayer.Detail || layer is ShellLayer.WorkDetail || layer is ShellLayer.EditorialDetail)
    Box(
        Modifier
            .fillMaxSize()
            .then(exposure)
            .then(
                if (timelineFrosted) {
                    Modifier.background(ArtVennDesign.colors.getValue("background-page").copy(alpha = TIMELINE_PAPER_VEIL_ALPHA))
                } else Modifier.background(ArtVennDesign.colors.getValue("background-page")),
            )
            // A layer is modal: being hit, it keeps every touch from the shell beneath (a sibling
            // is hit-tested only when the one above is not). It does not consume: a consumption
            // in the Main pass would cancel every tap and drag of the layer's own content.
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent()
                }
            }
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter,
    ) {
        val size = if (readingWidth) Modifier.widthIn(max = ArtVennDesign.containers.getValue("reading")) else Modifier
        Box(size.fillMaxSize()) { content() }
    }
}
