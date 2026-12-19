package com.artvenn.app.discussion

import com.artvenn.app.shell.DiscussionJump
import com.artvenn.model.CommentAuthor
import com.artvenn.model.CommentLikeUpdate
import com.artvenn.model.DiscussionComment
import com.artvenn.model.DiscussionCreateRequest
import com.artvenn.model.DiscussionLocation
import com.artvenn.model.DiscussionPage
import com.artvenn.model.DiscussionReply
import com.artvenn.model.DiscussionReplyPage
import com.artvenn.model.DiscussionReplyRequest
import com.artvenn.model.DiscussionSubmitResult
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.model.NotificationObservation
import com.artvenn.network.PublicApiFailure
import com.artvenn.reading.account.IdentityChecks
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val catalogTarget = DiscussionTarget(DiscussionTargetType.CATALOG, "synthetic-catalog")
private val author = CommentAuthor("user-" + "a".repeat(32), "读者")

@OptIn(ExperimentalCoroutinesApi::class)
class DiscussionPaneModelTest {
    @Test
    fun abandoningAnUnknownAttachmentSendClearsTheDraftWithoutRepeatingTheCommand() = runTest {
        val sources = FakeDiscussionSources().apply {
            identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
            failSend = true
        }
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()
        model.state.value.let {
            model.send(it.reader, it.composerRevision, "合成", imageIds = listOf("media-item-" + "d".repeat(32)))
        }
        runCurrent()
        assertTrue(model.state.value.attachmentSendPending)
        model.abandonAttachmentRetry()
        assertFalse(model.state.value.attachmentSendPending)
        assertEquals("", model.state.value.draft)
        assertEquals(1, sources.writes.size)
    }

    @Test
    fun imageRetryPreservesMediaIdsBodyAndNormalizedUtf16Anchor() = runTest {
        val sources = FakeDiscussionSources()
        sources.identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()
        val ids = listOf("media-item-" + "a".repeat(32), "media-item-" + "b".repeat(32))
        sources.failSend = true
        model.state.value.let { model.send(it.reader, it.composerRevision, " 合😀 ", imageIds = ids) }
        runCurrent()
        assertTrue(model.state.value.attachmentSendPending)
        val first = sources.writes.single()
        assertEquals("合😀", first.text)
        assertEquals(listOf(3, 3), first.images.orEmpty().map { it.offset })
        assertEquals(ids, first.images.orEmpty().map { it.itemId })

        sources.failSend = false
        model.state.value.let { model.send(it.reader, it.composerRevision, "修改后的文字", imageIds = emptyList()) }
        runCurrent()
        assertEquals(first, sources.writes.last())
        assertFalse(model.state.value.attachmentSendPending)
        assertEquals(1L, model.state.value.attachmentReceipt)
    }

    @Test
    fun anImageOnlyReplyKeepsTheRootAndUsesOffsetZero() = runTest {
        val sources = FakeDiscussionSources()
        sources.identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()
        val root = checkNotNull(model.state.value.content).latest.single()
        model.replyTo(model.state.value.reader, root)
        val image = "media-item-" + "d".repeat(32)
        model.state.value.let { model.send(it.reader, it.composerRevision, "", imageIds = listOf(image)) }
        runCurrent()
        val (rootId, request) = sources.replyWrites.single()
        assertEquals(root.id, rootId)
        assertEquals("", request.text)
        assertEquals(0, request.images?.single()?.offset)
        assertEquals(image, request.images?.single()?.itemId)
        assertEquals(1L, model.state.value.attachmentReceipt)
    }

    @Test
    fun notificationUsesThePinnedAnchorAndActualReplyPageOnlyForItsReader() = runTest {
        val sources = FakeDiscussionSources()
        sources.identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
        val jump = DiscussionJump("target-reply", author.id, 1, NotificationObservation("synthetic-observation"))
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope, jump = jump)
        runCurrent()

        assertEquals(listOf(1L to null, 2L to listOf("hot")), sources.reads)
        assertEquals(listOf(listOf("hot")), sources.locates)
        assertEquals(listOf("older" to 3L), sources.replyReads)
        assertEquals(DiscussionHighlight("older", "target-reply"), model.state.value.highlight)
        assertEquals("target-reply", model.state.value.replies["older"]?.items?.single()?.id)

        sources.identity.value = IdentityState("user-" + "b".repeat(32), null, IdentityStatus.CONFIRMED, 2, 2)
        runCurrent()
        assertEquals(1, sources.locates.size)
        assertNull(model.state.value.highlight)
        assertTrue(model.state.value.jumpFailed)
    }

    @Test
    fun likeWaitsForServerReadbackAndRetryDoesNotRepeatAnAcknowledgedWrite() = runTest {
        val sources = FakeDiscussionSources()
        sources.identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()
        val reader = model.state.value.reader

        sources.failNextLocation = true
        model.changeComment(reader, "latest", "latest", delete = false)
        runCurrent()

        assertEquals(true, sources.likeCommands.single().second.enabled)
        assertEquals(false, model.state.value.content?.latest?.single()?.liked)
        assertTrue(model.state.value.changeFailed)
        assertTrue(model.canRetryCommentChange())

        model.retryCommentChange(reader)
        runCurrent()

        assertEquals(1, sources.likeCommands.size)
        assertEquals(true, model.state.value.content?.latest?.single()?.liked)
        assertEquals(1L, model.state.value.content?.latest?.single()?.likeCount)
        assertFalse(model.state.value.changeFailed)

        model.changeComment(reader, "latest", "latest", delete = false)
        runCurrent()
        assertEquals(listOf(true, false), sources.likeCommands.map { it.second.enabled })
        assertEquals(false, model.state.value.content?.latest?.single()?.liked)
        assertEquals(0L, model.state.value.content?.latest?.single()?.likeCount)
    }

    @Test
    fun onlyTheOwnerCanDeleteAndTheReadbackRemovesTheRootBranch() = runTest {
        val sources = FakeDiscussionSources()
        val other = CommentAuthor("user-" + "b".repeat(32), "另一位读者")
        sources.identity.value = IdentityState(other.id, null, IdentityStatus.CONFIRMED, 1, 1)
        sources.includeReply = true
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()

        model.changeComment(model.state.value.reader, "latest", "latest", delete = true)
        runCurrent()
        assertTrue(sources.deletedIds.isEmpty())

        sources.identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 2, 2)
        runCurrent()
        val row = checkNotNull(model.state.value.content).latest.single()
        model.replyTo(model.state.value.reader, row)
        model.state.value.let { model.edit(it.reader, it.composerRevision, "保留这段草稿") }
        model.changeComment(model.state.value.reader, "latest", "latest", delete = true)
        runCurrent()

        assertEquals(listOf("latest"), sources.deletedIds)
        assertTrue(checkNotNull(model.state.value.content).latest.isEmpty())
        assertTrue(model.state.value.unavailableReply)
        model.state.value.let { model.send(it.reader, it.composerRevision, it.draft, revealPublished = true) }
        runCurrent()
        assertEquals("保留这段草稿", model.state.value.draft)
        model.state.value.let { model.cancelReply(it.reader, it.composerRevision) }
        assertNull(model.state.value.replyingTo)
        assertEquals("保留这段草稿", model.state.value.draft)
    }

    @Test
    fun deletingAReplyBranchInvalidatesLoadedDescendantsAndPreservesOtherReplies() = runTest {
        val sources = FakeDiscussionSources().apply {
            identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
            includeReply = true
            includeReplyBranch = true
        }
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()
        val initial = model.state.value
        model.loadReplies(initial.reader, "latest")
        runCurrent()
        val replies = checkNotNull(model.state.value.replies["latest"]).items
        assertEquals(listOf("reply-branch", "descendant", "kept-reply"), replies.map { it.id })
        model.replyTo(initial.reader, "latest", replies[1])
        model.state.value.let { model.edit(it.reader, it.composerRevision, "引用下的草稿") }
        model.changeComment(initial.reader, "latest", "reply-branch", delete = true)
        runCurrent()

        assertEquals(listOf("reply-branch"), sources.deletedIds)
        assertNull(model.state.value.replies["latest"])
        assertTrue(model.state.value.unavailableReply)
        model.state.value.let { model.send(it.reader, it.composerRevision, it.draft, revealPublished = true) }
        runCurrent()
        assertEquals("引用下的草稿", model.state.value.draft)
        model.state.value.let { model.cancelReply(it.reader, it.composerRevision) }
        assertNull(model.state.value.replyingTo)
        assertEquals("引用下的草稿", model.state.value.draft)
        assertEquals(listOf("kept-reply"), model.state.value.content?.latest?.single()?.replies?.map { it.id })
        model.loadReplies(initial.reader, "latest")
        runCurrent()
        assertEquals(listOf("kept-reply"), model.state.value.replies["latest"]?.items?.map { it.id })
    }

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
        model.state.value.let { model.send(it.reader, it.composerRevision, "合成回复", revealPublished = true) }
        runCurrent()
        assertNull(model.state.value.replyingTo)
        assertEquals(DiscussionPublishNotice.PENDING_REVIEW, model.state.value.publishNotice)
        assertEquals(emptyList<DiscussionReply>(), model.state.value.content?.latest?.single()?.replies)
        assertNull(model.state.value.publishedReveal)
        assertTrue(sources.replyReads.isEmpty())
    }

    @Test
    fun aPublishedColophonRevealsTheCommittedRootWithoutShrinkingTheOpenPages() = runTest {
        val sources = FakeDiscussionSources().apply {
            identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
            publishImmediately = true
        }
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()
        val reader = model.state.value.reader
        model.loadMore(reader)
        runCurrent()

        model.send(reader, model.state.value.composerRevision, "合成题跋", revealPublished = true)
        runCurrent()

        val revealed = model.state.value
        val target = DiscussionHighlight("published-root", "published-root")
        assertEquals(listOf("published-root", "latest", "older"), revealed.content?.latest?.map { it.id })
        assertEquals(target, revealed.publishedReveal)
        assertNull(revealed.highlight)
        model.publishedColophonRevealed(reader, target)
        assertNull(model.state.value.publishedReveal)
    }

    @Test
    fun aPublishedColophonReplyRevealsItsExactPageAfterEarlierReplies() = runTest {
        val sources = FakeDiscussionSources().apply {
            identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
            publishImmediately = true
        }
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()
        val target = checkNotNull(model.state.value.content).latest.single()
        val reader = model.state.value.reader
        model.replyTo(reader, target)
        model.send(reader, model.state.value.composerRevision, "合成题跋回复", revealPublished = true)
        runCurrent()

        assertEquals(listOf("latest" to 1L, "latest" to 2L, "latest" to 3L), sources.replyReads)
        assertEquals(listOf("earlier-1", "earlier-2", "synthetic-reply"), model.state.value.replies["latest"]?.items?.map { it.id })
        assertEquals(DiscussionHighlight("latest", "synthetic-reply"), model.state.value.publishedReveal)
        assertNull(model.state.value.highlight)
        sources.identity.value = IdentityState("user-" + "b".repeat(32), null, IdentityStatus.CONFIRMED, 2, 2)
        runCurrent()
        assertNull(model.state.value.publishedReveal)
    }

    @Test
    fun selectingAReplyUnderTheSameRootBindsItsExactIdToTheNewCommand() = runTest {
        val sources = FakeDiscussionSources().apply {
            includeReply = true
            identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
        }
        val model = DiscussionPaneModel(sources, catalogTarget, backgroundScope)
        runCurrent()
        val root = checkNotNull(model.state.value.content).latest.single()
        val child = root.replies.single()
        model.replyTo(model.state.value.reader, root)
        model.replyTo(model.state.value.reader, root.id, child)
        model.state.value.let { model.send(it.reader, it.composerRevision, "合成回复的回复") }
        runCurrent()
        assertEquals(root.id, sources.replyWrites.single().first)
        assertEquals(child.id, sources.replyWrites.single().second.replyTo)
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

internal class FakeDiscussionSources(private val firstPage: DiscussionPage? = null) : DiscussionSources {
    override val identity = MutableStateFlow(IdentityChecks.initial(null, null))
    val reads = mutableListOf<Pair<Long, List<String>?>>()
    val writes = mutableListOf<DiscussionCreateRequest>()
    val locates = mutableListOf<List<String>>()
    val replyReads = mutableListOf<Pair<String, Long>>()
    val replyWrites = mutableListOf<Pair<String, DiscussionReplyRequest>>()
    var failPage = false
    var failSend = false
    var failNextLocation = false
    var includeReply = false
    var includeReplyBranch = false
    var publishImmediately = false
    private var publishedRoot: DiscussionComment? = null
    private var publishedReply: DiscussionReply? = null
    val likeCommands = mutableListOf<Pair<String, CommentLikeUpdate>>()
    val deletedIds = mutableListOf<String>()
    private val likedIds = mutableSetOf<String>()

    override suspend fun read(
        target: DiscussionTarget,
        reader: DiscussionReader,
        page: Long,
        pinnedRootIds: List<String>?,
    ): DiscussionPage {
        reads += page to pinnedRootIds
        if (page == 1L && firstPage != null) return firstPage
        if (failPage && page == 2L) error("Synthetic transport unavailable")
        val rows = if (page == 1L) listOfNotNull(publishedRoot, comment("latest").takeUnless { it.id in deletedIds })
            else listOf(comment("hot"), comment("older"))
        val total = (if (publishedRoot == null) 3L else 4L) - if ("latest" in deletedIds) 1L else 0L
        return DiscussionPage(total, listOf(comment("hot")), rows, total, page, 10, 2)
    }

    override suspend fun submit(
        target: DiscussionTarget,
        reader: DiscussionReader,
        request: DiscussionCreateRequest,
    ): DiscussionSubmitResult {
        writes += request
        if (failSend) error("Synthetic uncertain submission")
        val id = if (publishImmediately) "published-root" else "pending"
        val item = DiscussionReply(id, author, request.text, "2026-12-04T00:00:00Z", 0, false, false)
        if (publishImmediately) publishedRoot = comment(id).copy(text = request.text)
        return DiscussionSubmitResult(item.id, item.id, item, awaitingApproval = !publishImmediately)
    }

    override suspend fun locate(
        target: DiscussionTarget, commentId: String, reader: DiscussionReader, pinned: List<String>,
    ): DiscussionLocation {
        locates += pinned
        if (failNextLocation) {
            failNextLocation = false
            error("Synthetic readback unavailable")
        }
        if (commentId in deletedIds || (commentId == "descendant" && "reply-branch" in deletedIds)) {
            throw PublicApiFailure(404, null)
        }
        return when (commentId) {
            "latest" -> DiscussionLocation("latest", 1, 1)
            "reply-branch", "descendant", "kept-reply" -> DiscussionLocation("latest", 1, 1)
            publishedReply?.id -> DiscussionLocation("latest", 1, 3)
            else -> DiscussionLocation("older", 2, 3)
        }
    }

    override suspend fun setLike(reader: DiscussionReader, commentId: String, command: CommentLikeUpdate) {
        likeCommands.add(commentId to command)
        if (command.enabled) likedIds.add(commentId) else likedIds.remove(commentId)
    }

    override suspend fun deleteBranch(reader: DiscussionReader, commentId: String, key: String) {
        deletedIds.add(commentId)
    }

    override suspend fun readReplies(
        target: DiscussionTarget,
        rootId: String,
        reader: DiscussionReader,
        page: Long,
    ): DiscussionReplyPage {
        replyReads += rootId to page
        val posted = publishedReply
        if (rootId == "latest" && posted != null) {
            val item = if (page == 3L) posted else posted.copy(id = "earlier-$page")
            return DiscussionReplyPage(21, listOf(item), 21, page, 10, 3)
        }
        if (rootId == "older" && page == 3L) {
            val item = DiscussionReply("target-reply", author, "合成", "2026-12-04T00:00:00Z", 0, false, false)
            return DiscussionReplyPage(21, listOf(item), 21, page, 10, 3)
        }
        if (rootId == "latest" && includeReply) {
            val items = fixtureReplies()
            return DiscussionReplyPage(items.size.toLong(), items, items.size.toLong(), page, 10, 1)
        }
        return DiscussionReplyPage(0, emptyList(), 0, page, 10, 0)
    }

    override suspend fun submitReply(
        target: DiscussionTarget,
        rootId: String,
        reader: DiscussionReader,
        request: DiscussionReplyRequest,
    ): DiscussionSubmitResult {
        replyWrites += rootId to request
        val item = DiscussionReply("synthetic-reply", author, request.text, "2026-12-04T00:00:00Z", 0, false, false)
        if (publishImmediately) publishedReply = item
        return DiscussionSubmitResult(item.id, rootId, item, awaitingApproval = !publishImmediately)
    }

    private fun comment(id: String): DiscussionComment {
        val liked = id in likedIds
        val replies = if (includeReply && id == "latest") fixtureReplies() else emptyList()
        return DiscussionComment(
            id = id, target = catalogTarget, author = author, text = "合成评论",
            createdAt = "2026-12-04T00:00:00Z", likeCount = if (liked) 1 else 0, liked = liked, deleted = false,
            replies = replies, replyTotal = replies.size.toLong(), replyPageTotal = replies.size.toLong(),
        )
    }

    private fun fixtureReplies(): List<DiscussionReply> {
        val other = CommentAuthor("user-" + "c".repeat(32), "回复作者")
        val kept = DiscussionReply("kept-reply", other, "单独回复", "2026-12-04T00:00:00Z", 0, false, false)
        if (!includeReplyBranch || "reply-branch" in deletedIds) return listOf(kept)
        return listOf(kept.copy(id = "reply-branch", author = author), kept.copy(id = "descendant"), kept)
    }
}
