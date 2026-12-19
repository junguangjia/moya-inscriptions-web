package com.artvenn.app.discussion

import com.artvenn.app.shell.DiscussionJump
import com.artvenn.app.shell.LayerViewModelStores
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellState
import com.artvenn.app.shell.ShellStateCodec
import com.artvenn.model.CommentAuthor
import com.artvenn.model.DiscussionPage
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CommentNavigationTest {
    private val author = CommentAuthor("user-" + "1".repeat(32), "合成作者", "合成斋")

    @Test
    fun openingProfilePreservesDiscussionEvenWhenTheSameAuthorWasAlreadyOpen() {
        assertNull(author.copy(deleted = true).profileId(false))
        assertNull(author.copy(id = "invalid").profileId(false))
        assertNull(author.profileId(true))
        assertEquals(author.id, author.profileId(false))
        val action = ShellAction.OpenProfile(author.id, fromComment = true)
        val outside = ShellState()
        assertEquals(outside, ShellReducer.reduce(outside, action))
        for (origin in listOf(ShellLayer.Detail("catalog"), ShellLayer.WorkDetail("work-" + "1".repeat(32)),
            ShellLayer.EditorialDetail("article-" + "2".repeat(32)))) {
            val before = ShellState(layers = listOf(ShellLayer.Profile(author.id), origin))
            val after = ShellReducer.reduce(before, action)
            assertEquals(ShellLayer.Profile(author.id, discussionOrigin = origin.identity), after.topLayer)
            assertEquals(3, after.layers.map { it.identity }.distinct().size)
            assertEquals(before, ShellReducer.reduce(after, ShellAction.Back))
        }
    }

    @Test
    fun messagingACommenterLeavesTheOriginalInboxDiscussionAndPendingComposerStoresInPlace() = runTest {
        val source = FakeDiscussionSources().apply {
            identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
            failSend = true
        }
        val target = DiscussionTarget(DiscussionTargetType.CATALOG, "synthetic-catalog")
        val jump = DiscussionJump("latest", author.id, 1)
        val discussion = DiscussionPaneModel(source, target, backgroundScope, jump = jump)
        runCurrent()
        val inbox = ShellReducer.reduce(ShellState(), ShellAction.OpenMessages)
        val detail = ShellReducer.reduce(inbox, ShellAction.OpenNotificationTarget(target, jump))
        val origin = checkNotNull(detail.topLayer)
        val stores = LayerViewModelStores()
        val originalOwner = stores.ownerFor(origin.identity)
        val peer = "user-" + "2".repeat(32)
        val profile = ShellReducer.reduce(detail, ShellAction.OpenProfile(peer, fromComment = true))
        val initial = discussion.state.value
        discussion.edit(initial.reader, initial.composerRevision, "保留草稿")
        for (pending in listOf(false, true)) {
            if (pending) {
                discussion.send(initial.reader, initial.composerRevision, "保留草稿",
                    imageIds = listOf("media-item-" + "d".repeat(32)))
                runCurrent()
            }
            val direct = ShellReducer.reduce(profile, ShellAction.OpenMessageWith(peer, "合成收件人"))
            val top = direct.topLayer as ShellLayer.Messages
            assertEquals(peer, top.recipientId)
            assertEquals(profile.layers, direct.layers.dropLast(1))
            assertEquals(4, direct.layers.map { it.identity }.distinct().size)
            val saved = ShellStateCodec.encode(direct)
            assertFalse(saved.contains("合成收件人"))
            val restored = ShellStateCodec.decode(saved)
            assertEquals(direct.layers.map { it.identity }, restored.layers.map { it.identity })
            assertNull((restored.topLayer as ShellLayer.Messages).recipientId)
            stores.retain(direct.layers.map { it.identity }.toSet())
            assertSame(originalOwner, stores.ownerFor(origin.identity))
            assertEquals(profile, ShellReducer.reduce(direct, ShellAction.Back))
            assertEquals(detail, ShellReducer.reduce(profile, ShellAction.Back))
            assertEquals("保留草稿", discussion.state.value.draft)
            assertEquals(pending, discussion.state.value.attachmentSendPending)
            assertEquals(if (pending) 1 else 0, source.writes.size)
        }
        stores.retain(emptySet())
    }

    @Test
    fun aFailedLocationOrInitialReadNeverImplicitlyRereadsPageOne() = runTest {
        val source = FakeDiscussionSources().apply {
            identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
            failNextLocation = true
        }
        val target = DiscussionTarget(DiscussionTargetType.CATALOG, "synthetic-catalog")
        val jump = DiscussionJump("latest", author.id, 1)
        val model = DiscussionPaneModel(source, target, backgroundScope, jump = jump)
        runCurrent()
        assertTrue(model.state.value.jumpFailed)
        assertEquals("latest", model.state.value.content?.latest?.single()?.id)
        assertEquals(1, source.reads.size)
        assertEquals(1, source.locates.size)
        model.retryJump(model.state.value.reader)
        runCurrent()
        assertFalse(model.state.value.jumpFailed)
        assertEquals(2, source.reads.size)

        var calls = 0
        val unavailable = object : DiscussionSources by source {
            override suspend fun read(
                target: DiscussionTarget, reader: DiscussionReader, page: Long, pinnedRootIds: List<String>?,
            ): DiscussionPage {
                calls++
                error("Synthetic failed first page")
            }
        }
        val failed = DiscussionPaneModel(unavailable, target, backgroundScope, jump = jump)
        runCurrent()
        assertTrue(failed.state.value.jumpFailed)
        assertNull(failed.state.value.content)
        assertEquals(1, calls)
    }

    @Test
    fun selectingRootThenChildKeepsUnsentTextAndNeverPublishes() = runTest {
        val source = FakeDiscussionSources().apply {
            identity.value = IdentityState(author.id, null, IdentityStatus.CONFIRMED, 1, 1)
            includeReply = true
        }
        val model = DiscussionPaneModel(source, DiscussionTarget(DiscussionTargetType.CATALOG, "synthetic-catalog"), backgroundScope)
        runCurrent()
        val state = model.state.value
        val root = checkNotNull(state.content).latest.single()
        val child = root.replies.first()
        model.edit(state.reader, state.composerRevision, "未发送")
        model.replyTo(state.reader, root)
        assertEquals(root.id, model.state.value.replyingTo?.rootId)
        model.replyTo(state.reader, root.id, child)
        assertEquals(child.id, model.state.value.replyingTo?.replyId)
        assertEquals("未发送", model.state.value.draft)
        assertTrue(source.writes.isEmpty() && source.replyWrites.isEmpty())
    }
}
