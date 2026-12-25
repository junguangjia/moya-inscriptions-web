package com.artvenn.app.publishing

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.artvenn.app.shell.LayerHost
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellState
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import org.junit.Rule
import com.artvenn.app.discussion.EditorReplacement
import com.artvenn.app.discussion.remapDiscussionMentions
import com.artvenn.model.ApiError
import com.artvenn.model.ApiErrorCode
import com.artvenn.model.CompletePublishingDirectUpload
import com.artvenn.model.CreatePublishingSession
import com.artvenn.model.OriginalStillType
import com.artvenn.model.OriginalMotionType
import com.artvenn.model.RegisterOriginalAppleLivePhoto
import com.artvenn.model.RegisterOriginalImage
import com.artvenn.model.PUBLISHING_DIRECT_PART_BYTES
import com.artvenn.model.PUBLISHING_DIRECT_SMALL_PART_BYTES
import com.artvenn.model.PublishingDirectCapabilities
import com.artvenn.model.PublishingDirectStatus
import com.artvenn.model.PublishingSignedPart
import com.artvenn.model.SignPublishingDirectPart
import com.artvenn.model.StartPublishingDirectUpload
import com.artvenn.model.DeletePublishingDraft
import com.artvenn.model.MentionReference
import com.artvenn.model.NewPublishingDraft
import com.artvenn.model.PublishingComponentRole
import com.artvenn.model.PublishingComponentState
import com.artvenn.model.PublishingContentItem
import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingDeviceClass
import com.artvenn.model.PublishingDraft
import com.artvenn.model.PublishingDraftKind
import com.artvenn.model.PublishingDraftPage
import com.artvenn.model.PublishingDraftSaveResult
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingFeed
import com.artvenn.model.PublishingFeedFit
import com.artvenn.model.PublishingStillPresentation
import com.artvenn.model.PublishingStillSources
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
import com.artvenn.network.OriginalPartReceiptTimeout
import com.artvenn.network.PublicApiFailure
import com.artvenn.network.PublicApiUnreachable
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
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
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
class PublishingModelTest {
    @Test
    fun delayedLimitsAndRetryCannotOverwriteNewInputOrAuthorizeASubmit() = runTest {
        val retry = CompletableDeferred<PublishingLimits>()
        var calls = 0
        val sources = object : FakePublishingSources() {
            override suspend fun limits(actor: PublishingActor): PublishingLimits {
                if (++calls == 1) throw PublicApiUnreachable(timedOut = true)
                return retry.await()
            }
        }.apply { saved[actor.id] = PublishingJournal(textContent) }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit()
        model.change(actor) { it.copy(title = "local edit") }
        model.retryAccess()
        runCurrent()
        model.change(actor) { it.copy(title = "keep typing") }
        model.saveDraft()
        model.publish()
        advanceTimeBy(301)
        runCurrent()
        assertEquals("keep typing", sources.saved[actor.id]?.content?.title)
        assertNull(model.state.value.limits)
        assertTrue(sources.submissions.isEmpty())
        assertEquals(0, sources.saveCalls)
        retry.complete(limits)
        runCurrent()
        assertEquals("keep typing", model.state.value.journal?.content?.title)
        assertEquals(PublishingScreen.EDIT, model.state.value.screen)
        assertEquals(limits, model.state.value.limits)
    }

    @Test
    fun retainedEditsSurviveSaveReopenAndPublishWithoutReplacingTheAssetOrEditingLegacy() = runTest {
        val id = "media-item-" + "1".repeat(32)
        val relay = "/api/community/publishing/media/$id"
        val first = PublishingContentItem("first", id, PublishingItemKind.STATIC, PublishingQuality.ORIGINAL, PublishingEdit(0, null))
        val legacy = first.copy(key = "legacy", itemId = "media-item-" + "2".repeat(32), qualityMode = PublishingQuality.LEGACY)
        val media = PublishingMediaItem(
            id, first.kind, first.qualityMode, PublishingMediaState.READY, null, emptyList(),
            PublishingStillSources("$relay/thumb/base", "$relay/display/base"), PublishingStillPresentation(1600, 800),
        )
        val cover = PublishingCrop(0.1, 0.0, 0.5, 1.0)
        val draft = existingWorkDraft().let {
            it.copy(content = it.content.copy(items = listOf(first, legacy), coverKey = first.key, coverCrop = cover),
                mediaItems = listOf(media))
        }
        val sources = FakePublishingSources().apply { cloudDraft = draft }
        val model = PublishingModel(sources, backgroundScope, editDraftId = draft.id)
        runCurrent()
        model.resumeDraft()
        runCurrent()
        model.showMedia()
        fun journal() = requireNotNull(model.state.value.journal)
        model.rotatePhoto(actor, legacy.key)
        runCurrent()
        assertEquals(draft.content, journal().content)
        model.cropPhotos(actor, first.key, PublishingCropPreset.SQUARE, all = true)
        runCurrent()
        assertEquals(PublishingCrop(0.25, 0.0, 0.5, 1.0), journal().content.items.first().edit.crop)
        assertEquals(legacy, journal().content.items.last())
        assertNull(journal().albumCoverCrop)
        model.undoCrop(actor)
        runCurrent()
        assertEquals(draft.content, journal().content)

        model.rotatePhoto(actor, first.key)
        runCurrent()
        assertEquals(90, journal().content.items.first().edit.rotation)
        assertNull(journal().albumCoverCrop)
        model.undoCrop(actor)
        runCurrent()
        assertEquals(draft.content, journal().content)
        model.rotatePhoto(actor, first.key)
        runCurrent()
        advanceTimeBy(PUBLISHING_UNDO_MS)
        runCurrent()
        assertNull(model.state.value.cropUndo)
        val crop = PublishingCrop(0.1, 0.0, 0.8, 0.9)
        model.cropPhotos(actor, first.key, null, false, crop)
        runCurrent()
        val framing = PublishingFeed(PublishingFeedFit.COVER, 0.8)
        model.frameFeed(actor, first.key, framing, stageRatio = 1.25)
        runCurrent()
        val expected = first.copy(edit = PublishingEdit(90, crop, framing))
        assertEquals(listOf(expected, legacy), journal().content.items)
        model.showDescription()
        model.saveDraft()
        runCurrent()
        // The synthetic service loses the response. An explicit reconciliation reads the saved snapshot.
        model.saveDraft()
        runCurrent()
        assertEquals(PublishingNotice.SAVED, model.state.value.notice)
        val reopened = PublishingModel(sources, backgroundScope, editDraftId = draft.id)
        runCurrent()
        reopened.resumeDraft()
        runCurrent()
        assertEquals(listOf(expected, legacy), reopened.state.value.journal?.content?.items)
        reopened.publish()
        runCurrent()
        assertEquals(listOf(expected, legacy), sources.submissions.single().content.items)
    }

    @Test
    fun lastRemovalIsOnlyVisualUntilExpiryAndStaleTimersCannotCancelANewRemoval() = runTest {
        val prepared = PreparedPublishingPhoto(
            "11111111-1111-4111-8111-111111111111", 640, 480, 10,
            StandardStillType.JPEG, StandardStillOutcome.RETAINED, "1".repeat(64),
        )
        val crop = PublishingCrop(0.1, 0.1, 0.8, 0.8)
        val photo = LocalPublishingPhoto(
            prepared, "22222222-2222-4222-8222-222222222222", itemId = "media-item-" + "a".repeat(32),
            edit = PublishingEdit(270, crop, PublishingFeed(PublishingFeedFit.CONTAIN)), phase = PublishingPhotoPhase.READY,
        )
        val original = PublishingJournal(textContent, photos = listOf(photo), coverPhotoKey = photo.key, coverPhotoCrop = crop)
        val cancelled = mutableListOf<String>()
        val removed = mutableListOf<String>()
        val sources = object : FakePublishingSources() {
            override val photos = object : PublishingPhotoStore {
                override suspend fun prepare(account: String, uri: android.net.Uri, maximumBytes: Long) = prepared
                override fun file(account: String, key: String): java.io.File = error("Unexpected upload")
                override suspend fun remove(account: String, key: String) { removed += key }
            }
            override suspend fun cancelItem(actor: PublishingActor, id: String, requestId: String) { cancelled += id }
        }.apply { saved[actor.id] = original }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit()
        model.showMedia()
        model.rotatePhoto(actor, photo.key)
        runCurrent()
        model.undoCrop(actor)
        runCurrent()
        assertEquals(original.copy(dirty = true), model.state.value.journal)
        model.removePhoto(actor, photo.key)
        val pending = requireNotNull(model.state.value.pendingRemoval)
        val visible = model.state.value.visibleAlbumState()
        assertEquals(PublishingScreen.START, visible.screen)
        assertTrue(requireNotNull(visible.journal).album.isEmpty())
        model.showDescription()
        model.saveDraft()
        model.publish()
        advanceTimeBy(PUBLISHING_UNDO_MS - 1)
        runCurrent()
        assertNull(sources.cloudDraft)
        assertTrue(sources.submissions.isEmpty())
        assertEquals(original.copy(dirty = true), sources.saved[actor.id])
        model.undoRemoval(actor, pending)
        assertEquals(PublishingScreen.MEDIA, model.state.value.screen)
        assertEquals(original.copy(dirty = true), model.state.value.journal)
        model.removePhoto(actor, photo.key)
        advanceTimeBy(PUBLISHING_UNDO_MS - 1)
        runCurrent()
        assertTrue(cancelled.isEmpty())
        assertTrue(removed.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(photo.itemId), cancelled)
        assertEquals(listOf(photo.key), removed)
        assertEquals(PublishingScreen.START, model.state.value.screen)
        assertTrue(requireNotNull(sources.saved[actor.id]).album.isEmpty())
        assertNull(model.state.value.pendingRemoval)
    }

    @Test
    fun switchingAccountsDuringRemovalLeavesBothJournalsIntact() = runTest {
        val item = PublishingContentItem("first", "media-item-" + "3".repeat(32), PublishingItemKind.STATIC,
            PublishingQuality.STANDARD, PublishingEdit(0, null))
        val initial = PublishingJournal(textContent.copy(items = listOf(item)))
        val sources = FakePublishingSources().apply {
            saved[actor.id] = initial
            saved[other.id] = initial
        }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit()
        model.showMedia()
        model.removePhoto(actor, item.key)
        sources.identity.value = IdentityState(other.id, null, IdentityStatus.CONFIRMED, other.revision, 2)
        advanceTimeBy(PUBLISHING_UNDO_MS + 1)
        runCurrent()
        assertEquals(other, model.state.value.actor)
        assertNull(model.state.value.pendingRemoval)
        assertEquals(initial, sources.saved[actor.id])
        assertEquals(initial, sources.saved[other.id])
    }

    @Test
    fun previewUsesCurrentAuthorAndTheDetailPresentersReferenceOrder() {
        val author = AccountProfile(actor.id, "artist", "若水", "临池斋")
        val identity = IdentityState(actor.id, author, IdentityStatus.CONFIRMED, actor.revision, 1)
        val journal = PublishingJournal(textContent.copy(
            title = "  临帖  ", body = "  正文  ",
            authorship = WorkAuthorship(WorkAuthorshipKind.COPY_PRACTICE, " 兰亭序 ", " 王羲之 ", " 法帖 "),
        ))
        val detail = requireNotNull(journal.previewDetail(actor, identity))
        assertEquals("若水", detail.authorName)
        assertEquals("临池斋", detail.authorStudioName)
        assertEquals("临帖", detail.title)
        assertEquals("正文", detail.body)
        assertEquals(listOf("兰亭序", "王羲之", "法帖"), detail.authorship?.references?.map { it.value })
        assertNull(detail.firstPublishedAt)
        assertNull(journal.previewDetail(other, identity))
        assertNull(journal.previewDetail(actor, identity.copy(revision = actor.revision + 1)))
        assertEquals("", journal.previewDetail(actor, identity.copy(profile = author.copy(id = other.id)))?.authorName)
    }

    @Test
    fun reopeningAnAppleLivePhotoRetriesOnlyItsUnconfirmedMotionComponent() = runTest {
        val cache = java.nio.file.Files.createTempDirectory("publishing-live-test").toFile()
        try {
            val prepared = PreparedPublishingPhoto(
                "12345678-0000-4000-8000-000000000001", 640, 480, 5, digest = "a".repeat(64),
                originalType = OriginalStillType.JPEG,
                liveMotion = PreparedLiveMotion(8, OriginalMotionType.QUICKTIME, "b".repeat(64), "c".repeat(64)),
            )
            val still = PublishingMediaComponent(
                "media-component-" + "1".repeat(32), PublishingComponentRole.STILL, PublishingComponentState.AWAITING, 5, 0,
            )
            val motion = PublishingMediaComponent(
                "media-component-" + "2".repeat(32), PublishingComponentRole.MOTION, PublishingComponentState.AWAITING, 8, 0,
            )
            var remote = PublishingMediaItem(
                "media-item-" + "3".repeat(32), PublishingItemKind.LIVE, PublishingQuality.ORIGINAL,
                PublishingMediaState.AWAITING_UPLOAD, null, listOf(still, motion),
            )
            val sent = mutableListOf<String>()
            val resets = mutableListOf<ResetPublishingComponent>()
            val registrations = mutableListOf<RegisterOriginalAppleLivePhoto>()
            val sources = object : FakePublishingSources() {
                override val photos = object : PublishingPhotoStore {
                    override suspend fun prepare(account: String, uri: android.net.Uri, maximumBytes: Long): PreparedPublishingPhoto =
                        error("Resuming a journal does not invoke the picker")
                    override fun file(account: String, key: String) = cache.resolve("$key.image")
                    override suspend fun remove(account: String, key: String) = Unit
                }
                override suspend fun registerOriginalAppleLivePhoto(
                    actor: PublishingActor, request: RegisterOriginalAppleLivePhoto,
                ): PublishingMediaItem {
                    registrations += request
                    return remote
                }
                override suspend fun item(actor: PublishingActor, id: String) = remote
                override suspend fun resetMotionComponent(
                    actor: PublishingActor, id: String, request: ResetPublishingComponent,
                ): PublishingMediaItem {
                    resets += request
                    remote = remote.copy(components = listOf(remote.components.first(), motion))
                    return remote
                }
                override suspend fun uploadStill(
                    actor: PublishingActor, componentId: String, attemptId: String, length: Long,
                    open: () -> InputStream, bytesSent: (Long) -> Unit,
                ): PublishingUploadReceipt {
                    sent += componentId
                    assertEquals(length, open().use { it.readBytes().size.toLong() })
                    return if (componentId == still.id) {
                        bytesSent(length)
                        remote = remote.copy(components = listOf(
                            still.copy(state = PublishingComponentState.VERIFIED, receivedBytes = length), motion,
                        ))
                        PublishingUploadReceipt(componentId, length, prepared.digest, remote)
                    } else {
                        if (resets.isEmpty()) {
                            bytesSent(length / 2)
                            remote = remote.copy(components = listOf(
                                remote.components.first(), motion.copy(state = PublishingComponentState.RECEIVING),
                            ))
                            throw PublicApiUnreachable(timedOut = true)
                        }
                        bytesSent(length)
                        remote = remote.copy(
                            state = PublishingMediaState.READY, components = listOf(
                                remote.components.first(), motion.copy(state = PublishingComponentState.VERIFIED, receivedBytes = length),
                            ),
                        )
                        PublishingUploadReceipt(componentId, length, requireNotNull(prepared.liveMotion).digest, remote)
                    }
                }
            }
            sources.photos.file(actor.id, prepared.key).writeBytes(ByteArray(5))
            sources.photos.motionFile(actor.id, prepared.key).writeBytes(ByteArray(8))
            sources.saved[actor.id] = PublishingJournal(textContent, photos = listOf(
                LocalPublishingPhoto(prepared, "12345678-0000-4000-8000-000000000002"),
            ))
            val initial = PublishingModel(sources, backgroundScope)
            runCurrent()
            initial.edit()
            initial.showMedia()
            initial.uploadPhotos(actor)
            runCurrent()
            assertEquals(listOf(still.id, motion.id), sent)
            val interrupted = requireNotNull(sources.saved[actor.id]).photos.single()
            assertEquals(PublishingPhotoPhase.UNCONFIRMED, interrupted.phase)
            assertNotNull(interrupted.motionTransfer.attemptId)

            val reopened = PublishingModel(sources, backgroundScope)
            runCurrent()
            reopened.edit()
            reopened.showMedia()
            reopened.uploadPhotos(actor)
            runCurrent()
            assertEquals(listOf(still.id, motion.id, motion.id), sent)
            assertEquals(1, registrations.size)
            assertEquals(interrupted.motionTransfer.attemptId, resets.single().expectedAttempt)
            val confirmed = requireNotNull(reopened.state.value.journal).photos.single()
            assertEquals(PublishingItemKind.LIVE, confirmed.contentItem().kind)
            assertEquals(remote.id, confirmed.contentItem().itemId)
        } finally {
            cache.deleteRecursively()
        }
    }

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
    fun standardUploadKeepsComposerEditableAndRestartsAfterRecreation() = runTest {
        verifyBackgroundUpload(PublishingQuality.STANDARD)
    }

    @Test
    fun originalUploadKeepsComposerEditableAndUsesConfirmedPartsAfterRecreation() = runTest {
        verifyBackgroundUpload(PublishingQuality.ORIGINAL, multipart = true)
    }

    @Test
    fun newOriginalUsesTheOrdinaryComponentRetryAfterRecreation() = runTest {
        verifyBackgroundUpload(PublishingQuality.ORIGINAL)
    }

    @Test
    fun anOldAccountRevisionCannotCommitOrReportProgressAfterReauthentication() = runTest {
        verifyBackgroundUpload(PublishingQuality.STANDARD, reauthenticate = true)
    }

    @Test
    fun queuedPublicationFreezesChangesAndSubmitsOnceAfterTheUpload() = runTest {
        verifyBackgroundUpload(PublishingQuality.STANDARD, queued = true)
    }

    @Test
    fun cancellingAutomaticPublicationKeepsEditingAndUploadButSendsNothing() = runTest {
        verifyBackgroundUpload(PublishingQuality.ORIGINAL, queued = true, cancelQueued = true)
    }

    @Test
    fun reauthenticationDuringAConfirmedUploadNeverPublishesThePreviousWork() = runTest {
        verifyBackgroundUpload(PublishingQuality.STANDARD, queued = true, reauthenticate = true)
    }

    @Test
    fun pendingEditDerivativesUseTheSameConfirmedContentAndOnlyOneSubmit() = runTest {
        val item = queuedItem()
        val checks = mutableListOf<PublishingSubmissionCommand>()
        val sources = object : FakePublishingSources() {
            override suspend fun readiness(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingReadiness {
                checks += command
                return if (checks.size == 1) PublishingReadiness(false, listOf(item.key), emptyList(), emptyMap())
                else super.readiness(actor, command)
            }
        }.apply {
            saved[actor.id] = PublishingJournal(textContent.copy(items = listOf(item)), threadId = "thread-" + "a".repeat(32))
            submitSucceeds = true
        }
        val model = PublishingModel(sources, backgroundScope, threadId = "thread-" + "a".repeat(32))
        runCurrent()
        model.edit()
        model.confirmPublication(actor) {}
        runCurrent()
        assertTrue(model.state.value.queued)
        assertFalse(model.state.value.busy)
        assertTrue(sources.submissions.isEmpty())
        model.bindCreationEntry(null, null)
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(2, checks.size)
        assertEquals(checks.first(), checks.last())
        assertEquals(checks.last(), sources.submissions.single())
        assertEquals("thread-" + "a".repeat(32), sources.submissions.single().threadId)
        assertFalse(model.state.value.queued)
        model.edit()
        assertNull(requireNotNull(model.state.value.journal).threadId)
    }

    @Test
    fun cancellationDuringAnOutstandingReadinessCallDisarmsTheLateAnswer() = runTest {
        val answer = CompletableDeferred<Unit>()
        val sources = object : FakePublishingSources() {
            override suspend fun readiness(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingReadiness {
                withContext(NonCancellable) { answer.await() }
                return super.readiness(actor, command)
            }
        }.apply { saved[actor.id] = PublishingJournal(textContent.copy(items = listOf(queuedItem()))) }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit()
        model.confirmPublication(actor) {}
        runCurrent()
        model.cancelQueuedPublication(actor)
        model.change(actor) { it.copy(title = "继续修改") }
        answer.complete(Unit)
        runCurrent()
        assertFalse(model.state.value.queued)
        assertNull(model.state.value.journal?.pendingSubmit)
        assertTrue(sources.submissions.isEmpty())
        assertEquals("继续修改", model.state.value.journal?.content?.title)
    }

    @Test
    fun failedDerivationNeverAutoRetriesOrSubmits() = runTest {
        var reads = 0
        val sources = object : FakePublishingSources() {
            override suspend fun readiness(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingReadiness {
                reads++
                return PublishingReadiness(false, emptyList(), listOf(queuedItem().key), emptyMap())
            }
        }.apply { saved[actor.id] = PublishingJournal(textContent.copy(items = listOf(queuedItem()))) }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit()
        model.confirmPublication(actor) {}
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(1, reads)
        assertFalse(model.state.value.queued)
        assertEquals(PublishingNotice.NOT_READY, model.state.value.notice)
        assertTrue(sources.submissions.isEmpty())
    }

    @Test
    fun aFailedJournalWriteKeepsTheConfirmedTextAndDoesNotSendAnything() = runTest {
        val sources = object : FakePublishingSources() {
            override val recovery = object : PublishingRecovery {
                override suspend fun read(account: String) = PublishingJournal(textContent.copy(items = listOf(queuedItem())))
                override suspend fun write(account: String, state: PublishingJournal?) = error("fixture disk full")
            }
        }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit()
        model.change(actor) { it.copy(body = "确认前的修改") }
        model.confirmPublication(actor) {}
        runCurrent()
        assertTrue(sources.submissions.isEmpty())
        assertEquals("确认前的修改", model.state.value.journal?.content?.body)
        assertFalse(model.state.value.queued)
        assertNull(model.state.value.receipt)
    }

    @Test
    fun onlyTheDefaultComposerCanLeaveAQueuedDraftBehind() = runTest {
        val view = PublishingViewState(
            actor = actor, limits = limits, screen = PublishingScreen.EDIT,
            journal = PublishingJournal(textContent.copy(items = listOf(queuedItem()))),
        )
        val edit = PublishingModel(FakePublishingSources(), backgroundScope, editDraftId = "work-draft-" + "f".repeat(32))
        val create = PublishingModel(FakePublishingSources(), backgroundScope)
        assertTrue(create.canQueue(view))
        assertFalse(edit.canQueue(view))
    }

    @Test
    fun sameAccountRecheckRestoresTemporaryInputsWithoutRearmingPublication() = runTest {
        val ready = CompletableDeferred<Unit>()
        val sources = object : FakePublishingSources() {
            override suspend fun readiness(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingReadiness {
                ready.await()
                return super.readiness(actor, command)
            }
        }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit(temporary = true)
        model.change(actor, textContent.copy(items = listOf(queuedItem())))
        model.confirmPublication(actor) {}
        runCurrent()
        assertTrue(model.state.value.queued)
        sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        runCurrent()
        assertNull(model.state.value.journal)
        sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CONFIRMED)
        ready.complete(Unit)
        runCurrent()
        assertEquals(textContent.title, model.state.value.journal?.content?.title)
        assertFalse(model.state.value.queued)
        assertTrue(model.state.value.temporary)
        assertTrue(sources.submissions.isEmpty())
        assertNull(sources.saved[actor.id])
    }

    @Test
    fun aTemporaryUnconfirmedSendRetainsItsExactReceiptCheckAcrossForeground() = runTest {
        val sources = FakePublishingSources()
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit(temporary = true)
        model.change(actor, textContent)
        model.preview()
        model.publish()
        runCurrent()
        val command = sources.submissions.single()
        assertEquals(command, model.state.value.journal?.pendingSubmit)
        sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        runCurrent()
        assertNull(model.state.value.journal)
        sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CONFIRMED)
        runCurrent()
        assertEquals(command, model.state.value.journal?.pendingSubmit)
        assertTrue(model.state.value.temporary)
        assertEquals(PublishingScreen.EDIT, model.state.value.screen)
        assertEquals(PublishingNotice.UNKNOWN_RESULT, model.state.value.notice)
        assertFalse(model.state.value.busy)
        assertEquals(listOf(command.requestId), sources.receiptReads)
        sources.returnedReceipt = sources.receiptFor(command)
        model.checkSubmission(retry = false)
        runCurrent()
        assertEquals(listOf(command.requestId, command.requestId), sources.receiptReads)
        assertEquals(listOf(command), sources.submissions)
        assertNull(sources.saved[actor.id])
        assertNull(model.state.value.journal)
    }

    @Test
    fun switchingAwayFromAnUnconfirmedTemporarySendDoesNotRestoreOrResendIt() = runTest {
        val sources = FakePublishingSources()
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit(temporary = true)
        model.change(actor, textContent)
        model.publish()
        runCurrent()
        assertNotNull(model.state.value.journal?.pendingSubmit)
        sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        runCurrent()
        sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CONFIRMED, revision = actor.revision + 1)
        runCurrent()
        assertNull(model.state.value.journal)
        assertEquals(1, sources.submissions.size)
        assertNull(sources.saved[actor.id])
    }

    @Test
    fun aTemporarySendInterruptedInFlightKeepsTheCommandForAnExplicitCheck() = runTest {
        val delayed = CompletableDeferred<Unit>()
        val sources = FakePublishingSources().apply {
            delayedSubmit = delayed
            submitSucceeds = true
        }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit(temporary = true)
        model.change(actor, textContent)
        model.publish()
        runCurrent()
        val original = sources.submissions.single()
        assertTrue(model.state.value.busy)
        sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        runCurrent()
        assertNull(model.state.value.journal)
        sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CONFIRMED)
        delayed.complete(Unit)
        runCurrent()
        assertEquals(original, model.state.value.journal?.pendingSubmit)
        assertFalse(model.state.value.busy)
        assertFalse(model.state.value.queued)
        assertNull(model.state.value.receipt)
        assertNull(sources.saved[actor.id])
        assertEquals(1, sources.submissions.size)
        sources.returnedReceipt = sources.receiptFor(original)
        model.checkSubmission(retry = false)
        runCurrent()
        assertEquals(listOf(original.requestId), sources.receiptReads)
        assertEquals(listOf(original), sources.submissions)
    }

    @Test
    fun aLateEmptyReceiptCannotResubmitAfterTheLoginCheckStarts() = runTest {
        val allow = CompletableDeferred<Unit>()
        val sources = object : FakePublishingSources() {
            override suspend fun receipt(actor: PublishingActor, id: String): WorkSubmissionReceipt? {
                if (receiptReads.isNotEmpty()) withContext(NonCancellable) { allow.await() }
                return super.receipt(actor, id)
            }
        }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit(temporary = true)
        model.change(actor, textContent)
        model.publish()
        runCurrent()
        val original = sources.submissions.single()
        model.checkSubmission(retry = true)
        runCurrent()
        assertTrue(model.state.value.busy)
        sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        runCurrent()
        assertNull(model.state.value.journal)
        sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CONFIRMED)
        allow.complete(Unit)
        runCurrent()
        assertEquals(listOf(original), sources.submissions)
        assertEquals(original, model.state.value.journal?.pendingSubmit)
        assertFalse(model.state.value.busy)
        assertNull(sources.saved[actor.id])
    }

    private fun queuedItem() = PublishingContentItem(
        "first", "media-item-" + "d".repeat(32), PublishingItemKind.STATIC, PublishingQuality.STANDARD, PublishingEdit(90, null),
    )

    @Test
    fun aTemporaryJournalNeverBecomesPersistentWhenResumedAfterLastRemoval() = runTest {
        val sources = FakePublishingSources()
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.edit(temporary = true)
        model.change(actor, textContent.copy(items = listOf(queuedItem())))
        model.showMedia()
        model.removePhoto(actor, "first")
        model.commitRemoval(actor, requireNotNull(model.state.value.pendingRemoval))
        assertNull(model.state.value.visibleAlbumState().pendingRemoval)
        runCurrent()
        assertEquals(PublishingScreen.START, model.state.value.screen)
        model.drafts()
        runCurrent()
        assertEquals(PublishingScreen.START, model.state.value.screen)
        model.edit()
        model.change(actor) { it.copy(title = "临时作品") }
        advanceTimeBy(501)
        assertTrue(model.state.value.temporary)
        assertTrue(sources.saved.isEmpty())
    }

    private fun TestScope.verifyBackgroundUpload(
        quality: PublishingQuality, reauthenticate: Boolean = false, multipart: Boolean = false,
        queued: Boolean = false, cancelQueued: Boolean = false,
    ) {
        val original = quality == PublishingQuality.ORIGINAL
        val length = PUBLISHING_DIRECT_PART_BYTES + 128L
        val file = java.io.File.createTempFile("publishing-background", ".image")
        val firstResponse = CompletableDeferred<Unit>()
        try {
            java.io.RandomAccessFile(file, "rw").use { it.setLength(length) }
            val itemId = "media-item-" + "e".repeat(32)
            val componentId = "media-component-" + "e".repeat(32)
            val key = "11111111-1111-4111-8111-111111111111"
            val taskId = "22222222-2222-4222-8222-222222222222"
            val prepared = if (original) PreparedPublishingPhoto(
                key, 640, 480, length, digest = "a".repeat(64), originalType = OriginalStillType.JPEG,
            ) else PreparedPublishingPhoto(
                key, 640, 480, length, StandardStillType.JPEG, StandardStillOutcome.OPTIMIZED, "a".repeat(64),
            )
            val phase = PublishingMediaComponent(componentId, PublishingComponentRole.STILL, PublishingComponentState.AWAITING, length, 0)
            val awaiting = PublishingMediaItem(itemId, PublishingItemKind.STATIC, quality, PublishingMediaState.AWAITING_UPLOAD, null, listOf(phase))
            val receiving = awaiting.copy(components = listOf(phase.copy(state = PublishingComponentState.RECEIVING)))
            val ready = awaiting.copy(state = PublishingMediaState.READY, components = listOf(
                phase.copy(state = PublishingComponentState.VERIFIED, receivedBytes = length),
            ))
            val receipt = PublishingUploadReceipt(componentId, length, prepared.digest, ready)
            val photo = LocalPublishingPhoto(
                prepared, key, itemId = itemId, componentId = componentId,
                // A prior version persisted Start but lost the reply before it learned the task ID.
                directRequestId = if (multipart) "33333333-3333-4333-8333-333333333333" else null,
            )
            val allowSession = CompletableDeferred<Unit>()
            val enteredReceiptWrite = CompletableDeferred<Unit>()
            val allowReceiptWrite = CompletableDeferred<Unit>()
            var firstProgress: ((Long) -> Unit)? = null
            val allowOriginalRemainder = CompletableDeferred<Unit>()
            val relayAttempts = mutableListOf<String>()
            val relayResets = mutableListOf<String>()
            val originalRequests = mutableListOf<String>()
            val originalPartPuts = mutableListOf<Int>()
            val originalAccepted = linkedSetOf<Int>()
            var completeCalls = 0
            var observed = awaiting
            val sources = object : FakePublishingSources() {
                override val recovery = object : PublishingRecovery {
                    override suspend fun read(account: String): PublishingJournal? = saved[account]
                    override suspend fun write(account: String, state: PublishingJournal?) {
                        if (state?.photos?.singleOrNull()?.phase == PublishingPhotoPhase.READY) {
                            enteredReceiptWrite.complete(Unit)
                            allowReceiptWrite.await()
                        }
                        saved[account] = state
                    }
                }

                override suspend fun createSession(actor: PublishingActor, command: CreatePublishingSession): PublishingSession {
                    allowSession.await()
                    return super.createSession(actor, command)
                }

                override val photos = object : PublishingPhotoStore {
                    override suspend fun prepare(account: String, uri: android.net.Uri, maximumBytes: Long): PreparedPublishingPhoto =
                        error("The test starts with a prepared source")
                    override fun file(account: String, key: String): java.io.File = file
                    override suspend fun remove(account: String, key: String) = Unit
                }

                override suspend fun item(actor: PublishingActor, id: String): PublishingMediaItem = observed

                override suspend fun uploadStill(
                    actor: PublishingActor, componentId: String, attemptId: String, length: Long,
                    open: () -> InputStream, bytesSent: (Long) -> Unit,
                ): PublishingUploadReceipt {
                    relayAttempts += attemptId
                    observed = receiving
                    if (relayAttempts.size == 1) {
                        firstProgress = bytesSent
                        bytesSent(length / 2)
                        if (reauthenticate) withContext(NonCancellable) { firstResponse.await() }
                        else firstResponse.await()
                    }
                    bytesSent(length)
                    observed = ready
                    return receipt
                }

                override suspend fun resetStill(
                    actor: PublishingActor, id: String, request: ResetPublishingComponent,
                ): PublishingMediaItem {
                    relayResets += request.expectedAttempt
                    observed = awaiting
                    return awaiting
                }

                override suspend fun startOriginal(
                    actor: PublishingActor, componentId: String, request: StartPublishingDirectUpload,
                ): PublishingDirectStatus {
                    originalRequests += request.requestId
                    observed = receiving
                    return PublishingDirectStatus.Open(taskId, PUBLISHING_DIRECT_PART_BYTES, 2, originalAccepted.toList())
                }

                override suspend fun signOriginalPart(
                    actor: PublishingActor, componentId: String, request: SignPublishingDirectPart,
                ): PublishingSignedPart = PublishingSignedPart("https://storage.example.invalid/part", timestamp)

                override suspend fun putOriginalPart(
                    actor: PublishingActor, part: PublishingSignedPart, file: java.io.File, sourceLength: Long,
                    offset: Long, length: Long, partBytes: Long, bytesSent: (Long) -> Unit,
                ) {
                    assertEquals(PUBLISHING_DIRECT_PART_BYTES, partBytes)
                    val number = (offset / partBytes + 1).toInt()
                    originalPartPuts += number
                    if (originalPartPuts.size == 1) {
                        bytesSent(length / 2)
                        allowOriginalRemainder.await()
                        bytesSent(length)
                        originalAccepted += number
                        firstResponse.await()
                    } else {
                        bytesSent(length)
                        originalAccepted += number
                    }
                }

                override suspend fun completeOriginal(
                    actor: PublishingActor, componentId: String, request: CompletePublishingDirectUpload,
                ): PublishingDirectStatus {
                    assertEquals(taskId, request.taskId)
                    assertEquals(setOf(1, 2), originalAccepted)
                    completeCalls++
                    observed = ready
                    return PublishingDirectStatus.Committed(receipt)
                }
            }.apply {
                saved[actor.id] = PublishingJournal(textContent, photos = listOf(photo))
                submitSucceeds = true
            }
            val first = PublishingModel(sources, backgroundScope)
            runCurrent()
            first.edit()
            assertEquals(PublishingScreen.MEDIA, first.state.value.screen)
            first.uploadPhotos(actor)
            runCurrent()
            assertTrue(first.state.value.uploading)
            assertFalse(first.state.value.busy)
            first.showDescription()
            assertEquals(PublishingScreen.EDIT, first.state.value.screen)
            first.change(actor) { it.copy(title = "Written while opening the session") }
            allowSession.complete(Unit)
            runCurrent()

            val active = requireNotNull(first.transfer.value)
            assertTrue(active.bytesSent in 1 until active.length)
            assertEquals("Written while opening the session", first.state.value.journal?.content?.title)
            first.changeBody(actor, "Written halfway through the upload", emptyList())
            first.publish()
            first.saveDraft()
            advanceTimeBy(301)
            runCurrent()
            assertTrue(sources.submissions.isEmpty())
            assertNull(sources.cloudDraft)
            assertTrue(first.state.value.uploading)
            assertEquals(active.bytesSent, first.transfer.value?.bytesSent)
            assertEquals("Written halfway through the upload", sources.saved[actor.id]?.content?.body)

            if (queued) {
                var exits = 0
                first.confirmPublication(other) { error("wrong account") }
                first.confirmPublication(actor) { exits++ }
                first.confirmPublication(actor) { exits++ }
                runCurrent()
                assertEquals(1, exits)
                assertTrue(first.state.value.queued)
                first.change(actor) { it.copy(title = "no late edits") }
                assertEquals("Written while opening the session", first.state.value.journal?.content?.title)
                if (!reauthenticate) {
                    if (cancelQueued) {
                        first.cancelQueuedPublication(actor)
                        first.change(actor) { it.copy(title = "continue editing") }
                    }
                    firstResponse.complete(Unit)
                    allowReceiptWrite.complete(Unit)
                    runCurrent()
                    assertFalse(first.state.value.queued)
                    assertFalse(first.state.value.uploading)
                    assertEquals(1, relayAttempts.size)
                    if (cancelQueued) {
                        assertTrue(sources.submissions.isEmpty())
                        assertEquals("continue editing", first.state.value.journal?.content?.title)
                    } else {
                        val posted = sources.submissions.single()
                        assertEquals(itemId, posted.content.items.single().itemId)
                        assertEquals("Written halfway through the upload", posted.content.body)
                        assertNotNull(first.state.value.receipt)
                        assertNull(sources.saved[actor.id])
                    }
                    return
                }
            }

            if (reauthenticate) {
                val previous = checkNotNull(sources.saved[actor.id])
                val nextRevision = actor.revision + 1
                sources.identity.value = IdentityState(actor.id, null, IdentityStatus.CONFIRMED, nextRevision, 2)
                runCurrent()
                assertNull(first.transfer.value)
                firstProgress?.invoke(length)
                firstResponse.complete(Unit)
                runCurrent()
                assertTrue(sources.submissions.isEmpty())
                assertFalse(first.state.value.queued)
                assertEquals(nextRevision, first.state.value.actor?.revision)
                assertEquals(previous, first.state.value.journal)
                assertEquals(previous, sources.saved[actor.id])
                assertFalse(first.state.value.uploading)
                assertNull(first.transfer.value)
                return
            }

            if (multipart) {
                allowOriginalRemainder.complete(Unit)
                runCurrent()
                assertEquals(setOf(1), originalAccepted)
            }
            first.changeBody(actor, "Written just before pausing", emptyList())
            first.pauseUpload()
            runCurrent()
            assertFalse(first.state.value.uploading)
            assertFalse(first.state.value.busy)
            assertTrue(first.state.value.photoProgressPaused)
            assertNull(first.transfer.value)
            val interrupted = checkNotNull(sources.saved[actor.id]).photos.single()
            if (multipart) assertEquals(taskId, interrupted.directTaskId) else assertNotNull(interrupted.attemptId)

            val recovered = PublishingModel(sources, backgroundScope)
            runCurrent()
            recovered.edit()
            recovered.showDescription()
            assertEquals(PublishingScreen.EDIT, recovered.state.value.screen)
            assertEquals("Written just before pausing", recovered.state.value.journal?.content?.body)
            recovered.uploadPhotos(actor)
            runCurrent()
            assertTrue(enteredReceiptWrite.isCompleted)
            recovered.change(actor) { it.copy(title = "Written during receipt persistence") }
            allowReceiptWrite.complete(Unit)
            runCurrent()

            assertFalse(recovered.state.value.uploading)
            assertEquals(PublishingPhotoPhase.READY, recovered.state.value.journal?.photos?.single()?.phase)
            assertEquals("Written during receipt persistence", recovered.state.value.journal?.content?.title)
            advanceTimeBy(301)
            runCurrent()
            assertEquals("Written during receipt persistence", sources.saved[actor.id]?.content?.title)
            if (multipart) {
                assertEquals(photo.directRequestId, interrupted.directRequestId)
                assertTrue(relayAttempts.isEmpty())
                assertEquals(listOf(requireNotNull(interrupted.directRequestId), interrupted.directRequestId), originalRequests)
                assertEquals(listOf(1, 2), originalPartPuts)
                assertEquals(1, completeCalls)
            } else {
                assertTrue(originalRequests.isEmpty())
                assertNull(interrupted.directRequestId)
                assertEquals(2, relayAttempts.distinct().size)
                assertEquals(listOf(relayAttempts.first()), relayResets)
            }
            recovered.publish()
            runCurrent()
            val submission = sources.submissions.single()
            assertEquals("Written during receipt persistence", submission.content.title)
            assertEquals("Written just before pausing", submission.content.body)
            assertEquals(itemId, submission.content.items.single().itemId)
        } finally {
            firstResponse.complete(Unit)
            file.delete()
        }
    }

    @Test
    fun restoredOriginalReusesItsTaskAndSkipsPartsAlreadyConfirmedByTheProvider() = runTest {
        verifyOriginalRecovery(ended = false)
    }

    @Test
    fun expiredOriginalTaskCanStartAgainFromTheRetainedSource() = runTest {
        verifyOriginalRecovery(ended = true)
    }

    @Test
    fun originalResumeRequestsSmallPartsAndSendsOnlyMissingRangesIncludingTheTail() = runTest {
        verifyOriginalRecovery(ended = false, preferred = PUBLISHING_DIRECT_SMALL_PART_BYTES, plan = PUBLISHING_DIRECT_SMALL_PART_BYTES)
    }

    @Test
    fun originalResumeHonorsAnOlderEightMiBPlanDespiteTheNewPreference() = runTest {
        verifyOriginalRecovery(ended = false, preferred = PUBLISHING_DIRECT_SMALL_PART_BYTES)
    }

    @Test
    fun delayedOriginalReceiptAdvancesWithoutRepeatingThePut() = runTest {
        verifyOriginalRecovery(
            ended = false, preferred = PUBLISHING_DIRECT_SMALL_PART_BYTES,
            plan = PUBLISHING_DIRECT_SMALL_PART_BYTES, receipt = Receipt.LATE,
        )
    }

    @Test
    fun delayedReceiptUsesTheReplacementIdentityAfterAnExpiredTask() = runTest {
        verifyOriginalRecovery(ended = true, receipt = Receipt.LATE)
    }

    @Test
    fun originalTailReceiptWithNoProofOrChangedTaskStaysResumable() = runTest {
        verifyOriginalRecovery(ended = false, receipt = Receipt.MISSING)
        verifyOriginalRecovery(ended = false, receipt = Receipt.CHANGED)
        verifyOriginalRecovery(ended = false, receipt = Receipt.CHANGED_LAYOUT)
        verifyOriginalRecovery(ended = false, receipt = Receipt.STALLED)
    }

    @Test
    fun pausingOrChangingAccountsStopsReceiptChecks() = runTest {
        verifyOriginalRecovery(ended = false, receipt = Receipt.PAUSE)
        verifyOriginalRecovery(ended = false, receipt = Receipt.REAUTHENTICATE)
    }

    @Test
    fun recoveredFinalizationOrCommitNeverSendsAnotherComplete() = runTest {
        verifyOriginalRecovery(ended = false, receipt = Receipt.FINALIZING)
        verifyOriginalRecovery(ended = false, receipt = Receipt.COMMITTED)
    }

    private enum class Receipt {
        NORMAL, LATE, MISSING, CHANGED, CHANGED_LAYOUT, STALLED, PAUSE, REAUTHENTICATE, FINALIZING, COMMITTED,
    }

    private fun TestScope.verifyOriginalRecovery(
        ended: Boolean, preferred: Long? = null, plan: Long = PUBLISHING_DIRECT_PART_BYTES,
        receipt: Receipt = Receipt.NORMAL,
    ) {
        val file = java.io.File.createTempFile("publishing-original", ".image")
        try {
            val length = 8_408_043L
            val small = plan == PUBLISHING_DIRECT_SMALL_PART_BYTES
            val confirmed = when {
                ended -> emptyList()
                small -> listOf(1, 3, 4, 5, 6, 7, 8)
                else -> listOf(1)
            }
            java.io.RandomAccessFile(file, "rw").use { it.setLength(length) }
            val itemId = "media-item-" + "e".repeat(32)
            val componentId = "media-component-" + "e".repeat(32)
            val requestId = "11111111-1111-4111-8111-111111111111"
            val taskId = "22222222-2222-4222-8222-222222222222"
            val replacement = "33333333-3333-4333-8333-333333333333"
            val activeTask = if (ended) replacement else taskId
            val prepared = PreparedPublishingPhoto(
                requestId, 640, 480, length, digest = "a".repeat(64), originalType = OriginalStillType.JPEG,
            )
            val photo = LocalPublishingPhoto(
                prepared, requestId, itemId = itemId, componentId = componentId,
                directRequestId = requestId, directTaskId = taskId,
            )
            val awaiting = PublishingMediaItem(
                itemId, PublishingItemKind.STATIC, PublishingQuality.ORIGINAL, PublishingMediaState.AWAITING_UPLOAD, null,
                listOf(PublishingMediaComponent(componentId, PublishingComponentRole.STILL, PublishingComponentState.AWAITING, length, 0)),
            )
            val ready = awaiting.copy(state = PublishingMediaState.READY, components = listOf(
                awaiting.components.single().copy(state = PublishingComponentState.VERIFIED, receivedBytes = length),
            ))
            val operations = mutableListOf<String>()
            var timeoutPart: Int? = null
            var probes = 0
            val committed = PublishingDirectStatus.Committed(PublishingUploadReceipt(componentId, length, prepared.digest, ready))
            val sources = object : FakePublishingSources() {
                override val photos = object : PublishingPhotoStore {
                    override suspend fun prepare(account: String, uri: android.net.Uri, maximumBytes: Long): PreparedPublishingPhoto =
                        error("A recovered source must not be prepared again")
                    override fun file(account: String, key: String): java.io.File = file
                    override suspend fun remove(account: String, key: String) = Unit
                }
                override suspend fun item(actor: PublishingActor, id: String): PublishingMediaItem =
                    if (receipt == Receipt.FINALIZING && probes > 0) ready else awaiting
                override suspend fun originalDirectCapabilities(actor: PublishingActor): PublishingDirectCapabilities =
                    PublishingDirectCapabilities(true, preferred)
                override suspend fun startOriginal(
                    actor: PublishingActor, componentId: String, request: StartPublishingDirectUpload,
                ): PublishingDirectStatus {
                    val expectedRequest = if (ended && operations.isNotEmpty()) replacement else requestId
                    assertEquals(StartPublishingDirectUpload(expectedRequest, length, prepared.digest, preferred), request)
                    operations += "start"
                    if (ended && expectedRequest == requestId) throw PublicApiFailure(
                        409, ApiError(ApiErrorCode.CONFLICT, "The direct upload attempt has ended", "test-request"),
                    )
                    val open = PublishingDirectStatus.Open(activeTask, plan, if (small) 9 else 2, confirmed)
                    val number = timeoutPart ?: return open
                    probes++
                    if (receipt == Receipt.LATE && small && probes == 1) {
                        // The next check is already due when this slow call fails.
                        kotlinx.coroutines.delay(9_000)
                        throw PublicApiUnreachable(timedOut = true)
                    }
                    return when (receipt) {
                        Receipt.LATE -> if (probes < 3) open else open.copy(receivedParts = confirmed + number)
                        Receipt.CHANGED -> open.copy(taskId = replacement, receivedParts = confirmed + number)
                        Receipt.CHANGED_LAYOUT -> open.copy(
                            partBytes = PUBLISHING_DIRECT_SMALL_PART_BYTES, partCount = 9, receivedParts = confirmed + number,
                        )
                        Receipt.STALLED -> kotlinx.coroutines.awaitCancellation()
                        Receipt.FINALIZING -> PublishingDirectStatus.Finalizing(activeTask)
                        Receipt.COMMITTED -> committed
                        else -> open
                    }
                }
                override suspend fun signOriginalPart(
                    actor: PublishingActor, componentId: String, request: SignPublishingDirectPart,
                ): PublishingSignedPart {
                    assertEquals(activeTask, request.taskId)
                    operations += "sign ${request.partNumber}"
                    return PublishingSignedPart("https://storage.example.invalid/part", timestamp)
                }
                override suspend fun putOriginalPart(
                    actor: PublishingActor, part: PublishingSignedPart, file: java.io.File, sourceLength: Long,
                    offset: Long, length: Long, partBytes: Long, bytesSent: (Long) -> Unit,
                ) {
                    assertEquals(plan, partBytes)
                    assertEquals(8_408_043L, sourceLength)
                    assertEquals(if (offset == 8_388_608L) 19_435L else plan, length)
                    assertEquals(0L, offset % partBytes)
                    operations += "put ${offset / partBytes + 1}"
                    bytesSent(length)
                    if (receipt != Receipt.NORMAL && timeoutPart == null) {
                        timeoutPart = (offset / partBytes + 1).toInt()
                        throw OriginalPartReceiptTimeout()
                    }
                }
                override suspend fun completeOriginal(
                    actor: PublishingActor, componentId: String, request: CompletePublishingDirectUpload,
                ): PublishingDirectStatus {
                    assertEquals(CompletePublishingDirectUpload(activeTask), request)
                    operations += "complete"
                    return committed
                }
            }.apply {
                saved[actor.id] = PublishingJournal(
                    textContent, photos = listOf(photo), origin = DraftOrigin(draftId, 1L, null),
                )
            }
            val model = PublishingModel(
                sources, backgroundScope, newRequestId = { replacement }, receiptClock = testScheduler.timeSource,
            )
            runCurrent()
            model.edit()
            model.uploadPhotos(actor)
            runCurrent()

            if (receipt != Receipt.NORMAL) {
                if (receipt == Receipt.PAUSE) model.pauseUpload()
                if (receipt == Receipt.REAUTHENTICATE) {
                    sources.identity.value = IdentityState(actor.id, null, IdentityStatus.CONFIRMED, actor.revision + 1, 2)
                }
                if (receipt == Receipt.LATE) {
                    advanceTimeBy(22_999)
                    runCurrent()
                    assertEquals(2, probes)
                    assertTrue(model.state.value.uploading)
                    advanceTimeBy(1)
                    runCurrent()
                    assertEquals(3, probes)
                    assertFalse(model.state.value.uploading)
                }
                advanceTimeBy(30_001)
                runCurrent()
                assertFalse(model.state.value.uploading)
                val interrupted = checkNotNull(sources.saved[actor.id]).photos.single()
                if (receipt !in setOf(Receipt.LATE, Receipt.COMMITTED, Receipt.FINALIZING)) {
                    val checks = if (receipt == Receipt.MISSING) 3 else 1
                    assertEquals(listOf("start", "sign 2", "put 2") + List(checks) { "start" }, operations)
                    assertEquals(requestId, interrupted.directRequestId)
                    assertEquals(taskId, interrupted.directTaskId)
                    assertEquals(PublishingPhotoPhase.UNCONFIRMED, interrupted.phase)
                    return
                }
            }
            val uploaded = requireNotNull(model.state.value.journal).photos.single()
            val expected = when {
                receipt == Receipt.COMMITTED || receipt == Receipt.FINALIZING -> listOf("start", "sign 2", "put 2", "start")
                receipt == Receipt.LATE && ended ->
                    listOf("start", "start", "sign 1", "put 1", "start", "start", "start", "sign 2", "put 2", "complete")
                receipt == Receipt.LATE ->
                    listOf("start", "sign 2", "put 2", "start", "start", "start", "sign 9", "put 9", "complete")
                ended -> listOf("start", "start", "sign 1", "put 1", "sign 2", "put 2", "complete")
                small -> listOf("start", "sign 2", "put 2", "sign 9", "put 9", "complete")
                else -> listOf("start", "sign 2", "put 2", "complete")
            }
            assertEquals(expected, operations)
            assertEquals(PublishingQuality.ORIGINAL, uploaded.contentItem().qualityMode)
            assertNull(uploaded.directRequestId)
            assertNull(uploaded.directTaskId)
        } finally {
            file.delete()
        }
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
    fun reopeningTheSameWorkEditAfterRecreationKeepsTheDirtyJournalAndOriginalRevision() = runTest {
        val remote = existingWorkDraft()
        val local = PublishingJournal(
            content = textContent.copy(body = "本机尚未保存的修改"),
            dirty = true,
            origin = DraftOrigin(remote.id, 2L, remote.baseRevisionId),
            photos = listOf(LocalPublishingPhoto(
                PreparedPublishingPhoto(
                    "12345678-0000-4000-8000-000000000001", 640, 480, 500, StandardStillType.JPEG,
                    StandardStillOutcome.OPTIMIZED, "a".repeat(64),
                ),
                "12345678-0000-4000-8000-000000000002",
            )),
        )
        val sources = FakePublishingSources().apply {
            cloudDraft = remote
            saved[actor.id] = local
        }

        val reopened = PublishingModel(sources, backgroundScope, editDraftId = remote.id)
        runCurrent()

        assertEquals(PublishingScreen.MEDIA, reopened.state.value.screen)
        assertEquals(local, reopened.state.value.journal)
        assertEquals(local, sources.saved[actor.id])
        assertEquals(0, sources.saveCalls)
    }

    @Test
    fun selectingDraftsOnlyResumesTheDirtyJournalThatBelongsToTheSelectedDraft() = runTest {
        val remote = existingWorkDraft()
        val otherDraft = remote.copy(id = "work-draft-" + "d".repeat(32))
        val local = PublishingJournal(
            content = textContent.copy(body = "本机尚未保存的修改"),
            dirty = true,
            origin = DraftOrigin(remote.id, 2L, remote.baseRevisionId),
        )
        val sources = FakePublishingSources().apply {
            cloudDraft = otherDraft
            saved[actor.id] = local
        }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        model.drafts()
        runCurrent()
        model.selectDraft(actor, otherDraft.id)
        runCurrent()

        assertFalse(model.canResumeDraft(model.state.value, otherDraft))
        model.resumeDraft()
        runCurrent()
        assertEquals(PublishingNotice.UNSUPPORTED, model.state.value.notice)
        assertEquals(local, sources.saved[actor.id])

        sources.cloudDraft = remote
        model.selectDraft(actor, remote.id)
        runCurrent()
        assertTrue(model.canResumeDraft(model.state.value, remote))
        model.resumeDraft()
        runCurrent()

        assertEquals(PublishingScreen.EDIT, model.state.value.screen)
        assertEquals(local, model.state.value.journal)
        assertEquals(local, sources.saved[actor.id])
        assertEquals(0, sources.saveCalls)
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
    fun aLapsedEditUploadLeaseReturnsStagedPhotosToTheQueueBeforeSave() = runTest {
        verifyLapsedEditUploadLease(pendingSave = false)
    }

    @Test
    fun anUnknownSaveDoesNotReplayExpiredMediaAgainstAnAdvancedCloudDraft() = runTest {
        verifyLapsedEditUploadLease(pendingSave = true)
    }

    private fun TestScope.verifyLapsedEditUploadLease(pendingSave: Boolean) {
        val retained = PublishingContentItem(
            "retained", "media-item-" + "c".repeat(32), PublishingItemKind.STATIC, PublishingQuality.STANDARD,
            PublishingEdit(0, null),
        )
        val draft = existingWorkDraft().let { it.copy(content = it.content.copy(items = listOf(retained))) }
        val origin = DraftOrigin(draft.id, draft.revision, draft.baseRevisionId, draft.workId)
        val crop = PublishingCrop(0.0, 0.0, 0.5, 1.0)
        val local = LocalPublishingPhoto(
            PreparedPublishingPhoto(
                "12345678-0000-4000-8000-000000000001", 640, 480, 500,
                StandardStillType.JPEG, StandardStillOutcome.OPTIMIZED, "a".repeat(64),
            ),
            "12345678-0000-4000-8000-000000000002",
            itemId = "media-item-" + "a".repeat(32),
            componentId = "media-component-" + "b".repeat(32),
            phase = PublishingPhotoPhase.READY,
            edit = PublishingEdit(0, crop),
        )
        val sources = object : FakePublishingSources() {
            override suspend fun renewSession(actor: PublishingActor, id: String): PublishingSession =
                throw PublicApiFailure(404, null)
        }.apply {
            cloudDraft = if (pendingSave) draft.copy(revision = draft.revision + 1,
                content = draft.content.copy(title = "另一台设备的新版本")) else draft
            val command = SavePublishingDraft(
                draft.revision, draft.content.copy(items = listOf(local.contentItem(), retained)),
                PublishingDeviceClass.PHONE,
            )
            saved[actor.id] = PublishingJournal(
                draft.content,
                dirty = true,
                photos = listOf(local),
                origin = origin,
                sessionRequestId = "12345678-0000-4000-8000-000000000003",
                sessionId = "publishing-session-" + "1".repeat(32),
                pendingSnapshot = command.takeIf { pendingSave },
                albumOrder = listOf(local.key, retained.key),
            )
        }
        val cloudBefore = sources.cloudDraft
        val model = PublishingModel(sources, backgroundScope, editDraftId = draft.id)
        runCurrent()
        model.saveDraft()
        runCurrent()

        val journal = requireNotNull(model.state.value.journal)
        val reset = journal.photos.single()
        assertEquals(local.prepared, reset.prepared)
        assertEquals(local.edit, reset.edit)
        assertFalse(local.registerId == reset.registerId)
        assertEquals(PublishingPhotoPhase.PREPARED, reset.phase)
        assertNull(reset.itemId)
        assertNull(journal.sessionId)
        assertNull(journal.pendingSnapshot)
        assertEquals(origin, journal.origin)
        assertEquals(listOf(local.key, retained.key), journal.album.map { it.key })
        assertEquals(cloudBefore, sources.cloudDraft)
        assertEquals(0, sources.saveCalls)
        assertEquals(PublishingNotice.NOT_READY, model.state.value.notice)
        assertEquals(journal, sources.saved[actor.id])
    }

    @Test
    fun textLimitsCountCodePointsAndRejectBrokenUnicode() {
        assertTrue(textContent.copy(title = "𠀀".repeat(200)).readyText(limits))
        assertFalse(textContent.copy(title = "𠀀".repeat(201)).readyText(limits))
        assertFalse(textContent.copy(body = "\uD800").readyText(limits))
        assertFalse(textContent.copy(body = "a\u0000b").readyText(limits))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(ExperimentalCoroutinesApi::class)
class PublishingMixedAlbumTest {
    @Test
    fun anOldTextDraftCannotReceiveAPhotoFromAnotherTopicOrTimeline() = runTest {
        val savedDraft = PublishingJournal(textContent.copy(timelineEntryId = "first"), dirty = true)
        var reads = 0
        val sources = object : FakePublishingSources() {
            override val photos = object : PublishingPhotoStore {
                override suspend fun prepare(account: String, uri: android.net.Uri, maximumBytes: Long): PreparedPublishingPhoto {
                    reads++
                    error("Unexpected import")
                }
                override fun file(account: String, key: String): java.io.File = error("Unexpected read")
                override suspend fun remove(account: String, key: String) = Unit
            }
        }.apply { saved[actor.id] = savedDraft }
        val model = PublishingModel(sources, backgroundScope, timelineEntryId = "second")
        runCurrent()
        val selection = listOf(android.net.Uri.parse("content://fixture/a"))
        model.pickPhotos(actor, selection)
        runCurrent()
        assertEquals(PublishingNotice.OTHER_CONTEXT, model.state.value.notice)
        model.bindCreationEntry(null, "thread-" + "f".repeat(32))
        model.pickPhotos(actor, selection, fromClipboard = true)
        runCurrent()
        assertEquals(PublishingNotice.OTHER_CONTEXT, model.state.value.notice)
        assertEquals(0, reads)
        assertEquals(savedDraft, sources.saved[actor.id])
        model.edit(resumeOther = true)
        assertEquals("first", model.state.value.journal?.content?.timelineEntryId)
    }

    @Test
    fun anEmptyJournalTakesTheNewTopicBeforeTheFirstImport() = runTest {
        val thread = "thread-" + "c".repeat(32)
        val sources = object : FakePublishingSources() {
            override val photos = object : PublishingPhotoStore {
                override suspend fun prepare(account: String, uri: android.net.Uri, maximumBytes: Long) =
                    PreparedPublishingPhoto(
                        "12345678-0000-4000-8000-000000000001", 640, 480, 500,
                        StandardStillType.JPEG, StandardStillOutcome.OPTIMIZED, "a".repeat(64),
                    )
                override fun file(account: String, key: String): java.io.File = error("No upload")
                override suspend fun remove(account: String, key: String) = Unit
            }
        }.apply { saved[actor.id] = PublishingJournal(emptyPublishingContent("old")) }
        val model = PublishingModel(sources, backgroundScope, threadId = thread)
        runCurrent()
        model.pickPhotos(actor, listOf(android.net.Uri.parse("content://fixture/image")))
        runCurrent()
        val journal = requireNotNull(sources.saved[actor.id])
        assertEquals(thread, journal.threadId)
        assertNull(journal.content.timelineEntryId)
        assertEquals(1, journal.photos.size)
        assertEquals(PublishingScreen.MEDIA, model.state.value.screen)
    }

    @Test
    fun cancellationBeforeImportAndTypingDuringPreparationKeepTheJournal() = runTest {
        val wait = CompletableDeferred<Unit>()
        var reads = 0
        val sources = object : FakePublishingSources() {
            override val photos = object : PublishingPhotoStore {
                override suspend fun importPeak(uris: List<android.net.Uri>, original: Boolean, maximum: Long) =
                    ImportPeak(512L * 1024 * 1024, 1)
                override suspend fun prepare(account: String, uri: android.net.Uri, maximumBytes: Long): PreparedPublishingPhoto {
                    reads++
                    wait.await()
                    return PreparedPublishingPhoto(
                        "12345678-0000-4000-8000-000000000001", 640, 480, 500, StandardStillType.JPEG,
                        StandardStillOutcome.OPTIMIZED, "a".repeat(64),
                    )
                }
                override fun file(account: String, key: String) = error("No file reads")
                override suspend fun remove(account: String, key: String) = Unit
            }
        }
        val model = PublishingModel(sources, backgroundScope)
        runCurrent()
        val pick = listOf(android.net.Uri.parse("content://fixture/photo"))
        var stored = 0
        model.pickPhotos(actor, pick, onStored = { stored++ })
        runCurrent()
        requireNotNull(model.state.value.importPrompt).answer.complete(false)
        runCurrent()
        assertEquals(0, reads)
        assertNull(sources.saved[actor.id])
        assertEquals(0, stored)
        model.pickPhotos(actor, pick, onStored = {
            assertEquals(1, sources.saved[actor.id]?.photos?.size)
            stored++
        })
        runCurrent()
        requireNotNull(model.state.value.importPrompt).answer.complete(true)
        runCurrent()
        assertEquals(0, stored)
        model.writeDuringImport()
        model.change(actor) { it.copy(title = "while waiting") }
        wait.complete(Unit)
        runCurrent()
        assertEquals(1, reads)
        assertEquals(1, stored)
        assertEquals("while waiting", sources.saved[actor.id]?.content?.title)
        assertEquals(1, sources.saved[actor.id]?.photos?.size)
        assertEquals(PublishingScreen.EDIT, model.state.value.screen)
    }

    @Test
    fun originalSelectionSendsUnchangedBytesWithoutDirectStorageNegotiation() = runTest {
        val file = java.io.File.createTempFile("album-original", ".png")
        try {
            val bytes = byteArrayOf(1, 10, 42, 0, -1)
            file.writeBytes(bytes)
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val length = file.length()
            val still = PublishingMediaComponent(
                "media-component-" + "c".repeat(32), PublishingComponentRole.STILL, PublishingComponentState.AWAITING, length, 0,
            )
            val item = PublishingMediaItem(
                "media-item-" + "f".repeat(32), PublishingItemKind.STATIC, PublishingQuality.ORIGINAL,
                PublishingMediaState.AWAITING_UPLOAD, null, listOf(still),
            )
            val calls = mutableListOf<String>()
            val sources = object : FakePublishingSources() {
                override suspend fun originalDirectCapabilities(actor: PublishingActor): PublishingDirectCapabilities {
                    calls += "capabilities"
                    return PublishingDirectCapabilities(true, PUBLISHING_DIRECT_SMALL_PART_BYTES)
                }
                override val photos = object : PublishingPhotoStore {
                    override suspend fun prepare(account: String, uri: android.net.Uri, maximumBytes: Long): PreparedPublishingPhoto =
                        error("Original must never be re-encoded as Standard")
                    override suspend fun prepareOriginal(account: String, uri: android.net.Uri, maximumBytes: Long): PreparedPublishingPhoto {
                        assertEquals(limits.originalItemMaxBytes, maximumBytes)
                        calls += "original"
                        return PreparedPublishingPhoto(
                            "12345678-0000-4000-8000-000000000001", 10, 10, length, digest = hash, originalType = OriginalStillType.PNG,
                        )
                    }
                    override fun file(account: String, key: String) = file
                    override suspend fun remove(account: String, key: String) = Unit
                }
                override suspend fun registerOriginal(actor: PublishingActor, request: RegisterOriginalImage): PublishingMediaItem {
                    assertEquals(OriginalStillType.PNG, request.contentType)
                    assertEquals(length, request.byteSize)
                    assertNotNull(request.holder.sessionId)
                    calls += "register"
                    return item
                }
                override suspend fun uploadStill(
                    actor: PublishingActor, componentId: String, attemptId: String, length: Long,
                    open: () -> InputStream, bytesSent: (Long) -> Unit,
                ): PublishingUploadReceipt {
                    assertEquals(still.id, componentId)
                    assertTrue(open().use { it.readBytes() }.contentEquals(bytes))
                    calls += "stream"
                    bytesSent(length)
                    val accepted = still.copy(state = PublishingComponentState.VERIFIED, receivedBytes = length)
                    return PublishingUploadReceipt(
                        componentId, length, hash, item.copy(state = PublishingMediaState.READY, components = listOf(accepted)),
                    )
                }
            }
            val model = PublishingModel(sources, backgroundScope)
            runCurrent()
            assertTrue(calls.isEmpty())
            model.pickPhotos(actor, listOf(android.net.Uri.parse("content://fixture/source")), originalQuality = true)
            runCurrent()
            model.uploadPhotos(actor)
            runCurrent()
            assertEquals(listOf("original", "register", "stream"), calls)
            val uploaded = checkNotNull(model.state.value.journal).photos.single()
            assertEquals(PublishingQuality.ORIGINAL, uploaded.qualityMode)
            assertEquals(PublishingPhotoPhase.READY, uploaded.phase)
            assertNull(uploaded.directRequestId)
            assertNull(uploaded.directTaskId)

            sources.submitSucceeds = true
            model.showDescription()
            model.change(actor) { it.copy(title = "第一篇") }
            model.publish()
            runCurrent()
            assertNotNull(model.state.value.receipt)
            model.pickPhotos(actor, listOf(android.net.Uri.parse("content://fixture/next")), originalQuality = true)
            runCurrent()
            assertNull(model.state.value.receipt)
            model.showDescription()
            model.change(actor) { it.copy(title = "第二篇") }
            sources.submitSucceeds = false
            model.confirmPublication(actor) {}
            runCurrent()
            assertNull(model.state.value.receipt)
            assertEquals(PublishingNotice.UNKNOWN_RESULT, model.state.value.notice)
            assertEquals("第二篇", model.state.value.journal?.pendingSubmit?.content?.title)

        } finally {
            file.delete()
        }
    }

    @Test
    fun anExistingAlbumCanAddReorderRemoveSaveAndReopenWithoutUploadingRetainedPhotos() = runTest {
        val first = PublishingContentItem(
            "first", "media-item-" + "b".repeat(32), PublishingItemKind.STATIC, PublishingQuality.LEGACY,
            PublishingEdit(90, null),
        )
        val second = PublishingContentItem(
            "second", "media-item-" + "c".repeat(32), PublishingItemKind.LIVE, PublishingQuality.STANDARD,
            PublishingEdit(0, null),
        )
        val prepared = PreparedPublishingPhoto(
            "12345678-0000-4000-8000-000000000001", 640, 480, 500,
            StandardStillType.JPEG, StandardStillOutcome.OPTIMIZED, "a".repeat(64),
        )
        val uploaded = PublishingMediaItem(
            "media-item-" + "e".repeat(32), PublishingItemKind.STATIC, PublishingQuality.STANDARD,
            PublishingMediaState.READY, null, listOf(PublishingMediaComponent(
                "media-component-" + "b".repeat(32), PublishingComponentRole.STILL,
                PublishingComponentState.VERIFIED, prepared.length, prepared.length,
            )),
        )
        val firstMedia = PublishingMediaItem(requireNotNull(first.itemId), first.kind, first.qualityMode,
            PublishingMediaState.READY, null, emptyList())
        val crop = PublishingCrop(0.0, 0.0, 0.5, 1.0)
        val work = existingWorkDraft().let {
            it.copy(content = it.content.copy(items = listOf(first, second), coverKey = second.key, coverCrop = crop),
                mediaItems = listOf(firstMedia))
        }
        val sessions = mutableListOf<CreatePublishingSession>()
        val registrations = mutableListOf<RegisterStandardImage>()
        val cancelled = mutableListOf<String>()
        val discarded = mutableListOf<String>()
        val removed = mutableListOf<String>()
        val sources = object : FakePublishingSources() {
            override val photos = object : PublishingPhotoStore {
                override suspend fun prepare(account: String, uri: android.net.Uri, maximumBytes: Long) = prepared
                override fun file(account: String, key: String): java.io.File = error("The test registers verified bytes")
                override suspend fun remove(account: String, key: String) { removed += key }
            }
            override suspend fun createSession(actor: PublishingActor, command: CreatePublishingSession): PublishingSession {
                sessions += command
                return super.createSession(actor, command).copy(workId = command.workId)
            }
            override suspend fun registerImage(actor: PublishingActor, request: RegisterStandardImage): PublishingMediaItem {
                registrations += request
                return uploaded
            }
            override suspend fun cancelItem(actor: PublishingActor, id: String, requestId: String) { cancelled += id }
            override suspend fun discardSession(actor: PublishingActor, id: String, requestId: String) {
                assertTrue(requireNotNull(saved[actor.id]).photos.isEmpty())
                discarded += id
            }
        }.apply { cloudDraft = work }
        val model = PublishingModel(sources, backgroundScope, editDraftId = work.id)
        runCurrent()
        model.resumeDraft()
        runCurrent()
        assertEquals(firstMedia, model.retainedMedia(actor, requireNotNull(first.itemId)))
        assertNull(model.retainedMedia(other, requireNotNull(first.itemId)))
        model.showMedia()
        assertEquals(PublishingScreen.MEDIA, model.state.value.screen)
        model.pickPhotos(actor, listOf(android.net.Uri.parse("content://fixture/still")))
        runCurrent()
        model.uploadPhotos(actor)
        runCurrent()
        val holder = registrations.single().holder
        assertEquals(work.workId, sessions.single().workId)
        assertNotNull(holder.sessionId)
        assertNull(holder.draftId)

        val local = prepared.key
        fun journal() = requireNotNull(model.state.value.journal)
        assertEquals(listOf(first.key, second.key, local), journal().album.map { it.key })
        model.movePhoto(actor, local, -1)
        runCurrent()
        assertEquals(second.key, journal().albumCoverKey)
        assertEquals(crop, journal().albumCoverCrop)
        assertEquals(listOf(first.key, local, second.key), requireNotNull(sources.saved[actor.id]).album.map { it.key })
        model.movePhoto(actor, local, -1)
        runCurrent()
        assertEquals(local, journal().albumCoverKey)
        assertNull(journal().albumCoverCrop)
        model.chooseCover(actor, first.key)
        runCurrent()
        model.frameCover(actor, first.key, crop)
        runCurrent()
        model.removePhoto(actor, second.key)
        val removal = requireNotNull(model.state.value.pendingRemoval)
        assertEquals(listOf(first.key, local), model.state.value.visibleAlbumState().journal?.album?.map { it.key })
        assertEquals(crop, journal().albumCoverCrop)
        model.undoRemoval(actor, removal)
        assertEquals(listOf(first.key, local, second.key), journal().album.map { it.key })
        model.removePhoto(actor, second.key)
        model.commitRemoval(actor, requireNotNull(model.state.value.pendingRemoval))
        runCurrent()
        assertTrue(cancelled.isEmpty())
        assertNull(model.retainedMedia(actor, requireNotNull(second.itemId)))
        model.saveDraft()
        runCurrent()
        assertNotNull(journal().pendingSnapshot)
        assertTrue(discarded.isEmpty())
        model.saveDraft()
        runCurrent()
        assertEquals(1, sources.saveCalls)
        assertEquals(listOf(holder.sessionId), discarded)
        assertEquals(listOf(local), removed)
        assertEquals(listOf(first, requireNotNull(sources.cloudDraft).content.items.last()), journal().content.items)
        assertEquals(uploaded.id, journal().content.items.last().itemId)
        assertEquals(first.key, journal().albumCoverKey)
        assertEquals(crop, journal().albumCoverCrop)
        assertNull(journal().sessionId)
        assertTrue(journal().photos.isEmpty())

        val reopened = PublishingModel(sources, backgroundScope, editDraftId = work.id)
        runCurrent()
        reopened.resumeDraft()
        runCurrent()
        val restored = requireNotNull(reopened.state.value.journal)
        assertEquals(journal().content, restored.content)
        assertEquals(listOf(first.key, local), restored.album.map { it.key })
        assertEquals(crop, restored.albumCoverCrop)
        reopened.publish()
        runCurrent()
        val submitted = sources.submissions.single()
        assertEquals(restored.content, submitted.content)
        assertEquals(work.baseRevisionId, submitted.baseRevisionId)
        assertEquals(work.id, submitted.holder.draftId)
        assertEquals(1, registrations.size)
    }
}

private val actor = PublishingActor("user-" + "a".repeat(32), 1)
private val other = PublishingActor("user-" + "b".repeat(32), 2)
private val limits = PublishingLimits(50, 5000, 1000, 200, 10_000)
private val textContent = emptyPublishingContent().copy(title = "测试", authorship = WorkAuthorship(WorkAuthorshipKind.ORIGINAL))
private val draftId = "work-draft-" + "c".repeat(32)
private const val timestamp = "2026-12-04T10:00:00Z"

private fun existingWorkDraft() = PublishingDraft(
    draftId, PublishingDraftKind.EDIT, "work-" + "1".repeat(32), "work-revision-" + "2".repeat(32),
    3L, timestamp, textContent.copy(body = "云端第三版"), null,
)

private open class FakePublishingSources : PublishingSources {
    override val photos: PublishingPhotoStore? = null
    var progressReader: suspend (PublishingActor, String) -> PublishingMediaProgress = { _, _ -> unexpectedMedia() }

    override suspend fun registerImage(actor: PublishingActor, request: RegisterStandardImage): PublishingMediaItem = unexpectedMedia()
    override suspend fun item(actor: PublishingActor, id: String): PublishingMediaItem = unexpectedMedia()
    override suspend fun itemProgress(actor: PublishingActor, id: String): PublishingMediaProgress = progressReader(actor, id)
    override suspend fun resetStill(actor: PublishingActor, id: String, request: ResetPublishingComponent): PublishingMediaItem = unexpectedMedia()
    override suspend fun cancelItem(actor: PublishingActor, id: String, requestId: String): Unit = unexpectedMedia()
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
    var cloudDraft: PublishingDraft? = null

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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PublishingQueueScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theFailedQueueSurvivesARecheckButNotAnotherLogin() {
        val sources = FakePublishingSources()
        val model = PublishingModel(sources)
        val queue = QueuedPublication(model, actor)
        var released = false
        rule.runOnIdle {
            model.edit(temporary = true)
            model.change(actor) { it.copy(title = "尚未保存") }
        }
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                QueuedPublicationStatus(queue, visible = true, editorOpen = false, onOpen = {}, onFinished = { released = true })
            }
        }
        rule.runOnIdle {
            assertFalse(released)
            sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        }
        rule.runOnIdle {
            assertNull(model.state.value.journal)
            assertFalse(released)
            sources.identity.value = sources.identity.value.copy(status = IdentityStatus.CONFIRMED)
        }
        rule.runOnIdle {
            assertFalse(released)
            assertEquals("尚未保存", model.state.value.journal?.content?.title)
            sources.identity.value = sources.identity.value.copy(revision = 2, sequence = 3)
        }
        rule.runOnIdle { assertTrue(released) }
    }

    @Test
    fun leavingTheComposerKeepsTheConfirmedTaskAndCancelReopensTheSameEditor() {
        val pending = CompletableDeferred<Unit>()
        val item = PublishingContentItem(
            "first", "media-item-" + "d".repeat(32), PublishingItemKind.STATIC,
            PublishingQuality.STANDARD, PublishingEdit(90, null),
        )
        val sources = object : FakePublishingSources() {
            override suspend fun readiness(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingReadiness {
                pending.await()
                return super.readiness(actor, command)
            }
        }.apply { saved[actor.id] = PublishingJournal(textContent.copy(items = listOf(item))) }
        val shell = mutableStateOf(ShellState(layers = listOf(ShellLayer.Publishing())))
        val handle = lazy { sources }
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalPublishingSources provides handle) {
                    LayerHost(shell.value.layers, { shell.value = ShellReducer.reduce(shell.value, it) })
                }
            }
        }
        rule.onNodeWithText("继续编辑").performClick()
        rule.onNodeWithText("发布").assertDoesNotExist()
        rule.onNodeWithContentDescription("发布").performClick()
        rule.onNode(hasText("确认发布") and hasClickAction()).performClick()
        rule.waitForIdle()
        assertTrue(shell.value.layers.isEmpty())
        rule.onNodeWithText("发布作品").performClick()
        rule.onNodeWithTag("publishing-queued").assertExists()
        rule.onNodeWithText("取消自动发布，继续编辑").performClick()
        pending.complete(Unit)
        rule.waitForIdle()
        rule.onNodeWithTag("publishing-description").assertExists()
        assertTrue(sources.submissions.isEmpty())
        assertEquals(textContent.title, sources.saved[actor.id]?.content?.title)
    }

    private class EditWhileQueued(
        val sources: FakePublishingSources, val pending: CompletableDeferred<Unit>,
        val draftReads: List<String>, val shell: MutableState<ShellState>,
    )

    // Confirms a new work into the background queue, then opens 编辑 on a published work.
    private fun editWhileQueued(failQueue: Boolean): EditWhileQueued {
        val pending = CompletableDeferred<Unit>()
        val draftReads = mutableListOf<String>()
        val item = PublishingContentItem(
            "first", "media-item-" + "d".repeat(32), PublishingItemKind.STATIC,
            PublishingQuality.STANDARD, PublishingEdit(90, null),
        )
        val sources = object : FakePublishingSources() {
            override suspend fun readiness(actor: PublishingActor, command: PublishingSubmissionCommand): PublishingReadiness {
                pending.await()
                if (failQueue) throw IllegalStateException("synthetic readiness failure")
                return super.readiness(actor, command)
            }
            override suspend fun draft(actor: PublishingActor, id: String): PublishingDraft {
                draftReads += id
                return super.draft(actor, id)
            }
        }.apply {
            saved[actor.id] = PublishingJournal(textContent.copy(items = listOf(item)))
            submitSucceeds = true
            cloudDraft = existingWorkDraft()
        }
        val shell = mutableStateOf(ShellState(layers = listOf(ShellLayer.Publishing())))
        val handle = lazy { sources }
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalPublishingSources provides handle) {
                    LayerHost(shell.value.layers, { shell.value = ShellReducer.reduce(shell.value, it) })
                }
            }
        }
        rule.onNodeWithText("继续编辑").performClick()
        rule.onNodeWithText("发布").assertDoesNotExist()
        rule.onNodeWithContentDescription("发布").performClick()
        rule.onNode(hasText("确认发布") and hasClickAction()).performClick()
        rule.waitForIdle()
        assertTrue(shell.value.layers.isEmpty())
        // 编辑 on a published work while the new work uploads: a notice, never the queued composer.
        rule.runOnIdle { shell.value = ShellState(layers = listOf(ShellLayer.Publishing(editDraftId = draftId))) }
        rule.onNodeWithText(EDIT_AFTER_QUEUE).assertExists()
        rule.onNodeWithTag("publishing-queued").assertDoesNotExist()
        rule.onNodeWithTag("publishing-description").assertDoesNotExist()
        assertTrue(sources.submissions.isEmpty())
        assertTrue(draftReads.isEmpty())
        return EditWhileQueued(sources, pending, draftReads, shell)
    }

    @Test
    fun editingAPublishedWorkWhileANewWorkIsQueuedWaitsThenLoadsTheEditOnceTheQueueIsPublished() {
        val queued = editWhileQueued(failQueue = false)
        queued.pending.complete(Unit)
        rule.waitForIdle()
        assertEquals(1, queued.sources.submissions.size)
        assertNull(queued.sources.saved[actor.id])
        rule.onNodeWithText(EDIT_AFTER_QUEUE).assertDoesNotExist()
        assertEquals(listOf(draftId), queued.draftReads)
    }

    @Test
    fun aQueuedWorkThatFailsWhileTheEditNoticeIsOpenStaysHeldAndShowsItsFailure() {
        val queued = editWhileQueued(failQueue = true)
        queued.pending.complete(Unit)
        rule.waitForIdle()
        // The notice never attaches to, nor drops, the failed session, and now says it failed.
        rule.onNodeWithText(EDIT_AFTER_FAILED_QUEUE).assertExists()
        rule.onNodeWithText(EDIT_AFTER_QUEUE).assertDoesNotExist()
        assertTrue(queued.draftReads.isEmpty())
        assertTrue(queued.sources.submissions.isEmpty())
        assertEquals(textContent.title, queued.sources.saved[actor.id]?.content?.title)
        rule.runOnIdle { queued.shell.value = ShellState() }
        rule.onNodeWithText("暂时无法完成发布，请重试。").assertExists()
        rule.onNodeWithText("发布作品").performClick()
        rule.onNodeWithTag("publishing-description").assertExists()
        assertEquals(textContent.title, queued.sources.saved[actor.id]?.content?.title)
    }

    private companion object {
        const val EDIT_AFTER_QUEUE = "上一件作品正在后台发布，完成后再编辑此作品。"
        const val EDIT_AFTER_FAILED_QUEUE = "上一件作品未能完成发布，请先处理它，再编辑此作品。"
    }
}
