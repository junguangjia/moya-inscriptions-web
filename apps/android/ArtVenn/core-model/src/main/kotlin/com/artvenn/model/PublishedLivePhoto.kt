package com.artvenn.model

import java.net.URI
import java.net.URISyntaxException

/** A complete motion derivative on a published work. Constructors do not accept arbitrary relay paths. */
public class PublishedLivePhoto private constructor(
    public val source: PublishedMotionSource,
    public val hasAudio: Boolean,
) {
    override fun equals(other: Any?): Boolean =
        other is PublishedLivePhoto && source == other.source && hasAudio == other.hasAudio

    override fun hashCode(): Int = 31 * source.hashCode() + hasAudio.hashCode()

    public companion object {
        private val itemIdPattern = Regex("^media-item-[0-9a-f]{32}$")
        private val relayPath = Regex("^/api/community/publishing/media/(media-item-[0-9a-f]{32})/motion/(base|[0-9a-f]{32})$")

        public fun of(media: WorkMedia): PublishedLivePhoto? =
            of(media.id, media.kind, media.motionSrc, media.hasAudio)

        public fun of(media: ArticleManagedMedia): PublishedLivePhoto? =
            of(media.id, media.kind, media.motionSrc, media.hasAudio)

        private fun of(id: String, kind: WorkMediaKind?, raw: String?, hasAudio: Boolean?): PublishedLivePhoto? {
            if (raw == null || kind != WorkMediaKind.LIVE || !itemIdPattern.matches(id)) return null
            val path = relayPath.matchEntire(raw)
            val source = when {
                path != null && path.groupValues[1] == id ->
                    PublishedMotionSource.Relay(path.groupValues[1], path.groupValues[2])
                isPublishedMotionUrl(raw) -> PublishedMotionSource.UnsignedUrl(raw)
                else -> return null
            }
            return PublishedLivePhoto(source, hasAudio == true)
        }

        private fun isPublishedMotionUrl(raw: String): Boolean {
            val uri = try {
                URI(raw)
            } catch (_: URISyntaxException) {
                return false
            }
            return uri.scheme.equals("https", ignoreCase = true) && !uri.rawAuthority.isNullOrEmpty() &&
                !uri.rawAuthority.contains('@') && uri.rawUserInfo == null && uri.rawPath.startsWith("/") &&
                uri.rawQuery == null && uri.rawFragment == null && MediaSources.resolve(raw, null, false) != null
        }
    }
}

public sealed interface PublishedMotionSource {
    @ConsistentCopyVisibility
    public data class Relay internal constructor(public val itemId: String, public val editKey: String) : PublishedMotionSource

    public class UnsignedUrl internal constructor(public val url: String) : PublishedMotionSource {
        override fun equals(other: Any?): Boolean = other is UnsignedUrl && url == other.url
        override fun hashCode(): Int = url.hashCode()
        override fun toString(): String = "PublishedMotionSource.UnsignedUrl"
    }
}
