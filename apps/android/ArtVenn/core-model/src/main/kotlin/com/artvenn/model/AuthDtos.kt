package com.artvenn.model

import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

// A2b auth DTOs: native sessions, sign-in challenges, password sign-in,
// registration, password reset, factor changes and the account security view
// (contract #468, Development only before S1). Responses follow D24: extra
// properties are ignored, and each enum comment states how an unfamiliar wire
// value is handled. Request types validate their published grammar on
// construction, so the client cannot build a request the contract refuses.
//
// Credential safety (criterion 4): a session credential and every auth proof
// (continuation, handoff and reauthentication values) are opaque types whose
// toString never shows the value. Request types that carry a password or a
// code redact their toString as a whole.

private val OPAQUE_GRAMMAR = Regex("^[A-Za-z0-9_-]{43}$")

/**
 * A Backend-issued opaque value in the published grammar `^[A-Za-z0-9_-]{43}$`.
 * A value outside the grammar is refused, which a decoder reports as an
 * invalid payload. The value never appears in [toString] or in an exception.
 */
public sealed class OpaqueAuthValue(public val value: String) {
    init {
        // The message never names the value.
        require(OPAQUE_GRAMMAR.matches(value)) { "Malformed opaque auth value" }
    }

    override fun equals(other: Any?): Boolean =
        other != null && other.javaClass == javaClass && (other as OpaqueAuthValue).value == value

    override fun hashCode(): Int = value.hashCode()

    override fun toString(): String = "${javaClass.simpleName}(redacted)"
}

/** The session credential sent as `Authorization: Bearer` on operations that declare session security. */
@Serializable(with = SessionCredentialSerializer::class)
public class SessionCredential(value: String) : OpaqueAuthValue(value)

/**
 * A short-lived auth proof: a challenge continuation, a registration or reset
 * handoff, or a reauthentication proof. It travels only in request bodies.
 */
@Serializable(with = AuthProofSerializer::class)
public class AuthProof(value: String) : OpaqueAuthValue(value)

internal object SessionCredentialSerializer : KSerializer<SessionCredential> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("com.artvenn.model.SessionCredential", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): SessionCredential = SessionCredential(decoder.decodeString())

    override fun serialize(encoder: Encoder, value: SessionCredential) {
        encoder.encodeString(value.value)
    }
}

internal object AuthProofSerializer : KSerializer<AuthProof> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("com.artvenn.model.AuthProof", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): AuthProof = AuthProof(decoder.decodeString())

    override fun serialize(encoder: Encoder, value: AuthProof) {
        encoder.encodeString(value.value)
    }
}

/** The public identity of a signed-in account (`PublicUserProfile`), as `getCurrentUser` and every session return it. */
@Serializable
public data class PublicUserProfile(
    public val id: String,
    public val handle: String,
    public val displayName: String,
    public val studioName: String? = null,
) {
    init {
        // The Web parses every grant and `me` answer with publicUserProfileSchema.
        require(isPublicUserId(id))
        require(PROFILE_HANDLE.matches(handle))
        require(displayName.length in 1..MAX_PROFILE_DISPLAY_NAME)
    }
}

private val PROFILE_HANDLE = Regex("^[a-z][a-z0-9-]{2,31}$")
private const val MAX_PROFILE_DISPLAY_NAME = 40

/**
 * The published `^\\S+$` id grammar (1 to 128 characters) under ECMA-262
 * semantics: no character that is whitespace in Unicode, so U+00A0 and U+3000
 * are refused as the JSON Schema refuses them.
 */
public fun isPublicUserId(value: String): Boolean =
    value.length in 1..128 && value.none { it.isWhitespace() || it == '\u00A0' || it == '\uFEFF' }

/**
 * A native session grant `{token, expiresAt, profile}`. The JSON field `token`
 * is the Kotlin property [credential]. [expiresAt] must parse as a date-time,
 * as the Web requires (`hasCompletedAuthSession`); it is stored but never used
 * to decide validity (ruling 2).
 */
@Serializable
public data class AuthSession(
    @SerialName("token") public val credential: SessionCredential,
    public val expiresAt: String,
    public val profile: PublicUserProfile,
) {
    init {
        try {
            OffsetDateTime.parse(expiresAt)
        } catch (_: DateTimeParseException) {
            throw IllegalArgumentException("Malformed session expiry")
        }
    }
}

/**
 * The auth capability profile. An unfamiliar profile is UNKNOWN, which the
 * sign-in layer treats as a capability error, as the Web's strict parse does.
 */
@Serializable
public enum class AuthCapabilityProfile {
    @SerialName("full-local") FULL_LOCAL,
    @SerialName("email-first") EMAIL_FIRST,
    @SerialName("password-only") PASSWORD_ONLY,
    @SerialName("disabled") DISABLED,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

/** A code channel's availability. [reason] is published as required and nullable. */
@Serializable
public data class AuthChannelCapability(
    public val available: Boolean,
    public val reason: String?,
)

/**
 * A password identifier kind. An unfamiliar kind is UNKNOWN, which the sign-in
 * layer ignores (it offers no pill for it). The client never sends UNKNOWN.
 */
@Serializable
public enum class PasswordIdentifier {
    @SerialName("email") EMAIL,
    @SerialName("phone") PHONE,
    @SerialName("handle") HANDLE,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class PasswordCapability(
    public val available: Boolean,
    public val identifiers: List<PasswordIdentifier>,
    public val reason: String?,
)

@Serializable
public data class RegistrationAgreement(
    public val version: String,
    public val title: String,
    public val body: String,
)

/**
 * Registration availability. As the published union requires, an available
 * registration carries its agreement; one without is an invalid payload.
 */
@Serializable
public data class RegistrationCapability(
    public val available: Boolean,
    public val agreement: RegistrationAgreement?,
    public val reason: String?,
    public val invitationRequired: Boolean? = null,
) {
    init {
        require(!available || agreement != null) { "Available registration without an agreement" }
    }
}

@Serializable
public data class AuthCapabilities(
    public val profile: AuthCapabilityProfile,
    public val email: AuthChannelCapability,
    public val phone: AuthChannelCapability,
    public val developmentOnly: Boolean,
    public val password: PasswordCapability? = null,
    public val registration: RegistrationCapability? = null,
)

/** A code channel. An unfamiliar channel is UNKNOWN; the client never sends UNKNOWN. */
@Serializable
public enum class AuthChannel {
    @SerialName("email") EMAIL,
    @SerialName("phone") PHONE,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

/** Why a challenge is requested. Request-only: every value is one the client sends. */
@Serializable
public enum class AuthChallengePurpose(
    /** Whether the request carries the current session (ruling 25). */
    public val needsSession: Boolean,
) {
    @SerialName("sign_in") SIGN_IN(false),
    @SerialName("register") REGISTER(false),
    @SerialName("password_reset") PASSWORD_RESET(false),
    @SerialName("reauthenticate") REAUTHENTICATE(true),
    @SerialName("link") LINK(true),
    @SerialName("replace") REPLACE(true),
}

/**
 * `createSignInChallenge`. Sign-in, registration and reset name the
 * [identifier]; reauthentication names none (the Backend uses the bound
 * contact); link and replace name the new contact and carry [reauthProof].
 * [invitationCode] goes only with a registration challenge.
 */
@Serializable
public data class AuthChallengeRequest(
    public val channel: AuthChannel,
    public val purpose: AuthChallengePurpose,
    public val idempotencyKey: String,
    public val identifier: String? = null,
    public val invitationCode: String? = null,
    @SerialName("reauthToken") public val reauthProof: AuthProof? = null,
) {
    init {
        require(channel != AuthChannel.UNKNOWN)
        requireRequestIdentity(idempotencyKey)
        when (purpose) {
            AuthChallengePurpose.REAUTHENTICATE -> require(identifier == null && reauthProof == null)
            AuthChallengePurpose.LINK, AuthChallengePurpose.REPLACE -> require(identifier != null && reauthProof != null)
            else -> require(identifier != null && reauthProof == null)
        }
        require(identifier == null || identifier.length in 1..MAX_IDENTIFIER)
        require(invitationCode == null || (purpose == AuthChallengePurpose.REGISTER && INVITATION_CODE.matches(invitationCode)))
    }

    override fun toString(): String = "AuthChallengeRequest(${purpose.name}, redacted)"
}

@Serializable
public data class AuthChallengeAccepted(
    public val challengeId: String,
    public val maskedTarget: String,
    /** Optional here, so a missing value falls back to the Web's 60 s cooldown (ruling 8). */
    public val resendAvailableAt: String? = null,
    @SerialName("continuationToken") public val continuation: AuthProof? = null,
)

/** `verifySignInChallenge`. It never carries the session credential. */
@Serializable
public data class AuthVerifyRequest(
    public val challengeId: String,
    public val code: String,
    @SerialName("continuationToken") public val continuation: AuthProof,
    public val idempotencyKey: String,
) {
    init {
        require(CHALLENGE_ID.matches(challengeId))
        require(CODE.matches(code))
        requireRequestIdentity(idempotencyKey)
    }

    override fun toString(): String = "AuthVerifyRequest(redacted)"
}

/**
 * The outcome-discriminated verify answer. An unfamiliar outcome is [Unknown],
 * which each flow treats as a step that cannot continue.
 */
public sealed interface AuthVerifyResult {
    @Serializable
    public data class SignedIn(public val session: AuthSession) : AuthVerifyResult

    @Serializable
    public data class RegistrationRequired(
        @SerialName("handoffToken") public val handoff: AuthProof,
        public val channel: AuthChannel,
        public val maskedTarget: String,
    ) : AuthVerifyResult

    @Serializable
    public data class PasswordResetRequired(
        @SerialName("handoffToken") public val handoff: AuthProof,
        public val channel: AuthChannel,
        public val maskedTarget: String,
    ) : AuthVerifyResult

    @Serializable
    public data class AlreadyRegistered(public val channel: AuthChannel) : AuthVerifyResult

    @Serializable
    public data class Reauthenticated(@SerialName("reauthToken") public val reauthProof: AuthProof) : AuthVerifyResult

    public data object Unknown : AuthVerifyResult

    public companion object {
        /** The wire value of `outcome` for each modeled variant. */
        public val outcomes: Map<String, KSerializer<out AuthVerifyResult>> = mapOf(
            "signed_in" to SignedIn.serializer(),
            "registration_required" to RegistrationRequired.serializer(),
            "password_reset_required" to PasswordResetRequired.serializer(),
            "already_registered" to AlreadyRegistered.serializer(),
            "reauthenticated" to Reauthenticated.serializer(),
        )
    }
}

/** `passwordSignIn`. The JSON field `password` is the Kotlin property [passwordText]. */
@Serializable
public data class AuthPasswordLoginRequest(
    public val channel: PasswordIdentifier,
    public val identifier: String,
    @SerialName("password") public val passwordText: String,
    public val idempotencyKey: String,
) {
    init {
        require(channel != PasswordIdentifier.UNKNOWN)
        require(identifier.length in 1..MAX_IDENTIFIER)
        require(passwordText.length <= MAX_SIGN_IN_PASSWORD_LENGTH)
        requireRequestIdentity(idempotencyKey)
    }

    override fun toString(): String = "AuthPasswordLoginRequest(redacted)"
}

/** The answer of `passwordSignIn` (200) and `registerPublicAccount` (201): the new session. */
@Serializable
public data class AuthSessionResult(public val session: AuthSession)

/**
 * `registerPublicAccount`. [studioName] and [studioNameSuffix] are sent
 * together or not at all. [agreementVersion] is sent only by the release build
 * (ruling 26).
 */
@Serializable
public data class AuthRegistrationRequest(
    @SerialName("handoffToken") public val handoff: AuthProof,
    public val displayName: String,
    public val idempotencyKey: String,
    @SerialName("password") public val passwordText: String? = null,
    public val agreementVersion: String? = null,
    public val studioName: String? = null,
    public val studioNameSuffix: String? = null,
    public val agreement: Boolean = true,
) {
    init {
        require(agreement)
        require(displayName.length in 1..MAX_DISPLAY_NAME)
        requireRequestIdentity(idempotencyKey)
        require(agreementVersion == null || agreementVersion.length in 1..MAX_AGREEMENT_VERSION)
        require((studioName == null) == (studioNameSuffix == null))
    }

    override fun toString(): String = "AuthRegistrationRequest(redacted)"
}

/** `resetPublicAccountPassword`. */
@Serializable
public data class AuthPasswordResetRequest(
    @SerialName("handoffToken") public val handoff: AuthProof,
    @SerialName("password") public val passwordText: String,
    public val idempotencyKey: String,
) {
    init {
        requireRequestIdentity(idempotencyKey)
    }

    override fun toString(): String = "AuthPasswordResetRequest(redacted)"
}

/** The reset answer. Anything but `reset: true` is an invalid payload, as on the Web. */
@Serializable
public data class AuthPasswordResetResult(public val reset: Boolean) {
    init {
        require(reset)
    }
}

/**
 * A factor's state. An unfamiliar state is UNKNOWN, which 账号与安全 shows as
 * unavailable and offers no action for.
 */
@Serializable
public enum class AuthFactorState {
    @SerialName("unbound") UNBOUND,
    @SerialName("verified") VERIFIED,
    @SerialName("unavailable") UNAVAILABLE,
    @SerialName("pending") PENDING,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class AuthFactor(
    public val channel: AuthChannel,
    public val state: AuthFactorState,
    public val masked: String?,
    public val usable: Boolean,
    public val version: Int,
)

/** `getAuthAccountSecurity`: the signed-in account's own factors and capabilities. */
@Serializable
public data class AuthAccountSecurity(
    public val userId: String,
    public val email: AuthFactor,
    public val phone: AuthFactor,
    public val capabilities: AuthCapabilities,
)

/** `completeAuthFactor`: finish a link or a replacement. */
@Serializable
public data class AuthFactorCompleteRequest(
    public val challengeId: String,
    public val code: String,
    @SerialName("continuationToken") public val continuation: AuthProof,
    @SerialName("reauthToken") public val reauthProof: AuthProof,
    public val expectedVersion: Int,
    public val idempotencyKey: String,
) {
    init {
        require(CHALLENGE_ID.matches(challengeId))
        require(CODE.matches(code))
        require(expectedVersion >= 0)
        requireRequestIdentity(idempotencyKey)
    }

    override fun toString(): String = "AuthFactorCompleteRequest(redacted)"
}

/** `unlinkAuthFactor`. The published version is exclusive of 0. */
@Serializable
public data class AuthUnlinkRequest(
    public val channel: AuthChannel,
    @SerialName("reauthToken") public val reauthProof: AuthProof,
    public val expectedVersion: Int,
    public val idempotencyKey: String,
) {
    init {
        require(channel != AuthChannel.UNKNOWN)
        require(expectedVersion > 0)
        requireRequestIdentity(idempotencyKey)
    }

    override fun toString(): String = "AuthUnlinkRequest(redacted)"
}

/** The answer of both factor commands: the applied account and the reissued session (ruling 25). */
@Serializable
public data class AuthFactorUpdated(
    public val account: AuthAccountSecurity,
    public val session: AuthSession,
)

internal const val MAX_IDENTIFIER = 254
internal const val MAX_SIGN_IN_PASSWORD_LENGTH = 80
internal const val MAX_DISPLAY_NAME = 40
internal const val MAX_AGREEMENT_VERSION = 64
private val CHALLENGE_ID = Regex("^challenge-[0-9a-f]{32}$")
private val CODE = Regex("^[0-9]{6}$")
private val INVITATION_CODE = Regex("^[A-Za-z0-9_-]{22}$")
