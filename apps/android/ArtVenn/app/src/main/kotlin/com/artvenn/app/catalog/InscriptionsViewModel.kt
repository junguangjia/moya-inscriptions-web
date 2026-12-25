package com.artvenn.app.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.ListSources
import com.artvenn.reading.InscriptionList
import com.artvenn.reading.InscriptionListState
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.ScopedDiscoverApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 碑刻 (M17, M18, M20, M28, M33): drives [InscriptionList] for the panel. The list starts when the
 * panel first becomes active: the stored first page renders first, then page 1 is requested
 * and refreshes it under A1 ruling 6. Each successful first page is stored for the next start.
 * When the panel becomes active again with cards on screen, the cards are re-read (M17).
 * [scope] replaces `viewModelScope` in tests.
 */
class InscriptionsViewModel(
    private val sources: ListSources,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    @Volatile
    private var untouchedAtTop = true
    private var started = false
    private var active = false
    private var validation: Job? = null

    /** A re-read was cut short by the app's stop: the next start resumes it. */
    private var revalidationDue = false
    private var visibleKeys: Set<String> = emptySet()

    internal fun reportVisibleKeys(keys: Set<String>) {
        if (active && keys.isNotEmpty()) visibleKeys = keys
    }

    // A first page (no sequence, from the start) that arrives is stored, off the main thread.
    private val storing = ScopedDiscoverApi { query ->
        sources.discover.discover(query).also { page ->
            // An unchanged cursor must not keep requesting the same page near the bottom.
            if (page.hasMore && page.nextAfter <= query.after) throw ReadingRequestException(ReadingFailure.INVALID_RESPONSE)
            if (query.sequence == null && query.after == 0L) work.launch { sources.storeInscriptions(page) }
        }
    }

    private val list = InscriptionList(work, storing, sources.cards) { untouchedAtTop }

    val state: StateFlow<InscriptionListState> get() = list.state

    /**
     * The panel's activity: selected feed of the visible 首页 with no layer above. The first
     * activation starts the list; a later one loads the first page if it is still due, or
     * re-reads the cards on screen. A [resumed] start only follows the app's stop: it re-reads only
     * what that stop cut short. Returns the started work, if any.
     */
    fun setActive(value: Boolean, resumed: Boolean = false): Job? {
        if (value == active) return null
        active = value
        if (!value) {
            if (validation?.isActive == true) revalidationDue = true
            validation?.cancel()
            validation = null
            list.cancelRevalidation()
            return null
        }
        if (!started) {
            started = true
            return work.launch {
                sources.storedInscriptions()?.let(list::restore)
                list.loadInitial()?.join()
            }
        }
        val due = revalidationDue
        revalidationDue = false
        if (list.state.value.firstLoadDue) return list.loadInitial()
        if (resumed && !due) return null
        return work.launch {
            // An overlapping page wins. Re-check retained rows once it has landed.
            while (active) {
                state.first { !it.loading }
                if (!active) return@launch
                val read = list.revalidate(visibleKeys) ?: return@launch
                read.join()
                if (!read.isCancelled) return@launch
            }
        }.also { validation = it }
    }

    /** Only start a new sequence after startup has settled. An append or refresh owns its turn. */
    fun refresh(): Job? = if (active && !state.value.firstLoadDue) list.load(reset = true) else null

    /** The near-end trigger (M20). */
    fun loadMore(): Job? = if (active) list.loadMore() else null

    /** 重试 (or 重新加载内容（顺序将更新） after a refusal): the failed load again, never automatic. */
    fun retry(): Job? = list.retry()

    /** Whether the reader has left the list untouched at its top (ruling 6). */
    fun reportPosition(untouchedAtTop: Boolean) {
        this.untouchedAtTop = untouchedAtTop
    }
}
