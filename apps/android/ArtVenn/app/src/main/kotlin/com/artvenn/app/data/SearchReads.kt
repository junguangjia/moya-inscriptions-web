package com.artvenn.app.data

import com.artvenn.model.CatalogSearchPage
import com.artvenn.reading.CatalogSearchApi
import kotlinx.coroutines.CoroutineDispatcher

/**
 * `searchCatalog` (M21) on the app's Public API access: `GET v1/catalog-search` with `q`, `page`
 * and `pageSize`, read and decoded on [io]. Failures carry their classification and status (a
 * 400 is the invalid-query state of the reading logic). The query is never logged.
 */
class PublicCatalogSearch(
    private val api: PublicApiAccess,
    private val io: CoroutineDispatcher,
) : CatalogSearchApi {
    override suspend fun search(query: String, page: Long, pageSize: Int): CatalogSearchPage =
        api.reading(io) { it.searchCatalog(query, page, pageSize) }
}
