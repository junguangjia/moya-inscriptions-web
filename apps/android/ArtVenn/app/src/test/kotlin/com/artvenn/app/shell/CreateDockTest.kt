package com.artvenn.app.shell

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp")
class CreateDockTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val actions = mutableListOf<String>()

    private fun mount(article: Boolean = true, signedIn: Boolean = true, enabled: Boolean = true) {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                Box(Modifier.size(60.dp)) {
                    CreateDockAction(
                        discussion = true,
                        onOpenWork = { actions += "work" },
                        onOpenTopic = { actions += "thread" },
                        onSignIn = { actions += "sign-in" },
                        signedIn = signedIn,
                        enabled = enabled,
                        onOpenArticle = if (article) ({ actions += "article" }) else null,
                    )
                }
            }
        }
    }

    private fun action(name: String) = rule.onNode(hasContentDescription(name).and(hasAnyAncestor(isDialog())))

    @Test
    fun opensAFullPageWithTwoAccessibleChoicesAndNoSideEffectsUntilChosen() {
        mount()
        val entry = rule.onNodeWithContentDescription("发起讨论")
        val screen = rule.onNodeWithTag("discussion-create")
        entry.performClick()
        val bounds = screen.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(bounds.right - bounds.left >= 380.dp && bounds.bottom - bounds.top >= 760.dp)
        action("写专题").assertIsDisplayed()
        action("提出话题").assertIsDisplayed()
        action("返回").performClick()
        screen.assertDoesNotExist()
        assertTrue(actions.isEmpty())

        entry.performClick()
        action("提出话题").performClick()
        screen.assertDoesNotExist()
        assertEquals(listOf("thread"), actions)
        entry.performClick()
        action("写专题").performClick()
        screen.assertDoesNotExist()
        assertEquals(listOf("thread", "article"), actions)
    }

    @Test
    @Config(qualifiers = "w568dp-h320dp-land")
    fun shortWindowKeepsTheAvailableActionAndOmitsAnUnavailableArticleEditor() {
        mount(article = false)
        rule.onNodeWithContentDescription("发起讨论").performClick()
        action("写专题").assertDoesNotExist()
        action("提出话题").assertIsDisplayed().performClick()
        assertEquals(listOf("thread"), actions)
    }

    @Test
    fun guestsStillGoToSignIn() {
        mount(signedIn = false)
        rule.onNodeWithContentDescription("发起讨论").performClick()
        rule.onNodeWithTag("discussion-create").assertDoesNotExist()
        assertEquals(listOf("sign-in"), actions)
    }

    @Test
    fun checkingAnAccountDisablesTheEntry() {
        mount(enabled = false)
        rule.onNodeWithContentDescription("发起讨论").assertIsNotEnabled()
        rule.onNodeWithTag("discussion-create").assertDoesNotExist()
        assertTrue(actions.isEmpty())
    }
}
