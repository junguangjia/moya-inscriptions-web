package com.artvenn.app.messages

import com.artvenn.app.data.KeystoreCredentialCipher
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectMessageSendRefusal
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
import org.junit.Assert.assertNotNull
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
        assertEquals(DraftWrite.Saved, db.writeDraft(account, peer, UnsentText(intent.text, intent)) { true })
        assertTrue(db.clear())
        assertEquals(intent, archive().readDraft(account, peer)?.value?.command)
        assertNull(db.readDraft("another-reader", peer)?.value)
        assertFalse(folder.root.walk().filter(File::isFile).any {
            it.readBytes().decodeToString().contains(intent.text)
        })
        assertEquals(DraftWrite.Failed, db.writeDraft(account, peer, UnsentText("")) { false })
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
        assertEquals(DraftWrite.Saved, db.writeDraft(account, peer, UnsentText("合成草稿")) { true })
        val file = folder.root.walk().single(File::isFile)
        file.writeBytes(byteArrayOf(1, 2))
        assertNull(db.readDraft(account, peer))
        assertEquals(2L, file.length())
    }

    @Test fun aConversationBelowASecondLayerOfTheSamePeerTakesOverItsUnknownSendOnReturn() = runTest {
        val db = archive()
        val sources = object : MessageSources by source { override val archive = db }
        fun open(): MessageCenterModel {
            val model = MessageCenterModel(sources, backgroundScope)
            model.setActive(true)
            runCurrent()
            model.openConversation(actor, row)
            runCurrent()
            return model
        }
        val below = open()
        val target = checkNotNull(below.state.value.target)
        below.edit(actor, target, below.state.value.draftRevision, "合成明天见")
        advanceTimeBy(300)
        runCurrent()
        // 私信 from the peer's profile opens a second conversation layer of the same peer above it.
        below.setActive(false)
        val above = open()
        assertEquals("合成明天见", above.state.value.draft)
        above.send(actor, checkNotNull(above.state.value.target), above.state.value.draftRevision)
        runCurrent()
        val original = source.writes.single()
        assertTrue(above.state.value.pendingSend)
        above.setActive(false)

        // Back to the lower layer: it reads the device copy again and retries the same command.
        below.setActive(true)
        runCurrent()
        val back = below.state.value
        assertTrue(back.pendingSend)
        assertEquals(MessageIssue.UNKNOWN_SEND, back.issue)
        below.send(actor, target, back.draftRevision)
        runCurrent()
        assertEquals(listOf(original, original), source.writes)
        assertEquals("", below.state.value.draft)
        assertNull(db.readDraft(account, row.participant.id)?.value)
    }

    @Test fun aReturnAfterTheOtherLayerSentTheDraftClearsTheComposerInsteadOfResurrectingIt() = runTest {
        val db = archive()
        val peer = row.participant.id
        val sources = object : MessageSources by source { override val archive = db }
        val below = MessageCenterModel(sources, backgroundScope)
        below.setActive(true)
        runCurrent()
        below.openConversation(actor, row)
        runCurrent()
        val target = checkNotNull(below.state.value.target)
        below.edit(actor, target, below.state.value.draftRevision, "合成已发送")
        advanceTimeBy(300)
        runCurrent()
        below.setActive(false)
        // The layer above sent it and removed the device copy.
        assertEquals(DraftWrite.Saved, db.writeDraft(account, peer, UnsentText("")) { true })
        below.setActive(true)
        runCurrent()
        assertEquals("", below.state.value.draft)
        assertTrue(below.state.value.inputChecked)
        below.edit(actor, target, below.state.value.draftRevision, "合成新的")
        advanceTimeBy(300)
        runCurrent()
        assertEquals("合成新的", db.readDraft(account, peer)?.value?.text)
        assertTrue(source.writes.isEmpty())
    }

    @Test fun aReturningConversationCannotSendItsStaleDraftBeforeTheDeviceCopyIsReadAgain() = runTest {
        val db = archive()
        val peer = row.participant.id
        val sources = object : MessageSources by source { override val archive = db }
        val below = MessageCenterModel(sources, backgroundScope)
        below.setActive(true)
        runCurrent()
        below.openConversation(actor, row)
        runCurrent()
        val target = checkNotNull(below.state.value.target)
        below.edit(actor, target, below.state.value.draftRevision, "合成已发送")
        advanceTimeBy(300)
        runCurrent()
        below.setActive(false)
        // The layer above sent it and removed the device copy.
        assertEquals(DraftWrite.Saved, db.writeDraft(account, peer, UnsentText("")) { true })
        below.setActive(true)
        // A tap in the same frame, before the device copy is read again, must not send it twice.
        below.send(actor, target, below.state.value.draftRevision)
        runCurrent()
        assertTrue(source.writes.isEmpty())
        assertEquals("", below.state.value.draft)
        assertTrue(below.state.value.inputChecked)
    }

    @Test fun aBackThatCannotSaveTheDraftAsksBeforeLeavingWithoutIt() = runTest {
        val db = archive()
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, row)
        runCurrent()
        val target = checkNotNull(model.state.value.target)
        unlocked = false
        model.edit(actor, target, model.state.value.draftRevision, "合成未保存")
        advanceTimeBy(300)
        runCurrent()
        assertTrue(model.state.value.inputProblem)
        model.closeConversation(actor, target)
        runCurrent()
        assertEquals(target, model.state.value.target)
        assertTrue(model.state.value.unsavedExit)
        // 取消 keeps the conversation and the typed text.
        model.leaveUnsaved(confirmed = false)
        assertFalse(model.state.value.unsavedExit)
        assertEquals("合成未保存", model.state.value.draft)
        model.closeConversation(actor, target)
        runCurrent()
        model.leaveUnsaved(confirmed = true)
        runCurrent()
        assertNull(model.state.value.target)
        assertFalse(model.state.value.unsavedExit)
    }

    @Test fun leavingADirectLayerWithoutItsDraftUsesTheLayersCurrentClose() = runTest {
        val db = archive()
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, row)
        runCurrent()
        val target = checkNotNull(model.state.value.target)
        unlocked = false
        model.edit(actor, target, model.state.value.draftRevision, "合成未保存")
        advanceTimeBy(300)
        runCurrent()
        var earlier = 0
        var current = 0
        model.closeAfterSaving { earlier++ }
        runCurrent()
        assertTrue(model.state.value.unsavedExit)
        // The model keeps no close of an earlier composition: the layer hands in the one it has now.
        model.leaveUnsaved(true) { current++ }
        assertEquals(0, earlier)
        assertEquals(1, current)
        assertEquals(target, model.state.value.target)
        assertFalse(model.state.value.unsavedExit)
    }

    @Test fun onlyAnUnreadableDraftCanBeDiscardedAndThenTheComposerStartsEmpty() = runTest {
        val db = archive()
        val peer = row.participant.id
        val pending = SendDirectMessageCommand(com.artvenn.model.RequestIdentity.next(), "合成未确认", conversationId = row.id)
        assertEquals(DraftWrite.Saved, db.writeDraft(account, peer, UnsentText(pending.text, pending)) { true })
        // A readable copy, a pending send included, is never discarded this way.
        assertFalse(db.discardUnreadableDraft(account, peer))
        assertEquals(pending, db.readDraft(account, peer)?.value?.command)
        val file = folder.root.resolve("local-drafts").walk().single(File::isFile)
        file.writeBytes(byteArrayOf(1, 2))
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, row)
        runCurrent()
        val target = checkNotNull(model.state.value.target)
        assertTrue(model.state.value.draftUnreadable)
        assertFalse(model.canUseInput(model.state.value))
        model.discardUnreadableDraft(actor, target)
        runCurrent()
        val state = model.state.value
        assertFalse(state.draftUnreadable)
        assertFalse(state.inputProblem)
        assertTrue(state.inputChecked)
        assertEquals("", state.draft)
        assertFalse(file.exists())
        assertNull(checkNotNull(db.readDraft(account, peer)).value)
        assertTrue(source.writes.isEmpty())
    }

    @Test fun aLockedDeviceIsNotReportedAsAnUnreadableDraft() = runTest {
        val db = archive()
        val peer = row.participant.id
        assertEquals(DraftWrite.Saved, db.writeDraft(account, peer, UnsentText("合成草稿", null)) { true })
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        unlocked = false
        model.openConversation(actor, row)
        runCurrent()
        // The read failed, but the stored copy is fine: no 舍弃 offer for a readable draft.
        assertTrue(model.state.value.inputProblem)
        assertFalse(model.state.value.draftUnreadable)
        assertFalse(db.draftUnreadable(account, peer))
        unlocked = true
        assertFalse(db.draftUnreadable(account, peer))
        assertEquals("合成草稿", db.readDraft(account, peer)?.value?.text)
        folder.root.resolve("local-drafts").walk().single(File::isFile).writeBytes(byteArrayOf(1, 2))
        assertTrue(db.draftUnreadable(account, peer))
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
        assertEquals(DraftWrite.Saved, db.writeDraft(account, row.participant.id, UnsentText(pending.text, pending)) { true })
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

    @Test fun stayingOnAnOlderPageRechecksItOncePerMinuteNotOnEveryPoll() = runTest {
        val db = archive()
        source.newest = 100L
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, row)
        runCurrent()
        repeat(3) { model.loadMore(actor); runCurrent() }
        val target = checkNotNull(model.state.value.target)
        val paged = source.historyCursors.size
        fun olderReads() = source.historyCursors.drop(paged).count { it == 41L }
        model.visibleOlderPage(actor, target, 41L)
        runCurrent()
        assertEquals(1, olderReads())
        advanceTimeBy(55_000)
        runCurrent()
        assertTrue(source.historyCursors.drop(paged).count { it == null } >= 5)
        assertEquals(1, olderReads())
        source.removed = 20
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(2, olderReads())
        assertTrue(model.state.value.history!!.single { it.sequence == 20L }.removed)
    }

    @Test fun anUnchangedSaveDoesNotReportCacheGrowth() = runTest {
        val db = archive()
        var signals = 0
        db.onCacheWrite = { signals++ }
        cache(db)
        val written = signals
        assertTrue(written > 0)
        repeat(3) { cache(db) }
        assertEquals(written, signals)
        source.removed = 1
        db.save(account, start, history = source.history(actor, row.id, null)) { true }
        assertEquals(written + 1, signals)
    }

    @Test fun anUnchangedPollBeforeTheRefreshPointSkipsTheDatabaseAndItsDecrypts() = runTest {
        val generated = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        var pageKeyUses = 0
        val counted = KeystoreCredentialCipher { pageKeyUses++; generated }
        val db = LocalInbox(
            folder.root, "synthetic", { login }, { unlocked }, { now }, counted, input, StandardTestDispatcher(testScheduler),
        )
        cache(db)
        cache(db)
        val settled = pageKeyUses
        // Ten-second polls of the same list and conversation.
        repeat(3) {
            now = now.copy(elapsed = now.elapsed + 10_000, wall = now.wall + 10_000)
            cache(db)
        }
        assertEquals(settled, pageKeyUses)
        assertEquals(2, (db.restore(account, row.id)?.value as DirectMessagePage).items.size)
        // A changed page still reconciles and is saved.
        val restored = pageKeyUses
        source.removed = 1
        db.save(account, start, history = source.history(actor, row.id, null)) { true }
        assertTrue(pageKeyUses > restored)
        assertNull((db.restore(account, row.id)?.value as DirectMessagePage).items.last().text)
        // The five-minute refresh point opens the database again.
        db.save(account, start, history = source.history(actor, row.id, null)) { true }
        val refreshed = pageKeyUses
        now = now.copy(elapsed = now.elapsed + 300_000, wall = now.wall + 300_000)
        db.save(account, start, history = source.history(actor, row.id, null)) { true }
        assertTrue(pageKeyUses > refreshed)
        // A cleared archive never trusts an earlier digest.
        assertTrue(db.clear())
        val cleared = pageKeyUses
        cache(db)
        assertTrue(pageKeyUses > cleared)
        assertEquals(2, (db.restore(account, row.id)?.value as DirectMessagePage).items.size)
    }

    @Test fun aConversationDroppedByAListChangeIsWrittenAgainByTheNextUnchangedPoll() = runTest {
        val db = archive()
        cache(db)
        cache(db)
        assertNotNull(db.restore(account, row.id))
        // The list answer changes this conversation's row, which drops its saved page.
        db.save(account, start, inbox = DirectConversationPage(listOf(row.copy(sendRefusal = DirectMessageSendRefusal.BLOCKED)), null)) { true }
        assertNull(db.restore(account, row.id))
        // The same history as before must not be skipped as already saved.
        db.save(account, start, history = source.history(actor, row.id, null)) { true }
        assertNotNull(db.restore(account, row.id))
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
    private fun head(sequence: Long) {
        source.newest = sequence
        source.conversation = row.copy(
            lastMessage = checkNotNull(row.lastMessage).copy(sequence = sequence, text = "合成内容$sequence"),
        )
    }

    private suspend fun cacheWindow(db: LocalInbox, newest: Long = 100, pages: Int = 4) {
        head(newest)
        db.save(account, now, inbox = DirectConversationPage(listOf(source.conversation), null)) { true }
        var before: Long? = null
        repeat(pages) {
            val page = source.history(actor, row.id, before)
            db.save(account, now, history = page, before = before) { true }
            before = page.nextBefore
        }
    }

    @Test fun restartPresentsOlderPagesOnlyOnDemandWithoutAnActorOrServerCursor() = runTest {
        cacheWindow(archive())
        val reads = source.historyReads
        source.identity.value = source.identity.value.copy(status = IdentityStatus.UNAVAILABLE)
        val db = archive()
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        model.openSaved(source.conversation)
        runCurrent()
        assertEquals(30, model.state.value.opening?.recent?.size)
        for (size in listOf(60, 90, 100)) {
            val shown = checkNotNull(model.state.value.opening)
            assertTrue(shown.moreSaved)
            model.moreSaved(shown)
            model.moreSaved(shown)
            runCurrent()
            model.moreSaved(shown)
            runCurrent()
            val state = model.state.value
            assertEquals(size, state.opening?.recent?.size)
            assertEquals((100L downTo 101L - size).toList(), state.opening?.recent?.map { it.sequence })
            assertNull(state.history)
            assertNull(state.nextBefore)
            assertNull(state.conversation)
            assertNull(state.actor)
        }
        assertFalse(checkNotNull(model.state.value.opening).moreSaved)
        assertTrue(source.readReceipts.isEmpty() && source.writes.isEmpty())
        assertEquals(reads, source.historyReads)
        assertFalse(folder.root.walk().filter(File::isFile).any {
            it.readBytes().decodeToString().contains("合成内容20")
        })
        db.deny()
        runCurrent()
        assertNull(model.state.value.opening)
        assertNull(archive().restore(account, row.id, 41))
    }

    @Test fun aLateWithdrawalWinsAcrossMovingPageBoundariesAndRestart() = runTest {
        val db = archive()
        cacheWindow(db)
        val delayed = db.startRead()
        val unremoved = source.history(actor, row.id, 41)
        source.removed = 20
        val withdrawal = source.history(actor, row.id, 41)
        head(101)
        db.save(account, now, history = source.history(actor, row.id, null)) { true }
        db.save(account, now, history = withdrawal, started = delayed, before = 41) { true }
        db.save(account, now, history = unremoved, started = delayed, before = 41) { true }
        source.removed = null
        db.save(account, now, history = source.history(actor, row.id, 42), before = 42) { true }
        val restarted = archive()
        val saved = restarted.restore(account, row.id, 42)?.value as DirectMessagePage
        assertEquals((41L downTo 12L).toList(), saved.items.map { it.sequence })
        assertNull(saved.nextBefore)
        val changed = saved.items.single { it.sequence == 20L }
        assertTrue(changed.removed)
        assertNull(changed.text)
        login = "another-login"
        assertNull(restarted.restore(account, row.id, 42))
        login = "first"
        unlocked = false
        assertNull(restarted.restore(account, row.id, 42))
        unlocked = true
        now = now.copy(boot = now.boot + 1)
        assertNull(restarted.restore(account, row.id, 42))
    }

    @Test fun refreshingOnlyTheHeadDoesNotRenewOlderRowsOrPermitSkippingAnExpiredPage() = runTest {
        val db = archive()
        cacheWindow(db)
        now = start.copy(elapsed = start.elapsed + 600_000, wall = start.wall + 600_000)
        db.save(account, now, history = source.history(actor, row.id, null)) { true }
        db.save(account, now, history = source.history(actor, row.id, 41), before = 41) { true }
        now = start.copy(elapsed = start.elapsed + ReadingStamp.DAY, wall = start.wall + ReadingStamp.DAY)
        val refreshed = archive()
        val page = checkNotNull(refreshed.restore(account, row.id))
        assertFalse(page.moreSaved)
        assertNull(refreshed.restore(account, row.id, 71))
        assertNull(refreshed.restore(account, row.id, 41))
    }

    @Test fun aMissingPageAnInternalGapAndAJumpPastTheWindowNeverJoinDisjointRuns() = runTest {
        val db = archive()
        cacheWindow(db, pages = 1)
        val skipped = source.history(actor, row.id, 41)
        db.save(account, now, history = skipped, before = 41) { true }
        assertFalse(checkNotNull(db.restore(account, row.id)).moreSaved)
        assertNull(db.restore(account, row.id, 41))
        val next = source.history(actor, row.id, 71)
        db.save(account, now, history = next.copy(items = next.items.filterNot { it.sequence == 55L }), before = 71) { true }
        assertNull(archive().restore(account, row.id, 71))
        cacheWindow(db)
        head(235)
        db.save(account, now, history = source.history(actor, row.id, null)) { true }
        assertFalse(checkNotNull(db.restore(account, row.id)).moreSaved)
        assertNull(db.restore(account, row.id, 206))
        assertNull(db.restore(account, row.id, 41))
    }

    @Test fun windowBoundAndPressureReclaimPreserveTheActiveChatAndUnsentText() = runTest {
        val db = archive()
        var signals = 0
        db.onCacheWrite = { signals++ }
        val coldId = row.id.dropLast(1) + if (row.id.last() == 'f') "a" else "f"
        val cold = source.history(actor, row.id, null)
        db.save(account, now, history = cold.copy(
            conversation = row.copy(id = coldId), items = cold.items.map { it.copy(conversationId = coldId) },
        )) { true }
        assertTrue(db.restore(account, coldId) != null)
        cacheWindow(db, newest = 160, pages = 6)
        assertTrue(signals > 0)
        assertEquals(DraftWrite.Saved, db.writeDraft(account, row.participant.id, UnsentText("合成文字")) { true })
        val limit = checkNotNull(db.restore(account, row.id, 71))
        assertEquals(41L, (limit.value as DirectMessagePage).items.last().sequence)
        assertFalse(limit.moreSaved)
        assertNull(db.restore(account, row.id, 41))
        val before = signals
        assertTrue(db.reclaim())
        assertEquals(before, signals)
        val restarted = archive()
        assertNull(restarted.restore(account, coldId))
        assertTrue(restarted.restore(account, row.id, 71) != null)
        assertTrue(restarted.restore(account, null) != null)
        assertEquals("合成文字", restarted.readDraft(account, row.participant.id)?.value?.text)
    }

    @Test fun delayedOlderReadKeepsTheProjectionSeparateAndReconcilesRemovalWithoutTouchingDraft() = runTest {
        val db = archive()
        cacheWindow(db)
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, source.conversation)
        runCurrent()
        val target = checkNotNull(model.state.value.target)
        val revision = model.state.value.draftRevision
        model.edit(actor, target, revision, "合成未发")
        val wait = kotlinx.coroutines.CompletableDeferred<Unit>()
        source.historyGate = wait
        val reads = source.historyReads
        model.loadMore(actor)
        runCurrent()
        val loading = model.state.value
        assertEquals(30, loading.history?.size)
        assertEquals(71L, loading.nextBefore)
        assertEquals((70L downTo 41L).toList(), loading.opening?.recent?.map { it.sequence })
        model.send(actor, target, revision)
        model.markConversation(actor, target, 50L)
        model.visibleOlderPage(actor, target, 71L)
        runCurrent()
        assertTrue(source.writes.isEmpty() && source.readReceipts.isEmpty())
        assertEquals(reads + 1, source.historyReads)
        source.removed = 50
        wait.complete(Unit)
        runCurrent()
        val reconciled = model.state.value
        assertNull(reconciled.opening)
        assertEquals(60, reconciled.history?.size)
        assertTrue(reconciled.history!!.single { it.sequence == 50L }.removed)
        assertEquals("合成未发", reconciled.draft)
        assertEquals(41L, reconciled.nextBefore)
    }

    @Test fun aDamagedUniqueCopyCannotBeOverwrittenOrClearedAsAnEmptyDraft() = runTest {
        val db = archive()
        val peer = row.participant.id
        assertEquals(DraftWrite.Saved, db.writeDraft(account, peer, UnsentText("合成草稿")) { true })
        val file = folder.root.walk().single(File::isFile)
        file.writeBytes(byteArrayOf(1, 2))
        assertEquals(DraftWrite.Failed, db.writeDraft(account, peer, UnsentText("合成更新")) { true })
        assertEquals(DraftWrite.Failed, db.writeDraft(account, peer, UnsentText("")) { true })
        assertTrue(file.readBytes().contentEquals(byteArrayOf(1, 2)))
    }

    @Test fun foregroundReuseHonorsAccountSequenceDeadlineAndRevocation() = runTest {
        val db = archive()
        cache(db)
        val saved = checkNotNull(db.restore(account, row.id))
        val page = saved.value as DirectMessagePage
        db.keepOpened(actor, 1, start.elapsed, page, saved)
        assertEquals(page, db.alreadyOpened(actor, 1, row.id, start.elapsed + 100)?.value)
        assertNull(db.alreadyOpened(actor, 2, row.id, start.elapsed + 100))
        assertNull(db.alreadyOpened(actor, 1, row.id, start.elapsed + 20_000))
        db.leaveForeground()
        assertNull(db.alreadyOpened(actor, 1, row.id, start.elapsed + 100))
        db.keepOpened(actor, 1, start.elapsed, page, saved)
        db.invalidate()
        assertNull(db.alreadyOpened(actor, 1, row.id, start.elapsed + 200))
    }

    @Test fun pressureRefusalDoesNotCreateANewDatabaseOrRejectAnUnsentDraft() = runTest {
        val db = archive()
        db.mayWriteCache = { false }
        cache(db)
        assertNull(db.restore(account, row.id))
        assertEquals(DraftWrite.Saved, db.writeDraft(account, row.participant.id, UnsentText("合成文字")) { true })
        assertEquals("合成文字", db.readDraft(account, row.participant.id)?.value?.text)
    }

    @Test fun aServerEmptyPageAndDelayedWithdrawalsAlsoInvalidateUnderPressure() = runTest {
        val db = archive()
        cache(db)
        db.mayWriteCache = { false }
        db.save(account, now, inbox = DirectConversationPage(emptyList(), null)) { true }
        assertNull(archive().restore(account, null))
        assertNull(archive().restore(account, row.id))
        db.mayWriteCache = { true }
        val earlier = db.startRead()
        cache(db)
        val removed = row.copy(lastMessage = checkNotNull(row.lastMessage).copy(text = null, removed = true))
        db.save(account, now, inbox = DirectConversationPage(listOf(removed), null), started = earlier) { true }
        assertNull(archive().restore(account, row.id))
    }

    @Test fun aDelayedOlderPageCannotResurrectAConfirmedLocalWithdrawal() = runTest {
        val db = archive()
        source.removed = 55
        cacheWindow(db)
        source.removed = null
        val model = MessageCenterModel(object : MessageSources by source { override val archive = db }, backgroundScope)
        model.setActive(true)
        runCurrent()
        model.openConversation(actor, source.conversation)
        runCurrent()
        val wait = kotlinx.coroutines.CompletableDeferred<Unit>()
        source.historyGate = wait
        model.loadMore(actor)
        runCurrent()
        assertTrue(model.state.value.opening!!.recent.single { it.sequence == 55L }.removed)
        wait.complete(Unit)
        runCurrent()
        val late = model.state.value.history!!.single { it.sequence == 55L }
        assertTrue(late.removed)
        assertNull(late.text)
    }

    @Test fun aNewerReadForAnotherPeerCannotMaskAnImplicitRemoval() = runTest {
        val db = archive()
        val another = row.copy(
            id = row.id.dropLast(1) + "e",
            participant = row.participant.copy(id = "user-" + "9".repeat(32)),
        )
        for (allowWrites in listOf(true, false)) {
            db.mayWriteCache = { true }
            db.save(account, now, inbox = DirectConversationPage(listOf(row, another), null)) { true }
            val first = source.history(actor, row.id, null)
            db.save(account, now, history = first) { true }
            val slow = db.startRead()
            val second = DirectMessagePage(another, first.items.map { it.copy(conversationId = another.id) }, null)
            db.save(account, now, history = second) { true }
            assertTrue(db.restore(account, row.id) != null)
            db.mayWriteCache = { allowWrites }
            db.save(account, now, inbox = DirectConversationPage(listOf(another), null), started = slow) { true }
            val reopened = archive()
            assertNull(reopened.restore(account, row.id))
            val list = reopened.restore(account, null)?.value as? DirectConversationPage
            assertFalse(list?.items?.any { it.id == row.id } == true)
        }
    }
}
