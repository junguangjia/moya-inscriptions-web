package com.artvenn.app.detail

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.DetailSources
import com.artvenn.model.CatalogDetail
import com.artvenn.reading.CatalogDetailPresentation
import com.artvenn.reading.CatalogDetailPresenter
import com.artvenn.reading.CatalogDetailReading
import com.artvenn.reading.DetailFailure
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import kotlinx.coroutines.CoroutineScope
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

    /** One of the Web's three truthful states, each without Retry, as on the Web. */
    data class Failed(val failure: DetailFailure) : DetailUiState
}

/**
 * The Detail of one record. The stored copy renders at once (M28), then the record is read once in
 * the background (A1 ruling 6): a valid answer replaces what is shown and is stored; a 404 replaces
 * everything with the not-found state and drops the stored copy; any other failure keeps a stored
 * copy visible (M33) and otherwise shows its state. Nothing retries automatically. An id that
 * cannot name a record is not found without a request. [scope] replaces `viewModelScope` in tests.
 */
class DetailViewModel(
    private val catalogId: String,
    private val sources: DetailSources,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutableState = MutableStateFlow<DetailUiState>(DetailUiState.Opening)
    val state: StateFlow<DetailUiState> = mutableState.asStateFlow()

    /** The composition: 书法模式 shows the Calligraphy Detail, 正常模式 the Hero composition. */
    val layout: StateFlow<FeedLayout> = sources.feedLayout
        .stateIn(work, SharingStarted.Eagerly, sources.currentFeedLayout ?: FeedLayout.DEFAULT)

    init {
        work.launch { load() }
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
    }

    private suspend fun settle(hasStored: Boolean, failure: DetailFailure) {
        if (hasStored && !CatalogDetailReading.replacesCached(failure)) return
        mutableState.value = DetailUiState.Failed(failure)
        if (failure == DetailFailure.NOT_FOUND) sources.forget(catalogId)
    }
}
