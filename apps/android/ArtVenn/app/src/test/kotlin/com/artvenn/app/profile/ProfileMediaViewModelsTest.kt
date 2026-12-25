package com.artvenn.app.profile

import com.artvenn.app.catalog.modelScope
import com.artvenn.app.media.AvatarExportException
import com.artvenn.app.media.AvatarExportFailure
import com.artvenn.app.shell.Destination
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellState
import com.artvenn.app.shell.ShellStateCodec
import com.artvenn.app.signin.RegistrationAvatarStatus
import com.artvenn.app.signin.RegistrationAvatarViewModel
import com.artvenn.reading.account.IdentityStatus
import com.artvenn.reading.media.AvatarSaveIntent
import com.artvenn.reading.media.AvatarSaveMessage
import com.artvenn.reading.media.AvatarSaveRefusal
import com.artvenn.reading.media.AvatarSaveStart
import com.artvenn.reading.media.AvatarSaveStatus
import com.artvenn.reading.media.AvatarSourceMessage
import com.artvenn.reading.media.CoverErrorCode
import com.artvenn.reading.media.CropArea
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The avatar editor's and the registration step's models, and the editors' places in the shell (B06, B31, B32). */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileMediaViewModelsTest {
    private val sources = FakeProfileMediaSources()
    private val area = CropArea(12.5, 0.0, 75.0, 100.0)

    private fun TestScope.editor(photo: String? = "content://photos/1") =
        AvatarEditorViewModel(sources, photo, modelScope()).also { runCurrent() }

    @Test
    fun theEditorDecodesThePickedPhotoAndSaveRecordsTheIntentThenCloses() = runTest {
        sources.avatarStart = AvatarSaveStart.Started(
            AvatarSaveIntent(MEDIA_OWNER_ID, "u", "s"),
            AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.PENDING, failed = false),
        )
        val model = editor()
        assertTrue(model.state.value.photo != null)
        assertFalse("not before the cropper reports an area", model.state.value.canSave)
        model.area(area)
        assertTrue(model.state.value.canSave)
        model.save()
        assertTrue(model.state.value.busy)
        runCurrent()
        assertEquals(listOf(area), sources.photos.avatarExports.toList())
        assertSame(SYNTHETIC_EXPORT_PNG, sources.avatarStarts.single())
        assertTrue(model.state.value.closed)
    }

    @Test
    fun aRefusedSaveStaysOpenWithItsCopy() = runTest {
        sources.avatarStart = AvatarSaveStart.Refused(AvatarSaveRefusal.ALREADY_SAVING)
        val model = editor()
        model.area(area)
        model.save()
        runCurrent()
        assertFalse(model.state.value.closed)
        assertFalse(model.state.value.busy)
        assertEquals(AvatarEditorError.Refused(AvatarSaveRefusal.ALREADY_SAVING), model.state.value.error)
        sources.photos.avatarFailure = AvatarExportException(AvatarExportFailure.UNSUPPORTED)
        model.save()
        runCurrent()
        assertEquals(AvatarEditorError.Export(AvatarExportFailure.UNSUPPORTED), model.state.value.error)
    }

    @Test
    fun saveWaitsForTheAccount() = runTest {
        sources.identity.value = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CHECKING)
        val model = editor()
        model.area(area)
        model.save()
        runCurrent()
        assertTrue(sources.avatarStarts.isEmpty())
        sources.identity.value = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.UNAVAILABLE)
        runCurrent()
        assertTrue(model.state.value.sessionError)
        model.reconfirm()
        runCurrent()
        assertEquals(1, sources.checks.get())
    }

    @Test
    fun aRefusedPhotoUsesTheAvatarCopyAndKeepsTheCurrentPhoto() = runTest {
        val model = editor()
        val first = model.state.value.photo
        sources.photos.readFailure = refusedPhoto(CoverErrorCode.EXPORT)
        model.choose("content://photos/2")
        runCurrent()
        assertEquals(AvatarEditorError.Source(AvatarSourceMessage.DECODE), model.state.value.error)
        assertSame(first, model.state.value.photo)
        sources.photos.readFailure = IllegalStateException("io")
        model.choose("content://photos/3")
        runCurrent()
        assertEquals(AvatarEditorError.Unreadable, model.state.value.error)
    }

    @Test
    fun aNewPhotoReleasesTheOldOneAndRestartsTheFrame() = runTest {
        val model = editor()
        val first = model.state.value.photo as FakePhoto
        model.frame(model.state.value.frame.zoomedTo(2.0))
        model.choose("content://photos/2")
        runCurrent()
        assertTrue(first.released)
        assertTrue(model.state.value.frame.isPristine)
        assertNull(model.state.value.area)
    }

    @Test
    fun withoutAPhotoTheEditorAsksToChooseOne() = runTest {
        val model = editor(photo = null)
        assertNull(model.state.value.photo)
        assertFalse(model.state.value.chosen)
        assertTrue(sources.photos.reads.isEmpty())
    }

    @Test
    fun backIsHeldWhileTheExportRunsAndAClearedEditorKeepsThePhotoUntilItEnds() = runTest {
        sources.avatarStart = AvatarSaveStart.Started(
            AvatarSaveIntent(MEDIA_OWNER_ID, "u", "s"),
            AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.PENDING, failed = false),
        )
        val gate = CompletableDeferred<Unit>()
        sources.photos.avatarGate = gate
        val store = ViewModelStore()
        val scope = modelScope()
        val factory = viewModelFactory { initializer { AvatarEditorViewModel(sources, "content://photos/1", scope) } }
        val model = ViewModelProvider.create(store, factory)[AvatarEditorViewModel::class]
        runCurrent()
        assertTrue("Back leaves an idle editor", model.canLeave())
        val photo = model.state.value.photo as FakePhoto
        model.area(area)
        model.save()
        runCurrent()
        assertEquals(1, sources.photos.avatarExports.size)
        assertFalse("Back is held while the export runs", model.canLeave())
        // The editor is cleared anyway (a session reset): the pixels stay until the export ends.
        store.clear()
        assertFalse(photo.released)
        gate.complete(Unit)
        runCurrent()
        assertEquals("the save was not lost", 1, sources.avatarStarts.size)
        assertTrue("released once the export finished", photo.released)
    }

    // The registration step (B06).

    @Test
    fun theRegistrationStepReadsTheProfileOnceConfirmedAndAgainAfterTheSave() = runTest {
        sources.identity.value = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CHECKING)
        val model = RegistrationAvatarViewModel(sources, MEDIA_OWNER_ID, modelScope())
        runCurrent()
        assertEquals(RegistrationAvatarStatus.CHECKING, model.state.value.status)
        assertEquals(0, sources.profileReads.get())
        sources.identity.value = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CONFIRMED)
        runCurrent()
        assertEquals(RegistrationAvatarStatus.READY, model.state.value.status)
        assertTrue(model.state.value.owned)
        sources.avatarStatus.value = AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.PENDING, failed = false)
        runCurrent()
        assertEquals(AvatarSaveMessage.PENDING, model.state.value.saving?.message)
        sources.avatarStatus.value = null
        sources.avatarSaved.tryEmit(MEDIA_OWNER_ID)
        runCurrent()
        assertEquals(2, sources.profileReads.get())
        assertNull(model.state.value.saving)
    }

    @Test
    fun aFailedRegistrationReadOffersRetryAndAnotherAccountIsNotOwned() = runTest {
        sources.profiles.clear()
        sources.profiles += Result.failure(IllegalStateException("offline"))
        sources.profiles += Result.success(mediaProfile())
        val model = RegistrationAvatarViewModel(sources, MEDIA_OWNER_ID, modelScope())
        runCurrent()
        assertEquals(RegistrationAvatarStatus.FAILED, model.state.value.status)
        model.retry()
        runCurrent()
        assertEquals(RegistrationAvatarStatus.READY, model.state.value.status)
        sources.identity.value = mediaIdentity(MEDIA_OTHER_ID, IdentityStatus.CONFIRMED)
        runCurrent()
        assertEquals(RegistrationAvatarStatus.OTHER_ACCOUNT, model.state.value.status)
        assertFalse(model.state.value.owned)
        // Another account's save line is not this step's.
        sources.avatarStatus.value = AvatarSaveStatus(MEDIA_OTHER_ID, AvatarSaveMessage.PENDING, failed = false)
        runCurrent()
        assertNull(model.state.value.saving)
    }

    @Test
    fun aSameAccountRecheckKeepsTheEntryAndAnotherAccountDropsTheProfile() = runTest {
        val model = RegistrationAvatarViewModel(sources, MEDIA_OWNER_ID, modelScope())
        runCurrent()
        assertTrue(model.state.value.owned)
        assertTrue(model.state.value.canChoose)
        // A pending save disables the entry; a failed one enables it again (AvatarEntry).
        sources.avatarStatus.value = AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.PENDING, failed = false)
        runCurrent()
        assertTrue(model.state.value.owned)
        assertFalse(model.state.value.canChoose)
        sources.avatarStatus.value = AvatarSaveStatus(MEDIA_OWNER_ID, AvatarSaveMessage.NOT_ACCEPTED, failed = true)
        runCurrent()
        assertTrue(model.state.value.canChoose)
        sources.avatarStatus.value = null
        // A focus re-check of the same account is not an account change.
        sources.identity.value = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CHECKING, revision = 2)
        runCurrent()
        assertEquals(RegistrationAvatarStatus.CHECKING, model.state.value.status)
        assertTrue("the entry stays during the re-check", model.state.value.owned)
        sources.identity.value = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.UNAVAILABLE, revision = 2)
        runCurrent()
        assertTrue("and while the check is unanswered", model.state.value.owned)
        assertEquals(1, sources.profileReads.get())
        // Another account hides it and drops the profile; returning reads it again.
        sources.identity.value = mediaIdentity(MEDIA_OTHER_ID, IdentityStatus.CHECKING, revision = 3)
        runCurrent()
        assertFalse(model.state.value.owned)
        assertNull(model.state.value.profile)
        sources.identity.value = mediaIdentity(MEDIA_OWNER_ID, IdentityStatus.CONFIRMED, revision = 4)
        runCurrent()
        assertEquals(2, sources.profileReads.get())
        assertTrue(model.state.value.owned)
    }

    // The shell.

    @Test
    fun theAvatarEditorOpensOverThe用户PageOrTheSignInLayerOnly() {
        val user = ShellState(destination = Destination.USER)
        val opened = ShellReducer.reduce(user, ShellAction.OpenAvatarEditor("content://photos/1"))
        assertEquals(listOf<ShellLayer>(ShellLayer.AvatarEditor("content://photos/1")), opened.layers)
        val signIn = ShellState(destination = Destination.HOME, layers = listOf(ShellLayer.SignIn()))
        assertEquals(2, ShellReducer.reduce(signIn, ShellAction.OpenAvatarEditor("content://photos/1")).layers.size)
        val home = ShellState(destination = Destination.HOME)
        assertSame(home, ShellReducer.reduce(home, ShellAction.OpenAvatarEditor("content://photos/1")))
        val settings = ShellState(destination = Destination.USER, layers = listOf(ShellLayer.Settings()))
        assertSame(settings, ShellReducer.reduce(settings, ShellAction.OpenAvatarEditor("content://photos/1")))
        assertSame(settings, ShellReducer.reduce(settings, ShellAction.OpenBackgroundEditor))
        assertSame(home, ShellReducer.reduce(home, ShellAction.OpenBackgroundEditor))
        assertTrue(ShellReducer.reduce(opened, ShellAction.Back).layers.isEmpty())
    }

    @Test
    fun bothEditorsOpenOverAProfileLayerWithoutItsPeopleListOpen() {
        val profile = ShellLayer.Profile(MEDIA_OWNER_ID)
        val over = ShellState(destination = Destination.HOME, layers = listOf(profile))
        val avatar = ShellReducer.reduce(over, ShellAction.OpenAvatarEditor("content://photos/1"))
        assertEquals(listOf(profile, ShellLayer.AvatarEditor("content://photos/1")), avatar.layers)
        assertEquals(listOf<ShellLayer>(profile), ShellReducer.reduce(avatar, ShellAction.Back).layers)
        val background = ShellReducer.reduce(over, ShellAction.OpenBackgroundEditor)
        assertEquals(listOf(profile, ShellLayer.BackgroundEditor), background.layers)
        assertEquals(listOf<ShellLayer>(profile), ShellReducer.reduce(background, ShellAction.Back).layers)
        // Not under the people list, and not over a Detail above the profile.
        val people = ShellState(destination = Destination.USER, layers = listOf(ShellLayer.Profile(MEDIA_OWNER_ID, com.artvenn.app.shell.ProfilePeople.FOLLOWERS)))
        assertSame(people, ShellReducer.reduce(people, ShellAction.OpenAvatarEditor("content://photos/1")))
        assertSame(people, ShellReducer.reduce(people, ShellAction.OpenBackgroundEditor))
        val detail = ShellState(destination = Destination.USER, layers = listOf(profile, ShellLayer.WorkDetail("work-" + "c".repeat(32))))
        assertSame(detail, ShellReducer.reduce(detail, ShellAction.OpenAvatarEditor("content://photos/1")))
        assertSame(detail, ShellReducer.reduce(detail, ShellAction.OpenBackgroundEditor))
    }

    @Test
    fun thePickedPhotoIsNeverWrittenToSavedState() {
        val state = ShellState(destination = Destination.USER, layers = listOf(ShellLayer.AvatarEditor("content://photos/private-1")))
        val saved = ShellStateCodec.encode(state)
        assertFalse(saved.contains("content://"))
        val restored = ShellStateCodec.decode(saved)
        assertEquals(listOf<ShellLayer>(ShellLayer.AvatarEditor(null)), restored.layers)
        val background = ShellState(destination = Destination.USER, layers = listOf(ShellLayer.BackgroundEditor))
        assertEquals(background, ShellStateCodec.decode(ShellStateCodec.encode(background)))
    }
}
