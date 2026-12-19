package com.artvenn.app.catalog

import com.artvenn.model.CatalogFilters
import com.artvenn.model.CatalogKind
import com.artvenn.model.ContentKind
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ScopedDiscoverQuery
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CatalogFiltersTest {
    @Test
    fun calligraphyUsesTheFiltersForEveryPageAndRetryAndNeverReplacesCachedPages() = runTest {
        val sources = FakeListSources()
        val first = inscription("one").copy(kind = ContentKind.CALLIGRAPHY)
        val last = inscription("two").copy(kind = ContentKind.CALLIGRAPHY)
        sources.discoverAnswers += Answer.Value(discoveryPage(first, inscription("wrong-kind"), hasMore = true, nextAfter = 24))
        sources.discoverAnswers += Answer.Failure(ReadingFailure.NETWORK)
        sources.discoverAnswers += Answer.Value(discoveryPage(last))
        val model = CatalogFilterViewModel(sources, CatalogKind.CALLIGRAPHY, modelScope())
        val filters = CatalogFilters(dynasty = listOf("唐", "宋"), script = listOf("行书", "@unknown"))
        model.applyFilters(filters, "  兰亭  ")
        advanceUntilIdle()
        val list = model.results.value!!.list
        assertEquals(listOf(first), list.state.value.items)
        list.loadMore()
        advanceUntilIdle()
        assertEquals(ReadingFailure.NETWORK, list.state.value.failure?.kind)
        list.retry()
        advanceUntilIdle()
        val start = ScopedDiscoverQuery(null, 0, 24, CatalogKind.CALLIGRAPHY, filters, "兰亭")
        val next = start.copy(sequence = SEQUENCE_ONE, after = 24)
        assertEquals(listOf(start, next, next), sources.queries)
        assertEquals(listOf(first, last), list.state.value.items)
        sources.cardAnswers[first.target.id] = Answer.Value(first.copy(kind = ContentKind.INSCRIPTION))
        sources.cardAnswers[last.target.id] = Answer.Value(last)
        list.revalidate()
        advanceUntilIdle()
        assertEquals(listOf(last), list.state.value.items)
        model.applyFilters(CatalogFilters(), " ")
        assertNull(model.results.value)
        assertTrue(sources.writes.isEmpty())
        assertTrue(sources.catalogRequests.isEmpty())
    }

    @Test
    fun tabsAreIndependentAndChangesRestartAtZeroEvenWhileThePreviousReadIsPending() = runTest {
        val sources = FakeListSources()
        val first = CatalogFilterViewModel(sources, CatalogKind.INSCRIPTION, modelScope())
        val second = CatalogFilterViewModel(sources, CatalogKind.CALLIGRAPHY, modelScope())
        val gate = CompletableDeferred<Unit>()
        sources.gate = { gate.await() }
        first.applyFilters(CatalogFilters(originalRegion = listOf("陕西")), "")
        advanceUntilIdle()
        val old = first.results.value!!
        assertTrue(old.list.state.value.loading)
        val filters = CatalogFilters(originalRegion = listOf("@unsupplied"))
        sources.gate = null
        sources.discoverAnswers += Answer.Value(discoveryPage())
        first.applyFilters(filters, "碑")
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(first.results.value!!.list.state.value.empty)
        assertEquals(ScopedDiscoverQuery(null, 0, filters = filters, search = "碑"), sources.queries.last())
        assertNull(second.results.value)
        assertTrue(sources.writes.isEmpty())
    }
}
