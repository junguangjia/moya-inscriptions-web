package com.artvenn.app.detail

import com.artvenn.app.waitWithMainLooper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import com.artvenn.app.data.LocalWorkDetailSources
import com.artvenn.app.data.OwnerWorkDetail
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.app.shell.ViewerOwner
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.UserWork
import com.artvenn.model.WorkAuthorship
import com.artvenn.model.WorkAuthorshipKind
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.LinkRouter
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.WorkDetailFailure
import com.artvenn.reading.WorkDetailPresenter
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The work Detail layer's semantics tree and state (N05 to N07, N15), against the guest cases of
 * apps/web/features/detail/catalog-detail-screen.test.tsx ("marks a real content update as 编辑于…",
 * "names an untitled work only for assistive technology", "presents a text-only work without a
 * missing-image block…", "shows a work's authorship to every reader…"),
 * calligraphy-detail-layout.test.tsx ("reads an untitled text-only work in the same strip…"),
 * work-detail.test.tsx ("links an unframed author identity to the profile for every reader") and
 * feed-post-stage.test.tsx ("badges a Live Photo still on the first image only").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkDetailScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<String>()
    private val profiles = mutableListOf<String>()
    private var backs = 0
    private var retries = 0
    private var screenState by mutableStateOf<WorkDetailUiState>(WorkDetailUiState.Opening)
    private var screenLayout by mutableStateOf(FeedLayout.SINGLE)
    private var composed = false

    @Test
    fun theNormalHeaderUsesIconsAndOnlyExposesAvailableActionsInMore() {
        var owner by mutableStateOf(false)
        var reporting by mutableStateOf(false)
        rule.setContent {
            Themed {
                WorkDetailScreen(
                    screenState, FeedLayout.DOUBLE, null,
                    onBack = {}, onOpenViewer = {}, onOpenProfile = {}, onRetry = {},
                    onOpenDiscussion = { opened += "comments" },
                    more = {
                        DetailMoreMenu(
                            entry = { null }, onOpenTimeline = { error("No timeline") },
                            onReport = if (reporting) ({ opened += "report" }) else null,
                            onManage = if (owner) ({ opened += "manage" }) else null,
                        )
                    },
                )
            }
        }
        val comments = rule.onNodeWithTag("detail-comments-open")
        val more = rule.onNodeWithContentDescription("更多操作")
        comments.assertDoesNotExist()
        more.assertDoesNotExist()
        rule.runOnIdle { screenState = loaded(detailWork()) }
        more.assertDoesNotExist()
        rule.onNodeWithText("评论").assertDoesNotExist()
        comments.assert(hasContentDescription("评论")).performClick()
        rule.runOnIdle { reporting = true }
        rule.onNodeWithText("举报").assertDoesNotExist()
        more.performClick()
        rule.onNodeWithText("管理作品").assertDoesNotExist()
        rule.onNodeWithText("举报").performClick()
        rule.onNodeWithText("举报").assertDoesNotExist()
        rule.runOnIdle { owner = true }
        rule.onNodeWithText("管理作品").assertDoesNotExist()
        more.performClick()
        rule.onNodeWithText("管理作品").performClick()
        rule.onNodeWithText("举报").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("comments", "report", "manage"), opened) }
        more.performClick()
        rule.runOnIdle { screenState = WorkDetailUiState.Failed(WorkDetailFailure.NOT_FOUND) }
        rule.onNodeWithText("管理作品").assertDoesNotExist()
        rule.onNodeWithText("举报").assertDoesNotExist()
        more.assertDoesNotExist()
        comments.assertDoesNotExist()
    }

    private fun loaded(work: UserWork) = WorkDetailUiState.Loaded(WorkDetailPresenter.present(work))

    @Composable
    private fun Themed(content: @Composable () -> Unit) {
        ArtVennTheme(ArtVennAppearance.LIGHT) { content() }
    }

    @Composable
    private fun Screen() {
        WorkDetailScreen(
            screenState,
            screenLayout,
            null,
            onBack = { backs += 1 },
            onOpenViewer = { opened += it },
            onOpenProfile = { profiles += it },
            onRetry = { retries += 1 },
        )
    }

    /** Shows [state] in [layout]: composed once per test, then changed in place. */
    private fun screen(state: WorkDetailUiState, layout: FeedLayout = FeedLayout.SINGLE) {
        if (composed) {
            rule.runOnUiThread {
                screenState = state
                screenLayout = layout
            }
        } else {
            screenState = state
            screenLayout = layout
            composed = true
            rule.setContent { Themed { Screen() } }
        }
        rule.waitForIdle()
    }

    /** The strip exposes each column as consecutive source text. */
    private fun stripText(value: String, exact: Boolean = false) = SemanticsMatcher("strip text \"$value\"") { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any {
            val shown = it.text.replace("\n", "")
            if (exact) shown == value else shown.contains(value)
        } == true
    }

    private fun inStrip(value: String, exact: Boolean = false) =
        rule.onNode(stripText(value, exact) and hasAnyAncestor(hasTestTag(READING_STRIP_TAG)))

    private fun scrollStripTo(key: String) {
        rule.onNodeWithTag(CALLIGRAPHY_WORK_DETAIL_TAG).performScrollToKey("strip")
        rule.onNodeWithTag(READING_STRIP_TAG).performScrollToKey(key)
    }

    private val hiddenHeading = hasContentDescription("未命名作品") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private val fullWork = detailWork(
        media = listOf(workMedia(1)),
        editedAt = "2026-09-12T08:00:00.000Z",
        authorship = COPY_PRACTICE,
        text = "临帖一通",
        authorStudioName = "临池斋",
    )

    // States.

    @Test
    fun theStatesShowTheWebCopyWithRetryOnlyWhenUnavailable() {
        screen(WorkDetailUiState.Opening)
        rule.onNodeWithContentDescription("返回").assertExists()
        rule.onAllNodesWithContentDescription("正在加载资料").assertCountEquals(0)
        rule.runOnUiThread { screenState = WorkDetailUiState.Loading }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("正在加载资料").assertExists()

        rule.runOnUiThread { screenState = WorkDetailUiState.Failed(WorkDetailFailure.NOT_FOUND) }
        rule.waitForIdle()
        rule.onNodeWithText("未找到这项资料").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("这项资料可能不存在，或已无法访问。").assertExists()
        rule.onAllNodesWithText("重试").assertCountEquals(0)

        rule.runOnUiThread { screenState = WorkDetailUiState.Failed(WorkDetailFailure.UNAVAILABLE) }
        rule.waitForIdle()
        rule.onNodeWithText("暂时无法加载资料").assertExists()
        rule.onNodeWithText("资料服务当前不可用，请返回后稍后再试。").assertExists()
        rule.onNodeWithText("重试").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithContentDescription("返回").performClick()
        assertEquals(1, retries)
        assertEquals(1, backs)
    }

    // 书法模式: the stage, the actions slot, 详情 and the strip.

    @Test
    fun theCalligraphyStripReadsTitleBodyPublicationAndAuthorship() {
        screen(loaded(fullWork))
        rule.onNodeWithTag(CALLIGRAPHY_WORK_DETAIL_TAG).performScrollToKey("strip")
        inStrip("春日临帖").assertExists()
        inStrip("临帖一通").assertExists()
        // 编辑于 followed by the long zh-CN form with the year; the date remains readable as a single string.
        inStrip("2026年9月").assertExists()
        inStrip("编辑于").assertExists()
        scrollStripTo("authorship:0")
        inStrip("作品性质", exact = true).assertExists()
        inStrip("临摹或练习", exact = true).assertExists()
        scrollStripTo("authorship-2:0")
        for (label in listOf("参考作品", "原作者", "来源")) inStrip(label, exact = true).assertExists()
        for (value in listOf("兰亭序", "王羲之", "碑帖拓本")) inStrip(value).assertExists()
        // The disabled 评论 tab preserves the Detail navigation layout.
        rule.onNodeWithText("详情").assertExists()
        rule.onNodeWithText("评论").assertIsNotEnabled()
        rule.onAllNodesWithText("收录于", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("作品管理").assertCountEquals(0)
    }

    @Test
    fun anUneditedWorkHasNoEditedMarkAndANeverPublishedOneNoDate() {
        screen(loaded(detailWork()))
        rule.onNodeWithTag(CALLIGRAPHY_WORK_DETAIL_TAG).performScrollToKey("strip")
        inStrip("2026年9月").assertExists()
        rule.onAllNodes(stripText("编辑于")).assertCountEquals(0)
        rule.runOnUiThread { screenState = loaded(detailWork(firstPublishedAt = null, editedAt = "2026-09-12T08:00:00.000Z")) }
        rule.waitForIdle()
        rule.onAllNodes(stripText("2026年")).assertCountEquals(0)
        rule.onAllNodes(stripText("编辑于")).assertCountEquals(0)
        // No authorship declared: no section, never an invented 原创.
        rule.onAllNodes(stripText("作品性质")).assertCountEquals(0)
    }

    @Test
    fun aLiveWorkBadgesItsFirstImageAndEveryImageCarriesTheTitle() {
        screen(loaded(detailWork(media = listOf(workMedia(1, live = true), workMedia(2, live = true)))))
        rule.onAllNodesWithContentDescription("实况照片").assertCountEquals(1)
        rule.onNodeWithContentDescription("第 2 张图像：春日临帖").assertExists()
        rule.onNodeWithContentDescription("查看图像：春日临帖").performClick()
        assertEquals(listOf(workMedia(1).id), opened)
        // No Live playback control (A4).
        rule.onAllNodesWithText("播放实况").assertCountEquals(0)
    }

    @Test
    fun anUntitledTextOnlyWorkHasAHiddenHeadingAndNoImageBlockInBothCompositions() {
        val work = detailWork(title = "", text = "只有正文")
        screen(loaded(work))
        rule.onAllNodesWithText("暂无公开图像", substring = true).assertCountEquals(0)
        rule.onAllNodesWithContentDescription("暂无公开图像", substring = true).assertCountEquals(0)
        rule.onNode(hiddenHeading).assertExists()
        rule.onNodeWithTag(CALLIGRAPHY_WORK_DETAIL_TAG).performScrollToKey("strip")
        inStrip("只有正文").assertExists()
        rule.onAllNodes(stripText("未命名作品")).assertCountEquals(0)
        rule.onAllNodesWithText("正文", substring = false).assertCountEquals(0)

        screen(loaded(work), FeedLayout.DOUBLE)
        rule.onAllNodesWithContentDescription("图像轮播").assertCountEquals(0)
        rule.onAllNodesWithContentDescription("图像").assertCountEquals(0)
        rule.onAllNodesWithText("暂无公开图像").assertCountEquals(0)
        rule.onNode(hiddenHeading).assertExists()
        rule.onNodeWithText("只有正文").assertExists()
        rule.onAllNodesWithText("未命名作品").assertCountEquals(0)
    }

    // 正常模式: the Hero composition.

    @Test
    fun theHeroShowsTheIdentityCardTheAuthorRowAndTheAuthorshipCard() {
        screen(loaded(fullWork), FeedLayout.DOUBLE)
        val list = rule.onNodeWithTag(HERO_WORK_DETAIL_TAG)
        rule.onNodeWithContentDescription("图像轮播").assertExists()
        list.performScrollToKey("identity")
        rule.onNodeWithText("春日临帖").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("临帖一通").assertExists()
        rule.onNodeWithText("2026年9月", substring = true).assertExists()
        rule.onNodeWithText("编辑于").assertExists()
        list.performScrollToKey("actions")
        rule.onNodeWithTag(WORK_AUTHOR_TAG).assertExists()
        list.performScrollToKey("authorship")
        rule.onNodeWithText("作品性质").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        rule.onNodeWithText("临摹或练习").assertExists()
        for ((label, value) in listOf("参考作品" to "兰亭序", "原作者" to "王羲之", "来源" to "碑帖拓本")) {
            rule.onNodeWithText(label).assertExists()
            rule.onNodeWithText(value).assertExists()
        }
        rule.onAllNodesWithText("评论").assertCountEquals(0)
    }

    @Test
    fun anOriginalWorkShowsItsKindWithoutReferencesAndAnUndeclaredOneNoSection() {
        screen(loaded(detailWork(authorship = WorkAuthorship(WorkAuthorshipKind.ORIGINAL, referenceTitle = "不显示"))), FeedLayout.DOUBLE)
        rule.onNodeWithTag(HERO_WORK_DETAIL_TAG).performScrollToKey("authorship")
        rule.onNodeWithText("原创").assertExists()
        rule.onAllNodesWithText("参考作品").assertCountEquals(0)
        rule.onAllNodesWithText("不显示").assertCountEquals(0)
        rule.runOnUiThread { screenState = loaded(detailWork()) }
        rule.waitForIdle()
        rule.onAllNodesWithText("作品性质").assertCountEquals(0)
        rule.onAllNodesWithText("原创").assertCountEquals(0)
    }

    @Test
    fun theAuthorRowOpensTheAuthorsProfileInBothCompositions() {
        for (layout in FeedLayout.entries) {
            profiles.clear()
            screen(loaded(fullWork), layout)
            rule.onNodeWithTag(if (layout == FeedLayout.SINGLE) CALLIGRAPHY_WORK_DETAIL_TAG else HERO_WORK_DETAIL_TAG).performScrollToKey("actions")
            rule.onNodeWithTag(WORK_AUTHOR_TAG)
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick))
                .performClick()
            assertEquals(listOf(WORK_AUTHOR), profiles)
            rule.onNodeWithText("临帖人").assertExists()
            rule.onNodeWithContentDescription("斋号：临池斋").assertExists()
        }
    }

    @Test
    fun anOwnerOnlyWorkCannotOfferPublicActionsInEitherLayout() {
        val privateWork = detailWork().copy(
            canEdit = true,
            visibility = com.artvenn.model.PublishingVisibility.SELF,
            publiclyVisible = false,
        )
        for (layout in FeedLayout.entries) {
            screen(loaded(privateWork), layout)
            rule.onNodeWithTag(if (layout == FeedLayout.SINGLE) CALLIGRAPHY_WORK_DETAIL_TAG else HERO_WORK_DETAIL_TAG)
                .performScrollToKey("actions")
            rule.onNodeWithText("此作品当前不可公开访问。").assertExists()
            rule.onAllNodesWithContentDescription("分享").assertCountEquals(0)
        }
    }

    @Test
    fun aWorkThatIsNotAvailableSaysSo() {
        screen(loaded(detailWork(available = false)), FeedLayout.DOUBLE)
        rule.onNodeWithTag(HERO_WORK_DETAIL_TAG).performScrollToKey("actions")
        rule.onNodeWithText("此作品当前不可公开访问。").assertExists()
        screen(loaded(detailWork()), FeedLayout.DOUBLE)
        rule.onAllNodesWithText("此作品当前不可公开访问。").assertCountEquals(0)
    }

    @Test
    fun theHeroKeepsItsScrollPositionAcrossRestoration() {
        val restoration = StateRestorationTester(rule)
        screenState = loaded(fullWork.copy(text = "长正文。".repeat(600)))
        screenLayout = FeedLayout.DOUBLE
        restoration.setContent { Themed { Screen() } }
        rule.onNodeWithTag(HERO_WORK_DETAIL_TAG).performScrollToKey("authorship")
        rule.onNodeWithText("作品性质").assertIsDisplayed()
        restoration.emulateSavedInstanceStateRestore()
        rule.onNodeWithText("作品性质").assertIsDisplayed()
    }

    // Through the shell, on fake sources.

    private var shell by mutableStateOf(ShellState())

    private fun shellWith(sources: FakeWorkDetailSources, initial: ShellState = ShellState()) {
        shell = initial
        rule.setContent {
            Themed {
                CompositionLocalProvider(LocalWorkDetailSources provides lazyOf(sources)) {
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

    private fun viewerAction(label: String) {
        val node = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNode()
        val action = node.config[SemanticsActions.CustomActions].first { it.label == label }.action
        rule.runOnUiThread { action() }
        rule.waitForIdle()
    }

    private val media = (1..3).map { workMedia(it) }
    private val viewer = { id: String -> ShellLayer.Viewer(ViewerOwner.WorkDetail(WORK_ID), id) }

    @Test
    fun anImageOpensTheViewerOverTheWorkAndBackReturnsToTheViewersImage() {
        val sources = FakeWorkDetailSources(layout = FeedLayout.DOUBLE).apply { answers += WorkAnswer.Value(detailWork(media = media)) }
        shellWith(sources)
        dispatch(ShellAction.OpenWorkDetail(WORK_ID))
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "资料详情")).assertExists()
        rule.onNodeWithContentDescription("查看图像：春日临帖").performClick()
        rule.waitForIdle()
        assertEquals(listOf(ShellLayer.WorkDetail(WORK_ID), viewer(media[0].id)), shell.layers)
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "图像查看")).assertExists()
        rule.onNodeWithText("1 / 3").assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("第 1 张图像：春日临帖")))
        viewerAction("下一张图像")
        assertEquals(viewer(media[1].id), shell.layers.last())
        pressBack()
        assertEquals(listOf<ShellLayer>(ShellLayer.WorkDetail(WORK_ID)), shell.layers)
        rule.onNodeWithText("2 / 3").assertExists()
        assertEquals(1, sources.reads.size)
        pressBack()
        assertEquals(emptyList<ShellLayer>(), shell.layers)
    }

    @Test
    fun theAuthorRowOpensTheProfileOverTheWorkAndBackReturnsToIt() {
        val sources = FakeWorkDetailSources().apply { answers += WorkAnswer.Value(detailWork()) }
        shellWith(sources)
        dispatch(ShellAction.OpenWorkDetail(WORK_ID))
        rule.onNodeWithTag(WORK_AUTHOR_TAG).performClick()
        rule.waitForIdle()
        assertEquals(listOf(ShellLayer.WorkDetail(WORK_ID), ShellLayer.Profile(WORK_AUTHOR)), shell.layers)
        pressBack()
        assertEquals(listOf<ShellLayer>(ShellLayer.WorkDetail(WORK_ID)), shell.layers)
        rule.onNodeWithTag(WORK_AUTHOR_TAG).assertExists()
        // The Detail kept its ViewModel under the profile: one read.
        assertEquals(1, sources.reads.size)
        assertEquals(listOf(WORK_ID), sources.recorded)
    }

    @Test
    fun aSameAccountIdentityCheckHidesTheOwnersWorkButKeepsItsReadingPosition() {
        val reader = IdentityState(WORK_AUTHOR, null, IdentityStatus.CONFIRMED, revision = 4, sequence = 1)
        val identity = MutableStateFlow(reader)
        val sources = FakeWorkDetailSources(layout = FeedLayout.DOUBLE, identity = identity).apply {
            ownerWork = OwnerWorkDetail(fullWork.copy(text = "长正文。".repeat(600), canEdit = true), reader.revision)
        }
        shellWith(sources)
        dispatch(ShellAction.OpenWorkDetail(WORK_ID, preferOwner = true))
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithTag(HERO_WORK_DETAIL_TAG).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag(HERO_WORK_DETAIL_TAG).performScrollToKey("authorship")
        rule.onNodeWithText("作品性质").assertIsDisplayed()

        // The foreground re-check of the same account: the owner's work leaves the tree, the skeleton shows.
        rule.runOnIdle { identity.value = reader.copy(status = IdentityStatus.CHECKING, sequence = 2) }
        rule.waitForIdle()
        rule.onAllNodesWithText("作品性质").assertCountEquals(0)
        rule.onAllNodesWithTag(HERO_WORK_DETAIL_TAG).assertCountEquals(0)
        rule.onNodeWithContentDescription("正在加载资料").assertExists()

        // Confirmed again: the work returns where the reader left it, without another read.
        rule.runOnIdle { identity.value = reader.copy(sequence = 2) }
        rule.waitForIdle()
        rule.onNodeWithText("作品性质").assertIsDisplayed()
        assertEquals(listOf(WORK_ID), sources.ownerReads)
    }

    @Test
    fun concealedContentGivesUpTheKeyboardAndCannotBeReachedByFocusTraversal() {
        var concealed by mutableStateOf(false)
        var fieldFocused = false
        val field = FocusRequester()
        val outside = FocusRequester()
        lateinit var focus: FocusManager
        rule.setContent {
            focus = LocalFocusManager.current
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                Column {
                    Box(Modifier.size(10.dp).focusRequester(outside).focusable())
                    Box(Modifier.weight(1f)) {
                        ConcealableContent(concealed) {
                            BasicTextField(
                                "合成", {},
                                Modifier.focusRequester(field).onFocusChanged { fieldFocused = it.isFocused },
                            )
                        }
                    }
                }
            }
        }
        rule.runOnIdle { field.requestFocus() }
        rule.runOnIdle { assertTrue(fieldFocused) }
        // A same-account identity check conceals the subtree: the field loses its focus at once.
        rule.runOnIdle { concealed = true }
        rule.runOnIdle { assertFalse(fieldFocused) }
        // Key or D-pad traversal from the visible chrome cannot enter the concealed subtree.
        rule.runOnIdle { outside.requestFocus() }
        rule.runOnIdle { focus.moveFocus(FocusDirection.Next) }
        rule.runOnIdle { assertFalse(fieldFocused) }
        rule.runOnIdle { concealed = false }
        rule.runOnIdle { outside.requestFocus() }
        rule.runOnIdle { focus.moveFocus(FocusDirection.Next) }
        rule.runOnIdle { assertTrue(fieldFocused) }
    }

    @Test
    fun aStoredWorkRendersAtOnceAndARefresh404ReplacesItWithNotFound() {
        val sources = FakeWorkDetailSources(storedWork = detailWork(), layout = FeedLayout.DOUBLE).apply {
            answers += WorkAnswer.Failure(ReadingFailure.NOT_FOUND, 404)
            gate = CompletableDeferred()
        }
        shellWith(sources)
        dispatch(ShellAction.OpenWorkDetail(WORK_ID))
        rule.onNodeWithText("春日临帖").assertExists()
        sources.gate!!.complete(Unit)
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithText("未找到这项资料").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("春日临帖").assertCountEquals(0)
        assertEquals(listOf(WORK_ID), sources.forgotten)
        assertTrue(sources.recorded.isEmpty())
    }

    @Test
    fun retryReadsTheWorkAgainOnlyWhenTapped() {
        val sources = FakeWorkDetailSources().apply {
            answers += WorkAnswer.Failure(ReadingFailure.UNAVAILABLE, 503)
            answers += WorkAnswer.Value(detailWork())
        }
        shellWith(sources)
        dispatch(ShellAction.OpenWorkDetail(WORK_ID))
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithText("暂时无法加载资料").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, sources.reads.size)
        rule.onNodeWithText("重试").performClick()
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithText("暂时无法加载资料").fetchSemanticsNodes().isEmpty() }
        rule.waitForIdle()
        assertEquals(2, sources.reads.size)
    }

    @Test
    fun aSharedWorkPhotoWaitsForTheFreshRevisionAndReturnsToItsDetail() {
        val sources = FakeWorkDetailSources(knownWork = detailWork(media = media.take(1)), layout = FeedLayout.DOUBLE).apply {
            answers += WorkAnswer.Value(detailWork(media = media))
            gate = CompletableDeferred()
        }
        shellWith(sources)
        dispatch(ShellAction.ApplyLink(LinkRouter().route("https://example.test/?workId=$WORK_ID&image=${media[2].id}#viewer")))
        assertEquals(viewer(media[2].id), shell.topLayer)
        sources.gate!!.complete(Unit)
        rule.waitWithMainLooper(WAIT_MS) { sources.recorded.isNotEmpty() }
        rule.waitForIdle()
        assertEquals(viewer(media[2].id), shell.topLayer)
        pressBack()
        assertEquals(ShellLayer.WorkDetail(WORK_ID), shell.topLayer)
        rule.onNodeWithText("3 / 3").assertExists()
        assertEquals(1, sources.reads.size)
    }

    @Test
    fun missingSharedPhotoFallsBackToTheCachedWorkAfterAFailedRefresh() {
        val sources = FakeWorkDetailSources(knownWork = detailWork(media = media)).apply {
            answers += WorkAnswer.Failure(ReadingFailure.NETWORK)
        }
        shellWith(sources)
        dispatch(ShellAction.ApplyLink(LinkRouter().route("https://example.test/?workId=$WORK_ID&image=gone#viewer")))
        rule.waitWithMainLooper(WAIT_MS) { shell.layers.size == 1 }
        assertEquals(ShellLayer.WorkDetail(WORK_ID), shell.topLayer)
        assertEquals(1, sources.reads.size)
    }

    @Test
    fun restoredWorkDetailAndViewerLayersShowTheWorkAgain() {
        val sources = FakeWorkDetailSources(layout = FeedLayout.SINGLE).apply { answers += WorkAnswer.Value(detailWork(media = media)) }
        shellWith(sources, ShellState(layers = listOf(ShellLayer.WorkDetail(WORK_ID), viewer(media[2].id))))
        rule.waitWithMainLooper(WAIT_MS) { sources.reads.isNotEmpty() }
        rule.waitForIdle()
        // The restored Viewer shows the work's image; it stays open over the restored Detail.
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "图像查看")).assertExists()
        assertEquals(listOf(ShellLayer.WorkDetail(WORK_ID), viewer(media[2].id)), shell.layers)
        pressBack()
        // The stage follows the Viewer's image.
        rule.onNodeWithContentDescription("第 3 张图像：春日临帖")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    @Test
    fun aViewerRestoredOverAMissingWorkImageCloses() {
        val sources = FakeWorkDetailSources().apply { answers += WorkAnswer.Value(detailWork(media = media)) }
        shellWith(sources, ShellState(layers = listOf(ShellLayer.WorkDetail(WORK_ID), viewer("item-gone"))))
        rule.waitWithMainLooper(WAIT_MS) { shell.layers.size == 1 }
        assertEquals(listOf<ShellLayer>(ShellLayer.WorkDetail(WORK_ID)), shell.layers)
    }

    private companion object {
        const val WAIT_MS = 10_000L
    }
}
