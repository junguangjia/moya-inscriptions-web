package com.artvenn.app.discover

import com.artvenn.app.catalog.modelScope
import com.artvenn.app.data.RevisionBus
import com.artvenn.reading.CardRevalidation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 发现's card revalidation after a block, an unblock or an identity change (A2b ruling 15, B26),
 * against the revalidation effect of apps/web/features/authors/discovery-feed.tsx: the cards on
 * screen are read again in batches of 12, a 404 removes a card, a failed batch keeps every card,
 * and the run waits while a Detail or a profile is open (the panel is not active). Nothing is
 * revalidated for the count already due when the feed starts.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverRevalidationTest {
    private val sources = FakeDiscoverSources()

    private fun TestScope.loaded(total: Int): DiscoverViewModel {
        sources.total = total
        val model = DiscoverViewModel(sources, modelScope())
        model.setActive(true)
        advanceUntilIdle()
        return model
    }

    private fun DiscoverViewModel.ids() = state.value.feed.entries.map { it.card.target.id }

    @Test
    fun aBlockRevalidatesTheShownCardsAndA404RemovesOne() = runTest {
        val model = loaded(total = 3)
        assertTrue(sources.cardRequests.isEmpty())
        sources.cardAnswers["w1"] = workItem("w1")
        sources.cardAnswers["w2"] = null
        sources.cardAnswers["w3"] = workItem("w3")
        sources.revalidationFlow.value = 1
        advanceUntilIdle()
        assertEquals(listOf("w1", "w2", "w3"), sources.cardRequests.toList())
        assertEquals(listOf("w1", "w3"), model.ids())
    }

    @Test
    fun aFailedBatchKeepsEveryCard() = runTest {
        val model = loaded(total = 3)
        sources.cardAnswers["w1"] = null
        // w2 has no answer: a network failure.
        sources.cardAnswers["w3"] = workItem("w3")
        sources.revalidationFlow.value = 1
        advanceUntilIdle()
        assertEquals(listOf("w1", "w2", "w3"), model.ids())
    }

    @Test
    fun cardsAreReadInBatchesOfTwelve() = runTest {
        val model = loaded(total = 13)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(13, model.ids().size)
        (1..13).forEach { sources.cardAnswers["w$it"] = workItem("w$it") }
        val firstBatch = CompletableDeferred<Unit>()
        sources.cardGate = { if (sources.cardRequests.size <= CardRevalidation.BATCH_SIZE) firstBatch.await() }
        sources.revalidationFlow.value = 1
        advanceUntilIdle()
        // The first batch is held: exactly its 12 reads are in flight and the 13th waits for them.
        assertEquals((1..12).map { "w$it" }, sources.cardRequests.toList())
        firstBatch.complete(Unit)
        advanceUntilIdle()
        assertEquals((1..13).map { "w$it" }, sources.cardRequests.toList())
        assertEquals((1..13).map { "w$it" }, model.ids())
    }

    @Test
    fun hidingDiscoverCancelsTheFirstBatchAndResumesPendingChangesOnce() = runTest {
        val model = loaded(total = 120)
        repeat(9) {
            model.loadMore()
            advanceUntilIdle()
        }
        assertEquals(120, model.ids().size)
        for (id in model.ids()) sources.cardAnswers[id] = workItem(id)
        val gate = CompletableDeferred<Unit>()
        var released = 0
        sources.cardGate = { try { gate.await() } finally { released++ } }
        model.setActive(false)
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(12, sources.cardRequests.size)
        model.setActive(false)
        sources.revalidationFlow.value = 1
        advanceUntilIdle()
        assertEquals(12, released)
        assertTrue(model.revalidationPending)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(12, sources.cardRequests.size)
        sources.cardRequests.clear()
        sources.cardAnswers["w107"] = null
        model.setActive(true)
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(120, sources.cardRequests.size)
        assertEquals(120, sources.cardRequests.distinct().size)
        assertFalse("w107" in model.ids())
        assertFalse(model.revalidationPending)
    }

    @Test
    fun aVisibleWithdrawalDoesNotWaitForScrollbackAndDoesNotReorderTheFeed() = runTest {
        val model = loaded(total = 24)
        model.loadMore()
        advanceUntilIdle()
        val previous = model.ids()
        for (id in previous) sources.cardAnswers[id] = workItem(id)
        sources.cardAnswers["w19"] = null
        val gate = CompletableDeferred<Unit>()
        sources.cardGate = { if (sources.cardRequests.size > 2) gate.await() }
        model.reportVisibleKeys(setOf("work:w18", "work:w19"))
        sources.revalidationFlow.value = 1
        advanceUntilIdle()
        assertEquals(listOf("w18", "w19"), sources.cardRequests.take(2))
        assertEquals(previous - "w19", model.ids())
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(previous - "w19", model.ids())
        assertEquals(previous.sorted(), sources.cardRequests.sorted())
    }

    @Test
    fun anAppStopAndStartWithNothingPendingReadsNoCards() = runTest {
        val model = loaded(total = 24)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(24, model.ids().size)
        for (id in model.ids()) sources.cardAnswers[id] = workItem(id)
        model.setActive(false)
        model.setActive(true, resumed = true)
        advanceUntilIdle()
        assertTrue(sources.cardRequests.isEmpty())

        // A revision that arrives while the app is stopped is read on its return.
        model.setActive(false)
        sources.revalidationFlow.value = 1
        advanceUntilIdle()
        assertTrue(sources.cardRequests.isEmpty())
        model.setActive(true, resumed = true)
        advanceUntilIdle()
        assertEquals(model.ids().sorted(), sources.cardRequests.sorted())

        // A run cut short by the stop resumes on the start.
        sources.cardRequests.clear()
        val gate = CompletableDeferred<Unit>()
        sources.cardGate = { gate.await() }
        sources.revalidationFlow.value = 2
        advanceUntilIdle()
        assertEquals(12, sources.cardRequests.size)
        model.setActive(false)
        sources.cardGate = null
        sources.cardRequests.clear()
        model.setActive(true, resumed = true)
        advanceUntilIdle()
        assertEquals(24, sources.cardRequests.size)
        assertFalse(model.revalidationPending)
    }

    @Test
    fun theRevalidationWaitsWhileADetailOrAProfileIsOpen() = runTest {
        val model = loaded(total = 2)
        sources.cardAnswers["w1"] = null
        sources.cardAnswers["w2"] = workItem("w2")
        // A profile opened over 发现: the panel is not active.
        model.setActive(false)
        sources.revalidationFlow.value = 1
        advanceUntilIdle()
        assertTrue(sources.cardRequests.isEmpty())
        assertTrue(model.revalidationPending)
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf("w1", "w2"), sources.cardRequests.toList())
        assertEquals(listOf("w2"), model.ids())
    }

    @Test
    fun theCountDueWhenTheFeedStartsRevalidatesNothing() = runTest {
        sources.revalidationFlow.value = 4
        loaded(total = 2)
        advanceUntilIdle()
        assertTrue(sources.cardRequests.isEmpty())
    }

    @Test
    fun aWithdrawnWorkLeavesTheWindowWithoutAnyCardRead() = runTest {
        val bus = RevisionBus()
        sources.revalidationSource = bus.revalidations
        sources.refusalSource = bus.refusedWorks
        val model = loaded(total = 3)
        launch { bus.refuseWork("w2") }
        advanceUntilIdle()
        assertEquals(listOf("w1", "w3"), model.ids())
        assertTrue(sources.cardRequests.isEmpty())
        assertFalse(model.revalidationPending)
    }

    @Test
    fun aWorkWithdrawnWhileAPageLoadsStaysOutOfTheWindow() = runTest {
        val bus = RevisionBus()
        sources.revalidationSource = bus.revalidations
        sources.refusalSource = bus.refusedWorks
        val model = loaded(total = 3)
        val held = CompletableDeferred<Unit>()
        sources.gate = { held.await() }
        model.refresh()
        advanceUntilIdle()
        launch { bus.refuseWork("w2") }
        advanceUntilIdle()
        assertEquals(listOf("w1", "w3"), model.ids())
        // The refresh answers with w2 still in it, but the removal made meanwhile holds.
        sources.gate = null
        held.complete(Unit)
        advanceUntilIdle()
        // A refresh may lead with another card; only the membership matters here.
        assertEquals(setOf("w1", "w3"), model.ids().toSet())
        assertEquals(2, model.ids().size)
        assertTrue(sources.cardRequests.isEmpty())
    }

    @Test
    fun likeFavoriteAndFollowBumpsRevalidateNothing() = runTest {
        val bus = RevisionBus()
        sources.revalidationSource = bus.revalidations
        val model = loaded(total = 2)
        (1..2).forEach { sources.cardAnswers["w$it"] = workItem("w$it") }
        val revalidations = bus.revalidations.value
        // A like's and a favorite's own bump (SocialState.report), then a follow's (SocialState.follow).
        bus.bump(rereadContent = false)
        bus.bump(rereadContent = false)
        bus.bump()
        advanceUntilIdle()
        assertEquals(3L, bus.revision.value)
        assertEquals(revalidations, bus.revalidations.value)
        assertTrue(sources.cardRequests.isEmpty())
        assertFalse(model.revalidationPending)
        // A block's request does revalidate, through the same source.
        bus.requestRevalidation()
        advanceUntilIdle()
        assertEquals(listOf("w1", "w2"), sources.cardRequests.toList())
    }
}
