package com.artvenn.app.discussion

import com.artvenn.model.ThreadPage
import com.artvenn.model.ThreadStatus
import com.artvenn.model.ThreadSummary
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadFirstPageTest {
    private val account = "user-" + "b".repeat(32)
    private val identity = MutableStateFlow(IdentityState(account, null, IdentityStatus.CONFIRMED, 1, 1))
    private val reader = identity.value.discussionReader()
    private val visibility = MutableStateFlow(1L)
    private val date = "2026-12-01T00:00:00Z"
    private val item = ThreadSummary(
        "thread-" + "1".repeat(32), "合成话题", "", emptyList(), ThreadStatus.OPEN,
        0.0, 1L, date, date, true,
    )
    private val page = ThreadPage(listOf(item), 30L, 1L, 22, 2L, date)

    @Test
    fun firstVisitAdoptsThePendingPageEvenIfThePreparingSurfaceLeaves() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val memory = ThreadFirstPage(backgroundScope, identity, visibility, {
            calls++
            started.complete(Unit)
            release.await()
            page
        })
        val preparing = launch { memory.prepare(reader) }
        started.await()
        val visit = async(start = CoroutineStart.UNDISPATCHED) { memory.load(reader) }
        preparing.cancelAndJoin()
        release.complete(Unit)
        assertSame(page, visit.await())
        assertSame(page, memory.peek(reader))
        assertSame(page, memory.load(reader))
        assertEquals(1, calls)
        assertEquals(true, page.items.single().unread)
        val feed = ThreadFeed.from(page, null)
        assertEquals(date, feed.anchor)
        assertEquals(2L, feed.next)
    }

    @Test
    fun unobservedPreparationStopsAndDoesNotCacheItsCancelledAnswer() = runTest {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val memory = ThreadFirstPage(backgroundScope, identity, visibility, {
            started.complete(Unit)
            try {
                CompletableDeferred<Unit>().await()
                page
            } finally {
                stopped.complete(Unit)
            }
        })
        val preparing = launch { memory.prepare(reader) }
        started.await()
        preparing.cancelAndJoin()
        stopped.await()
        assertNull(memory.peek(reader))
    }

    @Test
    fun visibilityChangeDuringLoadCannotPublishOrReviveAnOldPage() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val memory = ThreadFirstPage(backgroundScope, identity, visibility, {
            started.complete(Unit)
            release.await()
            page
        })
        val late = async { runCatching { memory.load(reader) } }
        started.await()
        visibility.value++
        release.complete(Unit)
        assertTrue(late.await().isFailure)
        assertNull(memory.peek(reader))
        memory.prepare(reader)
        assertSame(page, memory.peek(reader))
        visibility.value++
        assertNull(memory.peek(reader))
    }

    @Test
    fun preparationIsBoundedAndCannotCrossACheckOrAccountSwitch() = runTest {
        var now = 0L
        var calls = 0
        val memory = ThreadFirstPage(backgroundScope, identity, visibility, { calls++; page }, { now })
        memory.prepare(reader)
        now += 59_999
        assertSame(page, memory.peek(reader))
        now++
        assertNull(memory.peek(reader))
        memory.prepare(reader)
        identity.value = identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        assertNull(memory.peek(reader))
        memory.prepare(identity.value.discussionReader())
        assertEquals(2, calls)
        identity.value = identity.value.copy(status = IdentityStatus.CONFIRMED)
        assertNull(memory.peek(reader))
        memory.prepare(reader)
        identity.value = IdentityState(null, null, IdentityStatus.GUEST, 2, 3)
        val guest = identity.value.discussionReader()
        assertNull(memory.peek(guest))
        memory.prepare(guest)
        assertEquals(4, calls)
        memory.clear()
        assertNull(memory.peek(guest))
    }
}
