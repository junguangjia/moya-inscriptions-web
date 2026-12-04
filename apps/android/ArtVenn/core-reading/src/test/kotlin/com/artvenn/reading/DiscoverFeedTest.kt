package com.artvenn.reading

import kotlinx.coroutines.ExperimentalCoroutinesApi
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.DiscoverInterestOption
import com.artvenn.model.DiscoverInterests
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.DiscoverQueueRequest
import com.artvenn.model.InterestDimension
import com.artvenn.model.RankingVersion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ported from the `kind="all"` cases of apps/web/features/authors/discovery-feed.test.tsx
 * (DFT) and the r5 rows M11, M13 to M17 and A1 rulings 5 and 6.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverFeedTest {
    private val store = MemoryProgressStore()
    private var preferences = DiscoverPreferences.DEFAULT
    private var untouched = true

    private fun TestScope.feed(
        api: DiscoverQueueApi,
        reader: ContentCardReader = ContentCardReader { it.let(::cardFor) },
    ) = DiscoverFeed(this, DiscoverQueueSession(store, api), reader, { preferences }, { untouched })

    private fun cardFor(target: ContentTarget): ContentCard = catalogCard(target.id)

    private fun DiscoverFeed.ordinals() = state.value.entries.map { it.ordinal }

    /** A scripted queue (the DFT `queuePage` mock): creation and continuation answers. */
    private class ScriptedQueue(val answer: (DiscoverQueueRequest) -> DiscoverQueuePage) : DiscoverQueueApi {
        val requests = mutableListOf<DiscoverQueueRequest>()
        override suspend fun serve(request: DiscoverQueueRequest): DiscoverQueuePage {
            requests += request
            return answer(request)
        }
    }

    private fun page(from: Long, count: Int, hasMore: Boolean, created: Boolean) =
        queuePage((from until from + count).map(::fixtureCard), (from until from + count).toList(), hasMore, created = created)

    // DFT 1: keeps one load-more control across page loads (single flight and loading state).
    @Test
    fun loadsOnePageAtATimeAndStopsAtTheLastPage() = runTest {
        val pending = mutableListOf<CompletableDeferred<DiscoverQueuePage>>()
        val api = DiscoverQueueApi { CompletableDeferred<DiscoverQueuePage>().also { pending += it }.await() }
        val feed = feed(api)
        feed.loadInitial()
        advanceUntilIdle()
        pending.removeAt(0).complete(page(1, 2, hasMore = true, created = true))
        advanceUntilIdle()
        assertTrue(feed.state.value.canLoadMore)
        val next = feed.loadMore()
        assertNotNull(next)
        assertTrue(feed.state.value.loading)
        assertNull(feed.loadMore())
        assertNull(feed.load())
        advanceUntilIdle()
        assertEquals(1, pending.size)
        pending.removeAt(0).complete(page(3, 2, hasMore = true, created = false))
        advanceUntilIdle()
        assertFalse(feed.state.value.loading)
        assertEquals(listOf<Long>(1, 2, 3, 4), feed.ordinals())
        feed.loadMore()
        advanceUntilIdle()
        pending.removeAt(0).complete(page(5, 2, hasMore = false, created = false))
        advanceUntilIdle()
        assertEquals(6, feed.state.value.entries.size)
        assertFalse(feed.state.value.canLoadMore)
        assertNull(feed.loadMore())
    }

    // M11: page size 12 and the returned order unchanged.
    @Test
    fun requestsTwelveAndRendersTheReturnedOrder() = runTest {
        val server = FakeQueueServer(total = 30)
        val feed = feed(server)
        feed.loadInitial()
        advanceUntilIdle()
        assertEquals((1L..12L).toList(), feed.ordinals())
        assertEquals(12, server.requests.single().pageSize)
        assertEquals(DiscoverCursor(QUEUE_ID, 12, true), feed.state.value.cursor)
        assertNull(feed.loadInitial())
    }

    // DFT 4: saves after card six, applies choices on the next request and omits them once switched off.
    @Test
    fun appliesInterestChoicesOnTheNextRequestAndOmitsThemWhenSwitchedOff() = runTest {
        val server = FakeQueueServer(total = 40)
        val feed = feed(server)
        feed.loadInitial()
        advanceUntilIdle()
        val options = listOf(
            DiscoverInterestOption(InterestDimension.CATEGORY, "碑刻", "碑刻", 5),
            DiscoverInterestOption(InterestDimension.SCRIPT, "楷书", "楷书", 5),
            DiscoverInterestOption(InterestDimension.SCRIPT, "隶书", "隶书", 5),
            DiscoverInterestOption(InterestDimension.ERA, "唐", "唐", 5),
        )
        val offered = InterestCardRules.offered(preferences, active = true)
        val rows = InterestCardRules.rows(feed.state.value.entries, InterestCardRules.shown(offered, options.size, feed.state.value.entries.size))
        assertIs<DiscoverRow.InterestCard>(rows[6])
        var draft = InterestDraft(InterestChoices.EMPTY)
        assertFalse(draft.canComplete(onCard = true))
        draft = draft.toggle(InterestDimension.ERA, "唐")
        assertTrue(draft.canComplete(onCard = true))
        preferences = preferences.completed(draft)
        assertFalse(InterestCardRules.offered(preferences, active = true))
        feed.loadMore()
        advanceUntilIdle()
        assertEquals(DiscoverInterests(era = listOf("唐")), server.requests.last().interests)
        assertNull(server.requests.last().personalization)
        preferences = preferences.copy(enabled = false)
        feed.loadMore()
        advanceUntilIdle()
        assertEquals("off", server.requests.last().personalization)
        assertNull(server.requests.last().interests)
        assertEquals(listOf("唐"), preferences.interests.era)
        assertEquals(RankingVersion.OPEN, feed.state.value.entries.first().rankingVersion)
    }

    // DFT 5: dismisses the card and keeps the Settings editor available.
    @Test
    fun dismissesTheCardAndKeepsTheSettingsEditor() {
        var prefs = DiscoverPreferences.DEFAULT.skipped()
        assertFalse(InterestCardRules.offered(prefs, active = true))
        prefs = prefs.completed(InterestDraft(prefs.interests).toggle(InterestDimension.SCRIPT, "楷书"))
        assertEquals(listOf("楷书"), prefs.interests.script)
        prefs = prefs.cleared()
        assertEquals(DiscoverPreferences(enabled = true, dismissed = true, interests = InterestChoices.EMPTY), prefs)
    }

    // DFT 6: confirms exactly once after the final visible card and starts a round only on the end button.
    @Test
    fun confirmsExactlyOnceAndStartsARoundOnlyOnTheEndButton() = runTest {
        val api = ScriptedQueue { q ->
            if (q.queue == null) queuePage(listOf(fixtureCard(1)), listOf(1), hasMore = false, created = true)
            else queuePage(emptyList(), emptyList(), hasMore = false)
        }
        val feed = feed(api)
        feed.loadInitial()
        advanceUntilIdle()
        feed.reportPassed(listOf(1))
        advanceUntilIdle()
        assertEquals(listOf<Long>(0, 1), api.requests.map { it.after })
        assertEquals(listOf(null, QUEUE_ID), api.requests.map { it.queue })
        assertTrue(feed.state.value.ended)
        feed.reportPassed(listOf(1))
        advanceUntilIdle()
        assertEquals(2, api.requests.size)
        feed.restartRound()
        advanceUntilIdle()
        assertEquals(3, api.requests.size)
        assertNull(api.requests.last().queue)
        assertFalse(feed.state.value.ended)
    }

    /** Device storage whose writes wait on [gate] while it is set, as DataStore's IO writes do. */
    private class GatedProgressStore(private val inner: DiscoverProgressStore) : DiscoverProgressStore {
        var gate: CompletableDeferred<Unit>? = null
        var waitingWrites = 0

        override suspend fun read(): String? = inner.read()

        override suspend fun write(value: String?) {
            gate?.let { pending ->
                waitingWrites++
                pending.await()
            }
            inner.write(value)
        }
    }

    // M15 on Android: saving suspends, so pass reports overlap each other and other list changes
    // (here a revalidation that refreshes a card's text while the first save waits). Each report
    // judges the list as it is after its save, so the one confirming request still follows once
    // every card is passed.
    @Test
    fun overlappingPassReportsStillConfirmOnceEveryCardIsPassed() = runTest {
        val api = ScriptedQueue { q ->
            if (q.queue == null) queuePage(listOf(fixtureCard(1), fixtureCard(2)), listOf(1, 2), hasMore = false, created = true)
            else queuePage(emptyList(), emptyList(), hasMore = false)
        }
        val gated = GatedProgressStore(store)
        val refreshed = ContentCardReader { target -> catalogCard(target.id, "新" + target.id) }
        val feed = DiscoverFeed(this, DiscoverQueueSession(gated, api), refreshed, { preferences }, { untouched })
        feed.loadInitial()
        advanceUntilIdle()
        assertEquals(1, api.requests.size)

        val gate = CompletableDeferred<Unit>()
        gated.gate = gate
        feed.reportPassed(listOf(1))
        runCurrent()
        // Report A is suspended inside its save; report B arrives meanwhile with the last card.
        assertEquals(1, gated.waitingWrites)
        feed.reportPassed(listOf(2))
        runCurrent()
        // The list changes while both reports wait.
        feed.revalidate()
        runCurrent()
        assertEquals("新fixture-1", feed.state.value.entries.first().card.title)
        assertFalse(feed.state.value.allPassed)
        assertEquals(1, api.requests.size)

        gated.gate = null
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf<Long>(0, 2), api.requests.map { it.after })
        assertEquals(QUEUE_ID, api.requests.last().queue)
        assertTrue(feed.state.value.ended)
        assertTrue(DiscoverQueueRecordCodec.decode(store.value)!!.progress.covers(2))

        // Reporting again after the end sends nothing more.
        feed.reportPassed(listOf(1, 2))
        advanceUntilIdle()
        assertEquals(2, api.requests.size)
    }

    // DFT 7: waits for unpassed cards when an ordinary load finds the remaining candidates withdrawn.
    @Test
    fun anOrdinaryEmptyLoadNeverEndsTheListUntilEveryCardIsPassed() = runTest {
        val api = ScriptedQueue { q ->
            if (q.queue == null) queuePage(listOf(fixtureCard(1)), listOf(1), hasMore = true, created = true)
            else queuePage(emptyList(), emptyList(), hasMore = false)
        }
        val feed = feed(api)
        feed.loadInitial()
        advanceUntilIdle()
        feed.loadMore()
        advanceUntilIdle()
        assertEquals(2, api.requests.size)
        assertFalse(feed.state.value.ended)
        feed.reportPassed(listOf(1))
        advanceUntilIdle()
        assertEquals(3, api.requests.size)
        assertTrue(feed.state.value.ended)
    }

    // DFT 8: shows the initial empty message without starting another round.
    @Test
    fun showsTheInitialEmptyStateWithoutAnotherRound() = runTest {
        val api = ScriptedQueue { queuePage(emptyList(), emptyList(), hasMore = false, created = true) }
        val feed = feed(api)
        feed.loadInitial()
        advanceUntilIdle()
        assertEquals(1, api.requests.size)
        assertTrue(feed.state.value.empty)
        assertFalse(feed.state.value.ended)
    }

    // M13: resume after a relaunch: unpassed delivered cards first, passed cards never return, new cards follow.
    @Test
    fun resumesAfterARelaunch() = runTest {
        val server = FakeQueueServer(total = 30)
        val first = feed(server)
        first.loadInitial()
        advanceUntilIdle()
        first.reportPassed(listOf(1, 3))
        advanceUntilIdle()
        val snapshot = first.state.value.snapshot()!!

        val relaunched = feed(server)
        relaunched.restore(snapshot)
        assertEquals(listOf<Long>(2, 4, 5, 6, 7, 8, 9, 10, 11, 12), relaunched.ordinals())
        assertNull(relaunched.state.value.cursor)
        relaunched.loadInitial()
        advanceUntilIdle()
        assertEquals(listOf<Long>(2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14), relaunched.ordinals())
        assertEquals(1, server.generation)
    }

    // A1 rulings 5 and 6: a touched cached list is reconciled by identity, not replaced.
    @Test
    fun reconcilesACachedListByIdentityWhenTouched() = runTest {
        val server = FakeQueueServer(total = 30)
        val first = feed(server)
        first.loadInitial()
        advanceUntilIdle()
        first.loadMore()
        advanceUntilIdle()
        val snapshot = first.state.value.snapshot()!!
        assertEquals(24, snapshot.entries.size)

        untouched = false
        server.withdrawn += 5
        server.transform = { n -> fixtureCard(n).copy(title = "新$n") }
        val relaunched = feed(server)
        relaunched.restore(snapshot)
        relaunched.loadInitial()
        advanceUntilIdle()
        // Ordinal 5 is withdrawn, 1..13 come back refreshed, 14..24 are kept until the next page.
        assertEquals((1L..24L).filter { it != 5L }, relaunched.ordinals())
        assertEquals("新13", relaunched.state.value.entries.first { it.ordinal == 13L }.card.title)
        assertEquals("测试20", relaunched.state.value.entries.first { it.ordinal == 20L }.card.title)
        relaunched.loadMore()
        advanceUntilIdle()
        val ordinals = relaunched.ordinals()
        assertEquals(ordinals.distinct(), ordinals)
        assertEquals((1L..25L).filter { it != 5L }, ordinals)
        assertEquals("新20", relaunched.state.value.entries.first { it.ordinal == 20L }.card.title)
    }

    @Test
    fun aSnapshotOfAnotherQueueIsNotShown() = runTest {
        val server = FakeQueueServer()
        val first = feed(server)
        first.loadInitial()
        advanceUntilIdle()
        val relaunched = feed(server)
        relaunched.restore(DiscoverSnapshot("another-queue", first.state.value.entries))
        assertEquals(emptyList(), relaunched.state.value.entries)
    }

    // M14: a refusal during a session shows the restart action; it starts a new queue.
    @Test
    fun aRefusalDuringASessionOffersARestart() = runTest {
        val server = FakeQueueServer(total = 30)
        val feed = feed(server)
        feed.loadInitial()
        advanceUntilIdle()
        server.failNext = ReadingRequestException(409)
        feed.loadMore()
        advanceUntilIdle()
        val failure = feed.state.value.failure!!
        assertTrue(failure.restart)
        assertEquals(12, feed.state.value.entries.size)
        assertFalse(feed.state.value.canLoadMore)
        feed.retry()
        advanceUntilIdle()
        assertNull(server.requests.last().queue)
        assertNull(feed.state.value.failure)
        assertEquals((1L..12L).toList(), feed.ordinals())
        assertEquals(2, server.generation)
    }

    // M14: a stored queue refused at load is replaced silently.
    @Test
    fun aStoredQueueRefusedAtLoadIsReplacedSilently() = runTest {
        val server = FakeQueueServer()
        feed(server).apply { loadInitial(); advanceUntilIdle() }
        server.failNext = ReadingRequestException(409)
        val relaunched = feed(server)
        relaunched.loadInitial()
        advanceUntilIdle()
        assertNull(relaunched.state.value.failure)
        assertEquals(12, relaunched.state.value.entries.size)
        assertEquals(2, server.generation)
    }

    @Test
    fun anOrdinaryFailureRetriesTheSameLoad() = runTest {
        val server = FakeQueueServer(total = 30)
        val feed = feed(server)
        feed.loadInitial()
        advanceUntilIdle()
        server.failNext = ReadingRequestException(ReadingFailure.NETWORK)
        feed.loadMore()
        advanceUntilIdle()
        assertEquals(ReadingFailure.NETWORK, feed.state.value.failure!!.kind)
        assertFalse(feed.state.value.failure!!.restart)
        feed.retry()
        advanceUntilIdle()
        assertEquals(12L, server.requests.last().after)
        assertEquals(24, feed.state.value.entries.size)
    }

    // A1 ruling 8.
    @Test
    fun a401ShowsTheUnavailableStateWithoutRepeating() = runTest {
        val server = FakeQueueServer()
        server.failNext = ReadingRequestException(401)
        val feed = feed(server)
        feed.loadInitial()
        advanceUntilIdle()
        assertEquals(ReadingFailure.UNAVAILABLE, feed.state.value.failure!!.kind)
        assertEquals(1, server.requests.size)
        assertNull(feed.loadInitial())
    }

    // D24: an unfamiliar target type is omitted and its ordinal counts as passed.
    @Test
    fun omitsUnknownTargetsAndCountsThemAsPassed() = runTest {
        val server = FakeQueueServer(total = 5)
        server.transform = { n -> if (n == 2L) unknownCard("future-2") else fixtureCard(n) }
        val feed = feed(server)
        feed.loadInitial()
        advanceUntilIdle()
        assertEquals(listOf<Long>(1, 3, 4, 5), feed.ordinals())
        assertEquals(DiscoverListStart(QUEUE_ID, 0, listOf(2)), DiscoverQueueSession(store, server).storedProgress())
    }

    // M15: an unknown-only confirmation answer moves the boundary and confirms again.
    @Test
    fun anUnknownOnlyConfirmationConfirmsTheNextBoundary() = runTest {
        val api = ScriptedQueue { q ->
            when {
                q.queue == null -> queuePage(listOf(fixtureCard(1)), listOf(1), hasMore = false, created = true)
                q.after == 1L -> queuePage(listOf(unknownCard("future")), listOf(2), hasMore = false)
                else -> queuePage(emptyList(), emptyList(), hasMore = false)
            }
        }
        val feed = feed(api)
        feed.loadInitial()
        advanceUntilIdle()
        feed.reportPassed(listOf(1))
        advanceUntilIdle()
        assertEquals(listOf<Long>(0, 1, 2), api.requests.map { it.after })
        assertTrue(feed.state.value.ended)
    }

    // M17: a withdrawn card is removed, others refreshed; any other failure removes nothing.
    @Test
    fun revalidationRemovesOnlyWithdrawnCards() = runTest {
        val server = FakeQueueServer(total = 3)
        var failWith: ReadingFailure? = null
        val reader = ContentCardReader { target ->
            failWith?.let { throw ReadingRequestException(it) }
            if (target.id == "fixture-2") throw ReadingRequestException(404)
            catalogCard(target.id, "新${target.id}")
        }
        val feed = feed(server, reader)
        feed.loadInitial()
        advanceUntilIdle()
        failWith = ReadingFailure.NETWORK
        feed.revalidate()
        advanceUntilIdle()
        assertEquals(listOf<Long>(1, 2, 3), feed.ordinals())
        failWith = null
        feed.revalidate()
        advanceUntilIdle()
        assertEquals(listOf<Long>(1, 3), feed.ordinals())
        assertEquals("新fixture-1", feed.state.value.entries.first().card.title)
    }

    @Test
    fun aPageLoadDiscardsARunningRevalidation() = runTest {
        val server = FakeQueueServer(total = 30)
        val gate = CompletableDeferred<Unit>()
        val reader = ContentCardReader { gate.await(); throw ReadingRequestException(404) }
        val feed = feed(server, reader)
        feed.loadInitial()
        advanceUntilIdle()
        feed.revalidate()
        advanceUntilIdle()
        feed.loadMore()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(24, feed.state.value.entries.size)
    }

    @Test
    fun revalidatesInBatchesOfTwelve() = runTest {
        val server = FakeQueueServer(total = 30)
        var inFlight = 0
        var maxInFlight = 0
        var calls = 0
        val reader = ContentCardReader { target ->
            calls++
            inFlight++
            maxInFlight = maxOf(maxInFlight, inFlight)
            yield()
            inFlight--
            catalogCard(target.id)
        }
        val feed = feed(server, reader)
        feed.loadInitial()
        advanceUntilIdle()
        feed.loadMore()
        advanceUntilIdle()
        feed.loadMore()
        advanceUntilIdle()
        feed.revalidate()
        advanceUntilIdle()
        assertEquals(30, calls)
        assertEquals(CardRevalidation.BATCH_SIZE, maxInFlight)
    }

    // M13: passes reported for cached cards before the first answer are kept.
    @Test
    fun passesOnCachedCardsAreSavedToTheStoredQueue() = runTest {
        val server = FakeQueueServer(total = 30)
        val first = feed(server)
        first.loadInitial()
        advanceUntilIdle()
        val relaunched = feed(server)
        relaunched.restore(first.state.value.snapshot()!!)
        relaunched.reportPassed(listOf(1, 2))
        advanceUntilIdle()
        assertEquals(DiscoverListStart(QUEUE_ID, 2, emptyList()), DiscoverQueueSession(store, server).storedProgress())
    }
}
