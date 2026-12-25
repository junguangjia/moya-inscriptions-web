package com.artvenn.reading

import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType

/**
 * The Web link a share carries (r6 ruling 4, N09), ported from `safeContentUrl` in
 * apps/web/features/authors/author-context.tsx: `<origin>/?catalogId=<id>#detail` or
 * `<origin>/?workId=<id>#detail`, the id encoded as `URLSearchParams` encodes it. The origin
 * is the configured Web origin, never a hard-coded host. Links carry only the record id.
 */
public object ShareLinks {
    private val WORK_ID = Regex("^work-[0-9a-f]{32}$")
    private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*$")

    /**
     * The link of [target], or null (no share action) when [webOrigin] is absent or is not an
     * HTTP(S) origin, or when the id cannot name a record.
     */
    public fun content(webOrigin: String?, target: ContentTarget): String? {
        val origin = origin(webOrigin) ?: return null
        val parameter = when (target.type) {
            ContentTargetType.CATALOG -> "catalogId".takeIf { PlatformIdentity.isValid(target.id) }
            ContentTargetType.WORK -> "workId".takeIf { WORK_ID.matches(target.id) }
            ContentTargetType.UNKNOWN -> null
        } ?: return null
        return "$origin/?$parameter=${formEncode(target.id)}#detail"
    }

    /**
     * `new URL("/", origin).origin` for a configured origin: `scheme://host[:port]` with the
     * scheme and host in lower case and the scheme's default port left out. A path other than
     * `/`, a query, a fragment or user information makes it unusable (null).
     */
    public fun origin(webOrigin: String?): String? {
        val value = webOrigin?.trim() ?: return null
        val colon = value.indexOf("://")
        if (colon <= 0) return null
        val scheme = value.substring(0, colon)
        if (!SCHEME.matches(scheme)) return null
        val lowerScheme = scheme.lowercase()
        if (lowerScheme != "https" && lowerScheme != "http") return null
        val rest = value.substring(colon + 3)
        val authority = rest.removeSuffix("/")
        if (authority.isEmpty() || authority.any { it in "/?#@\\" || it.isWhitespace() }) return null
        val host = authority.lowercase()
        val defaultPort = if (lowerScheme == "https") ":443" else ":80"
        return "$lowerScheme://${host.removeSuffix(defaultPort)}"
    }

    /** `application/x-www-form-urlencoded` as `URLSearchParams` writes a value. */
    internal fun formEncode(value: String): String {
        val out = StringBuilder()
        for (byte in value.toByteArray(Charsets.UTF_8)) {
            val c = byte.toInt() and 0xFF
            when {
                c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code ||
                    c == '*'.code || c == '-'.code || c == '.'.code || c == '_'.code -> out.append(c.toChar())
                c == ' '.code -> out.append('+')
                else -> out.append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
            }
        }
        return out.toString()
    }

    private const val HEX = "0123456789ABCDEF"
}
