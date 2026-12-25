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
public data class ProfilePage<T>(
    public val items: List<T>,
    public val total: Long,
    /** Author-only works may be opened, but must not expose public interaction actions. */
    public val ownerOnly: Set<T> = emptySet(),
)

/**
 * A profile list's reads. Failures are thrown, as a [ReadingRequestException] (with its status)
 * when the Backend answered.
 */
public fun interface ProfilePageSource<T> {
    public suspend fun page(page: Long, pageSize: Int): ProfilePage<T>

    /** Device cursors can be reused only if their local order and live cards still match. */
    public suspend fun stillCurrent(items: List<T>): Boolean = false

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
    /** Author-only works may be opened, but must not expose public interaction actions. */
    public val ownerOnly: Set<T> = emptySet(),
    public val appending: Boolean = false,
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
    private val elapsed: () -> Long = { System.nanoTime() / 1_000_000L },
    private val key: (T) -> String,
) {
    private data class Request(
        val from: Long,
        val through: Long,
        val replace: Boolean,
        val anchor: Int? = null,
        val checkLocal: Boolean = false,
    )

    // Keep page boundaries even when the server repeats a key or an unknown row is omitted.
    private var pages = emptyList<ProfilePage<T>>()
    private var checkedAt: Long? = null
    private var startedAt: Long? = null

    private val mutableState = MutableStateFlow(ProfileListState<T>(pageSize))
    public val state: StateFlow<ProfileListState<T>> = mutableState.asStateFlow()
    private var running: Job? = null
    private var failed: Request? = null

    /** Explicitly reconcile the loaded range, including device lists with local cursors. */
    public fun load(): Job? = run(Request(1, maxOf(1, mutableState.value.page), replace = true))

    /** Unlike server pages, a device list may have changed locally while it was covered. */
    public fun resumeDevice(): Job? {
        val state = mutableState.value
        if (state.failure != null || checkedAt?.let { elapsed() - it in 0L until REUSE_MILLIS } != true) return load()
        return run(Request(1, maxOf(1, state.page), replace = true, checkLocal = true))
    }

    /**
     * An ordinary return to a server grid reuses a recent answer. Later, check the head and
     * the page under the reader. Only a changed sequence requires rebuilding the pages down to it.
     * Independently expire the original window so an untouched tail cannot live indefinitely.
     */
    public fun resume(firstVisibleIndex: Int = 0): Job? {
        if (running != null) return null
        val now = elapsed()
        if (startedAt?.let { now - it !in 0L until 30L * 60 * 1000 } == true) invalidate()
        val state = mutableState.value
        val checked = checkedAt
        if (state.failure != null || checked == null) return load()
        if (now - checked in 0L until REUSE_MILLIS) return null
        return run(Request(1, maxOf(1, state.page), replace = true, anchor = firstVisibleIndex.coerceAtLeast(0)))
    }

    /** A pull always starts over at page one. */
    public fun refresh(): Job? = run(Request(1, 1, replace = true))

    /**
     * An invalidated reader must also cancel an ordinary activation or a later page. Without
     * [clear] the pages stay, and the next [resume] checks the head and the visible page.
     */
    public fun invalidate(clear: Boolean = true) {
        val job = running
        running = null
        failed = null
        checkedAt = if (clear) null else checkedAt?.minus(REUSE_MILLIS)
        if (clear) {
            pages = emptyList()
            startedAt = null
        }
        job?.cancel()
        mutableState.update { if (clear) ProfileListState(pageSize) else it.copy(loading = false, appending = false) }
    }

    /** The next page, when [ProfileListState.canLoadMore]. */
    public fun loadMore(): Job? {
        val current = mutableState.value
        if (!current.canLoadMore) return null
        return run(Request(current.page + 1, current.page + 1, replace = false))
    }

    /** 重试: the failed request again, starting from page one after an access refusal. */
    public fun retry(): Job? = failed?.let { run(it.copy(checkLocal = false)) }

    private fun run(request: Request): Job? {
        if (running != null) return null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val before = mutableState.value
                if (request.checkLocal && source.stillCurrent(before.items)) {
                    currentCoroutineContext().ensureActive()
                    // Do not extend the age of the last server confirmation.
                    mutableState.update { it.copy(loading = false, appending = false) }
                    return@launch
                }
                // Replacing page one resets the device cursor even if a later read fails.
                if (request.replace) checkedAt = null
                val next = if (request.replace) mutableListOf<ProfilePage<T>>() else pages.toMutableList()
                var anchor = request.anchor?.let { (it / pageSize).coerceAtMost(pages.lastIndex) } ?: 0
                // When de-duplication made the list sparse, locate the anchor by identity.
                if (request.anchor != null && anchor > 0) {
                    before.items.getOrNull(request.anchor)?.let { item ->
                        val id = key(item)
                        anchor = pages.indexOfFirst { page -> page.items.any { key(it) == id } }.coerceAtLeast(0)
                    }
                }
                suspend fun fetch(page: Long): ProfilePage<T> {
                    val result = source.pageWithPreview(page, pageSize) { preview ->
                        if (running === coroutineContext[Job]) {
                            val base = next.flatMap { it.items }
                            val tail = if (request.replace) before.items.drop((page * pageSize).toInt()) else emptyList()
                            mutableState.update { it.copy(items = (base + preview + tail).distinctBy(key)) }
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    return result
                }
                fun unchanged(index: Int, fresh: ProfilePage<T>): Boolean =
                    fresh.total == before.total && fresh.items.map(key) == pages[index].items.map(key)

                val first = fetch(request.from)
                val stableHead = request.anchor != null && pages.isNotEmpty() && unchanged(0, first)
                val visible = if (stableHead && anchor > 0) fetch(anchor + 1L) else null
                val reuse = stableHead && (visible == null || unchanged(anchor, visible))
                if (reuse) {
                    next += pages
                    next[0] = first
                    if (visible != null) next[anchor] = visible
                } else {
                    next += first
                    // A changed sequence is rebuilt only down to the page under the reader;
                    // later pages are read again on demand by [loadMore].
                    val through = if (request.anchor != null) minOf(request.through, anchor + 1L) else request.through
                    var page = request.from
                    while (page < through && page * pageSize < next.last().total) {
                        page++
                        next += if (visible != null && page == anchor + 1L) visible else fetch(page)
                    }
                }
                val total = next.last().total
                // A shrinking total can also arrive while appending a now missing last page.
                val last = if (total <= 0L) 1L else (total - 1L) / pageSize + 1L
                pages = next.take(minOf(last, next.size.toLong()).toInt())
                val seen = HashSet<String>()
                val items = ArrayList<T>()
                val ownerOnly = mutableSetOf<T>()
                for (page in pages) for (item in page.items) {
                    if (items.size.toLong() < total && seen.add(key(item))) {
                        items += item
                        if (item in page.ownerOnly) ownerOnly += item
                    }
                }
                if (request.replace) {
                    checkedAt = elapsed()
                    if (!reuse) startedAt = checkedAt
                }
                failed = null
                mutableState.value = ProfileListState(pageSize, items, pages.size.toLong(), total, ownerOnly = ownerOnly)
            } catch (cancelled: CancellationException) {
                if (running === coroutineContext[Job]) mutableState.update { it.copy(loading = false, appending = false) }
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                val failure = ProfileListFailure(error.readingFailure(), (error as? ReadingRequestException)?.status)
                if (failure.clearsRecords) {
                    pages = emptyList()
                    startedAt = null
                    checkedAt = null
                }
                failed = if (failure.clearsRecords) request.copy(from = 1, through = 1, replace = true) else request
                mutableState.update { old ->
                    if (failure.clearsRecords) ProfileListState(pageSize, failure = failure)
                    else old.copy(loading = false, failure = failure, appending = false)
                }
            } finally {
                if (running === coroutineContext[Job]) {
                    running = null
                }
            }
        }
        running = job
        mutableState.update { it.copy(loading = true, failure = null, appending = !request.replace) }
        job.start()
        return job
    }

    private companion object {
        /** A confirmed answer is reused this long; then the head and the visible page are checked. */
        const val REUSE_MILLIS = 30_000L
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

    override suspend fun stillCurrent(items: List<ContentCard>): Boolean {
        if (items.isEmpty() || cached(items.first().target) == null) return false
        val current = targets()
        currentCoroutineContext().ensureActive()
        return current == snapshot && items.all { cached(it.target) == it }
    }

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
