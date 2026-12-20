package com.artvenn.app.publishing

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.artvenn.app.R
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An edit opened while a new work holds the publishing store only shows a wait notice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PublishingEditWaitTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val edit = ShellLayer.Publishing(editDraftId = "work-draft-" + "e".repeat(32))

    private fun show(failed: Boolean, onAction: (ShellAction) -> Unit) = rule.setContent {
        CompositionLocalProvider(
            LocalPublishingSources provides lazy { error("A waiting edit must not open publishing sources") },
        ) {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                PublishingLayer(edit, top = true, onAction = onAction, queueActive = true, queueFailed = failed) { _, _ ->
                    error("A waiting edit never queues")
                }
            }
        }
    }

    private fun text(id: Int) = rule.activity.getString(id)

    @Test
    fun aFailedQueueIsNamedAsFailedAndItsDraftOpensFromTheWait() {
        val actions = mutableListOf<ShellAction>()
        show(failed = true) { actions += it }
        rule.onNodeWithText(text(R.string.publishing_edit_after_failed_queue)).assertIsDisplayed()
        assertTrue(rule.onAllNodes(hasText(text(R.string.publishing_edit_after_queue))).fetchSemanticsNodes().isEmpty())
        rule.onNodeWithText(text(R.string.publishing_open_draft)).performClick()
        assertEquals(listOf<ShellAction>(ShellAction.OpenPublishing()), actions)
    }

    @Test
    fun aRunningQueueStillSaysItPublishesInTheBackground() {
        show(failed = false) {}
        rule.onNodeWithText(text(R.string.publishing_edit_after_queue)).assertIsDisplayed()
        assertTrue(rule.onAllNodes(hasText(text(R.string.publishing_open_draft))).fetchSemanticsNodes().isEmpty())
    }
}
