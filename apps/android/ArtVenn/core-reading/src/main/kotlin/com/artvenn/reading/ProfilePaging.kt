package com.artvenn.reading

import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.Normalizer
import kotlin.coroutines.cancellation.CancellationException

// Profile content tabs and people lists (N03, N04, N11), ported from
// apps/web/features/authors/profile-list.tsx (load, next, the error rules),
// apps/web/features/authors/people-list.tsx (20 per page, de-duplicated rows) and
// apps/web/features/authors/local-content-list.ts (device lists resolved into cards).

/** Page sizes of the profile lists. */
public object ProfilePageSizes {
    /** 作品, 收藏, 喜欢 and the device lists (收藏, 历史 on the 用户 page). */
    public const val CONTENT: Int = 12

    /** 关注 and 粉丝. */
    public const val PEOPLE: Int = 20
}

/** One page of a profile list: its records in server order and the list's total. */
public data class ProfilePage<T>(public val items: List<T>, public val total: Long)

/**
 * A profile list's reads. Failures are thrown, as a [ReadingRequestException] (with its status)
 * when the Backend answered.
 */
public fun interface ProfilePageSource<T> {
    public suspend fun page(page: Long, pageSize: Int): ProfilePage<T>

    /** A local list can expose individual hits before its final cursor is known. */
    public suspend fun pageWithPreview(
        page: Long,
        pageSize: Int,
        preview: (List<T>) -> Unit,
    ): ProfilePage<T> = page(page, pageSize)
}

/**
 * A failed profile list read. [privateList] is the 404 the Backend gives a private (or
 * unavailable) list: 内容不可用或此列表未公开 with 重试. A 401, 403 or 404 also removes the
 * records shown ([clearsRecords]); any other failure keeps them.
 */
public data class ProfileListFailure(public val kind: ReadingFailure, public val status: Int? = null) {
    public val privateList: Boolean get() = status == 404 || (status == null && kind == ReadingFailure.NOT_FOUND)
    public val clearsRecords: Boolean get() = privateList || status == 401 || status == 403 || status == 410
}

/**
 * The immutable state of a profile list. [page] is the last page loaded (0 before the first
 * answer); [items] are unique by key in server order.
 */
public data class ProfileListState<T>(
    public val pageSize: Int,
    public val items: List<T> = emptyList(),
    public val page: Long = 0,
    public val total: Long = 0,
    public val loading: Boolean = false,
    public val failure: ProfileListFailure? = null,
) {
    /** A confirmed empty result stays visible while it is being revalidated. */
    public val empty: Boolean get() = failure == null && page > 0 && items.isEmpty()

    /** More pages exist (`page * pageSize < total`). */
    public val hasMore: Boolean get() = page > 0 && page * pageSize < total

    /** The near-end trigger may request the next page. */
    public val canLoadMore: Boolean get() = hasMore && !loading && failure == null
}

/**
 * One profile list (`ProfileList` / `PeopleList`): single flight, the next page near the end,
 * and 重试 repeating the failed request. A denied list starts again from page one because its
 * previous pages are no longer valid. Commands launch in [scope] or return null when ignored.
 */
public class ProfileListPaging<T>(
    private val scope: CoroutineScope,
    private val pageSize: Int,
    private val source: ProfilePageSource<T>,
    private val key: (T) -> String,
) {
    private data class Request(val from: Long, val through: Long, val replace: Boolean, val fromPull: Boolean = false)

    private val mutableState = MutableStateFlow(ProfileListState<T>(pageSize))
    public val state: StateFlow<ProfileListState<T>> = mutableState.asStateFlow()
    private var running: Job? = null
    private var pull: Job? = null
    private var failed: Request? = null

    /**
     * Load the list when it becomes active: pages 1 through the last page loaded (at least 1),
     * replacing the records, so privacy and availability are checked again on return.
     */
    public fun load(): Job? = run(Request(1, maxOf(1, mutableState.value.page), replace = true))

    /** A pull starts over at page one. Re-entering a tab still revalidates its whole range. */
    public fun refresh(): Job? = run(Request(1, 1, replace = true, fromPull = true))

    /** A newer revision must be free to revalidate immediately, even if a pull has not answered. */
    public fun cancelRefresh() {
        val job = pull ?: return
        pull = null
        if (running !== job) return
        running = null
        job.cancel()
        mutableState.update { it.copy(loading = false) }
    }

    /** An invalidated reader must also cancel an ordinary activation or a later page. */
    public fun invalidate(clear: Boolean = true) {
        val job = running
        running = null
        pull = null
        failed = null
        job?.cancel()
        mutableState.update { if (clear) ProfileListState(pageSize) else it.copy(loading = false) }
    }

    /** The next page, when [ProfileListState.canLoadMore]. */
    public fun loadMore(): Job? {
        val current = mutableState.value
        if (!current.canLoadMore) return null
        return run(Request(current.page + 1, current.page + 1, replace = false))
    }

    /** 重试: the failed request again, starting from page one after an access refusal. */
    public fun retry(): Job? = failed?.let { run(it) }

    private fun run(request: Request): Job? {
        if (running != null) return null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val before = mutableState.value.items
                val items = ArrayList<T>()
                var total = 0L
                for (page in request.from..request.through) {
                    val result = source.pageWithPreview(page, pageSize) { preview ->
                        if (running === coroutineContext[Job]) {
                            // Keep later pages in place while rechecking an earlier page. An append
                            // retry replaces the previous partial tail, never commits it twice.
                            val base = if (request.replace) items else before.take(((page - 1) * pageSize).toInt())
                            val tail = if (request.replace) before.drop((page * pageSize).toInt()) else emptyList()
                            mutableState.update { it.copy(items = (base + preview + tail).distinctBy(key)) }
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    items += result.items
                    total = result.total
                }
                failed = null
                mutableState.update { old ->
                    old.copy(
                        items = if (request.replace) items.distinctBy(key)
                            else ListReconciliation.append(before.take(((request.from - 1) * pageSize).toInt()), items, key),
                        page = request.through,
                        total = total,
                        loading = false,
                        failure = null,
                    )
                }
            } catch (cancelled: CancellationException) {
                if (running === coroutineContext[Job]) mutableState.update { it.copy(loading = false) }
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                val failure = ProfileListFailure(error.readingFailure(), (error as? ReadingRequestException)?.status)
                failed = if (failure.clearsRecords) request.copy(from = 1, through = 1, replace = true) else request
                mutableState.update { old ->
                    if (failure.clearsRecords) old.copy(items = emptyList(), page = 0, total = 0, loading = false, failure = failure)
                    else old.copy(loading = false, failure = failure)
                }
            } finally {
                if (running === coroutineContext[Job]) {
                    running = null
                    pull = null
                }
            }
        }
        running = job
        if (request.fromPull) pull = job
        mutableState.update { it.copy(loading = true, failure = null) }
        job.start()
        return job
    }
}

/** Resolving device favorites and history into cards (`resolveLocalContent`). */
public object DeviceContentList {
    private class Answer(val slot: Int, val live: Result<ContentCard>? = null, val saved: ContentCard? = null)

    /** At most this many card reads are in flight. */
    public const val BATCH_SIZE: Int = 12

    /**
     * Prepared for A2b (A2a pages through [resolvePage] and has no caller of this whole-list read;
     * A2b's review re-examines it with [DeviceFavoriteBatch]).
     *
     * Read the card of every target, in order, in sequential batches of [BATCH_SIZE] read in
     * parallel. A 404 skips that entry; any other failure fails the whole list (it is rethrown),
     * so an uncertain answer never becomes a partial collection, and the targets are never
     * changed. Cards of an unfamiliar target type are left out (D24). [search] (trimmed, NFKC,
     * lower case, matched in the title or an alias) and [kind] (null for all) filter the
     * resolved cards; the profile passes neither. Returns an empty list once [stillCurrent]
     * turns false before a batch.
     */
    public suspend fun resolve(
        targets: List<ContentTarget>,
        reader: ContentCardReader,
        search: String = "",
        kind: ContentKind? = null,
        stillCurrent: () -> Boolean = { true },
    ): List<ContentCard> {
        val needle = fold(JsText.trim(search))
        val items = ArrayList<ContentCard>()
        for (batch in targets.chunked(BATCH_SIZE)) {
            if (!stillCurrent()) return emptyList()
            val cards = coroutineScope {
                batch.map { target ->
                    async {
                        try {
                            reader.card(target)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            if (error.readingFailure() == ReadingFailure.NOT_FOUND) null else throw error
                        }
                    }
                }.awaitAll()
            }
            for (card in cards) {
                if (card == null || card.target.type == ContentTargetType.UNKNOWN) continue
                if (kind != null && card.kind != kind) continue
                if (needle.isNotEmpty() && (listOf(card.title) + card.aliases).none { fold(it).contains(needle) }) continue
                items += card
            }
        }
        return items
    }

    /**
     * One page of a device list read frugally (D22, the backend cost boundary; the Web resolves
     * the whole list): read [targets] in order from [from] until [count] cards are collected or
     * the list ends. Each round reads only as many entries as cards are still missing (so at most
     * [BATCH_SIZE] reads are in flight), in parallel; a 404 skips its entry, any other failure
     * fails the page (it is rethrown) and nothing is consumed. Cards of an unfamiliar target type
     * are left out (D24). The result keeps the next unread position.
     */
    public suspend fun resolvePage(
        targets: List<ContentTarget>,
        from: Int,
        count: Int,
        reader: ContentCardReader,
        cached: (ContentTarget) -> ContentCard? = { null },
        preview: (List<ContentCard>) -> Unit = {},
        stored: suspend (ContentTarget) -> ContentCard? = { null },
    ): DeviceListPage {
        require(count in 1..BATCH_SIZE)
        val items = ArrayList<ContentCard>()
        var next = from.coerceIn(0, targets.size)
        while (items.size < count && next < targets.size) {
            val batch = targets.subList(next, minOf(targets.size, next + count - items.size))
            // A single receiver owns the slots. The order of network completions cannot
            // change the order of the device list. A transient miss never advances its cursor.
            val slots = batch.map { target -> cached(target)?.takeIf { it.target == target } }.toMutableList()
            if (slots.any { it != null }) preview(items + slots.filterNotNull())
            coroutineScope {
                val replies = Channel<Answer>(batch.size * 2)
                val confirmed = BooleanArray(batch.size)
                val disk = batch.indices.filter { slots[it] == null }.map { index ->
                    launch {
                        val value = try {
                            stored(batch[index])
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        replies.trySend(Answer(index, saved = value))
                    }.also { job ->
                        job.invokeOnCompletion { if (it != null) replies.trySend(Answer(index)) }
                    }
                }
                for ((index, target) in batch.withIndex()) launch {
                    val answer = try {
                        Result.success(reader.card(target))
                    } catch (cancelled: CancellationException) {
                        replies.close(cancelled)
                        throw cancelled
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                    replies.send(Answer(index, live = answer))
                }
                var failure: Throwable? = null
                var remaining = batch.size
                repeat(batch.size + disk.size) {
                    if (remaining == 0 && failure == null) return@repeat
                    val reply = replies.receive()
                    currentCoroutineContext().ensureActive()
                    val index = reply.slot
                    val answer = reply.live
                    if (answer == null) {
                        if (!confirmed[index] && reply.saved?.target == batch[index]) {
                            slots[index] = reply.saved
                            preview(items + slots.filterNotNull())
                        }
                        return@repeat
                    }
                    remaining--
                    val error = answer.exceptionOrNull()
                    val status = (error as? ReadingRequestException)?.status
                    val card = answer.getOrNull()
                    when {
                        error != null && (status == 401 || status == 403) -> throw error
                        error != null && (error.readingFailure() == ReadingFailure.NOT_FOUND || status == 410) ->
                            slots[index] = null
                        error != null -> {
                            failure = failure ?: error
                            return@repeat
                        }
                        card?.target?.type == ContentTargetType.UNKNOWN -> slots[index] = null
                        card?.target != batch[index] -> {
                            slots[index] = null
                            failure = failure ?: ReadingRequestException(ReadingFailure.INVALID_RESPONSE)
                        }
                        else -> slots[index] = card
                    }
                    confirmed[index] = true
                    preview(items + slots.filterNotNull())
                }
                disk.forEach { it.cancel() }
                failure?.let { throw it }
            }
            next += batch.size
            items += slots.filterNotNull()
        }
        return DeviceListPage(items, next, ended = next >= targets.size)
    }

    private fun fold(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase()
}

/** A page of a device list: its cards, the next unread entry, and whether the list ended there. */
public data class DeviceListPage(
    public val items: List<ContentCard>,
    public val next: Int,
    public val ended: Boolean,
)

/**
 * A device list (收藏 or 历史 on the 用户 page) as a [ProfilePageSource], read frugally (D22):
 * page 1 reads the stored targets afresh through [targets] and each page resolves only the
 * entries it shows ([DeviceContentList.resolvePage]), keeping the next unread position for the
 * following page, so activating a tab reads about 12 cards instead of the whole list. A page
 * asked again (重试, or a reload of pages 1 through n) starts where it started before. While
 * unread entries remain the reported total is one more than the cards collected (more pages
 * exist); once the list ends it is exact. Reloading page 1 reads the stored list again, so a
 * removed favorite or a withdrawn record leaves the list.
 */
public class DeviceCardPages(
    private val targets: suspend () -> List<ContentTarget>,
    private val reader: ContentCardReader,
    private val cached: (ContentTarget) -> ContentCard?,
    private val stored: suspend (ContentTarget) -> ContentCard? = { null },
) : ProfilePageSource<ContentCard> {
    public constructor(targets: suspend () -> List<ContentTarget>, reader: ContentCardReader) :
        this(targets, reader, { null })

    /** Where a page starts: the entry to read first and the cards on the pages before it. */
    private data class Start(val entry: Int, val cardsBefore: Long)

    @Volatile
    private var snapshot: List<ContentTarget> = emptyList()

    @Volatile
    private var starts: Map<Long, Start> = emptyMap()

    override suspend fun page(page: Long, pageSize: Int): ProfilePage<ContentCard> =
        pageWithPreview(page, pageSize) {}

    override suspend fun pageWithPreview(
        page: Long,
        pageSize: Int,
        preview: (List<ContentCard>) -> Unit,
    ): ProfilePage<ContentCard> {
        if (page <= 1L) {
            val fresh = targets()
            currentCoroutineContext().ensureActive()
            snapshot = fresh
            starts = mapOf(1L to Start(0, 0))
        }
        val start = starts[page] ?: return ProfilePage(emptyList(), starts.values.maxOfOrNull { it.cardsBefore } ?: 0)
        val result = DeviceContentList.resolvePage(snapshot, start.entry, pageSize, reader, cached, preview, stored)
        currentCoroutineContext().ensureActive()
        val collected = start.cardsBefore + result.items.size
        starts = starts + (page + 1 to Start(result.next, collected))
        return ProfilePage(result.items, if (result.ended) collected else collected + 1)
    }
}
