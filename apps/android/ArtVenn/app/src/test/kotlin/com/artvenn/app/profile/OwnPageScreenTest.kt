package com.artvenn.app.profile

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.artvenn.app.shell.ProfilePeople
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.ContentCard
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.account.AccountProfile
import org.junit.Assert.assertEquals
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
}
