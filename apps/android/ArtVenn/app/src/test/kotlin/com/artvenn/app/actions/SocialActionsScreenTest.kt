package com.artvenn.app.actions

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import com.artvenn.app.authors.PostAuthorHeader
import com.artvenn.app.data.FAVORITE
import com.artvenn.app.data.FOLLOW
import com.artvenn.app.data.LIKE
import com.artvenn.app.data.LocalContentActions
import com.artvenn.app.data.LocalSocialState
import com.artvenn.app.data.READER_ID
import com.artvenn.app.data.SAVED
import com.artvenn.app.data.SOCIAL_AUTHOR
import com.artvenn.app.data.SOCIAL_CATALOG
import com.artvenn.app.data.SOCIAL_WORK
import com.artvenn.app.data.ScriptedBackend
import com.artvenn.app.data.authorJson
import com.artvenn.app.data.authorPath
import com.artvenn.app.data.idleUntil
import com.artvenn.app.data.socialGraph
import com.artvenn.app.data.signInAndConfirm
import com.artvenn.app.data.stateJson
import com.artvenn.app.data.statePath
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.reading.FeedLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The signed-in content actions, the guest like and the post header follow (A2b B01, B21, B24;
 * rulings 5, 15 and 17), against apps/web/features/quick-actions/feed-post-actions.test.tsx
 * ("orders like, comment, share and favorite…" without 评论, "holds like and favorite until the
 * viewer's state is known; share stays available", "shows no number for a zero or unknown
 * count"), content-actions.test.tsx ("hides zero totals and renders exact server totals") and
 * feed-post-author.test.tsx (follow on another author's post only, one command per tap).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SocialActionsScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val backend = ScriptedBackend()
    private val graph = socialGraph(backend)
    private var signIns = 0

    @Composable
    private fun Provided(content: @Composable () -> Unit) {
        ArtVennTheme(ArtVennAppearance.LIGHT) {
            CompositionLocalProvider(
                LocalContentActions provides graph.contentActionsHandle,
                LocalSocialState provides graph.socialStateHandle,
                LocalSignInEntry provides { signIns++ },
            ) {
                Box {
                    Column { content() }
                    ContentNoticeHost()
                }
            }
        }
    }

    private fun show(content: @Composable () -> Unit) {
        rule.setContent { Provided(content) }
        rule.waitForIdle()
    }

    private fun click(node: SemanticsNodeInteraction) {
        node.performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
    }

    /** Waits for [condition], running the main looper where the social state applies its answers. */
    private fun waitFor(condition: () -> Boolean) {
        idleUntil(WAIT_MS, condition)
        rule.waitForIdle()
    }

    private fun waitForActionCount(label: String, count: String) {
        val action = hasContentDescription(label) and hasText(count)
        waitFor { rule.onAllNodes(action).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun labels(): List<String> = rule.onNodeWithTag(CONTENT_ACTIONS_TAG).actionLabels()

    private fun pressed(value: Boolean) = SemanticsMatcher.expectValue(
        SemanticsProperties.ToggleableState,
        if (value) ToggleableState.On else ToggleableState.Off,
    )

    private val noCount = SemanticsMatcher.keyNotDefined(SemanticsProperties.Text)

    @Test
    fun aSignedInPostRowOrdersLikeShareFavoriteAndHoldsThemUntilTheStateIsKnown() {
        signInAndConfirm(graph, backend)
        // The first read fails (the state stays unknown); the revision's re-read answers.
        backend.answer(statePath(SOCIAL_WORK), 503)
        backend.answer(statePath(SOCIAL_WORK), 200, stateJson(liked = true, likeCount = 9410, favoriteCount = 0))
        show { PostActionRow(SOCIAL_WORK, "合成作品一", trailing = null) }
        waitFor { backend.calls(statePath(SOCIAL_WORK)).isNotEmpty() }
        assertEquals(listOf("喜欢", "分享", "收藏"), labels())
        rule.onNodeWithContentDescription("喜欢").assertIsNotEnabled()
        rule.onNodeWithContentDescription("收藏").assertIsNotEnabled()
        rule.onNodeWithContentDescription("分享").assertIsEnabled()
        rule.onAllNodesWithContentDescription("评论").assertCountEquals(0)

        rule.runOnIdle { graph.revisions.bump() }
        waitForActionCount("喜欢", "9,410")
        rule.onNodeWithContentDescription("喜欢").assertIsEnabled().assert(pressed(true)).assert(hasText("9,410"))
        // A zero total shows no number.
        rule.onNodeWithContentDescription("收藏").assertIsEnabled().assert(pressed(false)).assert(noCount)
    }

    @Test
    fun theCalligraphyActionRowIncludesTheCommentButtonInWebOrder() {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_WORK), 200, stateJson())
        var opened = 0
        show { PostActionRow(SOCIAL_WORK, "合成作品一", trailing = null, onComment = { opened++ }) }
        assertEquals(listOf("喜欢", "评论", "分享", "收藏"), labels())
        click(rule.onNodeWithContentDescription("评论"))
        assertEquals(1, opened)
    }

    @Test
    @Config(qualifiers = "w412dp-h800dp")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theCalligraphyActionRowUsesEqualSpacingForMixedCounts() {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_WORK), 200, stateJson(likeCount = 9410, commentCount = 1, favoriteCount = 23))
        show { PostActionRow(SOCIAL_WORK, "合成作品一", trailing = null, onComment = {}) }
        waitForActionCount("喜欢", "9,410")

        val actions = listOf("喜欢", "评论", "分享", "收藏").map { rule.onNodeWithContentDescription(it) }
        actions[0].assert(hasText("9,410"))
        actions[1].assert(hasText("1"))
        actions[2].assert(noCount)
        actions[3].assert(hasText("23"))

        val boxes = actions.map { it.getUnclippedBoundsInRoot() }
        val width = boxes.first().right - boxes.first().left
        boxes.forEach { bounds ->
            assertEquals(width.value, (bounds.right - bounds.left).value, 0.5f)
            assertTrue(bounds.bottom - bounds.top >= 48.dp)
        }
        val centers = boxes.map { (it.left + it.right) / 2 }
        val distances = centers.zipWithNext { left, right -> (right - left).value }
        distances.forEach { assertEquals(distances.first(), it, 0.5f) }
    }

    @Test
    fun theHeroDetailRowOrdersFavoriteLikeShareWithRawTotals() {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_CATALOG), 200, stateJson(favorite = true, likeCount = 1234, favoriteCount = 56))
        show { DetailContentActions(SOCIAL_CATALOG, "完整详情", FeedLayout.DOUBLE) }
        waitForActionCount("收藏", "56")
        rule.onNodeWithContentDescription("收藏").assert(hasText("56"))
        assertEquals(listOf("收藏", "喜欢", "分享"), labels())
        rule.onNodeWithContentDescription("喜欢").assert(hasText("1234")).assert(pressed(false))
        rule.onNodeWithContentDescription("收藏").assert(pressed(true))
    }

    @Test
    fun aLikeChangesOnlyOnceTheCommandAnswersAndReadsTheStateBack() {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_WORK), 200, stateJson(likeCount = 1))
        backend.answer(statePath(SOCIAL_WORK), 200, stateJson(liked = true, likeCount = 2))
        backend.answer(LIKE, 200, SAVED)
        show { PostActionRow(SOCIAL_WORK, "合成作品一", trailing = null) }
        waitForActionCount("喜欢", "1")
        rule.onNodeWithContentDescription("喜欢").assert(pressed(false)).assert(hasText("1"))
        click(rule.onNodeWithContentDescription("喜欢"))
        waitForActionCount("喜欢", "2")
        rule.onNodeWithContentDescription("喜欢").assert(pressed(true)).assert(hasText("2"))
        assertEquals(READER_ID, backend.calls(LIKE).single().assertion)
    }

    @Test
    fun aSignedInUnfavoriteShowsTheAndroidLineBesideTheUndoAndTheUndoRestores() {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_WORK), 200, stateJson(favorite = true, favoriteCount = 3))
        backend.answer(statePath(SOCIAL_WORK), 200, stateJson(favorite = false, favoriteCount = 2))
        backend.answer(statePath(SOCIAL_WORK), 200, stateJson(favorite = true, favoriteCount = 3))
        backend.answer(FAVORITE, 200, SAVED)
        show { PostActionRow(SOCIAL_WORK, "合成作品一", trailing = null) }
        waitForActionCount("收藏", "3")
        click(rule.onNodeWithContentDescription("收藏"))
        waitFor { rule.onAllNodesWithText("撤销取消收藏").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("已取消收藏").assertExists()
        click(rule.onNodeWithText("撤销取消收藏"))
        waitFor { rule.onAllNodesWithText("已恢复收藏").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("撤销取消收藏").assertCountEquals(0)
        assertEquals(2, backend.calls(FAVORITE).size)
        // The device favorites never changed: a signed-in favorite is the account's.
        assertTrue(graph.deviceFavoritesHandle.value.let { kotlinx.coroutines.runBlocking { it.targets() } }.isEmpty())
    }

    @Test
    fun aGuestPostRowLikeShowsTheSignInToastAndReadsNothing() {
        show { PostActionRow(SOCIAL_WORK, "合成作品一", trailing = null) }
        assertEquals(listOf("喜欢", "分享", "收藏"), labels())
        rule.onNodeWithContentDescription("喜欢").assertIsEnabled().assert(pressed(false))
        click(rule.onNodeWithContentDescription("喜欢"))
        rule.onNodeWithText("登录后可以喜欢内容").assertExists()
        assertEquals(0, signIns)
        assertTrue(backend.calls(statePath(SOCIAL_WORK)).isEmpty())
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun aGuestDetailReadsTheTotalsAndItsLikeOpensSignIn() {
        backend.answer(statePath(SOCIAL_CATALOG), 200, stateJson(likeCount = 3, favoriteCount = 0))
        show { DetailContentActions(SOCIAL_CATALOG, "完整详情", FeedLayout.SINGLE) }
        waitForActionCount("喜欢", "3")
        assertNull(backend.calls(statePath(SOCIAL_CATALOG)).single().authorization)
        rule.onNodeWithContentDescription("喜欢").assert(hasText("3")).assertIsEnabled()
        rule.onNodeWithContentDescription("收藏").assert(noCount)
        click(rule.onNodeWithContentDescription("喜欢"))
        assertEquals(1, signIns)
        rule.onAllNodesWithText("登录后可以喜欢内容").assertCountEquals(0)
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun aPostHeaderFollowsAnotherAuthorOnceForAFastDoubleTap() {
        signInAndConfirm(graph, backend)
        backend.answer(authorPath(SOCIAL_AUTHOR), 200, authorJson(following = false))
        backend.answer(authorPath(SOCIAL_AUTHOR), 200, authorJson(following = true))
        backend.answer(FOLLOW, 200, SAVED)
        show { PostAuthorHeader(SOCIAL_AUTHOR, onOpenProfile = {}) }
        waitFor { rule.onAllNodesWithText("关注").fetchSemanticsNodes().isNotEmpty() }
        val follow = rule.onNodeWithText("关注")
        follow.assert(pressed(false)).assertIsEnabled()
        // Two taps before the screen changes: the second finds the follow running.
        val tap = follow.fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        rule.runOnUiThread {
            tap()
            tap()
        }
        waitFor { rule.onAllNodesWithText("已关注").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithText("已关注").assert(pressed(true))
        assertEquals(1, backend.calls(FOLLOW).size)
        assertEquals(READER_ID, backend.calls(FOLLOW).single().assertion)
    }

    @Test
    fun theReadersOwnPostAndAGuestHaveNoFollow() {
        signInAndConfirm(graph, backend)
        backend.answer(authorPath(READER_ID), 200, authorJson(id = READER_ID, name = "读者甲", isOwner = true))
        show { PostAuthorHeader(READER_ID, onOpenProfile = {}) }
        waitFor { rule.onAllNodesWithContentDescription("查看 读者甲 的主页").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("关注").assertCountEquals(0)
        rule.onAllNodesWithText("已关注").assertCountEquals(0)
    }

    @Test
    fun aGuestHeaderShowsTheAuthorWithoutFollow() {
        backend.answer(authorPath(SOCIAL_AUTHOR), 200, authorJson(following = false))
        show { PostAuthorHeader(SOCIAL_AUTHOR, onOpenProfile = {}) }
        waitFor { rule.onAllNodesWithContentDescription("查看 墨池拾遗 的主页").fetchSemanticsNodes().isNotEmpty() }
        rule.onAllNodesWithText("关注").assertCountEquals(0)
        assertNull(backend.calls(authorPath(SOCIAL_AUTHOR)).single().authorization)
    }

    private companion object {
        const val WAIT_MS = 5_000L
    }
}
