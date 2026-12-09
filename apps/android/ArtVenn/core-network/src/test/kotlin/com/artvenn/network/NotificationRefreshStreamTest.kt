package com.artvenn.network

import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.SessionCredential
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeStringUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class NotificationRefreshStreamTest {
    private val origin = "http://127.0.0.1:3001"
    private val credential = SessionCredential("n".repeat(43))
    private val account = "user-" + "1".repeat(32)
    private val stream = headersOf(HttpHeaders.ContentType, "text/event-stream; charset=utf-8")
    private val refresh = "event: refresh\ndata: {}\n\n"

    @Test
    fun usesOnlyTheFixedBackendStreamAndEmitsOnlyCompleteRefreshFrames() = runBlocking {
        var jsonCalls = 0
        var streamCalls = 0
        var streamProviders = 0
        val ordinaryEngine = MockEngine {
            jsonCalls++
            respond("""{"status":"ok"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val streamEngine = MockEngine { request ->
            streamCalls++
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("127.0.0.1", request.url.host)
            assertEquals(3_001, request.url.port)
            assertEquals("/v1/community/notifications/stream", request.url.encodedPath)
            assertTrue(request.url.parameters.names().isEmpty())
            assertEquals("text/event-stream", request.headers[HttpHeaders.Accept])
            assertEquals(account, request.headers["x-author-account"])
            assertEquals("Bearer ${credential.value}", request.headers[HttpHeaders.Authorization])
            assertNull(request.headers["Last-Event-ID"])
            assertNull(request.headers[HttpHeaders.Cookie])

            val body = ": keepalive\r\n" +
                "event: unrelated\ndata: {}\n\n" +
                "event: refresh\ndata: {\"text\":\"synthetic-untrusted-body\"}\n\n" +
                "event: refresh\ndata: {}\ndata: {}\n\n" +
                "id: synthetic-unused-id\r\nevent: refresh\r\ndata: {}\r\n\r\n" +
                "event: refresh\ndata: {}" // EOF before the frame delimiter is not a refresh.
            respond(body, HttpStatusCode.OK, stream)
        }
        HttpClient(ordinaryEngine) { configureForPublicApi() }.use { http ->
            HttpClient(streamEngine) { configureForPublicApi() }.use { eventClient ->
                PublicApiClient(origin, http, notificationStreamClient = { streamProviders++; eventClient }).use { api ->
                    api.health()
                    val flow = api.streamNotificationRefresh(credential, account)
                    assertEquals(0, streamProviders)
                    assertEquals(listOf(Unit), flow.toList())
                    assertEquals(1, streamProviders)
                    assertEquals(1, streamCalls)
                    assertEquals(1, jsonCalls)
                }
            }
        }
    }

    @Test
    fun redirectsAndAccessRefusalAreTypedAndNeverRetriedOrFollowed() = runBlocking {
        for (status in listOf(HttpStatusCode.Found, HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden)) {
            var attempts = 0
            val engine = MockEngine {
                attempts++
                respond(
                    "synthetic-body-must-not-be-exposed",
                    status,
                    headersOf(HttpHeaders.Location, "http://127.0.0.1:3002/other"),
                )
            }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient(origin, http).use { api ->
                    val failure = assertFailsWith<PublicApiFailure> {
                        api.streamNotificationRefresh(credential, account).toList()
                    }
                    assertEquals(status.value, failure.status)
                    assertNull(failure.error)
                    assertFalse(failure.toString().contains("synthetic"))
                }
            }
            assertEquals(1, attempts)
        }
    }

    @Test
    fun wrongMimeAndOverlongLinesAreSanitized() = runBlocking {
        for ((body, headers) in listOf(
            refresh to headersOf(HttpHeaders.ContentType, "application/json"),
            "data: " + "synthetic-excerpt-".repeat(32) + "\n\n" to stream,
        )) {
            val engine = MockEngine { respond(body, HttpStatusCode.OK, headers) }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                PublicApiClient(origin, http).use { api ->
                    val failure = assertFailsWith<InvalidPublicApiPayload> {
                        api.streamNotificationRefresh(credential, account).toList()
                    }
                    assertFalse(failure.toString().contains("synthetic"))
                }
            }
        }
    }

    @Test
    fun cancellationClosesTheOpenBodyAndDoesNotStartAnotherRequest() = runBlocking {
        val body = ByteChannel(autoFlush = true)
        var attempts = 0
        val firstRefresh = CompletableDeferred<Unit>()
        val engine = MockEngine {
            attempts++
            respond(body, HttpStatusCode.OK, stream)
        }
        HttpClient(engine) { configureForPublicApi() }.use { http ->
            PublicApiClient(origin, http).use { api ->
                val collecting = launch {
                    api.streamNotificationRefresh(credential, account).collect { firstRefresh.complete(Unit) }
                }
                try {
                    body.writeStringUtf8(refresh)
                    withTimeout(5_000) { firstRefresh.await() }
                } finally {
                    collecting.cancelAndJoin()
                }
                assertTrue(body.isClosedForWrite)
                assertEquals(1, attempts)
            }
        }
    }
}
