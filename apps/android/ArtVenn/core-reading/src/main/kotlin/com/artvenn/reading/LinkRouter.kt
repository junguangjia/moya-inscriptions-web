package com.artvenn.reading

import com.artvenn.model.isThreadId
import java.io.ByteArrayOutputStream

// The link router (M29, A1 ruling 7), ported from
// apps/web/features/product-shell/product-history.ts (direct links),
// apps/web/features/home/home-feed.ts (`?feed=`) and
// apps/web/app/catalog/[catalogId]/route.ts (`/catalog/<id>`).

/** The Home feeds in the Web's order. */
public enum class HomeFeed(public val wireValue: String) {
    DISCOVER("discover"),
    TIMELINE("timeline"),
    INSCRIPTIONS("inscriptions"),
    CALLIGRAPHY("calligraphy"),
    ;

    public companion object {
        /**
         * `parseHomeFeed`: links shared before 时间轴 replaced 附近 (`nearby`) open
         * 时间轴; anything else unknown, absent or repeated opens 发现.
         */
        public fun parse(value: String?): HomeFeed {
            if (value == "nearby") return TIMELINE
            return entries.firstOrNull { it.wireValue == value } ?: DISCOVER
        }
    }
}

/** The layer a link opens above 首页. */
public sealed interface LinkLayer {
    public data object None : LinkLayer

    /** Detail of a Catalog record. */
    public data class Detail(public val catalogId: String) : LinkLayer

    /** The Viewer on [mediaId], over the Detail of [catalogId]. */
    public data class Viewer(public val catalogId: String, public val mediaId: String) : LinkLayer

    /** 设置 over 首页. */
    public data object Settings : LinkLayer

    /** An author's profile (N02, N14). */
    public data class Profile(public val authorId: String) : LinkLayer

    /** A published work's Detail, optionally with its Viewer above it. */
    public data class WorkDetail(public val workId: String, public val mediaId: String? = null) : LinkLayer

    /** A published Article or collection reader. No editing state is encoded in these links. */
    public data class Editorial(public val id: String, public val collection: Boolean) : LinkLayer

    /** A published discussion topic. */
    public data class Thread(public val id: String) : LinkLayer
}

/** Where a link opens: always 首页 with [feed] selected, with [layer] above it. */
public data class LinkDestination(
    public val feed: HomeFeed = HomeFeed.DISCOVER,
    public val layer: LinkLayer = LinkLayer.None,
    public val timelineYear: Int? = null,
) {
    public companion object {
        public val HOME: LinkDestination = LinkDestination()
    }
}

/**
 * A pure link router. Web links on any host are accepted under [webSchemes];
 * [appSchemes] are the app's own schemes (the debug build's Development-only
 * scheme), whose links have the same shape with any authority, for example
 * `artvenn-dev://open/?catalogId=<id>#detail`. No host is ever hard-coded.
 *
 * Shapes, as on the Web (the hash is ignored for content and author links):
 * - `?authorId=<id>` (normally with `#profile`) opens that author's profile, and wins
 *   over everything below;
 * - `/?catalogId=<id>` (normally with `#detail`) and `/catalog/<id>` open Detail;
 * - adding `image=<mediaId>` (normally with `#viewer`) opens the Viewer on it;
 * - `/?workId=<id>` opens the work's Detail, with the same optional `image` as Catalog;
 * - `?feed=discover|timeline|inscriptions|calligraphy` (`nearby` = timeline) selects the feed;
 * - `#settings` opens 设置;
 * - `?topic=<id>` opens a published article, collection or discussion topic;
 * - the own profile (`#profile` without an author), the editor and unsupported
 *   shapes open 首页.
 *
 * Identifiers follow [PlatformIdentity]: `catalogId` and `image` are single
 * values of 1 to 128 non-whitespace characters. An author is `^user-[0-9a-f]{32}$`
 * and a work `^work-[0-9a-f]{32}$`, as the Web validates them.
 */
public class LinkRouter(
    private val appSchemes: Set<String> = emptySet(),
    private val webSchemes: Set<String> = setOf("https", "http"),
) {
    public fun route(url: String): LinkDestination {
        val link = ParsedLink.parse(url) ?: return LinkDestination.HOME
        val isWeb = link.scheme in webSchemes.map(String::lowercase)
        if (!isWeb && link.scheme !in appSchemes.map(String::lowercase)) return LinkDestination.HOME
        if (isWeb && link.authority.isNullOrEmpty()) return LinkDestination.HOME
        val path = link.path.ifEmpty { "/" }
        catalogPathId(path)?.let { id ->
            // The route redirects to `/?catalogId=<id>#detail-<id>`; the query is dropped.
            return if (PlatformIdentity.isValid(id)) LinkDestination(layer = LinkLayer.Detail(id)) else LinkDestination.HOME
        }
        if (path != "/") return LinkDestination.HOME
        val query = FormQuery.parse(link.query)
        val feed = HomeFeed.parse(query.single("feed"))
        val year = if (feed == HomeFeed.TIMELINE) query.single("year")
            ?.takeIf(TIMELINE_YEAR::matches)?.toIntOrNull()?.takeIf { it in -3000..3000 } else null
        return LinkDestination(feed, layerOf(query, link.fragment), year)
    }

    private fun layerOf(query: FormQuery, fragment: String?): LinkLayer {
        // A profile link (an author id, or `#profile`) wins over everything below.
        directAuthor(query, fragment)?.let { return it }
        if (!query.has("authorId") && query.count("catalogId") + query.count("workId") == 1) {
            if (query.has("workId")) {
                // An invalid work id is no content: the hash decides below.
                val workId = query.single("workId")
                if (workId != null && WORK_ID.matches(workId)) {
                    return LinkLayer.WorkDetail(workId, query.single("image")?.takeIf { PlatformIdentity.isValid(it) })
                }
            } else {
                val catalogId = query.single("catalogId")
                if (PlatformIdentity.isValid(catalogId)) {
                    val mediaId = query.single("image")
                    return if (PlatformIdentity.isValid(mediaId)) LinkLayer.Viewer(catalogId!!, mediaId!!) else LinkLayer.Detail(catalogId!!)
                }
            }
        }
        if (!query.has("authorId") && !query.has("catalogId") && !query.has("workId") &&
            query.count("articleId") + query.count("collectionId") == 1
        ) {
            query.single("articleId")?.takeIf(ARTICLE_ID::matches)?.let { return LinkLayer.Editorial(it, false) }
            query.single("collectionId")?.takeIf(COLLECTION_ID::matches)?.let { return LinkLayer.Editorial(it, true) }
        }
        if (!query.has("authorId") && !query.has("catalogId") && !query.has("workId")) {
            val topic = query.single("topic")
            if (topic != null) {
                when {
                    ARTICLE_ID.matches(topic) -> return LinkLayer.Editorial(topic, false)
                    COLLECTION_ID.matches(topic) -> return LinkLayer.Editorial(topic, true)
                    isThreadId(topic) -> return LinkLayer.Thread(topic)
                }
            }
        }
        return if (fragment == "settings") LinkLayer.Settings else LinkLayer.None
    }

    /**
     * `directAuthorFromLocation`: an author's profile, or [LinkLayer.None] for the own profile
     * (`#profile` without an author; the 用户 guest page is not a link target in A2a), or null
     * when the link is not a profile link.
     */
    private fun directAuthor(query: FormQuery, fragment: String?): LinkLayer? {
        if (query.has("catalogId") || query.has("workId") || query.count("authorId") > 1) return null
        val id = query.first("authorId")
        if (!id.isNullOrEmpty() && AUTHOR_ID.matches(id)) return LinkLayer.Profile(id)
        return if (id.isNullOrEmpty() && fragment == "profile") LinkLayer.None else null
    }

    /** The decoded id of `/catalog/<id>` (one path segment, an optional trailing slash). */
    private fun catalogPathId(path: String): String? {
        val segments = path.removePrefix("/").removeSuffix("/").split('/')
        if (!path.startsWith("/catalog/") || segments.size != 2 || segments[0] != "catalog" || segments[1].isEmpty()) return null
        return PercentDecoding.strict(segments[1])
    }

    private companion object {
        val ARTICLE_ID = Regex("^article-[0-9a-f]{32}$")
        val COLLECTION_ID = Regex("^collection-[0-9a-f]{32}$")
        val TIMELINE_YEAR = Regex("^-?[1-9][0-9]{0,3}$")
        val AUTHOR_ID = Regex("^user-[0-9a-f]{32}$")
        val WORK_ID = Regex("^work-[0-9a-f]{32}$")
    }
}

/** A URL split into its parts without decoding. */
internal class ParsedLink(
    val scheme: String,
    val authority: String?,
    val path: String,
    val query: String?,
    val fragment: String?,
) {
    companion object {
        private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*$")

        fun parse(url: String): ParsedLink? {
            val trimmed = url.trim { it <= ' ' }
            val colon = trimmed.indexOf(':')
            if (colon <= 0) return null
            val scheme = trimmed.substring(0, colon)
            if (!SCHEME.matches(scheme)) return null
            var rest = trimmed.substring(colon + 1)
            val fragment = rest.indexOf('#').takeIf { it >= 0 }?.let { index ->
                rest.substring(index + 1).also { rest = rest.substring(0, index) }
            }
            val query = rest.indexOf('?').takeIf { it >= 0 }?.let { index ->
                rest.substring(index + 1).also { rest = rest.substring(0, index) }
            }
            var authority: String? = null
            if (rest.startsWith("//")) {
                val end = rest.indexOf('/', 2).let { if (it < 0) rest.length else it }
                authority = rest.substring(2, end)
                rest = rest.substring(end)
            }
            return ParsedLink(scheme.lowercase(), authority, rest, query, fragment)
        }
    }
}

/** WHATWG `URLSearchParams` over a raw query string. */
internal class FormQuery private constructor(private val pairs: List<Pair<String, String>>) {
    fun count(name: String): Int = pairs.count { it.first == name }

    fun has(name: String): Boolean = pairs.any { it.first == name }

    fun first(name: String): String? = pairs.firstOrNull { it.first == name }?.second

    /** The value when the parameter occurs exactly once. */
    fun single(name: String): String? = if (count(name) == 1) first(name) else null

    companion object {
        fun parse(raw: String?): FormQuery {
            if (raw.isNullOrEmpty()) return FormQuery(emptyList())
            return FormQuery(
                raw.split('&').filter { it.isNotEmpty() }.map { pair ->
                    val eq = pair.indexOf('=')
                    val name = if (eq < 0) pair else pair.substring(0, eq)
                    val value = if (eq < 0) "" else pair.substring(eq + 1)
                    PercentDecoding.lenient(name.replace('+', ' ')) to PercentDecoding.lenient(value.replace('+', ' '))
                },
            )
        }
    }
}

/** Percent-decoding as the WHATWG URL standard and `decodeURIComponent` do it. */
internal object PercentDecoding {
    /** Lenient: a `%` not followed by two hex digits stays literal; bad UTF-8 becomes U+FFFD. */
    fun lenient(value: String): String = decode(value, strict = false)!!

    /** `decodeURIComponent`: a malformed escape or invalid UTF-8 is refused (null). */
    fun strict(value: String): String? = decode(value, strict = true)

    private fun decode(value: String, strict: Boolean): String? {
        if ('%' !in value) return value
        val bytes = ByteArrayOutputStream()
        val utf8 = value.toByteArray(Charsets.UTF_8)
        var i = 0
        while (i < utf8.size) {
            val b = utf8[i]
            if (b == '%'.code.toByte() && i + 2 < utf8.size && hex(utf8[i + 1]) >= 0 && hex(utf8[i + 2]) >= 0) {
                bytes.write(hex(utf8[i + 1]) * 16 + hex(utf8[i + 2]))
                i += 3
            } else {
                if (b == '%'.code.toByte() && strict) return null
                bytes.write(b.toInt())
                i++
            }
        }
        val raw = bytes.toByteArray()
        if (!strict) return String(raw, Charsets.UTF_8)
        val decoder = Charsets.UTF_8.newDecoder()
        return try {
            decoder.decode(java.nio.ByteBuffer.wrap(raw)).toString()
        } catch (_: java.nio.charset.CharacterCodingException) {
            null
        }
    }

    private fun hex(b: Byte): Int = when (b.toInt().toChar()) {
        in '0'..'9' -> b - '0'.code.toByte()
        in 'a'..'f' -> b - 'a'.code.toByte() + 10
        in 'A'..'F' -> b - 'A'.code.toByte() + 10
        else -> -1
    }
}
