package com.artvenn.app.search

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
import com.artvenn.app.catalog.Answer
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.CatalogMatchKind
import com.artvenn.reading.ReadingFailure
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Search layer in the shell against M06, M20, M21 and M33, on a fake `searchCatalog`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SearchScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val api = FakeSearchApi()
    private var shell by mutableStateOf(ShellState())
    private var inputModes: InputModeManager? = null

    private fun setShell() {
        rule.setContent { Shell() }
        rule.waitForIdle()
    }

    @Composable
    private fun Shell() {
        inputModes = LocalInputModeManager.current
        ArtVennTheme(ArtVennAppearance.LIGHT) {
            CompositionLocalProvider(LocalSearchSources provides lazyOf(api)) {
                ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
            }
        }
    }

    private fun openSearch() {
        rule.onNodeWithContentDescription("打开搜索").performClick()
        rule.waitForIdle()
    }

    private fun field() = rule.onNodeWithTag(SEARCH_FIELD_TAG)

    private fun type(text: String) {
        field().performTextReplacement(text)
        rule.waitForIdle()
    }

    private fun submit() {
        rule.onNodeWithContentDescription("提交搜索").performClick()
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun shows(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun answer(vararg items: com.artvenn.model.CatalogSearchItem, page: Long = 1, total: Long = items.size.toLong()) =
        Scripted(Answer.Value(searchPage(items.toList(), page, total)))

    @Test
    fun openingFocusesTheFieldAndShowsTheIdleState() {
        setShell()
        openSearch()
        assertEquals(listOf<ShellLayer>(ShellLayer.Search), shell.layers)
        field().assertIsFocused()
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "搜索")).assertExists()
        rule.onNodeWithText("搜索碑刻、书帖……", useUnmergedTree = true).assertExists()
        rule.onNodeWithText("搜索馆藏资料").assertIsDisplayed()
        rule.onNodeWithText("输入名称、人物或正文中的文字").assertIsDisplayed()
        rule.onNodeWithContentDescription("关闭搜索").assertIsDisplayed()
        rule.onNodeWithContentDescription("提交搜索").assertIsDisplayed()
        assertTrue(api.requests.isEmpty())
    }

    @Test
    fun typingSendsNothing() {
        setShell()
        openSearch()
        type("正文")
        type("正文资料")
        field().assert(hasText("正文资料"))
        rule.onNodeWithText("搜索馆藏资料").assertIsDisplayed()
        assertTrue(api.requests.isEmpty())
    }

    @Test
    fun theImeActionSendsTheTrimmedQueryForPageOneOfTwenty() {
        api.script += answer(searchItem("synthetic-search-1"))
        setShell()
        openSearch()
        type("  正文  ")
        field().performImeAction()
        rule.waitForIdle()
        assertEquals(listOf(SearchRequest("正文", 1, 20)), api.requests.toList())
        rule.onNodeWithText("找到 1 条资料").assertIsDisplayed()
        rule.onNodeWithText("正文匹配").assertIsDisplayed()
        rule.onNodeWithContentDescription("打开合成搜索资料").assertIsDisplayed()
        // The submit leaves the field, which hides the keyboard.
        field().assertIsNotFocused()
    }

    @Test
    fun aBlankKeywordIsIgnoredAndAnInvalidOneShowsTheInvalidState() {
        setShell()
        openSearch()
        type("   ")
        submit()
        rule.onNodeWithText("搜索馆藏资料").assertIsDisplayed()
        type("合".repeat(201))
        submit()
        rule.onNodeWithText("请检查搜索关键词").assertIsDisplayed()
        rule.onNodeWithText("请输入 1 至 200 个字符，避免特殊控制字符").assertIsDisplayed()
        assertTrue(api.requests.isEmpty())
    }

    @Test
    fun aBackendRefusalOfTheQueryShowsTheInvalidState() {
        api.script += Scripted(Answer.Failure(ReadingFailure.UNEXPECTED, 400))
        setShell()
        openSearch()
        type("正文")
        submit()
        rule.onNodeWithText("请检查搜索关键词").assertIsDisplayed()
        assertEquals(1, api.requests.size)
    }

    @Test
    fun aSecondSubmitCancelsTheFirstAndItsAnswerNeverShows() {
        val first = CompletableDeferred<Unit>()
        val second = CompletableDeferred<Unit>()
        api.script += Scripted(Answer.Value(searchPage(listOf(searchItem("synthetic-old", "旧文结果")))), first)
        api.script += Scripted(Answer.Value(searchPage(listOf(searchItem("synthetic-new", "新文结果")))), second)
        setShell()
        openSearch()
        type("旧文")
        submit()
        rule.onNodeWithText("正在搜索…").assertIsDisplayed()
        // The same keyword joins the outstanding search. A changed query supersedes it.
        submit()
        assertEquals(1, api.requests.size)
        assertTrue(api.cancelled.isEmpty())
        type("新文")
        submit()
        assertEquals(listOf(SearchRequest("旧文", 1, 20)), api.cancelled.toList())
        second.complete(Unit)
        rule.waitForIdle()
        first.complete(Unit)
        rule.waitForIdle()
        assertTrue(shows("新文结果"))
        assertTrue(!shows("旧文结果"))
        assertEquals(2, api.requests.size)
    }

    @Test
    fun anEditCancelsTheRunningRequestAndShowsTheIdleState() {
        val gate = CompletableDeferred<Unit>()
        api.script += Scripted(Answer.Value(searchPage(listOf(searchItem("synthetic-late", "迟到结果")))), gate)
        setShell()
        openSearch()
        type("待返回")
        submit()
        type("")
        gate.complete(Unit)
        rule.waitForIdle()
        assertEquals(listOf(SearchRequest("待返回", 1, 20)), api.cancelled.toList())
        assertTrue(!shows("迟到结果"))
        rule.onNodeWithText("搜索馆藏资料").assertIsDisplayed()
    }

    @Test
    fun resultsShowTheCountAndEachMatchLabel() {
        api.script += answer(
            searchItem("synthetic-a", "合成甲", CatalogMatchKind.TITLE_EXACT),
            searchItem("synthetic-b", "合成乙", CatalogMatchKind.ALIAS_EXACT),
            searchItem("synthetic-c", "合成丙", CatalogMatchKind.STRUCTURED),
            searchItem("synthetic-d", "合成丁", CatalogMatchKind.UNKNOWN),
            total = 21,
        )
        api.script += Scripted(Answer.Value(searchPage(listOf(searchItem("synthetic-e")), 2, 21)), CompletableDeferred())
        setShell()
        openSearch()
        type("合成")
        submit()
        rule.onNodeWithText("找到 21 条资料").assertIsDisplayed()
        val results = rule.onNodeWithTag(SEARCH_RESULTS_TAG)
        for ((id, title, label) in listOf(
            Triple("synthetic-a", "合成甲", "标题精确匹配"),
            Triple("synthetic-b", "合成乙", "别名精确匹配"),
            Triple("synthetic-c", "合成丙", "基本资料匹配"),
            // An unfamiliar match kind keeps its result without a label (D24).
            Triple("synthetic-d", "合成丁", null),
        )) {
            results.performScrollToKey("result:$id")
            rule.onNodeWithContentDescription("打开$title").assertIsDisplayed()
            if (label != null) rule.onNodeWithText(label).assertIsDisplayed()
        }
        rule.onAllNodesWithText("正文匹配").assertCountEquals(0)
        // The end of the list asks for page 2 (held back here): the control shows 正在加载….
        results.performScrollToKey("footer")
        rule.waitForIdle()
        rule.onNodeWithText("正在加载…").assertIsDisplayed()
        assertEquals(SearchRequest("合成", 2, 20), api.requests.last())
    }

    @Test
    fun anEmptyAnswerShowsTheEmptyState() {
        api.script += Scripted(Answer.Value(searchPage(emptyList())))
        setShell()
        openSearch()
        type("缺少")
        submit()
        rule.onNodeWithText("没有找到相关内容").assertIsDisplayed()
        rule.onNodeWithText("请尝试其他关键词").assertIsDisplayed()
    }

    @Test
    fun aFailureShowsTheFailureStateAndRetriesTheSubmittedQuery() {
        api.script += Scripted(Answer.Failure(ReadingFailure.UNAVAILABLE, 503))
        api.script += answer(searchItem("synthetic-search-1"))
        setShell()
        openSearch()
        type("正文")
        submit()
        rule.onNodeWithText("搜索暂时不可用").assertIsDisplayed()
        rule.onNodeWithText("请求失败，请稍后重试").assertIsDisplayed()
        assertTrue(!shows("没有找到相关内容"))
        rule.onNodeWithText("重试").performClick()
        rule.waitForIdle()
        assertEquals(listOf(SearchRequest("正文", 1, 20), SearchRequest("正文", 1, 20)), api.requests.toList())
        rule.onNodeWithContentDescription("打开合成搜索资料").assertExists()
    }

    @Test
    fun theNextPageLoadsNearTheEndAndAFailedPageRetriesTheSamePage() {
        val first = (1..20).map { searchItem("synthetic-$it", "合成资料$it") }
        val second = (21..40).map { searchItem("synthetic-$it", "合成资料$it") }
        api.script += Scripted(Answer.Value(searchPage(first, 1, 41)))
        api.script += Scripted(Answer.Failure(ReadingFailure.NETWORK))
        api.script += Scripted(Answer.Value(searchPage(second, 2, 41)))
        api.script += Scripted(Answer.Value(searchPage(listOf(searchItem("synthetic-41", "合成资料41")), 3, 41)))
        setShell()
        openSearch()
        type("页面")
        submit()
        rule.onNodeWithText("找到 41 条资料").assertIsDisplayed()
        rule.onNodeWithTag(SEARCH_RESULTS_TAG).performScrollToKey("footer")
        rule.waitForIdle()
        // The failed page keeps the records and offers the same page again; nothing retries alone.
        rule.onNodeWithText("加载失败，重新加载").assertIsDisplayed()
        rule.onNodeWithContentDescription("打开合成资料20").assertExists()
        assertEquals(listOf(SearchRequest("页面", 1, 20), SearchRequest("页面", 2, 20)), api.requests.toList())
        rule.onNodeWithText("加载失败，重新加载").performClick()
        rule.waitForIdle()
        assertEquals(SearchRequest("页面", 2, 20), api.requests.last())
        assertEquals(3, api.requests.size)
        rule.onNodeWithTag(SEARCH_RESULTS_TAG).performScrollToKey("result:synthetic-40")
        rule.onNodeWithContentDescription("打开合成资料40").assertIsDisplayed()
        // The near-end trigger re-arms once the page settles: the end asks for page 3, the last.
        rule.onNodeWithTag(SEARCH_RESULTS_TAG).performScrollToKey("footer")
        rule.waitForIdle()
        assertEquals(SearchRequest("页面", 3, 20), api.requests.last())
        rule.onNodeWithTag(SEARCH_RESULTS_TAG).performScrollToKey("result:synthetic-41")
        rule.onNodeWithContentDescription("打开合成资料41").assertIsDisplayed()
        rule.onAllNodesWithText("继续加载").assertCountEquals(0)
        rule.onAllNodesWithText("加载失败，重新加载").assertCountEquals(0)
    }

    @Test
    fun aResultOpensDetailAndBackReturnsToTheSameResultsAndScroll() {
        api.script += Scripted(Answer.Value(searchPage((1..20).map { searchItem("synthetic-$it", "合成资料$it") }, 1, 20)))
        setShell()
        openSearch()
        type("合成")
        submit()
        rule.onNodeWithTag(SEARCH_RESULTS_TAG).performScrollToKey("result:synthetic-12")
        rule.waitForIdle()
        val card = rule.onNodeWithContentDescription("打开合成资料12")
        val before = card.fetchSemanticsNode().boundsInRoot
        card.performClick()
        rule.waitForIdle()
        assertEquals(listOf(ShellLayer.Search, ShellLayer.Detail("synthetic-12")), shell.layers)
        pressBack()
        assertEquals(listOf<ShellLayer>(ShellLayer.Search), shell.layers)
        val after = rule.onNodeWithContentDescription("打开合成资料12").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(before, after)
        field().assert(hasText("合成"))
        assertEquals(1, api.requests.size)
    }

    @Test
    fun aRestoredSearchKeepsItsKeywordResultsAndScrollWithoutRefocusing() {
        api.script += Scripted(Answer.Value(searchPage((1..20).map { searchItem("synthetic-$it", "合成资料$it") }, 1, 20)))
        val restoration = StateRestorationTester(rule)
        restoration.setContent { Shell() }
        rule.waitForIdle()
        openSearch()
        type("合成")
        submit()
        rule.onNodeWithTag(SEARCH_RESULTS_TAG).performScrollToKey("result:synthetic-12")
        rule.waitForIdle()
        val before = rule.onNodeWithContentDescription("打开合成资料12").fetchSemanticsNode().boundsInRoot
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        val after = rule.onNodeWithContentDescription("打开合成资料12").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertEquals(before, after)
        field().assert(hasText("合成"))
        field().assertIsNotFocused()
        assertEquals(1, api.requests.size)
    }

    @Test
    fun backFromDetailReturnsFocusToTheResultThatOpenedIt() {
        api.script += answer(searchItem("synthetic-search-1"))
        setShell()
        rule.runOnUiThread { inputModes?.requestInputMode(InputMode.Keyboard) }
        openSearch()
        type("正文")
        submit()
        rule.onNodeWithContentDescription("打开合成搜索资料").performClick()
        rule.waitForIdle()
        assertEquals(ShellLayer.Detail("synthetic-search-1"), shell.topLayer)
        pressBack()
        rule.onNodeWithContentDescription("打开合成搜索资料").assertIsFocused()
        field().assertIsNotFocused()
    }

    @Test
    fun closingSearchReturnsToTheOpenerAndTheNextOpeningKeepsTheResults() {
        api.script += answer(searchItem("synthetic-search-1"))
        setShell()
        openSearch()
        type("正文")
        submit()
        rule.onNodeWithContentDescription("关闭搜索").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<ShellLayer>(), shell.layers)
        rule.onNodeWithContentDescription("打开搜索").assertIsDisplayed()

        openSearch()
        field().assert(hasText("正文"))
        rule.onNodeWithText("找到 1 条资料").assertIsDisplayed()
        // System Back closes Search too.
        pressBack()
        assertEquals(emptyList<ShellLayer>(), shell.layers)
        rule.onAllNodesWithContentDescription("打开合成搜索资料").assertCountEquals(0)
        assertEquals(1, api.requests.size)
    }
}
