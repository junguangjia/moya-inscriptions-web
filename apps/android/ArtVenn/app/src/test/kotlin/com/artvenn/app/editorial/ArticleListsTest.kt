package com.artvenn.app.editorial

import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.model.ArticlePage
import com.artvenn.model.ArticlePresentation
import com.artvenn.model.PublishedArticleSummary
import com.artvenn.model.PublishedArticleDetail
import com.artvenn.model.PublishedArticleSection
import com.artvenn.model.PublishedArticleCitation
import com.artvenn.network.PublicApiFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleListsTest {
    private val news = ArticlePresentation.NEWS
    private val academic = ArticlePresentation.ACADEMIC
    private val guest = DiscussionReader(null, 0, null)
    private var revision = 1L
    private var now = 0L
    private var calls = 0
    private var failure: Int? = null
    private val pages = ArticleLists({ reader, v -> reader == guest && v == revision }, { _, kind, page ->
        calls++
        failure?.let { throw PublicApiFailure(it, null) }
        page(kind, page)
    }, { now })

    private fun page(kind: ArticlePresentation, number: Long = 1): ArticlePage {
        val date = "2026-12-01T00:00:00Z"
        val rows = if (kind == news) emptyList() else List(12) {
            PublishedArticleSummary(
                "article-" + (12 * number + it).toString(16).padStart(32, '0'),
                kind, "测试 $it", null, null, null, null, "测试", null, date, date, date,
            )
        }
        return ArticlePage(rows, number, 12, if (rows.isEmpty()) 0 else 60, if (rows.isEmpty()) 0 else 5)
    }

    @Test
    fun aTapAndPublicTextCanShowBeforeRefreshButCarryNoReferencesOrAuthority() = runTest {
        val row = pages.first(guest, revision, academic).items.first()
        assertEquals(row.title, pages.summary(guest, revision, row.id)?.title)
        assertNull(pages.summary(guest.copy(revision = 3L), revision, row.id))
        val chapter = PublishedArticleSection("章", listOf("合成正文"), null, null)
        val article = PublishedArticleDetail(
            row.id, row.presentation, row.title, row.subtitle, row.summary, row.section, row.issue,
            row.byline, null, row.firstPublishedAt, row.publishedAt, row.updatedAt, null, listOf(chapter),
            listOf(PublishedArticleCitation("书目", "https://example.test/")),
        )
        pages.remember(guest, revision, article)
        val preview = checkNotNull(pages.text(guest, revision, row.id))
        assertEquals("合成正文", preview.sections.single().paragraphs.single())
        assertNull(preview.citations.single().url)
        assertNull(pages.text(guest.copy(revision = 3L), revision, row.id))
        now = 90_000L
        assertNull(pages.text(guest, revision, row.id))
        pages.first(guest, revision, academic)
        pages.remember(guest, revision, article)
        pages.withdraw(guest, revision, row.id)
        pages.select(guest, revision, row) // A covered list still holds the original row.
        assertNull(pages.summary(guest, revision, row.id))
        assertNull(pages.text(guest, revision, row.id))
        assertNull(pages.peek(guest, revision, academic))
    }

    @Test
    fun shortReturnIncludesEmptyResultsAndCannotLeakToDifferentReaders() = runTest {
        val first = pages.first(guest, 1, news)
        assertSame(first, pages.first(guest, 1, news))
        assertTrue(first.items.isEmpty())
        assertNull(pages.peek(guest.copy(revision = 2), 1, news))
        assertNull(pages.peek(guest, 1, academic))
        assertEquals(1, calls)
        revision++
        assertNull(pages.peek(guest, 1, news))
        pages.first(guest, revision, news)
        assertEquals(2, calls)
    }

    @Test
    fun warmupAndVisitShareOnlyTheAcceptedResult() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val lists = ArticleLists({ _, _ -> true }, { _, kind, _ ->
            calls++
            started.complete(Unit)
            release.await()
            page(kind)
        }, { now })
        val warmup = async { lists.first(guest, 1, academic) }
        started.await()
        val visit = async { lists.first(guest, 1, academic) }
        release.complete(Unit)
        assertSame(warmup.await(), visit.await())
        assertEquals(1, calls)
    }

    @Test
    fun temporaryFailureRetainsRecentRowsButExpiryOrDenialDropsThem() = runTest {
        val first = pages.first(guest, 1, academic)
        now = 30_000
        failure = 503
        assertTrue(runCatching { pages.first(guest, 1, academic) }.isFailure)
        assertSame(first, pages.peek(guest, 1, academic))
        now = 90_000
        assertNull(pages.peek(guest, 1, academic))
        failure = null
        pages.first(guest, 1, academic)
        failure = 403
        assertTrue(runCatching { pages.first(guest, 1, academic, force = true) }.isFailure)
        assertNull(pages.peek(guest, 1, academic))
    }

    @Test
    fun identicalFirstPageCannotRenewWithdrawnLaterResults() = runTest {
        val first = pages.first(guest, 1, academic)
        val previous = pages.more(guest, 1, academic, first)
        assertSame(previous, pages.first(guest, 1, academic))
        now = 30_001
        val refreshed = pages.first(guest, 1, academic)
        assertEquals(first.first, refreshed.first)
        assertEquals(12, refreshed.items.size)
        assertTrue(runCatching { pages.more(guest, 1, academic, previous) }.isFailure)
        assertSame(refreshed, pages.peek(guest, 1, academic))
        assertEquals(3, calls)
    }

    @Test
    fun paginationCanExceedOneWirePageButNeverAppendsToANewRanking() = runTest {
        var page = pages.first(guest, 1, academic)
        for (n in 2..5) {
            page = pages.more(guest, 1, academic, page)
            assertEquals(n * 12, page.items.size)
            assertEquals(12, page.first.items.size)
        }
        assertEquals(36, pages.peek(guest, 1, academic)?.items?.size)
        assertEquals(12, pages.first(guest, 1, academic, force = true).items.size)
    }
}
