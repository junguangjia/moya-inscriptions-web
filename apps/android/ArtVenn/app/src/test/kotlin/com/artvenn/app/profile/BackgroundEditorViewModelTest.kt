package com.artvenn.app.profile

import com.artvenn.app.catalog.modelScope
import com.artvenn.app.data.CoverRequestException
import com.artvenn.app.data.ProfileNotice
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.media.CoverDevice
import com.artvenn.reading.media.CoverErrorCode
import com.artvenn.reading.media.CoverFailureMessage
import com.artvenn.reading.media.CoverSaveFailure
import com.artvenn.reading.media.CropArea
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The background editor (A2b B32) with profile-background-editor.tsx and profile-cover.ts as the
 * oracle: the steps, the four phases, the failure table, the retry ids, the header refresh and its
 * 15 s fallback, the removal and the uncertain-bind check.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundEditorViewModelTest {
    private val sources = FakeProfileMediaSources()
    private val area = CropArea(10.0, 0.0, 80.0, 80.0)

    private fun TestScope.model(device: CoverDevice = CoverDevice.PHONE) =
        BackgroundEditorViewModel(sources, device, modelScope()).also { runCurrent() }

    /** The editor on its crop step with a laid-out area. */
    private fun TestScope.cropping(): BackgroundEditorViewModel {
        val model = model()
        model.choose("content://photos/1")
        runCurrent()
        model.area(area)
        return model
    }

    @Test
    fun theOverviewReadsTheOwnProfileAndChoosingAPhotoOpensTheCropStep() = runTest {
        sources.profiles.clear()
        sources.profiles += Result.success(mediaProfile(background = background(MEDIA_TWO)))
        val model = model(CoverDevice.DESKTOP)
        val state = model.state.value
        assertEquals(BackgroundStep.OVERVIEW, state.step)
        assertEquals(CoverDevice.DESKTOP, state.device)
        assertEquals(MEDIA_TWO, state.profile?.background?.id)
        assertTrue(state.allowed)
        model.choose("content://photos/1")
        assertTrue(model.state.value.decoding)
        runCurrent()
        assertEquals(BackgroundStep.CROP, model.state.value.step)
        assertFalse(model.state.value.decoding)
        assertEquals(listOf("content://photos/1"), sources.photos.reads)
    }

    @Test
    fun aRefusedPhotoKeepsTheStepWithTheSourceCopy() = runTest {
        val model = model()
        sources.photos.readFailure = refusedPhoto(CoverErrorCode.HEIC)
        model.choose("content://photos/heic")
        runCurrent()
        assertEquals(BackgroundStep.OVERVIEW, model.state.value.step)
        assertEquals(BackgroundError.Failure(CoverFailureMessage.HEIC), model.state.value.error)
        sources.photos.readFailure = refusedPhoto(CoverErrorCode.PIXELS)
        model.choose("content://photos/huge")
        runCurrent()
        assertEquals(BackgroundError.Failure(CoverFailureMessage.PIXELS), model.state.value.error)
    }

    // UI-01, as AvatarEditor: the editor is cleared (a session reset or a product-access reload)
    // while the export draws; its scope is cancelled first, as viewModelScope is, but the export
    // keeps drawing until it returns. The photo is released only then, never under it.
    @Test
    fun clearingTheEditorDuringTheExportReleasesThePhotoOnlyOnceTheExportEnds() = runTest {
        val gate = CompletableDeferred<Unit>()
        sources.photos.coverGate = gate
        val store = ViewModelStore()
        val scope = modelScope()
        val factory = viewModelFactory { initializer { BackgroundEditorViewModel(sources, CoverDevice.PHONE, scope) } }
        val model = ViewModelProvider.create(store, factory)[BackgroundEditorViewModel::class]
        runCurrent()
        model.choose("content://photos/1")
        runCurrent()
        model.area(area)
        val photo = model.state.value.photo as FakePhoto
        model.save()
        runCurrent()
        assertEquals(BackgroundPhase.EXPORT, model.state.value.phase)
        assertEquals(1, sources.photos.coverExports.get())
        scope.cancel()
        store.clear()
        assertFalse("the pixels stay under the running export", photo.released)
        gate.complete(Unit)
        runCurrent()
        assertTrue("released once the export finished", photo.released)
    }

    @Test
    fun clearingAnIdleEditorReleasesThePhotoAtOnce() = runTest {
        val store = ViewModelStore()
        val scope = modelScope()
        val factory = viewModelFactory { initializer { BackgroundEditorViewModel(sources, CoverDevice.PHONE, scope) } }
        val model = ViewModelProvider.create(store, factory)[BackgroundEditorViewModel::class]
        runCurrent()
        model.choose("content://photos/1")
        runCurrent()
        val photo = model.state.value.photo as FakePhoto
        store.clear()
        assertTrue(photo.released)
    }

    @Test
    fun saveRunsExportUploadBindAndRefreshThenClosesWhenTheHeaderShowsThePicture() = runTest {
        val model = cropping()
        sources.profiles.clear()
        sources.profiles += Result.success(mediaProfile(background = background(MEDIA_ONE)))
        val gate = CompletableDeferred<Unit>()
        sources.uploadGate = gate
        sources.headerGate = CompletableDeferred()
        model.save()
        runCurrent()
        assertEquals(BackgroundPhase.UPLOAD, model.state.value.phase)
        assertTrue(model.state.value.busy)
        gate.complete(Unit)
        runCurrent()
        assertEquals(BackgroundPhase.REFRESH, model.state.value.phase)
        assertEquals(1, sources.uploads.size)
        assertEquals(listOf(sources.binds.single().first to MEDIA_ONE), sources.binds.toList())
        assertEquals(1, sources.changes.get())
        assertEquals(listOf(MEDIA_ONE), sources.headerPictures)
        assertNull("the editor waits for the header's picture", model.state.value.done)
        sources.headerGate?.complete(Unit)
        runCurrent()
        assertEquals(BackgroundPhase.DONE, model.state.value.phase)
        assertEquals(ProfileNotice.BACKGROUND_UPDATED, model.state.value.done)
        assertEquals(listOf(ProfileNotice.BACKGROUND_UPDATED), sources.notices)
    }

    @Test
    fun aHeaderThatDoesNotCatchUpClosesAfterFifteenSecondsWithTheAndroidCopy() = runTest {
        val model = cropping()
        // The read-back still shows the old background.
        sources.profiles.clear()
        sources.profiles += Result.success(mediaProfile(background = background(MEDIA_TWO)))
        model.save()
        runCurrent()
        assertEquals(BackgroundPhase.REFRESH, model.state.value.phase)
        advanceTimeBy(BackgroundEditorViewModel.REFRESH_TIMEOUT_MS - 1)
        runCurrent()
        assertEquals(BackgroundPhase.REFRESH, model.state.value.phase)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(ProfileNotice.BACKGROUND_SAVED_LATER, model.state.value.done)
        assertEquals(listOf(ProfileNotice.BACKGROUND_SAVED_LATER), sources.notices)
    }

    @Test
    fun theFailureTableWordsEachRequestFailure() = runTest {
        val cases = listOf(
            Triple(true, httpFailure(413), CoverFailureMessage.NOT_ACCEPTED),
            Triple(true, httpFailure(422), CoverFailureMessage.NOT_ACCEPTED),
            Triple(true, httpFailure(500), CoverFailureMessage.SERVICE_UNAVAILABLE),
            Triple(true, CoverRequestException(CoverSaveFailure.Timeout), CoverFailureMessage.UPLOAD_TIMEOUT),
            Triple(true, CoverRequestException(CoverSaveFailure.Network), CoverFailureMessage.NETWORK),
            Triple(true, httpFailure(401), CoverFailureMessage.SESSION_EXPIRED),
            Triple(false, httpFailure(500), CoverFailureMessage.BIND_UNCERTAIN),
            Triple(false, CoverRequestException(CoverSaveFailure.Timeout), CoverFailureMessage.BIND_UNCERTAIN),
            Triple(false, httpFailure(409), CoverFailureMessage.STATE_CHANGED),
        )
        for ((upload, failure, expected) in cases) {
            sources.uploadResults.clear()
            sources.bindResults.clear()
            if (upload) {
                sources.uploadResults += Result.failure(failure)
                sources.bindResults += Result.success(Unit)
            } else {
                sources.uploadResults += Result.success(MEDIA_ONE)
                sources.bindResults += Result.failure(failure)
            }
            val model = cropping()
            model.save()
            runCurrent()
            val state = model.state.value
            assertEquals("$failure during ${if (upload) "upload" else "bind"}", BackgroundError.Failure(expected), state.error)
            assertTrue(state.failed)
            assertEquals(BackgroundPhase.IDLE, state.phase)
        }
    }

    @Test
    fun aRefusedExportShowsTheExportCopyAndKeepsThePhoto() = runTest {
        val model = cropping()
        sources.photos.coverFailure = refusedPhoto(CoverErrorCode.BLANK)
        model.save()
        runCurrent()
        assertEquals(BackgroundError.Failure(CoverFailureMessage.BLANK), model.state.value.error)
        sources.photos.coverFailure = IllegalStateException("draw")
        model.save()
        runCurrent()
        assertEquals(BackgroundError.Failure(CoverFailureMessage.EXPORT), model.state.value.error)
        assertEquals(BackgroundStep.CROP, model.state.value.step)
        assertTrue(model.state.value.photo != null)
        assertTrue(sources.uploads.isEmpty())
    }

    @Test
    fun retryReusesTheBytesAndBothIdsAfterAnUncertainBind() = runTest {
        sources.bindResults.clear()
        sources.bindResults += Result.failure(httpFailure(503))
        sources.bindResults += Result.success(Unit)
        val model = cropping()
        model.save()
        runCurrent()
        assertEquals(BackgroundError.Failure(CoverFailureMessage.BIND_UNCERTAIN), model.state.value.error)
        model.save()
        runCurrent()
        assertEquals("one export", 1, sources.photos.coverExports.get())
        assertEquals("the upload is not repeated", 1, sources.uploads.size)
        assertEquals(2, sources.binds.size)
        assertEquals("the same save id", sources.binds[0], sources.binds[1])
        assertEquals(BackgroundPhase.REFRESH, model.state.value.phase)
    }

    @Test
    fun retryAfterAFailedUploadReusesTheBytesAndTheUploadId() = runTest {
        sources.uploadResults.clear()
        sources.uploadResults += Result.failure(CoverRequestException(CoverSaveFailure.Network))
        sources.uploadResults += Result.success(MEDIA_ONE)
        val model = cropping()
        model.save()
        runCurrent()
        model.save()
        runCurrent()
        assertEquals(2, sources.uploads.size)
        assertSame("the same exported bytes", sources.uploads[0].first, sources.uploads[1].first)
        assertEquals("the same upload id", sources.uploads[0].second, sources.uploads[1].second)
        assertEquals(1, sources.photos.coverExports.get())
    }

    @Test
    fun after409Or404TheRetryTakesNewIds() = runTest {
        for (status in listOf(409, 404)) {
            sources.uploads.clear()
            sources.uploadResults.clear()
            sources.uploadResults += Result.failure(httpFailure(status))
            sources.uploadResults += Result.success(MEDIA_ONE)
            val model = cropping()
            model.save()
            runCurrent()
            assertEquals(BackgroundError.Failure(CoverFailureMessage.STATE_CHANGED), model.state.value.error)
            model.save()
            runCurrent()
            assertNotEquals("status $status", sources.uploads[0].second, sources.uploads[1].second)
        }
    }

    @Test
    fun aChangedCropExportsAgainWithFreshIds() = runTest {
        sources.uploadResults.clear()
        sources.uploadResults += Result.failure(CoverRequestException(CoverSaveFailure.Network))
        sources.uploadResults += Result.success(MEDIA_ONE)
        val model = cropping()
        model.save()
        runCurrent()
        model.area(CropArea(0.0, 10.0, 70.0, 70.0))
        model.save()
        runCurrent()
        assertEquals(2, sources.photos.coverExports.get())
        assertNotEquals(sources.uploads[0].second, sources.uploads[1].second)
    }

    @Test
    fun anAccountChangeDuringTheUploadStopsBeforeTheBind() = runTest {
        val gate = CompletableDeferred<Unit>()
        sources.uploadGate = gate
        val model = cropping()
        model.save()
        runCurrent()
        sources.identity.value = mediaIdentity(MEDIA_OTHER_ID, IdentityStatus.CONFIRMED, revision = 2)
        gate.complete(Unit)
        runCurrent()
        assertEquals(BackgroundError.Switched, model.state.value.error)
        assertTrue(sources.binds.isEmpty())
    }

    @Test
    fun anAccountChangeDuringTheBindAsksToConfirmAndRetriesWithTheSameIds() = runTest {
        sources.bindResults.clear()
        sources.bindResults += Result.failure(httpFailure(503))
        sources.bindResults += Result.success(Unit)
        // The session was renewed (a new epoch) while the bind was under way.
        sources.onBind = { sources.identity.value = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CONFIRMED, revision = 2) }
        val model = cropping()
        model.save()
        runCurrent()
        assertEquals(BackgroundError.ChangedDuringBind, model.state.value.error)
        sources.onBind = null
        model.save()
        runCurrent()
        assertEquals("the same save id", sources.binds[0], sources.binds[1])
        assertEquals(1, sources.uploads.size)
    }

    @Test
    fun notYetAllowedWhileTheAccountIsChecking() = runTest {
        sources.identity.value = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CHECKING)
        val model = cropping()
        assertFalse(model.state.value.allowed)
        assertFalse(model.state.value.canSave)
        model.save()
        runCurrent()
        assertTrue(sources.uploads.isEmpty())
        sources.identity.value = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.UNAVAILABLE)
        runCurrent()
        assertTrue(model.state.value.sessionError)
        model.reconfirm()
        runCurrent()
        assertEquals(1, sources.checks.get())
    }

    @Test
    fun removalBindsNullAndClosesWithItsNotice() = runTest {
        sources.profiles.clear()
        sources.profiles += Result.success(mediaProfile(background = background(MEDIA_TWO)))
        sources.profiles += Result.success(mediaProfile(background = null))
        val model = model()
        model.toRemove()
        assertEquals(BackgroundStep.REMOVE, model.state.value.step)
        model.remove()
        runCurrent()
        assertEquals(null, sources.binds.single().second)
        assertEquals(ProfileNotice.BACKGROUND_REMOVED, model.state.value.done)
        assertTrue("no upload for a removal", sources.uploads.isEmpty())
    }

    @Test
    fun aRetriedRemovalKeepsItsSaveId() = runTest {
        sources.profiles.clear()
        sources.profiles += Result.success(mediaProfile(background = background(MEDIA_TWO)))
        sources.bindResults.clear()
        sources.bindResults += Result.failure(CoverRequestException(CoverSaveFailure.Network))
        sources.bindResults += Result.success(Unit)
        val model = model()
        model.toRemove()
        model.remove()
        runCurrent()
        assertEquals(BackgroundError.Failure(CoverFailureMessage.BIND_UNCERTAIN), model.state.value.error)
        model.remove()
        runCurrent()
        assertEquals(sources.binds[0], sources.binds[1])
    }

    @Test
    fun leavingTheCropStepAfterAnUncertainBindChecksOnceAndBackStepsFirst() = runTest {
        sources.bindResults.clear()
        sources.bindResults += Result.failure(httpFailure(503))
        val model = cropping()
        model.save()
        runCurrent()
        assertTrue("Back returns to the overview", model.back())
        assertEquals(BackgroundStep.OVERVIEW, model.state.value.step)
        assertEquals(listOf(MEDIA_OWNER_ID to null), sources.uncertainChecks.toList())
        assertFalse("Back from the overview closes", model.back())
    }

    @Test
    fun backDoesNothingWhileASaveRuns() = runTest {
        sources.uploadGate = CompletableDeferred()
        val model = cropping()
        model.save()
        runCurrent()
        assertTrue(model.back())
        assertEquals(BackgroundStep.CROP, model.state.value.step)
    }
}
