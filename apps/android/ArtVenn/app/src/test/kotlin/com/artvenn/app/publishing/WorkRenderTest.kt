package com.artvenn.app.publishing

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.PublishingEdit
import com.artvenn.model.PublishingLimits
import com.artvenn.model.StandardStillOutcome
import com.artvenn.model.StandardStillType
import com.artvenn.model.WorkAuthorship
import com.artvenn.model.WorkAuthorshipKind
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import java.io.File
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkRenderTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val account = "user-" + "2".repeat(32)

    @Test fun previewPagesThroughPhotosAndReturnsToTheSameDraft() =
        render("-preview") { model, initial, _ ->
            rule.onNodeWithContentDescription(rule.activity.getString(R.string.publishing_web_next)).performClick()
            rule.onNodeWithTag("publishing-description").assertIsDisplayed()
            val before = rule.runOnIdle { model.state.value.journal }
            rule.onNodeWithContentDescription("预览").performClick()
            rule.onNodeWithTag("publishing-preview").assertIsDisplayed()
            rule.onNodeWithText("1 / 3").assertIsDisplayed()
            rule.onNodeWithText("江上晚照").assertExists()
            rule.onNodeWithTag("publishing-preview").performTouchInput {
                swipeLeft(startX = width * .8f, endX = width * .2f)
            }
            rule.onNodeWithText("2 / 3").assertIsDisplayed()
            rule.runOnIdle { model.back { error("Preview must return to the draft") } }
            rule.onNodeWithTag("publishing-description").assertIsDisplayed()
            rule.runOnIdle {
                assertEquals(before, model.state.value.journal)
                assertEquals(initial, model.state.value.journal?.album?.map { it.key })
            }
        }

    @Test fun portrait() = render("")
    @Test @Config(qualifiers = "w568dp-h320dp-land-xhdpi") fun landscape() = render("-landscape")
    @Test @Config(qualifiers = "w320dp-h568dp-xhdpi") fun compact() = render("-compact")

    private val rail get() = rule.onNodeWithTag("publishing-album")
    private fun slot(index: Int) = rule.onNodeWithTag("publishing-album-slot-$index")
    private fun place(index: Int) = rule.onNodeWithTag("publishing-album-place-$index", useUnmergedTree = true)
    private fun centerOf(index: Int) =
        slot(index).fetchSemanticsNode().boundsInRoot.center - rail.fetchSemanticsNode().boundsInRoot.topLeft

    private fun stage(number: Int, count: Int) {
        rule.onNodeWithText(rule.activity.getString(R.string.publishing_web_media_count, number, count)).assertIsDisplayed()
    }

    private fun frames(millis: Long) {
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeBy(millis)
    }

    // Target the non-moving viewport throughout. A long drag can recycle its starting slot.
    private fun lift(index: Int) {
        val at = centerOf(index)
        rule.mainClock.autoAdvance = false
        rail.performTouchInput { down(at) }
        frames(160)
        place(index).assertDoesNotExist()
        frames(640)
        place(index).assertTextEquals((index + 1).toString())
    }

    private fun release(cancelled: Boolean = false) {
        rail.performTouchInput { if (cancelled) cancel() else up() }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
    }

    @Test fun draggingRightPreviewsTheNewFirstThenCommitsOnceWithoutChangingTheStage() =
        render("-drop") { model, initial, writes ->
            val first = centerOf(0)
            val second = centerOf(1)
            assertTrue(first.x > second.x)
            lift(1)
            rail.performTouchInput { moveTo(first) }
            frames(320)
            place(0).assertTextEquals("2")
            place(1).assertTextEquals("1")
            assertTrue(centerOf(0).x < (first.x + second.x) / 2f)
            stage(1, 3)
            assertEquals(initial, model.state.value.journal?.album?.map { it.key })
            assertTrue(writes.isEmpty())

            release()
            val expected = listOf(initial[1], initial[0], initial[2])
            assertEquals(listOf(expected), writes)
            assertEquals(expected, model.state.value.journal?.album?.map { it.key })
            assertEquals(initial[1], model.state.value.journal?.albumCoverKey)
            stage(2, 3)
            slot(1).assertIsSelected()
            place(1).assertDoesNotExist()
        }

    @Test fun cancellingAcrossASlotOrLiftingWithoutMovementNeverSortsOrTaps() =
        render("-cancel") { model, initial, writes ->
            val third = centerOf(2)
            lift(1)
            rail.performTouchInput { moveTo(third) }
            frames(260)
            place(1).assertTextEquals("3")
            place(2).assertTextEquals("2")
            release(cancelled = true)
            place(1).assertDoesNotExist()
            stage(1, 3)
            lift(1)
            release()
            stage(1, 3)
            assertEquals(initial, model.state.value.journal?.album?.map { it.key })
            assertTrue(writes.isEmpty())

            rail.performTouchInput { click(third) }
            stage(3, 3)
            assertTrue(writes.isEmpty())
        }

    @Test fun quickSwipeScrollsTheLongRailWithoutSortingOrOpeningAPhoto() =
        render("-swipe", count = 12) { model, initial, writes ->
            slot(0).assertIsDisplayed()
            rail.performTouchInput { swipeRight(startX = width * .14f, endX = width * .90f, durationMillis = 144) }
            rule.waitForIdle()
            slot(0).assertIsNotDisplayed()
            stage(1, 12)
            assertEquals(initial, model.state.value.journal?.album?.map { it.key })
            assertTrue(writes.isEmpty())
        }

    @Test fun secondPointerCancelsALiftWithoutSelectingOrWriting() =
        render("-two", count = 3) { model, initial, writes ->
            val other = centerOf(0)
            lift(2)
            rail.performTouchInput { down(1, other); up(1); up(0) }
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
            place(2).assertDoesNotExist()
            stage(1, 3)
            assertEquals(initial, model.state.value.journal?.album?.map { it.key })
            assertTrue(writes.isEmpty())
        }

    @Test fun screenReaderCanReorderTheLastPhotoWithoutAnyExtraButtons() =
        render("-assist", count = 12) { _, initial, writes ->
            rail.performTouchInput { swipeRight(startX = width * .1f, endX = width * .95f, durationMillis = 120) }
            rule.waitForIdle()
            slot(11).assertIsDisplayed().performClick()
            stage(12, 12)
            val actions = slot(11).fetchSemanticsNode().config[SemanticsActions.CustomActions]
            assertEquals(listOf("前移一张", "设为首图"), actions.map { it.label })
            rule.runOnIdle { assertTrue(actions.last().action()) }
            rule.waitForIdle()
            slot(0).assertIsDisplayed().assertIsSelected()
            assertEquals(initial.last(), writes.single().first())
            stage(1, 12)
        }

    @Test fun pressingAnEdgePhotoWithoutDraggingCannotScrollOrChangeItsPlace() =
        render("-edge-still", count = 12) { model, initial, writes ->
            val before = centerOf(0)
            lift(4)
            frames(1_200)
            place(4).assertTextEquals("5")
            release()
            assertEquals(before, centerOf(0))
            assertEquals(initial, model.state.value.journal?.album?.map { it.key })
            assertTrue(writes.isEmpty())
        }

    @Test fun holdingAtLeftEdgeMovesPastTheVisibleSlotsWithoutMorePointerEvents() =
        render("-edge", count = 12) { model, initial, writes ->
            slot(5).assertIsNotDisplayed()
            lift(1)
            rail.performTouchInput { moveTo(Offset(2.dp.toPx(), centerY)) }
            frames(1_600)
            assertEquals(initial, model.state.value.journal?.album?.map { it.key })
            assertTrue(writes.isEmpty())
            release()

            val next = writes.single()
            assertTrue(next.indexOf(initial[1]) >= 5)
            assertEquals(initial - initial[1], next - initial[1])
            assertEquals(next, model.state.value.journal?.album?.map { it.key })
            stage(1, 12)
        }

    private fun render(
        suffix: String,
        count: Int = 3,
        gestures: ((PublishingModel, List<String>, List<List<String>>) -> Unit)? = null,
    ) {
        val dir = File(rule.activity.cacheDir, "work-art" + suffix).apply { mkdirs() }
        val photos = (1..count).map { i ->
            val serial = i.toString().padStart(8, '0')
            val key = "$serial-1111-4111-8111-111111111111"
            val file = dir.resolve(key + ".jpg")
            val pixels = Bitmap.createBitmap(80, 100, Bitmap.Config.ARGB_8888)
            file.outputStream().use { check(pixels.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            pixels.recycle()
            val prepared = PreparedPublishingPhoto(
                key, 80, 100, file.length(), StandardStillType.JPEG, StandardStillOutcome.RETAINED, "c".repeat(64),
            )
            LocalPublishingPhoto(
                prepared, "$serial-2222-4222-8222-222222222222",
                edit = PublishingEdit(0, if (i == 1) PublishingCropPreset.PORTRAIT_THREE_FOUR.centeredCrop(
                    StandardPhotoSize(80, 100), 0,
                ) else null),
            )
        }
        val content = emptyPublishingContent().copy(
            title = "江上晚照",
            body = "过了山脚，江面忽然宽了。远处有一条船，慢慢从夕阳下划过去。",
            authorship = WorkAuthorship(WorkAuthorshipKind.ORIGINAL),
        )
        val journal = PublishingJournal(content, dirty = true, photos = photos)
        val store = object : PublishingPhotoStore {
            override fun file(account: String, key: String): File {
                check(account == this@WorkRenderTest.account && photos.any { it.key == key })
                return dir.resolve(key + ".jpg")
            }
            override suspend fun prepare(account: String, uri: Uri, maximumBytes: Long): PreparedPublishingPhoto = error("No imports")
            override suspend fun remove(account: String, key: String): Unit = error("No file changes")
        }
        val writes = mutableListOf<List<String>>()
        val selected = mutableStateOf<String?>(null)
        val recovery = object : PublishingRecovery {
            override suspend fun read(account: String) = journal
            override suspend fun write(account: String, state: PublishingJournal?) {
                check(account == this@WorkRenderTest.account)
                writes += requireNotNull(state).album.map { it.key }
            }
        }
        val identity = MutableStateFlow(IdentityState(account, null, IdentityStatus.CONFIRMED, 1, 1))
        val source = Proxy.newProxyInstance(
            PublishingSources::class.java.classLoader, arrayOf(PublishingSources::class.java),
        ) { self, method, args ->
            when (method.name) {
                "equals" -> self === args?.get(0)
                "hashCode" -> System.identityHashCode(self)
                "toString" -> "Render fixture"
                "getIdentity" -> identity
                "getPhotos", "getTemporaryPhotos" -> store
                "getRecovery" -> recovery
                "limits" -> PublishingLimits(50, 5000, 1000, 200, 10_000)
                else -> error("Unexpected request: " + method.name)
            }
        } as PublishingSources
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val model = PublishingModel(source, scope)
            val camera = PublishingCamera(true, false, false, false) {}
            rule.setContent {
                val view by model.state.collectAsState()
                ArtVennTheme(ArtVennAppearance.LIGHT) {
                    when (view.screen) {
                        PublishingScreen.MEDIA -> PublishingMediaScreen(
                            view, model, camera, {}, {}, {}, { selected.value = it }, selected.value, false, {},
                        )
                        PublishingScreen.EDIT -> PublishingDescriptionScreen(
                            state = view, model = model, onBack = {}, onQueued = {}, onSelected = {},
                            camera = camera, onPick = {}, onPastePhotos = {}, originalQuality = false, onOriginalQualityChange = {},
                        )
                        PublishingScreen.PREVIEW -> PublishingPreviewScreen(view, model) { model.back {} }
                        else -> Unit
                    }
                }
            }
            rule.waitUntil(10_000) { model.state.value.limits != null && model.state.value.journal != null }
            rule.runOnIdle { model.edit() }
            val handles = rule.activity.getString(R.string.publishing_editor_gestures)
            val preview = rule.activity.getString(R.string.publishing_crop_preview)
            rule.waitUntil(10_000) {
                rule.onAllNodesWithContentDescription(handles, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                    rule.onAllNodesWithContentDescription(preview, useUnmergedTree = true).fetchSemanticsNodes().size >= 3
            }
            rule.onNodeWithTag("publishing-media").assertIsDisplayed()
            rule.onNodeWithTag("publishing-album-add").assertIsDisplayed()
            rule.onNodeWithTag("publishing-album-remove").assertIsDisplayed()
            rule.onNodeWithTag("publishing-album-make-first").assertDoesNotExist()
            for (label in listOf("前移一张", "后移一张", "设为首图")) {
                rule.onNodeWithContentDescription(label).assertDoesNotExist()
            }
            if (gestures != null) {
                gestures(model, photos.map { it.key }, writes)
                return
            }
            rule.onNodeWithContentDescription(rule.activity.getString(R.string.publishing_web_next)).performClick()
            rule.waitUntil(10_000) {
                model.state.value.screen == PublishingScreen.EDIT &&
                    rule.onAllNodesWithContentDescription(preview, useUnmergedTree = true).fetchSemanticsNodes().size >= 2
            }
            rule.onNodeWithTag("publishing-description").assertIsDisplayed()
            rule.onNodeWithTag("publishing-edit-album").assertIsDisplayed()
            rule.onNodeWithContentDescription("预览").assertIsDisplayed()
            rule.onNodeWithContentDescription("发布").assertIsDisplayed()
        } finally {
            rule.mainClock.autoAdvance = true
            scope.cancel()
        }
    }
}
