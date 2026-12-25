package com.artvenn.app.actions

import android.content.Intent
import android.content.res.Configuration
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import com.artvenn.app.catalog.CalligraphyCard
import com.artvenn.app.catalog.InscriptionCard
import com.artvenn.app.catalog.calligraphy
import com.artvenn.app.catalog.inscription
import com.artvenn.app.data.FAVORITE
import com.artvenn.app.data.LIKE
import com.artvenn.app.data.LocalContentActions
import com.artvenn.app.data.LocalSocialState
import com.artvenn.app.data.READER_ID
import com.artvenn.app.data.SAVED
import com.artvenn.app.data.SHARE_WEB_ORIGIN
import com.artvenn.app.data.SOCIAL_CATALOG
import com.artvenn.app.data.ScriptedBackend
import com.artvenn.app.data.signInAndConfirm
import com.artvenn.app.data.socialGraph
import com.artvenn.app.data.stateJson
import com.artvenn.app.data.statePath
import com.artvenn.app.profile.ReadingCard
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.ContentTarget
import com.artvenn.reading.media.QuickAction
import com.artvenn.reading.media.QuickActionGeometry
import com.artvenn.reading.media.QuickActionViewport
import com.artvenn.reading.media.QuickActionPhase
import com.artvenn.reading.media.QuickActionPoint
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The long-press quick actions (A2b B22, ruling 16) against apps/web/features/quick-actions/
 * quick-action-card-action.test.tsx: "opens at 400 ms, never at 399", the cancel rules, "shows
 * current liked state and previews reversal", the release actions, the short tap opening Detail,
 * and the Android additions (the long-press haptic and the TalkBack custom actions). The
 * geometry and timing themselves are core-reading's (QuickActionsTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class QuickActionsScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val backend = ScriptedBackend()

    /** The configured Web origin of [graph]; a test sets it before first using the graph. */
    private var webOrigin = SHARE_WEB_ORIGIN
    private val graph by lazy { socialGraph(backend, webOrigin) }
    private var opens = 0
    private var card: QuickActionCard? = null
    private var overlay: QuickActionOverlay? = null
    private val haptics = mutableListOf<HapticFeedbackType>()
    private var focused by mutableStateOf(true)
    private var configuration by mutableStateOf<Configuration?>(null)

    private val recordingHaptics = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            haptics += hapticFeedbackType
        }
    }

    @Composable
    private fun Provided(content: @Composable () -> Unit) {
        val real = LocalWindowInfo.current
        val window = object : WindowInfo by real {
            override val isWindowFocused: Boolean get() = focused
        }
        val config = configuration ?: LocalConfiguration.current
        ArtVennTheme(ArtVennAppearance.LIGHT) {
            CompositionLocalProvider(
                LocalContentActions provides graph.contentActionsHandle,
                LocalSocialState provides graph.socialStateHandle,
                LocalHapticFeedback provides recordingHaptics,
                LocalWindowInfo provides window,
                LocalConfiguration provides config,
            ) {
                QuickActionHost(Modifier.fillMaxSize()) {
                    content()
                    ContentNoticeHost(Modifier.align(Alignment.BottomCenter))
                }
            }
        }
    }

    /** A fan card for [target]: 160 x 200 dp, its top-left 80 dp in from the host's top-left. */
    @Composable
    private fun FanCard(target: ContentTarget = SOCIAL_CATALOG) {
        overlay = LocalQuickActionOverlay.current
        val quick = rememberQuickActionCard(target, TITLE)
        card = quick
        Box(
            Modifier
                .padding(start = 80.dp, top = 80.dp)
                .size(160.dp, 200.dp)
                .quickActionHolding(quick)
                .cardOpener(OPEN_LABEL, { opens++ }, quick)
                .testTag(CARD),
        )
    }

    private fun show(content: @Composable () -> Unit = { FanCard() }) {
        rule.setContent { Provided(content) }
        rule.waitForIdle()
    }

    private fun signedIn(liked: Boolean = false, favorite: Boolean = false) {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_CATALOG), 200, stateJson(liked = liked, favorite = favorite))
    }

    /** Advances the test clock and runs posted work while waiting for the rendered state. */
    private fun waitFor(condition: () -> Boolean) {
        rule.mainClock.autoAdvance = true
        rule.waitUntil(WAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
        rule.waitForIdle()
    }

    // Gesture timing tests start with a known state from another visible surface.
    private fun stateRead() {
        val contents = graph.socialStateHandle.value.contents
        val lease = contents.compose(SOCIAL_CATALOG)
        try {
            waitFor {
                val content = contents.state(SOCIAL_CATALOG)
                val preview = card?.active ?: return@waitFor false
                content.ready && preview.liked == content.liked && preview.favorite == content.favorite
            }
        } finally {
            lease.release()
        }
    }


    private val confirmed get() =
        graph.socialStateHandle.value.contents.state(SOCIAL_CATALOG).ready && card?.active?.ready == true

    private val cardNode get() = rule.onNodeWithTag(CARD)

    /** Presses the card's centre and holds for [millis] on the test clock (frames do not run). */
    private fun press(millis: Long, at: (Offset) -> Offset = { it }) {
        rule.mainClock.autoAdvance = false
        cardNode.performTouchInput { down(at(center)) }
        if (millis > 0) rule.mainClock.advanceTimeBy(millis, ignoreFrameDuration = true)
    }

    /** Applies the state written outside composition and runs one frame. */
    private fun frame() {
        Snapshot.sendApplyNotifications()
        rule.mainClock.advanceTimeByFrame()
    }

    /** A host point (dp) as a position inside the card node, in pixels. */
    private fun local(point: QuickActionPoint): Offset {
        val bounds = cardNode.fetchSemanticsNode().boundsInRoot
        val density = rule.density.density
        return Offset(point.x.toFloat() * density - bounds.left, point.y.toFloat() * density - bounds.top)
    }

    private fun targetPoint(action: QuickAction): QuickActionPoint {
        val position = overlay!!.menu!!.layout.positions.single { it.action == action }
        return QuickActionPoint(position.x, position.y)
    }

    private fun releaseOver(action: QuickAction) {
        val point = local(targetPoint(action))
        cardNode.performTouchInput {
            moveTo(point)
            up()
        }
    }

    private fun customActions(): List<String> =
        cardNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.CustomActions).orEmpty().map { it.label }

    private fun selected(value: Boolean) = SemanticsMatcher.expectValue(SemanticsProperties.Selected, value)

    @Test
    fun theFanOpensAtFourHundredMillisecondsNeverAtThreeNinetyNine() {
        signedIn()
        show()
        stateRead()
        press(219)
        assertEquals(QuickActionPhase.PRESSED, card!!.phase)
        assertTrue(!card!!.holding)
        rule.mainClock.advanceTimeBy(1, ignoreFrameDuration = true)
        // The holding feedback from 220 ms.
        assertEquals(QuickActionPhase.HOLDING, card!!.phase)
        assertTrue(card!!.holding)
        rule.mainClock.advanceTimeBy(179, ignoreFrameDuration = true)
        assertEquals(QuickActionPhase.HOLDING, card!!.phase)
        assertNull(overlay!!.menu)
        assertTrue(haptics.isEmpty())
        rule.mainClock.advanceTimeBy(1, ignoreFrameDuration = true)
        assertEquals(QuickActionPhase.MENU_OPEN, card!!.phase)
        assertEquals(listOf(HapticFeedbackType.LongPress), haptics)
        frame()
        rule.onNodeWithTag(QUICK_ACTIONS_TAG).assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("内容快捷操作")))
        rule.onNodeWithTag(quickActionTag(QuickAction.LIKE)).assert(selected(false))
        rule.onNodeWithTag(quickActionTag(QuickAction.FAVORITE)).assertExists()
        rule.onNodeWithTag(quickActionTag(QuickAction.SHARE)).assertExists()
        // Three targets in the Web's order around the press point.
        assertEquals(listOf(QuickAction.LIKE, QuickAction.FAVORITE, QuickAction.SHARE), overlay!!.menu!!.layout.positions.map { it.action })
        cardNode.performTouchInput { up() }
        frame()
        assertEquals(0, opens)
        rule.onAllNodesWithTag(QUICK_ACTIONS_TAG).assertCountEquals(0)
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun passiveCardsAndShortTapsNeedNoStateAndAHoldFetchesOnlyItsTarget() {
        signedIn(liked = true)
        show()
        assertTrue(backend.calls(statePath(SOCIAL_CATALOG)).isEmpty())
        press(70)
        cardNode.performTouchInput { up() }
        frame()
        assertTrue(backend.calls(statePath(SOCIAL_CATALOG)).isEmpty())
        press(400)
        frame()
        waitFor { card?.active?.liked == true }
        assertEquals(1, backend.calls(statePath(SOCIAL_CATALOG)).size)
        cardNode.performTouchInput { cancel() }
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun aSecondHoldWaitsForItsOwnFlagsAndDoesNotQueueAnEarlyRelease() {
        val path = statePath(SOCIAL_CATALOG)
        signedIn(liked = true)
        backend.answer(path, 200, stateJson(favorite = true))
        show()
        press(400)
        frame()
        waitFor { card?.active?.liked == true }
        cardNode.performTouchInput { cancel() }
        rule.waitForIdle()
        val held = backend.holdNextResponse(path)
        try {
            press(400)
            frame()
            waitFor { backend.calls(path).size == 2 && card?.active?.ready == false }
            rule.onNodeWithTag(quickActionTag(QuickAction.LIKE)).assertIsNotEnabled()
            rule.onNodeWithTag(quickActionTag(QuickAction.FAVORITE)).assertIsNotEnabled()
            releaseOver(QuickAction.LIKE)
            waitFor { rule.onAllNodesWithText("内容状态尚未确认，请稍后重试").fetchSemanticsNodes().isNotEmpty() }
            assertTrue(backend.calls(LIKE).isEmpty())
        } finally {
            held.countDown()
        }
        waitFor { card?.active?.favorite == true }
        assertEquals(2, backend.calls(path).size)
        assertTrue(backend.calls(LIKE).isEmpty())
        assertEquals(0, opens)
    }

    @Test
    fun aFailedSecondHoldCannotUndoAPreviouslyKnownFavorite() {
        val path = statePath(SOCIAL_CATALOG)
        signedIn(favorite = true)
        backend.answer(path, 503)
        show()
        press(400)
        frame()
        waitFor { card?.active?.favorite == true }
        cardNode.performTouchInput { cancel() }
        rule.waitForIdle()
        press(400)
        frame()
        waitFor { backend.calls(path).size == 2 && card?.active?.ready == false }
        releaseOver(QuickAction.FAVORITE)
        waitFor { rule.onAllNodesWithText("内容状态尚未确认，请稍后重试").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(backend.calls(FAVORITE).isEmpty())
        assertEquals(0, opens)
    }

    @Test
    fun aShortTapOpensDetailAndNoFan() {
        signedIn()
        show()
        stateRead()
        press(399)
        cardNode.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(400, ignoreFrameDuration = true)
        assertEquals(1, opens)
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        assertNull(overlay!!.menu)
        assertTrue(haptics.isEmpty())
        // The next tap works too.
        press(10)
        cardNode.performTouchInput { up() }
        assertEquals(2, opens)
    }

    @Test
    fun movingBeyondTenDpBeforeTheFanCancelsAndWithinItKeepsThePress() {
        signedIn()
        show()
        stateRead()
        press(100)
        cardNode.performTouchInput { moveBy(Offset(9.dp.toPx(), 0f)) }
        rule.mainClock.advanceTimeBy(300, ignoreFrameDuration = true)
        assertEquals(QuickActionPhase.MENU_OPEN, card!!.phase)
        cardNode.performTouchInput { up() }

        press(100)
        cardNode.performTouchInput { moveBy(Offset(0f, 11.dp.toPx())) }
        rule.mainClock.advanceTimeBy(400, ignoreFrameDuration = true)
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        assertNull(overlay!!.menu)
        // The release of a cancelled press neither opens nor acts.
        cardNode.performTouchInput { up() }
        assertEquals(0, opens)
    }

    @Test
    fun aSecondPointerCancels() {
        signedIn()
        show()
        stateRead()
        rule.mainClock.autoAdvance = false
        cardNode.performTouchInput {
            down(0, center)
            down(1, center + Offset(40.dp.toPx(), 0f))
        }
        rule.mainClock.advanceTimeBy(500, ignoreFrameDuration = true)
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        assertNull(overlay!!.menu)
        cardNode.performTouchInput {
            up(1)
            up(0)
        }
        assertEquals(0, opens)
    }

    @Test
    fun aSecondPointerOnEmptySpaceCancelsAndAPressBySecondFingerDoesNotStart() {
        signedIn()
        backend.answer(LIKE, 200, SAVED)
        show()
        stateRead()
        // Empty space of the host, outside the card (whose top-left is 80 dp in).
        val gap = with(rule.density) { 60.dp.toPx() }
        val outside = Offset(-gap, -gap)
        press(100)
        assertEquals(QuickActionPhase.PRESSED, card!!.phase)
        cardNode.performTouchInput { down(1, outside) }
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        rule.mainClock.advanceTimeBy(400, ignoreFrameDuration = true)
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        assertNull(overlay!!.menu)
        assertTrue(haptics.isEmpty())
        cardNode.performTouchInput {
            up(1)
            up(0)
        }
        assertEquals(0, opens)

        // A finger on empty space first: the card's press by a second finger never starts.
        cardNode.performTouchInput {
            down(0, outside)
            down(1, center)
        }
        rule.mainClock.advanceTimeBy(500, ignoreFrameDuration = true)
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        assertNull(overlay!!.menu)
        cardNode.performTouchInput {
            up(1)
            up(0)
        }
        frame()

        // An open fan is cancelled the same way, and its release then acts on nothing.
        press(400)
        assertEquals(QuickActionPhase.MENU_OPEN, card!!.phase)
        frame()
        val like = local(targetPoint(QuickAction.LIKE))
        cardNode.performTouchInput { moveTo(like) }
        cardNode.performTouchInput { down(1, outside) }
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        assertNull(overlay!!.menu)
        cardNode.performTouchInput {
            up(0)
            up(1)
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertEquals(0, opens)
        assertTrue(backend.calls(LIKE).isEmpty())
        assertEquals(listOf(HapticFeedbackType.LongPress), haptics)
    }

    @Test
    fun aSystemCancelNeitherActsNorOpens() {
        signedIn()
        backend.answer(LIKE, 200, SAVED)
        show()
        stateRead()
        // The fan open with 喜欢 as the candidate, then ACTION_CANCEL: no command, no Detail.
        press(400)
        frame()
        cardNode.performTouchInput { moveTo(local(targetPoint(QuickAction.LIKE))) }
        frame()
        assertEquals(QuickAction.LIKE, overlay!!.menu!!.candidate)
        cardNode.performTouchInput { cancel() }
        frame()
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        assertNull(overlay!!.menu)
        rule.onAllNodesWithTag(QUICK_ACTIONS_TAG).assertCountEquals(0)

        // A press cancelled before 400 ms does not open Detail.
        press(100)
        cardNode.performTouchInput { cancel() }
        rule.mainClock.advanceTimeBy(400, ignoreFrameDuration = true)
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        assertNull(overlay!!.menu)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertTrue(backend.calls(LIKE).isEmpty())
        assertEquals(0, opens)

        // The next tap still opens Detail.
        press(10)
        cardNode.performTouchInput { up() }
        assertEquals(1, opens)
    }

    @Test
    fun pausingTheActivityCancelsAnOpenFan() {
        signedIn()
        show()
        stateRead()
        press(400)
        assertEquals(QuickActionPhase.MENU_OPEN, card!!.phase)
        rule.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        assertNull(overlay!!.menu)
        rule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }

    @Test
    fun losingWindowFocusCancels() {
        signedIn()
        show()
        stateRead()
        press(300)
        assertEquals(QuickActionPhase.HOLDING, card!!.phase)
        focused = false
        frame()
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        rule.mainClock.advanceTimeBy(200, ignoreFrameDuration = true)
        assertNull(overlay!!.menu)
    }

    @Test
    fun aConfigurationChangeCancels() {
        signedIn()
        show()
        stateRead()
        press(400)
        assertEquals(QuickActionPhase.MENU_OPEN, card!!.phase)
        configuration = Configuration(rule.activity.resources.configuration).apply { orientation = Configuration.ORIENTATION_LANDSCAPE }
        frame()
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        assertNull(overlay!!.menu)
    }

    @Test
    fun aListThatStartsScrollingCancelsAndAnOpenFanKeepsTheListStill() {
        signedIn()
        lateinit var list: LazyListState
        show {
            list = rememberLazyListState()
            // A phone's 8 dp touch slop (Robolectric reports 16).
            val real = LocalViewConfiguration.current
            val slop = with(LocalDensity.current) { 8.dp.toPx() }
            val phone = object : ViewConfiguration by real {
                override val touchSlop: Float get() = slop
            }
            CompositionLocalProvider(LocalViewConfiguration provides phone) {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize()) {
                    item(key = "card") { FanCard() }
                    items(20, key = { "filler-$it" }) { Box(Modifier.height(120.dp)) }
                }
            }
        }
        stateRead()
        // A vertical move within the card's tolerance but past the list's touch slop: a scroll.
        press(100)
        cardNode.performTouchInput { moveBy(Offset(0f, -9.dp.toPx())) }
        rule.mainClock.advanceTimeBy(400, ignoreFrameDuration = true)
        assertEquals(QuickActionPhase.IDLE, card!!.phase)
        cardNode.performTouchInput { up() }
        rule.mainClock.autoAdvance = true
        rule.runOnIdle { runBlocking { list.scrollToItem(0) } }
        rule.waitForIdle()

        // Once the fan is open, dragging moves the candidate, not the list.
        press(400)
        assertEquals(QuickActionPhase.MENU_OPEN, card!!.phase)
        cardNode.performTouchInput {
            for (step in 1..8) moveBy(Offset(0f, -15.dp.toPx()))
        }
        frame()
        assertEquals(0, list.firstVisibleItemIndex)
        assertEquals(0, list.firstVisibleItemScrollOffset)
        assertEquals(QuickActionPhase.MENU_OPEN, card!!.phase)
        cardNode.performTouchInput { up() }
    }

    @Test
    fun theCandidateFollowsThePointerWithTheDeadZoneAndPreviewsTheResult() {
        signedIn(liked = true)
        show()
        stateRead()
        press(400)
        frame()
        waitFor { backend.calls(statePath(SOCIAL_CATALOG)).size == 2 && confirmed && card?.active?.liked == true }
        // A liked content: 取消喜欢, drawn filled until it is the candidate.
        rule.onNodeWithTag(quickActionTag(QuickAction.LIKE))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("取消喜欢")))
        rule.onNodeWithTag(quickActionTag(QuickAction.FAVORITE))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("收藏")))
        val like = targetPoint(QuickAction.LIKE)
        cardNode.performTouchInput { moveTo(local(like)) }
        frame()
        assertEquals(QuickAction.LIKE, overlay!!.menu!!.candidate)
        rule.onNodeWithTag(quickActionTag(QuickAction.LIKE)).assert(selected(true))
        // Back within 24 dp of the press point: no candidate.
        val anchor = overlay!!.menu!!.layout.anchor
        cardNode.performTouchInput { moveTo(local(QuickActionPoint(anchor.x + 10, anchor.y))) }
        frame()
        assertNull(overlay!!.menu!!.candidate)
        // Releasing in the centre does nothing.
        cardNode.performTouchInput { up() }
        frame()
        assertNull(overlay!!.menu)
        assertEquals(0, opens)
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun releasingOverLikeAndFavoriteSendsTheirCommands() {
        signedIn()
        backend.answer(LIKE, 200, SAVED)
        backend.answer(FAVORITE, 200, SAVED)
        show()
        stateRead()
        press(400)
        frame()
        waitFor { backend.calls(statePath(SOCIAL_CATALOG)).size == 2 && confirmed }
        releaseOver(QuickAction.LIKE)
        waitFor { backend.calls(LIKE).isNotEmpty() }
        val like = backend.calls(LIKE).single()
        assertEquals(READER_ID, like.assertion)
        assertTrue(like.body!!.contains("\"enabled\":true"))
        waitFor { backend.calls(statePath(SOCIAL_CATALOG)).size == 3 && confirmed }
        stateRead()

        press(400)
        frame()
        waitFor { backend.calls(statePath(SOCIAL_CATALOG)).size == 4 && confirmed }
        releaseOver(QuickAction.FAVORITE)
        waitFor { backend.calls(FAVORITE).isNotEmpty() }
        assertTrue(backend.calls(FAVORITE).single().body!!.contains("\"enabled\":true"))
        assertEquals(0, opens)
    }

    @Test
    fun releasingWhileTheStateIsUnknownShowsTheWebCopyAndSendsNothing() {
        signInAndConfirm(graph, backend)
        backend.answer(statePath(SOCIAL_CATALOG), 503)
        show()
        assertTrue(backend.calls(statePath(SOCIAL_CATALOG)).isEmpty())
        press(400)
        frame()
        waitFor { backend.calls(statePath(SOCIAL_CATALOG)).isNotEmpty() }
        releaseOver(QuickAction.LIKE)
        waitFor { rule.onAllNodesWithText("内容状态尚未确认，请稍后重试").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun releasingOverShareOpensTheShareSheet() {
        signedIn()
        show()
        stateRead()
        press(400)
        frame()
        releaseOver(QuickAction.SHARE)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        val started = shadowOf(rule.activity).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, started.action)
        val send = started.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(SHARE_LINK, send.getStringExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun talkBackReachesTheTargetsAsCustomActionsNamedAsTheWeb() {
        signedIn(liked = true, favorite = false)
        backend.answer(FAVORITE, 200, SAVED)
        show()
        stateRead()
        assertEquals(listOf("取消喜欢", "收藏", "分享"), customActions())
        cardNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(OPEN_LABEL)))
        val favorite = cardNode.fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == "收藏" }
        rule.runOnUiThread { favorite.action() }
        waitFor { backend.calls(FAVORITE).isNotEmpty() }
        // The card's click is still 打开: TalkBack's activation opens Detail.
        cardNode.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, opens)
    }

    private fun invokeCustomAction(label: String) {
        val action = cardNode.fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == label }
        rule.runOnUiThread { action.action() }
    }

    // Switch Access and Voice Access: an accessibility service without touch exploration.
    @Test
    fun anAssistiveActionOnAnUnreadCardReadsItsStateOnceThenActsAsNamed() {
        val path = statePath(SOCIAL_CATALOG)
        signedIn()
        backend.answer(LIKE, 200, SAVED)
        show()
        assertTrue(backend.calls(path).isEmpty())
        assertEquals(listOf("喜欢", "收藏", "分享"), customActions())
        invokeCustomAction("喜欢")
        waitFor { backend.calls(LIKE).isNotEmpty() }
        assertTrue(backend.calls(LIKE).single().body!!.contains("\"enabled\":true"))
        // The state read came first; the second read is the toggle's own read-back.
        assertTrue(backend.seen.indexOfFirst { it.path == path } < backend.seen.indexOfFirst { it.path == LIKE })
        assertEquals(0, opens)
    }

    @Test
    fun anAssistiveActionSendsNothingWhenItsStateCannotBeReadOrIsAlreadySet() {
        val path = statePath(SOCIAL_CATALOG)
        signInAndConfirm(graph, backend)
        backend.answer(path, 503)
        backend.answer(path, 200, stateJson(liked = true))
        show()
        // The read fails: the action keeps the unknown notice and sends nothing.
        invokeCustomAction("喜欢")
        waitFor { rule.onAllNodesWithText("内容状态尚未确认，请稍后重试").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, backend.calls(path).size)
        // The label still said 喜欢, but the card is liked already: nothing to send.
        invokeCustomAction("喜欢")
        waitFor { customActions() == listOf("取消喜欢", "收藏", "分享") }
        assertEquals(2, backend.calls(path).size)
        assertTrue(backend.calls(LIKE).isEmpty())
    }

    @Test
    fun aGuestsLikeShowsTheSignInToastAndFavoriteKeepsADeviceFavorite() {
        show()
        rule.waitForIdle()
        assertEquals(listOf("喜欢", "收藏", "分享"), customActions())
        press(400)
        frame()
        releaseOver(QuickAction.LIKE)
        waitFor { rule.onAllNodesWithText("登录后可以喜欢内容").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(backend.calls(LIKE).isEmpty())

        press(400)
        frame()
        releaseOver(QuickAction.FAVORITE)
        waitFor { rule.onAllNodesWithText("已收藏在本机；登录后可合并到账户").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(backend.calls(FAVORITE).isEmpty())
        assertEquals(listOf(SOCIAL_CATALOG), runBlocking { graph.deviceFavoritesHandle.value.targets() })
        // The device favorite now previews 取消收藏.
        waitFor { customActions() == listOf("喜欢", "取消收藏", "分享") }
    }

    @Test
    fun withoutAWebOriginShareIsAbsentAndTheOtherTargetsKeepTheirPlaces() {
        webOrigin = ""
        show()
        rule.waitForIdle()
        // No 分享 among the TalkBack actions.
        assertEquals(listOf("喜欢", "收藏"), customActions())
        press(400)
        frame()
        rule.onAllNodesWithTag(quickActionTag(QuickAction.SHARE)).assertCountEquals(0)
        rule.onNodeWithTag(quickActionTag(QuickAction.LIKE)).assertExists()
        rule.onNodeWithTag(quickActionTag(QuickAction.FAVORITE)).assertExists()
        // 喜欢 and 收藏 sit where the fan chosen for all three puts them (the Web's geometry).
        val layout = overlay!!.menu!!.layout
        val host = overlay!!.coordinates!!.size
        val density = rule.density.density.toDouble()
        val full = QuickActionGeometry.layout(
            layout.anchor,
            QuickActionViewport(host.width / density, host.height / density, insets = overlay!!.insets()),
        )
        assertEquals(full.positions.take(2), layout.positions)
        assertEquals(full.fan, layout.fan)
        // The remaining targets act: 收藏 keeps a guest's device favorite.
        releaseOver(QuickAction.FAVORITE)
        waitFor { rule.onAllNodesWithText("已收藏在本机；登录后可合并到账户").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(listOf(SOCIAL_CATALOG), runBlocking { graph.deviceFavoritesHandle.value.targets() })
        assertEquals(0, opens)
        // Releasing where 分享 would be does nothing.
        press(400)
        frame()
        val shareAt = full.positions.single { it.action == QuickAction.SHARE }
        cardNode.performTouchInput {
            moveTo(local(QuickActionPoint(shareAt.x, shareAt.y)))
            up()
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertNull(shadowOf(rule.activity).nextStartedActivity)
        assertEquals(0, opens)
    }

    @Test
    fun withAWebOriginEveryFanCardOffersShare() {
        show()
        rule.waitForIdle()
        assertEquals(listOf("喜欢", "收藏", "分享"), customActions())
        press(400)
        frame()
        assertEquals(listOf(QuickAction.LIKE, QuickAction.FAVORITE, QuickAction.SHARE), overlay!!.menu!!.layout.positions.map { it.action })
        rule.onNodeWithTag(quickActionTag(QuickAction.SHARE)).assertExists()
        cardNode.performTouchInput { up() }
    }

    @Test
    fun theFeedCardsAndTheReadingCardAreFanCards() {
        signedIn()
        val work = inscription("q1")
        show {
            Column {
                CalligraphyCard(calligraphy("q2"), slotWidthPx = 300f, span = false, onOpen = { opens++ })
                InscriptionCard(work, slotWidthPx = 300f, span = false, onOpen = { opens++ })
                ReadingCard(work, position = 1, height = 120.dp, slotWidthPx = 300f, screenHeightDp = 800f, onOpen = { opens++ })
            }
        }
        rule.waitForIdle()
        val fanCards = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNodes()
        assertEquals(
            listOf("打开合成书帖q2", "打开合成碑刻q1", "打开合成碑刻q1"),
            fanCards.map { it.config[SemanticsProperties.ContentDescription].single() },
        )
        for (node in fanCards) {
            assertEquals(listOf("喜欢", "收藏", "分享"), node.config[SemanticsActions.CustomActions].map { it.label })
        }
        rule.onNodeWithContentDescription("打开合成书帖q2").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, opens)
    }

    // B22: the 书法模式 home posts (a Catalog post and a work post of 发现) have no fan, even inside
    // the host and signed in: no 喜欢/收藏/分享 actions, and a hold past 400 ms opens nothing. A
    // card in the same host opens its fan (the positive control). Each is shown alone, on screen.
    @Test
    fun theCalligraphyModeHomePostsHaveNoFan() {
        signedIn()
        var shown by mutableStateOf("card")
        show {
            overlay = LocalQuickActionOverlay.current
            Box(Modifier.testTag(shown)) {
                when (shown) {
                    "card" -> CalligraphyCard(calligraphy("q2"), slotWidthPx = 300f, span = false, onOpen = { opens++ })
                    "catalog-post" -> com.artvenn.app.discover.DiscoverPost(
                        com.artvenn.app.discover.catalogItem("p1"),
                        onOpenContent = { opens++ },
                        onOpenProfile = {},
                        onOpenViewer = { _, _ -> },
                    )
                    else -> com.artvenn.app.discover.DiscoverPost(
                        com.artvenn.app.discover.workItem("work-" + "f".repeat(32), excerpt = "正文"),
                        onOpenContent = { opens++ },
                        onOpenProfile = {},
                        onOpenViewer = { _, _ -> },
                    )
                }
            }
        }
        for (subject in listOf("card", "catalog-post", "work-post")) {
            shown = subject
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
            val fanActions = rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .flatMap { node -> node.config[SemanticsActions.CustomActions].map { it.label } }
            rule.mainClock.autoAdvance = false
            rule.onNodeWithTag(subject).performTouchInput { down(Offset(width / 2f, minOf(height.toFloat(), 200f) / 2f)) }
            rule.mainClock.advanceTimeBy(600, ignoreFrameDuration = true)
            frame()
            if (subject == "card") {
                assertEquals(listOf("喜欢", "收藏", "分享"), fanActions)
                assertNotNull("the card opens its fan", overlay!!.menu)
            } else {
                assertTrue("$subject offers no fan actions", "喜欢" !in fanActions)
                assertNull("$subject opens no fan", overlay!!.menu)
            }
            rule.onNodeWithTag(subject).performTouchInput { cancel() }
            rule.mainClock.autoAdvance = true
            rule.waitForIdle()
        }
    }

    @Test
    fun withoutTheHostACardStaysAPlainOpener() {
        rule.setContent {
            ArtVennTheme(ArtVennAppearance.LIGHT) {
                CompositionLocalProvider(
                    LocalContentActions provides graph.contentActionsHandle,
                    LocalSocialState provides graph.socialStateHandle,
                ) {
                    FanCard()
                }
            }
        }
        rule.waitForIdle()
        assertNull(card)
        assertTrue(customActions().isEmpty())
        cardNode.performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(1, opens)
        assertNotNull(cardNode.fetchSemanticsNode())
    }

    private companion object {
        const val CARD = "fan-card"
        const val TITLE = "完整详情"
        const val OPEN_LABEL = "打开完整详情"
        const val WAIT_MS = 30_000L
        val SHARE_LINK = "$SHARE_WEB_ORIGIN/?catalogId=${SOCIAL_CATALOG.id}#detail"
    }
}
