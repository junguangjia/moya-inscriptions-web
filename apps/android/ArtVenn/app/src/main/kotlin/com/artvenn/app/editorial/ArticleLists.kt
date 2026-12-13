package com.artvenn.app.editorial

import android.os.SystemClock
import com.artvenn.app.data.SessionRequired
import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.model.ArticlePage
import com.artvenn.model.ArticlePresentation
import com.artvenn.model.PublishedArticleSummary
import com.artvenn.network.PublicApiFailure
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** The wire page is limited to 12 items. A UI list can span several pages. */
internal class ArticleWindow(
    val first: ArticlePage,
    val items: List<PublishedArticleSummary> = first.items,
    val page: Long = first.page,
    val totalPages: Long = first.totalPages,
) {
    fun append(next: ArticlePage): ArticleWindow {
        check(next.page == page + 1)
        return ArticleWindow(first, (items + next.items).distinctBy { it.id }, next.page, next.totalPages)
    }
}

/** A single, reader-bound window per section. Never persist a wire response or its cover URLs. */
internal class ArticleLists(
    private val current: (DiscussionReader, Long) -> Boolean,
    private val fetch: suspend (DiscussionReader, ArticlePresentation, Long) -> ArticlePage,
    private val now: () -> Long = SystemClock::elapsedRealtime,
) {
    private class Snapshot(
        val reader: DiscussionReader,
        val revision: Long,
        val window: ArticleWindow,
        val time: Long,
    )

    private class Slot {
        val lock = Mutex()
        @Volatile var value: Snapshot? = null
    }

    private val news = Slot()
    private val academic = Slot()

    private fun slot(kind: ArticlePresentation) = when (kind) {
        ArticlePresentation.NEWS -> news
        ArticlePresentation.ACADEMIC -> academic
        ArticlePresentation.UNKNOWN -> error("Unknown article section")
    }

    private fun cached(reader: DiscussionReader, revision: Long, kind: ArticlePresentation): Snapshot? =
        slot(kind).value?.takeIf {
            it.reader == reader && it.revision == revision && current(reader, revision) && now() - it.time in 0L until DISPLAY_MS
        }

    fun peek(reader: DiscussionReader, revision: Long, kind: ArticlePresentation): ArticleWindow? =
        cached(reader, revision, kind)?.window

    /** A foreground visit can join a warm-up. Failed results never replace a good page. */
    suspend fun first(
        reader: DiscussionReader, revision: Long, kind: ArticlePresentation, force: Boolean = false,
    ): ArticleWindow {
        val slot = slot(kind)
        val before = slot.value
        return slot.lock.withLock {
            check(current(reader, revision))
            val old = cached(reader, revision, kind)
            if (old != null && now() - old.time < FRESH_MS && (!force || before !== old)) return@withLock old.window
            // A matching first page says nothing about withdrawn items on later pages.
            val window = ArticleWindow(request(slot, reader, revision, kind, 1))
            slot.value = Snapshot(reader, revision, window, now())
            window
        }
    }

    suspend fun more(
        reader: DiscussionReader, revision: Long, kind: ArticlePresentation, shown: ArticleWindow,
    ): ArticleWindow {
        val slot = slot(kind)
        return slot.lock.withLock {
            check(current(reader, revision))
            val active = slot.value
            check(active != null && active.reader == reader && active.revision == revision && active.window.first === shown.first)
            if (active.window.page > shown.page) return@withLock active.window
            val page = request(slot, reader, revision, kind, shown.page + 1)
            val next = shown.append(page)
            // Keep only short navigations warm. A long session can still page without limit.
            val old = slot.value
            if (old?.window === shown && next.page <= 3) slot.value = Snapshot(reader, revision, next, old.time)
            next
        }
    }

    private suspend fun request(
        slot: Slot, reader: DiscussionReader, revision: Long, kind: ArticlePresentation, page: Long,
    ): ArticlePage {
        try {
            val result = fetch(reader, kind, page)
            currentCoroutineContext().ensureActive()
            check(current(reader, revision) && result.page == page && result.items.all { it.presentation == kind })
            return result
        } catch (error: Exception) {
            if (error is SessionRequired || (error is PublicApiFailure && error.status in listOf(401, 403, 404, 410))) {
                slot.value = null
            }
            throw error
        }
    }

    private companion object {
        const val FRESH_MS = 30_000L
        const val DISPLAY_MS = 90_000L
    }
}
