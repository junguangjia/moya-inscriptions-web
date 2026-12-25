package com.artvenn.app.detail

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import com.artvenn.app.discussion.CalligraphyColophonPresentation
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.reading.CatalogDetailPresenter
import com.artvenn.reading.WorkDetailPresenter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h760dp-mdpi")
class ReadingDirectoryTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun chip(text: String) = rule.onNode(hasText(text) and hasAnyAncestor(hasTestTag(DIRECTORY_TAG)))
    private val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)

    @Test
    fun catalogJumpsRightToLeftThenFollowsManualReadingAndRemovesMissingDestinations() {
        var record by mutableStateOf(CatalogDetailPresenter.present(completeDetail(media = emptyList()).copy(
            transcription = "第一行释文\n" + "第二行释文\n".repeat(50),
        )))
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) { CalligraphyDetail(record, null, {}) }
        }
        rule.onNodeWithTag(CALLIGRAPHY_DETAIL_TAG).performScrollToKey("navigation")
        rule.onNodeWithContentDescription("详情目录").assertIsDisplayed()
        val first = chip("题要").assert(selected).fetchSemanticsNode().boundsInRoot
        val second = chip("档案").fetchSemanticsNode().boundsInRoot
        assertTrue(second.right <= first.left)
        chip("释文").performClick()
        chip("释文").assert(selected)
        rule.onNodeWithText("第一行释文").assertIsDisplayed()
        val strip = rule.onNodeWithTag(READING_STRIP_TAG)
        strip.performScrollToKey("facts:0")
        chip("档案").assert(selected)
        rule.onNodeWithText("基本资料").assertIsDisplayed()
        strip.performScrollToKey("section-TRANSCRIPTION:20")
        chip("释文").assert(selected)
        rule.onNodeWithTag(DIRECTORY_TAG).performScrollToKey("SOURCES")
        chip("来源").performClick()
        chip("来源").assert(selected)
        rule.onNodeWithText("分区来源").assertIsDisplayed()
        rule.runOnIdle { record = CatalogDetailPresenter.present(sparseDetail().copy(description = "　\n")) }
        rule.onNodeWithTag(DIRECTORY_TAG).assertDoesNotExist()
    }

    @Test
    fun aShortWorkKeepsTheTappedSectionPinnedEvenWhenTheTwoSectionsFit() {
        val work = WorkDetailPresenter.present(detailWork(text = "一", title = "", firstPublishedAt = null, authorship = COPY_PRACTICE))
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.DARK) { CalligraphyWorkDetail(work, null, {}, {}) }
        }
        chip("正文").assert(selected)
        chip("性质").performClick()
        chip("性质").assert(selected)
        rule.onNodeWithText("作品性质").assertIsDisplayed()
        rule.onNodeWithText("详情").performClick()
        chip("正文").assert(selected)
    }

    @Test
    fun reducedMotionUsesTheFinalTranslationOnTheVeryFirstFrame() {
        var folded by mutableStateOf(false)
        val frames = mutableListOf<Pair<Boolean, Float>>()
        rule.setContent {
            val state = folded
            val motion = directoryMotion(state, reduced = true)
            val progress = motion.progress.value
            SideEffect { frames += state to progress }
        }
        rule.runOnIdle { folded = true }
        rule.runOnIdle { folded = false }
        rule.runOnIdle {
            assertEquals(listOf(false to 0f, true to 1f, false to 0f), frames.filterIndexed { index, item -> index == 0 || frames[index - 1] != item })
        }
    }

    @Test
    fun commentsTakeTheDirectoryHeightAndReturnItWithoutLeavingHiddenTargets() {
        val record = CatalogDetailPresenter.present(sparseDetail().copy(transcription = "释文正文"))
        val folio = CalligraphyColophonPresentation(
            rows = { width, _ -> item("test-comment") { Box(Modifier.width(width).fillMaxHeight()) } },
            writer = { Box(Modifier.width(48.dp).fillMaxHeight().testTag("test-writer")) },
            highlightOffset = null,
        )
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) { CalligraphyDetail(record, null, {}, colophon = { folio }) }
        }
        rule.onNodeWithTag(CALLIGRAPHY_DETAIL_TAG).performScrollToKey("navigation")
        val strip = rule.onNodeWithTag(READING_STRIP_TAG)
        val original = strip.fetchSemanticsNode().size.height
        val freed = rule.onNodeWithTag(DIRECTORY_TAG).fetchSemanticsNode().size.height
        assertEquals(45f * rule.density.density, freed.toFloat(), 1f)
        rule.onNodeWithText("评论").performClick()
        rule.onNodeWithTag("test-writer").assertIsDisplayed()
        rule.onNodeWithTag(DIRECTORY_TAG).assertDoesNotExist()
        assertEquals(original + freed, strip.fetchSemanticsNode().size.height)
        rule.onNodeWithText("详情").performClick()
        chip("题要").assert(selected)
        rule.onNodeWithTag("test-writer").assertDoesNotExist()
        assertEquals(original, strip.fetchSemanticsNode().size.height)
    }
}
