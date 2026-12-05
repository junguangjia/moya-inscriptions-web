package com.artvenn.reading.account

// The account set operations over the credential store (A2b r7 rulings 1, 3, 4, 6, 7 and 25;
// B09 to B16). Each runs as the store's one writer, network calls included, as the Web runs each
// account route under its cross-tab lock. The Web composes these from cookies in
// apps/web/lib/public-api/community-accounts.ts; natively they use `getCurrentUser` and
// `signOutPublicSession` on the stored credentials.

/** 切换账号's read: every held credential was checked. */
public sealed interface AccountsListing {
    /**
     * [currentRefused]: the current account was refused; its credential now waits for its
     * sign-out (ruling 3) and the app becomes a guest silently.
     */
    public data class Listed(val view: AccountsView, val currentRefused: Boolean) : AccountsListing

    /**
     * A check went unanswered or the store could not be read or written:
     * 暂时无法读取这台设备上的账户。 [currentRefused]: the current account was refused before
     * another check went unanswered. Ruling 3 was still applied to it (its credential was
     * committed as a pending sign-out, which was tried once), so the app becomes a guest silently
     * as with [Listed]. It is also true when the Backend refused the current account but that
     * move could not be written; the next identity check applies ruling 3 again.
     */
    public data class Unavailable(val currentRefused: Boolean) : AccountsListing
}

/** Why an add step is refused before the Backend is asked (ruling 6). */
public enum class AddRefusal {
    /** 「这台设备最多同时登录 3 个账户。请先在“切换账号”中移除一个账户，再添加。」 */
    LIMIT,

    /** 「暂时无法确认这台设备上已登录的账户，请稍后重试。」 */
    STATE_UNAVAILABLE,
}

/** The add-mode admission check. */
public sealed interface AddAdmission {
    /**
     * The step may reach the Backend. [uncounted]: refused accounts whose sign-out is not
     * confirmed; they stay listed as 需重新登录 and do not count. [currentRefused]: ruling 3
     * applied to the current account during the check.
     */
    public data class Admitted(val uncounted: Set<String>, val currentRefused: Boolean) : AddAdmission

    public data class Refused(val reason: AddRefusal) : AddAdmission
}

/** How a granted session was stored. */
public sealed interface SignInCompletion {
    /** The account is current; [previous] is the account that moved to the others, if any. */
    public data class SignedIn(val profile: AccountProfile, val previous: String?) : SignInCompletion

    /** A fourth account: the new session was signed out again (or waits hidden for that). */
    public data object LimitRefused : SignInCompletion

    /**
     * The store could not be read or written, so the grant was not stored. It was signed out again
     * (ruling 7) with one attempt; it cannot be kept for retry.
     */
    public data object StoreUnavailable : SignInCompletion
}

/** B13 results. */
public sealed interface SwitchResult {
    public data class Switched(val profile: AccountProfile, val previous: String?) : SwitchResult

    /** 「「{name}」的登录已失效，需要重新登录。」; the row becomes 需重新登录. */
    public data object ReauthRequired : SwitchResult

    /** 「这个账户已不在这台设备上。」 */
    public data object NotFound : SwitchResult

    /** 「暂时无法切换账户，请检查网络后重试。」; nothing changed. */
    public data object Unavailable : SwitchResult
}

/** B14 results. */
public enum class RemoveResult {
    /** 「已移除「{name}」」. */
    REMOVED,

    /** The account is not held (any more): removed as well, then the list is read again. */
    NOT_FOUND,

    /** 「暂时无法移除这个账户，请稍后重试。」; the row is kept. */
    FAILED,
}

/** B16 and B17 results. */
public enum class SignOutCurrentResult {
    /** Reset signed out; the other accounts stay listed. */
    SIGNED_OUT,

    /** 「当前账户已变化，请返回后再退出。」 (ruling 28). */
    MISMATCH,

    /** 「退出未能确认，请重试。」; the credential is kept. */
    FAILED,
}

/** Ruling 25 results: how a factor change's new session was stored. */
public enum class ReplaceResult {
    /** The rotated credential is stored: the factor change succeeded. */
    REPLACED,

    /** The grant's account is not the current account (any more); nothing changed. */
    NOT_CURRENT,

    /**
     * The rotated credential could not be stored, even after one retried commit. The grant was
     * signed out again and the old credential is revoked, so the app tells the reader to sign in
     * again.
     */
    STORE_UNAVAILABLE,
}

/** The kind of sign-in being completed. */
public enum class SignInKind {
    /** A guest sign-in, registration or 重新登录 outside add mode. */
    ORDINARY,

    /** 添加账号 or 重新登录 from 切换账号: the limit and the fourth-session rule apply. */
    ADD,
}

/**
 * A credential that can never be opened (A2b C1: a lost or regenerated Keystore key, an older
 * payload version) can be neither presented nor signed out. The store discards it when it is
 * first opened; every operation here then goes on as if it had never been held: a current one
 * leaves the app a guest, another leaves the list, a pending one is no longer retried.
 */
public class AccountSessions(private val store: CredentialStore, private val gateway: SessionGateway) {
    /**
     * Entries refused by the Backend (ruling 3) whose move to a pending sign-out could not be
     * written (A2b C5). Until that move is written they are treated as pending sign-outs: never
     * listed, counted or kept as an account. Touched only by the store's one writer.
     */
    private val refusedEntries = mutableSetOf<String>()

    /**
     * The current account's id and credential, for Bearer and the assertion; null for a guest,
     * also when the current credential could never be opened and was discarded.
     */
    public suspend fun currentCredential(): Pair<String, SessionCredential>? {
        val current = store.snapshot().current ?: return null
        return try {
            current.accountId to store.credentialOf(current)
        } catch (_: CredentialUnreadableException) {
            null
        }
    }

    /** Removes every local credential for the account named by a validated deletion receipt. */
    public suspend fun forgetDeleted(accountId: String): Unit = store.serialized {
        val deletedEntries = snapshot.records.filter { it.accountId == accountId }.map { it.entryId }
        if (deletedEntries.isNotEmpty()) {
            commit(deletedEntries.fold(snapshot, CredentialSnapshot::without))
            refusedEntries.removeAll(deletedEntries.toSet())
        }
    }

    /**
     * 切换账号's read (ruling 2): checks every held credential. A refused current account is
     * handled by ruling 3, also when another check then goes unanswered; a refused other is
     * 需重新登录; any unanswered check fails the read.
     */
    public suspend fun listAccounts(): AccountsListing {
        // Kept outside the writer so a store failure still reports a refusal the Backend gave.
        var currentRefused = false
        return try {
            store.serialized {
                settleRefusals()
                val current = snapshot.current
                var currentProfile: AccountProfile? = null
                val currentCredential = current?.let { openOrNull(it) }
                if (current != null && currentCredential == null) {
                    // Discarded as unreadable: the app becomes a guest, as after a refusal.
                    currentRefused = true
                } else if (current != null && currentCredential != null) {
                    when (val answer = gateway.currentUser(currentCredential)) {
                        is IdentityAnswer.Accepted ->
                            if (answer.profile.id == current.accountId) {
                                currentProfile = answer.profile
                                commit(snapshot.withProfile(current.entryId, answer.profile))
                            } else {
                                return@serialized AccountsListing.Unavailable(currentRefused = false)
                            }
                        IdentityAnswer.Refused -> currentRefused = true
                        IdentityAnswer.Unanswered -> return@serialized AccountsListing.Unavailable(currentRefused = false)
                    }
                }
                val rows = mutableListOf<AccountRow>()
                var unanswered = false
                for (record in snapshot.others) {
                    val credential = openOrNull(record) ?: continue
                    when (val answer = gateway.currentUser(credential)) {
                        is IdentityAnswer.Accepted ->
                            if (answer.profile.id == record.accountId) {
                                rows += AccountRow.ready(answer.profile)
                                commit(snapshot.withProfile(record.entryId, answer.profile))
                            } else {
                                rows += AccountRow.reauthRequired(record.accountId, record.publicProfile.handle)
                            }
                        IdentityAnswer.Refused -> rows += AccountRow.reauthRequired(record.accountId, record.publicProfile.handle)
                        IdentityAnswer.Unanswered -> {
                            unanswered = true
                            break
                        }
                    }
                }
                // Ruling 3 holds whatever the other checks answered.
                if (currentRefused && current != null && snapshot.record(current.entryId) != null) {
                    refusePersisting(current.entryId)
                    endPending { it.entryId == current.entryId }
                }
                if (unanswered) {
                    AccountsListing.Unavailable(currentRefused)
                } else {
                    AccountsListing.Listed(AccountsView(currentProfile, rows), currentRefused)
                }
            }
        } catch (_: CredentialStoreException) {
            AccountsListing.Unavailable(currentRefused)
        }
    }

    /**
     * Ruling 6, before the add-mode password sign-in, registration and sign-in/register
     * challenge. Below the limit only the current account is checked. At the limit every held
     * credential is checked; refused ones are signed out to make room, and one whose sign-out is
     * not confirmed stays as 需重新登录 and does not count. Any unanswered check refuses the step.
     */
    public suspend fun admitAddition(): AddAdmission = try {
        store.serialized {
            settleRefusals()
            var currentRefused = false
            snapshot.current?.let { current ->
                val credential = openOrNull(current)
                if (credential == null) {
                    // Discarded as unreadable: the app becomes a guest, as after a refusal.
                    currentRefused = true
                    return@let
                }
                when (val answer = gateway.currentUser(credential)) {
                    is IdentityAnswer.Accepted ->
                        if (answer.profile.id != current.accountId) {
                            return@serialized AddAdmission.Refused(AddRefusal.STATE_UNAVAILABLE)
                        }
                    IdentityAnswer.Refused -> {
                        currentRefused = true
                        refusePersisting(current.entryId)
                        endPending { it.entryId == current.entryId }
                    }
                    IdentityAnswer.Unanswered -> return@serialized AddAdmission.Refused(AddRefusal.STATE_UNAVAILABLE)
                }
            }
            val held = { (if (snapshot.current == null) 0 else 1) + snapshot.others.size }
            val uncounted = mutableSetOf<String>()
            if (held() >= AccountsView.LIMIT) {
                var unanswered = false
                for (record in snapshot.others) {
                    val credential = openOrNull(record) ?: continue
                    val answer = gateway.currentUser(credential)
                    val refused = answer is IdentityAnswer.Refused ||
                        (answer is IdentityAnswer.Accepted && answer.profile.id != record.accountId)
                    when {
                        answer is IdentityAnswer.Unanswered -> unanswered = true
                        refused -> {
                            val result = SignOutRules.signOut(gateway, credential, record.accountId)
                            if (result == SignOutResult.ENDED) {
                                commit(snapshot.without(record.entryId))
                            } else {
                                uncounted += record.accountId
                            }
                        }
                    }
                }
                if (unanswered) return@serialized AddAdmission.Refused(AddRefusal.STATE_UNAVAILABLE)
                if (held() - uncounted.size >= AccountsView.LIMIT) return@serialized AddAdmission.Refused(AddRefusal.LIMIT)
            }
            AddAdmission.Admitted(uncounted, currentRefused)
        }
    } catch (_: CredentialStoreException) {
        AddAdmission.Refused(AddRefusal.STATE_UNAVAILABLE)
    }

    /**
     * Stores a granted session and makes it current (rulings 4 and 6). In add mode a session that
     * would be a fourth account is signed out again; when that is not confirmed it waits hidden
     * for its sign-out. A held credential of the same account is signed out first; when that is
     * not confirmed it is kept hidden for retry. The previous current account moves to the front
     * of the others. When the store cannot be read or written the grant is signed out again
     * (ruling 7) and [SignInCompletion.StoreUnavailable] is answered, so no live session is lost.
     */
    public suspend fun completeSignIn(
        grant: SessionGrant,
        kind: SignInKind,
        uncounted: Set<String> = emptySet(),
    ): SignInCompletion {
        // Whether the grant was stored or its sign-out was already tried.
        var grantSettled = false
        return try {
            store.serialized {
                settleRefusals()
                val accountId = grant.profile.id
                // A refused current account whose pending move is still unwritten is no account.
                val leaving = snapshot.current?.takeIf { it.accountId != accountId && it.entryId !in refusedEntries }
                if (kind == SignInKind.ADD) {
                    val others = snapshot.records
                        .filter { it.role == CredentialRole.ACCOUNT && it.entryId !in refusedEntries }
                        .filter { it.accountId != accountId && it.accountId !in uncounted }
                        .map { it.accountId }
                        .toSet()
                    if (others.size >= AccountsView.LIMIT) {
                        grantSettled = true
                        if (SignOutRules.signOut(gateway, grant.credential, accountId) != SignOutResult.ENDED) {
                            commit(snapshot.adding(seal(grant.profile, grant.credential, CredentialRole.PENDING_SIGN_OUT)))
                        }
                        return@serialized SignInCompletion.LimitRefused
                    }
                }
                snapshot.accountRecord(accountId)?.let { old ->
                    // One that can never be opened was discarded and needs no sign-out.
                    val credential = openOrNull(old) ?: return@let
                    val result = SignOutRules.signOut(gateway, credential, accountId)
                    commit(if (result == SignOutResult.ENDED) snapshot.without(old.entryId) else snapshot.asPending(old.entryId))
                }
                val record = seal(grant.profile, grant.credential, CredentialRole.ACCOUNT)
                var next = snapshot.adding(record).withCurrent(record.entryId)
                if (leaving != null) next = next.movedToFront(leaving.entryId)
                commit(next.applyingRefusals())
                grantSettled = true
                endSettledRefusals()
                SignInCompletion.SignedIn(grant.profile, leaving?.accountId)
            }
        } catch (_: CredentialStoreException) {
            // The grant was never stored, so it is no store change and needs no writer.
            if (!grantSettled) SignOutRules.signOut(gateway, grant.credential, grant.profile.id)
            SignInCompletion.StoreUnavailable
        }
    }

    /** B13: a `getCurrentUser` target check, then the swap. Switching never extends a session. */
    public suspend fun switchTo(accountId: String): SwitchResult = try {
        store.serialized {
            settleRefusals()
            val current = snapshot.current?.takeIf { it.entryId !in refusedEntries }
            if (current?.accountId == accountId) return@serialized SwitchResult.Switched(current.publicProfile, null)
            val target = snapshot.accountRecord(accountId)?.takeIf { it.entryId !in refusedEntries }
                ?: return@serialized SwitchResult.NotFound
            // One that can never be opened was discarded: it is no longer on this device.
            val credential = openOrNull(target) ?: return@serialized SwitchResult.NotFound
            when (val answer = gateway.currentUser(credential)) {
                is IdentityAnswer.Accepted -> {
                    if (answer.profile.id != accountId) return@serialized SwitchResult.ReauthRequired
                    var next = snapshot.withProfile(target.entryId, answer.profile).withCurrent(target.entryId)
                    if (current != null) next = next.movedToFront(current.entryId)
                    commit(next.applyingRefusals())
                    endSettledRefusals()
                    SwitchResult.Switched(answer.profile, current?.accountId)
                }
                IdentityAnswer.Refused -> SwitchResult.ReauthRequired
                IdentityAnswer.Unanswered -> SwitchResult.Unavailable
            }
        }
    } catch (_: CredentialStoreException) {
        SwitchResult.Unavailable
    }

    /**
     * B14: an asserted sign-out of another account's credential (ruling 7). Its hidden pending
     * credentials are tried too; one that stays unconfirmed stays hidden for retry.
     */
    public suspend fun remove(accountId: String): RemoveResult = try {
        store.serialized {
            val record = snapshot.accountRecord(accountId)
            if (record == null || record.entryId == snapshot.currentEntryId) return@serialized RemoveResult.NOT_FOUND
            // One that can never be opened was already discarded: removed.
            val credential = openOrNull(record)
            if (credential != null && SignOutRules.signOut(gateway, credential, accountId) != SignOutResult.ENDED) {
                return@serialized RemoveResult.FAILED
            }
            commit(snapshot.without(record.entryId))
            endPending { it.accountId == accountId }
            RemoveResult.REMOVED
        }
    } catch (_: CredentialStoreException) {
        RemoveResult.FAILED
    }

    /**
     * B16 退出登录 ([assertedAccountId] = the account the page shows) and B17's restricted notice
     * (the account `getCurrentUser` named, or null when it could not be named). The other
     * accounts stay listed; the current one leaves the list.
     */
    public suspend fun signOutCurrent(assertedAccountId: String?): SignOutCurrentResult = try {
        store.serialized {
            val current = snapshot.current ?: return@serialized SignOutCurrentResult.SIGNED_OUT
            if (assertedAccountId != null && assertedAccountId != current.accountId) {
                return@serialized SignOutCurrentResult.MISMATCH
            }
            // One that can never be opened was discarded: the app is signed out.
            val credential = openOrNull(current) ?: return@serialized SignOutCurrentResult.SIGNED_OUT
            when (SignOutRules.signOut(gateway, credential, assertedAccountId)) {
                SignOutResult.ENDED -> {
                    commit(snapshot.without(current.entryId))
                    SignOutCurrentResult.SIGNED_OUT
                }
                SignOutResult.MISMATCH -> SignOutCurrentResult.MISMATCH
                SignOutResult.KEPT -> SignOutCurrentResult.FAILED
            }
        }
    } catch (_: CredentialStoreException) {
        SignOutCurrentResult.FAILED
    }

    /**
     * B15: every credential, each with its own assertion (ruling 7). Ended credentials are
     * deleted; unconfirmed ones stay listed for retry. Hidden pending credentials are tried too
     * and never named. An ended credential whose deletion cannot be written stays listed as well;
     * its retry ends with 401 `AUTH_UNAUTHENTICATED`. Throws [CredentialStoreException] when the
     * store cannot be read: nothing was signed out.
     */
    public suspend fun signOutAll(): SignOutAllResult = store.serialized {
        val current = snapshot.current
        val currentCleared = current == null || ended(current)
        val remaining = mutableListOf<HeldAccountName>()
        for (record in snapshot.others) {
            if (!ended(record)) remaining += HeldAccountName(record.accountId, record.publicProfile.handle)
        }
        endPending { true }
        SignOutAllResult(currentCleared, remaining)
    }

    /**
     * Ruling 3: the current account was refused. Its credential moves to a hidden pending
     * sign-out, which is tried once at once, and the device has no current account. Does nothing
     * if [accountId] is no longer current. Throws [CredentialStoreException] when the store cannot
     * be read or the move cannot be written.
     */
    public suspend fun refuseCurrent(accountId: String) {
        store.serialized {
            val current = snapshot.current ?: return@serialized
            if (current.accountId != accountId) return@serialized
            refusePersisting(current.entryId)
            endPending { it.entryId == current.entryId }
        }
    }

    /**
     * Retries every hidden pending sign-out (after the first frame and on return to the
     * foreground). Answers the number still waiting. Throws [CredentialStoreException] only when
     * the store cannot be read.
     */
    public suspend fun retryPendingSignOuts(): Int = store.serialized {
        settleRefusals()
        endPending { true }
        snapshot.pending.size
    }

    /**
     * Ruling 25: `completeAuthFactor` and `unlinkAuthFactor` returned a new session for the
     * current account. Replacing the stored credential is the change's success point. The
     * Backend revoked the account's other sessions, so the old credential is not signed out.
     *
     * A failed commit of the rotated grant is retried once. When the store still cannot be read
     * or written (or the grant cannot be sealed), the grant is signed out again (ruling 7,
     * asserted, one attempt; it cannot be kept for retry) and
     * [ReplaceResult.STORE_UNAVAILABLE] is answered. The old credential is not restored: the
     * Backend already revoked it, so the reader signs in again, and the next identity check
     * applies ruling 3 to the old credential still in the store.
     */
    public suspend fun replaceCredential(grant: SessionGrant): ReplaceResult = try {
        val result = store.serialized {
            val current = snapshot.current
            if (current == null || current.accountId != grant.profile.id) return@serialized ReplaceResult.NOT_CURRENT
            val record = seal(grant.profile, grant.credential, CredentialRole.ACCOUNT)
            val index = snapshot.records.indexOfFirst { it.entryId == current.entryId }
            val records = snapshot.records.toMutableList().also { it[index] = record }
            val next = CredentialSnapshot(record.entryId, records)
            try {
                commit(next)
            } catch (_: CredentialStoreException) {
                // A failed commit leaves the snapshot as it was, so the same change is retried.
                commit(next)
            }
            ReplaceResult.REPLACED
        }
        // The current account changed while the factor command ran: the grant is never stored,
        // so it is signed out rather than left live (ruling 7).
        if (result == ReplaceResult.NOT_CURRENT) SignOutRules.signOut(gateway, grant.credential, grant.profile.id)
        result
    } catch (_: CredentialStoreException) {
        // The grant was never stored, so it is no store change and needs no writer.
        SignOutRules.signOut(gateway, grant.credential, grant.profile.id)
        ReplaceResult.STORE_UNAVAILABLE
    }

    /**
     * Tries the hidden pending sign-outs. One whose deletion cannot be written stays hidden; its
     * next retry ends with 401 `AUTH_UNAUTHENTICATED`. A write failure never fails the caller.
     */
    private suspend fun CredentialWriter.endPending(which: (CredentialRecord) -> Boolean) {
        for (record in snapshot.pending.filter(which)) {
            // One that can never be opened was discarded and is no longer retried.
            val credential = openOrNull(record) ?: continue
            if (SignOutRules.signOut(gateway, credential, record.accountId) == SignOutResult.ENDED) {
                tryCommit(snapshot.without(record.entryId))
            }
        }
    }

    /**
     * An asserted sign-out, then the deletion; true when both happened, or when the credential
     * could never be opened (it was discarded).
     */
    private suspend fun CredentialWriter.ended(record: CredentialRecord): Boolean {
        val credential = openOrNull(record) ?: return true
        return SignOutRules.signOut(gateway, credential, record.accountId) == SignOutResult.ENDED &&
            tryCommit(snapshot.without(record.entryId))
    }

    /** A record's credential, or null when it can never be opened (the store discarded it). */
    private suspend fun CredentialWriter.openOrNull(record: CredentialRecord): SessionCredential? = try {
        credentialOf(record)
    } catch (_: CredentialUnreadableException) {
        null
    }

    /**
     * Ruling 3's move to a pending sign-out. When it cannot be written the entry is remembered
     * (A2b C5), so the next operation still treats it as pending, and the failure is thrown.
     */
    private suspend fun CredentialWriter.refusePersisting(entryId: String) {
        try {
            commit(snapshot.asPending(entryId))
            refusedEntries -= entryId
        } catch (failure: CredentialStoreException) {
            refusedEntries += entryId
            throw failure
        }
    }

    /** [refusedEntries] still held as accounts in this snapshot become pending sign-outs. */
    private fun CredentialSnapshot.applyingRefusals(): CredentialSnapshot = refusedEntries.fold(this) { next, entryId ->
        if (next.record(entryId)?.role == CredentialRole.ACCOUNT) next.asPending(entryId) else next
    }

    /** Writes the remembered ruling 3 moves, when there are any; a failure keeps them remembered. */
    private suspend fun CredentialWriter.settleRefusals() {
        if (refusedEntries.isEmpty()) return
        if (tryCommit(snapshot.applyingRefusals())) endSettledRefusals()
    }

    /** Forgets the remembered moves now written, and tries their sign-outs once. */
    private suspend fun CredentialWriter.endSettledRefusals() {
        val settled = refusedEntries.filter { snapshot.record(it)?.role != CredentialRole.ACCOUNT }.toSet()
        if (settled.isEmpty()) return
        refusedEntries -= settled
        endPending { it.entryId in settled }
    }

    private suspend fun CredentialWriter.tryCommit(next: CredentialSnapshot): Boolean = try {
        commit(next)
        true
    } catch (_: CredentialStoreException) {
        false
    }
}
