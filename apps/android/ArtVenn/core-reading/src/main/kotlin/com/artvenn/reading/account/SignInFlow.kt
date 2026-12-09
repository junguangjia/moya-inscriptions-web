package com.artvenn.reading.account

import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import kotlin.math.ceil

// The sign-in layer's flow rules (A2b r7 B03 to B08, rulings 8 and 9):
// apps/web/features/auth/auth-flow.tsx (`perform`, `handleFailure`, `send`, `verify`,
// `loginWithPassword`, `acceptPassword`, `confirm`). Copy lives in the app's string resources;
// these rules answer message keys.

/** The five operations, each with its own retry key. */
public enum class SignInOperation { SEND, VERIFY, CONFIRM, PASSWORD_LOGIN, RESET }

/** How an auth request ended. */
public sealed interface AuthAnswer {
    /** An HTTP answer; [reason] is `error.message`, when there is one. */
    public data class Status(val status: Int, val reason: String? = null) : AuthAnswer

    /** A connection failure (ruling 9): 「连接中断，尚未确认…」. */
    public data object Thrown : AuthAnswer

    /** The client timeout, the native form of the relay's 15 s upstream timeout (ruling 9). */
    public data object TimedOut : AuthAnswer
}

/** Every message the sign-in layer shows; the app maps each to its Web string. */
public enum class SignInMessage {
    CHANNEL_UNAVAILABLE, INVALID_IDENTIFIER, INVALID_DISPLAY_NAME, INVALID_PASSWORD, INVALID_STUDIO_NAME,
    INVALID_CREDENTIALS, AGREEMENT_REQUIRED, RATE_LIMITED, CODE_EXHAUSTED, CODE_INVALID, CODE_EXPIRED,
    CODE_SUPERSEDED, PROOF_REJECTED, ACCOUNT_SUSPENDED, UNAUTHENTICATED, DELIVERY_FAILED, DELIVERY_UNKNOWN,
    PROVENANCE_REJECTED, NOT_CONFIGURED, INVITATION_REQUIRED, INVITATION_INVALID, ACCOUNT_LIMIT,
    ACCOUNT_STATE_UNAVAILABLE,

    /** 「暂时无法完成，请稍后重试。」: an unmapped reason, a body-less answer or a timeout. */
    GENERIC,

    /** 「验证结果暂时无法确认，请稍后再点确认。」: AUTH_DELIVERY_UNKNOWN outside a send. */
    VERIFY_RESULT_UNKNOWN,
    THROWN_SEND, THROWN_VERIFY, THROWN_CONFIRM, THROWN_PASSWORD_LOGIN, THROWN_RESET,

    /** 「这次发送无法继续验证，请重新获取验证码。」 */
    SEND_CANNOT_CONTINUE,

    /** 「这次验证无法继续，请重新验证。」 */
    VERIFY_CANNOT_CONTINUE,

    /** 「这个账号已经注册，请前往登录并重新验证。」 */
    ALREADY_REGISTERED,

    /** 「账户创建结果暂时无法确认，请重新验证。」 */
    REGISTRATION_UNCONFIRMED,

    // Client validation.
    ENTER_VALID_HANDLE, ENTER_VALID_EMAIL_OR_HANDLE, ENTER_VALID_EMAIL, ENTER_VALID_PHONE, ENTER_VALID_INVITATION,
    ENTER_PASSWORD, PASSWORD_MISMATCH,
}

/** Where a message shows: under a field, or in the form box when [SignInFeedback.field] is null. */
public enum class SignInField { IDENTIFIER, INVITATION_CODE, CODE, PASSWORD, PASSWORD_CONFIRM, DISPLAY_NAME, STUDIO_NAME, AGREEMENT }

/** The recovery action that replaces the primary button: 重新验证 or 去登录. */
public enum class SignInRecovery { RESTART, LOGIN }

public data class SignInFeedback(
    val message: SignInMessage,
    val field: SignInField? = null,
    val recovery: SignInRecovery? = null,
)

/** A failure's feedback and its effects on the flow (`handleFailure`, the `perform` catch). */
public data class SignInFailure(
    val feedback: SignInFeedback,
    /** Drop the challenge, the handoff and the code, and uncheck the agreement. */
    val clearProofs: Boolean = false,
    /** Back to the identifier step, with the masked target cleared. */
    val toIdentifier: Boolean = false,
    val clearPasswords: Boolean = false,
    val reloadCapabilities: Boolean = false,
    /** AUTH_INVALID_PASSWORD from the profile step returns to the password step. */
    val toPasswordStep: Boolean = false,
    /** AUTH_CODE_INVALID keeps the challenge and selects the code. */
    val selectCode: Boolean = false,
)

public object SignInReasons {
    private val MESSAGES: Map<String, SignInMessage> = mapOf(
        "AUTH_CHANNEL_UNAVAILABLE" to SignInMessage.CHANNEL_UNAVAILABLE,
        "AUTH_INVALID_IDENTIFIER" to SignInMessage.INVALID_IDENTIFIER,
        "AUTH_INVALID_DISPLAY_NAME" to SignInMessage.INVALID_DISPLAY_NAME,
        "AUTH_INVALID_PASSWORD" to SignInMessage.INVALID_PASSWORD,
        "AUTH_INVALID_STUDIO_NAME" to SignInMessage.INVALID_STUDIO_NAME,
        "AUTH_INVALID_CREDENTIALS" to SignInMessage.INVALID_CREDENTIALS,
        "AUTH_AGREEMENT_REQUIRED" to SignInMessage.AGREEMENT_REQUIRED,
        "AUTH_RATE_LIMITED" to SignInMessage.RATE_LIMITED,
        "AUTH_CODE_EXHAUSTED" to SignInMessage.CODE_EXHAUSTED,
        "AUTH_CODE_INVALID" to SignInMessage.CODE_INVALID,
        "AUTH_CODE_EXPIRED" to SignInMessage.CODE_EXPIRED,
        "AUTH_CODE_SUPERSEDED" to SignInMessage.CODE_SUPERSEDED,
        "AUTH_PROOF_REJECTED" to SignInMessage.PROOF_REJECTED,
        "AUTH_ACCOUNT_SUSPENDED" to SignInMessage.ACCOUNT_SUSPENDED,
        "AUTH_UNAUTHENTICATED" to SignInMessage.UNAUTHENTICATED,
        "AUTH_DELIVERY_FAILED" to SignInMessage.DELIVERY_FAILED,
        "AUTH_DELIVERY_UNKNOWN" to SignInMessage.DELIVERY_UNKNOWN,
        "AUTH_PROVENANCE_REJECTED" to SignInMessage.PROVENANCE_REJECTED,
        "AUTH_NOT_CONFIGURED" to SignInMessage.NOT_CONFIGURED,
        "AUTH_INVITATION_REQUIRED" to SignInMessage.INVITATION_REQUIRED,
        "AUTH_INVITATION_INVALID" to SignInMessage.INVITATION_INVALID,
        // The add-mode refusals: local natively (ruling 6), kept in the map as on the Web.
        ACCOUNT_LIMIT to SignInMessage.ACCOUNT_LIMIT,
        ACCOUNT_STATE_UNAVAILABLE to SignInMessage.ACCOUNT_STATE_UNAVAILABLE,
    )
    private val RESTART = setOf(
        "AUTH_CODE_EXPIRED", "AUTH_CODE_SUPERSEDED", "AUTH_CODE_EXHAUSTED",
        "AUTH_PROOF_REJECTED", "AUTH_PROVENANCE_REJECTED", "AUTH_UNAUTHENTICATED",
    )
    private val FIELDS: Map<String, SignInField> = mapOf(
        "AUTH_CODE_INVALID" to SignInField.CODE,
        "AUTH_INVALID_IDENTIFIER" to SignInField.IDENTIFIER,
        "AUTH_INVALID_DISPLAY_NAME" to SignInField.DISPLAY_NAME,
        "AUTH_INVALID_PASSWORD" to SignInField.PASSWORD,
        "AUTH_INVALID_STUDIO_NAME" to SignInField.STUDIO_NAME,
        "AUTH_AGREEMENT_REQUIRED" to SignInField.AGREEMENT,
    )
    public const val ACCOUNT_LIMIT: String = "AUTH_ACCOUNT_LIMIT"
    public const val ACCOUNT_STATE_UNAVAILABLE: String = "AUTH_ACCOUNT_STATE_UNAVAILABLE"
    public const val DELIVERY_UNKNOWN: String = "AUTH_DELIVERY_UNKNOWN"

    public fun isMapped(reason: String?): Boolean = reason != null && reason in MESSAGES

    /** `messageOf`: the reason's message, else the generic one. */
    public fun message(reason: String?): SignInMessage = reason?.let { MESSAGES[it] } ?: SignInMessage.GENERIC

    /** `handleFailure(operation, body)` for a non-success answer. */
    public fun failure(operation: SignInOperation, reason: String?, step: SignInStep, invitationRequired: Boolean): SignInFailure {
        val reload = reason == "AUTH_CHANNEL_UNAVAILABLE"
        val message = message(reason)
        return when {
            reason == ACCOUNT_LIMIT -> SignInFailure(
                SignInFeedback(message), clearProofs = true, toIdentifier = true, clearPasswords = true,
            )
            reason == "AUTH_INVITATION_REQUIRED" || reason == "AUTH_INVITATION_INVALID" -> SignInFailure(
                SignInFeedback(message, if (invitationRequired) SignInField.INVITATION_CODE else null),
                clearProofs = true, toIdentifier = true, clearPasswords = true, reloadCapabilities = true,
            )
            reason in RESTART -> SignInFailure(SignInFeedback(message, recovery = SignInRecovery.RESTART), clearProofs = true)
            reason == DELIVERY_UNKNOWN && operation != SignInOperation.SEND ->
                SignInFailure(SignInFeedback(SignInMessage.VERIFY_RESULT_UNKNOWN))
            else -> {
                val deliveryOnSend = operation == SignInOperation.SEND &&
                    (reason == "AUTH_DELIVERY_FAILED" || reason == DELIVERY_UNKNOWN)
                SignInFailure(
                    SignInFeedback(message, reason?.let { FIELDS[it] }),
                    clearProofs = deliveryOnSend,
                    toIdentifier = deliveryOnSend,
                    reloadCapabilities = reload,
                    toPasswordStep = reason == "AUTH_INVALID_PASSWORD" && step == SignInStep.PROFILE,
                    selectCode = reason == "AUTH_CODE_INVALID",
                )
            }
        }
    }

    /** A connection failure: the operation's 「连接中断，尚未确认…」 copy; a send returns to the identifier. */
    public fun thrown(operation: SignInOperation): SignInFailure {
        val message = when (operation) {
            SignInOperation.SEND -> SignInMessage.THROWN_SEND
            SignInOperation.CONFIRM -> SignInMessage.THROWN_CONFIRM
            SignInOperation.PASSWORD_LOGIN -> SignInMessage.THROWN_PASSWORD_LOGIN
            SignInOperation.RESET -> SignInMessage.THROWN_RESET
            SignInOperation.VERIFY -> SignInMessage.THROWN_VERIFY
        }
        val send = operation == SignInOperation.SEND
        return SignInFailure(SignInFeedback(message), clearProofs = send, toIdentifier = send)
    }

    /** Any non-success answer, a connection failure or a timeout (a body-less 503 on the Web). */
    public fun failure(operation: SignInOperation, answer: AuthAnswer, step: SignInStep, invitationRequired: Boolean): SignInFailure =
        when (answer) {
            AuthAnswer.Thrown -> thrown(operation)
            AuthAnswer.TimedOut -> failure(operation, null, step, invitationRequired)
            is AuthAnswer.Status -> failure(operation, answer.reason, step, invitationRequired)
        }

    /** The add-mode refusal of ruling 6, shown as the Web relay's refusal was. */
    public fun addRefusal(refusal: AddRefusal, step: SignInStep): SignInFailure = failure(
        SignInOperation.SEND,
        if (refusal == AddRefusal.LIMIT) ACCOUNT_LIMIT else ACCOUNT_STATE_UNAVAILABLE,
        step,
        invitationRequired = false,
    )
}

/**
 * The sign-in layer's idempotency keys (ruling 8; `perform`): one key per operation for the same
 * serialized payload, so a manual retry of an unchanged payload reuses it and a changed payload
 * gets a new one. A key is dropped after a definite answer and kept after a thrown request, a
 * timeout, an answer ≥500 whose reason is not mapped, or AUTH_DELIVERY_UNKNOWN outside a send.
 * Keys live in memory only and die with the layer (ruling 9). Not thread-safe: one flow owns it.
 */
public class SignInKeys(private val newKey: () -> String) {
    private val held = mutableMapOf<SignInOperation, Pair<String, String>>()

    /** The key for this attempt; [payload] is the request body without its key, serialized. */
    public fun keyFor(operation: SignInOperation, payload: String): String {
        val previous = held[operation]
        val key = if (previous?.first == payload) previous.second else newKey()
        held[operation] = payload to key
        return key
    }

    public fun settle(operation: SignInOperation, answer: AuthAnswer) {
        if (keeps(operation, answer)) return
        held.remove(operation)
    }

    /** `restart()`: every key is forgotten. */
    public fun clear() {
        held.clear()
    }

    public companion object {
        public fun keeps(operation: SignInOperation, answer: AuthAnswer): Boolean = when (answer) {
            AuthAnswer.Thrown, AuthAnswer.TimedOut -> true
            is AuthAnswer.Status ->
                (answer.status >= 500 && !SignInReasons.isMapped(answer.reason)) ||
                    (operation != SignInOperation.SEND && answer.reason == SignInReasons.DELIVERY_UNKNOWN)
        }
    }
}

/** An accepted challenge. [continuation] is a proof: [toString] never prints it. */
public class AuthChallenge(
    public val challengeId: String,
    public val maskedTarget: String,
    public val resendAtMillis: Long,
    public val continuation: String,
) {
    override fun equals(other: Any?): Boolean =
        other is AuthChallenge && other.challengeId == challengeId && other.maskedTarget == maskedTarget &&
            other.resendAtMillis == resendAtMillis && other.continuation == continuation

    override fun hashCode(): Int = challengeId.hashCode()

    override fun toString(): String = "AuthChallenge($challengeId)"
}

/** The parsed fields of a `createSignInChallenge` 200 answer. */
public class ChallengeAnswer(
    public val challengeId: String?,
    public val maskedTarget: String?,
    public val resendAvailableAt: String?,
    public val continuation: String?,
) {
    override fun toString(): String = "ChallengeAnswer($challengeId)"
}

public sealed interface ChallengeAcceptance {
    public data class Accepted(val challenge: AuthChallenge) : ChallengeAcceptance

    /**
     * Not usable: back to the identifier with [SignInMessage.SEND_CANNOT_CONTINUE]. When the body
     * parsed, [resendAtMillis] still sets the cooldown.
     */
    public data class Rejected(val resendAtMillis: Long?) : ChallengeAcceptance
}

public object ChallengeRules {
    private val CHALLENGE_ID = Regex("^challenge-[0-9a-f]{32}$")
    private val PROOF = Regex("^[A-Za-z0-9_-]{43}$")

    /** The 60 s fallback cooldown of 账号与安全 only (ruling 8). */
    public const val SECURITY_FALLBACK_MILLIS: Long = 60_000

    public fun isProof(value: String?): Boolean = value != null && PROOF.matches(value)

    /** `Date.parse` of an ISO 8601 date-time; null when it does not parse. */
    public fun parseInstantMillis(value: String?): Long? {
        if (value == null) return null
        return try {
            Instant.parse(value).toEpochMilli()
        } catch (_: DateTimeParseException) {
            try {
                OffsetDateTime.parse(value).toInstant().toEpochMilli()
            } catch (_: DateTimeParseException) {
                null
            }
        }
    }

    /**
     * `challengeOf` plus the continuation rule (B04): `challengeId` pattern, `maskedTarget` 1–80
     * units, a parseable `resendAvailableAt`, and a continuation that is either returned or held
     * for the same `challengeId` (a replay omits it).
     */
    public fun accept(answer: ChallengeAnswer, previous: AuthChallenge?): ChallengeAcceptance {
        val challengeId = answer.challengeId
        val masked = answer.maskedTarget
        val resendAt = parseInstantMillis(answer.resendAvailableAt)
        val wellFormed = challengeId != null && CHALLENGE_ID.matches(challengeId) &&
            masked != null && masked.length in 1..80 && resendAt != null &&
            (answer.continuation == null || isProof(answer.continuation))
        if (!wellFormed) return ChallengeAcceptance.Rejected(null)
        val continuation = answer.continuation
            ?: previous?.takeIf { it.challengeId == challengeId }?.continuation
        if (!isProof(continuation)) return ChallengeAcceptance.Rejected(resendAt)
        return ChallengeAcceptance.Accepted(AuthChallenge(challengeId!!, masked!!, resendAt!!, continuation!!))
    }

    /** `ceil((resendAt − now) / 1000)`, never below zero. */
    public fun cooldownSeconds(resendAtMillis: Long, nowMillis: Long): Int =
        if (resendAtMillis <= nowMillis) 0 else ceil((resendAtMillis - nowMillis) / 1000.0).toInt()

    /** 账号与安全: `resendAvailableAt`, or 60 s from now when it is missing or does not parse. */
    public fun securityResendAt(resendAvailableAt: String?, nowMillis: Long): Long =
        parseInstantMillis(resendAvailableAt) ?: (nowMillis + SECURITY_FALLBACK_MILLIS)
}

/** The parsed fields of a `verifySignInChallenge` 200 answer. Proofs are never printed. */
public class VerifyAnswer(
    public val outcome: String?,
    /** `session` is complete: a well-formed credential, a parseable `expiresAt` and a valid profile. */
    public val sessionComplete: Boolean,
    public val handoff: String?,
    public val channel: String?,
    public val maskedTarget: String?,
) {
    override fun toString(): String = "VerifyAnswer($outcome)"
}

public sealed interface VerifyOutcome {
    public data object SignedIn : VerifyOutcome

    /** Registration or reset continues to the password step with this handoff. */
    public class ContinueToPassword(public val handoff: String, public val maskedTarget: String) : VerifyOutcome {
        override fun toString(): String = "ContinueToPassword($maskedTarget)"
    }

    /** 已注册: [SignInMessage.ALREADY_REGISTERED] with 去登录; proofs cleared. */
    public data object AlreadyRegistered : VerifyOutcome

    /** Anything else: [SignInMessage.VERIFY_CANNOT_CONTINUE] with 重新验证; proofs cleared. */
    public data object CannotContinue : VerifyOutcome
}

public object SignInOutcomes {
    /** The verify outcome table of B04. */
    public fun verify(mode: SignInMode, resetting: Boolean, channel: AuthChannel, answer: VerifyAnswer): VerifyOutcome {
        if (mode == SignInMode.SIGN_IN && !resetting && answer.outcome == "signed_in" && answer.sessionComplete) {
            return VerifyOutcome.SignedIn
        }
        val continues = (!resetting && answer.outcome == "registration_required") ||
            (resetting && answer.outcome == "password_reset_required")
        val masked = answer.maskedTarget
        if (continues && ChallengeRules.isProof(answer.handoff) && answer.channel == channel.wire &&
            masked != null && masked.length in 1..80
        ) {
            return VerifyOutcome.ContinueToPassword(answer.handoff!!, masked)
        }
        return if (answer.outcome == "already_registered") VerifyOutcome.AlreadyRegistered else VerifyOutcome.CannotContinue
    }

    /** The failure feedback of a verify outcome that does not continue. */
    public fun feedback(outcome: VerifyOutcome): SignInFailure? = when (outcome) {
        VerifyOutcome.AlreadyRegistered ->
            SignInFailure(SignInFeedback(SignInMessage.ALREADY_REGISTERED, recovery = SignInRecovery.LOGIN), clearProofs = true)
        VerifyOutcome.CannotContinue ->
            SignInFailure(SignInFeedback(SignInMessage.VERIFY_CANNOT_CONTINUE, recovery = SignInRecovery.RESTART), clearProofs = true)
        else -> null
    }

    /** `registerPublicAccount`: 201 + `registered` + a complete session; a bare 201 is unconfirmed. */
    public fun registration(status: Int, outcome: String?, sessionComplete: Boolean): RegistrationOutcome = when {
        status == 201 && outcome == "registered" && sessionComplete -> RegistrationOutcome.REGISTERED
        status == 201 -> RegistrationOutcome.UNCONFIRMED
        else -> RegistrationOutcome.FAILED
    }

    /** `resetPublicAccountPassword`: 200 with `reset === true`. */
    public fun resetSucceeded(status: Int, reset: Boolean?): Boolean = status == 200 && reset == true

    /** `passwordSignIn`: 200 with a complete session. */
    public fun passwordSignedIn(status: Int, sessionComplete: Boolean): Boolean = status == 200 && sessionComplete

    /** `hasCompletedAuthSession` plus the native need of a storable credential. */
    public fun sessionComplete(credential: String?, expiresAt: String?, profile: AccountProfile?): Boolean =
        SessionCredential.isWellFormed(credential) && ChallengeRules.parseInstantMillis(expiresAt) != null &&
            profile?.isWellFormed == true
}

public enum class RegistrationOutcome {
    /** To the avatar step. */
    REGISTERED,

    /** [SignInMessage.REGISTRATION_UNCONFIRMED] with 重新验证; proofs cleared. */
    UNCONFIRMED,

    /** `handleFailure("confirm")`. */
    FAILED,
}

/** A client check's result: the normalized value, or the feedback that stops the request. */
public sealed interface Checked<out T> {
    public data class Valid<T>(val value: T) : Checked<T>

    public data class Invalid(val feedback: SignInFeedback) : Checked<Nothing>
}

/** The password-login identifier and channel. */
public data class PasswordLoginIdentifier(val channel: PasswordIdentifier, val identifier: String)

/** The client checks of each step, in the Web's order. */
public object SignInChecks {
    /** `validateIdentifier` for password login (B03). */
    public fun passwordIdentifier(switches: SignInSwitches, channel: AuthChannel, input: String): Checked<PasswordLoginIdentifier> {
        val normalized = if (switches.passwordIdentifier == PasswordIdentifier.HANDLE) {
            SignInInputs.handle(input)
        } else {
            SignInInputs.identifier(channel, input)
        }
        if (normalized != null) return Checked.Valid(PasswordLoginIdentifier(switches.passwordIdentifier, normalized))
        val message = when {
            switches.handleOnly -> SignInMessage.ENTER_VALID_HANDLE
            switches.handleLogin -> SignInMessage.ENTER_VALID_EMAIL_OR_HANDLE
            channel == AuthChannel.EMAIL -> SignInMessage.ENTER_VALID_EMAIL
            else -> SignInMessage.ENTER_VALID_PHONE
        }
        return Checked.Invalid(SignInFeedback(message, SignInField.IDENTIFIER))
    }

    /** `loginWithPassword`: the identifier, then a non-empty password (no creation policy). */
    public fun passwordLogin(
        switches: SignInSwitches,
        channel: AuthChannel,
        identifier: String,
        password: String,
    ): Checked<PasswordLoginIdentifier> {
        val checked = passwordIdentifier(switches, channel, identifier)
        if (checked is Checked.Invalid) return checked
        if (password.isEmpty()) return Checked.Invalid(SignInFeedback(SignInMessage.ENTER_PASSWORD, SignInField.PASSWORD))
        return checked
    }

    /** `send`: the channel identifier, then the invitation when required. Answers `(identifier, invitation)`. */
    public fun send(
        switches: SignInSwitches,
        channel: AuthChannel,
        identifier: String,
        invitation: String,
    ): Checked<Pair<String, String?>> {
        val normalized = SignInInputs.identifier(channel, identifier) ?: return Checked.Invalid(
            SignInFeedback(
                if (channel == AuthChannel.EMAIL) SignInMessage.ENTER_VALID_EMAIL else SignInMessage.ENTER_VALID_PHONE,
                SignInField.IDENTIFIER,
            ),
        )
        if (!switches.invitationRequired) return Checked.Valid(normalized to null)
        val code = SignInInputs.invitation(invitation)
            ?: return Checked.Invalid(SignInFeedback(SignInMessage.ENTER_VALID_INVITATION, SignInField.INVITATION_CODE))
        return Checked.Valid(normalized to code)
    }

    /** `validatePassword`: the policy, then the confirmation. Null when both pass. */
    public fun newPassword(chosen: String, confirmation: String): SignInFeedback? = when {
        !PasswordPolicy.isValid(chosen) -> SignInFeedback(SignInMessage.INVALID_PASSWORD, SignInField.PASSWORD)
        chosen != confirmation -> SignInFeedback(SignInMessage.PASSWORD_MISMATCH, SignInField.PASSWORD_CONFIRM)
        else -> null
    }

    /** The profile step's checks before `registerPublicAccount`. */
    public sealed interface ProfileCheck {
        public data class Valid(val displayName: String, val studio: StudioNameWrite) : ProfileCheck

        public data class Invalid(val feedback: SignInFeedback) : ProfileCheck

        /** The passwords no longer pass: back to the password step with this feedback. */
        public data class BackToPassword(val feedback: SignInFeedback) : ProfileCheck
    }

    /** `confirm`: nickname, agreement, 斋号 pair, then the passwords again. */
    public fun profile(
        displayName: String,
        agreed: Boolean,
        agreementAvailable: Boolean,
        studioName: String,
        studioSuffix: String,
        password: String,
        confirmation: String,
    ): ProfileCheck {
        val nickname = Nicknames.normalize(displayName)
            ?: return ProfileCheck.Invalid(SignInFeedback(SignInMessage.INVALID_DISPLAY_NAME, SignInField.DISPLAY_NAME))
        if (!agreed || !agreementAvailable) {
            return ProfileCheck.Invalid(SignInFeedback(SignInMessage.AGREEMENT_REQUIRED, SignInField.AGREEMENT))
        }
        val studio = StudioNames.input(studioName, studioSuffix)
            ?: return ProfileCheck.Invalid(SignInFeedback(SignInMessage.INVALID_STUDIO_NAME, SignInField.STUDIO_NAME))
        newPassword(password, confirmation)?.let { return ProfileCheck.BackToPassword(it) }
        return ProfileCheck.Valid(nickname, studio)
    }
}
