package com.artvenn.app.links

import com.artvenn.reading.LinkDestination
import com.artvenn.reading.LinkRouter

/**
 * Link intake (M29, A1 ruling 7). Only view intents on the build's Development-only
 * [scheme] are routed; the release build has no scheme and no link intent filter, so it
 * routes nothing. Web links on hosts wait for host association (S4, A7).
 */
class ShellLinks(private val scheme: String) {
    private val router = LinkRouter(appSchemes = setOf(scheme), webSchemes = emptySet())

    /** The destination of a view intent's data, or null when the intent is not a link. */
    fun route(action: String?, data: String?): LinkDestination? {
        if (scheme.isEmpty() || action != VIEW || data.isNullOrEmpty()) return null
        if (!data.startsWith("$scheme:", ignoreCase = true)) return null
        return router.route(data)
    }

    private companion object {
        const val VIEW = "android.intent.action.VIEW"
    }
}
