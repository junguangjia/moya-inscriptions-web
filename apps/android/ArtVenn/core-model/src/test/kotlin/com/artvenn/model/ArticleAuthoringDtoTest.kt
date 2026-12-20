package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

internal val blankArticleBody: JsonObject = Json.parseToJsonElement(
    """{"format":"blocknote","version":1,"blocks":[
        {"id":"start","type":"paragraph","props":{},"content":[],"children":[]}
    ],"references":{},"galleries":{}}""",
).jsonObject

// A single canonical fixture exercises all block kinds and all three levels in contract tests too.
internal val richArticleBody: JsonObject = Json.parseToJsonElement(
    """{"format":"blocknote","version":1,"blocks":[
        {"id":"p","type":"paragraph","props":{"textAlignment":"justify","lineSpacing":"relaxed"},
         "content":[{"type":"text","text":"𠀀墨\n","styles":{"bold":true,"italic":true,"textColor":"brown"}},
                    {"type":"link","href":"https://example.test/path","content":[
                      {"type":"text","text":"链接","styles":{"underline":true,"backgroundColor":"gray"}}]}],"children":[]},
        {"id":"h","type":"heading","props":{"level":2},"content":[],"children":[]},
        {"id":"l","type":"bulletListItem","props":{},"content":[],"children":[
            {"id":"l2","type":"numberedListItem","props":{"start":4},"content":[],"children":[
                {"id":"l3","type":"bulletListItem","props":{},"content":[],"children":[]}]}]},
        {"id":"n","type":"numberedListItem","props":{"start":1},"content":[],"children":[]},
        {"id":"q","type":"quote","props":{},"content":[],"children":[]},
        {"id":"d","type":"divider","props":{},"children":[]},
        {"id":"i","type":"managedImage","props":{"refId":"mine","alt":"石","caption":"宋",
            "displayWidth":0.75,"cropX":0.1,"cropY":0,"cropWidth":0.9,"cropHeight":1},"children":[]},
        {"id":"g","type":"imageGallery","props":{"groupId":"slides"},"children":[]},
        {"id":"c","type":"catalogReference","props":{"catalogId":"catalog-1"},"children":[]}
    ],"references":{"mine":{"type":"managed","itemId":"media-item-${"a".repeat(32)}"},
        "archived":{"type":"catalog","catalogId":"catalog-1","mediaId":"media-1"},
        "inactive":{"type":"managed","itemId":"media-item-${"b".repeat(32)}"}},
    "galleries":{"slides":{"referenceIds":["mine","archived"]}}}""",
).jsonObject

class ArticleAuthoringDtoTest {
    private val draft = """{"id":"article-${"a".repeat(32)}","ownerId":"user-${"a".repeat(32)}","title":"私有草稿",
        "coverRefId":"mine","document":$richArticleBody,"status":"draft","version":7,"publicVersion":2,
        "updatedAt":"2026-12-01T10:00:00Z","fingerprint":"${"b".repeat(64)}","future":42}"""
    private val identity = "11111111-1111-4111-8111-111111111111"

    @Test
    fun noProjectionOfOlderLayoutsStylesLinksOrAttachmentsOnSave() {
        val old = PublicApiDtoCodec.decodeWith(draft, ArticleDraft.serializer())
        assertEquals(richArticleBody, old.document)
        val edit = UpdateArticleDraftCommand(identity, old.version, "新标题", old.coverRefId, old.document)
        val encoded = Json.parseToJsonElement(Json.encodeToString(UpdateArticleDraftCommand.serializer(), edit)).jsonObject
        assertEquals(richArticleBody, encoded["document"])
        assertEquals("ArticleDraft", old.toString())
        assertEquals("UpdateArticleDraftCommand", edit.toString())
    }

    @Test
    fun invalidEditsAndMalformedServerDataFailWithoutExposingPrivateText() {
        val cases = listOf(
            """"version":1""" to """"version":2""",
            """"type":"paragraph"""" to """"type":"futureBlock"""",
            """"level":2""" to """"level":"2"""",
            """"id":"l3"""" to """"id":"p"""",
            """"type":"numberedListItem"""" to """"type":"paragraph"""",
            """"bold":true""" to """"bold":"true"""",
            "https://example.test/path" to "javascript:alert(1)",
            """"refId":"mine"""" to """"refId":"other"""",
            """"groupId":"slides"""" to """"groupId":"missing"""",
            """["mine","archived"]""" to """["mine","mine"]""",
            """"inactive":""" to """"__proto__":""",
            """"cropX":0.1""" to """"cropX":0.6""",
            """"cropY":0,""" to "",
        )
        for ((before, after) in cases) {
            val changed = richArticleBody.toString().replace(before, after)
            val body = Json.parseToJsonElement(changed).jsonObject
            assertFalse(isValidArticleContent("", "mine", body), before)
            val failure = assertFailsWith<InvalidPublicApiPayload> {
                PublicApiDtoCodec.decodeWith(draft.replace(richArticleBody.toString(), changed), ArticleDraft.serializer())
            }
            assertFalse(failure.message.orEmpty().contains("私有草稿"))
        }
        assertFailsWith<IllegalArgumentException> { CreateArticleDraftCommand(identity, "", "other", blankArticleBody) }
        assertFailsWith<IllegalArgumentException> { UpdateArticleDraftCommand(identity, 0, "", null, blankArticleBody) }
        assertFailsWith<IllegalArgumentException> { ArticleCandidateCommand(identity, 1, "invalid") }
        assertFailsWith<IllegalArgumentException> { DeleteArticleDraftCommand("invalid", 1) }
    }

    @Test
    fun titleAndTextLimitsCountCodePointsAndNeverNormalize() {
        assertTrue(isValidArticleContent("𠀀".repeat(120), null, blankArticleBody))
        assertFalse(isValidArticleContent("𠀀".repeat(121), null, blankArticleBody))
        assertFalse(isValidArticleContent("\u0000", null, blankArticleBody))
        assertFalse(isValidArticleContent("\ud800", null, blankArticleBody))
        fun document(count: Int) = Json.parseToJsonElement(
            blankArticleBody.toString().replace(""""content":[]""",
                """"content":[{"type":"text","text":"${"𠀀".repeat(count)}","styles":{}}]"""),
        ).jsonObject
        assertTrue(isValidArticleContent("", null, document(40_000)))
        assertFalse(isValidArticleContent("", null, document(40_001)))
    }
}
