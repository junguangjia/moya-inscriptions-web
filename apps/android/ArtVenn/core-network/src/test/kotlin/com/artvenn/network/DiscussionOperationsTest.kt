package com.artvenn.network

import com.artvenn.model.CommentLikeUpdate
import com.artvenn.model.DiscussionCreateRequest
import com.artvenn.model.DiscussionReplyRequest
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.SessionCredential
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

private val discussionTarget = DiscussionTarget(DiscussionTargetType.ARTICLE, "article-" + "c".repeat(32))
private val rootComment = "comment-" + "a".repeat(32)
private val replyComment = "comment-" + "b".repeat(32)
private val credential = SessionCredential(SYNTHETIC_SESSION)
private val emptyPage = """"items":[],"page":1,"pageSize":20,"total":0,"totalPages":0,"visibleTotal":0"""
private val replyBody = """
    {"id":"$replyComment","author":{"id":"$ACCOUNT_ID","displayName":"墨"},
     "text":"测试","createdAt":"2026-12-04T00:00:00Z","liked":false,"likeCount":0,"deleted":false}
""".trimIndent()

private const val LEGACY_CATALOG_ID = "catalog-test"
private val legacyReply = """
    {"id":"$replyComment","author":{"id":"$ACCOUNT_ID","displayName":"墨"},
     "text":"测试","createdAt":"2026-12-04T00:00:00Z"}
""".trimIndent()
private val legacyRoot = """
    {"id":"$rootComment","catalogId":"$LEGACY_CATALOG_ID","author":{"id":"$ACCOUNT_ID","displayName":"墨"},
     "text":"测试","createdAt":"2026-12-04T00:00:00Z","replyTotal":0,"replies":[]}
""".trimIndent()

internal fun discussionOperationBody(operation: PublicApiOperation): String? = when (operation) {
    PublicApiOperation.LIST_CATALOG_COMMENTS -> """{"hot":[],"items":[$legacyRoot],"page":1,"pageSize":20,"total":1,"totalPages":1}"""
    PublicApiOperation.LIST_CATALOG_COMMENT_REPLIES -> """{"items":[$legacyReply],"page":1,"pageSize":20,"total":1,"totalPages":1}"""
    PublicApiOperation.CREATE_CATALOG_COMMENT -> legacyRoot
    PublicApiOperation.CREATE_CATALOG_COMMENT_REPLY -> legacyReply
    PublicApiOperation.READ_DISCUSSION -> """{$emptyPage,"hot":[]}"""
    PublicApiOperation.READ_DISCUSSION_REPLIES -> """{$emptyPage}"""
    PublicApiOperation.LOCATE_OWN_DISCUSSION -> """{"page":2,"replyPage":3,"rootId":"$rootComment"}"""
    PublicApiOperation.SUBMIT_DISCUSSION, PublicApiOperation.SUBMIT_DISCUSSION_REPLY ->
        """{"awaitingApproval":true,"id":"$replyComment","rootId":"$rootComment","item":$replyBody}"""
    PublicApiOperation.DELETE_OWN_COMMENT_BRANCH -> """{"deleted":true}"""
    PublicApiOperation.SET_COMMENT_LIKE -> """{"saved":true}"""
    PublicApiOperation.LOOKUP_MENTION_PEOPLE -> """{"items":[]}"""
    else -> null
}

internal suspend fun PublicApiClient.callEveryDiscussionOperation() {
    readDiscussion(discussionTarget)
    readDiscussionReplies(discussionTarget, rootComment)
    locateOwnDiscussion(discussionTarget, replyComment, credential, ACCOUNT_ID)
    submitDiscussion(discussionTarget, DiscussionCreateRequest("测试", REQUEST_ID), credential, ACCOUNT_ID)
    submitDiscussionReply(discussionTarget, rootComment, DiscussionReplyRequest("测试", REQUEST_ID), credential, ACCOUNT_ID)
    deleteOwnCommentBranch(replyComment, REQUEST_ID, credential, ACCOUNT_ID)
    setCommentLike(replyComment, CommentLikeUpdate(REQUEST_ID, true), credential, ACCOUNT_ID)
    lookupMentionPeople("墨者", credential, ACCOUNT_ID)
    listCatalogComments(LEGACY_CATALOG_ID, page = 1, pageSize = 20)
    listCatalogCommentReplies(LEGACY_CATALOG_ID, rootComment)
    createCatalogComment(LEGACY_CATALOG_ID, DiscussionCreateRequest("测试", REQUEST_ID), credential)
    createCatalogCommentReply(LEGACY_CATALOG_ID, rootComment, DiscussionReplyRequest("测试", REQUEST_ID), credential)
}

class DiscussionOperationsTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun catalogCompatibilityPreservesBothPublishedModerationStatuses() = runBlocking {
        val engine = MockEngine { request ->
            assertEquals("Bearer $SYNTHETIC_SESSION", request.headers[HttpHeaders.Authorization])
            assertNull(request.headers["x-author-account"])
            if (request.url.encodedPath.endsWith("/replies")) {
                respond(legacyReply, HttpStatusCode.Created, jsonHeaders)
            } else {
                respond(legacyRoot, HttpStatusCode.Accepted, jsonHeaders)
            }
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            val root = api.createCatalogComment(LEGACY_CATALOG_ID, DiscussionCreateRequest("测试", REQUEST_ID), credential)
            assertTrue(root.awaitingApproval)
            assertEquals(rootComment, root.item.id)
            val reply = api.createCatalogCommentReply(
                LEGACY_CATALOG_ID, rootComment, DiscussionReplyRequest("测试", REQUEST_ID), credential,
            )
            assertFalse(reply.awaitingApproval)
            assertEquals(replyComment, reply.item.id)
        }
    }

    @Test
    fun negotiationAndPinnedRootStatesReachTheBackend() = runBlocking {
        val seen = mutableListOf<HttpRequestData>()
        val engine = MockEngine { request ->
            seen += request
            val operation = when {
                "/locate/" in request.url.encodedPath -> PublicApiOperation.LOCATE_OWN_DISCUSSION
                "/replies/" in request.url.encodedPath -> PublicApiOperation.READ_DISCUSSION_REPLIES
                else -> PublicApiOperation.READ_DISCUSSION
            }
            respond(checkNotNull(discussionOperationBody(operation)), HttpStatusCode.OK, jsonHeaders)
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            api.readDiscussion(discussionTarget)
            api.readDiscussion(discussionTarget, pinnedRootIds = emptyList(), canonicalImages = true)
            api.readDiscussionReplies(discussionTarget, rootComment, page = 2, credential = credential)
            val located = api.locateOwnDiscussion(
                discussionTarget, replyComment, credential, ACCOUNT_ID, pageSize = 10, pinnedRootIds = listOf(rootComment),
            )
            assertEquals(2L, located.page)
            assertEquals(3L, located.replyPage)
        }
        assertNull(seen[0].url.parameters["pinned"])
        assertNull(seen[0].headers["x-yoyi-comment-images"])
        assertNull(seen[0].headers[HttpHeaders.Authorization])
        assertEquals("", seen[1].url.parameters["pinned"])
        assertEquals("1", seen[1].headers["x-yoyi-comment-images"])
        assertEquals("/v1/community/discussion/article/${discussionTarget.id}/replies/$rootComment", seen[2].url.encodedPath)
        assertEquals("2", seen[2].url.parameters["page"])
        assertEquals("Bearer $SYNTHETIC_SESSION", seen[2].headers[HttpHeaders.Authorization])
        assertNull(seen[2].headers["x-author-account"])
        assertEquals(rootComment, seen[3].url.parameters["pinned"])
        assertEquals("10", seen[3].url.parameters["pageSize"])
        assertEquals(ACCOUNT_ID, seen[3].headers["x-author-account"])
        assertEquals("Bearer $SYNTHETIC_SESSION", seen[3].headers[HttpHeaders.Authorization])
    }

    @Test
    fun writesRespectAuthorIdAndAwaitingApprovalAndDoNotAcceptTheLegacyStatus() = runBlocking {
        val seen = mutableListOf<Pair<HttpRequestData, String>>()
        val engine = MockEngine { request ->
            seen += request to request.body.toByteArray().decodeToString()
            when (seen.size) {
                1 -> respond(
                    checkNotNull(discussionOperationBody(PublicApiOperation.SUBMIT_DISCUSSION_REPLY)),
                    HttpStatusCode.Created, jsonHeaders,
                )
                2 -> respond(
                    checkNotNull(discussionOperationBody(PublicApiOperation.SUBMIT_DISCUSSION)),
                    HttpStatusCode.Accepted, jsonHeaders,
                )
                else -> respond("""{"deleted":false}""", HttpStatusCode.OK, jsonHeaders)
            }
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            val result = api.submitDiscussionReply(
                discussionTarget, rootComment, DiscussionReplyRequest("测试", REQUEST_ID, replyTo = replyComment),
                credential, ACCOUNT_ID, canonicalImages = true,
            )
            assertTrue(result.awaitingApproval)
            assertEquals(rootComment, result.rootId)
            assertFailsWith<InvalidPublicApiPayload> {
                api.submitDiscussion(discussionTarget, DiscussionCreateRequest("测试", REQUEST_ID), credential, ACCOUNT_ID)
            }
            assertFailsWith<InvalidPublicApiPayload> {
                api.deleteOwnCommentBranch(replyComment, REQUEST_ID, credential, ACCOUNT_ID)
            }
        }
        val (reply, replyJson) = seen.first()
        assertEquals("POST", reply.method.value)
        assertEquals(ACCOUNT_ID, reply.headers["x-author-account"])
        assertEquals("1", reply.headers["x-yoyi-comment-images"])
        assertTrue(""""replyTo":"$replyComment"""" in replyJson)
        assertTrue(""""requestId":"$REQUEST_ID"""" in replyJson)
        assertFalse(""""images":""" in replyJson)
        val (deletion, deleteJson) = seen.last()
        assertEquals("DELETE", deletion.method.value)
        assertEquals("/v1/community/discussion/items/$replyComment/branch", deletion.url.encodedPath)
        assertEquals(ACCOUNT_ID, deletion.headers["x-author-account"])
        assertEquals("""{"requestId":"$REQUEST_ID"}""", deleteJson)
    }
}
