package com.artvenn.network

import com.artvenn.model.ArticlePresentation
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.SessionCredential
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

internal object A5TestWire {
    val articleId = "article-" + "1".repeat(32)
    val collectionId = "collection-" + "2".repeat(32)
    private const val date = "2026-12-04T00:00:00Z"
    private val article = """"id":"$articleId","presentation":"academic","title":"文章","subtitle":null,"summary":null,
        "section":null,"issue":null,"byline":"作者","cover":null,
        "firstPublishedAt":"$date","publishedAt":"$date","updatedAt":"$date""""
    private val collection = """"id":"$collectionId","title":"合集","subtitle":null,"summary":null,"issue":null,"category":null,
        "cover":null,"memberTotal":0,"firstPublishedAt":"$date","publishedAt":"$date","updatedAt":"$date""""
    private val section = """{"heading":null,"paragraphs":["正文"],"image":null,"imageCaption":null}"""

    fun response(op: PublicApiOperation): String? = when (op) {
        PublicApiOperation.READ_TIMELINE_MANIFEST -> """{"version":"0123456789abcdef0123456789abcdef","parts":[]}"""
        PublicApiOperation.READ_TIMELINE_PART, PublicApiOperation.READ_TIMELINE -> """{"entries":[]}"""
        PublicApiOperation.READ_TIMELINE_POST_COUNTS -> """{"counts":{"e":2}}"""
        PublicApiOperation.READ_TIMELINE_ENTRY_POSTS -> """{"items":[],"page":1,"pageSize":20,"total":0}"""
        PublicApiOperation.READ_CONTENT_TIMELINE_ENTRY -> """{"entry":{"id":"e","title":"一","fullTitle":"一条"}}"""
        PublicApiOperation.GET_CATALOG_MEDIA_ZOOM_BLOCKS -> """{"width":1025,"height":1001,"edge":1024,"overlap":2,
            "srcs":["https://media.example.invalid/left","https://media.example.invalid/right"]}"""
        PublicApiOperation.LIST_PUBLISHED_ARTICLES -> """{"items":[{$article}],"page":1,"pageSize":12,"total":1,"totalPages":1}"""
        PublicApiOperation.READ_PUBLISHED_ARTICLE -> """{$article,"intro":null,"sections":[$section],"citations":[]}"""
        PublicApiOperation.LIST_PUBLISHED_ARTICLE_COLLECTIONS -> """{"items":[{$collection}],"page":1,"pageSize":12,"total":1,"totalPages":1}"""
        PublicApiOperation.READ_PUBLISHED_ARTICLE_COLLECTION -> """{$collection,"members":[]}"""
        else -> null
    }

    suspend fun invokeEveryOperation(api: PublicApiClient, credential: SessionCredential? = null) {
        api.readTimeline(credential)
        api.readTimelineManifest(credential, null)
        api.readTimelinePart(com.artvenn.model.TimelinePartRef("a".repeat(32), 1), credential)
        api.readTimelinePostCounts(credential)
        api.readTimelineEntryPosts("e", credential = credential)
        api.readContentTimelineEntry(ContentTarget(ContentTargetType.CATALOG, "catalog-a"), credential)
        api.getCatalogMediaZoomBlocks("catalog-a", "image-a", credential)
        api.listPublishedArticles(presentation = ArticlePresentation.ACADEMIC, credential = credential)
        api.readPublishedArticle(articleId, credential)
        api.listPublishedArticleCollections(credential = credential)
        api.readPublishedArticleCollection(collectionId, credential)
    }
}

class A5ReadingOperationTest {
    @Test
    fun optionalSessionAndQueriesStayOnExactBackendRoutes() = runBlocking<Unit> {
        val calls = mutableListOf<PublicApiOperation>()
        val current = SessionCredential("synthetic-".padEnd(43, 'x'))
        val engine = MockEngine { request ->
            assertEquals("127.0.0.1", request.url.host)
            assertNull(request.headers["x-author-account"])
            assertNull(request.headers[HttpHeaders.Cookie])
            if (calls.size < 11) assertNull(request.headers[HttpHeaders.Authorization])
            else assertTrue(request.headers[HttpHeaders.Authorization]?.startsWith("Bearer ") == true)
            val operation = PublicApiOperation.entries.single {
                A5TestWire.response(it) != null && it.method == request.method.value &&
                    Regex("^" + it.pathTemplate.replace(Regex("\\{[A-Za-z]+\\}"), "[^/]+") + "$").matches(request.url.encodedPath)
            }
            when (operation) {
                PublicApiOperation.READ_TIMELINE_ENTRY_POSTS -> {
                    assertEquals("1", request.url.parameters["page"])
                    assertEquals("20", request.url.parameters["pageSize"])
                }
                PublicApiOperation.LIST_PUBLISHED_ARTICLES -> assertEquals("academic", request.url.parameters["presentation"])
                else -> Unit
            }
            calls += operation
            respond(requireNotNull(A5TestWire.response(operation)), headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        HttpClient(engine) { configureForPublicApi() }.use { http ->
            PublicApiClient("http://127.0.0.1:3001", http).use { api ->
                A5TestWire.invokeEveryOperation(api)
                A5TestWire.invokeEveryOperation(api, current)
                assertFailsWith<IllegalArgumentException> { api.getCatalogMediaZoomBlocks("..", "image-a", current) }
                assertFailsWith<IllegalArgumentException> { api.readPublishedArticle("/../../") }
            }
        }
        assertEquals(22, calls.size)
        assertEquals(11, calls.take(11).toSet().size)
    }
}
