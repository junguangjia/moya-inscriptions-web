package com.artvenn.reading

import com.artvenn.model.CatalogMatchKind
import com.artvenn.model.CatalogSearchItem
import com.artvenn.model.CatalogSearchPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

// Search (M21), ported from apps/web/features/search/catalog-search.tsx,
// search-presentation.tsx and the query schema in packages/contracts.

/** The Web's search query rule (`catalogSearchTransportQuerySchema.q`). */
public object SearchQuery {
    public const val MAX_LENGTH: Int = 200

    /**
     * The value a submit sends: the keyword trimmed with the Web's `trim()`, or
     * null when nothing remains, in which case the submit is ignored.
     */
    public fun submitted(keyword: String): String? = JsText.trim(keyword).takeIf { it.isNotEmpty() }

    /**
     * 1 to 200 UTF-16 units, no control character other than tab, line feed and
     * carriage return (C0 and U+007F to U+009F are refused), and not blank.
     */
    public fun isValid(query: String): Boolean =
        query.length in 1..MAX_LENGTH &&
            query.all { c -> (c.code < 127 || c.code > 159) && (c.code >= 32 || c.code == 9 || c.code == 10 || c.code == 13) } &&
            JsText.trim(query).isNotEmpty()
}

/**
 * Match labels of search results. The app maps each to a string resource; the
 * Web labels (`matchLabels` in catalog-search.tsx) are:
 * - [TITLE_EXACT] 标题精确匹配
 * - [ALIAS_EXACT] 别名精确匹配
 * - [NORMALIZED_EXACT] 规范化精确匹配
 * - [TITLE_ALIAS_PARTIAL] 标题或别名匹配
 * - [STRUCTURED] 基本资料匹配
 * - [BODY] 正文匹配
 */
public enum class SearchMatchLabel {
    TITLE_EXACT,
    ALIAS_EXACT,
    NORMALIZED_EXACT,
    TITLE_ALIAS_PARTIAL,
    STRUCTURED,
    BODY,
    ;

    public companion object {
        /** The label of a match kind; an unfamiliar kind keeps the result and shows no label (D24). */
        public fun of(kind: CatalogMatchKind): SearchMatchLabel? = when (kind) {
            CatalogMatchKind.TITLE_EXACT -> TITLE_EXACT
            CatalogMatchKind.ALIAS_EXACT -> ALIAS_EXACT
            CatalogMatchKind.NORMALIZED_EXACT -> NORMALIZED_EXACT
            CatalogMatchKind.TITLE_ALIAS_PARTIAL -> TITLE_ALIAS_PARTIAL
            CatalogMatchKind.STRUCTURED -> STRUCTURED
            CatalogMatchKind.BODY -> BODY
            CatalogMatchKind.UNKNOWN -> null
        }
    }
}

/**
 * Search states and their Web copy: [IDLE] 搜索馆藏资料, [LOADING] 正在搜索…,
 * [RESULTS] 找到 N 条资料, [EMPTY] 没有找到相关内容, [ERROR] 搜索暂时不可用 with
 * 重试, [INVALID_QUERY] 请检查搜索关键词.
 */
public enum class SearchStatus { IDLE, LOADING, RESULTS, EMPTY, ERROR, INVALID_QUERY }

/** The immutable Search state. [page] is the latest results page; its `total` is the N of 找到 N 条资料. */
public data class CatalogSearchState(
    public val keyword: String = "",
    public val status: SearchStatus = SearchStatus.IDLE,
    public val items: List<CatalogSearchItem> = emptyList(),
    public val page: CatalogSearchPage? = null,
    public val paging: PagingRequestState = PagingRequestState.COMPLETE,
)

/** `searchCatalog`. Failures are thrown, as a [ReadingRequestException] when the Backend answered. */
public fun interface CatalogSearchApi {
    public suspend fun search(query: String, page: Long, pageSize: Int): CatalogSearchPage
}

/**
 * Search. Only a submit sends a query. Identical outstanding submits share a request. An edit of the
 * keyword, cancels the running request so its answer can never show. Results
 * page by 20 and records already shown are not added again. Closing the panel
 * keeps this state. Commands launch in [scope] and return the job, or null when
 * ignored.
 */
public class CatalogSearch(
    private val scope: CoroutineScope,
    private val api: CatalogSearchApi,
) {
    private val mutableState = MutableStateFlow(CatalogSearchState())
    public val state: StateFlow<CatalogSearchState> = mutableState.asStateFlow()
    private var active: Job? = null
    private var submitted = ""

    /** A keystroke: cancels any request, forgets the submitted query and shows the idle state. */
    public fun edit(keyword: String) {
        cancel()
        submitted = ""
        mutableState.value = CatalogSearchState(keyword = keyword)
    }

    /** Submit the keyword. A blank keyword is ignored. */
    public fun submit(): Job? {
        val value = SearchQuery.submitted(mutableState.value.keyword) ?: return null
        if (submitted == value && mutableState.value.status == SearchStatus.LOADING) {
            active?.takeIf { it.isActive }?.let { return it }
        }
        return request(value, 1)
    }

    /** 重试 in the error state: the submitted query again, from page 1. */
    public fun retry(): Job? =
        if (mutableState.value.status == SearchStatus.ERROR && submitted.isNotEmpty()) request(submitted, 1) else null

    /** Near the end of the results, or 加载失败，重新加载: the next page. */
    public fun loadNextPage(): Job? {
        val current = mutableState.value
        val page = current.page ?: return null
        if (page.page >= page.totalPages) return null
        if (current.paging != PagingRequestState.IDLE && current.paging != PagingRequestState.NEXT_PAGE_ERROR) return null
        return request(submitted, page.page + 1)
    }

    private fun request(value: String, requestedPage: Long): Job? {
        val keyword = mutableState.value.keyword
        if (!SearchQuery.isValid(value)) {
            cancel()
            mutableState.value = CatalogSearchState(keyword = keyword, status = SearchStatus.INVALID_QUERY)
            return null
        }
        if (requestedPage > 1 && active?.isActive == true) return null
        cancel()
        submitted = value
        val previous = mutableState.value
        val append = requestedPage > 1
        mutableState.value = if (append) previous.copy(paging = PagingRequestState.LOADING)
        else CatalogSearchState(keyword = keyword, status = SearchStatus.LOADING)
        return scope.launch {
            var invalidQuery = false
            val page = try {
                api.search(value, requestedPage, ListPageSizes.SEARCH)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                invalidQuery = (error as? ReadingRequestException)?.status == 400
                null
            }
            currentCoroutineContext().ensureActive()
            val valid = page?.takeIf {
                PageChecks.invariantsHold(it.total, it.page, it.pageSize, it.totalPages, it.items.size) &&
                    it.items.all { item -> PlatformIdentity.isValid(item.id) } &&
                    it.page == requestedPage &&
                    it.pageSize == ListPageSizes.SEARCH
            }
            if (valid == null) {
                mutableState.value = if (append) {
                    previous.copy(paging = PagingRequestState.NEXT_PAGE_ERROR)
                } else {
                    CatalogSearchState(
                        keyword = keyword,
                        status = if (invalidQuery) SearchStatus.INVALID_QUERY else SearchStatus.ERROR,
                    )
                }
                return@launch
            }
            val items = ListReconciliation.append(if (append) previous.items else emptyList(), valid.items, { it.id })
            mutableState.value = CatalogSearchState(
                keyword = mutableState.value.keyword,
                status = if (items.isEmpty()) SearchStatus.EMPTY else SearchStatus.RESULTS,
                items = items,
                page = valid,
                paging = if (valid.page >= valid.totalPages) PagingRequestState.COMPLETE else PagingRequestState.IDLE,
            )
        }.also { active = it }
    }

    private fun cancel() {
        active?.cancel()
        active = null
    }
}
