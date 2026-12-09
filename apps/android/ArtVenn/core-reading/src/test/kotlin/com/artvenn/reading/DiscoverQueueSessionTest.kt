package com.artvenn.reading

import com.artvenn.model.DiscoverInterests
import com.artvenn.model.PublicApiDtoCodec
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Ported from apps/web/features/authors/discover-queue-state.test.ts (DQT), guest parts. */
class DiscoverQueueSessionTest {
    private val store = MemoryProgressStore()
    private val server = FakeQueueServer()
    private val session = DiscoverQueueSession(store, server)
    private val prefs = DiscoverPreferences.DEFAULT

    private suspend fun load(cursor: DiscoverCursorRef? = null, start: DiscoverListStart? = null, reset: Boolean = false) =
        session.load(cursor, start, reset, prefs)

    // DQT 1: keeps a sparse pass across pages, tabs and reloads.
    @Test
    fun keepsASparsePassAcrossPagesAndReloads() = runTest {
        server.total = 30
        val first = load()
        listOf(
            async { session.savePassed(first.page.queue, listOf(1, 3)) },
            async { session.savePassed(first.page.queue, listOf(20)) },
        ).awaitAll()
        assertEquals(DiscoverListStart(QUEUE_ID, 1, listOf(3, 20)), session.storedProgress())
        val resume = load()
        assertEquals(listOf<Long>(2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14), resume.page.ordinals)
        val next = load(cursor = DiscoverCursorRef(QUEUE_ID, 14), start = resume.start)
        assertEquals(listOf<Long>(15, 16, 17, 18, 19, 21, 22, 23, 24, 25, 26, 27), next.page.ordinals)
        assertFalse(next.replace)
        assertEquals(1, server.generation)
    }

    // DQT 1, last step: a queue bound to an account is never used by a guest.
    @Test
    fun ignoresAQueueBoundToAnAccount() = runTest {
        load()
        val owned = DiscoverQueueRecordCodec.decode(store.value)!!.copy(owner = "viewer-A")
        store.value = DiscoverQueueRecordCodec.encode(owned)
        val guest = load()
        assertEquals(2, server.generation)
        assertTrue(guest.replace)
        assertNull(DiscoverQueueRecordCodec.decode(store.value)!!.owner)
    }

    // DQT 2: resumes the last unseen card and only confirms an empty tail.
    @Test
    fun resumesTheLastUnseenCardAndOnlyConfirmsAnEmptyTail() = runTest {
        val first = load()
        session.savePassed(QUEUE_ID, first.page.ordinals)
        val last = load()
        assertEquals(listOf<Long>(13), last.page.ordinals)
        assertFalse(last.page.hasMore)
        val end = load(cursor = DiscoverCursorRef(QUEUE_ID, 13), start = last.start)
        assertEquals(emptyList(), end.page.ordinals)
        assertEquals(1, server.generation)
        session.savePassed(QUEUE_ID, listOf(13))
        val round = load()
        assertEquals(1L, round.page.ordinals[0])
        assertEquals(2, server.generation)
    }

    // DQT 3: starts at most one new round on a refused or exhausted first load.
    @Test
    fun startsAtMostOneNewRoundOnARefusedOrExhaustedFirstLoad() = runTest {
        server.total = 0
        assertEquals(0, load().page.items.size)
        assertEquals(1, server.generation)
        server.failNext = ReadingRequestException(409)
        assertEquals(0, load().page.items.size)
        assertEquals(2, server.generation)
    }

    // DQT 4: bounds sparse passes and never lowers the prefix.
    @Test
    fun boundsSparsePassesAndNeverLowersThePrefix() {
        val p = DiscoverProgress.merge(DiscoverProgress.INITIAL, (0 until 220).map { 2L * it + 2 })
        assertEquals(200, p.passed.size)
        assertEquals(40L, p.after)
        assertEquals((42L..440L step 2).toList(), p.passed)
        assertEquals(40L, DiscoverProgress.merge(p, listOf(1, 2)).after)
    }

    // DQT 5: keeps paginating in memory if a readable storage refuses writes.
    @Test
    fun keepsPaginatingInMemoryIfReadableStorageRefusesWrites() = runTest {
        store.failWrites = true
        val first = load()
        val next = load(cursor = DiscoverCursorRef(first.page.queue, 12), start = first.start)
        assertEquals(listOf<Long>(13), next.page.ordinals)
        assertFalse(next.replace)
        assertEquals(1, server.generation)
        assertFalse(session.storageAvailable)
    }

    // M14: storage unavailable: the feed still works; every launch starts a new queue.
    @Test
    fun unreadableStorageKeepsTheQueueForTheProcessAndRestartsNextLaunch() = runTest {
        store.failReads = true
        val first = load()
        val next = load(cursor = DiscoverCursorRef(first.page.queue, 12), start = first.start)
        assertEquals(listOf<Long>(13), next.page.ordinals)
        assertEquals(1, server.generation)
        val relaunched = DiscoverQueueSession(store, server)
        relaunched.load(null, null, false, prefs)
        assertEquals(2, server.generation)
    }

    @Test
    fun aRefusalWhileContinuingIsThrown() = runTest {
        server.total = 30
        val first = load()
        server.failNext = ReadingRequestException(409)
        val error = assertFailsWith<ReadingRequestException> {
            load(cursor = DiscoverCursorRef(QUEUE_ID, 12), start = first.start)
        }
        assertEquals(ReadingFailure.CONFLICT, error.failure)
        assertEquals(1, server.generation)
    }

    @Test
    fun aGuest401IsNotRepeated() = runTest {
        server.failNext = ReadingRequestException(401)
        val error = assertFailsWith<ReadingRequestException> { load() }
        assertEquals(ReadingFailure.UNAVAILABLE, error.failure)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun resetStartsANewQueueWithoutTokenOrProgress() = runTest {
        server.total = 30
        val first = load()
        session.savePassed(QUEUE_ID, listOf(1, 2))
        val round = load(cursor = DiscoverCursorRef(QUEUE_ID, 12), start = first.start, reset = true)
        val request = server.requests.last()
        assertNull(request.queue)
        assertNull(request.token)
        assertEquals(0, request.after)
        assertEquals(emptyList(), request.passed)
        assertTrue(round.replace)
        assertEquals(DiscoverListStart(QUEUE_ID, 0, emptyList()), session.storedProgress())
    }

    @Test
    fun theListStartsPassedValuesTravelWithEveryPage() = runTest {
        server.total = 40
        session.load(null, null, false, prefs)
        session.savePassed(QUEUE_ID, listOf(3))
        val resume = load()
        session.savePassed(QUEUE_ID, listOf(5, 6))
        load(cursor = DiscoverCursorRef(QUEUE_ID, resume.page.ordinals.last()), start = resume.start)
        val request = server.requests.last()
        assertEquals(listOf<Long>(3), request.passed)
        assertEquals(QUEUE_ID, request.queue)
        assertEquals(SYNTHETIC_RESUME_TOKEN, request.token)
        assertEquals(DiscoverRequests.PAGE_SIZE, request.pageSize)
    }

    // M10 and DFT 4: the preferences in the request body.
    @Test
    fun buildsTheRequestPreferencesExactlyAsTheWeb() = runTest {
        val open = DiscoverRequests.queue(DiscoverPreferences.DEFAULT, 0, emptyList(), null)
        assertEquals(DiscoverInterests(), open.interests)
        assertNull(open.personalization)
        assertEquals(
            """{"after":0,"pageSize":12,"passed":[],"interests":{}}""",
            PublicApiDtoCodec.encodeDiscoverQueueRequest(open),
        )
        val tang = DiscoverPreferences(interests = InterestChoices(era = listOf("唐")))
        assertEquals(DiscoverInterests(era = listOf("唐")), DiscoverRequests.queue(tang, 0, emptyList(), null).interests)
        val off = DiscoverRequests.queue(tang.copy(enabled = false), 0, emptyList(), null)
        assertNull(off.interests)
        assertEquals("off", off.personalization)
        assertFalse(PublicApiDtoCodec.encodeDiscoverQueueRequest(off).contains("interests"))
    }

    @Test
    fun savePassedIgnoresAnotherQueueAndWritesOnlyChanges() = runTest {
        load()
        val writes = store.writes
        assertEquals(DiscoverListStart(QUEUE_ID, 0, emptyList()), session.savePassed("other-queue", listOf(1)))
        session.savePassed(QUEUE_ID, listOf(2))
        session.savePassed(QUEUE_ID, listOf(2))
        assertEquals(writes + 1, store.writes)
    }

    @Test
    fun theRecordCodecIsTolerantAndNeverPrintsTheToken() {
        val record = DiscoverQueueRecord(QUEUE_ID, SYNTHETIC_RESUME_TOKEN, null, 4, listOf(6, 9))
        assertEquals(record, DiscoverQueueRecordCodec.decode(DiscoverQueueRecordCodec.encode(record)))
        assertFalse(record.toString().contains(SYNTHETIC_RESUME_TOKEN))
        for (garbage in listOf(
            null, "", "not json", "[]", "null", "{}",
            """{"queue":"q","token":"synthetic_t","after":0,"passed":[]}""",
            """{"queue":"q","token":"synthetic_t","owner":5,"after":0,"passed":[]}""",
            """{"queue":"q","token":7,"owner":null,"after":0,"passed":[]}""",
            """{"queue":"q","token":"synthetic_t","owner":null,"after":1.5,"passed":[]}""",
            """{"queue":"q","token":"synthetic_t","owner":null,"after":"1","passed":[]}""",
            """{"queue":"q","token":"synthetic_t","owner":null,"after":0,"passed":[9007199254740993]}""",
            """{"queue":"q","token":"synthetic_t","owner":null,"after":-1,"passed":[]}""",
            """{"queue":"q","token":"synthetic_t","owner":null,"after":0,"passed":[0]}""",
            """{"queue":"q","token":"synthetic_t","owner":null,"after":0,"passed":{}}""",
        )) {
            assertNull(DiscoverQueueRecordCodec.decode(garbage), garbage)
        }
        assertEquals(
            DiscoverQueueRecord("q", "synthetic_t", null, 1000, listOf(1001)),
            DiscoverQueueRecordCodec.decode("""{"queue":"q","token":"synthetic_t","owner":null,"after":1e3,"passed":[1001.0],"extra":true}"""),
        )
    }

    @Test
    fun failuresNeverCarryTheToken() {
        val request = DiscoverRequests.queue(DiscoverPreferences.DEFAULT, 3, listOf(5), DiscoverQueueRecord(QUEUE_ID, SYNTHETIC_RESUME_TOKEN, null, 3, listOf(5)))
        assertFalse(request.toString().contains(SYNTHETIC_RESUME_TOKEN))
        assertFalse(ReadingRequestException(409).message!!.contains(SYNTHETIC_RESUME_TOKEN))
    }
}
