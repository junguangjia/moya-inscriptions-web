package com.artvenn.network

import com.artvenn.model.ProposeThreadCommand
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.SessionCredential
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

private val threadId = "thread-" + "b".repeat(32)
private const val ANCHOR = "2026-12-04T11:00:00+08:00"
private val summaryBody = """
    {"id":"$threadId","title":"合成话题","description":"","tags":[],"status":"open","heat":0,
     "postCount":0,"latestActivityAt":null,"createdAt":"$ANCHOR","unread":null}
""".trimIndent()
private val threadCredential = SessionCredential(SYNTHETIC_SESSION)

internal fun threadOperationBody(operation: PublicApiOperation): String? = when (operation) {
    PublicApiOperation.LIST_THREADS ->
        """{"items":[$summaryBody],"total":1,"page":1,"pageSize":22,"totalPages":1,"anchor":"$ANCHOR"}"""
    PublicApiOperation.READ_THREAD, PublicApiOperation.PROPOSE_THREAD -> summaryBody
    PublicApiOperation.LIST_THREAD_POSTS -> """{"items":[],"total":0,"page":1,"pageSize":20}"""
    PublicApiOperation.MARK_THREAD_READ -> """{"observedActivityAt":null}"""
    else -> null
}

internal suspend fun PublicApiClient.callEveryThreadOperation() {
    listThreads()
    readThread(threadId)
    listThreadPosts(threadId)
    proposeThread(ProposeThreadCommand(REQUEST_ID, "合成话题"), threadCredential, ACCOUNT_ID)
    markThreadRead(threadId, threadCredential, ACCOUNT_ID)
}

class ThreadOperationsTest {
    @Test
    fun pagingEchoesTheBackendAnchorAndWritesCarryOnlyTheConfirmedAccount() = runBlocking {
        val seen = mutableListOf<Pair<HttpRequestData, String>>()
        val json = headersOf(HttpHeaders.ContentType, "application/json")
        val engine = MockEngine { request ->
            seen += request to request.body.toByteArray().decodeToString()
            when {
                request.url.encodedPath.endsWith("/read") ->
                    respond("""{"observedActivityAt":"$ANCHOR"}""", HttpStatusCode.OK, json)
                request.method.value == "POST" -> respond(summaryBody, HttpStatusCode.Created, json)
                else -> respond(checkNotNull(threadOperationBody(PublicApiOperation.LIST_THREADS)), HttpStatusCode.OK, json)
            }
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            val page = api.listThreads()
            assertNull(page.items.single().unread)
            api.listThreads(page = 2, pageSize = 22, anchor = page.anchor)
            api.proposeThread(ProposeThreadCommand(REQUEST_ID, "合成话题"), threadCredential, ACCOUNT_ID)
            assertEquals(ANCHOR, api.markThreadRead(threadId, threadCredential, ACCOUNT_ID).observedActivityAt)
        }
        assertNull(seen[0].first.headers[HttpHeaders.Authorization])
        assertNull(seen[0].first.url.parameters["anchor"])
        assertEquals("2", seen[1].first.url.parameters["page"])
        assertEquals(ANCHOR, seen[1].first.url.parameters["anchor"])
        for ((request, _) in seen.takeLast(2)) {
            assertEquals(ACCOUNT_ID, request.headers["x-author-account"])
            assertEquals("Bearer $SYNTHETIC_SESSION", request.headers[HttpHeaders.Authorization])
        }
        assertContains(seen[2].second, """"requestId":"$REQUEST_ID"""")
        assertEquals("", seen[3].second)
    }
}
