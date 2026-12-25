package com.artvenn.app.catalog

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.artvenn.app.data.CalligraphyClass
import com.artvenn.app.data.CalligraphyClassification
import com.artvenn.app.data.ListSources
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogSummary
import com.artvenn.reading.CatalogFirstPage
import com.artvenn.reading.CatalogListApi
import com.artvenn.reading.CatalogPaging
import com.artvenn.reading.CatalogPagingState
import com.artvenn.reading.PageChecks
import com.artvenn.reading.PagingRequestState
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * What the 书帖 全部 panel shows (M19, M20, M33).
 */
@Immutable
sealed interface CalligraphyContent {
    /** The first page is on its way and nothing is stored: 正在加载…. */
    data object Loading : CalligraphyContent

    /**
     * Unique records in server order. A page-1 failure leaves the displayed records in place.
     * [page] also changes when a valid page adds no new ids, rearming automatic pagination.
     */
    data class Records(
        val items: List<CatalogSummary>,
        val requestState: PagingRequestState,
        val refreshFailure: CatalogFirstPage? = null,
        val refreshing: Boolean = false,
        val page: Long = 1,
    ) : CalligraphyContent

    /** The list is empty: 暂无公开书帖. */
    data object Empty : CalligraphyContent

    /** 档案服务暂时不可用 (503, 401, 403, or no Backend origin), with 重试. */
    data object Unavailable : CalligraphyContent

    /** 无法加载公开档案, with 重试. */
    data object UnexpectedError : CalligraphyContent
}

/**
 * 书帖 全部: drives [CatalogPaging] (`kind = calligraphy`, pages of 24). It starts when the panel
 * first becomes active: the stored first page renders first (M28), then page 1 is requested and
 * refreshes it under A1 ruling 6; a failure keeps what is shown (M33). Each valid first page is
 * stored for the next start. [scope] replaces `viewModelScope` in tests.
 */
class CalligraphyViewModel(
    private val sources: ListSources,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    @Volatile
    private var untouchedAtTop = true
    private var started = false
    private var active = false

    /** The failure of the latest page-1 request, null after a valid answer. */
    private val firstFailure = MutableStateFlow<CatalogFirstPage?>(null)

    private val recording = CatalogListApi { kind, page, pageSize ->
        if (page != 1L) return@CatalogListApi sources.catalog.list(kind, page, pageSize)
        val answer = try {
            sources.catalog.list(kind, page, pageSize).also {
                if (it.page != page || it.pageSize != pageSize) throw ReadingRequestException(ReadingFailure.INVALID_RESPONSE)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            firstFailure.value = CatalogFirstPage.of((error as? ReadingRequestException)?.failure ?: ReadingFailure.UNEXPECTED)
            throw error
        }
        if (PageChecks.validCatalogPage(answer)) {
            firstFailure.value = null
            work.launch { sources.storeCalligraphy(answer) }
        } else {
            firstFailure.value = CatalogFirstPage.UnexpectedError
        }
        answer
    }

    private val paging = CatalogPaging(work, CatalogKind.CALLIGRAPHY, recording, { untouchedAtTop })

    val state: StateFlow<CalligraphyContent> = combine(paging.state, firstFailure, ::present)
        .stateIn(work, SharingStarted.Eagerly, present(paging.state.value, firstFailure.value))

    /** The first activation starts the list; nothing else runs at activation (no revalidation in 书帖). */
    fun setActive(value: Boolean): Job? {
        active = value
        if (!value || started) return null
        started = true
        return work.launch {
            sources.storedCalligraphy()?.let(paging::restore)
            paging.loadFirstPage()?.join()
        }
    }

    /** Near the end or after an explicit retry of a failed page. */
    fun loadNextPage(): Job? = if (active && firstFailure.value == null) paging.loadNextPage() else null

    /** Pull and first-page retry both start again in server order. */
    fun retryFirstPage(): Job? = if (active && paging.state.value.first != null) paging.loadFirstPage(replace = true) else null

    fun reportPosition(untouchedAtTop: Boolean) {
        this.untouchedAtTop = untouchedAtTop
    }

    private fun present(paging: CatalogPagingState, failure: CatalogFirstPage?): CalligraphyContent {
        val shown = paging.displayItems(CatalogKind.CALLIGRAPHY)
        return when (val first = paging.first) {
            null -> if (paging.items.isEmpty()) {
                CalligraphyContent.Loading
            } else {
                CalligraphyContent.Records(shown, paging.requestState, failure)
            }
            is CatalogFirstPage.Populated -> CalligraphyContent.Records(
                items = shown,
                requestState = paging.requestState,
                // A refresh that failed while the stored page stays shown (CatalogPaging keeps it).
                refreshFailure = failure.takeIf { !paging.firstLoading },
                refreshing = paging.firstLoading,
                page = paging.latestPage?.page ?: first.page.page,
            )
            is CatalogFirstPage.Empty -> if (paging.firstLoading) CalligraphyContent.Loading else CalligraphyContent.Empty
            // 重试 of a failed first page shows the loading state until the answer.
            CatalogFirstPage.Unavailable ->
                if (paging.firstLoading) CalligraphyContent.Loading else CalligraphyContent.Unavailable
            CatalogFirstPage.UnexpectedError ->
                if (paging.firstLoading) CalligraphyContent.Loading else CalligraphyContent.UnexpectedError
        }
    }
}

/**
 * The 墨迹 or 拓本 panel of a classified 书帖 surface, from 全部 and an explicit [classification]
 * (`categoryState` of apps/web/qa/calligraphy-category-scenarios.ts with `renderCategory` of
 * calligraphy-category-screen.tsx): the loading and failure states of 全部 carry over, its records
 * keep only those mapped to [category] (in order, nothing inferred), and none left is the empty
 * state. A category lists what 全部 holds and has no paging control of its own.
 */
fun classifiedCalligraphy(
    content: CalligraphyContent,
    classification: CalligraphyClassification,
    category: CalligraphyClass,
): CalligraphyContent = when (content) {
    is CalligraphyContent.Records -> {
        val items = content.items.filter { classification.categoryOf(it.id) == category }
        if (items.isEmpty()) CalligraphyContent.Empty else CalligraphyContent.Records(items, PagingRequestState.COMPLETE)
    }
    else -> content
}
