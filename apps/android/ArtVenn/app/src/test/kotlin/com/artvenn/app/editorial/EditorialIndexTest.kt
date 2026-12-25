package com.artvenn.app.editorial

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.artvenn.app.data.ScriptedBackend
import com.artvenn.app.data.sessionGraph
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-mdpi")
class EditorialIndexTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val path = "/v1/community/editorial/articles"
    private val date = "2026-12-01T00:00:00Z"
    private val article = """{"items":[{"id":"article-${"a".repeat(32)}","presentation":"news","title":"首篇近闻",
        "subtitle":null,"summary":null,"section":null,"issue":null,"byline":"署名","cover":null,
        "firstPublishedAt":"$date","publishedAt":"$date","updatedAt":"$date"}],"page":1,"pageSize":12,"total":1,"totalPages":1}"""

    private fun await(text: String) {
        rule.waitUntil(5_000) { rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun populatedPageReopensImmediatelyAndExplicitPullReplacesIt() {
        val backend = ScriptedBackend()
        val graph = sessionGraph(backend)
        val mounted = mutableStateOf(true)
        val active = mutableStateOf(false)
        backend.answer(path, 200, article)
        backend.answer(path, 200, article.replace("首篇近闻", "最新文章"))
        backend.answer(path, 200, """{"items":[],"page":1,"pageSize":12,"total":0,"totalPages":0}""")
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalEditorialSources provides graph.editorialSourcesHandle) {
                    if (mounted.value) EditorialIndex(false, active.value, PaddingValues()) {}
                }
            }
        }
        rule.runOnIdle {
            assertEquals(0, backend.calls(path).size)
            active.value = true
        }
        await("首篇近闻")
        rule.runOnIdle { mounted.value = false }
        rule.onNodeWithTag("article-index").assertDoesNotExist()
        rule.runOnIdle { mounted.value = true }
        rule.onNodeWithText("首篇近闻").assertExists()
        assertEquals(1, backend.calls(path).size)
        rule.onNodeWithTag("article-index").performTouchInput { swipeDown(startY = height * .15f, endY = height * .92f) }
        await("最新文章")
        assertEquals(2, backend.calls(path).size)
        rule.runOnIdle { graph.revisions.bump() }
        await("暂无近闻。")
        rule.onNodeWithText("最新文章").assertDoesNotExist()
        assertEquals(3, backend.calls(path).size)
    }
}
