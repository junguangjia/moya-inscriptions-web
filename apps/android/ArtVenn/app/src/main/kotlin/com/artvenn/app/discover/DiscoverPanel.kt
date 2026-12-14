package com.artvenn.app.discover

import androidx.activity.compose.ReportDrawn
import androidx.activity.compose.ReportDrawnWhen
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.shell.HomeReselect
import com.artvenn.app.catalog.CatalogMasonry
import com.artvenn.app.catalog.InscriptionCard
import com.artvenn.app.catalog.ReaderPositionEffect
import com.artvenn.app.catalog.inscriptionsFailureMessage
import com.artvenn.app.data.DiscoverSources
import com.artvenn.app.discussion.LocalFeedColophonStageReveal
import com.artvenn.app.discussion.LocalFeedColophonVisitStore
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.LocalCoordinatedInlineImages
import com.artvenn.app.media.LocalDiscoverGalleryLookAhead
import com.artvenn.app.media.LocalDiscoverPost
import com.artvenn.app.viewer.ViewerContent
import com.artvenn.app.viewer.ViewerImage
import com.artvenn.app.viewer.ViewerResolution
import com.artvenn.designsystem.ArtVennCardDefaults
import com.artvenn.designsystem.ArtVennEmptyLine
import com.artvenn.designsystem.ArtVennErrorLine
import com.artvenn.designsystem.ArtVennLoadingLine
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.CardText
import com.artvenn.reading.DiscoverEntry
import com.artvenn.reading.DiscoverFailure
import com.artvenn.reading.DiscoverFeedState
import com.artvenn.reading.DiscoverRow
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.FeedPostMedia
import com.artvenn.reading.FeedPostParts
import com.artvenn.reading.PostStage

/**
 * The reads, stores and preferences of 发现 for the composition: a lazy handle, so nothing is built
 * before 发现 first composes (P5). Null (shell tests without data) shows the loading line and
 * sends nothing.
 */
val LocalDiscoverSources = staticCompositionLocalOf<Lazy<DiscoverSources>?> { null }

/** The test tag of the 书法模式 post list. */
internal const val DISCOVER_POSTS_TAG = "discover-posts"

/** The test tag of the 正常模式 card grid (around its masonry), for the P2 benchmark. */
internal const val DISCOVER_CARDS_TAG = "discover-cards"

private const val INTEREST_KEY = "interest-card"
private const val FOOTER_KEY = "footer"

/** The lazy-list key of a row (the masonry prefixes its own keys the same way). */
internal fun discoverRowKey(row: DiscoverRow<DiscoverEntry>): String = when (row) {
    is DiscoverRow.Card -> row.item.key
    DiscoverRow.InterestCard -> INTEREST_KEY
}

/** The image a feed Viewer shows of the post [target] (M26): that post's stage follows it. */
@Immutable
data class ViewingImage(val target: ContentTarget, val mediaId: String)

/**
 * The 发现 feed's slot in the Home pager (M01, M09, M11 to M17, M28, M33, N01, N08). [active] is
 * true while 发现 is the selected feed of the visible 首页 with no layer above. A Catalog item opens
 * its Detail through [onOpenDetail], a work its Detail through [onOpenWorkDetail]; a work post's
 * header opens its author's profile through [onOpenProfile]; a post image opens the feed Viewer
 * through [onOpenViewer], and
 * while it is open ([viewing]) that post's stage follows the Viewer's image, so Back returns to it.
 * The activity is reported fully drawn in the frame that first shows the restored cards, or the
 * loading state when there are none (M01, P1).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverPanel(
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenDetail: (String) -> Unit,
    onOpenWorkDetail: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    onOpenViewer: (ContentTarget, String) -> Unit,
    modifier: Modifier = Modifier,
    viewing: ViewingImage? = null,
    onOpenComments: (ContentTarget) -> Unit = {},
    onSignInForColophon: () -> Unit = {},
    onReportColophon: ((String) -> Unit)? = null,
    onReportLiveWork: ((String) -> Unit)? = null,
) {
    val sources = LocalDiscoverSources.current
    if (sources == null) {
        ReportDrawn()
        Box(modifier.fillMaxSize().padding(contentPadding)) { ArtVennLoadingLine(stringResource(R.string.loading)) }
        return
    }
    val factory = remember(sources) { viewModelFactory { initializer { DiscoverViewModel(sources.value) } } }
    val viewModel: DiscoverViewModel = viewModel(factory = factory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = key(state.feed.resetCount) { rememberLazyListState() }
    val gridState = key(state.feed.resetCount) { rememberLazyStaggeredGridState() }
    VisibleCardTracking(active, viewModel, { on, resumed -> viewModel.setActive(on, resumed) }, viewModel::reportVisibleKeys) {
        when (state.layout) {
            FeedLayout.SINGLE -> if (listState.isScrollInProgress) null else listState.layoutInfo.visibleItemsInfo.map { it.key }
            FeedLayout.DOUBLE -> if (gridState.isScrollInProgress) null else gridState.layoutInfo.visibleItemsInfo.map { it.key }
        }
    }
    val width = remember { mutableIntStateOf(0) }
    val refresh: () -> Unit = { if (active) viewModel.refresh() }
    when (state.layout) {
        FeedLayout.SINGLE -> HomeReselect(active, listState, refresh)
        FeedLayout.DOUBLE -> HomeReselect(active, gridState, refresh)
    }
    if (active && viewing == null) DiscoverLeadImage(viewModel, listState, width, contentPadding)
    ReportDrawnWhen { state.restored }
    CompositionLocalProvider(
        LocalFeedColophonVisitStore provides viewModel.colophonVisits,
        LocalCoordinatedInlineImages provides active,
    ) {
        PullToRefreshBox(
            isRefreshing = state.feed.refreshing,
            onRefresh = refresh,
            modifier = modifier.fillMaxSize(),
        ) {
            DiscoverContent(
                state = state,
                active = active,
                contentPadding = contentPadding,
                policyUrl = sources.value.privacyPolicyUrl,
                intents = viewModel,
                onOpenDetail = onOpenDetail,
                onOpenViewer = onOpenViewer,
                modifier = Modifier.onSizeChanged { width.intValue = it.width },
                listState = listState,
                gridState = gridState,
                viewing = viewing,
                onOpenWorkDetail = onOpenWorkDetail,
                onOpenProfile = onOpenProfile,
                onOpenComments = onOpenComments,
                onSignInForColophon = onSignInForColophon,
                onReportColophon = onReportColophon,
                onReportLiveWork = onReportLiveWork,
            )
        }
    }
}

/**
 * The images of the 发现 post [target] for the feed Viewer (M26), read from the 发现 ViewModel in
 * [owner] (the store the panel uses): the post's gallery (or its image) in card order with only the
 * renditions the card lists, labelled with the post's label, paged right to left. Until the stored
 * cards are restored and while the first page loads, it is pending; a post that is not in the feed
 * then closes the Viewer.
 */
@Composable
internal fun feedViewerResolution(target: ContentTarget, owner: ViewModelStoreOwner?): ViewerResolution {
    val sources = LocalDiscoverSources.current ?: return ViewerResolution.Pending
    val factory = remember(sources) { viewModelFactory { initializer { DiscoverViewModel(sources.value) } } }
    val model: DiscoverViewModel = if (owner == null) viewModel(factory = factory) else viewModel(viewModelStoreOwner = owner, factory = factory)
    val state by model.state.collectAsStateWithLifecycle()
    val untitled = stringResource(R.string.card_untitled_work)
    return remember(state.restored, state.feed, target, untitled) {
        val card = state.feed.entries.lastOrNull { it.card.target == target }?.card
        val images = card?.let(FeedPostMedia::images).orEmpty()
        when {
            !state.restored -> ViewerResolution.Pending
            card == null && (state.feed.loading || state.feed.firstLoadDue) -> ViewerResolution.Pending
            card == null || images.isEmpty() -> ViewerResolution.Unavailable
            else -> {
                val label = CardText.label(card) ?: untitled
                ViewerResolution.Ready(
                    ViewerContent(
                        images = images.map { ViewerImage(ImageMedia(it.id, it.responsive, it.placeholderColor), label) },
                        rightToLeft = true,
                    ),
                )
            }
        }
    }
}

/**
 * The stateless 发现 feed in the layout the setting chooses, switched at once (M09): 书法模式 posts
 * in one column, or 正常模式 two-column cards (aligned-rows masonry), each with its own scroll
 * position, the interest card after the sixth card and the states below.
 */
@Composable
internal fun DiscoverContent(
    state: DiscoverUiState,
    active: Boolean,
    contentPadding: PaddingValues,
    policyUrl: String?,
    intents: DiscoverIntents,
    onOpenDetail: (String) -> Unit,
    onOpenViewer: (ContentTarget, String) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    gridState: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
    viewing: ViewingImage? = null,
    onOpenWorkDetail: (String) -> Unit = {},
    onOpenProfile: (String) -> Unit = {},
    onOpenComments: (ContentTarget) -> Unit = {},
    onSignInForColophon: () -> Unit = {},
    onReportColophon: ((String) -> Unit)? = null,
    onReportLiveWork: ((String) -> Unit)? = null,
) {
    // The stored cards are restored within milliseconds of the first frame (their file and the
    // queue record were read while the splash showed); until then the panel stays blank rather
    // than flashing the loading line before cached cards.
    if (!state.restored) {
        Box(modifier.fillMaxSize())
        return
    }
    val feed = state.feed
    // The restored cards can warm public image variants while the queue refreshes.
    val canLookAhead = active && feed.entries.isNotEmpty() && (feed.failure == null || feed.refreshFailed)
    val rows = remember(feed.entries, state.interestCard != null) { state.rows }
    val label = stringResource(R.string.discover_list_label)
    val footer: @Composable () -> Unit = { DiscoverFooter(feed) }
    // A Catalog record opens its Detail, a work its work Detail (A2a, N05 and N08).
    val openContent = { entry: DiscoverEntry ->
        val target = entry.card.target
        when (target.type) {
            ContentTargetType.CATALOG -> ({ onOpenDetail(target.id) })
            ContentTargetType.WORK -> ({ onOpenWorkDetail(target.id) })
            ContentTargetType.UNKNOWN -> null
        }
    }
    Column(modifier.fillMaxSize()) {
        // A retry inserted into the last lazy item can land under the floating dock.
        // Keep failures actionable above either layout, even when scrolled to its end.
        feed.failure?.let { DiscoverReadError(it, intents::retry) }
        when (state.layout) {
            FeedLayout.SINGLE -> {
                KeepTopOnNewRows(rows, listState::restsAtTop) { listState.requestScrollToItem(0) }
                ListPositionEffect(listState, intents::reportPosition)
                DiscoverLoadAhead(active, rows, feed, intents) {
                    val info = listState.layoutInfo
                    val last = info.visibleItemsInfo.lastOrNull { it.index < rows.size }
                    info.totalItemsCount == rows.size + 1 && last != null && last.index >= rows.size - 3 &&
                        last.key == "card:${discoverRowKey(rows[last.index])}" &&
                        (feed.canLoadMore || listState.canScrollBackward || !listState.canScrollForward)
                }
                PassedTrackingEffect(active, rows, feed.cursor, listState::passedFrame, intents::reportPassed)
                InterestPositionEffect(active, { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }, intents::reportInterestPositionNear)
                val postWindow = rememberDiscoverPostWindow(listState, rows, contentPadding)
                DiscoverPostLookAhead(canLookAhead, postWindow)
                val viewportTop = remember { mutableFloatStateOf(Float.NaN) }
                val revealStage: suspend (Float) -> Unit = remember(listState) {
                    { top ->
                        val delta = top - viewportTop.floatValue
                        if (delta.isFinite()) listState.scrollBy(delta)
                    }
                }
                LazyColumn(
                    state = listState,
                    // A native stretch adds a fullscreen render layer to the reading feed.
                    overscrollEffect = null,
                    contentPadding = contentPadding,
                    verticalArrangement = Arrangement.spacedBy(ArtVennCardDefaults.FeedGap),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(DISCOVER_POSTS_TAG)
                        .onGloballyPositioned { viewportTop.floatValue = it.positionInWindow().y }
                        .semantics { contentDescription = label },
                ) {
                    items(rows, key = { "card:${discoverRowKey(it)}" }, contentType = ::postContentType) { row ->
                        when (row) {
                            is DiscoverRow.Card -> CompositionLocalProvider(
                                LocalFeedColophonStageReveal provides revealStage,
                                LocalDiscoverGalleryLookAhead provides (canLookAhead && postWindow.value?.primaryKey == row.item.key),
                                LocalDiscoverPost provides true,
                            ) {
                                DiscoverPost(
                                    card = row.item.card,
                                    onOpenContent = openContent(row.item) ?: {},
                                    onOpenProfile = onOpenProfile,
                                    onOpenViewer = { _, mediaId -> onOpenViewer(row.item.card.target, mediaId) },
                                    viewerMediaId = viewing?.takeIf { it.target == row.item.card.target }?.mediaId,
                                    active = active,
                                    onOpenComments = { onOpenComments(row.item.card.target) },
                                    onSignInForColophon = onSignInForColophon,
                                    onReportColophon = onReportColophon,
                                    onReportLiveWork = onReportLiveWork,
                                )
                            }
                            DiscoverRow.InterestCard -> state.interestCard?.let { InterestCard(it, policyUrl, intents) }
                        }
                    }
                    item(key = FOOTER_KEY, contentType = FOOTER_KEY) { footer() }
                }
            }
            FeedLayout.DOUBLE -> {
                KeepTopOnNewRows(rows, gridState::restsAtTop) { gridState.requestScrollToItem(0) }
                ReaderPositionEffect(gridState, intents::reportPosition)
                DiscoverLoadAhead(active, rows, feed, intents) {
                    val info = gridState.layoutInfo
                    val last = info.visibleItemsInfo.filter { it.index < rows.size }.maxByOrNull { it.index }
                    info.totalItemsCount == rows.size + 1 && last != null && last.index >= rows.size - 5 &&
                        last.key == "card:${discoverRowKey(rows[last.index])}" &&
                        (feed.canLoadMore || gridState.canScrollBackward || !gridState.canScrollForward)
                }
                PassedTrackingEffect(active, rows, feed.cursor, gridState::passedFrame, intents::reportPassed)
                InterestPositionEffect(active, { gridState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } }, intents::reportInterestPositionNear)
                CatalogMasonry(
                    items = rows,
                    key = ::discoverRowKey,
                    contentType = ::cardContentType,
                    wantsSpan = { it is DiscoverRow.InterestCard },
                    state = gridState,
                    contentPadding = contentPadding,
                    label = label,
                    modifier = Modifier.fillMaxSize().testTag(DISCOVER_CARDS_TAG),
                    spanAtAlignedRows = true,
                    footer = footer,
                    lookAhead = { slot -> DiscoverCardLookAhead(canLookAhead, gridState, rows, slot) },
                ) { row, slotWidthPx, span ->
                    when (row) {
                        // A Catalog card opens its Detail, a work card its work Detail (N05).
                        is DiscoverRow.Card -> InscriptionCard(row.item.card, slotWidthPx, span, openContent(row.item))
                        DiscoverRow.InterestCard -> state.interestCard?.let { InterestCard(it, policyUrl, intents) }
                    }
                }
            }
        }
    }
}

private fun postContentType(row: DiscoverRow<DiscoverEntry>): String = when (row) {
    DiscoverRow.InterestCard -> INTEREST_KEY
    is DiscoverRow.Card -> when (FeedPostParts.stage(row.item.card)) {
        PostStage.IMAGES -> "post-images"
        PostStage.MISSING -> "post-missing"
        PostStage.NONE -> "post-text"
    }
}

private fun cardContentType(row: DiscoverRow<DiscoverEntry>): String = when (row) {
    DiscoverRow.InterestCard -> INTEREST_KEY
    is DiscoverRow.Card -> if (CardText.textOnly(row.item.card)) "discover-text" else "discover-card"
}

/** The stable footer slot also serves as an anchor for empty and error states. */
@Composable
private fun DiscoverFooter(feed: DiscoverFeedState, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (feed.empty && !feed.canLoadMore) ArtVennEmptyLine(stringResource(R.string.inscriptions_empty))
        if (feed.entries.isEmpty() && !feed.refreshing && (feed.loading || feed.firstLoadDue)) {
            ArtVennLoadingLine(stringResource(R.string.loading))
        }
    }
}

@Composable
private fun DiscoverReadError(failure: DiscoverFailure, onRetry: () -> Unit) {
    ArtVennErrorLine(
        message = stringResource(inscriptionsFailureMessage(failure.kind)),
        retryLabel = stringResource(if (failure.restart) R.string.inscriptions_restart else R.string.retry),
        onRetry = onRetry,
    )
}
