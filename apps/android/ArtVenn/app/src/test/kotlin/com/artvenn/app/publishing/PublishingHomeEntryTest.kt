package com.artvenn.app.publishing

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.artvenn.app.R
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.PublishingLimits
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class PublishingHomeEntryTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val actor = PublishingActor("user-" + "a".repeat(32), 1)
    private val identity = MutableStateFlow(IdentityState(actor.id, null, IdentityStatus.CONFIRMED, actor.revision, 1))
    private val recovery = CompletableDeferred<PublishingJournal?>()
    private var access = CompletableDeferred<PublishingLimits>()
    private val writes = mutableListOf<PublishingJournal?>()
    private val limits = PublishingLimits(50, 5000, 1000, 200, 10_000)
    private val actions = mutableListOf<String>()

    @After fun close() = scope.cancel()

    private fun sources(): PublishingSources {
        val unused = Proxy.newProxyInstance(
            PublishingSources::class.java.classLoader, arrayOf(PublishingSources::class.java),
        ) { _, method, _ -> error("Unexpected publishing call ${method.name}") } as PublishingSources
        return object : PublishingSources by unused {
            override val identity = this@PublishingHomeEntryTest.identity
            override val photos = PlatformPublishingPhotoStore(rule.activity, Dispatchers.IO)
            override val temporaryPhotos = PlatformPublishingPhotoStore(rule.activity, Dispatchers.IO, temporary = true)
            override val recovery = object : PublishingRecovery {
                override suspend fun read(account: String) = this@PublishingHomeEntryTest.recovery.await()
                override suspend fun write(account: String, state: PublishingJournal?) { writes += state }
            }
            override suspend fun limits(actor: PublishingActor) = access.await()
        }
    }

    private fun render() {
        val model = PublishingModel(sources(), scope)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                val state by model.state.collectAsState()
                PublishingStartScreen(
                    state, model, PublishingCamera(true, false, false, false) { actions += "camera" },
                    onBack = {}, onSelectPhotos = { actions += "picker" }, onPastePhotos = {},
                    originalQuality = false, onOriginalQualityChange = {}, onWork = {}, openingHome = state.openingHome(),
                )
            }
        }
    }

    @Test fun photosStayInPlaceAndAnEarlyTapRunsOnceOnlyAfterLimits() {
        render()
        val tile = rule.onNodeWithContentDescription("选择照片")
        val bounds = tile.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        rule.onNodeWithContentDescription("拍照").assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.publishing_working)).assertDoesNotExist()
        tile.performClick()
        rule.runOnIdle { recovery.complete(null) }
        assertEquals(bounds, tile.assertIsNotEnabled().fetchSemanticsNode().boundsInRoot)
        rule.onNodeWithText(rule.activity.getString(R.string.space_draft_local)).assertDoesNotExist()
        assertTrue(actions.isEmpty())
        rule.runOnIdle { access.complete(limits) }
        assertEquals(bounds, tile.fetchSemanticsNode().boundsInRoot)
        rule.runOnIdle { assertEquals(listOf("picker"), actions) }
    }

    @Test fun recoveringEvenATextDraftCancelsAnEarlyCameraTap() {
        render()
        rule.onNodeWithContentDescription("拍照").performClick()
        rule.runOnIdle { recovery.complete(PublishingJournal(emptyPublishingContent().copy(title = "保留草稿"))) }
        rule.runOnIdle { access.complete(limits) }
        rule.onNodeWithText("继续编辑").assertIsDisplayed()
        assertTrue(actions.isEmpty())
    }

    @Test fun failureKeepsOfflineWritingAndRetryWithoutOpeningThePicker() {
        render()
        rule.onNodeWithContentDescription("选择照片").performClick()
        rule.runOnIdle { recovery.complete(null) }
        rule.runOnIdle { access.completeExceptionally(IllegalStateException()) }
        rule.onNodeWithText(rule.activity.getString(R.string.publishing_web_write_first)).assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.retry)).assertIsDisplayed()
        assertTrue(actions.isEmpty())
    }

    @Test fun foregroundChecksCannotAttachResultsToAnotherActorOrJournal() {
        val home = ShellLayer.Publishing()
        val view = PublishingViewState(actor = actor, limits = limits)
        assertTrue(view.canReceivePhotos(actor))
        assertFalse(view.canReceivePhotos(actor.copy(revision = actor.revision + 1)))
        assertFalse(view.copy(limits = null, checkingLimits = true).canReceivePhotos(actor))
        assertFalse(view.copy(queued = true).canReceivePhotos(actor))
        assertFalse(view.copy(uploading = true).canReceivePhotos(actor))
        assertNotEquals(view.pickerTarget(home), view.copy(temporary = true).pickerTarget(home))
        assertNotEquals(view.pickerTarget(home), view.copy(journal = PublishingJournal(emptyPublishingContent())).pickerTarget(home))
    }

    @Test fun pickerReturnKeepsAnUnsavedBlankEditorAndIsConsumedOnlyOnceAcrossCollectors() = runTest {
        recovery.complete(null)
        access.complete(limits)
        val model = PublishingModel(sources(), backgroundScope)
        runCurrent()
        model.edit()
        val home = ShellLayer.Publishing()
        val target = model.state.value.pickerTarget(home)
        identity.value = identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        runCurrent()
        assertNull(model.state.value.actor)
        assertNull(model.state.value.journal)
        val photos = listOf(Uri.parse("content://example.test/selected"))
        model.receivePickerResult("${actor.id}:${actor.revision}", target, original = true, reselecting = false, images = photos)
        val delivered = requireNotNull(model.pickerResult.value)
        access = CompletableDeferred()
        identity.value = identity.value.copy(status = IdentityStatus.CONFIRMED)
        runCurrent()
        assertFalse(model.state.value.canReceivePhotos(actor))
        access.complete(limits)
        runCurrent()
        assertEquals(PublishingScreen.EDIT, model.state.value.screen)
        assertEquals(target, model.state.value.pickerTarget(home))
        assertTrue(model.state.value.canReceivePhotos(actor))
        val received = requireNotNull(model.pickerResult.value)
        assertTrue(received.original)
        assertEquals(photos, received.images)
        assertTrue(model.takePickerResult(received))
        assertFalse(model.takePickerResult(delivered))
        assertNull(model.pickerResult.value)
    }

    @Test fun previewKeepsTemporaryInputAcrossACheckButNeverPersistsIt() = runTest {
        recovery.complete(null)
        access.complete(limits)
        val model = PublishingModel(sources(), backgroundScope)
        runCurrent()
        model.edit(temporary = true)
        model.changeBody(actor, "临时预览", emptyList())
        model.preview()
        assertEquals(PublishingScreen.PREVIEW, model.state.value.screen)
        identity.value = identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        runCurrent()
        assertNull(model.state.value.journal)
        identity.value = identity.value.copy(status = IdentityStatus.CONFIRMED)
        runCurrent()
        assertEquals("临时预览", model.state.value.journal?.content?.body)
        assertTrue(model.state.value.temporary)
        assertEquals(PublishingScreen.PREVIEW, model.state.value.screen)
        advanceTimeBy(500)
        assertTrue(writes.isEmpty())
        identity.value = identity.value.copy(revision = actor.revision + 1, sequence = 3)
        runCurrent()
        assertNull(model.state.value.journal)
        assertFalse(model.state.value.temporary)
    }

    @Test fun previewResumesAnUnwrittenEditForTheSameLogin() = runTest {
        recovery.complete(null)
        access.complete(limits)
        val model = PublishingModel(sources(), backgroundScope)
        runCurrent()
        model.edit()
        model.changeBody(actor, "最后一笔", emptyList())
        model.preview()
        identity.value = identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        runCurrent()
        assertNull(model.state.value.journal)
        identity.value = identity.value.copy(status = IdentityStatus.CONFIRMED)
        runCurrent()
        advanceTimeBy(500)
        assertEquals("最后一笔", model.state.value.journal?.content?.body)
        assertEquals("最后一笔", writes.single()?.content?.body)
    }

    @Test fun anotherTimelineCannotBeBypassedBySelectingPhotosOrOpeningCamera() {
        val previous = PublishingJournal(emptyPublishingContent("first").copy(title = "原稿"), dirty = true)
        recovery.complete(previous)
        access.complete(limits)
        val model = PublishingModel(sources(), scope, timelineEntryId = "second")
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                val state by model.state.collectAsState()
                PublishingStartScreen(
                    state, model, PublishingCamera(true, false, false, false) { actions += "camera" },
                    onBack = {}, onSelectPhotos = { actions += "picker" }, onPastePhotos = { actions += "paste" },
                    originalQuality = false, onOriginalQualityChange = {}, onWork = {}, requestedTimeline = "second",
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("选择照片").assertIsNotEnabled()
        rule.onNodeWithContentDescription("拍照").assertIsNotEnabled()
        rule.onNodeWithContentDescription("更多操作").performClick()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.publishing_paste_photos)).assertIsNotEnabled()
        assertTrue(actions.isEmpty())
        assertTrue(writes.isEmpty())
    }

    @Test fun anEmptyTopicDraftUsesTheTimelineEntryLayoutWhenReopenedThere() {
        recovery.complete(PublishingJournal(emptyPublishingContent(), threadId = "thread-" + "a".repeat(32)))
        access.complete(limits)
        val model = PublishingModel(sources(), scope, timelineEntryId = "second")
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                val state by model.state.collectAsState()
                PublishingStartScreen(
                    state, model, PublishingCamera(true, false, false, false) {},
                    onBack = {}, onSelectPhotos = {}, onPastePhotos = {},
                    originalQuality = false, onOriginalQualityChange = {}, onWork = {}, requestedTimeline = "second",
                )
            }
        }
        rule.onNodeWithContentDescription("更多操作").performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.publishing_web_select_caption, 3)).assertDoesNotExist()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.publishing_web_timeline_tile)).assertExists()
        assertTrue(writes.isEmpty())
    }

    @Test fun typingImmediatelyBeforeACameraRecheckSurvivesAndResumesDebouncedPersistence() = runTest {
        recovery.complete(null)
        access.complete(limits)
        val model = PublishingModel(sources(), backgroundScope)
        runCurrent()
        model.edit()
        model.changeBody(actor, "刚写好的正文", emptyList())
        identity.value = identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        runCurrent()
        assertNull(model.state.value.journal)
        advanceTimeBy(500)
        assertTrue(writes.isEmpty())
        identity.value = identity.value.copy(status = IdentityStatus.CONFIRMED)
        runCurrent()
        assertEquals("刚写好的正文", model.state.value.journal?.content?.body)
        advanceTimeBy(500)
        assertEquals("刚写好的正文", writes.single()?.content?.body)
    }

    @Test fun temporaryDraftAndPickerResultCannotCrossAChangedLoginRevision() = runTest {
        recovery.complete(null)
        access.complete(limits)
        val model = PublishingModel(sources(), backgroundScope)
        runCurrent()
        model.edit(temporary = true)
        model.change(actor) { it.copy(title = "临时作品") }
        identity.value = identity.value.copy(status = IdentityStatus.CHECKING, sequence = 2)
        runCurrent()
        assertNull(model.state.value.journal)
        identity.value = identity.value.copy(status = IdentityStatus.CONFIRMED)
        runCurrent()
        assertTrue(model.state.value.temporary)
        assertEquals("临时作品", model.state.value.journal?.content?.title)
        val target = model.state.value.pickerTarget(ShellLayer.Publishing())
        identity.value = identity.value.copy(status = IdentityStatus.CHECKING, sequence = 3)
        runCurrent()
        val photos = listOf(Uri.parse("content://example.test/private"))
        model.receivePickerResult("${actor.id}:${actor.revision}", target, false, false, photos)
        assertTrue(model.pickerResult.value != null)
        identity.value = identity.value.copy(status = IdentityStatus.CONFIRMED, revision = actor.revision + 1)
        runCurrent()
        assertNull(model.pickerResult.value)
        assertNull(model.state.value.journal)
        assertFalse(model.state.value.temporary)
        model.receivePickerResult("${actor.id}:${actor.revision}", target, false, false, photos)
        assertNull(model.pickerResult.value)
        assertTrue(writes.isEmpty())
    }
}
