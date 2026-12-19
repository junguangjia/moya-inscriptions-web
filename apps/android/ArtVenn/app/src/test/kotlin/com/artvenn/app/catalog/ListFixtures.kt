package com.artvenn.app.catalog

import com.artvenn.app.data.ListSources
import com.artvenn.model.CardMedia
import com.artvenn.model.CatalogFilterOptions
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogMedia
import com.artvenn.model.CatalogPage
import com.artvenn.model.CatalogSummary
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoveryPage
import com.artvenn.model.MediaKind
import com.artvenn.reading.CatalogListApi
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.ScopedDiscoverApi
import com.artvenn.reading.ScopedDiscoverQuery
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlin.math.ceil

// Synthetic fixtures for the 碑刻 and 书帖 tests; no real records, media or network.

internal const val SEQUENCE_ONE = "0f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
internal const val SEQUENCE_TWO = "1f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"

internal fun inscription(id: String, title: String = "合成碑刻$id", width: Long = 600, height: Long = 800, province: String? = null) = ContentCard(
    target = ContentTarget(ContentTargetType.CATALOG, id),
    title = title,
    aliases = emptyList(),
    authorId = null,
    firstPublishedAt = null,
    kind = ContentKind.INSCRIPTION,
    media = CardMedia(id = "media-$id", src = "https://media.example.test/$id.webp", width = width, height = height),
    province = province,
)

internal fun discoveryPage(vararg cards: ContentCard, hasMore: Boolean = false, nextAfter: Long = cards.size.toLong(), sequence: String = SEQUENCE_ONE) =
    DiscoveryPage(items = cards.toList(), hasMore = hasMore, nextAfter = nextAfter, sequence = sequence)

internal fun calligraphy(id: String, title: String = "合成书帖$id", kind: CatalogKind = CatalogKind.CALLIGRAPHY, width: Long = 600, height: Long = 800) = CatalogSummary(
    id = id,
    kind = kind,
    title = title,
    aliases = emptyList(),
    periodLabel = "宋",
    province = "浙江省",
    representativeMedia = CatalogMedia(
        id = "media-$id",
        kind = MediaKind.IMAGE,
        src = "https://media.example.test/$id.webp",
        alt = title,
        width = width,
        height = height,
    ),
)

internal fun catalogPage(page: Long, items: List<CatalogSummary>, total: Long = 55, pageSize: Int = 24) = CatalogPage(
    items = items,
    total = total,
    page = page,
    pageSize = pageSize,
    totalPages = if (total == 0L) 0 else ceil(total.toDouble() / pageSize).toLong(),
)

/**
 * A ViewModel scope on the test's scheduler that the test does not wait for at its end (the
 * 书帖 state is shared eagerly and never completes); `advanceUntilIdle` runs its work.
 */
internal fun TestScope.modelScope(): CoroutineScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())

/** A scripted answer: a value or a failure. */
internal sealed interface Answer<out T> {
    data class Value<T>(val value: T) : Answer<T>

    data class Failure(val failure: ReadingFailure, val status: Int? = null) : Answer<Nothing>
}

internal fun <T> Answer<T>.get(): T = when (this) {
    is Answer.Value -> value
    is Answer.Failure -> throw ReadingRequestException(failure, status)
}

/**
 * Fake list sources: each read takes the next scripted answer (suspending until [gate] lets it
 * through, when set) and records its request; snapshots live in memory.
 */
internal class FakeListSources(
    var stored: DiscoveryPage? = null,
    var storedCatalog: CatalogPage? = null,
) : ListSources {
    override var filterOptions: (suspend (CatalogKind) -> CatalogFilterOptions)? = null
    val discoverAnswers = ArrayDeque<Answer<DiscoveryPage>>()
    val catalogAnswers = ArrayDeque<Answer<CatalogPage>>()
    val cardAnswers = HashMap<String, Answer<ContentCard>>()
    val queries = CopyOnWriteArrayList<ScopedDiscoverQuery>()
    val catalogRequests = CopyOnWriteArrayList<Triple<CatalogKind, Long, Int>>()
    val cardRequests = CopyOnWriteArrayList<String>()
    val writes = CopyOnWriteArrayList<Any>()
    var gate: (suspend () -> Unit)? = null

    override val discover = ScopedDiscoverApi { query ->
        queries += query
        gate?.invoke()
        discoverAnswers.removeFirst().get()
    }

    override val cards = ContentCardReader { target ->
        cardRequests += target.id
        cardAnswers.getValue(target.id).get()
    }

    override val catalog = CatalogListApi { kind, page, pageSize ->
        catalogRequests += Triple(kind, page, pageSize)
        gate?.invoke()
        catalogAnswers.removeFirst().get()
    }

    override suspend fun storedInscriptions(): DiscoveryPage? = stored

    override suspend fun storeInscriptions(page: DiscoveryPage) {
        stored = page
        writes += page
    }

    override suspend fun storedCalligraphy(): CatalogPage? = storedCatalog

    override suspend fun storeCalligraphy(page: CatalogPage) {
        storedCatalog = page
        writes += page
    }
}
