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

    private companion object {
        fun cardFor(target: ContentTarget): ContentCard = workCardOf(target.id.removePrefix("work-").toInt(), title = "作品 ${target.id.takeLast(2)}")
    }
}
