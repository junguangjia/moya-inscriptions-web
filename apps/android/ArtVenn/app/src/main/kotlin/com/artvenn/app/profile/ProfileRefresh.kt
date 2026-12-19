package com.artvenn.app.profile

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.artvenn.app.discover.restsAtTop
import kotlinx.coroutines.launch

/**
 * Outside [ProfileFrame], so the grid and cover get their downward scroll first. The summary
 * can reveal the full cover above a scrolled collection: preserve that return position too.
 * Both reads belong to the model. Keep the indicator visible until both have settled.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ProfileRefreshBox(
    scroll: ProfileScroll,
    pager: PagerState,
    grid: LazyStaggeredGridState,
    enabled: Boolean,
    onRefresh: suspend () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    var refreshing by remember(grid) { mutableStateOf(false) }
    val atTop by remember(scroll, pager, grid) {
        derivedStateOf { scroll.top == 0f && grid.restsAtTop() && !pager.isScrollInProgress }
    }
    PullToRefreshBox(
        isRefreshing = refreshing,
        enabled = enabled && atTop,
        onRefresh = {
            if (enabled && atTop && !refreshing) {
                refreshing = true
                scope.launch {
                    try {
                        onRefresh()
                    } finally {
                        refreshing = false
                    }
                }
            }
        },
        modifier = modifier,
        content = content,
    )
}
