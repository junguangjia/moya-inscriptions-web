package com.artvenn.network

import com.artvenn.model.CatalogFilters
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
            PublicApiOperation.READ_FILTER_OPTIONS -> {
                val dim = """{"values":["晋"],"unknown":0,"unsupplied":1}"""
                """{"dynasty":$dim,"script":$dim,"calligrapher":$dim,"textAuthor":$dim,"originalRegion":$dim}"""
            }
            PublicApiOperation.GET_DISCOVER_INTEREST_OPTIONS -> """{"options":[]}"""
            PublicApiOperation.SERVE_DISCOVER_QUEUE ->
                """{"items":[],"ordinals":[],"hasMore":false,"queue":"11111111-1111-4111-8111-111111111111",
                   "rankingVersion":"d1:open"}"""
            PublicApiOperation.READ_AUTHOR -> AUTHOR_BODY
            PublicApiOperation.READ_AUTHOR_WORKS -> """{"items":[$WORK_BODY],"total":1,"page":1,"pageSize":12}"""
            PublicApiOperation.READ_AUTHOR_FAVORITES, PublicApiOperation.READ_AUTHOR_LIKES ->
                """{"items":[],"total":0,"page":1,"pageSize":12}"""
            PublicApiOperation.READ_FOLLOWERS, PublicApiOperation.READ_FOLLOWING ->
                """{"items":[],"total":0,"page":1,"pageSize":20}"""
            PublicApiOperation.READ_EXISTING_WORK -> WORK_BODY
            PublicApiOperation.READ_OWN_CONTENT_STATE ->
                """{"favorite":false,"liked":false,"favoriteCount":2,"likeCount":0,"commentCount":0}"""
            PublicApiOperation.GET_PRODUCT_ACCESS -> """{"mode":"public","access":"granted"}"""
            else -> sessionOperationBody(operation) ?: discussionOperationBody(operation)
                ?: DirectMessageTestWire.response(operation) ?: threadOperationBody(operation)
                ?: NotificationTestWire.response(operation) ?: accountActionBody(operation) ?: ownCommentOperationBody(operation)
                ?: ReportingTestWire.response(operation) ?: ReportingCommandTestWire.response(operation)
                ?: AppealTestWire.response(operation) ?: A5TestWire.response(operation) ?: ArticleTestWire.response(operation)
                    ?: PublishingTestWire.response(operation) ?: error("Non-JSON reads use their transport")
        }
        return operation to body
    }

    @Test
    fun theClientCallsExactlyTheJsonOperationsAndImageReadsGoThroughMediaSources() = runBlocking {
        val called = mutableSetOf<PublicApiOperation>()
        val engine = MockEngine { request ->
            val (operation, body) = route(request)
            if (operation == PublicApiOperation.UPLOAD_MEDIA_COMPONENT) request.body.toByteArray()
            called += operation
            respond(body, HttpStatusCode.fromValue(operation.successStatus), json)
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            api.callEverySessionOperation()
            api.callEveryDiscussionOperation()
            api.callOwnCommentsOperation()
            DirectMessageTestWire.invokeEveryOperation(api)
            api.callEveryThreadOperation()
            NotificationTestWire.invokeEveryOperation(api)
            api.callEveryAccountAction()
            ReportingTestWire.invokeEveryOperation(api)
            ReportingCommandTestWire.invokeEveryJsonCommand(api)
            AppealTestWire.invokeEveryOperation(api)
            A5TestWire.invokeEveryOperation(api)
            ArticleTestWire.invokeEveryOperation(api)
            PublishingTestWire.invokeEveryOperation(api)
            api.health()
            api.catalog(CatalogKind.CALLIGRAPHY, page = 1, pageSize = 24)
            api.searchCatalog("兰亭", page = 1, pageSize = 20)
            api.catalogDetail("catalog-1")
            api.contentCard(ContentTargetType.CATALOG, "c")
            api.discover(CatalogKind.INSCRIPTION, pageSize = 12, sequence = null, after = 0)
            api.filterOptions(CatalogKind.INSCRIPTION)
            api.interestOptions()
            api.serveDiscoverQueue(DiscoverQueueRequest(after = 0, pageSize = 12, passed = emptyList()))
            api.author(AUTHOR_ID)
            api.authorWorks(AUTHOR_ID, page = 1)
            api.authorFavorites(AUTHOR_ID, page = 1)
            api.authorLikes(AUTHOR_ID, page = 1)
            api.followers(AUTHOR_ID, page = 1)
            api.following(AUTHOR_ID, page = 1)
            api.work(WORK_ID)
            api.contentState(ContentTargetType.WORK, WORK_ID)
            api.productAccess()
        }
        val imageReads = PublicApiOperation.entries.filter { it.isImageRead }.toSet()
        assertEquals(PublicApiOperation.entries.filterNot { it.isImageRead || it.isEventStream || it.isBinaryRead }.toSet(), called)
        val reached = listOf(
            "/api/community/publishing/media/$item/viewer/base",
            "/api/community/media/x",
            "/api/community/media/x/avatar-128",
        )
            .mapNotNull { com.artvenn.model.MediaSources.resolve(it, "http://127.0.0.1:3001", true)?.operation }
            .toSet()
        assertEquals(imageReads, reached)
    }

    @Test
    fun scopedDiscoverySendsOneJsonParameterAndKeepsTextLiteral() = runBlocking {
        val engine = MockEngine { request ->
            val (op, body) = route(request)
            val params = request.url.parameters
            assertEquals("calligraphy", params["kind"])
            if (op == PublicApiOperation.DISCOVER_CONTENT) {
                assertEquals("兰+亭 & 记", params["search"])
                assertEquals("24", params["pageSize"])
                assertEquals("24", params["after"])
                assertEquals("sequence", params["sequence"])
                val filters = params.getAll("filters")!!.single()
                assertTrue(filters.contains(""""script":["行书","@unknown"]"""))
                assertTrue(filters.contains(""""originalRegion":[]"""))
            }
            respond(body, HttpStatusCode.OK, json)
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            assertEquals(listOf("晋"), api.filterOptions(CatalogKind.CALLIGRAPHY).dynasty.values)
            api.discover(CatalogKind.CALLIGRAPHY, 24, "sequence", 24,
                filters = CatalogFilters(script = listOf("行书", "@unknown")), search = "兰+亭 & 记")
            assertFailsWith<IllegalArgumentException> {
                api.discover(CatalogKind.CALLIGRAPHY, 24, null, 0, filters = CatalogFilters(originalRegion = listOf("浙江")))
            }
            Unit
        }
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

class CommunityReadsTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    private class Seen(val path: String, val query: Set<String>, val authorized: Boolean)

    @Test
    fun lightweightViewsOnlyFallBackOnAnExplicitOldContractRefusal() = runBlocking {
        val seen = mutableListOf<String?>()
        val responses = ArrayDeque(listOf(
            200 to """{"id":"$AUTHOR_ID","handle":"abc","displayName":"作者","avatar":null,"following":false}""",
            200 to """{"items":[],"total":0,"page":1,"pageSize":12}""",
            403 to """{"error":{"code":"ACCESS_RESTRICTED","message":"m","requestId":"r"}}""",
            422 to """{"error":{"code":"INVALID_INPUT","message":"m","requestId":"r"}}""",
            200 to AUTHOR_BODY, 200 to AUTHOR_BODY,
        ))
        val engine = MockEngine { request ->
            seen += request.url.parameters["view"]
            val (status, body) = responses.removeFirst()
            respond(body, HttpStatusCode.fromValue(status), json)
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            assertEquals(AUTHOR_ID, api.authorBadge(AUTHOR_ID).id)
            assertEquals(12, api.workCardPage(AUTHOR_ID, 1)?.pageSize)
            assertEquals(403, assertFailsWith<PublicApiFailure> { api.workCardPage(AUTHOR_ID, 1) }.status)
            api.authorBadge(AUTHOR_ID)
            api.authorBadge(AUTHOR_ID)
            assertNull(api.workCardPage(AUTHOR_ID, 1))
        }
        assertEquals(listOf("badge", "cards", "cards", "badge", null, null), seen)
    }

    @Test
    fun signedOutReadsSendTheWebQueriesAndNoCredential() = runBlocking {
        val seen = mutableListOf<Seen>()
        val engine = MockEngine { request ->
            val query = request.url.encodedQuery
            seen += Seen(
                request.url.encodedPath,
                if (query.isEmpty()) emptySet() else query.split('&').toSet(),
                request.headers[HttpHeaders.Authorization] != null,
            )
            val body = when {
                request.url.encodedPath.endsWith("/works") -> """{"items":[],"total":0,"page":3,"pageSize":12}"""
                request.url.encodedPath.endsWith("/favorites") || request.url.encodedPath.endsWith("/likes") ->
                    """{"items":[],"total":0,"page":2,"pageSize":12}"""
                request.url.encodedPath.endsWith("/followers") || request.url.encodedPath.endsWith("/following") ->
                    """{"items":[],"total":0,"page":4,"pageSize":20}"""
                request.url.encodedPath.endsWith("/state") ->
                    """{"favorite":false,"liked":false,"favoriteCount":0,"likeCount":0,"commentCount":0}"""
                request.url.encodedPath.endsWith("/access") -> """{"mode":"closed_beta","access":"sign_in_required"}"""
                request.url.encodedPath.startsWith("/v1/community/works/") -> WORK_BODY
                else -> AUTHOR_BODY
            }
            respond(body, HttpStatusCode.OK, json)
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            api.author(AUTHOR_ID)
            api.authorWorks(AUTHOR_ID, page = 3)
            api.authorFavorites(AUTHOR_ID, page = 2)
            api.authorLikes(AUTHOR_ID, page = 2)
            api.followers(AUTHOR_ID, page = 4)
            api.following(AUTHOR_ID, page = 4)
            api.work(WORK_ID)
            api.contentState(ContentTargetType.CATALOG, "catalog-1")
            api.contentState(ContentTargetType.WORK, WORK_ID)
            api.productAccess()
        }
        val base = "/v1/community/authors/$AUTHOR_ID"
        val unfiltered = setOf("page=2", "pageSize=12", "search=", "kind=all")
        assertEquals(
            listOf(
                base to emptySet(),
                "$base/works" to setOf("page=3", "pageSize=12"),
                "$base/favorites" to unfiltered,
                "$base/likes" to unfiltered,
                "$base/followers" to setOf("page=4", "pageSize=20"),
                "$base/following" to setOf("page=4", "pageSize=20"),
                "/v1/community/works/$WORK_ID" to emptySet(),
                "/v1/community/content/catalog/catalog-1/state" to emptySet(),
                "/v1/community/content/work/$WORK_ID/state" to emptySet(),
                "/v1/community/access" to emptySet(),
            ),
            seen.map { it.path to it.query },
        )
        assertTrue(seen.none { it.authorized })
    }

    @Test
    fun identifiersArePrevalidatedAsTheWebDoesWithoutARequest() = runBlocking {
        var requests = 0
        val engine = MockEngine { _ ->
            requests++
            respond("{}", HttpStatusCode.OK, json)
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            val badAuthors = listOf("", "user-" + "A".repeat(32), "user-" + "0".repeat(31), "u-" + "0".repeat(32), "user-${"0".repeat(32)}/works")
            for (id in badAuthors) {
                assertFailsWith<IllegalArgumentException> { api.author(id) }
                assertFailsWith<IllegalArgumentException> { api.authorFavorites(id, page = 1) }
                assertFailsWith<IllegalArgumentException> { api.followers(id, page = 1) }
            }
            for (page in listOf(0L, 10_001L)) {
                assertFailsWith<IllegalArgumentException> { api.authorWorks(AUTHOR_ID, page) }
                assertFailsWith<IllegalArgumentException> { api.following(AUTHOR_ID, page) }
            }
            for (id in listOf("work-x", "catalog-1", "work-" + "0".repeat(33))) {
                assertFailsWith<IllegalArgumentException> { api.work(id) }
                assertFailsWith<IllegalArgumentException> { api.contentState(ContentTargetType.WORK, id) }
            }
            assertFailsWith<IllegalArgumentException> { api.contentState(ContentTargetType.CATALOG, "a b") }
            assertFailsWith<IllegalArgumentException> { api.contentState(ContentTargetType.CATALOG, "c".repeat(129)) }
            assertFailsWith<IllegalArgumentException> { api.contentState(ContentTargetType.UNKNOWN, "x") }
        }
        assertEquals(0, requests)
    }

    @Test
    fun privateListsRefusalsAndInvalidPayloadsMapToTheirPresentation() = runBlocking {
        val responses = ArrayDeque(
            listOf(
                404 to """{"error":{"code":"ITEM_NOT_FOUND","message":"m","requestId":"r"}}""",
                404 to """{"error":{"code":"ITEM_NOT_FOUND","message":"m","requestId":"r"}}""",
                401 to """{"error":{"code":"UNAUTHENTICATED","message":"m","requestId":"r"}}""",
                403 to """{"error":{"code":"ACCESS_RESTRICTED","message":"m","requestId":"r"}}""",
                503 to """{"error":{"code":"SERVICE_UNAVAILABLE","message":"m","requestId":"r"}}""",
                200 to """{"items":[{"id":"x"}],"total":1,"page":1,"pageSize":12}""",
            ),
        )
        val engine = MockEngine { _ ->
            val (status, body) = responses.removeFirst()
            respond(body, HttpStatusCode.fromValue(status), json)
        }
        PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
            val privateFavorites = assertFailsWith<PublicApiFailure> { api.authorFavorites(AUTHOR_ID, page = 1) }
            assertEquals(ReadFailure.NOT_FOUND, classifyReadFailure(privateFavorites))
            assertFalse(isAccessRefusal(privateFavorites))
            val privateFollowers = assertFailsWith<PublicApiFailure> { api.followers(AUTHOR_ID, page = 1) }
            assertEquals(com.artvenn.model.ApiErrorCode.ITEM_NOT_FOUND, privateFollowers.error?.code)
            val signIn = assertFailsWith<PublicApiFailure> { api.work(WORK_ID) }
            assertEquals(ReadFailure.UNAVAILABLE, classifyReadFailure(signIn))
            assertTrue(isAccessRefusal(signIn))
            val restricted = assertFailsWith<PublicApiFailure> { api.author(AUTHOR_ID) }
            assertTrue(isAccessRefusal(restricted))
            val unavailable = assertFailsWith<PublicApiFailure> { api.productAccess() }
            assertEquals(ReadFailure.UNAVAILABLE, classifyReadFailure(unavailable))
            assertFalse(isAccessRefusal(unavailable))
            val invalid = assertFailsWith<com.artvenn.model.InvalidPublicApiPayload> { api.authorWorks(AUTHOR_ID, page = 1) }
            assertEquals(ReadFailure.INVALID_RESPONSE, classifyReadFailure(invalid))
        }
        assertFalse(isAccessRefusal(PublicApiUnreachable()))
    }
}

private val AUTHOR_ID = "user-" + "0123456789abcdef".repeat(2)
private val WORK_ID = "work-" + "fedcba9876543210".repeat(2)

private val AUTHOR_BODY = """
    {"id":"$AUTHOR_ID","handle":"h","displayName":"名","bio":"","avatar":null,"isOwner":false,"following":false,
     "privacy":{"following":"public","followers":"public","favorites":"private","likes":"private"},
     "totals":{"works":1,"following":0,"followers":0,"favorites":null,"likes":null},"nextAvatarChangeAt":null}
""".trimIndent()

private val WORK_BODY = """
    {"id":"$WORK_ID","authorId":"$AUTHOR_ID","authorName":"名","title":"t","text":"","media":[],
     "firstPublishedAt":null,"version":1,"canEdit":false,"available":true,"coverMediaId":null,"coverSrc":null}
""".trimIndent()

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
