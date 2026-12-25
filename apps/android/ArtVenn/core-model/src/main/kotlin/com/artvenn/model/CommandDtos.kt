package com.artvenn.model

import java.util.UUID
import kotlinx.serialization.Serializable

// A2b community command DTOs: likes, favorites, follow, block, the device
// favorites merge, privacy, profile, avatar, background and the owned-media
// upload. Each request validates its published grammar on construction, so the
// client cannot build a request the contract refuses. Responses follow D24.

/** The published RequestIdentity grammar (an RFC 4122 UUID, plus the nil and max UUIDs). */
private val REQUEST_IDENTITY = Regex(
    "^(?:[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89abAB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}" +
        "|00000000-0000-0000-0000-000000000000|ffffffff-ffff-ffff-ffff-ffffffffffff)$",
)
private val AUTHOR_ID = Regex("^user-[0-9a-f]{32}$")
private val WORK_ID = Regex("^work-[0-9a-f]{32}$")
private val USER_MEDIA_ID = Regex("^user-media-[0-9a-f]{32}$")

/** Request identities and idempotency keys: a random RFC 4122 v4 UUID per request, as on the Web. */
public object RequestIdentity {
    public fun next(): String = UUID.randomUUID().toString()

    public fun isValid(value: String): Boolean = REQUEST_IDENTITY.matches(value)
}

internal fun requireRequestIdentity(value: String) = require(REQUEST_IDENTITY.matches(value))

/** A content identity the client may send: a known type with an identifier of that type's grammar. */
internal fun requireSendableTarget(target: ContentTarget) = require(
    when (target.type) {
        ContentTargetType.CATALOG -> isPublicUserId(target.id)
        ContentTargetType.WORK -> WORK_ID.matches(target.id)
        ContentTargetType.UNKNOWN -> false
    },
)

/** `setContentLike` and `setContentFavorite`. */
@Serializable
public data class ContentRelationUpdate(
    public val requestId: String,
    public val target: ContentTarget,
    public val enabled: Boolean,
) {
    init {
        requireRequestIdentity(requestId)
        requireSendableTarget(target)
    }
}

/** `setFollowing` and `setBlocking`. */
@Serializable
public data class RelationshipUpdate(
    public val requestId: String,
    public val targetId: String,
    public val enabled: Boolean,
) {
    init {
        requireRequestIdentity(requestId)
        require(AUTHOR_ID.matches(targetId))
    }
}

/** The answer of most commands. Anything but `saved: true` is an invalid payload, as on the Web. */
@Serializable
public data class SavedResult(public val saved: Boolean) {
    init {
        require(saved)
    }
}

/** `mergeGuestFavorites`: one reserved batch of 1 to 100 device favorites. */
@Serializable
public data class GuestFavoriteMerge(
    public val requestId: String,
    public val expectedAccountId: String,
    public val items: List<ContentTarget>,
) {
    init {
        requireRequestIdentity(requestId)
        require(AUTHOR_ID.matches(expectedAccountId))
        require(items.size in 1..MAX_MERGE_BATCH)
        items.forEach(::requireSendableTarget)
    }

    public companion object {
        public const val MAX_MERGE_BATCH: Int = 100
    }
}

/**
 * The acknowledged items, which leave the device. An item of an unfamiliar
 * type reads as UNKNOWN and matches no device entry.
 */
@Serializable
public data class GuestFavoriteMergeResult(public val acknowledged: List<ContentTarget>)

/** `updateOwnPrivacy`. Every list is public or private; UNKNOWN is never sent. */
@Serializable
public data class PrivacyUpdate(
    public val requestId: String,
    public val privacy: AuthorPrivacy,
) {
    init {
        requireRequestIdentity(requestId)
        with(privacy) { require(listOf(following, followers, favorites, likes).none { it == ListPrivacy.UNKNOWN }) }
    }
}

/**
 * `updateOwnProfile`. [studioName] and [studioNameSuffix] are sent together
 * or omitted together; omitting them keeps an untouched legacy studio name
 * (B30).
 */
@Serializable
public data class ProfileUpdate(
    public val requestId: String,
    public val displayName: String,
    public val bio: String,
    public val studioName: String? = null,
    public val studioNameSuffix: String? = null,
) {
    init {
        requireRequestIdentity(requestId)
        require(displayName.length <= MAX_DISPLAY_NAME)
        require(bio.length <= MAX_BIO)
        require((studioName == null) == (studioNameSuffix == null))
    }

    public companion object {
        public const val MAX_BIO: Int = 500
    }
}

/** `changeOwnAvatar`. */
@Serializable
public data class AvatarUpdate(
    public val requestId: String,
    public val mediaId: String,
) {
    init {
        requireRequestIdentity(requestId)
        require(USER_MEDIA_ID.matches(mediaId))
    }
}

/** The avatar answer. The Web parses but does not use [nextChangeAt] (no daily limit, B31). */
@Serializable
public data class AvatarUpdateResult(public val nextChangeAt: String? = null)

/** `changeOwnBackground`. A null [mediaId] removes the background and is sent as an explicit null. */
@Serializable
public data class BackgroundUpdate(
    public val requestId: String,
    public val mediaId: String?,
) {
    init {
        requireRequestIdentity(requestId)
        require(mediaId == null || USER_MEDIA_ID.matches(mediaId))
    }
}

/** The answer of `uploadOwnedMedia`: the new owned media's identifier, which the avatar and background commands bind. */
@Serializable
public data class UploadedMedia(public val id: String) {
    init {
        require(USER_MEDIA_ID.matches(id))
    }

    public companion object {
        /** The published upload bound: a PNG of at most 4 MiB. */
        public const val MAX_PNG_BYTES: Int = 4 * 1024 * 1024
    }
}
