package com.artvenn.app.messages

import com.artvenn.app.data.KeystoreCredentialCipher
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectMessagePage
import com.artvenn.model.SendDirectMessageCommand
import com.artvenn.reading.account.IdentityStatus
import java.io.File
import javax.crypto.KeyGenerator
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.rules.TemporaryFolder
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalInboxTest {
    @get:Rule val folder = TemporaryFolder()
    private val source = FakeMessages().withPreview()
    private val actor = checkNotNull(source.identity.value.messageActor())
    private val row = source.conversation
    private val account = actor.accountId
    private val start = ReadingStamp(1_000L, 1_735_689_600_000L, 7)
    private var now = start
    private var login = "first"
    private var unlocked = true
    private fun cipher(): KeystoreCredentialCipher {
        val generated = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        return KeystoreCredentialCipher { generated }
    }
    private val pages = cipher()
    private val input = cipher()
    private fun kotlinx.coroutines.test.TestScope.archive() = LocalInbox(
        folder.root, "synthetic", { login }, { unlocked }, { now }, pages, input, StandardTestDispatcher(testScheduler),
    )

    private suspend fun cache(db: LocalInbox) {
        db.save(account, start, inbox = DirectConversationPage(listOf(row), null)) { true }
        db.save(account, start, history = source.history(actor, row.id, null)) { true }
    }

    @Test fun encryptedRestartIsBoundToLoginDeviceAccountAndBothClocks() = runTest {
        cache(archive())
        val db = archive()
        val page = db.restore(account, row.id)?.value as DirectMessagePage
        assertEquals(2, page.items.size)
        assertTrue(db.restore(account, null)?.value is DirectConversationPage)
        assertNull(db.restore("another-reader", row.id))
        assertFalse(folder.root.walk().filter(File::isFile).any {
            it.readBytes().decodeToString().contains("合成内容")
        })
        unlocked = false
        assertNull(db.restore(account, null))
        unlocked = true
        login = "second"
        assertNull(db.restore(account, row.id))
        login = "first"
        now = start.copy(boot = start.boot + 1)
        assertNull(db.restore(account, row.id))
        now = start.copy(wall = start.wall - 1)
        assertNull(db.restore(account, row.id))
        now = start.copy(wall = start.wall + ReadingStamp.DAY, elapsed = start.elapsed + ReadingStamp.DAY)
        assertNull(db.restore(account, row.id))
        assertEquals(0L, start.remaining(start.copy(boot = -1)))
    }

    @Test fun aSupersededReadCannotRestoreRemovedTextOrCrossClear() = runTest {
        val db = archive()
        cache(db)
        val version = db.changes.value
        val oldPage = source.history(actor, row.id, null)
        val stale = db.startRead()
        source.removed = 1
        db.save(account, now, history = source.history(actor, row.id, null)) { true }
        db.save(account, now, history = oldPage, started = stale) { true }
        val changed = db.restore(account, row.id)?.value as DirectMessagePage
        assertNull(changed.items.last().text)
        assertTrue(db.clear())
        db.save(account, now, history = oldPage) { db.changes.value == version }
        assertNull(archive().restore(account, row.id))
        cache(db)
        db.save(account, now, inbox = DirectConversationPage(emptyList(), null)) { true }
        assertNull(db.restore(account, row.id))
    }

    @Test fun draftsAndOriginalSendIdentitySurviveOnlyReadingCleanup() = runTest {
        val db = archive()
        val peer = row.participant.id
        val intent = SendDirectMessageCommand(com.artvenn.model.RequestIdentity.next(), "合成待确认文字", conversationId = row.id)
        assertTrue(db.putDraft(account, peer, UnsentText(intent.text, intent)) { true })
        assertTrue(db.clear())
        assertEquals(intent, archive().readDraft(account, peer)?.value?.command)
        assertNull(db.readDraft("another-reader", peer)?.value)
        assertFalse(folder.root.walk().filter(File::isFile).any {
            it.readBytes().decodeToString().contains(intent.text)
        })
        assertFalse(db.putDraft(account, peer, UnsentText("")) { false })
        assertEquals(intent, db.readDraft(account, peer)?.value?.command)
        assertTrue(db.eraseDeleted(account))
        assertNull(db.readDraft(account, peer)?.value)
    }

    @Test fun unavailableSessionOnlyShowsReadOnlyHistoryAndNeverAcknowledges() = runTest {
        val db = archive()
        cache(db)
        val reads = source.historyReads
        source.identity.value = source.identity.value.copy(status = IdentityStatus.UNAVAILABLE)
        val sources = object : MessageSources by source { override val archive = db }
        val model = MessageCenterModel(sources, backgroundScope)
        model.setActive(true)
        runCurrent()
        assertEquals(listOf(row), model.state.value.conversations)
        model.openSaved(row)
        runCurrent()
        val state = model.state.value
        assertEquals(2, state.opening?.recent?.size)
        assertNull(state.actor)
        assertNull(state.history)
        val target = checkNotNull(state.target)
        model.markConversation(actor, target, 2)
        model.send(actor, target, state.draftRevision)
        assertTrue(source.readReceipts.isEmpty() && source.writes.isEmpty())
        assertEquals(reads, source.historyReads)
        advanceTimeBy(ReadingStamp.DAY + start.elapsed + 1)
        runCurrent()
        assertNull(model.state.value.opening)
    }

    @Test fun unknownSendIsRecoveredForOnlyItsRecipientAndIsNotAutomaticallyReplayed() = runTest {
        val db = archive()
        val sources = object : MessageSources by source { override val archive = db }
        fun startModel(): MessageCenterModel {
            val model = MessageCenterModel(sources, backgroundScope)
            model.setActive(true)
            runCurrent()
            model.openConversation(actor, row)
            runCurrent()
            return model
        }
        val first = startModel()
        val opened = first.state.value
        val target = checkNotNull(opened.target)
        first.edit(actor, target, opened.draftRevision, "合成重试")
        first.send(actor, target, opened.draftRevision)
        runCurrent()
        assertEquals(1, source.writes.size)
        assertTrue(first.state.value.pendingSend)
        first.closeConversation(actor, target)
        assertNull(first.state.value.target)
        first.setActive(false)
        val second = startModel()
        assertEquals(1, source.writes.size)
        assertTrue(second.state.value.pendingSend)
        second.send(actor, target, second.state.value.draftRevision)
        runCurrent()
        assertEquals(2, source.writes.size)
        assertEquals(source.writes.first(), source.writes.last())
        assertNull(db.readDraft(account, row.participant.id)?.value)
    }

    @Test fun damagedUnsentTextIsNotTreatedAsAnEmptyDraft() = runTest {
        val db = archive()
        val peer = row.participant.id
        assertTrue(db.putDraft(account, peer, UnsentText("合成草稿")) { true })
        val file = folder.root.walk().single(File::isFile)
        file.writeBytes(byteArrayOf(1, 2))
        assertNull(db.readDraft(account, peer))
        assertEquals(2L, file.length())
    }

    @Test fun offlineNavigationDropsThePreviousRecipientDraftAndPendingSend() = runTest {
        val db = archive()
        val other = row.copy(
            id = row.id.dropLast(1) + (if (row.id.last() == 'f') "a" else "f"),
            participant = row.participant.copy(id = "user-" + "7".repeat(32)), lastMessage = null,
        )
        db.save(account, now, inbox = DirectConversationPage(listOf(row, other), null)) { true }
        db.save(account, now, history = source.history(actor, row.id, null)) { true }
        val pending = SendDirectMessageCommand(com.artvenn.model.RequestIdentity.next(), "合成未确认", conversationId = row.id)
        assertTrue(db.putDraft(account, row.participant.id, UnsentText(pending.text, pending)) { true })
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, row)
        runCurrent()
        assertTrue(model.state.value.pendingSend)
        source.identity.value = source.identity.value.copy(status = IdentityStatus.UNAVAILABLE, sequence = 2)
        runCurrent()
        assertTrue(model.mayDisplaySaved(model.state.value))
        model.openSaved(null)
        runCurrent()
        model.openSaved(other)
        runCurrent()
        val view = model.state.value
        assertEquals(other.id, view.target?.conversationId)
        assertFalse(view.pendingSend)
        assertEquals("", view.draft)
        assertEquals(pending, db.readDraft(account, row.participant.id)?.value?.command)
        assertTrue(source.writes.isEmpty())
    }

    @Test fun aLostRetrySaveNeverChangesTheOriginalSendIdentity() = runTest {
        val db = archive()
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, row)
        runCurrent()
        val target = checkNotNull(model.state.value.target)
        val revision = model.state.value.draftRevision
        model.edit(actor, target, revision, "合成重试")
        model.send(actor, target, revision)
        runCurrent()
        val original = source.writes.single()
        val dir = folder.root.resolve("local-drafts")
        val moved = folder.root.resolve("held")
        check(dir.renameTo(moved))
        dir.writeText("synthetic-io-failure")
        model.send(actor, target, revision)
        runCurrent()
        assertTrue(model.state.value.pendingSend)
        assertTrue(model.state.value.inputProblem)
        assertEquals(1, source.writes.size)
        check(dir.delete() && moved.renameTo(dir))
        model.send(actor, target, revision)
        runCurrent()
        assertEquals(listOf(original, original), source.writes)
    }

    @Test fun visibleTailRechecksWithdrawalsAndRefusalImmediatelyHidesTheConversation() = runTest {
        val db = archive()
        source.newest = 100L
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, row)
        runCurrent()
        repeat(3) { model.loadMore(actor); runCurrent() }
        val target = checkNotNull(model.state.value.target)
        assertEquals(100, model.state.value.history?.size)
        source.removed = 20
        model.visibleOlderPage(actor, target, 41L)
        runCurrent()
        val withdrawn = model.state.value.history!!.single { it.sequence == 20L }
        assertTrue(withdrawn.removed)
        assertNull(withdrawn.text)
        db.deny()
        runCurrent()
        assertNull(model.state.value.history)
        assertNull(model.state.value.opening)
        assertEquals(MessageIssue.ACCESS, model.state.value.issue)
    }

    @Test fun anOnlinePageCannotStayVisibleIndefinitelyAfterLosingConnectivity() = runTest {
        val db = archive()
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        db.confirm(account)
        model.setActive(true)
        runCurrent()
        assertEquals(listOf(row), model.state.value.conversations)
        source.offline = true
        advanceTimeBy(ReadingStamp.DAY + start.elapsed + 1)
        runCurrent()
        assertNull(model.state.value.conversations)
    }

    @Test fun anOlderPageWithdrawalWinsOverAnAlreadyRunningHeadRefresh() = runTest {
        val db = archive()
        source.newest = 100L
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, row)
        runCurrent()
        repeat(3) { model.loadMore(actor); runCurrent() }
        val target = checkNotNull(model.state.value.target)
        val delayed = kotlinx.coroutines.CompletableDeferred<Unit>()
        source.historyGate = delayed
        model.refresh(actor)
        runCurrent()
        source.historyGate = null
        source.removed = 20
        model.visibleOlderPage(actor, target, 41)
        runCurrent()
        assertTrue(model.state.value.history!!.single { it.sequence == 20L }.removed)
        delayed.complete(Unit)
        runCurrent()
        val history = checkNotNull(model.state.value.history)
        assertEquals(100, history.size)
        assertNull(history.single { it.sequence == 20L }.text)
    }
}
