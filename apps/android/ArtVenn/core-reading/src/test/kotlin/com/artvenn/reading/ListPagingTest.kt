package com.artvenn.reading

import kotlinx.coroutines.ExperimentalCoroutinesApi
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogPage
import com.artvenn.model.CatalogSummary
import com.artvenn.model.ContentCard
import com.artvenn.model.DiscoveryPage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Ported from apps/web/features/catalog-paging/catalog-paging.test.ts (every
 * case) for 书帖, and the `kind="inscription"` load logic of discovery-feed.tsx
 * for 碑刻 (M18, M19, M20).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ListPagingTest {
    private fun item(id: String, kind: CatalogKind = CatalogKind.INSCRIPTION) =
        CatalogSummary(id = id, kind = kind, title = id, aliases = emptyList())

    private fun page(
        number: Long,
        items: List<CatalogSummary>,
        pageSize: Int = 24,
        total: Long = 55,
        totalPages: Long = 3,
    ) = CatalogPage(items, total, number, pageSize, totalPages)

    private val firstPage = CatalogFirstPage.Populated(page(1, listOf(item("one"), item("duplicate"), item("duplicate"))))

    /** A loader recording each requested page; [answers] are consumed in order. */
    private class Loader(vararg answers: suspend () -> CatalogPage) : CatalogListApi {
        val pages = mutableListOf<Long>()
        val queue = answers.toMutableList()
        override suspend fun list(kind: CatalogKind, page: Long, pageSize: Int): CatalogPage {
            pages += page
            return queue.removeAt(0).invoke()
        }
    }

    private fun TestScope.paging(loader: CatalogListApi, scope: CoroutineScope = this) =
        CatalogPaging(scope, CatalogKind.INSCRIPTION, loader).also { it.reset(firstPage) }

    private fun CatalogPaging.ids() = state.value.items.map { it.id }

    // catalog-paging 1: initializes from page 1 without refetching and keeps first identities authoritative.
    @Test
    fun initializesFromPageOneWithoutRefetching() = runTest {
        val loader = Loader()
        val paging = paging(loader)
        assertSame(firstPage, paging.state.value.first)
        assertSame(firstPage.page, paging.state.value.latestPage)
        assertEquals(listOf("one", "duplicate"), paging.ids())
        assertEquals(PagingRequestState.IDLE, paging.state.value.requestState)
        advanceUntilIdle()
        assertEquals(emptyList(), loader.pages)
    }

    // catalog-paging 2: appends page 2 and page 3 in API order, deduplicates, and stops at completion.
    @Test
    fun appendsInApiOrderDeduplicatesAndStops() = runTest {
        val loader = Loader(
            { page(2, listOf(item("two"), item("duplicate"), item("three"))) },
            { page(3, listOf(item("four"))) },
        )
        val paging = paging(loader)
        paging.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf("one", "duplicate", "two", "three"), paging.ids())
        assertEquals(2L, paging.state.value.latestPage?.page)
        assertEquals(PagingRequestState.IDLE, paging.state.value.requestState)
        paging.loadNextPage()
        advanceUntilIdle()
        assertEquals(listOf("one", "duplicate", "two", "three", "four"), paging.ids())
        assertEquals(PagingRequestState.COMPLETE, paging.state.value.requestState)
        assertNull(paging.loadNextPage())
        assertEquals(listOf<Long>(2, 3), loader.pages)
    }

    // catalog-paging 3: allows only one active request and exposes loading until it settles.
    @Test
    fun allowsOnlyOneActiveRequest() = runTest {
        val pending = CompletableDeferred<CatalogPage>()
        val loader = Loader({ pending.await() })
        val paging = paging(loader)
        paging.loadNextPage()
        assertNull(paging.loadNextPage())
        advanceUntilIdle()
        assertEquals(1, loader.pages.size)
        assertEquals(PagingRequestState.LOADING, paging.state.value.requestState)
        pending.complete(page(2, listOf(item("two"))))
        advanceUntilIdle()
        assertEquals(PagingRequestState.IDLE, paging.state.value.requestState)
    }

    // catalog-paging 4: retains existing records after failure and retries the same page only on activation.
    @Test
    fun retainsRecordsAfterFailureAndRetriesTheSamePage() = runTest {
        val loader = Loader(
            { throw ReadingRequestException(503) },
            { page(2, listOf(item("two"))) },
        )
        val paging = paging(loader)
        paging.loadNextPage()
        advanceUntilIdle()
        assertEquals(PagingRequestState.NEXT_PAGE_ERROR, paging.state.value.requestState)
        assertEquals(listOf("one", "duplicate"), paging.ids())
        assertEquals(1, loader.pages.size)
        paging.loadNextPage()
        advanceUntilIdle()
        assertEquals(PagingRequestState.IDLE, paging.state.value.requestState)
        assertEquals(listOf<Long>(2, 2), loader.pages)
    }

    // catalog-paging 5a to 5e: rejects a wrong page, page size, kind, identity or metadata without replacing page 1.
    @Test
    fun rejectsAnInvalidNextPageWithoutReplacingPageOne() = runTest {
        val invalid = mapOf(
            "wrong page" to page(3, listOf(item("two"))),
            "wrong page size" to page(2, listOf(item("two")), pageSize = 12),
            "wrong kind" to page(2, listOf(item("two", CatalogKind.CALLIGRAPHY))),
            "invalid identity" to page(2, listOf(item("bad id"))),
            "invalid metadata" to page(2, listOf(item("two")), totalPages = 9),
        )
        for ((name, next) in invalid) {
            val paging = paging(Loader({ next }))
            paging.loadNextPage()
            advanceUntilIdle()
            assertEquals(PagingRequestState.NEXT_PAGE_ERROR, paging.state.value.requestState, name)
            assertSame(firstPage.page, paging.state.value.latestPage, name)
            assertEquals(listOf("one", "duplicate"), paging.ids(), name)
        }
    }

    // catalog-paging 6: aborts an unfinished request when the owner unmounts.
    @Test
    fun abortsAnUnfinishedRequestWhenTheOwnerGoesAway() = runTest {
        var cancelled = false
        val owner = CoroutineScope(coroutineContext + Job())
        val loader = Loader({
            try {
                CompletableDeferred<CatalogPage>().await()
            } catch (error: CancellationException) {
                cancelled = true
                throw error
            }
        })
        val paging = paging(loader, owner)
        val request = paging.loadNextPage()!!
        advanceUntilIdle()
        owner.cancel()
        request.join()
        assertTrue(cancelled)
    }

    // catalog-paging 7: aborts and discards a stale response when the initial state changes.
    @Test
    fun abortsAndDiscardsAStaleResponseWhenTheFirstPageChanges() = runTest {
        val pending = CompletableDeferred<CatalogPage>()
        var cancelled = false
        val loader = Loader({
            try {
                pending.await()
            } catch (error: CancellationException) {
                cancelled = true
                throw error
            }
        })
        val paging = paging(loader)
        paging.loadNextPage()
        advanceUntilIdle()
        paging.reset(CatalogFirstPage.Populated(page(1, listOf(item("replacement")), total = 1, totalPages = 1)))
        advanceUntilIdle()
        assertTrue(cancelled)
        pending.complete(page(2, listOf(item("stale"))))
        advanceUntilIdle()
        assertEquals(listOf("replacement"), paging.ids())
        assertEquals(PagingRequestState.COMPLETE, paging.state.value.requestState)
    }

    @Test
    fun theFirstPageIsRequestedWithTwentyFourAndMappedToItsState() = runTest {
        val loader = Loader({ page(1, listOf(item("a", CatalogKind.CALLIGRAPHY)), total = 30, totalPages = 2) })
        val paging = CatalogPaging(this, CatalogKind.CALLIGRAPHY, loader)
        paging.loadFirstPage()
        advanceUntilIdle()
        assertEquals(listOf<Long>(1), loader.pages)
        assertEquals(PagingRequestState.IDLE, paging.state.value.requestState)
        assertFalse(paging.state.value.firstLoading)

        val empty = CatalogPaging(this, CatalogKind.CALLIGRAPHY, Loader({ page(1, emptyList(), total = 0, totalPages = 0) }))
        empty.loadFirstPage()
        advanceUntilIdle()
        assertTrue(empty.state.value.first is CatalogFirstPage.Empty)
        assertEquals(PagingRequestState.COMPLETE, empty.state.value.requestState)
    }

    @Test
    fun aFailedFirstPageShowsItsStateAndCanBeRequestedAgain() = runTest {
        val loader = Loader(
            { throw ReadingRequestException(403) },
            { throw ReadingRequestException(500) },
            { page(1, listOf(item("a", CatalogKind.CALLIGRAPHY)), total = 1, totalPages = 1) },
        )
        val paging = CatalogPaging(this, CatalogKind.CALLIGRAPHY, loader)
        paging.loadFirstPage()
        advanceUntilIdle()
        assertEquals(CatalogFirstPage.Unavailable, paging.state.value.first)
        paging.loadFirstPage()
        advanceUntilIdle()
        assertEquals(CatalogFirstPage.UnexpectedError, paging.state.value.first)
        paging.loadFirstPage()
        advanceUntilIdle()
        assertEquals(listOf("a"), paging.ids())
    }

    @Test
    fun aStoredFirstPageIsRefreshedWithoutJumpsAndKeptOnFailure() = runTest {
        var untouched = false
        val loader = Loader(
            { throw ReadingRequestException(ReadingFailure.NETWORK) },
            { page(1, listOf(item("b", CatalogKind.CALLIGRAPHY), item("c", CatalogKind.CALLIGRAPHY)), total = 2, totalPages = 1) },
        )
        val paging = CatalogPaging(this, CatalogKind.CALLIGRAPHY, loader, untouchedAtTop = { untouched })
        paging.restore(page(1, listOf(item("a", CatalogKind.CALLIGRAPHY), item("b", CatalogKind.CALLIGRAPHY)), total = 2, totalPages = 1))
        assertEquals(listOf("a", "b"), paging.ids())
        paging.loadFirstPage()
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), paging.ids())
        paging.loadFirstPage()
        advanceUntilIdle()
        assertEquals(listOf("b", "c"), paging.ids())
    }

    @Test
    fun showsOnlyRecordsOfTheListKind() {
        val state = CatalogPagingState.initial(
            CatalogFirstPage.Populated(page(1, listOf(item("a", CatalogKind.CALLIGRAPHY), item("b")), total = 2, totalPages = 1)),
        )
        assertEquals(listOf("a"), state.displayItems(CatalogKind.CALLIGRAPHY).map { it.id })
    }

    @Test
    fun checksThePageInvariants() {
        assertTrue(PageChecks.invariantsHold(55, 3, 24, 3, 7))
        assertTrue(PageChecks.invariantsHold(0, 1, 24, 0, 0))
        assertFalse(PageChecks.invariantsHold(0, 1, 24, 1, 0))
        assertFalse(PageChecks.invariantsHold(55, 1, 24, 3, 25))
        assertFalse(PageChecks.invariantsHold(2, 1, 24, 1, 3))
        assertFalse(PageChecks.invariantsHold(55, 4, 24, 3, 1))
        assertTrue(PageChecks.invariantsHold(55, 4, 24, 3, 0))
    }

    @Test
    fun theNearEndTriggerFollowsTheWebMargin() {
        assertEquals(300, NearEnd.THRESHOLD_DP)
        assertTrue(NearEnd.reached(remainingPx = 900f, thresholdPx = 900f))
        assertFalse(NearEnd.reached(remainingPx = 901f, thresholdPx = 900f))
        assertEquals(12, ListPageSizes.INSCRIPTIONS)
        assertEquals(24, ListPageSizes.CALLIGRAPHY)
        assertEquals(20, ListPageSizes.SEARCH)
    }

    // 碑刻 (M18, M20).
    private class Scoped(vararg answers: suspend (ScopedDiscoverQuery) -> DiscoveryPage) : ScopedDiscoverApi {
        val queries = mutableListOf<ScopedDiscoverQuery>()
        val queue = answers.toMutableList()
        override suspend fun discover(query: ScopedDiscoverQuery): DiscoveryPage {
            queries += query
            return queue.removeAt(0).invoke(query)
        }
    }

    private fun discovery(ids: List<String>, nextAfter: Long, hasMore: Boolean, sequence: String = "sequence-a") =
        DiscoveryPage(ids.map { catalogCard(it) }, hasMore, nextAfter, sequence)

    private val noCards = ContentCardReader { catalogCard(it.id) }

    @Test
    fun inscriptionsPageWithTheBackendSequenceAndCursorWithoutDuplicates() = runTest {
        val api = Scoped(
            { discovery(listOf("a", "b"), 2, true) },
            { discovery(listOf("b", "c"), 4, false) },
        )
        val list = InscriptionList(this, api, noCards)
        list.loadInitial()
        advanceUntilIdle()
        list.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(ScopedDiscoverQuery(null, 0), ScopedDiscoverQuery("sequence-a", 2)), api.queries)
        assertEquals(12, api.queries[0].pageSize)
        assertEquals(CatalogKind.INSCRIPTION, api.queries[0].kind)
        assertEquals(listOf("a", "b", "c"), list.state.value.items.map(ContentCard::title))
        assertFalse(list.state.value.canLoadMore)
        assertNull(list.loadMore())
    }

    @Test
    fun inscriptionsKeepRecordsOnFailureAndRestartAfterARefusal() = runTest {
        val api = Scoped(
            { discovery(listOf("a"), 1, true) },
            { throw ReadingRequestException(ReadingFailure.NETWORK) },
            { discovery(listOf("b"), 2, true) },
            { throw ReadingRequestException(409) },
            { discovery(listOf("z"), 1, true, sequence = "sequence-b") },
        )
        val list = InscriptionList(this, api, noCards)
        list.loadInitial()
        advanceUntilIdle()
        list.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("a"), list.state.value.items.map(ContentCard::title))
        assertFalse(list.state.value.failure!!.restart)
        list.retry()
        advanceUntilIdle()
        assertEquals(ScopedDiscoverQuery("sequence-a", 1), api.queries[2])
        list.loadMore()
        advanceUntilIdle()
        assertTrue(list.state.value.failure!!.restart)
        list.retry()
        advanceUntilIdle()
        assertEquals(ScopedDiscoverQuery(null, 0), api.queries[4])
        assertEquals(listOf("z"), list.state.value.items.map(ContentCard::title))
    }

    @Test
    fun inscriptionsShowTheEmptyStateAndOmitUnknownTargets() = runTest {
        val api = Scoped({ DiscoveryPage(listOf(unknownCard("future")), false, 1, "sequence-a") })
        val list = InscriptionList(this, api, noCards)
        list.loadInitial()
        advanceUntilIdle()
        assertTrue(list.state.value.empty)
    }

    @Test
    fun inscriptionsRefreshAStoredFirstPageWithoutJumps() = runTest {
        val api = Scoped({ discovery(listOf("b", "c"), 2, true) })
        val list = InscriptionList(this, api, noCards, untouchedAtTop = { false })
        list.restore(discovery(listOf("a", "b"), 2, true))
        assertEquals(listOf("a", "b"), list.state.value.items.map(ContentCard::title))
        list.loadInitial()
        advanceUntilIdle()
        assertEquals(listOf("b", "c"), list.state.value.items.map(ContentCard::title))
    }

    @Test
    fun inscriptionsRevalidateTheShownCards() = runTest {
        val api = Scoped({ discovery(listOf("a", "b"), 2, false) })
        val reader = ContentCardReader { if (it.id == "a") throw ReadingRequestException(404) else catalogCard(it.id, "新") }
        val list = InscriptionList(this, api, reader)
        list.loadInitial()
        advanceUntilIdle()
        list.revalidate()
        advanceUntilIdle()
        assertEquals(listOf("新"), list.state.value.items.map(ContentCard::title))
    }
}
