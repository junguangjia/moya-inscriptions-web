package com.artvenn.app.actions

import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.artvenn.app.data.ContentActions
import com.artvenn.app.data.ContentActionsHandle
import com.artvenn.app.data.ContentNotice
import com.artvenn.app.data.LocalWorkDetailSources
import com.artvenn.app.data.FakeContentStates
import com.artvenn.app.data.LocalContentActions
import com.artvenn.app.data.MemoryFavoritesStore
import com.artvenn.app.data.SHARE_WEB_ORIGIN
import com.artvenn.app.detail.CALLIGRAPHY_DETAIL_TAG
import com.artvenn.app.detail.DetailAnswer
import com.artvenn.app.detail.FakeDetailSources
import com.artvenn.app.detail.FakeWorkDetailSources
import com.artvenn.app.detail.LocalDetailSources
import com.artvenn.app.detail.WorkAnswer
import com.artvenn.app.detail.DetailScreen
import com.artvenn.app.detail.DetailUiState
import com.artvenn.app.detail.HERO_DETAIL_TAG
import com.artvenn.app.detail.WORK_ID
import com.artvenn.app.detail.WorkDetailScreen
import com.artvenn.app.detail.WorkDetailUiState
import com.artvenn.app.detail.completeDetail
import com.artvenn.app.detail.detailWork
import com.artvenn.app.discover.FakeDiscoverSources
import com.artvenn.app.discover.LocalDiscoverSources
import com.artvenn.app.discover.QUEUE_ONE
import com.artvenn.app.discover.SYNTHETIC_RESUME_ONE
import com.artvenn.app.discover.catalogItem
import com.artvenn.app.discover.workItem
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.RankingVersion
import com.artvenn.reading.CatalogDetailPresenter
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.WorkDetailPresenter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Share and device favorites in the 发现 post row and the Detail actions (N09, N10, N13), against
 * apps/web/features/quick-actions/feed-post-actions.test.tsx ("orders like, comment, share and
 * favorite…" without 喜欢 and 评论, "holds like and favorite until the viewer's state is known",
 * "shows no number for a zero or unknown count") and content-actions.test.tsx ("hides zero totals
 * and renders exact server totals beside the symbols", "loads aggregate counts for guests while
 * local favorites do not inflate server totals"), with r6 rulings 2, 4 and 5.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ContentActionsScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = MemoryFavoritesStore()
    private val states = FakeContentStates()
    private var shell by mutableStateOf(ShellState())

    private val work = workItem("work-" + "1".repeat(32), "合成作品一", images = 0)
    private val workTarget = work.target
    private val catalogTarget = ContentTarget(ContentTargetType.CATALOG, "catalog-complete")

    @After
    fun stop() {
        scope.cancel()
    }

    private fun actions(origin: String? = SHARE_WEB_ORIGIN) = ContentActions(
        store = { store },
        readState = states::read,
        webOrigin = origin,
        scope = scope,
        clock = SystemClock::uptimeMillis,
    )

    @Composable
    private fun Provided(actions: ContentActions, content: @Composable () -> Unit) {
        ArtVennTheme(ArtVennAppearance.LIGHT) {
            CompositionLocalProvider(LocalContentActions provides ContentActionsHandle { actions }) { content() }
        }
    }

    /** The shell with a 发现 queue holding [items], and the content actions on [origin]. */
    private fun shellWith(vararg items: ContentCard, origin: String? = SHARE_WEB_ORIGIN) {
        val sources = FakeDiscoverSources().apply {
            serve = { request ->
                val creating = request.queue == null
                val page = if (creating) items.toList() else emptyList()
                DiscoverQueuePage(page, page.indices.map { it + 1L }, false, QUEUE_ONE, RankingVersion.OPEN, SYNTHETIC_RESUME_ONE.takeIf { creating })
            }
        }
        val actions = actions(origin)
        rule.setContent {
            Provided(actions) {
                CompositionLocalProvider(LocalDiscoverSources provides lazyOf(sources)) {
                    ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
                }
            }
        }
        rule.waitForIdle()
    }

    private fun click(node: SemanticsNodeInteraction) {
        node.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    private fun pressed(value: Boolean) = SemanticsMatcher.expectValue(
        SemanticsProperties.ToggleableState,
        if (value) ToggleableState.On else ToggleableState.Off,
    )

    private fun assertNoLikeOrComment() {
        rule.onAllNodesWithContentDescription("喜欢").assertCountEquals(0)
        rule.onAllNodesWithContentDescription("评论").assertCountEquals(0)
        rule.onAllNodesWithContentDescription("更多操作").assertCountEquals(0)
    }

    @Test
    fun aPostRowHasShareAndFavoriteBeforeTheTrailingActionAndNoLikeOrComment() {
        shellWith(work)
        val group = rule.onNodeWithTag(CONTENT_ACTIONS_TAG)
        group.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("内容操作")))
        // feed-post-actions order without 喜欢 and 评论: 分享, 收藏, then the trailing 查看详情.
        assertEquals(listOf("分享", "收藏", "查看详情"), group.actionLabels())
        assertNoLikeOrComment()
        rule.onNodeWithContentDescription("分享").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithContentDescription("收藏").assertHeightIsAtLeast(48.dp).assert(pressed(false)).assertIsEnabled()
        // The feed makes no state read for a guest: no counts.
        assertEquals(emptyList<ContentTarget>(), states.requests)
    }

    @Test
    fun withoutAWebOriginThePostHasNoShareAction() {
        shellWith(work, origin = "")
        assertEquals(listOf("收藏", "查看详情"), rule.onNodeWithTag(CONTENT_ACTIONS_TAG).actionLabels())
        rule.onAllNodesWithContentDescription("分享").assertCountEquals(0)
    }

    @Test
    fun shareOpensTheShareSheetWithTheWebLinkOfTheRecord() {
        shellWith(work)
        click(rule.onNodeWithContentDescription("分享"))
        val chooser = shadowOf(rule.activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        @Suppress("DEPRECATION")
        val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        assertEquals("$SHARE_WEB_ORIGIN/?workId=${workTarget.id}#detail", send.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals("合成作品一", send.getStringExtra(Intent.EXTRA_TITLE))
        // No toast: the share sheet is the feedback (r6 ruling 4).
        rule.onAllNodesWithText("已分享").assertCountEquals(0)
        rule.onAllNodesWithText("链接已复制").assertCountEquals(0)
    }

    @Test
    fun aCatalogPostSharesItsCatalogLink() {
        shellWith(catalogItem("catalog-7"))
        click(rule.onNodeWithContentDescription("分享"))
        @Suppress("DEPRECATION")
        val send = shadowOf(rule.activity).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("$SHARE_WEB_ORIGIN/?catalogId=catalog-7#detail", send.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun favoriteTogglesTheDeviceFavoriteWithTheWebToastsAndUndo() {
        shellWith(work)
        val favorite = rule.onNodeWithContentDescription("收藏")
        click(favorite)
        favorite.assert(pressed(true))
        assertEquals(listOf(workTarget), store.state.value.targets)
        rule.onNodeWithText("已收藏在本机；登录后可合并到账户").assertExists()
        rule.onAllNodesWithText("撤销取消收藏").assertCountEquals(0)

        click(favorite)
        favorite.assert(pressed(false))
        assertEquals(emptyList<ContentTarget>(), store.state.value.targets)
        rule.onNodeWithText("已取消本机收藏").assertExists()

        click(rule.onNodeWithText("撤销取消收藏"))
        favorite.assert(pressed(true))
        assertEquals(listOf(workTarget), store.state.value.targets)
        rule.onNodeWithText("已恢复收藏").assertExists()
        rule.onAllNodesWithText("撤销取消收藏").assertCountEquals(0)
        // No server write: the only reads are none at all.
        assertEquals(emptyList<ContentTarget>(), states.requests)
    }

    @Test
    fun favoriteWaitsUntilTheDeviceFavoritesAreKnown() {
        store.readGate = CompletableDeferred()
        val actions = actions()
        var shown by mutableStateOf(false)
        rule.setContent {
            Provided(actions) {
                if (shown) PostActionRow(workTarget, "合成作品一", trailing = null)
            }
        }
        // Not read before a 收藏 button shows.
        assertEquals(0, store.collected)
        rule.runOnUiThread { shown = true }
        rule.waitForIdle()
        assertEquals(1, store.collected)
        // feed-post-actions: 收藏 is held until the state is known; 分享 is not.
        rule.onNodeWithContentDescription("收藏").assertIsNotEnabled()
        rule.onNodeWithContentDescription("分享").assertIsEnabled()
        store.readGate!!.complete(Unit)
        rule.waitForIdle()
        rule.onNodeWithContentDescription("收藏").assertIsEnabled().assert(pressed(false))
    }

    private fun catalogDetail(layout: FeedLayout, actions: ContentActions = actions()) {
        val state = DetailUiState.Loaded(CatalogDetailPresenter.present(completeDetail()))
        rule.setContent {
            Provided(actions) {
                DetailScreen(state, layout, null, onBack = {}, onOpenViewer = {}, onRetry = {})
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag(if (layout == FeedLayout.SINGLE) CALLIGRAPHY_DETAIL_TAG else HERO_DETAIL_TAG).performScrollToKey("actions")
        rule.waitForIdle()
    }

    @Test
    fun calligraphyCatalogDetailShowsShareThenFavoriteWithTheGroupedServerTotal() {
        states.counts[catalogTarget] = 9410
        catalogDetail(FeedLayout.SINGLE)
        assertEquals(listOf("分享", "收藏"), rule.onNodeWithTag(CONTENT_ACTIONS_TAG).actionLabels())
        rule.onNodeWithContentDescription("收藏").assert(hasText("9,410"))
        assertNoLikeOrComment()
        assertEquals(listOf(catalogTarget), states.requests)
    }

    @Test
    fun heroCatalogDetailShowsFavoriteThenShareWithTheExactTotalWhichDeviceFavoritesDoNotInflate() {
        states.counts[catalogTarget] = 1234
        catalogDetail(FeedLayout.DOUBLE)
        assertEquals(listOf("收藏", "分享"), rule.onNodeWithTag(CONTENT_ACTIONS_TAG).actionLabels())
        val favorite = rule.onNodeWithContentDescription("收藏")
        favorite.assert(hasText("1234")).assertHeightIsAtLeast(48.dp)
        click(favorite)
        favorite.assert(pressed(true)).assert(hasText("1234"))
        assertEquals(listOf(catalogTarget), store.state.value.targets)
        assertNoLikeOrComment()
        // One state read for the Detail, none for the toggle.
        assertEquals(listOf(catalogTarget), states.requests)
    }

    @Test
    fun aZeroOrUnreadableTotalIsHidden() {
        states.counts[catalogTarget] = 0
        catalogDetail(FeedLayout.DOUBLE)
        rule.onNodeWithContentDescription("收藏").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text))
    }

    @Test
    fun aFailedStateReadKeepsTheActionsWithoutATotal() {
        catalogDetail(FeedLayout.SINGLE)
        rule.onNodeWithContentDescription("收藏").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Text)).assertIsEnabled()
        rule.onNodeWithContentDescription("分享").assertIsEnabled()
    }

    @Test
    fun theCatalogDetailSharesItsCatalogLinkUnderItsTitle() {
        catalogDetail(FeedLayout.DOUBLE)
        click(rule.onNodeWithContentDescription("分享"))
        @Suppress("DEPRECATION")
        val send = shadowOf(rule.activity).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("$SHARE_WEB_ORIGIN/?catalogId=catalog-complete#detail", send.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals("完整详情", send.getStringExtra(Intent.EXTRA_TITLE))
    }

    private fun workDetail(available: Boolean, layout: FeedLayout, title: String = "春日临帖") {
        val state = WorkDetailUiState.Loaded(WorkDetailPresenter.present(detailWork(available = available, title = title)))
        val actions = actions()
        rule.setContent {
            Provided(actions) {
                WorkDetailScreen(state, layout, null, onBack = {}, onOpenViewer = {}, onOpenProfile = {}, onRetry = {})
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun anAvailableWorkDetailShowsTheActionsAfterTheAuthorRow() {
        val target = ContentTarget(ContentTargetType.WORK, WORK_ID)
        states.counts[target] = 2
        workDetail(available = true, layout = FeedLayout.SINGLE)
        assertEquals(listOf("分享", "收藏"), rule.onNodeWithTag(CONTENT_ACTIONS_TAG).actionLabels())
        rule.onNodeWithContentDescription("收藏").assert(hasText("2"))
        click(rule.onNodeWithContentDescription("分享"))
        @Suppress("DEPRECATION")
        val send = shadowOf(rule.activity).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("$SHARE_WEB_ORIGIN/?workId=$WORK_ID#detail", send.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals("春日临帖", send.getStringExtra(Intent.EXTRA_TITLE))
        assertNoLikeOrComment()
    }

    @Test
    fun anUntitledWorkSharesUnderTheUntitledLabel() {
        workDetail(available = true, layout = FeedLayout.DOUBLE, title = "")
        assertEquals(listOf("收藏", "分享"), rule.onNodeWithTag(CONTENT_ACTIONS_TAG).actionLabels())
        click(rule.onNodeWithContentDescription("分享"))
        @Suppress("DEPRECATION")
        val send = shadowOf(rule.activity).nextStartedActivity.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
        assertEquals("未命名作品", send.getStringExtra(Intent.EXTRA_TITLE))
    }

    @Test
    fun anUnavailableWorkDetailHasNoActionsAndReadsNoState() {
        workDetail(available = false, layout = FeedLayout.SINGLE)
        rule.onAllNodesWithTag(CONTENT_ACTIONS_TAG).assertCountEquals(0)
        rule.onNodeWithText("此作品当前不可公开访问。").assertExists()
        assertEquals(emptyList<ContentTarget>(), states.requests)
    }

    @Test
    fun withoutContentActionsTheDetailHasNoActionsRow() {
        val state = DetailUiState.Loaded(CatalogDetailPresenter.present(completeDetail()))
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                DetailScreen(state, FeedLayout.DOUBLE, null, onBack = {}, onOpenViewer = {}, onRetry = {})
            }
        }
        rule.waitForIdle()
        rule.onAllNodesWithTag(CONTENT_ACTIONS_TAG).assertCountEquals(0)
        assertNull(states.requests.firstOrNull())
    }

    // The feedback region (F2, P5) and the refused device history write (N12, work-detail.tsx).

    /** The shell over [initial] with the content actions behind [handle] and the Detail reads given. */
    private fun shellWithHandle(
        handle: ContentActionsHandle,
        initial: ShellState = ShellState(),
        detail: FakeDetailSources? = null,
        work: FakeWorkDetailSources? = null,
    ) {
        shell = initial
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(
                    LocalContentActions provides handle,
                    LocalDetailSources provides detail?.let { lazyOf(it) },
                    LocalWorkDetailSources provides work?.let { lazyOf(it) },
                ) {
                    ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun theFeedbackRegionBuildsNoContentActionsUntilSomethingIsPosted() {
        var built = 0
        val handle = ContentActionsHandle { built++; actions() }
        shellWithHandle(handle)
        assertFalse("The shell's first frame builds no content actions", handle.isInitialized())
        assertEquals(0, built)
        rule.onAllNodesWithText("浏览记录无法保存在本机").assertCountEquals(0)

        rule.runOnUiThread { handle.value.post(ContentNotice.HISTORY_FAILED) }
        rule.waitForIdle()
        rule.onNodeWithText("浏览记录无法保存在本机").assertExists()
        assertEquals(1, built)
    }

    @Test
    fun aCatalogDetailWhoseHistoryWriteIsRefusedShowsTheWebToast() {
        val detail = FakeDetailSources().apply {
            answers += DetailAnswer.Value(completeDetail())
            refuseHistory = true
        }
        shellWithHandle(ContentActionsHandle { actions() }, ShellReducer.reduce(ShellState(), ShellAction.OpenDetail("catalog-complete")), detail = detail)
        waitWithMainLooper { detail.recordAttempts.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText("浏览记录无法保存在本机").assertExists()
        assertTrue("Nothing kept", detail.recorded.isEmpty())
        assertEquals(listOf("catalog-complete"), detail.recordAttempts)
    }

    @Test
    fun aCatalogDetailWhoseHistoryWriteIsKeptShowsNoToast() {
        val detail = FakeDetailSources().apply { answers += DetailAnswer.Value(completeDetail()) }
        shellWithHandle(ContentActionsHandle { actions() }, ShellReducer.reduce(ShellState(), ShellAction.OpenDetail("catalog-complete")), detail = detail)
        waitWithMainLooper { detail.recorded.isNotEmpty() }
        rule.waitForIdle()
        rule.onAllNodesWithText("浏览记录无法保存在本机").assertCountEquals(0)
    }

    @Test
    fun aWorkDetailWhoseHistoryWriteIsRefusedShowsTheWebToast() {
        val work = FakeWorkDetailSources().apply {
            answers += WorkAnswer.Value(detailWork())
            refuseHistory = true
        }
        shellWithHandle(ContentActionsHandle { actions() }, ShellReducer.reduce(ShellState(), ShellAction.OpenWorkDetail(WORK_ID)), work = work)
        waitWithMainLooper { work.recordAttempts.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText("浏览记录无法保存在本机").assertExists()
        assertTrue("Nothing kept", work.recorded.isEmpty())
        assertEquals(listOf(WORK_ID), work.recordAttempts)
    }

    /** Waits for [condition], running the main Looper before each check (work posted to it is fed in). */
    private fun waitWithMainLooper(condition: () -> Boolean) {
        rule.waitUntil(WAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    private companion object {
        const val WAIT_MS = 30_000L // generous under machine load; only bounds a hang
    }
}

internal fun SemanticsNodeInteraction.actionLabels(): List<String> {
    fun labelsIn(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.ContentDescription) ?: node.children.flatMap(::labelsIn)

    return fetchSemanticsNode().children.flatMap(::labelsIn)
}
