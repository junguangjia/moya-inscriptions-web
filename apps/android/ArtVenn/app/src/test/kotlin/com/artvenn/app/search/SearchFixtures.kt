package com.artvenn.app.search

import com.artvenn.app.catalog.Answer
import com.artvenn.app.catalog.get
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogMatchKind
import com.artvenn.model.CatalogSearchItem
import com.artvenn.model.CatalogSearchPage
import com.artvenn.reading.CatalogSearchApi
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil

// Synthetic Search fixtures (catalog-search.test.tsx): no real records, media or network.

internal fun searchItem(
    id: String,
    title: String = "合成搜索资料",
    matchKind: CatalogMatchKind = CatalogMatchKind.BODY,
    kind: CatalogKind = CatalogKind.INSCRIPTION,
) = CatalogSearchItem(
    id = id,
    kind = kind,
    title = title,
    aliases = emptyList(),
    matchKind = matchKind,
    periodLabel = "唐",
    summary = "合成摘要",
)

internal fun searchPage(items: List<CatalogSearchItem>, page: Long = 1, total: Long = items.size.toLong()) = CatalogSearchPage(
    items = items,
    total = total,
    page = page,
    pageSize = 20,
    totalPages = if (total == 0L) 0 else ceil(total / 20.0).toLong(),
)

/** One scripted answer, held back until [gate] completes when set. */
internal class Scripted(val answer: Answer<CatalogSearchPage>, val gate: CompletableDeferred<Unit>? = null)

/** A request the fake received. */
internal data class SearchRequest(val query: String, val page: Long, val pageSize: Int)

/** A fake `searchCatalog`: records each request and answers from the script in order. */
internal class FakeSearchApi : CatalogSearchApi {
    val script = ArrayDeque<Scripted>()
    val requests = CopyOnWriteArrayList<SearchRequest>()
    val cancelled = CopyOnWriteArrayList<SearchRequest>()

    override suspend fun search(query: String, page: Long, pageSize: Int): CatalogSearchPage {
        val request = SearchRequest(query, page, pageSize)
        requests += request
        val next = script.removeFirst()
        try {
            next.gate?.await()
        } catch (cancellation: CancellationException) {
            cancelled += request
            throw cancellation
        }
        return next.answer.get()
    }
}
