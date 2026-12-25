package com.artvenn.app.messages

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-mdpi")
class DirectMessageOpeningTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theFirstBubbleAndDraftAreUsableBeforeHistoryAndOpeningTheProfilePreservesTyping() {
        val source = FakeMessages().withPreview()
        val top = mutableStateOf(true)
        val gate = CompletableDeferred<Unit>()
        source.historyGate = gate
        val layer = ShellLayer.Messages()
        val sources = lazyOf<MessageSources>(source)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalMessageSources provides sources) {
                    MessageCenterLayer(layer, top.value) { if (it is com.artvenn.app.shell.ShellAction.OpenProfile) top.value = false }
                }
            }
        }
        rule.onNodeWithText("合成内容2").performClick()
        rule.onNodeWithTag("direct-conversation").assertIsDisplayed()
        rule.onNodeWithText("合成内容2").assertIsDisplayed()
        rule.onNodeWithText("正在加载…").assertDoesNotExist()
        rule.onNodeWithTag("direct-message-draft").performTextInput("等候中的输入")
        rule.onNodeWithTag("direct-message-send").assertIsNotEnabled()
        rule.runOnIdle {
            assertTrue(source.readReceipts.isEmpty() && source.writes.isEmpty())
            assertEquals(1, source.historyReads)
            assertEquals(0, source.lookupReads)
            gate.complete(Unit)
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithText("合成内容1").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("合成内容2").assertIsDisplayed()
        rule.onNodeWithTag("direct-message-draft").assertTextContains("等候中的输入")
        rule.onNodeWithTag("direct-message-send").assertIsEnabled()
        rule.onNodeWithText("合成读者").performClick()
        val resume = CompletableDeferred<Unit>()
        rule.runOnIdle {
            assertTrue(!top.value)
            source.historyGate = resume
            top.value = true
        }
        rule.onNodeWithTag("direct-message-draft").assertTextContains("等候中的输入")
        rule.onNodeWithText("合成内容1").assertIsDisplayed()
        rule.onNodeWithText("正在加载…").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(2, source.historyReads)
            assertTrue(source.writes.isEmpty())
            resume.complete(Unit)
        }
    }
}
