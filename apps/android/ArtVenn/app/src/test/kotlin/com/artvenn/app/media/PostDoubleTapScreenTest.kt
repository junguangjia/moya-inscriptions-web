package com.artvenn.app.media

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import com.artvenn.app.actions.ContentNoticeHost
import com.artvenn.app.actions.LocalSignInEntry
import com.artvenn.app.actions.rememberDetailDoubleTap
import com.artvenn.app.actions.rememberPostDoubleTap
import com.artvenn.app.data.LIKE
import com.artvenn.app.data.LocalContentActions
import com.artvenn.app.data.LocalSocialState
import com.artvenn.app.data.READER_ID
import com.artvenn.app.data.SAVED
import com.artvenn.app.data.SOCIAL_CATALOG
import com.artvenn.app.data.SOCIAL_WORK
import com.artvenn.app.data.ScriptedBackend
import com.artvenn.app.data.idleUntil
import com.artvenn.app.data.settle
import com.artvenn.app.data.signInAndConfirm
import com.artvenn.app.data.socialGraph
import com.artvenn.app.data.stateJson
import com.artvenn.app.data.statePath
import com.artvenn.app.discover.DiscoverPost
import com.artvenn.app.discover.catalogItem
import com.artvenn.app.discussion.COLOPHON_HEAD_KEY
import com.artvenn.app.discussion.CalligraphyColophonPresentation
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.ContentTarget
import com.artvenn.reading.PostImage
import com.artvenn.reading.ResponsiveMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The double-tap like of the 书法模式 stages (A2b B23, rulings 5 and 17) against
 * apps/web/features/authors/feed-post-stage.tsx (the 300 ms window, absorption, assistive
 * activation, the 500 ms suppression after the Viewer), feed-post.tsx and catalog-feed-post.tsx
 * (`ensureLiked`, the burst condition), content-actions.test.tsx ("a double tap never un-likes")
 * and calligraphy-detail-layout.tsx (a guest's Detail double tap goes to sign-in).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PostDoubleTapScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val backend = ScriptedBackend()
    private val graph = socialGraph(backend)
    private var viewers = 0
    private var likes = 0
    private var signIns = 0
    private var viewerOpen by mutableStateOf(false)

    private val images = listOf(PostImage("img-1", ResponsiveMedia("https://media.example.test/1.webp", 800, 800, null), "#2f2a26", null))

    @Composable
    private fun Provided(social: Boolean, content: @Composable () -> Unit) {
        ArtVennTheme(ArtVennAppearance.LIGHT) {
            CompositionLocalProvider(
                LocalTapClock provides { rule.mainClock.currentTime },
                LocalContentActions provides graph.contentActionsHandle,
                LocalSocialState provides if (social) graph.socialStateHandle else null,
                LocalSignInEntry provides { signIns++ },
            ) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.width(320.dp)) { content() }
                    ContentNoticeHost(Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }

    @Composable
    private fun Stage(doubleTap: PostDoubleTap?) {
        PostImageStage(
            images = images,
            pager = null,
            framingOf = { _, _ -> ImageFraming.Contain },
            labelOf = { LABEL },
            onOpenViewer = { _, _ -> viewers++ },
            doubleTap = doubleTap,
            viewerOpen = viewerOpen,
        )
    }

    private fun show(social: Boolean = false, content: @Composable () -> Unit) {
        rule.setContent { Provided(social, content) }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
    }

    private val image get() = rule.onNodeWithContentDescription("查看图像：$LABEL")

    @Test
    fun theSealOpensTheColophonAfterTheSingleImageInTheContinuousStrip() {
        rule.setContent {
            Provided(false) {
                ContinuousPostImageStage(
                    images = images,
                    strip = remember { PostStripState(images.size) },
                    framingOf = { _, _ -> ImageFraming.Contain },
                    labelOf = { LABEL },
                    onOpenViewer = { _, _ -> viewers++ },
                    live = false,
                    doubleTap = null,
                    viewerOpen = false,
                    colophon = CalligraphyColophonPresentation(
                        rows = { width, _ -> item(COLOPHON_HEAD_KEY) { Text("合成题跋", Modifier.width(width)) } },
                        writer = {},
                        highlightOffset = null,
                    ),
                    overlay = {},
                )
            }
        }
        image.assertIsDisplayed()
        rule.onNodeWithContentDescription("第 1 张图像：$LABEL").assertDoesNotExist()
        rule.onNodeWithContentDescription("查看题跋").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        rule.onNodeWithText("合成题跋").assertIsDisplayed()
        assertEquals(0, viewers)

        gallery.performScrollToKey(postStripImageKey(images.single().id))
        image.assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, viewers)
    }

    private fun tap() {
        image.performTouchInput { click(center) }
    }

    private fun advance(millis: Long) {
        rule.mainClock.advanceTimeBy(millis, ignoreFrameDuration = true)
    }

    private fun frame() {
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeByFrame()
    }

    private fun burstShown(): Boolean = rule.onAllNodesWithTag(POST_BURST_TAG).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(condition: () -> Boolean) {
        rule.mainClock.autoAdvance = true
        idleUntil(5_000, condition)
        rule.waitForIdle()
    }

    @Test
    fun aSingleTapOpensTheViewerAfterThreeHundredMilliseconds() {
        show { Stage(PostDoubleTap(burst = true) { likes++ }) }
        tap()
        advance(299)
        assertEquals(0, viewers)
        advance(1)
        assertEquals(1, viewers)
        assertEquals(0, likes)
    }

    @Test
    fun aSecondTapWithinTheWindowLikesWithTheBurstAndOpensNothing() {
        show { Stage(PostDoubleTap(burst = true) { likes++ }) }
        tap()
        advance(150)
        tap()
        assertEquals(1, likes)
        frame()
        assertTrue(burstShown())
        advance(400)
        assertEquals(0, viewers)
        // The heart plays 720 ms, then removes itself.
        rule.mainClock.advanceTimeBy(800)
        frame()
        rule.onAllNodesWithTag(POST_BURST_TAG).assertCountEquals(0)
    }

    @Test
    fun furtherTapsOfTheBurstAreAbsorbedAndALaterTapIsASingleTapAgain() {
        show { Stage(PostDoubleTap(burst = false) { likes++ }) }
        tap()
        advance(100)
        tap()
        advance(200)
        tap()
        advance(250)
        tap()
        advance(400)
        assertEquals(1, likes)
        assertEquals(0, viewers)
        // No burst when it is not enabled.
        frame()
        assertTrue(!burstShown())
        advance(400)
        tap()
        advance(300)
        assertEquals(1, viewers)
        assertEquals(1, likes)
    }

    @Test
    fun assistiveActivationOpensAtOnceAndNeverLikes() {
        show { Stage(PostDoubleTap(burst = true) { likes++ }) }
        image.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, viewers)
        image.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(2, viewers)
        assertEquals(0, likes)
    }

    @Test
    fun tapsAreIgnoredForFiveHundredMillisecondsAfterTheViewerCloses() {
        show { Stage(PostDoubleTap(burst = true) { likes++ }) }
        viewerOpen = true
        frame()
        viewerOpen = false
        frame()
        advance(100)
        tap()
        advance(150)
        tap()
        advance(400)
        assertEquals(0, viewers)
        assertEquals(0, likes)
        tap()
        advance(300)
        assertEquals(1, viewers)
    }

    /** Three images paged right to left, opened on the middle one so a swipe moves either way. */
    @Composable
    private fun PagedStage(doubleTap: PostDoubleTap?) {
        val paged = (1..3).map { PostImage("img-$it", ResponsiveMedia("https://media.example.test/$it.webp", 800, 800, null), "#2f2a26", null) }
        PostImageStage(
            images = paged,
            pager = rememberPagerState(initialPage = 1) { paged.size },
            framingOf = { _, _ -> ImageFraming.Contain },
            labelOf = { "$LABEL $it" },
            onOpenViewer = { _, _ -> viewers++ },
            doubleTap = doubleTap,
            viewerOpen = viewerOpen,
        )
    }

    private val gallery get() = rule.onNodeWithTag(POST_GALLERY_TAG)

    // B23, the `onScroll` handler of feed-post-stage.tsx: a tap, then a touch that moves the strip
    // within the 300 ms window, drops the pending Viewer, and taps are suppressed for 500 ms.
    @Test
    fun aStripMoveWithinTheWindowDropsThePendingViewerAndSuppressesTaps() {
        show { PagedStage(PostDoubleTap(burst = true) { likes++ }) }
        gallery.performTouchInput { click(center) }
        advance(100)
        gallery.performTouchInput { swipeRight(startX = centerX - 60f, endX = centerX + 60f, durationMillis = 100) }
        // The swipe started 100 ms after the tap and took 100 ms: the strip moved at most 100 ms
        // before it ended, so the suppression lasts at least 400 ms past its end.
        val swipeEnded = rule.mainClock.currentTime
        advance(310)
        assertEquals("The pending single tap was dropped", 0, viewers)
        // Still within the suppression: neither the Viewer nor a like.
        assertTrue(rule.mainClock.currentTime - swipeEnded < 380)
        gallery.performTouchInput { click(center) }
        advance(10)
        gallery.performTouchInput { click(center) }
        advance(400)
        assertEquals(0, viewers)
        assertEquals(0, likes)
        // Once the suppression ends a tap opens the Viewer again (the positive control).
        advance(100)
        gallery.performTouchInput { click(center) }
        advance(300)
        assertEquals(1, viewers)
        assertEquals(0, likes)
    }

    @Test
    fun aTapOnAPagedStageWithoutAStripMoveOpensTheViewer() {
        show { PagedStage(PostDoubleTap(burst = true) { likes++ }) }
        gallery.performTouchInput { click(center) }
        advance(299)
        assertEquals(0, viewers)
        advance(1)
        assertEquals(1, viewers)
    }

    @Test
    fun withoutADoubleTapATapOpensAtOnce() {
        show { Stage(null) }
        tap()
        assertEquals(1, viewers)
    }

    @Test
    fun aSignedInPostDoubleTapLikesOnceWithTheBurst() {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_WORK), 200, stateJson(likeCount = 1))
        backend.answer(statePath(SOCIAL_WORK), 200, stateJson(liked = true, likeCount = 2))
        backend.answer(LIKE, 200, SAVED)
        show(social = true) { Stage(rememberPostDoubleTap(SOCIAL_WORK)) }
        // The answer must be applied, not only requested, before the gesture.
        waitFor { graph.socialStateHandle.value.contents.state(SOCIAL_WORK).known }
        rule.mainClock.autoAdvance = false
        tap()
        advance(100)
        tap()
        frame()
        assertTrue(burstShown())
        waitFor { backend.calls(LIKE).isNotEmpty() }
        val like = backend.calls(LIKE).single()
        assertEquals(READER_ID, like.assertion)
        assertTrue(like.body!!.contains("\"enabled\":true"))
    }

    @Test
    fun anAlreadyLikedPostBurstsAndSendsNothing() {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_CATALOG), 200, stateJson(liked = true, likeCount = 4))
        show(social = true) { Stage(rememberPostDoubleTap(SOCIAL_CATALOG)) }
        // The answer must be applied, not only requested, before the gesture.
        waitFor { graph.socialStateHandle.value.contents.state(SOCIAL_CATALOG).known }
        rule.mainClock.autoAdvance = false
        tap()
        advance(100)
        tap()
        frame()
        assertTrue(burstShown())
        rule.mainClock.autoAdvance = true
        settle { backend.seen.size }
        rule.waitForIdle()
        assertTrue(backend.calls(LIKE).isEmpty())
        assertEquals(0, viewers)
    }

    @Test
    fun anUnknownStateHasNoBurstAndShowsTheWebCopy() {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_CATALOG), 503)
        show(social = true) { Stage(rememberPostDoubleTap(SOCIAL_CATALOG)) }
        waitFor { backend.calls(statePath(SOCIAL_CATALOG)).isNotEmpty() }
        rule.mainClock.autoAdvance = false
        tap()
        advance(100)
        tap()
        frame()
        assertTrue(!burstShown())
        waitFor { rule.onAllNodesWithText("内容状态尚未确认，请稍后重试").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun aGuestPostDoubleTapShowsTheToastWithoutABurst() {
        show(social = true) { Stage(rememberPostDoubleTap(SOCIAL_CATALOG)) }
        tap()
        advance(100)
        tap()
        frame()
        assertTrue(!burstShown())
        waitFor { rule.onAllNodesWithText("登录后可以喜欢内容").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, signIns)
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun aGuestDetailDoubleTapOpensSignInWithoutABurst() {
        backend.answer(statePath(SOCIAL_CATALOG), 200, stateJson())
        show(social = true) { Stage(rememberDetailDoubleTap(SOCIAL_CATALOG)) }
        tap()
        advance(100)
        tap()
        frame()
        assertTrue(!burstShown())
        assertEquals(1, signIns)
        rule.onAllNodesWithText("登录后可以喜欢内容").assertCountEquals(0)
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun aWorkDetailWithoutActionsDoesNothingOnADoubleTap() {
        signInAndConfirm(graph, backend)
        show(social = true) { Stage(rememberDetailDoubleTap(SOCIAL_WORK, likeable = false)) }
        tap()
        advance(100)
        tap()
        frame()
        advance(400)
        assertTrue(!burstShown())
        assertEquals(0, viewers)
        assertEquals(0, signIns)
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun aCatalogPostInTheFeedLikesOnADoubleTap() {
        signInAndConfirm(graph, backend)
        val item = catalogItem("feed-1")
        val target: ContentTarget = item.target
        backend.answer(statePath(target), 200, stateJson())
        backend.answer(LIKE, 200, SAVED)
        show(social = true) {
            DiscoverPost(item, onOpenContent = {}, onOpenProfile = {}, onOpenViewer = { _, _ -> viewers++ })
        }
        waitFor { backend.calls(statePath(target)).isNotEmpty() }
        rule.mainClock.autoAdvance = false
        val stage = rule.onNodeWithContentDescription("查看图像：合成碑刻feed-1")
        stage.performTouchInput { click(center) }
        advance(100)
        stage.performTouchInput { click(center) }
        frame()
        assertTrue(burstShown())
        waitFor { backend.calls(LIKE).isNotEmpty() }
        assertEquals(0, viewers)
    }

    private companion object {
        const val LABEL = "合成图像"
    }
}
