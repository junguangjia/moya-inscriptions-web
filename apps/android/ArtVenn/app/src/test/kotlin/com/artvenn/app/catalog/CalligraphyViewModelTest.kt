package com.artvenn.app.catalog

import com.artvenn.model.CatalogKind
import com.artvenn.reading.CatalogFirstPage
import com.artvenn.reading.PagingRequestState
import com.artvenn.reading.ReadingFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 书帖 全部 (M19, M20, M28, M33) through its ViewModel, on fake sources. */
@OptIn(ExperimentalCoroutinesApi::class)
class CalligraphyViewModelTest {
    private val sources = FakeListSources()

    private fun TestScope.model() = CalligraphyViewModel(sources, modelScope())

    private fun CalligraphyViewModel.records() = state.value as CalligraphyContent.Records

    private fun CalligraphyViewModel.ids() = records().items.map { it.id }

    @Test
    fun theFirstPageListsCalligraphyInPagesOfTwentyFour() = runTest {
        sources.catalogAnswers += Answer.Value(catalogPage(1, listOf(calligraphy("one"), calligraphy("two"))))
        val model = model()
        assertEquals(CalligraphyContent.Loading, model.state.value)
        assertTrue("nothing is requested before the panel is active", sources.catalogRequests.isEmpty())
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf(Triple(CatalogKind.CALLIGRAPHY, 1L, 24)), sources.catalogRequests)
        assertEquals(listOf("one", "two"), model.ids())
        assertEquals(PagingRequestState.IDLE, model.records().requestState)
        assertEquals(listOf("one", "two"), sources.storedCatalog!!.items.map { it.id })
        // Activation again does not reload or revalidate 书帖.
        model.setActive(false)
        assertNull(model.setActive(true))
        assertEquals(1, sources.catalogRequests.size)
    }

    @Test
    fun theNextPageAppendsWithoutDuplicatesAndStopsAtTheEnd() = runTest {
        sources.catalogAnswers += Answer.Value(catalogPage(1, listOf(calligraphy("one"), calligraphy("dup"))))
        sources.catalogAnswers += Answer.Value(catalogPage(2, listOf(calligraphy("two"), calligraphy("dup"), calligraphy("three"))))
        sources.catalogAnswers += Answer.Value(catalogPage(3, listOf(calligraphy("four"))))
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        model.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf("one", "dup", "two", "three"), model.ids())
        model.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf("one", "dup", "two", "three", "four"), model.ids())
        assertEquals(PagingRequestState.COMPLETE, model.records().requestState)
        assertNull(model.loadNextPage())
        assertEquals(listOf(1L, 2L, 3L), sources.catalogRequests.map { it.second })
        assertTrue(sources.catalogRequests.all { it.first == CatalogKind.CALLIGRAPHY && it.third == 24 })
        // Only page 1 is stored.
        assertEquals(1, sources.writes.size)
    }

    @Test
    fun aFailedPageKeepsTheRecordsAndRetriesTheSamePage() = runTest {
        sources.catalogAnswers += Answer.Value(catalogPage(1, listOf(calligraphy("one"))))
        sources.catalogAnswers += Answer.Failure(ReadingFailure.NETWORK)
        sources.catalogAnswers += Answer.Value(catalogPage(2, listOf(calligraphy("two"))))
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        model.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf("one"), model.ids())
        assertEquals(PagingRequestState.NEXT_PAGE_ERROR, model.records().requestState)
        model.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L, 2L), sources.catalogRequests.map { it.second })
        assertEquals(listOf("one", "two"), model.ids())
    }

    @Test
    fun emptyUnavailableAndUnexpectedFirstPages() = runTest {
        suspend fun first(answer: Answer<com.artvenn.model.CatalogPage>): CalligraphyContent {
            val local = FakeListSources()
            local.catalogAnswers += answer
            val model = CalligraphyViewModel(local, modelScope())
            model.setActive(true)
            advanceUntilIdle()
            return model.state.value
        }
        assertEquals(CalligraphyContent.Empty, first(Answer.Value(catalogPage(1, emptyList(), total = 0))))
        // 503, and 401 or 403 under A1 ruling 8 (an empty Backend origin reads as 503).
        for (status in listOf(503, 401, 403)) {
            assertEquals(CalligraphyContent.Unavailable, first(Answer.Failure(ReadingFailure.UNAVAILABLE, status)))
        }
        assertEquals(CalligraphyContent.UnexpectedError, first(Answer.Failure(ReadingFailure.NETWORK)))
        assertEquals(CalligraphyContent.UnexpectedError, first(Answer.Failure(ReadingFailure.UNEXPECTED, 500)))
        // A page the schema rejects (totalPages disagrees with total) is an unexpected error.
        assertEquals(CalligraphyContent.UnexpectedError, first(Answer.Value(catalogPage(1, emptyList()).copy(totalPages = 9))))
    }

    @Test
    fun retryAfterAFailedFirstPageRequestsPageOneAgain() = runTest {
        sources.catalogAnswers += Answer.Failure(ReadingFailure.UNAVAILABLE, 503)
        sources.catalogAnswers += Answer.Value(catalogPage(1, listOf(calligraphy("one"))))
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(CalligraphyContent.Unavailable, model.state.value)
        val release = CompletableDeferred<Unit>()
        sources.gate = { release.await() }
        model.retryFirstPage()
        runCurrent()
        assertEquals(CalligraphyContent.Loading, model.state.value)
        release.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("one"), model.ids())
        assertEquals(listOf(1L, 1L), sources.catalogRequests.map { it.second })
    }

    @Test
    fun theStoredFirstPageRendersBeforeTheNetworkAnswers() = runTest {
        sources.storedCatalog = catalogPage(1, listOf(calligraphy("stored")))
        val release = CompletableDeferred<Unit>()
        sources.gate = { release.await() }
        sources.catalogAnswers += Answer.Value(catalogPage(1, listOf(calligraphy("fresh"))))
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf("stored"), model.ids())
        release.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("fresh"), model.ids())
    }

    @Test
    fun aFailedRefreshKeepsTheStoredPageAndOffersItsRetry() = runTest {
        sources.storedCatalog = catalogPage(1, listOf(calligraphy("stored")))
        sources.catalogAnswers += Answer.Failure(ReadingFailure.UNAVAILABLE, 403)
        sources.catalogAnswers += Answer.Value(catalogPage(1, listOf(calligraphy("fresh"))))
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf("stored"), model.ids())
        assertEquals(CatalogFirstPage.Unavailable, model.records().refreshFailure)
        // The paging of a stale page waits for the retry.
        assertNull(model.loadNextPage())
        val release = CompletableDeferred<Unit>()
        sources.gate = { release.await() }
        model.retryFirstPage()
        runCurrent()
        assertTrue(model.records().refreshing)
        assertNull(model.records().refreshFailure)
        release.complete(Unit)
        advanceUntilIdle()
        assertNull(model.records().refreshFailure)
        assertEquals(listOf("fresh"), model.ids())
    }

    @Test
    fun recordsOfAnotherKindAreNotShown() = runTest {
        sources.catalogAnswers += Answer.Value(
            catalogPage(1, listOf(calligraphy("ink"), calligraphy("stone", kind = CatalogKind.INSCRIPTION))),
        )
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf("ink"), model.ids())
    }
}
