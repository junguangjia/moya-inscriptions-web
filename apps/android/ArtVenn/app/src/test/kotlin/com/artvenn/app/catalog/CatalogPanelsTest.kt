package com.artvenn.app.catalog

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.CatalogFilterDimension
import com.artvenn.model.CatalogFilterOptions
import com.artvenn.model.CatalogKind
import com.artvenn.model.ContentKind
import com.artvenn.reading.CatalogFirstPage
import com.artvenn.reading.InscriptionCursor
import com.artvenn.reading.InscriptionListState
import com.artvenn.reading.ListFailure
import com.artvenn.reading.PagingRequestState
import com.artvenn.reading.ReadingFailure
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The 碑刻 and 书帖 panels' semantics tree and state (M12, M17 to M20, M28, M33). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CatalogPanelsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val padding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 96.dp)

    private fun themed(content: @Composable () -> Unit) {
        rule.setContent { ArtVennTheme(ArtVennAppearance.LIGHT) { content() } }
    }

    private fun tab(label: String) = rule.onNode(
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab).and(
            SemanticsMatcher("text is $label") { node ->
                node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text == label }
            },
        ),
    )

    // 碑刻 through the shell.

    private var shell by mutableStateOf(ShellState())

    private fun shellWith(sources: FakeListSources) {
        themed {
            CompositionLocalProvider(LocalListSources provides lazyOf(sources)) {
                ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
            }
        }
    }

    @Test
    fun calligraphyOptionsLoadOnlyUponOpeningAndCancelDiscardsTheDraft() {
        val sources = FakeListSources()
        val requests = mutableListOf<CatalogKind>()
        val empty = CatalogFilterDimension(emptyList(), 0, 0)
        sources.filterOptions = { kind ->
            requests += kind
            CatalogFilterOptions(empty.copy(values = listOf("东晋", "隋")), empty, empty, empty.copy(values = listOf("陕")), empty)
        }
        sources.catalogAnswers += Answer.Value(catalogPage(1, listOf(calligraphy("all")), total = 1))
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("filtered", "合成兰亭").copy(kind = ContentKind.CALLIGRAPHY)))
        themed {
            CompositionLocalProvider(LocalListSources provides lazyOf(sources)) {
                CalligraphyPanel(true, padding, {})
            }
        }
        rule.onNodeWithContentDescription("打开合成书帖all").assertExists()
        assertTrue(requests.isEmpty())
        rule.onNodeWithText("筛选").performClick()
        rule.onNodeWithText("筛选书帖").assertExists()
        rule.onNodeWithText("原刻地区").assertDoesNotExist()
        rule.onNodeWithText("隋").performClick()
        rule.onNodeWithText("取消").performClick()
        rule.waitForIdle()
        assertTrue(sources.queries.isEmpty())
        rule.onNodeWithText("筛选").performClick()
        rule.onNodeWithText("东晋").performClick()
        rule.onNodeWithText("应用筛选").performClick()
        rule.onNodeWithContentDescription("打开合成兰亭").assertExists()
        assertEquals(listOf("东晋"), sources.queries.single().filters?.dynasty)
        assertTrue(requests.isNotEmpty() && requests.all { it == CatalogKind.CALLIGRAPHY })
        rule.onNodeWithText("清除筛选").performClick()
        rule.onNodeWithContentDescription("打开合成书帖all").assertExists()
        assertEquals(1, sources.catalogRequests.size)
    }

    @Test
    fun aCardTapOpensDetailWithThatRecord() {
        val sources = FakeListSources()
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("stele-1", "合成碑刻一"), inscription("stele-2", "合成碑刻二")))
        shellWith(sources)
        assertTrue("碑刻 loads only when first opened", sources.queries.isEmpty())
        tab("碑刻").performClick()
        rule.waitForIdle()
        assertEquals(1, sources.queries.size)
        rule.onNodeWithContentDescription("碑刻筛选结果").assertExists()
        rule.onNodeWithContentDescription("打开合成碑刻二").performClick()
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail("stele-2")), shell.layers)

        // Back to the list: the panel is active again and re-reads the cards on screen (M17).
        sources.cardAnswers["stele-1"] = Answer.Value(inscription("stele-1", "合成碑刻一"))
        sources.cardAnswers["stele-2"] = Answer.Failure(ReadingFailure.NOT_FOUND, 404)
        rule.runOnUiThread { shell = ShellReducer.reduce(shell, ShellAction.Back) }
        rule.waitForIdle()
        assertEquals(listOf("stele-1", "stele-2"), sources.cardRequests.toList())
        rule.onNodeWithContentDescription("打开合成碑刻一").assertExists()
        rule.onNodeWithContentDescription("打开合成碑刻二").assertDoesNotExist()
    }

    @Test
    fun theStoredFirstPageRendersBeforeTheNetworkAnswers() {
        val release = CompletableDeferred<Unit>()
        val sources = FakeListSources(stored = discoveryPage(inscription("kept", "合成存储碑刻")))
        sources.gate = { release.await() }
        sources.discoverAnswers += Answer.Value(discoveryPage(inscription("fresh", "合成新碑刻")))
        shellWith(sources)
        tab("碑刻").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("打开合成存储碑刻").assertExists()
        // The active 碑刻 panel keeps its refresh indicator while the saved card remains usable.
        rule.onNodeWithText("正在加载…").assertExists()
        release.complete(Unit)
        rule.waitUntil(WAIT_MS) {
            runCatching { rule.onNodeWithContentDescription("打开合成新碑刻").assertExists() }.isSuccess
        }
    }

    // 碑刻 states.

    private var inscriptions by mutableStateOf(InscriptionListState())
    private var loadMoreCalls = 0
    private var retryCalls = 0
    private val opened = mutableListOf<String>()

    private var contentActive by mutableStateOf(true)

    private fun inscriptionsContent() {
        themed {
            InscriptionsContent(
                state = inscriptions,
                active = contentActive,
                contentPadding = padding,
                onOpenDetail = { opened += it },
                onLoadMore = { loadMoreCalls++ },
                onRetry = { retryCalls++ },
                onPosition = {},
            )
        }
    }

    private fun loaded(vararg ids: String, hasMore: Boolean = false, failure: ReadingFailure? = null) = InscriptionListState(
        items = ids.map { inscription(it) },
        cursor = InscriptionCursor(SEQUENCE_ONE, ids.size.toLong(), hasMore),
        failure = failure?.let(::ListFailure),
    )

    @Test
    fun loadingEmptyAndFailureStatesUseTheWebCopy() {
        inscriptions = InscriptionListState(loading = true)
        inscriptionsContent()
        rule.onNodeWithText("正在加载…").assertExists()
        rule.onNodeWithText("没有符合条件的内容").assertDoesNotExist()

        inscriptions = loaded()
        rule.waitForIdle()
        rule.onNodeWithText("没有符合条件的内容").assertExists()

        // No network, an unreadable answer, and 401 or 403 (ruling 8): the generic line with 重试.
        for (kind in listOf(ReadingFailure.NETWORK, ReadingFailure.INVALID_RESPONSE, ReadingFailure.UNAVAILABLE)) {
            inscriptions = InscriptionListState(failure = ListFailure(kind))
            rule.waitForIdle()
            rule.onNodeWithText("暂时无法完成，请重试").assertExists()
        }
        rule.onNodeWithText("重试").performClick()
        assertEquals(1, retryCalls)

        inscriptions = InscriptionListState(failure = ListFailure(ReadingFailure.NOT_FOUND))
        rule.waitForIdle()
        rule.onNodeWithText("内容不可用或此列表未公开").assertExists()

        inscriptions = InscriptionListState(failure = ListFailure(ReadingFailure.CONFLICT))
        rule.waitForIdle()
        rule.onNodeWithText("状态已变化，请检查后重试").assertExists()
        rule.onNodeWithText("重新加载内容（顺序将更新）").assertExists()
    }

    @Test
    fun aFailedPageKeepsItsCardsAndOffersTheRetry() {
        inscriptions = loaded("a", "b", hasMore = true, failure = ReadingFailure.NETWORK)
        inscriptionsContent()
        rule.onNodeWithContentDescription("打开合成碑刻a").assertExists()
        rule.onNodeWithContentDescription("打开合成碑刻b").assertExists()
        rule.onNodeWithText("暂时无法完成，请重试").assertExists()
        // A failure disarms the near-end trigger: nothing loads in a loop.
        rule.waitForIdle()
        assertEquals(0, loadMoreCalls)
        rule.onNodeWithText("重试").performClick()
        assertEquals(1, retryCalls)
    }

    @Test
    fun theNextPageLoadsNearTheEndOnlyWhileActive() {
        inscriptions = loaded("a", "b", hasMore = true)
        contentActive = false
        inscriptionsContent()
        rule.waitForIdle()
        assertEquals(0, loadMoreCalls)
        rule.onNodeWithText("加载更多").assertExists()
        rule.runOnUiThread { contentActive = true }
        rule.waitForIdle()
        assertEquals(1, loadMoreCalls)
        // While the page loads, 加载更多 stays but is disabled and 正在加载… shows.
        inscriptions = inscriptions.copy(loading = true)
        rule.waitForIdle()
        rule.onNodeWithText("正在加载…").assertExists()
        assertEquals(1, loadMoreCalls)
    }

    @Test
    fun cardsSitInTwoColumnsAndAnUltraWideImageSpansBoth() {
        inscriptions = InscriptionListState(
            items = listOf(inscription("a"), inscription("b"), inscription("wide", width = 3000, height = 1000)),
            cursor = InscriptionCursor(SEQUENCE_ONE, 3, false),
        )
        inscriptionsContent()
        val a = rule.onNodeWithContentDescription("打开合成碑刻a").getUnclippedBoundsInRoot()
        val b = rule.onNodeWithContentDescription("打开合成碑刻b").getUnclippedBoundsInRoot()
        val wide = rule.onNodeWithContentDescription("打开合成碑刻wide").getUnclippedBoundsInRoot()
        // Two columns, whatever the feed-layout setting (the lists never read it).
        assertEquals(a.top, b.top)
        assertTrue(b.left > a.right)
        // Equal bottoms: the ultra-wide card spans both columns below them.
        assertEquals(a.left, wide.left)
        assertEquals(b.right, wide.right)
        assertTrue(wide.top >= a.bottom)
    }

    // 书帖.

    @Test
    fun publicCalligraphyOpensItsSingleAllItemsFeed() {
        val sources = FakeListSources()
        sources.catalogAnswers += Answer.Value(catalogPage(1, listOf(calligraphy("one", "合成书帖一")), total = 1))
        themed {
            CompositionLocalProvider(LocalListSources provides lazyOf(sources)) {
                CalligraphyPanel(active = true, contentPadding = padding, onOpenDetail = { opened += it })
            }
        }
        rule.onNodeWithContentDescription("书帖分类").assertDoesNotExist()
        rule.onNodeWithContentDescription("打开合成书帖一").assertExists()
        assertEquals(listOf(Triple(com.artvenn.model.CatalogKind.CALLIGRAPHY, 1L, 24)), sources.catalogRequests.toList())
        rule.onNodeWithContentDescription("打开合成书帖一").performClick()
        assertEquals(listOf("one"), opened)
        assertEquals(1, sources.catalogRequests.size)
    }

    private var calligraphy by mutableStateOf<CalligraphyContent.Records>(CalligraphyContent.Records(emptyList(), PagingRequestState.IDLE))
    private var nextPageCalls = 0

    @Test
    fun thePagingControlFollowsTheRequestState() {
        calligraphy = CalligraphyContent.Records(listOf(calligraphy("one", "合成书帖一")), PagingRequestState.IDLE)
        themed {
            CalligraphyRecords(
                content = calligraphy,
                active = false,
                contentPadding = padding,
                onOpenDetail = { opened += it },
                onLoadNextPage = { nextPageCalls++ },
                onRetry = { retryCalls++ },
                onPosition = {},
            )
        }
        rule.onNodeWithText("继续加载").performClick()
        assertEquals(1, nextPageCalls)
        calligraphy = calligraphy.copy(requestState = PagingRequestState.LOADING)
        rule.waitForIdle()
        rule.onNodeWithText("正在加载…").assertIsNotEnabled()
        calligraphy = calligraphy.copy(requestState = PagingRequestState.NEXT_PAGE_ERROR)
        rule.waitForIdle()
        rule.onNodeWithContentDescription("打开合成书帖一").assertExists()
        rule.onNodeWithText("加载失败，重新加载").performClick()
        assertEquals(2, nextPageCalls)
        calligraphy = calligraphy.copy(requestState = PagingRequestState.COMPLETE)
        rule.waitForIdle()
        rule.onNodeWithText("继续加载").assertDoesNotExist()
        rule.onNodeWithText("加载失败，重新加载").assertDoesNotExist()

        // A refresh of page 1 that failed while the stored page stays: the state copy and 重试.
        calligraphy = calligraphy.copy(refreshFailure = CatalogFirstPage.Unavailable)
        rule.waitForIdle()
        rule.onNodeWithContentDescription("打开合成书帖一").assertExists()
        rule.onNodeWithText("档案服务暂时不可用").assertExists()
        // Below the card, outside the test window: activated through its click action.
        rule.onNodeWithText("重试").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, retryCalls)

        // Page 1 held other kinds only: 暂无公开书帖 with the paging control.
        calligraphy = CalligraphyContent.Records(emptyList(), PagingRequestState.IDLE)
        rule.waitForIdle()
        rule.onNodeWithText("暂无公开书帖").assertExists()
        rule.onNodeWithText("继续加载").assertExists()
    }

    @Test
    fun firstPageStatesShowTheWebCopyWithRetry() {
        val sources = FakeListSources()
        sources.catalogAnswers += Answer.Failure(ReadingFailure.UNAVAILABLE, 403)
        sources.catalogAnswers += Answer.Failure(ReadingFailure.NETWORK)
        sources.catalogAnswers += Answer.Value(catalogPage(1, emptyList(), total = 0))
        themed {
            CompositionLocalProvider(LocalListSources provides lazyOf(sources)) {
                CalligraphyPanel(active = true, contentPadding = padding, onOpenDetail = {})
            }
        }
        rule.onNodeWithText("档案服务暂时不可用").assertExists()
        rule.onNodeWithText("请稍后再试。").assertExists()
        rule.onNodeWithText("重试").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("无法加载公开档案").assertExists()
        rule.onNodeWithText("发生了未预期的错误。").assertExists()
        rule.onNodeWithText("重试").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("暂无公开书帖").assertExists()
        rule.onNodeWithText("当前没有可展示的公开书帖。").assertExists()
        assertEquals(3, sources.catalogRequests.size)
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
