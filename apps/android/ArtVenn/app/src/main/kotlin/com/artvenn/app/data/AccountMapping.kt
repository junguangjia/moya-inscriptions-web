package com.artvenn.app.data

import com.artvenn.model.AuthCapabilityProfile
import com.artvenn.model.AuthChallengeAccepted
import com.artvenn.model.AuthSession
import com.artvenn.model.AuthVerifyResult
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PublicUserProfile
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.PublicApiUnreachable
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.AuthAnswer
import com.artvenn.reading.account.AuthCapabilities
import com.artvenn.reading.account.AuthChannel
import com.artvenn.reading.account.AuthProfileKind
import com.artvenn.reading.account.ChallengeAnswer
import com.artvenn.reading.account.PasswordCapability
import com.artvenn.reading.account.PasswordIdentifier
import com.artvenn.reading.account.RegistrationAgreement
import com.artvenn.reading.account.RegistrationCapability
import com.artvenn.reading.account.SessionCredential
import com.artvenn.reading.account.SessionGrant
import com.artvenn.reading.account.SignInOutcomes
import com.artvenn.reading.account.VerifyAnswer
import com.artvenn.model.AuthCapabilities as WireCapabilities
import com.artvenn.model.AuthChannel as WireChannel
import com.artvenn.model.PasswordIdentifier as WirePasswordIdentifier
import com.artvenn.model.SessionCredential as WireCredential

// The core-model DTOs (the contract) mapped onto the core-reading account types (the rules).
// core-reading keeps its own types (slice 3), so this is the one place they meet. Credentials
// and proofs cross only as values; no mapping prints one.

internal fun PublicUserProfile.toAccountProfile(): AccountProfile = AccountProfile(id, handle, displayName, studioName)

/** A granted session: the credential, its stored-only expiry (ruling 2) and the profile. */
internal fun AuthSession.toGrant(): SessionGrant =
    SessionGrant(SessionCredential(credential.value, expiresAt), profile.toAccountProfile())

/**
 * The credential as the client sends it. A value outside the published grammar cannot be sent;
 * the DTO refuses it (IllegalArgumentException with no value in its message).
 */
internal fun SessionCredential.toWire(): WireCredential = WireCredential(value)

internal fun AuthChannel.toWire(): WireChannel = if (this == AuthChannel.EMAIL) WireChannel.EMAIL else WireChannel.PHONE

internal fun PasswordIdentifier.toWire(): WirePasswordIdentifier = when (this) {
    PasswordIdentifier.EMAIL -> WirePasswordIdentifier.EMAIL
    PasswordIdentifier.PHONE -> WirePasswordIdentifier.PHONE
    PasswordIdentifier.HANDLE -> WirePasswordIdentifier.HANDLE
}

private fun WireChannel.wireName(): String? = when (this) {
    WireChannel.EMAIL -> AuthChannel.EMAIL.wire
    WireChannel.PHONE -> AuthChannel.PHONE.wire
    WireChannel.UNKNOWN -> null
}

/** The capabilities the sign-in layer derives its switches from. Unfamiliar identifiers are dropped (D24). */
internal fun WireCapabilities.toReading(): AuthCapabilities {
    val rule = password?.let { value ->
        PasswordCapability(
            available = value.available,
            identifiers = value.identifiers.mapNotNull { identifier ->
                when (identifier) {
                    WirePasswordIdentifier.EMAIL -> PasswordIdentifier.EMAIL
                    WirePasswordIdentifier.PHONE -> PasswordIdentifier.PHONE
                    WirePasswordIdentifier.HANDLE -> PasswordIdentifier.HANDLE
                    WirePasswordIdentifier.UNKNOWN -> null
                }
            }.toSet(),
        )
    }
    return toReading(rule)
}

private fun WireCapabilities.toReading(rule: PasswordCapability?): AuthCapabilities = AuthCapabilities(
    profile = when (profile) {
        AuthCapabilityProfile.FULL_LOCAL -> AuthProfileKind.FULL_LOCAL
        AuthCapabilityProfile.EMAIL_FIRST -> AuthProfileKind.EMAIL_FIRST
        AuthCapabilityProfile.PASSWORD_ONLY -> AuthProfileKind.PASSWORD_ONLY
        AuthCapabilityProfile.DISABLED -> AuthProfileKind.DISABLED
        AuthCapabilityProfile.UNKNOWN -> AuthProfileKind.UNKNOWN
    },
    rule,
    emailAvailable = email.available,
    phoneAvailable = phone.available,
    developmentOnly = developmentOnly,
    registration = registration?.let { value ->
        RegistrationCapability(
            available = value.available,
            agreement = value.agreement?.let { RegistrationAgreement(it.version, it.title, it.body) },
            invitationRequired = value.invitationRequired == true,
        )
    },
)

internal fun AuthChallengeAccepted.toAnswer(): ChallengeAnswer =
    ChallengeAnswer(challengeId, maskedTarget, resendAvailableAt, continuation?.value)

/** The verify answer's fields, with the session's completeness checked as the Web does. */
internal fun AuthVerifyResult.toAnswer(): VerifyAnswer = when (this) {
    is AuthVerifyResult.SignedIn -> {
        val profile = session.profile.toAccountProfile()
        VerifyAnswer(
            outcome = "signed_in",
            sessionComplete = SignInOutcomes.sessionComplete(session.credential.value, session.expiresAt, profile),
            handoff = null,
            channel = null,
            maskedTarget = null,
        )
    }
    is AuthVerifyResult.RegistrationRequired ->
        VerifyAnswer("registration_required", false, handoff.value, channel.wireName(), maskedTarget)
    is AuthVerifyResult.PasswordResetRequired ->
        VerifyAnswer("password_reset_required", false, handoff.value, channel.wireName(), maskedTarget)
    is AuthVerifyResult.AlreadyRegistered -> VerifyAnswer("already_registered", false, null, channel.wireName(), null)
    is AuthVerifyResult.Reauthenticated -> VerifyAnswer("reauthenticated", false, null, null, null)
    AuthVerifyResult.Unknown -> VerifyAnswer(null, false, null, null, null)
}

/**
 * A failed auth request as the sign-in rules see it: an HTTP answer with its reason, a client
 * timeout (the relay's 15 s, ruling 9), or a connection failure. Null for anything else (an
 * invalid payload), which each operation handles as the Web handles an unusable body.
 */
internal fun Throwable.toAuthAnswer(): AuthAnswer? = when (this) {
    is PublicApiFailure -> AuthAnswer.Status(status, reason)
    is PublicApiUnreachable -> if (timedOut) AuthAnswer.TimedOut else AuthAnswer.Thrown
    is InvalidPublicApiPayload -> null
    else -> null
}
