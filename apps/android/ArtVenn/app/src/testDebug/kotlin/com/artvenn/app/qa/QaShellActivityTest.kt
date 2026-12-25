package com.artvenn.app.qa

import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The harness activity applies the chosen scenarios before its first frame (M32). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QaShellActivityTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    // -1 until the activity has set its content (after the fixtures are read off the main thread).
    private fun count(text: String) = runCatching { rule.onAllNodesWithText(text).fetchSemanticsNodes().size }.getOrDefault(-1)

    private fun launch(catalog: QaCatalogScenario, search: QaSearchScenarioName) =
        ActivityScenario.launch<QaShellActivity>(QaShellActivity.intent(ApplicationProvider.getApplicationContext(), catalog, search))

    @Test
    fun `Search empty opens Search with its keyword submitted and the empty state`() {
        launch(QaCatalogScenario.VISUAL, QaSearchScenarioName.EMPTY).use {
            rule.waitUntil(WAIT_MS) { count("没有找到相关内容") == 1 }
            rule.waitUntil(WAIT_MS) { count("未收录题刻") == 1 }
        }
    }

    @Test
    fun `Search default keeps Search closed and opens 首页 on the scenario's 碑刻`() {
        launch(QaCatalogScenario.SMALL_POPULATED, QaSearchScenarioName.DEFAULT).use {
            rule.waitUntil(WAIT_MS) { count("QA 场景碑刻（合成）") > 0 }
            rule.waitUntil(WAIT_MS) { count("没有找到相关内容") == 0 }
        }
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
