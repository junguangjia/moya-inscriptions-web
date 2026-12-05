package com.artvenn.app.messages

import com.artvenn.model.DirectConversation
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectConversationParticipant
import com.artvenn.model.DirectConversationState
import com.artvenn.model.DirectMessage
import com.artvenn.model.DirectMessagePage
import com.artvenn.model.DirectMessageReadCommand
import com.artvenn.model.NotificationCursor
import com.artvenn.model.NotificationFilter
import com.artvenn.model.NotificationObservation
import com.artvenn.model.NotificationPage
import com.artvenn.model.NotificationUnread
import com.artvenn.model.SendDirectMessageCommand
import com.artvenn.network.PublicApiUnreachable
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val owner = "user-" + "1".repeat(32)
private val other = "user-" + "2".repeat(32)
private val conversationId = "dm-" + "3".repeat(32)
private val messageId = "dmsg-" + "4".repeat(32)
private const val instant = "2026-12-04T00:00:00Z"
private const val key = "123e4567-e89b-42d3-a456-426614174000"

@OptIn(ExperimentalCoroutinesApi::class)
class MessageCenterModelTest {
    @Test
    fun inboxStartsWithConversationsAndEachIncomingTabUsesItsOwnWebCategory() = runTest {
        val source = FakeMessages()
        val model = MessageCenterModel(source, backgroundScope) { key }
        model.setActive(true)
        runCurrent()
        val actor = checkNotNull(model.state.value.actor)
        assertEquals(MessageSection.DIRECT, model.state.value.section)
        assertEquals(listOf(source.conversation), model.state.value.conversations)
        assertNull(model.state.value.observation)

        model.changeSection(actor, MessageSection.REACTIONS)
        runCurrent()
        model.changeSection(actor, MessageSection.COMMENTS)
        runCurrent()
        model.selectCommentTab(actor, MessageCommentTab.MENTIONS)
        runCurrent()
        model.selectCommentTab(actor, MessageCommentTab.SENT)
        runCurrent()

        assertEquals(listOf(NotificationFilter.ALL, NotificationFilter.LIKES, NotificationFilter.COMMENTS,
            NotificationFilter.MENTIONS), source.filters)
        assertNull(model.state.value.observation)
    }

    @Test
    fun uncertainSendKeepsExactCommandAndAckInvalidatesOldComposer() = runTest {
        val source = FakeMessages()
        val model = MessageCenterModel(source, backgroundScope) { key }
        model.setActive(true)
        runCurrent()
        val actor = checkNotNull(model.state.value.actor)
        model.changeSection(actor, MessageSection.DIRECT)
        runCurrent()
        model.openConversation(actor, source.conversation)
        runCurrent()
        val target = checkNotNull(model.state.value.target)
        val revision = model.state.value.draftRevision

        model.edit(actor, target, revision, "合成私信")
        model.send(actor, target, revision)
        runCurrent()
        assertTrue(model.state.value.pendingSend)
        assertEquals(MessageIssue.UNKNOWN_SEND, model.state.value.issue)
        model.edit(actor, target, revision, "其他合成文字")
        model.send(actor, target, revision)
        runCurrent()
        assertEquals(listOf("合成私信", "合成私信"), source.writes.map { it.text })
        assertEquals(listOf(key, key), source.writes.map { it.requestId })
        assertFalse(model.state.value.pendingSend)
        assertEquals("", model.state.value.draft)

        // A field callback still queued from the old composer cannot restore delivered text.
        model.edit(actor, target, revision, "合成私信")
        assertEquals("", model.state.value.draft)
    }

    @Test
    fun staleActorCannotAccessOrMutateTheNextOwnersInbox() = runTest {
        val source = FakeMessages()
        val model = MessageCenterModel(source, backgroundScope)
        model.setActive(true)
        runCurrent()
        val old = checkNotNull(model.state.value.actor)
        model.changeSection(old, MessageSection.COMMENTS)
        runCurrent()
        val oldObservation = checkNotNull(model.state.value.observation)
        source.identity.value = confirmed(other, 2)
        runCurrent()

        model.markNotifications(old, oldObservation)
        model.openConversation(old, source.conversation)
        runCurrent()
        assertNull(model.state.value.target)
        assertTrue(source.marks.isEmpty())
        assertEquals(other, model.state.value.actor?.accountId)
    }
}

private fun confirmed(account: String, epoch: Long) =
    IdentityState(account, null, IdentityStatus.CONFIRMED, epoch, epoch)

private class FakeMessages : MessageSources {
    override val identity = MutableStateFlow(confirmed(owner, 1))
    val writes = mutableListOf<SendDirectMessageCommand>()
    val marks = mutableListOf<NotificationObservation>()
    val filters = mutableListOf<NotificationFilter>()
    val conversation = DirectConversation(
        conversationId, DirectConversationParticipant(other, "合成读者", true),
        DirectConversationState.ACTIVE, true, null, null, 0, false, false, 0, instant,
    )

    override suspend fun notifications(actor: MessageActor, filter: NotificationFilter, cursor: NotificationCursor?): NotificationPage {
        filters += filter
        return NotificationPage(emptyList(), null, NotificationObservation("synthetic-observation"), NotificationUnread(0, 0, 0, 0))
    }

    override suspend fun markNotifications(actor: MessageActor, observation: NotificationObservation) {
        marks += observation
    }

    override suspend fun followers(actor: MessageActor, page: Long) =
        com.artvenn.model.AuthorPeoplePage(emptyList(), 0, page, 20)

    override fun notificationSignals(actor: MessageActor) = emptyFlow<Unit>()

    override suspend fun conversations(actor: MessageActor, cursor: String?) =
        DirectConversationPage(listOf(conversation), null)

    override suspend fun lookup(actor: MessageActor, recipient: String) = conversation

    override suspend fun history(actor: MessageActor, conversation: String, before: Long?): DirectMessagePage =
        DirectMessagePage(
            this.conversation,
            if (writes.size == 2) listOf(DirectMessage(messageId, conversation, 1, owner, writes.last().text, false, instant)) else emptyList(),
            null,
        )

    override suspend fun send(actor: MessageActor, request: SendDirectMessageCommand): DirectMessage {
        writes += request
        if (writes.size == 1) throw PublicApiUnreachable()
        return DirectMessage(messageId, conversationId, 1, owner, request.text, false, instant)
    }

    override suspend fun markConversation(actor: MessageActor, conversation: String, command: DirectMessageReadCommand) =
        this.conversation.copy(readSequence = command.sequence)

    override suspend fun conversationAction(actor: MessageActor, conversation: String, requestId: String, action: ConversationAction) =
        this.conversation
}
