package com.artvenn.app.data

import com.artvenn.model.CardMedia
import com.artvenn.model.CardRendition
import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogKind
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.UserWork
import com.artvenn.reading.WorkCards
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus

/**
 * The works received in this process (apps/web/features/authors/work-snapshots.ts, for the one
 * reader identity of A2a): a work post's full-text read and a work Detail's read record the work,
 * so the next Detail of it opens at once from it (provisionally, until its own read answers). A
 * Detail read that answers 401, 403 or 404 forgets it. At most [CAPACITY] works are kept, the
 * least recently recorded first out. Memory only; thread-safe.
 */
class KnownWorks(
    private val reader: () -> IdentityState? = { null },
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    internal data class Ticket(val account: String?, val revision: Long, val check: Long, val generation: Long)
    private class Hit(val owner: Ticket, val time: Long, val card: ContentCard)
    private val cards = LinkedHashMap<ContentTarget, Hit>()
    private var generation = 0L
    private var resetAt = 0L
    private val withdrawn = LinkedHashMap<ContentTarget, Long>()

    @Synchronized
    internal fun begin(): Ticket? {
        val state = reader()
        if (state != null && state.status != IdentityStatus.GUEST && state.confirmedAccountId == null) return null
        return Ticket(state?.accountId, state?.revision ?: 0, state?.sequence ?: 0, generation)
    }

    @Synchronized
    internal fun card(target: ContentTarget): ContentCard? {
        val hit = cards[target] ?: return null
        val current = begin() ?: return null
        return hit.card.takeIf {
            hit.owner.copy(generation = generation) == current && elapsed() - hit.time in 0L until DISPLAY_MS
        }
    }

    @Synchronized
    internal fun current(ticket: Ticket, target: ContentTarget): Boolean =
        ticket.copy(generation = generation) == begin() &&
            ticket.generation >= (withdrawn[target] ?: resetAt) && target.type != ContentTargetType.UNKNOWN

    @Synchronized
    internal fun remember(ticket: Ticket?, card: ContentCard) {
        if (ticket == null || !current(ticket, card.target)) return
        cards.remove(card.target)
        cards[card.target] = Hit(ticket, elapsed(), card)
        if (cards.size > CAPACITY) cards.remove(cards.keys.first())
    }

    @Synchronized
    internal fun withdraw(target: ContentTarget) {
        cards.remove(target)
        if (target.type == ContentTargetType.WORK) works.remove(target.id)
        withdrawn[target] = ++generation
        if (withdrawn.size > CAPACITY) {
            // Rotate the whole generation instead of losing a tombstone for an older request.
            clear()
        }
    }

    internal fun remember(ticket: Ticket?, detail: CatalogDetail) {
        remember(ticket, publicCatalogCard(detail))
    }

    private val works = LinkedHashMap<String, UserWork>()

    @Synchronized
    fun get(workId: String): UserWork? = works[workId]

    @Synchronized
    fun record(work: UserWork) {
        // The author's revision can contain private edits even when a public revision exists.
        if (work.canEdit || !work.available || work.publiclyVisible == false ||
            (work.visibility != null && work.visibility != PublishingVisibility.PUBLIC)
        ) {
            forget(work.id)
            return
        }
        remember(begin(), WorkCards.card(work))
        works.remove(work.id)
        works[work.id] = work
        while (works.size > CAPACITY) works.remove(works.keys.first())
    }

    @Synchronized
    fun forget(workId: String) {
        withdraw(ContentTarget(ContentTargetType.WORK, workId))
    }

    /**
     * Forgets every work of [authorId] (a block, A2b B26: they no longer seed Detail or post
     * bodies); answers the forgotten work ids.
     */
    @Synchronized
    fun forgetAuthor(authorId: String): List<String> {
        val ids = works.values.filter { it.authorId == authorId }.map { it.id }
        ids.forEach(works::remove)
        cards.entries.removeAll { it.value.card.authorId == authorId }
        resetAt = ++generation
        withdrawn.clear()
        return ids
    }

    /** Forgets every work: a product access reload drops what this process held (N16). */
    @Synchronized
    fun clear() {
        works.clear()
        cards.clear()
        resetAt = ++generation
        withdrawn.clear()
    }

    companion object {
        private const val DISPLAY_MS = 24L * 60 * 60 * 1000

        /** The Web keeps 200 works. */
        const val CAPACITY: Int = 200
    }
}

internal fun publicCatalogCard(detail: CatalogDetail): ContentCard {
    val cover = detail.representativeMedia
    val media = cover?.let {
        CardMedia(it.id, it.src, it.width, it.height, it.placeholderColor,
            it.renditions?.map { item -> CardRendition(item.src, item.width, item.height, item.contentType) })
    }
    return ContentCard(
        ContentTarget(ContentTargetType.CATALOG, detail.id), detail.title, detail.aliases, null, null,
        if (detail.kind == CatalogKind.CALLIGRAPHY) ContentKind.CALLIGRAPHY else ContentKind.INSCRIPTION,
        media, excerpt = detail.summary, province = detail.province, periodLabel = detail.periodLabel,
        contributors = detail.contributors, scriptStyle = detail.scriptStyle,
    )
}
