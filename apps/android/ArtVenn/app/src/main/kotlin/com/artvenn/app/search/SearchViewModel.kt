package com.artvenn.app.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.reading.CatalogSearch
import com.artvenn.reading.CatalogSearchApi
import com.artvenn.reading.CatalogSearchState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow

/** Where the results list rested: its first visible item and that item's scroll offset. */
data class ListAnchor(val index: Int = 0, val offset: Int = 0)

/**
 * Search (M21): drives [CatalogSearch]. It lives in the shell's store, not the Search layer's, so
 * that closing Search keeps the keyword, the results and any request in flight for the next
 * opening within the process, as the Web keeps them (lists-search.md 7.6); [anchor] keeps the
 * results' scroll position across that closing. Nothing is sent until [submit]. [scope] replaces
 * `viewModelScope` in tests.
 */
class SearchViewModel(
    api: CatalogSearchApi,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val search = CatalogSearch(scope ?: viewModelScope, api)

    val state: StateFlow<CatalogSearchState> = search.state

    /** The results' scroll position when Search last closed. */
    var anchor: ListAnchor = ListAnchor()

    /** A keystroke: cancels the running request and shows the idle state (no request is sent). */
    fun edit(keyword: String) {
        if (keyword != search.state.value.keyword) search.edit(keyword)
    }

    /** The IME action or 提交搜索: the trimmed keyword, page 1; a blank keyword is ignored. */
    fun submit(): Job? = search.submit()

    /** 重试 in the error state. */
    fun retry(): Job? = search.retry()

    /** Near the end of the results, 继续加载, or 加载失败，重新加载 (the same page again). */
    fun loadNextPage(): Job? = search.loadNextPage()
}
