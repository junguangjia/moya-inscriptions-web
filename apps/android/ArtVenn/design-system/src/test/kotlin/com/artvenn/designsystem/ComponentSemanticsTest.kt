package com.artvenn.designsystem

import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Synthetic labels: the product strings live in the app's resources; these mirror the
// Web's aria labels so the assertions read like the parity rows.
private val Destinations = listOf(
    ArtVennDestination("home", "首页", ArtVennDestinationIcons.Home),
    ArtVennDestination("discussion", "讨论", ArtVennDestinationIcons.Discussion),
    ArtVennDestination("user", "用户", ArtVennDestinationIcons.User),
)
private val HomeTabs = listOf(
    ArtVennTopTab("discover", "发现"),
    ArtVennTopTab("timeline", "时间轴", ArtVennTabIcons.Timeline),
    ArtVennTopTab("inscriptions", "碑刻", ArtVennTabIcons.Inscriptions),
    ArtVennTopTab("calligraphy", "书帖", ArtVennTabIcons.Calligraphy),
)

private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ComponentSemanticsTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    @Config(qualifiers = "sw700dp-w900dp-h700dp-mdpi")
    fun tabletDockUsesTheWebWidthAndKeepsAllDestinationsAccessible() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ArtVennBottomBar(
                    destinations = Destinations,
                    selectedIndex = 0,
                    onSelect = {},
                    minimized = false,
                    onExpand = {},
                    navigationLabel = "主要内容",
                    glassMode = GlassMode.FALLBACK,
                    tablet = isArtVennTabletWindow(),
                )
            }
        }
        val rail = rule.onNodeWithContentDescription("主要内容").fetchSemanticsNode().boundsInRoot
        assertEquals(480f, rail.width, 1f)
        assertEquals(56f, rail.height, 1f)
        for (label in listOf("首页", "讨论", "用户")) {
            rule.onNodeWithText(label).assert(role(Role.Tab)).assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    @Config(qualifiers = "sw393dp-w873dp-h393dp-land-mdpi")
    fun landscapePhoneRetainsThePhoneDock() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ArtVennBottomBar(
                    destinations = Destinations,
                    selectedIndex = 0,
                    onSelect = {},
                    minimized = false,
                    onExpand = {},
                    navigationLabel = "主要内容",
                    glassMode = GlassMode.FALLBACK,
                    tablet = isArtVennTabletWindow(),
                )
            }
        }
        val rail = rule.onNodeWithContentDescription("主要内容").fetchSemanticsNode().boundsInRoot
        assertEquals(520f, rail.width, 1f)
        assertEquals(60f, rail.height, 1f)
    }

    @Test
    fun bottomBarListsTheDestinationsInWebOrderWithSelection() {
        val selections = mutableListOf<Int>()
        var selected by mutableStateOf(0)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ArtVennBottomBar(
                    destinations = Destinations,
                    selectedIndex = selected,
                    onSelect = { selections += it; selected = it },
                    minimized = false,
                    onExpand = { error("not minimized") },
                    navigationLabel = "主要内容",
                    glassMode = GlassMode.FALLBACK,
                )
            }
        }
        rule.onNodeWithContentDescription("主要内容").assertIsDisplayed()
        val labels = listOf("首页", "讨论", "用户")
        val lefts = labels.map { label ->
            val tabBounds = rule.onNodeWithText(label)
                .assert(role(Role.Tab))
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
                .fetchSemanticsNode().boundsInRoot
            val labelBounds = rule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertEquals(tabBounds.center.x, labelBounds.center.x, 1f)
            tabBounds.left
        }
        assertEquals(lefts.sorted(), lefts)
        rule.onNodeWithText("首页").assertIsSelected()
        rule.onNodeWithText("讨论").assertIsNotSelected()
        rule.onNodeWithText("首页").performClick() // no reselect handler installed
        rule.onNodeWithText("讨论").performClick()
        assertEquals(listOf(1), selections)
        rule.onNodeWithText("讨论").assertIsSelected()
        rule.onNodeWithText("首页").assertIsNotSelected()
    }

    @Test
    fun minimizedBarKeepsOnlyTheSelectedEntryAndExpandsOnActivation() {
        var expanded = 0
        var reselected = 0
        val selections = mutableListOf<Int>()
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ArtVennBottomBar(
                    destinations = Destinations,
                    selectedIndex = 1,
                    onSelect = { selections += it },
                    minimized = true,
                    onExpand = { expanded += 1 },
                    onReselect = { reselected++ },
                    navigationLabel = "主要内容",
                    glassMode = GlassMode.FALLBACK,
                )
            }
        }
        rule.onAllNodesWithText("首页").assertCountEquals(0)
        rule.onAllNodesWithText("用户").assertCountEquals(0)
        rule.onNodeWithContentDescription("讨论").assertIsSelected().assertHeightIsAtLeast(44.dp).performClick()
        assertEquals(1, expanded)
        assertEquals(1, reselected)
        assertTrue(selections.isEmpty())
    }

    @Test
    fun dockTouchesDoNotAttachTheInheritedIndication() {
        var attachedIndications = 0
        val inheritedIndication = object : IndicationNodeFactory {
            override fun create(interactionSource: InteractionSource): DelegatableNode {
                attachedIndications++
                return object : Modifier.Node() {}
            }

            override fun equals(other: Any?): Boolean = this === other
            override fun hashCode(): Int = System.identityHashCode(this)
        }
        var selected by mutableStateOf(0)
        var minimized by mutableStateOf(false)
        var expanded = 0
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalIndication provides inheritedIndication) {
                    ArtVennBottomBar(
                        destinations = Destinations,
                        selectedIndex = selected,
                        onSelect = { selected = it },
                        minimized = minimized,
                        onExpand = { expanded++ },
                        navigationLabel = "主要内容",
                        glassMode = GlassMode.FALLBACK,
                    )
                }
            }
        }

        rule.onNodeWithText("讨论").performTouchInput {
            down(center)
            advanceEventTime(400)
            up()
        }
        rule.onNodeWithText("讨论").assertIsSelected()
        rule.runOnIdle { minimized = true }
        rule.onNodeWithContentDescription("讨论").performTouchInput {
            down(center)
            advanceEventTime(400)
            up()
        }
        rule.runOnIdle {
            assertEquals(1, expanded)
            assertEquals(0, attachedIndications)
        }
    }

    @Test
    fun topTabsExposeTabsSelectionAndTargets() {
        val selections = mutableListOf<Int>()
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ArtVennTopTabs(
                    tabs = HomeTabs,
                    selectedIndex = 0,
                    progress = { 0f },
                    onSelect = { selections += it },
                    tabListLabel = "首页内容范围",
                )
            }
        }
        rule.onNodeWithContentDescription("首页内容范围").assertIsDisplayed()
        for (label in listOf("发现", "时间轴", "碑刻", "书帖")) {
            rule.onNodeWithText(label)
                .assert(role(Role.Tab))
                .assertHeightIsAtLeast(48.dp)
                .assertWidthIsAtLeast(48.dp)
        }
        rule.onNodeWithText("发现").assertIsSelected()
        rule.onNodeWithText("书帖").assertIsNotSelected().performClick()
        assertEquals(listOf(3), selections)
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-mdpi")
    fun addingTheFilterRetainsTheLastTabTargetWhenTheStripMustScroll() {
        var width by mutableStateOf(256.dp)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                Box {
                    ArtVennTopTabs(
                        tabs = HomeTabs,
                        selectedIndex = 3,
                        progress = { 3f },
                        onSelect = {},
                        tabListLabel = "首页内容范围",
                        modifier = Modifier.size(width, 48.dp),
                        compactWhenNarrow = true,
                    )
                }
            }
        }
        for (next in listOf(212.dp, 172.dp, 256.dp)) {
            rule.runOnIdle { width = next }
            rule.waitForIdle()
            val last = rule.onNodeWithText("书帖").assertIsSelected().assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val bounds = last.fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.left >= -1f && bounds.right <= next.value + 1f)
            assertTrue(bounds.width >= 48f)
        }
    }

    @Test
    fun topTabSelectionDoesNotFollowMidSwipeProgress() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ArtVennTopTabs(
                    tabs = HomeTabs,
                    selectedIndex = 0,
                    progress = { 0.5f },
                    onSelect = {},
                    tabListLabel = "首页内容范围",
                )
            }
        }
        rule.onNodeWithText("发现").assertIsSelected()
        rule.onNodeWithText("时间轴").assertIsNotSelected()
    }

    @Test
    fun headerButtonsCarryTheWebLabelsAndA48dpTarget() {
        var opened = 0
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                androidx.compose.foundation.layout.Row {
                ArtVennHeaderIconButton(
                    icon = ArtVennIcons.Search,
                    contentDescription = "打开搜索",
                    onClick = { opened += 1 },
                    glassMode = GlassMode.FALLBACK,
                )
                ArtVennHeaderIconButton(
                    icon = ArtVennIcons.Settings,
                    contentDescription = "设置",
                    onClick = {},
                    style = HeaderIconButtonStyle.TINTED,
                    glassMode = GlassMode.HIGH_CONTRAST,
                )
                }
            }
        }
        rule.onNodeWithContentDescription("打开搜索")
            .assert(role(Role.Button))
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, opened)
        rule.onNodeWithContentDescription("设置").assert(role(Role.Button)).assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun stateMessagesAnnounceAndRetry() {
        var retries = 0
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                androidx.compose.foundation.layout.Column {
                    ArtVennLoadingLine("正在加载…")
                    ArtVennEmptyLine("没有符合条件的内容")
                    ArtVennErrorLine("档案服务暂时不可用", "重试", onRetry = { retries += 1 })
                    ArtVennInterimState("尚未开放", "这部分内容将在后续版本中提供。")
                }
            }
        }
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        rule.onNodeWithText("正在加载…").assert(polite)
        rule.onNodeWithText("没有符合条件的内容").assert(polite)
        rule.onNodeWithText("档案服务暂时不可用")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        rule.onNodeWithText("重试").assert(role(Role.Button)).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, retries)
        rule.onNodeWithText("尚未开放").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("这部分内容将在后续版本中提供。").assertIsDisplayed()
    }

    @Test
    fun mediaBadgesNameTheLivePhotoAndShowTheProvince() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                ArtVennCardFrame {
                    ArtVennMediaSlot(aspectRatio = 0.75f, placeholderColor = "#4a4038") {
                        ArtVennLiveBadge(text = "LIVE", contentDescription = "实况照片")
                        ArtVennProvinceBadge(province = "山东省")
                    }
                    ArtVennCardBody { }
                }
                ArtVennPostFrame {
                    ArtVennMediaSlot(aspectRatio = 1f, placeholderColor = null, surface = MediaSlotSurface.STAGE) {
                        ArtVennProvinceBadge(province = " ")
                    }
                }
            }
        }
        rule.onNodeWithContentDescription("实况照片").assert(role(Role.Image))
        rule.onAllNodesWithText("LIVE").assertCountEquals(0)
        rule.onNodeWithText("山东").assertIsDisplayed()
        rule.onAllNodesWithText("山东省").assertCountEquals(0)
    }

    @Test
    fun postFrameBleedsAcrossThePanelPadding() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                Box(Modifier.size(width = 300.dp, height = 400.dp)) {
                    ArtVennPostFrame {
                        ArtVennMediaSlot(aspectRatio = 1f, placeholderColor = null) {
                            ArtVennLiveBadge(text = "LIVE", contentDescription = "实况照片")
                        }
                    }
                }
            }
        }
        val badge = rule.onNodeWithContentDescription("实况照片").fetchSemanticsNode().boundsInRoot
        // The slot starts 8 dp left of the panel; the badge sits 8 dp inside the slot.
        with(rule.density) { assertEquals(0f, badge.left, 1f) }
    }

    @Test
    fun blurGlassComposesOverAMarkedBackdrop() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.DARK) {
                val backdrop = rememberGlassBackdrop()
                Box(Modifier.size(width = 390.dp, height = 844.dp)) {
                    ArtVennPaperSurface(Modifier.matchParentSize().glassBackdropSource(backdrop)) {
                        ArtVennLoadingLine("正在加载…")
                    }
                    ArtVennBottomBar(
                        destinations = Destinations,
                        selectedIndex = 2,
                        onSelect = {},
                        minimized = false,
                        onExpand = {},
                        navigationLabel = "主要内容",
                        modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
                        glassMode = GlassMode.BLUR,
                        backdrop = backdrop,
                    )
                }
            }
        }
        rule.onNodeWithText("用户").assertIsSelected().assertIsDisplayed()
        rule.onNodeWithText("正在加载…").assertIsDisplayed()
    }
}
