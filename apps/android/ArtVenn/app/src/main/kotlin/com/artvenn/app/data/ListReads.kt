package com.artvenn.app.data

import com.artvenn.model.CatalogFilterOptions
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogPage
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.DiscoveryPage
import com.artvenn.network.PublicApiClient
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.ReadFailure
import com.artvenn.network.classifyReadFailure
import com.artvenn.reading.CatalogListApi
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.ScopedDiscoverApi
import com.artvenn.reading.ScopedDiscoverQuery
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlin.coroutines.cancellation.CancellationException

/**
 * A Public API read for the reading logic: it runs on [io] (the response is read and decoded
 * there, never on the main thread) and turns every failure into a [ReadingRequestException]
 * carrying the network layer's classification (`classifyReadFailure`) and, when the Backend
 * answered, its status. Cancellation passes through. Messages name only the classification.
 * A read refused with 401 or 403 is also reported to the app's product access watcher (N16).
 */
suspend fun <T> PublicApiAccess.reading(io: CoroutineDispatcher, block: suspend (PublicApiClient) -> T): T =
    withContext(io) {
        try {
            read(block)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            reportFailure(error)
            throw error.asReadingFailure()
        }
    }

/** [this] failure as the reading layer sees it: its classification and, when answered, its status. */
internal fun Exception.asReadingFailure(): ReadingRequestException =
    this as? ReadingRequestException ?: ReadingRequestException(classifyReadFailure(this).reading, (this as? PublicApiFailure)?.status)

private val ReadFailure.reading: ReadingFailure
    get() = when (this) {
        ReadFailure.NOT_FOUND -> ReadingFailure.NOT_FOUND
        ReadFailure.UNAVAILABLE -> ReadingFailure.UNAVAILABLE
        ReadFailure.CONFLICT -> ReadingFailure.CONFLICT
        ReadFailure.INVALID_RESPONSE -> ReadingFailure.INVALID_RESPONSE
        ReadFailure.NETWORK -> ReadingFailure.NETWORK
        ReadFailure.UNEXPECTED -> ReadingFailure.UNEXPECTED
    }

/**
 * The reads and first-page snapshots of 碑刻 and 书帖 (M18, M19, M28): the scoped Discover read,
 * the card re-read of M17 and the Catalog list on the Public API, and the last successful
 * first page of each list in the reader's snapshot store.
 */
interface ListSources {
    /** Synthetic sources without a filter index keep their original lists. */
    val filterOptions: (suspend (CatalogKind) -> CatalogFilterOptions)? get() = null
    val discover: ScopedDiscoverApi
    val cards: ContentCardReader
    val filteredCards: ContentCardReader get() = cards
    val catalog: CatalogListApi

    /**
     * The 墨迹 / 拓本 classification of 书帖 records, or null when none exists. The Public API
     * provides none (apps/web/features/calligraphy/calligraphy-category.ts: the runtime surface is
     * `classification-unavailable`), so the product sources leave it null; only an explicit
     * synthetic map may supply one, never anything derived from Catalog fields.
     */
    val calligraphyClassification: CalligraphyClassification? get() = null

    suspend fun storedInscriptions(): DiscoveryPage?

    suspend fun storeInscriptions(page: DiscoveryPage)

    suspend fun storedCalligraphy(): CatalogPage?

    suspend fun storeCalligraphy(page: CatalogPage)
}

/** [ListSources] on the app's Public API access and snapshot store. */
class PublicListSources(
    private val api: PublicApiAccess,
    private val snapshots: () -> ReaderSnapshotStore,
    private val io: CoroutineDispatcher,
    private val transport: () -> SessionTransport,
) : ListSources {
    override val filterOptions: suspend (CatalogKind) -> CatalogFilterOptions = { kind ->
        transport().reading { client, credential -> client.filterOptions(kind, credential) }
    }

    // Filtered sequences belong to the viewer. Keep the default public snapshot path separate.
    override val discover = ScopedDiscoverApi { query: ScopedDiscoverQuery ->
        if (query.filters == null && query.search.isEmpty()) {
            api.reading(io) { it.discover(query.kind, query.pageSize, query.sequence, query.after) }
        } else {
            transport().reading { client, credential ->
                client.discover(query.kind, query.pageSize, query.sequence, query.after, credential, query.filters, query.search)
            }
        }
    }

    override val filteredCards = ContentCardReader { target ->
        transport().reading { client, credential -> client.contentCard(target.type, target.id, credential) }
    }

    override val cards = ContentCardReader { target: ContentTarget ->
        api.reading<ContentCard>(io) { it.contentCard(target.type, target.id) }
    }

    override val catalog = CatalogListApi { kind: CatalogKind, page: Long, pageSize: Int ->
        api.reading(io) { it.catalog(kind, page, pageSize) }
    }

    override suspend fun storedInscriptions(): DiscoveryPage? = snapshots().readInscriptionsFirstPage()

    override suspend fun storeInscriptions(page: DiscoveryPage) {
        snapshots().writeInscriptionsFirstPage(page)
    }

    override suspend fun storedCalligraphy(): CatalogPage? = snapshots().readCalligraphyFirstPage()

    override suspend fun storeCalligraphy(page: CatalogPage) {
        snapshots().writeCalligraphyFirstPage(page)
    }
}

/** The classified 书帖 categories (`ClassifiedCalligraphyCategory` in calligraphy-category.ts). */
enum class CalligraphyClass { INK, RUBBING }

/** An explicit map from 书帖 record ids to their category; an unmapped record is in neither. */
fun interface CalligraphyClassification {
    fun categoryOf(catalogId: String): CalligraphyClass?
}
