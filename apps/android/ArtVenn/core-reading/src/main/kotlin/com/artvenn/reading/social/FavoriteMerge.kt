package com.artvenn.reading.social

import com.artvenn.model.ContentTarget
import com.artvenn.reading.DeviceFavoriteBatch
import com.artvenn.reading.DeviceFavorites
import com.artvenn.reading.RequestIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

// The device favorites merge (r7 ruling 11, B18), ported from the `merge` worker of `refresh` in
// apps/web/features/authors/author-context.tsx. The batch reservations themselves are the A2a
// device-favorites model (DeviceFavorites.pendingBatch / acknowledge / hasOtherBatch, a port of
// apps/web/features/authors/local-library.ts); its stored text is unchanged here.

/**
 * The stored device favorites, as one atomic read-modify-write (the Web's IndexedDB
 * transaction). Both calls throw when storage fails.
 */
public interface DeviceFavoritesStorage {
    public suspend fun read(): DeviceFavorites

    /** Replaces the stored favorites with [transform] of them and returns what was stored. */
    public suspend fun update(transform: (DeviceFavorites) -> DeviceFavorites): DeviceFavorites
}

/**
 * `mergeGuestFavorites` for [expectedAccountId] (also its `x-author-account`): the
 * acknowledged targets. Throws on any failure.
 */
public fun interface FavoriteMergeApi {
    public suspend fun merge(requestId: String, expectedAccountId: String, items: List<ContentTarget>): List<ContentTarget>
}

/** The merge notices (Web copy). Only the two merge failures offer 重试合并 ([offersRetry], ruling 11). */
public enum class FavoriteMergeNotice(public val offersRetry: Boolean) {
    /** 本机收藏已合并到账户 */
    MERGED(false),

    /** 部分本机收藏尚未导入，可重试 */
    PARTIAL(true),

    /** 本机收藏仍保留，可重试合并 */
    FAILED(true),

    /** 另一个账户有待确认的本机收藏，请登录原账户继续合并 */
    OTHER_ACCOUNT(false),
}

/** What a merge run reports while it is still current. */
public sealed interface FavoriteMergeEvent {
    /**
     * A round was acknowledged: the app shows [favorites] as the device favorites, bumps the
     * revision and shows [notice] ([FavoriteMergeNotice.MERGED] or [FavoriteMergeNotice.PARTIAL]).
     */
    public data class Round(
        public val favorites: DeviceFavorites,
        public val acknowledged: Int,
        public val notice: FavoriteMergeNotice,
    ) : FavoriteMergeEvent

    /** A notice without a round: [FavoriteMergeNotice.OTHER_ACCOUNT] or [FavoriteMergeNotice.FAILED]. */
    public data class Notice(public val notice: FavoriteMergeNotice) : FavoriteMergeEvent
}

/**
 * The merge worker. A run starts after every confirmed identity check (and from 重试合并, which
 * re-runs the check) and is chained after the previous run, so runs never overlap. Each run makes
 * at most [MAX_ROUNDS] rounds: reserve this account's batch (its existing batch is replayed with
 * the same request id; otherwise up to 100 unreserved favorites), send it, then acknowledge (the
 * merged favorites leave the device, the rest stay reserved under a new request id). A round with
 * no acknowledgement stops the run. When nothing is left for this account but another account
 * holds a batch, the run says so. Any failure keeps the favorites and says so.
 *
 * [isCurrent] is the run's own guard (the same check run, the same account, still confirmed): a
 * run that is no longer current stops before its next step, and reports nothing. Storage writes
 * that already happened stay.
 */
public class FavoriteMergeRunner(
    private val scope: CoroutineScope,
    private val storage: DeviceFavoritesStorage,
    private val api: FavoriteMergeApi,
    private val requestId: () -> String = RequestIdentity::next,
) {
    private val lock = Any()
    private var tail: Job? = null

    public fun run(accountId: String, isCurrent: () -> Boolean, onEvent: (FavoriteMergeEvent) -> Unit): Job = synchronized(lock) {
        val previous = tail
        scope.launch {
            previous?.join()
            rounds(accountId, isCurrent, onEvent)
        }.also { tail = it }
    }

    private suspend fun rounds(accountId: String, isCurrent: () -> Boolean, onEvent: (FavoriteMergeEvent) -> Unit) {
        if (!isCurrent()) return
        try {
            repeat(MAX_ROUNDS) {
                if (!isCurrent()) return
                var reserved: DeviceFavoriteBatch? = null
                storage.update { favorites ->
                    val reservation = favorites.pendingBatch(accountId, requestId)
                    reserved = reservation.batch
                    reservation.favorites
                }
                if (!isCurrent()) return
                val batch = reserved
                if (batch == null) {
                    val waiting = storage.read().hasOtherBatch(accountId)
                    if (waiting && isCurrent()) onEvent(FavoriteMergeEvent.Notice(FavoriteMergeNotice.OTHER_ACCOUNT))
                    return
                }
                val acknowledged = api.merge(batch.requestId, accountId, batch.items)
                val after = storage.update { it.acknowledge(batch, acknowledged, requestId) }
                if (isCurrent()) {
                    val notice = if (acknowledged.isNotEmpty()) FavoriteMergeNotice.MERGED else FavoriteMergeNotice.PARTIAL
                    onEvent(FavoriteMergeEvent.Round(after, acknowledged.size, notice))
                }
                if (acknowledged.isEmpty()) return
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (isCurrent()) onEvent(FavoriteMergeEvent.Notice(FavoriteMergeNotice.FAILED))
        }
    }

    public companion object {
        /** Rounds per run. */
        public const val MAX_ROUNDS: Int = 5
    }
}
