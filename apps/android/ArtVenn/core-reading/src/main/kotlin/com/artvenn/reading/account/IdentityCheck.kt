package com.artvenn.reading.account

// The identity check (A2b r7 rulings 2 and 3, B10). The Web's AuthorProvider.refresh
// (apps/web/features/authors/author-context.tsx:111-212) runs `getCurrentUser`; natively it runs
// after the first frame, on return to the foreground and when 切换账号 opens. The last confirmed
// profile stays shown while a check runs or cannot be answered; writes need a confirmed account.

/** Where the current account stands. */
public enum class IdentityStatus {
    /** No current account. */
    GUEST,

    /** A check of the current account is running. */
    CHECKING,

    /** The Backend accepted the current account: writes may carry its assertion. */
    CONFIRMED,

    /** The last check went unanswered: nobody is signed out, writes are refused. */
    UNAVAILABLE,
}

/**
 * The identity state. [accountId] is the account whose credential is current; [profile] is the
 * profile shown for it (the stored public profile before the first check, then the last confirmed
 * one). [revision] changes only when the shown account changes (ruling 15: a same-account
 * re-check does not bump it).
 */
public data class IdentityState(
    val accountId: String?,
    val profile: AccountProfile?,
    val status: IdentityStatus,
    val revision: Long,
    val sequence: Long,
) {
    /** The account writes and account-scoped reads assert, or null (「请先确认当前账户」). */
    public val confirmedAccountId: String? get() = if (status == IdentityStatus.CONFIRMED) accountId else null

    public val canWrite: Boolean get() = confirmedAccountId != null

    /** Account-dependent controls are disabled while checking. */
    public val checking: Boolean get() = status == IdentityStatus.CHECKING
}

/** One running check: an answer counts only for the account and the check it was started for. */
public data class IdentityTicket(val accountId: String, val sequence: Long)

/** The result of applying an answer. */
public data class IdentityTransition(
    val state: IdentityState,
    /** The answer belonged to another account or a superseded check, and changed nothing. */
    val dropped: Boolean,
    /** The shown account changed: drop per-account caches and re-read composed items. */
    val identityChanged: Boolean,
    /** The current account was refused: its credential moves to a pending sign-out (ruling 3). */
    val refusedAccountId: String?,
    /** The check confirmed the account: the merge may run (ruling 11). */
    val confirmed: Boolean,
)

public object IdentityChecks {
    /**
     * The state before the first frame: the stored current account and its public profile, read
     * without the cipher (criterion 5). Nothing is confirmed until a check answers.
     */
    public fun initial(accountId: String?, storedProfile: AccountProfile?): IdentityState =
        if (accountId == null) {
            IdentityState(null, null, IdentityStatus.GUEST, 0, 0)
        } else {
            IdentityState(accountId, storedProfile?.takeIf { it.id == accountId }, IdentityStatus.CHECKING, 0, 0)
        }

    /** Starts a check of the current account; a guest has nothing to check. */
    public fun begin(state: IdentityState): Pair<IdentityState, IdentityTicket?> {
        val accountId = state.accountId ?: return state to null
        val sequence = state.sequence + 1
        return state.copy(status = IdentityStatus.CHECKING, sequence = sequence) to IdentityTicket(accountId, sequence)
    }

    /**
     * Applies a `getCurrentUser` answer. A late answer for another account, or for a superseded
     * check, is dropped. An accepted answer that names another account than the credential's is
     * treated as unanswered: it signs nobody out.
     */
    public fun answer(state: IdentityState, ticket: IdentityTicket, answer: IdentityAnswer): IdentityTransition {
        if (ticket.accountId != state.accountId || ticket.sequence != state.sequence) {
            return IdentityTransition(state, dropped = true, identityChanged = false, refusedAccountId = null, confirmed = false)
        }
        return when {
            answer is IdentityAnswer.Accepted && answer.profile.id == ticket.accountId -> {
                val changed = state.profile?.id != answer.profile.id
                IdentityTransition(
                    state.copy(
                        profile = answer.profile,
                        status = IdentityStatus.CONFIRMED,
                        revision = if (changed) state.revision + 1 else state.revision,
                    ),
                    dropped = false,
                    identityChanged = changed,
                    refusedAccountId = null,
                    confirmed = true,
                )
            }
            answer is IdentityAnswer.Refused -> {
                // The current account leaves: always an identity change (ruling 3).
                IdentityTransition(
                    IdentityState(
                        accountId = null,
                        profile = null,
                        status = IdentityStatus.GUEST,
                        revision = state.revision + 1,
                        sequence = state.sequence,
                    ),
                    dropped = false,
                    identityChanged = true,
                    refusedAccountId = ticket.accountId,
                    confirmed = false,
                )
            }
            else -> IdentityTransition(
                state.copy(status = IdentityStatus.UNAVAILABLE),
                dropped = false,
                identityChanged = false,
                refusedAccountId = null,
                confirmed = false,
            )
        }
    }

    /**
     * The current account changed through the writer: sign-in, add, switch or a sign-out
     * ([accountId] null). Any running check is superseded; the new account is checked next.
     */
    public fun current(state: IdentityState, accountId: String?, profile: AccountProfile?): IdentityState {
        val shown = profile?.takeIf { accountId != null && it.id == accountId }
        val changed = state.profile?.id != shown?.id || state.accountId != accountId
        return IdentityState(
            accountId = accountId,
            profile = shown,
            status = if (accountId == null) IdentityStatus.GUEST else IdentityStatus.CHECKING,
            revision = if (changed) state.revision + 1 else state.revision,
            sequence = state.sequence + 1,
        )
    }
}
