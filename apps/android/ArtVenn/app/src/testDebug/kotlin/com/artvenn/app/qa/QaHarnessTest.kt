package com.artvenn.app.qa

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.catalog.LocalListSources
import com.artvenn.app.detail.LocalDetailSources
import com.artvenn.app.media.ImageSlotState
import com.artvenn.app.media.ImageSlotStateKey
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.app.search.LocalSearchSources
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.reading.HomeFeed
import java.io.File
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The QA harness feeds the product screens (M32): the Web QA scenarios reach 碑刻, 书帖 with the
 * synthetic 墨迹 and 拓本 classification, Detail and Search through the product composition, and the
 * QA media load from the debug assets through the product image pipeline (the intentionally missing
 * one fails), without a network.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QaHarnessTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun asset(name: String) = File("src/debug/assets/qa/$name").readText()

    private val fixtures = QaFixtures.decode(asset("scenarios.json"), asset("details.json"), asset("search.json"))

    private var shell by mutableStateOf(ShellState())

    private fun harness(scenario: QaCatalogScenario, vararg actions: ShellAction) {
        val sources = QaSources(fixtures, scenario, { null }, { emptyFlow() })
        val images = lazyOf(QaMedia.pipeline(ApplicationProvider.getApplicationContext()))
        shell = actions.fold(ShellState()) { state, action -> ShellReducer.reduce(state, action) }
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(
                    LocalImagePipeline provides images,
                    LocalListSources provides lazyOf(sources.list),
                    LocalDetailSources provides lazyOf(sources.detail),
                    LocalSearchSources provides lazyOf(sources.search),
                ) {
                    ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
                }
            }
        }
    }

    private fun count(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().size

    /** The nodes showing [text] inside the window (the pager composes its other pages beside it). */
    private fun onScreen(text: String): Int {
        val width = rule.onRoot().fetchSemanticsNode().size.width
        // Unclipped positions: a clipped off-screen node would collapse onto the window edge.
        return rule.onAllNodesWithText(text).fetchSemanticsNodes().count { node ->
            node.positionInRoot.x >= 0f && node.positionInRoot.x + node.size.width <= width
        }
    }

    private fun await(condition: () -> Boolean) {
        try {
            rule.waitUntil(WAIT_MS, condition)
        } catch (timeout: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError(rule.onRoot().printToString(), timeout)
        }
    }

    private fun slots(state: ImageSlotState) =
        rule.onAllNodes(SemanticsMatcher.expectValue(ImageSlotStateKey, state)).fetchSemanticsNodes().size

    private fun tab(label: String) = rule.onNode(
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab).and(
            SemanticsMatcher("text is $label") { node ->
                node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text == label }
            },
        ),
    )

    @Test
    fun `Visual fills 碑刻 with the QA cards and their media from the debug assets`() {
        harness(QaCatalogScenario.VISUAL, ShellAction.SelectHomeFeed(HomeFeed.INSCRIPTIONS))
        await { count("甲刻（视觉 QA 合成）") > 0 }
        await { slots(ImageSlotState.SHOWN) > 0 }
        assertEquals(0, slots(ImageSlotState.FAILED))
    }

    @Test
    fun `书帖 renders the public all-items feed with the synthetic cards`() {
        harness(QaCatalogScenario.VISUAL, ShellAction.SelectHomeFeed(HomeFeed.CALLIGRAPHY))
        await { count("甲帖（视觉 QA 合成）") > 0 }
        await { onScreen("甲帖（视觉 QA 合成）") == 1 }
        assertEquals(0, count("墨迹"))
        assertEquals(0, count("拓本"))
    }

    @Test
    fun `Small populated displays a calligraphy record without a Detail`() {
        harness(QaCatalogScenario.SMALL_POPULATED, ShellAction.SelectHomeFeed(HomeFeed.CALLIGRAPHY))
        await { count("QA 场景书帖（合成无图）") > 0 }
        shell = ShellReducer.reduce(shell, ShellAction.OpenDetail("qa-scenario-calligraphy-no-media"))
        await { count("未找到这项资料") == 1 }
    }

    @Test
    fun `Unavailable shows the failure once in the public calligraphy feed`() {
        harness(QaCatalogScenario.UNAVAILABLE, ShellAction.SelectHomeFeed(HomeFeed.CALLIGRAPHY))
        await { count("档案服务暂时不可用") == 1 }
    }

    @Test
    fun `Detail shows the failing medium as a load failure`() {
        harness(QaCatalogScenario.EMPTY, ShellAction.OpenDetail("qa-visual-inscription-12"))
        await { slots(ImageSlotState.FAILED) == 1 }
        rule.onNodeWithContentDescription("图像无法加载：损坏媒体碑刻（视觉 QA 合成）合成图像").assertExists()
        assertEquals(0, slots(ImageSlotState.SHOWN))
    }

    @Test
    fun `the switcher opens the harness with the chosen Search and Catalog scenarios`() {
        var opened: Pair<QaCatalogScenario, QaSearchScenarioName>? = null
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) { QaScenarioChooser { catalog, search -> opened = catalog to search } }
        }
        rule.onNodeWithText("由于艺 QA").assertExists()
        rule.onNodeWithText("Search typing").performClick()
        rule.onNodeWithText("Small populated").performClick()
        assertEquals(QaCatalogScenario.SMALL_POPULATED to QaSearchScenarioName.TYPING, opened)
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
