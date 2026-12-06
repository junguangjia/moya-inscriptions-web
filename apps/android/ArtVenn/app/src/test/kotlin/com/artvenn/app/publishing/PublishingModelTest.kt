package com.artvenn.app.publishing

import com.artvenn.app.discussion.EditorReplacement
import com.artvenn.app.discussion.remapDiscussionMentions
import com.artvenn.model.ApiError
import com.artvenn.model.ApiErrorCode
import com.artvenn.model.CreatePublishingSession
import com.artvenn.model.DeletePublishingDraft
import com.artvenn.model.MentionReference
import com.artvenn.model.NewPublishingDraft
import com.artvenn.model.PublishingComponentRole
import com.artvenn.model.PublishingComponentState
import com.artvenn.model.PublishingContentItem
import com.artvenn.model.PublishingDraft
import com.artvenn.model.PublishingDraftKind
import com.artvenn.model.PublishingDraftPage
import com.artvenn.model.PublishingDraftSaveResult
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingItemKind
import com.artvenn.model.PublishingLimits
import com.artvenn.model.PublishingMediaComponent
import com.artvenn.model.PublishingMediaItem
import com.artvenn.model.PublishingMediaProgress
import com.artvenn.model.PublishingMediaState
import com.artvenn.model.PublishingProcessing
import com.artvenn.model.PublishingProcessingPhase
import com.artvenn.model.PublishingQuality
import com.artvenn.model.PublishingUploadReceipt
import com.artvenn.model.RegisterStandardImage
import com.artvenn.model.ResetPublishingComponent
import java.io.InputStream
import com.artvenn.model.PublishingReadiness
import com.artvenn.model.PublishingSaveStatus
import com.artvenn.model.PublishingSession
import com.artvenn.model.PublishingSessionState
import com.artvenn.model.PublishingSubmissionCommand
import com.artvenn.model.PublishingSubmissionResult
import com.artvenn.model.PublishingVisibility
import com.artvenn.model.SavePublishingDraft
import com.artvenn.model.StandardStillOutcome
import com.artvenn.model.StandardStillType
import com.artvenn.model.WorkAuthorship
import com.artvenn.model.WorkAuthorshipKind
import com.artvenn.model.WorkSubmissionReceipt
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.PublicApiUnreachable
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PublishingModelTest {
    @Test
    fun publishingKeepsAnUntouchedMentionSpanAndDropsAChangedHandle() {
        val reference = MentionReference("user-" + "a".repeat(32), "moyatest", 0, 9)
        assertEquals(listOf(reference), remapDiscussionMentions(
            listOf(reference), listOf(EditorReplacement(9, 9, 3)), "@moyatest-后续", requireBoundary = false,
        ))
        assertTrue(remapDiscussionMentions(
            listOf(reference), listOf(EditorReplacement(1, 2, 1)), "@noyatest", requireBoundary = false,
        ).isEmpty())
    }

    @Test
    fun aMentionKeepsNormalizedUtf16PositionsAndExistingPhotoInDraftAndSubmission() = runTest {
        val photo = PublishingContentItem(
            "photo-one", "media-item-" + "a".repeat(32), PublishingItemKind.STATIC, PublishingQuality.STANDARD,
            PublishingEdit(rotation = 0, crop = null),
        )
        val before = textContent.copy(items = listOf(photo), coverKey = photo.key,
            timelineEntryId = "timeline-one", visibility = PublishingVisibility.SELF)
        val body = " 😀\r\n @moyatest \r\n"
        val start = body.indexOf('@')
        val mention = MentionReference("user-" + "d".repeat(32), "moyatest", start, start + 9)
        val expected = mention.copy(start = 4, end = 13)
        val sources = FakePublishingSources()
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit()
        model.change(actor, before)
        model.changeBody(actor, body, listOf(mention))
        model.changeBody(other, "Should never replace this editor", emptyList())
        model.saveDraft()
        runCurrent()

        val saved = checkNotNull(sources.saved[actor.id]).content
        assertEquals(before.copy(body = "😀\n @moyatest", mentions = listOf(expected)), saved)
        model.preview()
        model.publish()
        runCurrent()
        val submission = sources.submissions.single()
        assertEquals("timeline-one", submission.timelineEntryId)
        assertEquals(saved.copy(timelineEntryId = null), submission.content)
    }

    @Test
    fun choosingATimelineEntryOnStartDoesNotOpenTheAlbumOrCreateACloudDraft() = runTest {
        val sources = FakePublishingSources()
        val model = PublishingModel(sources, backgroundScope, timelineEntryId = "first")
        runCurrent()

        model.selectStartTimeline(actor, "second")
        runCurrent()

        assertEquals(PublishingScreen.START, model.state.value.screen)
        val local = checkNotNull(sources.saved[actor.id])
        assertEquals("second", local.content.timelineEntryId)
        assertNull(local.origin)
        assertTrue(sources.submissions.isEmpty())

        model.edit()
        assertEquals(PublishingScreen.EDIT, model.state.value.screen)
        assertEquals("second", model.state.value.journal?.content?.timelineEntryId)
    }

    @Test
    fun photoDescriptionBackAndReselectionKeepTheExistingJournalUntilAnotherPickSucceeds() = runTest {
        val photo = LocalPublishingPhoto(
            PreparedPublishingPhoto(
                "12345678-0000-4000-8000-000000000001", 640, 480, 500, StandardStillType.JPEG,
                StandardStillOutcome.OPTIMIZED, "a".repeat(64),
            ),
            "12345678-0000-4000-8000-000000000002",
        )
        val journal = PublishingJournal(textContent, photos = listOf(photo))
        val sources = FakePublishingSources().apply { saved[actor.id] = journal }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit()
        assertEquals(PublishingScreen.MEDIA, model.state.value.screen)
        model.showDescription()
        assertEquals(PublishingScreen.EDIT, model.state.value.screen)
        model.back { error("Back should reopen the photo stage") }
        assertEquals(PublishingScreen.MEDIA, model.state.value.screen)
        model.chooseNewPhotos()
        assertTrue(model.state.value.reselecting)
        assertEquals(PublishingScreen.START, model.state.value.screen)
        assertEquals(journal, sources.saved[actor.id])
        model.undoPhotoReselection()
        assertEquals(PublishingScreen.MEDIA, model.state.value.screen)
        assertEquals(listOf(photo), model.state.value.journal?.photos)
    }

    @Test
    fun confirmedUploadBecomesReadyWithoutAnotherTapAndKeepsPollingHighResolution() = runTest {
        val itemId = "media-item-" + "a".repeat(32)
        val componentId = "media-component-" + "b".repeat(32)
        val photo = LocalPublishingPhoto(
            PreparedPublishingPhoto(
                "12345678-0000-4000-8000-000000000001", 640, 480, 500, StandardStillType.JPEG,
                StandardStillOutcome.OPTIMIZED, "a".repeat(64),
            ),
            "12345678-0000-4000-8000-000000000002", itemId, componentId,
            phase = PublishingPhotoPhase.PROCESSING,
        )
        val readyItem = PublishingMediaItem(
            itemId, PublishingItemKind.STATIC, PublishingQuality.STANDARD, PublishingMediaState.READY, null,
            listOf(PublishingMediaComponent(componentId, PublishingComponentRole.STILL, PublishingComponentState.VERIFIED, 500, 500)),
        )
        val started = PublishingMediaProgress(
            readyItem.copy(state = PublishingMediaState.PROCESSING),
            PublishingProcessing(PublishingProcessingPhase.PROCESSING, PublishingProcessingPhase.WAITING, 0),
        )
        val previewReady = PublishingMediaProgress(
            readyItem, PublishingProcessing(PublishingProcessingPhase.READY, PublishingProcessingPhase.QUEUED, 2),
        )
        val complete = PublishingMediaProgress(
            readyItem, PublishingProcessing(PublishingProcessingPhase.READY, PublishingProcessingPhase.READY, 3),
        )
        val reads = mutableListOf<String>()
        val sources = FakePublishingSources().apply {
            saved[actor.id] = PublishingJournal(textContent, photos = listOf(photo))
            progressReader = { account, id ->
                assertEquals(actor, account)
                reads += id
                when (reads.size) {
                    1 -> started
                    2 -> previewReady
                    3 -> complete
                    else -> error("A completed photo must stop polling")
                }
            }
        }
        val model = PublishingModel(sources, backgroundScope)
        backgroundScope.launch { model.observePhotoProgress() }
        runCurrent()
        model.edit()
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(PublishingPhotoPhase.PROCESSING, model.state.value.journal?.photos?.single()?.phase)
        assertFalse(model.state.value.busy)

        model.showDescription()
        val typed = textContent.copy(title = "处理时继续输入")
        model.change(actor, typed)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(PublishingPhotoPhase.READY, model.state.value.journal?.photos?.single()?.phase)
        assertEquals(true, model.state.value.journal?.photos?.single()?.highResolutionPending)

        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(listOf(itemId, itemId, itemId), reads)
        assertEquals(typed, sources.saved[actor.id]?.content)
        assertEquals(false, sources.saved[actor.id]?.photos?.single()?.highResolutionPending)
    }

    @Test
    fun confirmedValidationFailureUnlocksTheDraftForAddingARequiredPhoto() = runTest {
        val sources = FakePublishingSources().apply {
            submitRefusal = PublicApiFailure(422, ApiError(ApiErrorCode.INVALID_INPUT, "image_required", "fixture"))
        }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit()
        model.change(actor, textContent)
        model.preview()
        model.publish()
        runCurrent()

        assertEquals(PublishingNotice.IMAGE_REQUIRED, model.state.value.notice)
        assertEquals(PublishingScreen.EDIT, model.state.value.screen)
        assertNull(sources.saved[actor.id]?.pendingSubmit)
        assertEquals(textContent, sources.saved[actor.id]?.content)
        assertTrue(sources.receiptReads.isEmpty())
    }

    @Test
    fun temporaryEditorKeepsDraftAndPendingSubmissionOutOfRecovery() = runTest {
        val sources = FakePublishingSources()
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit(temporary = true)
        model.change(actor, textContent)
        advanceTimeBy(301)
        model.saveDraft()
        runCurrent()
        assertTrue(model.state.value.temporary)
        assertNull(sources.saved[actor.id])

        model.preview()
        model.publish()
        runCurrent()
        assertNotNull(model.state.value.journal?.pendingSubmit)
        assertEquals(1, sources.submissions.size)
        assertNull(sources.saved[actor.id])

        val recreated = PublishingModel(sources, backgroundScope)
        runCurrent()
        assertFalse(recreated.state.value.temporary)
        assertNull(recreated.state.value.journal)
    }

    @Test
    fun differentTimelineContextOffersExistingDeviceWorkWithoutChangingItsAssociation() = runTest {
        val sources = FakePublishingSources().apply {
            saved[actor.id] = PublishingJournal(textContent.copy(timelineEntryId = "first"), dirty = true)
        }
        val model = PublishingModel(sources, backgroundScope, timelineEntryId = "second")
        runCurrent()
        model.edit()
        assertEquals(PublishingNotice.OTHER_CONTEXT, model.state.value.notice)
        assertEquals(PublishingScreen.START, model.state.value.screen)
        model.edit(resumeOther = true)
        assertEquals("first", model.state.value.journal?.content?.timelineEntryId)
    }

    @Test
    fun cameraSourceCleanupRunsWhenAnOperationCannotAcceptTheResult() = runTest {
        val model = PublishingModel(FakePublishingSources(), backgroundScope)
        var cleanedUp = 0
        model.pickPhotos(actor, emptyList()) { cleanedUp++ }
        assertEquals(1, cleanedUp)

        runCurrent()
        model.edit()
        model.pickPhotos(actor.copy(revision = actor.revision + 1), emptyList()) { cleanedUp++ }
        runCurrent()
        assertEquals(2, cleanedUp)
        assertTrue(model.state.value.journal?.photos.orEmpty().isEmpty())
    }

    @Test
    fun cropAllAndUndoPersistOnlyEditIntents() = runTest {
        val first = LocalPublishingPhoto(
            PreparedPublishingPhoto(
                "11111111-1111-4111-8111-111111111111", 4000, 3000, 10,
                StandardStillType.JPEG, StandardStillOutcome.RETAINED, "1".repeat(64),
            ),
            "22222222-2222-4222-8222-222222222222",
        )
        val second = first.copy(
            prepared = first.prepared.copy(key = "33333333-3333-4333-8333-333333333333", width = 3000, height = 4000),
            registerId = "44444444-4444-4444-8444-444444444444",
        )
        val sources = FakePublishingSources().apply {
            saved[actor.id] = PublishingJournal(textContent, photos = listOf(first, second))
        }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit()
        model.cropPhotos(actor, first.key, PublishingCropPreset.SQUARE, all = true)
        runCurrent()

        val cropped = checkNotNull(sources.saved[actor.id]).photos
        assertEquals(listOf(first.prepared, second.prepared), cropped.map(LocalPublishingPhoto::prepared))
        assertEquals(listOf(first.registerId, second.registerId), cropped.map(LocalPublishingPhoto::registerId))
        assertTrue(cropped.all { it.edit.crop != null })

        model.undoCrop(actor)
        runCurrent()
        assertEquals(listOf(first, second), sources.saved[actor.id]?.photos)
        assertNull(model.state.value.cropUndo)
    }

    @Test
    fun processRecreationChecksTheReceiptBeforeAllowingTheExactOriginalCommandToRetry() = runTest {
        val sources = FakePublishingSources()
        val first = PublishingModel(sources, backgroundScope)
        runCurrent()
        first.edit()
        first.change(actor, textContent)
        first.preview()
        first.publish()
        runCurrent()

        val original = sources.submissions.single()
        assertEquals(original, sources.saved[actor.id]?.pendingSubmit)
        assertEquals(listOf(original.requestId), sources.receiptReads)
        assertEquals(PublishingNotice.UNKNOWN_RESULT, first.state.value.notice)

        val second = PublishingModel(sources, backgroundScope)
        runCurrent()
        assertEquals(original, second.state.value.journal?.pendingSubmit)
        assertEquals(1, sources.submissions.size)
        sources.submitSucceeds = true
        second.checkSubmission(retry = true)
        runCurrent()
        assertEquals(listOf(original, original), sources.submissions)
        assertEquals(listOf(original.requestId, original.requestId), sources.receiptReads)
        assertEquals(original.requestId, second.state.value.receipt?.requestId)
        assertNull(sources.saved[actor.id])
    }

    @Test
    fun aPublishedReceiptNeverCausesAnotherWrite() = runTest {
        val sources = FakePublishingSources()
        val first = PublishingModel(sources, backgroundScope)
        runCurrent()
        first.edit()
        first.change(actor, textContent)
        first.preview()
        first.publish()
        runCurrent()
        val original = sources.submissions.single()
        sources.returnedReceipt = sources.receiptFor(original)
        first.checkSubmission(retry = true)
        runCurrent()
        assertEquals(1, sources.submissions.size)
        assertNotNull(first.state.value.receipt)
        assertNull(sources.saved[actor.id])
    }

    @Test
    fun cloudSaveLostResponseIsProvenByRevisionAndContentWithoutSavingAgain() = runTest {
        val sources = FakePublishingSources()
        val start = PublishingModel(sources, backgroundScope)
        runCurrent()
        start.edit()
        start.change(actor, textContent)
        start.saveDraft()
        runCurrent()
        assertEquals(1L, start.state.value.journal?.origin?.revision)
        start.change(actor, textContent.copy(title = "第二版"))
        start.saveDraft()
        runCurrent()
        assertNotNull(start.state.value.journal?.pendingSnapshot)
        assertEquals(1, sources.saveCalls)
        start.saveDraft()
        runCurrent()
        assertEquals(1, sources.saveCalls)
        assertEquals(2L, start.state.value.journal?.origin?.revision)
        assertEquals("第二版", start.state.value.journal?.content?.title)
        assertNull(start.state.value.journal?.pendingSnapshot)
    }

    @Test
    fun switchedAccountCannotReceiveLatePublishingResultOrTheOtherAccountsText() = runTest {
        val sources = FakePublishingSources()
        val blocked = CompletableDeferred<Unit>()
        sources.delayedSubmit = blocked
        sources.submitSucceeds = true
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit()
        model.change(actor, textContent)
        model.preview()
        model.publish()
        runCurrent()
        assertEquals(1, sources.submissions.size)
        sources.identity.value = IdentityState(other.id, null, IdentityStatus.CONFIRMED, other.revision, 2)
        runCurrent()
        model.change(actor, textContent.copy(title = "不应显示"))
        blocked.complete(Unit)
        runCurrent()
        assertEquals(other, model.state.value.actor)
        assertNull(model.state.value.journal)
        assertNull(model.state.value.receipt)
        assertNull(sources.saved[other.id])
        assertNotNull(sources.saved[actor.id]?.pendingSubmit)
    }

    @Test
    fun textLimitsCountCodePointsAndRejectBrokenUnicode() {
        assertTrue(textContent.copy(title = "𠀀".repeat(200)).readyText(limits))
        assertFalse(textContent.copy(title = "𠀀".repeat(201)).readyText(limits))
        assertFalse(textContent.copy(body = "\uD800").readyText(limits))
        assertFalse(textContent.copy(body = "a\u0000b").readyText(limits))
    }
}

private val actor = PublishingActor("user-" + "a".repeat(32), 1)
private val other = PublishingActor("user-" + "b".repeat(32), 2)
private val limits = PublishingLimits(50, 5000, 1000, 200, 10_000)
private val textContent = emptyPublishingContent().copy(title = "测试", authorship = WorkAuthorship(WorkAuthorshipKind.ORIGINAL))
private val draftId = "work-draft-" + "c".repeat(32)
private const val timestamp = "2026-12-04T10:00:00Z"

private class FakePublishingSources : PublishingSources {
    override val photos: PublishingPhotoStore? = null
    var progressReader: suspend (PublishingActor, String) -> PublishingMediaProgress = { _, _ -> unexpectedMedia() }

    override suspend fun registerImage(actor: PublishingActor, request: RegisterStandardImage): PublishingMediaItem = unexpectedMedia()
    override suspend fun item(actor: PublishingActor, id: String): PublishingMediaItem = unexpectedMedia()
    override suspend fun itemProgress(actor: PublishingActor, id: String): PublishingMediaProgress = progressReader(actor, id)
    override suspend fun resetStill(actor: PublishingActor, id: String, request: ResetPublishingComponent): PublishingMediaItem = unexpectedMedia()
    override suspend fun cancelItem(actor: PublishingActor, id: String, requestId: String) = unexpectedMedia()
    override suspend fun retryItemProcessing(actor: PublishingActor, id: String, requestId: String): PublishingMediaProgress = unexpectedMedia()
    override suspend fun uploadStill(
        actor: PublishingActor, componentId: String, attemptId: String, length: Long,
        open: () -> InputStream, bytesSent: (Long) -> Unit,
    ): PublishingUploadReceipt = unexpectedMedia()

    private fun unexpectedMedia(): Nothing = error("Text tests must not invoke publishing media.")

    override val identity = MutableStateFlow(IdentityState(actor.id, null, IdentityStatus.CONFIRMED, actor.revision, 1))
    val saved = mutableMapOf<String, PublishingJournal?>()
    override val recovery = object : PublishingRecovery {
        override suspend fun read(account: String): PublishingJournal? = saved[account]
        override suspend fun write(account: String, state: PublishingJournal?) {
            saved[account] = state
        }
    }
    val submissions = mutableListOf<PublishingSubmissionCommand>()
    val receiptReads = mutableListOf<String>()
    var returnedReceipt: WorkSubmissionReceipt? = null
    var submitSucceeds = false
    var submitRefusal: PublicApiFailure? = null
    var saveCalls = 0
    var delayedSubmit: CompletableDeferred<Unit>? = null
    private var cloudDraft: PublishingDraft? = null

    override suspend fun limits(actor: PublishingActor): PublishingLimits = limits
    override suspend fun drafts(actor: PublishingActor, page: Long): PublishingDraftPage = PublishingDraftPage(emptyList(), page, 20, 0, 0)
    override suspend fun draft(actor: PublishingActor, id: String): PublishingDraft = requireNotNull(cloudDraft)
    override suspend fun createDraft(actor: PublishingActor, command: NewPublishingDraft): PublishingDraft =
        PublishingDraft(draftId, PublishingDraftKind.NEW, null, null, 1L, timestamp, command.content, null).also { cloudDraft = it }
    override suspend fun saveDraft(
        actor: PublishingActor, id: String, command: SavePublishingDraft,
    ): PublishingDraftSaveResult {
        saveCalls++
        cloudDraft = requireNotNull(cloudDraft).copy(revision = command.baseRevision + 1, content = command.content)
        throw PublicApiUnreachable(timedOut = true)
    }

    override suspend fun deleteDraft(actor: PublishingActor, id: String, command: DeletePublishingDraft) = Unit
    override suspend fun createSession(actor: PublishingActor, command: CreatePublishingSession): PublishingSession =
        PublishingSession("publishing-session-" + "1".repeat(32), PublishingSessionState.ACTIVE, null, timestamp, timestamp)
    override suspend fun renewSession(actor: PublishingActor, id: String): PublishingSession =
        PublishingSession(id, PublishingSessionState.ACTIVE, null, timestamp, timestamp)
    override suspend fun readiness(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingReadiness =
        PublishingReadiness(true, emptyList(), emptyList(), emptyMap())
    override suspend fun submit(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingSubmissionResult {
        submissions += command
        delayedSubmit?.let { withContext(NonCancellable) { it.await() } }
        submitRefusal?.let { throw it }
        if (!submitSucceeds) throw PublicApiUnreachable(timedOut = true)
        return receiptFor(command)
    }
    override suspend fun receipt(actor: PublishingActor, id: String): WorkSubmissionReceipt? {
        receiptReads += id
        return returnedReceipt
    }
    fun receiptFor(command: PublishingSubmissionCommand): WorkSubmissionReceipt = WorkSubmissionReceipt(
        "confirmed", command.requestId, "work-" + "1".repeat(32), "work-revision-" + "2".repeat(32),
        PublishingVisibility.PUBLIC, timestamp,
    )
}
