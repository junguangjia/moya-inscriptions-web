package com.artvenn.app.reading

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.artvenn.app.detail.BlockBuilder
import com.artvenn.app.detail.StripStyle
import com.artvenn.app.detail.VerticalReadingStrip
import com.artvenn.app.profile.ReadingCard
import com.artvenn.app.profile.catalogCardOf
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VerticalLayoutTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun stripKeepsOriginalAccessibleTextAndDrawsShortNumbersAcrossAndLongRunsDown() {
        val samples = listOf("88", "2026", "ArtVenn", "第12幅“临”")
        val blocks = samples.map {
            BlockBuilder().apply { run(it, vertical = true) }.build(it, StripStyle.TITLE, 0.dp)
        }
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                VerticalReadingStrip(blocks, rememberLazyListState(), Modifier.background(Color.White))
            }
        }
        for (sample in samples) {
            // Each label is the exact source string, without inserted line breaks or swapped quotes.
            val node = rule.onNodeWithText(sample).assertIsDisplayed()
            val image = node.captureToImage()
            val pixels = image.toPixelMap()
            val ink = buildList {
                for (y in 0 until image.height) {
                    for (x in 0 until image.width) {
                        if (pixels[x, y].luminance() < 0.45f) add(x to y)
                    }
                }
            }
            assertTrue("Visible ink for $sample", ink.isNotEmpty())
            val width = ink.maxOf { it.first } - ink.minOf { it.first }
            val height = ink.maxOf { it.second } - ink.minOf { it.second }
            when (sample) {
                "88" -> assertTrue("Two digits share one upright cell", width > height)
                "2026", "ArtVenn" -> assertTrue("Run uses the height of the column", height > width * 2)
            }
        }
    }

    @Test
    fun profileCaptionKeepsTheFullHeadingWhenThePreviewFillsBothColumns() {
        val title = "临《兰亭序》12月9日 " + "Wide.2026-".repeat(20)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                Box(Modifier.width(180.dp)) {
                    ReadingCard(catalogCardOf("synthetic", title), 1, 160.dp, 180f, 720f, onOpen = null)
                }
            }
        }
        val heading = hasContentDescription(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        val bounds = rule.onNode(heading).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("The caption stays in the two-column slot", bounds.width in 30f..60f)
        assertTrue("No glyph extends the caption past the card", bounds.height <= 144f)
    }
}
