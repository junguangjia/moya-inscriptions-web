package com.artvenn.reading.social

import com.artvenn.model.ContentState
import com.artvenn.model.ContentTarget
import com.artvenn.reading.ReaderIdentity
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.RequestIdentity
import com.artvenn.reading.identityKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

// The per-content social state (r7 ruling 15, B21), ported from `useContentActions` in
// apps/web/features/authors/content-actions.tsx and the signed-in `like` / `favorite` actions
// and their undo in apps/web/features/authors/author-context.tsx. Ordinary reactions refresh
// their own target. Access changes and merges still invalidate the wider set of readers.
// Guest device favorites stay in the device store; this store only reflects
// them ([ContentStateStore.setGuestFavorites]).

/** The two relations a reader sets on content. Sharing is not a state action and holds no guard. */
public enum class ContentRelation { LIKE, FAVORITE }

/**
 * The reader the store serves (ruling 2). [accountId] is the last confirmed account (null for a
 * guest). [checking] is an identity check under way; [unavailable] is a check that could not
 * reach the Backend (the last profile stays shown and writes are refused).
 */
public data class SocialSession(
    public val accountId: String? = null,
    public val checking: Boolean = false,
    public val unavailable: Boolean = false,
) {
    public val signedIn: Boolean get() = accountId != null

    /** Writes may be sent: no check is under way and the last one answered. */
    public val settled: Boolean get() = !checking && !unavailable

    /** The account scope of keys and caches (`guest` for a signed-out reader). */
    public val scope: String get() = accountId ?: ReaderIdentity.GUEST
}

/**
 * What one content shows for the current reader. Before its state read answers, a content is
 * unknown ([known] false, flags false, counts null), as after an account change. [pending] is the
 * relation whose command is running (the single-flight guard).
 */
public data class ContentStateView(
    public val known: Boolean = false,
    public val liked: Boolean = false,
    public val favorite: Boolean = false,
    public val likeCount: Long? = null,
    public val favoriteCount: Long? = null,
    public val commentCount: Long? = null,
    public val pending: ContentRelation? = null,
    public val signedIn: Boolean = false,
    public val checking: Boolean = false,
) {
    public val busy: Boolean get() = pending != null

    /** `canLike`: the double-tap heart may like (signed in, known, not busy, not checking). */
    public val canLike: Boolean get() = signedIn && known && !busy && !checking

    /** `environment.ready`: like and favorite in a row are enabled. */
    public val ready: Boolean get() = known && !busy && !checking

    /** The like count to print, or null when none is shown (B21: only a number above 0). */
    public val shownLikeCount: Long? get() = ContentCounts.shown(likeCount)
    public val shownFavoriteCount: Long? get() = ContentCounts.shown(favoriteCount)
    public val shownCommentCount: Long? get() = ContentCounts.shown(commentCount)

    public fun isSet(relation: ContentRelation): Boolean = when (relation) {
        ContentRelation.LIKE -> liked
        ContentRelation.FAVORITE -> favorite
    }
}

/** The count rule of every surface: a count shows only when it is a number above 0; it is never computed locally. */
public object ContentCounts {
    public fun shown(count: Long?): Long? = count?.takeIf { it > 0 }
}

/**
 * 撤销取消收藏 after a signed-in unfavorite, open until [expiresAtMillis] and bound to
 * [accountId]: after an account change it does nothing (the Web's silent account check).
 */
public data class FavoriteUndoOffer(
    public val target: ContentTarget,
    public val accountId: String,
    public val expiresAtMillis: Long,
) {
    public fun isOpen(nowMillis: Long): Boolean = nowMillis < expiresAtMillis
}

/** The toasts of content actions (the app shows each through its string resource). */
public enum class ContentActionNotice {
    /** 内容状态尚未确认，请稍后重试 */
    STATE_UNKNOWN,

    /** 正在确认账户，请稍后重试 (favorite while the identity is unsettled) */
    ACCOUNT_PENDING,

    /** 登录后可以喜欢内容 (a like without a settled account; the row and fan never navigate) */
    SIGN_IN_TO_LIKE,

    /** 已取消收藏 beside 撤销取消收藏 (ruling 17, Android-only copy) */
    FAVORITE_REMOVED,

    /** 已恢复收藏 */
    FAVORITE_RESTORED,
}

/** The outcome of a like or favorite action. */
public sealed interface ContentToggleResult {
    /** Nothing happened: a command for this content is running, or no undo is open. No toast. */
    public data object Ignored : ContentToggleResult

    /** Refused locally with [notice]; no request was sent. */
    public data class Refused(public val notice: ContentActionNotice) : ContentToggleResult

    /** A guest favorite: the app applies it to the device favorites (A2a) with their own toasts. */
    public data class GuestFavorite(public val target: ContentTarget, public val enabled: Boolean) : ContentToggleResult

    /** `ensureLiked` on a liked content: nothing was sent (a double tap never un-likes). */
    public data object AlreadyLiked : ContentToggleResult

    /** The command succeeded; [notice] is the toast to show, if any (no success toast otherwise). */
    public data class Saved(
        public val relation: ContentRelation,
        public val enabled: Boolean,
        public val notice: ContentActionNotice? = null,
    ) : ContentToggleResult

    /**
     * The command failed. The toast is [cause]'s mapped message (the shared transport copy),
     * falling back to 喜欢未完成 or 收藏未完成 for [relation].
     */
    public data class Failed(public val relation: ContentRelation, public val cause: Exception) : ContentToggleResult

    /** The account changed while the command ran; its result is dropped without a toast. */
    public data object Dropped : ContentToggleResult
}

/**
 * The store's Public API. Each call throws on any failure (any status, no answer, an unreadable
 * payload). Commands carry `x-author-account: accountId` and the given `requestId`, one attempt
 * per tap (ruling 8); `read` sends the credential only when signed in.
 */
public interface ContentStateApi {
    /** `readOwnContentState`. */
    public suspend fun read(target: ContentTarget): ContentState

    /** `setContentLike`. */
    public suspend fun setLike(accountId: String, requestId: String, target: ContentTarget, enabled: Boolean)

    /** `setContentFavorite`. */
    public suspend fun setFavorite(accountId: String, requestId: String, target: ContentTarget, enabled: Boolean)
}

/** Ends one composition of a content (see [ContentStateStore.compose]). */
public fun interface ContentStateLease {
    public fun release()
}

/** One published state of the store. */
public class ContentStateSnapshot internal constructor(internal val data: StoreData) {
    public val session: SocialSession get() = data.session

    /** Bumped by broad invalidations, merge rounds and identity changes, not by individual reactions. */
    public val revision: Long get() = data.revision

    public val undo: FavoriteUndoOffer? get() = data.undo

    /** What [target] shows now. A guest's favorite is the device favorite; a guest never likes. */
    public fun state(target: ContentTarget): ContentStateView = data.view(target.identityKey)
}

internal data class Entry(
    val known: Boolean = false,
    val liked: Boolean = false,
    val favorite: Boolean = false,
    val likeCount: Long? = null,
    val favoriteCount: Long? = null,
    val commentCount: Long? = null,
    val pending: ContentRelation? = null,
    /** The revision of the read started last; null when a read is due. */
    val readRevision: Long? = null,
    /** Bumped by every read start and toggle start: only the newest read is applied. */
    val readEpoch: Long = 0,
)

internal data class Composition(val target: ContentTarget, val count: Int, val countReaders: Int)

internal data class StoreData(
    val session: SocialSession = SocialSession(),
    val revision: Long = 0,
    val entries: Map<String, Entry> = emptyMap(),
    val composed: Map<String, Composition> = emptyMap(),
    val guestFavorites: Set<String> = emptySet(),
    val undo: FavoriteUndoOffer? = null,
) {
    fun view(key: String): ContentStateView {
        val entry = entries[key] ?: Entry()
        val guest = !session.signedIn
        return ContentStateView(
            known = guest || entry.known,
            liked = if (guest) false else entry.liked,
            favorite = if (guest) key in guestFavorites else entry.favorite,
            likeCount = entry.likeCount,
            favoriteCount = entry.favoriteCount,
            commentCount = entry.commentCount,
            pending = entry.pending,
            signedIn = !guest,
            checking = session.checking,
        )
    }

    fun withEntry(key: String, change: (Entry) -> Entry): StoreData =
        copy(entries = entries + (key to change(entries[key] ?: Entry())))

    /** Changes [key]'s entry only when it exists (a cleared account keeps nothing). */
    fun withExisting(key: String, change: (Entry) -> Entry): StoreData =
        entries[key]?.let { copy(entries = entries + (key to change(it))) } ?: this
}

/**
 * The per-content state store (ruling 15).
 *
 * - [compose] marks a content shown; a due read starts then. A read is due once per revision:
 *   a bump re-reads composed contents, and the others re-read when they next compose. Nothing is
 *   read while the identity is being checked. A guest content reads only when a composition asks
 *   for counts (the Detail actions).
 * - A read is applied only when it is the newest for that content and the account is unchanged.
 *   A failed read keeps the last known state (a new account starts unknown) and is due again.
 * - [toggle] is single-flight per content, never optimistic: the flag changes after the command
 *   succeeds, then only the affected content reads its state back; a failed
 *   read-back hides that count (null) and keeps the flag.
 *
 * Reads launch in [scope]; [toggle] and [undoUnfavorite] run in the caller's coroutine.
 */
public class ContentStateStore(
    private val scope: CoroutineScope,
    private val api: ContentStateApi,
    private val requestId: () -> String = RequestIdentity::next,
) {
    private val mutable = MutableStateFlow(ContentStateSnapshot(StoreData()))
    public val snapshot: StateFlow<ContentStateSnapshot> = mutable.asStateFlow()

    private class ReadOrder(
        val key: String,
        val target: ContentTarget,
        val epoch: Long,
        val scope: String,
        val revision: Long? = null,
    ) {
        fun current(data: StoreData): Boolean = data.session.scope == scope && data.entries[key]?.readEpoch == epoch &&
            (revision == null || data.revision == revision)
    }

    private sealed interface Claim {
        data object Busy : Claim

        data object Unknown : Claim

        data class Claimed(val session: SocialSession, val view: ContentStateView) : Claim
    }

    /** What [target] shows now. */
    public fun state(target: ContentTarget): ContentStateView = mutable.value.state(target)

    /**
     * A hold is a new decision, even for a card already read in this revision. Revoke
     * toggle authority synchronously, preserving displayed counts. A failed read cannot
     * promote the old flags back to known. No passive card subscription is created.
     */
    public fun confirmForHold(target: ContentTarget) {
        holdOrder(target)?.let { launchReads(listOf(it)) }
    }

    private fun holdOrder(target: ContentTarget): ReadOrder? {
        val key = target.identityKey
        return mutate { data ->
            val entry = data.entries[key] ?: Entry()
            if (!data.session.signedIn || entry.pending != null) return@mutate data to null
            val epoch = entry.readEpoch + 1
            val ready = data.session.settled
            val next = data.withEntry(key) {
                it.copy(known = false, readRevision = data.revision.takeIf { ready }, readEpoch = epoch)
            }
            next to if (ready) ReadOrder(key, target, epoch, data.session.scope, data.revision) else null
        }
    }

    /**
     * An assistive action named for [value] (Switch Access and Voice Access have no hold): an
     * unknown state is read once first, and nothing is sent when [relation] already has [value].
     * A read that fails keeps the unknown refusal.
     */
    public suspend fun setNamed(
        target: ContentTarget,
        relation: ContentRelation,
        value: Boolean,
        nowMillis: Long = 0,
    ): ContentToggleResult {
        if (!state(target).known) holdOrder(target)?.let { read(it) }
        val view = state(target)
        if (view.known && view.pending == null && view.isSet(relation) == value) return ContentToggleResult.Ignored
        return toggle(target, relation, explicit = value, nowMillis = nowMillis)
    }

    /**
     * A surface of [target] is shown. [includeGuestCounts] is the Detail actions' guest count read.
     * Release the lease when the surface leaves composition.
     */
    public fun compose(target: ContentTarget, includeGuestCounts: Boolean = false): ContentStateLease {
        val key = target.identityKey
        val orders = mutate { data ->
            val old = data.composed[key]
            val composition = Composition(
                target,
                (old?.count ?: 0) + 1,
                (old?.countReaders ?: 0) + if (includeGuestCounts) 1 else 0,
            )
            data.copy(composed = data.composed + (key to composition)).scheduleReads(setOf(key))
        }
        launchReads(orders)
        var active = true
        return ContentStateLease {
            if (!active) return@ContentStateLease
            active = false
            mutate { data ->
                val old = data.composed[key] ?: return@mutate data to Unit
                val left = old.copy(count = old.count - 1, countReaders = old.countReaders - if (includeGuestCounts) 1 else 0)
                data.copy(composed = if (left.count <= 0) data.composed - key else data.composed + (key to left)) to Unit
            }
        }
    }

    /**
     * The reader changed. A different account (or guest) clears every state and the undo, and bumps
     * the revision; composed contents read again once no check is under way. A same-account
     * re-check bumps nothing and reads only what is still due (criterion 6).
     */
    public fun setSession(session: SocialSession) {
        val orders = mutate { data ->
            if (data.session == session) return@mutate data to emptyList()
            val next = if (data.session.accountId != session.accountId) {
                data.copy(session = session, entries = emptyMap(), undo = null, revision = data.revision + 1)
            } else {
                data.copy(session = session)
            }
            next.scheduleReads(next.composed.keys)
        }
        launchReads(orders)
    }

    /** The device favorites a guest sees (re-read by the app after each device write or merge round). */
    public fun setGuestFavorites(targets: Collection<ContentTarget>) {
        val keys = targets.mapTo(HashSet()) { it.identityKey }
        mutate { data -> data.copy(guestFavorites = keys) to Unit }
    }

    /** A successful write elsewhere (follow, block, unblock, privacy, profile) or a merge round: bump and re-read composed contents. */
    public fun bump() {
        launchReads(mutate { data -> data.copy(revision = data.revision + 1).let { it.scheduleReads(it.composed.keys) } })
    }

    /** `ensureLiked` (a double tap): likes an unliked content with an explicit true; never un-likes. */
    public suspend fun ensureLiked(target: ContentTarget): ContentToggleResult =
        if (state(target).liked) ContentToggleResult.AlreadyLiked else toggle(target, ContentRelation.LIKE, explicit = true)

    /**
     * Like or favorite [target]: the opposite of its current flag, or [explicit]. [nowMillis]
     * starts the undo offer of a signed-in unfavorite.
     */
    public suspend fun toggle(
        target: ContentTarget,
        relation: ContentRelation,
        explicit: Boolean? = null,
        nowMillis: Long = 0,
    ): ContentToggleResult {
        val key = target.identityKey
        val claim = mutate { data ->
            val view = data.view(key)
            when {
                view.pending != null -> data to Claim.Busy
                !view.known -> data to Claim.Unknown
                else -> data.withEntry(key) { it.copy(pending = relation, readEpoch = it.readEpoch + 1) } to
                    Claim.Claimed(data.session, view)
            }
        }
        val claimed = when (claim) {
            Claim.Busy -> return ContentToggleResult.Ignored
            Claim.Unknown -> return ContentToggleResult.Refused(ContentActionNotice.STATE_UNKNOWN)
            is Claim.Claimed -> claim
        }
        val session = claimed.session
        try {
            val value = explicit ?: !claimed.view.isSet(relation)
            val account = when (relation) {
                ContentRelation.FAVORITE -> {
                    if (!session.settled) return ContentToggleResult.Refused(ContentActionNotice.ACCOUNT_PENDING)
                    session.accountId ?: return ContentToggleResult.GuestFavorite(target, value)
                }
                ContentRelation.LIKE -> {
                    val id = session.accountId
                    if (id == null || !session.settled) return ContentToggleResult.Refused(ContentActionNotice.SIGN_IN_TO_LIKE)
                    id
                }
            }
            try {
                send(relation, account, target, value)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                return if (current(session)) ContentToggleResult.Failed(relation, error) else ContentToggleResult.Dropped
            }
            val epoch = mutate<Long?> { data ->
                if (data.session.scope != session.scope) return@mutate data to null
                var next = data.withEntry(key) { entry ->
                    when (relation) {
                        ContentRelation.LIKE -> entry.copy(liked = value)
                        ContentRelation.FAVORITE -> entry.copy(favorite = value)
                    }.copy(readRevision = data.revision, readEpoch = entry.readEpoch + 1)
                }
                if (relation == ContentRelation.FAVORITE && !value) {
                    next = next.copy(undo = FavoriteUndoOffer(target, account, nowMillis + UNDO_MILLIS))
                }
                next to next.entries.getValue(key).readEpoch
            } ?: return ContentToggleResult.Dropped
            readBack(key, target, relation, session, epoch)
            if (!current(session)) return ContentToggleResult.Dropped
            val notice = if (relation == ContentRelation.FAVORITE && !value) ContentActionNotice.FAVORITE_REMOVED else null
            return ContentToggleResult.Saved(relation, value, notice)
        } finally {
            mutate { data ->
                (if (data.session.scope == session.scope) data.withExisting(key) { it.copy(pending = null) } else data) to Unit
            }
        }
    }

    /**
     * 撤销取消收藏: favorite the offer's content again, only for the account that removed it and
     * while the offer is open. Success spends the offer and rechecks this target if visible.
     */
    public suspend fun undoUnfavorite(nowMillis: Long): ContentToggleResult {
        val data = mutable.value.data
        val offer = data.undo ?: return ContentToggleResult.Ignored
        val session = data.session
        if (!offer.isOpen(nowMillis)) {
            mutate { d -> (if (d.undo == offer) d.copy(undo = null) else d) to Unit }
            return ContentToggleResult.Ignored
        }
        if (offer.accountId != session.accountId) return ContentToggleResult.Ignored
        if (!session.settled) return ContentToggleResult.Refused(ContentActionNotice.ACCOUNT_PENDING)
        val key = offer.target.identityKey
        val claimed = mutate { d ->
            if (d.view(key).pending != null || d.session.scope != session.scope) d to false
            else d.withEntry(key) { it.copy(pending = ContentRelation.FAVORITE, readEpoch = it.readEpoch + 1) } to true
        }
        if (!claimed) return ContentToggleResult.Ignored
        try {
            try {
                send(ContentRelation.FAVORITE, offer.accountId, offer.target, true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                return if (current(session)) ContentToggleResult.Failed(ContentRelation.FAVORITE, error) else ContentToggleResult.Dropped
            }
            val orders = mutate<List<ReadOrder>?> { d ->
                if (d.session.scope != session.scope) return@mutate d to null
                val next = d.copy(undo = if (d.undo == offer) null else d.undo)
                    .withExisting(key) { it.copy(favorite = true, pending = null, readRevision = null, favoriteCount = null) }
                next.scheduleReads(setOf(key))
            } ?: return ContentToggleResult.Dropped
            launchReads(orders)
            return ContentToggleResult.Saved(ContentRelation.FAVORITE, true, ContentActionNotice.FAVORITE_RESTORED)
        } finally {
            mutate { d ->
                (if (d.session.scope == session.scope) d.withExisting(key) { it.copy(pending = null) } else d) to Unit
            }
        }
    }

    private suspend fun send(relation: ContentRelation, account: String, target: ContentTarget, value: Boolean) {
        when (relation) {
            ContentRelation.LIKE -> api.setLike(account, requestId(), target, value)
            ContentRelation.FAVORITE -> api.setFavorite(account, requestId(), target, value)
        }
    }

    private suspend fun readBack(key: String, target: ContentTarget, relation: ContentRelation, session: SocialSession, epoch: Long) {
        val confirmed = try {
            api.read(target)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // The toggle is committed, but an unknown aggregate is not a guessed +1.
            mutate { data ->
                if (data.session.scope != session.scope || data.entries[key]?.readEpoch != epoch) return@mutate data to Unit
                data.withExisting(key) {
                    if (error.refusesRead()) Entry(readEpoch = epoch, pending = it.pending) else when (relation) {
                        ContentRelation.LIKE -> it.copy(likeCount = null)
                        ContentRelation.FAVORITE -> it.copy(favoriteCount = null)
                    }
                } to Unit
            }
            return
        }
        apply(ReadOrder(key, target, epoch, session.scope), confirmed)
    }

    private fun Exception.refusesRead(): Boolean =
        this is ReadingRequestException && status in setOf(401, 403, 404, 410)

    private fun current(session: SocialSession): Boolean = mutable.value.data.session.scope == session.scope

    /** Marks every due composed read in [keys] as started; returns the reads to launch. */
    private fun StoreData.scheduleReads(keys: Set<String>): Pair<StoreData, List<ReadOrder>> {
        if (session.checking) return this to emptyList()
        var next = this
        val orders = ArrayList<ReadOrder>()
        for (key in keys) {
            val composition = composed[key] ?: continue
            if (!session.signedIn && composition.countReaders <= 0) continue
            val entry = entries[key] ?: Entry()
            if (entry.readRevision == revision) continue
            val epoch = entry.readEpoch + 1
            next = next.withEntry(key) { it.copy(readRevision = revision, readEpoch = epoch) }
            orders += ReadOrder(key, composition.target, epoch, session.scope, revision)
        }
        return next to orders
    }

    private fun launchReads(orders: List<ReadOrder>) {
        for (order in orders) scope.launch { read(order) }
    }

    private suspend fun read(order: ReadOrder) {
        val value = try {
            api.read(order.target)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A transient failure can retain the last flags. An access refusal cannot.
            mutate { data ->
                if (!order.current(data)) data to Unit
                else data.withExisting(order.key) {
                    if (error.refusesRead()) Entry(readEpoch = order.epoch, pending = it.pending)
                    else it.copy(readRevision = null)
                } to Unit
            }
            return
        }
        apply(order, value)
    }

    private fun apply(order: ReadOrder, value: ContentState) {
        mutate { data ->
            if (!order.current(data)) return@mutate data to Unit
            data.withExisting(order.key) {
                it.copy(
                    known = true,
                    liked = value.liked,
                    favorite = value.favorite,
                    likeCount = value.likeCount,
                    favoriteCount = value.favoriteCount,
                    commentCount = value.commentCount,
                )
            } to Unit
        }
    }

    private inline fun <R> mutate(block: (StoreData) -> Pair<StoreData, R>): R {
        while (true) {
            val current = mutable.value
            val (next, result) = block(current.data)
            if (next === current.data) return result
            if (mutable.compareAndSet(current, ContentStateSnapshot(next))) return result
        }
    }

    public companion object {
        /** How long 撤销取消收藏 stays offered. */
        public const val UNDO_MILLIS: Long = 6_000
    }
}
