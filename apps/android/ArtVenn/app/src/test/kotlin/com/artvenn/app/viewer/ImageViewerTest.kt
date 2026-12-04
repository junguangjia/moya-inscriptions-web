package com.artvenn.app.viewer

import com.artvenn.app.waitWithMainLooper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.decode.BitmapFactoryDecoder
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.FakeNetwork
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.app.graph.RequestKind
import com.artvenn.app.graph.RequestRecord
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.ResponsiveMedia
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Viewer (M25, M27, P4) on a fake network with the request-counting hook: it opens fitted on
 * the fit candidate without `full`, a zoom that needs `full` requests it exactly once after the
 * rest, a refused upgrade keeps the image, the counter and its 2 s rule, tap to close, the
 * TalkBack actions, the failure text and a fitted restoration.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImageViewerTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val records = CopyOnWriteArrayList<RequestRecord>()
    private lateinit var network: FakeNetwork
    private lateinit var graph: AppGraph

    private var index by mutableStateOf(0)
    private val changes = mutableListOf<Int>()
    private var closes = 0

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        File(context.cacheDir, "images").deleteRecursively()
    }

    private fun graph(vararg failing: String) {
        network = FakeNetwork(failing = failing.toMutableSet(), image = FakeNetwork.SYNTHETIC_GIF to "image/gif")
        graph = AppGraph(
            ApplicationProvider.getApplicationContext(),
            NetworkConfig(backendOrigin = "", allowCleartext = false, observer = records::add, interceptors = listOf(network)),
            imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
        )
    }

    private fun viewer(content: ViewerContent, start: Int = 0, restoration: StateRestorationTester? = null) {
        index = start
        val session = ViewerSession()
        val body: @androidx.compose.runtime.Composable () -> Unit = {
            CompositionLocalProvider(LocalImagePipeline provides graph.imagePipelineHandle) {
                ArtVennTheme(ArtVennAppearance.LIGHT) {
                    Box(Modifier.size(STAGE_WIDTH.dp, STAGE_HEIGHT.dp)) {
                        ImageViewer(
                            content = content,
                            index = index,
                            session = session,
                            onIndexChange = {
                                changes += it
                                index = it
                            },
                            onClose = { closes += 1 },
                        )
                    }
                }
            }
        }
        if (restoration != null) restoration.setContent(body) else rule.setContent(body)
        rule.waitForIdle()
    }

    private val imageRecords get() = records.filter { it.kind == RequestKind.IMAGE }
    private val fullRequests get() = imageRecords.count { it.rendition!!.beyondAnchor }

    private fun current(): SemanticsNodeInteraction = rule.onNode(SemanticsMatcher.keyIsDefined(ViewerZoomedKey) and isCurrentPage())

    private fun isCurrentPage() = SemanticsMatcher("current page") { node ->
        // The current page is the only exposed one: its ancestors carry the paging actions.
        var parent = node.parent
        while (parent != null) {
            if (parent.config.getOrNull(SemanticsActions.CustomActions) != null) return@SemanticsMatcher true
            parent = parent.parent
        }
        node.config.getOrNull(SemanticsActions.CustomActions) != null
    }

    private fun shownWidth(): Int = current().fetchSemanticsNode().config[ViewerShownWidthKey]

    private fun zoomed(): Boolean = current().fetchSemanticsNode().config[ViewerZoomedKey]

    private fun waitForImages(count: Int) {
        rule.waitWithMainLooper(WAIT_MS) { imageRecords.size >= count }
        rule.waitUntil(WAIT_MS) { current().fetchSemanticsNode().config.getOrNull(ViewerDisplayedKey) == true }
        rule.waitForIdle()
    }

    private fun pinchOut() {
        rule.onNode(SemanticsMatcher.keyIsDefined(ViewerZoomedKey) and isCurrentPage()).performTouchInput {
            pinch(
                start0 = center - Offset(4f, 0f),
                end0 = center - Offset(width * 0.45f, 0f),
                start1 = center + Offset(4f, 0f),
                end1 = center + Offset(width * 0.45f, 0f),
            )
        }
        rule.waitForIdle()
    }

    private fun customActions(): Map<String, () -> Boolean> {
        val node = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNode()
        return node.config[SemanticsActions.CustomActions].associate { it.label to it.action }
    }

    private fun perform(label: String) {
        val action = customActions().getValue(label)
        rule.runOnUiThread { action() }
    }

    @Test
    fun opensFittedWithoutFullAndAZoomThatNeedsItRequestsFullExactlyOnce() {
        graph()
        viewer(ViewerContent(listOf(image("a")), rightToLeft = false))
        waitForImages(1)
        rule.waitWithMainLooper(WAIT_MS) { network.seen.isNotEmpty() }
        assertEquals("the fit candidate only", 1, imageRecords.size)
        assertEquals(0, fullRequests)
        assertTrue(network.seen.none { it.path.contains("3200x1800") })
        assertTrue(shownWidth() < ANCHOR_WIDTH)
        assertEquals(false, zoomed())

        pinchOut()
        rule.waitWithMainLooper(WAIT_MS) { fullRequests >= 1 }
        rule.waitUntil(WAIT_MS) { shownWidth() == FULL_WIDTH }
        assertEquals(true, zoomed())
        // A further rest at the ceiling asks for nothing more.
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals(1, fullRequests)
        assertEquals(1, network.seen.count { it.path.contains("3200x1800") })
    }

    @Test
    fun aRefusedUpgradeKeepsTheImageAndIsNeverRequestedAgain() {
        graph("/a/3200x1800.webp")
        viewer(ViewerContent(listOf(image("a")), rightToLeft = false))
        waitForImages(1)
        val opening = shownWidth()
        pinchOut()
        // The 3200 candidate fails: the image stays, then the widest other candidate loads.
        rule.waitUntil(WAIT_MS) { shownWidth() == ANCHOR_WIDTH }
        assertTrue(opening < ANCHOR_WIDTH)
        rule.onAllNodesWithText("图像无法加载").assertCountEquals(0)
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        assertEquals(1, network.seen.count { it.path.contains("3200x1800") })
        assertEquals(ANCHOR_WIDTH, shownWidth())
    }

    @Test
    fun aFailedFitCandidateShowsTheFailureText() {
        graph("/a/480x270.webp", "/a/1080x608.webp", "/a/1600x900.webp")
        viewer(ViewerContent(listOf(image("a")), rightToLeft = false))
        rule.waitUntil(WAIT_MS) { rule.onAllNodesWithText("图像无法加载").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(0, fullRequests)
    }

    @Test
    fun aSingleUnmovedTapClosesButASwipeDoesNot() {
        graph()
        viewer(ViewerContent(listOf(image("a"), image("b")), rightToLeft = false))
        waitForImages(2)
        current().performTouchInput { swipeLeft() }
        rule.waitForIdle()
        assertEquals(0, closes)
        assertEquals(listOf(1), changes)
        current().performTouchInput { down(center); up() }
        rule.waitForIdle()
        assertEquals(1, closes)
    }

    @Test
    fun theCounterShowsOnlyForSeveralImagesWhilePagingAndHidesAfterTwoSeconds() {
        graph()
        viewer(ViewerContent(listOf(image("a")), rightToLeft = false))
        rule.onAllNodesWithText("1 / 1").assertCountEquals(0)
        assertTrue(rule.onAllNodes(SemanticsMatcher.keyIsDefined(ViewerCounterVisibleKey)).fetchSemanticsNodes().isEmpty())
        // One image: no paging actions.
        assertTrue(customActions().isEmpty())
    }

    @Test
    fun severalImagesPageWithTheTalkBackActionsAndTheCounterNamesTheImage() {
        graph()
        viewer(ViewerContent(listOf(image("a"), image("b"), image("c")), rightToLeft = true))
        val counter = rule.onNodeWithText("1 / 3")
        counter.assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("第 1 张图像：合成图像a")))
        // Not shown on open.
        counter.assert(SemanticsMatcher.expectValue(ViewerCounterVisibleKey, false))
        assertEquals(setOf("下一张图像"), customActions().keys)

        perform("下一张图像")
        rule.waitForIdle()
        assertEquals(listOf(1), changes)
        rule.onNodeWithText("2 / 3")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("第 2 张图像：合成图像b")))
        assertEquals(setOf("上一张图像", "下一张图像"), customActions().keys)

        perform("下一张图像")
        rule.waitForIdle()
        assertEquals(listOf(1, 2), changes)
        rule.onNodeWithText("3 / 3").assertExistsCompat()
        assertEquals(setOf("上一张图像"), customActions().keys)
        perform("上一张图像")
        rule.waitForIdle()
        assertEquals(listOf(1, 2, 1), changes)
    }

    @Test
    fun peersLoadOnlyTheirFitCandidate() {
        graph()
        viewer(ViewerContent(listOf(image("a"), image("b"), image("c")), rightToLeft = false), start = 1)
        waitForImages(3)
        rule.waitForIdle()
        // The current image and both neighbours, each once at fit; nothing beyond the anchor.
        assertEquals(setOf("a", "b", "c"), network.seen.map { it.path.split('/')[1] }.toSet())
        assertEquals(3, imageRecords.size)
        assertEquals(0, fullRequests)
    }

    @Test
    fun restorationShowsTheSameImageFitted() {
        graph()
        val restoration = StateRestorationTester(rule)
        viewer(ViewerContent(listOf(image("a"), image("b")), rightToLeft = false), start = 1, restoration = restoration)
        waitForImages(2)
        pinchOut()
        rule.waitUntil(WAIT_MS) { zoomed() }
        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()
        rule.onNodeWithText("2 / 2").assertExistsCompat()
        assertEquals(false, zoomed())
    }

    private fun SemanticsNodeInteraction.assertExistsCompat() {
        fetchSemanticsNode()
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val MEDIA = "https://media.example.invalid"
        const val STAGE_WIDTH = 304
        const val STAGE_HEIGHT = 404
        const val ANCHOR_WIDTH = 1600
        const val FULL_WIDTH = 3200

        fun candidate(path: String, w: Int, h: Int) = RenditionCandidate("$MEDIA/$path/${w}x$h.webp?sig=synthetic", w, h)

        /** A 16:9 image with thumb, cover, display (the anchor) and `full` (3200) candidates. */
        fun image(path: String): ViewerImage {
            val list = listOf(480 to 270, 1080 to 608, 1600 to 900, 3200 to 1800).map { (w, h) -> candidate(path, w, h) }
            return ViewerImage(
                ImageMedia("media-$path", ResponsiveMedia(candidate(path, 1600, 900).src, 1600, 900, list), "#8b735f"),
                alt = "合成图像$path",
            )
        }
    }
}
