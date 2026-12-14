package com.artvenn.app.detail

import com.artvenn.app.waitWithMainLooper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.decode.BitmapFactoryDecoder
import com.artvenn.app.discussion.FakeDiscussionSources
import com.artvenn.app.discussion.LocalDiscussionSources
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.FakeNetwork
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.app.shell.ViewerOwner
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.CatalogDetail
import com.artvenn.model.TimelineEntryLink
import com.artvenn.model.CommentAuthor
import com.artvenn.model.DiscussionComment
import com.artvenn.model.DiscussionPage
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.DiscussionTargetType
import com.artvenn.reading.CatalogDetailPresenter
import com.artvenn.reading.DetailFailure
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ReadingChunks
import com.artvenn.reading.ReadingFailure
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Detail layer's semantics tree and state (M06, M22 to M24, M28, M30, M33, P2). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DetailScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<String>()
    private val links = mutableListOf<String>()
    private var backs = 0
    private var retries = 0
    private var screenState by mutableStateOf<DetailUiState>(DetailUiState.Opening)

    private val uriHandler = object : UriHandler {
        override fun openUri(uri: String) {
            links += uri
        }
    }

    @Test
    fun aLateTimelineLinkDoesNotMoveTheReadingStripOrAddASecondHeaderRow() {
        var entry by mutableStateOf<TimelineEntryLink?>(null)
        var queried = false
        val detail = loaded(sparseDetail())
        rule.setContent {
            Themed(null) {
                DetailScreen(
                    detail, FeedLayout.SINGLE, null, onBack = {}, onOpenViewer = {}, onRetry = {},
                    more = { DetailMoreMenu({ requested -> if (requested) queried = true; entry }, onOpenTimeline = { opened += it }, onReport = { opened += "report" }) },
                )
            }
        }
        val more = rule.onNodeWithContentDescription("更多操作")
        more.assertTouchWidthIsEqualTo(48.dp).assertTouchHeightIsEqualTo(48.dp)
        rule.onNodeWithTag("detail-comments-open").assertDoesNotExist()
        rule.onNodeWithText("举报").assertDoesNotExist()
        val strip = rule.onNodeWithTag(READING_STRIP_TAG)
        val before = strip.fetchSemanticsNode().boundsInRoot
        rule.runOnIdle { assertTrue(!queried) }
        rule.onAllNodesWithText("收录于", substring = true).assertCountEquals(0)
        rule.onNodeWithText("时间轴 · 北魏永平碑").assertDoesNotExist()
        assertEquals(before, strip.fetchSemanticsNode().boundsInRoot)
        more.performClick()
        rule.runOnIdle {
            assertTrue(queried)
            entry = TimelineEntryLink("linked-entry", "永平碑", "北魏永平碑")
        }
        assertEquals(before, strip.fetchSemanticsNode().boundsInRoot)
        rule.onNodeWithText("管理作品").assertDoesNotExist()
        rule.onNodeWithText("时间轴 · 北魏永平碑").performClick()
        rule.onNodeWithText("举报").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("linked-entry"), opened) }
        more.performClick()
        rule.onNodeWithText("举报").performClick()
        rule.runOnIdle { assertEquals(listOf("linked-entry", "report"), opened) }
    }

    private fun loaded(detail: CatalogDetail) = DetailUiState.Loaded(CatalogDetailPresenter.present(detail))

    private fun screen(state: DetailUiState, layout: FeedLayout = FeedLayout.SINGLE, pipeline: AppGraph? = null) {
        screenState = state
        rule.setContent {
            Themed(pipeline) {
                DetailScreen(screenState, layout, null, onBack = { backs += 1 }, onOpenViewer = { opened += it }, onRetry = { retries += 1 })
            }
        }
        rule.waitForIdle()
    }

    @Composable
    private fun Themed(pipeline: AppGraph?, content: @Composable () -> Unit) {
        ArtVennTheme(ArtVennAppearance.LIGHT) {
            CompositionLocalProvider(
                LocalUriHandler provides uriHandler,
                LocalImagePipeline provides pipeline?.imagePipelineHandle,
            ) { content() }
        }
    }

    /** A pipeline on a fake network whose [failing] paths answer 404. */
    private fun graph(vararg failing: String): AppGraph {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        File(context.cacheDir, "images").deleteRecursively()
        return AppGraph(
            context,
            NetworkConfig(backendOrigin = "", allowCleartext = false, interceptors = listOf(FakeNetwork(failing = failing.toMutableSet()))),
            imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
        )
    }

    /** Text of the vertical strip, whose columns hold one cell per line. */
    private fun stripText(value: String, exact: Boolean = false) = SemanticsMatcher("strip text \"$value\"") { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any {
            val shown = it.text.replace("\n", "")
            if (exact) shown == value else shown.contains(value)
        } == true
    }

    private fun inStrip(value: String, exact: Boolean = false) =
        rule.onNode(stripText(value, exact) and hasAnyAncestor(hasTestTag(READING_STRIP_TAG)))

    private fun pane(title: String) = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, title)

    private fun scrollStripTo(key: String) {
        rule.onNodeWithTag(CALLIGRAPHY_DETAIL_TAG).performScrollToKey("strip")
        rule.onNodeWithTag(READING_STRIP_TAG).performScrollToKey(key)
    }

    private fun SemanticsNodeInteraction.assertTouchTarget(): SemanticsNodeInteraction = performScrollTo()
        .assertTouchWidthIsEqualTo(48.dp)
        .assertTouchHeightIsEqualTo(48.dp)
        .assertWidthIsAtLeast(48.dp)
        .assertHeightIsAtLeast(48.dp)

    // States.

    @Test
    fun theTruthfulStatesShowTheWebCopyWithBackAndRetryExceptNotFound() {
        screen(DetailUiState.Failed(DetailFailure.NOT_FOUND))
        val cases = listOf(
            DetailFailure.NOT_FOUND to ("未找到这项资料" to "这项资料可能不存在，或已无法访问。"),
            DetailFailure.UNAVAILABLE to ("暂时无法加载资料" to "资料服务当前不可用，请返回后稍后再试。"),
            DetailFailure.UNEXPECTED_ERROR to ("暂时无法显示此页面" to "发生了未预期的错误，请返回上一页。"),
        )
        for ((failure, copy) in cases) {
            rule.runOnUiThread { screenState = DetailUiState.Failed(failure) }
            rule.waitForIdle()
            rule.onNodeWithText(copy.first).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            rule.onNodeWithText(copy.second).assertExists()
            // M33: 重试 on the unavailable and unexpected-error states, not on not-found.
            if (failure == DetailFailure.NOT_FOUND) {
                rule.onAllNodesWithText("重试").assertCountEquals(0)
            } else {
                rule.onNodeWithText("重试").performScrollTo().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
            }
            rule.onNodeWithContentDescription("返回").performClick()
        }
        assertEquals(3, backs)
        assertEquals(2, retries)
    }

    @Test
    fun thePageColorShowsFirstThenTheSkeleton() {
        screen(DetailUiState.Opening)
        rule.onNodeWithContentDescription("返回").assertExists()
        rule.onAllNodesWithContentDescription("正在加载资料").assertCountEquals(0)
        rule.runOnUiThread { screenState = DetailUiState.Loading }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("正在加载资料").assertExists()
    }

    // The Calligraphy Detail (书法模式).

    @Test
    fun theCalligraphyStripReadsTheIdentityAndFactsInTheWebOrder() {
        screen(loaded(completeDetail()))
        rule.onNodeWithTag(CALLIGRAPHY_DETAIL_TAG).performScrollToKey("strip")
        inStrip("完整详情").assertExists()
        inStrip("碑刻 · 时期").assertExists()
        inStrip("摘要").assertExists()
        inStrip("又名", exact = true).assertExists()
        inStrip("别名甲 · 别名乙").assertExists()
        scrollStripTo("facts:0")
        inStrip("基本资料", exact = true).assertExists()
        // The period label suppresses 朝代 and 年代.
        rule.onAllNodes(stripText("某朝")).assertCountEquals(0)
        scrollStripTo("fact-1:0")
        inStrip("书者", exact = true).assertExists()
        inStrip("传合成书者").assertExists()
        scrollStripTo("fact-3:0")
        inStrip("地区", exact = true).assertExists()
        inStrip("省 · 府 · 县").assertExists()
        scrollStripTo("section-TRANSCRIPTION:0")
        inStrip("释文", exact = true).assertExists()
        inStrip("第一行释文").assertExists()
        scrollStripTo("source-1:0")
        inStrip("分区来源").assertExists()
    }

    @Test
    fun theCalligraphyNavigationShowsADisabledCommentsTabWhenNoDiscussionIsAvailable() {
        screen(loaded(completeDetail()))
        // A portrait may use the whole first screen on a short device.
        rule.onNodeWithTag(CALLIGRAPHY_DETAIL_TAG).performScrollToKey("navigation")
        rule.onNodeWithContentDescription("详情与评论").assertIsDisplayed()
        rule.onNodeWithText("详情")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .performClick()
        rule.onNodeWithText("评论").assertIsNotEnabled()
    }

    @Test
    fun theCalligraphyCommentIconRevealsTheReadingStripAndLandsOnTheColophon() {
        val detail = sparseDetail()
        val target = DiscussionTarget(DiscussionTargetType.CATALOG, detail.id)
        val body = "石壁题跋"
        val signature = "山石斋"
        val comment = DiscussionComment(
            id = "synthetic-colophon",
            target = target,
            author = CommentAuthor("user-" + "d".repeat(32), "读者", signature),
            text = body,
            createdAt = "2026-12-04T00:00:00Z",
            likeCount = 0,
            liked = false,
            deleted = false,
            replies = emptyList(),
            replyTotal = 0,
            replyPageTotal = 0,
        )
        val sources = lazyOf(FakeDiscussionSources(DiscussionPage(1, emptyList(), listOf(comment), 1, 1, 10, 1)))
        rule.setContent {
            Themed(null) {
                CompositionLocalProvider(LocalDiscussionSources provides sources) {
                    DetailScreen(
                        loaded(detail), FeedLayout.SINGLE, null, {}, {}, {},
                        colophon = { approached -> DetailColophon(target, true, approached, {}, null) },
                    )
                }
            }
        }

        rule.onNodeWithContentDescription(body).assertDoesNotExist()
        rule.onNodeWithContentDescription("评论").performScrollTo().performClick()
        rule.waitWithMainLooper(WAIT_MS) { sources.value.reads.isNotEmpty() }
        rule.onNodeWithText("评论")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        val bodyBounds = rule.onNodeWithContentDescription(body).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val signatureBounds = rule.onNodeWithContentDescription(signature)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(bodyBounds.height > bodyBounds.width)
        assertTrue(signatureBounds.right <= bodyBounds.left)
        val navigation = rule.onNodeWithContentDescription("详情与评论").fetchSemanticsNode().boundsInRoot
        val reading = rule.onNodeWithTag(READING_STRIP_TAG).fetchSemanticsNode().boundsInRoot
        assertEquals(navigation.bottom, reading.top, 1f)

        rule.onNodeWithText("详情").performClick()
        inStrip("稀疏详情").assertIsDisplayed()
        rule.onNodeWithText("详情")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
        rule.onNodeWithText("评论").performClick()
        rule.onNodeWithContentDescription(body).assertIsDisplayed()
    }

    @Test
    fun theStripSourceLinkOpensOnlyItsHttpUrlInTheBrowser() {
        screen(loaded(completeDetail()))
        scrollStripTo("source-1:0")
        val link = SemanticsMatcher("opens 查看来源") { node ->
            node.config.getOrNull(SemanticsActions.OnClick)?.label == "查看来源"
        }
        rule.onNode(link).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("https://example.test/source"), links)
    }

    @Test
    fun aSparseCalligraphyDetailShowsTheMissingImageAndNoAbsentSection() {
        screen(loaded(sparseDetail()))
        rule.onNodeWithContentDescription("暂无公开图像：稀疏详情").assertExists()
        inStrip("稀疏详情").assertExists()
        inStrip("书帖", exact = true).assertExists()
        for (absent in listOf("简介", "释文", "历史背景", "学术研究", "基本资料", "又名", "资料来源")) {
            rule.onAllNodes(stripText(absent)).assertCountEquals(0)
        }
    }

    @Test
    fun theCalligraphyStageDotsHaveTouchTargetsAndATapOpensThatImage() {
        val media = (1..3).map { detailMedia("media-$it") }
        screen(loaded(completeDetail(media = media)))
        rule.onNodeWithContentDescription("选择图像").assertExists()
        for (index in 1..3) rule.onNodeWithContentDescription("第 $index 张图像：合成图像media-$index").assertTouchTarget()
        rule.onNodeWithContentDescription("第 2 张图像：合成图像media-2").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("查看图像：合成图像media-2").performClick()
        assertEquals(listOf("media-2"), opened)
    }

    @Test
    fun aSingleCalligraphyImageHasNoDots() {
        screen(loaded(completeDetail()))
        rule.onAllNodesWithContentDescription("选择图像").assertCountEquals(0)
        rule.onNodeWithContentDescription("查看图像：合成图像media-1").performClick()
        assertEquals(listOf("media-1"), opened)
    }

    @Test
    fun aHundredThousandCharacterTranscriptionComposesLazilyInTheStrip() {
        val text = "永和九年岁在癸丑暮春之初会于会稽山阴之兰亭。".repeat(4_600).take(99_990) + "合成终句"
        screen(loaded(sparseDetail().copy(transcription = text)))
        rule.onNodeWithTag(CALLIGRAPHY_DETAIL_TAG).performScrollToKey("strip")
        assertTrue(rule.onAllNodes(stripText("永和九年")).fetchSemanticsNodes().isNotEmpty())
        rule.onAllNodes(stripText("合成终句")).assertCountEquals(0)
        val composed = rule.onAllNodes(hasAnyAncestor(hasTestTag(READING_STRIP_TAG)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
            .fetchSemanticsNodes().size
        assertTrue("only the columns near the screen are composed ($composed)", composed in 1..60)
    }

    // The Hero composition (正常模式).

    @Test
    fun theHeroShowsContentV1InOrderWithTheWebLabels() {
        screen(loaded(completeDetail()), FeedLayout.DOUBLE)
        val list = rule.onNodeWithTag(HERO_DETAIL_TAG)
        list.performScrollToKey("identity")
        rule.onNodeWithText("完整详情").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("碑刻 · 时期").assertExists()
        rule.onNodeWithText("摘要").assertExists()
        rule.onNodeWithText("别名甲 · 别名乙").assertExists()
        rule.onNodeWithText("基本资料").assertExists()
        rule.onNodeWithText("传合成书者").assertExists()
        rule.onNodeWithText("省 · 府 · 县").assertExists()
        rule.onAllNodesWithText("朝代").assertCountEquals(0)
        for ((key, title, text) in listOf(
            Triple("DESCRIPTION", "简介", "简介正文"),
            Triple("TRANSCRIPTION", "释文", "第一行释文"),
            Triple("HISTORICAL_CONTEXT", "历史背景", "历史背景正文"),
            Triple("SCHOLARLY_RESEARCH", "学术研究", "学术研究正文"),
        )) {
            list.performScrollToKey("section-$key")
            rule.onNodeWithText(title).assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
            list.performScrollToKey("section-$key-0")
            rule.onNodeWithText(text).assertExists()
        }
        list.performScrollToKey("sources")
        rule.onNodeWithText("资料来源").assertExists()
        rule.onNodeWithText("适用于：整体资料").assertExists()
        rule.onNodeWithText("多范围引文").assertExists()
        rule.onNodeWithText("适用于：释文、历史背景").assertExists()
        rule.onNodeWithText("查看来源").performClick()
        assertEquals(listOf("https://example.test/source"), links)
    }

    @Test
    fun aSparseHeroShowsTheMissingImageSectionAndNoAbsentSection() {
        screen(loaded(sparseDetail()), FeedLayout.DOUBLE)
        rule.onNodeWithContentDescription("图像").assertExists()
        rule.onNodeWithText("暂无公开图像").assertExists()
        rule.onNodeWithText("书帖").assertExists()
        for (absent in listOf("简介", "释文", "历史背景", "学术研究", "基本资料", "又名", "资料来源")) {
            rule.onAllNodesWithText(absent).assertCountEquals(0)
        }
    }

    @Test
    fun aSingleCarouselImageHasNoPagingControls() {
        screen(loaded(completeDetail()), FeedLayout.DOUBLE)
        rule.onNodeWithContentDescription("图像轮播").assertExists()
        rule.onAllNodesWithContentDescription("选择图像").assertCountEquals(0)
        rule.onAllNodesWithText("1 / 1").assertCountEquals(0)
        rule.onNodeWithContentDescription("查看图像：合成图像media-1").performClick()
        assertEquals(listOf("media-1"), opened)
    }

    @Test
    fun severalCarouselImagesPageWithTheDotWindowAndTheCounter() {
        val media = (1..7).map { detailMedia("media-$it") }
        screen(loaded(completeDetail(media = media)), FeedLayout.DOUBLE)
        rule.onNodeWithText("1 / 7").assertExists()
        // The window: five dots, the active image's among them.
        assertEquals(5, rule.onAllNodesWithContentDescription("张图像：合成图像", substring = true).fetchSemanticsNodes().size)
        rule.onNodeWithContentDescription("第 1 张图像：合成图像media-1")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
            .assertTouchTarget()
        rule.onNodeWithContentDescription("第 4 张图像：合成图像media-4").assertTouchTarget().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("4 / 7").assertExists()
        // The window moves with the active image: images 2 to 6 now.
        rule.onNodeWithContentDescription("第 6 张图像：合成图像media-6").assertExists()
        rule.onAllNodesWithContentDescription("第 1 张图像：合成图像media-1").assertCountEquals(0)
        rule.onNodeWithContentDescription("查看图像：合成图像media-4").performClick()
        assertEquals(listOf("media-4"), opened)
    }

    @Test
    fun aFailedCarouselImageShowsItsStateWithoutBreakingPaging() {
        val media = listOf(detailMedia("broken"), detailMedia("fine-2"), detailMedia("fine-3"))
        screen(loaded(completeDetail(media = media)), FeedLayout.DOUBLE, pipeline = graph("/broken.png"))
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithContentDescription("图像无法加载").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithContentDescription("查看图像：合成图像broken").assertCountEquals(0)
        rule.onNodeWithContentDescription("第 2 张图像：合成图像fine-2").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("2 / 3").assertExists()
        rule.onNodeWithContentDescription("查看图像：合成图像fine-2").performClick()
        assertEquals(listOf("fine-2"), opened)
    }

    @Test
    fun aFailedCalligraphyImageShowsTheFailedBox() {
        val media = listOf(detailMedia("broken"), detailMedia("fine-2"))
        screen(loaded(completeDetail(media = media)), pipeline = graph("/broken.png"))
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithContentDescription("图像无法加载：合成图像broken").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("第 2 张图像：合成图像fine-2").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("查看图像：合成图像fine-2").performClick()
        assertEquals(listOf("fine-2"), opened)
    }

    @Test
    fun aHundredThousandCharacterTranscriptionComposesLazilyInTheHero() {
        val text = "永和九年岁在癸丑暮春之初会于会稽山阴之兰亭。".repeat(4_600).take(99_990) + "合成终句"
        screen(loaded(sparseDetail().copy(transcription = text)), FeedLayout.DOUBLE)
        val list = rule.onNodeWithTag(HERO_DETAIL_TAG)
        val chunks = ReadingChunks.split(text)
        assertTrue(chunks.size > 90)
        list.performScrollToKey("section-TRANSCRIPTION-0")
        assertTrue(rule.onAllNodesWithText("永和九年", substring = true).fetchSemanticsNodes().isNotEmpty())
        rule.onAllNodesWithText("合成终句", substring = true).assertCountEquals(0)
        list.performScrollToKey("section-TRANSCRIPTION-${chunks.lastIndex}")
        rule.onNodeWithText("合成终句", substring = true).assertExists()
    }

    // Through the shell, on fake sources.

    private var shell by mutableStateOf(ShellState())

    private fun shellWith(sources: FakeDetailSources, initial: ShellState = ShellState()) {
        shell = initial
        rule.setContent {
            Themed(null) {
                CompositionLocalProvider(LocalDetailSources provides lazyOf(sources)) {
                    ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
                }
            }
        }
        rule.waitForIdle()
    }

    private fun dispatch(action: ShellAction) {
        rule.runOnUiThread { shell = ShellReducer.reduce(shell, action) }
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test
    fun anImageTapOpensTheViewerLayerOnThatImageAndBackReturnsToDetail() {
        val media = (1..3).map { detailMedia("media-$it") }
        val sources = FakeDetailSources().apply { answers += DetailAnswer.Value(completeDetail(media = media)) }
        shellWith(sources)
        dispatch(ShellAction.OpenDetail("catalog-complete"))
        rule.onNodeWithContentDescription("第 3 张图像：合成图像media-3").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("查看图像：合成图像media-3").performClick()
        rule.waitForIdle()
        assertEquals(
            listOf(ShellLayer.Detail("catalog-complete"), ShellLayer.Viewer(ViewerOwner.Detail("catalog-complete"), "media-3")),
            shell.layers,
        )
        // The Viewer pages; Back returns to the Detail on the Viewer's image, then closes it.
        dispatch(ShellAction.ChangeViewerMedia("media-1"))
        pressBack()
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail("catalog-complete")), shell.layers)
        rule.onNodeWithContentDescription("第 1 张图像：合成图像media-1")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        assertEquals(1, sources.reads.size)
        pressBack()
        assertEquals(emptyList<ShellLayer>(), shell.layers)
    }

    @Test
    fun theBackButtonClosesTheDetail() {
        shellWith(FakeDetailSources().apply { answers += DetailAnswer.Value(completeDetail()) })
        dispatch(ShellAction.OpenDetail("catalog-complete"))
        rule.onNode(pane("资料详情")).assertExists()
        rule.onNodeWithContentDescription("返回").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<ShellLayer>(), shell.layers)
    }

    @Test
    fun searchThenDetailThenBackKeepsSearch() {
        shellWith(FakeDetailSources().apply { answers += DetailAnswer.Value(completeDetail()) })
        dispatch(ShellAction.OpenSearch)
        dispatch(ShellAction.OpenDetail("catalog-complete"))
        assertEquals(listOf(ShellLayer.Search, ShellLayer.Detail("catalog-complete")), shell.layers)
        pressBack()
        assertEquals(listOf<ShellLayer>(ShellLayer.Search), shell.layers)
        rule.onNode(pane("搜索")).assertExists()
    }

    @Test
    fun aStoredDetailRendersAtOnceAndARefresh404ReplacesItWithNotFound() {
        val sources = FakeDetailSources(storedDetail = completeDetail(), layout = FeedLayout.DOUBLE).apply {
            answers += DetailAnswer.Failure(ReadingFailure.NOT_FOUND, 404)
            gate = CompletableDeferred()
        }
        shellWith(sources)
        dispatch(ShellAction.OpenDetail("catalog-complete"))
        rule.onNodeWithTag(HERO_DETAIL_TAG).performScrollToKey("identity")
        rule.onNodeWithText("完整详情").assertExists()
        sources.gate!!.complete(Unit)
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithText("未找到这项资料").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("完整详情").assertCountEquals(0)
        assertEquals(listOf("catalog-complete"), sources.forgotten)
    }

    @Test
    fun retryReadsTheDetailAgainOnlyWhenTapped() {
        val sources = FakeDetailSources().apply {
            answers += DetailAnswer.Failure(ReadingFailure.UNAVAILABLE, 503)
            answers += DetailAnswer.Value(completeDetail())
        }
        shellWith(sources)
        dispatch(ShellAction.OpenDetail("catalog-complete"))
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithText("暂时无法加载资料").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, sources.reads.size)
        rule.onNodeWithText("重试").performClick()
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithText("暂时无法加载资料").fetchSemanticsNodes().isEmpty() }
        rule.waitForIdle()
        assertEquals(2, sources.reads.size)
        rule.onAllNodesWithText("重试").assertCountEquals(0)
    }

    // The Viewer over the Detail (M06, M25), through the shell.

    private fun viewerActions(): Map<String, () -> Boolean> {
        val node = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNode()
        return node.config[SemanticsActions.CustomActions].associate { it.label to it.action }
    }

    private fun viewerAction(label: String) {
        val action = viewerActions().getValue(label)
        rule.runOnUiThread { action() }
        rule.waitForIdle()
    }

    @Test
    fun theViewerPagesTheDetailImagesAndBackReturnsTheCarouselToTheViewersImage() {
        val media = (1..3).map { detailMedia("media-$it") }
        val sources = FakeDetailSources(layout = FeedLayout.DOUBLE).apply { answers += DetailAnswer.Value(completeDetail(media = media)) }
        shellWith(sources)
        dispatch(ShellAction.OpenDetail("catalog-complete"))
        rule.onNodeWithContentDescription("查看图像：合成图像media-1").performClick()
        rule.waitForIdle()
        val viewer = { id: String -> ShellLayer.Viewer(ViewerOwner.Detail("catalog-complete"), id) }
        assertEquals(listOf(ShellLayer.Detail("catalog-complete"), viewer("media-1")), shell.layers)
        rule.onNode(pane("图像查看")).assertExists()
        rule.onNodeWithText("1 / 3").assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("第 1 张图像：合成图像media-1")))
        assertEquals(setOf("下一张图像"), viewerActions().keys)

        // Paging keeps one Viewer layer and moves its image.
        viewerAction("下一张图像")
        viewerAction("下一张图像")
        assertEquals(listOf(ShellLayer.Detail("catalog-complete"), viewer("media-3")), shell.layers)
        viewerAction("上一张图像")
        assertEquals(viewer("media-2"), shell.layers.last())

        pressBack()
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail("catalog-complete")), shell.layers)
        rule.onNode(pane("资料详情")).assertExists()
        rule.onNodeWithContentDescription("第 2 张图像：合成图像media-2")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rule.onNodeWithText("2 / 3").assertExists()
        assertEquals(1, sources.reads.size)
    }

    @Test
    fun aTapClosesTheViewerOnTheSameCalligraphyImage() {
        val media = (1..3).map { detailMedia("media-$it") }
        val sources = FakeDetailSources(layout = FeedLayout.SINGLE).apply { answers += DetailAnswer.Value(completeDetail(media = media)) }
        shellWith(sources)
        dispatch(ShellAction.OpenDetail("catalog-complete"))
        rule.onNodeWithContentDescription("查看图像：合成图像media-1").performClick()
        rule.waitForIdle()
        viewerAction("下一张图像")
        assertEquals(ShellLayer.Viewer(ViewerOwner.Detail("catalog-complete"), "media-2"), shell.layers.last())
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).performTouchInput { down(center); up() }
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail("catalog-complete")), shell.layers)
        rule.onNodeWithContentDescription("第 2 张图像：合成图像media-2")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    @Test
    fun aViewerRestoredOverAMissingImageCloses() {
        val sources = FakeDetailSources().apply { answers += DetailAnswer.Value(completeDetail()) }
        shellWith(
            sources,
            ShellState(layers = listOf(ShellLayer.Detail("catalog-complete"), ShellLayer.Viewer(ViewerOwner.Detail("catalog-complete"), "media-gone"))),
        )
        rule.waitWithMainLooper(WAIT_MS) { shell.layers.size == 1 }
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail("catalog-complete")), shell.layers)
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
