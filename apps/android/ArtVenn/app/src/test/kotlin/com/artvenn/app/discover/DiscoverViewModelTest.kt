package com.artvenn.app.discover

import com.artvenn.app.catalog.modelScope
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoverInterests
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.InterestDimension
import com.artvenn.model.RankingVersion
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.DiscoverRow
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.InterestChoices
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 发现 (M01, M09, M11 to M17, M28, M33) through its ViewModel, on fake sources. */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverViewModelTest {
    private val sources = FakeDiscoverSources()

    private fun TestScope.model(from: FakeDiscoverSources = sources) = DiscoverViewModel(from, modelScope())

    private fun DiscoverViewModel.ordinals() = state.value.feed.entries.map { it.ordinal }

    private fun DiscoverViewModel.ids() = state.value.feed.entries.map { it.card.target.id }

    @Test
    fun onlyTheInitialVisitClaimsTheFirstPhotoForThisReader() = runTest {
        val current = model()
        assertTrue(current.claimLaunchImage())
        current.setActive(false)
        assertFalse(current.claimLaunchImage())
        assertTrue(model(FakeDiscoverSources()).claimLaunchImage())
    }

    @Test
    fun theFirstRequestAsksANewQueueForTwelve() = runTest {
        val model = model()
        advanceUntilIdle()
        assertTrue("nothing is requested before 发现 is active", sources.requests.isEmpty())
        assertTrue(model.state.value.restored)
        model.setActive(true)
        advanceUntilIdle()
        val first = sources.requests.single()
        assertEquals(12, first.pageSize)
        assertEquals(0L, first.after)
        assertTrue(first.passed.isEmpty())
        assertNull("a new queue sends no queue", first.queue)
        assertNull("a new queue sends no resume value", first.token)
        // Personalization on by default: interests are always sent, empty without a choice.
        assertEquals(DiscoverInterests(), first.interests)
        assertNull(first.personalization)
        assertEquals((1L..12L).toList(), model.ordinals())
        // The answer is stored for the next cold start (M28).
        assertEquals(QUEUE_ONE, sources.snapshot!!.queue)
        assertEquals(12, sources.snapshot!!.entries.size)
    }

    @Test
    fun theRequestFollowsTheStoredPreferences() = runTest {
        val choices = InterestChoices(era = listOf("唐"))
        val off = FakeDiscoverSources(initial = DevicePreferences(discover = DiscoverPreferences(enabled = false, interests = choices)))
        val model = model(off)
        model.setActive(true)
        advanceUntilIdle()
        assertNull(off.requests.single().interests)
        assertEquals("off", off.requests.single().personalization)

        val on = FakeDiscoverSources(initial = DevicePreferences(discover = DiscoverPreferences(interests = choices)))
        model(on).setActive(true)
        advanceUntilIdle()
        assertEquals(DiscoverInterests(era = listOf("唐")), on.requests.single().interests)
    }

    @Test
    fun theNextPageContinuesTheQueueWithItsResumeValueInTheBody() = runTest {
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        model.loadMore()
        advanceUntilIdle()
        val next = sources.requests[1]
        assertEquals(QUEUE_ONE, next.queue)
        assertEquals(SYNTHETIC_RESUME_ONE, next.token)
        assertEquals(12L, next.after)
        assertEquals((1L..13L).toList(), model.ordinals())
        assertFalse(model.state.value.feed.canLoadMore)
        // The state never carries the resume value.
        assertFalse(model.state.value.toString().contains(SYNTHETIC_RESUME_ONE))
    }

    @Test
    fun aRelaunchShowsTheUnpassedStoredCardsFirstAndPassedCardsNeverReturn() = runTest {
        sources.total = 30
        val first = model()
        first.setActive(true)
        advanceUntilIdle()
        first.reportPassed(listOf(1L, 2L, 3L, 5L))
        advanceUntilIdle()

        // A new process: the same device storage and snapshot.
        val release = CompletableDeferred<Unit>()
        sources.gate = { release.await() }
        val relaunched = model()
        advanceUntilIdle()
        // Before the network answers: the stored cards the passed state does not cover, in order.
        assertEquals(listOf(4L) + (6L..12L).toList(), relaunched.ordinals())
        relaunched.setActive(true)
        advanceUntilIdle()
        val resume = sources.requests.last()
        assertEquals(QUEUE_ONE, resume.queue)
        assertEquals(SYNTHETIC_RESUME_ONE, resume.token)
        assertEquals(3L, resume.after)
        assertEquals(listOf(5L), resume.passed)
        release.complete(Unit)
        advanceUntilIdle()
        // Delivered unpassed cards first, then new ones; no new queue.
        assertEquals(listOf(4L) + (6L..16L).toList(), relaunched.ordinals())
        assertEquals(1, sources.generation)
    }

    @Test
    fun aStoredQueueRefusedAtLoadIsReplacedWithoutAnError() = runTest {
        model().setActive(true)
        advanceUntilIdle()
        sources.failures += ReadingRequestException(409)
        val relaunched = model()
        relaunched.setActive(true)
        advanceUntilIdle()
        assertNull(relaunched.state.value.feed.failure)
        assertNull("the replacement asks a new queue", sources.requests.last().queue)
        assertEquals(2, sources.generation)
        assertEquals(QUEUE_TWO, relaunched.state.value.feed.cursor!!.queue)
    }

    @Test
    fun aRefusalDuringTheSessionOffersARestartThatStartsANewQueue() = runTest {
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        sources.failures += ReadingRequestException(409)
        model.loadMore()
        advanceUntilIdle()
        val failure = model.state.value.feed.failure!!
        assertEquals(ReadingFailure.CONFLICT, failure.kind)
        assertTrue(failure.restart)
        assertEquals((1L..12L).toList(), model.ordinals())
        model.retry()
        advanceUntilIdle()
        assertNull(sources.requests.last().queue)
        assertEquals(2, sources.generation)
        assertNull(model.state.value.feed.failure)
        assertEquals(QUEUE_TWO, model.state.value.feed.cursor!!.queue)
    }

    @Test
    fun aRefusedAccountsContinuedListRestartsAsAGuestQueueWithoutAnError() = runTest {
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        val shown = mutableListOf<DiscoverUiState>()
        val watch = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { model.state.collect { shown += it } }
        sources.refusals = 1
        model.loadMore()
        advanceUntilIdle()
        watch.cancel()
        // B20: the refused continuation, then a new guest queue from its first page.
        assertEquals(3, sources.requests.size)
        assertEquals(QUEUE_ONE, sources.requests[1].queue)
        val restart = sources.requests[2]
        assertNull(restart.queue)
        assertNull(restart.token)
        assertEquals(0L, restart.after)
        assertTrue(restart.passed.isEmpty())
        assertEquals(QUEUE_TWO, model.state.value.feed.cursor!!.queue)
        assertEquals("the new list replaces the old one", (1L..12L).toList(), model.ordinals())
        assertTrue("the failure is never shown", shown.none { it.feed.failure != null })
        assertNull(model.state.value.feed.failure)
        assertFalse(sources.restartFlow.value)
    }

    @Test
    fun aRefusedAccountsFirstLoadWithoutARecordRestartsAsAGuestQueue() = runTest {
        sources.refusals = 1
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(2, sources.requests.size)
        assertTrue(sources.requests.all { it.queue == null && it.after == 0L })
        assertNull(model.state.value.feed.failure)
        assertEquals(QUEUE_ONE, model.state.value.feed.cursor!!.queue)
        assertEquals((1L..12L).toList(), model.ordinals())
    }

    @Test
    fun anOrdinaryRefusalStillOffersItsRestart() = runTest {
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        sources.failures += ReadingRequestException(409)
        model.loadMore()
        advanceUntilIdle()
        // Not a refused account: nothing restarts on its own.
        assertEquals(2, sources.requests.size)
        assertTrue(model.state.value.feed.failure!!.restart)
    }

    @Test
    fun aSingleCardConfirmsOnceAndCanBeRefreshed() = runTest {
        sources.total = 1
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(1, sources.requests.size)
        model.reportPassed(listOf(1L))
        advanceUntilIdle()
        // One confirmation for the boundary, then the end state.
        assertEquals(2, sources.requests.size)
        assertEquals(1L, sources.requests[1].after)
        assertEquals(QUEUE_ONE, sources.requests[1].queue)
        assertTrue(model.state.value.feed.ended)
        model.reportPassed(listOf(1L))
        advanceUntilIdle()
        assertEquals(2, sources.requests.size)
        // Pull to refresh replaces the list.
        model.refresh()
        advanceUntilIdle()
        assertEquals(3, sources.requests.size)
        assertNull(sources.requests[2].queue)
        assertEquals(0L, sources.requests[2].after)
        assertFalse(model.state.value.feed.ended)
        assertEquals(2, sources.generation)
    }

    @Test
    fun anEmptyNewQueueShowsTheEmptyStateAndStartsNothing() = runTest {
        sources.total = 0
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertTrue(model.state.value.feed.empty)
        assertEquals(1, sources.requests.size)
        assertFalse(model.state.value.feed.ended)
    }

    @Test
    fun anOrdinaryFailureKeepsTheCardsAndRetriesTheSameRequest() = runTest {
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        sources.failures += ReadingRequestException(ReadingFailure.NETWORK)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(ReadingFailure.NETWORK, model.state.value.feed.failure!!.kind)
        assertFalse(model.state.value.feed.failure!!.restart)
        assertEquals(12, model.ordinals().size)
        model.retry()
        advanceUntilIdle()
        assertEquals(sources.requests[1], sources.requests[2])
        assertEquals(13, model.ordinals().size)
    }

    @Test
    fun unknownTargetsAreNotShown() = runTest {
        sources.total = 3
        sources.card = { n ->
            val item = workItem("w$n")
            if (n == 2L) item.copy(target = ContentTarget(ContentTargetType.UNKNOWN, "x")) else item
        }
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf("w1", "w3"), model.ids())
    }

    @Test
    fun theInterestCardIsOfferedOnlyUnderItsConditions() = runTest {
        sources.options = FOUR_OPTIONS
        val model = model()
        advanceUntilIdle()
        assertEquals("options are requested only once the card can be offered", 0, sources.optionRequests)
        model.setActive(true)
        advanceUntilIdle()
        assertEquals("not requested at launch, only near the card's position", 0, sources.optionRequests)
        model.reportInterestPositionNear()
        advanceUntilIdle()
        assertEquals(1, sources.optionRequests)
        val card = model.state.value.interestCard!!
        assertEquals(listOf(InterestDimension.CATEGORY, InterestDimension.SCRIPT, InterestDimension.ERA), card.groups.map { it.first })
        // After the sixth card.
        assertEquals(6, model.state.value.rows.indexOfFirst { it == DiscoverRow.InterestCard })

        // Fewer than four options, or fewer than six cards: no card.
        val few = FakeDiscoverSources().apply { options = FOUR_OPTIONS.take(3) }
        val fewModel = model(few)
        fewModel.setActive(true)
        fewModel.reportInterestPositionNear()
        advanceUntilIdle()
        assertNull(fewModel.state.value.interestCard)
        val short = FakeDiscoverSources(total = 5).apply { options = FOUR_OPTIONS }
        val shortModel = model(short)
        shortModel.setActive(true)
        shortModel.reportInterestPositionNear()
        advanceUntilIdle()
        assertNull(shortModel.state.value.interestCard)

        // Personalization off, dismissed or a choice made: never requested.
        for (preferences in listOf(
            DiscoverPreferences(enabled = false),
            DiscoverPreferences(dismissed = true),
            DiscoverPreferences(interests = InterestChoices(script = listOf("楷书"))),
        )) {
            val other = FakeDiscoverSources(initial = DevicePreferences(discover = preferences)).apply { options = FOUR_OPTIONS }
            val otherModel = model(other)
            otherModel.setActive(true)
            advanceUntilIdle()
            assertEquals(0, other.optionRequests)
            assertNull(otherModel.state.value.interestCard)
        }
    }

    @Test
    fun completingTheCardPersistsTheChoiceAndChangesTheNextRequest() = runTest {
        sources.total = 30
        sources.options = FOUR_OPTIONS
        val model = model()
        model.setActive(true)
        model.reportInterestPositionNear()
        advanceUntilIdle()
        // 完成 is ignored until something is chosen.
        model.completeInterests()
        advanceUntilIdle()
        assertTrue(sources.preferenceWrites.isEmpty())
        model.toggleInterest(InterestDimension.ERA, "唐")
        advanceUntilIdle()
        assertTrue(model.state.value.interestCard!!.draft.isSelected(InterestDimension.ERA, "唐"))
        model.completeInterests()
        advanceUntilIdle()
        assertEquals(listOf(DiscoverPreferences(dismissed = true, interests = InterestChoices(era = listOf("唐")))), sources.preferenceWrites.toList())
        assertNull(model.state.value.interestCard)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(DiscoverInterests(era = listOf("唐")), sources.requests.last().interests)
    }

    @Test
    fun skippingTheCardDismissesItAndKeepsTheRequestOpen() = runTest {
        sources.total = 30
        sources.options = FOUR_OPTIONS
        val model = model()
        model.setActive(true)
        model.reportInterestPositionNear()
        advanceUntilIdle()
        model.skipInterests()
        advanceUntilIdle()
        assertEquals(listOf(DiscoverPreferences(dismissed = true)), sources.preferenceWrites.toList())
        assertNull(model.state.value.interestCard)
        model.loadMore()
        advanceUntilIdle()
        assertEquals(DiscoverInterests(), sources.requests.last().interests)
    }

    @Test
    fun theLayoutFollowsTheSettingAtOnce() = runTest {
        val model = model()
        advanceUntilIdle()
        assertEquals(FeedLayout.SINGLE, model.state.value.layout)
        sources.preferenceFlow.value = DevicePreferences(feedLayout = FeedLayout.DOUBLE)
        advanceUntilIdle()
        assertEquals(FeedLayout.DOUBLE, model.state.value.layout)
    }

    @Test
    fun returningRevalidatesTheShownCards() = runTest {
        sources.total = 3
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertTrue(sources.cardRequests.isEmpty())
        sources.cardAnswers["w1"] = workItem("w1", "新标题")
        sources.cardAnswers["w2"] = null
        sources.cardAnswers["w3"] = workItem("w3")
        model.setActive(false)
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf("w1", "w2", "w3"), sources.cardRequests.toList())
        assertEquals(listOf("w1", "w3"), model.ids())
        assertEquals("新标题", model.state.value.feed.entries.first().card.title)
    }

    @Test
    fun aPreviousQueuesVisibleRowsCannotMarkOrdinalsOfTheNewQueue() = runTest {
        sources.total = 12
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        val old = checkNotNull(model.state.value.feed.cursor)
        model.loadMore()
        advanceUntilIdle()
        val fresh = checkNotNull(model.state.value.feed.cursor)
        assertEquals(QUEUE_TWO, fresh.queue)
        val progress = com.artvenn.reading.DiscoverQueueSession(sources.store, sources.queue)
        model.reportPassed(listOf(1, 2, 3), old)
        advanceUntilIdle()
        assertEquals(0L, progress.storedProgress()?.after)
        model.reportPassed(listOf(1), fresh)
        advanceUntilIdle()
        assertEquals(1L, progress.storedProgress()?.after)
    }

    @Test
    fun aBlockChangeDuringAutomaticPagingRechecksTheKeptRows() = runTest {
        sources.total = 14
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        val gate = CompletableDeferred<Unit>()
        sources.gate = { gate.await() }
        model.loadMore()
        advanceUntilIdle()
        for (n in 1..14) sources.cardAnswers["w$n"] = if (n == 2) null else workItem("w$n")
        sources.revalidationFlow.value = 1
        advanceUntilIdle()
        assertTrue(sources.cardRequests.isEmpty())
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(13, model.state.value.feed.entries.size)
        assertFalse(model.state.value.feed.entries.any { it.card.target.id == "w2" })
    }

    @Test
    fun passesAreIgnoredWhileInactive() = runTest {
        sources.total = 1
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        model.setActive(false)
        model.reportPassed(listOf(1L))
        advanceUntilIdle()
        assertEquals(1, sources.requests.size)
    }

    @Test
    fun aScriptedPageRendersTheReturnedOrderUnchanged() = runTest {
        sources.serve = { request ->
            val items = listOf(catalogItem("c"), workItem("a"), catalogItem("b"))
            DiscoverQueuePage(items, listOf(1, 2, 3), false, QUEUE_ONE, RankingVersion.TAGS, SYNTHETIC_RESUME_ONE.takeIf { request.queue == null })
        }
        val model = model()
        model.setActive(true)
        advanceUntilIdle()
        assertEquals(listOf("c", "a", "b"), model.ids())
    }
}
