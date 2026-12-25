package com.artvenn.network

import com.artvenn.model.DiscussionImageIdentity
import com.artvenn.model.DiscussionImageVariant
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.SessionCredential
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.readAvailable
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

private val image = DiscussionImageIdentity(
    "comment-" + "a".repeat(32),
    "media-item-" + "b".repeat(32),
    DiscussionImageVariant.THUMB,
)
private val testCredential = SessionCredential(SYNTHETIC_SESSION)

internal fun ownCommentOperationBody(operation: PublicApiOperation): String? =
    if (operation == PublicApiOperation.READ_OWN_COMMENTS) {
        """{"items":[],"page":1,"pageSize":20,"total":0,"totalPages":0}"""
    } else {
        null
    }

internal suspend fun PublicApiClient.callOwnCommentsOperation() {
    readOwnComments(testCredential, ACCOUNT_ID)
}

class DiscussionMediaOperationsTest {
    @Test
    fun theOwnedMediaRequestRetainsThePartialRangeAndNeverPromotesHeadToGet() = runBlocking<Unit> {
        val seen = mutableListOf<HttpRequestData>()
        val bytes = byteArrayOf(3, 4, 5)
        val engine = MockEngine { request ->
            seen += request
            if (request.method.value == "HEAD") {
                respond("", HttpStatusCode.OK, headersOf(HttpHeaders.ContentLength, "10"))
            } else {
                respond(bytes, HttpStatusCode.PartialContent, headersOf(
                    HttpHeaders.ContentType to listOf("image/webp"),
                    HttpHeaders.ContentRange to listOf("bytes 2-4/10"),
                    HttpHeaders.ContentLength to listOf("3"),
                ))
            }
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            val head = api.headDiscussionImage(image)
            assertEquals(10L, head.contentLength)
            assertNull(head.contentRange)
            api.readDiscussionImage(image, "bytes=2-4", testCredential, ACCOUNT_ID) { response, channel ->
                assertEquals(3L, response.contentLength)
                assertEquals("bytes 2-4/10", response.contentRange)
                val actual = ByteArray(3)
                assertEquals(3, channel.readAvailable(actual))
                assertContentEquals(bytes, actual)
            }
        }
        assertEquals(listOf("HEAD", "GET"), seen.map { it.method.value })
        assertNull(seen[0].headers[HttpHeaders.Authorization])
        assertEquals("bytes=2-4", seen[1].headers[HttpHeaders.Range])
        assertEquals("Bearer $SYNTHETIC_SESSION", seen[1].headers[HttpHeaders.Authorization])
        assertEquals(ACCOUNT_ID, seen[1].headers["x-author-account"])
        assertEquals("/v1/community/discussion/images/${image.commentId}/${image.itemId}/thumb", seen[1].url.encodedPath)
    }

    @Test
    fun anInvalidPartialRangeNeverExposesBytes() = runBlocking<Unit> {
        for ((requested, range) in listOf(
            "bytes=2-4" to null,
            "bytes=2-4" to "bytes 9-1/10",
            "bytes=2-4" to "bytes 2-4/4",
            "bytes=2-4" to "bytes 5-7/10",
            null to "bytes 2-4/10",
        )) {
            val headers = if (range == null) {
                headersOf(HttpHeaders.ContentType, "image/webp")
            } else {
                headersOf(
                    HttpHeaders.ContentType to listOf("image/webp"),
                    HttpHeaders.ContentRange to listOf(range),
                )
            }
            val engine = MockEngine { respond(byteArrayOf(1), HttpStatusCode.PartialContent, headers) }
            PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
                assertFailsWith<InvalidPublicApiPayload> {
                    api.readDiscussionImage(image, range = requested) { _, _ -> error("Unverified media should not be consumed") }
                }
            }
        }
    }
}
