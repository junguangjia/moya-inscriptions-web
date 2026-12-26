package com.artvenn.app.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.artvenn.designsystem.ArtVennCardDefaults
import com.artvenn.reading.MasonryLayout
import com.artvenn.reading.NearEnd
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/** The test tag of a catalog masonry grid. */
internal const val CATALOG_GRID_TAG = "catalog-grid"

private const val FOOTER_KEY = "footer"
private const val HEADER_KEY = "header"
private const val FOOTER_TYPE = "footer"

internal data class MasonrySlot(val widthPx: Float, val span: Boolean)

/**
 * The two-column masonry of 碑刻 and 书帖 (M12, M18, M19): two columns whatever the feed-layout
 * setting, a 12 dp gap, each card in the shortest column (the first on a tie), and a card that
 * [wantsSpan] (an ultra-wide image) across both columns only while the column bottoms differ by
 * at most the gap, as `layoutHomeMasonry` decides ([MasonryLayout.spanHonoured]); otherwise it
 * takes a column, leaving no hole. The grid measures cards in order, so the heights of the cards
 * before a spanning candidate are known (recorded as each card is measured) when it is placed.
 * Keys are stable ([key]) and every card declares its content type. [header], when given, spans
 * the grid above the cards and [footer] below them.
 *
 * With [spanAtAlignedRows] (发现 in 正常模式) the full-width cards follow the aligned-rows rule
 * instead ([MasonryLayout.alignedFeatureAt]): the first card, and the next card once two ordinary
 * cards have brought the column bottoms back into line; [wantsSpan] then marks rows that always
 * take the full width (the interest card). [lookAhead] can read a future card's width when
 * the aligned layout has enough measurements to determine its span.
 */
@Composable
internal fun <T> CatalogMasonry(
    items: List<T>,
    key: (T) -> String,
    contentType: (T) -> String,
    wantsSpan: (T) -> Boolean,
    state: LazyStaggeredGridState,
    contentPadding: PaddingValues,
    label: String?,
    modifier: Modifier = Modifier,
    spanAtAlignedRows: Boolean = false,
    header: (@Composable () -> Unit)? = null,
    footer: @Composable () -> Unit,
    lookAhead: (@Composable (slotForItem: (Int) -> MasonrySlot?) -> Unit)? = null,
    card: @Composable (item: T, slotWidthPx: Float, span: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val gap = ArtVennCardDefaults.FeedGap
    BoxWithConstraints(modifier) {
        val contentWidthPx = with(density) {
            (maxWidth - contentPadding.calculateStartPadding(direction) - contentPadding.calculateEndPadding(direction))
                .coerceAtLeast(0.dp).toPx()
        }
        val gapPx = with(density) { gap.toPx() }
        val columnWidthPx = ((contentWidthPx - gapPx) / COLUMNS).coerceAtLeast(0f)
        // Measured card heights by key at this width, written while the grid measures each card.
        val heights = remember(contentWidthPx) { HashMap<String, Int>() }
        val currentItems by rememberUpdatedState(items)
        val spans = remember(items, heights, spanAtAlignedRows) {
            // Discover is a rolling window. Release measurements for rows no longer retained.
            if (spanAtAlignedRows && heights.isNotEmpty()) heights.keys.retainAll(items.mapTo(HashSet(), key))
            SpanOracle(items, key, wantsSpan, heights, gapPx.toDouble(), spanAtAlignedRows)
        }
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(COLUMNS),
            state = state,
            overscrollEffect = null,
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalItemSpacing = gap,
            modifier = Modifier
                .testTag(CATALOG_GRID_TAG)
                .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
        ) {
            if (header != null) item(key = HEADER_KEY, contentType = HEADER_KEY, span = StaggeredGridItemSpan.FullLine) { header() }
            items(
                count = currentItems.size,
                key = { "card:${key(currentItems[it])}" },
                contentType = { contentType(currentItems[it]) },
                span = { index -> if (spans.spans(index)) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane },
            ) { index ->
                val item = currentItems[index]
                val itemKey = key(item)
                val span = spans.spans(index)
                // The card's height is recorded from its own measurement (see SpanOracle).
                Box(
                    Modifier.layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        heights[itemKey] = placeable.height
                        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                    },
                ) {
                    card(item, if (span) contentWidthPx else columnWidthPx, span)
                }
            }
            item(key = FOOTER_KEY, contentType = FOOTER_TYPE, span = StaggeredGridItemSpan.FullLine) { footer() }
        }
        lookAhead?.invoke { index ->
            spans.knownAlignedSpan(index)?.let { span ->
                MasonrySlot(if (span) contentWidthPx else columnWidthPx, span)
            }
        }
    }
}

private const val COLUMNS = 2

/**
 * Decides which spanning candidates span, from the heights measured so far. A candidate whose
 * earlier cards are not all measured yet (a restored scroll position far down) takes a column.
 * With [aligned], every card is a candidate for a full-width feature and [wantsSpan] rows always
 * span.
 */
private class SpanOracle<T>(
    private val items: List<T>,
    private val key: (T) -> String,
    private val wantsSpan: (T) -> Boolean,
    private val heights: Map<String, Int>,
    private val gap: Double,
    private val aligned: Boolean,
) {
    private val decided = HashMap<Int, Boolean>()

    fun spans(index: Int): Boolean {
        val item = items.getOrNull(index) ?: return false
        if (aligned) return knownAlignedSpan(index) == true
        if (!wantsSpan(item)) return false
        decided[index]?.let { return it }
        val placed = ArrayList<MasonryLayout.Item>(index)
        for (i in 0 until index) {
            val earlier = items[i]
            val height = heights[key(earlier)] ?: return false
            placed += MasonryLayout.Item(height.toDouble(), spanAll = spans(i))
        }
        return MasonryLayout.spanHonoured(placed, COLUMNS, gap).also { decided[index] = it }
    }

    fun knownAlignedSpan(index: Int): Boolean? {
        if (!aligned) return null
        val item = items.getOrNull(index) ?: return null
        if (index == 0 || wantsSpan(item)) return true
        // A forced full-width row resets the aligned-feature counter.
        if (wantsSpan(items[index - 1])) return false
        decided[index]?.let { return it }
        val placed = ArrayList<MasonryLayout.Item>(index)
        for (i in 0 until index) {
            val earlier = items[i]
            val height = heights[key(earlier)] ?: return null
            placed += MasonryLayout.Item(height.toDouble(), spanAll = wantsSpan(earlier))
        }
        return MasonryLayout.alignedFeatureAt(placed, COLUMNS, gap).also { decided[index] = it }
    }
}

/**
 * Reports, while [armed], when the end of the grid comes within [thresholdDp] (by default
 * [NearEnd.THRESHOLD_DP]) below the viewport (the Web's sentinel with `rootMargin: 300px`; the
 * profile lists use 200), once per arming: the caller's state change (a load starting) disarms it,
 * and a settled list re-arms it, so a list still near its end after a page loads asks again. A
 * failure leaves it disarmed: nothing retries in a loop.
 */
@Composable
internal fun NearEndEffect(
    state: LazyStaggeredGridState,
    armed: Boolean,
    onNearEnd: () -> Unit,
    itemCount: Int? = null,
    thresholdDp: Int = NearEnd.THRESHOLD_DP,
) {
    val density = LocalDensity.current
    val threshold = with(density) { thresholdDp.dp.toPx() }
    val gap = with(density) { ArtVennCardDefaults.FeedGap.toPx() }
    val callback by rememberUpdatedState(onNearEnd)
    val near by remember(state, threshold, gap, itemCount) {
        derivedStateOf {
            val info = state.layoutInfo
            val total = info.totalItemsCount
            val visible = info.visibleItemsInfo
            // With [itemCount], a layout of another count is stale and never near the end.
            if (total == 0 || (itemCount != null && total != itemCount) || visible.isEmpty()) return@derivedStateOf false
            val footer = visible.firstOrNull { it.index == total - 1 }
            val remaining = when {
                footer != null -> footer.offset.y.toFloat() - info.viewportEndOffset
                visible.any { it.index >= total - 3 } ->
                    visible.maxOf { it.offset.y + it.size.height } + gap - info.viewportEndOffset
                else -> return@derivedStateOf false
            }
            NearEnd.reached(remaining, threshold)
        }
    }
    LaunchedEffect(state, armed) {
        if (!armed) return@LaunchedEffect
        snapshotFlow { near }.distinctUntilChanged().first { it }
        callback()
    }
}

/**
 * Reports whether the reader has left the grid untouched at its top (A1 ruling 6): true until
 * the reader first scrolls it, while it rests at the first item. Kept across restoration.
 */
@Composable
internal fun ReaderPositionEffect(state: LazyStaggeredGridState, onPosition: (Boolean) -> Unit) {
    val callback by rememberUpdatedState(onPosition)
    var touched by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress to
            (state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) }
            .collect { (scrolling, atTop) ->
                if (scrolling) touched = true
                callback(!touched && atTop)
            }
    }
}
