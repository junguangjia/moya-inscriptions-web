package com.artvenn.app.qa

import com.artvenn.app.data.CalligraphyClassification
import com.artvenn.app.data.DetailSources
import com.artvenn.app.data.ListSources
import com.artvenn.model.CardMedia
import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogMatchKind
import com.artvenn.model.CatalogPage
import com.artvenn.model.CatalogSearchItem
import com.artvenn.model.CatalogSearchPage
import com.artvenn.model.CatalogSummary
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoveryPage
import com.artvenn.reading.CatalogListApi
import com.artvenn.reading.CatalogSearchApi
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.ScopedDiscoverApi
import kotlinx.coroutines.flow.Flow
import kotlin.math.ceil

/**
 * The in-process, debug-only data of the QA harness (M32): the Web QA scenario of [scenario] fed to
 * the product screens through the same interfaces the Public API sources implement. Nothing here
 * reaches a network or the reader's stores: QA records keep their own identities, are never stored
 * in the runtime snapshot store and never mix into runtime lists (Constitution sections 3 and 4).
 */
class QaSources(
    private val fixtures: QaFixtures,
    val scenario: QaCatalogScenario,
    private val layout: () -> FeedLayout?,
    private val layoutFlow: () -> Flow<FeedLayout>,
) {
    init {
        QaCreations.record()
    }

    private val data: QaCatalogScenarioData get() = fixtures.catalog(scenario)

    /**
     * The scenario's transport answer: the records of a `success` source, or the failure a Backend
     * answer of that state produces (`unavailable` reads as 503, `unexpected-error` as 500).
     */
    private fun records(): List<CatalogSummary> = when (data.transport) {
        "success" -> data.records
        "unavailable" -> throw ReadingRequestException(STATUS_UNAVAILABLE)
        else -> throw ReadingRequestException(STATUS_UNEXPECTED)
    }

    /** `page(items, query)` of home-catalog-scenarios.ts: the kind filter, then the 1-based slice. */
    fun catalogPage(kind: CatalogKind, page: Long, pageSize: Int): CatalogPage {
        val matching = records().filter { it.kind == kind }
        val offset = ((page - 1) * pageSize).coerceAtMost(matching.size.toLong()).toInt()
        val total = matching.size.toLong()
        return CatalogPage(
            items = matching.drop(offset).take(pageSize),
            total = total,
            page = page,
            pageSize = pageSize,
            totalPages = if (total == 0L) 0 else ceil(total.toDouble() / pageSize).toLong(),
        )
    }

    val list: ListSources = object : ListSources {
        // 碑刻 reads scoped Discover; the QA source answers it with the scenario's inscriptions as
        // Catalog cards, in source order, `after` counting the cards already delivered.
        override val discover = ScopedDiscoverApi { query ->
            val inscriptions = records().filter { it.kind == CatalogKind.INSCRIPTION }
            val start = query.after.coerceIn(0, inscriptions.size.toLong()).toInt()
            val cards = inscriptions.drop(start).take(query.pageSize).map(::card)
            val next = start + cards.size
            DiscoveryPage(cards, hasMore = next < inscriptions.size, nextAfter = next.toLong(), sequence = "qa:${scenario.wireName}")
        }

        override val cards = ContentCardReader { target ->
            records().firstOrNull { target.type == ContentTargetType.CATALOG && it.id == target.id }?.let(::card)
                ?: throw ReadingRequestException(STATUS_NOT_FOUND)
        }

        override val catalog = CatalogListApi { kind, page, pageSize -> catalogPage(kind, page, pageSize) }

        override val calligraphyClassification = CalligraphyClassification(fixtures::calligraphyClass)

        // QA lists are never stored: the runtime snapshot store holds runtime records only.
        override suspend fun storedInscriptions(): DiscoveryPage? = null

        override suspend fun storeInscriptions(page: DiscoveryPage) = Unit

        override suspend fun storedCalligraphy(): CatalogPage? = null

        override suspend fun storeCalligraphy(page: CatalogPage) = Unit
    }

    /** The Detail records of detail-catalog-scenarios.ts, for every scenario (as the Web harness). */
    val detail: DetailSources = object : DetailSources {
        override suspend fun read(catalogId: String): CatalogDetail =
            fixtures.details.details.firstOrNull { it.id == catalogId } ?: throw ReadingRequestException(STATUS_NOT_FOUND)

        override suspend fun stored(catalogId: String): CatalogDetail? = null

        override suspend fun store(detail: CatalogDetail) = Unit

        override suspend fun forget(catalogId: String) = Unit

        // The QA harness keeps no device history.
        override suspend fun recordOpened(catalogId: String): Boolean = true

        override val currentFeedLayout: FeedLayout? get() = layout()

        override val feedLayout: Flow<FeedLayout> get() = layoutFlow()
    }

    /**
     * Search over the scenario's records: a title or alias containing the submitted keyword, exact
     * matches labelled as such, 20 per page; failures follow the scenario's transport.
     */
    val search: CatalogSearchApi = CatalogSearchApi { query, page, pageSize ->
        val matches = records().mapNotNull { record -> match(record, query)?.let { record to it } }
        val total = matches.size.toLong()
        val offset = ((page - 1) * pageSize).coerceAtMost(total).toInt()
        CatalogSearchPage(
            items = matches.drop(offset).take(pageSize).map { (record, kind) -> searchItem(record, kind) },
            total = total,
            page = page,
            pageSize = pageSize,
            totalPages = if (total == 0L) 0 else ceil(total.toDouble() / pageSize).toLong(),
        )
    }

    companion object {
        private const val STATUS_NOT_FOUND = 404
        private const val STATUS_UNAVAILABLE = 503
        private const val STATUS_UNEXPECTED = 500

        /** A Catalog summary as the card scoped Discover delivers for it. */
        fun card(record: CatalogSummary): ContentCard = ContentCard(
            target = ContentTarget(ContentTargetType.CATALOG, record.id),
            title = record.title,
            aliases = record.aliases,
            authorId = null,
            firstPublishedAt = null,
            kind = when (record.kind) {
                CatalogKind.INSCRIPTION -> ContentKind.INSCRIPTION
                CatalogKind.CALLIGRAPHY -> ContentKind.CALLIGRAPHY
            },
            media = record.representativeMedia?.let { CardMedia(it.id, it.src, it.width, it.height, it.placeholderColor) },
            excerpt = record.summary,
            province = record.province,
        )

        fun match(record: CatalogSummary, query: String): CatalogMatchKind? = when {
            record.title == query -> CatalogMatchKind.TITLE_EXACT
            record.aliases.any { it == query } -> CatalogMatchKind.ALIAS_EXACT
            record.title.contains(query, ignoreCase = true) || record.aliases.any { it.contains(query, ignoreCase = true) } ->
                CatalogMatchKind.TITLE_ALIAS_PARTIAL
            else -> null
        }

        private fun searchItem(record: CatalogSummary, kind: CatalogMatchKind) = CatalogSearchItem(
            id = record.id,
            kind = record.kind,
            title = record.title,
            aliases = record.aliases,
            matchKind = kind,
            periodLabel = record.periodLabel,
            province = record.province,
            representativeMedia = record.representativeMedia,
            summary = record.summary,
        )
    }
}
