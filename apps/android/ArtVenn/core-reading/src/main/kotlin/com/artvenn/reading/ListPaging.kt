package com.artvenn.reading

import com.artvenn.model.CatalogFilters
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogPage
import com.artvenn.model.CatalogSummary
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoveryPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil

// List paging and retry (M18, M19, M20) under D11: the next page loads near the
// end with the Web's page sizes, loaded records stay on a failure, and a retry
// requests the same page.

/** Page sizes of the paged lists. */
public object ListPageSizes {
    /** 碑刻: the scoped Discover read. */
    public const val INSCRIPTIONS: Int = 12

    /** 书帖 全部: the Catalog list. */
    public const val CALLIGRAPHY: Int = 24

    /** Search results. */
    public const val SEARCH: Int = 20
}

/** The near-end trigger (D11): the Web arms its sentinel 300 px before the end of the list. */
public object NearEnd {
    public const val THRESHOLD_DP: Int = 300

    /**
     * True when the remaining scroll distance below the viewport is within
     * [thresholdPx], the Web's `rootMargin: 300px` in physical pixels.
     */
    public fun reached(remainingPx: Float, thresholdPx: Float): Boolean = remainingPx <= thresholdPx
}

/** The Web's page invariants and Catalog identity rules (`catalogPageSchema`). */
public object PageChecks {
    /**
     * `checkPageInvariants`: `totalPages` equals `ceil(total / pageSize)` (0 when
     * empty), items fit the page size and the total, and a page past the end has
     * no items.
     */
    public fun invariantsHold(total: Long, page: Long, pageSize: Int, totalPages: Long, itemCount: Int): Boolean {
        if (total < 0 || page < 1 || pageSize !in 1..100 || totalPages < 0) return false
        val expected = if (total == 0L) 0L else ceil(total.toDouble() / pageSize).toLong()
        return totalPages == expected &&
            itemCount <= pageSize &&
            itemCount <= total &&
            !(page > expected && itemCount != 0)
    }

    /** A Catalog page the Web's schema accepts: the invariants and valid record ids. */
    public fun validCatalogPage(page: CatalogPage): Boolean =
        invariantsHold(page.total, page.page, page.pageSize, page.totalPages, page.items.size) &&
            page.items.all { PlatformIdentity.isValid(it.id) }
}

/** The request state of a paged list (`CatalogPagingRequestState`). */
public enum class PagingRequestState { IDLE, LOADING, NEXT_PAGE_ERROR, COMPLETE }

/** `listCatalog` for a paged list. Failures are thrown, as a [ReadingRequestException] when the Backend answered. */
public fun interface CatalogListApi {
    public suspend fun list(kind: CatalogKind, page: Long, pageSize: Int): CatalogPage
}

/** The first page of a Catalog list (`HomeCatalogState`). */
public sealed interface CatalogFirstPage {
    public data class Populated(public val page: CatalogPage) : CatalogFirstPage

    public data class Empty(public val page: CatalogPage) : CatalogFirstPage

    /** 档案服务暂时不可用 (503, and 401 or 403 under A1 ruling 8). */
    public data object Unavailable : CatalogFirstPage

    /** 无法加载公开档案. */
    public data object UnexpectedError : CatalogFirstPage

    public companion object {
        /** `catalog-state.ts`: a valid page with no records is [Empty]. */
        public fun of(page: CatalogPage): CatalogFirstPage =
            if (!PageChecks.validCatalogPage(page)) UnexpectedError
            else if (page.total == 0L) Empty(page)
            else Populated(page)

        public fun of(failure: ReadingFailure): CatalogFirstPage =
            if (failure == ReadingFailure.UNAVAILABLE) Unavailable else UnexpectedError
    }
}

/**
 * The state of a paged Catalog list (`useCatalogPaging`). [first] is null while
 * the first page loads; [items] are unique by id in server order.
 */
public data class CatalogPagingState(
    public val first: CatalogFirstPage? = null,
    public val items: List<CatalogSummary> = emptyList(),
    public val latestPage: CatalogPage? = null,
    public val requestState: PagingRequestState = PagingRequestState.COMPLETE,
    public val firstLoading: Boolean = false,
) {
    /** The records 书帖 shows: those of the list's kind (the Web filters at render). */
    public fun displayItems(kind: CatalogKind): List<CatalogSummary> = items.filter { it.kind == kind }

    public companion object {
        /** `initialSnapshot`: page 1 is used as given, never refetched. */
        public fun initial(first: CatalogFirstPage): CatalogPagingState = when (first) {
            is CatalogFirstPage.Populated -> CatalogPagingState(
                first = first,
                items = first.page.items.distinctBy { it.id },
                latestPage = first.page,
                requestState = if (first.page.page < first.page.totalPages) PagingRequestState.IDLE else PagingRequestState.COMPLETE,
            )
            is CatalogFirstPage.Empty -> CatalogPagingState(first = first, latestPage = first.page)
            CatalogFirstPage.Unavailable, CatalogFirstPage.UnexpectedError -> CatalogPagingState(first = first)
        }
    }
}

/**
 * A paged Catalog list: 书帖 全部 (`kind = calligraphy`, pages of 24). The Web
 * receives page 1 from the server render; the app requests it itself, and a
 * failed first page can be requested again (M33). Commands launch in [scope] and
 * return the job, or null when ignored.
 */
public class CatalogPaging(
    private val scope: CoroutineScope,
    private val kind: CatalogKind,
    private val api: CatalogListApi,
    private val untouchedAtTop: () -> Boolean = { true },
    private val pageSize: Int = ListPageSizes.CALLIGRAPHY,
) {
    private val mutableState = MutableStateFlow(CatalogPagingState())
    public val state: StateFlow<CatalogPagingState> = mutableState.asStateFlow()
    private var active: Job? = null

    /** Render a stored first page (M28) before the network answers. */
    public fun restore(page: CatalogPage) {
        if (mutableState.value.first != null) return
        val first = CatalogFirstPage.of(page)
        if (first is CatalogFirstPage.Populated) mutableState.value = CatalogPagingState.initial(first)
    }

    /**
     * Request page 1. A list already shown (a stored page) is refreshed under A1
     * ruling 6. An explicit pull ([replace]) adopts the new server order even after scrolling.
     * A failure keeps the displayed records. Returns null while a request runs.
     */
    public fun loadFirstPage(replace: Boolean = false): Job? {
        if (active?.isActive == true) return null
        mutableState.update { it.copy(firstLoading = true) }
        return scope.launch {
            val first = try {
                CatalogFirstPage.of(api.list(kind, 1, pageSize))
            } catch (cancelled: CancellationException) {
                mutableState.update { it.copy(firstLoading = false) }
                throw cancelled
            } catch (error: Exception) {
                CatalogFirstPage.of(error.readingFailure())
            }
            currentCoroutineContext().ensureActive()
            val shown = mutableState.value
            mutableState.value = if (shown.items.isNotEmpty() && first !is CatalogFirstPage.Populated && first !is CatalogFirstPage.Empty) {
                shown.copy(firstLoading = false)
            } else {
                val next = CatalogPagingState.initial(first)
                next.copy(items = ListReconciliation.refresh(shown.items, next.items, replace || untouchedAtTop()) { it.id })
            }
        }.also { active = it }
    }

    /**
     * Replace the list with another first page (`initialState` changed): a running
     * request is cancelled and its answer discarded.
     */
    public fun reset(first: CatalogFirstPage) {
        active?.cancel()
        active = null
        mutableState.value = CatalogPagingState.initial(first)
    }

    /**
     * `loadNextPage`: request the page after the latest one, from the idle or the
     * failed state. A failure (or an answer for another page, page size or kind,
     * or one the schema rejects) keeps the records and the latest page and allows
     * a retry of the same page. Records already shown are not added again.
     */
    public fun loadNextPage(): Job? {
        if (active?.isActive == true) return null
        val current = mutableState.value
        val latest = current.latestPage ?: return null
        if (current.requestState != PagingRequestState.IDLE && current.requestState != PagingRequestState.NEXT_PAGE_ERROR) return null
        if (latest.page >= latest.totalPages) return null
        val requested = latest.page + 1
        mutableState.value = current.copy(requestState = PagingRequestState.LOADING)
        return scope.launch {
            val next = try {
                api.list(kind, requested, pageSize)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            currentCoroutineContext().ensureActive()
            val valid = next?.takeIf { page ->
                PageChecks.validCatalogPage(page) &&
                    page.page == requested &&
                    page.pageSize == pageSize &&
                    page.items.all { it.kind == kind }
            }
            mutableState.value = if (valid == null) {
                current.copy(requestState = PagingRequestState.NEXT_PAGE_ERROR)
            } else {
                current.copy(
                    items = ListReconciliation.append(current.items, valid.items, { it.id }),
                    latestPage = valid,
                    requestState = if (valid.page >= valid.totalPages) PagingRequestState.COMPLETE else PagingRequestState.IDLE,
                )
            }
        }.also { active = it }
    }
}

/** The default 碑刻 list and the filtered result lists share the discovery cursor. */
public data class ScopedDiscoverQuery(
    public val sequence: String?,
    public val after: Long,
    public val pageSize: Int = ListPageSizes.INSCRIPTIONS,
    public val kind: CatalogKind = CatalogKind.INSCRIPTION,
    public val filters: CatalogFilters? = null,
    public val search: String = "",
)

/** `GET v1/community/discover`. Failures are thrown, as a [ReadingRequestException] when the Backend answered. */
public fun interface ScopedDiscoverApi {
    public suspend fun discover(query: ScopedDiscoverQuery): DiscoveryPage
}

/** The cursor of the 碑刻 list: the Backend's sequence, next cursor and whether more exist. */
public data class InscriptionCursor(
    public val sequence: String,
    public val nextAfter: Long,
    public val hasMore: Boolean,
)

/** A failed 碑刻 load; [restart] after a refusal (409) offers 重新加载内容（顺序将更新）, else 重试. */
public data class ListFailure(public val kind: ReadingFailure, public val queryTooLong: Boolean = false) {
    public val restart: Boolean get() = kind == ReadingFailure.CONFLICT
}

/** The immutable state of 碑刻. */
public data class InscriptionListState(
    public val items: List<ContentCard> = emptyList(),
    public val cursor: InscriptionCursor? = null,
    public val loading: Boolean = false,
    public val failure: ListFailure? = null,
    /** A pending or failed explicit restart. Its retry must also request a new first page. */
    public val resetting: Boolean = false,
) {
    /** 没有符合条件的内容. */
    public val empty: Boolean get() = !loading && failure == null && cursor != null && items.isEmpty()
    public val canLoadMore: Boolean get() = cursor?.hasMore == true && !loading && failure == null
    public val firstLoadDue: Boolean get() = cursor == null && !loading && failure == null
}

/**
 * 碑刻 (M18): the scoped Discover read with the Backend's sequence and cursor, in
 * pages of 12, from the `kind === "inscription"` logic of `discovery-feed.tsx`.
 * Unlike the Web, a card already shown is not appended twice (M20) and a card of
 * an unfamiliar target type is not shown (D24).
 */
public class InscriptionList(
    private val scope: CoroutineScope,
    private val api: ScopedDiscoverApi,
    private val cards: ContentCardReader,
    private val untouchedAtTop: () -> Boolean = { true },
) {
    private val mutableState = MutableStateFlow(InscriptionListState())
    public val state: StateFlow<InscriptionListState> = mutableState.asStateFlow()
    private var loadRunning = false
    private var revalidation: Job? = null
    private var epoch = 0

    /** Render the stored first page (M28); the first load then refreshes it under A1 ruling 6. */
    public fun restore(page: DiscoveryPage) {
        val current = mutableState.value
        if (current.cursor != null || current.items.isNotEmpty()) return
        mutableState.value = current.copy(items = known(page.items).distinctBy { it.target.identityKey })
    }

    public fun loadInitial(): Job? = if (mutableState.value.firstLoadDue) load() else null

    public fun loadMore(): Job? = if (mutableState.value.canLoadMore) load() else null

    /** 重试 repeats the failed load; after a refusal the list restarts from the beginning. */
    public fun retry(): Job? {
        val current = mutableState.value
        val failure = current.failure ?: return null
        return load(reset = failure.restart || current.resetting)
    }

    /** `load(reset)`: single flight. A reset or first load requests `after = 0` without a sequence. */
    public fun load(reset: Boolean = false): Job? {
        if (loadRunning) return null
        loadRunning = true
        cancelRevalidation()
        mutableState.update { it.copy(loading = true, failure = null, resetting = reset) }
        return scope.launch {
            try {
                val current = mutableState.value
                val cursor = current.cursor
                val query = ScopedDiscoverQuery(
                    sequence = if (!reset && cursor != null) cursor.sequence else null,
                    after = if (reset) 0 else cursor?.nextAfter ?: 0,
                )
                val page = try {
                    api.discover(query)
                } catch (cancelled: CancellationException) {
                    mutableState.update { it.copy(loading = false, resetting = false) }
                    throw cancelled
                } catch (error: Exception) {
                    val status = (error as? ReadingRequestException)?.status
                    val failure = ListFailure(error.readingFailure(), queryTooLong = status == 414 || status == 431)
                    mutableState.update { it.copy(loading = false, failure = failure) }
                    return@launch
                }
                currentCoroutineContext().ensureActive()
                val fresh = known(page.items)
                val items = when {
                    reset -> fresh.distinctBy { it.target.identityKey }
                    cursor == null -> ListReconciliation.refresh(current.items, fresh, untouchedAtTop()) { it.target.identityKey }
                    else -> ListReconciliation.append(current.items, fresh, { it.target.identityKey })
                }
                mutableState.value = InscriptionListState(
                    items = items,
                    cursor = InscriptionCursor(page.sequence, page.nextAfter, page.hasMore),
                )
            } finally {
                loadRunning = false
            }
        }
    }

    /** Stop only card checks. The queue and any page already requested keep their state. */
    public fun cancelRevalidation() {
        epoch++
        revalidation?.cancel()
        revalidation = null
    }

    /** M17: re-read the shown cards; see [CardRevalidation]. */
    public fun revalidate(visibleKeys: Set<String> = emptySet()): Job? {
        val current = mutableState.value
        if (current.loading || current.items.isEmpty()) return null
        cancelRevalidation()
        val run = epoch
        return scope.launch {
            CardRevalidation.readVisibleFirst(current.items, visibleKeys, cards, { epoch == run }) { result ->
                mutableState.update { state ->
                    state.copy(items = CardRevalidation.apply(state.items, result, { it.target.identityKey }) { _, card -> card })
                }
            }
        }.also { revalidation = it }
    }

    private fun known(items: List<ContentCard>) = items.filter { it.target.type != ContentTargetType.UNKNOWN }
}
