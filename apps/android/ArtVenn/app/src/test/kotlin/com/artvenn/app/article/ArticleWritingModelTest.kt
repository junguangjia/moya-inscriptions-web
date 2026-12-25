package com.artvenn.app.article

import androidx.lifecycle.viewModelScope
import com.artvenn.app.R
import com.artvenn.app.messages.DraftWrite
import com.artvenn.app.publishing.PublishingActor
import com.artvenn.model.ArticleDraft
import com.artvenn.model.ArticleDraftPage
import com.artvenn.model.ArticlePublicationResult
import com.artvenn.model.ArticleValidationIssue
import com.artvenn.model.ArticleValidationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArticleWritingModelTest {
    // Joining also waits for JSON work dispatched to Default outside the test clock.
    private suspend fun ArticleWritingModel.settled() {
        viewModelScope.coroutineContext.job.children.toList().joinAll()
        assertFalse(busy)
    }

    private fun trial(block: suspend (ArticleWritingModel, WritingSources) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val source = WritingSources()
        val model = ArticleWritingModel(source, ArticleEditorEntry.NEW)
        try {
            block(model, source)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun typingPersistsLocallyAndOnlyAnExplicitSaveCreatesARemoteDraft() = trial { model, source ->
        val block = model.copy.blocks.single().withRuns(listOf(Ink("初拓")))
        model.edit(model.copy.update(block))
        model.edit(model.copy.copy(title = "题记"))
        model.settled()
        assertTrue(model.synced)
        assertEquals(model.copy, source.storedCopy)
        assertTrue(source.remote.isEmpty())

        model.save()
        model.settled()
        assertEquals(R.string.article_saved, model.message)
        assertEquals(source.id, model.copy.remote)
        assertFalse(model.copy.modified)
        assertEquals(model.copy, source.storedCopy)
        model.save()
        model.settled()
        assertEquals(listOf("save"), source.remote)
    }

    @Test fun aFailedLocalWritePreservesPriorTextBlocksSendingAndPreventsClosing() = trial { model, source ->
        model.edit(model.copy.copy(title = "上一次"))
        model.settled()
        source.full = true
        model.edit(model.copy.copy(title = "保留新输入"))
        model.submit()
        model.settled()
        assertEquals(R.string.article_local_failed, model.message)
        assertFalse(model.synced)
        assertEquals("上一次", source.storedCopy?.title)
        assertEquals("保留新输入", model.copy.title)
        assertTrue(source.remote.isEmpty())

        var closed = false
        model.leave { closed = true }
        model.settled()
        assertFalse(closed)
        source.full = false
        model.leave { closed = true }
        model.settled()
        assertTrue(closed)
        assertEquals("保留新输入", source.storedCopy?.title)
        assertTrue(source.remote.isEmpty())
    }

    @Test fun blankTitleDoesNotCancelTheLastParagraphAutosave() = trial { model, source ->
        model.edit(model.copy.update(model.copy.blocks.single().withRuns(listOf(Ink("正文先写")))))
        model.submit()
        model.settled()
        assertEquals(R.string.article_need_title, model.message)
        assertEquals("正文先写", source.storedCopy?.blocks?.single()?.text)
        assertTrue(source.remote.isEmpty())
    }

    @Test fun serverValidationAndPreviewMustBothAcceptTheCandidate() = trial { model, source ->
        model.edit(model.copy.copy(title = "题跋"))
        source.validationIssue = "title_required"
        model.submit()
        model.settled()
        assertEquals(R.string.article_need_title, model.message)
        assertEquals(listOf("save", "validate"), source.remote)

        source.validationIssue = null
        source.previewIssue = "missing_image"
        model.submit()
        model.settled()
        assertEquals(R.string.article_image_failed, model.message)
        assertEquals(listOf("save", "validate", "validate", "preview"), source.remote)
        assertTrue(source.sent.isEmpty())
        assertTrue(model.writable)
    }

    @Test fun failingToRecordTheSubmissionBeforeSendingLeavesTheTextEditable() = trial { model, source ->
        source.refusePending = true
        model.edit(model.copy.copy(title = "旧稿"))
        model.submit()
        model.settled()
        assertEquals(R.string.article_local_failed, model.message)
        assertEquals(listOf("save", "validate", "preview"), source.remote)
        assertFalse(model.copy.awaitingPublication)
        assertTrue(model.writable)
        model.edit(model.copy.copy(title = "继续改稿"))
        model.settled()
        assertEquals("继续改稿", source.storedCopy?.title)
        assertTrue(source.sent.isEmpty())
    }

    @Test fun anUnansweredPublicationSurvivesRestartAndReplaysOnlyOnExplicitRetry() = trial { model, source ->
        source.loseReceipt = true
        model.edit(model.copy.copy(title = "山川题记"))
        model.submit()
        model.submit()
        model.settled()
        val sent = source.sent.single()
        assertEquals(R.string.article_unknown, model.message)
        assertEquals(sent, source.storedCopy)
        assertTrue(sent.awaitingPublication)
        assertFalse(model.writable)
        model.edit(model.copy.copy(title = "误触"))
        assertEquals(sent, model.copy)

        val reopened = ArticleWritingModel(source, ArticleEditorEntry.DRAFTS)
        try {
            reopened.settled()
            val (stored, draft) = reopened.local.single()
            reopened.start(draft, stored)
            reopened.settled()
            assertEquals(sent, reopened.copy)
            assertFalse(reopened.writable)
            assertEquals(listOf(sent), source.sent)

            source.loseReceipt = false
            reopened.submit()
            reopened.settled()
            assertEquals(listOf(sent, sent), source.sent)
            assertEquals(listOf("save", "validate", "preview", "publish", "list", "publish"), source.remote)
            assertEquals(R.string.article_published, reopened.message)
            assertEquals("published", reopened.copy.status)
            assertNull(source.storedCopy)

            reopened.submit()
            reopened.settled()
            assertEquals(2, source.sent.size)
            reopened.edit(reopened.copy.copy(title = "修订"))
            reopened.settled()
            assertNotEquals(sent.publishId, reopened.copy.publishId)
            assertEquals("修订", source.storedCopy?.title)
        } finally {
            reopened.viewModelScope.cancel()
        }
    }

    @Test fun pendingIsReadOnlyAndOnlyExplicitWithdrawalUnlocksIt() = trial { model, source ->
        source.publicationStatus = "pending"
        model.edit(model.copy.copy(title = "送审"))
        model.submit()
        model.settled()
        assertEquals(R.string.article_pending, model.message)
        assertFalse(model.writable)
        model.edit(model.copy.copy(title = "误改"))
        model.submit()
        model.settled()
        assertEquals(1, source.sent.size)
        assertEquals("送审", model.copy.title)

        model.withdraw()
        model.settled()
        assertTrue(model.writable)
        assertEquals(R.string.article_withdrawn, model.message)
        assertEquals("withdrawn", model.copy.status)
        assertEquals("withdraw", source.remote.last())
    }

    @Test fun interruptedCreationKeepsItsOriginalBodyAndIdBeforeApplyingANewerEdit() = trial { model, source ->
        model.edit(model.copy.copy(title = "第一稿"))
        source.loseSave = true
        model.save()
        model.settled()
        val original = source.saved.single()
        assertEquals(R.string.article_sync_failed, model.message)
        assertTrue(model.writable)
        model.edit(model.copy.copy(title = "第二稿"))
        model.settled()
        assertEquals(original.saveId, source.storedCopy?.saving?.id)
        source.loseSave = false
        model.save()
        model.settled()
        assertEquals(3, source.saved.size)
        assertEquals(original.saveId, source.saved[1].saveId)
        assertEquals(original.title, source.saved[1].title)
        assertEquals(1, source.saved[2].version)
        assertEquals(source.id, source.saved[2].remote)
        assertEquals("第二稿", model.copy.title)
        assertEquals(2, model.copy.version)
        assertEquals(null, model.copy.saving)
    }

    @Test fun explicitRejectionClearsOnlyTheSubmittedIntentAndKeepsEditableContent() = trial { model, source ->
        model.edit(model.copy.copy(title = "保存原文"))
        source.rejection = 422
        model.submit()
        model.settled()
        assertEquals(R.string.article_image_failed, model.message)
        assertTrue(model.writable)
        assertEquals(false, source.storedCopy?.awaitingPublication)
        assertEquals("保存原文", source.storedCopy?.title)
        model.edit(model.copy.copy(title = "修订"))
        source.rejection = null
        model.submit()
        model.settled()
        assertEquals("修订", model.copy.title)
        assertEquals("published", model.copy.status)
        assertTrue(source.sent[0].publishId != source.sent[1].publishId)
    }

    @Test fun onlyNewUploadsNeedCloudRetentionBeforeLeavingAndFailedSyncDoesNotClose() = trial { model, source ->
        val id = "media-item-" + "c".repeat(32)
        val blank = model.copy
        assertTrue(blank.insert(model.selected, id).temporaryImages.isEmpty())
        model.edit(blank.insert(model.selected, id, uploaded = true))
        model.settled()
        val local = checkNotNull(source.storedCopy)
        val picture = local.blocks.first { it.ref != null }
        assertTrue(picture.ref in local.temporaryImages)
        assertEquals(local.temporaryImages, local.remove(picture).temporaryImages)
        assertTrue(local.copy(cover = null).remove(picture).temporaryImages.isEmpty())
        var exits = 0
        source.loseSave = true
        model.save { exits++ }
        model.settled()
        assertEquals(0, exits)
        assertTrue(model.copy.temporaryImages.isNotEmpty())
        source.loseSave = false
        model.save { exits++ }
        model.settled()
        assertEquals(1, exits)
        assertTrue(model.copy.temporaryImages.isEmpty())
        assertTrue(source.sent.isEmpty())
    }

    @Test fun afterAccountSwitchTheOldEditorCannotSaveOrSubmit() = trial { model, source ->
        model.edit(model.copy.copy(title = "甲的草稿"))
        model.settled()
        source.active = false
        model.edit(model.copy.copy(title = "乙的输入"))
        model.save()
        model.submit()
        model.settled()
        assertEquals("甲的草稿", model.copy.title)
        assertEquals(model.copy, source.storedCopy)
        assertTrue(source.remote.isEmpty())
    }
}

internal class WritingSources : ArticleSources {
    override val actor = PublishingActor("user-" + "a".repeat(32), 1)
    val id = "article-" + "b".repeat(32)
    val remote = mutableListOf<String>()
    val sent = mutableListOf<ArticleCopy>()
    var active = true
    var full = false
    var refusePending = false
    var loseReceipt = false
    var loseSave = false
    var rejection: Int? = null
    val saved = mutableListOf<ArticleCopy>()
    var validationIssue: String? = null
    var previewIssue: String? = null
    var publicationStatus = "published"
    private var entry: ArticleLocalDraft? = null
    val storedCopy get() = entry?.let { Json.decodeFromString(ArticleCopy.serializer(), it.payload) }

    override fun current() = active
    override suspend fun local() = listOfNotNull(entry)

    override suspend fun store(previous: ArticleLocalDraft?, next: ArticleLocalDraft): DraftWrite {
        if (previous != entry) return DraftWrite.Conflict
        if (full || refusePending && Json.decodeFromString(ArticleCopy.serializer(), next.payload).awaitingPublication) {
            return DraftWrite.Full
        }
        entry = next
        return DraftWrite.Saved
    }

    override suspend fun discard(draft: ArticleLocalDraft): DraftWrite {
        if (draft != entry) return DraftWrite.Conflict
        entry = null
        return DraftWrite.Saved
    }

    override suspend fun list(cursor: String?): ArticleDraftPage {
        remote += "list"
        return ArticleDraftPage(emptyList(), null)
    }

    private fun draft(copy: ArticleCopy, status: String) = ArticleDraft(
        id, actor.id, copy.version + 1, copy.title, copy.cover, copy.document, status,
        copy.version.takeIf { status == "published" }, "2026-12-01T12:00:00Z", "a".repeat(64),
    )

    override suspend fun save(copy: ArticleCopy): ArticleDraft {
        remote += "save"
        saved += copy
        if (loseSave) error("Synthetic save interruption")
        return draft(copy, "draft")
    }

    private fun result(copy: ArticleCopy, issue: String?) = ArticleValidationResult(
        checkNotNull(copy.remote), copy.version, checkNotNull(copy.fingerprint), issue == null,
        listOfNotNull(issue?.let { ArticleValidationIssue(it, JsonArray(emptyList())) }),
    )

    override suspend fun validate(copy: ArticleCopy): ArticleValidationResult {
        remote += "validate"
        return result(copy, validationIssue)
    }

    override suspend fun preview(copy: ArticleCopy): ArticleValidationResult {
        remote += "preview"
        return result(copy, previewIssue)
    }

    override suspend fun publish(copy: ArticleCopy): ArticlePublicationResult {
        remote += "publish"
        sent += copy
        check(storedCopy == copy && copy.awaitingPublication)
        rejection?.let { throw com.artvenn.network.PublicApiFailure(it, null) }
        if (loseReceipt) error("Synthetic interruption")
        return ArticlePublicationResult(copy.publishId, publicationStatus, draft(copy, publicationStatus))
    }

    override suspend fun withdraw(copy: ArticleCopy): ArticleDraft {
        remote += "withdraw"
        return draft(copy, "withdrawn")
    }

    override suspend fun media(cursor: String?) = error("Unexpected media request")
    override suspend fun read(id: String) = error("Unexpected remote read")
    override suspend fun delete(copy: ArticleCopy) = error("Unexpected delete")
}
