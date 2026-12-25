package com.artvenn.network

import com.artvenn.model.DirectMessageReadCommand
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.SendDirectMessageCommand
import com.artvenn.model.SessionCredential
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertContains
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

class DirectMessageOperationsTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun allOperationsUseTheConfirmedAccountAndThePublishedWireShapes() = runBlocking<Unit> {
        with(DirectMessageTestWire) {
            val calls = mutableListOf<PublicApiOperation>()
            val engine = MockEngine { request ->
                val op = operation(request.method.value, request.url.encodedPath)
                calls += op
                assertEquals("Bearer ${credential.value}", request.headers[HttpHeaders.Authorization])
                assertEquals(account, request.headers["x-author-account"])
                assertEquals("127.0.0.1", request.url.host)

                val query = request.url.parameters
                when (op) {
                    PublicApiOperation.LIST_DIRECT_CONVERSATIONS -> {
                        assertEquals(cursor, query["cursor"])
                        assertEquals("20", query["pageSize"])
                    }
                    PublicApiOperation.READ_DIRECT_CONVERSATION -> {
                        assertEquals("30", query["pageSize"])
                        assertEquals("2", query["before"])
                        assertNull(query["after"])
                    }
                    else -> assertEquals(emptySet(), query.names())
                }
                if (request.method.value == "POST") {
                    val body = request.body.toByteArray().decodeToString()
                    assertContains(body, """"requestId":"$REQUEST_ID"""")
                    when (op) {
                        PublicApiOperation.SEND_DIRECT_MESSAGE -> {
                            assertContains(body, """"conversationId":"$conversationId"""")
                            assertContains(body, """"text":"$messageText"""")
                        }
                        PublicApiOperation.READ_DIRECT_MESSAGES_UP_TO -> assertContains(body, """"sequence":1""")
                        else -> assertEquals("""{"requestId":"$REQUEST_ID"}""", body)
                    }
                }
                respond(requireNotNull(response(op)), HttpStatusCode.fromValue(op.successStatus), json)
            }
            PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
                invokeEveryOperation(api)
            }
            assertEquals(operations.toSet(), calls.toSet())
            assertEquals(10, calls.size)
        }
    }

    @Test
    fun unknownOutcomeAndCrossConversationResultsDoNotBecomeSuccess() = runBlocking<Unit> {
        with(DirectMessageTestWire) {
            val engine = MockEngine { request ->
                when (operation(request.method.value, request.url.encodedPath)) {
                    PublicApiOperation.SEND_DIRECT_MESSAGE -> {
                        respond(
                            """{"error":{"code":"INVALID_INPUT","message":"dm_request_pending","requestId":"synthetic-dm-request"}}""",
                            HttpStatusCode.UnprocessableEntity,
                            json,
                        )
                    }
                    else -> respond(
                        history.replace(conversationId, "dm-" + "7".repeat(32)),
                        HttpStatusCode.OK,
                        json,
                    )
                }
            }
            PublicApiClient("http://127.0.0.1:3001", HttpClient(engine) { configureForPublicApi() }).use { api ->
                val refused = assertFailsWith<PublicApiFailure> {
                    api.sendDirectMessage(SendDirectMessageCommand(REQUEST_ID, messageText, recipientId = other), credential, account)
                }
                assertEquals(422, refused.status)
                assertEquals("dm_request_pending", refused.reason)
                assertFailsWith<InvalidPublicApiPayload> { api.readDirectConversation(conversationId, credential, account) }
            }
        }
    }
}

/** Reused by the installed-client aggregate test to keep its operation coverage exact. */
internal object DirectMessageTestWire {
    const val REQUEST_ID = "11111111-1111-4111-8111-111111111111"
    const val messageText = "合成测试消息"
    const val cursor = "synthetic-dm-cursor+/?"
    val credential = SessionCredential("synthetic-" + "x".repeat(33))
    val account = "user-" + "1".repeat(32)
    val other = "user-" + "2".repeat(32)
    val conversationId = "dm-" + "3".repeat(32)
    private val messageId = "dmsg-" + "4".repeat(32)
    private const val date = "2026-01-01T00:00:00Z"
    private val conversation = """
        {"id":"$conversationId","participant":{"id":"$other","displayName":"合成读者","available":true},
         "state":"active","canSend":true,"sendRefusal":null,"lastMessage":null,
         "unreadCount":0,"muted":false,"hidden":false,"readSequence":1,"createdAt":"$date"}
    """.trimIndent()
    private val message = """
        {"id":"$messageId","conversationId":"$conversationId","sequence":1,"senderId":"$account",
         "text":"$messageText","removed":false,"createdAt":"$date"}
    """.trimIndent()
    val history = """{"conversation":$conversation,"items":[$message],"nextBefore":null}"""

    val operations = listOf(
        PublicApiOperation.LIST_DIRECT_CONVERSATIONS,
        PublicApiOperation.SEND_DIRECT_MESSAGE,
        PublicApiOperation.READ_DIRECT_MESSAGE_UNREAD,
        PublicApiOperation.FIND_DIRECT_CONVERSATION_WITH,
        PublicApiOperation.READ_DIRECT_CONVERSATION,
        PublicApiOperation.HIDE_DIRECT_CONVERSATION,
        PublicApiOperation.UNHIDE_DIRECT_CONVERSATION,
        PublicApiOperation.MUTE_DIRECT_CONVERSATION,
        PublicApiOperation.UNMUTE_DIRECT_CONVERSATION,
        PublicApiOperation.READ_DIRECT_MESSAGES_UP_TO,
    )

    fun operation(method: String, path: String): PublicApiOperation = operations.single { op ->
        op.method == method &&
            op.pathTemplate.replace("{conversationId}", conversationId).replace("{authorId}", other) == path
    }

    fun response(op: PublicApiOperation): String? = when (op) {
        PublicApiOperation.LIST_DIRECT_CONVERSATIONS -> """{"items":[$conversation],"nextCursor":null}"""
        PublicApiOperation.SEND_DIRECT_MESSAGE -> message
        PublicApiOperation.READ_DIRECT_MESSAGE_UNREAD -> """{"unreadConversations":0}"""
        PublicApiOperation.FIND_DIRECT_CONVERSATION_WITH -> """{"conversation":$conversation}"""
        PublicApiOperation.READ_DIRECT_CONVERSATION -> history
        PublicApiOperation.HIDE_DIRECT_CONVERSATION -> conversation.replace(""""hidden":false""", """"hidden":true""")
        PublicApiOperation.MUTE_DIRECT_CONVERSATION -> conversation.replace(""""muted":false""", """"muted":true""")
        PublicApiOperation.UNHIDE_DIRECT_CONVERSATION, PublicApiOperation.UNMUTE_DIRECT_CONVERSATION,
        PublicApiOperation.READ_DIRECT_MESSAGES_UP_TO -> conversation
        else -> null
    }

    suspend fun invokeEveryOperation(api: PublicApiClient) {
        api.listDirectConversations(credential, account, cursor)
        api.sendDirectMessage(SendDirectMessageCommand(REQUEST_ID, messageText, conversationId = conversationId), credential, account)
        api.readDirectMessageUnread(credential, account)
        api.findDirectConversationWith(other, credential, account)
        api.readDirectConversation(conversationId, credential, account, before = 2)
        api.hideDirectConversation(conversationId, REQUEST_ID, credential, account)
        api.unhideDirectConversation(conversationId, REQUEST_ID, credential, account)
        api.muteDirectConversation(conversationId, REQUEST_ID, credential, account)
        api.unmuteDirectConversation(conversationId, REQUEST_ID, credential, account)
        api.readDirectMessagesUpTo(conversationId, DirectMessageReadCommand(REQUEST_ID, 1), credential, account)
    }
}
