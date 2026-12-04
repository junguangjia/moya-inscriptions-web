package com.artvenn.app.discussion

import com.artvenn.model.CommentAuthor
import com.artvenn.model.DiscussionComment
import com.artvenn.model.DiscussionCreateRequest
import com.artvenn.model.DiscussionPage
import com.artvenn.model.DiscussionReply
import com.artvenn.model.DiscussionReplyPage
import com.artvenn.model.DiscussionReplyRequest
import com.artvenn.model.DiscussionSubmitResult
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.reading.account.IdentityChecks
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private val catalogTarget = DiscussionTarget(DiscussionTargetType.CATALOG, "synthetic-catalog")
private val author = CommentAuthor("user-" + "a".repeat(32), "读者")

@OptIn(ExperimentalCoroutinesApi::class)
class DiscussionPaneModelTest {
    @Test
    fun retriesTheSamePageWithPinnedRootsWithoutLosingEarlierRows() = runTest {
        val sources = FakeDiscussionSources()
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()

        assertEquals(null, sources.reads.single().second)
        assertEquals(listOf("latest"), model.state.value.content?.latest?.map { it.id })
        sources.failPage = true
        model.loadMore(model.state.value.reader)
        runCurrent()
        assertEquals(2L, model.state.value.failedPage)
        assertEquals(listOf("latest"), model.state.value.content?.latest?.map { it.id })
        sources.failPage = false
        model.retryPage(model.state.value.reader)
        runCurrent()

        assertEquals(listOf(2L to listOf("hot"), 2L to listOf("hot")), sources.reads.drop(1))
        assertEquals(listOf("latest", "older"), model.state.value.content?.latest?.map { it.id })
        assertNull(model.state.value.content?.nextPage)
    }

    @Test
    fun sendingAReplyKeepsTheRootAndDoesNotAppendAReviewPendingReply() = runTest {
        val sources = FakeDiscussionSources()
        sources.identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()

        val target = checkNotNull(model.state.value.content).latest.single()
        model.replyTo(model.state.value.reader, target)
        assertEquals(target.id, model.state.value.replyingTo?.rootId)
        model.state.value.let { model.send(it.reader, it.composerRevision, "合成回复") }
        runCurrent()
        assertNull(model.state.value.replyingTo)
        assertEquals(DiscussionPublishNotice.PENDING_REVIEW, model.state.value.publishNotice)
        assertEquals(emptyList<DiscussionReply>(), model.state.value.content?.latest?.single()?.replies)
    }

    @Test
    fun staleActorAndAcknowledgedDraftCallbacksCannotWriteAgain() = runTest {
        val sources = FakeDiscussionSources()
        sources.identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()
        val old = model.state.value
        val next = "user-" + "b".repeat(32)
        sources.identity.value = IdentityState(next, null, IdentityStatus.CONFIRMED, 2, 2)
        runCurrent()

        model.edit(old.reader, old.composerRevision, "旧账号文本")
        model.send(old.reader, old.composerRevision, "旧账号文本")
        runCurrent()
        assertEquals("", model.state.value.draft)
        assertEquals(emptyList<DiscussionCreateRequest>(), sources.writes)

        val current = model.state.value
        model.send(current.reader, current.composerRevision, "新账号文本")
        runCurrent()
        model.edit(current.reader, current.composerRevision, "新账号文本")
        model.send(current.reader, current.composerRevision, "新账号文本")
        runCurrent()
        assertEquals("", model.state.value.draft)
        assertEquals(1, sources.writes.size)
    }

    @Test
    fun retryKeepsTheRequestIdentityAndApprovalDoesNotInventAPublicComment() = runTest {
        val sources = FakeDiscussionSources()
        sources.identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()

        sources.failSend = true
        model.state.value.let { model.send(it.reader, it.composerRevision, " 合成评论 ") }
        runCurrent()
        assertEquals(DiscussionPublishNotice.RETRY, model.state.value.publishNotice)
        assertEquals(" 合成评论 ", model.state.value.draft)

        sources.failSend = false
        model.state.value.let { model.send(it.reader, it.composerRevision, it.draft) }
        runCurrent()
        assertEquals(1, sources.writes.map { it.requestId }.toSet().size)
        assertEquals(listOf("合成评论", "合成评论"), sources.writes.map { it.text })
        assertEquals("", model.state.value.draft)
        assertEquals(DiscussionPublishNotice.PENDING_REVIEW, model.state.value.publishNotice)
        assertEquals(listOf("latest"), model.state.value.content?.latest?.map { it.id })
    }
}

private class FakeDiscussionSources : DiscussionSources {
    override val identity = MutableStateFlow(IdentityChecks.initial(null, null))
    val reads = mutableListOf<Pair<Long, List<String>?>>()
    val writes = mutableListOf<DiscussionCreateRequest>()
    var failPage = false
    var failSend = false

    override suspend fun read(
        target: DiscussionTarget,
        reader: DiscussionReader,
        page: Long,
        pinnedRootIds: List<String>?,
    ): DiscussionPage {
        reads += page to pinnedRootIds
        if (failPage && page == 2L) error("Synthetic transport unavailable")
        val rows = if (page == 1L) listOf(comment("latest")) else listOf(comment("hot"), comment("older"))
        return DiscussionPage(3, listOf(comment("hot")), rows, 3, page, 10, 2)
    }

    override suspend fun submit(
        target: DiscussionTarget,
        reader: DiscussionReader,
        request: DiscussionCreateRequest,
    ): DiscussionSubmitResult {
        writes += request
        if (failSend) error("Synthetic uncertain submission")
        val item = DiscussionReply("pending", author, request.text, "2026-12-04T00:00:00Z", 0, false, false)
        return DiscussionSubmitResult(item.id, item.id, item, awaitingApproval = true)
    }

    override suspend fun readReplies(
        target: DiscussionTarget,
        rootId: String,
        reader: DiscussionReader,
        page: Long,
    ): DiscussionReplyPage = DiscussionReplyPage(0, emptyList(), 0, page, 10, 0)

    override suspend fun submitReply(
        target: DiscussionTarget,
        rootId: String,
        reader: DiscussionReader,
        request: DiscussionReplyRequest,
    ): DiscussionSubmitResult {
        val item = DiscussionReply("synthetic-reply", author, request.text, "2026-12-04T00:00:00Z", 0, false, false)
        return DiscussionSubmitResult(item.id, rootId, item, awaitingApproval = true)
    }

    private fun comment(id: String): DiscussionComment = DiscussionComment(
        id = id, target = catalogTarget, author = author, text = "合成",
        createdAt = "2026-12-04T00:00:00Z", likeCount = 0, liked = false, deleted = false,
        replies = emptyList(), replyTotal = 0, replyPageTotal = 0,
    )
}
