package com.artvenn.model

import java.net.URI
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialInfo
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

public object PublicApiContract {
    public const val version: String = "1.0.0"
}

/**
 * Marks the property that decides whether a list item is readable. A list item
 * whose marked enum value, or a marked object's marked value, is unfamiliar is
 * omitted from its list (D24).
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
public annotation class OmitItemWhenUnknown

/**
 * Marks an optional property whose explicit null differs from its absence, so
 * the projection keeps the null instead of dropping it. The property's
 * serializer must accept null (D24 otherwise reads an optional null as absent).
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
public annotation class KeepExplicitNull

/** Preserve an unfamiliar health status without treating it as OK. */
@Serializable
public enum class HealthStatus {
    @SerialName("ok") OK,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class HealthResponse(public val status: HealthStatus)

/** Omit Catalog items with unfamiliar kinds. Only known kinds may be sent as query filters. */
@Serializable
public enum class CatalogKind(public val queryValue: String) {
    @SerialName("inscription") INSCRIPTION("inscription"),
    @SerialName("calligraphy") CALLIGRAPHY("calligraphy"),
}

@Serializable
public data class CatalogPage(
    public val items: List<CatalogSummary>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Int,
    public val totalPages: Long,
)

@Serializable
public data class CatalogSummary(
    public val id: String,
    @OmitItemWhenUnknown public val kind: CatalogKind,
    public val title: String,
    public val aliases: List<String>,
    public val periodLabel: String? = null,
    public val province: String? = null,
    public val representativeMedia: CatalogMedia? = null,
    public val summary: String? = null,
)

/** Expose an unfamiliar representative-media kind for generic presentation. */
@Serializable
public enum class MediaKind {
    @SerialName("image") IMAGE,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class CatalogMedia(
    public val id: String,
    public val kind: MediaKind,
    public val src: String,
    public val alt: String,
    public val width: Long,
    public val height: Long,
    public val placeholderColor: String? = null,
    public val renditions: List<CatalogRendition>? = null,
) {
    init {
        src.requireHttpUri()
    }
}

/** Preserve the rendition when its format hint is unfamiliar. */
@Serializable
public enum class CatalogRenditionType {
    @SerialName("image/jpeg") JPEG,
    @SerialName("image/webp") WEBP,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class CatalogRendition(
    public val src: String,
    public val width: Int,
    public val height: Int,
    public val contentType: CatalogRenditionType,
) {
    init {
        src.requireHttpUri()
    }
}

/** Route unrecognized codes to the generic error presentation. */
@Serializable
public enum class ApiErrorCode {
    CONFLICT,
    INVALID_QUERY,
    INVALID_INPUT,
    ITEM_NOT_FOUND,
    UNAUTHENTICATED,
    ACCESS_RESTRICTED,
    SERVICE_UNAVAILABLE,
    INTERNAL_ERROR,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class ApiErrorResponse(public val error: ApiError)

/** The published error envelope. For auth operations [message] is the machine reason (for example `AUTH_UNAUTHENTICATED`). */
@Serializable
public data class ApiError(
    public val code: ApiErrorCode,
    public val message: String,
    public val requestId: String,
)

public class InvalidPublicApiPayload : IllegalArgumentException("Invalid Public API payload")

public object PublicApiDtoCodec {
    private val writer = Json { explicitNulls = false; encodeDefaults = true }

    public fun decodeHealth(body: String): HealthResponse = decode(body, HealthResponse.serializer())

    public fun decodeCatalog(body: String): CatalogPage = decode(body, CatalogPage.serializer())

    public fun decodeCatalogSearch(body: String): CatalogSearchPage = decode(body, CatalogSearchPage.serializer())

    public fun decodeCatalogDetail(body: String): CatalogDetail = decode(body, CatalogDetail.serializer())

    public fun decodeContentCard(body: String): ContentCard = decode(body, ContentCard.serializer())

    public fun decodeDiscovery(body: String): DiscoveryPage = decode(body, DiscoveryPage.serializer())

    public fun decodeDiscoverQueue(body: String): DiscoverQueuePage = decode(body, DiscoverQueuePage.serializer())

    public fun decodeInterestOptions(body: String): DiscoverInterestOptions =
        decode(body, DiscoverInterestOptions.serializer())

    public fun decodeAuthor(body: String): AuthorProfile = decode(body, AuthorProfile.serializer())

    public fun decodeAuthorWorks(body: String): WorkPage = decode(body, WorkPage.serializer())

    public fun decodeContentCollection(body: String): ContentCollectionPage =
        decode(body, ContentCollectionPage.serializer())

    public fun decodeAuthorPeople(body: String): AuthorPeoplePage = decode(body, AuthorPeoplePage.serializer())

    public fun decodeWork(body: String): UserWork = decode(body, UserWork.serializer())

    public fun decodeContentState(body: String): ContentState = decode(body, ContentState.serializer())

    public fun decodeProductAccess(body: String): ProductAccess = decode(body, ProductAccess.serializer())

    public fun decodeError(body: String): ApiErrorResponse = decode(body, ApiErrorResponse.serializer())

    public fun encodeDiscoverQueueRequest(request: DiscoverQueueRequest): String =
        writer.encodeToString(DiscoverQueueRequest.serializer(), request)

    // A2b auth (#468).

    public fun decodeAuthCapabilities(body: String): AuthCapabilities = decode(body, AuthCapabilities.serializer())

    public fun decodeChallengeAccepted(body: String): AuthChallengeAccepted =
        decode(body, AuthChallengeAccepted.serializer())

    /** Choose the variant by `outcome`; an unfamiliar outcome is [AuthVerifyResult.Unknown]. */
    public fun decodeVerifyResult(body: String): AuthVerifyResult = sanitized {
        val json = Json.parseToJsonElement(body)
        require(json is JsonObject)
        val outcome = json["outcome"]
        require(outcome is JsonPrimitive && outcome.isString)
        val variant = AuthVerifyResult.outcomes[outcome.content] ?: return@sanitized AuthVerifyResult.Unknown
        Json.decodeFromJsonElement(variant, json.forReading(variant.descriptor))
    }

    public fun decodeSessionResult(body: String): AuthSessionResult = decode(body, AuthSessionResult.serializer())

    public fun decodePasswordResetResult(body: String): AuthPasswordResetResult =
        decode(body, AuthPasswordResetResult.serializer())

    public fun decodeFactorUpdated(body: String): AuthFactorUpdated = decode(body, AuthFactorUpdated.serializer())

    public fun decodeAccountSecurity(body: String): AuthAccountSecurity = decode(body, AuthAccountSecurity.serializer())

    public fun decodeCurrentUser(body: String): PublicUserProfile = decode(body, PublicUserProfile.serializer())

    public fun encodeChallengeRequest(request: AuthChallengeRequest): String =
        writer.encodeToString(AuthChallengeRequest.serializer(), request)

    public fun encodeVerifyRequest(request: AuthVerifyRequest): String =
        writer.encodeToString(AuthVerifyRequest.serializer(), request)

    public fun encodePasswordLoginRequest(request: AuthPasswordLoginRequest): String =
        writer.encodeToString(AuthPasswordLoginRequest.serializer(), request)

    public fun encodeRegistrationRequest(request: AuthRegistrationRequest): String =
        writer.encodeToString(AuthRegistrationRequest.serializer(), request)

    public fun encodePasswordResetRequest(request: AuthPasswordResetRequest): String =
        writer.encodeToString(AuthPasswordResetRequest.serializer(), request)

    public fun encodeFactorCompleteRequest(request: AuthFactorCompleteRequest): String =
        writer.encodeToString(AuthFactorCompleteRequest.serializer(), request)

    public fun encodeUnlinkRequest(request: AuthUnlinkRequest): String =
        writer.encodeToString(AuthUnlinkRequest.serializer(), request)

    // A2b community commands.

    public fun decodeSaved(body: String): SavedResult = decode(body, SavedResult.serializer())

    public fun decodeGuestFavoriteMerge(body: String): GuestFavoriteMergeResult =
        decode(body, GuestFavoriteMergeResult.serializer())

    public fun decodeAvatarUpdate(body: String): AvatarUpdateResult = decode(body, AvatarUpdateResult.serializer())

    public fun decodeUploadedMedia(body: String): UploadedMedia = decode(body, UploadedMedia.serializer())

    public fun encodeContentRelationUpdate(request: ContentRelationUpdate): String =
        writer.encodeToString(ContentRelationUpdate.serializer(), request)

    public fun encodeRelationshipUpdate(request: RelationshipUpdate): String =
        writer.encodeToString(RelationshipUpdate.serializer(), request)

    public fun encodeGuestFavoriteMerge(request: GuestFavoriteMerge): String =
        writer.encodeToString(GuestFavoriteMerge.serializer(), request)

    public fun encodePrivacyUpdate(request: PrivacyUpdate): String =
        writer.encodeToString(PrivacyUpdate.serializer(), request)

    public fun encodeProfileUpdate(request: ProfileUpdate): String =
        writer.encodeToString(ProfileUpdate.serializer(), request)

    public fun encodeAvatarUpdate(request: AvatarUpdate): String =
        writer.encodeToString(AvatarUpdate.serializer(), request)

    /** The published body requires `mediaId`, so a removal writes an explicit null. */
    public fun encodeBackgroundUpdate(request: BackgroundUpdate): String =
        nullWriter.encodeToString(BackgroundUpdate.serializer(), request)

    /** Decode any modeled type, for snapshots written by this client. */
    public fun <T> decodeWith(body: String, type: DeserializationStrategy<T>): T = decode(body, type)

    private val nullWriter = Json { explicitNulls = true; encodeDefaults = true }

    private fun <T> decode(body: String, type: DeserializationStrategy<T>): T = sanitized {
        val json = Json.parseToJsonElement(body)
        Json.decodeFromJsonElement(type, json.forReading(type.descriptor))
    }

    private inline fun <T> sanitized(block: () -> T): T {
        try {
            return block()
        } catch (_: IllegalArgumentException) {
            // Serialization failures can contain the original payload, including resolved media URLs
            // and credentials. DTO validation messages never name a value; they are dropped as well.
            throw InvalidPublicApiPayload()
        }
    }
}

internal const val UNKNOWN_WIRE_VALUE = "__unknown"

internal fun String.requireHttpUri() {
    val parsed = try {
        URI(this)
    } catch (_: java.net.URISyntaxException) {
        throw InvalidPublicApiPayload()
    }
    require(parsed.scheme.equals("https", ignoreCase = true) || parsed.scheme.equals("http", ignoreCase = true))
    require(parsed.rawAuthority?.isNotEmpty() == true)
}

/**
 * Project onto the DTO's wire shape before decoding. In particular, Kotlinx
 * accepts some quoted numbers, so check the primitive token type here.
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
private fun JsonElement.forReading(shape: SerialDescriptor): JsonElement {
    if (this == JsonNull) {
        require(shape.isNullable)
        return this
    }
    return when (shape.kind) {
        StructureKind.CLASS -> {
            require(this is JsonObject)
            JsonObject(buildMap {
                for ((key, value) in this@forReading) {
                    val index = shape.getElementIndex(key)
                    if (index != CompositeDecoder.UNKNOWN_NAME &&
                        !(value == JsonNull && shape.isElementOptional(index) &&
                            shape.getElementAnnotations(index).none { it is KeepExplicitNull })
                    ) {
                        put(key, value.forReading(shape.getElementDescriptor(index)))
                    }
                }
            })
        }
        StructureKind.LIST -> {
            require(this is JsonArray)
            val itemShape = shape.getElementDescriptor(0)
            JsonArray(filterNot { it.hasUnfamiliarDiscriminator(itemShape) }.map { it.forReading(itemShape) })
        }
        SerialKind.ENUM -> {
            require(this is JsonPrimitive && isString)
            if (shape.getElementIndex(content) != CompositeDecoder.UNKNOWN_NAME) {
                this
            } else {
                require(shape.getElementIndex(UNKNOWN_WIRE_VALUE) != CompositeDecoder.UNKNOWN_NAME)
                JsonPrimitive(UNKNOWN_WIRE_VALUE)
            }
        }
        PrimitiveKind.STRING -> {
            require(this is JsonPrimitive && isString)
            this
        }
        PrimitiveKind.INT, PrimitiveKind.LONG -> {
            require(this is JsonPrimitive && !isString && content.toLongOrNull() != null)
            this
        }
        PrimitiveKind.DOUBLE, PrimitiveKind.FLOAT -> {
            require(this is JsonPrimitive && !isString && content.toDoubleOrNull()?.isFinite() == true)
            this
        }
        PrimitiveKind.BOOLEAN -> {
            require(this is JsonPrimitive && !isString && (content == "true" || content == "false"))
            this
        }
        else -> throw InvalidPublicApiPayload()
    }
}

/** True when a marked discriminator holds a string value this client does not model. */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
private fun JsonElement.hasUnfamiliarDiscriminator(shape: SerialDescriptor): Boolean {
    if (this !is JsonObject || shape.kind != StructureKind.CLASS) return false
    for (index in 0 until shape.elementsCount) {
        if (shape.getElementAnnotations(index).none { it is OmitItemWhenUnknown }) continue
        val value = this[shape.getElementName(index)] ?: continue
        val element = shape.getElementDescriptor(index)
        val unfamiliar = when (element.kind) {
            SerialKind.ENUM -> value is JsonPrimitive && value.isString &&
                element.getElementIndex(value.content) == CompositeDecoder.UNKNOWN_NAME
            StructureKind.CLASS -> value.hasUnfamiliarDiscriminator(element)
            else -> false
        }
        if (unfamiliar) return true
    }
    return false
}
