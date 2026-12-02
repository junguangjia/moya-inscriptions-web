package com.artvenn.network

import com.artvenn.model.CatalogKind
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoverQueueRequest
import com.artvenn.model.PublicApiOperation
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** A synthetic resume value in the published 43-character shape. */
private const val SYNTHETIC_RESUME = "synthetic_rrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrr"

class PublicApiOperationsTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val item = "media-item-" + "0".repeat(32)

    private fun route(request: HttpRequestData): Pair<PublicApiOperation, String> {
        val path = request.url.encodedPath
        val operation = PublicApiOperation.entries.first { op ->
            op.method == request.method.value &&
                Regex("^" + op.pathTemplate.replace(Regex("\\{[A-Za-z]+\\}"), "[^/]+") + "$").matches(path)
        }
        val body = when (operation) {
            PublicApiOperation.GET_HEALTH -> """{"status":"ok"}"""
            PublicApiOperation.LIST_CATALOG, PublicApiOperation.SEARCH_CATALOG ->
                """{"items":[],"total":0,"page":1,"pageSize":20,"totalPages":0}"""
            PublicApiOperation.GET_CATALOG ->
                """{"id":"c","kind":"inscription","title":"t","aliases":[],"media":[],"sourceCitations":[]}"""
            PublicApiOperation.READ_CONTENT_CARD ->
                """{"target":{"type":"catalog","id":"c"},"title":"t","aliases":[],"authorId":null,
                   "firstPublishedAt":null,"kind":"inscription","media":null}"""
            PublicApiOperation.DISCOVER_CONTENT ->
                """{"items":[],"hasMore":false,"nextAfter":0,"sequence":"11111111-1111-4111-8111-111111111111"}"""
            PublicApiOperation.GET_DISCOVER_INTEREST_OPTIONS -> """{"options":[]}"""
            PublicApiOperation.SERVE_DISCOVER_QUEUE ->
                """{"items":[],"ordinals":[],"hasMore":false,"queue":"11111111-1111-4111-8111-111111111111",
                   "rankingVersion":"d1:open"}"""
            else -> error("Image reads never go through the JSON client")
        }
        return operation to body
    }

    @Test
    fun theClientCallsExactlyTheJsonOperationsAndImageReadsGoThroughMediaSources() = runBlocking {
        val called = mutableSetOf<PublicApiOperation>()
        val engine = MockEngine { request ->
            val (operation, body) = route(request)
            called += operation
            respond(body, HttpStatusCode.OK, json)
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            api.health()
            api.catalog(CatalogKind.CALLIGRAPHY, page = 1, pageSize = 24)
            api.searchCatalog("兰亭", page = 1, pageSize = 20)
            api.catalogDetail("catalog-1")
            api.contentCard(ContentTargetType.CATALOG, "c")
            api.discover(CatalogKind.INSCRIPTION, pageSize = 12, sequence = null, after = 0)
            api.interestOptions()
            api.serveDiscoverQueue(DiscoverQueueRequest(after = 0, pageSize = 12, passed = emptyList()))
        }
        val imageReads = PublicApiOperation.entries.filter { it.isImageRead }.toSet()
        assertEquals(PublicApiOperation.entries.toSet() - imageReads, called)
        val reached = listOf("/api/community/publishing/media/$item/viewer/base", "/api/community/media/x")
            .mapNotNull { com.artvenn.model.MediaSources.resolve(it, "http://127.0.0.1:3001", true)?.operation }
            .toSet()
        assertEquals(imageReads, reached)
    }

    @Test
    fun theResumeTokenTravelsOnlyInTheBodyAndPathsAreEncoded() = runBlocking {
        val seen = mutableListOf<Pair<String, String>>()
        val engine = MockEngine { request ->
            seen += request.url.toString() to (request.body.toByteArray().decodeToString())
            respond(route(request).second, HttpStatusCode.OK, json)
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            api.serveDiscoverQueue(DiscoverQueueRequest(after = 12, pageSize = 12, passed = listOf(13), token = SYNTHETIC_RESUME))
            api.catalogDetail("a/b")
        }
        val (queueUrl, queueBody) = seen[0]
        assertFalse(queueUrl.contains(SYNTHETIC_RESUME))
        assertTrue(queueBody.contains(SYNTHETIC_RESUME))
        assertEquals("http://127.0.0.1:3001/v1/catalog/a%2Fb", seen[1].first)
    }

    @Test
    fun failuresMapToStatusAndCodeWithoutRetryOrPayload() = runBlocking {
        var requests = 0
        val responses = ArrayDeque(
            listOf(
                404 to """{"error":{"code":"ITEM_NOT_FOUND","message":"m","requestId":"r"}}""",
                502 to "<html>bad gateway</html>",
                409 to """{"error":{"code":"CONFLICT","message":"m","requestId":"r"}}""",
            ),
        )
        val engine = MockEngine { _ ->
            requests++
            val (status, body) = responses.removeFirst()
            respond(body, HttpStatusCode.fromValue(status), json)
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            val missing = assertFailsWith<PublicApiFailure> { api.catalogDetail("x") }
            assertEquals(404, missing.status)
            assertEquals(com.artvenn.model.ApiErrorCode.ITEM_NOT_FOUND, missing.error?.code)
            val gateway = assertFailsWith<PublicApiFailure> { api.catalogDetail("x") }
            assertEquals(502, gateway.status)
            assertNull(gateway.error)
            assertFalse(gateway.message.orEmpty().contains("html"))
            val conflict = assertFailsWith<PublicApiFailure> {
                api.serveDiscoverQueue(DiscoverQueueRequest(after = 0, pageSize = 12, passed = emptyList(), token = SYNTHETIC_RESUME))
            }
            assertFalse(conflict.message.orEmpty().contains(SYNTHETIC_RESUME))
        }
        assertEquals(3, requests)

        var attempts = 0
        val offline = MockEngine { _ ->
            attempts++
            throw IOException("offline")
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(offline) { configureForPublicApi() }).use { api ->
            assertFailsWith<PublicApiUnreachable> { api.interestOptions() }
        }
        assertEquals(1, attempts)
    }
}

class ReadFailureTest {
    @Test
    fun statusesMapToTheirPresentation() {
        fun failure(status: Int) = PublicApiFailure(status, null)
        assertEquals(ReadFailure.NOT_FOUND, classifyReadFailure(failure(404)))
        for (status in listOf(401, 403, 503)) assertEquals(ReadFailure.UNAVAILABLE, classifyReadFailure(failure(status)))
        assertEquals(ReadFailure.CONFLICT, classifyReadFailure(failure(409)))
        assertEquals(ReadFailure.UNEXPECTED, classifyReadFailure(failure(500)))
        assertEquals(ReadFailure.NETWORK, classifyReadFailure(PublicApiUnreachable()))
        assertEquals(ReadFailure.INVALID_RESPONSE, classifyReadFailure(com.artvenn.model.InvalidPublicApiPayload()))
        assertEquals(ReadFailure.UNEXPECTED, classifyReadFailure(IllegalStateException()))
    }
}
