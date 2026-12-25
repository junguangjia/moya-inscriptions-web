package com.artvenn.app.discover

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.artvenn.app.authors.POST_AUTHOR_TAG
import com.artvenn.app.data.FakeCommunitySources
import com.artvenn.app.data.LocalPostReads
import com.artvenn.app.data.PostReads
import com.artvenn.app.data.authorId
import com.artvenn.app.data.profile
import com.artvenn.app.data.userWork
import com.artvenn.app.data.workId
import com.artvenn.app.detail.WORK_DETAIL_LAYER_TAG
import com.artvenn.app.profile.PROFILE_LAYER_TAG
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.CatalogContributor
import com.artvenn.model.CatalogExcerptSource
import com.artvenn.model.ContentCard
import com.artvenn.model.ContributorAttribution
import com.artvenn.model.ContributorRole
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.RankingVersion
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A work post's author header (N01) and openers and body read (N08) in 发现, through the shell on
 * fake sources, against apps/web/features/authors/feed-post-author.test.tsx and the body rules of
 * feed-post-body.tsx.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkPostTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var shell by mutableStateOf(ShellState())
    private val community = FakeCommunitySources()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val reads = PostReads(community, scope)

    private val author = authorId('a')

    @After
    fun stop() {
        scope.cancel()
    }

    /** A new 发现 queue holding [items] and nothing more. */
    private fun shellWith(vararg items: ContentCard) {
        val sources = FakeDiscoverSources().apply {
            serve = { request ->
                val creating = request.queue == null
                val page = if (creating) items.toList() else emptyList()
                DiscoverQueuePage(page, page.indices.map { it + 1L }, false, QUEUE_ONE, RankingVersion.OPEN, SYNTHETIC_RESUME_ONE.takeIf { creating })
            }
        }
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalDiscoverSources provides lazyOf(sources), LocalPostReads provides lazyOf(reads)) {
                    ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
                }
            }
        }
        rule.waitForIdle()
    }

    /** A work post by [by] (images 0: a text post, which keeps several posts on screen). */
    private fun post(id: String, title: String = "合成作品", excerpt: String? = null, by: String? = author, images: Int = 0) =
        workItem(id, title, excerpt = excerpt, images = images, authorId = by)

    private fun click(node: androidx.compose.ui.test.SemanticsNodeInteraction) {
        node.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun scrollTo(id: String) {
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).performScrollToKey("card:work:$id")
        rule.waitForIdle()
    }

    // feed-post-author.test.tsx: "reads each distinct author once for every post of that author",
    // "opens the author's profile from the avatar and name", "offers no follow to a guest".
    @Test
    fun theHeaderNamesTheAuthorOpensTheProfileAndOffersNoFollow() {
        community.profiles[author] = profile(author, studioName = "临池斋")
        shellWith(post(workId('1'), "合成作品一"), post(workId('2'), "合成作品二"))
        rule.onAllNodesWithContentDescription("查看 墨池拾遗 的主页").assertCountEquals(2)
        scrollTo(workId('2'))
        assertEquals(listOf(author), community.authorRequests)
        val header = rule.onAllNodesWithContentDescription("查看 墨池拾遗 的主页")
        header[0].assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        // The name and plaque are drawn; the button's name replaces them for accessibility.
        rule.onAllNodesWithText("墨池拾遗").assertCountEquals(0)
        rule.onAllNodesWithText("关注").assertCountEquals(0)
        rule.onAllNodesWithText("已关注").assertCountEquals(0)
        rule.onAllNodesWithText("登录后关注").assertCountEquals(0)

        click(header[0])
        assertEquals(listOf<ShellLayer>(ShellLayer.Profile(author)), shell.layers)
        // The profile layer (without profile reads here: the pending name) closes with Back.
        rule.onNodeWithTag(PROFILE_LAYER_TAG).assertExists()
        rule.onNodeWithText("作者主页").assertExists()
        pressBack()
        assertEquals(emptyList<ShellLayer>(), shell.layers)
    }

    // feed-post-author.test.tsx: "keeps a bare header when the author cannot be read".
    @Test
    fun aPendingHeaderKeepsItsHeightAndAnUnreadableAuthorStaysBare() {
        val gate = CompletableDeferred<Unit>()
        community.authorGate = gate
        shellWith(post(workId('1')))
        rule.onNodeWithContentDescription("查看作者").assertExists()
        rule.onNodeWithTag(POST_AUTHOR_TAG).assertHeightIsAtLeast(56.dp)
        rule.runOnUiThread { gate.complete(Unit) }
        rule.waitForIdle()
        // No profile answered: the header stays bare and still opens the profile.
        rule.onNodeWithContentDescription("查看作者").assertExists()
        rule.onNodeWithTag(POST_AUTHOR_TAG).assertHeightIsAtLeast(56.dp)
        click(rule.onNodeWithContentDescription("查看作者"))
        assertEquals(listOf<ShellLayer>(ShellLayer.Profile(author)), shell.layers)
    }

    @Test
    fun aCatalogPostKeepsItsA1PartsWithoutAnAuthorHeader() {
        shellWith(catalogItem("stele-1", "合成碑刻一"))
        rule.onAllNodesWithTag(POST_AUTHOR_TAG).assertCountEquals(0)
        assertEquals(emptyList<String>(), community.authorRequests)
        click(rule.onNodeWithContentDescription("查看详情"))
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail("stele-1")), shell.layers)
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aCatalogPostShowsItsMetadataAndExpandsItsTranscriptionInPlace() {
        val excerpt = "合成正文可在发现页展开完整阅读。".repeat(12)
        shellWith(
            catalogItem("stele-1", "合成碑刻一").copy(
                periodLabel = "合成样例",
                scriptStyle = "楷书",
                excerpt = excerpt,
                excerptSource = CatalogExcerptSource.TRANSCRIPTION,
                contributors = listOf(
                    CatalogContributor("不显示", ContributorRole.TEXT_AUTHOR),
                    CatalogContributor("甲", ContributorRole.CALLIGRAPHER, ContributorAttribution.TRADITIONAL),
                    CatalogContributor("乙", ContributorRole.CALLIGRAPHER),
                    CatalogContributor("丙", ContributorRole.CALLIGRAPHER),
                ),
            ),
        )
        rule.onNodeWithText("合成样例 · 传甲、乙等 · 楷书").assertExists()
        rule.onAllNodesWithText("释文：合成正文", substring = true).assertCountEquals(1)
        rule.onAllNodesWithText("释文：$excerpt").assertCountEquals(0)
        click(rule.onNodeWithContentDescription("展开正文"))
        rule.onNodeWithText("释文：$excerpt").assertExists()
        click(rule.onNodeWithContentDescription("收起正文"))
        rule.onAllNodesWithText("释文：$excerpt").assertCountEquals(0)
        click(rule.onNodeWithContentDescription("查看合成碑刻一详情"))
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail("stele-1")), shell.layers)
        assertEquals(emptyList<String>(), community.workRequests)
    }

    @Test
    @Config(qualifiers = "w393dp-h873dp")
    fun touchingTheTitleAndBodyBothOpenTheSameWorkDetail() {
        val work = workId('1')
        shellWith(post(work, "合成作品一", excerpt = "合成正文", images = 1))
        rule.onNodeWithContentDescription("打开合成作品一")
            .assertHeightIsAtLeast(48.dp)
            .performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.WorkDetail(work)), shell.layers)
        rule.onNodeWithTag(WORK_DETAIL_LAYER_TAG).assertExists()
        // The layer's own 返回 closes it.
        click(rule.onNodeWithContentDescription("返回"))
        assertEquals(emptyList<ShellLayer>(), shell.layers)
        // The body opens the same Detail.
        rule.onNodeWithContentDescription("查看详情").performTouchInput { click() }
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.WorkDetail(work)), shell.layers)
    }

    @Test
    fun aWorkWithoutBodyTextEndsInViewDetail() {
        val work = workId('1')
        shellWith(post(work, "合成作品一", images = 1))
        click(rule.onNodeWithContentDescription("查看详情"))
        assertEquals(listOf<ShellLayer>(ShellLayer.WorkDetail(work)), shell.layers)
        assertEquals(emptyList<String>(), community.workRequests)
    }

    @Test
    fun theBodyIsReadOnceWhenItFirstBecomesVisible() {
        val ids = ('1'..'8').map(::workId)
        ids.forEach { community.works[it] = userWork(it, "全文$it") }
        shellWith(*ids.map { post(it, "合成作品${it.last()}", excerpt = "摘要${it.last()}") }.toTypedArray())
        val last = ids.last()
        // Far below the viewport: not read yet.
        assertEquals(false, last in community.workRequests)
        assertEquals(1, community.workRequests.count { it == ids.first() })
        rule.onNodeWithText("全文${ids.first()}").assertExists()

        scrollTo(last)
        rule.onNodeWithText("全文$last").assertExists()
        scrollTo(ids.first())
        scrollTo(last)
        // One read per work, however often its post leaves and returns.
        community.workRequests.groupingBy { it }.eachCount().forEach { (id, count) -> assertEquals(id, 1, count) }
        rule.onNodeWithText("全文$last").assertExists()
    }

    @Test
    fun aFailedReadKeepsTheExcerptAndRetryReadsOnceMore() {
        val work = workId('1')
        shellWith(post(work, "合成作品一", excerpt = "合成摘要"))
        assertEquals(listOf(work), community.workRequests)
        rule.onNodeWithText("合成摘要").assertExists()
        rule.onNodeWithText("正文暂时无法加载").assertExists()
        community.works[work] = userWork(work, "合成全文")
        click(rule.onNodeWithText("重试"))
        assertEquals(listOf(work, work), community.workRequests)
        rule.onNodeWithText("合成全文").assertExists()
        rule.onNodeWithText("合成摘要").assertDoesNotExist()
        rule.onNodeWithText("正文暂时无法加载").assertDoesNotExist()
    }

    // feed-post-body.tsx: expanding before the read answers shows 正文加载中…, then the full text.
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun expandingRevealsTheFullTextOnceRead() {
        val gate = CompletableDeferred<Unit>()
        community.workGate = gate
        val work = workId('1')
        val excerpt = "合成摘要".repeat(60)
        val full = excerpt + "合成全文结尾"
        community.works[work] = userWork(work, full)
        shellWith(post(work, "合成作品一", excerpt = excerpt))
        click(rule.onNodeWithContentDescription("展开正文"))
        rule.onNodeWithText("正文加载中…").assertExists()
        rule.runOnUiThread { gate.complete(Unit) }
        rule.waitForIdle()
        rule.onNodeWithText("正文加载中…").assertDoesNotExist()
        rule.onNodeWithText(full).assertExists()
        rule.onNodeWithContentDescription("收起正文").assertExists()
        assertEquals(listOf(work), community.workRequests)
    }

    @Test
    fun whileReadingACollapsedBodyShowsNoStatusAndAFailureShowsInEitherState() {
        val gate = CompletableDeferred<Unit>()
        community.workGate = gate
        val work = workId('1')
        shellWith(post(work, "合成作品一", excerpt = "合成摘要"))
        assertEquals(listOf(work), community.workRequests)
        // 正文加载中… shows only while expanded; collapsed, the excerpt stands alone.
        rule.onNodeWithText("正文加载中…").assertDoesNotExist()
        rule.runOnUiThread { gate.complete(Unit) }
        rule.waitForIdle()
        rule.onNodeWithText("合成摘要").assertExists()
        rule.onNodeWithText("正文暂时无法加载").assertExists()
        rule.onNodeWithText("正文加载中…").assertDoesNotExist()
    }
}
