package com.artvenn.app.shell

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.app.data.LocalSessionIdentity
import com.artvenn.app.publishing.LocalPublishingSources
import com.artvenn.reading.HomeFeed
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The shell's semantics tree and state against M02 to M06 and A1 ruling 1. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShellScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(ShellState())
    private var inputModes: InputModeManager? = null

    private fun setShell(initial: ShellState = ShellState()) {
        state = initial
        rule.setContent { Shell() }
    }

    @Composable
    private fun Shell() {
        inputModes = LocalInputModeManager.current
        ArtVennTheme(ArtVennAppearance.LIGHT) {
            ShellScreen(state = state, onAction = { state = ShellReducer.reduce(state, it) })
        }
    }

    /** Focus moves only in keyboard input mode (clickables are not focusable by touch). */
    private fun useKeyboard() {
        rule.runOnUiThread { inputModes?.requestInputMode(InputMode.Keyboard) }
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun tab(label: String) = rule.onNode(
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab).and(hasLabel(label)),
    )

    private fun hasLabel(label: String) = SemanticsMatcher("text is $label") { node ->
        node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text == label }
    }

    @Test
    fun createDoesNotOpenGuestSignInWhileTheHeldAccountIsBeingConfirmed() {
        val identity = MutableStateFlow(IdentityState("user-" + "1".repeat(32), null, IdentityStatus.CHECKING, 1, 1))
        var emitted: ShellAction? = null
        rule.setContent {
            CompositionLocalProvider(
                LocalSessionIdentity provides identity,
                LocalPublishingSources provides lazy { error("The shell must not open this source until publishing") },
            ) {
                ArtVennTheme(ArtVennAppearance.LIGHT) {
                    ShellScreen(state = ShellState(), onAction = { emitted = it })
                }
            }
        }
        val create = rule.onNodeWithTag("publishing-entry")
        create.assertIsNotEnabled()
        rule.runOnUiThread { identity.value = identity.value.copy(status = IdentityStatus.CONFIRMED) }
        create.assertIsEnabled().performClick()
        assertEquals(ShellAction.OpenPublishing(), emitted)
    }

    @Test
    fun theBottomBarListsTheDestinationsInWebOrder() {
        setShell()
        rule.onNodeWithContentDescription("主要内容").assertIsDisplayed()
        val lefts = listOf("首页", "讨论", "用户").map { label ->
            tab(label).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.left
        }
        assertEquals(lefts.sorted(), lefts)
        tab("首页").assertIsSelected()
    }

    @Test
    fun homeAndDiscussionTabsCarryTheWebLabels() {
        setShell()
        rule.onNodeWithContentDescription("首页内容范围").assertExists()
        listOf("发现", "时间轴", "碑刻", "书帖").forEach { tab(it).assertExists() }
        tab("发现").assertIsSelected()
        rule.onNodeWithContentDescription("打开搜索").assertIsDisplayed()

        tab("讨论").performClick()
        rule.onNodeWithContentDescription("讨论内容范围").assertExists()
        listOf("近闻", "话题", "专题").forEach { tab(it).assertExists() }
        tab("近闻").assertIsSelected()
        rule.onNodeWithContentDescription("打开搜索").assertIsDisplayed()
    }

    @Test
    fun aFeedOtherThanDiscoverIsComposedOnlyOnceOpened() {
        setShell()
        // Only 发现's loading line exists at launch.
        rule.onAllNodesWithText("正在加载…").assertCountEquals(1)
        tab("碑刻").performClick()
        rule.waitForIdle()
        assertEquals(HomeFeed.INSCRIPTIONS, state.homeFeed)
        // 发现 is two positions away, so only the selected page's placeholder is retained.
        rule.onAllNodesWithText("正在加载…").assertCountEquals(1)
    }

    @Test
    fun timelineAndEditorialTabsOpenTheirReadingDestinations() {
        setShell()
        tab("时间轴").performClick()
        rule.waitForIdle()
        assertEquals(HomeFeed.TIMELINE, state.homeFeed)
        rule.onAllNodesWithText("尚未开放").assertCountEquals(0)

        tab("讨论").performClick()
        rule.waitForIdle()
        for ((label, destination) in listOf("近闻" to DiscussionTab.NEWS, "专题" to DiscussionTab.TOPICS)) {
            tab(label).performClick()
            rule.waitForIdle()
            assertEquals(destination, state.discussionTab)
        }
    }

    @Test
    fun theUserDestinationShowsTheSettingsEntryOverTheGuestPage() {
        setShell()
        tab("用户").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("用户主页").assertExists()
        rule.onNodeWithContentDescription("主页管理").assertExists()
        rule.onNodeWithContentDescription("设置").assertIsDisplayed()
        rule.onNodeWithContentDescription("打开搜索").assertIsDisplayed()
        // N11: the guest page replaces the A1 interim body; A2b B01: its 登录 opens the sign-in layer.
        rule.onNodeWithText("访客").assertIsDisplayed()
        listOf("作品", "收藏", "喜欢", "历史").forEach { tab(it).assertExists() }
        rule.onNodeWithText("暂无可显示的内容").assertIsDisplayed()
        rule.onAllNodesWithText("尚未开放").assertCountEquals(0)
        rule.onNodeWithText("登录").performClick()
        rule.waitForIdle()
        assertEquals(ShellLayer.SignIn(), state.topLayer)
    }

    @Test
    fun switchingDestinationsKeepsEachDestinationsState() {
        setShell()
        tab("碑刻").performClick()
        tab("讨论").performClick()
        tab("专题").performClick()
        tab("用户").performClick()
        tab("首页").performClick()
        rule.waitForIdle()
        tab("碑刻").assertIsSelected()
        tab("讨论").performClick()
        rule.waitForIdle()
        tab("专题").assertIsSelected()
    }

    @Test
    fun settingsOpensFromTheUserEntryAndBackClosesIt() {
        setShell()
        tab("用户").performClick()
        rule.onNodeWithContentDescription("设置").performClick()
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.Settings()), state.layers)
        // The layer is the only thing exposed: its title, not the shell beneath.
        rule.onNodeWithText("设置").assertIsDisplayed()
        rule.onNodeWithContentDescription("主要内容").assertDoesNotExist()

        useKeyboard()
        pressBack()
        assertEquals(emptyList<ShellLayer>(), state.layers)
        assertEquals(Destination.USER, state.destination)
        // Focus returns to the opener.
        rule.onNodeWithContentDescription("设置").assertIsFocused()
    }

    @Test
    fun backFromDiscussionReturnsHomeAndBareHomeLeavesTheApp() {
        setShell()
        assertFalse(rule.activity.onBackPressedDispatcher.hasEnabledCallbacks())
        tab("讨论").performClick()
        rule.waitForIdle()
        assertTrue(rule.activity.onBackPressedDispatcher.hasEnabledCallbacks())
        pressBack()
        assertEquals(Destination.HOME, state.destination)
        tab("首页").assertIsSelected()
        assertFalse(rule.activity.onBackPressedDispatcher.hasEnabledCallbacks())
    }

    @Test
    fun searchThenDetailThenBackReturnsToSearch() {
        setShell()
        rule.onNodeWithContentDescription("打开搜索").performClick()
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.Search), state.layers)
        rule.runOnUiThread { state = ShellReducer.reduce(state, ShellAction.OpenDetail("catalog-one")) }
        rule.waitForIdle()
        pressBack()
        assertEquals(listOf<ShellLayer>(ShellLayer.Search), state.layers)
        useKeyboard()
        pressBack()
        assertEquals(emptyList<ShellLayer>(), state.layers)
        rule.onNodeWithContentDescription("打开搜索").assertIsFocused()
    }

    @Test
    fun theShellRendersRestoredLayersAndTabs() {
        setShell(
            ShellState(
                homeFeed = HomeFeed.CALLIGRAPHY,
                openedHomeFeeds = setOf(HomeFeed.DISCOVER, HomeFeed.CALLIGRAPHY),
                layers = listOf(ShellLayer.Settings()),
            ),
        )
        rule.onNodeWithText("设置").assertIsDisplayed()
        pressBack()
        tab("书帖").assertIsSelected()
        tab("首页").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }
}
