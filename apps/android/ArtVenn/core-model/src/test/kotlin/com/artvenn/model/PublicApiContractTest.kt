package com.artvenn.model

import java.io.File
import java.security.MessageDigest
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@OptIn(ExperimentalSerializationApi::class)
class PublicApiContractTest {
    private val bytes = File(requireNotNull(System.getProperty("artvenn.openapi"))).readBytes()
    private val contract = Json.parseToJsonElement(bytes.decodeToString()).jsonObject

    @Test
    fun publishedDocumentAndBothPathsMatchTheRecordedRevisionAndDtoShapes() {
        val pin = Properties().apply {
            File(requireNotNull(System.getProperty("artvenn.contractPin"))).inputStream().use { load(it) }
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals(pin.getProperty("openapi.sha256"), hash)
        assertEquals(pin.getProperty("info.version"), PublicApiContract.version)
        assertEquals(PublicApiContract.version, contract.objectAt("info").getValue("version").jsonPrimitive.content)

        val paths = contract.objectAt("paths")
        val schemas = contract.objectAt("components").objectAt("schemas")
        val health = paths.objectAt("/health").objectAt("get").objectAt("responses")
        val catalog = paths.objectAt("/v1/catalog").objectAt("get").objectAt("responses")
        assertEquals(setOf("200", "400", "503"), health.keys)
        assertEquals(setOf("200", "400", "500", "503"), catalog.keys)
        fun responseRef(responses: JsonObject, status: String): String =
            responses.objectAt(status).objectAt("content").objectAt("application/json")
                .objectAt("schema").getValue("\$ref").jsonPrimitive.content
        assertEquals("#/components/schemas/HealthResponse", responseRef(health, "200"))
        assertEquals("#/components/schemas/CatalogPage", responseRef(catalog, "200"))
        for (responses in listOf(health, catalog)) {
            for (status in responses.keys - "200") {
                assertEquals("#/components/schemas/ApiError", responseRef(responses, status))
            }
        }
        checkShape(HealthResponse.serializer().descriptor, schemas.objectAt("HealthResponse"))
        checkShape(CatalogPage.serializer().descriptor, schemas.objectAt("CatalogPage"))
        checkShape(ApiErrorResponse.serializer().descriptor, schemas.objectAt("ApiError"))
    }

    @Test
    fun decodesSyntheticSuccessAndErrorEnvelopes() {
        assertEquals(HealthStatus.OK, PublicApiDtoCodec.decodeHealth("""{"status":"ok"}""").status)
        val page = PublicApiDtoCodec.decodeCatalog(pageFixture)
        assertEquals(CatalogKind.INSCRIPTION, page.items.single().kind)
        assertEquals("https://media.example.test/rendition", page.items.single().representativeMedia?.src)
        assertEquals(ApiErrorCode.INVALID_QUERY, PublicApiDtoCodec.decodeError(errorFixture).error.code)
    }

    @Test
    fun rejectsUnknownKeysMissingFieldsExplicitNullAndNonHttpMedia() {
        assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeHealth("""{"status":"ok","unexpected":true}""")
        }
        assertFailsWith<InvalidPublicApiPayload> { PublicApiDtoCodec.decodeHealth("{}") }
        assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeCatalog(pageFixture.replace("\"aliases\": []", "\"aliases\": [],\"summary\":null"))
        }
        assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeCatalog(pageFixture.replace("https://", "ftp://"))
        }
    }

    private fun checkShape(type: SerialDescriptor, definition: JsonObject) {
        when (type.kind) {
            StructureKind.CLASS -> {
                assertFalse(definition.getValue("additionalProperties").jsonPrimitive.boolean)
                val properties = definition.objectAt("properties")
                val required = definition.getValue("required").jsonArray.map { it.jsonPrimitive.content }.toSet()
                val indexes = 0 until type.elementsCount
                assertEquals(properties.keys, indexes.map(type::getElementName).toSet())
                assertEquals(required, indexes.filterNot(type::isElementOptional).map(type::getElementName).toSet())
                for (index in indexes) {
                    checkShape(type.getElementDescriptor(index), properties.objectAt(type.getElementName(index)))
                }
            }
            StructureKind.LIST -> checkShape(type.getElementDescriptor(0), definition.objectAt("items"))
            SerialKind.ENUM -> {
                val values = definition["enum"]?.jsonArray
                    ?: listOf(definition.getValue("const"))
                assertEquals(values.map { it.jsonPrimitive.content }.toSet(),
                    (0 until type.elementsCount).map(type::getElementName).toSet())
            }
            else -> Unit
        }
    }

    private fun JsonObject.objectAt(key: String): JsonObject = getValue(key).jsonObject
}

private val pageFixture = """
    {"items":[{"id":"fixture","kind":"inscription","title":"Fixture","aliases": [],
    "representativeMedia":{"id":"synthetic","kind":"image","src":"https://media.example.test/rendition",
    "alt":"Fixture","width":640,"height":480,"placeholderColor":"#000000","renditions":[
    {"src":"https://media.example.test/thumbnail","width":320,"height":240,"contentType":"image/webp"}]}}],
    "total":1,"page":1,"pageSize":12,"totalPages":1}
""".trimIndent()

private val errorFixture = """
    {"error":{"code":"INVALID_QUERY","message":"Fixture error","requestId":"fixture-id"}}
""".trimIndent()
