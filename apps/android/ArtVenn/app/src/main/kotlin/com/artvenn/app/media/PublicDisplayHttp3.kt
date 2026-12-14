package com.artvenn.app.media

import android.content.Context
import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import coil3.network.NetworkClient
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkResponse
import coil3.network.NetworkResponseBody
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.BufferedSink
import okio.FileSystem
import okio.Path
import okio.buffer

/** Install only in the image fetcher. The API, session and upload clients never receive this decorator. */
internal fun withPublicDisplayHttp3(context: Context, delegate: NetworkClient): NetworkClient {
    if (Build.VERSION.SDK_INT < 34) return delegate
    return PlatformImages.client(context.applicationContext, delegate)
}

/** Only an unavailable connection can fall back. HTTP errors, redirects, cancellation and
 * partial images must never replay. Keep a broken platform route out of the next few slides. */
internal class PublicDisplayClient(
    private val shared: NetworkClient,
    private val platform: (String) -> NetworkClient?,
    private val clock: () -> Long,
) : NetworkClient {
    @Volatile private var retryAfter = 0L

    override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (NetworkResponse) -> T): T {
        val host = publicDisplayHost(request, request.extras[DiscoverTransferKey]?.url)
        if (host != null && clock() >= retryAfter) {
            val client = platform(host)
            if (client != null) {
                try {
                    // A first byte this late suggests a stalled route: later photos use the shared
                    // client for a while, but this request keeps waiting and is never replayed.
                    // (A child of this call, not a new scope, so failures pass through unchanged.)
                    val stalled = CoroutineScope(currentCoroutineContext()).launch {
                        delay(STALLED_START_MS)
                        retryAfter = clock() + 30_000L
                    }
                    try {
                        return client.executeRequest(request) { response ->
                            stalled.cancel()
                            block(response)
                        }
                    } finally {
                        stalled.cancel()
                    }
                } catch (_: DisplayConnectionUnavailable) {
                    currentCoroutineContext().ensureActive()
                    retryAfter = clock() + 30_000L
                }
            }
        }
        return shared.executeRequest(request, block)
    }

    internal companion object {
        const val STALLED_START_MS = 12_000L
    }
}

internal class DisplayConnectionUnavailable : IOException("Public photo connection unavailable")

// The marker comes only from canLookAhead. Reject conditional/cache-only requests, relays,
// credentials and changes to the approved URL. Never synthesize or rewrite a media address.
private val displayUrl = Regex(
    """https://([a-zA-Z0-9-]+(?:[.][a-zA-Z0-9-]+)*[.][a-zA-Z]{2,63})/v1/""" +
        """[0-9a-f]{32}/[0-9a-f]{32}/(?:base|[0-9a-f]{32})/display[.]r[1-9][0-9]{0,9}[.](?:webp|jpg)""",
)

internal fun publicDisplayHost(request: NetworkRequest, approvedUrl: String?): String? {
    if (request.url != approvedUrl || request.method != "GET" || request.body != null ||
        request.headers.asMap().isNotEmpty()) return null
    return displayUrl.matchEntire(request.url)?.groupValues?.get(1)
}

@RequiresApi(34)
private object PlatformImages {
    private var initialized = false
    private var shared: NetworkClient? = null

    // One application-lifetime pool. QUIC is a hint for the first eligible host. HTTP/2
    // negotiation remains enabled. Coil continues to own the identity-scoped disk cache.
    fun client(app: Context, delegate: NetworkClient): NetworkClient =
        PublicDisplayClient(delegate, { host -> get(app, host) }, SystemClock::elapsedRealtime)

    @Synchronized
    private fun get(context: Context, host: String): NetworkClient? {
        if (!initialized) {
            initialized = true
            shared = try {
                val engine = HttpEngine.Builder(context).setEnableHttp2(true).setEnableQuic(true)
                    .setEnableHttpCache(HttpEngine.Builder.HTTP_CACHE_DISABLED, 0L)
                    .addQuicHint(host, 443, 443).build()
                object : NetworkClient {
                    override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (NetworkResponse) -> T): T {
                        val call = try {
                            Call(engine, request.url)
                        } catch (_: RuntimeException) {
                            throw DisplayConnectionUnavailable()
                        }
                        return call.stream.execute(block)
                    }
                }
            } catch (_: LinkageError) {
                null
            } catch (_: RuntimeException) {
                null
            }
        }
        return shared
    }

    private class Call(engine: HttpEngine, url: String) : UrlRequest.Callback {
        private val call = engine.newUrlRequestBuilder(url, Dispatchers.IO.asExecutor(), this)
            .setHttpMethod("GET").setCacheDisabled(true).build()
        val stream = DisplayStream(call::start, call::read, call::cancel)

        override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
            stream.fail()
            request.cancel()
        }

        override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
            val type = info.headers.asMap.entries.firstOrNull { it.key.equals("Content-Type", true) }
                ?.value?.singleOrNull()?.substringBefore(';')?.trim()?.lowercase()
            stream.receiveHeaders(info.httpStatusCode, type)
        }

        override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, byteBuffer: ByteBuffer) =
            stream.receiveChunk(byteBuffer)

        override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) = stream.finish()
        override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: HttpException) =
            stream.fail(noResponse = info == null && error is android.net.http.NetworkException)
        override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) = stream.fail()
    }
}

/** One outstanding read. The consumer drains its buffer before the next read is issued. */
internal class DisplayStream(
    private val start: () -> Unit,
    private val read: (ByteBuffer) -> Unit,
    private val cancel: () -> Unit,
) : NetworkResponseBody {
    private val headers = CompletableDeferred<String>()
    private val chunks = Channel<ByteBuffer>(1)
    private val closed = AtomicBoolean()

    fun receiveHeaders(status: Int, type: String?) {
        if (status == 200 && (type == "image/webp" || type == "image/jpeg")) headers.complete(type)
        else fail()
    }

    fun receiveChunk(chunk: ByteBuffer) {
        if (chunks.trySend(chunk).isFailure) fail()
    }

    fun finish() {
        chunks.close()
    }

    fun fail(noResponse: Boolean = false) {
        val failure = if (noResponse && !headers.isCompleted) DisplayConnectionUnavailable() else IOException("Public photo unavailable")
        headers.completeExceptionally(failure)
        chunks.close(failure)
    }

    suspend fun <T> execute(block: suspend (NetworkResponse) -> T): T {
        val started = System.currentTimeMillis()
        try {
            currentCoroutineContext().ensureActive()
            try {
                start()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: RuntimeException) {
                throw DisplayConnectionUnavailable()
            }
            val result = withTimeoutOrNull(60_000L) {
                // A slow first byte is not a connection failure: never replay the same GET elsewhere.
                val type = headers.await()
                val fields = NetworkHeaders.Builder().set("Content-Type", type).build()
                Result.success(block(NetworkResponse(200, started, System.currentTimeMillis(), fields, this@DisplayStream)))
            } ?: throw IOException("Photo timeout")
            return result.getOrThrow()
        } finally {
            close()
        }
    }

    override suspend fun writeTo(fileSystem: FileSystem, path: Path) {
        fileSystem.sink(path).buffer().use { writeTo(it) }
    }

    override suspend fun writeTo(sink: BufferedSink) {
        val buffer = ByteBuffer.allocateDirect(64 * 1024)
        var received = false
        while (true) {
            currentCoroutineContext().ensureActive()
            read(buffer)
            val step = withTimeoutOrNull(20_000L) { chunks.receiveCatching() } ?: throw IOException("Photo read timeout")
            step.exceptionOrNull()?.let { throw it }
            val chunk = step.getOrNull() ?: break
            chunk.flip()
            if (chunk.hasRemaining()) received = true
            while (chunk.hasRemaining()) {
                if (sink.write(chunk) <= 0) throw IOException("Photo sink stopped")
            }
            buffer.clear()
        }
        if (!received) throw IOException("Empty photo")
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) cancel()
    }
}
