package com.artvenn.app.data

import com.artvenn.app.media.ProfileImages
import com.artvenn.model.AuthorProfile
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.ProfileMedia
import com.artvenn.reading.CommunityIdentifiers
import kotlinx.serialization.Serializable

/** Presentation only. No relation flags, location, credentials, counters or original media. */
@Serializable
internal data class DisplayProfile(
    val id: String,
    val name: String,
    val studio: String?,
    val avatar: ProfileMedia?,
    val background: ProfileMedia?,
    val fetched: Long,
) {
    internal fun header() = PostAuthor.Known(name, studio, avatar?.let(ProfileImages::avatarThumb))
    internal fun usable(now: Long): Boolean = fetched > 0 && now >= fetched && now - fetched < DISPLAY_LIFETIME
    internal fun safe(): Boolean = CommunityIdentifiers.isAuthorId(id) &&
        name.length in 1..80 && (studio?.length ?: 0) <= 80 &&
        avatar == avatar.preview(avatar = true) && background == background.preview(avatar = false)

    override fun toString() = "DisplayProfile"
}

internal const val DISPLAY_LIFETIME = 24L * 60 * 60 * 1_000

// packages/contracts/src/media-delivery.ts. Require the exact rendition path and media id.
// The parent src is an original, so use the widest allowed candidate as the display anchor.
private val renditionPath = Regex("/api/community/media/(user-media-[0-9a-f]{32})/(avatar-128|avatar-512|background-960|background-1600)")

internal fun ProfileMedia?.preview(avatar: Boolean): ProfileMedia? {
    val value = this ?: return null
    val safe = value.renditions.orEmpty().take(8).filter { item ->
        val match = renditionPath.matchEntire(item.src) ?: return@filter false
        val (mediaId, role) = match.destructured
        mediaId == value.id && role.startsWith("avatar-") == avatar &&
            item.width in 1..65_535 && item.height in 1..65_535 && item.contentType != CatalogRenditionType.UNKNOWN
    }.distinctBy { it.src }.sortedBy { it.width }
    val anchor = safe.lastOrNull() ?: return null
    return ProfileMedia(value.id, anchor.src, anchor.width, anchor.height, safe)
}

internal fun AuthorProfile.displayOnly(now: Long = System.currentTimeMillis()) = DisplayProfile(
    id, displayName, studioName, avatar.preview(avatar = true), background.preview(avatar = false), now,
)
