package com.artvenn.app.article

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.viewModelScope
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-xhdpi")
class ArticleCanvasInteractionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val model = ArticleWritingModel(WritingSources(), ArticleEditorEntry.NEW)
    private val child = ArticleBlock.blank("bulletListItem").withRuns(listOf(Ink("题记")))
    private val first = ArticleBlock.blank("numberedListItem").withRuns(listOf(Ink("北壁"))).withChildren(listOf(child))
    private val second = ArticleBlock.blank().withRuns(listOf(Ink("南壁")))
    private val third = ArticleBlock.blank().withRuns(listOf(Ink("题跋")))

    @After fun closeModel() {
        model.viewModelScope.cancel()
    }

    private fun render() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ArticleCanvas(model, preview = false, editable = true) { error("Unexpected picker") }
            }
        }
        rule.runOnIdle {
            model.edit(model.copy.rearrange(listOf(first, second, third)))
            model.selected = first.id
        }
    }

    @Test fun formatMixedSelectionInOneUndoAndRejectAnInvalidParentConversion() {
        render()
        rule.onNodeWithContentDescription("文章设置").assertIsDisplayed()
        rule.onNodeWithContentDescription("更多块操作").performClick()
        rule.onNodeWithText("多选段落").performClick()
        rule.onNodeWithTag("article-select-1").performClick()
        rule.onNodeWithTag("article-select-2").performClick()
        rule.onNodeWithContentDescription("段落样式").performClick()
        rule.onNodeWithText("章节标题").assertIsNotEnabled()
        rule.onNodeWithText("取消").performClick()
        rule.onNodeWithContentDescription("文字颜色").performClick()
        rule.onNodeWithText("朱红").performClick()
        rule.runOnIdle {
            val items = model.copy.flat
            assertEquals(listOf("red", "red", "red", "default"), items.map { it.runs.single().color("textColor") })
            assertEquals(first.id, items[1].parentId)
        }
        rule.onNodeWithContentDescription("完成").performClick()
        rule.onNodeWithContentDescription("撤销").performClick()
        rule.runOnIdle { assertEquals(listOf(first, second, third), model.copy.blocks) }
    }

    @Test fun longPressReordersTheEntireSubtreeAndCanBeUndoneOnce() {
        render()
        val handle = rule.onNodeWithTag("article-grip")
        val from = handle.fetchSemanticsNode().boundsInRoot.center
        val to = rule.onNodeWithTag("article-block-2").fetchSemanticsNode().boundsInRoot
        handle.performTouchInput {
            down(center)
            advanceEventTime(800L)
            moveBy(Offset(0f, to.bottom - from.y))
            up()
        }
        rule.runOnIdle {
            assertEquals(listOf(second, first, third), model.copy.blocks)
            assertTrue(model.copy.row(child.id)?.parentId == first.id)
        }
        rule.onNodeWithContentDescription("撤销").performClick()
        rule.runOnIdle { assertEquals(listOf(first, second, third), model.copy.blocks) }
    }
}
