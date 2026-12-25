package com.artvenn.app.data

import com.artvenn.model.AuthAccountDeletionRequest
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.network.PublicApiClient
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.PublicApiUnreachable
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.AccountSessions
import com.artvenn.reading.account.AccountsListing
import com.artvenn.reading.account.AccountsView
import com.artvenn.reading.account.AddAdmission
import com.artvenn.reading.account.AddRefusal
import com.artvenn.reading.account.CredentialStoreException
import com.artvenn.reading.account.IdentityAnswer
import com.artvenn.reading.account.IdentityChecks
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityTicket
import com.artvenn.reading.account.IdentityTransition
import com.artvenn.reading.account.PublicSessionState
import com.artvenn.reading.account.RemoveResult
import com.artvenn.reading.account.ReplaceResult
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGateway
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SessionNotice
import com.artvenn.reading.account.SignInCompletion
import com.artvenn.reading.account.SignInKind
import com.artvenn.reading.account.SignOutAllDecision
import com.artvenn.reading.account.SignOutAllRules
import com.artvenn.reading.account.SignOutAnswer
import com.artvenn.reading.account.SignOutCurrentResult
import com.artvenn.reading.account.SignOutRules
import com.artvenn.reading.account.SwitchResult
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.artvenn.model.SessionCredential as WireCredential

// The session transport (A2b r7 rulings 2, 3, 7 and 8; B09, B10): the one place in the app that
// decides which account's credential goes on which call. Content reads carry the current
// account's credential; writes carry it with the confirmed account's assertion; each sign-out
// carries its own credential with its own account (AccountSessions, through [PublicSessionGateway]).
// Bearer goes only to the configured Backend origin: the Public API client is the only client
// built on it, and the image client never sees a credential.

/**
 * `getCurrentUser` and `signOutPublicSession` for the account rules (core-reading
 * [SessionGateway]). Each call runs and decodes on [io]. Nothing is logged.
 */
class PublicSessionGateway(
    private val api: PublicApiAccess,
    private val io: CoroutineDispatcher,
) : SessionGateway {
    override suspend fun currentUser(credential: SessionCredential): IdentityAnswer =
        checkAccount(credential) {}

    internal suspend fun checkAccount(credential: SessionCredential, onIdentityDenied: suspend () -> Unit): IdentityAnswer = withContext(io) {
        val wire = credential.wireOrNull() ?: return@withContext IdentityAnswer.Refused
        try {
            IdentityAnswer.Accepted(api.read { it.currentUser(wire) }.toAccountProfile())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: PublicApiFailure) {
            if (failure.status == 401 || failure.status == 403) onIdentityDenied()
            if (failure.status == 401) IdentityAnswer.Refused else IdentityAnswer.Unanswered
        } catch (_: Exception) {
            IdentityAnswer.Unanswered
        }
    }

    override suspend fun signOut(credential: SessionCredential, assertedAccountId: String?): SignOutAnswer =
        withContext(io) {
            // A credential outside the grammar can never be live: the Backend would answer 401.
            val wire = credential.wireOrNull() ?: return@withContext SignOutAnswer.Status(401, SignOutRules.UNAUTHENTICATED)
            try {
                api.read { it.signOutPublicSession(wire, assertedAccountId) }
                SignOutAnswer.Status(204)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: PublicApiFailure) {
                SignOutAnswer.Status(failure.status, failure.reason)
            } catch (_: PublicApiUnreachable) {
                SignOutAnswer.Thrown
            } catch (_: InvalidPublicApiPayload) {
                // A success status other than 204: the outcome is unknown, so it is kept.
                SignOutAnswer.Status(UNEXPECTED_STATUS)
            } catch (_: IllegalArgumentException) {
                // An assertion outside the published grammar: nothing was sent.
                SignOutAnswer.Status(UNEXPECTED_STATUS)
            }
        }

    private fun SessionCredential.wireOrNull(): WireCredential? = try {
        toWire()
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val UNEXPECTED_STATUS = 0
    }
}

/** An in-process announcement of a session change (the Web's `yoyi-community-session-change`). */
sealed interface SessionChange {
    /** A sign-in, registration or added account is now current; [previous] moved to the others. */
    data class SignedIn(val profile: AccountProfile, val previous: String?, val kind: SignInKind) : SessionChange

    /** The current account was refused (ruling 3): the app is a guest, silently. */
    data class Refused(val accountId: String) : SessionChange

    /** B13: another held account is now current; [previous] moved to the others. */
    data class Switched(val profile: AccountProfile, val previous: String?) : SessionChange

    /**
     * The current account signed out (B15, B16, B17): the app is a guest. [notice] is the one-time
     * notice of a partial 退出所有账号, shown after the reset.
     */
    data class SignedOut(val previous: String?, val notice: SessionNotice? = null) : SessionChange

    /** A validated deletion receipt names the only account whose local data should be erased. */
    data class Deleted(val accountId: String, val wasCurrent: Boolean) : SessionChange
}

/** Why a write was refused before or after it reached the Backend (ruling 8). */
enum class SessionRefusal {
    /** 「请先登录」: no account, or the current account was refused. */
    SIGN_IN_REQUIRED,

    /** 「请先确认当前账户」: an account is held but not confirmed; no request was sent. */
    ACCOUNT_UNCONFIRMED,
}

/** A write refused for its session; the message is the refusal only. */
class SessionRequired(val refusal: SessionRefusal) : Exception("session required: ${refusal.name}")

/**
 * The identity state, the session-carrying calls and the session changes. Everything is created
 * lazily (P5): [sessions] opens the credential store on first use, and [publicState] (the stored
 * current account and its public profile, read without the cipher) is awaited once before the
 * first call. Nothing opens the store before [firstFrame] returns (criterion 5: a signed-in
 * launch's first reads wait for the first frame instead of decrypting before it). Each call runs
 * on [io]; the cipher and the store's codec run on the store's own dispatcher, never the main
 * thread.
 */
class SessionTransport(
    private val api: PublicApiAccess,
    private val sessions: () -> AccountSessions,
    private val gateway: () -> SessionGateway,
    private val publicState: suspend () -> PublicSessionState,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val firstFrame: suspend () -> Unit = {},
    private val identityConfirmed: (String) -> Unit = {},
    private val invalidatePrivate: suspend () -> Unit = {},
    private val deletionConfirmed: (String) -> Unit = {},
) {
    private val identityState = MutableStateFlow(IdentityChecks.initial(null, null))
    private val changeEvents = MutableSharedFlow<SessionChange>(extraBufferCapacity = CHANGE_BUFFER)
    private val loadLock = Mutex()
    private val checkLock = Any()
    private var deleting: AccountDeletionAttempt? = null

    @Volatile
    private var loaded = false

    @Volatile
    private var running: Deferred<IdentityTransition?>? = null

    /** The current account and whether it is confirmed (B10). A guest until [load] has run. */
    val identity: StateFlow<IdentityState> = identityState.asStateFlow()

    /** Session changes for the shell (slice 5 reacts to them). */
    val changes: SharedFlow<SessionChange> = changeEvents.asSharedFlow()

    /** Applies the stored current account once (criterion 5: no cipher, no network). */
    suspend fun load() {
        if (loaded) return
        loadLock.withLock {
            if (loaded) return
            val stored = publicState()
            identityState.value = IdentityChecks.initial(stored.currentAccountId, stored.currentProfile)
            loaded = true
        }
    }

    /**
     * A content read. With a current account it carries that account's credential. A 401 then
     * runs the identity check; when the Backend refuses the account too, the app becomes a guest
     * (ruling 3) and the read is repeated once without the credential. Any other failure reaches
     * the caller unchanged.
     */
    suspend fun <T> read(block: suspend (PublicApiClient, WireCredential?) -> T): T = withContext(io) {
        load()
        val current = currentCredential()
        if (current == null) return@withContext api.read { block(it, null) }
        try {
            api.read { block(it, current.second) }
        } catch (failure: PublicApiFailure) {
            if (failure.status != 401 || !refusedOnRecheck(current.first)) throw failure
            api.read { block(it, null) }
        }
    }

    /**
     * [read] for the reading logic: a failure arrives as a
     * [com.artvenn.reading.ReadingRequestException] with its classification, and a read refused
     * with 401 or 403 after the session rules is reported to the product access watcher (N16).
     */
    suspend fun <T> reading(block: suspend (PublicApiClient, WireCredential?) -> T): T = try {
        read(block)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        api.reportFailure(error)
        throw error.asReadingFailure()
    }

    /**
     * A write as the confirmed account: its credential as Bearer and its id as `x-author-account`.
     * Without a confirmed account nothing is sent ([SessionRequired]). A 401 runs the identity
     * check; a refused account becomes a guest and the write fails with 「请先登录」. No write is
     * ever repeated.
     */
    suspend fun <T> write(block: suspend (PublicApiClient, WireCredential, String) -> T): T = withContext(io) {
        load()
        val state = identityState.value
        val accountId = state.confirmedAccountId
            ?: throw SessionRequired(if (state.accountId == null) SessionRefusal.SIGN_IN_REQUIRED else SessionRefusal.ACCOUNT_UNCONFIRMED)
        val current = currentCredential()?.takeIf { it.first == accountId }
            ?: throw SessionRequired(SessionRefusal.ACCOUNT_UNCONFIRMED)
        try {
            api.read { block(it, current.second, accountId) }
        } catch (failure: PublicApiFailure) {
            if (failure.status == 401 && refusedOnRecheck(accountId)) throw SessionRequired(SessionRefusal.SIGN_IN_REQUIRED)
            throw failure
        }
    }

    /**
     * A call of 账号与安全 (ruling 25): the confirmed account's credential as Bearer, with that
     * account's id for the operations that assert it. Without a confirmed account nothing is sent
     * ([SessionRequired]). A 401 starts an identity check (ruling 3 applies when the Backend
     * refuses the account); the failure reaches the caller unchanged, with its reason, so the page
     * shows its own copy. Nothing is ever repeated.
     */
    suspend fun <T> authorized(block: suspend (PublicApiClient, WireCredential, String) -> T): T = withContext(io) {
        load()
        val state = identityState.value
        val accountId = state.confirmedAccountId
            ?: throw SessionRequired(if (state.accountId == null) SessionRefusal.SIGN_IN_REQUIRED else SessionRefusal.ACCOUNT_UNCONFIRMED)
        val current = currentCredential()?.takeIf { it.first == accountId }
            ?: throw SessionRequired(SessionRefusal.ACCOUNT_UNCONFIRMED)
        try {
            api.read { block(it, current.second, accountId) }
        } catch (failure: PublicApiFailure) {
            if (failure.status == 401) checkIdentity()
            throw failure
        }
    }

    /**
     * During an uncertain deletion, this attempt keeps the original bearer and request in memory.
     * Ordinary identity rechecks must wait, since a successful deletion revokes that bearer before
     * a lost receipt can be replayed.
     */
    internal suspend fun prepareAccountDeletion(
        accountId: String,
        revision: Long,
        request: AuthAccountDeletionRequest,
    ): AccountDeletionAttempt {
        var prepared: AccountDeletionAttempt? = null
        try {
            return withContext(io) {
                load()
                val credential = currentCredential()?.takeIf { it.first == accountId }?.second
                    ?: throw SessionRequired(SessionRefusal.ACCOUNT_UNCONFIRMED)
                synchronized(checkLock) {
                    val state = identityState.value
                    if (deleting != null || state.confirmedAccountId != accountId || state.revision != revision) {
                        throw SessionRequired(SessionRefusal.ACCOUNT_UNCONFIRMED)
                    }
                    AccountDeletionAttempt(accountId, revision, credential, request).also {
                        deleting = it
                        prepared = it
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            prepared?.release()
            throw cancelled
        }
    }

    internal inner class AccountDeletionAttempt(
        val accountId: String,
        private val revision: Long,
        private val credential: WireCredential,
        private val request: AuthAccountDeletionRequest,
    ) {
        private val submitLock = Mutex()
        private var receipt = false

        suspend fun submit(): Unit = withContext(io) {
            submitLock.withLock {
                if (!receipt) {
                    val isCurrent = synchronized(checkLock) {
                        val state = identityState.value
                        deleting === this@AccountDeletionAttempt &&
                            state.confirmedAccountId == accountId && state.revision == revision
                    }
                    if (!isCurrent) throw SessionRequired(SessionRefusal.ACCOUNT_UNCONFIRMED)
                    api.read { it.deleteOwnAccount(request, credential, accountId) }
                    receipt = true
                }
                // Once the typed receipt arrives, finish local work even if the screen goes away.
                withContext(NonCancellable) {
                    deletionConfirmed(accountId)
                    store().forgetDeleted(accountId)
                    val wasCurrent = synchronized(checkLock) {
                        (identityState.value.accountId == accountId).also { current ->
                            if (current) {
                                identityState.value = IdentityChecks.current(identityState.value, null, null)
                            }
                            if (deleting === this@AccountDeletionAttempt) deleting = null
                        }
                    }
                    changeEvents.emit(SessionChange.Deleted(accountId, wasCurrent))
                }
            }
        }

        fun release() {
            val released = synchronized(checkLock) {
                (deleting === this@AccountDeletionAttempt).also { if (it) deleting = null }
            }
            if (released) checkIdentity()
        }
    }

    /**
     * 切换账号's read (ruling 2): every held credential is checked. A refused current account has
     * already become a pending sign-out in the store (ruling 3); the app becomes a guest silently.
     */
    suspend fun listAccounts(): AccountsListing = withContext(io) {
        load()
        val listing = try {
            store().listAccounts()
        } catch (_: CredentialStoreException) {
            AccountsListing.Unavailable(currentRefused = false)
        }
        val refused = when (listing) {
            is AccountsListing.Listed -> listing.currentRefused
            is AccountsListing.Unavailable -> listing.currentRefused
        }
        if (refused) identityState.value.accountId?.let(::becameGuest)
        listing
    }

    /** B14: the asserted sign-out of another held account (ruling 7); the current account is unchanged. */
    suspend fun remove(accountId: String): RemoveResult = withContext(io) {
        load()
        try {
            store().remove(accountId)
        } catch (_: CredentialStoreException) {
            RemoveResult.FAILED
        }
    }

    /**
     * Ruling 25: a factor change's new session replaces the stored credential through the writer;
     * that replacement is the change's success point. The account stays current, so nothing is
     * announced.
     */
    suspend fun replaceCredential(grant: SessionGrant): ReplaceResult = withContext(io) {
        load()
        try {
            store().replaceCredential(grant).also { result ->
                if (result == ReplaceResult.REPLACED) {
                    synchronized(checkLock) {
                        // The Backend has just issued this grant. Retain the already confirmed
                        // account, supersede any old ticket, and do not race the next operation
                        // with a second identity call on the new credential.
                        val state = identityState.value
                        if (state.accountId == grant.profile.id) {
                            identityState.value = state.copy(profile = grant.profile, sequence = state.sequence + 1)
                            running = null
                            if (state.confirmedAccountId != null) identityConfirmed(grant.profile.id)
                            else checkIdentity()
                        }
                    }
                }
            }
        } catch (_: CredentialStoreException) {
            ReplaceResult.STORE_UNAVAILABLE
        }
    }

    /**
     * The identity check of the current account (B10), single-flight: a call while one runs
     * shares it. Answers its transition, or null for a guest. A refused account's credential moves
     * to a pending sign-out (ruling 3) and [SessionChange.Refused] is announced.
     */
    fun checkIdentity(): Deferred<IdentityTransition?> = synchronized(checkLock) {
        running?.takeIf { it.isActive } ?: scope.async(io) { runCheck() }.also { running = it }
    }

    /** Ruling 6, before an add-mode password sign-in, registration or sign-in/register challenge. */
    suspend fun admitAddition(): AddAdmission = withContext(io) {
        load()
        try {
            store().admitAddition().also { admission ->
                if (admission is AddAdmission.Admitted && admission.currentRefused) afterRefusal(identityState.value.accountId)
            }
        } catch (_: CredentialStoreException) {
            AddAdmission.Refused(AddRefusal.STATE_UNAVAILABLE)
        }
    }

    /**
     * Stores a granted session through the writer and makes it current, then announces the change
     * (rulings 4 and 6). The identity check that confirms it runs when the shell reacts (slice 5).
     */
    suspend fun completeSignIn(grant: SessionGrant, kind: SignInKind, uncounted: Set<String>): SignInCompletion =
        withContext(io) {
            load()
            val completion = store().completeSignIn(grant, kind, uncounted)
            if (completion is SignInCompletion.SignedIn) {
                synchronized(checkLock) {
                    identityState.value = IdentityChecks.current(identityState.value, completion.profile.id, completion.profile)
                }
                changeEvents.tryEmit(SessionChange.SignedIn(completion.profile, completion.previous, kind))
            }
            completion
        }

    /**
     * B13: the target check, then the swap through the writer. A switch to another account makes
     * it current and announces [SessionChange.Switched] (ruling 4's reset follows); a re-tap on
     * the current account changes nothing.
     */
    suspend fun switchTo(accountId: String): SwitchResult = withContext(io) {
        load()
        val result = store().switchTo(accountId)
        if (result is SwitchResult.Switched && result.profile.id != identityState.value.accountId) {
            val previous = synchronized(checkLock) {
                identityState.value.accountId.also {
                    identityState.value = IdentityChecks.current(identityState.value, result.profile.id, result.profile)
                }
            }
            changeEvents.tryEmit(SessionChange.Switched(result.profile, result.previous ?: previous))
        }
        result
    }

    /**
     * B16 and B17: the asserted sign-out of the current account (ruling 7; [assertedAccountId]
     * null only where the account could not be named). Once it ended the app is a guest and
     * [SessionChange.SignedOut] is announced; otherwise nothing changed.
     */
    suspend fun signOutCurrent(assertedAccountId: String?): SignOutCurrentResult = withContext(io) {
        load()
        val result = store().signOutCurrent(assertedAccountId)
        if (result == SignOutCurrentResult.SIGNED_OUT) signedOut(null)
        result
    }

    /**
     * B15: every credential, each asserted. The page's decision ([SignOutAllRules] over the
     * [shown] list): a reset signs the app out and announces [SessionChange.SignedOut] with its
     * one-time notice; a partial result that stays changes nothing here. Null when the store
     * cannot be read (nothing was signed out).
     */
    suspend fun signOutAll(shown: AccountsView): SignOutAllDecision? = withContext(io) {
        load()
        val result = try {
            store().signOutAll()
        } catch (_: CredentialStoreException) {
            return@withContext null
        }
        val decision = SignOutAllRules.decide(shown, result)
        if (decision is SignOutAllDecision.ResetSignedOut) signedOut(decision.notice)
        decision
    }

    /** Ruling 3's pending sign-outs, retried after the first frame and on return to the foreground. */
    suspend fun retryPendingSignOuts() {
        withContext(io) {
            load()
            try {
                store().retryPendingSignOuts()
            } catch (_: CredentialStoreException) {
                // Retried at the next opportunity.
            }
        }
    }

    private fun signedOut(notice: SessionNotice?) {
        val previous = synchronized(checkLock) {
            identityState.value.accountId.also {
                identityState.value = IdentityChecks.current(identityState.value, null, null)
            }
        }
        changeEvents.tryEmit(SessionChange.SignedOut(previous, notice))
    }

    /**
     * The credential store's account rules, after the first frame (criterion 5): every use of the
     * store opens the cipher, so nothing reaches it while the first frame is still to come.
     */
    private suspend fun store(): AccountSessions {
        firstFrame()
        return sessions()
    }

    /** The current account's id and wire credential, or null for a guest or an unreadable store. */
    private suspend fun currentCredential(): Pair<String, WireCredential>? {
        if (identityState.value.accountId == null) return null
        val current = try {
            store().currentCredential()
        } catch (_: CredentialStoreException) {
            null
        } ?: return null
        return try {
            current.first to current.second.toWire()
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private suspend fun refusedOnRecheck(accountId: String): Boolean {
        val transition = checkIdentity().await() ?: return identityState.value.accountId != accountId
        return transition.refusedAccountId == accountId
    }

    private suspend fun runCheck(): IdentityTransition? {
        load()
        val ticket: IdentityTicket = synchronized(checkLock) {
            if (deleting?.let { it.accountId == identityState.value.accountId } == true) return null
            val (next, ticket) = IdentityChecks.begin(identityState.value)
            identityState.value = next
            ticket
        } ?: return null
        val answer = try {
            val credential = store().currentCredential()
            when {
                // The store holds no current account although one was shown: its credential could
                // never be opened and was discarded (A2b C1), or its file was unreadable and moved
                // aside. Nothing can be presented or signed out: the app becomes a guest, as after
                // a refusal; ruling 3 then finds nothing left to move.
                credential == null -> IdentityAnswer.Refused
                credential.first != ticket.accountId -> {
                    invalidatePrivate()
                    IdentityAnswer.Unanswered
                }
                else -> {
                    val service = gateway()
                    suspend fun invalidateCurrent() {
                        val active = identityState.value
                        if (active.sequence == ticket.sequence && active.accountId == ticket.accountId) invalidatePrivate()
                    }
                    val result = if (service is PublicSessionGateway) {
                        service.checkAccount(credential.second) { invalidateCurrent() }
                    } else service.currentUser(credential.second)
                    if (result is IdentityAnswer.Accepted && result.profile.id != ticket.accountId) invalidateCurrent()
                    result
                }
            }
        } catch (_: CredentialStoreException) {
            invalidatePrivate()
            IdentityAnswer.Unanswered
        }
        val transition = synchronized(checkLock) {
            IdentityChecks.answer(identityState.value, ticket, answer).also {
                if (it.confirmed) identityConfirmed(ticket.accountId)
                identityState.value = it.state
            }
        }
        transition.refusedAccountId?.let { afterRefusal(it) }
        return transition
    }

    /** Ruling 3: the refused account's credential becomes a pending sign-out; the app is a guest. */
    private suspend fun afterRefusal(accountId: String?) {
        if (accountId == null) return
        try {
            store().refuseCurrent(accountId)
        } catch (_: CredentialStoreException) {
            // The next identity check applies ruling 3 again.
        }
        becameGuest(accountId)
    }

    /** Ruling 3 in memory: the refused current account leaves; the app is a guest, silently. */
    private fun becameGuest(accountId: String) {
        synchronized(checkLock) {
            if (identityState.value.accountId == accountId) {
                identityState.value = IdentityChecks.current(identityState.value, null, null)
            }
        }
        changeEvents.tryEmit(SessionChange.Refused(accountId))
    }

    private companion object {
        const val CHANGE_BUFFER = 8
    }
}
