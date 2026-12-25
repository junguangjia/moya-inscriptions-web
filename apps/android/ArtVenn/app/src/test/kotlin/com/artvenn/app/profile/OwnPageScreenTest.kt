package com.artvenn.app.profile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.artvenn.app.data.OwnHeaderBoxes
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.designsystem.artVennBottomBarClearance
import com.artvenn.model.ContentCard
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.account.AccountProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The signed-in 用户 page's semantics (A2b B19, B10): the stored profile first (cache-first), the
 * own identity with its counts once read, no 登录 and no guest line or device note, the four
 * owner tabs, and a failed own read keeping the stored profile with 重试.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OwnPageScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val owner = UserPageOwner(OWNER, AccountProfile(OWNER, "synthetic-owner", "作者", "墨池"))
    private var header by mutableStateOf<ProfileHeader>(ProfileHeader.Loading)
    private val people = mutableListOf<Pair<String, ProfilePeople>>()
    private val calls = mutableListOf<String>()

    private val intents = object : UserPageIntents {
        override fun activate(tab: UserTab) {
            calls += "activate:$tab"
        }

        override suspend fun pullToRefresh(tab: UserTab) {
            calls += "pull:$tab"
        }

        override fun loadMore(tab: UserTab) = Unit

        override fun retry(tab: UserTab) = Unit

        override fun retryProfile() {
            calls += "retryProfile"
        }
    }

    private fun show() {
        val loaded = ProfileListState<ContentCard>(ProfilePageSizes.CONTENT, page = 1)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                OwnPage(
                    owner = owner,
                    header = header,
                    layout = FeedLayout.SINGLE,
                    lists = UserTab.entries.associateWith { loaded },
                    active = true,
                    intents = intents,
                    contentPadding = PaddingValues(),
                    onOpenContent = {},
                    onOpenPeople = { id, kind -> people += id to kind },
                )
            }
        }
        rule.waitForIdle()
    }

    @Test fun draftCardIsASeparateFirstSlotInBothLayouts() {
        var opened = 0
        var layout by mutableStateOf(FeedLayout.SINGLE)
        var available by mutableStateOf(true)
        val loaded = ProfileListState(ProfilePageSizes.CONTENT, items = listOf(workCardOf(1)), page = 1, total = 1)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                OwnPage(
                    owner, ProfileHeader.Loaded(authorProfile(id = OWNER).copy(isOwner = true)), layout,
                    UserTab.entries.associateWith { loaded }, true, intents, PaddingValues(),
                    onOpenContent = {}, onOpenPeople = { _, _ -> },
                    onOpenArticleDrafts = if (available) ({ opened++ }) else null,
                )
            }
        }
        for (mode in listOf(FeedLayout.SINGLE, FeedLayout.DOUBLE)) {
            rule.runOnIdle { layout = mode }
            val drafts = rule.onNodeWithTag("article-drafts-entry").assertIsDisplayed()
            val post = rule.onNodeWithContentDescription("打开临《兰亭序》1").assertIsDisplayed()
            assertTrue(drafts.getUnclippedBoundsInRoot().right <= post.getUnclippedBoundsInRoot().left)
            drafts.performClick()
            rule.onNodeWithText("收藏").performClick()
            rule.waitForIdle()
            rule.onNodeWithTag("article-drafts-entry").assertDoesNotExist()
            rule.onNodeWithText("作品").performClick()
            rule.waitForIdle()
        }
        rule.runOnIdle { available = false }
        rule.onNodeWithTag("article-drafts-entry").assertDoesNotExist()
        assertEquals(2, opened)
    }

    @Test
    fun theDraftSlotDoesNotCountAsAWorkOnReturnOrPreventPaging() {
        var active by mutableStateOf(true)
        val anchors = mutableListOf<Int>()
        val listening = object : UserPageIntents by intents {
            override fun activate(tab: UserTab, firstVisibleIndex: Int) { anchors += firstVisibleIndex }
            override fun loadMore(tab: UserTab) { calls += "more:$tab" }
        }
        val cards = (1..36).map { workCardOf(it) }
        val works = ProfileListState(12, cards, page = 3, total = 37)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                OwnPage(
                    owner, ProfileHeader.Loaded(authorProfile().copy(isOwner = true)), FeedLayout.SINGLE,
                    mapOf(UserTab.WORKS to works), active, listening, PaddingValues(),
                    onOpenContent = {}, onOpenPeople = { _, _ -> }, onOpenArticleDrafts = {},
                )
            }
        }
        rule.waitForIdle()
        assertEquals(0, anchors.single())
        val grid = rule.onNodeWithTag(PROFILE_GRID_TAG)
        grid.performScrollToIndex(12)
        rule.waitForIdle()
        val card = rule.onNodeWithContentDescription("打开临《兰亭序》12")
        val before = card.assertIsDisplayed().getUnclippedBoundsInRoot()
        rule.runOnIdle { active = false }
        rule.waitForIdle()
        rule.runOnIdle { active = true }
        rule.waitForIdle()
        assertEquals(before, card.assertIsDisplayed().getUnclippedBoundsInRoot())
        assertEquals(11, anchors.last())
        grid.performScrollToIndex(36)
        rule.waitForIdle()
        assertEquals(listOf("more:WORKS"), calls)
    }

    @Test
    fun theStoredProfileShowsUntilTheOwnReadAnswers() {
        show()
        rule.onNodeWithText("作者").assertIsDisplayed()
        rule.onNodeWithText("@synthetic-owner").assertIsDisplayed()
        for (absent in listOf("访客", "登录", "无需登录即可浏览与搜索。登录后可跨设备收藏、喜欢、关注。", "收藏保存在此设备；登录后可合并到账户。清除应用数据可能移除本机收藏。")) {
            rule.onAllNodesWithText(absent).assertCountEquals(0)
        }
        listOf("作品", "收藏", "喜欢", "历史").forEach { rule.onNodeWithText(it).assertIsDisplayed() }
        assertEquals("activate:WORKS", calls.first())
    }

    @Test
    fun theOwnProfileShowsItsCountsWhichOpenTheOwnLists() {
        header = ProfileHeader.Loaded(authorProfile(id = OWNER))
        show()
        rule.onNodeWithText("粉丝 2").performClick()
        rule.waitForIdle()
        assertEquals(listOf(OWNER to ProfilePeople.FOLLOWERS), people)
        rule.onAllNodesWithText("登录后关注").assertCountEquals(0)
    }

    @Test
    fun aFailedOwnReadKeepsTheStoredProfileWithItsRetry() {
        header = ProfileHeader.Failed(ReadingFailure.UNAVAILABLE)
        show()
        rule.onNodeWithText("作者").assertIsDisplayed()
        rule.onNodeWithText("重试").performClick()
        rule.waitForIdle()
        assertEquals("retryProfile", calls.last())
    }

    private fun showOwn(
        profile: com.artvenn.model.AuthorProfile,
        boxes: OwnHeaderBoxes,
        media: OwnMediaEntries,
        coverBottomInset: Dp = 0.dp,
        works: List<ContentCard> = emptyList(),
        layout: FeedLayout = FeedLayout.DEFAULT,
        onWork: () -> Unit = {},
    ) {
        val loaded = ProfileListState(ProfilePageSizes.CONTENT, items = works, page = 1)
        header = ProfileHeader.Loaded(profile)
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(LocalOwnHeaderBoxes provides boxes) {
                    OwnPage(
                        owner = owner,
                        header = header,
                        layout = layout,
                        lists = UserTab.entries.associateWith { if (it == UserTab.WORKS) loaded else loaded.copy(items = emptyList()) },
                        active = true,
                        intents = intents,
                        contentPadding = PaddingValues(),
                        onOpenContent = { onWork() },
                        onOpenPeople = { _, _ -> },
                        media = media,
                        topBar = UserPageHeader(52.dp) { overPhoto, passed, _ ->
                            Text(if (overPhoto && !passed) "设置（照片上）" else "设置（页面上）")
                        },
                        coverBottomInset = coverBottomInset,
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    fun normalCoverStopsTheAvatarBelowTheHeaderWhileTheGridPassesTheDockPadding() {
        var opens = 0
        showOwn(
            mediaProfile(background = background(MEDIA_ONE)), OwnHeaderBoxes(), OwnMediaEntries(false, {}, {}),
            coverBottomInset = artVennBottomBarClearance(24.dp),
            works = (1..12).map { workCardOf(it) },
            layout = FeedLayout.DOUBLE, onWork = { opens++ },
        )
        val page = rule.onNodeWithTag(USER_PAGE_TAG)
        page.performTouchInput { swipeUp(startY = height * .56f, endY = height * .43f, durationMillis = 90) }
        rule.waitForIdle()
        val avatar = rule.onNodeWithTag(PROFILE_AVATAR_ENTRY_TAG).getUnclippedBoundsInRoot()
        val barTop = page.getUnclippedBoundsInRoot().top
        assertEquals(64f, (avatar.top - barTop).value, 1f)
        val tabs = rule.onNodeWithContentDescription("用户内容分类").getUnclippedBoundsInRoot()
        val followers = rule.onNodeWithText("粉丝 0").getUnclippedBoundsInRoot()
        assertTrue(avatar.bottom <= followers.top && followers.bottom < tabs.top)
        val grid = rule.onNodeWithTag(PROFILE_GRID_TAG).getUnclippedBoundsInRoot()
        assertEquals(tabs.bottom.value, grid.top.value, 1f)
        rule.onNodeWithContentDescription("打开临《兰亭序》1").assertIsDisplayed().performClick()
        assertEquals(1, opens)
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun quickFlicksSettleAtTheCollectionStartAndBackAtTheCover() {
        showOwn(
            mediaProfile(background = background(MEDIA_ONE)), OwnHeaderBoxes(), OwnMediaEntries(false, {}, {}),
            coverBottomInset = artVennBottomBarClearance(24.dp),
            works = (1..12).map { workCardOf(it) },
        )
        val page = rule.onNodeWithTag(USER_PAGE_TAG)
        val top = rule.onNodeWithText("作品").getUnclippedBoundsInRoot().top

        page.performTouchInput { swipeUp(startY = height * .56f, endY = height * .43f, durationMillis = 800) }
        rule.onNodeWithText("设置（照片上）").assertIsDisplayed()
        assertEquals(top, rule.onNodeWithText("作品").getUnclippedBoundsInRoot().top)

        page.performTouchInput { swipeUp(startY = height * .56f, endY = height * .43f, durationMillis = 90) }
        rule.onNodeWithText("设置（页面上）").assertIsDisplayed()
        rule.onNodeWithContentDescription("打开临《兰亭序》1").assertIsDisplayed()

        page.performTouchInput { swipeDown(startY = height * .36f, endY = height * .49f, durationMillis = 90) }
        rule.onNodeWithText("设置（照片上）").assertIsDisplayed()
        assertEquals(top, rule.onNodeWithText("作品").getUnclippedBoundsInRoot().top)
        assertTrue(calls.none { it.startsWith("pull:") })

        page.performTouchInput { swipeDown(startY = height * .18f, endY = height * .80f) }
        rule.waitForIdle()
        assertEquals(listOf("pull:WORKS"), calls.filter { it.startsWith("pull:") })
    }

    @Test
    @Config(qualifiers = "w393dp-h852dp")
    fun thePrimaryPhotoCoverKeepsTheIntroductionAndScrollHintAboveTheDock() {
        val dockClearance = artVennBottomBarClearance(24.dp)
        showOwn(
            mediaProfile(background = background(MEDIA_ONE)), OwnHeaderBoxes(), OwnMediaEntries(false, {}, {}),
            coverBottomInset = dockClearance,
        )
        rule.mainClock.advanceTimeBy(1_000)
        val dockTop = rule.onNodeWithTag(USER_PAGE_TAG).getUnclippedBoundsInRoot().bottom - dockClearance
        for (text in listOf("临池", "IP 属地：属地暂不可用", "粉丝 0")) {
            val item = rule.onNodeWithText(text, substring = true).assertIsDisplayed()
            assertTrue("$text must fit above the dock", item.getUnclippedBoundsInRoot().bottom <= dockTop)
        }
        assertTrue(rule.onNodeWithTag(PROFILE_HINT_TAG).getUnclippedBoundsInRoot().bottom <= dockTop)
    }

    @Test
    fun theOwnPageShowsItsCoverWithThePencilAndTheAvatarEntryUnderTheUserHeader() {
        val boxes = OwnHeaderBoxes()
        val avatarTaps = AtomicInteger()
        val pencilTaps = AtomicInteger()
        showOwn(mediaProfile(background = background(MEDIA_ONE)), boxes, OwnMediaEntries(false, { avatarTaps.incrementAndGet() }, { pencilTaps.incrementAndGet() }))
        // The Web's own AuthorProfile: the cover photo with the 用户 header over it, the four tabs kept.
        rule.onNodeWithContentDescription("主页背景").assertExists()
        rule.onNodeWithText("设置（照片上）").assertExists()
        listOf("作品", "收藏", "喜欢", "历史").forEach { rule.onNodeWithText(it).assertExists() }
        rule.onNodeWithTag(USER_BACKGROUND_PENCIL_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("编辑主页背景")))
            .performClick()
        rule.onNodeWithTag(PROFILE_AVATAR_ENTRY_TAG)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("更换头像")))
            .performClick()
        assertEquals(1, pencilTaps.get())
        assertEquals(1, avatarTaps.get())
        // Ruling 24: this cover is the measured own header, and it reports the picture it shows.
        val box = assertNotNull(boxes.of(MEDIA_OWNER_ID))
        assertTrue(box.width > 0 && box.panelTop in 0.0..box.height)
        runBlocking { withTimeout(WAIT_MS) { boxes.awaitShown(MEDIA_OWNER_ID, MEDIA_ONE) } }
    }

    @Test
    fun withoutABackgroundTheOwnPageKeepsThePaperHeaderAndStillOffersThePencil() {
        val boxes = OwnHeaderBoxes()
        showOwn(mediaProfile(), boxes, OwnMediaEntries(true, {}, {}))
        rule.onAllNodesWithContentDescription("主页背景").assertCountEquals(0)
        rule.onNodeWithText("设置（页面上）").assertExists()
        rule.onNodeWithTag(USER_BACKGROUND_PENCIL_TAG).assertExists()
        rule.onNodeWithTag(PROFILE_AVATAR_ENTRY_TAG).assertIsNotEnabled()
        // No photo: the reference header applies (nothing measured).
        assertNull(boxes.of(MEDIA_OWNER_ID))
    }

    private fun <T : Any> assertNotNull(value: T?): T {
        org.junit.Assert.assertNotNull(value)
        return value!!
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
