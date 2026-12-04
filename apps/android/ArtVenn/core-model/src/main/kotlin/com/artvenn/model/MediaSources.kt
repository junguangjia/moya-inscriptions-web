package com.artvenn.model

import java.net.URI
import java.net.URISyntaxException

/** A media source the client may fetch, with the operation it reaches when it is a relay path. */
public data class ResolvedMediaSource(
    public val url: String,
    public val operation: PublicApiOperation?,
)

/**
 * Media source handling under D3 and D25. An absolute HTTP(S) URL is fetched
 * exactly as returned. A source that begins with `/api/community/` is the
 * Web's same-origin relay of a published operation, so the same path is
 * requested under `/v1/community/` on the configured Backend origin. Every
 * other source is unusable and shows the failed-media presentation.
 */
public object MediaSources {
    private const val RELAY_PREFIX = "/api/community/"
    private const val BACKEND_PREFIX = "/v1/community/"
    private val publishingPath = Regex(
        "^/v1/community/publishing/media/media-item-[0-9a-f]{32}/(?:thumb|display|full|motion|cover|viewer)/(?:base|[0-9a-f]{32})$",
    )
    private val ownedMediaPath = Regex("^/v1/community/media/[^/\\s?#\\\\]+$")
    private val profileRenditionPath = Regex(
        "^/v1/community/media/[^/\\s?#\\\\]+/(?:avatar-128|avatar-512|background-960|background-1600)$",
    )

    /**
     * Resolve [raw]. [backendOrigin] is the configured Backend origin, without a
     * path. [allowCleartext] is false in the release variant, which fetches HTTPS only.
     */
    public fun resolve(raw: String, backendOrigin: String?, allowCleartext: Boolean): ResolvedMediaSource? {
        if (raw.startsWith(RELAY_PREFIX)) {
            val origin = backendOrigin?.trimEnd('/') ?: return null
            if (!isOrigin(origin, allowCleartext)) return null
            val rest = raw.removePrefix(RELAY_PREFIX)
            if (rest.isEmpty() || rest.any { it.isWhitespace() || it == '?' || it == '#' || it == '\\' } ||
                rest.split('/').any { it.isEmpty() || isDotSegment(it) }
            ) {
                return null
            }
            val path = BACKEND_PREFIX + rest
            val operation = when {
                publishingPath.matches(path) -> PublicApiOperation.READ_PUBLISHING_MEDIA
                ownedMediaPath.matches(path) -> PublicApiOperation.READ_ELIGIBLE_OWNED_MEDIA
                profileRenditionPath.matches(path) -> PublicApiOperation.READ_PROFILE_MEDIA_RENDITION
                else -> null
            }
            return ResolvedMediaSource(origin + path, operation)
        }
        val uri = parse(raw) ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "https" && !(scheme == "http" && allowCleartext)) return null
        if (uri.rawAuthority.isNullOrEmpty() || uri.rawUserInfo != null) return null
        return ResolvedMediaSource(raw, null)
    }

    /**
     * The stable cache identity of a fetched source: the URL without its query
     * and fragment, so volatile signatures do not split one image.
     */
    public fun cacheIdentity(url: String): String = url.substringBefore('#').substringBefore('?')

    /**
     * A `.` or `..` segment, literal or percent-encoded in any case (`%2e`, `.%2E`, ...): URL
     * libraries such as OkHttp's `HttpUrl` resolve both forms, which would move the request
     * outside `/v1/community/`.
     */
    private fun isDotSegment(segment: String): Boolean {
        val decoded = encodedDot.replace(segment, ".")
        return decoded == "." || decoded == ".."
    }

    private val encodedDot = Regex("%2e", RegexOption.IGNORE_CASE)

    private fun isOrigin(origin: String, allowCleartext: Boolean): Boolean {
        val uri = parse(origin) ?: return false
        val scheme = uri.scheme?.lowercase()
        return (scheme == "https" || (scheme == "http" && allowCleartext)) &&
            !uri.rawAuthority.isNullOrEmpty() && uri.rawUserInfo == null &&
            uri.rawPath.isNullOrEmpty() && uri.rawQuery == null && uri.rawFragment == null
    }

    private fun parse(value: String): URI? = try {
        URI(value)
    } catch (_: URISyntaxException) {
        null
    }
}
