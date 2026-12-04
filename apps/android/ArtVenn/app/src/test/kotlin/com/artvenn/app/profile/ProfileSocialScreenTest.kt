package com.artvenn.app.profile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.ContentCard
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A signed-in reader on another author's profile (A2b B24, B26; rulings 17, 18 and 20), against
 * apps/web/features/authors/author-profile.tsx: 关注 (primary) or 取消关注 (secondary) with
 * `aria-pressed`, held while a follow runs; ⋯ 更多操作 with 屏蔽 only (举报用户 is A3, no 私信); 屏蔽
 * asks 「屏蔽 {name}？双方的关注将移除。」 with 取消 and 确定 before anything is sent.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfileSocialScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private var follows = 0
    private var blocks = 0
    private var following by mutableStateOf(false)
    private var enabled by mutableStateOf(true)
    private var owner by mutableStateOf(false)

    private fun show() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                val profile = authorProfile(name = "墨池拾遗").copy(following = following, isOwner = owner)
                ProfileScreen(
                    header = ProfileHeader.Loaded(profile),
                    layout = FeedLayout.SINGLE,
                    lists = emptyMap<ProfileTab, ProfileListState<ContentCard>>(),
                    active = true,
                    intents = NoIntents,
                    onBack = {},
                    onOpenContent = {},
                    onOpenPeople = {},
                    relation = ProfileRelation(following, enabled, onFollow = { follows++ }, onBlock = { blocks++ }),
                )
            }
        }
        rule.waitForIdle()
    }

    private fun pressed(value: Boolean) = SemanticsMatcher.expectValue(
        SemanticsProperties.ToggleableState,
        if (value) ToggleableState.On else ToggleableState.Off,
    )

    @Test
    fun followIsThePrimaryPillAndUnfollowTheSecondaryOneBothPressedAsTheProfileSays() {
        show()
        rule.onNodeWithText("关注").assert(pressed(false)).assertIsEnabled().performClick()
        assertEquals(1, follows)
        rule.runOnIdle { following = true }
        rule.onNodeWithText("取消关注").assert(pressed(true)).performClick()
        assertEquals(2, follows)
        rule.onAllNodesWithText("私信").assertCountEquals(0)
    }

    @Test
    fun aFollowUnderWayHoldsTheButton() {
        enabled = false
        show()
        rule.onNodeWithText("关注").assertIsNotEnabled().performClick()
        assertEquals(0, follows)
    }

    @Test
    fun theMoreMenuHoldsBlockOnlyAndBlockAsksFirst() {
        show()
        rule.onNodeWithContentDescription("更多操作").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("对 墨池拾遗 的更多操作").assertExists()
        rule.onAllNodesWithText("举报用户").assertCountEquals(0)
        rule.onNodeWithText("屏蔽").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("屏蔽 墨池拾遗？双方的关注将移除。").assertExists()
        rule.onNodeWithText("取消").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("屏蔽 墨池拾遗？双方的关注将移除。").assertCountEquals(0)
        assertEquals(0, blocks)

        rule.onNodeWithContentDescription("更多操作").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("屏蔽").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("确定").performClick()
        rule.waitForIdle()
        assertEquals(1, blocks)
    }

    @Test
    fun theReadersOwnProfileHasNeitherFollowNorTheMenu() {
        owner = true
        show()
        rule.onAllNodesWithText("关注").assertCountEquals(0)
        rule.onAllNodesWithText("取消关注").assertCountEquals(0)
        rule.onAllNodesWithContentDescription("更多操作").assertCountEquals(0)
    }

    private object NoIntents : ProfileIntents {
        override fun activate(tab: ProfileTab) = Unit

        override fun loadMore(tab: ProfileTab) = Unit

        override fun retry(tab: ProfileTab) = Unit

        override fun retryProfile() = Unit
    }
}
