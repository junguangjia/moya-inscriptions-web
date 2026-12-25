package com.artvenn.network

import com.artvenn.model.ArticleCandidateCommand
import com.artvenn.model.CreateArticleDraftCommand
import com.artvenn.model.DeleteArticleDraftCommand
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.SessionCredential
import com.artvenn.model.UpdateArticleDraftCommand
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object ArticleTestWire {
    val articleId = "article-" + "c".repeat(32)
    val fingerprint = "d".repeat(64)
    val credential = SessionCredential(SYNTHETIC_SESSION)
    val candidate = ArticleCandidateCommand(REQUEST_ID, 2, fingerprint)
    private val document = Json.parseToJsonElement(
        """{"format":"blocknote","version":1,"blocks":[
           {"id":"p","type":"paragraph","props":{},"content":[{"type":"text","text":"稿件","styles":{"bold":true}}],"children":[]}
        ],"references":{},"galleries":{}}""",
    ).jsonObject
    private val item = "media-item-" + "e".repeat(32)
    private val mediaPath = "/api/community/publishing/media/$item"
    private val fields = """"id":"$articleId","ownerId":"$ACCOUNT_ID","title":"题","coverRefId":null,
        "fingerprint":"$fingerprint","updatedAt":"2026-12-01T00:00:00Z""""
    private val summary = """{$fields,"version":2,"publicVersion":null,"status":"draft"}"""
    private val validation = """{"id":"$articleId","version":2,"fingerprint":"$fingerprint","valid":true,"issues":[]}"""

    fun draft(version: Int = 2, status: String = "draft", owner: String = ACCOUNT_ID): String =
        """{$fields,"version":$version,"status":"$status","publicVersion":${if (status == "published") 2 else "null"},
           "document":$document}""".replace(ACCOUNT_ID, owner)

    fun publication(status: String) =
        """{"requestId":"$REQUEST_ID","status":"$status","draft":${draft(3, status)}}"""

    fun response(op: PublicApiOperation): String? = when (op) {
        PublicApiOperation.LIST_OWNED_ARTICLE_DRAFTS -> """{"items":[$summary],"nextCursor":"next"}"""
        PublicApiOperation.LIST_OWN_READY_ARTICLE_MEDIA -> """{"items":[{"id":"$item","kind":"static","qualityMode":"standard",
            "state":"ready","failureCode":null,"components":[{"id":"media-component-${"e".repeat(32)}","role":"still",
            "state":"received","byteSize":3,"receivedBytes":3}],"presentation":{"width":320,"height":200},
            "media":{"displaySrc":"$mediaPath/display/base","thumbSrc":"$mediaPath/thumb/base"}}],"nextCursor":null}"""
        PublicApiOperation.CREATE_OWNED_ARTICLE_DRAFT -> draft(1)
        PublicApiOperation.READ_OWNED_ARTICLE_DRAFT, PublicApiOperation.SAVE_OWNED_ARTICLE_DRAFT -> draft()
        PublicApiOperation.DELETE_OWNED_ARTICLE_DRAFT -> """{"id":"$articleId","deleted":true,"publicVersion":2}"""
        PublicApiOperation.VALIDATE_OWNED_ARTICLE_CANDIDATE -> validation
        PublicApiOperation.PREVIEW_OWNED_ARTICLE_CANDIDATE -> """{"draft":${draft()},"validation":$validation}"""
        PublicApiOperation.PUBLISH_OWNED_ARTICLE_CANDIDATE -> publication("pending")
        PublicApiOperation.WITHDRAW_OWNED_ARTICLE -> draft(3, "withdrawn")
        else -> null
    }

    suspend fun invokeEveryOperation(api: PublicApiClient) {
        assertEquals(articleId, api.listOwnedArticleDrafts("page", credential, ACCOUNT_ID).items.single().id)
        assertEquals(item, api.listOwnReadyArticleMedia("page", credential, ACCOUNT_ID).items.single().id)
        val create = CreateArticleDraftCommand(REQUEST_ID, "题", null, document)
        assertEquals(1, api.createOwnedArticleDraft(create, credential, ACCOUNT_ID).version)
        val update = UpdateArticleDraftCommand(REQUEST_ID, 1, "题", null, document)
        assertEquals(2, api.saveOwnedArticleDraft(articleId, update, credential, ACCOUNT_ID).version)
        assertEquals(document, api.readOwnedArticleDraft(articleId, credential, ACCOUNT_ID).document)
        assertTrue(api.validateOwnedArticleCandidate(articleId, candidate, credential, ACCOUNT_ID).valid)
        assertEquals(document, api.previewOwnedArticleCandidate(articleId, candidate, credential, ACCOUNT_ID).draft.document)
        assertEquals("pending", api.publishOwnedArticleCandidate(articleId, candidate, credential, ACCOUNT_ID).status)
        assertEquals("withdrawn", api.withdrawOwnedArticle(articleId, candidate, credential, ACCOUNT_ID).status)
        val delete = DeleteArticleDraftCommand(REQUEST_ID, 3)
        assertEquals(2, api.deleteOwnedArticleDraft(articleId, delete, credential, ACCOUNT_ID).publicVersion)
    }
}

class ArticleAuthoringOperationsTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")
    private val credential = ArticleTestWire.credential
    private val candidate = ArticleTestWire.candidate
    private val id = ArticleTestWire.articleId
    private val origin = "http://127.0.0.1:3001"

    @Test
    fun humanSessionOwnsEveryReadAndCommandAndOnlyCandidatesSendFingerprints() = runBlocking {
        val calls = mutableListOf<PublicApiOperation>()
        val engine = MockEngine { request ->
            val op = PublicApiOperation.entries.single {
                it.pathTemplate.startsWith("/v1/community/article-authoring") &&
                    it.pathTemplate.replace("{articleId}", id) == request.url.encodedPath &&
                    it.method == request.method.value
            }
            calls += op
            assertEquals("Bearer $SYNTHETIC_SESSION", request.headers[HttpHeaders.Authorization])
            assertEquals(ACCOUNT_ID, request.headers["x-author-account"])
            val url = request.url.toString()
            assertFalse(url.contains(ACCOUNT_ID) || url.contains(SYNTHETIC_SESSION) || url.contains(REQUEST_ID))
            val bytes = request.body.toByteArray()
            if (op.method == "GET") {
                assertTrue(bytes.isEmpty())
                if (op != PublicApiOperation.READ_OWNED_ARTICLE_DRAFT) {
                    assertEquals("page", request.url.parameters["cursor"])
                    assertEquals("20", request.url.parameters["pageSize"])
                }
            } else {
                val body = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
                assertEquals(REQUEST_ID, body.getValue("requestId").jsonPrimitive.content)
                when (op) {
                    PublicApiOperation.CREATE_OWNED_ARTICLE_DRAFT, PublicApiOperation.SAVE_OWNED_ARTICLE_DRAFT -> {
                        assertEquals(JsonNull, body["coverRefId"])
                        assertEquals(op.method == "PUT", "expectedVersion" in body)
                        assertTrue("稿件" in body.getValue("document").toString())
                        assertFalse("ownerId" in body)
                    }
                    PublicApiOperation.DELETE_OWNED_ARTICLE_DRAFT ->
                        assertEquals(setOf("requestId", "expectedVersion"), body.keys)
                    else -> {
                        assertEquals(setOf("requestId", "expectedVersion", "fingerprint"), body.keys)
                        assertEquals("2", body.getValue("expectedVersion").jsonPrimitive.content)
                        assertEquals(ArticleTestWire.fingerprint, body.getValue("fingerprint").jsonPrimitive.content)
                    }
                }
            }
            respond(requireNotNull(ArticleTestWire.response(op)), HttpStatusCode.fromValue(op.successStatus), json)
        }
        HttpClient(engine) { configureForPublicApi() }.use { http ->
            ArticleTestWire.invokeEveryOperation(PublicApiClient(origin, http))
        }
        assertEquals(10, calls.distinct().size)
        assertEquals(10, calls.size)
    }

    @Test
    fun rejectCrossAccountStaleWrongReceiptAndMalformedMedia() = runBlocking {
        var body = ""
        var calls = 0
        val engine = MockEngine { calls++; respond(body, HttpStatusCode.OK, json) }
        HttpClient(engine) { configureForPublicApi() }.use { http ->
            val api = PublicApiClient(origin, http)
            assertFailsWith<IllegalArgumentException> { api.readOwnedArticleDraft("media", credential, ACCOUNT_ID) }
            assertFailsWith<IllegalArgumentException> { api.readOwnedArticleDraft(id, credential, "bad id") }
            assertFailsWith<IllegalArgumentException> { api.listOwnReadyArticleMedia("?", credential, ACCOUNT_ID) }
            assertEquals(0, calls)
            body = ArticleTestWire.draft(owner = "other")
            assertFailsWith<InvalidPublicApiPayload> { api.readOwnedArticleDraft(id, credential, ACCOUNT_ID) }
            body = ArticleTestWire.draft().replace(id, "article-" + "9".repeat(32))
            assertFailsWith<InvalidPublicApiPayload> { api.readOwnedArticleDraft(id, credential, ACCOUNT_ID) }
            body = requireNotNull(ArticleTestWire.response(PublicApiOperation.LIST_OWNED_ARTICLE_DRAFTS)).replace(ACCOUNT_ID, "other")
            assertFailsWith<InvalidPublicApiPayload> { api.listOwnedArticleDrafts(null, credential, ACCOUNT_ID) }
            body = requireNotNull(ArticleTestWire.response(PublicApiOperation.LIST_OWN_READY_ARTICLE_MEDIA))
                .replace("/display/base", "/motion/base")
            assertFailsWith<InvalidPublicApiPayload> { api.listOwnReadyArticleMedia(null, credential, ACCOUNT_ID) }
            body = ArticleTestWire.publication("published")
            assertEquals("published", api.publishOwnedArticleCandidate(id, candidate, credential, ACCOUNT_ID).status)
            for (bad in listOf(
                candidate.copy(expectedVersion = 1),
                candidate.copy(fingerprint = "a".repeat(64)),
                candidate.copy(requestId = "11111111-1111-4111-8111-111111111111"),
            )) assertFailsWith<InvalidPublicApiPayload> { api.publishOwnedArticleCandidate(id, bad, credential, ACCOUNT_ID) }
            body = requireNotNull(ArticleTestWire.response(PublicApiOperation.PREVIEW_OWNED_ARTICLE_CANDIDATE))
                .replaceFirst(ArticleTestWire.fingerprint, "b".repeat(64))
            assertFailsWith<InvalidPublicApiPayload> { api.previewOwnedArticleCandidate(id, candidate, credential, ACCOUNT_ID) }
            body = requireNotNull(ArticleTestWire.response(PublicApiOperation.VALIDATE_OWNED_ARTICLE_CANDIDATE))
                .replace("true", "false").replace("[]", """[{"code":"title_required","path":["blocks",0]}]""")
            assertFalse(api.validateOwnedArticleCandidate(id, candidate, credential, ACCOUNT_ID).valid)
        }
    }

    @Test
    fun conflictsAndUnavailableIngressNeverAutoRetryOrSwitchOrigins() = runBlocking {
        var count = 0
        for (status in listOf(401, 404, 409, 422, 503)) {
            val engine = MockEngine { count++; respond("{}", HttpStatusCode.fromValue(status), json) }
            HttpClient(engine) { configureForPublicApi() }.use { http ->
                val api = PublicApiClient(origin, http)
                assertEquals(status, assertFailsWith<PublicApiFailure> {
                    api.publishOwnedArticleCandidate(id, candidate, credential, ACCOUNT_ID)
                }.status)
            }
        }
        assertEquals(5, count)
    }
}
