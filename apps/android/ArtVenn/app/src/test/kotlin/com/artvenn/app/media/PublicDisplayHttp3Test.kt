package com.artvenn.app.media

import coil3.Extras
import coil3.network.NetworkClient
import coil3.network.NetworkHeaders
import coil3.network.NetworkRequest
import coil3.network.NetworkRequestBody
import coil3.network.NetworkResponse
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.ByteString
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PublicDisplayHttp3Test {
    private val host = "media.example.invalid"
    private val url = "https://media.example.invalid/v1/${"a".repeat(32)}/${"b".repeat(32)}/base/display.r3.webp"
    private val request = NetworkRequest(url)

    private class FakeClient(var failure: Exception? = null) : NetworkClient {
        var calls = 0

        override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (NetworkResponse) -> T): T {
            calls++
            failure?.let { throw it }
            return block(NetworkResponse())
        }
    }

    private fun tagged(): NetworkRequest = request.copy(
        extras = Extras.Builder().apply { set(DiscoverTransferKey, DiscoverTransfer(url) {}) }.build(),
    )

    @Test
    fun sharedFallbackRequiresAPreResponseFailureAndHasACooldown() = runTest {
        val shared = FakeClient()
        val system = FakeClient(DisplayConnectionUnavailable())
        var now = 0L
        val client = PublicDisplayClient(shared, { system }, { now })
        client.executeRequest(request) {}
        assertEquals(0, system.calls)
        client.executeRequest(tagged()) {}
        assertEquals(1, system.calls)
        assertEquals(2, shared.calls)
        system.failure = null
        client.executeRequest(tagged()) {}
        assertEquals(1, system.calls)
        now += 31_000
        client.executeRequest(tagged()) {}
        assertEquals(2, system.calls)
        assertEquals(3, shared.calls)
    }

    @Test
    fun aSlowFirstByteOnThePlatformPathIssuesOneRequest() = runTest {
        val shared = FakeClient()
        var starts = 0
        val platform = object : NetworkClient {
            override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (NetworkResponse) -> T): T {
                lateinit var response: DisplayStream
                response = DisplayStream({
                    starts++
                    launch {
                        delay(8_000)
                        response.receiveHeaders(200, "image/webp")
                    }
                }, { response.finish() }, {})
                return response.execute(block)
            }
        }
        val client = PublicDisplayClient(shared, { platform }, { 0L })
        assertEquals("decoded", client.executeRequest(tagged()) { "decoded" })
        assertEquals(1, starts)
        assertEquals(0, shared.calls)
    }

    @Test
    fun aStalledFirstByteSendsLaterPhotosToTheSharedClientWithoutReplay() = runTest {
        val shared = FakeClient()
        var starts = 0
        val platform = object : NetworkClient {
            override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (NetworkResponse) -> T): T {
                lateinit var response: DisplayStream
                response = DisplayStream({
                    starts++
                    launch {
                        delay(20_000)
                        response.receiveHeaders(200, "image/webp")
                    }
                }, { response.finish() }, {})
                return response.execute(block)
            }
        }
        val client = PublicDisplayClient(shared, { platform }, { testScheduler.currentTime })
        val first = async { client.executeRequest(tagged()) { "decoded" } }
        advanceTimeBy(PublicDisplayClient.STALLED_START_MS + 1)
        // The next photo goes to the shared client meanwhile; the stalled one is not replayed.
        client.executeRequest(tagged()) {}
        assertEquals(1, shared.calls)
        assertEquals("decoded", first.await())
        assertEquals(1, starts)
        assertEquals(1, shared.calls)
    }

    @Test
    fun platformHttpOrBodyFailuresAndCancellationDoNotReplay() = runTest {
        val shared = FakeClient()
        val system = FakeClient()
        val client = PublicDisplayClient(shared, { system }, { 1L })
        for (failure in listOf(IOException("rejected"), kotlinx.coroutines.CancellationException())) {
            system.failure = failure
            val result = runCatching { client.executeRequest(tagged()) {} }
            assertSame(failure, result.exceptionOrNull())
        }
        system.failure = null
        val result = runCatching { client.executeRequest(tagged()) { throw IOException("partial") } }
        assertTrue(result.exceptionOrNull() is IOException)
        assertEquals(3, system.calls)
        assertEquals(0, shared.calls)
    }

    @Test
    fun capacityRequiresSustainedProgressAndDropsWhenContended() {
        val signals = mutableListOf<Boolean>()
        val probe = DiscoverBodyRate(1_600, 1_600) { signals += it }
        probe.append(32_768, 1_700)
        assertTrue(signals.isEmpty())
        probe.append(32_768, 1_810)
        assertEquals(listOf(true), signals)
        probe.append(65_536, 2_310)
        probe.append(65_536, 2_395)
        assertEquals(listOf(true, false), signals)
    }

    @Test
    fun weakOrAmbiguousDataDoesNotCauseABurst() {
        val signals = mutableListOf<Boolean>()
        for ((header, duration) in listOf(180L to 525L, 180L to 210L, 600L to 300L, 700L to 0L)) {
            DiscoverBodyRate(header, header) { signals += it }.append(65_536, header + duration)
        }
        assertEquals(listOf(false), signals)
    }

    @Test
    fun requiresTheExactUrlApprovedByTheDiscoverSlot() {
        assertEquals(host, publicDisplayHost(request, url))
        assertNull(publicDisplayHost(request, null))
        assertNull(publicDisplayHost(request, url.replace(".r3", ".r4")))
        val edit = url.replace("/base/", "/${"e".repeat(32)}/").replace(".webp", ".jpg")
        assertEquals(host, publicDisplayHost(NetworkRequest(edit), edit))
    }

    @Test
    fun malformedAndPrivateSourcesNeverReachThePlatformClient() {
        for (other in listOf(
            url.replace("https", "http"), "$url?query", "$url#fragment", url.replace(host, "$host:7443"),
            url.replace(host, "synthetic@$host"), url.replace(host, "127.0.0.1"), url.replace("r3.", "r0."),
            url.replace("/base/", "/../"), "https://media.example.invalid/v1/community/publishing/media/id/display/base",
            url.replace("display", "viewer"), url.replace("display", "cover"), url.replace("display", "full"),
        )) assertNull(publicDisplayHost(NetworkRequest(other), other))
    }

    @Test
    fun onlyUnconditionalBareGetsAreEligible() {
        assertNull(publicDisplayHost(request.copy(method = "POST"), url))
        assertNull(publicDisplayHost(request.copy(body = NetworkRequestBody(ByteString.EMPTY)), url))
        for (name in listOf("Cookie", "Authorization", "If-None-Match", "Range", "Cache-Control")) {
            val headers = NetworkHeaders.Builder().set(name, "synthetic").build()
            assertNull(publicDisplayHost(request.copy(headers = headers), url))
        }
    }

    @Test
    fun consumesOneDirectBufferWithBackpressure() = runTest {
        val sink = Buffer()
        var first: ByteBuffer? = null
        var closed = 0
        var reads = 0
        lateinit var response: DisplayStream
        response = DisplayStream(
            start = { response.receiveHeaders(200, "image/webp") },
            read = { buffer ->
                if (first == null) first = buffer
                assertTrue(buffer.isDirect)
                assertSame(first, buffer)
                assertEquals(0, buffer.position())
                assertEquals(reads.toLong(), sink.size)
                if (reads++ < 4) response.receiveChunk(buffer.put(reads.toByte())) else response.finish()
            },
            cancel = { closed++ },
        )
        val result = response.execute { info ->
            assertEquals(200, info.code)
            assertEquals("image/webp", info.headers["Content-Type"])
            checkNotNull(info.body).writeTo(sink)
            "decoded"
        }
        response.close()
        assertEquals(1, closed)
        assertEquals("decoded", result)
        assertEquals("01020304", sink.readByteString().hex())
    }

    @Test
    fun redirectHttpErrorOrNonImageNeverReachesTheConsumer() = runTest {
        for ((status, type) in listOf(302 to "image/webp", 403 to "image/jpeg", 200 to "text/html", 200 to null)) {
            var closed = false
            lateinit var response: DisplayStream
            response = DisplayStream({ response.receiveHeaders(status, type) }, { error("unexpected body") }, { closed = true })
            val result = runCatching { response.execute<Unit> { error("unexpected response") } }
            assertTrue(result.exceptionOrNull() is IOException)
            assertTrue(closed)
        }
    }

    @Test
    fun partialFailureAndEmptyBodiesAreNotSuccessful() = runTest {
        for (partial in listOf(true, false)) {
            var sent = false
            lateinit var response: DisplayStream
            response = DisplayStream({ response.receiveHeaders(200, "image/jpeg") }, { buffer ->
                if (!partial) response.finish() else if (sent) response.fail() else {
                    sent = true
                    response.receiveChunk(buffer.put(1))
                }
            }, {})
            val result = runCatching { response.execute { checkNotNull(it.body).writeTo(Buffer()) } }
            assertTrue(result.exceptionOrNull() is IOException)
        }
    }

    @Test
    fun cancellationStopsPendingReadsAndDoesNotReplay() = runTest {
        val entered = CompletableDeferred<Unit>()
        var starts = 0
        var closed = 0
        lateinit var response: DisplayStream
        response = DisplayStream({ starts++; response.receiveHeaders(200, "image/webp") }, { entered.complete(Unit) }, { closed++ })
        val job = launch { response.execute { checkNotNull(it.body).writeTo(Buffer()) } }
        entered.await()
        assertFalse(job.isCompleted)
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(1, starts)
        assertEquals(1, closed)
    }

    @Test
    fun wrappingTheBodyPreservesFileOutputAndTheTransferHint() = runTest {
        var now = 0L
        var chunks = 0
        val capacity = mutableListOf<Boolean>()
        val marker = DiscoverTransfer(url) { capacity += it }
        val extras = Extras.Builder().apply { set(DiscoverTransferKey, marker) }.build()
        val marked = request.copy(extras = extras)
        val fake = object : NetworkClient {
            override suspend fun <T> executeRequest(request: NetworkRequest, block: suspend (NetworkResponse) -> T): T {
                assertEquals(host, publicDisplayHost(request, request.extras[DiscoverTransferKey]?.url))
                lateinit var response: DisplayStream
                response = DisplayStream({ response.receiveHeaders(200, "image/webp") }, { buffer ->
                    if (chunks++ == 3) response.finish() else {
                        now += 25
                        response.receiveChunk(buffer.put(ByteArray(32 * 1024) { chunks.toByte() }))
                    }
                }, {})
                return response.execute(block)
            }
        }
        val path = File.createTempFile("display", ".img")
        try {
            DiscoverNetworkClient(fake) { now }.executeRequest(marked) { response ->
                checkNotNull(response.body).writeTo(FileSystem.SYSTEM, path.toOkioPath())
            }
            val bytes = path.readBytes()
            assertEquals(3 * 32 * 1024, bytes.size)
            assertEquals(listOf(1, 2, 3), (0..2).map { bytes[it * 32 * 1024].toInt() })
            assertEquals(listOf(true), capacity)
        } finally {
            path.delete()
        }
    }

    @Test
    fun deadlineStopsBothHeadersAndBody() = runTest {
        for (headers in listOf(false, true)) {
            var closed = 0
            lateinit var response: DisplayStream
            response = DisplayStream({ if (headers) response.receiveHeaders(200, "image/webp") }, {}, { closed++ })
            val result = runCatching { response.execute { checkNotNull(it.body).writeTo(Buffer()) } }
            assertTrue(result.exceptionOrNull() is IOException)
            assertEquals(1, closed)
        }
    }
}
