package com.artvenn.model

import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalSerializationApi::class)
class PublicApiContractTest {
    private val bytes = File(requireNotNull(System.getProperty("artvenn.openapi"))).readBytes()
    private val contract = Json.parseToJsonElement(bytes.decodeToString()).jsonObject

    @Test
    fun publishedOperationsSatisfyTheInstalledClient() {
        val pin = Properties().apply {
            File(requireNotNull(System.getProperty("artvenn.contractPin"))).inputStream().use { load(it) }
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val version = contract.objectAt("info").getValue("version").jsonPrimitive.content
        val pinnedVersion = pin.getProperty("info.version")
        val pinnedHash = pin.getProperty("openapi.sha256")
        val changed = version != pinnedVersion || hash != pinnedHash
        println("Android contract pin: version $pinnedVersion, SHA-256 $pinnedHash")
        println("Published contract: version $version, SHA-256 $hash, pin drift: $changed")
        val notes = compatibilityReport(contract)
        println("Unmodeled response properties and enum values: ${notes.size}")
        notes.forEach { println("  $it") }
    }

    @Test
    fun everyOperationTheClientCanCallHasACompatibilityCheck() {
        assertEquals(PublicApiOperation.entries.toSet(), compatibilityChecks(contract).checked)
    }

    @Test
    fun articleChangesCannotDropOwnershipDocumentsOrCandidateFences() {
        val root = "paths/~1v1~1community~1article-authoring"
        val schemas = "components/schemas"
        val changes = listOf(
            Triple("$root/get/parameters", JsonArray(emptyList()), "request query cursor is missing"),
            Triple("$root/post/security", Json.parseToJsonElement("""[{},{"session":[]}]"""), "must require both session"),
            Triple("$schemas/ArticleDraft/properties/document", null, ".document: missing response property"),
            Triple("$schemas/ArticleDraft/properties/ownerId", null, ".ownerId: missing response property"),
            Triple("$schemas/ArticleCandidateCommand/properties/fingerprint", null, ".fingerprint: no longer accepted"),
            Triple("$schemas/UpdateArticleDraftCommand/properties/expectedVersion", null, ".expectedVersion: no longer accepted"),
        )
        for ((path, next, expected) in changes) {
            assertContains(assertFailsWith<ContractBreak> {
                compatibilityReport(contract.edit(path, next))
            }.message.orEmpty(), expected)
        }
    }

    @Test
    fun queueRequestFieldsAndCommunityResponsesBreakWhenNarrowed() {
        val request = "components/schemas/DiscoverQueueRequest"
        val card = "components/schemas/ContentCard/properties"
        val cases = listOf(
            Triple("components/schemas/InscriptionFilters/properties/dynasty/maxItems", JsonPrimitive(24), "request query filters"),
            Triple("paths/~1v1~1community~1filter-options/get/responses/403", null, "response 403 is missing"),
            Triple("paths/~1v1~1community~1filter-options/get/parameters", JsonArray(emptyList()), "request query kind is missing"),
            Triple("$request/properties/passed/maxItems", JsonPrimitive(100), ".passed: a value the client sends"),
            Triple("$request/properties/token", null, ".token: no longer accepted"),
            Triple("$request/required", JsonArray(listOf("after", "pageSize", "passed", "queue").map(::JsonPrimitive)), "requires queue"),
            Triple("$request/properties/pageSize/maximum", JsonPrimitive(10), ".pageSize: a value the client sends"),
            Triple("$card/target", null, ".target: missing response property"),
            Triple("$card/live/type", JsonPrimitive("string"), ".live: incompatible response type"),
            Triple("paths/~1v1~1community~1discover~1queue/post/responses/409", null, "response 409 is missing"),
            Triple("paths/~1v1~1catalog-search/get/parameters", JsonArray(emptyList()), "request query q is missing"),
            Triple(
                "paths/~1v1~1community~1publishing~1media~1{itemId}~1{variant}~1{editKey}/get/responses/200/content",
                JsonObject(mapOf("image/avif" to JsonObject(emptyMap()))),
                "no image/webp content",
            ),
        )
        for ((path, replacement, expected) in cases) {
            val document = if (path.startsWith("paths/")) {
                val pathKey = path.removePrefix("paths/").substringBefore('/')
                val rest = path.removePrefix("paths/").substringAfter('/')
                contract.edit("paths/$pathKey", contract.objectAt("paths").objectAt(unescape(pathKey)).edit(rest, replacement))
            } else {
                contract.edit(path, replacement)
            }
            assertContains(assertFailsWith<ContractBreak> { compatibilityReport(document) }.message.orEmpty(), expected)
        }
    }

    @Test
    fun authorWorkStateAccessAndProfileImageReadsBreakWhenNarrowed() {
        val authors = "paths/~1v1~1community~1authors~1{authorId}"
        val favorites = "$authors~1favorites/get"
        fun parameters(operation: String): JsonArray {
            val (pathKey, method) = operation.removePrefix("paths/").split('/')
            return contract.objectAt("paths").objectAt(unescape(pathKey)).objectAt(method).getValue("parameters").jsonArray
        }
        fun withParameter(operation: String, name: String, update: (JsonObject) -> JsonObject): Pair<String, JsonArray> =
            "$operation/parameters" to JsonArray(
                parameters(operation).map { if (it.jsonObject.text("name") == name) update(it.jsonObject) else it },
            )
        val rendition = "paths/~1v1~1community~1media~1{mediaId}~1{rendition}/get"
        val schemas = "components/schemas"
        val required = """{"name":"future","in":"query","required":true,"schema":{"type":"string"}}"""
        val cases = listOf(
            withParameter("$authors/get", "view") { it.edit("required", JsonPrimitive(true)) } to
                "request query view is now required",
            withParameter("$authors~1works/get", "view") { it.edit("schema/enum", JsonArray(listOf(JsonPrimitive("other")))) } to
                "client value cards is no longer accepted",
            ("$schemas/AuthorBadge/properties/following" to null) to ".following: missing response property",
            ("$schemas/AuthorWorkCardPage/properties/items/items/properties/ownerVersion" to null) to
                ".ownerVersion: missing response property",
            withParameter(favorites, "kind") { it.edit("schema/enum", JsonArray(listOf("inscription", "calligraphy").map(::JsonPrimitive))) } to
                "request query kind: client value all is no longer accepted",
            withParameter(favorites, "search") { it.edit("schema/minLength", JsonPrimitive(1)) } to
                "request query search: client value  is no longer accepted",
            withParameter("$authors~1works/get", "pageSize") { it.edit("schema/maximum", JsonPrimitive(10)) } to
                "request query pageSize: client integers 12 to 12 are no longer accepted",
            withParameter("$authors~1followers/get", "pageSize") { it.edit("schema/maximum", JsonPrimitive(12)) } to
                "request query pageSize: client integers 20 to 20 are no longer accepted",
            withParameter("$authors~1following/get", "page") { it.edit("schema/maximum", JsonPrimitive(100)) } to
                "request query page: client integers 1 to 10000 are no longer accepted",
            ("$schemas/PublicUserId/pattern" to JsonPrimitive("^usr_[0-9a-z]+$")) to
                "request path authorId: the client's user-<32 hex digits> identifiers are no longer accepted",
            withParameter("paths/~1v1~1community~1works~1{workId}/get", "workId") { it.edit("schema/pattern", JsonPrimitive("^w-[0-9a-f]{32}$")) } to
                "request path workId: the client's work-<32 hex digits> identifiers are no longer accepted",
            withParameter("paths/~1v1~1community~1content~1{type}~1{id}~1state/get", "type") { it.edit("schema/enum", JsonArray(listOf(JsonPrimitive("catalog")))) } to
                "request path type: client value work is no longer accepted",
            ("paths/~1v1~1community~1access/get/parameters" to JsonArray(listOf(Json.parseToJsonElement(required)))) to
                "unsent requirement query future",
            ("$favorites/responses/404" to null) to "GET /v1/community/authors/{authorId}/favorites response 404 is missing",
            ("$authors/get/responses/401" to null) to "GET /v1/community/authors/{authorId} response 401 is missing",
            ("$schemas/AuthorProfile/properties/totals/properties/followers" to JsonObject(mapOf("type" to JsonPrimitive("string")))) to
                ".totals.followers: incompatible response type",
            ("$schemas/AuthorProfile/required" to JsonArray(listOf("id", "handle").map(::JsonPrimitive))) to
                ".displayName: DTO requires this property",
            ("$schemas/AuthorPeoplePage/properties/items/items/properties/avatar" to null) to ".items[].avatar: missing response property",
            ("$schemas/UserWork/properties/title" to null) to ".title: missing response property",
            ("$schemas/UserWork/properties/coverSrc" to JsonObject(mapOf("type" to JsonPrimitive("integer")))) to
                ".coverSrc: incompatible response type",
            ("$schemas/ContentState/properties/favoriteCount" to null) to ".favoriteCount: missing response property",
            ("$schemas/ProductAccess/properties/mode/type" to JsonPrimitive("integer")) to ".mode: incompatible response type",
            withParameter(rendition, "rendition") { it.edit("schema/enum", JsonArray(listOf(JsonPrimitive("avatar-512")))) } to
                "request path rendition: client value avatar-128 is no longer accepted",
            ("$rendition/responses/200/content" to JsonObject(mapOf("image/png" to JsonObject(emptyMap())))) to "no image/webp content",
            ("$rendition/responses/404" to null) to "response 404 is missing",
        )
        for ((edit, expected) in cases) {
            val (path, replacement) = edit
            assertContains(assertFailsWith<ContractBreak> { compatibilityReport(contract.edit(path, replacement)) }.message.orEmpty(), expected)
        }
    }

    @Test
    fun sessionOperationsBreakWhenSecurityHeadersRequestsOrResponsesNarrow() {
        val schemas = "components/schemas"
        val upload = "paths/~1v1~1community~1media/post"
        val uploadParameters = contract.objectAt("paths").objectAt("/v1/community/media").objectAt("post")
            .getValue("parameters").jsonArray
        val verifyChoices = contract.objectAt("components").objectAt("schemas").objectAt("AuthVerifyResult")
            .getValue("oneOf").jsonArray
        val targetChoices = contract.objectAt("components").objectAt("schemas").objectAt("ContentRelationUpdate")
            .objectAt("properties").objectAt("target").getValue("oneOf").jsonArray
        val loginRequired = contract.objectAt("components").objectAt("schemas").objectAt("AuthPasswordLoginRequest")
            .getValue("required").jsonArray
        val cases = listOf(
            ("paths/~1v1~1community~1auth~1challenges~1verify/post/security" to
                Json.parseToJsonElement("""[{"session":[]}]""")) to "POST /v1/community/auth/challenges/verify now requires authentication",
            ("paths/~1v1~1me/get/security" to Json.parseToJsonElement("[{}]")) to
                "GET /v1/me no longer declares session security",
            ("paths/~1v1~1community~1content~1like/post/security" to Json.parseToJsonElement("[{}]")) to
                "POST /v1/community/content/like no longer declares session security",
            ("components/securitySchemes/session/scheme" to JsonPrimitive("basic")) to "the session scheme is no longer HTTP Bearer",
            ("paths/~1v1~1community~1auth~1sign-out/post/parameters" to JsonArray(emptyList())) to
                "request header x-author-account is missing",
            ("$upload/parameters" to JsonArray(uploadParameters.map {
                if (it.jsonObject.text("name") == "x-request-id") it.jsonObject.edit("schema/pattern", JsonPrimitive("^[0-9]+$")) else it
            })) to "request header x-request-id: client value 123e4567-e89b-42d3-a456-426614174000 is no longer accepted",
            ("$upload/requestBody/content" to Json.parseToJsonElement("""{"image/webp":{}}""")) to "no image/png request content",
            ("paths/~1v1~1community~1auth~1sign-out/post/requestBody" to Json.parseToJsonElement("""{"required":true,"content":{}}""")) to
                "now requires a request body",
            ("paths/~1v1~1community~1auth~1passwords~1login/post/requestBody/description" to
                JsonPrimitive("At most 100 bytes of application/json.")) to "a request the client builds exceeds 100 bytes",
            ("$schemas/AuthChallengeRequest/properties/purpose/enum" to
                JsonArray(listOf("sign_in", "register", "password_reset", "reauthenticate").map(::JsonPrimitive))) to
                "POST /v1/community/auth/challenges request body: a request the client builds is no longer accepted",
            ("$schemas/AuthPasswordLoginRequest/required" to JsonArray(loginRequired + JsonPrimitive("captcha"))) to
                "POST /v1/community/auth/passwords/login request body: a request the client builds is no longer accepted",
            ("$schemas/BackgroundUpdate/properties/mediaId" to
                Json.parseToJsonElement("""{"type":"string","pattern":"^user-media-[0-9a-f]{32}$"}""")) to
                "POST /v1/community/me/background request body: a request the client builds is no longer accepted",
            ("$schemas/ProfileUpdate/properties/bio/maxLength" to JsonPrimitive(100)) to
                "POST /v1/community/me/profile request body: a request the client builds is no longer accepted",
            ("$schemas/GuestFavoriteMerge/properties/items/maxItems" to JsonPrimitive(50)) to
                "POST /v1/community/favorites/merge request body: a request the client builds is no longer accepted",
            ("$schemas/ContentRelationUpdate/properties/target/oneOf" to JsonArray(targetChoices.map {
                if (it.jsonObject.objectAt("properties").objectAt("type").text("const") == "catalog") {
                    it.jsonObject.edit("properties/id/maxLength", JsonPrimitive(64))
                } else {
                    it
                }
            })) to
                "POST /v1/community/content/like request body: a request the client builds is no longer accepted",
            ("$schemas/AuthUnlinkRequest/properties/expectedVersion/maximum" to JsonPrimitive(1000)) to
                "POST /v1/community/auth/factors/unlink request body: a request the client builds is no longer accepted",
            ("$schemas/RelationshipUpdate/properties/enabled" to null) to "request body.enabled: no longer accepted",
            ("$schemas/AuthVerifyRequest/not" to JsonObject(emptyMap())) to "Unsupported request schema keyword not",
            ("$schemas/AuthVerifyResult/oneOf" to JsonArray(verifyChoices.filterNot {
                it.jsonObject.objectAt("properties").objectAt("outcome").text("const") == "signed_in"
            })) to "response variant signed_in is missing",
            ("$schemas/AuthVerifyResult/oneOf" to JsonArray(verifyChoices.map {
                if (it.jsonObject.objectAt("properties").objectAt("outcome").text("const") == "reauthenticated") {
                    it.jsonObject.edit("properties/reauthToken", null)
                } else {
                    it
                }
            })) to
                "[outcome=reauthenticated].reauthToken: missing response property",
            ("$schemas/AuthSignedInResult/properties/session/properties/token" to null) to
                "POST /v1/community/auth/passwords/login response 200.session.token: missing response property",
            ("paths/~1v1~1community~1auth~1registrations/post/responses/201" to null) to
                "POST /v1/community/auth/registrations response 201 is missing",
            ("paths/~1v1~1community~1auth~1sign-out/post/responses/204" to null) to
                "POST /v1/community/auth/sign-out response 204 is missing",
            ("$schemas/AuthCapabilities/properties/profile/type" to JsonPrimitive("integer")) to ".profile: incompatible response type",
            ("$schemas/AuthAccountSecurity/required" to JsonArray(listOf("email", "phone", "capabilities").map(::JsonPrimitive))) to
                ".userId: DTO requires this property",
            ("$schemas/AuthorMedia/properties/id" to null) to "POST /v1/community/media response 201.id: missing response property",
            ("$schemas/SavedResult/properties/saved/type" to JsonPrimitive("string")) to ".saved: incompatible response type",
            ("paths/~1v1~1community~1me~1blocks/get/responses/403" to null) to "GET /v1/community/me/blocks response 403 is missing",
        )
        for ((edit, expected) in cases) {
            val (path, replacement) = edit
            val failure = assertFailsWith<ContractBreak>(expected) { compatibilityReport(contract.edit(path, replacement)) }
            assertContains(failure.message.orEmpty(), expected)
        }
    }

    @Test
    fun sessionOperationsReportAdditiveVariantsAndEnumValues() {
        val variant = Json.parseToJsonElement(
            """{"type":"object","additionalProperties":false,"required":["outcome"],
               "properties":{"outcome":{"type":"string","const":"second_factor_required"}}}""",
        )
        val choices = contract.objectAt("components").objectAt("schemas").objectAt("AuthVerifyResult").getValue("oneOf").jsonArray
        val notes = compatibilityReport(
            contract.edit("components/schemas/AuthVerifyResult/oneOf", JsonArray(choices + variant))
                .edit(
                    "components/schemas/AuthCapabilities/properties/profile/enum",
                    JsonArray(listOf("full-local", "email-first", "password-only", "disabled", "sso").map(::JsonPrimitive)),
                ),
        )
        assertContains(notes, "POST /v1/community/auth/challenges/verify response 200: unmodeled response variant second_factor_required")
        assertContains(notes, "GET /v1/community/auth/capabilities response 200.profile: unmodeled response enum value sso")
        assertTrue(notes.none { it.endsWith("].outcome: unmodeled response property") })
    }

    @Test
    fun theAuthorAndWorkReadsReportUnmodeledFieldsAndAdditiveEnumValues() {
        val notes = compatibilityReport(
            contract.edit(
                "components/schemas/AuthorProfile/properties/privacy/properties/likes/enum",
                JsonArray(listOf("public", "private", "friends").map(::JsonPrimitive)),
            ),
        )
        assertContains(notes, "GET /v1/community/authors/{authorId} response 200.privacy.likes: unmodeled response enum value friends")
        assertContains(notes, "GET /v1/community/works/{workId} response 200.trashedAt: unmodeled response property")
        assertTrue(notes.none { it.startsWith("GET /v1/community/works/{workId} response 200.visibility:") })
        assertTrue(notes.none { it.startsWith("GET /v1/community/works/{workId} response 200.publiclyVisible:") })
    }

    @Test
    fun additiveOperationsSchemasResponseFieldsAndEnumValuesPassAndAreReported() {
        val catalogKind = "components/schemas/CatalogPage/properties/items/items/properties/kind"
        val futureResponse = contract.objectAt("components").objectAt("schemas").objectAt("HealthResponse")
        val futureOperation = contract.objectAt("paths").objectAt("/health")
            .edit("get/operationId", JsonPrimitive("futureHealth"))
            .edit("get/responses/200/content/application~1json/schema/\$ref",
                JsonPrimitive("#/components/schemas/FutureResponse"))
        val added = contract.edit("paths/~1health~1future", futureOperation)
            .edit("components/schemas/FutureResponse", futureResponse)
            .edit("components/schemas/HealthResponse/properties/build", JsonObject(mapOf("type" to JsonPrimitive("string"))))
            .edit("$catalogKind/enum", JsonArray(listOf("inscription", "calligraphy", "future_kind").map(::JsonPrimitive)))

        val notes = compatibilityReport(added)
        assertContains(notes, "GET /health response 200.build: unmodeled response property")
        assertContains(notes, "GET /v1/catalog response 200.items[].kind: unmodeled response enum value future_kind")
    }

    @Test
    fun missingOrIncompatibleResponseFieldsAndStatusesFail() {
        val health = "components/schemas/HealthResponse"
        val catalog = "components/schemas/CatalogPage/properties/items/items/properties"
        val cases = listOf(
            Triple("$health/properties/status", null, ".status: missing response property"),
            Triple("$health/required", JsonArray(emptyList()), ".status: DTO requires"),
            Triple("$health/properties/status/type", JsonPrimitive("integer"), ".status: incompatible response type"),
            Triple("$catalog/summary", null, ".summary: missing response property"),
            Triple("$catalog/summary/type", JsonPrimitive("array"), ".summary: incompatible response type"),
            Triple(
                "$catalog/representativeMedia/properties/src",
                JsonObject(mapOf("type" to JsonPrimitive("string"), "format" to JsonPrimitive("uri"))),
                ".src: no HTTP(S) URI guarantee",
            ),
            Triple("paths/~1v1~1catalog/get/responses/503", null, "response 503 is missing"),
            Triple("components/schemas/ApiError/properties/error/properties/code", null, ".error.code: missing response property"),
        )
        for ((path, replacement, expected) in cases) {
            assertContains(assertFailsWith<ContractBreak> { compatibilityReport(contract.edit(path, replacement)) }.message.orEmpty(), expected)
        }
    }

    @Test
    fun optionalResponseNullIsCompatibleAndRequiredResponseNullFails() {
        val item = "components/schemas/CatalogPage/properties/items/items/properties"
        val nullableString = JsonArray(listOf(JsonPrimitive("string"), JsonPrimitive("null")))
        compatibilityReport(contract.edit("$item/summary/type", nullableString))
        assertContains(
            assertFailsWith<ContractBreak> { compatibilityReport(contract.edit("$item/title/type", nullableString)) }.message.orEmpty(),
            ".title: incompatible response type",
        )
    }

    @Test
    fun missingOrNarrowedRequestsAndNewRequiredInputsFail() {
        val catalog = "paths/~1v1~1catalog/get"
        val parameters = contract.objectAt("paths").objectAt("/v1/catalog").objectAt("get")
            .getValue("parameters").jsonArray
        fun updateParameter(name: String, update: (JsonObject) -> JsonObject): JsonArray = JsonArray(
            parameters.map { if (it.jsonObject.text("name") == name) update(it.jsonObject) else it },
        )
        val newParameter = Json.parseToJsonElement(
            """{"name":"future","in":"query","required":true,"schema":{"type":"string"}}""",
        )
        val cases = listOf(
            Triple(
                "$catalog/parameters",
                JsonArray(parameters.filterNot { it.jsonObject.text("name") == "kind" }),
                "request query kind is missing",
            ),
            Triple(
                "$catalog/parameters",
                updateParameter("kind") { it.edit("schema/enum", JsonArray(listOf(JsonPrimitive("inscription")))) },
                "request query kind: client value",
            ),
            Triple(
                "$catalog/parameters",
                updateParameter("page") { it.edit("schema/maxLength", JsonPrimitive(15)) },
                "request query page: maximum length",
            ),
            Triple(
                "$catalog/parameters",
                updateParameter("pageSize") { it.edit("required", JsonPrimitive(true)) },
                "request query pageSize is now required",
            ),
            Triple("$catalog/parameters", JsonArray(parameters + newParameter), "requirement query future"),
            Triple("$catalog/requestBody", JsonObject(mapOf("required" to JsonPrimitive(true))), "requires a request body"),
        )
        for ((path, replacement, message) in cases) {
            assertContains(assertFailsWith<ContractBreak> { compatibilityReport(contract.edit(path, replacement)) }.message.orEmpty(), message)
        }
        val optionalParameter = newParameter.jsonObject.edit("required", JsonPrimitive(false))
        compatibilityReport(contract.edit("$catalog/parameters", JsonArray(parameters + optionalParameter)))
    }
}

private class ContractBreak(message: String) : IllegalStateException(message)

private val communityErrors = listOf("401", "404", "409", "422", "503")
private const val MAX_SAFE = 9_007_199_254_740_991L

/** What the client sends for each parameter, and whether it always sends it. */
private sealed class Sent(val always: Boolean) {
    class Strings(val values: List<String>, always: Boolean = false) : Sent(always)
    class Lengths(val min: Int, val max: Int, val noWhitespace: Boolean, always: Boolean) : Sent(always)
    class Integers(val min: Long, val max: Long, always: Boolean = false) : Sent(always)
    class CatalogPage(always: Boolean = false) : Sent(always)
    class Echo(always: Boolean = false) : Sent(always)
    class JsonParameter(val request: RequestBody.Json) : Sent(always = false)

    /** A Web identifier: [prefix] then 32 lowercase hexadecimal digits. */
    class Identifier(val prefix: String, always: Boolean = true) : Sent(always)
}

/** A request body the client builds. */
private sealed class RequestBody {
    /** JSON: [type] is the request DTO and [samples] are encoded requests at the bounds the DTO allows. */
    class Json(val type: SerialDescriptor, val samples: List<String>) : RequestBody()

    /** A raw body of [contentType]. */
    class Raw(val contentType: String) : RequestBody()
}

@OptIn(ExperimentalSerializationApi::class)
private fun compatibilityChecks(document: JsonObject): PublicApiCompatibility {
    val check = PublicApiCompatibility(document)
    val catalogKinds = CatalogKind.entries.map(CatalogKind::queryValue)
    check.json(PublicApiOperation.GET_HEALTH, HealthResponse.serializer().descriptor, listOf("400", "503"))
    check.json(
        PublicApiOperation.LIST_CATALOG, CatalogPage.serializer().descriptor, listOf("400", "500", "503"),
        query = mapOf(
            "kind" to Sent.Strings(catalogKinds),
            "page" to Sent.CatalogPage(),
            "pageSize" to Sent.Strings((1..100).map(Int::toString)),
        ),
    )
    check.json(
        PublicApiOperation.SEARCH_CATALOG, CatalogSearchPage.serializer().descriptor, listOf("400", "500", "503"),
        query = mapOf(
            "q" to Sent.Lengths(1, 200, noWhitespace = false, always = true),
            "page" to Sent.CatalogPage(always = true),
            "pageSize" to Sent.Strings(listOf("20"), always = true),
        ),
    )
    check.json(
        PublicApiOperation.GET_CATALOG, CatalogDetail.serializer().descriptor, listOf("400", "404", "500", "503"),
        path = mapOf("catalogId" to Sent.Lengths(1, 128, noWhitespace = true, always = true)),
    )
    check.json(
        PublicApiOperation.READ_CONTENT_CARD, ContentCard.serializer().descriptor, communityErrors,
        path = mapOf(
            "type" to Sent.Strings(listOf("catalog", "work"), always = true),
            "id" to Sent.Lengths(1, 128, noWhitespace = true, always = true),
        ),
    )
    check.json(
        PublicApiOperation.READ_FILTER_OPTIONS, CatalogFilterOptions.serializer().descriptor, communityErrors + "403",
        query = mapOf("kind" to Sent.Strings(catalogKinds, always = true)),
    )
    val choices = List(25) { if (it == 0) "晋" else it.toString().padStart(80, '甲') }
    val filterSamples = listOf(
        CatalogFilters(),
        CatalogFilters(choices, choices, choices, choices, choices),
        CatalogFilters(script = listOf("@unknown", "@unsupplied")),
    ).map(PublicApiDtoCodec::encodeCatalogFilters)
    check.json(
        PublicApiOperation.DISCOVER_CONTENT, DiscoveryPage.serializer().descriptor, communityErrors + "403",
        query = mapOf(
            "kind" to Sent.Strings(catalogKinds, always = true),
            "pageSize" to Sent.Integers(12, 24, always = true),
            "filters" to Sent.JsonParameter(RequestBody.Json(CatalogFilters.serializer().descriptor, filterSamples)),
            "search" to Sent.Lengths(1, 200, noWhitespace = false, always = false),
            "sequence" to Sent.Echo(),
            "after" to Sent.Integers(0, MAX_SAFE, always = true),
        ),
    )
    check.json(
        PublicApiOperation.GET_DISCOVER_INTEREST_OPTIONS,
        DiscoverInterestOptions.serializer().descriptor,
        communityErrors,
    )
    check.json(
        PublicApiOperation.SERVE_DISCOVER_QUEUE, DiscoverQueuePage.serializer().descriptor, communityErrors,
        body = DiscoverQueueRequest.serializer().descriptor,
    )
    val author = mapOf("authorId" to Sent.Identifier("user-"))
    val listPage = "page" to Sent.Integers(1, 10_000, always = true)
    check.json(
        PublicApiOperation.READ_AUTHOR, AuthorProfile.serializer().descriptor, communityErrors, path = author,
        query = mapOf("view" to Sent.Strings(listOf("badge"), always = false)),
        alternate = AuthorBadge.serializer().descriptor,
    )
    check.json(
        PublicApiOperation.READ_AUTHOR_WORKS, WorkPage.serializer().descriptor, communityErrors,
        path = author,
        query = mapOf(listPage, "pageSize" to Sent.Integers(12, 12, always = true), "view" to Sent.Strings(listOf("cards"), always = false)),
        alternate = AuthorWorkCardPage.serializer().descriptor,
    )
    for (op in listOf(PublicApiOperation.READ_AUTHOR_FAVORITES, PublicApiOperation.READ_AUTHOR_LIKES)) {
        check.json(
            op, ContentCollectionPage.serializer().descriptor, communityErrors,
            path = author,
            query = mapOf(
                listPage,
                "pageSize" to Sent.Integers(12, 12, always = true),
                "search" to Sent.Strings(listOf(""), always = true),
                "kind" to Sent.Strings(listOf("all"), always = true),
            ),
        )
    }
    for (op in listOf(PublicApiOperation.READ_FOLLOWERS, PublicApiOperation.READ_FOLLOWING)) {
        check.json(
            op, AuthorPeoplePage.serializer().descriptor, communityErrors,
            path = author,
            query = mapOf(listPage, "pageSize" to Sent.Integers(20, 20, always = true)),
        )
    }
    check.json(
        PublicApiOperation.READ_EXISTING_WORK, UserWork.serializer().descriptor, communityErrors,
        path = mapOf("workId" to Sent.Identifier("work-")),
    )
    check.json(
        PublicApiOperation.READ_OWN_CONTENT_STATE, ContentState.serializer().descriptor, communityErrors,
        path = mapOf(
            "type" to Sent.Strings(listOf("catalog", "work"), always = true),
            "id" to Sent.Lengths(1, 128, noWhitespace = true, always = true),
        ),
    )
    check.json(PublicApiOperation.GET_PRODUCT_ACCESS, ProductAccess.serializer().descriptor, listOf("400", "500", "503"))
    sessionChecks(check)
    a5ReadingChecks(check)
    discussionChecks(check)
    discussionMediaChecks(check)
    catalogCommentCompatibilityChecks(check)
    checkDirectMessageContract(check)
    threadChecks(check)
    notificationChecks(check)
    notificationStreamCheck(check)
    reportingChecks(check)
    reportingCommandChecks(check)
    restrictedAppealChecks(check)
    accountActionChecks(check)
    check.image(
        PublicApiOperation.READ_PROFILE_MEDIA_RENDITION, "image/webp", listOf("401", "404", "503"),
        path = mapOf(
            "mediaId" to null,
            "rendition" to Regex("^(?:avatar-128|avatar-512|background-960|background-1600)$"),
        ),
    )
    check.image(
        PublicApiOperation.READ_PUBLISHING_MEDIA, "image/webp", listOf("401", "404", "503"),
        path = mapOf(
            "itemId" to Regex("^media-item-[0-9a-f]{32}$"),
            "variant" to Regex("^(?:thumb|display|full|cover|viewer)$"),
            "editKey" to Regex("^(?:base|[0-9a-f]{32})$"),
        ),
    )
    check.image(
        PublicApiOperation.READ_ELIGIBLE_OWNED_MEDIA, "image/png", listOf("401", "404", "503"),
        path = mapOf("mediaId" to null),
    )
    articleAuthoringChecks(check)
    publishingChecks(check)
    return check
}

/** A3 discussion and mention reads and writes against the B2 published contract. */
private fun discussionChecks(check: PublicApiCompatibility) {
    val errors = listOf("401", "403", "404", "409", "422", "503")
    val target = mapOf(
        "type" to Sent.Strings(listOf("catalog", "work", "article"), always = true),
        "id" to Sent.Echo(always = true),
    )
    val commentId = Sent.Lengths(1, 128, noWhitespace = true, always = true)
    val root = target + ("rootId" to commentId)
    val assertion = mapOf("x-author-account" to Sent.Identifier("user-", always = false))
    val imageNegotiation = mapOf("x-yoyi-comment-images" to Sent.Strings(listOf("1")))
    val page = mapOf(
        "page" to Sent.Integers(1, MAX_SAFE),
        "pageSize" to Sent.Integers(1, 50),
        "pinned" to Sent.Lengths(0, 386, noWhitespace = true, always = false),
    )
    val key = "123e4567-e89b-42d3-a456-426614174000"
    val codec = PublicApiDtoCodec
    check.json(
        PublicApiOperation.READ_DISCUSSION, DiscussionPage.serializer().descriptor, errors,
        path = target, query = page, headers = imageNegotiation,
    )
    check.json(
        PublicApiOperation.READ_DISCUSSION_REPLIES, DiscussionReplyPage.serializer().descriptor, errors,
        path = root, query = mapOf("page" to Sent.Integers(1, 10_000), "pageSize" to Sent.Integers(1, 50)),
        headers = imageNegotiation,
    )
    check.json(
        PublicApiOperation.LOCATE_OWN_DISCUSSION, DiscussionLocation.serializer().descriptor, errors,
        path = target + ("commentId" to commentId), query = page, headers = assertion,
    )
    val allowedImage = CommentImageInput("media-item-" + "2".repeat(32), 0)
    val allowedMention = MentionReference("user-" + "2".repeat(32), "reader", 0, 7)
    val createSamples = listOf(
        DiscussionCreateRequest("文"),
        DiscussionCreateRequest("@reader", key, listOf(allowedImage), listOf(allowedMention)),
    ).map(codec::encodeDiscussionCreate)
    check.json(
        PublicApiOperation.SUBMIT_DISCUSSION, DiscussionSubmitResult.serializer().descriptor, errors,
        path = target, headers = assertion + imageNegotiation,
        request = RequestBody.Json(DiscussionCreateRequest.serializer().descriptor, createSamples),
    )
    val replySamples = listOf(
        DiscussionReplyRequest("文"),
        DiscussionReplyRequest("@reader", key, "comment-" + "2".repeat(32), listOf(allowedImage), listOf(allowedMention)),
    ).map(codec::encodeDiscussionReply)
    check.json(
        PublicApiOperation.SUBMIT_DISCUSSION_REPLY, DiscussionSubmitResult.serializer().descriptor, errors,
        path = root, headers = assertion + imageNegotiation,
        request = RequestBody.Json(DiscussionReplyRequest.serializer().descriptor, replySamples),
    )
    check.json(
        PublicApiOperation.DELETE_OWN_COMMENT_BRANCH, DiscussionDeleted.serializer().descriptor, errors,
        path = mapOf("commentId" to commentId), headers = assertion,
        request = RequestBody.Json(DiscussionDeleteRequest.serializer().descriptor, listOf(codec.encodeDiscussionDelete(key))),
    )
    check.json(
        PublicApiOperation.SET_COMMENT_LIKE, SavedResult.serializer().descriptor, errors,
        path = mapOf("commentId" to commentId), headers = assertion,
        request = RequestBody.Json(
            CommentLikeUpdate.serializer().descriptor,
            listOf(true, false).map { codec.encodeCommentLikeUpdate(CommentLikeUpdate(key, it)) },
        ),
    )
    check.json(
        PublicApiOperation.LOOKUP_MENTION_PEOPLE, MentionLookupPage.serializer().descriptor, errors + "500",
        query = mapOf("q" to Sent.Lengths(2, 40, noWhitespace = false, always = true)), headers = assertion,
    )
}

/** A3 retains the original Catalog routes and their distinct moderation success status. */
private fun catalogCommentCompatibilityChecks(check: PublicApiCompatibility) {
    val readErrors = listOf("400", "404", "500", "503")
    val writeErrors = readErrors + listOf("401", "422")
    val identifier = Sent.Lengths(1, 128, noWhitespace = true, always = true)
    val path = mapOf("catalogId" to identifier)
    val replyPath = path + ("commentId" to identifier)
    val page = mapOf("page" to Sent.CatalogPage(), "pageSize" to Sent.Strings((1..50).map(Int::toString)))
    val codec = PublicApiDtoCodec
    check.json(
        PublicApiOperation.LIST_CATALOG_COMMENTS, CatalogCommentPage.serializer().descriptor, readErrors,
        path = path, query = page + ("pinned" to Sent.Lengths(1, 386, noWhitespace = true, always = false)),
    )
    check.json(
        PublicApiOperation.LIST_CATALOG_COMMENT_REPLIES, CatalogCommentReplyPage.serializer().descriptor, readErrors,
        path = replyPath, query = page,
    )
    check.json(
        PublicApiOperation.CREATE_CATALOG_COMMENT, CatalogComment.serializer().descriptor, writeErrors,
        path = path, request = RequestBody.Json(
            DiscussionCreateRequest.serializer().descriptor,
            listOf(codec.encodeDiscussionCreate(DiscussionCreateRequest("文"))),
        ),
    )
    check.json(
        PublicApiOperation.CREATE_CATALOG_COMMENT_REPLY, CatalogCommentReply.serializer().descriptor, writeErrors,
        path = replyPath, request = RequestBody.Json(
            DiscussionReplyRequest.serializer().descriptor,
            listOf(codec.encodeDiscussionReply(DiscussionReplyRequest("文", replyTo = "comment-" + "b".repeat(32)))),
        ),
    )
}

/** The A2b operations (#468): auth, sessions, commands, the owned-media upload and the own blocked list. */
private fun sessionChecks(check: PublicApiCompatibility) {
    val authErrors = listOf("401", "409", "422", "500", "503")
    val factorErrors = listOf("401", "403", "409", "422", "500", "503")
    val commandErrors = listOf("401", "403", "404", "409", "422", "503")
    val assertion = mapOf("x-author-account" to Sent.Lengths(1, 128, noWhitespace = true, always = false))
    val samples = RequestSamples
    check.json(PublicApiOperation.GET_AUTH_CAPABILITIES, AuthCapabilities.serializer().descriptor, listOf("400", "500", "503"))
    check.json(
        PublicApiOperation.CREATE_SIGN_IN_CHALLENGE, AuthChallengeAccepted.serializer().descriptor, authErrors,
        request = RequestBody.Json(AuthChallengeRequest.serializer().descriptor, samples.challenges),
    )
    check.json(
        PublicApiOperation.VERIFY_SIGN_IN_CHALLENGE, null, authErrors,
        request = RequestBody.Json(AuthVerifyRequest.serializer().descriptor, samples.verifications),
        variants = AuthVerifyResult.outcomes.mapValues { it.value.descriptor },
    )
    check.json(
        PublicApiOperation.PASSWORD_SIGN_IN, AuthSessionResult.serializer().descriptor, authErrors,
        request = RequestBody.Json(AuthPasswordLoginRequest.serializer().descriptor, samples.passwordSignIns),
    )
    check.json(
        PublicApiOperation.REGISTER_PUBLIC_ACCOUNT, AuthSessionResult.serializer().descriptor, authErrors,
        request = RequestBody.Json(AuthRegistrationRequest.serializer().descriptor, samples.registrations),
    )
    check.json(
        PublicApiOperation.RESET_PUBLIC_ACCOUNT_PASSWORD, AuthPasswordResetResult.serializer().descriptor, authErrors,
        request = RequestBody.Json(AuthPasswordResetRequest.serializer().descriptor, samples.resets),
    )
    check.json(
        PublicApiOperation.COMPLETE_AUTH_FACTOR, AuthFactorUpdated.serializer().descriptor, factorErrors,
        request = RequestBody.Json(AuthFactorCompleteRequest.serializer().descriptor, samples.completions),
    )
    check.json(
        PublicApiOperation.UNLINK_AUTH_FACTOR, AuthFactorUpdated.serializer().descriptor, factorErrors,
        request = RequestBody.Json(AuthUnlinkRequest.serializer().descriptor, samples.unlinks),
    )
    check.json(
        PublicApiOperation.GET_AUTH_ACCOUNT_SECURITY, AuthAccountSecurity.serializer().descriptor,
        listOf("400", "401", "403", "500", "503"),
    )
    check.json(PublicApiOperation.SIGN_OUT_PUBLIC_SESSION, null, listOf("401", "409", "500", "503"), headers = assertion)
    check.json(PublicApiOperation.GET_CURRENT_USER, PublicUserProfile.serializer().descriptor, listOf("400", "401", "500", "503"))
    for (op in listOf(PublicApiOperation.SET_CONTENT_LIKE, PublicApiOperation.SET_CONTENT_FAVORITE)) {
        check.json(
            op, SavedResult.serializer().descriptor, commandErrors, headers = assertion,
            request = RequestBody.Json(ContentRelationUpdate.serializer().descriptor, samples.contentRelations),
        )
    }
    for (op in listOf(PublicApiOperation.SET_FOLLOWING, PublicApiOperation.SET_BLOCKING)) {
        check.json(
            op, SavedResult.serializer().descriptor, commandErrors, headers = assertion,
            request = RequestBody.Json(RelationshipUpdate.serializer().descriptor, samples.relationships),
        )
    }
    check.json(
        PublicApiOperation.MERGE_GUEST_FAVORITES, GuestFavoriteMergeResult.serializer().descriptor, commandErrors,
        headers = assertion,
        request = RequestBody.Json(GuestFavoriteMerge.serializer().descriptor, samples.merges),
    )
    check.json(
        PublicApiOperation.UPDATE_OWN_PRIVACY, SavedResult.serializer().descriptor, commandErrors, headers = assertion,
        request = RequestBody.Json(PrivacyUpdate.serializer().descriptor, samples.privacy),
    )
    check.json(
        PublicApiOperation.UPDATE_OWN_PROFILE, SavedResult.serializer().descriptor, commandErrors, headers = assertion,
        request = RequestBody.Json(ProfileUpdate.serializer().descriptor, samples.profiles),
    )
    check.json(
        PublicApiOperation.CHANGE_OWN_AVATAR, AvatarUpdateResult.serializer().descriptor, commandErrors, headers = assertion,
        request = RequestBody.Json(AvatarUpdate.serializer().descriptor, samples.avatars),
    )
    check.json(
        PublicApiOperation.CHANGE_OWN_BACKGROUND, SavedResult.serializer().descriptor, commandErrors, headers = assertion,
        request = RequestBody.Json(BackgroundUpdate.serializer().descriptor, samples.backgrounds),
    )
    check.json(
        PublicApiOperation.UPLOAD_OWNED_MEDIA, UploadedMedia.serializer().descriptor, listOf("401", "403", "409", "422", "503"),
        headers = assertion + ("x-request-id" to Sent.Strings(RequestSamples.keys, always = true)),
        request = RequestBody.Raw("image/png"),
    )
    check.json(
        PublicApiOperation.READ_OWN_BLOCKS, AuthorPeoplePage.serializer().descriptor, commandErrors, headers = assertion,
        query = mapOf("page" to Sent.Integers(1, 10_000, always = true), "pageSize" to Sent.Integers(20, 20, always = true)),
    )
}

/**
 * Encoded requests at the bounds each request DTO allows, built by the same
 * codec the client sends with: minimal (every optional field absent) and
 * maximal (every optional field present at its longest), every enum value the
 * client sends, and both request identity spellings.
 */
private object RequestSamples {
    val keys = listOf("123e4567-e89b-42d3-a456-426614174000", "ABCDEF01-2345-4789-BCDE-F0123456789A")
    private val proof = AuthProof("synthetic_" + "p".repeat(33))
    private val challengeId = "challenge-" + "0123456789abcdef".repeat(2)
    private val account = "user-" + "0123456789abcdef".repeat(2)
    private val work = "work-" + "fedcba9876543210".repeat(2)
    private val media = "user-media-" + "a".repeat(32)
    private val longCatalog = "碑".repeat(64) + "c".repeat(64)
    private val identifiers = listOf("m", "m".repeat(254))
    private val codec = PublicApiDtoCodec

    val challenges: List<String> = keys.flatMap { key ->
        AuthChannel.entries.filter { it != AuthChannel.UNKNOWN }.flatMap { channel ->
            identifiers.flatMap { id ->
                listOf(
                    AuthChallengeRequest(channel, AuthChallengePurpose.SIGN_IN, key, id),
                    AuthChallengeRequest(channel, AuthChallengePurpose.REGISTER, key, id),
                    AuthChallengeRequest(channel, AuthChallengePurpose.REGISTER, key, id, "i".repeat(22)),
                    AuthChallengeRequest(channel, AuthChallengePurpose.PASSWORD_RESET, key, id),
                    AuthChallengeRequest(channel, AuthChallengePurpose.REAUTHENTICATE, key),
                    AuthChallengeRequest(channel, AuthChallengePurpose.LINK, key, id, null, proof),
                    AuthChallengeRequest(channel, AuthChallengePurpose.REPLACE, key, id, null, proof),
                )
            }
        }
    }.map(codec::encodeChallengeRequest)

    val verifications: List<String> = keys.flatMap { key ->
        listOf("000000", "999999").map { code -> codec.encodeVerifyRequest(AuthVerifyRequest(challengeId, code, proof, key)) }
    }

    val passwordSignIns: List<String> = keys.flatMap { key ->
        PasswordIdentifier.entries.filter { it != PasswordIdentifier.UNKNOWN }.flatMap { channel ->
            identifiers.flatMap { id ->
                listOf("", "P".repeat(80)).map { secret ->
                    codec.encodePasswordLoginRequest(AuthPasswordLoginRequest(channel, id, secret, key))
                }
            }
        }
    }

    val registrations: List<String> = keys.flatMap { key ->
        listOf(
            AuthRegistrationRequest(proof, "墨", key),
            AuthRegistrationRequest(proof, "墨".repeat(40), key, "P".repeat(200), "v".repeat(64), "墨斋", "斋"),
            AuthRegistrationRequest(proof, "墨", key, "Password1", "v", "", ""),
        )
    }.map(codec::encodeRegistrationRequest)

    val resets: List<String> = keys.flatMap { key ->
        listOf("", "P".repeat(200)).map { secret -> codec.encodePasswordResetRequest(AuthPasswordResetRequest(proof, secret, key)) }
    }

    val completions: List<String> = keys.flatMap { key ->
        listOf(0, Int.MAX_VALUE).map { version ->
            codec.encodeFactorCompleteRequest(AuthFactorCompleteRequest(challengeId, "123456", proof, proof, version, key))
        }
    }

    val unlinks: List<String> = keys.flatMap { key ->
        listOf(AuthChannel.EMAIL, AuthChannel.PHONE).flatMap { channel ->
            listOf(1, Int.MAX_VALUE).map { version -> codec.encodeUnlinkRequest(AuthUnlinkRequest(channel, proof, version, key)) }
        }
    }

    private val targets = listOf(
        ContentTarget(ContentTargetType.CATALOG, "c"),
        ContentTarget(ContentTargetType.CATALOG, longCatalog),
        ContentTarget(ContentTargetType.WORK, work),
    )

    val contentRelations: List<String> = keys.flatMap { key ->
        targets.flatMap { target -> listOf(true, false).map { ContentRelationUpdate(key, target, it) } }
    }.map(codec::encodeContentRelationUpdate)

    val relationships: List<String> = keys.flatMap { key ->
        listOf(true, false).map { codec.encodeRelationshipUpdate(RelationshipUpdate(key, account, it)) }
    }

    val merges: List<String> = keys.flatMap { key ->
        listOf(listOf(targets.first()), List(100) { targets[it % targets.size] }).map { items ->
            codec.encodeGuestFavoriteMerge(GuestFavoriteMerge(key, account, items))
        }
    }

    val privacy: List<String> = keys.flatMap { key ->
        listOf(ListPrivacy.PUBLIC, ListPrivacy.PRIVATE).map { value ->
            codec.encodePrivacyUpdate(PrivacyUpdate(key, AuthorPrivacy(value, value, value, value)))
        }
    }

    val profiles: List<String> = keys.flatMap { key ->
        listOf(
            ProfileUpdate(key, "", ""),
            ProfileUpdate(key, "墨".repeat(40), "简".repeat(500), "墨".repeat(30) + "斋", "斋"),
            ProfileUpdate(key, "墨", "", "", ""),
        )
    }.map(codec::encodeProfileUpdate)

    val avatars: List<String> = keys.map { codec.encodeAvatarUpdate(AvatarUpdate(it, media)) }

    val backgrounds: List<String> = keys.flatMap { key ->
        listOf(media, null).map { codec.encodeBackgroundUpdate(BackgroundUpdate(key, it)) }
    }
}

@OptIn(ExperimentalSerializationApi::class)
private fun checkDirectMessageContract(check: PublicApiCompatibility) {
    val errors = listOf("401", "403", "404", "409", "422", "503")
    val headers = mapOf("x-author-account" to Sent.Lengths(1, 128, noWhitespace = true, always = true))
    val conversationPath = mapOf("conversationId" to Sent.Identifier("dm-"))
    val pageSize = Sent.Integers(1, 50, always = true)
    val conversationResponse = DirectConversation.serializer().descriptor
    val codec = PublicApiDtoCodec
    val key = "11111111-1111-4111-8111-111111111111"
    val recipient = "user-" + "1".repeat(32)
    val conversation = "dm-" + "2".repeat(32)

    check.json(
        PublicApiOperation.LIST_DIRECT_CONVERSATIONS, DirectConversationPage.serializer().descriptor, errors + "400",
        query = mapOf("cursor" to Sent.Lengths(0, 200, noWhitespace = false, always = false), "pageSize" to pageSize),
        headers = headers,
    )
    check.json(
        PublicApiOperation.READ_DIRECT_MESSAGE_UNREAD, DirectMessageUnread.serializer().descriptor, errors + "400",
        headers = headers,
    )
    check.json(
        PublicApiOperation.FIND_DIRECT_CONVERSATION_WITH,
        DirectConversationLookup.serializer().descriptor,
        errors + "400",
        path = mapOf("authorId" to Sent.Lengths(1, 128, noWhitespace = true, always = true)),
        headers = headers,
    )
    check.json(
        PublicApiOperation.READ_DIRECT_CONVERSATION, DirectMessagePage.serializer().descriptor, errors + "400",
        query = mapOf("before" to Sent.Integers(1, MAX_SAFE), "after" to Sent.Integers(0, MAX_SAFE), "pageSize" to pageSize),
        path = conversationPath,
        headers = headers,
    )
    check.json(
        PublicApiOperation.SEND_DIRECT_MESSAGE, DirectMessage.serializer().descriptor, errors,
        headers = headers,
        request = RequestBody.Json(
            SendDirectMessageCommand.serializer().descriptor,
            listOf(
                codec.encodeSendDirectMessage(SendDirectMessageCommand(key, "墨", recipientId = recipient)),
                codec.encodeSendDirectMessage(SendDirectMessageCommand(key, "墨".repeat(2_000), conversationId = conversation)),
            ),
        ),
    )
    check.json(
        PublicApiOperation.READ_DIRECT_MESSAGES_UP_TO, conversationResponse, errors,
        path = conversationPath,
        headers = headers,
        request = RequestBody.Json(
            DirectMessageReadCommand.serializer().descriptor,
            listOf(0L, MAX_SAFE).map { codec.encodeDirectMessageRead(DirectMessageReadCommand(key, it)) },
        ),
    )
    val participantActionRequest = RequestBody.Json(
        DirectConversationActionCommand.serializer().descriptor,
        listOf(codec.encodeDirectConversationAction(DirectConversationActionCommand(key))),
    )
    for (operation in listOf(
        PublicApiOperation.HIDE_DIRECT_CONVERSATION,
        PublicApiOperation.UNHIDE_DIRECT_CONVERSATION,
        PublicApiOperation.MUTE_DIRECT_CONVERSATION,
        PublicApiOperation.UNMUTE_DIRECT_CONVERSATION,
    )) {
        check.json(
            operation, conversationResponse, errors,
            path = conversationPath, headers = headers, request = participantActionRequest,
        )
    }
}

private fun threadChecks(check: PublicApiCompatibility) {
    val errors = listOf("400", "401", "403", "404", "503")
    val assertion = mapOf("x-author-account" to Sent.Identifier("user-", always = false))
    val path = mapOf("threadId" to Sent.Identifier("thread-"))
    val size = "pageSize" to Sent.Integers(1, 50)
    val response = ThreadSummary.serializer().descriptor
    check.json(
        PublicApiOperation.LIST_THREADS, ThreadPage.serializer().descriptor, errors,
        query = mapOf("page" to Sent.Integers(1, MAX_SAFE), size, "anchor" to Sent.Echo()),
    )
    check.json(PublicApiOperation.READ_THREAD, response, errors, path = path)
    check.json(
        PublicApiOperation.LIST_THREAD_POSTS, WorkPage.serializer().descriptor, errors,
        path = path, query = mapOf("page" to Sent.Integers(1, 10_000), size),
    )
    val key = "11111111-1111-4111-8111-111111111111"
    val proposals = listOf(ProposeThreadCommand(key, "话题"), ProposeThreadCommand(key, "标题", "正文"))
    check.json(
        PublicApiOperation.PROPOSE_THREAD, response, errors + listOf("409", "422"),
        headers = assertion, request = RequestBody.Json(
            ProposeThreadCommand.serializer().descriptor, proposals.map(PublicApiDtoCodec::encodeProposeThread),
        ),
    )
    check.json(PublicApiOperation.MARK_THREAD_READ, ThreadReadResult.serializer().descriptor, errors, path = path, headers = assertion)
}

private fun notificationChecks(check: PublicApiCompatibility) {
    val errors = listOf("401", "403", "409", "422", "500", "503")
    val assertion = mapOf("x-author-account" to Sent.Lengths(1, 128, noWhitespace = true, always = true))
    check.json(
        PublicApiOperation.READ_NOTIFICATIONS, NotificationPage.serializer().descriptor, errors + "404",
        query = mapOf(
            "filter" to Sent.Strings(NotificationFilter.entries.map(NotificationFilter::wire), always = true),
            "limit" to Sent.Integers(1, 50, always = true),
            "cursor" to Sent.Lengths(1, 4_096, noWhitespace = false, always = false),
        ),
        headers = assertion,
    )
    check.json(
        PublicApiOperation.MARK_OBSERVED_NOTIFICATIONS_READ, NotificationReadResult.serializer().descriptor, errors,
        headers = assertion,
        request = RequestBody.Json(
            NotificationReadCommand.serializer().descriptor,
            listOf("s", "s".repeat(4_078)).map {
                PublicApiDtoCodec.encodeNotificationRead(NotificationReadCommand(NotificationObservation(it)))
            },
        ),
        emptyResponses = listOf("404"),
    )
}

private fun accountActionChecks(check: PublicApiCompatibility) {
    val key = "11111111-1111-4111-8111-111111111111"
    val proof = AuthProof("synthetic_" + "x".repeat(33))
    val assertion = mapOf("x-author-account" to Sent.Identifier("user-"))
    val codec = PublicApiDtoCodec
    check.json(
        PublicApiOperation.SUBMIT_FEEDBACK, FeedbackReceipt.serializer().descriptor,
        listOf("400", "401", "403", "409", "422", "500", "503"), headers = assertion,
        request = RequestBody.Json(
            SubmitFeedbackRequest.serializer().descriptor,
            listOf(
                codec.encodeSubmitFeedback(SubmitFeedbackRequest(key, "开发反馈")),
                codec.encodeSubmitFeedback(SubmitFeedbackRequest(key, "开发反馈", listOf("media-item-" + "c".repeat(32)))),
            ),
        ),
    )
    check.json(
        PublicApiOperation.DELETE_OWN_ACCOUNT, AuthAccountDeletionResult.serializer().descriptor,
        listOf("401", "422", "500", "503"), headers = assertion,
        request = RequestBody.Json(
            AuthAccountDeletionRequest.serializer().descriptor,
            listOf(codec.encodeAccountDeletion(AuthAccountDeletionRequest(proof, key))),
        ),
    )
}

private fun reportingChecks(check: PublicApiCompatibility) {
    val caseErrors = listOf("401", "404", "409", "422", "500", "503")
    val ordinaryErrors = caseErrors + "403"
    val assertion = mapOf("x-author-account" to Sent.Lengths(1, 128, noWhitespace = true, always = true))
    val page = mapOf(
        "page" to Sent.Integers(1, 100_000, always = true),
        "pageSize" to Sent.Integers(1, 100, always = true),
    )

    check.json(
        PublicApiOperation.LIST_OWN_REPORTS, CommunityReportPage.serializer().descriptor, ordinaryErrors,
        query = page, headers = assertion,
    )
    check.json(
        PublicApiOperation.READ_OWN_REPORT, CommunityReport.serializer().descriptor, caseErrors,
        path = mapOf("caseId" to Sent.Identifier("report-")), headers = assertion,
    )
    check.json(
        PublicApiOperation.LIST_OWN_REPORTING_DECISIONS, CommunityReportingDecisionPage.serializer().descriptor,
        caseErrors, query = page, headers = assertion,
    )
    check.json(
        PublicApiOperation.READ_REPORTING_INBOX, CommunityReportingInbox.serializer().descriptor, ordinaryErrors,
        headers = assertion,
    )
    check.json(
        PublicApiOperation.MARK_REPORTING_MESSAGE_READ, ReportingReadResult.serializer().descriptor, ordinaryErrors,
        path = mapOf("messageId" to Sent.Identifier("report-message-")), headers = assertion,
    )
}

private fun notificationStreamCheck(check: PublicApiCompatibility) {
    check.eventStream(
        PublicApiOperation.STREAM_NOTIFICATION_REFRESH,
        listOf("401", "403", "422", "500", "503"),
        headers = mapOf("x-author-account" to Sent.Lengths(1, 128, noWhitespace = true, always = true)),
    )
}

private fun discussionMediaChecks(check: PublicApiCompatibility) {
    val assertion = mapOf("x-author-account" to Sent.Identifier("user-", always = false))
    val errors = listOf("401", "403", "404", "409", "422", "503")
    check.json(
        PublicApiOperation.READ_OWN_COMMENTS, OwnCommentPage.serializer().descriptor, errors,
        query = mapOf("page" to Sent.Integers(1, 10_000), "pageSize" to Sent.Integers(1, 50)),
        headers = assertion + ("x-yoyi-comment-images" to Sent.Strings(listOf("1"))),
    )
    for (operation in listOf(PublicApiOperation.READ_DISCUSSION_IMAGE, PublicApiOperation.HEAD_DISCUSSION_IMAGE)) {
        check.discussionMedia(
            operation,
            path = mapOf(
                "commentId" to Sent.Lengths(1, 128, noWhitespace = true, always = true),
                "itemId" to Sent.Identifier("media-item-"),
                "variant" to Sent.Strings(listOf("thumb", "display", "full"), always = true),
            ),
            headers = assertion + ("Range" to Sent.Echo()),
        )
    }
}

private fun reportingCommandChecks(check: PublicApiCompatibility) {
    val caseErrors = listOf("401", "404", "409", "422", "500", "503")
    val ordinaryErrors = caseErrors + "403"
    val headers = mapOf("x-author-account" to Sent.Lengths(1, 128, noWhitespace = true, always = true))
    val cases = mapOf("caseId" to Sent.Identifier("report-"))
    val caseEvidence = cases + ("evidenceId" to Sent.Identifier("evidence-"))
    val key = "11111111-1111-4111-8111-111111111111"
    val target = CommunityReportTarget(CommunityReportTargetType.CATALOG, "catalog-fixture")
    val createRequests = listOf(
        CreateCommunityReportRequest.standard(target, CommunityReportReason.OTHER, key),
        CreateCommunityReportRequest.quickComment("comment-" + "1".repeat(32), key),
        CreateCommunityReportRequest.rightsNotice(target, "合成说明", "合成", "synthetic", "合成依据", key),
    ).map(PublicApiDtoCodec::encodeCreateReport)
    val material = RequestBody.Json(
        CommunityReportMaterialRequest.serializer().descriptor,
        listOf(PublicApiDtoCodec.encodeReportMaterial(CommunityReportMaterialRequest.create("合成材料", key))),
    )
    val evidence = CommunityReportEvidenceUploadRequest.fromBytes(
        "synthetic.pdf", CommunityReportEvidenceMimeType.PDF, "%PDF-".encodeToByteArray(), key,
    )

    check.json(
        PublicApiOperation.CREATE_REPORT, CommunityReport.serializer().descriptor, ordinaryErrors,
        headers = headers, request = RequestBody.Json(CreateCommunityReportRequest.serializer().descriptor, createRequests),
    )
    check.json(
        PublicApiOperation.SUPPLEMENT_OWN_REPORT, CommunityReport.serializer().descriptor, ordinaryErrors,
        path = cases, headers = headers, request = material,
    )
    check.json(
        PublicApiOperation.SUBMIT_RIGHTS_STATEMENT, CommunityReportingDecision.serializer().descriptor, caseErrors,
        path = cases, headers = headers, request = material,
    )
    check.json(
        PublicApiOperation.UPLOAD_PRIVATE_REPORT_EVIDENCE, CommunityReportEvidence.serializer().descriptor, caseErrors,
        path = cases, headers = headers,
        request = RequestBody.Json(
            ReportEvidenceUploadWire.serializer().descriptor,
            listOf(PublicApiDtoCodec.encodeReportEvidenceUpload(evidence)),
        ),
    )
    check.privateEvidence(
        PublicApiOperation.READ_PRIVATE_REPORT_EVIDENCE,
        CommunityReportEvidenceMimeType.entries.map { it.wire },
        caseErrors, caseEvidence, headers,
    )
}

private fun restrictedAppealChecks(check: PublicApiCompatibility) {
    val codec = PublicApiDtoCodec
    val key = "11111111-1111-4111-8111-111111111111"
    val authErrors = listOf("401", "409", "422", "500", "503")
    val caseErrors = authErrors + "404"
    val expiryErrors = listOf("401", "500", "503")
    val assertion = mapOf("x-author-account" to Sent.Lengths(1, 128, noWhitespace = true, always = true))
    check.json(
        PublicApiOperation.CREATE_APPEAL_SIGN_IN_CHALLENGE, AuthChallengeAccepted.serializer().descriptor, authErrors,
        request = RequestBody.Json(
            AuthChallengeRequest.serializer().descriptor,
            listOf(
                codec.encodeChallengeRequest(AuthChallengeRequest(AuthChannel.EMAIL, AuthChallengePurpose.SIGN_IN, key, "appeal@example.test")),
                codec.encodeChallengeRequest(AuthChallengeRequest(AuthChannel.PHONE, AuthChallengePurpose.SIGN_IN, key, "13000000000")),
            ),
        ),
    )
    check.json(
        PublicApiOperation.VERIFY_APPEAL_SIGN_IN_CHALLENGE, AppealSignInResult.serializer().descriptor, authErrors,
        request = RequestBody.Json(AuthVerifyRequest.serializer().descriptor, RequestSamples.verifications),
    )
    check.json(
        PublicApiOperation.SIGN_IN_FOR_APPEAL, AppealSignInResult.serializer().descriptor, authErrors,
        request = RequestBody.Json(AuthPasswordLoginRequest.serializer().descriptor, RequestSamples.passwordSignIns),
    )
    check.json(PublicApiOperation.READ_OWN_APPEAL_SESSION, CommunityAppealSession.serializer().descriptor, expiryErrors)
    check.json(
        PublicApiOperation.SIGN_OUT_APPEAL_SESSION, null, expiryErrors,
        emptyResponses = listOf("204"),
    )
    check.json(
        PublicApiOperation.APPEAL_REPORTING_DECISION, CommunityReportingDecision.serializer().descriptor, caseErrors,
        path = mapOf("decisionId" to Sent.Identifier("report-decision-")),
        headers = assertion,
        request = RequestBody.Json(
            CommunityReportAppealRequest.serializer().descriptor,
            listOf("a", "a".repeat(10_000)).map {
                codec.encodeCommunityReportAppeal(CommunityReportAppealRequest(it, key))
            },
        ),
    )
}


private fun a5ReadingChecks(check: PublicApiCompatibility) {
    val community = listOf("401", "403", "404", "409", "422", "503")
    val editorial = listOf("400", "401", "403", "404", "500", "503")
    val id = Sent.Lengths(1, 128, noWhitespace = true, always = true)
    val dateEntry = Sent.Strings(listOf("early-1", "a".repeat(64)), always = true)
    val page = mapOf(
        "page" to Sent.Integers(1, MAX_SAFE, always = true),
        "pageSize" to Sent.Integers(1, 50, always = true),
    )
    check.json(PublicApiOperation.READ_TIMELINE, Timeline.serializer().descriptor, community)
    check.json(
        PublicApiOperation.READ_TIMELINE_MANIFEST, TimelineManifest.serializer().descriptor, community - "409",
        headers = mapOf("if-none-match" to Sent.Strings(listOf("\"tag\""), always = false)),
        emptyResponses = listOf("304"),
    )
    check.json(
        PublicApiOperation.READ_TIMELINE_PART, Timeline.serializer().descriptor, community - "409",
        path = mapOf("partId" to Sent.Strings(listOf("0".repeat(32), "f".repeat(32)), always = true)),
    )
    check.json(PublicApiOperation.READ_TIMELINE_POST_COUNTS, TimelinePostCounts.serializer().descriptor, community)
    check.json(
        PublicApiOperation.READ_TIMELINE_ENTRY_POSTS, WorkPage.serializer().descriptor, community,
        path = mapOf("entryId" to dateEntry),
        query = page + ("page" to Sent.Integers(1, 10_000, always = true)),
    )
    check.json(
        PublicApiOperation.READ_CONTENT_TIMELINE_ENTRY, ContentTimelineEntry.serializer().descriptor, community,
        path = mapOf("type" to Sent.Strings(listOf("catalog", "work"), always = true), "id" to id),
    )
    check.json(
        PublicApiOperation.GET_CATALOG_MEDIA_ZOOM_BLOCKS, CatalogZoomBlocksWire.serializer().descriptor, editorial,
        path = mapOf("catalogId" to id, "mediaId" to id),
    )
    check.json(
        PublicApiOperation.LIST_PUBLISHED_ARTICLES, ArticlePage.serializer().descriptor, editorial,
        query = page + ("presentation" to Sent.Strings(listOf("news", "academic"))),
    )
    check.json(
        PublicApiOperation.READ_PUBLISHED_ARTICLE, PublishedArticleDetail.serializer().descriptor, editorial,
        path = mapOf("articleId" to Sent.Identifier("article-")),
    )
    check.json(
        PublicApiOperation.LIST_PUBLISHED_ARTICLE_COLLECTIONS, ArticleCollectionPage.serializer().descriptor, editorial,
        query = page,
    )
    check.json(
        PublicApiOperation.READ_PUBLISHED_ARTICLE_COLLECTION, PublishedArticleCollectionDetail.serializer().descriptor, editorial,
        path = mapOf("collectionId" to Sent.Identifier("collection-")),
    )
    check.a5EditorialBody()
}

private fun articleAuthoringChecks(check: PublicApiCompatibility) {
    val errors = listOf("401", "404", "409", "422", "503")
    val headers = mapOf("x-author-account" to Sent.Lengths(1, 128, noWhitespace = true, always = true))
    val path = mapOf("articleId" to Sent.Identifier("article-"))
    val page = mapOf(
        "cursor" to Sent.Lengths(1, 512, noWhitespace = false, always = false),
        "pageSize" to Sent.Integers(20, 20, always = true),
    )
    val requestId = "11111111-1111-4111-8111-111111111111"
    val draft = ArticleDraft.serializer().descriptor
    val blank = CreateArticleDraftCommand(requestId, "", null, blankArticleBody)
    val rich = CreateArticleDraftCommand(requestId, "𠀀".repeat(120), "mine", richArticleBody)
    check.json(PublicApiOperation.LIST_OWNED_ARTICLE_DRAFTS, ArticleDraftPage.serializer().descriptor,
        errors, query = page, headers = headers)
    check.json(PublicApiOperation.LIST_OWN_READY_ARTICLE_MEDIA, ArticleOwnMediaPage.serializer().descriptor,
        errors, query = page, headers = headers)
    check.json(PublicApiOperation.READ_OWNED_ARTICLE_DRAFT, draft, errors, path = path, headers = headers)
    check.json(PublicApiOperation.CREATE_OWNED_ARTICLE_DRAFT, draft, errors, headers = headers,
        request = RequestBody.Json(CreateArticleDraftCommand.serializer().descriptor, listOf(blank, rich).map {
            Json.encodeToString(CreateArticleDraftCommand.serializer(), it)
        }))
    check.json(PublicApiOperation.SAVE_OWNED_ARTICLE_DRAFT, draft, errors, path = path, headers = headers,
        request = RequestBody.Json(UpdateArticleDraftCommand.serializer().descriptor, listOf(blank, rich).map {
            Json.encodeToString(UpdateArticleDraftCommand.serializer(),
                UpdateArticleDraftCommand(requestId, 1, it.title, it.coverRefId, it.document))
        }))
    check.json(PublicApiOperation.DELETE_OWNED_ARTICLE_DRAFT, ArticleDraftDeletionResult.serializer().descriptor,
        errors, path = path, headers = headers,
        request = RequestBody.Json(DeleteArticleDraftCommand.serializer().descriptor,
            listOf(Json.encodeToString(DeleteArticleDraftCommand.serializer(), DeleteArticleDraftCommand(requestId, 1)))))
    val candidate = RequestBody.Json(ArticleCandidateCommand.serializer().descriptor,
        listOf(1, Int.MAX_VALUE).map { version ->
            Json.encodeToString(ArticleCandidateCommand.serializer(), ArticleCandidateCommand(requestId, version, "a".repeat(64)))
        })
    for ((operation, result) in listOf(
        PublicApiOperation.VALIDATE_OWNED_ARTICLE_CANDIDATE to ArticleValidationResult.serializer().descriptor,
        PublicApiOperation.PREVIEW_OWNED_ARTICLE_CANDIDATE to ArticlePreview.serializer().descriptor,
        PublicApiOperation.PUBLISH_OWNED_ARTICLE_CANDIDATE to ArticlePublicationResult.serializer().descriptor,
        PublicApiOperation.WITHDRAW_OWNED_ARTICLE to draft,
    )) check.json(operation, result, errors, path = path, headers = headers, request = candidate)
}

private fun publishingChecks(check: PublicApiCompatibility) {
    val errors = listOf("401", "403", "404", "409", "422", "503")
    val asserted = mapOf("x-author-account" to Sent.Identifier("user-"))
    val draft = mapOf("draftId" to Sent.Identifier("work-draft-"))
    val session = mapOf("sessionId" to Sent.Identifier("publishing-session-"))
    val draftId = "work-draft-" + "a".repeat(32)
    val sessionId = "publishing-session-" + "b".repeat(32)
    val requestId = "11111111-1111-4111-8111-111111111111"
    val content = PublishingContent(
        "墨", "合成作品", WorkAuthorship(WorkAuthorshipKind.ORIGINAL),
        PublishingVisibility.PUBLIC, emptyList(), null, null,
    )
    val codec = PublicApiDtoCodec

    check.json(PublicApiOperation.READ_PUBLISHING_LIMITS, PublishingLimits.serializer().descriptor, errors)
    check.json(
        PublicApiOperation.LIST_PUBLISHING_DRAFTS, PublishingDraftPage.serializer().descriptor, errors,
        query = mapOf("page" to Sent.Integers(1, 10_000, always = true), "pageSize" to Sent.Integers(1, 50, always = true)),
    )
    check.json(PublicApiOperation.READ_PUBLISHING_DRAFT, PublishingDraft.serializer().descriptor, errors, path = draft)
    check.json(
        PublicApiOperation.CREATE_PUBLISHING_DRAFT, PublishingDraft.serializer().descriptor, errors, headers = asserted,
        request = RequestBody.Json(NewPublishingDraft.serializer().descriptor, listOf(
            codec.encodeNewPublishingDraft(NewPublishingDraft(requestId, content, PublishingDeviceClass.PHONE)),
        )),
    )
    check.json(
        PublicApiOperation.DELETE_PUBLISHING_DRAFT, PublishingDraftDeletion.serializer().descriptor, errors,
        path = draft, headers = asserted, request = RequestBody.Json(
            DeletePublishingDraft.serializer().descriptor,
            listOf(codec.encodeDeletePublishingDraft(DeletePublishingDraft(requestId, 1L))),
        ),
    )
    val work = mapOf("workId" to Sent.Identifier("work-"))
    check.json(
        PublicApiOperation.READ_PUBLISHING_DRAFT_HISTORY, PublishingSnapshotPage.serializer().descriptor, errors,
        path = draft, query = mapOf("page" to Sent.Integers(1, 10_000, always = true), "pageSize" to Sent.Integers(1, 50, always = true)),
    )
    check.json(
        PublicApiOperation.RESOLVE_PUBLISHING_CONFLICT, PublishingDraft.serializer().descriptor, errors,
        path = draft, headers = asserted, request = RequestBody.Json(
            ResolvePublishingConflict.serializer().descriptor, PublishingConflictChoice.entries.map {
                codec.encodeResolvePublishingConflict(ResolvePublishingConflict(draftId, it, requestId))
            },
        ),
    )
    check.json(
        PublicApiOperation.RESTORE_PUBLISHING_SNAPSHOT, PublishingDraft.serializer().descriptor, errors,
        path = draft, headers = asserted, request = RequestBody.Json(
            RestorePublishingSnapshot.serializer().descriptor,
            listOf(codec.encodeRestorePublishingSnapshot(RestorePublishingSnapshot("work-snapshot-" + "c".repeat(32), requestId))),
        ),
    )
    check.json(
        PublicApiOperation.SAVE_PUBLISHING_DRAFT, PublishingDraftSaveResult.serializer().descriptor, errors,
        path = draft, headers = asserted, request = RequestBody.Json(
            SavePublishingDraft.serializer().descriptor,
            listOf(codec.encodeSavePublishingDraft(SavePublishingDraft(1, content, PublishingDeviceClass.PHONE))),
        ),
    )
    check.json(
        PublicApiOperation.OPEN_WORK_EDIT_DRAFT, PublishingOpenedEditDraft.serializer().descriptor, errors,
        path = work, headers = asserted, request = RequestBody.Json(
            OpenWorkEditDraft.serializer().descriptor, listOf(null, PublishingDeviceClass.PHONE).map {
                codec.encodeOpenWorkEditDraft(OpenWorkEditDraft(requestId, it))
            },
        ),
    )
    check.json(PublicApiOperation.READ_EDITABLE_WORK, EditablePublishedWork.serializer().descriptor, errors, path = work)
    check.json(
        PublicApiOperation.SET_WORK_TIMELINE_ENTRY, WorkTimelineEntryUpdate.serializer().descriptor, errors,
        path = work, headers = asserted, request = RequestBody.Json(
            SetWorkTimelineEntry.serializer().descriptor,
            listOf(null, "east-han").map { codec.encodeSetWorkTimelineEntry(SetWorkTimelineEntry(it, requestId)) },
        ),
    )
    check.json(
        PublicApiOperation.SET_WORK_VISIBILITY, WorkVisibilityUpdate.serializer().descriptor, errors,
        path = work, headers = asserted, request = RequestBody.Json(
            SetWorkVisibility.serializer().descriptor, listOf(PublishingVisibility.PUBLIC, PublishingVisibility.SELF).map {
                codec.encodeSetWorkVisibility(SetWorkVisibility(it, requestId))
            },
        ),
    )
    check.json(
        PublicApiOperation.DELETE_OWN_WORK_PERMANENTLY, DiscussionDeleted.serializer().descriptor, errors,
        path = work, headers = asserted, request = RequestBody.Json(
            DiscussionDeleteRequest.serializer().descriptor, listOf(codec.encodeDiscussionDelete(requestId)),
        ),
    )
    check.json(
        PublicApiOperation.SAVE_PUBLISHING_DRAFT_NOW, PublishingDraftSaveResult.serializer().descriptor, errors,
        path = draft, headers = asserted, request = RequestBody.Json(
            SavePublishingDraft.serializer().descriptor,
            listOf(codec.encodeSavePublishingDraft(SavePublishingDraft(1L, content, PublishingDeviceClass.PHONE))),
        ),
    )
    for ((op, holder) in listOf(
        PublicApiOperation.CHECK_PUBLISHING_DRAFT_READINESS to draft,
        PublicApiOperation.CHECK_PUBLISHING_SESSION_READINESS to session,
    )) {
        check.json(
            op, PublishingReadiness.serializer().descriptor, errors,
            path = holder, headers = asserted, request = RequestBody.Json(
                PublishingReadinessCommand.serializer().descriptor,
                listOf(codec.encodePublishingReadiness(PublishingReadinessCommand(content))),
            ),
        )
    }
    check.json(
        PublicApiOperation.CREATE_PUBLISHING_SESSION, PublishingSession.serializer().descriptor, errors, headers = asserted,
        request = RequestBody.Json(
            CreatePublishingSession.serializer().descriptor,
            listOf(codec.encodeCreatePublishingSession(CreatePublishingSession(requestId, null))),
        ),
    )
    check.json(
        PublicApiOperation.RENEW_PUBLISHING_SESSION, PublishingSession.serializer().descriptor, errors,
        path = session, headers = asserted,
        request = RequestBody.Json(EmptyPublishingHeartbeat.serializer().descriptor, listOf("{}")),
    )
    check.json(
        PublicApiOperation.DISCARD_PUBLISHING_SESSION, DiscardedPublishingSession.serializer().descriptor, errors,
        path = session, headers = asserted, request = RequestBody.Json(
            DiscardPublishingSession.serializer().descriptor,
            listOf(codec.encodeDiscardPublishingSession(DiscardPublishingSession(requestId))),
        ),
    )
    check.json(
        PublicApiOperation.SUBMIT_WORK, null, errors, headers = asserted,
        request = RequestBody.Json(
            PublishingSubmissionCommand.serializer().descriptor,
            listOf(PublishingHolder(draftId = draftId), PublishingHolder(sessionId = sessionId)).map { holder ->
                codec.encodePublishingSubmission(PublishingSubmissionCommand(requestId, holder, null, content))
            },
        ),
        variants = mapOf(
            "confirmed" to WorkSubmissionReceipt.serializer().descriptor,
            "not_ready" to PublishingNotReady.serializer().descriptor,
        ),
        variantDiscriminator = "state",
    )
    check.json(
        PublicApiOperation.READ_WORK_SUBMISSION_RECEIPT, WorkSubmissionReceipt.serializer().descriptor, errors,
        path = mapOf("requestId" to Sent.Strings(listOf(requestId), always = true)),
    )
    val itemPath = mapOf("itemId" to Sent.Identifier("media-item-"))
    val register = RegisterStandardImage(
        requestId, PublishingHolder(sessionId = sessionId), 3, StandardStillType.JPEG, StandardStillOutcome.OPTIMIZED,
    )
    check.json(
        PublicApiOperation.REGISTER_MEDIA_ITEM, PublishingMediaItem.serializer().descriptor, errors, headers = asserted,
        request = RequestBody.Json(WireRegisterStandard.serializer().descriptor, listOf(
            codec.encodeRegisterStandardImage(register),
            codec.encodeRegisterStandardImage(register.copy(fromClipboard = true)),
            *OriginalStillType.entries.map { type ->
                codec.encodeRegisterOriginalImage(RegisterOriginalImage(
                    requestId, PublishingHolder(sessionId = sessionId), 3, type, fromClipboard = true,
                ))
            }.toTypedArray(),
            codec.encodeRegisterStandardImage(register.copy(
                holder = PublishingHolder(draftId = draftId), contentType = StandardStillType.PNG,
                standardOutcome = StandardStillOutcome.RETAINED,
            )),
            codec.encodeRegisterStandardImage(register.copy(
                purpose = PublishingMediaPurpose.COMMENT, contentType = StandardStillType.WEBP,
            )),
            codec.encodeRegisterStandardImage(register.copy(purpose = PublishingMediaPurpose.FEEDBACK)),
        )),
    )
    check.json(PublicApiOperation.READ_MEDIA_ITEM, PublishingMediaItem.serializer().descriptor, errors, path = itemPath)
    check.json(PublicApiOperation.READ_MEDIA_ITEM_PROGRESS, PublishingMediaProgress.serializer().descriptor, errors, path = itemPath)
    val requestIdentity = RequestBody.Json(
        DiscardPublishingSession.serializer().descriptor, listOf(codec.encodeDiscardPublishingSession(DiscardPublishingSession(requestId))),
    )
    check.json(
        PublicApiOperation.CANCEL_MEDIA_ITEM, PublishingMediaItem.serializer().descriptor, errors,
        path = itemPath, headers = asserted, request = requestIdentity,
    )
    check.json(
        PublicApiOperation.RESET_MEDIA_COMPONENT, PublishingMediaItem.serializer().descriptor, errors,
        path = itemPath + ("role" to Sent.Strings(listOf("still", "motion", "package"), always = true)),
        headers = asserted, request = RequestBody.Json(
            ResetPublishingComponent.serializer().descriptor,
            listOf(codec.encodeResetPublishingComponent(ResetPublishingComponent(requestId, requestId))),
        ),
    )
    check.json(
        PublicApiOperation.RETRY_MEDIA_ITEM_PROCESSING, PublishingMediaProgress.serializer().descriptor, errors,
        path = itemPath, headers = asserted, request = requestIdentity,
    )
    val uploadPath = mapOf("componentId" to Sent.Identifier("media-component-"))
    val directVariants = mapOf(
        "open" to PublishingDirectStatus.Open.serializer().descriptor,
        "finalizing" to PublishingDirectStatus.Finalizing.serializer().descriptor,
        "committed" to PublishingDirectStatus.Committed.serializer().descriptor,
    )
    check.json(
        PublicApiOperation.GET_PUBLISHING_DIRECT_CAPABILITIES, PublishingDirectCapabilities.serializer().descriptor,
        listOf("401"),
    )
    check.json(
        PublicApiOperation.START_PUBLISHING_DIRECT_UPLOAD, null, listOf("401", "404", "409", "422", "503"),
        path = uploadPath, headers = asserted, request = RequestBody.Json(
            StartPublishingDirectUpload.serializer().descriptor,
            listOf(
                StartPublishingDirectUpload(requestId, 1L, "a".repeat(64)),
                StartPublishingDirectUpload(requestId, 8_408_043L, "a".repeat(64), PUBLISHING_DIRECT_SMALL_PART_BYTES),
                StartPublishingDirectUpload(requestId, PUBLISHING_DIRECT_MAX_BYTES, "a".repeat(64)),
            ).map(codec::encodeStartPublishingDirectUpload),
        ),
        variants = directVariants, variantDiscriminator = "status",
    )
    check.json(
        PublicApiOperation.SIGN_PUBLISHING_DIRECT_PART, PublishingSignedPart.serializer().descriptor,
        listOf("401", "404", "409", "422", "503"), path = uploadPath, headers = asserted,
        request = RequestBody.Json(
            SignPublishingDirectPart.serializer().descriptor,
            listOf(1, PUBLISHING_DIRECT_MAX_PARTS).map { part ->
                codec.encodeSignPublishingDirectPart(SignPublishingDirectPart(requestId, part))
            },
        ),
    )
    check.json(
        PublicApiOperation.COMPLETE_PUBLISHING_DIRECT_UPLOAD, null, listOf("401", "404", "409", "422", "503"),
        path = uploadPath, headers = asserted, request = RequestBody.Json(
            CompletePublishingDirectUpload.serializer().descriptor,
            listOf(codec.encodeCompletePublishingDirectUpload(CompletePublishingDirectUpload(requestId))),
        ),
        variants = directVariants, variantDiscriminator = "status",
    )
    check.json(
        PublicApiOperation.UPLOAD_MEDIA_COMPONENT, PublishingUploadReceipt.serializer().descriptor, errors + "413",
        path = mapOf("componentId" to Sent.Identifier("media-component-")),
        headers = asserted + mapOf(
            "x-upload-attempt" to Sent.Strings(listOf(requestId), always = true),
            "content-length" to Sent.Integers(1, 9_007_199_254_740_991, always = true),
        ),
        request = RequestBody.Raw("application/octet-stream"),
    )
}

@kotlinx.serialization.Serializable
private class EmptyPublishingHeartbeat

private fun compatibilityReport(document: JsonObject): List<String> = compatibilityChecks(document).unmodeled.sorted()

@OptIn(ExperimentalSerializationApi::class)
private class PublicApiCompatibility(private val document: JsonObject) {
    val unmodeled = mutableSetOf<String>()
    val checked = mutableSetOf<PublicApiOperation>()

    private fun operation(op: PublicApiOperation): Pair<JsonObject, JsonObject> {
        val label = "${op.method} ${op.pathTemplate}"
        val pathItem = document.objectAt("paths")[op.pathTemplate]?.jsonObject ?: throw ContractBreak("$label is missing")
        val operation = pathItem[op.method.lowercase()]?.jsonObject ?: throw ContractBreak("$label is missing")
        compatible(operation.text("operationId") == op.operationId, "$label: operation id is no longer ${op.operationId}")
        checked += op
        return pathItem to operation
    }

    fun json(
        op: PublicApiOperation,
        success: SerialDescriptor?,
        errors: List<String>,
        query: Map<String, Sent> = emptyMap(),
        path: Map<String, Sent> = emptyMap(),
        body: SerialDescriptor? = null,
        headers: Map<String, Sent> = emptyMap(),
        request: RequestBody? = null,
        variants: Map<String, SerialDescriptor>? = null,
        emptyResponses: List<String> = emptyList(),
        variantDiscriminator: String = "outcome",
        alternate: SerialDescriptor? = null,
    ) {
        val label = "${op.method} ${op.pathTemplate}"
        val (pathItem, operation) = operation(op)
        checkSecurity(op, operation, label)
        checkRequest(pathItem, operation, label, query, path, body, headers, request)
        if (op.pathTemplate.startsWith("/v1/community/article-authoring")) {
            compatible(op.security == SessionSecurity.REQUIRED && op.acceptsAuthorAssertion &&
                operation["security"]?.jsonArray?.singleOrNull()?.jsonObject?.keys == setOf("session") &&
                parameters(pathItem, operation)["header" to "x-author-account"]?.flag("required") == true,
                "$label: authoring must require both session and author assertion")
        }

        val responses = operation.objectAt("responses")
        for (status in emptyResponses) {
            val published = responses[status]?.jsonObject?.let(::resolveObject)
                ?: throw ContractBreak("$label response $status is missing")
            compatible(
                published["content"]?.jsonObject.orEmpty().isEmpty(),
                "$label response $status: expected no response body",
            )
        }
        val successful = op.successStatuses.map(Int::toString)
        for (status in successful) {
            compatible(responses[status] is JsonObject, "$label response $status is missing")
        }
        val responseTypes = successful.mapNotNull { status -> success?.let { status to it } } +
            errors.map { it to ApiErrorResponse.serializer().descriptor }
        for ((status, descriptor) in responseTypes) {
            val target = "$label response $status"
            val response = responses[status]?.jsonObject ?: throw ContractBreak("$target is missing")
            val shape = resolveObject(response).objectAt("content").objectAt("application/json")["schema"]
                ?.jsonObject ?: throw ContractBreak("$target: response schema is missing")
            if (alternate != null && status in successful) {
                // These GETs return a distinct, opt-in view. Check both schemas,
                // including the default response used by installed clients.
                val views = shape["anyOf"]?.jsonArray ?: throw ContractBreak("$target: missing view choices")
                compatible(views.size == 2, "$target: unexpected view choices")
                for (view in listOf(descriptor, alternate)) {
                    val name = view.serialName.substringAfterLast('.')
                    val branch = views.singleOrNull { it.jsonObject.text("\$ref") == "#/components/schemas/$name" }
                        ?: throw ContractBreak("$target: missing $name")
                    checkResponse(view, branch.jsonObject, if (view === descriptor) target else "$target $name")
                }
            } else checkResponse(descriptor, shape, target)
        }
        if (variants != null) {
            for (status in successful) {
                val target = "$label response $status"
                val shape = resolveObject(responses.getValue(status).jsonObject)
                    .objectAt("content").objectAt("application/json")["schema"]
                    ?.jsonObject ?: throw ContractBreak("$target: response schema is missing")
                checkVariants(variants, shape, target, variantDiscriminator)
            }
        }
    }

    fun privateEvidence(
        op: PublicApiOperation,
        mediaTypes: List<String>,
        errors: List<String>,
        path: Map<String, Sent>,
        headers: Map<String, Sent>,
    ) {
        val label = "${op.method} ${op.pathTemplate}"
        val (pathItem, operation) = operation(op)
        checkSecurity(op, operation, label)
        compatible(
            operation["security"]?.jsonArray?.singleOrNull()?.jsonObject?.keys == setOf("session"),
            "$label: evidence must require the session",
        )
        checkRequest(pathItem, operation, label, emptyMap(), path, null, headers, null)
        compatible(parameters(pathItem, operation).keys.none { it.first == "query" }, "$label: unexpected evidence query")

        val responses = operation.objectAt("responses")
        val success = responses[op.successStatus.toString()]?.jsonObject?.let(::resolveObject)
            ?: throw ContractBreak("$label response ${op.successStatus} is missing")
        for (mediaType in mediaTypes) {
            val shape = success.objectAt("content")[mediaType]?.jsonObject?.objectAt("schema")
                ?: throw ContractBreak("$label: missing $mediaType")
            compatible(
                shape.text("type") == "string" && shape.text("format") == "binary",
                "$label: incompatible evidence response",
            )
        }
        for (status in errors) {
            val response = responses[status]?.jsonObject?.let(::resolveObject)
                ?: throw ContractBreak("$label response $status is missing")
            val shape = response.objectAt("content").objectAt("application/json").objectAt("schema")
            checkResponse(ApiErrorResponse.serializer().descriptor, shape, "$label response $status")
        }
    }

    fun discussionMedia(op: PublicApiOperation, path: Map<String, Sent>, headers: Map<String, Sent>) {
        val label = "${op.method} ${op.pathTemplate}"
        val (pathItem, operation) = operation(op)
        checkSecurity(op, operation, label)
        checkRequest(pathItem, operation, label, emptyMap(), path, null, headers, null)
        val responses = operation.objectAt("responses")
        for (status in op.successStatuses) {
            val result = responses[status.toString()]?.jsonObject?.let(::resolveObject)
                ?: throw ContractBreak("$label response $status is missing")
            if (op.method == "HEAD") {
                compatible(result["content"]?.jsonObject.orEmpty().isEmpty(), "$label response $status must have no body")
            } else {
                compatible(result.objectAt("content").containsKey("image/webp"), "$label response $status has no WebP body")
            }
            if (status == 206) {
                compatible(result.objectAt("headers").containsKey("Content-Range"), "$label partial response has no Content-Range")
            }
        }
        check(listOf("401", "403", "404", "416", "422", "503").all(responses::containsKey))
    }

    /**
     * An outcome-discriminated answer: each published variant the client
     * models matches its DTO; an unmodeled variant is reported (the client
     * reads it as UNKNOWN); a modeled variant that is no longer published breaks.
     */
    fun eventStream(op: PublicApiOperation, errors: List<String>, headers: Map<String, Sent>) {
        val label = "${op.method} ${op.pathTemplate}"
        val (pathItem, operation) = operation(op)
        checkSecurity(op, operation, label)
        compatible(
            operation["security"]?.jsonArray?.singleOrNull()?.jsonObject?.keys == setOf("session"),
            "$label: stream must require the session",
        )
        checkRequest(pathItem, operation, label, emptyMap(), emptyMap(), null, headers, null)
        compatible(
            parameters(pathItem, operation).keys.none { it.first == "query" },
            "$label: unexpected stream query",
        )
        val responses = operation.objectAt("responses")
        val success = responses[op.successStatus.toString()]?.jsonObject?.let(::resolveObject)
            ?: throw ContractBreak("$label response ${op.successStatus} is missing")
        val stream = success.objectAt("content")["text/event-stream"]?.jsonObject
            ?: throw ContractBreak("$label: missing text/event-stream")
        compatible(stream.objectAt("schema").text("type") == "string", "$label: incompatible event stream")
        for (status in errors) {
            val response = responses[status]?.jsonObject?.let(::resolveObject)
                ?: throw ContractBreak("$label response $status is missing")
            val shape = response.objectAt("content").objectAt("application/json").objectAt("schema")
            checkResponse(ApiErrorResponse.serializer().descriptor, shape, "$label response $status")
        }
    }


    private fun checkVariants(variants: Map<String, SerialDescriptor>, schema: JsonObject, at: String, discriminator: String) {
        var root = schema
        while (root.text("\$ref") != null && root.size == 1) root = reference(root.text("\$ref")!!)
        val choices = (root["oneOf"] ?: root["anyOf"])?.jsonArray?.map { resolveObject(it.jsonObject) }
            ?: throw ContractBreak("$at: no longer a union of outcomes")
        val published = mutableSetOf<String>()
        for (choice in choices) {
            val outcome = (choice["properties"] as? JsonObject)?.get(discriminator)?.jsonObject
            val tag = outcome?.get("const")?.jsonPrimitive?.contentOrNull
                ?: outcome?.get("enum")?.jsonArray?.singleOrNull()?.jsonPrimitive?.contentOrNull
                ?: throw ContractBreak("$at: a variant has no outcome value")
            compatible(discriminator in choice["required"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }, "$at: outcome is no longer required")
            published += tag
            val descriptor = variants[tag]
            if (descriptor == null) {
                unmodeled += "$at: unmodeled response variant $tag"
            } else {
                checkResponse(descriptor, choice, "$at[$discriminator=$tag]")
                // The discriminator chose the variant; the DTO need not repeat it.
                unmodeled -= "$at[$discriminator=$tag].$discriminator: unmodeled response property"
            }
        }
        for (tag in variants.keys - published) throw ContractBreak("$at: response variant $tag is missing")
    }

    /** The client sends a credential exactly where the operation declares the session scheme. */
    private fun checkSecurity(op: PublicApiOperation, operation: JsonObject, label: String) {
        val requirements = (operation["security"] ?: document["security"])?.jsonArray.orEmpty().map { it.jsonObject.keys }
        val anonymous = requirements.isEmpty() || requirements.any { it.isEmpty() }
        val session = requirements.any { it == setOf("session") }
        if (op.security != SessionSecurity.REQUIRED) compatible(anonymous, "$label now requires authentication")
        if (op.security != SessionSecurity.NONE) {
            compatible(session, "$label no longer declares session security")
            val scheme = document.objectAt("components").objectAt("securitySchemes")["session"] as? JsonObject
            compatible(
                scheme?.text("type") == "http" && scheme.text("scheme").equals("bearer", ignoreCase = true),
                "$label: the session scheme is no longer HTTP Bearer",
            )
        }
    }

    /** Image reads: path parameters the client forwards, mapped statuses and content types. */
    fun image(op: PublicApiOperation, contentType: String, errors: List<String>, path: Map<String, Regex?>) {
        val label = "${op.method} ${op.pathTemplate}"
        val (pathItem, operation) = operation(op)
        checkSecurity(op, operation, label)
        val parameters = parameters(pathItem, operation)
        for ((key, parameter) in parameters) {
            if (parameter.flag("required") && !(key.first == "path" && key.second in path)) {
                throw ContractBreak("$label: unsent requirement ${key.first} ${key.second}")
            }
        }
        for ((name, published) in path) {
            val parameter = parameters["path" to name] ?: throw ContractBreak("$label request path $name is missing")
            val schema = parameter["schema"]?.jsonObject ?: throw ContractBreak("$label request path $name: schema is missing")
            if (published != null) {
                val samples = when (name) {
                    "itemId" -> listOf("media-item-" + "0".repeat(32))
                    "variant" -> listOf("thumb", "display", "full", "cover", "viewer")
                    "rendition" -> listOf("avatar-128", "avatar-512", "background-960", "background-1600")
                    else -> listOf("base", "a".repeat(32))
                }
                for (value in samples) {
                    check(published.matches(value))
                    compatible(branches(schema).any { acceptsString(it, value) }, "$label request path $name: client value $value is no longer accepted")
                }
            } else {
                compatible(branches(schema).any { acceptsString(it, "x") }, "$label request path $name: client values are no longer accepted")
            }
        }
        val responses = operation.objectAt("responses")
        val ok = responses["200"]?.jsonObject?.let(::resolveObject) ?: throw ContractBreak("$label response 200 is missing")
        compatible(ok["content"]?.jsonObject?.containsKey(contentType) == true, "$label response 200: no $contentType content")
        for (status in errors) {
            val response = responses[status]?.jsonObject ?: throw ContractBreak("$label response $status is missing")
            val shape = resolveObject(response).objectAt("content").objectAt("application/json")["schema"]
                ?.jsonObject ?: throw ContractBreak("$label response $status: response schema is missing")
            checkResponse(ApiErrorResponse.serializer().descriptor, shape, "$label response $status")
        }
    }

    private fun parameters(pathItem: JsonObject, operation: JsonObject): Map<Pair<String?, String?>, JsonObject> =
        listOf(pathItem, operation).flatMap {
            it["parameters"]?.jsonArray.orEmpty().map { item -> resolveObject(item.jsonObject) }
        }.associateBy { it.text("in") to it.text("name") }

    private fun checkRequest(
        pathItem: JsonObject,
        operation: JsonObject,
        label: String,
        query: Map<String, Sent>,
        path: Map<String, Sent>,
        body: SerialDescriptor?,
        headers: Map<String, Sent>,
        request: RequestBody?,
    ) {
        val requestBody = operation["requestBody"]?.jsonObject?.let(::resolveObject)
        val content = requestBody?.get("content") as? JsonObject
        when {
            body != null -> {
                val schema = content?.get("application/json")?.jsonObject?.get("schema")
                    ?.jsonObject ?: throw ContractBreak("$label request body is missing")
                checkRequestBody(body, schema, "$label request body")
            }
            request is RequestBody.Json -> {
                val schema = content?.get("application/json")?.jsonObject?.get("schema")
                    ?.jsonObject ?: throw ContractBreak("$label request body is missing")
                checkJsonRequests(request, schema, requestBody.text("description"), "$label request body")
            }
            request is RequestBody.Raw ->
                compatible(content?.containsKey(request.contentType) == true, "$label: no ${request.contentType} request content")
            else -> compatible(requestBody?.flag("required") != true, "$label now requires a request body")
        }

        val parameters = parameters(pathItem, operation)
        val sends = query.mapKeys { "query" to it.key } + path.mapKeys { "path" to it.key } +
            headers.mapKeys { "header" to it.key }
        for ((key, parameter) in parameters) {
            if (parameter.flag("required") && key !in sends) {
                throw ContractBreak("$label: unsent requirement ${key.first} ${key.second}")
            }
        }
        for ((key, sent) in sends) {
            val (location, name) = key
            val at = "$label request $location $name"
            val parameter = parameters[key] ?: throw ContractBreak("$at is missing")
            if (!sent.always) compatible(!parameter.flag("required"), "$at is now required")
            if (location == "query") {
                compatible(parameter.text("style") in setOf(null, "form"), "$at: incompatible query serialization")
            }
            val definition = if (sent is Sent.JsonParameter) {
                parameter.objectAt("content").objectAt("application/json").objectAt("schema")
            } else {
                parameter["schema"]?.jsonObject ?: throw ContractBreak("$at: request schema is missing")
            }
            val branches = branches(definition)
            when (sent) {
                is Sent.JsonParameter -> checkJsonRequests(sent.request, definition, null, at)
                is Sent.Strings -> checkStringValues(branches, sent.values, at)
                is Sent.CatalogPage -> compatible(branches.any(::acceptsCatalogPageRange), "$at: maximum length or other restrictions exclude the client page range")
                is Sent.Lengths -> compatible(
                    branches.any { acceptsLengths(it, sent.min, sent.max, sent.noWhitespace) },
                    "$at: the client's ${sent.min} to ${sent.max} characters are no longer accepted",
                )
                is Sent.Integers -> compatible(branches.any { acceptsIntegers(it, sent.min, sent.max) }, "$at: client integers ${sent.min} to ${sent.max} are no longer accepted")
                is Sent.Identifier -> compatible(
                    branches.any { acceptsIdentifier(it, sent.prefix) },
                    "$at: the client's ${sent.prefix}<32 hex digits> identifiers are no longer accepted",
                )
                is Sent.Echo -> compatible(branches.any { possibleTypes(it)?.contains("string") != false && allowedValues(it) == null }, "$at: no longer accepts the value the Backend issued")
            }
        }
    }

    /** The queue request: every field the client sends is accepted and nothing it omits is required. */
    private fun checkRequestBody(type: SerialDescriptor, schema: JsonObject, at: String) {
        for (parts in branches(schema)) {
            compatible(possibleTypes(parts)?.contains("object") != false, "$at: no longer an object")
            val properties = parts.mapNotNull { it["properties"] as? JsonObject }
            val required = parts.flatMap { part -> part["required"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content } }.toSet()
            val names = (0 until type.elementsCount).map(type::getElementName)
            for (name in required) {
                val index = names.indexOf(name)
                compatible(index >= 0 && !type.isElementOptional(index), "$at: requires $name, which the client omits")
            }
            for (name in names) {
                val definitions = properties.mapNotNull { it[name] as? JsonObject }
                compatible(definitions.isNotEmpty(), "$at.$name: no longer accepted")
                val property = definitions.map { branches(it) }.reduce { a, b -> a.flatMap { x -> b.map { y -> x + y } } }
                val ok = when (name) {
                    "after" -> property.any { acceptsIntegers(it, 0, MAX_SAFE) }
                    "pageSize" -> property.any { acceptsIntegers(it, 12, 12) }
                    "passed" -> property.any { arrayAccepts(it, 200) { item -> item.any { acceptsIntegers(it, 1, MAX_SAFE) } } }
                    "queue", "token" -> property.any { possibleTypes(it)?.contains("string") != false && allowedValues(it) == null }
                    "personalization" -> property.any { acceptsString(it, "off") }
                    "interests" -> property.any { interests -> listOf("category", "script", "era").all { key ->
                        val entry = interests.mapNotNull { (it["properties"] as? JsonObject)?.get(key) as? JsonObject }
                        entry.isNotEmpty() && branches(intersect(entry)).any { arrayAccepts(it, 12) { item -> item.any { acceptsLengths(it, 1, 32, noWhitespace = false) } } }
                    } && interests.none { part -> part["required"]?.jsonArray.orEmpty().isNotEmpty() } }
                    else -> throw ContractBreak("$at.$name: unchecked request field")
                }
                compatible(ok, "$at.$name: a value the client sends is no longer accepted")
            }
        }
    }

    /**
     * A JSON body: every DTO field is still published, every sample the client
     * builds validates against the published schema, and each fits the
     * published byte bound.
     */
    private fun checkJsonRequests(request: RequestBody.Json, schema: JsonObject, description: String?, at: String) {
        val published = branches(schema).flatMap { parts -> parts.mapNotNull { it["properties"] as? JsonObject }.flatMap { it.keys } }.toSet()
        for (index in 0 until request.type.elementsCount) {
            val name = request.type.getElementName(index)
            compatible(name in published, "$at.$name: no longer accepted")
        }
        val limit = description?.let { Regex("At most (\\d+) bytes").find(it)?.groupValues?.get(1)?.toInt() }
        check(request.samples.isNotEmpty())
        for (sample in request.samples) {
            compatible(accepts(schema, Json.parseToJsonElement(sample)), "$at: a request the client builds is no longer accepted: $sample")
            if (limit != null) compatible(sample.encodeToByteArray().size <= limit, "$at: a request the client builds exceeds $limit bytes")
        }
    }

    /** A JSON Schema 2020-12 check of [value], for the keywords the published request schemas use. */
    private fun accepts(schema: JsonObject, value: JsonElement, ancestors: Set<String> = emptySet()): Boolean {
        for (key in schema.keys) compatible(key in requestKeywords, "Unsupported request schema keyword $key")
        schema.text("\$ref")?.let { ref ->
            compatible(ref !in ancestors, "Cyclic schema reference in a request")
            if (!accepts(reference(ref), value, ancestors + ref)) return false
        }
        val nested = { part: JsonElement -> accepts(part.jsonObject, value, ancestors) }
        if (schema["allOf"]?.jsonArray?.all(nested) == false) return false
        if (schema["anyOf"]?.jsonArray?.any(nested) == false) return false
        if (schema["oneOf"]?.jsonArray?.let { choices -> choices.count(nested) == 1 } == false) return false
        if (schema["enum"]?.jsonArray?.contains(value) == false) return false
        if (schema["const"]?.let { it == value } == false) return false
        val types = when (val type = schema["type"]) {
            null -> null
            is JsonPrimitive -> setOf(type.content)
            else -> type.jsonArray.map { it.jsonPrimitive.content }.toSet()
        }
        if (types != null && types.none { matchesType(it, value) }) return false
        when {
            value is JsonPrimitive && value.isString -> {
                val length = value.content.codePointCount(0, value.content.length)
                if (length < (schema.number("minLength")?.toInt() ?: 0)) return false
                if (length > (schema.number("maxLength")?.toInt() ?: Int.MAX_VALUE)) return false
                if (schema.text("pattern")?.let { Regex(it).containsMatchIn(value.content) } == false) return false
            }
            value is JsonPrimitive && value != JsonNull && value.booleanOrNull == null -> {
                val number = value.content.toBigDecimal()
                if (schema.number("minimum")?.let { number < it } == true) return false
                if (schema.number("maximum")?.let { number > it } == true) return false
                if (schema.number("exclusiveMinimum")?.let { number <= it } == true) return false
                if (schema.number("exclusiveMaximum")?.let { number >= it } == true) return false
            }
            value is JsonObject -> {
                val properties = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
                if (schema["required"]?.jsonArray.orEmpty().any { it.jsonPrimitive.content !in value }) return false
                val propertyNames = schema["propertyNames"] as? JsonObject
                for ((name, item) in value) {
                    if (propertyNames != null && !accepts(propertyNames, JsonPrimitive(name), ancestors)) return false
                    val definition = properties[name] as? JsonObject
                    val ok = when {
                        definition != null -> accepts(definition, item, ancestors)
                        else -> when (val extra = schema["additionalProperties"]) {
                            null -> true
                            is JsonObject -> accepts(extra, item, ancestors)
                            else -> extra.jsonPrimitive.booleanOrNull != false
                        }
                    }
                    if (!ok) return false
                }
            }
            value is JsonArray -> {
                if (value.size < (schema.number("minItems")?.toInt() ?: 0)) return false
                if (value.size > (schema.number("maxItems")?.toInt() ?: Int.MAX_VALUE)) return false
                val items = schema["items"] as? JsonObject
                if (items != null && value.any { !accepts(items, it, ancestors) }) return false
            }
        }
        return true
    }

    private fun matchesType(type: String, value: JsonElement): Boolean = when (type) {
        "null" -> value == JsonNull
        "object" -> value is JsonObject
        "array" -> value is JsonArray
        "string" -> value is JsonPrimitive && value.isString
        "boolean" -> value is JsonPrimitive && !value.isString && value.booleanOrNull != null
        "number" -> value is JsonPrimitive && !value.isString && value != JsonNull && value.content.toBigDecimalOrNull() != null
        "integer" -> value is JsonPrimitive && !value.isString && value != JsonNull &&
            value.content.toBigDecimalOrNull()?.stripTrailingZeros()?.scale()?.let { it <= 0 } == true
        else -> throw ContractBreak("Unsupported request schema type $type")
    }

    private val requestKeywords = setOf(
        "\$ref", "\$schema", "\$defs", "\$comment", "allOf", "anyOf", "oneOf", "enum", "const", "type",
        "minLength", "maxLength", "pattern", "format", "minimum", "maximum", "exclusiveMinimum", "exclusiveMaximum",
        "properties", "propertyNames", "required", "additionalProperties", "items", "minItems", "maxItems",
        "description", "title", "default", "examples", "deprecated", "readOnly", "writeOnly",
    )

    private fun arrayAccepts(parts: List<JsonObject>, size: Int, item: (List<List<JsonObject>>) -> Boolean): Boolean {
        if (possibleTypes(parts)?.contains("array") == false) return false
        if (parts.any { (it["maxItems"]?.jsonPrimitive?.intOrNull ?: Int.MAX_VALUE) < size }) return false
        if (parts.any { (it["minItems"]?.jsonPrimitive?.intOrNull ?: 0) > 0 }) return false
        val items = parts.mapNotNull { it["items"] as? JsonObject }
        return items.isEmpty() || item(branches(intersect(items)))
    }

    private fun acceptsLengths(parts: List<JsonObject>, min: Int, max: Int, noWhitespace: Boolean): Boolean =
        possibleTypes(parts)?.contains("string") != false && parts.all { part ->
            !hasUnprovenRequestConstraint(part) && allowedValues(listOf(part)) == null &&
                (part["minLength"]?.jsonPrimitive?.intOrNull ?: 0) <= min &&
                (part["maxLength"]?.jsonPrimitive?.intOrNull ?: Int.MAX_VALUE) >= max &&
                part.text("pattern").let { it == null || (noWhitespace && it in setOf("^\\S+$", "\\S+")) }
        }

    private fun acceptsIntegers(parts: List<JsonObject>, min: Long, max: Long): Boolean {
        val types = possibleTypes(parts)
        if (types != null && "integer" !in types && "number" !in types) return false
        return parts.all { part ->
            !hasUnprovenRequestConstraint(part) && allowedValues(listOf(part)) == null &&
                (part.number("minimum") ?: BigDecimal.valueOf(Long.MIN_VALUE)) <= BigDecimal.valueOf(min) &&
                (part.number("maximum") ?: BigDecimal.valueOf(Long.MAX_VALUE)) >= BigDecimal.valueOf(max) &&
                (part.number("exclusiveMinimum")?.let { it < BigDecimal.valueOf(min) } ?: true) &&
                (part.number("exclusiveMaximum")?.let { it > BigDecimal.valueOf(max) } ?: true)
        }
    }

    private fun checkStringValues(branches: List<List<JsonObject>>, values: List<String>, at: String) {
        for (value in values) {
            compatible(branches.any { acceptsString(it, value) }, "$at: client value $value is no longer accepted")
        }
    }

    private fun acceptsString(parts: List<JsonObject>, value: String): Boolean =
        possibleTypes(parts)?.contains("string") != false &&
            parts.all { part ->
                val length = value.length
                val choices = allowedValues(listOf(part))
                !hasUnprovenRequestConstraint(part) &&
                    (choices == null || JsonPrimitive(value) in choices) &&
                    length >= (part["minLength"]?.jsonPrimitive?.intOrNull ?: 0) &&
                    length <= (part["maxLength"]?.jsonPrimitive?.intOrNull ?: Int.MAX_VALUE) &&
                    (part.text("pattern")?.let { Regex(it).containsMatchIn(value) } != false)
            }

    private fun acceptsCatalogPageRange(parts: List<JsonObject>): Boolean =
        possibleTypes(parts)?.contains("string") != false &&
            parts.all { part ->
                // The client sends positive decimal integers through 2^53-1.
                // Accept the published decimal grammar and unrestricted strings.
                !hasUnprovenRequestConstraint(part) &&
                    allowedValues(listOf(part)) == null &&
                    (part["minLength"]?.jsonPrimitive?.intOrNull ?: 0) <= 1 &&
                    (part["maxLength"]?.jsonPrimitive?.intOrNull ?: Int.MAX_VALUE) >= 16 &&
                    part.text("pattern") in setOf(null, "^[1-9]\\d*$", "^[1-9][0-9]*$", "^\\d+$", "^[0-9]+$")
            }

    private fun acceptsIdentifier(parts: List<JsonObject>, prefix: String): Boolean {
        val length = prefix.length + 32
        return possibleTypes(parts)?.contains("string") != false &&
            parts.all { part ->
                // The client sends only identifiers the Web accepts; accept unrestricted
                // non-blank strings and the same identifier grammar.
                !hasUnprovenRequestConstraint(part) &&
                    allowedValues(listOf(part)) == null &&
                    (part["minLength"]?.jsonPrimitive?.intOrNull ?: 0) <= length &&
                    (part["maxLength"]?.jsonPrimitive?.intOrNull ?: Int.MAX_VALUE) >= length &&
                    part.text("pattern") in setOf(null, "^\\S+$", "\\S+", "^$prefix[0-9a-f]{32}$")
            }
    }

    private fun hasUnprovenRequestConstraint(part: JsonObject): Boolean =
        listOf("not", "if", "oneOf").any { it in part }

    /** The canonical document and member unions have dedicated forward-compatible interpreters. */
    fun a5EditorialBody() {
        fun schemaOf(op: PublicApiOperation): JsonObject {
            val (_, operation) = operation(op)
            return resolveObject(resolveObject(operation.objectAt("responses").objectAt("200"))
                .objectAt("content").objectAt("application/json").objectAt("schema"))
        }
        fun shape(schema: JsonObject): JsonObject {
            val parts = branches(schema)
            compatible(parts.size == 1, "A5: expected one structural schema")
            return JsonObject(parts.single().flatMap { it.entries }.associate { it.key to it.value })
        }
        fun choices(schema: JsonObject, member: String): Set<String> =
            branches(schema).mapNotNull { parts ->
                val definitions = parts.mapNotNull { prop -> (prop["properties"] as? JsonObject)?.get(member)?.jsonObject }
                definitions.flatMap { branches(it) }.firstNotNullOfOrNull { discriminator ->
                    allowedValues(discriminator)?.singleOrNull()?.jsonPrimitive?.content
                }
            }.toSet()

        // Without its credits header the Article reads as the first view; this client sends none.
        val answer = schemaOf(PublicApiOperation.READ_PUBLISHED_ARTICLE)
        val article = (answer["anyOf"]?.jsonArray?.first()?.let { resolveObject(it.jsonObject) } ?: answer)
            .objectAt("properties")
        val document = shape(article.objectAt("document")).objectAt("properties")
        compatible(
            branches(document.objectAt("format")).all { allowedValues(it)?.singleOrNull()?.jsonPrimitive?.content == "blocknote" } &&
                branches(document.objectAt("version")).all { allowedValues(it)?.singleOrNull()?.jsonPrimitive?.content == "1" },
            "A5 Article: canonical version changed",
        )
        val blockKinds = choices(shape(document.objectAt("blocks")).objectAt("items"), "type")
        compatible(
            blockKinds.containsAll(setOf("paragraph", "heading", "bulletListItem", "numberedListItem", "quote",
                "divider", "managedImage", "imageGallery", "catalogReference")),
            "A5 Article: a supported canonical block disappeared",
        )
        compatible(
            choices(shape(article.objectAt("resolvedReferences")).objectAt("additionalProperties"), "type")
                .containsAll(setOf("managed", "catalog", "unavailable")),
            "A5 Article: a media resolution disappeared",
        )
        val collection = schemaOf(PublicApiOperation.READ_PUBLISHED_ARTICLE_COLLECTION)
        compatible("members" in collection.getValue("required").jsonArray.map { it.jsonPrimitive.content },
            "A5 Collection: members are no longer required")
        compatible(
            choices(shape(collection.objectAt("properties").objectAt("members")).objectAt("items"), "kind")
                .containsAll(setOf("article", "catalog")),
            "A5 Collection: a supported member kind disappeared",
        )
        unmodeled -= "GET /v1/community/editorial/articles/{articleId} response 200.document: unmodeled response property"
        unmodeled -= "GET /v1/community/editorial/articles/{articleId} response 200.resolvedReferences: unmodeled response property"
        unmodeled -= "GET /v1/community/editorial/collections/{collectionId} response 200.members: unmodeled response property"
    }


    private fun checkResponse(
        type: SerialDescriptor,
        schema: JsonObject,
        at: String,
        canOmit: Boolean = false,
        requiresHttpUrl: Boolean = false,
    ) {
        // Authored documents are kept verbatim. Check every canonical block kind and both
        // reference variants against the response shape, including nested preview/receipt drafts.
        if (type == JsonObject.serializer().descriptor) {
            compatible(at.endsWith(".document") && accepts(schema, blankArticleBody) && accepts(schema, richArticleBody),
                "$at: incompatible authoring document")
            for (parts in branches(schema)) {
                val required = parts.flatMap { part -> part["required"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content } }
                compatible(required.containsAll(blankArticleBody.keys), "$at: missing required document property")
            }
            return
        }
        if (type == JsonArray.serializer().descriptor) {
            compatible(at.endsWith(".path") && accepts(schema, JsonArray(listOf(JsonPrimitive("blocks"), JsonPrimitive(0)))),
                "$at: incompatible article issue path")
            return
        }
        val expected = when (type.kind) {
            StructureKind.CLASS, StructureKind.MAP -> "object"
            StructureKind.LIST -> "array"
            PrimitiveKind.INT, PrimitiveKind.LONG -> "integer"
            PrimitiveKind.DOUBLE, PrimitiveKind.FLOAT -> "number"
            PrimitiveKind.BOOLEAN -> "boolean"
            SerialKind.ENUM, PrimitiveKind.STRING -> "string"
            else -> throw ContractBreak("$at: unsupported DTO type ${type.kind}")
        }
        val all = branches(schema)
        // A property an optional DTO field reads may be absent in one oneOf/anyOf branch
        // when a sibling branch publishes it.
        val siblingNames = all.flatMap { parts -> parts.mapNotNull { it["properties"] as? JsonObject }.flatMap { it.keys } }.toSet()
        for (parts in all) {
            val types = possibleTypes(parts)?.let { found ->
                if (expected == "number") found.map { if (it == "integer") "number" else it }.toSet() else found
            }
            val accepted = if (type.isNullable || canOmit) setOf(expected, "null") else setOf(expected)
            compatible(!types.isNullOrEmpty() && types.all { it in accepted }, "$at: incompatible response type; expected $expected, found $types")
            if (expected !in requireNotNull(types)) continue
            if (requiresHttpUrl) checkHttpUrl(parts, at)
            when (type.kind) {
                StructureKind.CLASS -> checkObject(type, parts, at, siblingNames)
                StructureKind.LIST -> {
                    val items = parts.mapNotNull { it["items"] as? JsonObject }
                    compatible(items.isNotEmpty(), "$at: no item schema")
                    checkResponse(type.getElementDescriptor(0), intersect(items), "$at[]")
                }
                StructureKind.MAP -> {
                    compatible(type.getElementDescriptor(0).kind == PrimitiveKind.STRING, "$at: map needs string keys")
                    val values = parts.mapNotNull { it["additionalProperties"] as? JsonObject }
                    compatible(values.isNotEmpty(), "$at: no map value schema")
                    checkResponse(type.getElementDescriptor(1), intersect(values), "$at{}")
                }
                SerialKind.ENUM -> {
                    val known = (0 until type.elementsCount).map(type::getElementName).toSet() - UNKNOWN_WIRE_VALUE
                    val choices = allowedValues(parts)
                    if (choices == null) unmodeled += "$at: open response enum"
                    else choices.filterIsInstance<JsonPrimitive>()
                        .filter { it.isString && it.content !in known }
                        .forEach { unmodeled += "$at: unmodeled response enum value ${it.content}" }
                }
                PrimitiveKind.INT -> checkIntegerBounds(parts, Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong(), at)
                PrimitiveKind.LONG -> checkIntegerBounds(parts, Long.MIN_VALUE, Long.MAX_VALUE, at)
                else -> Unit
            }
        }
    }

    private fun checkObject(type: SerialDescriptor, parts: List<JsonObject>, at: String, siblingNames: Set<String>) {
        val properties = parts.mapNotNull { it["properties"] as? JsonObject }
        val required = parts.flatMap { part -> part["required"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content } }.toSet()
        val names = (0 until type.elementsCount).map(type::getElementName)
        for ((index, name) in names.withIndex()) {
            val definitions = properties.mapNotNull { it[name] as? JsonObject }
            val property = "$at.$name"
            val optional = type.isElementOptional(index)
            if (definitions.isEmpty() && optional && name in siblingNames) continue
            compatible(definitions.isNotEmpty(), "$property: missing response property")
            compatible(optional || name in required, "$property: DTO requires this property but the published schema does not")
            val requiresHttpUrl = name == "src" && type.serialName.removeSuffix("?") in httpUrlOwners
            checkResponse(type.getElementDescriptor(index), intersect(definitions), property, optional, requiresHttpUrl)
        }
        for (name in properties.flatMap { it.keys }.toSet() - names.toSet()) {
            unmodeled += "$at.$name: unmodeled response property"
        }
    }

    private val httpUrlOwners = setOf(
        CatalogMedia.serializer().descriptor.serialName,
        CatalogRendition.serializer().descriptor.serialName,
        CatalogDetailMedia.serializer().descriptor.serialName,
    )

    private fun checkHttpUrl(parts: List<JsonObject>, at: String) {
        val uri = parts.any { it.text("format") == "uri" }
        val scheme = parts.any {
            it.text("pattern")?.replace("\\/", "/") in setOf("^[Hh][Tt][Tt][Pp][Ss]?://", "^https?://")
        }
        compatible(uri && scheme, "$at: no HTTP(S) URI guarantee")
    }

    private fun checkIntegerBounds(parts: List<JsonObject>, min: Long, max: Long, at: String) {
        val floor = parts.flatMap {
            listOfNotNull(
                it.number("minimum")?.setScale(0, RoundingMode.CEILING),
                it.number("exclusiveMinimum")?.setScale(0, RoundingMode.FLOOR)?.plus(BigDecimal.ONE),
            )
        }.maxOrNull()
        val ceiling = parts.flatMap {
            listOfNotNull(
                it.number("maximum")?.setScale(0, RoundingMode.FLOOR),
                it.number("exclusiveMaximum")?.setScale(0, RoundingMode.CEILING)?.minus(BigDecimal.ONE),
            )
        }.minOrNull()
        val choices = allowedValues(parts)?.filter { it != JsonNull }?.mapNotNull {
            it.jsonPrimitive.content.toBigDecimalOrNull()
        }
        val smallest = listOfNotNull(floor, choices?.minOrNull()).maxOrNull()
        val largest = listOfNotNull(ceiling, choices?.maxOrNull()).minOrNull()
        compatible(
            smallest != null && smallest >= BigDecimal.valueOf(min) && largest != null && largest <= BigDecimal.valueOf(max),
            "$at: response integers are not bounded by the DTO representation",
        )
    }

    private fun possibleTypes(parts: List<JsonObject>): Set<String>? {
        val declared = parts.mapNotNull { it["type"] }.map { constraint ->
            when (constraint) {
                is JsonPrimitive -> setOf(constraint.content)
                is JsonArray -> constraint.map { it.jsonPrimitive.content }.toSet()
                else -> throw ContractBreak("Unsupported OpenAPI type declaration")
            }
        }.reduceOrNull { current, next -> current intersect next }
        val choices = allowedValues(parts)?.map { value ->
            when (value) {
                JsonNull -> "null"
                is JsonObject -> "object"
                is JsonArray -> "array"
                is JsonPrimitive -> if (value.isString) "string"
                    else if (value.booleanOrNull != null) "boolean"
                    else if (value.content.toBigDecimal().stripTrailingZeros().scale() <= 0) "integer"
                    else "number"
            }
        }?.toSet()
        if (declared == null) return choices
        if (choices == null) return declared
        val matching = declared intersect choices
        // JSON Schema's number includes integral constants, such as the publishing rotation enum.
        return if ("number" in declared && "integer" in choices) matching + "integer" else matching
    }

    private fun branches(schema: JsonObject, ancestors: Set<String> = emptySet()): List<List<JsonObject>> {
        var combinations = listOf(listOf(schema))
        fun append(choices: List<List<JsonObject>>) {
            combinations = combinations.flatMap { branch -> choices.map { branch + it } }
        }
        schema.text("\$ref")?.let { ref ->
            compatible(ref !in ancestors, "Cyclic schema reference in the consumed response")
            append(branches(reference(ref), ancestors + ref))
        }
        for (part in schema["allOf"]?.jsonArray.orEmpty()) append(branches(part.jsonObject, ancestors))
        for (keyword in listOf("anyOf", "oneOf")) {
            schema[keyword]?.jsonArray?.let { choices ->
                append(choices.flatMap { branches(it.jsonObject, ancestors) })
            }
        }
        return combinations
    }

    private fun resolveObject(value: JsonObject): JsonObject = value.text("\$ref")
        ?.let(::reference) ?: value

    private fun reference(path: String): JsonObject {
        compatible(path.startsWith("#/"), "Only local OpenAPI references are supported")
        return path.removePrefix("#/").split('/').fold(document) { scope, key -> scope.objectAt(unescape(key)) }
    }
}

private fun compatible(condition: Boolean, message: String) {
    if (!condition) throw ContractBreak(message)
}

private fun intersect(parts: List<JsonObject>): JsonObject =
    if (parts.size == 1) parts.single() else JsonObject(mapOf("allOf" to JsonArray(parts)))

private fun allowedValues(parts: List<JsonObject>): Set<JsonElement>? = parts.flatMap { part ->
    listOfNotNull(part["enum"]?.jsonArray?.toSet(), part["const"]?.let { setOf(it) })
}.reduceOrNull { current, next -> current intersect next }

private fun JsonObject.objectAt(key: String): JsonObject = this[key] as? JsonObject
    ?: throw ContractBreak("Missing OpenAPI object $key")

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true
private fun JsonObject.number(key: String): BigDecimal? = text(key)?.toBigDecimalOrNull()
private fun unescape(key: String): String = key.replace("~1", "/").replace("~0", "~")

private fun JsonObject.edit(path: String, value: JsonElement?): JsonObject {
    val key = unescape(path.substringBefore('/'))
    return JsonObject(toMutableMap().apply {
        val child = path.substringAfter('/', "")
        if (child.isNotEmpty()) put(key, objectAt(key).edit(child, value))
        else if (value == null) remove(key)
        else put(key, value)
    })
}
