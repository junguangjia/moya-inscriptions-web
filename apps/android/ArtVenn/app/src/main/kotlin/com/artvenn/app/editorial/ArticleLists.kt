package com.artvenn.app.editorial

import android.os.SystemClock
import com.artvenn.app.data.SessionRequired
import com.artvenn.app.discussion.DiscussionReader
import com.artvenn.model.ArticlePage
import com.artvenn.model.ArticlePresentation
import com.artvenn.model.PublishedArticleSummary
import com.artvenn.model.PublishedArticleBlock
import com.artvenn.model.PublishedArticleBlockKind
import com.artvenn.model.PublishedArticleCollectionDetail
import com.artvenn.model.PublishedArticleDetail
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

    // One recently visited text and one collection heading. Never hand cached references,
    // viewer URLs, images, discussion state or navigation to another layer.
    private class Display<T>(val reader: DiscussionReader, val revision: Long, val at: Long, val value: T)
    private var body: Display<PublishedArticleDetail>? = null
    private var collection: Display<PublishedArticleCollectionDetail>? = null
    private var selection: Display<PublishedArticleSummary>? = null
    private val denied = kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet())
    val refusals: kotlinx.coroutines.flow.StateFlow<Set<String>> get() = denied
    @Volatile private var stopPreviews = false

    fun allowed(id: String): Boolean = !stopPreviews && id !in denied.value


    private fun <T> Display<T>.valid(owner: DiscussionReader, version: Long): Boolean =
        reader == owner && owner.accountId == owner.confirmedAccountId && revision == version &&
            current(owner, version) && now() - at in 0L until DISPLAY_MS

    fun select(reader: DiscussionReader, revision: Long, item: PublishedArticleSummary) {
        if (allowed(item.id) && current(reader, revision)) {
            selection = Display(reader, revision, now(), item.copy(cover = null, managedCover = null))
        }
    }

    fun summary(reader: DiscussionReader, revision: Long, id: String): PublishedArticleSummary? {
        if (!allowed(id) || reader.accountId != reader.confirmedAccountId) return null
        selection?.takeIf { it.value.id == id && it.valid(reader, revision) }?.let { return it.value }
        return (peek(reader, revision, ArticlePresentation.NEWS)?.items?.firstOrNull { it.id == id }
            ?: peek(reader, revision, ArticlePresentation.ACADEMIC)?.items?.firstOrNull { it.id == id })
            ?.copy(cover = null, managedCover = null)
    }

    fun text(reader: DiscussionReader, revision: Long, id: String): PublishedArticleDetail? {
        if (!allowed(id)) return null
        val stored = body?.takeIf { it.value.id == id && it.valid(reader, revision) }?.value ?: return null
        val item = summary(reader, revision, id)
        return stored.takeIf { item == null || item.updatedAt == it.updatedAt }
    }

    fun collectionTitle(reader: DiscussionReader, revision: Long, id: String): PublishedArticleCollectionDetail? =
        collection?.takeIf { it.value.id == id && it.valid(reader, revision) }?.value

    fun remember(reader: DiscussionReader, revision: Long, detail: PublishedArticleCollectionDetail) {
        if (current(reader, revision) && reader.accountId == reader.confirmedAccountId) {
            denied.value = denied.value - detail.id
            collection = Display(reader, revision, now(), detail.copy(cover = null, members = emptyList()))
        }
    }

    fun remember(reader: DiscussionReader, revision: Long, detail: PublishedArticleDetail) {
        if (!current(reader, revision) || reader.accountId != reader.confirmedAccountId) return
        denied.value = denied.value - detail.id
        body = Display(reader, revision, now(), detail.copy(
            cover = null,
            managedCover = null,
            sections = detail.sections.map { it.copy(image = null, imageCaption = null) },
            citations = detail.citations.map { it.copy(url = null) },
            resolvedReferences = emptyMap(),
            document = detail.document?.let {
                it.copy(blocks = textBlocks(it.blocks), galleries = emptyMap(), references = emptyMap())
            },
        ))
    }

    private fun textBlocks(blocks: List<PublishedArticleBlock>): List<PublishedArticleBlock> =
        blocks.mapNotNull { block ->
            when (block.kind) {
                PublishedArticleBlockKind.MANAGED_IMAGE, PublishedArticleBlockKind.IMAGE_GALLERY,
                PublishedArticleBlockKind.CATALOG_REFERENCE, PublishedArticleBlockKind.UNKNOWN -> null
                else -> block.copy(
                    children = textBlocks(block.children),
                    content = block.content.map { it.copy(href = null) },
                    props = block.props.copy(refId = null, groupId = null, catalogId = null),
                )
            }
        }

    fun withdraw(reader: DiscussionReader, revision: Long, id: String) {
        if (!current(reader, revision)) return
        if (denied.value.size < 256) denied.value = denied.value + id else stopPreviews = true
        if (body?.value?.id == id) body = null
        if (collection?.value?.id == id) collection = null
        if (selection?.value?.id == id) selection = null
        for (slot in listOf(news, academic)) {
            if (slot.value?.window?.items?.any { it.id == id } == true) slot.value = null
        }
    }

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
            val blockedBefore = denied.value
            val window = ArticleWindow(request(slot, reader, revision, kind, 1))
            if (blockedBefore.isNotEmpty() && denied.value === blockedBefore) {
                denied.value = blockedBefore - window.items.map { it.id }.toSet()
            }
            if (selection?.value?.presentation == kind) selection = null
            val previous = body?.value
            if (previous?.presentation == kind && window.items.none { it.id == previous.id && it.updatedAt == previous.updatedAt }) {
                body = null
            }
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
                if (current(reader, revision)) {
                    slot.value = null
                    selection = null
                    body = null
                }
            }
            throw error
        }
    }

    private companion object {
        const val FRESH_MS = 30_000L
        const val DISPLAY_MS = 90_000L
    }
}
