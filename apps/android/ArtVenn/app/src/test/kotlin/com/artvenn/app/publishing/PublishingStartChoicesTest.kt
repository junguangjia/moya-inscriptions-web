package com.artvenn.app.publishing

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class PublishingStartChoicesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val actions = mutableListOf<String>()

    private fun render(more: Boolean = true, camera: Boolean = true, timeline: Boolean = false, ready: Boolean = true,
        recoverable: Boolean = false, writing: Int = R.string.publishing_web_write_first,
    ) {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                PublishingStartChoices(
                    more = more, onDrafts = { actions += "drafts" },
                    camera = PublishingCamera(camera, pending = false, failed = false, recoverable = recoverable) { actions += "camera" },
                    chooseEnabled = ready, cameraEnabled = ready, writing = writing,
                    writingEnabled = ready, timelineEnabled = ready, timelineCaption = if (timeline) "永平碑" else null,
                    onSelect = { actions += "select" }, onPaste = { actions += "paste" }, onWrite = { actions += "write" },
                    onTimeline = if (timeline) ({ actions += "timeline" }) else null,
                )
            }
        }
    }

    @Test
    fun onlyPhotosAndCameraAreShownInitially() {
        render(more = false)
        rule.onNodeWithContentDescription("选择照片").assertIsDisplayed()
        rule.onNodeWithContentDescription("拍照").assertIsDisplayed()
        for (label in listOf("粘贴图片", "起稿，先写标题和正文", "草稿箱")) {
            rule.onNodeWithContentDescription(label).assertDoesNotExist()
        }
    }

    @Test
    fun illustratedChoicesKeepTheOriginalDestinationsAndNoImplicitPaste() {
        render()
        assertEquals(emptyList<String>(), actions)
        for (label in listOf("选择照片", "拍照", "粘贴图片", "起稿，先写标题和正文", "草稿箱")) {
            rule.onNodeWithContentDescription(label).assertIsDisplayed().performClick()
        }
        assertEquals(listOf("select", "camera", "paste", "write", "drafts"), actions)
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land")
    fun timelineShowsItsAssociationAndRetainsPasteEvenWithoutACamera() {
        render(camera = false, timeline = true)
        rule.onNodeWithContentDescription("拍照").assertDoesNotExist()
        rule.onNodeWithText("永平碑").assertIsDisplayed().performClick()
        rule.onNodeWithContentDescription("粘贴图片").assertIsDisplayed().performClick()
        assertEquals(listOf("timeline", "paste"), actions)
    }

    @Test
    fun aRecoverablePhotoRetainsItsMeaningOnTheCameraTile() {
        render(more = false, recoverable = true)
        rule.onNodeWithContentDescription("拍照").assertDoesNotExist()
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.space_camera_resume)).assertIsDisplayed().performClick()
        assertEquals(listOf("camera"), actions)
    }

    @Test
    fun recoveryDoesNotRequireExpandingTheNewWorkTools() {
        render(more = false, writing = R.string.publishing_resume)
        rule.onNodeWithText("继续编辑").assertIsDisplayed().performClick()
        rule.onNodeWithContentDescription("粘贴图片").assertDoesNotExist()
        assertEquals(listOf("write"), actions)
    }

    @Test
    fun pendingWorkDisablesAllEntries() {
        render(ready = false)
        for (label in listOf("选择照片", "拍照", "粘贴图片", "起稿，先写标题和正文", "草稿箱")) {
            rule.onNodeWithContentDescription(label).assertIsNotEnabled()
        }
    }
}
