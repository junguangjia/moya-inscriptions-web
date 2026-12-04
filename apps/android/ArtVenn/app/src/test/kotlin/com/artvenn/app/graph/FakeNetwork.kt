package com.artvenn.app.graph

import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer

/**
 * One request the fake network answered, as test code sees it, with its `Authorization` header (the
 * credential-safety test checks where Bearer goes).
 */
class SeenRequest(val method: String, val url: String, val path: String, val body: String?, val authorization: String? = null)

/**
 * A network that never leaves the process: an OkHttp interceptor placed after the observer that
 * answers every request itself. Image paths get a tiny synthetic PNG (or [image] with its type);
 * [json] answers JSON paths; paths in [failing] answer 404 and paths in [refusing] answer their
 * status (for example 401 or 403) with an empty error body. [onRequest] sees every request's path
 * first, whatever its answer (refused and failing ones included); a path in [holding] is answered
 * only once its latch is released (bounded, so a forgotten latch cannot hang a test).
 */
class FakeNetwork(
    private val json: (path: String) -> String? = { null },
    val failing: MutableSet<String> = mutableSetOf(),
    private val image: Pair<ByteArray, String> = SYNTHETIC_PNG to "image/png",
    val refusing: MutableMap<String, Int> = ConcurrentHashMap(),
    private val onRequest: (path: String) -> Unit = {},
) : Interceptor {
    val seen = CopyOnWriteArrayList<SeenRequest>()

    /** Paths whose answer waits for their latch. */
    val holding: MutableMap<String, CountDownLatch> = ConcurrentHashMap()

    val imageRequests: List<SeenRequest> get() = seen.filter { IMAGE_PATH.containsMatchIn(it.path) }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() }
        val path = request.url.encodedPath
        seen += SeenRequest(request.method, request.url.toString(), path, body, request.header("Authorization"))
        onRequest(path)
        holding[path]?.await(HOLD_BOUND_SECONDS, TimeUnit.SECONDS)
        val builder = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        refusing[path]?.let { status ->
            return builder.code(status).message("Refused").body("{}".toResponseBody("application/json".toMediaType())).build()
        }
        if (path in failing) {
            return builder.code(404).message("Not Found").body(ByteArray(0).toResponseBody("text/plain".toMediaType())).build()
        }
        val text = json(path)
        return if (text != null) {
            builder.code(200).message("OK").body(text.toResponseBody("application/json".toMediaType())).build()
        } else {
            builder.code(200).message("OK").body(image.first.toResponseBody(image.second.toMediaType())).build()
        }
    }

    companion object {
        /** A 1 x 1 PNG. */
        val SYNTHETIC_PNG: ByteArray = Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==",
        )

        /** A 1 x 1 GIF: an image format telephoto draws whole instead of sub-sampling it. */
        val SYNTHETIC_GIF: ByteArray = Base64.getDecoder().decode("R0lGODlhAQABAIAAAP///wAAACH5BAEAAAAALAAAAAABAAEAAAICRAEAOw==")

        private const val HOLD_BOUND_SECONDS = 30L

        private val IMAGE_PATH = Regex("(\\.webp|\\.png|/media/)")
    }
}
