package com.artvenn.app.discussion

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A keystroke save waits for a pause, so stopping the app or leaving the composer writes it at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiscussionComposerFlushTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun stoppingTheAppAndLeavingTheComposerEachWriteTheSettlingDraft() {
        var flushes = 0
        val shown = mutableStateOf(true)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                if (shown.value) {
                    DiscussionComposer(
                        state = DiscussionPaneState(DiscussionReader(null, 0, null)),
                        onEdit = { _, _, _, _ -> },
                        onSend = { _, _, _, _, _ -> },
                        onCancelReply = { _, _ -> },
                        onSignIn = {},
                        canSubmit = false,
                        lookup = { _, _, _ -> emptyList() },
                        retryDraft = {},
                        flushDraft = { flushes++ },
                    )
                }
            }
        }
        rule.waitForIdle()
        assertEquals(0, flushes)
        rule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        rule.waitForIdle()
        assertEquals(1, flushes)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        rule.runOnIdle { shown.value = false }
        rule.waitForIdle()
        assertEquals(2, flushes)
    }
}
