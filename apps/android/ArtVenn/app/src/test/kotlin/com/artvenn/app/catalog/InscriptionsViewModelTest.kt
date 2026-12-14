package com.artvenn.app.catalog

import com.artvenn.app.data.ListSources
import com.artvenn.model.CatalogKind
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.ListPageSizes
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ScopedDiscoverQuery
import com.artvenn.reading.identityKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 碑刻 (M17, M18, M20, M28, M33) through its ViewModel, on fake sources. */
@OptIn(ExperimentalCoroutinesApi::class)
class InscriptionsViewModelTest {
    private val sources = FakeListSources()

    private fun TestScope.model() = InscriptionsViewModel(sources, modelScope())

    private fun InscriptionsViewModel.ids() = state.value.items.map { it.target.id }

    @Test
    fun theFirstPageIsTheScopedDiscoverReadOfTwelveInscriptions() = runTest {
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("a"), inscription("b"), hasMore = true, nextAfter = 12))
        val model = model()
        assertTrue("nothing is requested before the panel is active", sources.queries.isEmpty())
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf(ScopedDiscoverQuery(sequence = null, after = 0, pageSize = 12)), sources.queries)
        assertEquals(CatalogKind.INSCRIPTION, sources.queries.single().kind)
        assertEquals(ListPageSizes.INSCRIPTIONS, sources.queries.single().pageSize)
        assertEquals(listOf("a", "b"), model.ids())
        // The successful first page is stored for the next start (M28).
        assertEquals(listOf("a", "b"), sources.stored!!.items.map { it.target.id })
    }

    @Test
    fun theNextPageContinuesTheBackendsSequenceAndCursorWithoutDuplicates() = runTest {
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("a"), inscription("b"), hasMore = true, nextAfter = 12))
        sources.discoverAnswers += Answer.Value(
            discoveryPage(inscription("b"), inscription("c"), hasMore = false, nextAfter = 24, sequence = SEQUENCE_TWO),
        )
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertEquals(ScopedDiscoverQuery(sequence = SEQUENCE_ONE, after = 12), sources.queries[1])
        assertEquals(listOf("a", "b", "c"), model.ids())
        // Only the first page is stored.
        assertEquals(1, sources.writes.size)
        // Nothing more exists: the near-end trigger is ignored.
        assertNull(model.loadMore())
        assertEquals(2, sources.queries.size)
    }

    @Test
    fun aFailedPageKeepsTheRecordsAndRetriesTheSamePage() = runTest {
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("a"), hasMore = true, nextAfter = 12))
        sources.discoverAnswers += Answer.Failure(ReadingFailure.NETWORK)
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("b"), nextAfter = 24))
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("a"), model.ids())
        assertEquals(ReadingFailure.NETWORK, model.state.value.failure!!.kind)
        assertFalse(model.state.value.failure!!.restart)
        // A failure disarms the near-end trigger: nothing retries on its own.
        assertNull(model.loadMore())
        assertEquals(2, sources.queries.size)
        model.retry()
        advanceUntilIdle()
        assertEquals(sources.queries[1], sources.queries[2])
        assertEquals(listOf("a", "b"), model.ids())
        assertNull(model.state.value.failure)
    }

    @Test
    fun aLoadedEmptyListIsEmpty() = runTest {
        sources.discoverAnswers += Answer.Value(discoveryPage())
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertTrue(model.state.value.empty)
    }

    @Test
    fun anAccessRefusalIsTheListsFailureStateWithItsRetry() = runTest {
        for (status in listOf(401, 403)) {
            val local = FakeListSources()
            local.discoverAnswers += Answer.Failure(ReadingFailure.UNAVAILABLE, status)
            val model = InscriptionsViewModel(local, modelScope())
            model.setActive(true)
            advanceUntilIdle()
            assertEquals(ReadingFailure.UNAVAILABLE, model.state.value.failure!!.kind)
            assertTrue(model.state.value.items.isEmpty())
            assertFalse(model.state.value.empty)
        }
    }

    @Test
    fun theStoredFirstPageRendersBeforeTheNetworkAnswers() = runTest {
        sources.stored = discoveryPage(inscription("stored-a"), inscription("stored-b"))
        val release = CompletableDeferred<Unit>()
        sources.gate = { release.await() }
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("fresh-a"), inscription("stored-b")))
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf("stored-a", "stored-b"), model.ids())
        assertTrue(model.state.value.loading)
        release.complete(Unit)
        advanceUntilIdle()
        // Untouched at its top, the refreshed page replaces it (ruling 6).
        assertEquals(listOf("fresh-a", "stored-b"), model.ids())
    }

    @Test
    fun aFailedRefreshKeepsTheStoredPageWithTheFailureState() = runTest {
        sources.stored = discoveryPage(inscription("stored-a"))
        sources.discoverAnswers += Answer.Failure(ReadingFailure.NETWORK)
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf("stored-a"), model.ids())
        assertEquals(ReadingFailure.NETWORK, model.state.value.failure!!.kind)
    }

    @Test
    fun aRefreshAfterTheReaderMovedReconcilesByIdentity() = runTest {
        sources.stored = discoveryPage(inscription("stored-a"), inscription("kept"))
        val release = CompletableDeferred<Unit>()
        sources.gate = { release.await() }
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("new"), inscription("kept")))
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        model.reportPosition(untouchedAtTop = false)
        release.complete(Unit)
        advanceUntilIdle()
        // The shown card the answer still holds stays in place; the dropped one goes; new ones append.
        assertEquals(listOf("kept", "new"), model.ids())
    }

    @Test
    fun leavingInscriptionsStopsRevalidationAndReturningUsesTheVisibleTargetFirst() = runTest {
        val cards = (1..13).map { inscription("i$it") }
        sources.discoverAnswers += Answer.Value(discoveryPage(*cards.take(12).toTypedArray(), hasMore = true))
        sources.discoverAnswers += Answer.Value(discoveryPage(cards.last(), nextAfter = 13))
        val gate = CompletableDeferred<Unit>()
        val suspended = object : ListSources by sources {
            override val cards = ContentCardReader { target ->
                sources.cardRequests += target.id
                gate.await()
                inscription(target.id)
            }
        }
        val model = InscriptionsViewModel(suspended, modelScope())
        model.setActive(true)
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        assertEquals(13, model.ids().size)
        model.setActive(false)
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(12, sources.cardRequests.size)
        model.reportVisibleKeys(setOf("catalog:i13"))
        model.setActive(false)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(12, sources.cardRequests.size)
        sources.cardRequests.clear()
        model.setActive(true)
        advanceUntilIdle()
        assertEquals("i13", sources.cardRequests.first())
        assertEquals(13, sources.cardRequests.size)
        assertEquals(cards.map { it.target.id }, model.ids())
    }

    @Test
    fun anAppStopAndStartReadsNoCardsUnlessTheStopCutARunShort() = runTest {
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("a"), inscription("b")))
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        sources.cardAnswers["a"] = Answer.Value(inscription("a"))
        sources.cardAnswers["b"] = Answer.Value(inscription("b"))
        model.setActive(false)
        model.setActive(true, resumed = true)
        advanceUntilIdle()
        assertTrue(sources.cardRequests.isEmpty())

        // A real return (a layer closed) re-reads; a stop during that run resumes it on the start.
        val gate = CompletableDeferred<Unit>()
        val held = object : ListSources by sources {
            override val cards = ContentCardReader { target ->
                sources.cardRequests += target.id
                gate.await()
                inscription(target.id)
            }
        }
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("a"), inscription("b")))
        val stopped = InscriptionsViewModel(held, modelScope())
        stopped.setActive(true)
        advanceUntilIdle()
        stopped.setActive(false)
        stopped.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), sources.cardRequests.toList())
        stopped.setActive(false)
        sources.cardRequests.clear()
        gate.complete(Unit)
        stopped.setActive(true, resumed = true)
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), sources.cardRequests.toList())
    }

    @Test
    fun revalidationOnReturnRemovesAWithdrawnCardAndKeepsCardsOnANetworkFailure() = runTest {
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("a"), inscription("b"), inscription("c")))
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertTrue(sources.cardRequests.isEmpty())

        // Leaving and returning re-reads the cards on screen (M17): 404 removes, success replaces.
        sources.cardAnswers["a"] = Answer.Value(inscription("a", title = "新标题"))
        sources.cardAnswers["b"] = Answer.Failure(ReadingFailure.NOT_FOUND, 404)
        sources.cardAnswers["c"] = Answer.Value(inscription("c"))
        model.setActive(false)
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf("a", "b", "c"), sources.cardRequests.toList())
        assertEquals(listOf("a", "c"), model.ids())
        assertEquals("新标题", model.state.value.items.first().title)

        // A network failure withdraws nothing.
        sources.cardRequests.clear()
        sources.cardAnswers["c"] = Answer.Failure(ReadingFailure.NETWORK)
        model.setActive(false)
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(2, sources.cardRequests.size)
        assertEquals(listOf("a", "c"), model.ids())
        assertEquals(listOf("catalog:a", "catalog:c"), model.state.value.items.map { it.target.identityKey })
    }
}
