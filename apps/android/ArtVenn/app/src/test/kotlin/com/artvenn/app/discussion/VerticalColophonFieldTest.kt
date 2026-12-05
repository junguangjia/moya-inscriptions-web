package com.artvenn.app.discussion

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlin.math.abs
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
class VerticalColophonFieldTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun typingWrapsLeftAndASelectionAcrossColumnsCanBeReplaced() {
        val state = TextFieldState()
        val editor = DiscussionMentionEditor("", emptyList())
        var columnCount = 0
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                VerticalColophonField(
                    field = state,
                    transformation = editor,
                    hint = "写题跋",
                    label = "写题跋",
                    enabled = true,
                    onLineCount = { columnCount = it },
                    modifier = Modifier.size(width = 104.dp, height = 96.dp)
                        .background(Color.White).testTag("vertical-writing-region"),
                )
            }
        }

        val field = rule.onNodeWithTag(COLOPHON_EDITOR_TAG)
        field.assertIsFocused().performTextInput("一二三四")
        rule.runOnIdle { assertEquals(1, columnCount) }
        val (firstColumnX, firstColumnY) = inkBounds()
        assertTrue(
            "Four characters run down a single column",
            firstColumnY.last - firstColumnY.first > 2 * (firstColumnX.last - firstColumnX.first),
        )

        field.performTextInput("五六七八九十甲乙")
        rule.runOnIdle {
            assertTrue("Text wraps into another column", columnCount > 1)
            assertEquals("一二三四五六七八九十甲乙", state.text.toString())
        }
        val (wrappedX, _) = inkBounds()
        assertTrue("The new column appears to the left", wrappedX.first < firstColumnX.first - 12)
        assertTrue("The first column stays at the right", abs(firstColumnX.last - wrappedX.last) <= 4)

        field.performTextInputSelection(TextRange(2, 10))
        field.performTextInput("题跋")
        rule.runOnIdle { assertEquals("一二题跋甲乙", state.text.toString()) }
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText), useUnmergedTree = true)
            .assertCountEquals(1)
    }

    @Test
    fun aDraftReturnsAfterItsFeedCardIsRecycled() {
        val target = DiscussionTarget(DiscussionTargetType.CATALOG, "synthetic-draft")
        val source = FakeDiscussionSources().apply {
            identity.value = IdentityState("user-" + "a".repeat(32), null, IdentityStatus.CONFIRMED, 1, 1)
        }
        val visits = FeedColophonVisitStore()
        val mounted = mutableStateOf(true)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(
                    LocalDiscussionSources provides lazyOf(source),
                    LocalFeedColophonVisitStore provides visits,
                ) {
                    if (mounted.value) Box(Modifier.size(300.dp, 320.dp)) {
                        val presentation = rememberFeedColophonPresentation(target, true, true, {}, null, {})
                        Box(Modifier.matchParentSize().testTag(COLOPHON_TAG)) { presentation.writer() }
                    }
                }
            }
        }

        fun openWriter() {
            rule.waitUntil(5_000) {
                rule.onAllNodesWithContentDescription("写题跋").fetchSemanticsNodes().any {
                    !it.config.contains(SemanticsProperties.Disabled)
                }
            }
            rule.onNodeWithContentDescription("写题跋").performClick()
        }

        openWriter()
        val sample = "保留竖排草稿"
        rule.onNodeWithTag(COLOPHON_EDITOR_TAG).performTextInput(sample)
        rule.waitForIdle()
        rule.runOnIdle { mounted.value = false }
        rule.onNodeWithTag(COLOPHON_TAG).assertDoesNotExist()
        rule.runOnIdle { mounted.value = true }
        openWriter()
        rule.onNodeWithTag(COLOPHON_EDITOR_TAG).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString(sample)),
        )
        rule.runOnIdle { mounted.value = false }
        rule.waitForIdle()
        rule.runOnIdle { visits.close() }
    }

    private fun inkBounds(): Pair<IntRange, IntRange> {
        val image = rule.onNodeWithTag("vertical-writing-region").captureToImage()
        val pixels = image.toPixelMap()
        val ink = buildList {
            for (y in 0 until image.height) {
                for (x in 0 until image.width) {
                    val color = pixels[x, y]
                    // Exclude the seal-red caret from the ink area.
                    if (color.luminance() < 0.36f && abs(color.red - color.green) < 0.14f) add(x to y)
                }
            }
        }
        assertTrue("The editor paints visible text", ink.isNotEmpty())
        return (ink.minOf { it.first }..ink.maxOf { it.first }) to
            (ink.minOf { it.second }..ink.maxOf { it.second })
    }
}
