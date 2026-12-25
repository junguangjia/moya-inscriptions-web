package com.artvenn.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

// A2a reading DTOs for a signed-out reader: author profiles and their lists,
// published works, the guest content state and the product access answer.
// Every type follows D24: extra properties are ignored, an explicit null for an
// optional property is absent (except where [KeepExplicitNull] says otherwise),
// and the comment on each enum states how an unfamiliar wire value is handled.
// Media sources stay raw strings; the app resolves them through MediaSources (D25).

/**
 * A profile image (avatar or background). [src] is the original, a relay path
 * of `readEligibleOwnedMedia`; each rendition source is an HTTPS URL or a relay
 * path of `readProfileMediaRendition`.
 */
@Serializable
public data class ProfileMedia(
    public val id: String,
    public val src: String,
    public val width: Int,
    public val height: Int,
    public val renditions: List<CardRendition>? = null,
)

/**
 * Whether an author's list is public. An unfamiliar value is UNKNOWN and is
 * treated as private: the list does not open and its records are never shown.
 */
@Serializable
public enum class ListPrivacy {
    @SerialName("public") PUBLIC,
    @SerialName("private") PRIVATE,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class AuthorPrivacy(
    public val following: ListPrivacy,
    public val followers: ListPrivacy,
    public val favorites: ListPrivacy,
    public val likes: ListPrivacy,
)

/** A null count is a list the reader may not see; its count is not shown. */
@Serializable
public data class AuthorTotals(
    public val works: Int,
    public val following: Int?,
    public val followers: Int?,
    public val favorites: Int?,
    public val likes: Int?,
)

@Serializable
public data class AuthorProfile(
    public val id: String,
    public val handle: String,
    public val displayName: String,
    public val bio: String,
    public val avatar: ProfileMedia?,
    public val isOwner: Boolean,
    public val following: Boolean,
    public val privacy: AuthorPrivacy,
    public val totals: AuthorTotals,
    public val nextAvatarChangeAt: String?,
    public val background: ProfileMedia? = null,
    public val ipLocation: String? = null,
    public val studioName: String? = null,
    /**
     * The ending of [studioName] (A2b, 编辑资料). A studio name without a
     * suffix is a legacy name, which the editor keeps unless it is changed (B30).
     */
    public val studioNameSuffix: String? = null,
)

/** A row of a following or followers list. */
@Serializable
public data class AuthorPerson(
    public val id: String,
    public val handle: String,
    public val displayName: String,
    public val avatar: ProfileMedia?,
    public val studioName: String? = null,
)

/** Display-only response. Absence of profile fields never implies access to a list. */
@Serializable
public data class AuthorBadge(
    public val id: String,
    public val handle: String,
    public val displayName: String,
    public val avatar: ProfileMedia?,
    public val following: Boolean,
    public val studioName: String? = null,
)

public fun AuthorProfile.badge(): AuthorBadge =
    AuthorBadge(id, handle, displayName, avatar, following, studioName)

@Serializable
public data class AuthorPeoplePage(
    public val items: List<AuthorPerson>,
    public val total: Int,
    public val page: Long,
    public val pageSize: Int,
)

/**
 * A work image's kind. An unfamiliar kind is UNKNOWN and is presented as a
 * still image (no LIVE badge).
 */
@Serializable
public enum class WorkMediaKind {
    @SerialName("static") STATIC,
    @SerialName("live") LIVE,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

/**
 * A work image. [src], [motionSrc] and each rendition source are raw sources:
 * a publishing relay path, a legacy owned-media relay path or an HTTPS URL.
 */
@Serializable
public data class WorkMedia(
    public val id: String,
    public val src: String,
    public val width: Int,
    public val height: Int,
    public val kind: WorkMediaKind? = null,
    public val motionSrc: String? = null,
    public val placeholderColor: String? = null,
    public val renditions: List<CardRendition>? = null,
    public val feed: FeedFrame? = null,
    public val hasAudio: Boolean? = null,
)

/**
 * The declared nature of a work (作品性质). An unfamiliar kind is UNKNOWN and
 * the 作品性质 block is omitted.
 */
@Serializable
public enum class WorkAuthorshipKind {
    @SerialName("original") ORIGINAL,
    @SerialName("copy_practice") COPY_PRACTICE,
    @SerialName("material_sharing") MATERIAL_SHARING,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class WorkAuthorship(
    public val kind: WorkAuthorshipKind,
    public val referenceTitle: String? = null,
    public val originalAuthor: String? = null,
    public val sourceNote: String? = null,
)

/**
 * A work's card cover, where absence and null mean different things on the
 * Web (`workCard`): [Unstated] (an older record without the field) falls back
 * to the cover entry's own source, [None] says the revision has no presentable
 * cover so the card is its text, and [Source] is a raw source (D25).
 *
 * Write it with a Json that omits defaults (the default configuration), so
 * [Unstated] is written by omission.
 */
@Serializable(with = WorkCoverSourceSerializer::class)
public sealed interface WorkCoverSource {
    public data object Unstated : WorkCoverSource

    public data object None : WorkCoverSource

    public data class Source(public val src: String) : WorkCoverSource
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
internal object WorkCoverSourceSerializer : KSerializer<WorkCoverSource> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("com.artvenn.model.WorkCoverSource", PrimitiveKind.STRING).nullable

    override fun deserialize(decoder: Decoder): WorkCoverSource {
        val element = (decoder as? JsonDecoder)?.decodeJsonElement() ?: throw SerializationException("JSON only")
        return when {
            element == JsonNull -> WorkCoverSource.None
            element is JsonPrimitive && element.isString -> WorkCoverSource.Source(element.content)
            else -> throw SerializationException("Not a source")
        }
    }

    override fun serialize(encoder: Encoder, value: WorkCoverSource) {
        when (value) {
            WorkCoverSource.Unstated -> throw SerializationException("An unstated cover is written by omission")
            WorkCoverSource.None -> encoder.encodeNull()
            is WorkCoverSource.Source -> encoder.encodeString(value.src)
        }
    }
}

/**
 * A published work, as `readExistingWork` and the author's works list return
 * it. Author-only fields (visibility, trash, public state) are not read: a
 * signed-out reader never owns a work.
 */
@Serializable
public data class UserWork(
    public val id: String,
    public val authorId: String,
    public val authorName: String,
    public val title: String,
    public val text: String,
    public val media: List<WorkMedia>,
    public val firstPublishedAt: String?,
    public val version: Int,
    public val canEdit: Boolean,
    public val available: Boolean,
    public val authorStudioName: String? = null,
    public val authorship: WorkAuthorship? = null,
    public val editedAt: String? = null,
    public val coverMediaId: String? = null,
    @KeepExplicitNull public val coverSrc: WorkCoverSource = WorkCoverSource.Unstated,
    public val coverRenditions: List<CardRendition>? = null,
    public val coverFeed: FeedFrame? = null,
    public val visibility: PublishingVisibility? = null,
    public val publiclyVisible: Boolean? = null,
)

/** A profile row has no full gallery, body or edit authority. */
@Serializable
public data class AuthorWorkCard(
    public val card: ContentCard,
    public val mediaCount: Long,
    public val available: Boolean,
    public val ownerVersion: Boolean,
    public val visibility: PublishingVisibility? = null,
    public val publiclyVisible: Boolean? = null,
)

@Serializable
public data class AuthorWorkCardPage(
    public val items: List<AuthorWorkCard>,
    public val total: Int,
    public val page: Long,
    public val pageSize: Int,
)

@Serializable
public data class WorkPage(
    public val items: List<UserWork>,
    public val total: Int,
    public val page: Long,
    public val pageSize: Int,
)

/** An author's favorites or likes. Cards follow [ContentCard]'s policies. */
@Serializable
public data class ContentCollectionPage(
    public val items: List<ContentCard>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Long,
)

/** The content state the Web reads for a guest's Detail actions; only the counts apply to a guest. */
@Serializable
public data class ContentState(
    public val favorite: Boolean,
    public val liked: Boolean,
    public val favoriteCount: Long,
    public val likeCount: Long,
    public val commentCount: Long,
)

/**
 * The product access mode. An unfamiliar mode is UNKNOWN, which the access
 * logic treats as unavailable (the Web never assumes access).
 */
@Serializable
public enum class ProductAccessMode {
    @SerialName("public") PUBLIC,
    @SerialName("closed_beta") CLOSED_BETA,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

/**
 * This reader's standing. An unfamiliar standing is UNKNOWN, which the access
 * logic treats as unavailable (the Web never assumes access).
 */
@Serializable
public enum class ProductAccessStanding {
    @SerialName("granted") GRANTED,
    @SerialName("sign_in_required") SIGN_IN_REQUIRED,
    @SerialName("restricted") RESTRICTED,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class ProductAccess(
    public val mode: ProductAccessMode,
    public val access: ProductAccessStanding,
)
