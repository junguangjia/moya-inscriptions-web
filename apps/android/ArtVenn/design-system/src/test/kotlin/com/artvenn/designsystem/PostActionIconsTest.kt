package com.artvenn.designsystem

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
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
class PostActionIconsTest {
    @get:Rule
    val rule = createComposeRule()

    private val outlines = listOf(
        ArtVennIcons.PostLike,
        ArtVennIcons.PostComment,
        ArtVennIcons.PostShare,
        ArtVennIcons.PostFavorite,
    )

    @Test
    fun actionOutlinesHaveComparableInkAndAlignmentAtUiSize() {
        render(outlines, 24.dp)
        val ink = outlines.map(::readInk)
        assertTrue("Comparable widths", ink.maxOf { it.width } - ink.minOf { it.width } <= 2)
        assertTrue("Comparable tops", ink.maxOf { it.top } - ink.minOf { it.top } <= 2)
        assertTrue("Comparable bottoms", ink.maxOf { it.bottom } - ink.minOf { it.bottom } <= 2)
        assertTrue(
            "Comparable optical centers: ${ink.map { it.centroidY }}",
            ink.maxOf { it.centroidY } - ink.minOf { it.centroidY } <= 2,
        )
        assertTrue("Comparable ink weight", ink.maxOf { it.points.size } <= ink.minOf { it.points.size } * 1.3)
        assertTrue("Full margins", ink.all { it.left > 0 && it.right < 23 && it.top > 0 && it.bottom < 23 })
    }

    @Test
    fun shareArrowNarrowsToAnUnclippedTip() {
        val share = ArtVennIcons.PostShare
        render(listOf(share), 96.dp)
        val ink = readInk(share)
        val tip = ink.points.filter { it.x >= ink.right - 1 }
        val shoulder = ink.points.filter { it.x == ink.right - 12 }
        fun List<InkPoint>.height() = maxOf { it.y } - minOf { it.y } + 1

        assertTrue("The outer tip stays clear of the canvas edge", ink.right < 92)
        assertTrue("The outer tip converges", tip.height() <= 8)
        assertTrue("Both diagonals extend from the tip", shoulder.height() >= tip.height() + 12)
        assertTrue("The tip aligns with the center of the glyph", tip.map { it.y }.average() in 44.0..52.0)
    }

    @Test
    fun selectedHeartAndStarKeepTheirOutlineWeight() {
        val selected = listOf(ArtVennIcons.PostLikeSelected, ArtVennIcons.PostFavoriteSelected)
        val unselected = listOf(ArtVennIcons.PostLike, ArtVennIcons.PostFavorite)
        render(unselected + selected, 24.dp)
        unselected.zip(selected).forEach { (outline, active) ->
            val normalInk = readInk(outline)
            val activeInk = readInk(active)
            assertEquals(normalInk.width, activeInk.width)
            assertEquals(normalInk.top, activeInk.top)
            assertEquals(normalInk.bottom, activeInk.bottom)
            assertTrue("Selected fill preserves the contour's visual weight", activeInk.points.size <= normalInk.points.size * 1.15)
        }
    }

    private fun render(icons: List<ImageVector>, size: Dp) {
        rule.setContent {
            Column {
                for (icon in icons) {
                    Image(
                        painter = rememberVectorPainter(icon),
                        contentDescription = null,
                        modifier = Modifier.size(size).background(Color.White).testTag(icon.name),
                    )
                }
            }
        }
    }

    private fun readInk(icon: ImageVector): Ink {
        val bitmap = rule.onNodeWithTag(icon.name).captureToImage()
        val pixels = bitmap.toPixelMap()
        return Ink(buildList {
            for (y in 0 until bitmap.height) {
                for (x in 0 until bitmap.width) {
                    if (pixels[x, y].luminance() < 0.5f) add(InkPoint(x, y))
                }
            }
        })
    }

    private data class InkPoint(val x: Int, val y: Int)
    private class Ink(val points: List<InkPoint>) {
        val left = points.minOf { it.x }
        val right = points.maxOf { it.x }
        val top = points.minOf { it.y }
        val bottom = points.maxOf { it.y }
        val width = right - left + 1
        val centroidY = points.map { it.y }.average()
    }
}
