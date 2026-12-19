package com.artvenn.reading

import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.RankingVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.coroutines.cancellation.CancellationException

// The unfiltered 发现 feed (M11, M13, M14, M15, M17), ported from the
// `kind === "all"` logic of apps/web/features/authors/discovery-feed.tsx.

/** A card of 发现 with its queue ordinal and the ranking version that served it. */
@Serializable
public data class DiscoverEntry(
    public val card: ContentCard,
    public val ordinal: Long,
    public val rankingVersion: RankingVersion,
    @Transient public val round: Long = 0,
    @Transient internal val anchorKey: String? = null,
) {
    /** A card can legitimately reappear once the server's unseen set is exhausted. */
    public val key: String get() = anchorKey ?: if (round == 0L) card.target.identityKey else "$round:${card.target.identityKey}"
}

/** The 发现 cards a device stores (M28): the delivered cards of [queue]. */
@Serializable
public data class DiscoverSnapshot(
    public val queue: String,
    public val entries: List<DiscoverEntry>,
)

/** The shown list's queue, the highest ordinal it holds and whether the Backend has more. */
public data class DiscoverCursor(
    public val queue: String,
    public val nextAfter: Long,
    public val hasMore: Boolean,
    public val round: Long = 0,
)

/**
 * A failed load. [restart] is true after a refusal (409): the error offers
 * 重新加载内容（顺序将更新）, which starts a new queue; otherwise it offers 重试.
 */
public data class DiscoverFailure(public val kind: ReadingFailure) {
    public val restart: Boolean get() = kind == ReadingFailure.CONFLICT
}

/** The immutable state of 发现. */
public data class DiscoverFeedState(
    public val entries: List<DiscoverEntry> = emptyList(),
    public val cursor: DiscoverCursor? = null,
    public val start: DiscoverListStart? = null,
    public val loading: Boolean = false,
    public val failure: DiscoverFailure? = null,
    public val ended: Boolean = false,
    public val allPassed: Boolean = false,
    public val refreshing: Boolean = false,
    public val refreshFailed: Boolean = false,
    /** Only an accepted replacement starts a new scroll position, never ordinary continuation. */
    public val resetCount: Long = 0,
) {
    /** 没有符合条件的内容: a loaded list without cards. */
    public val empty: Boolean get() = !loading && failure == null && cursor != null && entries.isEmpty()

    /** Whether reaching the end of the list should load the next page. */
    public val canLoadMore: Boolean get() = cursor?.hasMore == true && !loading && failure == null

    /** No cycling through an empty response or endlessly repeating a single card. */
    public val canContinue: Boolean
        get() {
            val active = cursor ?: return false
            if (loading || failure != null) return false
            if (active.hasMore) return true
            if (entries.lastOrNull()?.round != active.round) return false
            // A resumed queue can have one card left even when the collection is large.
            val resumed = start?.let { it.after > 0 || it.passed.isNotEmpty() } == true
            return resumed || (entries.size > 1 && (!ended || entries.count { it.round == active.round } > 1))
        }

    /** Whether the first load is due once 发现 is active. */
    public val firstLoadDue: Boolean get() = cursor == null && !loading && failure == null

    /** What the device may store for the next cold start, or null before a list exists. */
    public fun snapshot(): DiscoverSnapshot? = start?.let {
        val round = cursor?.round ?: 0L
        // Older rounds stay scrollable but cannot resume under a new queue's token.
        val current = if (round == 0L) entries else entries.takeLastWhile { row -> row.round == round }
            .map { row -> row.copy(round = 0, anchorKey = null) }
        DiscoverSnapshot(it.queue, current)
    }
}

/**
 * The 发现 feed. Commands launch in [scope] (the ViewModel scope) and return the
 * job, or null when ignored; the state is confined to that scope's dispatcher.
 * [untouchedAtTop] reports whether the reader has not touched the list and it
 * rests at its top (A1 ruling 6).
 */
public class DiscoverFeed(
    private val scope: CoroutineScope,
    private val session: DiscoverQueueSession,
    private val cards: ContentCardReader,
    private val preferences: () -> DiscoverPreferences,
    private val untouchedAtTop: () -> Boolean = { true },
) {
    private val mutableState = MutableStateFlow(DiscoverFeedState())
    public val state: StateFlow<DiscoverFeedState> = mutableState.asStateFlow()

    private var running: Request? = null
    private var refreshPending = false
    private var previousLeads = emptySet<String>()
    private var revalidation: Job? = null
    private var epoch = 0
    private enum class Request { PAGE, CONFIRM, REPLACE, REFRESH, NEXT_ROUND }
    private var failedLoad: Request? = null
    private var confirmedBoundary: String? = null
    private var pagesWithoutGrowth = 0

    /** Pass reports apply one at a time, in the order they arrive. */
    private val passes = Mutex()

    /**
     * A1 ruling 5: before the first load, show the stored cards of the stored
     * queue that its passed state does not cover, in ordinal order. Ignored when
     * the snapshot belongs to another queue or a list is already shown.
     */
    public suspend fun restore(snapshot: DiscoverSnapshot) {
        val stored = session.storedProgress() ?: return
        if (stored.queue != snapshot.queue) return
        val current = mutableState.value
        if (current.cursor != null || current.loading || current.entries.isNotEmpty()) return
        val entries = snapshot.entries
            .filter { it.card.target.type != ContentTargetType.UNKNOWN && !stored.covers(it.ordinal) }
            .sortedBy { it.ordinal }
            .distinctBy { it.key }
        mutableState.value = current.copy(entries = entries, start = stored)
    }

    /** Load the first page when due. */
    public fun loadInitial(): Job? = if (mutableState.value.firstLoadDue) load() else null

    /** Near the end of the list: load the next page while the Backend has more. */
    public fun loadMore(): Job? = if (mutableState.value.canLoadMore) load() else null

    /** The error's button: 重试 repeats the failed load, 重新加载内容（顺序将更新） starts a new queue. */
    public fun retry(): Job? {
        val failure = mutableState.value.failure ?: return null
        return request(if (failure.restart) Request.REPLACE else failedLoad ?: Request.PAGE)
    }

    /** Replace the list on an account reset. */
    public fun restartRound(): Job? = request(Request.REPLACE)

    /** Pull and Home reselect share one refresh, even when they overlap automatic paging. */
    public fun refresh(): Job? {
        if (running == Request.PAGE || running == Request.NEXT_ROUND || running == Request.CONFIRM) {
            if (state.value.entries.isNotEmpty()) refreshPending = true
            return null
        }
        return request(Request.REFRESH)
    }

    /** On approach, continue paging or append the next ranked batch to this list. */
    public fun continueReading(): Job? {
        val current = state.value
        if (!current.canContinue) return null
        return request(if (current.canLoadMore) Request.PAGE else Request.NEXT_ROUND)
    }

    /**
     * Report cards that count as passed (from [DiscoverPassedRule]) while 发现 is
     * active and visible. Once every shown card is passed and the Backend has no
     * more, exactly one confirming request is sent per boundary.
     */
    public fun reportPassed(ordinals: Collection<Long>): Job? {
        val current = state.value
        if (ordinals.isEmpty()) return null
        return scope.launch { applyPasses(ordinals, current) }
    }

    /** A work the reader may no longer see leaves the window at once, without reading any card. */
    public fun remove(target: ContentTarget) {
        mutableState.update { state -> state.copy(entries = state.entries.filterNot { it.card.target == target }) }
    }

    /** Stop only card checks. The queue and any page already requested keep their state. */
    public fun cancelRevalidation() {
        epoch++
        revalidation?.cancel()
        revalidation = null
    }

    /**
     * Re-read the shown cards (M17) when 发现 becomes active again. A card that no
     * longer exists is removed; any other failure removes nothing. A page load
     * started meanwhile discards the run.
     */
    public fun revalidate(visibleKeys: Set<String> = emptySet()): Job? {
        val current = mutableState.value
        if (current.loading || current.entries.isEmpty()) return null
        cancelRevalidation()
        val run = epoch
        return scope.launch {
            // One card may appear in several rounds. Resolve viewport row keys to targets
            // before deduplicating requests, without ever reordering the displayed rows.
            val visible = current.entries.filter { it.key in visibleKeys }.mapTo(mutableSetOf()) { it.card.target.identityKey }
            val distinct = current.entries.map { it.card }.distinctBy { it.target }
            CardRevalidation.readVisibleFirst(distinct, visible, cards, { epoch == run }) { result ->
                mutableState.update { state ->
                    state.copy(entries = CardRevalidation.apply(state.entries, result, { it.card.target.identityKey }) { entry, card ->
                        entry.copy(card = card)
                    })
                }
            }
        }.also { revalidation = it }
    }

    /** `load(reset, confirmation)`: single flight; ignored while a load runs. */
    public fun load(reset: Boolean = false, confirmation: Boolean = false): Job? =
        request(if (reset) Request.REPLACE else if (confirmation) Request.CONFIRM else Request.PAGE)

    private fun request(kind: Request): Job? {
        if (running != null) return null
        running = kind
        cancelRevalidation()
        mutableState.update { it.copy(loading = true, failure = null, refreshing = kind == Request.REFRESH, refreshFailed = false) }
        return scope.launch {
            val unknown = try {
                runLoad(kind)
            } catch (cancelled: CancellationException) {
                refreshPending = false
                throw cancelled
            } finally {
                running = null
            }
            if (refreshPending) {
                refreshPending = false
                // A refused session has its own identity recovery path.
                if (state.value.failure?.restart != true) {
                    request(Request.REFRESH)
                    return@launch
                }
            }
            // Cards of an unfamiliar target type are not shown; they count as passed.
            if (unknown.isNotEmpty()) applyPasses(unknown)
        }
    }

    /** One load; returns the ordinals of omitted cards with an unfamiliar target type. */
    private suspend fun runLoad(kind: Request): List<Long> {
        val current = mutableState.value
        val reset = kind == Request.REFRESH || kind == Request.REPLACE || kind == Request.NEXT_ROUND
        val confirmation = kind == Request.CONFIRM
        val result = try {
            session.load(
                cursor = current.cursor?.let { DiscoverCursorRef(it.queue, it.nextAfter) },
                start = current.start,
                reset = reset,
                preferences = preferences(),
            )
        } catch (cancelled: CancellationException) {
            mutableState.update { it.copy(loading = false, refreshing = false) }
            throw cancelled
        } catch (error: Exception) {
            fail(kind, error.readingFailure())
            return emptyList()
        }
        val page = result.page
        val prior = current.cursor
        val round = when {
            kind == Request.NEXT_ROUND -> (prior?.round ?: 0L) + 1
            result.replace -> 0L
            else -> prior?.round ?: 0L
        }
        val fresh = entriesOf(page, round)
        val entries = when {
            kind == Request.NEXT_ROUND -> {
                val batch = fresh.distinctBy { it.key }
                val last = current.entries.lastOrNull()
                if (last != null && batch.firstOrNull()?.card?.target == last.card.target) {
                    // Coalesce the seam without changing either the visible row's key or server order.
                    current.entries.dropLast(1) + batch.first().copy(anchorKey = last.key) + batch.drop(1)
                } else current.entries + batch
            }
            !result.replace -> {
                val active = current.entries.takeLastWhile { it.round == round }
                val updated = ListReconciliation.append(active, fresh, { it.card.target.identityKey }, refreshExisting = true)
                val anchor = active.firstOrNull()?.anchorKey
                val batch = if (anchor == null || updated.isEmpty()) updated
                    else listOf(updated.first().copy(anchorKey = anchor)) + updated.drop(1)
                current.entries.dropLast(active.size) + batch
            }
            reset || current.entries.isEmpty() || untouchedAtTop() -> fresh.distinctBy { it.key }
            else -> {
                // Cards of the same queue beyond this page are not judged yet: the
                // next page delivers them again and refreshes them in place.
                val sameQueue = current.start?.queue == result.start.queue
                val coveredThrough = page.ordinals.lastOrNull()?.takeIf { page.hasMore && sameQueue }
                ListReconciliation.byIdentity(current.entries, fresh, { it.key }) { entry ->
                    coveredThrough != null && entry.ordinal > coveredThrough
                }
            }
        }
        val nextAfter = page.ordinals.lastOrNull()
            ?: if (result.replace) result.start.after else current.cursor?.nextAfter ?: result.start.after
        if (page.hasMore && nextAfter <= (if (result.replace) result.start.after else prior?.nextAfter ?: 0L)) {
            fail(kind, ReadingFailure.INVALID_RESPONSE)
            return emptyList()
        }
        val grew = if (result.replace && kind != Request.NEXT_ROUND) entries.isNotEmpty() else entries.size > current.entries.size
        // A server returning only hidden/duplicate types may advance ordinals without showing
        // anything. Allow one look-through page, then wait for an explicit retry.
        val confirmedCached = !grew && !result.replace && fresh.any { card ->
            current.entries.any { shown ->
                shown.round == round && shown.ordinal == card.ordinal && shown.card.target == card.card.target
            }
        }
        pagesWithoutGrowth = if (grew || confirmedCached || !page.hasMore) 0 else pagesWithoutGrowth + 1
        if (pagesWithoutGrowth > 1) {
            pagesWithoutGrowth = 0
            fail(kind, ReadingFailure.INVALID_RESPONSE)
            return emptyList()
        }
        failedLoad = null
        if (kind == Request.REPLACE) previousLeads = emptySet()
        // A card removed while this page was loading (a withdrawal or refusal) stays removed.
        val latest = mutableState.value.entries.mapTo(HashSet()) { it.card.target }
        val removed = current.entries.mapNotNullTo(HashSet()) { entry -> entry.card.target.takeUnless { it in latest } }
        val merged = if (kind == Request.REFRESH) freshLeads(current.entries, entries) else entries
        val displayed = if (removed.isEmpty()) merged else merged.filterNot { it.card.target in removed }
        mutableState.value = DiscoverFeedState(
            resetCount = if (kind == Request.REFRESH || kind == Request.REPLACE) current.resetCount + 1 else current.resetCount,
            entries = displayed.takeLast(WINDOW),
            cursor = DiscoverCursor(page.queue, nextAfter, page.hasMore, round),
            start = result.start,
            loading = false,
            failure = null,
            ended = (confirmation && !result.replace && !page.hasMore && page.items.isEmpty()) ||
                (kind == Request.NEXT_ROUND && !grew && !page.hasMore),
            allPassed = false,
        )
        return page.items.indices
            .filter { page.items[it].target.type == ContentTargetType.UNKNOWN }
            .mapNotNull { page.ordinals.getOrNull(it) }
    }

    /**
     * Saves [ordinals] as passed, then judges the list as it is after the save. Saving suspends
     * (device storage), so the list may have changed meanwhile: [allPassed] is computed from the
     * latest state and the cumulative stored progress, never from the state the report saw, so a
     * report that overlaps another still leads to the confirmation once every card is passed.
     * Reports are serialized so each judgment sees the progress of every earlier report.
     */
    private suspend fun applyPasses(ordinals: Collection<Long>, previous: DiscoverFeedState = state.value) = passes.withLock {
        val active = state.value
        if (active.start != previous.start || active.cursor?.round != previous.cursor?.round) return@withLock
        val queue = previous.start?.queue ?: return@withLock
        val stored = session.savePassed(queue, ordinals) ?: return@withLock
        if (stored.queue != queue) return@withLock
        // No suspension from here on: the read and the write below are one step on the scope's dispatcher.
        val latest = mutableState.value
        if (latest.start?.queue != queue || previous.cursor?.round != latest.cursor?.round) return@withLock
        val round = latest.cursor?.round ?: 0L
        val allPassed = latest.entries.lastOrNull()?.round == round &&
            latest.entries.all { it.round != round || stored.covers(it.ordinal) }
        if (latest.allPassed != allPassed) mutableState.value = latest.copy(allPassed = allPassed)
        confirmIfDue()
    }

    /**
     * A new queue can return the same featured works first. Only for an explicit refresh,
     * defer the last two leading groups, keeping server order within each group. Move whole
     * entries, so progress uses the original ordinals and paging still uses the server cursor.
     */
    private fun freshLeads(shown: List<DiscoverEntry>, fresh: List<DiscoverEntry>): List<DiscoverEntry> {
        val count = (fresh.size / 2).coerceIn(1, 4)
        val current = shown.take(count).mapTo(mutableSetOf()) { it.card.target.identityKey }
        val ordered = fresh.sortedBy {
            when (it.card.target.identityKey) {
                in current -> 2
                in previousLeads -> 1
                else -> 0
            }
        }
        previousLeads = current
        return ordered
    }

    private fun confirmIfDue() {
        val state = mutableState.value
        val cursor = state.cursor ?: return
        if (!state.allPassed || state.loading || state.failure != null || cursor.hasMore || state.ended) return
        val boundary = cursor.queue + ":" + cursor.nextAfter
        if (confirmedBoundary == boundary) return
        confirmedBoundary = boundary
        load(reset = false, confirmation = true)
    }

    private fun fail(kind: Request, failure: ReadingFailure) {
        failedLoad = kind
        mutableState.update {
            it.copy(loading = false, refreshing = false, refreshFailed = kind == Request.REFRESH,
                failure = DiscoverFailure(failure))
        }
    }

    private companion object {
        // Twenty pages of scrollback, bounded to the existing on-device snapshot size.
        const val WINDOW = 240
    }

    private fun entriesOf(page: DiscoverQueuePage, round: Long): List<DiscoverEntry> =
        page.items.indices.mapNotNull { index ->
            val card = page.items[index]
            val ordinal = page.ordinals.getOrNull(index) ?: return@mapNotNull null
            if (card.target.type == ContentTargetType.UNKNOWN) null
            else DiscoverEntry(card, ordinal, page.rankingVersion, round)
        }
}
