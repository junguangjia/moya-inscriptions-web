package com.artvenn.reading.social

import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.DeviceFavorites
import com.artvenn.reading.DeviceFavoritesCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The device favorites merge (r7 ruling 11, B18). The Web has no unit test of the merge worker
 * (`refresh` in apps/web/features/authors/author-context.tsx mocks local-library away in every
 * test) nor of apps/web/features/authors/local-library.ts; these cases follow that code: at most
 * 5 rounds, reserve / send / acknowledge per round, the four notices, another account's batch,
 * replay by request id, and runs chained so they never overlap. The batch reservations are
 * covered by DeviceLibraryTest.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FavoriteMergeRunnerTest {
    private val account = "user-" + "1".repeat(32)
    private val otherAccount = "user-" + "2".repeat(32)

    private fun catalog(n: Int) = ContentTarget(ContentTargetType.CATALOG, "c-$n")

    private class Storage(var value: DeviceFavorites) : DeviceFavoritesStorage {
        var fail = false

        override suspend fun read(): DeviceFavorites {
            if (fail) throw IllegalStateException("storage")
            return value
        }

        override suspend fun update(transform: (DeviceFavorites) -> DeviceFavorites): DeviceFavorites {
            if (fail) throw IllegalStateException("storage")
            value = transform(value)
            return value
        }
    }

    private class Request(val requestId: String, val account: String, val items: List<ContentTarget>)

    private class Api(var answer: suspend (List<ContentTarget>) -> List<ContentTarget> = { it }) : FavoriteMergeApi {
        val requests = mutableListOf<Request>()

        override suspend fun merge(requestId: String, expectedAccountId: String, items: List<ContentTarget>): List<ContentTarget> {
            requests += Request(requestId, expectedAccountId, items)
            return answer(items)
        }
    }

    private class Ids {
        var next = 0
        fun next(): String = "req-${next++}"
    }

    private fun favorites(count: Int): DeviceFavorites {
        var value = DeviceFavorites.EMPTY
        var revision = 0
        for (n in 0 until count) value = value.with(catalog(n), true) { "rev-${revision++}" }
        return value
    }

    private fun TestScope.runner(storage: Storage, api: Api, ids: Ids = Ids()) = FavoriteMergeRunner(backgroundScope, storage, api, ids::next)

    // Rounds of up to 100 until every favorite is acknowledged; each round reports MERGED.
    @Test
    fun mergesInRoundsAndRemovesAcknowledgedFavorites() = runTest {
        val storage = Storage(favorites(250))
        val api = Api()
        val events = mutableListOf<FavoriteMergeEvent>()
        runner(storage, api).run(account, { true }, events::add)
        runCurrent()
        assertEquals(listOf(100, 100, 50), api.requests.map { it.items.size })
        assertTrue(api.requests.all { it.account == account })
        assertEquals(3, events.size)
        assertTrue(events.all { (it as FavoriteMergeEvent.Round).notice == FavoriteMergeNotice.MERGED })
        assertEquals(DeviceFavorites.EMPTY, storage.value)
        assertEquals(DeviceFavorites.EMPTY, (events.last() as FavoriteMergeEvent.Round).favorites)
    }

    // At most 5 rounds per run; a partial acknowledgement keeps the rest reserved under a new request id.
    @Test
    fun stopsAfterFiveRoundsAndReKeysTheRest() = runTest {
        val storage = Storage(favorites(100))
        val api = Api { it.take(10) }
        val events = mutableListOf<FavoriteMergeEvent>()
        runner(storage, api).run(account, { true }, events::add)
        runCurrent()
        assertEquals(FavoriteMergeRunner.MAX_ROUNDS, api.requests.size)
        assertEquals(listOf(100, 90, 80, 70, 60), api.requests.map { it.items.size })
        assertEquals(5, api.requests.map { it.requestId }.toSet().size)
        assertEquals(50, storage.value.items.size)
        val rest = storage.value.batches.single()
        assertEquals(account, rest.accountId)
        assertEquals(50, rest.entries.size)
        assertEquals(5, events.size)
    }

    // No acknowledgement: 部分本机收藏尚未导入，可重试, and the run stops.
    @Test
    fun anUnacknowledgedRoundStopsWithThePartialNotice() = runTest {
        val storage = Storage(favorites(3))
        val api = Api { emptyList() }
        val events = mutableListOf<FavoriteMergeEvent>()
        runner(storage, api).run(account, { true }, events::add)
        runCurrent()
        assertEquals(1, api.requests.size)
        val round = events.single() as FavoriteMergeEvent.Round
        assertEquals(FavoriteMergeNotice.PARTIAL, round.notice)
        assertEquals(0, round.acknowledged)
        assertEquals(3, storage.value.items.size)
    }

    // Any failure: 本机收藏仍保留，可重试合并; the batch stays reserved and the next run replays it with the same request id.
    @Test
    fun aFailureKeepsTheFavoritesAndTheNextRunReplaysTheSameRequest() = runTest {
        val storage = Storage(favorites(3))
        val api = Api { throw IllegalStateException("synthetic failure") }
        val events = mutableListOf<FavoriteMergeEvent>()
        val runner = runner(storage, api)
        runner.run(account, { true }, events::add)
        runCurrent()
        assertEquals(listOf<FavoriteMergeEvent>(FavoriteMergeEvent.Notice(FavoriteMergeNotice.FAILED)), events)
        assertEquals(3, storage.value.items.size)
        val reserved = storage.value.batches.single().requestId
        api.answer = { it }
        runner.run(account, { true }, events::add)
        runCurrent()
        assertEquals(listOf(reserved, reserved), api.requests.map { it.requestId })
        assertEquals(DeviceFavorites.EMPTY, storage.value)
    }

    // A storage failure is a merge failure too.
    @Test
    fun aStorageFailureIsReported() = runTest {
        val storage = Storage(favorites(3)).apply { fail = true }
        val api = Api()
        val events = mutableListOf<FavoriteMergeEvent>()
        runner(storage, api).run(account, { true }, events::add)
        runCurrent()
        assertEquals(listOf<FavoriteMergeEvent>(FavoriteMergeEvent.Notice(FavoriteMergeNotice.FAILED)), events)
        assertTrue(api.requests.isEmpty())
    }

    // Another account's reserved batch is never offered; when nothing else is left the run says so.
    @Test
    fun saysSoWhenAnotherAccountHoldsTheBatch() = runTest {
        val reserved = favorites(3).pendingBatch(otherAccount) { "theirs" }.favorites
        val storage = Storage(reserved)
        val api = Api()
        val events = mutableListOf<FavoriteMergeEvent>()
        runner(storage, api).run(account, { true }, events::add)
        runCurrent()
        assertTrue(api.requests.isEmpty())
        assertEquals(listOf<FavoriteMergeEvent>(FavoriteMergeEvent.Notice(FavoriteMergeNotice.OTHER_ACCOUNT)), events)
        // The stored text keeps the A2a codec's shape.
        assertEquals(reserved, DeviceFavoritesCodec.decode(DeviceFavoritesCodec.encode(storage.value)))
    }

    @Test
    fun saysNothingWhenThereIsNothingToMerge() = runTest {
        val storage = Storage(DeviceFavorites.EMPTY)
        val api = Api()
        val events = mutableListOf<FavoriteMergeEvent>()
        runner(storage, api).run(account, { true }, events::add)
        runCurrent()
        assertTrue(events.isEmpty())
        assertTrue(api.requests.isEmpty())
    }

    // A run that is no longer current stops before its next step and reports nothing; storage writes stay.
    @Test
    fun aRunThatIsNoLongerCurrentStopsSilently() = runTest {
        val storage = Storage(favorites(150))
        var current = true
        val gate = CompletableDeferred<Unit>()
        val api = Api { items -> gate.await(); items }
        val events = mutableListOf<FavoriteMergeEvent>()
        runner(storage, api).run(account, { current }, events::add)
        runCurrent()
        current = false
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, api.requests.size)
        assertTrue(events.isEmpty())
        // The first round's acknowledgement was still stored.
        assertEquals(50, storage.value.items.size)
        // A run that starts stale does nothing at all.
        runner(storage, api).run(account, { false }, events::add)
        runCurrent()
        assertEquals(1, api.requests.size)
    }

    // Runs are chained: a second run waits for the first.
    @Test
    fun runsNeverOverlap() = runTest {
        val storage = Storage(favorites(3))
        val gate = CompletableDeferred<Unit>()
        val api = Api { items -> gate.await(); items }
        val events = mutableListOf<FavoriteMergeEvent>()
        val runner = runner(storage, api)
        runner.run(account, { true }, events::add)
        val second = runner.run(account, { true }, events::add)
        runCurrent()
        assertEquals(1, api.requests.size)
        assertFalse(second.isCompleted)
        gate.complete(Unit)
        runCurrent()
        assertTrue(second.isCompleted)
        // The second run found nothing left and sent nothing.
        assertEquals(1, api.requests.size)
        assertEquals(1, events.size)
    }

    // Ruling 11: 重试合并 appears only on the two merge-failure notices.
    @Test
    fun offersRetryOnlyOnTheMergeFailures() {
        assertEquals(
            setOf(FavoriteMergeNotice.PARTIAL, FavoriteMergeNotice.FAILED),
            FavoriteMergeNotice.entries.filter { it.offersRetry }.toSet(),
        )
    }
}
