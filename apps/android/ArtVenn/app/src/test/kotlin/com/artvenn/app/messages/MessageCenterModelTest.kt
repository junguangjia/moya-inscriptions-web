package com.artvenn.app.messages

import com.artvenn.app.R
import com.artvenn.app.discussion.DiscussionHighlight
import com.artvenn.app.discussion.DiscussionPaneModel
import com.artvenn.app.discussion.FakeDiscussionSources
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellState
import com.artvenn.app.shell.ShellStateCodec
import com.artvenn.model.ContentTarget
import com.artvenn.model.DirectConversation
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.model.NotificationItem
import com.artvenn.model.NotificationReason
import com.artvenn.model.PublicUserProfile
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectConversationParticipant
import com.artvenn.model.DirectConversationState
import com.artvenn.model.DirectMessage
import com.artvenn.model.DirectMessagePage
import com.artvenn.model.DirectMessagePreview
import com.artvenn.model.DirectMessageReadCommand
import com.artvenn.model.NotificationCursor
import com.artvenn.model.NotificationFilter
import com.artvenn.model.NotificationObservation
import com.artvenn.model.NotificationPage
import com.artvenn.model.NotificationUnread
import com.artvenn.model.SendDirectMessageCommand
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.PublicApiUnreachable
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.advanceTimeBy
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
    private val row = NotificationItem(
        "notification-" + "a".repeat(32), NotificationReason.LIKE, true,
        DiscussionTarget(DiscussionTargetType.WORK, "work-" + "a".repeat(32)), null,
        listOf(PublicUserProfile(other, "actor-one", "甲", "合成斋"), PublicUserProfile(owner, "actor-two", "乙")),
        9, "合成摘要", instant, false, NotificationObservation("synthetic-row"),
    )

    @Test
    fun groupedActivityUsesFirstProfileAndOnlyReportsAdditionalActorsWhenNeeded() {
        assertEquals(other, row.activityProfile())
        assertEquals(R.string.activity_more_people, row.activityCountLabel())
        assertNull(row.copy(actorCount = 2L).activityCountLabel())
        val anonymous = row.copy(actors = emptyList())
        assertNull(anonymous.activityProfile())
        assertEquals(R.string.activity_people, anonymous.activityCountLabel())
        val article = row.copy(target = DiscussionTarget(DiscussionTargetType.ARTICLE, "article-" + "a".repeat(32)))
        assertTrue(article.copy(commentId = "comment").canOpenActivity())
        for (item in listOf(article, row.copy(available = false), row.copy(target = null))) {
            assertFalse(item.canOpenActivity())
            assertNull(item.activityProfile())
            assertNull(item.activityCountLabel())
        }
    }

    @Test
    fun newUnreadDuringVisitIsAcknowledgedOnlyOnConfirmedTargetNotProfileOrReturn() = runTest {
        val source = FakeMessages()
        val model = MessageCenterModel(source, backgroundScope)
        model.setActive(true)
        runCurrent()
        val actor = checkNotNull(model.state.value.actor)
        model.changeSection(actor, MessageSection.REACTIONS)
        runCurrent()
        val unread = row.copy(unread = true)
        source.first = listOf(unread)
        model.refresh(actor)
        runCurrent()
        assertTrue(model.currentRow(actor, unread))
        assertEquals(other, unread.activityProfile())
        model.setActive(false)
        model.setActive(true)
        runCurrent()
        assertTrue(source.marks.isEmpty())
        assertEquals(0, source.confirmations)
        val opened = mutableListOf<ShellAction.OpenNotificationTarget>()
        model.openActivity(actor, unread) { opened += it }
        model.openActivity(actor, unread) { opened += it }
        runCurrent()
        assertEquals(unread.target, opened.single().target)
        assertNull(opened.single().jump)
        assertEquals(1, source.confirmations)
        assertEquals(listOf(unread.observation), source.marks)
    }

    @Test
    fun missingContentDisablesBothActionsAndStaleCallbacksCannotNavigateOrMark() = runTest {
        val source = FakeMessages()
        val model = MessageCenterModel(source, backgroundScope)
        model.setActive(true)
        runCurrent()
        val actor = checkNotNull(model.state.value.actor)
        model.changeSection(actor, MessageSection.REACTIONS)
        runCurrent()
        val unread = row.copy(unread = true)
        source.first = listOf(unread)
        source.available = false
        model.refresh(actor)
        runCurrent()
        model.openActivity(actor, unread) { error("Unexpected navigation") }
        runCurrent()
        val hidden = checkNotNull(model.state.value.notifications).single()
        assertNull(hidden.activityProfile())
        assertTrue(hidden.actors.isEmpty())
        assertEquals("", hidden.text)
        assertFalse(model.currentRow(actor, unread))
        source.identity.value = confirmed(other, 2)
        model.openActivity(actor, unread) { error("Stale account") }
        runCurrent()
        assertTrue(source.marks.isEmpty())
        assertEquals(1, source.confirmations)
    }

    @Test
    fun returningRevalidatesTheLoadedTailAndDefersCommentAcknowledgementToLocation() = runTest {
        val tail = row.copy(id = "notification-" + "b".repeat(32), commentId = "target-reply", reason = NotificationReason.REPLY,
            target = DiscussionTarget(DiscussionTargetType.CATALOG, "synthetic-catalog"))
        val source = FakeMessages().apply {
            first = listOf(row)
            second = listOf(tail)
        }
        val model = MessageCenterModel(source, backgroundScope)
        model.setActive(true)
        runCurrent()
        val actor = checkNotNull(model.state.value.actor)
        model.changeSection(actor, MessageSection.COMMENTS)
        runCurrent()
        model.loadMore(actor)
        runCurrent()
        val opened = mutableListOf<ShellAction.OpenNotificationTarget>()
        val comments = FakeDiscussionSources().apply { identity.value = source.identity.value }
        model.openActivity(actor, tail, lazy { comments }) { opened += it }
        runCurrent()
        assertEquals(tail.target, opened.single().target)
        assertNull(checkNotNull(opened.single().jump).observation)
        model.setActive(false)
        source.second = listOf(tail.copy(text = "更新后的摘要", unread = true))
        model.setActive(true)
        runCurrent()
        assertEquals(source.first + source.second, model.state.value.notifications)
        assertTrue(source.marks.isEmpty())
        assertFalse(model.currentRow(actor, tail))
        assertEquals(0, source.confirmations)
    }

    @Test
    fun commentIsLocatedOnceBeforeNavigationAndItsObservationWaitsForTheVisibleDiscussion() = runTest {
        val source = FakeMessages()
        val model = MessageCenterModel(source, backgroundScope)
        model.setActive(true)
        runCurrent()
        val actor = checkNotNull(model.state.value.actor)
        model.changeSection(actor, MessageSection.COMMENTS)
        runCurrent()
        val comments = FakeDiscussionSources().apply { identity.value = source.identity.value }
        val target = DiscussionTarget(DiscussionTargetType.CATALOG, "synthetic-catalog")
        val unread = row.copy(target = target, reason = NotificationReason.REPLY, commentId = "target-reply", unread = true)
        source.first = listOf(unread)
        model.refresh(actor)
        runCurrent()
        val opened = mutableListOf<ShellAction.OpenNotificationTarget>()
        repeat(2) { model.openActivity(actor, unread, lazy { comments }) { opened += it } }
        runCurrent()
        val action = opened.single()
        val jump = checkNotNull(action.jump)
        assertEquals(unread.observation, jump.observation)
        assertTrue(source.marks.isEmpty())
        val inbox = ShellReducer.reduce(ShellState(), ShellAction.OpenMessages)
        val saved = ShellStateCodec.encode(ShellReducer.reduce(inbox, action))
        assertFalse(saved.contains("target-reply"))
        assertFalse(saved.contains(unread.observation.value))
        model.setActive(false)
        val detail = DiscussionPaneModel(comments, action.target, backgroundScope, jump = jump)
        runCurrent()
        assertEquals(DiscussionHighlight("older", "target-reply"), detail.state.value.highlight)
        assertTrue(detail.hasUnmarkedObservation())
        assertNull(jump.takeLocation())
        assertEquals(listOf(1L to null, 2L to listOf("hot")), comments.reads)
        assertEquals(listOf(listOf("hot")), comments.locates)
        assertEquals(listOf("older" to 3L), comments.replyReads)
        detail.observationMarked()
        assertFalse(detail.hasUnmarkedObservation())
    }

    @Test
    fun goneAndDisappearingRepliesStayInTheInboxWithoutOpeningOrAcknowledging() = runTest {
        val source = FakeMessages()
        val model = MessageCenterModel(source, backgroundScope)
        model.setActive(true)
        runCurrent()
        val actor = checkNotNull(model.state.value.actor)
        model.changeSection(actor, MessageSection.COMMENTS)
        runCurrent()
        for (id in listOf("deleted-reply", "vanished-reply")) {
            val comments = FakeDiscussionSources().apply {
                identity.value = source.identity.value
                deletedIds += "deleted-reply"
            }
            val unread = row.copy(reason = NotificationReason.REPLY, commentId = id, unread = true,
                target = DiscussionTarget(DiscussionTargetType.CATALOG, "synthetic-catalog"))
            source.first = listOf(unread)
            model.refresh(actor)
            runCurrent()
            model.openActivity(actor, unread, lazy { comments }) { error("Missing reply reached the reader") }
            runCurrent()
            val hidden = checkNotNull(model.state.value.notifications).single()
            assertFalse(hidden.canOpenActivity())
            assertNull(hidden.activityProfile())
            assertTrue(hidden.actors.isEmpty() && hidden.text.isEmpty())
            assertEquals(1, comments.reads.count { it.first == 1L })
            assertEquals(1, comments.locates.size)
            assertTrue(source.marks.isEmpty())
        }
    }

    @Test
    fun aLookupReturningThePreviousPeerCannotPopulateOrSendToTheWrongConversation() = runTest {
        val source = FakeMessages()
        val model = MessageCenterModel(source, backgroundScope)
        model.setActive(true)
        runCurrent()
        val actor = checkNotNull(model.state.value.actor)
        val desired = "user-" + "3".repeat(32)
        model.enterRecipient(actor, desired, "新收件人")
        runCurrent()
        val state = model.state.value
        assertEquals(desired, state.target?.recipientId)
        assertNull(state.conversation)
        assertNull(state.history)
        assertFalse(state.canCompose())
        assertEquals(MessageIssue.LOAD, state.issue)
        assertTrue(source.writes.isEmpty())
    }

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
    fun unknownSendCanRetryTheSameIntentAfterHistoryIsRefused() = runTest {
        val source = FakeMessages()
        val model = MessageCenterModel(source, backgroundScope) { key }
        model.setActive(true)
        runCurrent()
        val actor = checkNotNull(model.state.value.actor)
        model.openConversation(actor, source.conversation)
        runCurrent()
        val target = checkNotNull(model.state.value.target)
        model.edit(actor, target, 0L, "合成私信")
        source.historyRefused = true
        model.send(actor, target, 0L)
        runCurrent()
        assertNull(model.state.value.history)
        assertTrue(model.state.value.pendingSend)
        assertTrue(model.state.value.canCompose())
        assertEquals(1, source.writes.size)
        source.historyRefused = false
        model.send(actor, target, 0L)
        runCurrent()
        assertEquals(listOf(key, key), source.writes.map { it.requestId })
        assertFalse(model.state.value.pendingSend)
        model.closeConversation(actor, checkNotNull(model.state.value.target))
        assertNull(model.state.value.target)
    }

    @Test
    fun recheckingTheSameAccountHidesTextButRetainsTheGapBoundary() = runTest {
        val source = FakeMessages().apply { newest = 30L }
        val model = MessageCenterModel(source, backgroundScope) { key }
        model.startWithRecipient(other, "合成读者")
        model.setActive(true)
        runCurrent()
        source.identity.value = confirmed(owner, 1).copy(status = IdentityStatus.CHECKING, sequence = 2)
        runCurrent()
        assertNull(model.state.value.history)
        assertEquals(30L, model.state.value.historyGap)
        source.newest = 71L
        source.identity.value = confirmed(owner, 1).copy(sequence = 2)
        runCurrent()
        val state = model.state.value
        assertTrue(state.history.orEmpty().any { it.sequence == 31L })
        assertNull(state.historyGap)
        assertTrue(source.readReceipts.isEmpty())
    }

    @Test
    fun refreshingMoreThanOnePageFillsTheMiddleAndReplacesRemovedMessages() = runTest {
        for (incoming in listOf(1L, 29L, 30L, 31L, 41L, 75L)) {
            val source = FakeMessages().apply { newest = 30 }
            val model = MessageCenterModel(source, backgroundScope)
            model.startWithRecipient(other, "合成读者")
            model.setActive(true)
            runCurrent()
            val actor = checkNotNull(model.state.value.actor)
            assertTrue(source.filters.isEmpty())
            assertEquals(0, source.inboxReads)
            assertEquals(30, model.state.value.history?.size)
            source.newest = 30 + incoming
            model.refresh(actor)
            runCurrent()
            assertEquals((30 + incoming downTo 1L).toList(), model.state.value.history?.map { it.sequence })
            assertNull(model.state.value.nextBefore)
            assertNull(model.state.value.historyGap)
            assertTrue(source.readReceipts.isEmpty())
            source.removed = 30 + incoming
            model.refresh(actor)
            runCurrent()
            val head = checkNotNull(model.state.value.history).first()
            assertTrue(head.removed)
            assertNull(head.text)
            assertEquals((30 + incoming).toInt(), model.state.value.history?.size)
            model.setActive(false)
        }
    }

    @Test
    fun failedBridgeKeepsCursorAndDraftAndLongGapsUseTheNewCursorWithoutAutoReading() = runTest {
        val source = FakeMessages().apply { newest = 30 }
        val model = MessageCenterModel(source, backgroundScope) { key }
        model.startWithRecipient(other, "合成读者")
        model.setActive(true)
        runCurrent()
        val actor = checkNotNull(model.state.value.actor)
        val target = checkNotNull(model.state.value.target)
        model.edit(actor, target, 0L, "尚未发送")
        source.newest = 161
        source.failedBefore = 132
        model.refresh(actor)
        runCurrent()
        assertEquals(MessageIssue.LOAD, model.state.value.issue)
        assertEquals(30, model.state.value.history?.size)
        source.failedBefore = null
        model.retry(actor)
        runCurrent()
        assertEquals(72L, model.state.value.nextBefore)
        assertEquals(30L, model.state.value.historyGap)
        model.markConversation(actor, target, 161)
        model.send(actor, target, 0L)
        runCurrent()
        assertTrue(source.writes.isEmpty())
        assertTrue(source.readReceipts.isEmpty())
        repeat(3) { model.loadMore(actor); runCurrent() }
        assertEquals((161L downTo 1L).toList(), model.state.value.history?.map { it.sequence })
        assertNull(model.state.value.nextBefore)
        assertNull(model.state.value.historyGap)
        assertEquals("尚未发送", model.state.value.draft)
        assertTrue(source.readReceipts.isEmpty())
    }

    @Test
    fun inboxPreviewShowsOnlyTheConfirmedReadersPageDuringRevalidation() = runTest {
        val source = FakeMessages()
        val revisions = MutableStateFlow(0L)
        var now = 0L
        val previews = ConversationPreviews(backgroundScope, source.identity, revisions) { now }
        source.previews = previews
        val firstModel = MessageCenterModel(source, backgroundScope)
        firstModel.setActive(true)
        runCurrent()
        firstModel.setActive(false)
        val actor = checkNotNull(firstModel.state.value.actor)
        val second = MessageCenterModel(source, backgroundScope)
        second.setActive(true)
        assertEquals(listOf(source.conversation), second.state.value.conversations)
        runCurrent()
        assertEquals(1, source.inboxReads)
        assertFalse(second.state.value.loading)
        assertTrue(source.readReceipts.isEmpty())
        assertNull(previews.peek(MessageActor(other, actor.revision)))
        assertNull(previews.peek(MessageActor(owner, actor.revision + 1)))
        now = 30_000L
        assertEquals(listOf(source.conversation), previews.peek(actor)?.items)
        now = 60_000L
        assertNull(previews.peek(actor))
        second.refresh(actor)
        runCurrent()
        assertEquals(listOf(source.conversation), previews.peek(actor)?.items)
        source.inboxRefused = true
        revisions.value++
        assertNull(previews.peek(actor))
        runCurrent()
        assertEquals(MessageIssue.ACCESS, second.state.value.issue)
        assertNull(second.state.value.conversations)
        assertNull(previews.peek(actor))
    }

    @Test
    fun openingInboxAdoptsWarmupEvenWhenTheShellJustCancelledItsWaiter() = runTest {
        val source = FakeMessages()
        val actor = checkNotNull(source.identity.value.messageActor())
        source.previews = ConversationPreviews(backgroundScope, source.identity, MutableStateFlow(0L)) { 0L }
        val gate = CompletableDeferred<Unit>()
        source.inboxGate = gate
        val warmup = launch { source.prepareInbox(actor) }
        runCurrent()
        assertEquals(1, source.inboxReads)
        assertTrue(source.filters.isEmpty())
        warmup.cancel()
        runCurrent()
        val model = MessageCenterModel(source, backgroundScope)
        model.setActive(true)
        runCurrent()
        assertEquals(1, source.inboxReads)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(source.conversation), model.state.value.conversations)
        assertFalse(model.state.value.loading)
        assertTrue(source.readReceipts.isEmpty())
        assertEquals(0, source.historyReads)
        assertTrue(source.writes.isEmpty())
        model.refresh(actor)
        runCurrent()
        assertEquals(2, source.inboxReads)
    }

    @Test
    fun returningFromCommentsOrHistoryCannotResurrectAnExpiredPrivatePage() = runTest {
        for (fromHistory in listOf(false, true)) {
            val source = FakeMessages()
            var now = 0L
            source.previews = ConversationPreviews(backgroundScope, source.identity, MutableStateFlow(0L)) { now }
            val actor = checkNotNull(source.identity.value.messageActor())
            val model = MessageCenterModel(source, backgroundScope)
            model.setActive(true)
            runCurrent()
            assertEquals(listOf(source.conversation), model.state.value.conversations)
            if (fromHistory) model.openConversation(actor, source.conversation)
            else model.changeSection(actor, MessageSection.COMMENTS)
            runCurrent()
            assertNull(model.state.value.conversations)
            now = 60_001
            source.offline = true
            if (fromHistory) model.closeConversation(actor, checkNotNull(model.state.value.target))
            else model.changeSection(actor, MessageSection.DIRECT)
            assertNull(model.state.value.conversations)
            runCurrent()
            assertNull(model.state.value.conversations)
            assertEquals(MessageIssue.LOAD, model.state.value.issue)
        }
    }

    @Test
    fun firstFrameHasAnOlderPageWithoutShowingLoadingAndARefusalClearsIt() = runTest {
        val source = FakeMessages()
        var now = 0L
        val actor = checkNotNull(source.identity.value.messageActor())
        val cache = ConversationPreviews(backgroundScope, source.identity, MutableStateFlow(0L)) { now }
        source.previews = cache
        source.prepareInbox(actor)
        now = 45_000L
        val gate = CompletableDeferred<Unit>()
        source.inboxGate = gate
        val model = MessageCenterModel(source, backgroundScope)
        assertEquals(listOf(source.conversation), model.state.value.conversations)
        model.setActive(true)
        runCurrent()
        assertFalse(model.state.value.loading)
        assertEquals(2, source.inboxReads)
        source.inboxRefused = true
        gate.complete(Unit)
        runCurrent()
        assertNull(model.state.value.conversations)
        assertNull(cache.peek(actor))
        assertEquals(MessageIssue.ACCESS, model.state.value.issue)
    }

    @Test
    fun preparationCannotCrossBackgroundOrSameAccountReconfirmation() = runTest {
        val source = FakeMessages()
        var visible = false
        val cache = ConversationPreviews(
            backgroundScope, source.identity, MutableStateFlow(0L), foreground = { visible },
        ) { 0L }
        source.previews = cache
        val actor = checkNotNull(source.identity.value.messageActor())
        source.prepareInbox(actor)
        assertEquals(0, source.inboxReads)
        visible = true
        val gate = CompletableDeferred<Unit>()
        source.inboxGate = gate
        launch { source.prepareInbox(actor) }
        runCurrent()
        assertEquals(1, source.inboxReads)
        visible = false
        cache.clear()
        gate.complete(Unit)
        runCurrent()
        visible = true
        assertNull(cache.peek(actor))
        source.prepareInbox(actor)
        val model = MessageCenterModel(source, backgroundScope)
        model.setActive(true)
        runCurrent()
        val oldPage = model.state.value
        assertEquals(2, source.inboxReads)
        source.identity.value = confirmed(owner, 1L).copy(sequence = 2L)
        assertFalse(model.mayDisplay(oldPage))
        assertNull(cache.peek(actor))
        runCurrent()
        assertEquals(3, source.inboxReads)
        model.onBackground()
        visible = false
        cache.clear()
        assertFalse(model.mayDisplay(model.state.value))
        assertNull(model.state.value.conversations)
        assertNull(cache.peek(actor))
    }

    @Test
    fun lateWarmupCannotWriteAfterBlockAndNonConfirmedIdentitiesCannotStart() = runTest {
        val source = FakeMessages()
        val actor = checkNotNull(source.identity.value.messageActor())
        val revisions = MutableStateFlow(0L)
        val cache = ConversationPreviews(backgroundScope, source.identity, revisions) { 0L }
        source.previews = cache
        val gate = CompletableDeferred<Unit>()
        source.inboxGate = gate
        launch { source.prepareInbox(actor) }
        runCurrent()
        revisions.value++
        gate.complete(Unit)
        runCurrent()
        assertNull(cache.peek(actor))
        source.identity.value = confirmed(owner, 1).copy(status = IdentityStatus.CHECKING, sequence = 2L)
        source.prepareInbox(actor)
        source.identity.value = confirmed(other, 2L)
        source.prepareInbox(actor)
        assertEquals(1, source.inboxReads)
        assertTrue(source.filters.isEmpty())
        assertEquals(0, source.historyReads)
        assertTrue(source.readReceipts.isEmpty())
    }

    @Test
    fun outstandingPreviewReadsCannotRepopulateAfterMutationOrIdentityCheck() = runTest {
        val source = FakeMessages()
        val previews = ConversationPreviews(backgroundScope, source.identity, MutableStateFlow(0L)) { 0L }
        val actor = checkNotNull(source.identity.value.messageActor())
        val page = DirectConversationPage(listOf(source.conversation), null)
        val read = previews.begin(actor)
        previews.clear()
        previews.put(read, page)
        assertNull(previews.peek(actor))
        val pending = previews.begin(actor)
        source.identity.value = source.identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2L)
        previews.put(pending, page)
        assertNull(previews.peek(actor))
        source.identity.value = confirmed(owner, 2L)
        previews.put(pending, page)
        assertNull(previews.peek(checkNotNull(source.identity.value.messageActor())))
    }

    @Test
    fun openingUsesCurrentSummaryImmediatelyWithoutInventingHistoryOrReadAuthority() = runTest {
        val source = FakeMessages().withPreview()
        val model = MessageCenterModel(source, backgroundScope)
        model.setActive(true)
        runCurrent()
        val actor = checkNotNull(model.state.value.actor)
        val gate = CompletableDeferred<Unit>()
        source.historyGate = gate
        val stale = source.conversation.copy(lastMessage = null)
        model.openConversation(actor, stale)
        val opened = model.state.value
        assertEquals("合成内容2", opened.opening?.row?.lastMessage?.text)
        assertEquals(source.conversation.participant, opened.opening?.row?.participant)
        assertNull(opened.history)
        assertNull(opened.conversation)
        val target = checkNotNull(opened.target)
        model.edit(actor, target, 0, "输入中")
        model.markConversation(actor, target, 2)
        model.send(actor, target, 0)
        runCurrent()
        assertEquals(0, source.lookupReads)
        assertEquals(1, source.historyReads)
        assertTrue(source.readReceipts.isEmpty() && source.writes.isEmpty())
        source.removed = 2
        gate.complete(Unit)
        runCurrent()
        assertNull(model.state.value.opening)
        assertTrue(checkNotNull(model.state.value.history).first().removed)
        assertEquals("输入中", model.state.value.draft)
    }

    @Test
    fun onlyExplicitlyOpenedHistoryIsBrieflyReusedAndNeverMergedIntoFreshRows() = runTest {
        val source = FakeMessages().withPreview()
        val model = MessageCenterModel(source, backgroundScope)
        val actor = checkNotNull(model.state.value.actor)
        model.setActive(true)
        runCurrent()
        assertEquals(0, source.historyReads)
        fun open() = model.openConversation(actor, source.conversation)
        fun leave() = model.closeConversation(actor, checkNotNull(model.state.value.target))
        open()
        runCurrent()
        leave()
        runCurrent()
        open()
        assertEquals(listOf(2L, 1L), model.state.value.opening?.recent?.map { it.sequence })
        assertNull(model.state.value.history)
        source.removed = 1
        runCurrent()
        assertTrue(checkNotNull(model.state.value.history).last().removed)
        assertNull(model.state.value.opening)
        leave()
        runCurrent()
        advanceTimeBy(20_001)
        open()
        assertTrue(checkNotNull(model.state.value.opening).recent.isEmpty())
        assertTrue(source.readReceipts.isEmpty() && source.writes.isEmpty())
    }

    @Test
    fun aFreshMatchingInboxSkipsRecipientLookupButNeverPrefetchesPrivateHistory() = runTest {
        val source = FakeMessages().withPreview()
        source.previews = ConversationPreviews(backgroundScope, source.identity, MutableStateFlow(0L)) { 0L }
        val actor = checkNotNull(source.identity.value.messageActor())
        source.prepareInbox(actor)
        assertEquals(0, source.historyReads)
        val model = MessageCenterModel(source, backgroundScope)
        model.startWithRecipient(other, "读者")
        source.historyGate = CompletableDeferred()
        model.setActive(true)
        runCurrent()
        assertEquals(0, source.lookupReads)
        assertEquals(1, source.historyReads)
        assertEquals(source.conversation, model.state.value.opening?.row)
        source.identity.value = confirmed("user-" + "9".repeat(32), 2L)
        runCurrent()
        source.historyGate?.complete(Unit)
        runCurrent()
        assertNull(model.state.value.target)
        assertNull(model.state.value.opening)
        assertNull(model.state.value.history)
        assertTrue(source.readReceipts.isEmpty())
    }

    @Test
    fun staleAndBlockedRowsCannotProvidePreviewTextAndDenialsRemoveTheOpening() = runTest {
        val source = FakeMessages().withPreview()
        val model = MessageCenterModel(source, backgroundScope)
        val actor = checkNotNull(model.state.value.actor)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, source.conversation.copy(id = "dm-" + "8".repeat(32)))
        assertNull(model.state.value.target)
        source.historyRefused = true
        model.openConversation(actor, source.conversation)
        assertTrue(model.state.value.opening != null)
        runCurrent()
        assertEquals(MessageIssue.ACCESS, model.state.value.issue)
        assertNull(model.state.value.opening)
        model.closeConversation(actor, checkNotNull(model.state.value.target))
        source.conversation = source.conversation.copy(sendRefusal = com.artvenn.model.DirectMessageSendRefusal.BLOCKED)
        runCurrent()
        model.openConversation(actor, source.conversation)
        assertNull(model.state.value.opening)
    }

    @Test
    fun removedLatestMessageCannotReappearFromThePreviouslyFreshInbox() = runTest {
        val source = FakeMessages().withPreview()
        val cache = ConversationPreviews(backgroundScope, source.identity, MutableStateFlow(0L)) { 0L }
        source.previews = cache
        val model = MessageCenterModel(source, backgroundScope)
        val actor = checkNotNull(model.state.value.actor)
        model.setActive(true)
        runCurrent()
        val old = source.conversation
        source.conversation = old.copy(lastMessage = checkNotNull(old.lastMessage).copy(removed = true, text = null))
        source.removed = 2L
        model.openConversation(actor, old)
        runCurrent()
        assertNull(cache.peek(actor))
        model.closeConversation(actor, checkNotNull(model.state.value.target))
        runCurrent()
        assertEquals(2, source.inboxReads)
        model.openConversation(actor, old)
        val opening = checkNotNull(model.state.value.opening)
        assertNull(opening.row.lastMessage?.text)
        assertTrue(opening.recent.first().removed)
        assertNull(opening.recent.first().text)
    }

    @Test
    fun slowReadCannotExtendTheLifetimeOfAnAlreadyReopenedHistory() = runTest {
        val source = FakeMessages().withPreview()
        val model = MessageCenterModel(source, backgroundScope)
        val actor = checkNotNull(model.state.value.actor)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, source.conversation)
        runCurrent()
        model.closeConversation(actor, checkNotNull(model.state.value.target))
        runCurrent()
        source.historyGate = CompletableDeferred()
        model.openConversation(actor, source.conversation)
        assertEquals(2, model.state.value.opening?.recent?.size)
        advanceTimeBy(20_001)
        assertTrue(checkNotNull(model.state.value.opening).recent.isEmpty())
        assertNull(model.state.value.history)
        assertTrue(source.readReceipts.isEmpty())
        model.onBackground()
        assertNull(model.state.value.opening)
        source.historyGate?.complete(Unit)
        runCurrent()
        assertNull(model.state.value.history)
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

internal class FakeMessages : MessageSources {
    override var previews: ConversationPreviews? = null
    var newest: Long? = null
    var removed: Long? = null
    var failedBefore: Long? = null
    val readReceipts = mutableListOf<Long>()
    var inboxReads = 0
    var inboxGate: CompletableDeferred<Unit>? = null
    var historyReads = 0
    val historyCursors = mutableListOf<Long?>()
    var lookupReads = 0
    var historyGate: CompletableDeferred<Unit>? = null
    var inboxRefused = false
    var offline = false
    var historyRefused = false
    override val identity = MutableStateFlow(confirmed(owner, 1))
    val writes = mutableListOf<SendDirectMessageCommand>()
    val marks = mutableListOf<NotificationObservation>()
    val filters = mutableListOf<NotificationFilter>()
    var conversation = DirectConversation(
        conversationId, DirectConversationParticipant(other, "合成读者", true),
        DirectConversationState.ACTIVE, true, null, null, 0, false, false, 0, instant,
    )

    var first = emptyList<NotificationItem>()
    var second = emptyList<NotificationItem>()
    var confirmations = 0
    var available = true

    override suspend fun confirmContent(actor: MessageActor, target: ContentTarget): Boolean {
        confirmations++
        return available
    }

    override suspend fun notifications(actor: MessageActor, filter: NotificationFilter, cursor: NotificationCursor?): NotificationPage {
        filters += filter
        val rows = if (cursor == null) first else second
        val next = if (cursor == null && second.isNotEmpty()) NotificationCursor("synthetic-next") else null
        return NotificationPage(rows, next, NotificationObservation("synthetic-observation"), NotificationUnread(0, 0, 0, 0))
    }

    override suspend fun markNotifications(actor: MessageActor, observation: NotificationObservation) {
        marks += observation
    }

    override suspend fun followers(actor: MessageActor, page: Long) =
        com.artvenn.model.AuthorPeoplePage(emptyList(), 0, page, 20)

    override fun notificationSignals(actor: MessageActor) = emptyFlow<Unit>()

    override suspend fun conversations(actor: MessageActor, cursor: String?): DirectConversationPage {
        inboxReads++
        inboxGate?.await()
        if (offline) throw PublicApiUnreachable()
        if (inboxRefused) throw PublicApiFailure(403, null)
        return DirectConversationPage(listOf(conversation), null)
    }

    override suspend fun lookup(actor: MessageActor, recipient: String): DirectConversation {
        lookupReads++
        return conversation
    }

    fun withPreview(): FakeMessages = apply {
        newest = 2L
        conversation = conversation.copy(
            lastMessage = DirectMessagePreview(2, other, "合成内容2", false, instant),
            unreadCount = 2,
        )
    }

    override suspend fun history(actor: MessageActor, conversation: String, before: Long?): DirectMessagePage {
        historyReads++
        historyCursors += before
        historyGate?.await()
        if (historyRefused) throw PublicApiFailure(403, null)
        newest?.let { last ->
            if (failedBefore != null && before == failedBefore) throw PublicApiUnreachable()
            val end = before?.minus(1L) ?: last
            val rows = (end downTo maxOf(1L, end - 29L)).map { number ->
                DirectMessage(
                    "dmsg-" + number.toString(16).padStart(32, '0'), conversation, number, other,
                    if (number == removed) null else "合成内容$number", number == removed, instant,
                )
            }
            return DirectMessagePage(this.conversation, rows, if (end > 30) end - 29 else null)
        }
        return DirectMessagePage(
            this.conversation,
            if (writes.size == 2) listOf(DirectMessage(messageId, conversation, 1, owner, writes.last().text, false, instant)) else emptyList(),
            null,
        )
    }

    override suspend fun send(actor: MessageActor, request: SendDirectMessageCommand): DirectMessage {
        writes += request
        if (writes.size == 1) throw PublicApiUnreachable()
        return DirectMessage(messageId, conversationId, 1, owner, request.text, false, instant)
    }

    override suspend fun markConversation(actor: MessageActor, conversation: String, command: DirectMessageReadCommand): DirectConversation {
        readReceipts.add(command.sequence)
        return this.conversation.copy(readSequence = command.sequence)
    }

    override suspend fun conversationAction(actor: MessageActor, conversation: String, requestId: String, action: ConversationAction) =
        this.conversation
}
