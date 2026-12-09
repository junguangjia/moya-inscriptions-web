package com.artvenn.app.data

import com.artvenn.app.discover.DiscoverUiState
import com.artvenn.app.discover.DiscoverViewModel
import com.artvenn.app.graph.AppGraph
import com.artvenn.model.DiscoverQueueRequest
import com.artvenn.reading.DiscoverProgressStore
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInKind
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The account-owned Discover queue (A2b ruling 12, B20; discover-queue-state.ts): one device slot
 * tagged with its owner, a guest queue bound at sign-in, a new queue after a switch or a sign-out,
 * and a refused account's queue restarting as a guest queue after the identity re-check.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiscoverBindingTest {
    private class MemorySlot(var text: String? = null) : DiscoverProgressStore {
        override suspend fun read(): String? = text

        override suspend fun write(value: String?) {
            text = value
        }
    }

    private var owner: String? = null
    private val slot = MemorySlot()
    private val store = OwnedDiscoverProgressStore(slot, { owner }, Dispatchers.Unconfined)

    private fun record(owner: String?) =
        """{"queue":"$QUEUE","token":"synthetic_queue_value","owner":${owner?.let { "\"$it\"" } ?: "null"},"after":3,"passed":[5]}"""

    @Test
    fun aGuestQueueServesTheGuestAndBindsToTheAccountAtSignIn() = runBlocking {
        slot.text = record(null)
        assertTrue(store.read()!!.contains("\"owner\":null"))
        owner = READER_ID
        // Returning from sign-in shows the same list: the session sees it, and the slot is bound.
        val offered = store.read()!!
        assertTrue(offered.contains("\"queue\":\"$QUEUE\"") && offered.contains("\"owner\":null"))
        assertTrue(slot.text!!.contains("\"owner\":\"$READER_ID\""))
        // A bound queue is never offered to a guest again, nor to another account.
        owner = null
        assertNull(store.read())
        owner = OTHER_ID
        assertNull(store.read())
        owner = READER_ID
        assertTrue(store.read()!!.contains("\"after\":3"))
    }

    @Test
    fun whatTheSessionWritesIsTaggedWithTheCurrentReader() = runBlocking {
        owner = OTHER_ID
        store.write(record(null))
        assertTrue(slot.text!!.contains("\"owner\":\"$OTHER_ID\""))
        owner = null
        store.write(record(null))
        assertTrue(slot.text!!.contains("\"owner\":null"))
        store.write(null)
        assertNull(slot.text)
    }

    @Test
    fun aRefusedAccountsQueueRestartsAsAGuestQueue() = runBlocking {
        val backend = ScriptedBackend()
        val graph = sessionGraph(backend)
        val transport = graph.sessionTransportHandle.value
        val grant = SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), AccountProfile(READER_ID, "reader", "读者甲"))
        transport.completeSignIn(grant, SignInKind.ORDINARY, emptySet())
        backend.answer(QUEUE_PATH, 401)
        backend.answer(ME, 401)
        backend.answer(SIGN_OUT, 204, "")
        try {
            graph.discoverSources.queue.serve(DiscoverQueueRequest(3, 12, listOf(5L), QUEUE, SYNTHETIC_QUEUE_VALUE))
            fail("The account's queue is not repeated without its credential")
        } catch (refused: ReadingRequestException) {
            // The queue session answers a refused queue with a new guest queue (guestRecovery).
            assertEquals(ReadingFailure.CONFLICT, refused.failure)
        }
        assertEquals(listOf("Bearer $SYNTHETIC_SESSION_VALUE"), backend.calls(QUEUE_PATH).map { it.authorization })
        assertEquals(1, backend.calls(ME).size)
        assertNull(transport.identity.value.accountId)
        assertTrue("The feed is asked to restart as a guest", graph.discoverSources.guestRestart.value)
    }

    @Test
    fun anAccountWithoutItsOwnQueueRestartsAsAGuestFromTheFirstPage() {
        val backend = ScriptedBackend()
        val graph = signedIn(backend)
        // No record of this account in the slot (as right after a switch): the session starts a
        // new queue with the account's credential, and the Backend refuses it.
        backend.answer(QUEUE_PATH, 401)
        backend.answer(QUEUE_PATH, 200, guestPage())
        withFeed(graph) { model, seen ->
            withContext(thread) { model.setActive(true) }?.join()
            model.state.first { it.feed.entries.map { e -> e.card.target.id } == GUEST_IDS && !it.feed.loading }
            assertNull(model.state.value.feed.failure)
            assertTrue("The failure is never shown", seen.none { it.feed.failure != null })
        }
        val queueCalls = backend.calls(QUEUE_PATH)
        assertEquals(listOf("Bearer $SYNTHETIC_SESSION_VALUE", null), queueCalls.map { it.authorization })
        assertFreshGuestRequest(queueCalls.last().body!!)
        // The transport's identity re-check refused the account: the app is a guest.
        assertEquals(1, backend.calls(ME).size)
        assertNull(graph.sessionTransportHandle.value.identity.value.accountId)
        assertFalse(graph.discoverSources.guestRestart.value)
    }

    @Test
    fun aContinuedAccountListRestartsAsAGuestFromTheFirstPage() {
        val backend = ScriptedBackend()
        val graph = signedIn(backend)
        backend.answer(QUEUE_PATH, 200, accountPage())
        backend.answer(QUEUE_PATH, 401)
        backend.answer(QUEUE_PATH, 200, guestPage())
        withFeed(graph) { model, seen ->
            withContext(thread) { model.setActive(true) }?.join()
            model.state.first { it.feed.entries.size == 12 && !it.feed.loading }
            // The account's list continues near its end; the Backend refuses the account.
            withContext(thread) { model.loadMore() }
            model.state.first { it.feed.entries.map { e -> e.card.target.id } == GUEST_IDS && !it.feed.loading }
            val feed = model.state.value.feed
            assertNull(feed.failure)
            assertEquals("The guest queue replaces the account's list", GUEST_QUEUE, feed.cursor?.queue)
            assertTrue("The failure is never shown", seen.none { it.feed.failure != null })
        }
        val queueCalls = backend.calls(QUEUE_PATH)
        assertEquals(
            listOf("Bearer $SYNTHETIC_SESSION_VALUE", "Bearer $SYNTHETIC_SESSION_VALUE", null),
            queueCalls.map { it.authorization },
        )
        assertTrue("The continuation carried the account's queue", queueCalls[1].body!!.contains("\"queue\":\"$ACCOUNT_QUEUE\""))
        assertFreshGuestRequest(queueCalls.last().body!!)
        assertEquals(1, backend.calls(ME).size)
        assertNull(graph.sessionTransportHandle.value.identity.value.accountId)
    }

    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    private fun signedIn(backend: ScriptedBackend): AppGraph = runBlocking {
        val graph = sessionGraph(backend)
        val grant = SessionGrant(SessionCredential(SYNTHETIC_SESSION_VALUE, "2026-12-10T00:00:00.000Z"), AccountProfile(READER_ID, "reader", "读者甲"))
        graph.sessionTransportHandle.value.completeSignIn(grant, SignInKind.ORDINARY, emptySet())
        backend.answer(ME, 401)
        backend.answer(SIGN_OUT, 204, "")
        graph
    }

    /** Runs [block] with a 发现 ViewModel on its own thread, recording every state it shows. */
    private fun withFeed(graph: AppGraph, block: suspend (DiscoverViewModel, List<DiscoverUiState>) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + thread)
        val seen = CopyOnWriteArrayList<DiscoverUiState>()
        try {
            val model = withContext(thread) { DiscoverViewModel(graph.discoverSources, scope) }
            scope.launch { model.state.collect { seen += it } }
            withTimeout(WAIT_MS) { block(model, seen) }
        } finally {
            scope.cancel()
            thread.close()
        }
    }

    /** A new guest queue from its first page: no queue, no resume value, no passed state. */
    private fun assertFreshGuestRequest(body: String) {
        assertFalse(body, body.contains("\"queue\""))
        assertFalse(body, body.contains("\"token\""))
        assertTrue(body, body.contains("\"after\":0"))
        assertFalse(body, body.contains(SYNTHETIC_ACCOUNT_RESUME))
    }

    private companion object {
        const val QUEUE = "8f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
        const val OTHER_ID = "user-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        const val QUEUE_PATH = "/v1/community/discover/queue"
        const val SYNTHETIC_QUEUE_VALUE = "synthetic_queue_value"
        const val ACCOUNT_QUEUE = "1f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
        const val GUEST_QUEUE = "2f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
        const val SYNTHETIC_ACCOUNT_RESUME = "synthetic_resume_acct_aaaaaaaaaaaaaaaaaaaaa"
        const val SYNTHETIC_GUEST_RESUME = "synthetic_resume_guest_bbbbbbbbbbbbbbbbbbbb"
        const val WAIT_MS = 15_000L
        val GUEST_IDS = listOf("stele-21", "stele-22")

        fun card(n: Int) =
            """{"target":{"type":"catalog","id":"stele-$n"},"title":"合成碑刻$n","aliases":[],"authorId":null,"firstPublishedAt":null,"kind":"inscription","media":null}"""

        fun accountPage() =
            """{"items":[${(1..12).joinToString(",") { card(it) }}],"ordinals":[${(1..12).joinToString(",")}],"hasMore":true,""" +
                """"queue":"$ACCOUNT_QUEUE","rankingVersion":"d1:open","token":"$SYNTHETIC_ACCOUNT_RESUME"}"""

        fun guestPage() =
            """{"items":[${card(21)},${card(22)}],"ordinals":[1,2],"hasMore":false,""" +
                """"queue":"$GUEST_QUEUE","rankingVersion":"d1:open","token":"$SYNTHETIC_GUEST_RESUME"}"""
    }
}
