package com.artvenn.app.catalog

import com.artvenn.app.discover.KeepTopOnNewRows
import com.artvenn.app.discover.restsAtTop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.artvenn.app.R
import com.artvenn.app.data.CalligraphyClass
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennLoadingLine
import com.artvenn.model.CatalogSummary
import com.artvenn.reading.CardCover
import com.artvenn.reading.CatalogFirstPage
import com.artvenn.reading.PagingRequestState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

// apps/web/features/calligraphy/calligraphy-category.module.css: the tablist is
// min(100%, 360px) wide and 52 px tall in three equal columns; tabs are at least 44 px (48 dp
// targets) with --yoyi-space-2 inline padding; the indicator is 18 x 2 px, radius 1 px, 8 px
// above the bottom, centred in the selected column.
private val TabsMaxWidth = 360.dp
private val TabsHeight = 52.dp
private val TabMinHeight = 48.dp
private val IndicatorWidth = 18.dp
private val IndicatorHeight = 2.dp
private val IndicatorRadius = 1.dp
private val IndicatorBottom = 8.dp

/** The 书帖 categories in the Web's order (calligraphy-category-screen.tsx). */
internal enum class CalligraphyCategory(val label: Int, val classified: CalligraphyClass?) {
    ALL(R.string.calligraphy_category_all, null),
    INK(R.string.calligraphy_category_ink, CalligraphyClass.INK),
    RUBBING(R.string.calligraphy_category_rubbing, CalligraphyClass.RUBBING),
}

/** The test tag of the 书帖 category pager. */
internal const val CALLIGRAPHY_PAGER_TAG = "calligraphy-pager"

/** The test tag of the 书帖 全部 grid (around its masonry), for the P2 benchmark. */
internal const val CALLIGRAPHY_ALL_GRID_TAG = "calligraphy-all-grid"

/**
 * The 书帖 feed's slot in the Home pager (M19, M20, M28, M33): the 书帖分类 tabs 全部 / 墨迹 / 拓本
 * over the finger-following category pager. 全部 lists `kind=calligraphy` in pages of 24; 墨迹 and
 * 拓本 show that their classification is not available, never inferred from the data, unless the
 * sources carry an explicit classification (the debug build's synthetic QA map only): then they
 * list the records of 全部 mapped to them. Each category keeps its scroll position. Composed only
 * once 书帖 has been opened; [active] is true while it is the selected feed of the visible 首页
 * with no layer above.
 */
@Composable
fun CalligraphyPanel(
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
    val classification = sources?.value?.calligraphyClassification
    val pager = rememberPagerState { CalligraphyCategory.entries.size }
    val gridState = rememberLazyStaggeredGridState()
    Column(modifier.fillMaxSize()) {
        CategoryTabs(pager)
        HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f).fillMaxWidth().testTag(CALLIGRAPHY_PAGER_TAG),
            beyondViewportPageCount = CalligraphyCategory.entries.size - 1,
            key = { CalligraphyCategory.entries[it].name },
        ) { page ->
            when (val category = CalligraphyCategory.entries[page]) {
                CalligraphyCategory.ALL -> AllCalligraphy(
                    content = content,
                    active = active && pager.currentPage == page,
                    contentPadding = contentPadding,
                    onOpenDetail = onOpenDetail,
                    onLoadNextPage = { viewModel?.loadNextPage() },
                    onRetry = { viewModel?.retryFirstPage() },
                    onPosition = { viewModel?.reportPosition(it) },
                    gridState = gridState,
                )
                else -> if (classification != null && category.classified != null) {
                    ClassifiedCalligraphy(
                        content = classifiedCalligraphy(content, classification, category.classified),
                        label = stringResource(category.label),
                        contentPadding = contentPadding,
                        onOpenDetail = onOpenDetail,
                        onRetry = { viewModel?.retryFirstPage() },
                    )
                } else {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(contentPadding),
                    ) {
                        UnclassifiedMessage(stringResource(category.label))
                    }
                }
            }
        }
    }
}

/** The 书帖分类 tablist: three equal tabs and the seal-red indicator following the pager. */
@Composable
private fun CategoryTabs(pager: PagerState) {
    val colors = ArtVennDesign.colors
    val scope = rememberCoroutineScope()
    val reducedMotion = ArtVennDesign.reducedMotion
    val label = stringResource(R.string.calligraphy_tabs_label)
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        BoxWithConstraints(
            Modifier
                .widthIn(max = TabsMaxWidth)
                .fillMaxWidth()
                .height(TabsHeight),
        ) {
            val columnWidth = maxWidth / CalligraphyCategory.entries.size
            Row(
                Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = label }
                    .selectableGroup(),
            ) {
                CalligraphyCategory.entries.forEachIndexed { index, category ->
                    val selected = pager.targetPage == index
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .heightIn(min = TabMinHeight)
                            .selectable(selected = selected, role = Role.Tab) {
                                scope.launch { if (reducedMotion) pager.scrollToPage(index) else pager.animateScrollToPage(index) }
                            }
                            .padding(horizontal = ArtVennDesign.spacing.getValue(2)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(category.label),
                            color = colors.getValue(if (selected) "text-primary" else "text-tertiary"),
                            style = ArtVennDesign.type("body").copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // translateX = progress x tabsWidth / 3, from the centre of the first column.
            Box(
                Modifier
                    .align(Alignment.BottomStart)
                    .offset {
                        val progress = (pager.currentPage + pager.currentPageOffsetFraction)
                            .coerceIn(0f, (CalligraphyCategory.entries.size - 1).toFloat())
                        val start = (columnWidth - IndicatorWidth) / 2
                        IntOffset((start.toPx() + progress * columnWidth.toPx()).roundToInt(), -IndicatorBottom.roundToPx())
                    }
                    .size(IndicatorWidth, IndicatorHeight)
                    .background(colors.getValue("seal-red"), RoundedCornerShape(IndicatorRadius)),
            )
        }
    }
}

/** 书帖 全部: the first-page states, or the masonry of the records with the paging control. */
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

/** 墨迹 or 拓本 of a classified surface: 全部's states, 「暂无{label}书帖」, or the category's records. */
@Composable
private fun ClassifiedCalligraphy(
    content: CalligraphyContent,
    label: String,
    contentPadding: PaddingValues,
    onOpenDetail: (String) -> Unit,
    onRetry: () -> Unit,
) {
    when (content) {
        CalligraphyContent.Loading -> Box(Modifier.fillMaxSize().padding(contentPadding)) {
            ArtVennLoadingLine(stringResource(R.string.loading))
        }
        CalligraphyContent.Empty -> StateBox(contentPadding) { CalligraphyEmptyMessage(label = label) }
        CalligraphyContent.Unavailable -> StateBox(contentPadding) { CalligraphyFailureMessage(unavailable = true, onRetry = onRetry) }
        CalligraphyContent.UnexpectedError -> StateBox(contentPadding) { CalligraphyFailureMessage(unavailable = false, onRetry = onRetry) }
        is CalligraphyContent.Records -> CalligraphyRecords(
            content = content,
            active = false,
            contentPadding = contentPadding,
            onOpenDetail = onOpenDetail,
            onLoadNextPage = {},
            onRetry = onRetry,
            onPosition = {},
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
    NearEndEffect(gridState, armed = armed, onNearEnd = onLoadNextPage, itemCount = content.items.size + 1)
    CatalogMasonry(
        items = content.items,
        key = CatalogSummary::id,
        contentType = { "calligraphy-card" },
        wantsSpan = { item -> item.representativeMedia?.let { CardCover.isUltraWide(it.width, it.height) } == true },
        state = gridState,
        contentPadding = contentPadding,
        label = null,
        modifier = modifier.fillMaxSize(),
        footer = {
            Column(Modifier.fillMaxWidth()) {
                // Page 1 held records of another kind only: 暂无公开书帖 with the paging control.
                if (content.items.isEmpty()) CalligraphyEmptyMessage()
                val failure = content.refreshFailure
                when {
                    failure != null -> CalligraphyFailureMessage(unavailable = failure == CatalogFirstPage.Unavailable, onRetry = onRetry)
                    content.refreshing -> ArtVennLoadingLine(stringResource(R.string.loading))
                    else -> PagingControl(content.requestState, onLoadNextPage)
                }
            }
        },
    ) { item, slotWidthPx, span ->
        CalligraphyCard(item, slotWidthPx, span, onOpen = { onOpenDetail(item.id) })
    }
}
