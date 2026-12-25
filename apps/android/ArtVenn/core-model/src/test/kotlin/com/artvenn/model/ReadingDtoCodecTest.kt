package com.artvenn.model

import kotlin.system.measureNanoTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReadingDtoCodecTest {
    @Test
    fun queuePagesKeepOrdinalsAlignedAndReadAllWireKinds() {
        val page = PublicApiDtoCodec.decodeDiscoverQueue(queuePage(card(), card(id = "work-" + "a".repeat(32), type = "work", kind = "null"), card(type = "future")))
        assertEquals(3, page.items.size)
        assertEquals(listOf(1L, 2L, 3L), page.ordinals)
        assertEquals(ContentTargetType.UNKNOWN, page.items[2].target.type)
        assertEquals(ContentTargetType.WORK, page.items[1].target.type)
        assertNull(page.items[1].kind)
        val media = requireNotNull(page.items[0].media)
        assertEquals(FeedFit.COVER, media.feed?.fit)
        assertEquals(0.25, media.feed?.y)
        assertEquals(true, page.items[0].live)
        assertEquals(RankingVersion.OPEN, page.rankingVersion)
        assertEquals("/api/community/publishing/media/media-item-${"0".repeat(32)}/thumb/base", media.renditions?.single()?.src)
    }

    @Test
    fun unfamiliarPresentationValuesBecomeUnknownAndUnfamiliarOptionsAreOmitted() {
        val page = PublicApiDtoCodec.decodeDiscoverQueue(
            queuePage(card(kind = "\"future_kind\"", fit = "\"stretch\"")).replace("\"d1:open\"", "\"d2:new\""),
        )
        assertEquals(ContentKind.UNKNOWN, page.items.single().kind)
        assertEquals(FeedFit.UNKNOWN, page.items.single().media?.feed?.fit)
        assertEquals(RankingVersion.UNKNOWN, page.rankingVersion)

        val options = PublicApiDtoCodec.decodeInterestOptions(
            """{"options":[{"dimension":"script","value":"kai","label":"楷书","count":5},
               {"dimension":"mood","value":"x","label":"x","count":9}],"more":1}""",
        )
        assertEquals(listOf(InterestDimension.SCRIPT), options.options.map { it.dimension })

        val search = PublicApiDtoCodec.decodeCatalogSearch(
            """{"items":[{"id":"a","kind":"inscription","title":"t","aliases":[],"matchKind":"vector"},
               {"id":"b","kind":"seal","title":"t","aliases":[],"matchKind":"body"}],
               "total":2,"page":1,"pageSize":20,"totalPages":1}""",
        )
        assertEquals(listOf(CatalogMatchKind.UNKNOWN), search.items.map { it.matchKind })
    }

    @Test
    fun detailReadsContentV1AndAttribution() {
        val detail = PublicApiDtoCodec.decodeCatalogDetail(detail())
        assertEquals(ContributorAttribution.TRADITIONAL, detail.contributors?.first()?.attribution)
        assertEquals(ContributorRole.UNKNOWN, detail.contributors?.last()?.role)
        assertEquals(listOf(CitationScope.TRANSCRIPTION, CitationScope.UNKNOWN), detail.sourceCitations.single().appliesTo)
        assertEquals(MediaZoom(4096, 2048), detail.media.single().zoom)
        assertNull(detail.description)
        assertEquals(100_000, detail.transcription?.length)
    }

    @Test
    fun requiredFieldsWrongTypesAndUnsafeDetailUrlsAreInvalid() {
        val valid = queuePage(card())
        val broken = listOf(
            valid.replace("\"hasMore\":true", "\"hasMore\":\"true\""),
            valid.replace("\"hasMore\":true,", ""),
            valid.replace("\"y\":0.25", "\"y\":\"0.25\""),
            valid.replace("\"live\":true", "\"live\":1"),
            valid.replace("\"authorId\":null,", ""),
            valid.replace("\"ordinals\":[1]", "\"ordinals\":[1.5]"),
        )
        for (body in broken) {
            val error = assertFailsWith<InvalidPublicApiPayload> { PublicApiDtoCodec.decodeDiscoverQueue(body) }
            assertNull(error.cause)
        }
        assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeCatalogDetail(detail().replace("https://media.example.test/d", "javascript:alert(1)"))
        }
        assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeCatalogDetail(detail().replace("\"kind\":\"inscription\"", "\"kind\":\"seal\""))
        }
    }

    @Test
    fun queueRequestCarriesTheTokenOnlyInTheBodyAndOmitsAbsentFields() {
        val request = DiscoverQueueRequest(
            after = 24,
            pageSize = 12,
            passed = listOf(25, 27),
            queue = "11111111-1111-4111-8111-111111111111",
            token = SYNTHETIC_RESUME,
            personalization = "off",
        )
        val body = PublicApiDtoCodec.encodeDiscoverQueueRequest(request)
        assertTrue(body.contains("\"token\":\"${SYNTHETIC_RESUME}\""))
        assertFalse(body.contains("interests"))
        assertFalse(request.toString().contains(SYNTHETIC_RESUME))
        val first = PublicApiDtoCodec.encodeDiscoverQueueRequest(DiscoverQueueRequest(after = 0, pageSize = 12, passed = emptyList()))
        assertEquals("""{"after":0,"pageSize":12,"passed":[]}""", first)
        val page = PublicApiDtoCodec.decodeDiscoverQueue(queuePage(card()))
        assertFalse(page.toString().contains(SYNTHETIC_RESUME))
    }

    /**
     * The codec is pure and runs on its caller's thread; the off-main-thread guarantee belongs to
     * the callers (core-network and the app decode on IO). This checks the decode and bounds its
     * cost generously, so only a pathological regression fails, never a slow machine.
     */
    @Test
    fun decodesAFullQueuePageWithinAGenerousCostBound() {
        val body = queuePage(*Array(24) { card(id = "catalog-$it") })
        repeat(20) { PublicApiDtoCodec.decodeDiscoverQueue(body) }
        val runs = 50
        var decoded = 0
        val nanos = measureNanoTime { repeat(runs) { decoded += PublicApiDtoCodec.decodeDiscoverQueue(body).items.size } }
        val millisPerPage = nanos / runs / 1e6
        println("Decode cost of a 24-item queue page: ${"%.3f".format(millisPerPage)} ms on the JVM")
        assertEquals(24 * runs, decoded)
        assertTrue(millisPerPage < MAX_DECODE_MS_PER_PAGE, "decode took $millisPerPage ms per page")
    }

    private companion object {
        /** Far above the measured cost (well under 1 ms on a development machine). */
        const val MAX_DECODE_MS_PER_PAGE = 50.0
    }
}

/** A synthetic resume value in the published 43-character shape. */
internal const val SYNTHETIC_RESUME = "synthetic_rrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrr"

internal fun card(
    id: String = "catalog-1",
    type: String = "catalog",
    kind: String = "\"inscription\"",
    fit: String = "\"cover\"",
): String = """
    {"target":{"type":"$type","id":"$id"},"title":"标题","aliases":[],"authorId":null,
     "firstPublishedAt":"2026-11-30T08:00:00Z","kind":$kind,"live":true,"province":"陕西","future":{"x":1},
     "media":{"id":"m1","src":"https://media.example.test/m1","width":600,"height":800,"placeholderColor":"#aabbcc",
              "feed":{"fit":$fit,"y":0.25},
              "renditions":[{"src":"/api/community/publishing/media/media-item-${"0".repeat(32)}/thumb/base",
                             "width":300,"height":400,"contentType":"image/webp"}]},
     "gallery":[{"id":"g1","src":"https://media.example.test/g1","width":10,"height":10,"live":false}],
     "excerpt":null,"mediaCount":1}
""".trimIndent()

internal fun queuePage(vararg cards: String): String = """
    {"items":[${cards.joinToString(",")}],"ordinals":[${(1..cards.size).joinToString(",")}],"hasMore":true,
     "queue":"11111111-1111-4111-8111-111111111111","rankingVersion":"d1:open","token":"$SYNTHETIC_RESUME"}
""".trimIndent()

private fun detail(): String = """
    {"id":"c1","kind":"inscription","title":"碑","aliases":["别名"],"description":null,
     "transcription":"${"字".repeat(100_000)}",
     "contributors":[{"name":"张旭","role":"calligrapher","attribution":"traditional"},{"name":"某","role":"carver"}],
     "media":[{"id":"m","kind":"image","src":"https://media.example.test/d","alt":"a","width":4096,"height":2048,
               "zoom":{"width":4096,"height":2048}}],
     "sourceCitations":[{"label":"来源","appliesTo":["transcription","future"]}]}
""".trimIndent()
