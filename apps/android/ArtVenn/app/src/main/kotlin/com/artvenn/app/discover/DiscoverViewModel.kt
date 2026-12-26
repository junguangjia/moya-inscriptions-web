package com.artvenn.app.discover

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.DiscoverSources
import com.artvenn.app.data.ReaderSnapshotStore
import com.artvenn.app.discussion.FeedColophonVisitStore
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoverInterestOption
import com.artvenn.model.InterestDimension
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DiscoverCursor
import com.artvenn.reading.DiscoverEntry
import com.artvenn.reading.DiscoverFeed
import com.artvenn.reading.DiscoverFeedState
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.DiscoverQueueSession
import com.artvenn.reading.DiscoverRow
import com.artvenn.reading.DiscoverSnapshot
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.InterestCardRules
import com.artvenn.reading.InterestChoices
import com.artvenn.reading.InterestDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlin.coroutines.cancellation.CancellationException

/** The interest card's options in groups (类别, 书体, 时代) and its draft. */
@Immutable
data class InterestCardState(
    val groups: List<Pair<InterestDimension, List<DiscoverInterestOption>>>,
    val draft: InterestDraft,
)

/**
 * The immutable state of the 发现 panel: the feed, the layout the panel uses (书法模式 posts or
 * 正常模式 cards), the interest card when it is shown, and whether the stored cards were restored
 * (the first frame that may report fully drawn).
 */
@Immutable
data class DiscoverUiState(
    val feed: DiscoverFeedState = DiscoverFeedState(),
    val layout: FeedLayout = FeedLayout.DEFAULT,
    val interestCard: InterestCardState? = null,
    val restored: Boolean = false,
) {
    /** The rows of the feed: the cards, with the interest card after the sixth when it is shown. */
    val rows: List<DiscoverRow<DiscoverEntry>> get() = InterestCardRules.rows(feed.entries, interestCard != null)
}

/** What the 发现 panel asks of its ViewModel; tests supply their own. */
interface DiscoverIntents {
    fun loadMore() {}

    fun retry() {}

    fun refresh() {}

    /** Ordinals of cards that newly count as passed while 发现 is active and visible. */
    fun reportPassed(ordinals: List<Long>, cursor: DiscoverCursor?) {}

    /** Whether the reader has left the list untouched at its top (A1 ruling 6). */
    fun reportPosition(untouchedAtTop: Boolean) {}

    /** The reader's view has come within two cards of the interest card's position. */
    fun reportInterestPositionNear() {}

    fun toggleInterest(dimension: InterestDimension, value: String) {}

    fun completeInterests() {}

    fun skipInterests() {}
}

/**
 * 发现 (M01, M09, M11 to M17, M28, M33): drives [DiscoverFeed] with the device queue session, the
 * preferences and the stored cards.
 *
 * - On creation the stored cards that the stored passed state does not cover are restored (A1
 *   ruling 5), and [DiscoverUiState.restored] turns true.
 * - The first activation waits for the stored preferences, then loads the queue; the answer
 *   reconciles the restored cards by identity. A later activation loads if a first load is still
 *   due, else re-reads the cards on screen (M17).
 * - Every change of the list is stored, off the main thread, for the next cold start.
 * - The interest options are requested only once the card can be offered (M16) and the reader's
 *   view has come near its position, so launch sends only the queue request (M01, P5).
 * - B20: a queue read refused for the current account ([DiscoverSources.guestRestart]) restarts
 *   the feed as a new guest queue from its first page, whatever load failed (a first load
 *   without the account's record, or a continued list); the failure is never shown.
 *
 * [scope] replaces `viewModelScope` in tests.
 */
class DiscoverViewModel(
    private val sources: DiscoverSources,
    scope: CoroutineScope? = null,
) : ViewModel(), DiscoverIntents {
    private val work: CoroutineScope = scope ?: viewModelScope
    internal val colophonVisits = FeedColophonVisitStore()

    @Volatile
    private var untouchedAtTop = true
    // Returning from a viewer or resuming on a later slide must not restart page one.
    private var launchImageClaimed = false

    internal fun claimLaunchImage(): Boolean {
        if (launchImageClaimed) return false
        launchImageClaimed = true
        return true
    }

    private var started = false
    private var active = false

    /** A revalidation came due while the panel was not active (a Detail or a profile above it). */
    private var revalidationDue = false
    private var validation: Job? = null
    private var visibleKeys: Set<String> = emptySet()

    internal fun reportVisibleKeys(keys: Set<String>) {
        if (active && keys.isNotEmpty()) visibleKeys = keys
    }

    private val devicePreferences = MutableStateFlow(sources.latestPreferences)
    private val options = MutableStateFlow<List<DiscoverInterestOption>>(emptyList())
    private val draft = MutableStateFlow(InterestDraft(InterestChoices.EMPTY))
    private val everActive = MutableStateFlow(false)
    private val restored = MutableStateFlow(false)
    private val nearInterestPosition = MutableStateFlow(false)
    private var optionsJob: Job? = null

    private val discoverPreferences: DiscoverPreferences
        get() = devicePreferences.value?.discover ?: DiscoverPreferences.DEFAULT

    private val feed = DiscoverFeed(
        scope = work,
        session = DiscoverQueueSession(sources.progressStore, sources.queue),
        cards = sources.cards,
        preferences = { discoverPreferences },
        untouchedAtTop = { untouchedAtTop },
    )

    private val restoreJob: Job = work.launch {
        try {
            sources.storedSnapshot()?.let { feed.restore(it) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // An unreadable store shows no cached cards; the queue still loads.
        } finally {
            restored.value = true
        }
    }

    private val interest = combine(devicePreferences, everActive, options, draft) { preferences, everActive, options, draft ->
        val offered = preferences != null && InterestCardRules.offered(preferences.discover, everActive)
        Triple(offered, options, draft)
    }

    val state: StateFlow<DiscoverUiState> = combine(
        feed.state,
        devicePreferences,
        interest,
        restored,
        sources.guestRestart,
    ) { feed, preferences, interest, restored, guestRestart ->
        val (offered, options, draft) = interest
        DiscoverUiState(
            // The refused account's failure is not shown: the guest restart follows it at once.
            feed = if (guestRestart && feed.failure != null) feed.copy(loading = true, failure = null) else feed,
            layout = preferences?.effectiveFeedLayout ?: FeedLayout.DEFAULT,
            interestCard = if (InterestCardRules.shown(offered, options.size, feed.entries.size)) {
                InterestCardState(InterestCardRules.groups(options), draft)
            } else {
                null
            },
            restored = restored,
        )
    }.stateIn(
        work,
        SharingStarted.Eagerly,
        DiscoverUiState(layout = sources.latestPreferences?.effectiveFeedLayout ?: FeedLayout.DEFAULT),
    )

    init {
        work.launch { sources.preferences.collect { devicePreferences.value = it } }
        work.launch {
            combine(interest.map { it.first }, nearInterestPosition) { offered, near -> offered && near }
                .distinctUntilChanged()
                .collect { due ->
                    if (due && options.value.isEmpty() && optionsJob?.isActive != true) optionsJob = launchOptions()
                }
        }
        work.launch { storeChanges() }
        work.launch { restartAsGuest() }
        work.launch { revalidateWhenDue() }
        work.launch { sources.refusedWorks.collect { feed.remove(ContentTarget(ContentTargetType.WORK, it)) } }
    }

    override fun onCleared() {
        colophonVisits.close()
        super.onCleared()
    }

    /**
     * The panel's activity: selected feed of the visible 首页 with no layer above. Returns the
     * started work, if any. A [resumed] start only follows the app's stop: it re-reads the cards
     * only if a revalidation came due meanwhile (the Web never revalidates on focus alone).
     */
    fun setActive(value: Boolean, resumed: Boolean = false): Job? {
        if (value == active) return null
        active = value
        if (!value) {
            if (validation?.isActive == true) revalidationDue = true
            validation?.cancel()
            validation = null
            // The reader has its own job in the ViewModel scope, independent of the waiter.
            feed.cancelRevalidation()
            return null
        }
        everActive.value = true
        if (!started) {
            started = true
            return work.launch {
                restoreJob.join()
                // The first request carries the stored interests or the switch's state.
                devicePreferences.filterNotNull().first()
                feed.loadInitial()?.join()
                if (active && revalidationDue) validateVisibleCards()
            }
        }
        val due = revalidationDue
        revalidationDue = false
        if (feed.state.value.firstLoadDue) return feed.loadInitial()
        return if (resumed && !due) null else validateVisibleCards()
    }

    override fun loadMore() {
        if (active) feed.continueReading()
    }

    override fun retry() {
        feed.retry()
    }

    override fun refresh() {
        if (active && started && restored.value && devicePreferences.value != null) feed.refresh()
    }

    fun reportPassed(ordinals: List<Long>) = reportPassed(ordinals, feed.state.value.cursor)

    override fun reportPassed(ordinals: List<Long>, cursor: DiscoverCursor?) {
        if (active && cursor == feed.state.value.cursor) feed.reportPassed(ordinals)
    }

    override fun reportPosition(untouchedAtTop: Boolean) {
        this.untouchedAtTop = untouchedAtTop
    }

    override fun reportInterestPositionNear() {
        nearInterestPosition.value = true
    }

    override fun toggleInterest(dimension: InterestDimension, value: String) {
        draft.update { it.toggle(dimension, value) }
    }

    /** 完成: the draft becomes the interests and the card is dismissed; the next request carries them. */
    override fun completeInterests() {
        val current = draft.value
        if (!current.canComplete(onCard = true)) return
        applyDiscover(discoverPreferences.completed(current))
    }

    /** 跳过: the card is dismissed; the Settings editor stays available. */
    override fun skipInterests() {
        applyDiscover(discoverPreferences.skipped())
    }

    /** In memory at once (it rules if device storage refuses the write), then stored off the main thread. */
    private fun applyDiscover(next: DiscoverPreferences) {
        devicePreferences.update { (it ?: DevicePreferences()).copy(discover = next) }
        work.launch { sources.setDiscoverPreferences(next) }
    }

    private fun launchOptions(): Job = work.launch {
        options.value = try {
            sources.interestOptions()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // No options: the card is not shown (the Web retries only from Settings).
            emptyList()
        }
    }

    /**
     * Ruling 15: after a block, an unblock or an identity change (once no identity check runs),
     * the cards on screen are read again in batches of 12; a 404 removes a card and a failed batch
     * keeps them all. While a Detail or a profile is open (the panel is not active) it waits, and
     * the return to the panel revalidates (M17). The count when collection starts is not due.
     */
    private suspend fun revalidateWhenDue() {
        var seen: Long? = null
        sources.revalidations.collect { count ->
            val previous = seen
            seen = count
            if (previous == null || count == previous) return@collect
            if (active && started && !feed.state.value.firstLoadDue) validateVisibleCards() else revalidationDue = true
        }
    }

    /** A new page cancels old reads. Never lose an account or block change to pagination. */
    private fun validateVisibleCards(): Job {
        revalidationDue = false
        validation?.cancel()
        feed.cancelRevalidation()
        return work.launch {
            while (active) {
                feed.state.first { !it.loading }
                if (!active) break
                val read = feed.revalidate(visibleKeys) ?: return@launch
                read.join()
                if (!read.isCancelled) return@launch
            }
            revalidationDue = true
        }.also { validation = it }
    }

    /** Whether a revalidation waits for the panel to become active (tests read it). */
    internal val revalidationPending: Boolean get() = revalidationDue

    /**
     * B20: once a load failed because the current account was refused, a new guest queue replaces
     * the list (an explicit reset: no record, no passed state, the first page). The restart waits one
     * dispatch so the failed load has finished; a load the reader started meanwhile is the restart.
     */
    private suspend fun restartAsGuest() {
        combine(feed.state, sources.guestRestart) { feed, due -> due && feed.failure != null && !feed.loading }
            .distinctUntilChanged()
            .collect { due ->
                if (!due) return@collect
                yield()
                val current = feed.state.value
                if (current.failure != null && !current.loading) feed.restartRound()
                sources.guestRestartStarted()
            }
    }

    /**
     * Stores the list for the next cold start whenever it changes after the restore: the queue
     * and its latest delivered cards (the stored passed state filters them at the next start).
     */
    private suspend fun storeChanges() {
        restoreJob.join()
        var last: DiscoverSnapshot? = feed.state.value.snapshot()
        feed.state
            .map { it.snapshot() }
            .distinctUntilChanged()
            .conflate()
            .collect { snapshot ->
                if (snapshot == null || snapshot == last) return@collect
                last = snapshot
                sources.storeSnapshot(snapshot.copy(entries = snapshot.entries.takeLast(ReaderSnapshotStore.MAX_DISCOVER_ENTRIES)))
            }
    }
}
