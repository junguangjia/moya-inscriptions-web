package com.artvenn.app.detail

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.artvenn.app.media.MediaDotTarget
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.reading.CatalogDetailPresenter
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.WorkDetailPresenter
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-mdpi")
class DetailImageLayoutTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun mixedNormalCarousel() = checkGallery(FeedLayout.DOUBLE, HERO_DETAIL_TAG)

    @Test
    fun mixedCalligraphyAlbum() = checkGallery(FeedLayout.SINGLE, CALLIGRAPHY_DETAIL_TAG)

    @Test
    @Config(qualifiers = "w900dp-h412dp-land-mdpi")
    fun wideWorkFillsTheEntireReadingViewportWithoutAnotherWidthCap() {
        val work = detailWork(media = listOf(workMedia(1).copy(width = 2000, height = 500)))
        val state = WorkDetailUiState.Loaded(WorkDetailPresenter.present(work))
        rule.setContent {
            ArtVennTheme {
                WorkDetailScreen(
                    state, FeedLayout.SINGLE, null, onBack = {}, onOpenViewer = {},
                    onOpenProfile = {}, onRetry = {},
                )
            }
        }
        val body = rule.onNodeWithTag(CALLIGRAPHY_WORK_DETAIL_TAG).fetchSemanticsNode().size
        val stage = rule.onNodeWithContentDescription("查看图像：春日临帖").fetchSemanticsNode().size
        assertEquals(900, body.width)
        assertEquals(body.width, stage.width)
        assertEquals(225, stage.height)
    }

    private fun checkGallery(layout: FeedLayout, tag: String) {
        val media = listOf(
            detailMedia("wide").copy(width = 1800, height = 600),
            detailMedia("portrait"),
            detailMedia("scroll").copy(width = 360, height = 3600),
            detailMedia("panorama").copy(width = 8000, height = 240),
        )
        val state = DetailUiState.Loaded(CatalogDetailPresenter.present(completeDetail(media = media)))
        var viewer by mutableStateOf<String?>(null)
        rule.setContent {
            ArtVennTheme {
                Box(Modifier.size(360.dp, 680.dp)) {
                    DetailScreen(state, layout, viewer, onBack = {}, onOpenViewer = { viewer = it }, onRetry = {})
                }
            }
        }
        val viewport = rule.onNodeWithTag(tag).fetchSemanticsNode().size
        val target = with(rule.density) { MediaDotTarget.roundToPx() }
        fun checkImage(id: String, height: Int) {
            rule.waitForIdle()
            val button = rule.onNodeWithContentDescription("查看图像：合成图像$id")
            val image = button.assertIsDisplayed().fetchSemanticsNode().size
            assertEquals(viewport.width, image.width)
            assertEquals(height, image.height)
        }
        checkImage("wide", viewport.width / 3)
        rule.onNodeWithContentDescription("第 2 张图像：合成图像portrait").performClick()
        checkImage("portrait", viewport.width * 4 / 3)
        rule.onNodeWithContentDescription("第 3 张图像：合成图像scroll").performClick()
        checkImage("scroll", viewport.height - target)
        // Leaving a tall page partly scrolled must not push a short next image off screen.
        rule.onNodeWithTag(tag).performTouchInput {
            swipeUp(startY = height * .8f, endY = height * .5f, durationMillis = 900)
        }
        val dots = rule.onNodeWithContentDescription("第 4 张图像：合成图像panorama")
        val bodyBottom = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.bottom
        check(dots.fetchSemanticsNode().boundsInRoot.bottom < bodyBottom - target)
        dots.assertIsDisplayed().performClick()
        checkImage("panorama", target)
        // The viewer can change the image and return to a differently shaped page.
        rule.runOnIdle { viewer = "wide" }
        checkImage("wide", viewport.width / 3)
        rule.runOnIdle { viewer = null }
        checkImage("wide", viewport.width / 3)
    }
}
