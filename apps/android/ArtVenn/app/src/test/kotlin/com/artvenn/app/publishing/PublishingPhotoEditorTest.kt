package com.artvenn.app.publishing

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.PublishingCrop
import com.artvenn.model.PublishingEdit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h568dp")
class PublishingPhotoEditorTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val taps = mutableListOf<String>()

    private fun render(editable: Boolean = true) {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                var preset by remember { mutableStateOf<PublishingCropPreset?>(PublishingCropPreset.ORIGINAL) }
                PublishingPhotoEditor(
                    "3 / 4", { taps += "back" }, { taps += "next" }, enabled = editable, next = true,
                    tools = {
                        PublishingAlbumTools(
                            editable, { taps += "remove" }, { taps += "upload" }, { taps += "retry" },
                        ) { tool ->
                            for (glyph in listOf(PublishingGlyph.UNDO, PublishingGlyph.ROTATE, PublishingGlyph.FEED, PublishingGlyph.COVER)) {
                                PublishingTool(glyph, glyph.name, {}, tool, enabled = editable, inverse = true)
                            }
                        }
                    },
                    stage = { height -> Spacer(Modifier.fillMaxWidth().height(height).testTag("stage")) },
                ) {
                    PublishingRatioBar(preset, editable, supported = { true }) { preset = it }
                    Spacer(Modifier.height(62.dp))
                }
            }
        }
    }

    @Test
    fun narrowPhoneKeepsToolsAndRatiosWithoutOrderButtons() {
        render()
        rule.onNodeWithTag("stage").assertIsDisplayed()
        for (label in listOf("原始比例", "自由", "4:5", "3:4", "1:1", "4:3")) {
            rule.onNodeWithContentDescription(label).assertIsDisplayed().performClick().assertIsSelected()
        }
        for (label in listOf("后移一张", "前移一张", "设为首图")) {
            rule.onNodeWithContentDescription(label).assertDoesNotExist()
        }
        for (label in listOf("移除", "上传或检查照片", "重试处理", "下一步")) {
            rule.onNodeWithContentDescription(label).assertIsDisplayed().performClick()
        }
        assertEquals(listOf("remove", "upload", "retry", "next"), taps)
        rule.onNodeWithText("更多").assertDoesNotExist()
        rule.onNodeWithText("下一步").assertDoesNotExist()
        rule.onNodeWithText("移除").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land")
    fun shortDisabledEditorKeepsThePhotoAndToolsVisible() {
        render(editable = false)
        rule.onNodeWithTag("stage").assertIsDisplayed()
        for (label in listOf("自由", "4:3", "重试处理", "移除", "下一步")) {
            rule.onNodeWithContentDescription(label).assertIsDisplayed().assertIsNotEnabled()
        }
        assertTrue(taps.isEmpty())
    }

    @Test
    fun photoAdditionExplicitlyRoutesToTheChosenSourceOnly() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                PublishingAlbumAddSheet(
                    PublishingCamera(true, false, false, false) { taps += "camera" },
                    originalQuality = false, editable = true, close = {},
                    onPick = { taps += "gallery" }, onPaste = { taps += "paste" }, onOriginalQualityChange = {},
                )
            }
        }
        assertTrue(taps.isEmpty())
        for (label in listOf("选择照片", "拍照", "粘贴图片")) {
            rule.onNodeWithContentDescription(label).assertIsDisplayed().performClick()
        }
        assertEquals(listOf("gallery", "camera", "paste"), taps)
    }

    @Test
    fun dragInShortCropStageMovesPixelsAndCommitsOnce() {
        val commits = mutableListOf<PublishingCrop>()
        rule.setContent {
            ArtVennTheme {
                val image = remember { ImageBitmap(96, 96) }
                PublishingCropHandles(
                    image, StandardPhotoSize(96, 96), 0, PublishingCrop(.25, .25, .5, .5),
                    fixedRatio = true, stageHeight = 168.dp, onCropFinished = { commits += it }, gesturesEnabled = true,
                )
            }
        }
        rule.onNodeWithContentDescription(rule.activity.getString(R.string.publishing_editor_gestures)).performTouchInput {
            swipeRight(startX = centerX, endX = centerX + width * .12f, durationMillis = 240)
        }
        val result = commits.single()
        assertTrue(result.x >= 0.0 && result.x < .25)
        assertEquals(.25, result.y, .00001)
        assertEquals(.5, result.width, .00001)
    }

    @Test
    fun coverUsesItsOwnRatiosAndCommitsOnlyOnCheck() {
        val commits = mutableListOf<PublishingCrop?>()
        rule.setContent {
            ArtVennTheme {
                PublishingCoverFramingScreen(
                    "cover", PublishingEdit(0, null), StandardPhotoSize(100, 200),
                    remember { ImageBitmap(100, 200) }, null, {}, { commits += it },
                )
            }
        }
        rule.onNodeWithContentDescription("自由").assertDoesNotExist()
        rule.onNodeWithContentDescription("4:5").assertDoesNotExist()
        rule.onNodeWithContentDescription("1:1").performClick().assertIsSelected()
        assertTrue(commits.isEmpty())
        rule.onNodeWithContentDescription("完成").performClick()
        assertEquals(PublishingCrop(0.0, .25, 1.0, .5), commits.single())
    }
}
