package com.artvenn.app.profile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.AuthorPrivacy
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ListPrivacy
import com.artvenn.model.ProfileMedia
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListFailure
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ReadingFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The author profile's semantics tree and states (N02, N03, N15), against
 * apps/web/features/authors/author-profile.test.tsx (the visitor's identity, IP location, the
 * tabs, the reading summary, a photo's scroll hint; sign-in and the ⋯ menu are absent in A2a),
 * profile-list.tsx (empty, loading, private and retry states) and profile-reading.test.tsx (the
 * hidden ordinal, the real image total, LIVE, the untitled card's label).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfileScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private class RecordingIntents : ProfileIntents {
        val calls = mutableListOf<String>()

        override fun activate(tab: ProfileTab) {
            calls += "activate:$tab"
        }

        override suspend fun pullToRefresh(tab: ProfileTab) {
            calls += "pull:$tab"
        }

        override fun loadMore(tab: ProfileTab) {
            calls += "more:$tab"
        }

        override fun retry(tab: ProfileTab) {
            calls += "retry:$tab"
        }

        override fun retryProfile() {
            calls += "retryProfile"
        }
    }

    private val intents = RecordingIntents()
    private val opened = mutableListOf<ContentTarget>()
    private val people = mutableListOf<ProfilePeople>()
    private var backs = 0
    private var header by mutableStateOf<ProfileHeader>(ProfileHeader.Loaded(authorProfile()))
    private var layout by mutableStateOf(FeedLayout.SINGLE)
    private var lists by mutableStateOf<Map<ProfileTab, ProfileListState<ContentCard>>>(emptyMap())

    private fun loaded(items: List<ContentCard>, total: Long = items.size.toLong()) =
        ProfileListState(ProfilePageSizes.CONTENT, items = items, page = 1, total = total)

    @Composable
    private fun Screen() {
        ArtVennTheme(ArtVennAppearance.LIGHT) {
            ProfileScreen(
                header = header,
                layout = layout,
                lists = lists,
                active = true,
                intents = intents,
                onBack = { backs += 1 },
                onOpenContent = { opened += it },
                onOpenPeople = { people += it },
            )
        }
    }

    private fun show() {
        rule.setContent { Screen() }
        rule.waitForIdle()
    }

    @Test
    fun aVisitorSeesTheIdentityAndNoSignInFollowOrMoreMenu() {
        header = ProfileHeader.Loaded(authorProfile(bio = "第一行\n第二行", ipLocation = "北京市", studioName = "墨池斋"))
        show()
        rule.onNodeWithContentDescription("返回").assertIsDisplayed()
        rule.onNodeWithText("作者").assertIsDisplayed()
        rule.onNodeWithContentDescription("作者的头像").assertIsDisplayed()
        rule.onNodeWithText("@synthetic-owner").assertIsDisplayed()
        rule.onNodeWithContentDescription("斋号：墨池斋").assertIsDisplayed()
        // The bio as a browser lays it out: no preserved line breaks.
        rule.onNodeWithText("第一行 第二行").assertIsDisplayed()
        rule.onNodeWithText("IP 属地：北京市").assertIsDisplayed()
        rule.onNodeWithText("关注 1").assertIsDisplayed()
        rule.onNodeWithText("粉丝 2").assertIsDisplayed()
        for (absent in listOf("登录后关注", "登录", "更多操作", "举报", "私信")) {
            assertEquals(absent, 0, rule.onAllNodesWithText(absent).fetchSemanticsNodes().size)
            assertEquals(absent, 0, rule.onAllNodesWithContentDescription(absent).fetchSemanticsNodes().size)
        }
        rule.onNodeWithContentDescription("返回").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun theIpLineIsTruthfulWithoutAResolvedLocation() {
        show()
        rule.onNodeWithText("IP 属地：属地暂不可用").assertIsDisplayed()
    }

    @Test
    fun countsShowOnlyWhenPublicAndOpenTheirListOnlyWhenThatListIsPublic() {
        header = ProfileHeader.Loaded(
            authorProfile(
                following = 4,
                followers = null,
                privacy = AuthorPrivacy(ListPrivacy.UNKNOWN, ListPrivacy.PRIVATE, ListPrivacy.PUBLIC, ListPrivacy.PUBLIC),
            ),
        )
        show()
        assertEquals(0, rule.onAllNodesWithText("粉丝", substring = true).fetchSemanticsNodes().size)
        // An unfamiliar privacy is private: the count shows but opens nothing.
        rule.onNodeWithText("关注 4").performClick()
        assertTrue(people.isEmpty())
        header = ProfileHeader.Loaded(authorProfile())
        rule.waitForIdle()
        rule.onNodeWithText("粉丝 2").performClick()
        rule.onNodeWithText("关注 1").performClick()
        assertEquals(listOf(ProfilePeople.FOLLOWERS, ProfilePeople.FOLLOWING), people)
    }

    @Test
    fun anUnreadProfileShowsThePendingNameAndAFailedOneOffersRetry() {
        header = ProfileHeader.Loading
        show()
        rule.onNodeWithText("作者主页").assertIsDisplayed()
        rule.onNodeWithContentDescription("作者主页的头像").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithText("IP 属地", substring = true).fetchSemanticsNodes().size)
        header = ProfileHeader.Failed(ReadingFailure.NOT_FOUND)
        rule.waitForIdle()
        rule.onNodeWithText("内容不可用或此列表未公开").assertIsDisplayed()
        rule.onAllNodesWithText("重试")[0].performClick()
        assertTrue("retryProfile" in intents.calls)
        header = ProfileHeader.Failed(ReadingFailure.UNAVAILABLE)
        rule.waitForIdle()
        rule.onNodeWithText("暂时无法完成，请重试").assertIsDisplayed()
    }

    @Test
    fun theTabsLoadTheirListWhenActiveAndATapPagesToIt() {
        show()
        rule.onNodeWithText("作品").assertIsSelected()
        assertEquals(listOf("activate:WORKS"), intents.calls)
        rule.onNodeWithText("收藏").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("收藏").assertIsSelected()
        assertTrue("activate:FAVORITES" in intents.calls)
        rule.onNodeWithText("喜欢").assertIsDisplayed()
        rule.onNodeWithContentDescription("用户内容分类").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun aHorizontalSwipeSwitchesTabsAndTheNextDownwardPullRefreshesOnlyThatTab() {
        lists = ProfileTab.entries.associateWith { loaded(emptyList()) }
        show()
        rule.onNode(hasTestTag(PROFILE_GRID_TAG) and hasContentDescription("作品展读"))
            .performTouchInput { swipeLeft() }
        rule.onNodeWithText("收藏").assertIsSelected()
        assertTrue(intents.calls.none { it.startsWith("pull:") })
        rule.onNodeWithTag(PROFILE_LAYER_TAG).performTouchInput {
            swipeDown(startY = height * .18f, endY = height * .80f)
        }
        rule.waitForIdle()
        assertEquals(listOf("pull:FAVORITES"), intents.calls.filter { it.startsWith("pull:") })
    }

    @Test
    fun theReadingGridShowsCardsWithTheirOrdinalTotalAndLiveBadge() {
        lists = mapOf(ProfileTab.WORKS to loaded(listOf(workCardOf(1, live = true, count = 7), workCardOf(2, title = ""))))
        show()
        rule.onNode(hasTestTag(PROFILE_GRID_TAG) and hasContentDescription("作品展读")).assertIsDisplayed()
        rule.onNodeWithContentDescription("第 1 项").assertExists()
        rule.onNodeWithContentDescription("第 2 项").assertExists()
        rule.onNodeWithContentDescription("7 张图像").assertExists()
        rule.onNodeWithContentDescription("实况照片").assertExists()
        // An untitled work is named only for its opener.
        rule.onNodeWithContentDescription("打开未命名作品").performClick()
        rule.onNodeWithContentDescription("打开临《兰亭序》1").performClick()
        assertEquals(listOf(workCardOf(2, title = "").target, workCardOf(1).target), opened)
    }

    @Test
    fun theNormalLayoutUsesTheMasonryCards() {
        layout = FeedLayout.DOUBLE
        lists = mapOf(ProfileTab.WORKS to loaded(listOf(workCardOf(1), catalogCardOf("catalog-one", "九成宫"))))
        show()
        assertEquals(0, rule.onAllNodesWithContentDescription("作品展读").fetchSemanticsNodes().size)
        rule.onNodeWithTag(PROFILE_GRID_TAG).assertExists()
        rule.onNodeWithContentDescription("打开九成宫").performClick()
        assertEquals(listOf(catalogCardOf("catalog-one", "九成宫").target), opened)
        rule.onNodeWithContentDescription("暂无公开图像：九成宫").assertExists()
    }

    @Test
    fun theListStatesFollowTheWeb() {
        lists = mapOf(ProfileTab.WORKS to ProfileListState(ProfilePageSizes.CONTENT, loading = true))
        show()
        rule.onNodeWithText("正在加载…").assertExists()
        lists = mapOf(ProfileTab.WORKS to loaded(emptyList()))
        rule.waitForIdle()
        rule.onNodeWithText("暂无可显示的内容").assertExists()
        lists = mapOf(ProfileTab.WORKS to loaded(listOf(workCardOf(1)), total = 30))
        rule.waitForIdle()
        rule.onNodeWithText("加载更多").performClick()
        assertTrue("more:WORKS" in intents.calls)
        lists = mapOf(
            ProfileTab.WORKS to ProfileListState(ProfilePageSizes.CONTENT, page = 1, failure = ProfileListFailure(ReadingFailure.NOT_FOUND, 404)),
        )
        rule.waitForIdle()
        rule.onNodeWithText("内容不可用或此列表未公开").assertExists()
        assertEquals(0, rule.onAllNodesWithText("暂无可显示的内容").fetchSemanticsNodes().size)
        rule.onNodeWithText("重试").performClick()
        assertTrue("retry:WORKS" in intents.calls)
    }

    @Test
    fun theReadingSummaryCondensesTheIdentityAndReturnsToTheCollection() {
        lists = mapOf(ProfileTab.WORKS to loaded((1..12).map { workCardOf(it) }))
        show()
        assertEquals(0, rule.onAllNodes(hasTestTag(PROFILE_SUMMARY_TAG)).fetchSemanticsNodes().size)
        rule.onNodeWithTag(PROFILE_GRID_TAG).performTouchInput { swipeUp() }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("查看作者的完整资料").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("返回作品展读").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("查看作者的完整资料").assertIsDisplayed()
    }

    @Test
    fun theNormalProfileHasNoSummaryAndAReadingProfileWithoutAPhotoOffersItsEntry() {
        lists = mapOf(ProfileTab.WORKS to loaded((1..12).map { workCardOf(it) }))
        show()
        rule.onNodeWithText("查看作品").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("查看作者的完整资料").assertIsDisplayed()
        layout = FeedLayout.DOUBLE
        rule.waitForIdle()
        assertEquals(0, rule.onAllNodesWithText("查看作品").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodes(hasTestTag(PROFILE_SUMMARY_TAG)).fetchSemanticsNodes().size)
    }

    @Test
    fun aPhotoCoverShowsItsBackgroundAndScrollHintWithoutTheEntry() {
        val background = ProfileMedia("user-media-b", "/api/community/media/user-media-b", 1600, 1200)
        header = ProfileHeader.Loaded(authorProfile().copy(background = background))
        show()
        rule.onNodeWithContentDescription("主页背景").assertExists()
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithContentDescription("向下查看作品").assertExists().performClick()
        assertEquals(0, rule.onAllNodesWithText("查看作品").fetchSemanticsNodes().size)
    }

    @Test
    fun theTabAndTheCoverPositionSurviveRestoration() {
        lists = mapOf(ProfileTab.WORKS to loaded((1..12).map { workCardOf(it) }))
        val tester = StateRestorationTester(rule)
        tester.setContent { Screen() }
        rule.onNodeWithTag(PROFILE_GRID_TAG).performTouchInput { swipeUp() }
        rule.waitForIdle()
        rule.onNodeWithContentDescription("查看作者的完整资料").assertIsDisplayed()
        rule.onNodeWithText("喜欢").performClick()
        rule.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText("喜欢").assertIsSelected()
        // The cover stays collapsed.
        rule.onNode(hasTestTag(PROFILE_SUMMARY_TAG)).assertExists()
        assertTrue(rule.onAllNodes(hasText("作品")).fetchSemanticsNodes().isNotEmpty())
    }
}
