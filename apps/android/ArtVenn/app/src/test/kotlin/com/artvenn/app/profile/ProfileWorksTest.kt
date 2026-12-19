package com.artvenn.app.profile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.artvenn.app.article.ArticleEditorAccess
import com.artvenn.app.article.ArticleEditorEntry
import com.artvenn.app.article.ArticleEditorOrigin
import com.artvenn.app.article.LocalArticleEditorAccess
import com.artvenn.app.data.LocalUserPageSources
import com.artvenn.app.data.UserPageSources
import com.artvenn.app.shell.DestinationContext
import com.artvenn.app.shell.InboxBadgeCount
import com.artvenn.app.shell.ShellAction
import com.artvenn.app.shell.UserDestination
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.ContentTarget
import com.artvenn.model.PublishingVisibility
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.account.AccountProfile
import com.artvenn.reading.account.IdentityState
import com.artvenn.reading.account.IdentityStatus
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileWorksTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val owner = IdentityState(OWNER, AccountProfile(OWNER, "example", "主人"), IdentityStatus.CONFIRMED, 1L, 1L)
    private val longTitle = "山水与书法展览二〇二六年作品纪念集".repeat(3)
    private var profile = authorProfile().copy(isOwner = true)
    private val sources = object : UserPageSources {
        override val identity = MutableStateFlow(owner)
        override val feedLayout = MutableStateFlow(FeedLayout.SINGLE)
        override val currentFeedLayout get() = feedLayout.value
        override val cards = ContentCardReader { error("No device list expected") }
        override suspend fun favorites() = emptyList<ContentTarget>()
        override suspend fun history() = emptyList<ContentTarget>()
        override suspend fun author(authorId: String) = profile.copy(id = authorId)
        override suspend fun works(authorId: String, page: Long) = gridFixture(
            listOf(profileWork(1, title = "山水小品"), profileWork(2, title = longTitle)),
        ).let { result ->
            result.copy(items = result.items.mapIndexed { index, row ->
                val cover = checkNotNull(workCardOf(index + 1).media)
                row.copy(
                    card = row.card.copy(media = if (index == 0) cover else cover.copy(width = 1600, height = 900)),
                    mediaCount = 1, publiclyVisible = true, visibility = PublishingVisibility.PUBLIC,
                )
            })
        }
    }
    private val editor = ArticleEditorAccess(checkNotNull(ArticleEditorOrigin.from("https://example.test", false))) { null }
    private var enabled by mutableStateOf(true)
    private val actions = mutableListOf<ShellAction>()

    private fun show(fontScale: Float = 1f) {
        val context = DestinationContext(true, FocusRequester(), FocusRequester(), FocusRequester(), InboxBadgeCount()) { actions += it }
        val source = lazyOf(sources)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(rule.density.density, fontScale),
                    LocalArticleEditorAccess provides editor.takeIf { enabled },
                    LocalUserPageSources provides source,
                ) {
                    UserDestination(context)
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun draftsAreLabeledAboveWorksInBothModesAndDisappearWithoutAccess() {
        show()
        for (mode in FeedLayout.entries) {
            rule.runOnIdle { sources.feedLayout.value = mode }
            rule.waitForIdle()
            val drafts = rule.onNodeWithText("文章草稿")
            val button = drafts.getUnclippedBoundsInRoot()
            val settings = rule.onNodeWithContentDescription("设置").getUnclippedBoundsInRoot()
            val fans = rule.onNodeWithText("粉丝 2").getUnclippedBoundsInRoot()
            val tabs = rule.onNodeWithText("作品").getUnclippedBoundsInRoot()
            assertTrue(button.top > settings.bottom && button.bottom <= tabs.top)
            assertTrue(button.left > fans.right && button.top <= fans.top && button.bottom >= fans.bottom)
            assertTrue(button.bottom - button.top >= 48.dp && button.right - button.left >= 48.dp)
            rule.onAllNodesWithText("文章草稿").assertCountEquals(1)
            drafts.assertIsDisplayed().performClick()
            rule.runOnIdle { assertEquals(ShellAction.OpenArticleAuthoring(ArticleEditorEntry.DRAFTS), actions.removeAt(0)) }
        }
        rule.runOnIdle { enabled = false }
        rule.onNodeWithTag("article-drafts-entry").assertDoesNotExist()
        rule.runOnIdle {
            enabled = true
            sources.identity.value = owner.copy(status = IdentityStatus.CHECKING, sequence = 2L)
        }
        rule.onNodeWithTag("article-drafts-entry").assertDoesNotExist()
    }

    @Test
    fun readingCoverHandsTheLabeledButtonToTheCenterWithoutDuplicatingOrMovingTheGrid() {
        profile = mediaProfile(id = OWNER, background = background(MEDIA_ONE))
        show()
        val user = rule.onNodeWithTag(USER_PAGE_TAG)
        val drafts = rule.onNodeWithText("文章草稿")
        val initial = drafts.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue(initial.left > rule.onNodeWithText("粉丝 0").getUnclippedBoundsInRoot().right)
        user.performTouchInput { swipeUp(startY = height * .56f, endY = height * .43f, durationMillis = 90) }
        rule.waitForIdle()
        rule.onAllNodesWithText("文章草稿").assertCountEquals(1)
        val compact = drafts.assertIsDisplayed().getUnclippedBoundsInRoot()
        val page = user.getUnclippedBoundsInRoot()
        assertEquals((page.left + page.right).value, (compact.left + compact.right).value, 1f)
        assertTrue(compact.bottom <= rule.onNodeWithText("作品").getUnclippedBoundsInRoot().top)
        rule.onNodeWithContentDescription("打开山水小品").assertIsDisplayed()
        drafts.performClick()
        rule.runOnIdle { assertEquals(listOf(ShellAction.OpenArticleAuthoring(ArticleEditorEntry.DRAFTS)), actions) }
        user.performTouchInput { swipeDown(startY = height * .36f, endY = height * .49f, durationMillis = 90) }
        rule.waitForIdle()
        assertEquals(initial, drafts.assertIsDisplayed().getUnclippedBoundsInRoot())
    }

    @Test
    fun theBackgroundOfTheCollapsedBarDoesNotOpenTheCoveredDraftsButton() {
        show()
        val user = rule.onNodeWithTag(USER_PAGE_TAG)
        val area = user.getUnclippedBoundsInRoot()
        val previous = rule.onNodeWithText("文章草稿").getUnclippedBoundsInRoot()
        val settings = rule.onNodeWithContentDescription("设置").getUnclippedBoundsInRoot()
        val tabs = rule.onNodeWithContentDescription("用户内容分类").getUnclippedBoundsInRoot()
        val oldX = (previous.left + previous.right) / 2f
        val oldY = (previous.top + previous.bottom) / 2f - (tabs.top - area.top - 52.dp)
        rule.onNodeWithText("查看作品").performClick()
        rule.waitForIdle()
        val compact = rule.onNodeWithText("文章草稿").getUnclippedBoundsInRoot()
        assertTrue("Expected the blank gap right of the centered label: $compact to $settings, target $oldX, $oldY",
            oldX > compact.right && oldX < settings.left && oldY > area.top && oldY < settings.bottom)
        user.performTouchInput {
            click(androidx.compose.ui.geometry.Offset((oldX - area.left).toPx(), (oldY - area.top).toPx()))
        }
        rule.runOnIdle { assertTrue("Hidden drafts button was hit: $actions", actions.isEmpty()) }
        rule.onNodeWithText("文章草稿").performClick()
        rule.runOnIdle { assertEquals(listOf(ShellAction.OpenArticleAuthoring(ArticleEditorEntry.DRAFTS)), actions) }
    }

    @Test
    fun normalPinnedCoverKeepsOneEntryNextToTheCounts() {
        profile = mediaProfile(id = OWNER, background = background(MEDIA_ONE))
        sources.feedLayout.value = FeedLayout.DOUBLE
        show()
        rule.onNodeWithTag(USER_PAGE_TAG).performTouchInput {
            swipeUp(startY = height * .56f, endY = height * .43f, durationMillis = 90)
        }
        rule.waitForIdle()
        rule.onAllNodesWithText("文章草稿").assertCountEquals(1)
        val drafts = rule.onNodeWithText("文章草稿").assertIsDisplayed().getUnclippedBoundsInRoot()
        val fans = rule.onNodeWithText("粉丝 0").getUnclippedBoundsInRoot()
        assertTrue(drafts.top <= fans.top && drafts.bottom >= fans.bottom && drafts.left > fans.right)
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun narrowProfilesKeepALegibleDraftButtonAndFourTabs() {
        profile = authorProfile(following = 12345, followers = 67890).copy(isOwner = true)
        show()
        val drafts = rule.onNodeWithText("文章草稿").assertIsDisplayed().getUnclippedBoundsInRoot()
        val people = rule.onNodeWithText("粉丝 67890").getUnclippedBoundsInRoot()
        assertTrue("Drafts: $drafts, fans: $people", drafts.right - drafts.left >= 84.dp)
        assertTrue(drafts.left > people.right || drafts.top >= people.bottom)
        for (label in listOf("作品", "收藏", "喜欢", "历史")) {
            val tab = rule.onNodeWithText(label).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(tab.top > drafts.bottom)
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun largerTypeWrapsTheWholeActionInsteadOfDroppingTheLabel() {
        profile = authorProfile(following = 1234, followers = 9876).copy(isOwner = true)
        show(fontScale = 1.45f)
        val action = rule.onNodeWithText("文章草稿").assertIsDisplayed()
        val bounds = action.getUnclippedBoundsInRoot()
        assertTrue("Large type drafts: $bounds", bounds.right - bounds.left >= 120.dp)
        assertTrue(bounds.right <= rule.onNodeWithTag(USER_PAGE_TAG).getUnclippedBoundsInRoot().right)
        action.performClick()
        rule.runOnIdle { assertEquals(listOf(ShellAction.OpenArticleAuthoring(ArticleEditorEntry.DRAFTS)), actions) }
    }

    @Test
    fun theLeftPictureControlsTheHeightAndTheFullHeadingStaysOnTheRight() {
        show()
        val gridTop = rule.onNodeWithTag(PROFILE_GRID_TAG).getUnclippedBoundsInRoot().top
        for ((title, aspect) in listOf("山水小品" to 1.5f, longTitle to 9f / 16)) {
            val image = rule.onNode(
                hasContentDescription(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Image),
                useUnmergedTree = true,
            ).getUnclippedBoundsInRoot()
            val titleBounds = rule.onNode(
                hasContentDescription(title) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading),
                useUnmergedTree = true,
            ).getUnclippedBoundsInRoot()
            val button = rule.onNodeWithContentDescription("打开$title").getUnclippedBoundsInRoot()
            assertEquals((image.right - image.left).value * aspect, (image.bottom - image.top).value, 1f)
            assertEquals(button.top, image.top)
            assertEquals(button.bottom, image.bottom)
            assertTrue(image.right <= titleBounds.left && titleBounds.bottom <= image.bottom)
            assertTrue(image.top - gridTop < 24.dp)
        }
        rule.onNodeWithContentDescription("打开$longTitle").performClick()
        rule.runOnIdle { assertEquals(ShellAction.OpenWorkDetail(profileWork(2).id), actions.single()) }
    }

    @Test
    fun localRowsStayQuietUntilThereIsActuallyAnotherPageToLoad() {
        var page by mutableStateOf(com.artvenn.reading.ProfileListState(12, items = listOf(workCardOf(1)), loading = true))
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) { ProfileListFooter(page, {}, {}) }
        }
        rule.onNodeWithText("正在加载…").assertDoesNotExist()
        rule.runOnIdle { page = page.copy(page = 1, total = 16) }
        rule.onNodeWithText("正在加载…").assertDoesNotExist()
        rule.runOnIdle { page = page.copy(appending = true) }
        rule.onNodeWithText("正在加载…").assertExists()
    }

    @Test
    fun panoramasAndTallScrollsStayBoundedAtDifferentWidths() {
        assertEquals(64.dp, workCoverHeight(150.dp, 4000, 100, 800.dp))
        assertEquals(300.dp, workCoverHeight(150.dp, 100, 4000, 800.dp))
        assertEquals(100.dp, workCoverHeight(150.dp, 1500, 1000, 800.dp))
        assertEquals(320.dp, workCoverHeight(510.dp, 100, 4000, 480.dp))
    }
}
