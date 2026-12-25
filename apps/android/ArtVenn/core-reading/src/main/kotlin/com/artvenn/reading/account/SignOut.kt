package com.artvenn.reading.account

// Native sign-out (A2b r7 ruling 7, B14 to B17; docs/development/email-auth.md "Sessions";
// contract `signOutPublicSession`). Stricter than the Web relay, which treats any refused 401 as
// ended and never retries a suspended sign-out (apps/web/lib/public-api/community-accounts.ts
// `revokeCommunitySession`).

/** What `getCurrentUser` answered for one credential. */
public sealed interface IdentityAnswer {
    /** 200 with the account's profile. */
    public data class Accepted(val profile: AccountProfile) : IdentityAnswer

    /** 401: missing, expired, revoked or suspended. */
    public data object Refused : IdentityAnswer

    /** 503, another status, a bad body, a timeout or no connection: nobody is signed out. */
    public data object Unanswered : IdentityAnswer
}

/** What one `signOutPublicSession` call answered. */
public sealed interface SignOutAnswer {
    /** An HTTP answer; [reason] is the auth reason in `error.message`, when there is one. */
    public data class Status(val status: Int, val reason: String? = null) : SignOutAnswer

    /** No answer: a connection failure or a timeout. */
    public data object Thrown : SignOutAnswer
}

/** How one sign-out answer is classified. */
public enum class SignOutOutcome {
    /** 204, or 401 `AUTH_UNAUTHENTICATED`: the credential can be deleted. */
    ENDED,

    /** 401 `AUTH_ACCOUNT_SUSPENDED` on an asserted call: retry once with no assertion. */
    RETRY_WITHOUT_ASSERTION,

    /** 409 `AUTH_ACCOUNT_MISMATCH`: an asserted live session of another account. Kept. */
    MISMATCH,

    /** Anything else: the outcome is unknown and the credential is kept for retry. */
    KEPT,
}

/** The final result of an asserted sign-out, after its single suspended retry. */
public enum class SignOutResult { ENDED, MISMATCH, KEPT }

/** The ports through which the account rules reach the Backend. */
public interface SessionGateway {
    /** `getCurrentUser` with this credential as Bearer. */
    public suspend fun currentUser(credential: SessionCredential): IdentityAnswer

    /**
     * `signOutPublicSession` with this credential as Bearer and no body. [assertedAccountId] goes
     * in `x-author-account`; null sends no assertion.
     */
    public suspend fun signOut(credential: SessionCredential, assertedAccountId: String?): SignOutAnswer
}

public object SignOutRules {
    public const val UNAUTHENTICATED: String = "AUTH_UNAUTHENTICATED"
    public const val SUSPENDED: String = "AUTH_ACCOUNT_SUSPENDED"
    public const val MISMATCH: String = "AUTH_ACCOUNT_MISMATCH"

    /** Ruling 7: only 204 and 401 `AUTH_UNAUTHENTICATED` end a credential. */
    public fun classify(answer: SignOutAnswer, asserted: Boolean): SignOutOutcome {
        if (answer !is SignOutAnswer.Status) return SignOutOutcome.KEPT
        return when {
            answer.status == 204 -> SignOutOutcome.ENDED
            answer.status == 401 && answer.reason == UNAUTHENTICATED -> SignOutOutcome.ENDED
            answer.status == 401 && answer.reason == SUSPENDED && asserted -> SignOutOutcome.RETRY_WITHOUT_ASSERTION
            answer.status == 409 && answer.reason == MISMATCH -> SignOutOutcome.MISMATCH
            else -> SignOutOutcome.KEPT
        }
    }

    /**
     * One native sign-out: asserted with [accountId] when the account is named, then the single
     * retry without an assertion after `AUTH_ACCOUNT_SUSPENDED`. An unnamed account (the
     * restricted notice whose account could not be named) is signed out once, unasserted.
     */
    public suspend fun signOut(gateway: SessionGateway, credential: SessionCredential, accountId: String?): SignOutResult {
        val first = classify(gateway.signOut(credential, accountId), asserted = accountId != null)
        val outcome = if (first == SignOutOutcome.RETRY_WITHOUT_ASSERTION) {
            classify(gateway.signOut(credential, null), asserted = false)
        } else {
            first
        }
        return when (outcome) {
            SignOutOutcome.ENDED -> SignOutResult.ENDED
            SignOutOutcome.MISMATCH -> SignOutResult.MISMATCH
            else -> SignOutResult.KEPT
        }
    }
}

/** The result of 退出所有账号: whether the current credential ended, and the accounts still held. */
public data class SignOutAllResult(val currentCleared: Boolean, val remaining: List<HeldAccountName>) {
    /** Every credential ended: reset signed out with no notice. */
    public val complete: Boolean get() = currentCleared && remaining.isEmpty()
}

/**
 * The inputs of the one-shot notice after a partial 退出所有账号 that ended the current account:
 * 「已退出当前账号；另有 {count} 个账号未能确认退出：{quotedNames}。请到 设置 → 切换账号 再次退出。」
 * (apps/web/features/authors/account-switcher.tsx `departSignedOut`).
 */
public data class SessionNotice(val count: Int, val names: List<String>) {
    /** Each name in 「」, joined with 、. */
    public val quotedNames: String get() = names.joinToString("、") { "「$it」" }
}

/** What the 切换账号 page does after 退出所有账号. */
public sealed interface SignOutAllDecision {
    /** Reset to 发现 signed out (ruling 4); [notice] is shown once after the reset. */
    public data class ResetSignedOut(val notice: SessionNotice?) : SignOutAllDecision

    /** Stay with 「部分账户未能确认退出，请重试。」 and the list the result leaves. */
    public data class Stay(val view: AccountsView) : SignOutAllDecision
}

public object SignOutAllRules {
    /**
     * The page's choice (account-switcher.tsx `signOutAll`). A partial result that ended the
     * current account of a signed-in page resets as signed out and names the rest; any other
     * partial result stays.
     */
    public fun decide(shown: AccountsView, result: SignOutAllResult): SignOutAllDecision {
        if (result.complete) return SignOutAllDecision.ResetSignedOut(null)
        if (result.currentCleared && shown.current != null) {
            val names = result.remaining.map { held ->
                shown.others.firstOrNull { it.id == held.id }?.name ?: "@${held.handle}"
            }
            return SignOutAllDecision.ResetSignedOut(SessionNotice(names.size, names))
        }
        return SignOutAllDecision.Stay(AccountsView.remainingAfterSignOut(shown, result.currentCleared, result.remaining))
    }
}
