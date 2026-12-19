package com.artvenn.app.detail

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.WorkDetailSources
import com.artvenn.model.ContentTargetType
import com.artvenn.model.UserWork
import com.artvenn.reading.DeviceHistory
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.WorkDetailFailure
import com.artvenn.reading.WorkDetailPresentation
import com.artvenn.reading.WorkDetailPresenter
import com.artvenn.reading.WorkDetailReading
import com.artvenn.reading.account.IdentityState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** What the work Detail layer shows (N05), mirroring the Web overlay's work states. */
@Immutable
sealed interface WorkDetailUiState {
    /** The stored copy is being read: the page color only, for at most that read (P3). */
    data object Opening : WorkDetailUiState

    /** Nothing kept and the read is on its way: the skeleton (正在加载资料). */
    data object Loading : WorkDetailUiState

    /** The work: provisional while shown from a kept copy, then from its own read. */
    data class Loaded(
        val detail: WorkDetailPresentation,
        internal val ownerRevision: Long? = null,
        internal val refreshing: Boolean = detail.provisional,
    ) : WorkDetailUiState

    /** 未找到这项资料, or 暂时无法加载资料 with 重试 (the Web offers no retry; M33 and N05 do). */
    data class Failed(val failure: WorkDetailFailure) : WorkDetailUiState {
        val retryable: Boolean get() = failure != WorkDetailFailure.NOT_FOUND
    }
}

internal fun WorkDetailUiState.forReader(reader: IdentityState?): WorkDetailUiState =
    if (this is WorkDetailUiState.Loaded && ownerRevision != null &&
        reader?.let { it.accountId == detail.authorId && it.revision == ownerRevision } != true
    ) WorkDetailUiState.Failed(WorkDetailFailure.NOT_FOUND) else this

/**
 * The Detail of one published work (`loadWorkDetail` with the overlay's seed rules). A work
 * received in this process opens at once; otherwise the stored copy is read, and the work shows
 * from it at once (both provisional, N05). Every open then reads the work once: a valid answer
 * replaces what is shown, is kept in memory and on the device, and records the work in the device
 * history once if it is available (N12; a refused write is not marked recorded and
 * [onHistoryRefused] shows 浏览记录无法保存在本机, as the Web's work-detail.tsx). A failure that means the reader may not read the work
 * (401, 403, 404) forgets every kept copy and replaces what is shown (未找到这项资料 for 404,
 * 暂时无法加载资料 otherwise); any other failure (5xx, no answer, an invalid payload, a 200 for
 * another work) keeps a shown copy, still provisional, and otherwise shows 暂时无法加载资料.
 * Nothing retries automatically: [retry] reads once more per tap from the unavailable state. An id
 * that cannot name a work is not found without a request. A public 404 can open the author's own
 * revision for the current account only. That response is never stored or added to history.
 * [scope] replaces `viewModelScope` in tests.
 */
class WorkDetailViewModel(
    private val workId: String,
    private val sources: WorkDetailSources,
    scope: CoroutineScope? = null,
    private val onHistoryRefused: () -> Unit = {},
    private val preferOwner: Boolean = false,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    internal val identity = sources.identity
    private val known: UserWork? = if (WorkDetailReading.isValidId(workId) && !preferOwner) {
        sources.known(workId)?.takeIf { !it.canEdit && WorkDetailReading.answers(workId, it) }
    } else null

    private val mutableState = MutableStateFlow<WorkDetailUiState>(
        known?.let { WorkDetailUiState.Loaded(WorkDetailPresenter.present(it, provisional = true)) } ?: WorkDetailUiState.Opening,
    )
    val state: StateFlow<WorkDetailUiState> = mutableState.asStateFlow()

    /** The composition: 书法模式 shows the Calligraphy Detail, 正常模式 the Hero composition. */
    val layout: StateFlow<FeedLayout> = sources.feedLayout
        .stateIn(work, SharingStarted.Eagerly, sources.currentFeedLayout ?: FeedLayout.DEFAULT)

    private var loading: Job? = null
    private var recorded = false

    init {
        identity?.let { identities ->
            work.launch {
                identities.collect { mutableState.update { it.forReader(identities.value) } }
            }
            work.launch {
                sources.workChanges.collect { change ->
                    val reader = identities.value
                    if (change.workId == workId && change.accountId == reader.accountId && change.accountRevision == reader.revision) {
                        val current = mutableState.value as? WorkDetailUiState.Loaded
                        val showingOwner = current?.ownerRevision == reader.revision
                        loading?.cancel()
                        mutableState.value = WorkDetailUiState.Loading
                        loading = work.launch { if (showingOwner) loadOwner() else load(seeded = false) }
                    }
                }
            }
        }
        loading = work.launch { load(seeded = known != null) }
    }

    /**
     * 重试: from the unavailable state, read the work once more, with the skeleton meanwhile. A
     * tap while that read runs, or from any other state, does nothing.
     */
    fun retry() {
        val current = mutableState.value
        if (current !is WorkDetailUiState.Failed || !current.retryable || loading?.isActive == true) return
        mutableState.value = WorkDetailUiState.Loading
        loading = work.launch { load(seeded = false) }
    }

    private suspend fun load(seeded: Boolean) {
        if (!WorkDetailReading.isValidId(workId)) {
            mutableState.value = WorkDetailUiState.Failed(WorkDetailFailure.NOT_FOUND)
            return
        }
        if (preferOwner) {
            loadOwner()
            return
        }
        var shown = seeded
        if (!seeded && mutableState.value !is WorkDetailUiState.Loading) {
            val stored = sources.stored(workId)?.takeIf { !it.canEdit && WorkDetailReading.answers(workId, it) }
            shown = stored != null
            mutableState.value = if (stored != null) {
                WorkDetailUiState.Loaded(WorkDetailPresenter.present(stored, provisional = true))
            } else {
                WorkDetailUiState.Loading
            }
        }
        val fresh: UserWork = try {
            sources.read(workId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val request = error as? ReadingRequestException
            val failure = request?.failure ?: ReadingFailure.UNEXPECTED
            if (failure == ReadingFailure.NOT_FOUND) loadOwner()
            else settle(shown, WorkDetailReading.failureOf(failure), WorkDetailReading.forgetsCached(failure, request?.status))
            return
        }
        if (fresh.canEdit || !WorkDetailReading.answers(workId, fresh)) {
            settle(shown, WorkDetailFailure.UNAVAILABLE, forgets = false)
            return
        }
        currentCoroutineContext().ensureActive()
        val detail = WorkDetailPresenter.present(fresh)
        mutableState.value = WorkDetailUiState.Loaded(detail)
        sources.store(fresh)
        if (!recorded && DeviceHistory.recordable(ContentTargetType.WORK, detail.provisional, detail.available)) {
            recorded = sources.recordOpened(workId)
            if (!recorded) onHistoryRefused()
        }
    }

    private suspend fun loadOwner() {
        // The public endpoint has withdrawn its authority over any provisional copy.
        mutableState.value = WorkDetailUiState.Loading
        sources.forget(workId)
        val owner = try {
            sources.readOwner(workId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            val request = error as? ReadingRequestException
            if (request?.status in setOf(401, 403, 404, 410) || request?.failure == ReadingFailure.NOT_FOUND) sources.refused(workId)
            mutableState.value = WorkDetailUiState.Failed(WorkDetailReading.failureOf(request?.failure ?: ReadingFailure.UNEXPECTED))
            return
        }
        currentCoroutineContext().ensureActive()
        if (owner == null) sources.refused(workId)
        mutableState.value = when {
            owner == null -> WorkDetailUiState.Failed(WorkDetailFailure.NOT_FOUND)
            !owner.work.canEdit || !WorkDetailReading.answers(workId, owner.work) -> WorkDetailUiState.Failed(WorkDetailFailure.UNAVAILABLE)
            else -> WorkDetailUiState.Loaded(WorkDetailPresenter.present(owner.work), owner.accountRevision).forReader(identity?.value)
        }
    }

    private suspend fun settle(shown: Boolean, failure: WorkDetailFailure, forgets: Boolean) {
        if (forgets) {
            sources.forget(workId)
            sources.refused(workId)
        }
        if (shown && !forgets) {
            mutableState.update { if (it is WorkDetailUiState.Loaded) it.copy(refreshing = false) else it }
            return
        }
        mutableState.value = WorkDetailUiState.Failed(failure)
    }
}
