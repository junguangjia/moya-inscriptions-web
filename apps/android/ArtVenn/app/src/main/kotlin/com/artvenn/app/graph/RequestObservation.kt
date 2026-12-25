package com.artvenn.app.graph

import com.artvenn.model.PublicApiOperation
import java.util.concurrent.ConcurrentHashMap
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor

/** What kind of request the shared OkHttp client issued. */
enum class RequestKind {
    /** A JSON read of the Public API, identified by its [PublicApiOperation]. */
    PUBLIC_API,

    /** An image fetch issued by the image pipeline, identified by its cache identity. */
    IMAGE,

    /** Anything else; nothing about it is recorded. */
    OTHER,
}

/**
 * A rendition the image pipeline asked for: its pixel size and whether it is wider than the
 * media's anchor (a zoom level such as `full`, which only the Viewer may request).
 */
data class RenditionTag(val width: Int, val height: Int, val beyondAnchor: Boolean)

/**
 * One observed request. It carries only the operation, or the image cache identity (the
 * reader identity and the URL without its query, or the media id plus rendition) and the
 * rendition: never a full URL, a query, a header, a body or a credential.
 */
data class RequestRecord(
    val kind: RequestKind,
    val operation: PublicApiOperation? = null,
    val cacheIdentity: String? = null,
    val rendition: RenditionTag? = null,
)

/** Receives a [RequestRecord] for every request the shared client starts (P4 request counting). */
fun interface RequestObserver {
    fun onRequest(record: RequestRecord)
}

/**
 * The request-counting hook: an OkHttp application interceptor plus the registry through which
 * the image pipeline names the image requests it is about to issue. Production builds create
 * none of this (the graph's observer is null), so the hook costs nothing there.
 */
class RequestObservation(private val observer: RequestObserver?) {
    private val images = ConcurrentHashMap<String, Pair<String, RenditionTag>>()

    /** Called by the image pipeline before Coil fetches [url]; holds no more than [MAX_PENDING]. */
    fun registerImage(url: String, cacheIdentity: String, rendition: RenditionTag) {
        val key = canonical(url) ?: return
        if (images.size >= MAX_PENDING) images.clear()
        images[key] = cacheIdentity to rendition
    }

    val interceptor: Interceptor = Interceptor { chain ->
        val request = chain.request()
        observer?.onRequest(classify(request.method, request.url))
        chain.proceed(request)
    }

    internal fun classify(method: String, url: HttpUrl): RequestRecord {
        images[url.toString()]?.let { (identity, rendition) ->
            return RequestRecord(RequestKind.IMAGE, cacheIdentity = identity, rendition = rendition)
        }
        val operation = OPERATION_PATHS.entries.firstOrNull { (operation, path) ->
            operation.method == method && path.matches(url.encodedPath)
        }?.key
        return if (operation != null) RequestRecord(RequestKind.PUBLIC_API, operation = operation) else RequestRecord(RequestKind.OTHER)
    }

    private fun canonical(url: String): String? = url.toHttpUrlOrNull()?.toString()

    private companion object {
        const val MAX_PENDING = 512

        /** The JSON operations' path templates as patterns; image reads are named by the pipeline. */
        val OPERATION_PATHS: Map<PublicApiOperation, Regex> = PublicApiOperation.entries
            .filterNot { it.isImageRead }
            .associateWith { operation ->
                val pattern = operation.pathTemplate.split('/').joinToString("/") { segment ->
                    if (segment.startsWith('{')) "[^/]+" else Regex.escape(segment)
                }
                Regex("^$pattern$")
            }
    }
}
