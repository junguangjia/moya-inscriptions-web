package com.artvenn.app.data

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.model.ContentState
import com.artvenn.model.ContentTarget
import com.artvenn.reading.DeviceContentTargets
import com.artvenn.reading.DeviceFavoriteChange
import com.artvenn.reading.DeviceFavoriteNotice
import com.artvenn.reading.DeviceFavoriteToggle
import com.artvenn.reading.DeviceFavoriteUndo
import com.artvenn.reading.DeviceFavorites
import com.artvenn.reading.ShareLinks
import com.artvenn.reading.identityKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/**
 * The content actions, as a lazy handle: nothing is built until a post row, a Detail row or a
 * notice (a refused history write) asks. The feedback region reads only [ContentActionsHandle.built].
 */
val LocalContentActions = staticCompositionLocalOf<ContentActionsHandle?> { null }

/**
 * A lazy handle on [ContentActions] that also says when they were built ([built], null until
 * then). The feedback region collects [built] instead of reading [value], so the first frame never
 * creates the content actions (P5): anything that can post a toast builds them first.
 */
class ContentActionsHandle(create: () -> ContentActions) : Lazy<ContentActions> {
    private val created = MutableStateFlow<ContentActions?>(null)

    /** The content actions once something built them, else null. */
    val built: StateFlow<ContentActions?> = created.asStateFlow()

    private val delegate: Lazy<ContentActions> = lazy { create().also { created.value = it } }

    override val value: ContentActions get() = delegate.value

    override fun isInitialized(): Boolean = delegate.isInitialized()
}

/**
 * The refused-history callback of a Detail: shows 浏览记录无法保存在本机 in the feedback region,
 * building the content actions only then (nothing happens without a handle).
 */
fun ContentActionsHandle?.historyRefused(): () -> Unit = { this?.value?.post(ContentNotice.HISTORY_FAILED) }

/** A toast of the feedback region: the guest favorite toasts, or a refused device write. */
enum class ContentNotice {
    /** 已收藏在本机；登录后可合并到账户 */
    SAVED,

    /** 已取消本机收藏 */
    REMOVED,

    /** 已恢复收藏 */
    RESTORED,

    /** 本机存储未完成，请重试 (the device refused the write; nothing changed) */
    FAILED,

    /** 浏览记录无法保存在本机 (the device refused a history write; work-detail.tsx) */
    HISTORY_FAILED,
}

/**
 * The feedback region: the current toast ([notice], cleared after
 * [DeviceFavoriteToggle.NOTICE_MILLIS]) and the 撤销取消收藏 offer ([undo], open until it expires).
 * They are independent, as on the Web: a later toast leaves an open offer in place.
 */
@Immutable
data class ContentFeedback(
    val notice: ContentNotice? = null,
    val undo: DeviceFavoriteUndo? = null,
) {
    val visible: Boolean get() = notice != null || undo != null
}

/**
 * Share and device favorites for a signed-out reader (N09, N10, N13; r6 rulings 4 and 5), ported
 * from the guest branches of `favorite` and `shareContent` in apps/web/features/authors/
 * author-context.tsx and the guest state read of content-actions.tsx.
 *
 * - [shareLink]: the Web link of a record on the configured Web origin, or null (no share action)
 *   without one.
 * - [favorites]: the device favorites, read from the device on first collection (off the main
 *   thread), null until then; the 收藏 buttons wait for it as the Web holds 收藏 until the state is
 *   known.
 * - [toggle] and [undo]: change the device favorites atomically against what is stored, with the
 *   Web toasts and the 6 s 撤销取消收藏; one change at a time per target (a tap on a target whose
 *   write is still running is ignored, as the Web's per-content `inFlight` guard; another target
 *   proceeds). Nothing is written to a server.
 * - [post]: show a toast of another feature in the same feedback region (the Web's
 *   `author.notify`), such as a refused device history write.
 * - [favoriteCount]: the favorite total of the guest state read (`readOwnContentState`) for the
 *   Detail actions, or null when it cannot be read (the Web keeps the count hidden). Device
 *   favorites never change the server total.
 *
 * Commands run in [scope] (the main thread in the app); [clock] measures the undo offer in the
 * same time base as [scope]'s delays.
 */
class ContentActions(
    private val store: () -> DeviceFavoritesStore,
    private val readState: suspend (ContentTarget) -> ContentState,
    webOrigin: String?,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
) {
    private val origin: String? = ShareLinks.origin(webOrigin)

    val favorites: StateFlow<DeviceFavorites?> by lazy {
        flow { emitAll(store().favorites) }.stateIn(scope, SharingStarted.Lazily, null)
    }

    private val mutableFeedback = MutableStateFlow(ContentFeedback())
    val feedback: StateFlow<ContentFeedback> = mutableFeedback.asStateFlow()

    /** The identity keys of the targets whose write is running (main thread only). */
    private val inFlight = HashSet<String>()
    private var noticeJob: Job? = null
    private var undoJob: Job? = null

    /** The share link of [target] (`<origin>/?catalogId=<id>#detail` or `?workId=`), or null without a Web origin. */
    fun shareLink(target: ContentTarget): String? = ShareLinks.content(origin, target)

    /** Whether [target] can be kept as a device favorite (the Web's target rule). */
    fun canFavorite(target: ContentTarget): Boolean = DeviceContentTargets.isValid(target)

    /**
     * 收藏: favorite [target] on the device when it is not stored yet, else remove it (with the
     * undo offer). Returns false when ignored (a change of this target is being written, or the
     * target is not valid); a write of another target does not hold it back.
     */
    fun toggle(target: ContentTarget): Boolean {
        if (!canFavorite(target) || target.identityKey in inFlight) return false
        return write(target) { current -> DeviceFavoriteToggle.set(current, target, target !in current, clock()) }
    }

    /** 撤销取消收藏: favorite the offered target again; an expired offer only closes. */
    fun undo(): Boolean {
        val offer = mutableFeedback.value.undo ?: return false
        if (offer.target.identityKey in inFlight) return false
        return write(offer.target) { current -> DeviceFavoriteToggle.undo(current, offer, clock()) }
    }

    /** Show [notice] in the feedback region, replacing the current toast (an open undo offer stays). */
    fun post(notice: ContentNotice) {
        show(notice)
    }

    /** The favorite total of [target]'s state read, or null when the read fails. */
    suspend fun favoriteCount(target: ContentTarget): Long? = try {
        readState(target).favoriteCount
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun write(target: ContentTarget, compute: (DeviceFavorites) -> DeviceFavoriteChange?): Boolean {
        val key = target.identityKey
        inFlight += key
        scope.launch {
            try {
                var applied: DeviceFavoriteChange? = null
                var expired = false
                val stored = store().update { current ->
                    val change = compute(current)
                    applied = change
                    expired = change == null
                    change?.favorites ?: current
                }
                val change = applied
                when {
                    stored == null -> show(ContentNotice.FAILED)
                    expired || change == null -> withdrawUndo()
                    else -> {
                        if (change.notice == DeviceFavoriteNotice.RESTORED) withdrawUndo()
                        show(change.notice.content)
                        change.undo?.let(::offer)
                    }
                }
            } finally {
                inFlight -= key
            }
        }
        return true
    }

    private fun show(notice: ContentNotice) {
        noticeJob?.cancel()
        mutableFeedback.update { it.copy(notice = notice) }
        noticeJob = scope.launch {
            delay(DeviceFavoriteToggle.NOTICE_MILLIS)
            mutableFeedback.update { it.copy(notice = null) }
        }
    }

    private fun offer(undo: DeviceFavoriteUndo) {
        undoJob?.cancel()
        mutableFeedback.update { it.copy(undo = undo) }
        undoJob = scope.launch {
            delay((undo.expiresAtMillis - clock()).coerceAtLeast(0))
            mutableFeedback.update { if (it.undo == undo) it.copy(undo = null) else it }
        }
    }

    private fun withdrawUndo() {
        undoJob?.cancel()
        mutableFeedback.update { it.copy(undo = null) }
    }

    private val DeviceFavoriteNotice.content: ContentNotice
        get() = when (this) {
            DeviceFavoriteNotice.SAVED -> ContentNotice.SAVED
            DeviceFavoriteNotice.REMOVED -> ContentNotice.REMOVED
            DeviceFavoriteNotice.RESTORED -> ContentNotice.RESTORED
        }
}
