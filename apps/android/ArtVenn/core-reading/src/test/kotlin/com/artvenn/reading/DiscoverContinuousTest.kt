package com.artvenn.reading

import com.artvenn.model.DiscoverQueueRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverContinuousTest {
    private val store = MemoryProgressStore()
    private fun TestScope.reader(api: DiscoverQueueApi) = DiscoverFeed(
        this, DiscoverQueueSession(store, api), ContentCardReader { catalogCard(it.id) }, { DiscoverPreferences.DEFAULT },
    )

    @Test
    fun continuesAtAnExhaustedQueueKeepingScrollAnchorAndServerOrder() = runTest {
        val two = "caca1000-0000-4000-8000-000000000002"
        val calls = mutableListOf<DiscoverQueueRequest>()
        val feed = reader { request ->
            calls.add(request)
            when (calls.size) {
                1 -> queuePage(listOf("a", "b", "c").map { catalogCard(it) }, listOf(1L, 2L, 3L), false, created = true)
                2 -> queuePage(listOf("c", "d", "a").map { catalogCard(it) }, listOf(1L, 2L, 3L), true, two, true)
                else -> queuePage(listOf(catalogCard("e")), listOf(4L), false, two)
            }
        }
        feed.loadInitial()
        advanceUntilIdle()
        val old = feed.state.value.entries
        feed.continueReading()
        advanceUntilIdle()
        val joined = feed.state.value.entries
        assertEquals(old.map { it.key }, joined.take(3).map { it.key })
        assertEquals(listOf("a", "b", "c", "d", "a"), joined.map { it.card.target.id })
        assertEquals(joined.size, joined.distinctBy { it.key }.size)
        assertEquals(two, feed.state.value.cursor?.queue)
        assertNull(calls.last().queue)
        assertNull(calls.last().token)
        assertEquals(0L, calls.last().after)
        assertTrue(calls.last().passed.isEmpty())
        val resume = assertNotNull(feed.state.value.snapshot())
        assertEquals(two, resume.queue)
        assertEquals(listOf(1L, 2L, 3L), resume.entries.map { it.ordinal })
        assertTrue(resume.entries.all { it.round == 0L && it.anchorKey == null })
        feed.reportPassed(listOf(2L))
        advanceUntilIdle()
        assertEquals(listOf(2L), DiscoverQueueRecordCodec.decode(store.value)?.passed)
        feed.continueReading()
        advanceUntilIdle()
        assertEquals(two, calls.last().queue)
        assertEquals(3L, calls.last().after)
        assertEquals("e", feed.state.value.entries.last().card.target.id)
        assertEquals(old[2].key, feed.state.value.entries[2].key)
    }

    @Test
    fun restoringThreeCachedPagesReconcilesTheirOrdinalsBeforeLoadingTheFourth() = runTest {
        val api = FakeQueueServer(total = 48)
        val first = reader(api)
        first.loadInitial()
        advanceUntilIdle()
        repeat(2) { first.continueReading(); advanceUntilIdle() }
        val snapshot = assertNotNull(first.state.value.snapshot())
        assertEquals(36, snapshot.entries.size)
        val next = DiscoverFeed(this, DiscoverQueueSession(store, api),
            ContentCardReader { catalogCard(it.id) }, { DiscoverPreferences.DEFAULT }, { false })
        next.restore(snapshot)
        next.loadInitial()
        advanceUntilIdle()
        assertEquals(36, next.state.value.entries.size)
        repeat(3) {
            next.continueReading()
            advanceUntilIdle()
            assertNull(next.state.value.failure)
        }
        assertEquals(48, next.state.value.entries.size)
        assertEquals(48L, next.state.value.cursor?.nextAfter)
    }

    @Test
    fun oneUnseenCardLeftAfterRelaunchStillStartsTheNextQueue() = runTest {
        val api = FakeQueueServer(total = 12)
        val first = reader(api)
        first.loadInitial()
        advanceUntilIdle()
        first.reportPassed((1L..11L).toList())
        advanceUntilIdle()
        val resumed = reader(api)
        resumed.loadInitial()
        advanceUntilIdle()
        assertEquals(12L, resumed.state.value.entries.single().ordinal)
        resumed.reportPassed(listOf(12L))
        advanceUntilIdle()
        assertTrue(resumed.state.value.canContinue)
        resumed.continueReading()
        advanceUntilIdle()
        assertEquals(13, resumed.state.value.entries.size)
        assertEquals(2, api.generation)
        assertEquals(1L, resumed.state.value.entries[1].ordinal)
    }

    @Test
    fun aFailedRolloverCanRetryInPlaceButAnEmptyOrLoneQueueCannotLoop() = runTest {
        val api = FakeQueueServer(total = 3)
        val feed = reader(api)
        feed.loadInitial()
        advanceUntilIdle()
        val old = feed.state.value.entries
        api.failNext = ReadingRequestException(ReadingFailure.NETWORK)
        feed.continueReading()
        advanceUntilIdle()
        assertEquals(old, feed.state.value.entries)
        assertFalse(feed.state.value.canContinue)
        assertNull(feed.continueReading())
        feed.retry()
        advanceUntilIdle()
        assertEquals(old, feed.state.value.entries.take(3))
        assertEquals(6, feed.state.value.entries.size)
        api.total = 0
        feed.continueReading()
        advanceUntilIdle()
        assertFalse(feed.state.value.canContinue)
        assertEquals(6, feed.state.value.entries.size)
        assertTrue(checkNotNull(feed.state.value.snapshot()).entries.isEmpty())
        assertNull(feed.continueReading())
        api.total = 1
        feed.refresh()
        advanceUntilIdle()
        assertEquals(1, feed.state.value.entries.size)
        assertNull(feed.continueReading())
    }

    @Test
    fun identicalRankedPagesShowDifferentLeadsButUseTheOriginalProgressAndCursor() = runTest {
        val api = FakeQueueServer(total = 20)
        val feed = reader(api)
        feed.loadInitial()
        advanceUntilIdle()
        repeat(2) { pass ->
            feed.refresh()
            advanceUntilIdle()
            val entries = feed.state.value.entries
            assertEquals((1L..12L).toSet(), entries.map { it.ordinal }.toSet())
            assertEquals(12, entries.size)
            assertEquals(if (pass == 0) 5L else 9L, entries.first().ordinal)
            assertEquals(12L, feed.state.value.cursor?.nextAfter)
        }
        assertEquals(3, api.requests.size)
        feed.reportPassed(listOf(feed.state.value.entries.first().ordinal))
        advanceUntilIdle()
        val progress = checkNotNull(DiscoverQueueRecordCodec.decode(store.value))
        assertEquals(0L, progress.after)
        assertEquals(listOf(9L), progress.passed)
        feed.continueReading()
        advanceUntilIdle()
        assertEquals(12L, api.requests.last().after)
        assertEquals(20, feed.state.value.entries.distinctBy { it.key }.size)
    }

    @Test
    fun evenTwoCardsCanAlternateAndOnlyTheNewResponseIsDisplayed() = runTest {
        val api = FakeQueueServer(total = 2)
        val feed = reader(api)
        feed.loadInitial()
        advanceUntilIdle()
        for (expected in listOf(2L, 1L, 2L)) {
            feed.refresh()
            advanceUntilIdle()
            assertEquals(expected, feed.state.value.entries.first().ordinal)
        }
        api.withdrawn += 2L
        feed.refresh()
        advanceUntilIdle()
        assertEquals(1L, feed.state.value.entries.single().ordinal)
        assertEquals(5, api.requests.size)
    }

    @Test
    fun refreshDuringPagingWaitsAndCoalescesRepeatedTaps() = runTest {
        val api = FakeQueueServer(total = 20)
        val gate = CompletableDeferred<Unit>()
        val feed = reader { request ->
            if (request.queue != null) gate.await()
            api.serve(request)
        }
        feed.loadInitial()
        advanceUntilIdle()
        feed.continueReading()
        advanceUntilIdle()
        repeat(3) { feed.refresh() }
        advanceUntilIdle()
        assertEquals(1, api.requests.size)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(3, api.requests.size)
        assertNull(api.requests.last().queue)
        assertEquals(1L, feed.state.value.resetCount)
        assertEquals(5L, feed.state.value.entries.first().ordinal)
        assertFalse(feed.state.value.loading)
    }

    @Test
    fun pullIsSingleFlightAndKeepsVisibleContentOnFailure() = runTest {
        val gate = CompletableDeferred<Unit>()
        var calls = 0
        val feed = reader { request ->
            if (++calls == 2) {
                gate.await()
                throw ReadingRequestException(ReadingFailure.NETWORK)
            }
            assertNull(request.queue)
            queuePage(listOf(catalogCard("pull$calls")), listOf(1L), false, created = true)
        }
        feed.loadInitial()
        advanceUntilIdle()
        feed.refresh()
        advanceUntilIdle()
        assertTrue(feed.state.value.refreshing)
        assertEquals("pull1", feed.state.value.entries.single().card.target.id)
        assertNull(feed.refresh())
        assertNull(feed.continueReading())
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(feed.state.value.refreshing)
        assertTrue(feed.state.value.refreshFailed)
        assertEquals("pull1", feed.state.value.entries.single().card.target.id)
        feed.retry()
        advanceUntilIdle()
        assertEquals(3, calls)
        assertEquals("pull3", feed.state.value.entries.single().card.target.id)
        assertFalse(feed.state.value.refreshFailed)
    }

    @Test
    fun scrollbackStaysBoundedAndRevalidationReadsEachTargetOnce() = runTest {
        val api = FakeQueueServer(total = 12)
        val read = mutableListOf<String>()
        val feed = DiscoverFeed(this, DiscoverQueueSession(store, api), ContentCardReader { target ->
            read += target.id
            catalogCard(target.id)
        }, { DiscoverPreferences.DEFAULT })
        feed.loadInitial()
        advanceUntilIdle()
        repeat(40) {
            feed.continueReading()
            advanceUntilIdle()
        }
        val window = feed.state.value.entries
        assertEquals(240, window.size)
        assertEquals(window.size, window.distinctBy { it.key }.size)
        assertEquals(12, feed.state.value.snapshot()?.entries?.size)
        feed.revalidate()
        advanceUntilIdle()
        assertEquals(12, read.distinct().size)
        assertEquals(12, read.size)
        assertEquals(240, feed.state.value.entries.size)
    }

    @Test
    fun advancingButHiddenOnlyPagesAreBounded() = runTest {
        var reads = 0
        val feed = reader { req ->
            reads++
            queuePage(listOf(unknownCard("hidden")), listOf(req.after + 1), true, created = req.queue == null)
        }
        feed.loadInitial()
        advanceUntilIdle()
        assertTrue(feed.state.value.canContinue)
        feed.continueReading()
        advanceUntilIdle()
        assertFalse(feed.state.value.canContinue)
        assertNull(feed.continueReading())
        assertEquals(2, reads)
    }

    @Test
    fun anInvalidCursorDoesNotCauseARequestStorm() = runTest {
        var reads = 0
        val feed = reader { req ->
            reads++
            queuePage(listOf(catalogCard("a")), listOf(1L), true, created = req.queue == null)
        }
        feed.loadInitial()
        advanceUntilIdle()
        feed.continueReading()
        advanceUntilIdle()
        assertEquals(ReadingFailure.INVALID_RESPONSE, feed.state.value.failure?.kind)
        assertNull(feed.continueReading())
        assertEquals(2, reads)
    }
}
