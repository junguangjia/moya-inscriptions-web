package com.artvenn.app.settings

import com.artvenn.app.catalog.modelScope
import com.artvenn.app.data.CommandFailure
import com.artvenn.app.data.CommandMessage
import com.artvenn.app.data.ProfileNotice
import com.artvenn.app.profile.FakeProfileMediaSources
import com.artvenn.app.profile.mediaProfile
import com.artvenn.reading.social.ProfileStudioFields
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 编辑资料's model (A2b B30) with profile-editor.tsx as the oracle. */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileEditorViewModelTest {
    private val sources = FakeProfileMediaSources()
    private val refreshed = AtomicInteger()

    private fun TestScope.model() = ProfileEditorViewModel(sources, modelScope(), onSaved = { refreshed.incrementAndGet() })

    @Test
    fun aSaveTrimsWritesTheStudioPairAndStaysOpen() = runTest {
        val model = model()
        model.open(mediaProfile(studioName = "听雨斋", studioNameSuffix = "斋"))
        assertEquals("听雨", model.state.value.draft?.studioName)
        model.name("  乙  ")
        model.bio(" 新的简介 ")
        model.studio("观澜", "堂")
        assertTrue(model.state.value.dirty)
        model.save()
        assertTrue(model.state.value.busy)
        runCurrent()
        assertEquals(listOf(Triple("乙", "新的简介", ProfileStudioFields("观澜堂", "堂"))), sources.profileSaves.toList())
        val state = model.state.value
        assertFalse(state.busy)
        assertFalse("已保存", state.dirty)
        assertEquals("乙", state.draft?.name)
        assertEquals(listOf(ProfileNotice.PROFILE_SAVED), sources.notices.toList())
        assertEquals(1, sources.changes.get())
        assertEquals(1, refreshed.get())
    }

    @Test
    fun anEmptyNameClearsTheStudioName() = runTest {
        val model = model()
        model.open(mediaProfile(studioName = "听雨斋", studioNameSuffix = "斋"))
        model.studio("", "斋")
        model.save()
        runCurrent()
        assertEquals(ProfileStudioFields("", ""), sources.profileSaves.single().third)
    }

    @Test
    fun anInvalidPairSendsNothing() = runTest {
        val model = model()
        model.open(mediaProfile())
        model.studio("听雨", "")
        model.save()
        runCurrent()
        assertTrue(sources.profileSaves.isEmpty())
        assertEquals(ProfileEditorError.StudioInvalid, model.state.value.error)
        assertTrue(model.state.value.studioInvalid)
        model.studio("听雨", "斋")
        assertNull("a change clears the error", model.state.value.error)
    }

    @Test
    fun anUntouchedLegacyNameIsOmittedAndOpeningTheFieldDoesNotTouchIt() = runTest {
        val model = model()
        model.open(mediaProfile(studioName = "老斋名", studioNameSuffix = null))
        val draft = model.state.value.draft!!
        assertFalse(draft.editingStudio)
        assertTrue(draft.showsClearStudio)
        model.openStudio()
        assertTrue(model.state.value.draft!!.showsLegacyNotice)
        model.bio("改")
        model.save()
        runCurrent()
        assertNull(sources.profileSaves.single().third)
    }

    @Test
    fun aFailureKeepsTheInputsAndShowsTheTransportMessage() = runTest {
        val model = model()
        model.open(mediaProfile())
        model.name("乙")
        sources.saveFailure = CommandFailure(CommandMessage.CONFLICT, 409, "nickname changed")
        model.save()
        runCurrent()
        val state = model.state.value
        assertEquals(ProfileEditorError.Failed(sources.saveFailure!!), state.error)
        assertEquals("乙", state.draft?.name)
        assertTrue(state.dirty)
        assertTrue(sources.notices.isEmpty())
    }

    @Test
    fun theDraftSurvivesAReopenForTheSameAccountAndCloseDropsIt() = runTest {
        val model = model()
        val profile = mediaProfile()
        model.open(profile)
        model.name("乙")
        model.open(profile)
        assertEquals("乙", model.state.value.draft?.name)
        model.close()
        assertNull(model.state.value.draft)
        model.open(profile)
        assertEquals("主人甲", model.state.value.draft?.name)
    }

    @Test
    fun aSaveAnsweredAfterThePageWasLeftStillRefreshesAndSaysSaved() = runTest {
        val page = modelScope()
        val app = modelScope()
        val model = ProfileEditorViewModel(sources, page, onSaved = { refreshed.incrementAndGet() }, detached = app)
        model.open(mediaProfile())
        model.name("乙")
        val gate = CompletableDeferred<Unit>()
        sources.saveGate = gate
        model.save()
        runCurrent()
        assertEquals(1, sources.profileSaves.size)
        // The reader leaves the page, then Settings closes (its scope ends) before the answer.
        model.close()
        page.cancel()
        gate.complete(Unit)
        runCurrent()
        assertEquals("the own profile is dropped and the revision bumped", 1, sources.changes.get())
        assertEquals(1, refreshed.get())
        assertEquals(listOf(ProfileNotice.PROFILE_SAVED), sources.notices.toList())
        assertNull("the closed page keeps no draft", model.state.value.draft)
        assertFalse(model.state.value.busy)
    }
}
