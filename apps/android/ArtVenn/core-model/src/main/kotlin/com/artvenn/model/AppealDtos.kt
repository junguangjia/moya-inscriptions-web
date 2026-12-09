package com.artvenn.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * The Backend's short-lived appeal credential. This type cannot stand in for
 * SessionCredential. The only source is a dedicated restricted wire decoder.
 */
@Serializable(with = AppealCredentialSerializer::class)
public class AppealCredential internal constructor(value: String) : OpaqueAuthValue(value)

internal object AppealCredentialSerializer : KSerializer<AppealCredential> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("com.artvenn.model.AppealCredential", PrimitiveKind.STRING)

    override fun deserialize(decoder: Decoder): AppealCredential = AppealCredential(decoder.decodeString())

    override fun serialize(encoder: Encoder, value: AppealCredential) {
        encoder.encodeString(value.value)
    }
}

/** The native appeal sign-in grant; this never becomes an ordinary AuthSession. */
@Serializable
public data class AppealSessionGrant(
    @SerialName("token") public val credential: AppealCredential,
    public val expiresAt: String,
    public val profile: PublicUserProfile,
) {
    init {
        requireAppealExpiry(expiresAt)
    }

    override fun toString(): String = "AppealSessionGrant(redacted)"
}

@Serializable
public data class AppealSignInResult(public val outcome: String, public val session: AppealSessionGrant) {
    init {
        require(outcome == "appeal_signed_in")
    }

    override fun toString(): String = "AppealSignInResult(redacted)"
}

/** A restricted own-session recheck returns only identity metadata, never a credential. */
@Serializable
public data class CommunityAppealSession(public val expiresAt: String, public val profile: PublicUserProfile) {
    init {
        requireAppealExpiry(expiresAt)
    }

    override fun toString(): String = "CommunityAppealSession(redacted)"
}

@Serializable
public data class CommunityReportAppealRequest(public val text: String, public val requestId: String) {
    init {
        requireRequestIdentity(requestId)
        require(text.length <= 65_536 && text.trim(Char::isAppealWireWhitespace).length in 1..10_000)
    }

    override fun toString(): String = "CommunityReportAppealRequest(redacted)"
}

private fun requireAppealExpiry(value: String) {
    require(value.endsWith('Z'))
    requirePublishedOffsetDateTime(value)
}

// JavaScript String.trim, used by the Backend to check the appeal text.
private fun Char.isAppealWireWhitespace(): Boolean =
    this in '\t'..'\r' || category == CharCategory.SPACE_SEPARATOR ||
        this in '\u2028'..'\u2029' || this == '\ufeff'
