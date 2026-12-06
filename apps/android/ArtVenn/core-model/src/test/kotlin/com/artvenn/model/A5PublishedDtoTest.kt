package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class A5PublishedDtoTest {
    @Test
    fun timelineRetainsPublishedOrderOverlapsOffAxisAndUnknownChapter() {
        val row = """{"id":"first","title":"一","fullTitle":"石刻","chapter":"unmodeled","precision":"reign",
            "startYear":-475,"endYear":-221,"dateLabel":null,"disputed":true,"onAxis":false,"catalogId":null,
            "groupId":null,"groupTitle":null,"holder":null,"polity":null,"province":null,"media":null}"""
        val second = row.replace("first", "second").replace("-475", "-400")
        val timeline = PublicApiDtoCodec.decodeTimeline("""{"entries":[$row,$second]}""")
        assertEquals(listOf("first", "second"), timeline.entries.map { it.id })
        assertEquals(listOf(-475, -400), timeline.entries.map { it.startYear })
        assertEquals("unmodeled", timeline.entries.first().chapter)
        assertTrue(timeline.entries.first().disputed)
        assertFalse(timeline.entries.first().onAxis)
        assertEquals(mapOf("first" to 3L), PublicApiDtoCodec.decodeTimelinePostCounts("""{"counts":{"first":3}}""").counts)
        assertNull(PublicApiDtoCodec.decodeContentTimelineEntry("""{"entry":null}""").entry)
        assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeTimelinePostCounts("""{"counts":{"first":"3"}}""")
        }
        assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeTimeline("""{"entries":[${row.replace("-475", "0")}]}""")
        }
    }

    @Test
    fun catalogBlocksKeepOpaqueFetchSourcesAndValidateFrameAndCellCount() {
        val source = "https://media.example.invalid/edge?variant=example"
        val dto = """{"width":1025,"height":1001,"edge":1024,"overlap":2,
            "srcs":["$source","https://media.example.invalid/last"]}"""
        val blocks = PublicApiDtoCodec.decodeCatalogZoomBlocks(dto)
        assertEquals(2, blocks.columns)
        assertEquals(1, blocks.rows)
        assertEquals(source, blocks.srcs.first())
        assertFalse(blocks.toString().contains(source))
        assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeCatalogZoomBlocks(dto.replace("1025", "2049"))
        }
        assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeCatalogZoomBlocks(dto.replace("https://", "file://"))
        }
    }

    @Test
    fun richArticleKeepsSemanticsAndTreatsUnsupportedBlocksAndLinksSafely() {
        val id = "article-" + "1".repeat(32)
        val heading = """{"id":"h1","type":"heading","props":{"level":2},"children":[],"content":[
            {"type":"text","text":"时代","styles":{"bold":true}},
            {"type":"link","href":"https://reference.example.invalid/page","content":[
                {"type":"text","text":"引文","styles":{"italic":true,"underline":true}}]},
            {"type":"link","href":"javascript:void(0)","content":[{"type":"text","text":"注","styles":{}}]}
        ]}"""
        val later = """{"id":"unknown","type":"extension","props":{"arbitrary":{"value":"future"}},"children":[]}"""
        val image = """{"id":"image","type":"managedImage","props":{"refId":"ref-1","alt":"墨","caption":"注释"},"children":[]}"""
        val source = """{${articleSummaryFields(id)}, "intro":null,"sections":[],"citations":[],
            "document":{"format":"blocknote","version":1,"blocks":[$heading,$later,$image],"references":{
                "ref-1":{"type":"managed","itemId":"media-item-${"2".repeat(32)}"}
            },"galleries":{}}, "resolvedReferences":{
                "ref-1":{"type":"unavailable","reason":"media_unavailable"}
            }}"""
        val detail = PublicApiDtoCodec.decodePublishedArticleDetail(source)
        val blocks = requireNotNull(detail.document).blocks
        assertEquals(listOf(PublishedArticleBlockKind.HEADING, PublishedArticleBlockKind.UNKNOWN, PublishedArticleBlockKind.MANAGED_IMAGE),
            blocks.map { it.kind })
        assertEquals(2, blocks.first().props.level)
        assertTrue(blocks.first().content.first().bold)
        val link = blocks.first().content[1]
        assertEquals("https://reference.example.invalid/page", link.href)
        assertTrue(link.italic && link.underline)
        assertNull(blocks.first().content[2].href)
        assertIs<PublishedArticleResolvedReference.Unavailable>(detail.resolvedReferences.getValue("ref-1"))
        assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodePublishedArticleDetail(source.replace("\"version\":1", "\"version\":2"))
        }
    }

    @Test
    fun legacySectionsAndMixedCollectionMembersStayInPublishedOrder() {
        val id = "article-" + "1".repeat(32)
        val legacy = """{${articleSummaryFields(id)}, "intro":null,"citations":[],
            "sections":[{"heading":"旧文","paragraphs":["原段落"],"image":null,"imageCaption":null}]}"""
        val detail = PublicApiDtoCodec.decodePublishedArticleDetail(legacy)
        assertNull(detail.document)
        assertEquals(listOf("原段落"), detail.sections.single().paragraphs)

        val collectionId = "collection-" + "2".repeat(32)
        val mixed = """{${collectionSummaryFields(collectionId)},"members":[
            {"kind":"catalog","position":0,"record":{"id":"catalog-a","kind":"inscription","title":"碑","aliases":[]}},
            {"kind":"article","position":1,"article":{${articleSummaryFields(id)}}},
            {"kind":"future","position":2,"record":{}}
        ]}"""
        val result = PublicApiDtoCodec.decodePublishedArticleCollectionDetail(mixed)
        assertEquals(listOf(0L, 1L), result.members.map { it.position })
        assertEquals("catalog-a", assertIs<PublishedArticleCollectionMember.Catalog>(result.members.first()).record.id)
        assertEquals(id, assertIs<PublishedArticleCollectionMember.Article>(result.members.last()).article.id)
    }
}

private fun articleSummaryFields(id: String): String =
    """"id":"$id","presentation":"news","title":"消息","subtitle":null,"summary":"摘要",
        "section":null,"issue":null,"byline":"作者","cover":null,
        "firstPublishedAt":"2026-12-04T00:00:00Z","publishedAt":"2026-12-04T00:00:00Z","updatedAt":"2026-12-04T00:00:00Z""""

private fun collectionSummaryFields(id: String): String =
    """"id":"$id","title":"合集","subtitle":null,"summary":"摘要","issue":null,"category":null,"cover":null,"memberTotal":3,
        "firstPublishedAt":"2026-12-04T00:00:00Z","publishedAt":"2026-12-04T00:00:00Z","updatedAt":"2026-12-04T00:00:00Z""""
