package com.artvenn.app.data

import com.artvenn.model.CardRendition
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.ProfileMedia
import com.artvenn.reading.RenditionSelection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The shared reads of work posts (N01, N08), against the cases of
 * apps/web/features/authors/feed-post-author.test.tsx ("reads each distinct author once",
 * "keeps a bare header when the author cannot be read", "draws another author's avatar from its
 * smallest rendition") and the body read rules of feed-post-body.tsx.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PostReadsTest {
    private val sources = FakeCommunitySources()

    private fun TestScope.reads() = PostReads(sources, backgroundScope)

    @Test
    fun readsEachDistinctAuthorOnceForEveryPost() = runTest(UnconfinedTestDispatcher()) {
        val reads = reads()
        val one = authorId('1')
        sources.profiles[one] = profile(one, studioName = "临池斋")
        assertEquals(PostAuthor.Pending, reads.authorNow(one))
        reads.readAuthor(one)
        reads.readAuthor(one)
        runCurrent()
        reads.readAuthor(one)
        assertEquals(listOf(one), sources.authorRequests)
        assertEquals(PostAuthor.Known("墨池拾遗", "临池斋", null), reads.authorNow(one))
    }

    @Test
    fun aPendingAuthorIsReadOnceAndAnUnreadableOneStaysBare() = runTest(UnconfinedTestDispatcher()) {
        val reads = reads()
        val gate = CompletableDeferred<Unit>()
        sources.authorGate = gate
        val missing = authorId('2')
        reads.readAuthor(missing)
        reads.readAuthor(missing)
        assertEquals(PostAuthor.Pending, reads.authorNow(missing))
        gate.complete(Unit)
        runCurrent()
        assertEquals(PostAuthor.Unreadable, reads.authorNow(missing))
        // A second binding inside the retry window does not launch another read.
        reads.readAuthor(missing)
        assertEquals(listOf(missing), sources.authorRequests)
    }

    @Test
    fun authorFailureRetriesOnlyOnRebindAfterCooldown() = runTest(UnconfinedTestDispatcher()) {
        var now = 0L
        val reads = PostReads(sources, backgroundScope, elapsedMs = { now })
        val one = authorId('2')
        reads.readAuthor(one)
        runCurrent()
        now = 14_999
        reads.readAuthor(one)
        now++
        runCurrent()
        assertEquals(listOf(one), sources.authorRequests)
        sources.profiles[one] = profile(one)
        reads.readAuthor(one)
        reads.readAuthor(one)
        runCurrent()
        assertEquals(listOf(one, one), sources.authorRequests)
        assertEquals(PostAuthor.Known("墨池拾遗", null, null), reads.authorNow(one))
    }

    @Test
    fun boundsCompletedAuthorsAndRetainsInFlightClaims() = runTest(UnconfinedTestDispatcher()) {
        val reads = reads()
        val ids = (0..128).map { "user-" + it.toString(16).padStart(32, '0') }
        val held = authorId('f')
        val gate = CompletableDeferred<Unit>()
        sources.authorGate = gate
        reads.readAuthor(held)
        runCurrent()
        sources.authorGate = null
        ids.forEach { sources.profiles[it] = profile(it) }
        ids.forEach(reads::readAuthor)
        runCurrent()
        assertEquals(PostAuthor.Pending, reads.authorNow(ids.first()))
        assertEquals(PostAuthor.Known("墨池拾遗", null, null), reads.authorNow(ids[1]))
        reads.readAuthor(held)
        assertEquals(1, sources.authorRequests.count { it == held })
        gate.complete(Unit)
        runCurrent()
        assertEquals(PostAuthor.Unreadable, reads.authorNow(held))
    }

    @Test
    fun staleAuthorAndBodyCannotOverwriteTheNewReadersAnswersOrKnownWorks() = runTest(UnconfinedTestDispatcher()) {
        val known = KnownWorks()
        val reads = PostReads(sources, backgroundScope, known)
        val one = authorId('1')
        val work = workId('a')
        val gate = CompletableDeferred<Unit>()
        sources.authorGate = gate
        sources.workGate = gate
        reads.readAuthor(one)
        reads.readBody(work)
        runCurrent()
        reads.clear()
        sources.authorGate = null
        sources.workGate = null
        sources.profiles[one] = profile(one, name = "新")
        sources.works[work] = userWork(work, "新")
        reads.readAuthor(one)
        reads.readBody(work)
        runCurrent()
        sources.profiles[one] = profile(one, name = "旧")
        sources.works[work] = userWork(work, "旧")
        gate.complete(Unit)
        runCurrent()
        assertEquals(PostAuthor.Known("新", null, null), reads.authorNow(one))
        assertEquals(PostBodyRead.Loaded("新"), reads.bodyNow(work))
        assertEquals("新", known.get(work)?.text)
    }

    @Test
    fun forgettingOnlyOneBodyInvalidatesItsPendingReadAndKeepsTheNewClaim() = runTest(UnconfinedTestDispatcher()) {
        val known = KnownWorks()
        val reads = PostReads(sources, backgroundScope, known)
        val work = workId('a')
        val other = workId('b')
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        sources.works[work] = userWork(work, "旧")
        sources.works[other] = userWork(other, "保留")
        sources.workGate = first
        reads.readBody(work)
        reads.readBody(other)
        runCurrent()
        reads.forgetBodies(listOf(work))
        sources.workGate = second
        reads.readBody(work)
        runCurrent()
        first.complete(Unit)
        runCurrent()
        assertEquals(PostBodyRead.Loading, reads.bodyNow(work))
        assertNull(known.get(work))
        assertEquals(PostBodyRead.Loaded("保留"), reads.bodyNow(other))
        sources.works[work] = userWork(work, "新")
        second.complete(Unit)
        runCurrent()
        assertEquals(PostBodyRead.Loaded("新"), reads.bodyNow(work))
        assertEquals("新", known.get(work)?.text)
    }

    @Test
    fun anIdTheWebWouldNotOpenIsBareWithoutARequest() = runTest(UnconfinedTestDispatcher()) {
        val reads = reads()
        reads.readAuthor("author-1")
        assertEquals(PostAuthor.Unreadable, reads.authorNow("author-1"))
        assertEquals(emptyList<String>(), sources.authorRequests)
    }

    @Test
    fun theAvatarOffersItsRenditionsToTheSlotElseTheOriginal() = runTest(UnconfinedTestDispatcher()) {
        val reads = reads()
        val one = authorId('3')
        val two = authorId('4')
        val rendition = { size: Int -> CardRendition("/api/community/media/m/avatar-$size", size, size, CatalogRenditionType.WEBP) }
        sources.profiles[one] = profile(one, avatar = ProfileMedia("m", "/api/community/media/m", 900, 900, listOf(rendition(512), rendition(128))))
        sources.profiles[two] = profile(two, avatar = ProfileMedia("n", "/api/community/media/n", 64, 64))
        reads.readAuthor(one)
        reads.readAuthor(two)
        runCurrent()
        val thumb = (reads.authorNow(one) as PostAuthor.Known).avatar!!
        // Every rendition, ascending, the widest as the anchor: the slot's demand picks (record section 6).
        assertEquals("/api/community/media/m/avatar-512", thumb.responsive.src)
        assertEquals(512L, thumb.responsive.width)
        assertEquals(listOf(128, 512), thumb.responsive.renditions!!.map { it.width })
        assertEquals("/api/community/media/m/avatar-128", RenditionSelection.inlineRendition(thumb.responsive, 108.0).src)
        assertEquals("/api/community/media/m/avatar-512", RenditionSelection.inlineRendition(thumb.responsive, 144.0).src)
        assertNull((reads.authorNow(two) as PostAuthor.Known).avatar!!.responsive.renditions)
        assertEquals("/api/community/media/n", (reads.authorNow(two) as PostAuthor.Known).avatar!!.responsive.src)
    }

    @Test
    fun aBodyIsReadOnceAndAFailureStaysUntilRetried() = runTest(UnconfinedTestDispatcher()) {
        val reads = reads()
        val work = workId('a')
        assertNull(reads.bodyNow(work))
        reads.readBody(work)
        reads.readBody(work)
        runCurrent()
        assertEquals(PostBodyRead.Failed, reads.bodyNow(work))
        // A failed read keeps its state: becoming visible again reads nothing.
        reads.readBody(work)
        assertEquals(listOf(work), sources.workRequests)
        sources.works[work] = userWork(work, "全文")
        reads.retryBody(work)
        runCurrent()
        assertEquals(PostBodyRead.Loaded("全文"), reads.bodyNow(work))
        // Retry only follows a failure.
        reads.retryBody(work)
        reads.readBody(work)
        assertEquals(listOf(work, work), sources.workRequests)
    }

    @Test
    fun anUnavailableWorkOrAnotherWorksAnswerIsAFailedBody() = runTest(UnconfinedTestDispatcher()) {
        val reads = reads()
        val hidden = workId('b')
        val other = workId('c')
        sources.works[hidden] = userWork(hidden, "隐藏", available = false)
        sources.works[other] = userWork(workId('d'), "别的作品")
        reads.readBody(hidden)
        reads.readBody(other)
        runCurrent()
        assertEquals(PostBodyRead.Failed, reads.bodyNow(hidden))
        assertEquals(PostBodyRead.Failed, reads.bodyNow(other))
    }

    @Test
    fun aBodyReadRecordsTheAvailableWorkForItsDetail() = runTest(UnconfinedTestDispatcher()) {
        val known = KnownWorks()
        val reads = PostReads(sources, backgroundScope, known)
        val work = workId('e')
        val hidden = workId('f')
        sources.works[work] = userWork(work, "全文")
        sources.works[hidden] = userWork(hidden, "隐藏", available = false)
        reads.readBody(work)
        reads.readBody(hidden)
        runCurrent()
        assertEquals("全文", known.get(work)?.text)
        assertNull(known.get(hidden))
    }

    @Test
    fun knownWorksKeepTheTwoHundredMostRecentlyRecorded() {
        val known = KnownWorks()
        val ids = (0..KnownWorks.CAPACITY).map { "work-" + it.toString(16).padStart(32, '0') }
        ids.forEach { known.record(userWork(it, "正文")) }
        assertNull(known.get(ids.first()))
        assertEquals(ids.last(), known.get(ids.last())?.id)
        // Recording again makes a work the most recent; forgetting removes it.
        known.record(userWork(ids[1], "再读"))
        known.record(userWork("work-" + "f".repeat(32), "新"))
        assertEquals("再读", known.get(ids[1])?.text)
        assertNull(known.get(ids[2]))
        known.forget(ids[1])
        assertNull(known.get(ids[1]))
    }

    @Test
    fun loadedBodiesAreBoundedToTheMostRecentTwoHundred() = runTest(UnconfinedTestDispatcher()) {
        val reads = reads()
        val ids = (0 until 201).map { "work-" + it.toString(16).padStart(32, '0') }
        ids.forEach { sources.works[it] = userWork(it, "正文$it") }
        ids.forEach(reads::readBody)
        runCurrent()
        assertNull(reads.bodyNow(ids.first()))
        assertEquals(PostBodyRead.Loaded("正文${ids.last()}"), reads.bodyNow(ids.last()))
        assertEquals(PostBodyRead.Loaded("正文${ids[1]}"), reads.bodyNow(ids[1]))
    }
}
