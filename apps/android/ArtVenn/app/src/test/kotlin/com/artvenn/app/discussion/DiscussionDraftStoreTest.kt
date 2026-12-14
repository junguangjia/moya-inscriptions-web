package com.artvenn.app.discussion

import com.artvenn.app.data.KeystoreCredentialCipher
import com.artvenn.app.messages.DraftWrite
import com.artvenn.app.messages.LocalInbox
import com.artvenn.app.messages.ReadingStamp
import com.artvenn.app.messages.UnsentText
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.model.MentionReference
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import java.io.File
import java.io.RandomAccessFile
import javax.crypto.KeyGenerator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiscussionDraftStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val target = DiscussionTarget(DiscussionTargetType.CATALOG, "synthetic-catalog")
    private val account = "user-" + "a".repeat(32)
    private val other = "user-" + "b".repeat(32)
    private val reader = IdentityState(account, null, IdentityStatus.CONFIRMED, 1, 1)
    private val source = FakeDiscussionSources().apply { identity.value = reader }
    private var unlocked = true
    private var environment = "synthetic"
    private var time = ReadingStamp(100L, 1_735_689_600_000L, 1)
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val cipher = KeystoreCredentialCipher { key }

    private fun TestScope.archive() = LocalInbox(
        folder.root, environment, { "entry" }, { unlocked }, { time }, cipher, cipher, StandardTestDispatcher(testScheduler),
    )

    private fun TestScope.restart(
        location: DiscussionTarget = target,
        store: DiscussionDraftStore = DiscussionDraftStore(archive(), backgroundScope),
    ): DiscussionPaneModel {
        val sources = object : DiscussionSources by source { override val drafts = store }
        val model = DiscussionPaneModel(sources, location, backgroundScope)
        runCurrent()
        return model
    }

    /** Typing settles for a short pause before its write. */
    private fun TestScope.settle() {
        advanceTimeBy(300)
        runCurrent()
    }

    private fun DiscussionPaneModel.input(text: String, mentions: List<MentionReference> = emptyList()) {
        state.value.let { edit(it.reader, it.composerRevision, text, mentions) }
    }

    private fun DiscussionPaneModel.publish() {
        state.value.let { send(it.reader, it.composerRevision, it.draft, it.draftMentions) }
    }

    @Test fun colophonReplyAndRawMentionOffsetsSurviveRestartWithoutSendingOrBorrowingIdentity() = runTest {
        source.includeReply = true
        val model = restart()
        val state = model.state.value
        val root = checkNotNull(state.content).latest.single()
        val child = root.replies.single()
        model.replyTo(state.reader, root.id, child)
        val text = " 竖排😀\r\n@alice "
        val position = text.indexOf('@')
        val mentions = listOf(MentionReference(other, "alice", position, position + 6))
        model.input(text, mentions)
        settle()
        assertEquals(InputStatus.Ready, model.state.value.inputStatus)
        assertTrue(archive().clear())
        assertFalse(folder.root.walk().filter(File::isFile).any { it.readBytes().decodeToString().contains("竖排") })
        assertEquals("", restart(target.copy(id = "different-catalog")).state.value.draft)
        environment = "different"
        assertEquals("", restart().state.value.draft)
        environment = "synthetic"
        source.identity.value = reader.copy(accountId = other, revision = 2)
        runCurrent()
        assertEquals("", model.state.value.draft)
        source.identity.value = reader.copy(status = IdentityStatus.CHECKING, revision = 3)
        runCurrent()
        assertEquals("", restart().state.value.draft)
        source.identity.value = reader.copy(revision = 3)
        time = time.copy(elapsed = time.elapsed + ReadingStamp.DAY, wall = time.wall + ReadingStamp.DAY)
        val restored = restart()
        val snapshot = restored.state.value
        assertEquals(text, snapshot.draft)
        assertEquals(mentions, snapshot.draftMentions)
        assertEquals(root.id, snapshot.replyingTo?.rootId)
        assertEquals(child.id, snapshot.replyingTo?.replyId)
        assertEquals(child.author.displayName, snapshot.replyingTo?.authorName)
        assertTrue(source.writes.isEmpty() && source.replyWrites.isEmpty())
        restored.publish()
        runCurrent()
        val (parent, request) = source.replyWrites.single()
        assertEquals(root.id, parent)
        assertEquals(child.id, request.replyTo)
        assertEquals("竖排😀\n@alice", request.text)
        assertEquals(5, request.mentions?.single()?.start)
        assertEquals("", restart().state.value.draft)
    }

    @Test fun unknownResultIsNeverReplayedAndAnExplicitRetryUsesTheSameRequest() = runTest {
        val model = restart()
        source.failSend = true
        model.input(" 合成未确认 ")
        model.publish()
        runCurrent()
        val command = source.writes.single()
        val restored = restart()
        assertEquals(" 合成未确认 ", restored.state.value.draft)
        assertEquals(DiscussionPublishNotice.UNCONFIRMED, restored.state.value.publishNotice)
        assertEquals(1, source.writes.size)
        source.failSend = false
        restored.publish()
        runCurrent()
        assertEquals(listOf(command, command), source.writes)
        assertEquals("", restart().state.value.draft)
    }

    @Test fun deletingTheParentDoesNotTurnItsReplyIntoAPublicRootOrRepeatAName() = runTest {
        val model = restart()
        val state = model.state.value
        val root = checkNotNull(state.content).latest.single()
        model.replyTo(state.reader, root)
        model.input("保留正文")
        settle()
        source.deletedIds += root.id
        val restored = restart()
        val draft = restored.state.value
        assertEquals(root.id, draft.replyingTo?.rootId)
        assertTrue(draft.unavailableReply)
        assertEquals("", draft.replyingTo?.authorName)
        restored.publish()
        runCurrent()
        assertTrue(source.writes.isEmpty() && source.replyWrites.isEmpty())
        restored.cancelReply(draft.reader, draft.composerRevision)
        runCurrent()
        val updated = restart().state.value
        assertNull(updated.replyingTo)
        assertEquals("保留正文", updated.draft)
    }

    @Test fun staleVisitCannotClearANewerDraftAndImmediateReentryWaitsForTheLastEdit() = runTest {
        val store = DiscussionDraftStore(archive(), backgroundScope)
        val old = restart(store = store)
        old.input("初稿")
        runCurrent()
        val current = restart(store = store)
        repeat(20) { current.input("新稿" + it) }
        val latest = restart(store = store)
        assertEquals("新稿19", latest.state.value.draft)
        old.input("")
        runCurrent()
        // The stale visit's clear is a conflict: it reopens the newer copy instead of erasing it.
        assertEquals(InputStatus.Ready, old.state.value.inputStatus)
        assertEquals("新稿19", old.state.value.draft)
        assertEquals("新稿19", restart().state.value.draft)
        latest.input("")
        runCurrent()
        assertEquals("", restart().state.value.draft)
        assertTrue(folder.root.walk().none(File::isFile))
    }

    @Test fun aFeedVisitWhoseDraftTheDetailSentReopensTheStoredCopyAndCanPostAgain() = runTest {
        val store = DiscussionDraftStore(archive(), backgroundScope)
        val feed = restart(store = store)
        feed.input("好字")
        settle()
        assertEquals(InputStatus.Ready, feed.state.value.inputStatus)
        val detail = restart(store = store)
        assertEquals("好字", detail.state.value.draft)
        detail.input("好字！")
        detail.publish()
        runCurrent()
        assertEquals("好字！", source.writes.single().text)
        assertEquals("", restart(store = store).state.value.draft)

        // The feed still holds 好字: its save is refused as a conflict, never written over the newer copy,
        // and the feed reopens the stored (now empty) draft instead of failing forever.
        feed.input("好字再")
        settle()
        assertEquals(InputStatus.Ready, feed.state.value.inputStatus)
        assertEquals("", feed.state.value.draft)
        assertEquals("", restart(store = store).state.value.draft)
        feed.input("另一条")
        settle()
        assertEquals("另一条", restart(store = store).state.value.draft)
        feed.publish()
        runCurrent()
        assertEquals(listOf("好字！", "另一条"), source.writes.map { it.text })
    }

    @Test fun anUnreadableNoteIsDiscardedOnlyOnRequestAndTheInputThenStartsEmpty() = runTest {
        val model = restart()
        model.input("合成草稿")
        settle()
        val file = folder.root.resolve("local-drafts").walk().single(File::isFile)
        file.writeBytes(byteArrayOf(1, 2))
        val broken = restart()
        assertEquals(InputStatus.Unreadable, broken.state.value.inputStatus)
        broken.retryDraft()
        runCurrent()
        assertEquals(InputStatus.Unreadable, broken.state.value.inputStatus)
        assertTrue(file.exists())
        broken.discardUnreadableDraft()
        runCurrent()
        assertEquals(InputStatus.Ready, broken.state.value.inputStatus)
        assertEquals("", broken.state.value.draft)
        assertFalse(file.exists())
        broken.input("合成新稿")
        settle()
        assertEquals("合成新稿", restart().state.value.draft)
    }

    @Test fun aStoredNoteThatDecryptsButCannotBeDecodedIsAlsoDiscardedOnRequest() = runTest {
        val inbox = archive()
        val store = DiscussionDraftStore(inbox, backgroundScope)
        val key = "note-v1:" + requireNotNull(target.type.wire) + ":" + target.id
        // The file itself reads back; only the note inside it does not.
        assertEquals(DraftWrite.Saved, inbox.writeDraft(account, key, UnsentText("合成损坏内容")) { true })
        val broken = restart(store = store)
        assertEquals(InputStatus.Unreadable, broken.state.value.inputStatus)
        broken.discardUnreadableDraft()
        runCurrent()
        assertEquals(InputStatus.Ready, broken.state.value.inputStatus)
        assertEquals("", broken.state.value.draft)
        assertNull(inbox.readDraft(account, key)?.value)
    }

    @Test fun typingSettlesIntoOneWriteAndLeavingOrReentryWritesAtOnce() = runTest {
        var keyUses = 0
        val counted = KeystoreCredentialCipher { keyUses++; key }
        val store = DiscussionDraftStore(
            LocalInbox(folder.root, environment, { "entry" }, { unlocked }, { time }, counted, counted, StandardTestDispatcher(testScheduler)),
            backgroundScope,
        )
        val model = restart(store = store)
        val opened = keyUses
        repeat(20) {
            model.input("合成输入$it")
            runCurrent()
            advanceTimeBy(100)
        }
        // Continuous typing neither decrypts nor writes.
        assertEquals(opened, keyUses)
        assertEquals(InputStatus.Saving, model.state.value.inputStatus)
        settle()
        assertEquals(InputStatus.Ready, model.state.value.inputStatus)
        assertEquals(opened + 1, keyUses)
        // Replacing a saved copy decrypts it once to check it, then encrypts once.
        model.input("合成停顿")
        settle()
        assertEquals(opened + 3, keyUses)
        // Leaving writes the last keystrokes without waiting for the pause.
        model.input("合成离开")
        runCurrent()
        model.flushInput()
        runCurrent()
        assertEquals(InputStatus.Ready, model.state.value.inputStatus)
        // An immediate visit also sees the last edit.
        model.input("合成再访")
        runCurrent()
        assertEquals("合成再访", restart(store = store).state.value.draft)
        // Clearing the field is written at once.
        model.input("")
        runCurrent()
        assertEquals("", restart(store = store).state.value.draft)
        assertTrue(folder.root.walk().none(File::isFile))
    }

    @Test fun fullAndLockedWritesKeepTheEditorAndCanBeRetriedBeforeLeaving() = runTest {
        val model = restart()
        val full = folder.root.resolve("local-drafts/other-account/existing")
        check(full.parentFile!!.mkdirs())
        RandomAccessFile(full, "rw").use { it.setLength(16L * 1024 * 1024) }
        model.input("尚未保存")
        settle()
        assertEquals(InputStatus.Full, model.state.value.inputStatus)
        assertEquals("尚未保存", model.state.value.draft)
        model.publish()
        runCurrent()
        assertTrue(source.writes.isEmpty())
        RandomAccessFile(full, "rw").use { it.setLength(8L * 1024 * 1024) }
        model.retryDraft()
        runCurrent()
        assertEquals(InputStatus.Warning, model.state.value.inputStatus)
        unlocked = false
        model.input("仍可修改")
        settle()
        assertEquals(InputStatus.Failed, model.state.value.inputStatus)
        val locked = restart()
        assertEquals(InputStatus.Unreadable, locked.state.value.inputStatus)
        locked.input("不可覆盖")
        assertEquals("", locked.state.value.draft)
        unlocked = true
        model.retryDraft()
        runCurrent()
        assertEquals("仍可修改", restart().state.value.draft)
        assertTrue(archive().eraseDeleted(account))
        assertEquals("", restart().state.value.draft)
        assertTrue(full.exists())
    }

    @Test fun attachmentFailureOnlyRestoresEditorTextWithoutRestagingOrReplayingMedia() = runTest {
        val model = restart()
        source.failSend = true
        val media = "media-item-" + "d".repeat(32)
        model.state.value.let {
            model.send(it.reader, it.composerRevision, "配图说明", imageIds = listOf(media))
        }
        runCurrent()
        assertTrue(model.state.value.attachmentSendPending)
        val encoded = checkNotNull(archive().readDraft(account, "note-v1:catalog:" + target.id)?.value)
        assertFalse(encoded.text.contains(media))
        assertNull(encoded.command)
        val restored = restart().state.value
        assertEquals("配图说明", restored.draft)
        assertFalse(restored.attachmentSendPending)
        assertEquals(1, source.writes.size)
    }

    @Test fun recheckingHidesUnsavedInputUntilTheSameReaderIsConfirmed() = runTest {
        val model = restart()
        unlocked = false
        model.input("尚未写入")
        settle()
        assertEquals(InputStatus.Failed, model.state.value.inputStatus)
        source.identity.value = reader.copy(status = IdentityStatus.CHECKING)
        runCurrent()
        assertEquals("", model.state.value.draft)
        source.identity.value = reader.copy(status = IdentityStatus.UNAVAILABLE)
        runCurrent()
        assertEquals("", model.state.value.draft)
        unlocked = true
        source.identity.value = reader.copy(sequence = 2)
        runCurrent()
        assertEquals("尚未写入", model.state.value.draft)
        model.retryDraft()
        runCurrent()
        assertEquals("尚未写入", restart().state.value.draft)
    }

    @Test fun corruptRecordIsNeverReplacedByAnEmptyEditor() = runTest {
        val model = restart()
        model.input("原始草稿")
        settle()
        val path = folder.root.walk().single(File::isFile)
        path.writeBytes(byteArrayOf(1, 2, 3))
        val failed = restart()
        assertEquals(InputStatus.Unreadable, failed.state.value.inputStatus)
        failed.input("不能写")
        failed.publish()
        failed.retryDraft()
        runCurrent()
        assertTrue(path.readBytes().contentEquals(byteArrayOf(1, 2, 3)))
        assertTrue(source.writes.isEmpty())
    }
}
