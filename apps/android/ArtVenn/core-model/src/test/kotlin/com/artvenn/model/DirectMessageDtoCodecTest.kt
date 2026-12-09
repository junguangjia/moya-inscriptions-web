package com.artvenn.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class DirectMessageDtoCodecTest {
    private val codec = PublicApiDtoCodec

    @Test
    fun wireReadsKeepOpaqueCursorAndRequiredNulls() {
        val author = "user-" + "1".repeat(32)
        val conversationId = "dm-" + "2".repeat(32)
        val conversation = """
            {
              "id":"$conversationId",
              "participant":{"id":"$author","displayName":"合成读者","studioName":null,"available":true},
              "state":"requested","canSend":true,"sendRefusal":null,
              "lastMessage":null,"unreadCount":9007199254740991,
              "muted":false,"hidden":false,"readSequence":0,"createdAt":"2026-01-01T00:00:00Z",
              "unmodeled": {"shape": "ignored"}
            }
        """.trimIndent()
        val loaded = codec.decodeDirectConversation(conversation)
        assertEquals(conversationId, loaded.id)
        assertNull(loaded.participant.studioName)
        assertEquals(DirectConversationState.REQUESTED, loaded.state)
        assertTrue(loaded.canSend) // The recipient can reply to a requested conversation.
        assertNull(loaded.lastMessage)
        assertEquals(9_007_199_254_740_991, loaded.unreadCount)
        val page = codec.decodeDirectConversationPage(
            """{"items":[$conversation],"nextCursor":"synthetic-cursor+/= ?#"}""",
        )
        assertEquals("synthetic-cursor+/= ?#", page.nextCursor)
        assertFalse(page.toString().contains("synthetic-cursor"))
        assertNull(codec.decodeDirectConversationLookup("""{"conversation":null}""").conversation)
        assertFailsWith<InvalidPublicApiPayload> { codec.decodeDirectConversationLookup("{}") }
        assertFailsWith<InvalidPublicApiPayload> { codec.decodeDirectConversationPage("""{"items":[]}""") }

        val future = codec.decodeDirectConversation(conversation.replace("requested", "future"))
        assertEquals(DirectConversationState.UNKNOWN, future.state)
        assertFalse(future.canSend)
        val refusal = codec.decodeDirectConversation(conversation.replace(""""sendRefusal":null""", """"sendRefusal":"future""""))
        assertEquals(DirectMessageSendRefusal.UNKNOWN, refusal.sendRefusal)
        assertFalse(refusal.canSend)
    }

    @Test
    fun removedMessageBodiesNeverReachTheCallerAndFailuresAreSanitized() {
        val author = "user-" + "1".repeat(32)
        val messageId = "dmsg-" + "2".repeat(32)
        val conversation = "dm-" + "3".repeat(32)
        val prefix = """{"id":"$messageId","conversationId":"$conversation","senderId":"$author","sequence":1,"createdAt":"2026-01-01T00:00:00Z","""
        val privateFixtureText = "合成测试正文"
        val kept = codec.decodeDirectMessage(prefix + """"text":"$privateFixtureText","removed":false}""")
        assertEquals(privateFixtureText, kept.text)
        assertFalse(kept.toString().contains(privateFixtureText))
        val removed = codec.decodeDirectMessage(prefix + """"text":null,"removed":true}""")
        assertNull(removed.text)

        val failure = assertFailsWith<InvalidPublicApiPayload> {
            codec.decodeDirectMessage(prefix + """"text":"$privateFixtureText","removed":true}""")
        }
        assertFalse(failure.toString().contains(privateFixtureText))
        assertNull(failure.cause)
        assertFailsWith<InvalidPublicApiPayload> { codec.decodeDirectMessage(prefix + """"removed":true}""") }
        assertFailsWith<InvalidPublicApiPayload> {
            codec.decodeDirectMessage(prefix.replace(""""sequence":1""", """"sequence":"1"""") + """"text":null,"removed":true}""")
        }
    }

    @Test
    fun repliesAndPreviewsUseTheAdvertisedCodePointLimit() {
        val sender = "user-" + "1".repeat(32)
        val conversationId = "dm-" + "2".repeat(32)
        val messageId = "dmsg-" + "3".repeat(32)
        val maximum = "🍃".repeat(2_000)
        val overLimit = maximum + "🍃"
        fun messageFields(text: String): String =
            """"sequence":1,"senderId":"$sender","text":"$text","removed":false,"createdAt":"2026-01-01T00:00:00Z""""

        fun message(text: String): DirectMessage = codec.decodeDirectMessage(
            """{"id":"$messageId","conversationId":"$conversationId",${messageFields(text)}}""",
        )

        fun conversation(text: String): DirectConversation = codec.decodeDirectConversation(
            """
                {
                  "id":"$conversationId",
                  "participant":{"id":"$sender","displayName":"合成读者","available":true},
                  "state":"active","canSend":true,"sendRefusal":null,
                  "lastMessage":{${messageFields(text)}},"unreadCount":0,
                  "muted":false,"hidden":false,"readSequence":1,"createdAt":"2026-01-01T00:00:00Z"
                }
            """.trimIndent(),
        )

        assertEquals(maximum, message(maximum).text)
        assertEquals(maximum, conversation(maximum).lastMessage?.text)
        assertFailsWith<InvalidPublicApiPayload> { message(overLimit) }
        assertFailsWith<InvalidPublicApiPayload> { conversation(overLimit) }
    }

    @Test
    fun commandsEncodeExactlyOneTargetAndTheObservedSequence() {
        val key = "11111111-1111-4111-8111-111111111111"
        val recipient = "user-" + "1".repeat(32)
        val conversation = "dm-" + "2".repeat(32)
        val fixture = " 🍃 "
        val begin = SendDirectMessageCommand(key, fixture, recipientId = recipient)
        val reply = SendDirectMessageCommand(key, fixture, conversationId = conversation)
        val beginning = Json.parseToJsonElement(codec.encodeSendDirectMessage(begin)).jsonObject
        val replying = Json.parseToJsonElement(codec.encodeSendDirectMessage(reply)).jsonObject
        assertEquals(setOf("recipientId", "requestId", "text"), beginning.keys)
        assertEquals(fixture, beginning.getValue("text").jsonPrimitive.content)
        assertEquals(setOf("conversationId", "requestId", "text"), replying.keys)
        assertEquals(setOf("requestId"), Json.parseToJsonElement(
            codec.encodeDirectConversationAction(DirectConversationActionCommand(key)),
        ).jsonObject.keys)
        assertEquals(
            """{"requestId":"$key","sequence":0}""",
            codec.encodeDirectMessageRead(DirectMessageReadCommand(key, 0)),
        )

        assertFailsWith<IllegalArgumentException> { SendDirectMessageCommand(key, fixture) }
        assertFailsWith<IllegalArgumentException> { SendDirectMessageCommand(key, fixture, recipient, conversation) }
        assertFailsWith<IllegalArgumentException> { SendDirectMessageCommand(key, "\uFEFF \u00A0", recipientId = recipient) }
        SendDirectMessageCommand(key, "🍃".repeat(2_000), recipientId = recipient)
        assertFailsWith<IllegalArgumentException> {
            SendDirectMessageCommand(key, "🍃".repeat(2_001), recipientId = recipient)
        }
        assertFailsWith<IllegalArgumentException> { DirectMessageReadCommand(key, -1) }
        assertFailsWith<IllegalArgumentException> { DirectMessageReadCommand(key, 9_007_199_254_740_992) }
    }
}
