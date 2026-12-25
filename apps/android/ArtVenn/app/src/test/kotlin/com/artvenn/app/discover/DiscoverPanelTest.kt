package com.artvenn.app.discover

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.decode.BitmapFactoryDecoder
import com.artvenn.app.catalog.CATALOG_GRID_TAG
import com.artvenn.app.discussion.COLOPHON_HEAD_KEY
import com.artvenn.app.discussion.COLOPHON_TAG
import com.artvenn.app.discussion.FakeDiscussionSources
import com.artvenn.app.discussion.LocalDiscussionSources
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.FakeNetwork
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.ImagePipeline
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.app.media.POST_GALLERY_TAG
import com.artvenn.app.media.postStripImageKey
import com.artvenn.app.shell.Destination
import com.artvenn.app.shell.ShellLayer
import com.artvenn.app.shell.ShellReducer
import com.artvenn.app.shell.ShellScreen
import com.artvenn.app.shell.ShellState
import com.artvenn.app.shell.ViewerOwner
import com.artvenn.app.waitWithMainLooper
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.CardGalleryItem
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.InterestDimension
import com.artvenn.model.RankingVersion
import com.artvenn.reading.DevicePreferences
import com.artvenn.reading.DiscoverCursor
import com.artvenn.reading.DiscoverEntry
import com.artvenn.reading.DiscoverFailure
import com.artvenn.reading.DiscoverFeedState
import com.artvenn.reading.DiscoverListStart
import com.artvenn.reading.DiscoverPreferences
import com.artvenn.reading.DiscoverQueueSession
import com.artvenn.reading.DiscoverSnapshot
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.InterestCardRules
import com.artvenn.reading.InterestChoices
import com.artvenn.reading.InterestDraft
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import java.time.Year
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The 发现 panel's semantics tree and state (M09, M11, M12, M14 to M16, M26 entry). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiscoverPanelTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val padding = PaddingValues(start = 8.dp, top = 12.dp, end = 8.dp, bottom = 96.dp)

    private fun themed(content: @Composable () -> Unit) {
        rule.setContent { ArtVennTheme(ArtVennAppearance.LIGHT) { content() } }
    }

    // Through the shell, on fake sources.

    private var shell by mutableStateOf(ShellState())

    private fun shellWith(sources: FakeDiscoverSources, imagePipeline: Lazy<ImagePipeline>? = null) {
        themed {
            CompositionLocalProvider(LocalDiscoverSources provides lazyOf(sources), LocalImagePipeline provides imagePipeline) {
                ShellScreen(state = shell, onAction = { shell = ShellReducer.reduce(shell, it) })
            }
        }
        rule.waitForIdle()
    }

    /** A new queue holding [items] and nothing more: a continuation returns no rows. */
    private fun scripted(vararg items: com.artvenn.model.ContentCard) = FakeDiscoverSources().apply {
        serve = { request ->
            val creating = request.queue == null
            val page = if (creating) items.toList() else emptyList()
            DiscoverQueuePage(page, page.indices.map { it + 1L }, false, QUEUE_ONE, RankingVersion.OPEN, SYNTHETIC_RESUME_ONE.takeIf { creating })
        }
    }

    @Test
    fun aRejectedFirstPhotoDoesNotIssueAnotherGetWhenTheSlotAttaches() {
        val path = "/v1/${"d".repeat(32)}/${"e".repeat(32)}/base/display.r1.webp"
        val mediaOrigin = "https://media.example.invalid"
        val item = CardGalleryItem("failed-lead", "$mediaOrigin$path", width = 900, height = 1200)
        val post = workItem("first-read").copy(media = null, gallery = listOf(item))
        val response = CountDownLatch(1)
        val network = FakeNetwork().apply {
            failing += path
            holding[path] = response
        }
        val graph = AppGraph(
            ApplicationProvider.getApplicationContext<android.app.Application>(),
            NetworkConfig(backendOrigin = "https://backend.example.invalid", allowCleartext = false, interceptors = listOf(network)),
            imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
        )
        try {
            shellWith(scripted(post), graph.imagePipelineHandle)
            rule.waitWithMainLooper { network.imageRequests.any { it.path == path } }
            rule.waitForIdle()
            response.countDown()
            rule.waitWithMainLooper {
                rule.onAllNodesWithContentDescription("图像无法加载", substring = true, useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty()
            }
            rule.waitForIdle()
            assertEquals(1, network.imageRequests.count { it.path == path })
        } finally {
            response.countDown()
        }
    }

    @Test
    fun adjacentSlideUsesTheCoverStageAndItsOwnCrop() {
        val first = CardGalleryItem("wide", "https://media.example.invalid/first", width = 1600, height = 800)
        val second = CardGalleryItem("tall", "https://media.example.invalid/second", width = 800, height = 1600)
        val card = workItem("mixed").copy(media = null, gallery = listOf(first, second))
        val cover = checkNotNull(discoverPostTarget(card, 1080))
        val slide = checkNotNull(discoverPostTarget(card, 1080, page = 1))
        assertEquals("tall", slide.media.id)
        assertEquals(1080, slide.frame.height)
        assertEquals(cover.frame.height, slide.frame.height)
        assertTrue(cover.frame.framing != slide.frame.framing)
        assertTrue(slide.frame.discoverPost)
        assertEquals(null, discoverPostTarget(card.copy(gallery = listOf(first)), 1080, page = 1))
    }

    @Test
    @Config(qualifiers = "w360dp-h540dp")
    fun restoredHomeInterleavesThreeSlidesAndTwoCoversBeforeTheAdjacentSecondSlide() {
        val mediaOrigin = "https://media.example.invalid"
        val paths = (1..9).map { "/v1/${"a".repeat(32)}/${it.toString().repeat(32)}/base/display.r1.webp" }
        val images = paths.mapIndexed { index, path ->
            CardGalleryItem("restored-image-$index", "$mediaOrigin$path", width = 720, height = 960)
        }
        val posts = listOf(
            workItem("restored-first").copy(media = null, gallery = images.take(5)),
            workItem("restored-next").copy(media = null, gallery = listOf(images[5], images[8])),
            workItem("restored-third").copy(media = null, gallery = listOf(images[6])),
            workItem("restored-fourth").copy(media = null, gallery = listOf(images[7])),
        )
        val refresh = CompletableDeferred<Unit>()
        val sources = scripted(*posts.toTypedArray()).apply {
            runBlocking { DiscoverQueueSession(store, queue).load(null, null, false, DiscoverPreferences.DEFAULT) }
            requests.clear()
            snapshot = DiscoverSnapshot(QUEUE_ONE, posts.mapIndexed { index, post ->
                DiscoverEntry(post, index + 1L, RankingVersion.OPEN)
            })
            gate = { refresh.await() }
        }
        val firstImage = CountDownLatch(1)
        val network = FakeNetwork().apply { holding[paths.first()] = firstImage }
        val graph = AppGraph(
            ApplicationProvider.getApplicationContext<android.app.Application>(),
            NetworkConfig(backendOrigin = "https://backend.example.invalid", allowCleartext = false, interceptors = listOf(network)),
            imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
        )
        val pipeline = graph.imagePipeline
        val expected = listOf(0, 1, 5, 2, 6, 3, 8)
        val cacheKeys = expected.map { index -> checkNotNull(pipeline.inlineSource(ImageMedia.of(images[index]), 720.0)).cacheIdentity }
        try {
            shellWith(sources, graph.imagePipelineHandle)
            rule.waitWithMainLooper { sources.requests.isNotEmpty() && network.imageRequests.isNotEmpty() }
            rule.waitForIdle()
            assertEquals(QUEUE_ONE, sources.requests.single().queue)
            assertEquals(paths.take(1), network.imageRequests.map { it.path })

            firstImage.countDown()
            rule.waitWithMainLooper {
                val decoded = pipeline.imageLoader.memoryCache?.keys.orEmpty().map { it.key }
                decoded.containsAll(cacheKeys)
            }
            assertEquals(expected.map { paths[it] }, network.imageRequests.map { it.path })
            assertTrue(!refresh.isCompleted)
        } finally {
            firstImage.countDown()
            refresh.complete(Unit)
        }
    }

    @Test
    fun aCatalogPostTitleOpensDetailAndAWorkTitleItsWorkDetail() {
        val work = "work-" + "1".repeat(32)
        val sources = scripted(catalogItem("stele-1", "合成碑刻一"), workItem(work, "合成作品一"))
        shellWith(sources)
        assertEquals(null, sources.requests.first().queue)
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).performScrollToKey("card:work:$work")
        rule.onNodeWithContentDescription("打开合成作品一").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.WorkDetail(work)), shell.layers)
        pressBack()
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).performScrollToKey("card:catalog:stele-1")
        rule.onNodeWithContentDescription("打开合成碑刻一").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail("stele-1")), shell.layers)
    }

    @Test
    fun theCatalogTrailingActionOpensDetail() {
        shellWith(scripted(catalogItem("stele-1", "合成碑刻一")))
        rule.onNodeWithContentDescription("查看详情").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail("stele-1")), shell.layers)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun theLastImageAndTheColophonHeadingAreAdjacentInOneStrip() {
        val sources = FakeDiscussionSources()
        val id = "work-" + "3".repeat(32)
        val work = workItem(id, "合成题跋作品", images = 4)
        themed {
            CompositionLocalProvider(LocalDiscussionSources provides lazyOf(sources)) {
                DiscoverPost(work, onOpenContent = {}, onOpenProfile = {}, onOpenViewer = { _, _ -> })
            }
        }
        val gallery = rule.onNodeWithTag(POST_GALLERY_TAG)
        val index = gallery.fetchSemanticsNode().config[SemanticsProperties.IndexForKey]
        assertEquals(3, index(postStripImageKey("media-$id-3")))
        assertEquals(4, index(COLOPHON_HEAD_KEY))
        fun checkColophon() {
            rule.waitUntil(5_000) {
                rule.onAllNodesWithContentDescription("登录后题跋").fetchSemanticsNodes().isNotEmpty() &&
                    rule.onAllNodesWithContentDescription("3 则题跋").fetchSemanticsNodes().isNotEmpty()
            }
        }

        // The comment action opens the continuous strip at the colophon heading.
        rule.onNodeWithContentDescription("评论").performClick()
        checkColophon()
        rule.onNodeWithContentDescription("查看题跋")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
        rule.onNodeWithContentDescription("第 1 张图像：合成题跋作品").performClick()
        rule.waitUntil(5_000) { rule.onAllNodes(hasTestTag(COLOPHON_TAG)).fetchSemanticsNodes().isEmpty() }

        // A swipe across the last image's left edge reaches the same colophon region.
        rule.onNodeWithContentDescription("第 4 张图像：合成题跋作品").performClick()
        rule.waitForIdle()
        gallery.performTouchInput {
            swipeRight(startX = width * 0.1f, endX = width * 0.85f, durationMillis = 140)
        }
        checkColophon()
        rule.runOnIdle { assertEquals(listOf(1L to null), sources.reads) }
    }

    @Test
    fun anImageTapOpensTheFeedViewerOnThatImage() {
        val work = workItem("work-1", "合成作品一", images = 3)
        shellWith(scripted(work))
        // Three images: the dots show, one per image.
        rule.onNodeWithContentDescription("选择图像").assertExists()
        assertEquals(3, rule.onAllNodesWithContentDescription("张图像：合成作品一", substring = true).fetchSemanticsNodes().size)
        // The second dot moves the strip to the second image; a tap opens the Viewer on it.
        rule.onNodeWithContentDescription("第 2 张图像：合成作品一").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("查看图像：合成作品一").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        val target = ContentTarget(ContentTargetType.WORK, "work-1")
        assertEquals(listOf<ShellLayer>(ShellLayer.Viewer(ViewerOwner.FeedPost(target), "media-work-1-1")), shell.layers)
    }

    private fun viewerActions(): Map<String, () -> Boolean> {
        val node = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)).fetchSemanticsNode()
        return node.config[SemanticsActions.CustomActions].associate { it.label to it.action }
    }

    private fun viewerAction(label: String) {
        val action = viewerActions().getValue(label)
        rule.runOnUiThread { action() }
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    @Test
    fun theFeedViewerPagesThePostGalleryAndBackReturnsToTheSameImageOfThePost() {
        val work = workItem("work-1", "合成作品一", images = 3)
        shellWith(scripted(work, workItem("work-2", "合成作品二", images = 2)))
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).performScrollToKey("card:work:work-1")
        rule.onNodeWithContentDescription("查看图像：合成作品一").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        val target = ContentTarget(ContentTargetType.WORK, "work-1")
        val viewer = { id: String -> ShellLayer.Viewer(ViewerOwner.FeedPost(target), id) }
        assertEquals(listOf<ShellLayer>(viewer("media-work-1-0")), shell.layers)
        // Only that post's gallery, with its label.
        rule.onNodeWithText("1 / 3").assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("第 1 张图像：合成作品一")))
        assertEquals(setOf("下一张图像"), viewerActions().keys)
        viewerAction("下一张图像")
        viewerAction("下一张图像")
        assertEquals(listOf<ShellLayer>(viewer("media-work-1-2")), shell.layers)
        assertEquals(setOf("上一张图像"), viewerActions().keys)
        viewerAction("上一张图像")

        pressBack()
        assertEquals(emptyList<ShellLayer>(), shell.layers)
        rule.onNodeWithContentDescription("第 2 张图像：合成作品一")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    @Test
    fun theDotsKeepTheirWebSizeWithFortyEightDpTouchTargets() {
        shellWith(scripted(workItem("work-1", "合成作品一", images = 3)))
        for (index in 1..3) {
            rule.onNodeWithContentDescription("第 $index 张图像：合成作品一")
                .assertTouchWidthIsEqualTo(48.dp)
                .assertTouchHeightIsEqualTo(48.dp)
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
        // The visible dots keep the Web's 22 dp pitch: neighbouring targets overlap, and a tap
        // selects the nearest dot.
        val first = rule.onNodeWithContentDescription("第 1 张图像：合成作品一").getUnclippedBoundsInRoot()
        val second = rule.onNodeWithContentDescription("第 2 张图像：合成作品一").getUnclippedBoundsInRoot()
        assertEquals(22f, kotlin.math.abs(first.left.value - second.left.value), 0.5f)
        rule.onNodeWithContentDescription("第 3 张图像：合成作品一").performClick()
        rule.waitForIdle()
        rule.onNodeWithContentDescription("第 3 张图像：合成作品一").assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, true))
    }

    @Test
    fun aSingleImageHasNoDotsAndOpensTheViewerOnTap() {
        shellWith(scripted(catalogItem("stele-1", "合成碑刻一")))
        rule.onNodeWithContentDescription("选择图像").assertDoesNotExist()
        // The province badge sits on a Catalog stage.
        rule.onNodeWithText("山东").assertExists()
        rule.onNodeWithContentDescription("查看图像：合成碑刻一").performClick()
        rule.waitForIdle()
        val target = ContentTarget(ContentTargetType.CATALOG, "stele-1")
        assertEquals(listOf<ShellLayer>(ShellLayer.Viewer(ViewerOwner.FeedPost(target), "media-stele-1")), shell.layers)
    }

    @Test
    fun atTheLastPageOfDiscoverANewQueueAppendsBelowTheReader() {
        val sources = FakeDiscoverSources(total = 12)
        shellWith(sources)
        val list = rule.onNodeWithTag(DISCOVER_POSTS_TAG)
        list.performScrollToKey("card:work:w10")
        rule.waitForIdle()
        assertEquals(2, sources.generation)
        rule.onNodeWithText("作品 10").assertIsDisplayed()
        list.performScrollToKey("card:1:work:w1")
        rule.onNodeWithText("作品 1").assertIsDisplayed()
        assertEquals(2, sources.generation)
        rule.onNodeWithText("再看一轮").assertDoesNotExist()
        rule.onNodeWithText("加载更多").assertDoesNotExist()
    }

    @Test
    fun theDoubleColumnGridAlsoContinuesWithoutAFooterButton() {
        val sources = FakeDiscoverSources(total = 12, initial = DevicePreferences(feedLayout = FeedLayout.DOUBLE))
        shellWith(sources)
        val grid = rule.onNodeWithTag(CATALOG_GRID_TAG)
        grid.performScrollToKey("card:work:w10")
        rule.waitForIdle()
        assertEquals(2, sources.generation)
        grid.performScrollToKey("card:1:work:w2")
        rule.onNodeWithText("加载更多").assertDoesNotExist()
        rule.onNodeWithText("已看完全部内容").assertDoesNotExist()
        assertEquals(2, sources.generation)
    }

    @Test
    fun tappingHomeReturnsToTheTopThenRefreshesOnlyTheVisibleFeed() {
        val sources = FakeDiscoverSources(total = 24)
        shellWith(sources)
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).performScrollToKey("card:work:w5")
        rule.onNodeWithText("首页").performClick()
        rule.onNodeWithText("作品 1").assertIsDisplayed()
        assertEquals(1, sources.generation)
        rule.onNodeWithText("首页").performClick()
        rule.onNodeWithText("作品 5").assertIsDisplayed()
        assertEquals(2, sources.generation)
        rule.onNodeWithText("时间轴").performClick()
        rule.onNodeWithText("首页").performClick()
        rule.onNodeWithText("发现").performClick()
        rule.waitForIdle()
        assertEquals(2, sources.generation)
    }

    @Test
    fun doubleLayoutPullAndHomeTapBothChangeTheLeadingCard() {
        val sources = FakeDiscoverSources(total = 24, initial = DevicePreferences(feedLayout = FeedLayout.DOUBLE))
        shellWith(sources)
        val grid = rule.onNodeWithTag(CATALOG_GRID_TAG)
        grid.performScrollToKey("card:work:w6")
        rule.onNodeWithText("首页").performClick()
        rule.onNodeWithContentDescription("打开作品 1").assertIsDisplayed()
        assertEquals(1, sources.generation)
        grid.performTouchInput { swipeDown(startY = height * .10f, endY = height * .91f) }
        rule.onNodeWithContentDescription("打开作品 5").assertIsDisplayed()
        rule.onNodeWithText("首页").performClick()
        rule.onNodeWithContentDescription("打开作品 9").assertIsDisplayed()
        assertEquals(3, sources.generation)
    }

    @Test
    fun aPullAtTheTopReplacesTheListAndDoesNotReuseThePreviousQueue() {
        val sources = FakeDiscoverSources(total = 24)
        shellWith(sources)
        sources.card = { workItem("fresh$it", "更新 $it") }
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).performTouchInput {
            swipeDown(startY = height * .10f, endY = height * .91f)
        }
        rule.waitForIdle()
        assertEquals(2, sources.requests.size)
        assertEquals(null, sources.requests.last().queue)
        assertEquals(0L, sources.requests.last().after)
        rule.onNodeWithText("更新 1").assertIsDisplayed()
        rule.onNodeWithText("作品 1").assertDoesNotExist()
    }

    @Test
    fun aRefusalDuringTheSessionShowsItsLineAndRestartsOnTap() {
        val sources = FakeDiscoverSources()
        shellWith(sources)
        // The first answer shows from its top; nothing loads before the reader nears the end.
        rule.onNodeWithText("作品 1").assertIsDisplayed()
        assertEquals(1, sources.requests.size)
        sources.failures += ReadingRequestException(409)
        // Near the end the next page loads by itself; the Backend refuses the queue.
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).performScrollToKey("footer")
        rule.waitForIdle()
        assertEquals(2, sources.requests.size)
        rule.onNodeWithText("状态已变化，请检查后重试").assertExists()
        rule.onNodeWithText("重新加载内容（顺序将更新）").assertIsDisplayed().performClick()
        rule.waitForIdle()
        assertEquals(Destination.HOME, shell.destination)
        // A new queue: no queue and no resume value in the request.
        assertEquals(null, sources.requests[2].queue)
        assertEquals(null, sources.requests[2].token)
        assertEquals(0L, sources.requests[2].after)
        assertEquals(2, sources.generation)
        rule.onNodeWithText("状态已变化，请检查后重试").assertDoesNotExist()
    }

    @Test
    fun theLayoutSettingSwitchesPostsAndCardsAtOnce() {
        val work = "work-" + "1".repeat(32)
        val sources = scripted(catalogItem("stele-1", "合成碑刻一"), workItem(work, "合成作品一"))
        shellWith(sources)
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).assertExists()
        rule.onNodeWithTag(CATALOG_GRID_TAG).assertDoesNotExist()
        rule.runOnUiThread { sources.preferenceFlow.value = DevicePreferences(feedLayout = FeedLayout.DOUBLE) }
        rule.waitForIdle()
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).assertDoesNotExist()
        rule.onNodeWithTag(CATALOG_GRID_TAG).assertExists()
        // The two-column Catalog card opens Detail, the work card its work Detail.
        // At this test viewport height the dock covers the lower part of the work card.
        rule.onNodeWithContentDescription("打开合成作品一").performTouchInput {
            click(Offset(width / 2f, height / 4f))
        }
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.WorkDetail(work)), shell.layers)
        pressBack()
        rule.onNodeWithContentDescription("打开合成碑刻一").performClick()
        rule.waitForIdle()
        assertEquals(listOf<ShellLayer>(ShellLayer.Detail("stele-1")), shell.layers)
        // The switch reloads nothing: one first page, one queue.
        assertEquals(1, sources.requests.count { it.queue == null })
        rule.runOnUiThread {
            shell = ShellState()
            sources.preferenceFlow.value = DevicePreferences(feedLayout = FeedLayout.SINGLE)
        }
        rule.waitForIdle()
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).assertExists()
    }

    // The stateless content.

    private var content by mutableStateOf(DiscoverUiState(restored = true))
    private var policy by mutableStateOf<String?>(null)
    private val calls = mutableListOf<String>()
    private val opened = mutableListOf<String>()

    private val intents = object : DiscoverIntents {
        override fun loadMore() {
            calls += "loadMore"
        }

        override fun retry() {
            calls += "retry"
        }

        override fun refresh() {
            calls += "refresh"
        }

        override fun toggleInterest(dimension: InterestDimension, value: String) {
            calls += "toggle:$value"
        }

        override fun completeInterests() {
            calls += "complete"
        }

        override fun skipInterests() {
            calls += "skip"
        }
    }

    private val openedUris = mutableListOf<String>()

    private fun showContent(onReport: ((String) -> Unit)? = null) {
        themed {
            CompositionLocalProvider(
                LocalUriHandler provides object : UriHandler {
                    override fun openUri(uri: String) {
                        openedUris += uri
                    }
                },
            ) {
                DiscoverContent(
                    state = content,
                    active = onReport != null,
                    onReportLiveWork = onReport,
                    contentPadding = padding,
                    policyUrl = policy,
                    intents = intents,
                    onOpenDetail = { opened += it },
                    onOpenViewer = { _, _ -> },
                    onOpenWorkDetail = { opened += "work:$it" },
                )
            }
        }
    }

    private fun feed(vararg cards: com.artvenn.model.ContentCard, hasMore: Boolean = false, failure: ReadingFailure? = null, ended: Boolean = false) =
        DiscoverFeedState(
            entries = cards.mapIndexed { index, card -> DiscoverEntry(card, index + 1L, RankingVersion.OPEN) },
            cursor = DiscoverCursor(QUEUE_ONE, cards.size.toLong(), hasMore),
            start = DiscoverListStart(QUEUE_ONE, 0, emptyList()),
            failure = failure?.let(::DiscoverFailure),
            ended = ended,
        )

    private fun toFooter() {
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).performScrollToKey("footer")
        rule.waitForIdle()
    }

    @Test
    fun theStatesUseTheWebCopy() {
        // Before the stored cards are restored the panel is blank; with nothing stored and the
        // first answer due, the loading line shows.
        content = DiscoverUiState(restored = false)
        showContent()
        rule.onNodeWithText("正在加载…").assertDoesNotExist()
        content = DiscoverUiState(restored = true)
        rule.waitForIdle()
        rule.onNodeWithText("正在加载…").assertExists()

        content = DiscoverUiState(feed = feed(), restored = true)
        rule.waitForIdle()
        rule.onNodeWithText("没有符合条件的内容").assertExists()
        rule.onNodeWithText("再看一轮").assertDoesNotExist()

        content = DiscoverUiState(feed = feed(workItem("a")).copy(loading = true), restored = true)
        rule.waitForIdle()
        toFooter()
        rule.onNodeWithText("正在加载…").assertDoesNotExist()

        content = DiscoverUiState(feed = feed(workItem("a"), failure = ReadingFailure.NETWORK), restored = true)
        rule.waitForIdle()
        toFooter()
        rule.onNodeWithText("暂时无法完成，请重试").assertExists()
        rule.onNodeWithText("重试").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf("retry"), calls)

        content = DiscoverUiState(feed = feed(workItem("a"), failure = ReadingFailure.CONFLICT), restored = true)
        rule.waitForIdle()
        toFooter()
        rule.onNodeWithText("状态已变化，请检查后重试").assertExists()
        rule.onNodeWithText("重新加载内容（顺序将更新）").assertExists()

        content = DiscoverUiState(feed = feed(workItem("a"), ended = true), restored = true)
        rule.waitForIdle()
        toFooter()
        rule.onNodeWithText("已看完全部内容").assertDoesNotExist()
        rule.onNodeWithText("再看一轮").assertDoesNotExist()
        assertEquals(listOf("retry"), calls)

        content = DiscoverUiState(feed = feed(workItem("a"), hasMore = true), restored = true)
        rule.waitForIdle()
        toFooter()
        rule.onNodeWithText("加载更多").assertDoesNotExist()
        assertEquals(listOf("retry"), calls)
    }

    @Test
    fun aPostShowsItsDayWithTheYearOnlyOutsideTheCurrentYear() {
        val year = Year.now().value
        content = DiscoverUiState(
            feed = feed(
                workItem("a", "合成甲", excerpt = "甲", images = 0, published = "$year-09-13T12:00:00Z"),
                workItem("b", "合成乙", excerpt = "乙", images = 0, published = "${year - 1}-09-13T12:00:00Z"),
            ),
            restored = true,
        )
        showContent()
        rule.onNodeWithText("9月13日").assertExists()
        rule.onNodeWithText("${year - 1}年9月13日").assertExists()
    }

    @Test
    fun onlySingleColumnLiveWorksOfferTheContextualReportMenu() {
        val work = "work-" + "a".repeat(32)
        val item = workItem(work, "合成实况", live = true)
        content = DiscoverUiState(feed = feed(item), restored = true)
        showContent { opened.add(it) }
        toFooter()
        rule.onNodeWithContentDescription("更多操作").performSemanticsAction(SemanticsActions.OnClick)
        rule.onNodeWithText("举报").performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf(work), opened)
        content = content.copy(feed = feed(item.copy(live = false)))
        rule.onNodeWithContentDescription("更多操作").assertDoesNotExist()
        content = content.copy(feed = feed(catalogItem("test").copy(live = true)))
        rule.onNodeWithContentDescription("更多操作").assertDoesNotExist()
        content = content.copy(feed = feed(item), layout = FeedLayout.DOUBLE)
        rule.onNodeWithContentDescription("更多操作").assertDoesNotExist()
    }

    @Test
    fun aLivePostShowsTheBadgeOnItsFirstImageAndATextOnlyWorkHasNoStage() {
        content = DiscoverUiState(
            feed = feed(workItem("a", "合成实况", live = true), workItem("b", "合成文字", excerpt = "只有文字", images = 0)),
            restored = true,
        )
        showContent()
        rule.onNodeWithContentDescription("实况照片").assertExists()
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).performScrollToKey("card:work:b")
        rule.onNodeWithText("只有文字").assertExists()
        rule.onNodeWithContentDescription("暂无公开图像：合成文字").assertDoesNotExist()
        rule.onNodeWithContentDescription("查看图像：合成文字").assertDoesNotExist()
    }

    @Test
    fun theInterestCardOffersItsChoicesAndThePolicyLink() {
        val items = (1..7).map { workItem("w$it") }.toTypedArray()
        val card = InterestCardState(InterestCardRules.groups(FOUR_OPTIONS), InterestDraft(InterestChoices.EMPTY))
        content = DiscoverUiState(feed = feed(*items), interestCard = card, restored = true)
        policy = "http://127.0.0.1:3000/policies/privacy"
        showContent()
        rule.onNodeWithTag(DISCOVER_POSTS_TAG).performScrollToKey("card:interest-card")
        rule.onNodeWithContentDescription("兴趣方向").assertExists()
        rule.onNodeWithText("想多看些什么？").assertExists()
        rule.onNodeWithText("选几个感兴趣的方向，发现页会多安排这类内容，可在设置里修改或关闭。").assertExists()
        rule.onNodeWithText("类别").assertExists()
        rule.onNodeWithText("书体").assertExists()
        rule.onNodeWithText("时代").assertExists()
        val group = SemanticsMatcher.keyIsDefined(SemanticsProperties.HorizontalScrollAxisRange)
        val cardAncestor = hasAnyAncestor(androidx.compose.ui.test.hasContentDescription("兴趣方向"))
        rule.onAllNodes(group and cardAncestor).assertCountEquals(3)
        rule.onNodeWithText("最多可选 12 项").assertExists()
        rule.onNodeWithText("完成").assertIsNotEnabled()
        rule.onNodeWithText("唐").assertIsOff()
        rule.onNodeWithText("唐").performClick()
        assertEquals(listOf("toggle:唐"), calls)

        content = content.copy(interestCard = card.copy(draft = InterestDraft(InterestChoices(era = listOf("唐")))))
        rule.waitForIdle()
        rule.onNodeWithText("已选 1 项").assertExists()
        rule.onNodeWithText("唐").assertIsOn()
        rule.onNodeWithText("完成").assertIsEnabled().performClick()
        rule.onNodeWithText("跳过").performClick()
        assertEquals(listOf("toggle:唐", "complete", "skip"), calls)
        rule.onNodeWithText("隐私政策").performClick()
        assertEquals(listOf("http://127.0.0.1:3000/policies/privacy"), openedUris)

        // Without a Web origin the link is absent (D26).
        policy = null
        rule.waitForIdle()
        rule.onNodeWithText("隐私政策").assertDoesNotExist()
    }

    @Test
    fun theTwoColumnFormFeaturesTheFirstCardAcrossBothColumns() {
        content = DiscoverUiState(
            feed = feed(catalogItem("a", "合成甲"), catalogItem("b", "合成乙"), catalogItem("c", "合成丙")),
            layout = FeedLayout.DOUBLE,
            restored = true,
        )
        showContent()
        val first = rule.onNodeWithContentDescription("打开合成甲").getUnclippedBoundsInRoot()
        val second = rule.onNodeWithContentDescription("打开合成乙").getUnclippedBoundsInRoot()
        val third = rule.onNodeWithContentDescription("打开合成丙").getUnclippedBoundsInRoot()
        // The aligned-rows masonry of 发现 全部: the first card spans, the next two share a row.
        assertEquals(first.left, second.left)
        assertEquals(first.right, third.right)
        assertEquals(second.top, third.top)
        assertTrue(second.top >= first.bottom)
        assertTrue(third.left > second.right)
    }

    @Test
    fun theTwoColumnFormShowsTheLiveBadgeAndOpensCatalogAndWorkCards() {
        content = DiscoverUiState(
            feed = feed(catalogItem("c", "合成碑刻"), workItem("w", "合成实况", live = true)),
            layout = FeedLayout.DOUBLE,
            restored = true,
        )
        showContent()
        rule.onNodeWithTag(CATALOG_GRID_TAG).assertExists()
        rule.onNodeWithContentDescription("实况照片").assertExists()
        rule.onNodeWithContentDescription("打开合成碑刻").performClick()
        rule.onNodeWithContentDescription("打开合成实况").performClick()
        assertEquals(listOf("c", "work:w"), opened)
        assertTrue(calls.isEmpty())
    }
}
