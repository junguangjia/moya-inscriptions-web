package com.artvenn.app.settings

import android.content.Intent
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.artvenn.app.PreferenceTheme
import com.artvenn.app.catalog.CATALOG_GRID_TAG
import com.artvenn.app.catalog.FakeListSources
import com.artvenn.app.catalog.LocalListSources
import com.artvenn.app.catalog.discoveryPage
import com.artvenn.app.catalog.inscription
import com.artvenn.app.catalog.Answer
import com.artvenn.app.data.DevicePreferenceStore
import com.artvenn.app.data.PublicApiAccess
import com.artvenn.app.data.PublicSettingsSources
import com.artvenn.app.discover.DISCOVER_POSTS_TAG
import com.artvenn.app.discover.FakeDiscoverSources
import com.artvenn.app.discover.LocalDiscoverSources
import com.artvenn.app.shell.Destination
import com.artvenn.app.shell.SettingsChild
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.designsystem.MotionDuration
import com.artvenn.designsystem.MotionEasing
import com.artvenn.model.InterestDimension
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.InterestChoices
import com.artvenn.reading.ThemePreference
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The Settings layer's semantics tree and state (M06 to M10, D26, M30 motion). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsScreenTest {
    @Test
    fun storageCanOpenOnlyTheOrdinaryComposerAndBackReturnsToStorage() {
        val storage = ShellState(destination = Destination.USER, layers = listOf(ShellLayer.Settings(SettingsChild.STORAGE)))
        assertEquals(storage, ShellReducer.reduce(storage, ShellAction.OpenPublishing(editDraftId = "another")))
        val opened = ShellReducer.reduce(storage, ShellAction.OpenPublishing())
        assertEquals(ShellLayer.Publishing(), opened.topLayer)
        assertEquals(storage, ShellReducer.reduce(opened, ShellAction.Back))
    }

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val directory: File = Files.createTempDirectory("artvenn-settings").toFile()

    @After
    fun cleanUp() {
        directory.deleteRecursively()
    }

    private var shell by mutableStateOf(ShellState())
    private var inputModes: InputModeManager? = null

    private val guestSettings = ShellState(destination = Destination.USER, layers = listOf(ShellLayer.Settings()))

    private fun dispatch(action: ShellAction) {
        rule.runOnUiThread { shell = ShellReducer.reduce(shell, action) }
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    /** The shell on fake sources; 发现 and the lists share the Settings preference flow. */
    private fun shellWith(
        settings: FakeSettingsSources,
        initial: ShellState = guestSettings,
        discover: FakeDiscoverSources? = null,
        lists: FakeListSources? = null,
    ) {
        shell = initial
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(
                    LocalSettingsSources provides lazyOf(settings),
                    LocalDiscoverSources provides discover?.let { lazyOf(it) },
                    LocalListSources provides lists?.let { lazyOf(it) },
                ) {
                    inputModes = LocalInputModeManager.current
                    ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
                }
            }
        }
        rule.waitForIdle()
    }

    private fun top(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot().top

    private fun scrollOffset(): Float =
        rule.onNodeWithTag(SETTINGS_SCROLLER_TAG).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()

    // The root.

    @Test
    fun backFromAppearanceReturnsKeyboardFocusToItsSettingsRow() {
        shellWith(FakeSettingsSources())
        rule.runOnUiThread { inputModes?.requestInputMode(InputMode.Keyboard) }
        val row = rule.onNodeWithTag(SETTINGS_DISPLAY_TAG)
        row.performSemanticsAction(SemanticsActions.RequestFocus)
        row.assertIsFocused()
        row.performClick()
        assertEquals(ShellLayer.Settings(SettingsChild.DISPLAY), shell.topLayer)
        pressBack()
        rule.onNodeWithTag(SETTINGS_DISPLAY_TAG).assertIsFocused()
    }

    /** Without a session (no account sources) the root shows the device rows only; the B28 rows are in AccountSettingsScreenTest. */
    @Test
    fun withoutASessionTheRootShowsTheDeviceRowsInWebOrder() {
        shellWith(FakeSettingsSources())
        rule.onNodeWithText("设置").assertIsDisplayed()
        val order = listOf("偏好", "外观", "推荐", "个性化推荐", "兴趣方向", "帮助与规则", "服务条款与社区规则", "举报与申诉说明")
        val tops = order.map(::top)
        assertEquals("rows follow the Web's order", tops.sorted(), tops)
        assertEquals(tops.size, tops.toSet().size)
        for (absent in listOf("隐私", "列表隐私", "已屏蔽账户", "账户", "账号与安全", "切换账号", "我的举报与申诉", "编辑信息", "反馈与建议", "登录后管理账户设置", "隐私政策")) {
            rule.onNodeWithText(absent).assertDoesNotExist()
        }
        rule.onNodeWithContentDescription("返回").assertIsDisplayed()
        rule.onNodeWithText("偏好").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
    }

    @Test
    fun theDisplayRowSummarizesThemeAndLayout() {
        val settings = FakeSettingsSources()
        shellWith(settings)
        rule.onNodeWithText("浅色 · 书法模式").assertExists()
        rule.runOnUiThread { settings.preferenceFlow.value = DevicePreferences(theme = ThemePreference.SYSTEM, feedLayout = FeedLayout.DOUBLE) }
        rule.waitForIdle()
        rule.onNodeWithText("跟随系统 · 正常模式").assertExists()
    }

    @Test
    fun policyRowsOpenTheWebOriginInTheBrowser() {
        shellWith(FakeSettingsSources())
        rule.onNodeWithText("服务条款与社区规则").performScrollTo().performClick()
        val terms = shadowOf(rule.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, terms.action)
        assertEquals("$TEST_WEB_ORIGIN/policies", terms.dataString)
        assertTrue(terms.hasCategory(Intent.CATEGORY_BROWSABLE))
        rule.onNodeWithText("举报与申诉说明").performScrollTo().performClick()
        assertEquals("$TEST_WEB_ORIGIN/policies/reporting", shadowOf(rule.activity).nextStartedActivity.dataString)
    }

    @Test
    fun withoutAWebOriginThePolicyRowsAreHidden() {
        shellWith(FakeSettingsSources(policyLinks = null))
        rule.onNodeWithText("帮助与规则").assertDoesNotExist()
        rule.onNodeWithText("服务条款与社区规则").assertDoesNotExist()
        rule.onNodeWithText("举报与申诉说明").assertDoesNotExist()
        rule.onNodeWithText("兴趣方向").assertExists()
    }

    // 推荐.

    @Test
    fun theSwitchIsOnByDefaultAndOffMakesTheNextQueueRequestSendPersonalizationOff() {
        val stored = DevicePreferences(discover = DiscoverPreferences(interests = InterestChoices(era = listOf("唐"))))
        val discover = FakeDiscoverSources(total = 30, initial = stored)
        // One flow for both, as one device store backs both in the app.
        val settings = FakeSettingsSources(discover.preferenceFlow)
        shellWith(settings, initial = ShellState(), discover = discover)
        assertEquals(listOf("唐"), discover.requests.first().interests?.era)

        dispatch(ShellAction.OpenSettings)
        val switch = rule.onNodeWithText("个性化推荐")
        switch.assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
        switch.assertIsOn()
        rule.onNodeWithText("按所选兴趣优先排列发现页内容").assertExists()
        rule.onNodeWithText("已选 1 项").assertExists()
        switch.performClick()
        rule.waitForIdle()
        switch.assertIsOff()
        rule.onNodeWithText("已关闭，不再发送兴趣偏好").assertExists()
        assertTrue(!discover.preferenceFlow.value.discover.enabled)
        pressBack()
        assertEquals(emptyList<ShellLayer>(), shell.layers)

        rule.onNodeWithTag(DISCOVER_POSTS_TAG).performScrollToKey("footer")
        rule.waitForIdle()
        val next = discover.requests.last()
        assertTrue(discover.requests.size >= 2)
        assertEquals("off", next.personalization)
        assertNull(next.interests)
        assertEquals("interests stay stored", listOf("唐"), discover.preferenceFlow.value.discover.interests.era)
    }

    @Test
    fun theEditorExpandsLoadsOptionsAndKeepsAtMostTwelve() {
        val settings = FakeSettingsSources()
        settings.options = listOf(interestOption(InterestDimension.CATEGORY, "stele", "碑刻")) +
            (1..13).map { interestOption(InterestDimension.SCRIPT, "体$it") }
        shellWith(settings)
        assertEquals("options are requested only when the editor expands", 0, settings.optionRequests)
        val row = rule.onNodeWithText("兴趣方向")
        row.assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))
        row.performClick()
        rule.waitForIdle()
        assertEquals(1, settings.optionRequests)
        rule.onNodeWithText("兴趣方向").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
        rule.onNodeWithText("类别").assertExists()
        rule.onNodeWithText("书体").assertExists()
        rule.onNodeWithText("时代").assertDoesNotExist()

        // The vertical settings page and each horizontal choice row have separate scroll owners.
        rule.onNodeWithText("类别").performScrollTo()
        rule.onNodeWithText("碑刻").performScrollTo().performClick().assertIsOn()
        rule.onNodeWithText("书体").performScrollTo()
        for (index in 1..11) rule.onNodeWithText("体$index").performScrollTo().performClick().assertIsOn()
        rule.onNodeWithText("体1").assertIsOn()
        rule.onNodeWithText("体13").assertIsOff().assertIsNotEnabled()
        rule.onNodeWithText("已选 12 项").assertExists()
        rule.onNodeWithText("全部内容").assertExists()
        rule.onNodeWithText("体1").assertIsEnabled()

        rule.onNodeWithText("完成").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("类别").assertDoesNotExist()
        val stored = settings.preferenceFlow.value.discover
        rule.onNodeWithText("已选 12 项").assertExists()
        rule.onNodeWithText("全部内容").assertDoesNotExist()
        assertEquals(listOf("stele"), stored.interests.category)
        assertEquals((1..11).map { "体$it" }, stored.interests.script)
        assertTrue(stored.dismissed)

        // 清空 stores at once and keeps the editor open.
        rule.onNodeWithText("兴趣方向").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("体1").assertIsOn()
        rule.onNodeWithText("清空").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(InterestChoices.EMPTY, settings.preferenceFlow.value.discover.interests)
        rule.onNodeWithText("未限定方向").assertExists()
        rule.onNodeWithText("全部内容").assertExists()
        rule.onNodeWithText("体1").assertIsOff()
        rule.onNodeWithText("完成").assertIsEnabled()
    }

    @Test
    fun failedOptionsShowRetry() {
        val settings = FakeSettingsSources()
        settings.options = null
        shellWith(settings)
        rule.onNodeWithText("兴趣方向").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("完成").assertDoesNotExist()
        rule.onNodeWithText("读取兴趣方向失败").assertExists()
        settings.options = listOf(interestOption(InterestDimension.ERA, "唐"))
        settings.gate = CompletableDeferred()
        rule.onNodeWithText("重试").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("正在读取兴趣方向…").assertExists()
        rule.onNodeWithText("清空").assertDoesNotExist()
        rule.onNodeWithText("重试").assertDoesNotExist()
        settings.gate!!.complete(Unit)
        rule.waitForIdle()
        assertEquals(2, settings.optionRequests)
        rule.onNodeWithText("重试").assertDoesNotExist()
        rule.onNodeWithText("唐").assertExists()
    }

    // 外观.

    @Test
    fun displayListsThemeAndLayoutChoicesWithThePreviewAndHelp() {
        val settings = FakeSettingsSources()
        shellWith(settings, ShellState(destination = Destination.USER, layers = listOf(ShellLayer.Settings(SettingsChild.DISPLAY))))
        rule.onNodeWithText("外观").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val themes = listOf("跟随系统", "浅色", "深色")
        val lefts = themes.map { rule.onNodeWithText(it).getUnclippedBoundsInRoot().left }
        assertEquals("跟随系统, 浅色, 深色 in a row", lefts.sorted(), lefts)
        for (label in themes) rule.onNodeWithText(label).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
        rule.onNodeWithText("浅色").assertIsSelected()
        rule.onNodeWithText("书法模式").assertIsSelected()
        rule.onNodeWithText("正常模式").assertIsNotSelected()
        rule.onNodeWithContentDescription("书法模式示意图").assertExists()
        rule.onNodeWithText("立即生效，保存在当前设备。").assertExists()
        rule.onNodeWithText("主题").assertExists()
        rule.onNodeWithText("首页布局").assertExists()
    }

    @Test
    fun aThemeChangeAppliesAtOnceAndPersistsOnTheDevice() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val file = File(directory, "device.preferences_pb")
        val store = DevicePreferenceStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }), Dispatchers.IO)
        val sources = PublicSettingsSources(PublicApiAccess { null }, { store }, TEST_WEB_ORIGIN, Dispatchers.IO)
        shell = ShellState(destination = Destination.USER, layers = listOf(ShellLayer.Settings(SettingsChild.DISPLAY)))
        rule.setContent {
            PreferenceTheme(store.preferences, DevicePreferences()) {
                ThemeProbe()
                CompositionLocalProvider(LocalSettingsSources provides lazyOf(sources)) {
                    ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
                }
            }
        }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(LIGHT_PROBE).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("深色").performClick()
        rule.waitUntil(5_000) { rule.onAllNodesWithTag(DARK_PROBE).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("深色").assertIsSelected()

        // A new process reads the stored theme from the same file.
        scope.cancel()
        Thread.sleep(50)
        val again = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val reopened = DevicePreferenceStore(PreferenceDataStoreFactory.create(scope = again, produceFile = { file }), Dispatchers.IO)
            assertEquals(ThemePreference.DARK, runBlocking { reopened.preferences.first() }.theme)
        } finally {
            again.cancel()
        }
    }

    @Test
    fun followSystemTracksTheNightModeLive() {
        val first = DevicePreferences(theme = ThemePreference.SYSTEM)
        val preferences = MutableStateFlow(first)
        var night by mutableStateOf(false)
        rule.setContent {
            val base = LocalConfiguration.current
            val configuration = Configuration(base).apply {
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
            }
            CompositionLocalProvider(LocalConfiguration provides configuration) {
                PreferenceTheme(preferences, first) { ThemeProbe() }
            }
        }
        rule.onNodeWithTag(LIGHT_PROBE).assertExists()
        night = true
        rule.waitForIdle()
        rule.onNodeWithTag(DARK_PROBE).assertExists()
        // An explicit 浅色 ignores the system setting.
        rule.runOnUiThread { preferences.value = DevicePreferences(theme = ThemePreference.LIGHT) }
        rule.waitForIdle()
        rule.onNodeWithTag(LIGHT_PROBE).assertExists()
        night = false
        rule.runOnUiThread { preferences.value = DevicePreferences(theme = ThemePreference.SYSTEM) }
        rule.waitForIdle()
        rule.onNodeWithTag(LIGHT_PROBE).assertExists()
    }

    @Test
    fun aLayoutChangeFlipsDiscoverAtOnceWhileInscriptionsStayTwoColumn() {
        val discover = FakeDiscoverSources()
        val settings = FakeSettingsSources(discover.preferenceFlow)
        val lists = FakeListSources()
        lists.discoverAnswers += Answer.Value(discoveryPage(inscription("a"), inscription("b")))
        shellWith(settings, initial = ShellState(), discover = discover, lists = lists)
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).assertExists()

        dispatch(ShellAction.OpenSettings)
        dispatch(ShellAction.OpenSettingsChild(SettingsChild.DISPLAY))
        rule.onNodeWithText("正常模式").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("正常模式").assertIsSelected()
        rule.onNodeWithContentDescription("正常模式示意图").assertExists()
        assertEquals("stored on the device", listOf(FeedLayout.DOUBLE), settings.layoutWrites.toList())
        pressBack()
        pressBack()
        assertEquals(emptyList<ShellLayer>(), shell.layers)
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).assertDoesNotExist()
        rule.onNodeWithTag(CATALOG_GRID_TAG).assertExists()

        // 碑刻 stays two-column whatever the setting.
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab).and(hasText("碑刻"))).performClick()
        rule.waitForIdle()
        for (layout in listOf(FeedLayout.DOUBLE, FeedLayout.SINGLE)) {
            rule.runOnUiThread { discover.preferenceFlow.value = DevicePreferences(feedLayout = layout) }
            rule.waitForIdle()
            val a = rule.onNodeWithContentDescription("打开合成碑刻a").getUnclippedBoundsInRoot()
            val b = rule.onNodeWithContentDescription("打开合成碑刻b").getUnclippedBoundsInRoot()
            assertEquals(a.top, b.top)
            assertTrue(b.left > a.right)
        }
    }

    // Navigation and motion.

    @Test
    @Config(qualifiers = "w320dp-h360dp")
    fun childBackRestoresTheRootScrollAndBackThenClosesSettings() {
        shellWith(FakeSettingsSources())
        rule.onNodeWithTag(SETTINGS_SCROLLER_TAG).performScrollToNode(hasText("举报与申诉说明"))
        rule.waitForIdle()
        val offset = scrollOffset()
        assertTrue("the root scrolled", offset > 0f)

        rule.onNodeWithText("外观").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.Settings(SettingsChild.DISPLAY)), shell.layers)
        rule.onNodeWithText("主题").assertExists()
        assertEquals("a child opens at its top", 0f, scrollOffset())

        pressBack()
        assertEquals(listOf<ShellLayer>(ShellLayer.Settings()), shell.layers)
        rule.onNodeWithText("个性化推荐").assertExists()
        assertEquals(offset, scrollOffset())

        // The header's 返回 steps back the same way; on the root it closes Settings.
        rule.onNodeWithText("外观").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithContentDescription("返回").performClick()
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.Settings()), shell.layers)
        pressBack()
        assertEquals(emptyList<ShellLayer>(), shell.layers)
        assertEquals(Destination.USER, shell.destination)
    }

    @Test
    fun visitingAChildCollapsesTheInterestEditor() {
        val settings = FakeSettingsSources()
        settings.options = listOf(interestOption(InterestDimension.ERA, "唐"))
        shellWith(settings)
        rule.onNodeWithText("兴趣方向").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("唐").assertExists()
        rule.onNodeWithText("外观").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        pressBack()
        rule.onNodeWithText("兴趣方向").assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))
        rule.onNodeWithText("唐").assertDoesNotExist()
    }

    @Test
    fun childViewsEnterFromTheRightAndReturnFromTheLeftUnlessMotionIsReduced() {
        val forward = settingsPageEntrance(SettingsPageDirection.FORWARD, reducedMotion = false)!!
        assertEquals(20.dp, forward.offset)
        assertEquals(MotionDuration.NORMAL.millis, forward.durationMillis)
        assertEquals(200, forward.durationMillis)
        assertEquals(MotionEasing.STANDARD.easing, forward.easing)
        assertEquals((-20).dp, settingsPageEntrance(SettingsPageDirection.BACK, reducedMotion = false)!!.offset)
        assertNull("the first page shows at once", settingsPageEntrance(SettingsPageDirection.NONE, reducedMotion = false))
        assertNull(settingsPageEntrance(SettingsPageDirection.FORWARD, reducedMotion = true))
        assertNull(settingsPageEntrance(SettingsPageDirection.BACK, reducedMotion = true))
    }

    @Test
    fun theDirectionFollowsTheNavigationDepthNotTheChild() {
        // Forward: the root to a child, a child to the factor flow, and a sibling page.
        assertEquals(SettingsPageDirection.FORWARD, settingsPageDirection(null, SettingsChild.SECURITY))
        assertEquals(SettingsPageDirection.FORWARD, settingsPageDirection(SettingsChild.SECURITY, SettingsChild.FACTOR))
        assertEquals(SettingsPageDirection.FORWARD, settingsPageDirection(null, SettingsChild.FACTOR))
        assertEquals(SettingsPageDirection.FORWARD, settingsPageDirection(SettingsChild.PRIVACY, SettingsChild.ACCOUNTS))
        // Back to the parent: the factor flow to 账号与安全 (返回, 取消, completion, 返回并重新验证).
        assertEquals(SettingsPageDirection.BACK, settingsPageDirection(SettingsChild.FACTOR, SettingsChild.SECURITY))
        assertEquals((-20).dp, settingsPageEntrance(settingsPageDirection(SettingsChild.FACTOR, SettingsChild.SECURITY), reducedMotion = false)!!.offset)
        // Back to the root: from a child, from the factor flow (the account-scoped reset).
        assertEquals(SettingsPageDirection.BACK, settingsPageDirection(SettingsChild.DISPLAY, null))
        assertEquals(SettingsPageDirection.BACK, settingsPageDirection(SettingsChild.FACTOR, null))
        assertEquals(SettingsPageDirection.NONE, settingsPageDirection(SettingsChild.SECURITY, SettingsChild.SECURITY))
        assertEquals(listOf(0, 1, 1, 1, 1, 1, 1, 1, 2), listOf<SettingsChild?>(null, *SettingsChild.entries.filter { it != SettingsChild.FACTOR }.toTypedArray(), SettingsChild.FACTOR).map(::settingsPageDepth))
    }

    private companion object {
        const val LIGHT_PROBE = "probe-light"
        const val DARK_PROBE = "probe-dark"
    }
}

/** Marks the resolved theme in the semantics tree. */
@Composable
private fun ThemeProbe() {
    val dark = ArtVennDesign.isDark
    Box(Modifier.testTag(if (dark) "probe-dark" else "probe-light"))
}
