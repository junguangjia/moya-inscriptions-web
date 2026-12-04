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
    fun queueRequestFieldsAndCommunityResponsesBreakWhenNarrowed() {
        val request = "components/schemas/DiscoverQueueRequest"
        val card = "components/schemas/ContentCard/properties"
        val cases = listOf(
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
    fun theAuthorAndWorkReadsReportUnmodeledFieldsAndAdditiveEnumValues() {
        val notes = compatibilityReport(
            contract.edit(
                "components/schemas/AuthorProfile/properties/privacy/properties/likes/enum",
                JsonArray(listOf("public", "private", "friends").map(::JsonPrimitive)),
            ),
        )
        assertContains(notes, "GET /v1/community/authors/{authorId} response 200.privacy.likes: unmodeled response enum value friends")
        assertContains(notes, "GET /v1/community/authors/{authorId} response 200.studioNameSuffix: unmodeled response property")
        assertContains(notes, "GET /v1/community/works/{workId} response 200.visibility: unmodeled response property")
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

    /** A Web identifier: [prefix] then 32 lowercase hexadecimal digits. */
    class Identifier(val prefix: String, always: Boolean = true) : Sent(always)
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
        PublicApiOperation.DISCOVER_CONTENT, DiscoveryPage.serializer().descriptor, communityErrors,
        query = mapOf(
            "kind" to Sent.Strings(listOf("inscription"), always = true),
            "pageSize" to Sent.Integers(12, 12, always = true),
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
    check.json(PublicApiOperation.READ_AUTHOR, AuthorProfile.serializer().descriptor, communityErrors, path = author)
    check.json(
        PublicApiOperation.READ_AUTHOR_WORKS, WorkPage.serializer().descriptor, communityErrors,
        path = author,
        query = mapOf(listPage, "pageSize" to Sent.Integers(12, 12, always = true)),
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
    return check
}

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
        success: SerialDescriptor,
        errors: List<String>,
        query: Map<String, Sent> = emptyMap(),
        path: Map<String, Sent> = emptyMap(),
        body: SerialDescriptor? = null,
    ) {
        val label = "${op.method} ${op.pathTemplate}"
        val (pathItem, operation) = operation(op)
        checkRequest(pathItem, operation, label, query, path, body)

        val responseTypes = listOf("200" to success) + errors.map { it to ApiErrorResponse.serializer().descriptor }
        val responses = operation.objectAt("responses")
        for ((status, descriptor) in responseTypes) {
            val target = "$label response $status"
            val response = responses[status]?.jsonObject ?: throw ContractBreak("$target is missing")
            val shape = resolveObject(response).objectAt("content").objectAt("application/json")["schema"]
                ?.jsonObject ?: throw ContractBreak("$target: response schema is missing")
            checkResponse(descriptor, shape, target)
        }
    }

    /** Image reads: path parameters the client forwards, mapped statuses and content types. */
    fun image(op: PublicApiOperation, contentType: String, errors: List<String>, path: Map<String, Regex?>) {
        val label = "${op.method} ${op.pathTemplate}"
        val (pathItem, operation) = operation(op)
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
    ) {
        val requestBody = operation["requestBody"]?.jsonObject?.let(::resolveObject)
        if (body == null) {
            compatible(requestBody?.flag("required") != true, "$label now requires a request body")
        } else {
            val schema = requestBody?.get("content")?.jsonObject?.get("application/json")?.jsonObject?.get("schema")
                ?.jsonObject ?: throw ContractBreak("$label request body is missing")
            checkRequestBody(body, schema, "$label request body")
        }
        val security = (operation["security"] ?: document["security"])?.jsonArray
        compatible(security.isNullOrEmpty() || security.any { it.jsonObject.isEmpty() }, "$label now requires authentication")

        val parameters = parameters(pathItem, operation)
        val sends = query.mapKeys { "query" to it.key } + path.mapKeys { "path" to it.key }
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
            val definition = parameter["schema"]?.jsonObject ?: throw ContractBreak("$at: request schema is missing")
            val branches = branches(definition)
            when (sent) {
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

    private fun checkResponse(
        type: SerialDescriptor,
        schema: JsonObject,
        at: String,
        canOmit: Boolean = false,
        requiresHttpUrl: Boolean = false,
    ) {
        val expected = when (type.kind) {
            StructureKind.CLASS -> "object"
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
        return declared intersect choices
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
