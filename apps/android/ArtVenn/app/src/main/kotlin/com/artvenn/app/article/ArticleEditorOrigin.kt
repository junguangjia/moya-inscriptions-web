package com.artvenn.app.article

import java.net.URI
import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The three entry points of the same standalone Web workspace. */
@Serializable
enum class ArticleEditorEntry {
    @SerialName("new") NEW,
    @SerialName("drafts") DRAFTS,
    @SerialName("connections") CONNECTIONS,
}

internal enum class ArticleNavigation { EDITOR, EXIT, BROWSER, BLOCK }

/** The embedded renderer owns just the authoring route on the configured Web origin. */
internal class ArticleEditorOrigin private constructor(private val origin: URI) {
    val baseUrl: String get() = origin.toASCIIString()
    val secure: Boolean get() = origin.scheme == "https"

    fun url(entry: ArticleEditorEntry): String = baseUrl + EDITOR + when (entry) {
        ArticleEditorEntry.NEW -> "?mode=new"
        ArticleEditorEntry.DRAFTS -> ""
        ArticleEditorEntry.CONNECTIONS -> "?mode=connections"
    }

    fun navigation(url: String?, gesture: Boolean): ArticleNavigation {
        val target = parse(url) ?: return ArticleNavigation.BLOCK
        if (sameOrigin(target)) {
            return when {
                target.rawPath == EDITOR && target.rawQuery in editorQueries && target.rawFragment == null -> ArticleNavigation.EDITOR
                target.rawPath == "$EDITOR/exit" && target.rawQuery == null && target.rawFragment == null -> ArticleNavigation.EXIT
                target.rawPath == "/article-authoring/approval" || target.rawPath.startsWith("/article-authoring/consent/") ->
                    if (gesture) ArticleNavigation.BROWSER else ArticleNavigation.BLOCK
                target.rawPath == "/" && gesture && target.rawQuery != null -> ArticleNavigation.BROWSER
                else -> ArticleNavigation.BLOCK
            }
        }
        return if (gesture && target.scheme == "https" && !sameHost(target)) ArticleNavigation.BROWSER else ArticleNavigation.BLOCK
    }

    fun allowsResource(url: String?): Boolean {
        val target = parse(url) ?: return false
        // Cookies are host-scoped, including on Development where Web and Backend use different ports.
        return sameOrigin(target) || (target.scheme == "https" && !sameHost(target))
    }

    private fun sameHost(target: URI): Boolean = target.host.equals(origin.host, ignoreCase = true)

    private fun sameOrigin(target: URI): Boolean =
        target.scheme == origin.scheme && sameHost(target) && target.networkPort() == origin.networkPort()

    companion object {
        const val EDITOR = "/article-authoring/embedded"
        private val editorQueries = setOf(null, "mode=new", "mode=drafts", "mode=connections")

        fun from(value: String, allowLoopback: Boolean): ArticleEditorOrigin? {
            val origin = parse(value.trim().trimEnd('/')) ?: return null
            if (origin.rawPath.isNotEmpty() || origin.rawQuery != null || origin.rawFragment != null) return null
            if (origin.scheme == "http" && !(allowLoopback && origin.host.lowercase(Locale.ROOT) in setOf("127.0.0.1", "localhost"))) return null
            return ArticleEditorOrigin(origin)
        }

        private fun parse(value: String?): URI? {
            val target = value?.let { runCatching { URI(it) }.getOrNull() } ?: return null
            return target.takeIf { it.scheme in setOf("https", "http") && it.host != null && it.rawUserInfo == null && it.port in -1..65535 }
        }

        private fun URI.networkPort(): Int = if (port != -1) port else if (scheme == "https") 443 else 80
    }
}
