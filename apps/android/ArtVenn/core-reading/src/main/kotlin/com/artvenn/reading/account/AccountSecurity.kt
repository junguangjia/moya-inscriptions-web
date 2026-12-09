package com.artvenn.reading.account

// 账号与安全 factor flows (A2b r7 B33, rulings 8, 9 and 25):
// apps/web/features/auth/account-security.tsx (`proofFor`, `begin`, `readChallenge`, `submit`,
// `applyAccount`, `showFailure`). The Web mints a fresh key per request and invents a 60 s
// cooldown when `resendAvailableAt` is missing; natively the two factor commands keep their key
// after an uncertain answer (ruling 25).

/** Every message of 账号与安全's flows; the app maps each to its Web string (ruling 28 for STALE_VERSION). */
public enum class SecurityMessage {
    CHANNEL_UNAVAILABLE, INVALID_IDENTIFIER, CODE_EXHAUSTED, CODE_INVALID, CODE_EXPIRED, CODE_SUPERSEDED,
    RATE_LIMITED, PROOF_REJECTED, IDENTIFIER_CONFLICT, LAST_FACTOR, STALE_VERSION, UNAUTHENTICATED,
    DELIVERY_FAILED, DELIVERY_UNKNOWN, PROVENANCE_REJECTED, ACCOUNT_SUSPENDED,

    /** 「请求失败，请稍后重试。」 */
    FALLBACK,

    /** 「网络暂时不可用，请稍后重试。」: a thrown request (ruling 9). */
    NETWORK,

    /** 「这次验证无法继续，请重新获取验证码。」: a challenge answer without its id or continuation. */
    CHALLENGE_CANNOT_CONTINUE,

    /** 「这次验证不能继续，请重新开始。」: a verify answer that is not `reauthenticated`. */
    PROOF_CANNOT_CONTINUE,

    /** 「请先保留一种可用的登录方式。」 */
    KEEP_ONE_FACTOR,

    /** 「原{label}当前无法验证，暂时不能换绑。请在原联系方式恢复可用后重试。」 */
    REPLACE_PROOF_UNAVAILABLE,

    /** 「变更已确认，请重新读取账户信息。」 */
    CHANGE_CONFIRMED_REREAD,
}

/** A failure's message and whether only 返回并重新验证 remains (B33; account-security.tsx:245-256). */
public data class SecurityFailure(val message: SecurityMessage, val restartRequired: Boolean = false)

public object SecurityReasons {
    private val MESSAGES: Map<String, SecurityMessage> = mapOf(
        "AUTH_CHANNEL_UNAVAILABLE" to SecurityMessage.CHANNEL_UNAVAILABLE,
        "AUTH_INVALID_IDENTIFIER" to SecurityMessage.INVALID_IDENTIFIER,
        "AUTH_CODE_EXHAUSTED" to SecurityMessage.CODE_EXHAUSTED,
        "AUTH_CODE_INVALID" to SecurityMessage.CODE_INVALID,
        "AUTH_CODE_EXPIRED" to SecurityMessage.CODE_EXPIRED,
        "AUTH_CODE_SUPERSEDED" to SecurityMessage.CODE_SUPERSEDED,
        "AUTH_RATE_LIMITED" to SecurityMessage.RATE_LIMITED,
        "AUTH_PROOF_REJECTED" to SecurityMessage.PROOF_REJECTED,
        "AUTH_IDENTIFIER_CONFLICT" to SecurityMessage.IDENTIFIER_CONFLICT,
        "AUTH_LAST_FACTOR" to SecurityMessage.LAST_FACTOR,
        "AUTH_STALE_VERSION" to SecurityMessage.STALE_VERSION,
        "AUTH_UNAUTHENTICATED" to SecurityMessage.UNAUTHENTICATED,
        "AUTH_DELIVERY_FAILED" to SecurityMessage.DELIVERY_FAILED,
        "AUTH_DELIVERY_UNKNOWN" to SecurityMessage.DELIVERY_UNKNOWN,
        "AUTH_PROVENANCE_REJECTED" to SecurityMessage.PROVENANCE_REJECTED,
        "AUTH_ACCOUNT_SUSPENDED" to SecurityMessage.ACCOUNT_SUSPENDED,
    )

    /** The reasons after which submit and resend are disabled and 返回并重新验证 appears. */
    public val RESTART_REQUIRED: Set<String> =
        setOf("AUTH_PROOF_REJECTED", "AUTH_STALE_VERSION", "AUTH_UNAUTHENTICATED", "AUTH_PROVENANCE_REJECTED")

    public fun isMapped(reason: String?): Boolean = reason != null && reason in MESSAGES

    /** `showFailure` for a non-200 answer. */
    public fun failure(reason: String?): SecurityFailure =
        SecurityFailure(reason?.let { MESSAGES[it] } ?: SecurityMessage.FALLBACK, reason in RESTART_REQUIRED)

    /** Any failed answer: a thrown request or a timeout is 「网络暂时不可用，请稍后重试。」. */
    public fun failure(answer: AuthAnswer): SecurityFailure = when (answer) {
        AuthAnswer.Thrown, AuthAnswer.TimedOut -> SecurityFailure(SecurityMessage.NETWORK)
        is AuthAnswer.Status -> failure(answer.reason)
    }
}

/** The requests of 账号与安全. */
public enum class SecurityOperation { CHALLENGE, VERIFY, COMPLETE_FACTOR, UNLINK_FACTOR }

/**
 * 账号与安全's keys (ruling 8): a fresh key per request, as on the Web, except the two factor
 * commands (ruling 25), which keep their key and payload after an uncertain answer (a thrown
 * request, a timeout, or an answer ≥500 whose reason is not mapped) so an exact retry recovers the
 * grant while its receipt is open. Not thread-safe: one page owns it.
 */
public class SecurityKeys(private val newKey: () -> String) {
    private val held = mutableMapOf<SecurityOperation, Pair<String, String>>()

    public fun keyFor(operation: SecurityOperation, payload: String): String {
        if (!retainable(operation)) return newKey()
        val previous = held[operation]
        val key = if (previous?.first == payload) previous.second else newKey()
        held[operation] = payload to key
        return key
    }

    public fun settle(operation: SecurityOperation, answer: AuthAnswer) {
        if (!retainable(operation) || !uncertain(answer)) held.remove(operation)
    }

    /** Leaving or cancelling the flow forgets every retained key. */
    public fun clear() {
        held.clear()
    }

    public companion object {
        public fun retainable(operation: SecurityOperation): Boolean =
            operation == SecurityOperation.COMPLETE_FACTOR || operation == SecurityOperation.UNLINK_FACTOR

        public fun uncertain(answer: AuthAnswer): Boolean = when (answer) {
            AuthAnswer.Thrown, AuthAnswer.TimedOut -> true
            is AuthAnswer.Status -> answer.status >= 500 && !SecurityReasons.isMapped(answer.reason)
        }
    }
}

public enum class FactorAction { LINK, REPLACE, UNLINK }

/** A factor's state, with an explicit unknown case (D24). */
public enum class FactorState(public val wire: String?) {
    UNBOUND("unbound"),
    VERIFIED("verified"),
    UNAVAILABLE("unavailable"),
    PENDING("pending"),
    UNKNOWN(null),
    ;

    public companion object {
        public fun fromWire(value: String?): FactorState = entries.firstOrNull { it.wire != null && it.wire == value } ?: UNKNOWN
    }
}

public data class FactorStatus(val usable: Boolean, val state: FactorState, val version: Long, val masked: String?)

/** `getAuthAccountSecurity` as these rules use it. */
public data class SecurityAccount(
    val userId: String,
    val email: FactorStatus,
    val phone: FactorStatus,
    val emailCapability: Boolean,
    val phoneCapability: Boolean,
) {
    public fun factor(channel: AuthChannel): FactorStatus = if (channel == AuthChannel.EMAIL) email else phone

    public fun capability(channel: AuthChannel): Boolean = if (channel == AuthChannel.EMAIL) emailCapability else phoneCapability
}

/** A reauthentication proof (`reauthToken`). [toString] never prints it. */
public class ReauthProof(public val value: String) {
    override fun equals(other: Any?): Boolean = other is ReauthProof && other.value == value

    override fun hashCode(): Int = 0

    override fun toString(): String = "ReauthProof(redacted)"
}

public enum class FactorStep { PROOF, IDENTIFIER, FACTOR }

/**
 * One factor flow (`FactorFlow`). [challenge] is the current step's challenge, null before its
 * code was sent. [resendAtMillis] drives the step's cooldown. [reauth] is the proof once the proof
 * step's verify returned it; for unlink it marks [unlinkSent].
 */
public data class FactorFlow(
    val action: FactorAction,
    val target: AuthChannel,
    val proof: AuthChannel,
    val step: FactorStep,
    val challenge: AuthChallenge?,
    val reauth: ReauthProof?,
    val expectedVersion: Long,
    val masked: String,
    val resendAtMillis: Long,
) {
    /**
     * Unlink only: `unlinkAuthFactor` was sent with [reauth] and has no definite answer yet. The
     * flow stays on the proof step's screen; its submit resends the same command with the same key
     * and payload (ruling 25) instead of verifying the used proof code again.
     */
    public val unlinkSent: Boolean get() = action == FactorAction.UNLINK && reauth != null
}

/** The proof channel for an action, or the refusal. */
public sealed interface ProofChoice {
    public data class Proof(val channel: AuthChannel) : ProofChoice

    public data class Refused(val message: SecurityMessage) : ProofChoice
}

/** A completed flow's success line (B33). */
public enum class FactorSuccess {
    /** 「{label}换绑成功。下次请使用新的{label}登录；其他设备需重新登录。」 */
    REPLACED,

    /** 「{label}绑定成功。」 */
    LINKED,

    /** 「{label}解除绑定成功。」 */
    UNLINKED,
}

/** What the proof step's verify answer leads to. */
public sealed interface ProofVerified {
    /**
     * Unlink: in the same busy operation, `unlinkAuthFactor` with this proof. [flow] holds the
     * proof ([FactorFlow.unlinkSent]) so an uncertain answer can be retried exactly (ruling 25).
     */
    public data class Unlink(val flow: FactorFlow) : ProofVerified {
        public val channel: AuthChannel get() = flow.target
        public val reauth: ReauthProof get() = checkNotNull(flow.reauth)
        public val expectedVersion: Long get() = flow.expectedVersion
    }

    /** Link or replace: the identifier step. */
    public data class Identifier(val flow: FactorFlow) : ProofVerified

    public data class Failed(val failure: SecurityFailure) : ProofVerified
}

/** A challenge answer as 账号与安全 reads it (`readChallenge`). */
public sealed interface SecurityChallengeResult {
    public data class Accepted(val flow: FactorFlow) : SecurityChallengeResult

    public data class Failed(val failure: SecurityFailure) : SecurityChallengeResult
}

public object FactorRules {
    /** The buttons a row offers when its channel's capability is available (B33). */
    public fun actions(status: FactorStatus, capabilityAvailable: Boolean): List<FactorAction> = when {
        !capabilityAvailable -> emptyList()
        status.state == FactorState.UNBOUND -> listOf(FactorAction.LINK)
        status.state == FactorState.VERIFIED || status.state == FactorState.PENDING -> listOf(FactorAction.REPLACE, FactorAction.UNLINK)
        else -> emptyList()
    }

    /**
     * The proof channel (B33 "as on the Web"): replace proves with the target itself when it is
     * usable; link and unlink prove with the other channel when it is usable, else the target.
     */
    public fun proofFor(action: FactorAction, target: AuthChannel, account: SecurityAccount): ProofChoice = when {
        action == FactorAction.REPLACE ->
            if (account.factor(target).usable) {
                ProofChoice.Proof(target)
            } else {
                ProofChoice.Refused(SecurityMessage.REPLACE_PROOF_UNAVAILABLE)
            }
        account.factor(target.other).usable -> ProofChoice.Proof(target.other)
        account.factor(target).usable -> ProofChoice.Proof(target)
        else -> ProofChoice.Refused(SecurityMessage.KEEP_ONE_FACTOR)
    }

    /**
     * `begin`: the flow, at the proof step, with the proof channel's remembered cooldown. The
     * proof code is sent at once unless that cooldown is still running.
     */
    public fun begin(
        action: FactorAction,
        target: AuthChannel,
        account: SecurityAccount,
        proofResendAtMillis: Long,
    ): Pair<FactorFlow?, ProofChoice> {
        val choice = proofFor(action, target, account)
        if (choice !is ProofChoice.Proof) return null to choice
        val flow = FactorFlow(
            action, target, choice.channel, FactorStep.PROOF, null, null,
            account.factor(target).version, "", proofResendAtMillis,
        )
        return flow to choice
    }

    /** Whether the proof code is sent when the flow begins. */
    public fun sendsProofAtBegin(flow: FactorFlow, nowMillis: Long): Boolean = flow.resendAtMillis <= nowMillis

    /**
     * `readChallenge`: a 200 needs `challengeId` and a continuation; the cooldown comes from
     * `resendAvailableAt` or the 60 s fallback. Moves the flow to [step] (PROOF or FACTOR).
     */
    public fun challenge(flow: FactorFlow, step: FactorStep, answer: AuthAnswer, body: ChallengeAnswer?, nowMillis: Long): SecurityChallengeResult {
        if (answer !is AuthAnswer.Status || answer.status != 200) {
            return SecurityChallengeResult.Failed(SecurityReasons.failure(answer))
        }
        val challengeId = body?.challengeId
        val continuation = body?.continuation
        if (challengeId.isNullOrEmpty() || continuation.isNullOrEmpty()) {
            return SecurityChallengeResult.Failed(SecurityFailure(SecurityMessage.CHALLENGE_CANNOT_CONTINUE))
        }
        val resendAt = ChallengeRules.securityResendAt(body.resendAvailableAt, nowMillis)
        val masked = body.maskedTarget.orEmpty()
        return SecurityChallengeResult.Accepted(
            flow.copy(
                step = step,
                challenge = AuthChallenge(challengeId, masked, resendAt, continuation),
                // A new proof code starts the proof over; a held unlink proof is given up.
                reauth = if (step == FactorStep.PROOF) null else flow.reauth,
                masked = masked,
                resendAtMillis = resendAt,
            ),
        )
    }

    /** The proof step's verify: only `reauthenticated` with a proof continues. */
    public fun proofVerified(flow: FactorFlow, answer: AuthAnswer, outcome: String?, reauth: String?): ProofVerified {
        if (answer !is AuthAnswer.Status || answer.status != 200) return ProofVerified.Failed(SecurityReasons.failure(answer))
        if (outcome != "reauthenticated" || reauth.isNullOrEmpty()) {
            return ProofVerified.Failed(SecurityFailure(SecurityMessage.PROOF_CANNOT_CONTINUE))
        }
        val proof = ReauthProof(reauth)
        return if (flow.action == FactorAction.UNLINK) {
            ProofVerified.Unlink(flow.copy(reauth = proof))
        } else {
            ProofVerified.Identifier(
                flow.copy(step = FactorStep.IDENTIFIER, challenge = null, reauth = proof, masked = "", resendAtMillis = 0),
            )
        }
    }

    /** 「修改{target}」: back to the identifier step, keeping the cooldown. */
    public fun editIdentifier(flow: FactorFlow): FactorFlow =
        if (flow.step == FactorStep.FACTOR) flow.copy(step = FactorStep.IDENTIFIER, challenge = null) else flow

    /**
     * Submit is enabled with a challenge and exactly six digits, unless a restart is required. A
     * sent unlink never verifies its used proof code again: see [canRetryUnlink].
     */
    public fun canSubmitCode(flow: FactorFlow, code: String, restartRequired: Boolean): Boolean =
        !restartRequired && !flow.unlinkSent && flow.step != FactorStep.IDENTIFIER && flow.challenge != null &&
            SignInInputs.isCode(code)

    /**
     * Ruling 25: after an uncertain unlink answer, submit resends `unlinkAuthFactor` with the
     * flow's channel, [FactorFlow.reauth] and expectedVersion, so [SecurityKeys] gives the same key.
     */
    public fun canRetryUnlink(flow: FactorFlow, restartRequired: Boolean): Boolean = !restartRequired && flow.unlinkSent

    /**
     * The flow after a non-200 `unlinkAuthFactor` answer. An uncertain one ([SecurityKeys.uncertain])
     * keeps the proof for the exact retry; a definite one drops it and returns to the proof code,
     * as on the Web. A 200 completes the flow (`applyAccount`).
     */
    public fun unlinkAnswered(flow: FactorFlow, answer: AuthAnswer): FactorFlow =
        if (SecurityKeys.uncertain(answer)) flow else flow.copy(reauth = null)

    /** The identifier step sends once its cooldown has run out. */
    public fun canSendFactor(flow: FactorFlow, nowMillis: Long, restartRequired: Boolean): Boolean =
        !restartRequired && flow.step == FactorStep.IDENTIFIER && flow.reauth != null && flow.resendAtMillis <= nowMillis

    /** The 绑定进度 list shows for link and replace only. */
    public fun showsProgress(flow: FactorFlow): Boolean = flow.action != FactorAction.UNLINK

    public fun success(action: FactorAction): FactorSuccess = when (action) {
        FactorAction.REPLACE -> FactorSuccess.REPLACED
        FactorAction.LINK -> FactorSuccess.LINKED
        FactorAction.UNLINK -> FactorSuccess.UNLINKED
    }

    /** An account read is used only for the account this page shows. */
    public fun matches(account: SecurityAccount, expectedAccountId: String?): Boolean =
        expectedAccountId == null || account.userId == expectedAccountId
}
