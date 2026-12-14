package com.artvenn.app.discover

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.artvenn.designsystem.ArtVennCardDefaults
import com.artvenn.reading.CardBox
import com.artvenn.reading.DiscoverCursor
import com.artvenn.reading.DiscoverEntry
import com.artvenn.reading.DiscoverFeedState
import com.artvenn.reading.DiscoverPassedRule
import com.artvenn.reading.DiscoverRow
import com.artvenn.reading.InterestCardRules
import com.artvenn.reading.NearEnd
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first

/**
 * Only a started, visible panel owns revalidation. Capture stable card keys on settling,
 * outside composition. Neither an interest row nor the footer can become a request.
 * [onActive] gets `resumed = true` for a start that only follows a stop of the app (the panel
 * itself stayed in place), so that return re-reads nothing unless something came due.
 */
@Composable
internal fun VisibleCardTracking(
    active: Boolean,
    owner: Any,
    onActive: (active: Boolean, resumed: Boolean) -> Unit,
    onVisible: (Set<String>) -> Unit,
    settledKeys: () -> List<Any>?,
) {
    if (!active) return
    // Leaving composition forgets it: a real return (a layer closed, a feed switch) starts fresh.
    val stopped = remember(owner) { booleanArrayOf(false) }
    LifecycleStartEffect(owner) {
        onActive(true, stopped[0])
        onStopOrDispose {
            stopped[0] = true
            onActive(false, false)
        }
    }
    val keys by rememberUpdatedState(settledKeys)
    LaunchedEffect(owner) {
        snapshotFlow { keys() }.collect { rows ->
            if (rows != null) {
                val visible = rows.mapNotNullTo(mutableSetOf()) { key ->
                    (key as? String)?.takeIf { it.startsWith("card:") }?.removePrefix("card:")
                }
                onVisible(visible)
            }
        }
    }
}

/**
 * One laid-out frame of a lazy list for the passed rule (M13): the viewport size, the box of each
 * laid-out row by its index (viewport coordinates, the viewport's top-left at 0, 0) and the index
 * of the first laid-out row: rows before it have scrolled above the top.
 */
internal class PassedFrame(
    val viewportWidth: Float,
    val viewportHeight: Float,
    val boxes: List<Pair<Int, CardBox>>,
    val firstIndex: Int,
    val keys: List<Pair<Int, Any>>,
)

internal fun LazyListState.passedFrame(): PassedFrame? {
    val info = layoutInfo
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return null
    val top = info.viewportStartOffset
    val width = info.viewportSize.width.toFloat()
    return PassedFrame(
        viewportWidth = width,
        viewportHeight = (info.viewportEndOffset - info.viewportStartOffset).toFloat(),
        boxes = visible.map { it.index to CardBox(0f, (it.offset - top).toFloat(), width, (it.offset + it.size - top).toFloat()) },
        firstIndex = visible.minOf { it.index },
        keys = visible.map { it.index to it.key },
    )
}

internal fun LazyStaggeredGridState.passedFrame(): PassedFrame? {
    val info = layoutInfo
    val visible = info.visibleItemsInfo
    if (visible.isEmpty()) return null
    val top = info.viewportStartOffset
    return PassedFrame(
        viewportWidth = info.viewportSize.width.toFloat(),
        viewportHeight = (info.viewportEndOffset - info.viewportStartOffset).toFloat(),
        boxes = visible.map {
            it.index to CardBox(
                left = it.offset.x.toFloat(),
                top = (it.offset.y - top).toFloat(),
                right = (it.offset.x + it.size.width).toFloat(),
                bottom = (it.offset.y + it.size.height - top).toFloat(),
            )
        },
        // A staggered grid places each card no higher than the one before it, so a card before
        // the first laid-out one lies entirely above the viewport.
        firstIndex = visible.minOf { it.index },
        keys = visible.map { it.index to it.key },
    )
}

/**
 * Reports, while [armed] (发现 active and visible, no layer above), the cards that newly count as
 * passed: half of a card inside the viewport, or the card above its top (`discover-passed.ts`).
 * Every new list state (a page, a revalidation) measures again from scratch, as the Web
 * re-subscribes on every snapshot, so a card passed before a load is reported once more and the
 * end confirmation can follow. Reporting an ordinal again is harmless.
 */
@Composable
internal fun PassedTrackingEffect(
    armed: Boolean,
    rows: List<DiscoverRow<DiscoverEntry>>,
    cursor: DiscoverCursor?,
    frame: () -> PassedFrame?,
    onPassed: (List<Long>, DiscoverCursor?) -> Unit,
) {
    val callback by rememberUpdatedState(onPassed)
    val measure by rememberUpdatedState(frame)
    LaunchedEffect(armed, rows, cursor) {
        if (!armed) return@LaunchedEffect
        val ordinals = HashMap<Int, Long>()
        val round = cursor?.round ?: 0L
        rows.forEachIndexed { index, row ->
            if (row is DiscoverRow.Card && row.item.round == round) ordinals[index] = row.item.ordinal
        }
        val seen = HashSet<Long>()
        var passedPrefix = 0
        snapshotFlow { measure() }.collect { current ->
            if (current == null || current.keys.any { (index, key) ->
                    if (index == rows.size) key != "footer"
                    else index !in rows.indices || key != "card:${discoverRowKey(rows[index])}"
                }) return@collect
            val passed = mutableListOf<Long>()
            for ((index, box) in current.boxes) {
                val ordinal = ordinals[index] ?: continue
                if (ordinal !in seen && DiscoverPassedRule.isPassed(box, current.viewportWidth, current.viewportHeight)) {
                    seen += ordinal
                    passed += ordinal
                }
            }
            val prefixEnd = minOf(current.firstIndex, rows.size)
            if (prefixEnd > passedPrefix) {
                for (index in passedPrefix until prefixEnd) {
                    val ordinal = ordinals[index] ?: continue
                    if (seen.add(ordinal)) passed += ordinal
                }
                // Revisiting earlier rows cannot un-pass their ordinals for this queue snapshot.
                passedPrefix = prefixEnd
            }
            if (passed.isNotEmpty()) callback(passed, cursor)
        }
    }
}

/**
 * Key each request to the actual cursor, not just the loading flag. A cached reply may
 * complete before the next frame. Check row keys as well as count after dropping old pages.
 */
@Composable
internal fun DiscoverLoadAhead(
    active: Boolean,
    rows: List<DiscoverRow<DiscoverEntry>>,
    feed: DiscoverFeedState,
    intents: DiscoverIntents,
    approaching: () -> Boolean,
) {
    val read by rememberUpdatedState(approaching)
    val armed = active && feed.canContinue
    LaunchedEffect(armed, feed.cursor, rows, intents) {
        if (!armed) return@LaunchedEffect
        if (rows.isNotEmpty()) snapshotFlow { read() }.first { it }
        intents.loadMore()
    }
}

/**
 * The near-end trigger of the 书法模式 list (the Web's sentinel with `rootMargin: 300px`), once per
 * arming, as [com.artvenn.app.catalog.NearEndEffect] does for the grids. [itemCount] is the list's
 * item count (rows and footer): a layout of another count is stale (the rows of the answer that
 * armed the trigger are not laid out yet) and never counts as near the end.
 */
@Composable
internal fun ListNearEndEffect(
    state: LazyListState,
    itemCount: Int,
    armed: Boolean,
    onNearEnd: () -> Unit,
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
            if (total == 0 || total != itemCount || visible.isEmpty()) return@derivedStateOf false
            val footer = visible.firstOrNull { it.index == total - 1 }
            val remaining = when {
                footer != null -> footer.offset.toFloat() - info.viewportEndOffset
                visible.any { it.index >= total - 3 } -> visible.maxOf { it.offset + it.size } + gap - info.viewportEndOffset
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
 * Reports whether the reader has left the 书法模式 list untouched at its top (A1 ruling 6), as
 * [com.artvenn.app.catalog.ReaderPositionEffect] does for the grids.
 */
@Composable
internal fun ListPositionEffect(state: LazyListState, onPosition: (Boolean) -> Unit) {
    val callback by rememberUpdatedState(onPosition)
    var touched by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state) {
        snapshotFlow { state.isScrollInProgress to state.restsAtTop() }
            .collect { (scrolling, atTop) ->
                if (scrolling) touched = true
                callback(!touched && atTop)
            }
    }
}

/**
 * Keeps a list that rests at its top on its first row when its rows change (a first answer, a
 * replaced list): a lazy list otherwise keeps its first visible item by key, which for a list
 * that showed only its footer (or a restored card the answer moved) would scroll away from the
 * top. A list the reader moved away from its top keeps its content in place (A1 ruling 6).
 * Called in composition, as `requestScrollToItem` is meant to be, without observing the scroll.
 */
@Composable
internal fun <T> KeepTopOnNewRows(rows: List<T>, atTop: () -> Boolean, scrollToTop: () -> Unit) {
    val previous = remember { arrayOfNulls<List<T>>(1) }
    val last = previous[0]
    if (last !== rows) {
        previous[0] = rows
        if (last != null && last != rows && Snapshot.withoutReadObservation(atTop)) scrollToTop()
    }
}

internal fun LazyListState.restsAtTop(): Boolean = firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0

internal fun LazyStaggeredGridState.restsAtTop(): Boolean = firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset == 0

/**
 * Reports once, while [armed], that the reader's view has come within two cards of the interest
 * card's position, so its options are requested on first use (acceptance criterion 6) rather
 * than at launch. [lastVisibleIndex] reads the highest laid-out row index.
 */
@Composable
internal fun InterestPositionEffect(armed: Boolean, lastVisibleIndex: () -> Int?, onNear: () -> Unit) {
    val callback by rememberUpdatedState(onNear)
    val read by rememberUpdatedState(lastVisibleIndex)
    LaunchedEffect(armed) {
        if (!armed) return@LaunchedEffect
        snapshotFlow { read() }.first { it != null && it >= InterestCardRules.POSITION - 2 }
        callback()
    }
}
