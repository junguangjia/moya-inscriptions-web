package com.artvenn.app.catalog

import com.artvenn.app.discover.KeepTopOnNewRows
import com.artvenn.app.discover.restsAtTop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.shell.HomeReselect
import com.artvenn.designsystem.ArtVennErrorLine
import com.artvenn.designsystem.ArtVennLoadingLine
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogSummary
import com.artvenn.reading.CardCover
import com.artvenn.reading.CatalogFirstPage
import com.artvenn.reading.PagingRequestState

/** The public 书帖 feed under Home is the Web's AllCalligraphyFeed. */
internal const val CALLIGRAPHY_ALL_GRID_TAG = "calligraphy-all-grid"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalligraphyPanel(
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    CatalogFilterPanel(CatalogKind.CALLIGRAPHY, active, contentPadding, onOpenDetail, modifier) {
        UnfilteredCalligraphy(active, contentPadding, onOpenDetail)
    }
}

@Composable
private fun UnfilteredCalligraphy(
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenDetail: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sources = LocalListSources.current
    val viewModel: CalligraphyViewModel? = sources?.let {
        val factory = remember(it) { viewModelFactory { initializer { CalligraphyViewModel(it.value) } } }
        viewModel(factory = factory)
    }
    if (viewModel != null) {
        LaunchedEffect(viewModel, active) { viewModel.setActive(active) }
        DisposableEffect(viewModel) { onDispose { viewModel.setActive(false) } }
    }
    val content = viewModel?.state?.collectAsStateWithLifecycle()?.value ?: CalligraphyContent.Loading
    val grid = rememberLazyStaggeredGridState()
    val refresh: () -> Unit = { if (active) viewModel?.retryFirstPage() }
    HomeReselect(active, grid, refresh)
    PullToRefreshBox(
        isRefreshing = (content as? CalligraphyContent.Records)?.refreshing == true,
        onRefresh = refresh,
        modifier = modifier.fillMaxSize(),
    ) {
        AllCalligraphy(
            content = content,
            active = active,
            contentPadding = contentPadding,
            onOpenDetail = onOpenDetail,
            onLoadNextPage = { viewModel?.loadNextPage() },
            onRetry = { viewModel?.retryFirstPage() },
            onPosition = { viewModel?.reportPosition(it) },
            gridState = grid,
        )
    }
}

/** 书帖 全部: the first-page states, or the automatically paged masonry. */
@Composable
private fun AllCalligraphy(
    content: CalligraphyContent,
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenDetail: (String) -> Unit,
    onLoadNextPage: () -> Unit,
    onRetry: () -> Unit,
    onPosition: (Boolean) -> Unit,
    gridState: LazyStaggeredGridState,
) {
    when (content) {
        CalligraphyContent.Loading -> Box(Modifier.fillMaxSize().padding(contentPadding)) {
            ArtVennLoadingLine(stringResource(R.string.loading))
        }
        CalligraphyContent.Empty -> StateBox(contentPadding) { CalligraphyEmptyMessage() }
        CalligraphyContent.Unavailable -> StateBox(contentPadding) { CalligraphyFailureMessage(unavailable = true, onRetry = onRetry) }
        CalligraphyContent.UnexpectedError -> StateBox(contentPadding) { CalligraphyFailureMessage(unavailable = false, onRetry = onRetry) }
        is CalligraphyContent.Records -> CalligraphyRecords(
            content = content,
            active = active,
            contentPadding = contentPadding,
            onOpenDetail = onOpenDetail,
            onLoadNextPage = onLoadNextPage,
            onRetry = onRetry,
            onPosition = onPosition,
            gridState = gridState,
            modifier = Modifier.testTag(CALLIGRAPHY_ALL_GRID_TAG),
        )
    }
}

@Composable
private fun StateBox(contentPadding: PaddingValues, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding)) { content() }
}

/** The stateless 书帖 全部 records: two columns, an ultra-wide cover across both, then the footer. */
@Composable
internal fun CalligraphyRecords(
    content: CalligraphyContent.Records,
    active: Boolean,
    contentPadding: PaddingValues,
    onOpenDetail: (String) -> Unit,
    onLoadNextPage: () -> Unit,
    onRetry: () -> Unit,
    onPosition: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    gridState: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
) {
    ReaderPositionEffect(gridState, onPosition)
    val armed = active &&
        content.requestState == PagingRequestState.IDLE &&
        content.refreshFailure == null &&
        !content.refreshing
    KeepTopOnNewRows(content.items, gridState::restsAtTop) { gridState.requestScrollToItem(0) }
    key(content.page) {
        NearEndEffect(gridState, armed = armed, onNearEnd = onLoadNextPage, itemCount = content.items.size + 1)
    }
    Column(modifier.fillMaxSize()) {
        val failure = content.refreshFailure
        if (failure != null) {
            ArtVennErrorLine(
                message = stringResource(
                    if (failure == CatalogFirstPage.Unavailable) R.string.catalog_unavailable_title else R.string.catalog_error_title,
                ),
                retryLabel = stringResource(R.string.retry),
                onRetry = onRetry,
            )
        }
        CatalogMasonry(
            items = content.items,
            key = CatalogSummary::id,
            contentType = { "calligraphy-card" },
            wantsSpan = { item -> item.representativeMedia?.let { CardCover.isUltraWide(it.width, it.height) } == true },
            state = gridState,
            contentPadding = contentPadding,
            label = null,
            modifier = Modifier.fillMaxSize(),
            footer = {
                Column(Modifier.fillMaxWidth()) {
                    if (content.items.isEmpty()) CalligraphyEmptyMessage()
                    if (failure == null && !content.refreshing) {
                        when (content.requestState) {
                            PagingRequestState.LOADING -> ArtVennLoadingLine(stringResource(R.string.loading))
                            PagingRequestState.NEXT_PAGE_ERROR -> PagingControl(content.requestState, onLoadNextPage)
                            PagingRequestState.IDLE, PagingRequestState.COMPLETE -> Unit
                        }
                    }
                }
            },
        ) { item, slotWidthPx, span ->
            CalligraphyCard(item, slotWidthPx, span, onOpen = { onOpenDetail(item.id) })
        }
    }
}
