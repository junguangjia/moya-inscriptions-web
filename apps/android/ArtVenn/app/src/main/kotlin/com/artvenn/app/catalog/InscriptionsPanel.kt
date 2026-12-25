package com.artvenn.app.catalog

import com.artvenn.app.discover.KeepTopOnNewRows
import com.artvenn.app.discover.VisibleCardTracking
import com.artvenn.app.discover.restsAtTop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.shell.HomeReselect
import com.artvenn.app.data.ListSources
import com.artvenn.designsystem.ArtVennLoadingLine
import com.artvenn.model.CatalogKind
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.CardCover
import com.artvenn.reading.CardText
import com.artvenn.reading.InscriptionListState
import com.artvenn.reading.identityKey

/**
 * The reads and snapshots of 碑刻 and 书帖 for the composition: a lazy handle, so nothing is built
 * before one of the lists first opens (P5). Null (shell tests without data) shows the loading
 * line and sends nothing.
 */
val LocalListSources = staticCompositionLocalOf<Lazy<ListSources>?> { null }

/** The test tag of the 碑刻 grid (around its masonry), for the P2 and P3 benchmarks. */
internal const val INSCRIPTIONS_GRID_TAG = "inscriptions-grid"

/**
 * The 碑刻 feed's slot in the Home pager (M17, M18, M20, M28, M33). It is composed only once 碑刻
 * has been opened; [active] is true while it is the selected feed of the visible 首页 with no
 * layer above. A Catalog card opens its Detail through [onOpenDetail].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InscriptionsPanel(
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    CatalogFilterPanel(CatalogKind.INSCRIPTION, active, contentPadding, onOpenDetail, modifier) {
        AllInscriptions(active, contentPadding, onOpenDetail)
    }
}

@Composable
private fun AllInscriptions(
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sources = LocalListSources.current
    if (sources == null) {
        Box(modifier.fillMaxSize().padding(contentPadding)) { ArtVennLoadingLine(stringResource(R.string.loading)) }
        return
    }
    val factory = remember(sources) { viewModelFactory { initializer { InscriptionsViewModel(sources.value) } } }
    val viewModel: InscriptionsViewModel = viewModel(factory = factory)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val grid = rememberLazyStaggeredGridState()
    VisibleCardTracking(active, viewModel, { on, resumed -> viewModel.setActive(on, resumed) }, viewModel::reportVisibleKeys) {
        if (grid.isScrollInProgress) null else grid.layoutInfo.visibleItemsInfo.map { it.key }
    }
    RefreshableInscriptions(
        state, active, contentPadding, onOpenDetail, { viewModel.loadMore() }, { viewModel.retry() },
        viewModel::reportPosition, { viewModel.refresh() }, modifier, grid,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RefreshableInscriptions(
    state: InscriptionListState,
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenDetail: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onPosition: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    grid: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
    kind: CatalogKind = CatalogKind.INSCRIPTION,
) {
    val refresh: () -> Unit = { if (active) onRefresh() }
    HomeReselect(active, grid, refresh)
    PullToRefreshBox(
        isRefreshing = state.resetting && state.loading,
        onRefresh = refresh,
        modifier = modifier.fillMaxSize(),
    ) {
        Column(Modifier.fillMaxSize()) {
            if (state.resetting) state.failure?.let { InscriptionsError(it, onRetry) }
            InscriptionsContent(
                state, active, contentPadding, onOpenDetail, onLoadMore, onRetry, onPosition,
                gridState = grid, kind = kind,
            )
        }
    }
}

/**
 * The stateless 碑刻 list: the two-column masonry of the cards in server order, an ultra-wide
 * image across both columns, the states below the cards, the near-end next page while active.
 */
@Composable
internal fun InscriptionsContent(
    state: InscriptionListState,
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenDetail: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    onPosition: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    gridState: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
    kind: CatalogKind = CatalogKind.INSCRIPTION,
) {
    ReaderPositionEffect(gridState, onPosition)
    // A grid resting at its top stays there when rows arrive, and a stale layout never counts as
    // near the end, so the first answer does not anchor to the footer and load page 2 at once.
    KeepTopOnNewRows(state.items, gridState::restsAtTop) { gridState.requestScrollToItem(0) }
    // A fast answer can arrive before Compose observes loading. Rearm on cursor progress too.
    key(state.cursor) {
        NearEndEffect(
            gridState,
            armed = active && state.canLoadMore,
            onNearEnd = onLoadMore,
            itemCount = state.items.size + 1,
        )
    }
    val inscription = kind == CatalogKind.INSCRIPTION
    CatalogMasonry(
        items = state.items,
        key = { it.target.identityKey },
        contentType = { if (CardText.textOnly(it)) "inscription-text" else "inscription-card" },
        wantsSpan = ::wantsSpan,
        state = gridState,
        contentPadding = contentPadding,
        label = stringResource(if (inscription) R.string.inscriptions_list_label else R.string.filter_calligraphy_results),
        modifier = modifier.fillMaxSize().testTag(if (inscription) INSCRIPTIONS_GRID_TAG else CALLIGRAPHY_ALL_GRID_TAG),
        footer = { InscriptionsFooter(state, onRetry) },
    ) { card, slotWidthPx, span ->
        val open = if (card.target.type == ContentTargetType.CATALOG) ({ onOpenDetail(card.target.id) }) else null
        InscriptionCard(card, slotWidthPx, span, open, showCalligraphyPeriod = !inscription)
    }
}

/** Ultra-wide catalog covers may span both columns in either tab. */
private fun wantsSpan(card: ContentCard): Boolean {
    val media = card.media ?: return false
    return (card.kind == ContentKind.INSCRIPTION || card.kind == ContentKind.CALLIGRAPHY) &&
        CardCover.isUltraWide(media.width, media.height)
}
