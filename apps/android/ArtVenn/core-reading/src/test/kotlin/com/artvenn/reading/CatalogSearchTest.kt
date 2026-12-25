package com.artvenn.reading

import kotlinx.coroutines.ExperimentalCoroutinesApi
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogMatchKind
import com.artvenn.model.CatalogSearchItem
import com.artvenn.model.CatalogSearchPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.math.ceil
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ported from apps/web/features/search/catalog-search.test.tsx (logical content
 * of every case; focus, isolation and analytics are browser or out of A1 scope)
 * and the query rule of packages/contracts (M21).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CatalogSearchTest {
    private fun item(id: String, title: String = "合成搜索资料", match: CatalogMatchKind = CatalogMatchKind.BODY) =
        CatalogSearchItem(id = id, kind = CatalogKind.INSCRIPTION, title = title, aliases = emptyList(), matchKind = match)

    private fun success(items: List<CatalogSearchItem> = listOf(item("synthetic-search-1")), page: Long = 1, total: Long = items.size.toLong()) =
        CatalogSearchPage(items, total, page, 20, if (total == 0L) 0 else ceil(total / 20.0).toLong())

    private data class Call(val query: String, val page: Long, val pageSize: Int)

    private class Api(vararg answers: suspend () -> CatalogSearchPage) : CatalogSearchApi {
        val calls = mutableListOf<Call>()
        val queue = answers.toMutableList()
        override suspend fun search(query: String, page: Long, pageSize: Int): CatalogSearchPage {
            calls += Call(query, page, pageSize)
            return queue.removeAt(0).invoke()
        }
    }

    @Test
    fun identicalSubmitsShareOneOutstandingFirstPage() = runTest {
        val api = Api({ success() })
        val search = CatalogSearch(this, api)
        search.edit("合成")
        val first = checkNotNull(search.submit())
        assertTrue(first === search.submit())
        advanceUntilIdle()
        assertEquals(1, api.calls.size)
    }

    // catalog-search 1: a valid search runs (the keyboard is dismissed by the app; no analytics in A1).
    @Test
    fun aValidSearchLoadsThenShowsResults() = runTest {
        val api = Api({ success() })
        val search = CatalogSearch(this, api)
        search.edit("测试")
        search.submit()
        assertEquals(SearchStatus.LOADING, search.state.value.status)
        advanceUntilIdle()
        assertEquals(SearchStatus.RESULTS, search.state.value.status)
        assertEquals(listOf(Call("测试", 1, 20)), api.calls)
    }

    // catalog-search 2 and 3: opening shows the idle state and sends nothing.
    @Test
    fun startsIdleWithoutARequest() = runTest {
        val api = Api()
        val search = CatalogSearch(this, api)
        advanceUntilIdle()
        assertEquals(CatalogSearchState(), search.state.value)
        assertEquals(emptyList(), api.calls)
    }

    // catalog-search 4: submits Backend requests and opens Detail with the real identity.
    @Test
    fun submitsTheTrimmedQueryWithPageOneOfTwenty() = runTest {
        val api = Api({ success() })
        val search = CatalogSearch(this, api)
        search.edit("  正文　")
        search.submit()
        advanceUntilIdle()
        assertEquals(listOf(Call("正文", 1, 20)), api.calls)
        val result = search.state.value.items.single()
        assertEquals("synthetic-search-1", result.id)
        assertEquals(SearchMatchLabel.BODY, SearchMatchLabel.of(result.matchKind))
        assertEquals("  正文　", search.state.value.keyword)
    }

    // catalog-search 5: does not submit blank text (composition is handled by the IME layer).
    @Test
    fun doesNotSubmitBlankText() = runTest {
        val api = Api({ success() })
        val search = CatalogSearch(this, api)
        assertNull(search.submit())
        search.edit(" 　\t ")
        assertNull(search.submit())
        assertEquals(0, api.calls.size)
        search.edit("合成")
        search.submit()
        advanceUntilIdle()
        assertEquals(1, api.calls.size)
    }

    // catalog-search 6: uses loading then a truthful empty state.
    @Test
    fun usesLoadingThenATruthfulEmptyState() = runTest {
        val pending = CompletableDeferred<CatalogSearchPage>()
        val search = CatalogSearch(this, Api({ pending.await() }))
        search.edit("缺少")
        search.submit()
        advanceUntilIdle()
        assertEquals(SearchStatus.LOADING, search.state.value.status)
        pending.complete(success(emptyList()))
        advanceUntilIdle()
        assertEquals(SearchStatus.EMPTY, search.state.value.status)
    }

    // catalog-search 7: shows service failure separately and retries the submitted query.
    @Test
    fun showsServiceFailureAndRetriesTheSubmittedQuery() = runTest {
        val api = Api({ throw ReadingRequestException(503) }, { success() })
        val search = CatalogSearch(this, api)
        search.edit("正文")
        search.submit()
        advanceUntilIdle()
        assertEquals(SearchStatus.ERROR, search.state.value.status)
        search.retry()
        advanceUntilIdle()
        assertEquals(2, api.calls.size)
        assertEquals("正文", api.calls[1].query)
        assertEquals("合成搜索资料", search.state.value.items.single().title)
    }

    // catalog-search 8: prevents superseded requests and clear from restoring stale results.
    @Test
    fun aNewSubmitSupersedesThePreviousOne() = runTest {
        val first = CompletableDeferred<CatalogSearchPage>()
        val second = CompletableDeferred<CatalogSearchPage>()
        val api = Api({ first.await() }, { second.await() })
        val search = CatalogSearch(this, api)
        search.edit("旧文")
        val old = search.submit()!!
        advanceUntilIdle()
        search.edit("新文")
        search.submit()
        advanceUntilIdle()
        assertTrue(old.isCancelled)
        second.complete(success(listOf(item("synthetic-new", "新文结果"))))
        first.complete(success(listOf(item("synthetic-old", "旧文结果"))))
        advanceUntilIdle()
        assertEquals(listOf("新文结果"), search.state.value.items.map { it.title })
        search.edit("")
        assertEquals(CatalogSearchState(), search.state.value)
        assertEquals(2, api.calls.size)
    }

    // catalog-search 9: clear cancels a pending request without treating its late response as results.
    @Test
    fun clearingCancelsAPendingRequest() = runTest {
        val pending = CompletableDeferred<CatalogSearchPage>()
        val search = CatalogSearch(this, Api({ pending.await() }))
        search.edit("待返回")
        val request = search.submit()!!
        advanceUntilIdle()
        search.edit("")
        assertTrue(request.isCancelled)
        pending.complete(success())
        advanceUntilIdle()
        assertEquals(SearchStatus.IDLE, search.state.value.status)
        assertEquals(emptyList(), search.state.value.items)
    }

    // catalog-search 10: preserves prior results on paging failure and appends only the successful next page.
    @Test
    fun preservesResultsOnPagingFailureAndAppendsTheNextPage() = runTest {
        val api = Api(
            { success(listOf(item("synthetic-a", "第一页")), 1, 21) },
            { throw ReadingRequestException(503) },
            { success(listOf(item("synthetic-b", "第二页"), item("synthetic-a", "第一页")), 2, 21) },
        )
        val search = CatalogSearch(this, api)
        search.edit("页面")
        search.submit()
        advanceUntilIdle()
        assertEquals(PagingRequestState.IDLE, search.state.value.paging)
        search.loadNextPage()
        advanceUntilIdle()
        assertEquals(PagingRequestState.NEXT_PAGE_ERROR, search.state.value.paging)
        assertEquals(listOf("第一页"), search.state.value.items.map { it.title })
        search.loadNextPage()
        advanceUntilIdle()
        assertEquals(Call("页面", 2, 20), api.calls[2])
        assertEquals(listOf("synthetic-a", "synthetic-b"), search.state.value.items.map { it.id })
        assertEquals(PagingRequestState.COMPLETE, search.state.value.paging)
        assertEquals(21L, search.state.value.page!!.total)
        assertNull(search.loadNextPage())
    }

    // catalog-search 11: the state survives Detail and the Viewer above Search (no request, no reset).
    @Test
    fun resultsStayWhileAnotherLayerIsOpen() = runTest {
        val api = Api({ success() })
        val search = CatalogSearch(this, api)
        search.edit("正文")
        search.submit()
        advanceUntilIdle()
        val shown = search.state.value
        advanceUntilIdle()
        assertEquals(shown, search.state.value)
        assertEquals(1, api.calls.size)
    }

    @Test
    fun aRejectedQueryOnPageOneIsInvalidAndOnLaterPagesAPagingError() = runTest {
        val api = Api(
            { throw ReadingRequestException(400) },
            { success(listOf(item("a")), 1, 30) },
            { throw ReadingRequestException(400) },
        )
        val search = CatalogSearch(this, api)
        search.edit("查询")
        search.submit()
        advanceUntilIdle()
        assertEquals(SearchStatus.INVALID_QUERY, search.state.value.status)
        search.submit()
        advanceUntilIdle()
        search.loadNextPage()
        advanceUntilIdle()
        assertEquals(SearchStatus.RESULTS, search.state.value.status)
        assertEquals(PagingRequestState.NEXT_PAGE_ERROR, search.state.value.paging)
    }

    @Test
    fun anInvalidQueryIsRefusedWithoutARequest() = runTest {
        val api = Api()
        val search = CatalogSearch(this, api)
        search.edit("x".repeat(201))
        assertNull(search.submit())
        assertEquals(SearchStatus.INVALID_QUERY, search.state.value.status)
        assertEquals(0, api.calls.size)
    }

    @Test
    fun aMismatchedPageIsAFailure() = runTest {
        val api = Api({ success().copy(pageSize = 12) }, { success().copy(totalPages = 9) })
        val search = CatalogSearch(this, api)
        search.edit("查询")
        search.submit()
        advanceUntilIdle()
        assertEquals(SearchStatus.ERROR, search.state.value.status)
        search.submit()
        advanceUntilIdle()
        assertEquals(SearchStatus.ERROR, search.state.value.status)
    }

    @Test
    fun validatesQueriesByTheWebRule() {
        assertTrue(SearchQuery.isValid("a"))
        assertTrue(SearchQuery.isValid("x".repeat(200)))
        assertFalse(SearchQuery.isValid("x".repeat(201)))
        assertFalse(SearchQuery.isValid(""))
        assertFalse(SearchQuery.isValid("　"))
        assertTrue(SearchQuery.isValid("碑\t刻\n文\r"))
        assertFalse(SearchQuery.isValid("碑\u0000刻"))
        assertFalse(SearchQuery.isValid("碑\u001F刻"))
        assertFalse(SearchQuery.isValid("碑\u007F刻"))
        assertFalse(SearchQuery.isValid("碑\u009F刻"))
        assertTrue(SearchQuery.isValid("碑 刻"))
        // Length counts UTF-16 units: 100 astral characters fit, 101 do not.
        assertTrue(SearchQuery.isValid("𠀀".repeat(100)))
        assertFalse(SearchQuery.isValid("𠀀".repeat(101)))
        assertEquals("正文", SearchQuery.submitted("﻿ 正文 　"))
        assertNull(SearchQuery.submitted("   "))
    }

    @Test
    fun mapsEveryMatchKindToItsLabel() {
        assertEquals(
            listOf(
                SearchMatchLabel.TITLE_EXACT, SearchMatchLabel.ALIAS_EXACT, SearchMatchLabel.NORMALIZED_EXACT,
                SearchMatchLabel.TITLE_ALIAS_PARTIAL, SearchMatchLabel.STRUCTURED, SearchMatchLabel.BODY, null,
            ),
            CatalogMatchKind.entries.map(SearchMatchLabel::of),
        )
    }
}
