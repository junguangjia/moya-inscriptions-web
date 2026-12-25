package com.artvenn.network

import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PublishedLivePhoto
import com.artvenn.model.PublishedMotionSource
import com.artvenn.model.SessionCredential
import com.artvenn.model.WorkMedia
import com.artvenn.model.WorkMediaKind
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.readBuffer
import io.ktor.utils.io.writeFully
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.io.readByteArray
import org.junit.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PublishedWorkMotionTest {
    private val item = "media-item-" + "a".repeat(32)
    private val still = "/api/community/publishing/media/$item/display/base"
    private val motion = "/api/community/publishing/media/$item/motion/base"
    private val source = PublishedLivePhoto.of(WorkMedia(item, still, 960, 1200, WorkMediaKind.LIVE, motion))!!
        .source as PublishedMotionSource.Relay

    @Test
    fun requestsOnlyMotionDerivativeAndConsumesTheBodyInScope() = runBlocking {
        val body = byteArrayOf(1, 2, 3)
        val api = api { request ->
            assertEquals("backend.example.invalid", request.url.host)
            assertEquals("/v1/community/publishing/media/$item/motion/base", request.url.encodedPath)
            assertEquals("video/mp4", request.headers[HttpHeaders.Accept])
            assertNull(request.headers[HttpHeaders.Authorization])
            assertEquals(0, request.url.parameters.names().size)
            respond(body, headers = headersOf(
                HttpHeaders.ContentType to listOf("video/mp4"),
                HttpHeaders.ContentLength to listOf("3"),
            ))
        }
        api.use { client ->
            client.readPublishedWorkMotion(source) { length, channel ->
                assertEquals(3L, length)
                assertContentEquals(body, channel.readBuffer(3L).readByteArray())
            }
        }
    }

    @Test
    fun doesNotConsumeAnUnavailableOrNonMotionResponse() = runBlocking {
        api { respond("", HttpStatusCode.NotFound) }.use { client ->
            val failure = assertFailsWith<PublicApiFailure> {
                client.readPublishedWorkMotion(source) { _, _ -> error("Unexpected response") }
            }
            assertEquals(404, failure.status)
        }
        api { respond("", headers = headersOf(HttpHeaders.ContentType, "image/webp")) }.use { client ->
            assertFailsWith<InvalidPublicApiPayload> {
                client.readPublishedWorkMotion(source) { _, _ -> error("Unexpected response") }
            }
        }
    }

    @Test
    fun ownerStillUsesOnlyTheListedStillOnTheBackend() = runBlocking {
        val body = byteArrayOf(1, 2, 3)
        val credential = SessionCredential("synthetic-".padEnd(43, 'x'))
        var requests = 0
        api { request ->
            requests++
            assertEquals("backend.example.invalid", request.url.host)
            assertEquals("/v1/community/publishing/media/$item/display/base", request.url.encodedPath)
            assertEquals("Bearer ${credential.value}", request.headers[HttpHeaders.Authorization])
            assertNull(request.headers["x-author-account"])
            respond(body, headers = headersOf(
                HttpHeaders.ContentType to listOf("image/webp"),
                HttpHeaders.ContentLength to listOf("3"),
            ))
        }.use { client ->
            val sink = ByteArrayOutputStream()
            val contentType = client.readOwnerWorkStill(still, item, credential, sink)
            assertEquals("image/webp", contentType)
            assertContentEquals(body, sink.toByteArray())
            for (source in listOf(motion, "$still?query=1", "https://other.example.invalid" + still, "/api/community/unrelated")) {
                assertFailsWith<InvalidPublicApiPayload> { client.readOwnerWorkStill(source, item, credential, sink) }
            }
            assertFailsWith<InvalidPublicApiPayload> { client.readOwnerWorkStill(still, "media-item-" + "b".repeat(32), credential, sink) }
            assertEquals(1, requests)
        }
    }

    @Test
    fun ownerStillRejectsRedirectsInvalidTypesAndUnboundedLengths() = runBlocking {
        val credential = SessionCredential("synthetic-".padEnd(43, 'x'))
        val sink = ByteArrayOutputStream()
        var requests = 0
        api {
            requests++
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://other.example.invalid/image.webp"))
        }.use { client ->
            val error = assertFailsWith<PublicApiFailure> { client.readOwnerWorkStill(still, item, credential, sink) }
            assertEquals(302, error.status)
            assertEquals(1, requests)
        }
        for ((type, length) in listOf("image/svg+xml" to "3", "image/webp" to "2", "image/webp" to "134217729")) {
            api {
                respond(byteArrayOf(1, 2, 3), headers = headersOf(
                    HttpHeaders.ContentType to listOf(type), HttpHeaders.ContentLength to listOf(length),
                ))
            }.use { client ->
                assertFailsWith<InvalidPublicApiPayload> { client.readOwnerWorkStill(still, item, credential, sink) }
            }
        }
    }

    @Test
    fun aLargeOwnerStillStreamsWithinTheWorkerLimit() = runBlocking {
        val credential = SessionCredential("synthetic-".padEnd(43, 'x'))
        val chunk = ByteArray(32 * 1_024)
        val repeats = 17 * 32
        val length = repeats * chunk.size
        val channel = ByteChannel(autoFlush = true)
        launch {
            repeat(repeats) { channel.writeFully(chunk) }
            channel.close()
        }
        var received = 0
        val sink = object : OutputStream() {
            override fun write(value: Int) { received++ }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                check(length <= chunk.size)
                received += length
            }
        }
        api { respond(channel, headers = headersOf(
            HttpHeaders.ContentType to listOf("image/webp"), HttpHeaders.ContentLength to listOf(length.toString()),
        )) }.use { client ->
            assertEquals("image/webp", client.readOwnerWorkStill(still, item, credential, sink))
            assertEquals(length, received)
        }
    }

    private fun api(handler: suspend io.ktor.client.engine.mock.MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData) =
        HttpClient(MockEngine { request -> handler(request) }) { configureForPublicApi() }.let { http ->
            AutoCloseableApi(PublicApiClient("https://backend.example.invalid", http), http)
        }

    private class AutoCloseableApi(private val client: PublicApiClient, private val http: HttpClient) {
        suspend fun use(block: suspend (PublicApiClient) -> Unit) {
            try {
                block(client)
            } finally {
                http.close()
            }
        }
    }
}
