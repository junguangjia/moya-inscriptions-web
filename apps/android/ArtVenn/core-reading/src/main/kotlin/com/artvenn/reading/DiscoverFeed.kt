package com.artvenn.reading

import com.artvenn.model.ContentCard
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
import kotlin.coroutines.cancellation.CancellationException

// The unfiltered 发现 feed (M11, M13, M14, M15, M17), ported from the
// `kind === "all"` logic of apps/web/features/authors/discovery-feed.tsx.

/** A card of 发现 with its queue ordinal and the ranking version that served it. */
@Serializable
public data class DiscoverEntry(
    public val card: ContentCard,
    public val ordinal: Long,
    public val rankingVersion: RankingVersion,
) {
    /** The stable list key. */
    public val key: String get() = card.target.identityKey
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
) {
    /** 没有符合条件的内容: a loaded list without cards. */
    public val empty: Boolean get() = !loading && failure == null && cursor != null && entries.isEmpty()

    /** Whether reaching the end of the list should load the next page. */
    public val canLoadMore: Boolean get() = cursor?.hasMore == true && !loading && failure == null

    /** Whether the first load is due once 发现 is active. */
    public val firstLoadDue: Boolean get() = cursor == null && !loading && failure == null

    /** What the device may store for the next cold start, or null before a list exists. */
    public fun snapshot(): DiscoverSnapshot? = start?.let { DiscoverSnapshot(it.queue, entries) }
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

    private var loadRunning = false
    private var revalidation: Job? = null
    private var epoch = 0
    private var failedLoad: Pair<Boolean, Boolean>? = null
    private var confirmedBoundary: String? = null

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
        val (reset, confirmation) = failedLoad ?: (false to false)
        return load(reset = failure.restart || reset, confirmation = !failure.restart && confirmation)
    }

    /** 再看一轮: a new queue replaces the list. */
    public fun restartRound(): Job? = load(reset = true)

    /**
     * Report cards that count as passed (from [DiscoverPassedRule]) while 发现 is
     * active and visible. Once every shown card is passed and the Backend has no
     * more, exactly one confirming request is sent per boundary.
     */
    public fun reportPassed(ordinals: Collection<Long>): Job? =
        if (ordinals.isEmpty()) null else scope.launch { applyPasses(ordinals) }

    /**
     * Re-read the shown cards (M17) when 发现 becomes active again. A card that no
     * longer exists is removed; any other failure removes nothing. A page load
     * started meanwhile discards the run.
     */
    public fun revalidate(): Job? {
        val current = mutableState.value
        if (current.loading || current.entries.isEmpty()) return null
        revalidation?.cancel()
        val run = epoch
        return scope.launch {
            val result = CardRevalidation.read(current.entries.map { it.card }, cards) { epoch == run }
                ?: return@launch
            if (epoch != run) return@launch
            mutableState.update { state ->
                state.copy(entries = CardRevalidation.apply(state.entries, result, { it.key }) { entry, card -> entry.copy(card = card) })
            }
        }.also { revalidation = it }
    }

    /** `load(reset, confirmation)`: single flight; ignored while a load runs. */
    public fun load(reset: Boolean = false, confirmation: Boolean = false): Job? {
        if (loadRunning) return null
        loadRunning = true
        epoch++
        revalidation?.cancel()
        mutableState.update { it.copy(loading = true, failure = null) }
        return scope.launch {
            val unknown = try {
                runLoad(reset, confirmation)
            } finally {
                loadRunning = false
            }
            // Cards of an unfamiliar target type are not shown; they count as passed.
            if (unknown.isNotEmpty()) applyPasses(unknown)
        }
    }

    /** One load; returns the ordinals of omitted cards with an unfamiliar target type. */
    private suspend fun runLoad(reset: Boolean, confirmation: Boolean): List<Long> {
        val current = mutableState.value
        val result = try {
            session.load(
                cursor = current.cursor?.let { DiscoverCursorRef(it.queue, it.nextAfter) },
                start = current.start,
                reset = reset,
                preferences = preferences(),
            )
        } catch (cancelled: CancellationException) {
            mutableState.update { it.copy(loading = false) }
            throw cancelled
        } catch (error: Exception) {
            failedLoad = reset to confirmation
            mutableState.update { it.copy(loading = false, failure = DiscoverFailure(error.readingFailure())) }
            return emptyList()
        }
        val page = result.page
        val fresh = entriesOf(page)
        val entries = when {
            !result.replace -> ListReconciliation.append(current.entries, fresh, { it.key }, refreshExisting = true)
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
        failedLoad = null
        mutableState.value = DiscoverFeedState(
            entries = entries,
            cursor = DiscoverCursor(page.queue, nextAfter, page.hasMore),
            start = result.start,
            loading = false,
            failure = null,
            ended = confirmation && !result.replace && !page.hasMore && page.items.isEmpty(),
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
    private suspend fun applyPasses(ordinals: Collection<Long>) = passes.withLock {
        val queue = mutableState.value.start?.queue ?: return@withLock
        val stored = session.savePassed(queue, ordinals) ?: return@withLock
        if (stored.queue != queue) return@withLock
        // No suspension from here on: the read and the write below are one step on the scope's dispatcher.
        val latest = mutableState.value
        if (latest.start?.queue != queue) return@withLock
        val allPassed = latest.entries.isNotEmpty() && latest.entries.all { stored.covers(it.ordinal) }
        if (latest.allPassed != allPassed) mutableState.value = latest.copy(allPassed = allPassed)
        confirmIfDue()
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

    private fun entriesOf(page: DiscoverQueuePage): List<DiscoverEntry> =
        page.items.indices.mapNotNull { index ->
            val card = page.items[index]
            val ordinal = page.ordinals.getOrNull(index) ?: return@mapNotNull null
            if (card.target.type == ContentTargetType.UNKNOWN) null
            else DiscoverEntry(card, ordinal, page.rankingVersion)
        }
}
