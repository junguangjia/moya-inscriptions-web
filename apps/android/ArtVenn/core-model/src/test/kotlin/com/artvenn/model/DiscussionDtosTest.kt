package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class DiscussionDtosTest {
    @Test
    fun readsAllPublishedTargetsAndSkipsAnUnfamiliarTarget() {
        val items = listOf(
            root("catalog", "catalog-synthetic"),
            root("work", "work-${"a".repeat(32)}"),
            root("article", "article-${"b".repeat(32)}"),
            root("future", "future-synthetic"),
        ).joinToString(",")
        val page = PublicApiDtoCodec.decodeDiscussionPage(
            """{"visibleTotal":8,"hot":[],"items":[$items],"total":4,"page":1,"pageSize":20,"totalPages":1}""",
        )

        assertEquals(listOf("catalog", "work", "article"), page.items.map { it.target.type.wire })
        assertEquals(8L, page.visibleTotal)
        assertEquals(4L, page.total)
        assertEquals("catalog-synthetic", page.items.first().target.id)
        assertEquals(1L, page.items.first().replyTotal)
        assertTrue(page.items.first().replies.single().liked)
    }

    @Test
    fun preservesDeletedAuthorAndReplyPointerWithoutInventingImageFields() {
        val item = reply(
            extra = ""","images":[{"id":"$IMAGE_ID","offset":0,"width":400,"height":300,""" +
                """"thumbSrc":"$IMAGE_RELAY/thumb","src":"$IMAGE_RELAY/display","fullSrc":null}],"replyTo":$LIVING_AUTHOR""",
        )
        val page = PublicApiDtoCodec.decodeDiscussionReplyPage(
            """{"visibleTotal":1,"items":[$item],"total":1,"page":2,"pageSize":1,"totalPages":2}""",
        )
        val decoded = page.items.single()
        assertEquals("已注销用户", decoded.author.displayName)
        assertEquals(true, decoded.author.deleted)
        assertEquals("合成读者", decoded.replyTo?.displayName)
        assertNull(decoded.replyTo?.deleted)
        assertEquals("$IMAGE_RELAY/display", decoded.images?.single()?.src)
        assertNull(decoded.images?.single()?.fullSrc)
        assertFalse(decoded.deleted)
    }

    @Test
    fun readsSubmissionModerationLocationAndMentionLookupFromTheirOwnEnvelopes() {
        for (pending in listOf(false, true)) {
            val result = PublicApiDtoCodec.decodeDiscussionSubmitResult(
                """{"id":"$REPLY_ID","rootId":"$ROOT_ID","item":${reply()},"awaitingApproval":$pending}""",
            )
            assertEquals(ROOT_ID, result.rootId)
            assertEquals(REPLY_ID, result.item.id)
            assertEquals(pending, result.awaitingApproval)
        }
        assertEquals(
            DiscussionLocation(ROOT_ID, 2, 3),
            PublicApiDtoCodec.decodeDiscussionLocation("""{"rootId":"$ROOT_ID","page":2,"replyPage":3}"""),
        )
        val lookup = PublicApiDtoCodec.decodeMentionLookupPage(
            """{"items":[{"id":"$USER_ID","handle":"reader","displayName":"合成读者","studioName":null}]}""",
        )
        assertEquals("reader", lookup.items.single().handle)
        assertNull(lookup.items.single().studioName)
        PublicApiDtoCodec.decodeDiscussionDeleted("""{"deleted":true}""")
        assertFailsWith<InvalidPublicApiPayload> { PublicApiDtoCodec.decodeDiscussionDeleted("""{"deleted":false}""") }
        assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeDiscussionLocation("""{"rootId":"$ROOT_ID","page":2,"replyPage":"3"}""")
        }
    }

    @Test
    fun writesOnlyPublishedRequestFieldsAndChecksUtf16References() {
        assertEquals(
            setOf("text"),
            Json.parseToJsonElement(PublicApiDtoCodec.encodeDiscussionCreate(DiscussionCreateRequest("合成评论")))
                .jsonObject.keys,
        )
        val text = "墨🙂\r\n@reader"
        val mention = MentionReference(USER_ID, "reader", start = 4, end = 11)
        val request = DiscussionReplyRequest(
            text,
            requestId = REQUEST_ID,
            replyTo = REPLY_ID,
            images = listOf(CommentImageInput(IMAGE_ID, offset = 3)),
            mentions = listOf(mention),
        )
        val encoded = Json.parseToJsonElement(PublicApiDtoCodec.encodeDiscussionReply(request)).jsonObject
        assertEquals(setOf("text", "requestId", "replyTo", "images", "mentions"), encoded.keys)
        assertEquals(3, encoded.getValue("images").jsonArray.single().jsonObject.getValue("offset").jsonPrimitive.int)
        assertEquals(REPLY_ID, encoded.getValue("replyTo").jsonPrimitive.content)
        assertEquals(
            setOf("requestId", "enabled"),
            Json.parseToJsonElement(PublicApiDtoCodec.encodeCommentLikeUpdate(CommentLikeUpdate(REQUEST_ID, false)))
                .jsonObject.keys,
        )
        assertEquals(
            setOf("requestId"),
            Json.parseToJsonElement(PublicApiDtoCodec.encodeDiscussionDelete(REQUEST_ID)).jsonObject.keys,
        )
        assertFailsWith<IllegalArgumentException> {
            request.copy(images = listOf(CommentImageInput(IMAGE_ID, offset = 2)))
        }
        assertFailsWith<IllegalArgumentException> { request.copy(mentions = listOf(mention.copy(start = 3))) }
        assertFailsWith<IllegalArgumentException> { request.copy(requestId = null) }
    }

    @Test
    fun rejectsNonRelayImageSourceWithoutEchoingItsValue() {
        val item = reply(
            extra = ""","images":[{"id":"$IMAGE_ID","offset":0,"width":400,"height":300,""" +
                """"thumbSrc":"$IMAGE_RELAY/thumb","src":"https://synthetic.example.invalid/image"}]""",
        )
        val failure = assertFailsWith<InvalidPublicApiPayload> {
            PublicApiDtoCodec.decodeDiscussionReplyPage(
                """{"visibleTotal":1,"items":[$item],"total":1,"page":1,"pageSize":20,"totalPages":1}""",
            )
        }
        assertEquals("Invalid Public API payload", failure.message)
    }

    private fun root(type: String, targetId: String): String =
        """{"id":"$ROOT_ID","author":$LIVING_AUTHOR,"text":"合成根评论","createdAt":"$CREATED_AT",""" +
            """"likeCount":0,"liked":false,"deleted":false,"target":{"type":"$type","id":"$targetId"},""" +
            """"replies":[${reply()}],"replyTotal":1,"replyPageTotal":1}"""

    private fun reply(extra: String = ""): String =
        """{"id":"$REPLY_ID","author":$DELETED_AUTHOR,"text":"合成回复","createdAt":"$CREATED_AT",""" +
            """"likeCount":2,"liked":true,"deleted":false$extra}"""

    private companion object {
        val ROOT_ID = "comment-${"1".repeat(32)}"
        val REPLY_ID = "comment-${"2".repeat(32)}"
        val IMAGE_ID = "media-item-${"3".repeat(32)}"
        val USER_ID = "user-${"4".repeat(32)}"
        val DELETED_USER_ID = "user-${"5".repeat(32)}"
        val LIVING_AUTHOR = """{"id":"$USER_ID","displayName":"合成读者"}"""
        val DELETED_AUTHOR = """{"id":"$DELETED_USER_ID","displayName":"已注销用户","deleted":true}"""
        val IMAGE_RELAY = "/api/community/discussion/images/$REPLY_ID/$IMAGE_ID"
        const val CREATED_AT = "2026-12-04T13:00:00.000Z"
        const val REQUEST_ID = "00000000-0000-4000-8000-000000000001"
    }

    @Test
    fun mentionSearchTrimsAndCountsUnicodeCodePoints() {
        val longest = "𠀀".repeat(40)
        assertEquals(longest, normalizeMentionLookupQuery("  $longest "))
        assertFailsWith<IllegalArgumentException> { normalizeMentionLookupQuery(" ") }
        assertFailsWith<IllegalArgumentException> { normalizeMentionLookupQuery("𠀀".repeat(41)) }
        assertFailsWith<IllegalArgumentException> { normalizeMentionLookupQuery("名字\u0001") }
    }

}
