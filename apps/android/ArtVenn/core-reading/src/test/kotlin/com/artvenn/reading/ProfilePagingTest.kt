package com.artvenn.reading

import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Device lists resolved into cards, ported from every case of
 * apps/web/features/authors/local-content-list.test.ts, and the frugal device pages (D22); profile list paging from the load and
 * error rules of profile-list.tsx and its test "clears cached $tab after a deferred 403 and
 * recovers on retry" (×4), and people paging from people-list.test.tsx "clears loaded
 * identities when a fresh read denies privacy" and "retains prior public rows on transient
 * error and offers retry" (N03, N04, N11).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfilePagingTest {
    private val targets = (0 until 14).map { ContentTarget(ContentTargetType.CATALOG, "catalog-$it") }

    private fun card(target: ContentTarget): ContentCard = ContentCard(
        target = target,
        title = "合成正文",
        aliases = if (target.id == "catalog-13") listOf("独立别名") else emptyList(),
        kind = when {
            target.type == ContentTargetType.WORK -> null
            target.id == "catalog-1" -> ContentKind.CALLIGRAPHY
            else -> ContentKind.INSCRIPTION
        },
        authorId = null,
        media = null,
        firstPublishedAt = null,
    )

    // local-content-list 1: finds an alias beyond page one without exceeding twelve concurrent metadata reads.
    @Test
    fun findsAnAliasBeyondPageOneWithAtMostTwelveConcurrentReads() = runTest {
        var active = 0
        var maximum = 0
        var total = 0
        val items = DeviceContentList.resolve(
            targets,
            { target ->
                active++
                total++
                maximum = maxOf(active, maximum)
                yield()
                active--
                card(target)
            },
            search = "独立别名",
        )
        assertEquals(listOf("catalog-13"), items.map { it.target.id })
        assertEquals(14, total)
        assertEquals(12, maximum)
    }

    // local-content-list 2: filters the entire eligible sequence before pagination and keeps works under All.
    @Test
    fun filtersTheWholeSequenceAndKeepsWorksUnderAll() = runTest {
        val input = listOf(ContentTarget(ContentTargetType.WORK, "work-example")) + targets
        val reader = ContentCardReader { target ->
            if (target.id == "catalog-0") throw ReadingRequestException(404)
            card(target)
        }
        val all = DeviceContentList.resolve(input, reader)
        assertEquals(14, all.size)
        assertEquals(ContentTargetType.WORK, all.first().target.type)
        assertEquals(listOf("catalog-1"), DeviceContentList.resolve(input, reader, kind = ContentKind.CALLIGRAPHY).map { it.target.id })
        assertEquals(12, DeviceContentList.resolve(input, reader, kind = ContentKind.INSCRIPTION).size)
        assertEquals(15, input.size)
    }

    // local-content-list 3: does not turn transient metadata failure into a partial collection or consume local identities.
    @Test
    fun failsTheWholeListOnATransientFailure() = runTest {
        val original = targets.toList()
        val error = assertFailsWith<ReadingRequestException> {
            DeviceContentList.resolve(targets, { target ->
                if (target.id == "catalog-13") throw ReadingRequestException(503)
                card(target)
            })
        }
        assertEquals(503, error.status)
        assertEquals(original, targets)
    }

    @Test
    fun searchesAsTheWebFoldsTextAndSkipsUnfamiliarCards() = runTest {
        val reader = ContentCardReader { target ->
            when (target.id) {
                "catalog-2" -> card(target).copy(title = "ＡＢＣ碑")
                "catalog-3" -> card(target).copy(target = ContentTarget(ContentTargetType.UNKNOWN, "catalog-3"))
                else -> card(target)
            }
        }
        assertEquals(listOf("catalog-2"), DeviceContentList.resolve(targets, reader, search = "  abc ").map { it.target.id })
        assertEquals(13, DeviceContentList.resolve(targets, reader).size)
        var asked = 0
        assertEquals(emptyList(), DeviceContentList.resolve(targets, reader, stillCurrent = { asked++ == 0 }))
    }

    // D22 (server frugality; the Web resolves the whole list): each page reads only what it shows.
    @Test
    fun pagesADeviceListReadingOnlyWhatEachPageShows() = runTest {
        val reads = mutableListOf<String>()
        var current = targets
        var storeReads = 0
        val pages = DeviceCardPages({ storeReads++; current }) { target ->
            reads += target.id
            card(target)
        }
        val first = pages.page(1, ProfilePageSizes.CONTENT)
        assertEquals((0 until 12).map { "catalog-$it" }, first.items.map { it.target.id })
        assertEquals((0 until 12).map { "catalog-$it" }, reads)
        // Unread entries remain: the total says more pages exist.
        assertEquals(13L, first.total)
        val second = pages.page(2, 12)
        assertEquals(listOf("catalog-12", "catalog-13"), second.items.map { it.target.id })
        assertEquals(14L, second.total)
        assertEquals(14, reads.size)
        assertEquals(1, storeReads)
        // Reloading page 1 reads the stored list again (a removed favorite leaves the list).
        current = targets.drop(1)
        val reloaded = pages.page(1, 12)
        assertEquals((1 until 13).map { "catalog-$it" }, reloaded.items.map { it.target.id })
        assertEquals(2, storeReads)
        assertEquals(26, reads.size)
        assertEquals(13L, pages.page(2, 12).total)
    }

    @Test
    fun aPageReadsOnUntilTwelveCardsSkippingA404AndKeepsTheNextPosition() = runTest {
        val reads = mutableListOf<String>()
        var active = 0
        var maximum = 0
        val missing = setOf("catalog-1", "catalog-5", "catalog-12")
        val reader = ContentCardReader { target ->
            reads += target.id
            active++
            maximum = maxOf(active, maximum)
            yield()
            active--
            if (target.id in missing) throw ReadingRequestException(404)
            card(target)
        }
        val list = (0 until 30).map { ContentTarget(ContentTargetType.CATALOG, "catalog-$it") }
        val pages = DeviceCardPages({ list }, reader)
        val first = pages.page(1, 12)
        // Twelve reads, two of them 404: two more, then one more for the 404 among those.
        assertEquals((0 until 15).map { "catalog-$it" }, reads)
        assertEquals((0 until 15).map { "catalog-$it" }.filter { it !in missing }, first.items.map { it.target.id })
        assertEquals(12, maximum)
        val second = pages.page(2, 12)
        assertEquals((15 until 27).map { "catalog-$it" }, second.items.map { it.target.id })
        assertEquals(27, reads.size)
        val third = pages.page(3, 12)
        assertEquals((27 until 30).map { "catalog-$it" }, third.items.map { it.target.id })
        assertEquals(27L, third.total)
        assertEquals(30, reads.size)
    }

    @Test
    fun aFailedPageFailsWholeAndIsReadAgainFromWhereItStarted() = runTest {
        val reads = mutableListOf<String>()
        var failing: String? = "catalog-13"
        val reader = ContentCardReader { target ->
            reads += target.id
            if (target.id == failing) throw ReadingRequestException(503)
            card(target)
        }
        val pages = DeviceCardPages({ targets }, reader)
        pages.page(1, 12)
        val error = assertFailsWith<ReadingRequestException> { pages.page(2, 12) }
        assertEquals(503, error.status)
        failing = null
        reads.clear()
        // 重试 repeats page 2 from its start: nothing of page 1 is read again.
        assertEquals(listOf("catalog-12", "catalog-13"), pages.page(2, 12).items.map { it.target.id })
        assertEquals(listOf("catalog-12", "catalog-13"), reads)
    }

    @Test
    fun aListThatEndsExactlyOnAPageHasNoFurtherPage() = runTest {
        val list = targets.take(12)
        val unfamiliar = ContentTarget(ContentTargetType.CATALOG, "catalog-11")
        val pages = DeviceCardPages({ list }) { target ->
            if (target == unfamiliar) card(target).copy(target = ContentTarget(ContentTargetType.UNKNOWN, target.id)) else card(target)
        }
        val first = pages.page(1, 12)
        // The unfamiliar card is left out (D24); the list ended, so the total is exact.
        assertEquals(11, first.items.size)
        assertEquals(11L, first.total)
        assertEquals(ProfilePage(emptyList<ContentCard>(), 0L), DeviceCardPages({ emptyList() }) { card(it) }.page(1, 12))
    }

    /** A source answering pages from [answers] in order and recording each request. */
    private class Source<T>(vararg answers: suspend (Long) -> ProfilePage<T>) : ProfilePageSource<T> {
        val requests = mutableListOf<Pair<Long, Int>>()
        val queue = answers.toMutableList()
        override suspend fun page(page: Long, pageSize: Int): ProfilePage<T> {
            requests += page to pageSize
            return queue.removeAt(0).invoke(page)
        }
    }

    private fun ids(prefix: String, range: IntRange) = range.map { "$prefix-$it" }

    private fun TestScope.paging(source: ProfilePageSource<String>, pageSize: Int = ProfilePageSizes.CONTENT) =
        ProfileListPaging(this, pageSize, source) { it }

    @Test
    fun usesTheWebsPageSizes() {
        assertEquals(12, ProfilePageSizes.CONTENT)
        assertEquals(20, ProfilePageSizes.PEOPLE)
    }

    // N03: server order, near-end paging while page * 12 < total, no duplicates, then complete.
    @Test
    fun loadsPagesInServerOrderWithoutDuplicates() = runTest {
        val source = Source(
            { ProfilePage(ids("w", 1..12), 26) },
            { ProfilePage(ids("w", 12..23), 26) },
            { ProfilePage(ids("w", 24..26), 26) },
        )
        val list = paging(source)
        assertNull(list.loadMore())
        list.load()
        assertTrue(list.state.value.loading)
        assertNull(list.load())
        advanceUntilIdle()
        assertEquals(ids("w", 1..12), list.state.value.items)
        assertTrue(list.state.value.canLoadMore)
        list.loadMore()
        advanceUntilIdle()
        assertEquals(ids("w", 1..23), list.state.value.items)
        list.loadMore()
        advanceUntilIdle()
        assertEquals(ids("w", 1..26), list.state.value.items)
        assertEquals(3L, list.state.value.page)
        assertFalse(list.state.value.hasMore)
        assertNull(list.loadMore())
        assertEquals(listOf(1L to 12, 2L to 12, 3L to 12), source.requests)
    }

    // N03: an empty list shows 暂无可显示的内容 only after its answer.
    @Test
    fun isEmptyOnlyAfterAnAnswer() = runTest {
        val list = paging(Source({ ProfilePage(emptyList(), 0) }))
        assertFalse(list.state.value.empty)
        list.load()
        assertFalse(list.state.value.empty)
        advanceUntilIdle()
        assertTrue(list.state.value.empty)
        assertFalse(list.state.value.hasMore)
    }

    @Test
    fun anEmptyListStaysVisibleDuringRevalidationButNotAfterARefusal() = runTest {
        val source = Source<String>(
            { ProfilePage(emptyList(), 0) },
            { throw ReadingRequestException(403) },
            { ProfilePage(listOf("fresh"), 1) },
        )
        val list = paging(source)
        list.load()
        advanceUntilIdle()
        list.load()
        assertTrue(list.state.value.empty)
        assertTrue(list.state.value.loading)
        assertNull(list.load())
        advanceUntilIdle()
        assertFalse(list.state.value.empty)
        assertEquals(0L, list.state.value.page)
        list.retry()
        assertFalse(list.state.value.empty)
        advanceUntilIdle()
        assertEquals(listOf("fresh"), list.state.value.items)
        assertEquals(listOf(1L to 12, 1L to 12, 1L to 12), source.requests)
    }

    @Test
    fun aLaterPageDenialRetriesFromPageOne() = runTest {
        val source = Source(
            { ProfilePage(ids("old", 1..12), 13) },
            { throw ReadingRequestException(403) },
            { ProfilePage(listOf("fresh"), 1) },
        )
        val list = paging(source)
        list.load()
        advanceUntilIdle()
        list.loadMore()
        advanceUntilIdle()
        assertEquals(emptyList(), list.state.value.items)
        assertFalse(list.state.value.empty)
        list.retry()
        advanceUntilIdle()
        assertEquals(listOf("fresh"), list.state.value.items)
        assertEquals(listOf(1L to 12, 2L to 12, 1L to 12), source.requests)
    }

    // profile-list.test ×4 ({single, double} × {favorites, likes}): a 403 clears the shown records; 重试 repeats the same read.
    @Test
    fun clearsRecordsAfterARefusalAndRecoversOnRetry() = runTest {
        for (status in listOf(401, 403, 404)) {
            val source = Source(
                { ProfilePage(listOf("cached"), 1) },
                { throw ReadingRequestException(status) },
                { ProfilePage(listOf("fresh"), 1) },
            )
            val list = paging(source)
            list.load()
            advanceUntilIdle()
            // Re-entering the tab reads page 1 again.
            list.load()
            assertEquals(listOf("cached"), list.state.value.items)
            advanceUntilIdle()
            val failed = list.state.value
            assertEquals(emptyList(), failed.items)
            assertEquals(0L, failed.total)
            assertEquals(ProfileListFailure(ReadingFailure.fromStatus(status), status), failed.failure)
            assertEquals(status == 404, failed.failure!!.privateList)
            assertFalse(failed.canLoadMore)
            list.retry()
            advanceUntilIdle()
            assertEquals(listOf("fresh"), list.state.value.items)
            assertNull(list.state.value.failure)
            assertEquals(listOf(1L to 12, 1L to 12, 1L to 12), source.requests)
            assertNull(list.retry())
        }
    }

    // people-list.test: retains prior public rows on transient error and offers retry; a later page failure keeps rows.
    @Test
    fun keepsRecordsOnATransientFailureAndRetriesTheSamePage() = runTest {
        val source = Source(
            { ProfilePage(ids("p", 1..20), 25) },
            { throw ReadingRequestException(503) },
            { throw ReadingRequestException(ReadingFailure.NETWORK) },
            { ProfilePage(ids("p", 21..25), 25) },
        )
        val list = paging(source, ProfilePageSizes.PEOPLE)
        list.load()
        advanceUntilIdle()
        list.loadMore()
        advanceUntilIdle()
        assertEquals(ids("p", 1..20), list.state.value.items)
        assertEquals(ProfileListFailure(ReadingFailure.UNAVAILABLE, 503), list.state.value.failure)
        assertFalse(list.state.value.failure!!.privateList)
        assertFalse(list.state.value.canLoadMore)
        list.retry()
        advanceUntilIdle()
        assertEquals(ProfileListFailure(ReadingFailure.NETWORK, null), list.state.value.failure)
        assertEquals(ids("p", 1..20), list.state.value.items)
        list.retry()
        advanceUntilIdle()
        assertEquals(ids("p", 1..25), list.state.value.items)
        assertEquals(listOf(1L to 20, 2L to 20, 2L to 20, 2L to 20), source.requests)
    }

    // An explicit reload reconciles the full range of an invalidated collection.
    @Test
    fun reloadsTheLoadedRangeAfterInvalidation() = runTest {
        val source = Source(
            { ProfilePage(ids("w", 1..12), 30) },
            { ProfilePage(ids("w", 13..24), 30) },
            { ProfilePage(listOf("new") + ids("w", 1..11), 31) },
            { ProfilePage(ids("w", 11..22), 31) },
        )
        val list = paging(source)
        list.load()
        advanceUntilIdle()
        list.loadMore()
        advanceUntilIdle()
        list.load()
        advanceUntilIdle()
        assertEquals(listOf("new") + ids("w", 1..22), list.state.value.items)
        assertEquals(2L, list.state.value.page)
        assertEquals(31L, list.state.value.total)
        assertEquals(listOf(1L to 12, 2L to 12, 1L to 12, 2L to 12), source.requests)
    }

    @Test
    fun aRevisionSupersedesEvenTheRetryOfAnEarlierPull() = runTest {
        val late = CompletableDeferred<Unit>()
        val list = paging(Source(
            { ProfilePage(listOf("liked"), 1) },
            { throw ReadingRequestException(503) },
            { withContext(NonCancellable) { late.await() }; ProfilePage(listOf("liked"), 1) },
            { ProfilePage(emptyList(), 0) },
        ))
        list.load()
        runCurrent()
        list.refresh()
        runCurrent()
        assertEquals(listOf("liked"), list.state.value.items)
        list.retry()
        runCurrent()
        list.invalidate(clear = false)
        list.load()
        runCurrent()
        late.complete(Unit)
        advanceUntilIdle()
        assertTrue(list.state.value.items.isEmpty())
        assertFalse(list.state.value.loading)
        assertNull(list.state.value.failure)
    }

    @Test
    fun aCancelledPullCannotClearNewerRowsOrUnlockAnotherRead() = runTest {
        val old = CompletableDeferred<Unit>()
        val next = CompletableDeferred<Unit>()
        val source = Source(
            { ProfilePage(listOf("shown"), 1) },
            {
                withContext(NonCancellable) {
                    old.await()
                    throw ReadingRequestException(403)
                }
            },
            {
                next.await()
                ProfilePage(listOf("newer"), 1)
            },
        )
        val list = paging(source)
        list.load()
        runCurrent()
        list.refresh()
        runCurrent()
        assertNull(list.refresh())
        list.invalidate(clear = false)
        list.load()
        runCurrent()
        old.complete(Unit)
        runCurrent()
        assertTrue(list.state.value.loading)
        assertNull(list.load())
        assertEquals(listOf("shown"), list.state.value.items)
        next.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("newer"), list.state.value.items)
        assertNull(list.state.value.failure)
    }

    // people-list.test: clears loaded identities when a fresh read denies privacy.
    @Test
    fun clearsPeopleWhenAFreshReadDeniesPrivacy() = runTest {
        val gate = CompletableDeferred<Unit>()
        val source = Source(
            { ProfilePage(listOf("current-follower"), 1) },
            {
                gate.await()
                throw ReadingRequestException(404)
            },
        )
        val list = paging(source, ProfilePageSizes.PEOPLE)
        list.load()
        advanceUntilIdle()
        list.load()
        advanceUntilIdle()
        assertEquals(listOf("current-follower"), list.state.value.items)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(emptyList(), list.state.value.items)
        assertTrue(list.state.value.failure!!.privateList)
    }

    @Test
    fun warmReturnsAndAnUnchangedDeepAnchorDoNotReloadTheVisitedRange() = runTest {
        var now = 0L
        val reads = mutableListOf<Long>()
        var update = false
        val source = ProfilePageSource<String> { page, size ->
            reads += page
            val start = (page.toInt() - 1) * size
            val rows = (1..size).map { (it + start).toString() + if (update) "-new" else "" }
            ProfilePage(rows, 120)
        }
        val list = ProfileListPaging(this, 12, source, elapsed = { now }) { it.substringBefore("-") }
        list.resume()
        advanceUntilIdle()
        repeat(9) {
            list.loadMore()
            advanceUntilIdle()
        }
        assertEquals((1L..10L).toList(), reads)
        reads.clear()
        now = 29_999
        assertNull(list.resume(86))
        assertTrue(reads.isEmpty())
        now++
        update = true
        list.resume(86)
        advanceUntilIdle()
        assertEquals(listOf(1L, 8L), reads)
        assertEquals("87-new", list.state.value.items[86])
        assertEquals("1-new", list.state.value.items.first())
        assertEquals((1..120).toList(), list.state.value.items.map { it.substringBefore("-").toInt() })
        assertEquals(10L, list.state.value.page)
        list.refresh()
        advanceUntilIdle()
        assertEquals(listOf(1L, 8L, 1L), reads)
        assertEquals(1L, list.state.value.page)
        assertEquals(12, list.state.value.items.size)
    }

    @Test
    fun aChangedHeadRebuildsOnlyDownToTheVisiblePage() = runTest {
        var now = 0L
        val reads = mutableListOf<Long>()
        var shift = 0
        val source = ProfilePageSource<String> { page, size ->
            reads += page
            val start = (page.toInt() - 1) * size
            ProfilePage((1..size).map { (it + start - shift).toString() }, 120L + shift)
        }
        val list = ProfileListPaging(this, 12, source, elapsed = { now }) { it }
        list.resume()
        advanceUntilIdle()
        repeat(9) {
            list.loadMore()
            advanceUntilIdle()
        }
        reads.clear()
        // One new work at the top shifts every page; the reader is on page 4.
        shift = 1
        now = 30_000
        list.resume(40)
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L, 3L, 4L), reads)
        assertEquals(4L, list.state.value.page)
        assertEquals("0", list.state.value.items.first())
        assertTrue(list.state.value.canLoadMore)
        list.loadMore()
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), reads)
    }

    @Test
    fun shrinkingListsStopAtTheNewEndAndOwnerVersionsFollowTheCommittedRows() = runTest {
        val reads = mutableListOf<Long>()
        var total = 48
        val source = ProfilePageSource<String> { page, size ->
            reads += page
            val start = ((page - 1) * size).toInt()
            val rows = ids("private", (start + 1)..minOf(total, start + size))
            ProfilePage(rows, total.toLong(), rows.toSet())
        }
        val list = paging(source)
        list.load()
        advanceUntilIdle()
        repeat(3) {
            list.loadMore()
            advanceUntilIdle()
        }
        assertEquals(48, list.state.value.ownerOnly.size)
        reads.clear()
        total = 13
        list.load()
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L), reads)
        assertEquals(2L, list.state.value.page)
        assertEquals(ids("private", 1..13).toSet(), list.state.value.ownerOnly)
        assertFalse(list.state.value.canLoadMore)
        total = 0
        list.load()
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L, 1L), reads)
        assertTrue(list.state.value.empty)
        assertTrue(list.state.value.ownerOnly.isEmpty())
    }

    @Test
    fun refusalOfTheVisiblePageDropsTheWholeWindowAndCannotBeReused() = runTest {
        var now = 0L
        var deny = false
        val reads = mutableListOf<Long>()
        val source = ProfilePageSource<String> { page, _ ->
            reads += page
            if (deny && page == 3L) throw ReadingRequestException(403)
            val rows = ids("page-$page", 1..12)
            ProfilePage(rows, 36L, rows.toSet())
        }
        val list = ProfileListPaging(this, 12, source, elapsed = { now }) { it }
        list.resume()
        advanceUntilIdle()
        repeat(2) {
            list.loadMore()
            advanceUntilIdle()
        }
        deny = true
        now = 31_000
        list.resume(25)
        advanceUntilIdle()
        assertEquals(listOf(1L, 2L, 3L, 1L, 3L), reads)
        assertTrue(list.state.value.items.isEmpty())
        assertTrue(list.state.value.ownerOnly.isEmpty())
        assertEquals(403, list.state.value.failure?.status)
        list.retry()
        advanceUntilIdle()
        assertEquals(1L, reads.last())
        assertEquals(1L, list.state.value.page)
        assertEquals(ids("page-1", 1..12), list.state.value.items)
    }
}
