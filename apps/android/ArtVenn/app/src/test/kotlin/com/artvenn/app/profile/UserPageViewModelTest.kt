package com.artvenn.app.profile

import com.artvenn.app.data.UserPageSources
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The 用户 guest page's device lists (N11, N12) through its ViewModel on fake sources, against
 * apps/web/features/authors/profile-list.tsx (pages of 12; 作品 and 喜欢 of a guest are empty) and
 * local-content-list.ts (at most 12 `readContentCard` reads in flight, a 404 skipped, any other
 * failure fails the list), with each page resolving only what it shows (D22).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class UserPageViewModelTest {
    private class FakeUserPageSources : UserPageSources {
        var favoriteTargets: List<ContentTarget> = emptyList()
        var historyTargets: List<ContentTarget> = emptyList()
        val missing = HashSet<String>()
        val hits = mutableMapOf<ContentTarget, ContentCard>()
        val stored = mutableMapOf<ContentTarget, CompletableDeferred<ContentCard?>>()
        override suspend fun storedCard(target: ContentTarget): ContentCard? = stored[target]?.await()
        val delayed = mutableMapOf<ContentTarget, CompletableDeferred<Unit>>()
        val errors = mutableMapOf<ContentTarget, Int>()
        override fun cachedCard(target: ContentTarget): ContentCard? = hits[target]

        var failing: Int? = null
        var gate: CompletableDeferred<Unit>? = null
        val reads = CopyOnWriteArrayList<String>()
        val storeReads = CopyOnWriteArrayList<String>()
        val inFlight = AtomicInteger()
        var peak = 0

        override val cards = ContentCardReader { target ->
            reads += target.id
            val now = inFlight.incrementAndGet()
            synchronized(this) { peak = maxOf(peak, now) }
            try {
                gate?.await()
                delayed[target]?.await()
                errors[target]?.let { throw ReadingRequestException(it) }
                failing?.let { throw ReadingRequestException(it) }
                if (target.id in missing) throw ReadingRequestException(404)
                cardFor(target)
            } finally {
                inFlight.decrementAndGet()
            }
        }

        override suspend fun favorites(): List<ContentTarget> {
            storeReads += "favorites"
            return favoriteTargets
        }

        override suspend fun history(): List<ContentTarget> {
            storeReads += "history"
            return historyTargets
        }

        val layoutFlow = MutableStateFlow(FeedLayout.SINGLE)
        override val currentFeedLayout: FeedLayout get() = layoutFlow.value
        override val feedLayout = layoutFlow
    }

    private fun TestScope.model(sources: FakeUserPageSources) =
        UserPageViewModel(sources, CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob()))

    private fun target(n: Int) = ContentTarget(ContentTargetType.WORK, "work-" + n.toString().padStart(32, '0'))

    private fun ids(cards: List<ContentCard>) = cards.map { it.target.id }

    @Test
    fun worksAndLikesAreEmptyWithoutAnyRequest() = runTest {
        val sources = FakeUserPageSources().apply { favoriteTargets = listOf(target(1)) }
        val model = model(sources)
        model.activate(UserTab.WORKS)
        model.activate(UserTab.LIKES)
        advanceUntilIdle()
        assertNull(model.list(UserTab.WORKS))
        assertNull(model.list(UserTab.LIKES))
        assertTrue(UserPageViewModel.EMPTY.empty)
        assertEquals(emptyList<String>(), sources.reads)
        assertEquals(emptyList<String>(), sources.storeReads)
    }

    @Test
    fun favoritesResolveOnlyWhatEachPageShowsInOrderAndSkipA404() = runTest {
        val sources = FakeUserPageSources().apply {
            favoriteTargets = (1..30).map(::target)
            missing += target(2).id
            gate = CompletableDeferred()
        }
        val model = model(sources)
        model.activate(UserTab.FAVORITES)
        runCurrent()
        // The first batch is in flight: twelve reads, no more.
        assertEquals(12, sources.reads.size)
        assertTrue(model.favorites.state.value.loading)
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertEquals(12, sources.peak)
        // D22: page 1 reads only until it holds twelve cards (one more for the skipped 404), not the whole list.
        assertEquals((1..13).map { target(it).id }, sources.reads)
        val state = model.favorites.state.value
        assertEquals(ids((1..13).filter { it != 2 }.map { cardFor(target(it)) }), ids(state.items))
        assertTrue(state.canLoadMore)

        model.loadMore(UserTab.FAVORITES)
        advanceUntilIdle()
        // The next page continues from the next unread entry.
        assertEquals((1..25).map { target(it).id }, sources.reads)
        assertEquals(24, model.favorites.state.value.items.size)
        model.loadMore(UserTab.FAVORITES)
        advanceUntilIdle()
        assertEquals(30, sources.reads.size)
        assertEquals(29, model.favorites.state.value.items.size)
        assertEquals(29L, model.favorites.state.value.total)
        assertTrue(!model.favorites.state.value.hasMore)
        assertEquals(listOf("favorites"), sources.storeReads)
    }

    @Test
    fun anEmptyDeviceListShowsTheEmptyState() = runTest {
        val sources = FakeUserPageSources()
        val model = model(sources)
        model.activate(UserTab.FAVORITES)
        model.activate(UserTab.HISTORY)
        advanceUntilIdle()
        assertTrue(model.favorites.state.value.empty)
        assertTrue(model.history.state.value.empty)
        assertEquals(emptyList<String>(), sources.reads)
    }

    @Test
    fun historyListsTheDeviceHistoryNewestFirst() = runTest {
        val sources = FakeUserPageSources().apply { historyTargets = listOf(target(3), target(1), target(2)) }
        val model = model(sources)
        model.activate(UserTab.HISTORY)
        advanceUntilIdle()
        assertEquals(listOf(target(3).id, target(1).id, target(2).id), ids(model.history.state.value.items))
        assertEquals(listOf("history"), sources.storeReads)
    }

    @Test
    fun anyOtherFailureFailsTheWholeListAndRetryReadsAgain() = runTest {
        val sources = FakeUserPageSources().apply {
            favoriteTargets = listOf(target(1), target(2))
            failing = 503
        }
        val model = model(sources)
        model.activate(UserTab.FAVORITES)
        advanceUntilIdle()
        val failed = model.favorites.state.value
        assertEquals(ReadingFailure.UNAVAILABLE, failed.failure?.kind)
        assertEquals(emptyList<ContentCard>(), failed.items)
        sources.failing = null
        model.retry(UserTab.FAVORITES)
        advanceUntilIdle()
        assertEquals(listOf(target(1).id, target(2).id), ids(model.favorites.state.value.items))
        assertNull(model.favorites.state.value.failure)
    }

    @Test
    fun guestPullReadsOnlyTheSelectedDeviceListAndKeepsTheLastCardsWhenOffline() = runTest {
        val sources = FakeUserPageSources().apply { historyTargets = listOf(target(1)) }
        val model = model(sources)
        model.activate(UserTab.HISTORY)
        advanceUntilIdle()
        sources.historyTargets = listOf(target(2))
        sources.failing = 503
        model.pullToRefresh(UserTab.HISTORY)
        assertEquals(listOf(target(1).id), ids(model.history.state.value.items))
        sources.failing = null
        model.pullToRefresh(UserTab.HISTORY)
        assertEquals(listOf(target(2).id), ids(model.history.state.value.items))
        model.pullToRefresh(UserTab.WORKS)
        model.pullToRefresh(UserTab.LIKES)
        assertEquals(listOf("history", "history", "history"), sources.storeReads)
    }

    @Test
    fun returningToUnchangedLocalHistoryReusesOnlyRecentlyConfirmedCardsAndKeepsTheCursor() = runTest {
        var now = 0L
        val sources = FakeUserPageSources().apply {
            historyTargets = (1..27).map(::target)
            historyTargets.forEach { hits[it] = cardFor(it) }
        }
        val model = UserPageViewModel(sources, backgroundScope) { now }
        fun visit() {
            model.activate(UserTab.HISTORY)
            runCurrent()
        }
        visit()
        model.loadMore(UserTab.HISTORY)
        runCurrent()
        assertEquals(24, sources.reads.size)
        now = 29_999L
        visit()
        assertEquals(24, sources.reads.size)
        model.loadMore(UserTab.HISTORY)
        runCurrent()
        assertEquals(sources.historyTargets, model.history.state.value.items.map { it.target })
        assertEquals(27, sources.reads.size)
        now = 30_000L
        visit()
        assertEquals(54, sources.reads.size)
        sources.hits.remove(target(2))
        sources.missing += target(2).id
        visit()
        assertTrue(model.history.state.value.items.none { it.target == target(2) })
        sources.historyTargets = listOf(target(7), target(1))
        visit()
        assertEquals(sources.historyTargets, model.history.state.value.items.map { it.target })
        val reads = sources.reads.size
        model.pullToRefresh(UserTab.HISTORY)
        assertEquals(reads + 2, sources.reads.size)
    }

    @Test
    fun retryingAChangedHistoryCannotAcceptThePartialPreviewAsAConfirmedWindow() = runTest {
        val sources = FakeUserPageSources().apply {
            historyTargets = listOf(target(1))
            hits[target(1)] = cardFor(target(1))
        }
        val model = model(sources)
        model.activate(UserTab.HISTORY)
        advanceUntilIdle()
        sources.historyTargets = listOf(target(2), target(1))
        sources.errors[target(2)] = 503
        model.activate(UserTab.HISTORY)
        advanceUntilIdle()
        assertEquals(503, model.history.state.value.failure?.status)
        assertEquals(listOf(target(1)), model.history.state.value.items.map { it.target })
        sources.errors.clear()
        model.retry(UserTab.HISTORY)
        advanceUntilIdle()
        assertEquals(2, sources.reads.count { it == target(2).id })
        assertEquals(sources.historyTargets, model.history.state.value.items.map { it.target })
        assertNull(model.history.state.value.failure)
    }

    @Test
    fun eachActivationReadsTheStoredListAsItIsNow() = runTest {
        val sources = FakeUserPageSources().apply { favoriteTargets = listOf(target(1), target(2)) }
        val model = model(sources)
        model.activate(UserTab.FAVORITES)
        advanceUntilIdle()
        assertEquals(2, model.favorites.state.value.items.size)
        // A favorite removed elsewhere, and a newer one added, show on the next activation.
        sources.favoriteTargets = listOf(target(5), target(1))
        model.activate(UserTab.FAVORITES)
        advanceUntilIdle()
        assertEquals(listOf(target(5).id, target(1).id), ids(model.favorites.state.value.items))
        assertEquals(listOf("favorites", "favorites"), sources.storeReads)
    }

    @Test
    fun oneSlowCardDoesNotHoldBackHitsOrSiblingsAndRetryFillsTheSamePositions() = runTest {
        val wait = CompletableDeferred<Unit>()
        val sources = FakeUserPageSources().apply {
            historyTargets = (1..15).map(::target)
            delayed[target(1)] = wait
            hits[target(1)] = workCardOf(1, "旧标题")
            hits[target(4)] = workCardOf(4)
            errors[target(4)] = 410
            errors[target(8)] = 503
        }
        val model = model(sources)
        model.activate(UserTab.HISTORY)
        runCurrent()
        val during = model.history.state.value
        assertTrue(during.loading)
        assertEquals("旧标题", during.items.first().title)
        assertEquals((1..12).filter { it !in listOf(4, 8) }.map { target(it).id }, ids(during.items))
        wait.complete(Unit)
        advanceUntilIdle()
        val failed = model.history.state.value
        assertEquals(503, failed.failure?.status)
        assertTrue(!failed.canLoadMore)
        assertEquals(cardFor(target(1)), failed.items.first())
        assertTrue(target(4).id !in ids(failed.items))
        sources.errors.remove(target(8))
        model.retry(UserTab.HISTORY)
        advanceUntilIdle()
        assertEquals((1..13).filter { it != 4 }.map { target(it).id }, ids(model.history.state.value.items))
        model.loadMore(UserTab.HISTORY)
        advanceUntilIdle()
        assertEquals((1..15).filter { it != 4 }.map { target(it).id }, ids(model.history.state.value.items))
    }

    @Test
    fun guestFavoritesUseOnlyMatchingHitsAndRefusalWithdrawsThePreview() = runTest {
        val sources = FakeUserPageSources().apply {
            favoriteTargets = listOf(target(1), target(2))
            hits[target(1)] = workCardOf(1)
            hits[target(2)] = workCardOf(9)
            gate = CompletableDeferred()
            failing = 403
        }
        val model = model(sources)
        model.activate(UserTab.FAVORITES)
        runCurrent()
        assertEquals(listOf(target(1).id), ids(model.favorites.state.value.items))
        sources.gate!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(model.favorites.state.value.items.isEmpty())
        assertEquals(403, model.favorites.state.value.failure?.status)
    }

    @Test
    fun diskHitsRaceTheServerAndCanNeverUndoLiveWithdrawalOrFreshContent() = runTest {
        val sources = FakeUserPageSources().apply {
            historyTargets = (1..3).map(::target)
            delayed[target(1)] = CompletableDeferred()
            missing += target(2).id
            for (item in historyTargets) stored[item] = CompletableDeferred()
        }
        val model = model(sources)
        model.activate(UserTab.HISTORY)
        runCurrent()
        assertEquals(listOf(cardFor(target(3))), model.history.state.value.items)
        for ((index, item) in sources.historyTargets.withIndex()) {
            sources.stored.getValue(item).complete(workCardOf(index + 1, "之前"))
        }
        runCurrent()
        assertEquals(listOf(workCardOf(1, "之前"), cardFor(target(3))), model.history.state.value.items)
        sources.delayed.getValue(target(1)).complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(cardFor(target(1)), cardFor(target(3))), model.history.state.value.items)
    }

    private companion object {
        fun cardFor(target: ContentTarget): ContentCard = workCardOf(target.id.removePrefix("work-").toInt(), title = "作品 ${target.id.takeLast(2)}")
    }
}
