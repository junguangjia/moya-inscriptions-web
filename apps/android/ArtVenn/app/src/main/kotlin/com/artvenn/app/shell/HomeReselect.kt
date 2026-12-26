package com.artvenn.app.shell

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.flow.SharedFlow

// No replay: switching tabs, uncovering Home or restoring an activity cannot repeat a tap.
internal val LocalHomeTaps = staticCompositionLocalOf<SharedFlow<Unit>?> { null }

@Composable
internal fun HomeReselect(active: Boolean, list: LazyListState, refresh: () -> Unit) {
    OnHomeTap(active) {
        if (list.canScrollBackward || list.isScrollInProgress) list.requestScrollToItem(0) else refresh()
    }
}

@Composable
internal fun HomeReselect(active: Boolean, grid: LazyStaggeredGridState, refresh: () -> Unit) {
    OnHomeTap(active) {
        if (grid.canScrollBackward || grid.isScrollInProgress) grid.requestScrollToItem(0) else refresh()
    }
}

@Composable
private fun OnHomeTap(active: Boolean, action: () -> Unit) {
    val taps = LocalHomeTaps.current ?: return
    if (!active) return
    val latest by rememberUpdatedState(action)
    LaunchedEffect(taps) { taps.collect { latest() } }
}
