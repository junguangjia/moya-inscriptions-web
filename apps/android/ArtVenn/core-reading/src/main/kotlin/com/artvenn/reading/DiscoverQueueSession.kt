package com.artvenn.reading

import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.DiscoverQueueRequest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/**
 * Device storage for the Discover queue record: one string, written off the main
 * thread by the implementation. Any exception means the storage is unavailable;
 * the session then keeps the record in memory for the life of the process, so
 * the feed still pages, and the next launch starts a new queue (M14).
 */
public interface DiscoverProgressStore {
    public suspend fun read(): String?

    /** Replace the stored text; null removes it. */
    public suspend fun write(value: String?)
}

/**
 * `POST v1/community/discover/queue`. Failures are thrown, as a
 * [ReadingRequestException] when the Backend answered.
 */
public fun interface DiscoverQueueApi {
    public suspend fun serve(request: DiscoverQueueRequest): DiscoverQueuePage
}

/** The list a load continues: its queue and the highest ordinal it holds. */
public data class DiscoverCursorRef(public val queue: String, public val after: Long)

/** A loaded page with the start of the list it belongs to. [replace] is true for a new list. */
public class DiscoverLoadResult(
    public val page: DiscoverQueuePage,
    public val start: DiscoverListStart,
    public val replace: Boolean,
)

/** Another writer replaced the stored queue during a first load (`发现列表已更新，请重试` on the Web). */
public class DiscoverListChangedException : Exception("Discover list changed")

/**
 * The queue session of one process: the stored record, the passed state and the
 * load sequence of `loadDiscoverPage`, for a signed-out reader. Every
 * read-modify-write of the record runs under one lock, so concurrent saves never
 * lower each other's progress.
 */
public class DiscoverQueueSession(
    private val store: DiscoverProgressStore,
    private val api: DiscoverQueueApi,
) {
    private val lock = Mutex()
    private var memory: DiscoverQueueRecord? = null
    private var storageUnavailable = false

    /** False once the device storage failed; the record then lives in memory only. */
    public val storageAvailable: Boolean get() = !storageUnavailable

    /** The stored progress of the guest queue, if any. */
    public suspend fun storedProgress(): DiscoverListStart? =
        change { it }?.takeIf { it.owner == null }?.let { DiscoverListStart.of(it.queue, it.progress) }

    /**
     * `savePassed`: merge [ordinals] into the record when it still belongs to
     * [queue]. Returns the resulting stored progress, which may belong to another
     * queue, or null when there is no record.
     */
    public suspend fun savePassed(queue: String, ordinals: Collection<Long>): DiscoverListStart? =
        change { old ->
            if (old == null || old.queue != queue) return@change old
            val merged = DiscoverProgress.merge(old.progress, ordinals)
            if (merged.after == old.after && merged.passed == old.passed) old
            else old.copy(after = merged.after, passed = merged.passed)
        }?.let { DiscoverListStart.of(it.queue, it.progress) }

    /**
     * `loadDiscoverPage` for a guest. [cursor] is the shown list's queue and
     * highest ordinal, [start] its start, [reset] asks for a new queue (再看一轮 or
     * a restart after a refusal).
     *
     * - A cursor on the stored queue continues it (`after` = the cursor).
     * - Otherwise the list starts from the stored progress: the Backend returns
     *   the delivered cards not yet passed, in ordinal order, then new ones.
     * - A stored queue refused at load (409) is replaced once by a new queue.
     * - A stored queue that returns nothing at load restarts once as a new queue;
     *   an empty new queue is returned as it is.
     * - A refusal while continuing is thrown.
     *
     * Unlike the Web, a 401 is not repeated: no failed request is retried
     * automatically, and A1 ruling 8 shows the unavailable state.
     */
    public suspend fun load(
        cursor: DiscoverCursorRef?,
        start: DiscoverListStart?,
        reset: Boolean,
        preferences: DiscoverPreferences,
    ): DiscoverLoadResult {
        val before = change { it }
        var device = before?.takeIf { it.owner == null }
        val continuing = cursor != null && !reset && device?.queue == cursor.queue
        val existingStart = start?.takeIf { it.queue == device?.queue }
        var progress = when {
            reset || device == null -> DiscoverProgress.INITIAL
            continuing && existingStart != null -> existingStart.progress
            else -> device.progress
        }
        var replace = !continuing
        if (reset) device = null

        suspend fun call(active: DiscoverQueueRecord?, from: DiscoverProgress, after: Long): DiscoverQueuePage =
            api.serve(DiscoverRequests.queue(preferences, after, from.passed, active))

        var page = try {
            call(device, progress, if (continuing) cursor.after else progress.after)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (error.readingFailure() != ReadingFailure.CONFLICT || continuing || device == null) throw error
            device = null
            progress = DiscoverProgress.INITIAL
            replace = true
            call(null, progress, 0)
        }
        currentCoroutineContext().ensureActive()
        if (!continuing && device != null && page.items.isEmpty() && !page.hasMore) {
            progress = DiscoverProgress.INITIAL
            replace = true
            page = call(null, progress, 0)
        }
        currentCoroutineContext().ensureActive()
        val served = page
        val accepted = change { old ->
            when {
                old != null && old.queue != before?.queue && old.queue != served.queue -> old
                served.token != null -> DiscoverQueueRecord(served.queue, served.token!!, null, 0, emptyList())
                old != null && old.queue == served.queue -> if (old.owner == null) old else old.copy(owner = null)
                else -> old
            }
        }
        if (accepted?.queue != page.queue) {
            if (accepted == null || accepted.owner != null) throw DiscoverListChangedException()
            progress = accepted.progress
            page = call(accepted, progress, progress.after)
            replace = true
        }
        return DiscoverLoadResult(page, DiscoverListStart.of(page.queue, progress), replace)
    }

    /** One atomic read and conditional replacement of the record (`changeDevice`). */
    private suspend fun change(transform: (DiscoverQueueRecord?) -> DiscoverQueueRecord?): DiscoverQueueRecord? =
        lock.withLock {
            val old = if (storageUnavailable) {
                memory
            } else {
                try {
                    DiscoverQueueRecordCodec.decode(store.read())
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    storageUnavailable = true
                    memory
                }
            }
            val next = transform(old)
            memory = next
            if (!storageUnavailable && next !== old) {
                try {
                    store.write(next?.let(DiscoverQueueRecordCodec::encode))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    storageUnavailable = true
                }
            }
            next
        }
}
