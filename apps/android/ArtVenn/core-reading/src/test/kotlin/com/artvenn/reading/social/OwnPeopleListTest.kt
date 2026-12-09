package com.artvenn.reading.social

import com.artvenn.model.AuthorPerson
import com.artvenn.reading.ProfilePage
import com.artvenn.reading.ProfilePageSource
import com.artvenn.reading.ReadingRequestException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Own 关注 / 粉丝 management (r7 B25), ported from the logic cases of
 * apps/web/features/authors/people-list.test.tsx: "clears loaded identities when a fresh read
 * denies privacy", "retains prior public rows on transient error and offers retry", "opens a
 * full-page dialog, reads every page before all-select and never navigates when selecting",
 * "records per-user results and keeps failed selections for retry", "blocks an owner follower
 * with its row action and never exposes mutations on another profile", "stops a batch if the
 * account changes while the first command is pending" and "does not claim all-selection when a
 * later page fails". The Web cases on history, avatars and the stale Following response (a
 * different list instance) are UI cases. The 全选 refusals (more than 10 000 pages, an early
 * empty page, a count mismatch) follow people-list.tsx `load`.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OwnPeopleListTest {
    private fun person(name: String) = AuthorPerson("user-$name", name, name, null)

    private fun people(range: IntRange) = range.map { person("p$it") }

    private class Source(var answer: suspend (Long) -> ProfilePage<AuthorPerson>) : ProfilePageSource<AuthorPerson> {
        val pages = mutableListOf<Long>()

        override suspend fun page(page: Long, pageSize: Int): ProfilePage<AuthorPerson> {
            pages += page
            assertEquals(20, pageSize)
            return answer(page)
        }
    }

    private class Commands(var answer: suspend (String) -> Unit = {}) : PeopleCommand {
        val calls = mutableListOf<Triple<PeopleListKind, String, String>>()

        override suspend fun apply(kind: PeopleListKind, requestId: String, targetId: String) {
            calls += Triple(kind, requestId, targetId)
            answer(targetId)
        }
    }

    private class Harness(
        val list: OwnPeopleList,
        val source: Source,
        val commands: Commands,
        val blocked: MutableList<String>,
        val changes: IntArray,
    )

    private fun TestScope.harness(
        kind: PeopleListKind = PeopleListKind.FOLLOWING,
        allowed: () -> Boolean = { true },
        epoch: () -> Long = { 0 },
        answer: suspend (Long) -> ProfilePage<AuthorPerson>,
    ): Harness {
        val source = Source(answer)
        val commands = Commands()
        val blocked = mutableListOf<String>()
        val changes = IntArray(1)
        var ids = 0
        val list = OwnPeopleList(
            backgroundScope, kind, source, commands, allowed, epoch,
            onBlocked = { blocked += it },
            onChanged = { changes[0]++ },
            requestId = { "request-${ids++}" },
        )
        return Harness(list, source, commands, blocked, changes)
    }

    /** Pages of 20 over [all], with [total] as the list's total. */
    private fun paged(all: List<AuthorPerson>, total: Long = all.size.toLong()): suspend (Long) -> ProfilePage<AuthorPerson> = { page ->
        ProfilePage(all.drop(((page - 1) * 20).toInt()).take(20), total)
    }

    // "clears loaded identities when a fresh read denies privacy"
    @Test
    fun aDeniedReadClearsTheRows() = runTest {
        val h = harness(answer = paged(listOf(person("formerly-public"))))
        h.list.load()
        runCurrent()
        assertEquals(listOf("formerly-public"), h.list.state.value.items.map { it.displayName })
        h.source.answer = { throw ReadingRequestException(404) }
        h.list.load()
        runCurrent()
        val state = h.list.state.value
        assertTrue(state.items.isEmpty())
        val failure = assertIs<PeopleReadFailure.Read>(state.failure)
        assertTrue(failure.failure.privateList)
    }

    // "retains prior public rows on transient error and offers retry"
    @Test
    fun aTransientErrorKeepsTheRowsAndRetries() = runTest {
        val h = harness(answer = paged(listOf(person("retained"))))
        h.list.load()
        runCurrent()
        h.source.answer = { throw ReadingRequestException(503) }
        h.list.load()
        runCurrent()
        assertEquals(listOf("retained"), h.list.state.value.items.map { it.displayName })
        assertIs<PeopleReadFailure.Read>(h.list.state.value.failure)
        assertTrue(h.list.state.value.controls(allowed = true).retry)
        h.source.answer = paged(listOf(person("retained"), person("new")))
        h.list.retry()
        runCurrent()
        assertNull(h.list.state.value.failure)
        assertEquals(2, h.list.state.value.items.size)
    }

    // "opens a full-page dialog, reads every page before all-select and never navigates when selecting"
    @Test
    fun selectAllReadsEveryPageBeforeSelecting() = runTest {
        val all = people(1..41)
        val gate = CompletableDeferred<Unit>()
        val h = harness(answer = paged(all))
        h.list.load()
        runCurrent()
        assertEquals(20, h.list.state.value.items.size)
        assertTrue(h.list.state.value.hasMore)
        h.source.answer = { page -> if (page == 3L) gate.await(); paged(all)(page) }
        h.list.selectAll()
        runCurrent()
        val reading = h.list.state.value
        // 正在读取完整名单，全选将在读取完成后生效。 and nothing selected yet.
        assertTrue(reading.selectingAll)
        assertTrue(reading.selected.isEmpty())
        assertFalse(reading.controls(allowed = true).applySelected)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(1L, 1L, 2L, 3L), h.source.pages)
        assertEquals(41, h.list.state.value.selected.size)
        assertEquals(41, h.list.state.value.items.size)
        assertFalse(h.list.state.value.hasMore)
        h.list.setSelected("user-p1", false)
        assertEquals(40, h.list.state.value.selected.size)
        assertTrue(h.list.state.value.controls(allowed = true).applySelected)
    }

    // "records per-user results and keeps failed selections for retry"
    @Test
    fun recordsPerPersonResultsAndKeepsFailedSelections() = runTest {
        val h = harness(answer = paged(listOf(person("first"), person("second"))))
        h.list.load()
        runCurrent()
        h.list.selectAll()
        runCurrent()
        val failure = IllegalStateException("网络中断")
        h.commands.answer = { id -> if (id == "user-second") throw failure }
        h.list.apply(h.list.state.value.selectedPeople)
        runCurrent()
        assertEquals(
            listOf(
                Triple(PeopleListKind.FOLLOWING, "request-0", "user-first"),
                Triple(PeopleListKind.FOLLOWING, "request-1", "user-second"),
            ),
            h.commands.calls,
        )
        val state = h.list.state.value
        assertEquals(
            listOf(PeopleOutcome("user-first", "first", true), PeopleOutcome("user-second", "second", false, failure)),
            state.outcomes,
        )
        assertEquals(1, state.completed)
        assertEquals(1, state.failed)
        assertEquals(setOf("user-second"), state.selected)
        assertEquals(listOf("second"), state.items.map { it.displayName })
        assertEquals(1L, state.total)
        assertFalse(state.processing)
        assertFalse(state.stopped)
        assertEquals(1, h.changes[0])
        // Unfollowing keeps the author's held works.
        assertTrue(h.blocked.isEmpty())
    }

    // "blocks an owner follower with its row action and never exposes mutations on another profile"
    @Test
    fun blocksAFollowerAndRefusesWithoutPermission() = runTest {
        val h = harness(PeopleListKind.FOLLOWERS, answer = paged(listOf(person("follower"))))
        h.list.load()
        runCurrent()
        h.list.apply(h.list.state.value.items)
        runCurrent()
        assertEquals(listOf(Triple(PeopleListKind.FOLLOWERS, "request-0", "user-follower")), h.commands.calls)
        assertEquals(listOf("user-follower"), h.blocked)
        assertTrue(h.list.state.value.empty)

        val visitor = harness(PeopleListKind.FOLLOWERS, allowed = { false }, answer = paged(listOf(person("follower"))))
        visitor.list.load()
        runCurrent()
        val controls = visitor.list.state.value.controls(allowed = false)
        assertFalse(controls.selectAll || controls.applySelected || controls.rowAction || controls.rowSelection)
        assertNull(visitor.list.apply(visitor.list.state.value.items))
        assertNull(visitor.list.selectAll())
        assertTrue(visitor.commands.calls.isEmpty())
    }

    // "stops a batch if the account changes while the first command is pending"
    @Test
    fun stopsWhenTheAccountChanges() = runTest {
        var epoch = 0L
        val gate = CompletableDeferred<Unit>()
        val h = harness(epoch = { epoch }, answer = paged(listOf(person("first"), person("second"))))
        h.list.load()
        runCurrent()
        h.commands.answer = { gate.await() }
        h.list.apply(h.list.state.value.items)
        runCurrent()
        assertTrue(h.list.state.value.processing)
        assertFalse(h.list.state.value.controls(allowed = true).back)
        epoch = 1
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, h.commands.calls.size)
        assertEquals(0, h.changes[0])
        // 账户状态已变化，未继续处理剩余用户。请确认账户后重新读取名单。
        assertTrue(h.list.state.value.stopped)
        assertTrue(h.list.state.value.outcomes.isEmpty())
    }

    // Closing the list (leaving composition, identity change) stops before the next person, quietly.
    @Test
    fun closingStopsTheBatch() = runTest {
        val gate = CompletableDeferred<Unit>()
        val h = harness(answer = paged(listOf(person("first"), person("second"))))
        h.list.load()
        runCurrent()
        h.commands.answer = { gate.await() }
        h.list.apply(h.list.state.value.items)
        runCurrent()
        h.list.close()
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, h.commands.calls.size)
        assertEquals(0, h.changes[0])
        assertNull(h.list.load())
    }

    // "does not claim all-selection when a later page fails"
    @Test
    fun aLaterPageFailureClaimsNoSelection() = runTest {
        val all = people(1..30)
        val h = harness(answer = paged(all))
        h.list.load()
        runCurrent()
        val failure = IllegalStateException("读取失败")
        h.source.answer = { page -> if (page == 2L) throw failure else paged(all)(page) }
        h.list.selectAll()
        runCurrent()
        val state = h.list.state.value
        assertTrue(state.selected.isEmpty())
        assertFalse(state.controls(allowed = true).applySelected)
        assertIs<PeopleReadFailure.Read>(state.failure)
        // Rows stay for a failure that is not a refusal.
        assertEquals(20, state.items.size)
    }

    // 全选 fails with 名单已变化，请重新读取后再全选 past 10 000 pages, on an early empty page, or on a count mismatch.
    @Test
    fun selectAllRefusesAChangedList() = runTest {
        val huge = harness(answer = { ProfilePage(people(1..20), 20L * 10_000 + 1) })
        huge.list.selectAll()
        runCurrent()
        assertSame(PeopleReadFailure.ListChanged, huge.list.state.value.failure)
        assertEquals(listOf(1L), huge.source.pages)

        val early = harness(answer = { page -> if (page == 1L) ProfilePage(people(1..20), 60) else ProfilePage(emptyList(), 60) })
        early.list.selectAll()
        runCurrent()
        assertSame(PeopleReadFailure.ListChanged, early.list.state.value.failure)
        assertEquals(listOf(1L, 2L), early.source.pages)

        // A row that moved between pages appears twice: fewer distinct rows than the total.
        val shifted = harness(answer = { page -> ProfilePage(if (page == 1L) people(1..20) else people(20..39), 40) })
        shifted.list.selectAll()
        runCurrent()
        assertSame(PeopleReadFailure.ListChanged, shifted.list.state.value.failure)
        assertTrue(shifted.list.state.value.selected.isEmpty())
        // 重试 repeats 全选.
        shifted.source.answer = paged(people(1..40))
        shifted.list.retry()
        runCurrent()
        assertEquals(40, shifted.list.state.value.selected.size)
    }

    // A revision reload reads pages 1 through the last page read, replacing rows and pruning the selection.
    @Test
    fun aReloadKeepsTheDepthAndPrunesTheSelection() = runTest {
        val all = people(1..45)
        val h = harness(answer = paged(all))
        h.list.load()
        runCurrent()
        h.list.loadMore()
        runCurrent()
        assertEquals(40, h.list.state.value.items.size)
        assertEquals(2L, h.list.state.value.page)
        h.list.setSelected("user-p1", true)
        h.list.setSelected("user-p2", true)
        // Selecting an unknown row does nothing.
        h.list.setSelected("user-missing", true)
        assertEquals(setOf("user-p1", "user-p2"), h.list.state.value.selected)
        h.source.pages.clear()
        h.source.answer = paged(all.drop(1))
        h.list.load()
        runCurrent()
        assertEquals(listOf(1L, 2L), h.source.pages)
        assertEquals(setOf("user-p2"), h.list.state.value.selected)
        h.list.clearSelection()
        assertTrue(h.list.state.value.selected.isEmpty())
    }
}
