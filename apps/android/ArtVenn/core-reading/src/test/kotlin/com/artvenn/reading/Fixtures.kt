package com.artvenn.reading

import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.DiscoverQueueRequest
import com.artvenn.model.RankingVersion

/** A synthetic resume token for fixtures only. */
internal const val SYNTHETIC_RESUME_TOKEN = "synthetic_resume_token_for_fixtures_only_00"

internal const val QUEUE_ID = "6f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"

internal fun catalogCard(id: String, title: String = id): ContentCard = ContentCard(
    target = ContentTarget(ContentTargetType.CATALOG, id),
    title = title,
    aliases = emptyList(),
    authorId = null,
    firstPublishedAt = null,
    kind = ContentKind.INSCRIPTION,
    media = null,
)

internal fun unknownCard(id: String): ContentCard =
    catalogCard(id).copy(target = ContentTarget(ContentTargetType.UNKNOWN, id))

/** The DQT fixture card for ordinal [n]. */
internal fun fixtureCard(n: Long): ContentCard = catalogCard("fixture-$n", "测试$n")

internal fun queuePage(
    items: List<ContentCard>,
    ordinals: List<Long>,
    hasMore: Boolean,
    queue: String = QUEUE_ID,
    created: Boolean = false,
): DiscoverQueuePage {
    val resume = if (created) SYNTHETIC_RESUME_TOKEN else null
    return DiscoverQueuePage(items, ordinals, hasMore, queue, RankingVersion.OPEN, resume)
}

/** The fake queue server of discover-queue-state.test.ts (`serve`). */
internal class FakeQueueServer(var total: Int = 13) : DiscoverQueueApi {
    var generation = 0
    val requests = mutableListOf<DiscoverQueueRequest>()
    val withdrawn = mutableSetOf<Long>()
    var failNext: Exception? = null
    var transform: (Long) -> ContentCard = ::fixtureCard

    override suspend fun serve(request: DiscoverQueueRequest): DiscoverQueuePage {
        requests += request
        failNext?.let {
            failNext = null
            throw it
        }
        if (request.queue == null) generation++
        val rows = (1L..total).filter { it > request.after && it !in request.passed && it !in withdrawn }
        val page = rows.take(request.pageSize)
        return queuePage(
            items = page.map(transform),
            ordinals = page,
            hasMore = rows.size > page.size,
            queue = request.queue ?: QUEUE_ID,
            created = request.queue == null,
        )
    }
}

/** A device store backed by one string. */
internal class MemoryProgressStore : DiscoverProgressStore {
    var value: String? = null
    var failReads = false
    var failWrites = false
    var writes = 0

    override suspend fun read(): String? {
        if (failReads) throw IllegalStateException("storage blocked")
        return value
    }

    override suspend fun write(value: String?) {
        if (failWrites) throw IllegalStateException("storage full")
        writes++
        this.value = value
    }
}
