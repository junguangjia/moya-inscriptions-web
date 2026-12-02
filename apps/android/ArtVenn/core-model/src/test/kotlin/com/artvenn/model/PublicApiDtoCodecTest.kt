package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PublicApiDtoCodecTest {
    @Test
    fun ignoresNewPropertiesAndKeepsKnownHealthAndErrorValues() {
        val health = PublicApiDtoCodec.decodeHealth("""{"status":"ok","future":{"nested":[null]}}""")
        assertEquals(HealthStatus.OK, health.status)
        val error = PublicApiDtoCodec.decodeError("""
            {"error":{"code":"INVALID_QUERY","message":"Fixture error","requestId":"fixture-id","retry":null},
             "more":42}
        """.trimIndent())
        assertEquals(ApiErrorCode.INVALID_QUERY, error.error.code)
    }

    @Test
    fun preservesUnknownPresentationValuesAndOmitsUnknownCatalogKinds() {
        val health = PublicApiDtoCodec.decodeHealth("""{"status":"degraded"}""")
        assertEquals(HealthStatus.UNKNOWN, health.status)
        val error = PublicApiDtoCodec.decodeError("""
            {"error":{"code":"FUTURE_CODE","message":"Fixture error","requestId":"fixture-id"}}
        """.trimIndent())
        assertEquals(ApiErrorCode.UNKNOWN, error.error.code)

        val page = PublicApiDtoCodec.decodeCatalog(catalogPage(
            """{"kind":"future-type","wireShape":[1,false]}""",
            item(media = representativeMedia("future-media", "image/avif")),
            item(kind = "calligraphy", id = "calligraphy"),
        ))
        assertEquals(listOf(CatalogKind.INSCRIPTION, CatalogKind.CALLIGRAPHY), page.items.map(CatalogSummary::kind))
        assertEquals(3L, page.total)
        val media = requireNotNull(page.items.first().representativeMedia)
        assertEquals(MediaKind.UNKNOWN, media.kind)
        assertEquals(CatalogRenditionType.UNKNOWN, media.renditions?.single()?.contentType)
    }

    @Test
    fun acceptsOptionalNullAndDoesNotReapplyBackendLimits() {
        val page = PublicApiDtoCodec.decodeCatalog(catalogPage(
            item(id = " spaced fixture id ", media = representativeMedia(), title = "t".repeat(501)),
            item(kind = "calligraphy", media = "null"),
        ).replace("\"pageSize\":200", "\"pageSize\":200,\"newCursor\":null"))
        val first = page.items.first()
        assertEquals(" spaced fixture id ", first.id)
        assertEquals(501, first.title.length)
        assertEquals(listOf(""), first.aliases)
        assertNull(first.periodLabel)
        assertNull(first.summary)
        assertNull(first.representativeMedia?.placeholderColor)
        assertNull(page.items.last().representativeMedia)
        assertEquals(200, page.pageSize)
        assertEquals(70_000, first.representativeMedia?.renditions?.single()?.width)
    }

    @Test
    fun rejectsMissingOrIncompatibleRequiredProperties() {
        val invalidHealth = listOf("{}", """{"status":null}""", """{"status":5}""", """{"status":{}}""")
        for (body in invalidHealth) assertSanitized { PublicApiDtoCodec.decodeHealth(body) }

        val validCatalog = catalogPage(item())
        val invalidCatalog = listOf(
            validCatalog.replace("\"pageSize\":200", "\"pageSize\":\"200\""),
            validCatalog.replace("\"title\":\"Fixture\",", ""),
            validCatalog.replace("\"title\":\"Fixture\"", "\"title\":123"),
            validCatalog.replace("\"kind\":\"inscription\"", "\"kind\":null"),
            validCatalog.replace("\"kind\":\"inscription\"", "\"kind\":false"),
            validCatalog.replace("\"kind\":\"inscription\",", ""),
            validCatalog.replace("\"aliases\":[\"\"]", "\"aliases\":[123]"),
            validCatalog.replace("\"aliases\":[\"\"]", "\"aliases\":[null]"),
            validCatalog.replace("\"summary\":null", "\"summary\":false"),
        )
        for (body in invalidCatalog) assertSanitized { PublicApiDtoCodec.decodeCatalog(body) }
        assertSanitized { PublicApiDtoCodec.decodeError("""{"error":{"code":"INVALID_QUERY","message":"Fixture"}}""") }
    }

    @Test
    fun validatesMediaAndRenditionUrlsWithoutIncludingThePayloadInFailures() {
        val page = catalogPage(item(media = representativeMedia()))
        val media = requireNotNull(PublicApiDtoCodec.decodeCatalog(page).items.single().representativeMedia)
        assertEquals("HTTPS://media.example.test/fixture", media.src)
        assertEquals("http://media.example.test/fixture-rendition", media.renditions?.single()?.src)

        assertSanitized { PublicApiDtoCodec.decodeCatalog(page.replace("HTTPS://", "ftp://")) }
        assertSanitized { PublicApiDtoCodec.decodeCatalog(page.replace("http://", "file://")) }
        assertSanitized {
            PublicApiDtoCodec.decodeCatalog(page.replace("HTTPS://media.example.test/fixture", "https:///no-host"))
        }
        assertSanitized { PublicApiDtoCodec.decodeCatalog(page.dropLast(1)) }
    }

    private fun assertSanitized(decode: () -> Unit) {
        val error = assertFailsWith<InvalidPublicApiPayload>(block = decode)
        assertEquals("Invalid Public API payload", error.message)
        assertNull(error.cause)
    }
}

private fun item(
    kind: String = "inscription",
    id: String = "inscription",
    media: String = "null",
    title: String = "Fixture",
): String = """
    {"id":"$id","kind":"$kind","title":"$title","aliases":[""],"periodLabel":null,"summary":null,
     "representativeMedia":$media,"futureItemField":{"changed":null}}
""".trimIndent()

private fun catalogPage(vararg items: String): String = """
    {"items":[${items.joinToString(",")}],"total":${items.size},"page":1,"pageSize":200,"totalPages":1}
""".trimIndent()

private fun representativeMedia(kind: String = "image", format: String = "image/webp"): String = """
    {"id":"synthetic","kind":"$kind","src":"HTTPS://media.example.test/fixture",
     "alt":"","width":9007199254740992,"height":480,"placeholderColor":null,
     "renditions":[{"src":"http://media.example.test/fixture-rendition","width":70000,"height":240,
                    "contentType":"$format","extra":null}],"futureMediaField":true}
""".trimIndent()
