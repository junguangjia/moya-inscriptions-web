package com.artvenn.model

import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertContains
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

@OptIn(ExperimentalSerializationApi::class)
private fun compatibilityReport(document: JsonObject): List<String> {
    val check = PublicApiCompatibility(document)
    check.get("/health", HealthResponse.serializer().descriptor, listOf("400", "503"))
    check.get("/v1/catalog", CatalogPage.serializer().descriptor, listOf("400", "500", "503"), catalog = true)
    return check.unmodeled.sorted()
}

@OptIn(ExperimentalSerializationApi::class)
private class PublicApiCompatibility(private val document: JsonObject) {
    val unmodeled = mutableSetOf<String>()

    fun get(path: String, success: SerialDescriptor, errors: List<String>, catalog: Boolean = false) {
        val label = "GET $path"
        val pathItem = document.objectAt("paths")[path]?.jsonObject ?: throw ContractBreak("$label is missing")
        val operation = pathItem["get"]?.jsonObject ?: throw ContractBreak("$label is missing")
        checkRequest(pathItem, operation, label, catalog)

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

    private fun checkRequest(pathItem: JsonObject, operation: JsonObject, label: String, catalog: Boolean) {
        val schema = operation["requestBody"]?.jsonObject?.let(::resolveObject)
        compatible(schema?.flag("required") != true, "$label now requires a request body")
        val security = (operation["security"] ?: document["security"])?.jsonArray
        compatible(security.isNullOrEmpty() || security.any { it.jsonObject.isEmpty() }, "$label now requires authentication")

        val parameters = listOf(pathItem, operation).flatMap {
            it["parameters"]?.jsonArray.orEmpty().map { item -> resolveObject(item.jsonObject) }
        }.associateBy { it.text("in") to it.text("name") }
        val sends = if (catalog) setOf("kind", "page", "pageSize") else emptySet()
        for ((key, parameter) in parameters) {
            if (parameter.flag("required") && (key.first != "query" || key.second !in sends)) {
                throw ContractBreak("$label: unsent requirement ${key.first} ${key.second}")
            }
        }
        for (name in sends) {
            val query = "$label request query $name"
            val parameter = parameters["query" to name] ?: throw ContractBreak("$query is missing")
            compatible(!parameter.flag("required"), "$query is now required")
            compatible(parameter.text("style") in setOf(null, "form"), "$query: incompatible query serialization")
            val definition = parameter["schema"]?.jsonObject ?: throw ContractBreak("$query: request schema is missing")
            val branches = branches(definition)
            when (name) {
                "kind" -> checkStringValues(branches, CatalogKind.entries.map(CatalogKind::queryValue), query)
                "pageSize" -> checkStringValues(branches, (1..100).map(Int::toString), query)
                "page" -> compatible(branches.any(::acceptsCatalogPageRange), "$query: maximum length or other restrictions exclude the client page range")
            }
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
            SerialKind.ENUM, PrimitiveKind.STRING -> "string"
            else -> throw ContractBreak("$at: unsupported DTO type ${type.kind}")
        }
        for (parts in branches(schema)) {
            val types = possibleTypes(parts)
            val accepted = if (type.isNullable || canOmit) setOf(expected, "null") else setOf(expected)
            compatible(!types.isNullOrEmpty() && types.all { it in accepted }, "$at: incompatible response type; expected $expected, found $types")
            if (expected !in requireNotNull(types)) continue
            if (requiresHttpUrl) checkHttpUrl(parts, at)
            when (type.kind) {
                StructureKind.CLASS -> checkObject(type, parts, at)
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

    private fun checkObject(type: SerialDescriptor, parts: List<JsonObject>, at: String) {
        val properties = parts.mapNotNull { it["properties"] as? JsonObject }
        val required = parts.flatMap { part -> part["required"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content } }.toSet()
        val names = (0 until type.elementsCount).map(type::getElementName)
        for ((index, name) in names.withIndex()) {
            val definitions = properties.mapNotNull { it[name] as? JsonObject }
            val property = "$at.$name"
            compatible(definitions.isNotEmpty(), "$property: missing response property")
            val optional = type.isElementOptional(index)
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
