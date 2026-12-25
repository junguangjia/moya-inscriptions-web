package com.artvenn.app.discover

import com.artvenn.app.data.DiscoverSources
import com.artvenn.model.CardGalleryItem
import com.artvenn.model.CardMedia
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoverInterestOption
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.DiscoverQueueRequest
import com.artvenn.model.InterestDimension
import com.artvenn.model.RankingVersion
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.DiscoverProgressStore
import com.artvenn.reading.DiscoverQueueApi
import com.artvenn.reading.DiscoverSnapshot
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

// Synthetic fixtures for the 发现 tests; no real records, media, tokens or network.

internal const val QUEUE_ONE = "6f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
internal const val QUEUE_TWO = "7f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"

/** A synthetic resume value (43 characters, as the Backend's), for fixtures only. */
internal const val SYNTHETIC_RESUME_ONE = "synthetic_resume_one_aaaaaaaaaaaaaaaaaaaaaa"
internal const val SYNTHETIC_RESUME_TWO = "synthetic_resume_two_bbbbbbbbbbbbbbbbbbbbbb"

/** A Catalog item with one image. */
internal fun catalogItem(id: String, title: String = "合成碑刻$id", province: String? = "山东省") = ContentCard(
    target = ContentTarget(ContentTargetType.CATALOG, id),
    title = title,
    aliases = emptyList(),
    authorId = null,
    firstPublishedAt = null,
    kind = ContentKind.INSCRIPTION,
    media = CardMedia(id = "media-$id", src = "https://media.example.test/$id.webp", width = 600, height = 800),
    province = province,
)

/** A work with an optional gallery and excerpt; without [authorId] its post has no author header. */
internal fun workItem(
    id: String,
    title: String = "合成作品$id",
    excerpt: String? = null,
    images: Int = 1,
    published: String? = null,
    live: Boolean? = null,
    authorId: String? = null,
): ContentCard {
    val gallery = List(images) { CardGalleryItem("media-$id-$it", "https://media.example.test/$id-$it.webp", 600, 800) }
    return ContentCard(
        target = ContentTarget(ContentTargetType.WORK, id),
        title = title,
        aliases = emptyList(),
        authorId = authorId,
        firstPublishedAt = published,
        kind = ContentKind.CALLIGRAPHY,
        media = gallery.firstOrNull()?.let { CardMedia(it.id, it.src, it.width, it.height) },
        excerpt = excerpt,
        gallery = gallery.takeIf { it.isNotEmpty() },
        live = live,
    )
}

internal fun option(dimension: InterestDimension, value: String) = DiscoverInterestOption(dimension, value, value, 3)

internal val FOUR_OPTIONS = listOf(
    option(InterestDimension.CATEGORY, "碑刻"),
    option(InterestDimension.SCRIPT, "楷书"),
    option(InterestDimension.SCRIPT, "隶书"),
    option(InterestDimension.ERA, "唐"),
)

/**
 * Fake 发现 sources. The queue answers like the Web test's fake server (`serve` of
 * discover-queue-state.test.ts): rows 1..[total] above `after` and not passed, [pageSize] at a
 * time, a resume value only on creation; [serve] replaces it for a scripted answer and
 * [failures] fails the next requests in order. [refusals] fails the next requests as a refused
 * account's queue (B20: a 409 with [guestRestart] raised, as the app's sources do after the
 * identity re-check). Storage and preferences live in memory.
 */
internal class FakeDiscoverSources(
    var total: Int = 13,
    initial: DevicePreferences = DevicePreferences(),
) : DiscoverSources {
    val requests = CopyOnWriteArrayList<DiscoverQueueRequest>()
    val failures = ArrayDeque<ReadingRequestException>()
    var refusals = 0
    val restartFlow = MutableStateFlow(false)
    var generation = 0
    var card: (Long) -> ContentCard = { workItem("w$it", "作品 $it") }
    var serve: ((DiscoverQueueRequest) -> DiscoverQueuePage)? = null
    var gate: (suspend () -> Unit)? = null
    val queues = ArrayDeque(listOf(QUEUE_ONE to SYNTHETIC_RESUME_ONE, QUEUE_TWO to SYNTHETIC_RESUME_TWO))

    val cardAnswers = HashMap<String, ContentCard?>()
    val cardRequests = CopyOnWriteArrayList<String>()

    /** Holds each card read (after it is recorded) until it returns. */
    var cardGate: (suspend () -> Unit)? = null

    var options: List<DiscoverInterestOption>? = emptyList()
    var optionRequests = 0

    val preferenceFlow = MutableStateFlow(initial)
    val preferenceWrites = CopyOnWriteArrayList<DiscoverPreferences>()

    var snapshot: DiscoverSnapshot? = null
    val snapshotWrites = CopyOnWriteArrayList<DiscoverSnapshot>()

    val store = MemoryProgress()

    /** The revalidations due (A2b ruling 15): bump it as a block, an unblock or an identity change would. */
    val revalidationFlow = MutableStateFlow(0L)

    /** Another source of the revalidations (a real [com.artvenn.app.data.RevisionBus]'s count), instead of [revalidationFlow]. */
    var revalidationSource: Flow<Long>? = null

    override val revalidations: Flow<Long> get() = revalidationSource ?: revalidationFlow

    /** The works refused or withdrawn for the reader (a real [com.artvenn.app.data.RevisionBus]'s). */
    var refusalSource: Flow<String> = kotlinx.coroutines.flow.emptyFlow()

    override val refusedWorks: Flow<String> get() = refusalSource

    override val progressStore: DiscoverProgressStore get() = store

    override val guestRestart: StateFlow<Boolean> get() = restartFlow

    override fun guestRestartStarted() {
        restartFlow.value = false
    }

    override val queue = DiscoverQueueApi { request ->
        requests += request
        restartFlow.value = false
        gate?.invoke()
        if (refusals > 0) {
            refusals--
            restartFlow.value = true
            throw ReadingRequestException(ReadingFailure.CONFLICT, 409)
        }
        failures.removeFirstOrNull()?.let { throw it }
        serve?.invoke(request) ?: defaultServe(request)
    }

    override val cards = ContentCardReader { target ->
        cardRequests += target.id
        cardGate?.invoke()
        if (!cardAnswers.containsKey(target.id)) throw ReadingRequestException(ReadingFailure.NETWORK)
        cardAnswers[target.id] ?: throw ReadingRequestException(ReadingFailure.NOT_FOUND, 404)
    }

    override val preferences = preferenceFlow

    override val latestPreferences: DevicePreferences get() = preferenceFlow.value

    override val privacyPolicyUrl: String = "http://127.0.0.1:3000/policies/privacy"

    override suspend fun interestOptions(): List<DiscoverInterestOption> {
        optionRequests++
        return options ?: throw ReadingRequestException(ReadingFailure.NETWORK)
    }

    override suspend fun setDiscoverPreferences(preferences: DiscoverPreferences) {
        preferenceWrites += preferences
        preferenceFlow.update { it.copy(discover = preferences) }
    }

    override suspend fun storedSnapshot(): DiscoverSnapshot? = snapshot

    override suspend fun storeSnapshot(snapshot: DiscoverSnapshot) {
        snapshotWrites += snapshot
        this.snapshot = snapshot
    }

    private val created = HashMap<String, String>()

    private fun defaultServe(request: DiscoverQueueRequest): DiscoverQueuePage {
        val creating = request.queue == null
        val queueId = if (creating) {
            generation++
            val (id, resume) = queues.removeFirstOrNull() ?: ("queue-$generation" to "synthetic_resume_$generation")
            created[id] = resume
            id
        } else {
            request.queue!!
        }
        val rows = (1L..total).filter { it > request.after && it !in request.passed }
        val page = rows.take(request.pageSize)
        // Positional: items, ordinals, hasMore, queue, ranking version, the resume value on creation.
        return DiscoverQueuePage(page.map(card), page, rows.size > page.size, queueId, RankingVersion.OPEN, created[queueId].takeIf { creating })
    }
}

/** The device queue record as one string in memory. */
internal class MemoryProgress : DiscoverProgressStore {
    var value: String? = null

    override suspend fun read(): String? = value

    override suspend fun write(value: String?) {
        this.value = value
    }
}
