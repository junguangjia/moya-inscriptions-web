package com.artvenn.app.detail

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.DetailSources
import com.artvenn.model.CatalogDetail
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.CatalogDetailPresentation
import com.artvenn.reading.CatalogDetailPresenter
import com.artvenn.reading.CatalogDetailReading
import com.artvenn.reading.DetailFailure
import com.artvenn.reading.DeviceHistory
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** What the Detail layer shows (M22, M28, M33), mirroring the Web's overlay states. */
@Immutable
sealed interface DetailUiState {
    /** The stored copy is being read: the page color only, for at most that read (P3). */
    data object Opening : DetailUiState

    /** Nothing stored and the read is on its way: the skeleton (正在加载资料). */
    data object Loading : DetailUiState

    /** The record, from the stored copy until the read answers, then from the read. */
    data class Loaded(val detail: CatalogDetailPresentation) : DetailUiState

    /**
     * One of the Web's three truthful states. The unavailable and unexpected-error states offer
     * 重试 (M33), which the Web Detail lacks; not found does not.
     */
    data class Failed(val failure: DetailFailure) : DetailUiState {
        val retryable: Boolean get() = failure != DetailFailure.NOT_FOUND
    }
}

/**
 * The Detail of one record. The stored copy renders at once (M28), then the record is read once in
 * the background (A1 ruling 6): a valid answer replaces what is shown and is stored; a 404 replaces
 * everything with the not-found state and drops the stored copy; any other failure keeps a stored
 * copy visible (M33) and otherwise shows its state. Nothing retries automatically: [retry] reads the
 * record once more per tap from a retryable failure. An id that cannot name a record is not found
 * without a request. The record enters the device history once, when its own read first shows it
 * (a stored copy is provisional until then, N12); when the device refuses that write, the entry
 * is not marked recorded and [onHistoryRefused] shows 浏览记录无法保存在本机 (the Web's
 * work-detail.tsx). [scope] replaces `viewModelScope` in tests.
 */
class DetailViewModel(
    private val catalogId: String,
    private val sources: DetailSources,
    scope: CoroutineScope? = null,
    private val onHistoryRefused: () -> Unit = {},
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutableState = MutableStateFlow<DetailUiState>(DetailUiState.Opening)
    val state: StateFlow<DetailUiState> = mutableState.asStateFlow()

    /** The composition: 书法模式 shows the Calligraphy Detail, 正常模式 the Hero composition. */
    val layout: StateFlow<FeedLayout> = sources.feedLayout
        .stateIn(work, SharingStarted.Eagerly, sources.currentFeedLayout ?: FeedLayout.DEFAULT)

    private var loading: Job? = null
    private var recorded = false

    init {
        loading = work.launch { load() }
    }

    /**
     * 重试 (M33): from the unavailable or unexpected-error state, read the record once more, with
     * the skeleton meanwhile. A tap while that read runs, or from any other state, does nothing.
     */
    fun retry() {
        val current = mutableState.value
        if (current !is DetailUiState.Failed || !current.retryable || loading?.isActive == true) return
        mutableState.value = DetailUiState.Loading
        loading = work.launch { load() }
    }

    private suspend fun load() {
        if (!CatalogDetailReading.isValidId(catalogId)) {
            mutableState.value = DetailUiState.Failed(DetailFailure.NOT_FOUND)
            return
        }
        val stored = sources.stored(catalogId)?.takeIf { CatalogDetailReading.answers(catalogId, it) }
        mutableState.value = if (stored != null) DetailUiState.Loaded(CatalogDetailPresenter.present(stored)) else DetailUiState.Loading
        val fresh: CatalogDetail = try {
            sources.read(catalogId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            settle(stored != null, CatalogDetailReading.failureOf((error as? ReadingRequestException)?.failure ?: ReadingFailure.UNEXPECTED))
            return
        }
        if (!CatalogDetailReading.answers(catalogId, fresh)) {
            settle(stored != null, DetailFailure.UNEXPECTED_ERROR)
            return
        }
        mutableState.value = DetailUiState.Loaded(CatalogDetailPresenter.present(fresh))
        sources.store(fresh)
        if (!recorded && DeviceHistory.recordable(ContentTargetType.CATALOG, provisional = false)) {
            recorded = sources.recordOpened(catalogId)
            if (!recorded) onHistoryRefused()
        }
    }

    private suspend fun settle(hasStored: Boolean, failure: DetailFailure) {
        if (hasStored && !CatalogDetailReading.replacesCached(failure)) return
        mutableState.value = DetailUiState.Failed(failure)
        if (failure == DetailFailure.NOT_FOUND) sources.forget(catalogId)
    }
}
