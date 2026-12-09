package com.artvenn.app.links

import com.artvenn.reading.LinkDestination
import com.artvenn.reading.LinkRouter
import java.net.URI
import java.net.URISyntaxException

/** The Development scheme and the opted-in formal Web origin are separate link entry points. */
class ShellLinks(private val scheme: String, webOrigin: String? = null) {
    private val developmentRouter = LinkRouter(appSchemes = setOf(scheme), webSchemes = emptySet())
    private val webRouter = LinkRouter(webSchemes = setOf("https"))
    private val webHost = webOrigin?.let(::parseUri)?.takeIf {
        it.scheme == "https" && it.host != null && it.rawAuthority == it.host &&
            it.rawPath.isEmpty() && it.rawQuery == null && it.rawFragment == null
    }?.host

    /** The destination of a view intent's data, or null when it is outside this build's scope. */
    fun route(action: String?, data: String?): LinkDestination? {
        if (action != VIEW || data.isNullOrEmpty()) return null
        if (scheme.isNotEmpty() && data.startsWith("$scheme:", ignoreCase = true)) {
            return developmentRouter.route(data)
        }
        val host = webHost ?: return null
        val uri = parseUri(data) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) && !uri.scheme.equals("http", ignoreCase = true)) return null
        if (!uri.rawAuthority.equals(host, ignoreCase = true)) return null
        val path = uri.rawPath.orEmpty()
        if (path.isNotEmpty() && path != "/" && !CATALOG_PATH.matches(path)) return null
        // Both schemes are declared for Android domain verification. Reconstruct HTTPS with the
        // approved authority and encoded route data; this is parsed locally and never fetched.
        return webRouter.route(buildString {
            append("https://").append(host).append(path)
            uri.rawQuery?.let { append('?').append(it) }
            uri.rawFragment?.let { append('#').append(it) }
        })
    }

    private companion object {
        const val VIEW = "android.intent.action.VIEW"
        val CATALOG_PATH = Regex("^/catalog/[^/]+/?$")

        fun parseUri(value: String): URI? = try {
            URI(value)
        } catch (_: URISyntaxException) {
            null
        }
    }
}
