package com.artvenn.app.catalog

import com.artvenn.reading.CatalogFirstPage
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ScopedDiscoverQuery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogRefreshTest {
    @Test
    fun aFailedPullRetriesANewSequenceWithoutAppendingOrDuplicatingRows() = runTest {
        val sources = FakeListSources()
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("a"), hasMore = true))
        sources.discoverAnswers += Answer.Failure(ReadingFailure.NETWORK)
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("b"), inscription("b"), sequence = SEQUENCE_TWO))
        val model = InscriptionsViewModel(sources, modelScope())
        assertNull(model.refresh())
        model.setActive(true)
        advanceUntilIdle()
        val release = CompletableDeferred<Unit>()
        sources.gate = { release.await() }
        model.refresh()
        advanceUntilIdle()
        assertTrue(model.state.value.resetting && model.state.value.loading)
        assertNull(model.refresh())
        assertNull(model.loadMore())
        release.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("a"), model.state.value.items.map { it.target.id })
        assertEquals(ReadingFailure.NETWORK, model.state.value.failure?.kind)
        assertNull(model.loadMore())
        model.retry()
        advanceUntilIdle()
        assertEquals(List(3) { ScopedDiscoverQuery(null, 0) }, sources.queries)
        assertEquals(listOf("b"), model.state.value.items.map { it.target.id })
        assertFalse(model.state.value.resetting)
        assertEquals(SEQUENCE_TWO, model.state.value.cursor?.sequence)
    }

    @Test
    fun nonAdvancingCursorStopsAutomaticPagination() = runTest {
        val sources = FakeListSources()
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("a"), hasMore = true))
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("a"), hasMore = true))
        val model = InscriptionsViewModel(sources, modelScope())
        model.setActive(true)
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertEquals(ReadingFailure.INVALID_RESPONSE, model.state.value.failure?.kind)
        assertFalse(model.state.value.canLoadMore)
        assertEquals(2, sources.queries.size)
    }

    @Test
    fun calligraphyPullRetainsRecordsOnFailureAndAdoptsServerOrderAfterScrolling() = runTest {
        val sources = FakeListSources()
        sources.catalogAnswers += Answer.Value(catalogPage(1, listOf(calligraphy("a"), calligraphy("b"))))
        sources.catalogAnswers += Answer.Failure(ReadingFailure.UNAVAILABLE)
        sources.catalogAnswers += Answer.Value(catalogPage(1, listOf(calligraphy("b"), calligraphy("a")), total = 2))
        val model = CalligraphyViewModel(sources, modelScope())
        fun records() = model.state.value as CalligraphyContent.Records
        model.setActive(true)
        advanceUntilIdle()
        model.reportPosition(false)
        model.setActive(false)
        assertNull(model.retryFirstPage())
        model.setActive(true)
        val release = CompletableDeferred<Unit>()
        sources.gate = { release.await() }
        model.retryFirstPage()
        advanceUntilIdle()
        assertTrue(records().refreshing)
        assertNull(model.retryFirstPage())
        assertNull(model.loadNextPage())
        release.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), records().items.map { it.id })
        assertEquals(CatalogFirstPage.Unavailable, records().refreshFailure)
        assertNull(model.loadNextPage())
        model.retryFirstPage()
        advanceUntilIdle()
        assertEquals(listOf("b", "a"), records().items.map { it.id })
        assertEquals(listOf(1L, 1L, 1L), sources.catalogRequests.map { it.second })
        assertNull(model.loadNextPage())
    }
}
