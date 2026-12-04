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
import com.artvenn.reading.account.SessionNotice
import com.artvenn.reading.media.AvatarSaveStatus
import com.artvenn.reading.social.ContentActionNotice
import com.artvenn.reading.social.FavoriteMergeNotice
import com.artvenn.reading.social.FavoriteUndoOffer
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

/** The content actions, as a lazy handle: nothing is built until a post row, a Detail row or the toast asks. */
val LocalContentActions = staticCompositionLocalOf<Lazy<ContentActions>?> { null }

/** A toast of the content actions: the guest favorite toasts, or a refused device write. */
enum class ContentNotice {
    /** 已收藏在本机；登录后可合并到账户 */
    SAVED,

    /** 已取消本机收藏 */
    REMOVED,

    /** 已恢复收藏 */
    RESTORED,

    /** 本机存储未完成，请重试 (the device refused the write; nothing changed) */
    FAILED,

    /** 登录后可以喜欢内容: a guest's like in a post row or the quick actions (A2b ruling 5, D21). */
    SIGN_IN_TO_LIKE,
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
    /** A device favorites merge notice (A2b B18), in the same message slot as [notice]. */
    val merge: FavoriteMergeNotice? = null,
    /** The one-time notice after a partial 退出所有账号 (A2b B15), in the same message slot. */
    val session: SessionNotice? = null,
    /** A signed-in like, favorite, follow or block message (A2b B21, B24, B26), in the same message slot. */
    val social: SocialMessage? = null,
    /** 撤销取消收藏 after a signed-in unfavorite (A2b B21, ruling 17), open until it expires. */
    val accountUndo: FavoriteUndoOffer? = null,
    /** A notice of the profile editors (A2b B30 to B32), in the same message slot. */
    val profile: ProfileNotice? = null,
    /**
     * The current account's avatar status (A2b ruling 19, B31): while present it replaces the other
     * messages, and a failed save offers 重试保存.
     */
    val avatar: AvatarSaveStatus? = null,
) {
    val visible: Boolean
        get() = notice != null || undo != null || merge != null || session != null || social != null || accountUndo != null ||
            profile != null || avatar != null

    /** Whether 撤销取消收藏 is offered (the device offer of a guest or the account offer). */
    val undoOffered: Boolean get() = undo != null || accountUndo != null
}

/** What a signed-in social action says in the feedback bar (A2b B21, B24, B26). */
@Immutable
sealed interface SocialMessage {
    /** A local notice of the content actions (ruling 17's 已取消收藏 among them). */
    data class Notice(val notice: ContentActionNotice) : SocialMessage

    /** A failed command: [failure]'s Web copy, else the fallback of [fallback]. */
    data class Failed(val failure: CommandFailure, val fallback: SocialFallback) : SocialMessage
}

/** The Web's fallback line of a failed social command. */
enum class SocialFallback {
    /** 喜欢未完成 */
    LIKE,

    /** 收藏未完成 */
    FAVORITE,

    /** 关注未完成 */
    FOLLOW,

    /** 屏蔽未完成 */
    BLOCK,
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
 *   Web toasts and the 6 s 撤销取消收藏; one change at a time (a tap during a write is ignored, as
 *   the Web's single in-flight guard). Nothing is written to a server.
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
    private val onRetryMerge: () -> Unit = {},
    private val onAccountUndo: () -> Unit = {},
    private val onRetryAvatar: () -> Unit = {},
) {
    private val origin: String? = ShareLinks.origin(webOrigin)

    val favorites: StateFlow<DeviceFavorites?> by lazy {
        flow { emitAll(store().favorites) }.stateIn(scope, SharingStarted.Lazily, null)
    }

    private val mutableFeedback = MutableStateFlow(ContentFeedback())
    val feedback: StateFlow<ContentFeedback> = mutableFeedback.asStateFlow()

    private var writing = false
    private var noticeJob: Job? = null
    private var undoJob: Job? = null
    private var accountUndoJob: Job? = null

    /** The time base of the undo offers ([clock]). */
    fun now(): Long = clock()

    /** The share link of [target] (`<origin>/?catalogId=<id>#detail` or `?workId=`), or null without a Web origin. */
    fun shareLink(target: ContentTarget): String? = ShareLinks.content(origin, target)

    /** Whether [target] can be kept as a device favorite (the Web's target rule). */
    fun canFavorite(target: ContentTarget): Boolean = DeviceContentTargets.isValid(target)

    /**
     * 收藏: favorite [target] on the device when it is not stored yet, else remove it (with the
     * undo offer). Returns false when ignored (another change is being written, or the target is
     * not valid).
     */
    fun toggle(target: ContentTarget): Boolean {
        if (writing || !canFavorite(target)) return false
        return write { current -> DeviceFavoriteToggle.set(current, target, target !in current, clock()) }
    }

    /** 撤销取消收藏: favorite the offered target again; an expired offer only closes. */
    fun undo(): Boolean {
        val offer = mutableFeedback.value.undo ?: return false
        if (writing) return false
        return write { current -> DeviceFavoriteToggle.undo(current, offer, clock()) }
    }

    /** The hook of a guest's like in a post row or the quick actions: 登录后可以喜欢内容 (A2b ruling 5). */
    fun signInToLike() {
        show(ContentNotice.SIGN_IN_TO_LIKE)
    }

    /**
     * A merge notice in the feedback bar for 6 s (A2b B18), replacing the message shown; only the
     * two merge failures offer 重试合并 (ruling 11).
     */
    fun showMerge(notice: FavoriteMergeNotice) {
        noticeJob?.cancel()
        mutableFeedback.update { it.copy(notice = null, merge = notice, session = null, social = null, profile = null) }
        noticeJob = scope.launch {
            delay(DeviceFavoriteToggle.NOTICE_MILLIS)
            mutableFeedback.update { it.copy(merge = null) }
        }
    }

    /**
     * The one-time notice of a partial 退出所有账号 (A2b B15), shown once after the reset for 6 s,
     * replacing the message shown (the Web's carried session notice).
     */
    fun showSessionNotice(notice: SessionNotice) {
        noticeJob?.cancel()
        mutableFeedback.update { it.copy(notice = null, merge = null, session = notice, social = null, profile = null) }
        noticeJob = scope.launch {
            delay(DeviceFavoriteToggle.NOTICE_MILLIS)
            mutableFeedback.update { it.copy(session = null) }
        }
    }

    /** A signed-in social message in the feedback bar for 6 s, replacing the message shown. */
    fun showSocial(message: SocialMessage) {
        noticeJob?.cancel()
        mutableFeedback.update { it.copy(notice = null, merge = null, session = null, social = message, profile = null) }
        noticeJob = scope.launch {
            delay(DeviceFavoriteToggle.NOTICE_MILLIS)
            mutableFeedback.update { if (it.social == message) it.copy(social = null) else it }
        }
    }

    /** A profile editor's notice for 6 s, replacing the message shown (author-context.tsx `notify`). */
    fun showProfile(notice: ProfileNotice) {
        noticeJob?.cancel()
        mutableFeedback.update { it.copy(notice = null, merge = null, session = null, social = null, profile = notice) }
        noticeJob = scope.launch {
            delay(DeviceFavoriteToggle.NOTICE_MILLIS)
            mutableFeedback.update { if (it.profile == notice) it.copy(profile = null) else it }
        }
    }

    /** The current account's avatar status line, or null to remove it (ruling 19). */
    fun setAvatarStatus(status: AvatarSaveStatus?) {
        mutableFeedback.update { if (it.avatar == status) it else it.copy(avatar = status) }
    }

    /** 重试保存 in the feedback bar, offered while the avatar save failed. */
    fun retryAvatar() {
        if (mutableFeedback.value.avatar?.failed != true) return
        onRetryAvatar()
    }

    /** Offers 撤销取消收藏 for a signed-in unfavorite until [offer] expires (in [now]'s time base). */
    fun offerAccountUndo(offer: FavoriteUndoOffer) {
        accountUndoJob?.cancel()
        mutableFeedback.update { it.copy(accountUndo = offer) }
        accountUndoJob = scope.launch {
            delay((offer.expiresAtMillis - clock()).coerceAtLeast(0))
            mutableFeedback.update { if (it.accountUndo == offer) it.copy(accountUndo = null) else it }
        }
    }

    /** The account offer was spent (已恢复收藏). */
    fun withdrawAccountUndo() {
        accountUndoJob?.cancel()
        mutableFeedback.update { it.copy(accountUndo = null) }
    }

    /** 撤销取消收藏 in the feedback bar: the account offer when one is open, else the device offer. */
    fun undoOffered(): Boolean {
        if (mutableFeedback.value.accountUndo != null) {
            onAccountUndo()
            return true
        }
        return undo()
    }

    /** 重试合并: the identity check runs again, then the merge; the notice closes. */
    fun retryMerge() {
        if (mutableFeedback.value.merge?.offersRetry != true) return
        noticeJob?.cancel()
        mutableFeedback.update { it.copy(merge = null) }
        onRetryMerge()
    }

    /** The favorite total of [target]'s state read, or null when the read fails. */
    suspend fun favoriteCount(target: ContentTarget): Long? = try {
        readState(target).favoriteCount
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun write(compute: (DeviceFavorites) -> DeviceFavoriteChange?): Boolean {
        writing = true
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
                writing = false
            }
        }
        return true
    }

    private fun show(notice: ContentNotice) {
        noticeJob?.cancel()
        mutableFeedback.update { it.copy(notice = notice, merge = null, session = null, social = null, profile = null) }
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
