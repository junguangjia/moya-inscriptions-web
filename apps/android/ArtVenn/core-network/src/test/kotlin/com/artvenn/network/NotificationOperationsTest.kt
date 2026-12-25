package com.artvenn.network

import com.artvenn.model.NotificationCursor
import com.artvenn.model.NotificationFilter
import com.artvenn.model.NotificationObservation
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.SessionCredential
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class NotificationOperationsTest {
    private val origin = "http://127.0.0.1:3001"
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun readsAndMarksOnlyTheViewedObservationOnTheConfirmedAccount() = runBlocking {
        val calls = mutableListOf<HttpMethod>()
        val engine = MockEngine { request ->
            with(NotificationTestWire) {
                calls += request.method
                assertEquals("127.0.0.1", request.url.host)
                assertEquals(3_001, request.url.port)
                assertEquals(account, request.headers["x-author-account"])
                assertEquals("Bearer ${credential.value}", request.headers[HttpHeaders.Authorization])
                if (request.method == HttpMethod.Get) {
                    assertEquals(PublicApiOperation.READ_NOTIFICATIONS.pathTemplate, request.url.encodedPath)
                    assertEquals(setOf("filter", "limit", "cursor"), request.url.parameters.names())
                    assertEquals("mentions", request.url.parameters["filter"])
                    assertEquals("50", request.url.parameters["limit"])
                    assertEquals(cursor.value, request.url.parameters["cursor"])
                    respond(page, HttpStatusCode.OK, json)
                } else {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals(PublicApiOperation.MARK_OBSERVED_NOTIFICATIONS_READ.pathTemplate, request.url.encodedPath)
                    assertTrue(request.url.parameters.names().isEmpty())
                    assertEquals("""{"observation":"synthetic-viewed-item"}""", request.body.toByteArray().decodeToString())
                    respond(read, HttpStatusCode.OK, json)
                }
            }
        }

        HttpClient(engine) { configureForPublicApi() }.use { http ->
            PublicApiClient(origin, http).use { api ->
                with(NotificationTestWire) {
                    val page = api.readNotifications(credential, account, NotificationFilter.MENTIONS, 50, cursor)
                    assertEquals("synthetic-page-observation", page.observation.value)
                    assertEquals(1L, page.unread.total)
                    api.markObservedNotificationsRead(viewed, credential, account)
                }
            }
        }
        assertEquals(listOf(HttpMethod.Get, HttpMethod.Post), calls)
    }

    @Test
    fun expiredCursorAndEmptyNotFoundRemainFailuresWithoutTransportRetry() = runBlocking {
        val calls = mutableListOf<HttpMethod>()
        val engine = MockEngine { request ->
            calls += request.method
            if (request.method == HttpMethod.Get) {
                respond(
                    """{"error":{"code":"INVALID_INPUT","message":"Notification request unavailable","requestId":"synthetic-notification-request"}}""",
                    HttpStatusCode.UnprocessableEntity, json,
                )
            } else {
                respond("", HttpStatusCode.NotFound)
            }
        }
        HttpClient(engine) { configureForPublicApi() }.use { http ->
            PublicApiClient(origin, http).use { api ->
                with(NotificationTestWire) {
                    val expired = assertFailsWith<PublicApiFailure> {
                        api.readNotifications(credential, account, cursor = cursor)
                    }
                    assertEquals(422, expired.status)
                    val missing = assertFailsWith<PublicApiFailure> {
                        api.markObservedNotificationsRead(viewed, credential, account)
                    }
                    assertEquals(404, missing.status)
                    assertNull(missing.error)
                }
            }
        }
        assertEquals(listOf(HttpMethod.Get, HttpMethod.Post), calls)
    }
}

/** Only synthetic fixtures. Marking the view uses a different value from pagination or background refresh. */
internal object NotificationTestWire {
    val account = "user-" + "1".repeat(32)
    val credential = SessionCredential("s".repeat(43))
    val cursor = NotificationCursor("synthetic-filter-cursor")
    val viewed = NotificationObservation("synthetic-viewed-item")
    const val page =
        """{"items":[],"nextCursor":null,"observation":"synthetic-page-observation","unread":{"total":1,"likes":0,"comments":0,"mentions":1}}"""
    const val read = """{"read":true}"""

    fun response(operation: PublicApiOperation): String? = when (operation) {
        PublicApiOperation.READ_NOTIFICATIONS -> page
        PublicApiOperation.MARK_OBSERVED_NOTIFICATIONS_READ -> read
        else -> null
    }

    suspend fun invokeEveryOperation(api: PublicApiClient) {
        api.readNotifications(credential, account)
        api.markObservedNotificationsRead(viewed, credential, account)
    }
}
