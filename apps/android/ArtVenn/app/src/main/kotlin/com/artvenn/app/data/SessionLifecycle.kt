package com.artvenn.app.data

import androidx.compose.runtime.staticCompositionLocalOf
import com.artvenn.reading.ReaderIdentity
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.account.SessionNotice
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.social.FavoriteMergeEvent
import com.artvenn.reading.social.FavoriteMergeRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// The session lifecycle in the shell (A2b r7 rulings 2 to 4, 11, 12 and 15; B10, B13, B15 to
// B18, B20): when identity checks run, what a session change resets, which reader identity the
// caches belong to, the device favorites merge and the revision bus.

/**
 * A reaction changes one collection. Account, privacy and merge events retain
 * their independent invalidation paths.
 */
class RevisionBus(
    private val collectionChanged: (Boolean) -> Unit = {},
    private val listsChanged: () -> Unit = {},
) {
    // A refused or withdrawn work leaves the live lists (发现, profile grids). No replay or unbounded list of removed ids.
    private val refusals = MutableSharedFlow<String>()
    val refusedWorks: kotlinx.coroutines.flow.Flow<String> get() = refusals

    suspend fun refuseWork(workId: String) = refusals.emit(workId)

    private val favorites = MutableStateFlow(0L)
    private val likes = MutableStateFlow(0L)
    val favoritesRevision: StateFlow<Long> = favorites.asStateFlow()
    val likesRevision: StateFlow<Long> = likes.asStateFlow()

    fun relationChanged(favorite: Boolean) {
        collectionChanged(favorite)
        (if (favorite) favorites else likes).update { it + 1 }
    }

    private val mutable = MutableStateFlow(0L)
    val revision: StateFlow<Long> = mutable.asStateFlow()

    private val content = MutableStateFlow(0L)

    /**
     * The bumps the per-content state store follows: every bump except an identity change (the
     * store follows the session itself) and a like or favorite's own (the store re-reads that
     * content and the other composed ones itself), so no composed content reads twice.
     */
    val contentRevision: StateFlow<Long> = content.asStateFlow()

    private val revalidation = MutableStateFlow(0L)

    /**
     * Discover card revalidations due (ruling 15): only after a block, an unblock or an identity
     * change. A refused or withdrawn work leaves through [refusedWorks] instead.
     */
    val revalidations: StateFlow<Long> = revalidation.asStateFlow()

    fun bump(rereadContent: Boolean = true) {
        listsChanged()
        mutable.update { it + 1 }
        if (rereadContent) content.update { it + 1 }
    }

    fun requestRevalidation() {
        listsChanged()
        revalidation.update { it + 1 }
    }
}

/**
 * The current account for surfaces that change with it (the sign-in entries, B01): null where
 * no session exists (a surface without the graph).
 */
val LocalSessionIdentity = staticCompositionLocalOf<StateFlow<IdentityState>?> { null }

/** Where the shell lands after a reset (ruling 4). */
enum class ResetLanding {
    /** 发现, after a switch, a sign-out or 退出所有账号. */
    DISCOVER,

    /** 设置 › 切换账号 with the new account current, after 添加账号 or 重新登录. */
    ACCOUNTS,
}

/** A reset the shell applies once; [generation] grows by one with each reset of the process. */
data class SessionReset(val generation: Int, val landing: ResetLanding)

/**
 * Runs the session in the shell. Nothing happens before [afterFirstFrame] (criterion 5): from then
 * on it runs the identity check (after the first frame, on every return to the foreground, single
 * flight, and on demand), retries pending sign-outs at the same moments, and reacts to session
 * changes:
 *
 * - The reader identity follows the current account ([readerIdentity]: the account id, or
 *   [ReaderIdentity.GUEST]). Each change drops the per-account memory ([forgetMemory]); an account
 *   that leaves loses its content snapshots and images ([leave]) and keeps its history and the
 *   device favorites.
 * - A switch, a sign-out and 退出所有账号 reset the shell to 发现 ([resets]); 添加账号 and 重新登录
 *   reset to 设置 › 切换账号. A guest sign-in returns to its opener with its state (no reset); a
 *   refused current account becomes a guest silently (ruling 3).
 * - Each identity change bumps [revisions]; [onSessionChange] lets closed beta ask for access again.
 * - Each confirmed check starts a merge run of the device favorites, chained after the previous
 *   run (ruling 11); its events reach [onMergeEvent], and a round bumps [revisions]. A check is
 *   seen as the identity state it confirms (a new check sequence with the status confirmed), so
 *   the transport's re-check after a 401 on a read or a write starts the merge as well as
 *   [check] does; each check sequence starts one run.
 *
 * Runs on [scope] (the main thread in the app).
 */
class SessionLifecycle(
    private val transport: () -> SessionTransport,
    private val merge: () -> FavoriteMergeRunner,
    private val revisions: RevisionBus,
    private val readerIdentity: MutableStateFlow<String>,
    private val leave: suspend (String) -> Unit,
    private val forgetMemory: () -> Unit,
    private val onSessionChange: () -> Unit,
    private val onMergeEvent: (FavoriteMergeEvent) -> Unit,
    private val scope: CoroutineScope,
    private val eraseDeleted: suspend (String) -> Unit = {},
) {
    private val mutableResets = MutableStateFlow<SessionReset?>(null)
    private val mutableNotice = MutableStateFlow<SessionNotice?>(null)
    private var seenRevision: Long? = null
    private var mergedSequence: Long? = null

    /** True once the first frame started the session work. */
    var started: Boolean = false
        private set

    /** The latest reset for the shell to apply (once per generation). */
    val resets: StateFlow<SessionReset?> = mutableResets.asStateFlow()

    /** The one-time notice of a partial 退出所有账号, until shown ([noticeShown]). */
    val notice: StateFlow<SessionNotice?> = mutableNotice.asStateFlow()

    /** The first frame is on screen: the session work may start (criterion 5). */
    fun afterFirstFrame() {
        if (started) return
        started = true
        val sessions = transport()
        seenRevision = sessions.identity.value.revision
        scope.launch { sessions.identity.collect(::onIdentity) }
        scope.launch { sessions.changes.collect(::onChange) }
        scope.launch {
            sessions.load()
            sessions.retryPendingSignOuts()
        }
        check()
    }

    /** The app returned to the foreground (not a configuration change). */
    fun onForeground() {
        if (!started) return
        scope.launch { transport().retryPendingSignOuts() }
        check()
    }

    /**
     * The identity check of the current account (single flight), then, once it confirms the
     * account, the merge. Also 重试合并 and the account retries.
     */
    fun check(): Job = scope.launch {
        val transition = transport().checkIdentity().await() ?: return@launch
        if (transition.confirmed) startMerge(transition.state)
    }

    fun noticeShown() {
        mutableNotice.value = null
    }

    private fun startMerge(state: IdentityState) {
        val accountId = state.confirmedAccountId ?: return
        if (mergedSequence == state.sequence) return
        mergedSequence = state.sequence
        val sessions = transport()
        merge().run(
            accountId = accountId,
            isCurrent = {
                val now = sessions.identity.value
                now.confirmedAccountId == accountId && now.sequence == state.sequence
            },
            onEvent = { event ->
                scope.launch {
                    if (event is FavoriteMergeEvent.Round) revisions.bump()
                    onMergeEvent(event)
                }
            },
        )
    }

    private fun onIdentity(state: IdentityState) {
        if (state.revision != seenRevision) {
            seenRevision = state.revision
            // The content states follow the session themselves (they clear and re-read); 发现's
            // cards revalidate after an identity change (ruling 15).
            revisions.bump(rereadContent = false)
            revisions.requestRevalidation()
        }
        val next = state.accountId ?: ReaderIdentity.GUEST
        val leaving = readerIdentity.value
        if (next != leaving) {
            forgetMemory()
            readerIdentity.value = next
            if (leaving != ReaderIdentity.GUEST) scope.launch { leave(leaving) }
        }
        // Ruling 11: every confirmed check, including the transport's re-check after a 401.
        if (state.status == IdentityStatus.CONFIRMED) startMerge(state)
    }

    private fun onChange(change: SessionChange) {
        when (change) {
            is SessionChange.SignedIn -> if (change.kind == SignInKind.ADD) reset(ResetLanding.ACCOUNTS)
            is SessionChange.Switched -> reset(ResetLanding.DISCOVER)
            is SessionChange.SignedOut -> {
                mutableNotice.value = change.notice
                reset(ResetLanding.DISCOVER)
            }
            is SessionChange.Refused -> Unit
            is SessionChange.Deleted -> {
                scope.launch { eraseDeleted(change.accountId) }
                if (change.wasCurrent) reset(ResetLanding.DISCOVER)
            }
        }
        onSessionChange()
        if (change is SessionChange.SignedIn || change is SessionChange.Switched) check()
    }

    private fun reset(landing: ResetLanding) {
        mutableResets.update { SessionReset((it?.generation ?: 0) + 1, landing) }
    }
}
