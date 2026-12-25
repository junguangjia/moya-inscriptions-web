package com.artvenn.app.profile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import com.artvenn.app.data.LocalUserPageSources
import com.artvenn.app.data.UserPageSources
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.ContentCardReader
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListFailure
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The 用户 guest page's semantics tree and states (N11), against
 * apps/web/features/authors/author-profile.tsx with `id = null` (访客, the 访 avatar, the explanation
 * line and its 登录 pill (A2b B01), the owner tabs) and profile-list.tsx (作品 and 喜欢 empty,
 * the 收藏 note above the device favorites, the 浏览历史 grid, the list states).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UserPageScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private class RecordingIntents : UserPageIntents {
        val calls = mutableListOf<String>()

        override fun activate(tab: UserTab) {
            calls += "activate:$tab"
        }

        val places = mutableListOf<Int>()

        override fun activate(tab: UserTab, firstVisibleIndex: Int) {
            places += firstVisibleIndex
            activate(tab)
        }

        override fun loadMore(tab: UserTab) {
            calls += "more:$tab"
        }

        override fun retry(tab: UserTab) {
            calls += "retry:$tab"
        }
    }

    private val intents = RecordingIntents()
    private val opened = mutableListOf<ContentTarget>()
    private var signIns = 0
    private var active by mutableStateOf(true)
    private var layout by mutableStateOf(FeedLayout.SINGLE)
    private var favorites by mutableStateOf(ProfileListState<ContentCard>(ProfilePageSizes.CONTENT))
    private var history by mutableStateOf(ProfileListState<ContentCard>(ProfilePageSizes.CONTENT))

    private fun loaded(items: List<ContentCard>, total: Long = items.size.toLong()) =
        ProfileListState(ProfilePageSizes.CONTENT, items = items, page = 1, total = total)

    @Composable
    private fun Screen() {
        ArtVennTheme(ArtVennAppearance.LIGHT) {
            GuestPage(
                layout = layout,
                lists = mapOf(
                    UserTab.WORKS to UserPageViewModel.EMPTY,
                    UserTab.FAVORITES to favorites,
                    UserTab.LIKES to UserPageViewModel.EMPTY,
                    UserTab.HISTORY to history,
                ),
                active = active,
                intents = intents,
                contentPadding = PaddingValues(),
                onOpenContent = { opened += it },
                onSignIn = { signIns++ },
            )
        }
    }

    private fun show() {
        rule.setContent { Screen() }
        rule.waitForIdle()
    }

    private fun tab(label: String) = rule.onNode(
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab).and(
            SemanticsMatcher("text is $label") { node ->
                node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text == label }
            },
        ),
    )

    private fun select(label: String) {
        tab(label).performClick()
        rule.waitForIdle()
        tab(label).assertIsSelected()
    }

    private fun count(text: String) = rule.onAllNodesWithText(text).fetchSemanticsNodes().size

    @Test
    fun theGuestIdentityShowsItsSignInPill() {
        show()
        rule.onNodeWithText("访客").assertIsDisplayed()
        rule.onNodeWithContentDescription("访客的头像").assertIsDisplayed()
        rule.onNodeWithText("无需登录即可浏览与搜索。登录后可跨设备收藏、喜欢、关注。").assertIsDisplayed()
        // A2b B01: the guest page's 登录 pill opens the sign-in layer.
        rule.onNodeWithText("登录").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(1, signIns)
        for (absent in listOf("登录后关注", "关注", "粉丝", "返回")) {
            assertEquals(absent, 0, count(absent))
            assertEquals(absent, 0, rule.onAllNodesWithContentDescription(absent).fetchSemanticsNodes().size)
        }
    }

    @Test
    fun theFourTabsFollowTheWebOrderAndActivateTheirList() {
        show()
        rule.onNodeWithContentDescription("用户内容分类").assertIsDisplayed()
        val lefts = listOf("作品", "收藏", "喜欢", "历史").map { tab(it).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.left }
        assertEquals(lefts.sorted(), lefts)
        tab("作品").assertIsSelected()
        assertEquals(listOf("activate:WORKS"), intents.calls)
        select("收藏")
        select("历史")
        assertEquals(listOf("activate:WORKS", "activate:FAVORITES", "activate:HISTORY"), intents.calls)
        // An inactive page (a layer above, another destination) activates nothing; its return does.
        active = false
        rule.waitForIdle()
        active = true
        rule.waitForIdle()
        assertEquals("activate:HISTORY", intents.calls.last())
        assertEquals(4, intents.calls.size)
    }

    @Test
    fun worksAndLikesShowTheWebEmptyState() {
        show()
        rule.onNode(hasTestTag(PROFILE_GRID_TAG) and hasContentDescription("作品展读")).assertIsDisplayed()
        rule.onNodeWithText("暂无可显示的内容").assertIsDisplayed()
        select("喜欢")
        rule.onNode(hasTestTag(PROFILE_GRID_TAG) and hasContentDescription("喜欢的作品")).assertIsDisplayed()
        rule.onNodeWithText("暂无可显示的内容").assertIsDisplayed()
        assertEquals(0, count("收藏保存在此设备；登录后可合并到账户。清除应用数据可能移除本机收藏。"))
    }

    @Test
    fun favoritesCarryTheDeviceNoteAboveTheirCards() {
        favorites = loaded(listOf(workCardOf(1), catalogCardOf("catalog-one", "九成宫")))
        show()
        select("收藏")
        rule.onNodeWithText("收藏保存在此设备；登录后可合并到账户。清除应用数据可能移除本机收藏。").assertIsDisplayed()
        rule.onNode(hasTestTag(PROFILE_GRID_TAG) and hasContentDescription("收藏展读")).assertIsDisplayed()
        rule.onNodeWithContentDescription("第 1 项").assertExists()
        rule.onNodeWithContentDescription("第 2 项").assertExists()
        rule.onNodeWithContentDescription("打开九成宫").performClick()
        assertEquals(listOf(catalogCardOf("catalog-one", "九成宫").target), opened)
        // The note stays above an empty list too.
        favorites = loaded(emptyList())
        rule.waitForIdle()
        rule.onNodeWithText("收藏保存在此设备；登录后可合并到账户。清除应用数据可能移除本机收藏。").assertIsDisplayed()
        rule.onNodeWithText("暂无可显示的内容").assertIsDisplayed()
    }

    @Test
    fun theNoteAlsoLeadsTheNormalLayoutsMasonry() {
        layout = FeedLayout.DOUBLE
        favorites = loaded(listOf(workCardOf(1)))
        show()
        select("收藏")
        rule.onNodeWithText("收藏保存在此设备；登录后可合并到账户。清除应用数据可能移除本机收藏。").assertIsDisplayed()
        rule.onNodeWithContentDescription("打开临《兰亭序》1").performClick()
        assertEquals(listOf(workCardOf(1).target), opened)
    }

    @Test
    fun historyListsTheDeviceHistoryWithTheListStates() {
        history = ProfileListState(ProfilePageSizes.CONTENT, loading = true)
        show()
        select("历史")
        rule.onNodeWithText("正在加载…").assertExists()
        history = loaded(listOf(workCardOf(2), workCardOf(1)), total = 30)
        rule.waitForIdle()
        rule.onNode(hasTestTag(PROFILE_GRID_TAG) and hasContentDescription("浏览历史")).assertIsDisplayed()
        rule.onNodeWithContentDescription("打开临《兰亭序》2").performClick()
        assertEquals(listOf(workCardOf(2).target), opened)
        rule.onNodeWithText("加载更多").performClick()
        assertTrue("more:HISTORY" in intents.calls)
        history = ProfileListState(ProfilePageSizes.CONTENT, page = 1, failure = ProfileListFailure(ReadingFailure.UNAVAILABLE, 503))
        rule.waitForIdle()
        rule.onNodeWithText("暂时无法完成，请重试").assertExists()
        rule.onNodeWithText("重试").performClick()
        assertTrue("retry:HISTORY" in intents.calls)
    }

    @Test
    fun aListHiddenForAMomentComesBackAtTheReadersPlace() {
        history = loaded((1..60).map { workCardOf(it) })
        show()
        select("历史")
        rule.onNode(hasTestTag("profile-grid").and(hasAnyDescendant(hasContentDescription("打开临《兰亭序》1")))).performScrollToIndex(40)
        rule.waitForIdle()
        // An identity re-check hides the lists, then shows the same ones again.
        active = false
        history = ProfileListState(ProfilePageSizes.CONTENT)
        rule.waitForIdle()
        history = loaded((1..60).map { workCardOf(it) })
        active = true
        rule.waitForIdle()
        rule.onNodeWithContentDescription("打开临《兰亭序》41").assertIsDisplayed()
        assertEquals("activate:HISTORY", intents.calls.last())
        assertEquals(40, intents.places.last())
    }

    @Test
    fun theBoundPageResolvesTheDeviceListsAndSkipsA404() {
        val withdrawn = workCardOf(2).target
        val reads = mutableListOf<String>()
        val sources = object : UserPageSources {
            override val cards = ContentCardReader { target ->
                synchronized(reads) { reads += target.id }
                if (target == withdrawn) throw ReadingRequestException(404)
                if (target.type == ContentTargetType.CATALOG) catalogCardOf(target.id, "九成宫") else workCardOf(1)
            }

            override suspend fun favorites() = listOf(workCardOf(1).target, withdrawn)

            override suspend fun history() = listOf(ContentTarget(ContentTargetType.CATALOG, "catalog-one"))

            override val currentFeedLayout = FeedLayout.SINGLE
            override val feedLayout = MutableStateFlow(FeedLayout.SINGLE)
        }
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalUserPageSources provides lazyOf(sources)) {
                    UserPage(active = true, contentPadding = PaddingValues(), onOpenContent = { opened += it })
                }
            }
        }
        rule.waitForIdle()
        // 作品 reads nothing.
        assertEquals(emptyList<String>(), synchronized(reads) { reads.toList() })
        select("收藏")
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithContentDescription("第 1 项").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("打开临《兰亭序》1").assertExists()
        assertEquals(0, rule.onAllNodesWithContentDescription("第 2 项").fetchSemanticsNodes().size)
        select("历史")
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithContentDescription("打开九成宫").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("打开九成宫").performClick()
        assertEquals(listOf(ContentTarget(ContentTargetType.CATALOG, "catalog-one")), opened)
    }

    private companion object {
        const val WAIT_MS = 30_000L // generous under machine load; only bounds a hang
    }
}
