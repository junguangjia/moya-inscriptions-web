package com.artvenn.app.media

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.decode.BitmapFactoryDecoder
import com.artvenn.app.authors.POST_AVATAR_TAG
import com.artvenn.app.authors.PostAuthorHeader
import com.artvenn.app.data.FakeCommunitySources
import com.artvenn.app.data.LocalPostReads
import com.artvenn.app.data.LocalWorkDetailSources
import com.artvenn.app.data.PostReads
import com.artvenn.app.data.profile
import com.artvenn.app.detail.FakeWorkDetailSources
import com.artvenn.app.detail.WORK_AUTHOR_TAG
import com.artvenn.app.detail.WORK_AUTHOR
import com.artvenn.app.detail.WORK_ID
import com.artvenn.app.detail.WorkAnswer
import com.artvenn.app.detail.WorkDetailScreen
import com.artvenn.app.detail.WorkDetailUiState
import com.artvenn.app.detail.detailWork
import com.artvenn.app.detail.workDetailViewerResolution
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.FakeNetwork
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.app.graph.RequestKind
import com.artvenn.app.graph.RequestRecord
import com.artvenn.app.messages.CommunityPersonAvatar
import com.artvenn.app.messages.InboxAvatarWarmup
import com.artvenn.app.messages.MessageActor
import com.artvenn.app.profile.ProfileHeader
import com.artvenn.app.profile.ProfileIntents
import com.artvenn.app.profile.ProfileScreen
import com.artvenn.app.profile.ProfileTab
import com.artvenn.app.profile.ProfileTabContent
import com.artvenn.app.viewer.ImageViewer
import com.artvenn.app.viewer.ViewerResolution
import com.artvenn.app.viewer.ViewerSession
import com.artvenn.app.viewer.ViewerZoomedKey
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.CardMedia
import com.artvenn.model.CardRendition
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DirectConversation
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectConversationParticipant
import com.artvenn.model.DirectConversationState
import com.artvenn.model.ProfileMedia
import com.artvenn.model.WorkMedia
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.ProfileListState
import com.artvenn.reading.ProfilePageSizes
import com.artvenn.reading.SlotDemand
import com.artvenn.reading.WorkDetailPresenter
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.ceil
import kotlin.math.min
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * P4 for the A2a image surfaces (r6 criterion 4 and slice 10, record section 7 P4, N07), through
 * the real image pipeline on a counting fake network at xxhdpi (density 3, so physical pixels
 * differ from dp): each visible slot requests exactly one rendition, the smallest listed one that
 * covers the slot in physical pixels (record section 6), nothing again on a warm revisit, and no
 * detail rendition is prefetched. `full` (a candidate beyond the anchor) only from Viewer zoom.
 *
 * - The profile 书法模式 reading cards and the 正常模式 masonry grid ([ProfileTabContent]).
 * - The post header's 36 dp avatar ([PostAuthorHeader] through the production [PostReads]) and the
 *   work Detail's author row: the smallest profile rendition covering the measured circle (108 px
 *   here, 144 px at xxxhdpi, where `avatar-128` no longer covers it).
 * - The profile cover ([ProfileScreen]): the smallest rendition covering the measured cover box
 *   (the photo covers it, top-anchored), else the widest, requested once; a short wide box takes
 *   the smaller rendition.
 * - The work Detail's stage (书法模式) and Carousel (正常模式): only the current image, at the
 *   smallest rendition covering its slot; the other pages are not requested.
 * - The work Viewer: each composed page at the smallest candidate covering its contain-fit width,
 *   never `full` until a zoom needs it.
 *
 * Expected picks are computed here from the measured boxes and the fixture ladders, not through
 * the production picker.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "xxhdpi")
class CommunityImageRequestCountTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val records = CopyOnWriteArrayList<RequestRecord>()
    private val network = FakeNetwork()
    private lateinit var graph: AppGraph
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var visible by mutableStateOf(true)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        File(context.cacheDir, "images").deleteRecursively()
        graph = AppGraph(
            context,
            NetworkConfig(backendOrigin = BACKEND, allowCleartext = false, observer = records::add, interceptors = listOf(network)),
            imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
        )
    }

    @After
    fun stop() {
        scope.cancel()
    }

    private fun show(body: @Composable () -> Unit) {
        rule.setContent {
            CompositionLocalProvider(LocalImagePipeline provides graph.imagePipelineHandle) {
                ArtVennTheme(ArtVennAppearance.LIGHT) {
                    if (visible) Box(Modifier.fillMaxSize()) { body() }
                }
            }
        }
    }

    // Waiting and counting.

    /** Waits for [condition], running the main Looper before each check (work posted to it is fed in). */
    private fun waitWithMainLooper(condition: () -> Boolean) {
        rule.waitUntil(WAIT_MS) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    /** Lets anything late arrive (it would fail the counts): idle rounds with the main Looper running. */
    private fun settle() {
        rule.waitForIdle()
        repeat(SETTLE_ROUNDS) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(SETTLE_STEP_MS)
        }
        rule.waitForIdle()
    }

    private fun awaitRequests(count: Int) {
        waitWithMainLooper { network.seen.size >= count }
        settle()
    }

    private val images: List<RequestRecord> get() = records.filter { it.kind == RequestKind.IMAGE }

    /** The rendition widths requested for the media under [path] (`$MEDIA/<path>/<w>x<h>.webp`). */
    private fun requestedWidths(path: String): List<Int> =
        network.seen.mapNotNull { seen -> RENDITION.find(seen.path)?.takeIf { it.groupValues[1] == path }?.groupValues?.get(2)?.toInt() }

    /** Hides the surface, runs [between], shows it again and lets every slot load. */
    private fun revisit(between: () -> Unit = {}) {
        visible = false
        rule.waitForIdle()
        between()
        visible = true
        rule.waitForIdle()
        settle()
    }

    /** Asserts the warm revisits (memory cache, then disk cache) request nothing. */
    private fun assertNothingOnWarmRevisits(afterRevisit: () -> Unit = {}) {
        val before = network.seen.size
        revisit()
        afterRevisit()
        assertEquals("memory cache: nothing requested again", before, network.seen.size)
        revisit { graph.imagePipeline.imageLoader.memoryCache!!.clear() }
        afterRevisit()
        assertEquals("disk cache: nothing requested again", before, network.seen.size)
    }

    /**
     * Asserts [requested] is the smallest of [listed] (the inline widths) at least [slotPx] wide:
     * it covers the slot and every smaller listed rendition does not.
     */
    private fun assertSmallestCovering(requested: Int, listed: List<Int>, slotPx: Double) {
        assertTrue("$requested covers the $slotPx px slot", requested >= slotPx)
        assertTrue("no smaller listed rendition covers $slotPx px", listed.filter { it < requested }.all { it < slotPx })
    }

    /**
     * Asserts [requested] is what the record's rule picks from [listed] for [slotPx]: the smallest
     * covering it, or the widest when none does.
     */
    private fun assertPicked(requested: Int, listed: List<Int>, slotPx: Double) {
        val covering = listed.filter { it >= slotPx }
        assertEquals("the pick for a $slotPx px slot among $listed", covering.minOrNull() ?: listed.max(), requested)
    }

    private fun width(node: SemanticsNode): Int = node.size.width

    private fun density(): Double = rule.density.density.toDouble()

    // The profile grids.

    private fun cards(count: Int): List<ContentCard> = (1..count).map { n ->
        ContentCard(
            target = ContentTarget(ContentTargetType.WORK, "work-" + n.toString().padStart(32, '0')),
            title = "合成作品$n",
            aliases = emptyList(),
            authorId = WORK_AUTHOR,
            firstPublishedAt = null,
            kind = null,
            media = portrait("card-$n"),
        )
    }

    private fun grid(layout: FeedLayout, items: List<ContentCard>) {
        val state = ProfileListState(ProfilePageSizes.CONTENT, items = items, page = 1, total = items.size.toLong())
        show {
            ProfileTabContent(
                label = "作品",
                state = state,
                layout = layout,
                gridState = rememberLazyStaggeredGridState(),
                active = false,
                windowHeight = WINDOW_HEIGHT.dp,
                contentPadding = PaddingValues(16.dp),
                onLoadMore = {},
                onRetry = {},
                onOpen = {},
            )
        }
    }

    private fun slots(): List<SemanticsNode> = rule.onAllNodes(SemanticsMatcher.keyIsDefined(ImageSlotStateKey)).fetchSemanticsNodes()

    private fun waitUntilSlotsShown() {
        waitWithMainLooper {
            val shown = slots()
            shown.isNotEmpty() && shown.all { it.config[ImageSlotStateKey] == ImageSlotState.SHOWN }
        }
        settle()
    }

    /**
     * Each visible card's slot requested one rendition: the smallest listed covering [demand]
     * derived from the measured card and image slot widths; nothing for a card not composed.
     */
    private fun assertOneCoveringRequestPerVisibleCard(demand: (cardWidthPx: Int, imageSlotWidthPx: Int) -> Double) {
        val shown = slots()
        assertTrue("some cards are on screen", shown.isNotEmpty())
        assertEquals("one request per visible slot, nothing else", shown.size, network.seen.size)
        assertEquals(shown.size, images.map { it.cacheIdentity }.toSet().size)
        for (slot in shown) {
            val label = slot.config[SemanticsProperties.ContentDescription].first()
            val n = label.removePrefix("合成作品")
            val cardWidth = width(rule.onNodeWithContentDescription("打开$label").fetchSemanticsNode())
            val requested = requestedWidths("card-$n")
            assertEquals("card $n: one rendition", 1, requested.size)
            assertSmallestCovering(requested.single(), PORTRAIT_INLINE, demand(cardWidth, width(slot)))
        }
        assertTrue("never a zoom level", images.none { it.rendition!!.beyondAnchor })
    }

    @Test
    @Config(qualifiers = "w336dp-h640dp-port-xxhdpi")
    fun profileReadingCardsRequestOneCoveringRenditionEachAndNothingOnAWarmRevisit() {
        grid(FeedLayout.SINGLE, cards(8))
        waitUntilSlotsShown()
        assertOneCoveringRequestPerVisibleCard { cardWidth, imageSlotWidth ->
            val thumbWidth = PORTRAIT_INLINE.first()
            assertTrue("the thumbnail covers the image beside the caption but cannot cover the entire card",
                imageSlotWidth in 1..thumbWidth && cardWidth > thumbWidth)
            imageSlotWidth.toDouble()
        }
        assertNothingOnWarmRevisits(::waitUntilSlotsShown)
    }

    @Test
    fun profileMasonryCardsRequestOneCoveringRenditionEachAndNothingOnAWarmRevisit() {
        grid(FeedLayout.DOUBLE, cards(8))
        waitUntilSlotsShown()
        // CardCoverBox: SlotDemand.feedCard of the slot width (a 2:3 cover is not widened).
        assertOneCoveringRequestPerVisibleCard { width, _ -> SlotDemand.feedCard(width.toDouble(), 1600, 2400) }
        assertNothingOnWarmRevisits(::waitUntilSlotsShown)
    }

    // The 36 dp avatars and the cover.

    private val avatar = ProfileMedia(
        AVATAR_ID,
        "/api/community/media/$AVATAR_ID",
        1024,
        1024,
        listOf(profileRendition(AVATAR_ID, "avatar-128", 128, 128), profileRendition(AVATAR_ID, "avatar-512", 512, 512)),
    )

    private val background = ProfileMedia(
        BACKGROUND_ID,
        "/api/community/media/$BACKGROUND_ID",
        2400,
        1800,
        listOf(profileRendition(BACKGROUND_ID, "background-960", 960, 720), profileRendition(BACKGROUND_ID, "background-1600", 1600, 1200)),
    )

    /** The widths of the requested renditions of the avatar (`…/avatar-<w>`). */
    private fun requestedAvatarWidths(): List<Int> =
        network.seen.mapNotNull { seen -> AVATAR_RENDITION.find(seen.path)?.groupValues?.get(1)?.toInt() }

    /** The measured width of the 36 dp avatar circle, in physical pixels. */
    private fun avatarCircleWidth(): Int = width(rule.onNodeWithTag(POST_AVATAR_TAG, useUnmergedTree = true).fetchSemanticsNode())

    private fun postHeader() {
        val community = FakeCommunitySources().apply { profiles[WORK_AUTHOR] = profile(WORK_AUTHOR, name = "合成作者", avatar = avatar) }
        val reads = PostReads(community, scope)
        show {
            CompositionLocalProvider(LocalPostReads provides lazyOf(reads)) {
                PostAuthorHeader(WORK_AUTHOR, onOpenProfile = {})
            }
        }
    }

    /** The post header requested one avatar rendition, the one covering the measured circle. */
    private fun assertOneCoveringAvatar(expectedPath: String) {
        val circle = avatarCircleWidth()
        assertEquals("36 dp in physical pixels", ceil(AVATAR_DP * density()).toInt(), circle)
        assertEquals(listOf(expectedPath), network.seen.map { it.path })
        assertPicked(requestedAvatarWidths().single(), AVATAR_WIDTHS, circle.toDouble())
        assertEquals(1, images.size)
    }

    @Test
    fun inboxWarmsTheSameReaderScopedAvatarUsedByTheFirstVisibleBinding() {
        val actor = MessageActor("user-" + "b".repeat(32), 1L)
        val community = FakeCommunitySources().apply { profiles[WORK_AUTHOR] = profile(WORK_AUTHOR, avatar = avatar) }
        val posts = lazyOf(PostReads(community, scope))
        val warmup = InboxAvatarWarmup(posts, graph::imagePipelineHandleFor)
        val entry = DirectConversation(
            "dm-" + "1".repeat(32), DirectConversationParticipant(WORK_AUTHOR, "合成读者", true),
            DirectConversationState.ACTIVE, true, null, null, 0, false, false, 0, "2026-12-01T00:00:00Z",
        )
        val task = checkNotNull(warmup.start(scope, actor, DirectConversationPage(listOf(entry), null)) { true })
        waitWithMainLooper { task.isCompleted }
        assertEquals(3.0, density(), 0.0)
        // The chat header requests the same rendition despite its smaller layout size.
        assertEquals(listOf("/v1/community/media/$AVATAR_ID/avatar-512"), network.seen.map { it.path })
        assertTrue(images.single().cacheIdentity.orEmpty().startsWith(actor.accountId + "|"))
        show {
            CompositionLocalProvider(
                LocalPostReads provides posts,
                LocalImagePipeline provides graph.imagePipelineHandleFor(actor.accountId),
            ) {
                CommunityPersonAvatar("合成读者", WORK_AUTHOR)
                CommunityPersonAvatar("合成读者", WORK_AUTHOR, compact = true, renditionSize = 48.dp)
            }
        }
        settle()
        assertEquals(listOf(WORK_AUTHOR), community.authorRequests)
        assertEquals(1, network.seen.size)
        assertTrue(network.seen.single().authorization == null)
    }

    @Test
    fun thePostHeaderAvatarRequestsOneCoveringRenditionAndNothingOnAWarmRevisit() {
        postHeader()
        awaitRequests(1)
        assertEquals("xxhdpi: physical pixels are three per dp", 3.0, density(), 0.0)
        // 128 px covers the 108 px circle.
        assertOneCoveringAvatar("/v1/community/media/$AVATAR_ID/avatar-128")
        assertNothingOnWarmRevisits()
    }

    @Test
    @Config(qualifiers = "xxxhdpi")
    fun thePostHeaderAvatarAtXxxhdpiRequestsTheRenditionThatCoversIt() {
        postHeader()
        awaitRequests(1)
        assertEquals("xxxhdpi: physical pixels are four per dp", 4.0, density(), 0.0)
        // 128 px no longer covers the 144 px circle; 512 does.
        assertOneCoveringAvatar("/v1/community/media/$AVATAR_ID/avatar-512")
        assertNothingOnWarmRevisits()
    }

    private fun profileWithCover() {
        show {
            ProfileScreen(
                header = ProfileHeader.Loaded(profile(WORK_AUTHOR, name = "合成作者").copy(background = background)),
                layout = FeedLayout.DEFAULT,
                lists = emptyMap(),
                active = true,
                intents = NoProfileIntents,
                onBack = {},
                onOpenContent = {},
                onOpenPeople = {},
            )
        }
    }

    /**
     * The cover requested one rendition (no avatar: the letter): the smallest covering the
     * measured cover box, which the 4:3 photo covers top-anchored, so it draws at the larger of
     * the box width and the box height times 4/3. Returns the requested width.
     */
    private fun assertOneCoveringCover(): Int {
        val box = rule.onNodeWithContentDescription("主页背景").fetchSemanticsNode().size
        val drawnWidth = ceil(maxOf(box.width.toDouble(), box.height * 4.0 / 3.0) - 1e-9)
        assertEquals("one request for the cover slot", 1, images.size)
        val requested = BACKGROUND_RENDITION.find(network.seen.single().path)!!.groupValues[1].toInt()
        assertPicked(requested, BACKGROUND_WIDTHS, drawnWidth)
        assertTrue(images.none { it.rendition!!.beyondAnchor })
        return requested
    }

    @Test
    fun theProfileCoverIsRequestedOnceAndNothingOnAWarmRevisit() {
        profileWithCover()
        awaitRequests(1)
        // A portrait phone: the window-tall cover crops the 4:3 photo wider than 1600 px, so no
        // rendition covers it and the widest is requested (960 x 720 would be upscaled about 2x).
        assertEquals(1600, assertOneCoveringCover())
        assertEquals(listOf("/v1/community/media/$BACKGROUND_ID/background-1600"), network.seen.map { it.path })
        assertNothingOnWarmRevisits()
    }

    @Test
    @Config(qualifiers = "w900dp-h400dp-land-mdpi")
    fun aShortWideProfileCoverRequestsTheSmallerCoveringRendition() {
        profileWithCover()
        awaitRequests(1)
        // A short wide box at density 1: 960 px covers it, so 1600 is not requested.
        assertEquals(960, assertOneCoveringCover())
        assertEquals(listOf("/v1/community/media/$BACKGROUND_ID/background-960"), network.seen.map { it.path })
        assertNothingOnWarmRevisits()
    }

    // The work Detail.

    private val workMediaList = (1..3).map { n -> landscapeWork("work-$n", n) }

    private fun workDetail(layout: FeedLayout) {
        val community = FakeCommunitySources().apply { profiles[WORK_AUTHOR] = profile(WORK_AUTHOR, name = "临帖人", avatar = avatar) }
        val reads = PostReads(community, scope)
        val state = WorkDetailUiState.Loaded(WorkDetailPresenter.present(detailWork(media = workMediaList)))
        show {
            CompositionLocalProvider(LocalPostReads provides lazyOf(reads)) {
                WorkDetailScreen(state, layout, null, onBack = {}, onOpenViewer = {}, onOpenProfile = {}, onRetry = {})
            }
        }
    }

    /**
     * The work Detail asked for the current image (smallest covering [slotPx]) and, when the author
     * row is on screen ([authorShown]), the author's avatar thumb; nothing else.
     */
    private fun assertCurrentImageAndAvatarOnly(slotPx: Double, authorShown: Boolean) {
        assertEquals("the author row on screen", authorShown, rule.onAllNodesWithTag(WORK_AUTHOR_TAG).fetchSemanticsNodes().isNotEmpty())
        val first = requestedWidths("work-1")
        assertEquals("the current image once", 1, first.size)
        assertSmallestCovering(first.single(), LANDSCAPE_INLINE, slotPx)
        // No detail prefetch: the other pages are not requested.
        assertEquals(emptyList<Int>(), requestedWidths("work-2"))
        assertEquals(emptyList<Int>(), requestedWidths("work-3"))
        val avatars = requestedAvatarWidths()
        if (authorShown) {
            // The author row's 36 dp avatar: the smallest rendition covering the measured circle.
            assertEquals(1, avatars.size)
            assertPicked(avatars.single(), AVATAR_WIDTHS, avatarCircleWidth().toDouble())
        } else {
            assertEquals("an author row off screen loads no avatar", 0, avatars.size)
        }
        assertEquals("the current image and a shown avatar only", if (authorShown) 2 else 1, network.seen.size)
        assertTrue("never a zoom level", images.none { it.rendition!!.beyondAnchor })
    }

    private fun currentImageButton(): SemanticsNode =
        rule.onAllNodesWithContentDescription("查看图像：春日临帖").fetchSemanticsNodes().single()

    @Test
    fun theWorkStageRequestsOnlyTheCurrentImageAtItsCoveringRenditionAndNothingOnAWarmRevisit() {
        workDetail(FeedLayout.SINGLE)
        awaitRequests(2)
        // The stage's demand is its full width (SlotDemand.postStage).
        assertCurrentImageAndAvatarOnly(SlotDemand.postStage(width(currentImageButton()).toDouble()), authorShown = true)
        assertNothingOnWarmRevisits()
    }

    @Test
    fun theWorkCarouselRequestsOnlyTheCurrentImageAtItsCoveringRenditionAndNothingOnAWarmRevisit() {
        workDetail(FeedLayout.DOUBLE)
        // The landscape page no longer reserves a portrait frame, so the author is visible.
        awaitRequests(2)
        val stage = currentImageButton().size
        assertEquals(stage.width * .75f, stage.height.toFloat(), 1f)
        assertCurrentImageAndAvatarOnly(stage.width.toDouble(), authorShown = true)
        assertNothingOnWarmRevisits()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xxhdpi")
    fun normalGalleryReusesTheNextPortraitAtItsOwnSize() = verifyMixedGallery(FeedLayout.DOUBLE)

    @Test
    @Config(qualifiers = "w360dp-h800dp-port-xxhdpi")
    fun calligraphyGalleryReusesTheNextPortraitAtItsOwnSize() = verifyMixedGallery(FeedLayout.SINGLE)

    private fun verifyMixedGallery(layout: FeedLayout) {
        val path = "/v1/${"a".repeat(32)}/${"b".repeat(32)}/base/"
        val base = "$MEDIA$path"
        val portrait = landscapeWork("work-2", 2).copy(
            src = "${base}display.r1.webp", width = 1365, height = 2048,
            renditions = listOf(
                CardRendition("${base}cover.r1.webp", 720, 1080, CatalogRenditionType.WEBP),
                CardRendition("${base}display.r1.webp", 1365, 2048, CatalogRenditionType.WEBP),
            ),
        )
        val work = detailWork(media = listOf(landscapeWork("work-1", 1), portrait))
        val state = WorkDetailUiState.Loaded(WorkDetailPresenter.present(work))
        show {
            WorkDetailScreen(state, layout, null, onBack = {}, onOpenViewer = {}, onOpenProfile = {}, onRetry = {})
        }
        fun requests() = network.seen.map { it.path }.filter { it.startsWith(path) }
        rule.waitForIdle()
        waitWithMainLooper { requests().isNotEmpty() }
        // The second page needs the display rendition. Fitting it to the landscape
        // first page would pick cover, then require a second transfer on arrival.
        assertEquals(listOf("${path}display.r1.webp"), requests())
        rule.onNodeWithContentDescription("第 2 张图像：春日临帖").performClick()
        rule.waitForIdle()
        val size = currentImageButton().size
        assertEquals(size.width * 1.5f, size.height.toFloat(), 2f)
        settle()
        assertEquals(listOf("${path}display.r1.webp"), requests())
    }

    // The work Viewer.

    private fun currentViewerPage() = rule.onNode(SemanticsMatcher.keyIsDefined(ViewerZoomedKey) and isCurrentPage())

    private fun isCurrentPage() = SemanticsMatcher("current page") { node ->
        // The current page is the only exposed one: its ancestors carry the paging actions.
        var parent = node.parent
        while (parent != null) {
            if (parent.config.getOrNull(SemanticsActions.CustomActions) != null) return@SemanticsMatcher true
            parent = parent.parent
        }
        node.config.getOrNull(SemanticsActions.CustomActions) != null
    }

    @Test
    fun theWorkViewerRequestsEachPageAtFitAndFullOnlyOnZoom() {
        val sources = FakeWorkDetailSources(knownWork = detailWork(media = workMediaList.take(2))).apply {
            answers += WorkAnswer.Value(detailWork(media = workMediaList.take(2)))
        }
        val session = ViewerSession()
        var index by mutableStateOf(0)
        show {
            CompositionLocalProvider(LocalWorkDetailSources provides lazyOf(sources)) {
                // The work Detail layer's own resolution: only the renditions the work lists.
                val resolution = workDetailViewerResolution(WORK_ID, rule.activity)
                if (resolution is ViewerResolution.Ready) {
                    Box(Modifier.size(VIEWER_WIDTH.dp, VIEWER_HEIGHT.dp)) {
                        ImageViewer(content = resolution.content, index = index, session = session, onIndexChange = { index = it }, onClose = {})
                    }
                }
            }
        }
        // The open image and its composed neighbour, each once at fit; never `full`.
        awaitRequests(2)
        assertEquals(1, requestedWidths("work-1").size)
        assertEquals(1, requestedWidths("work-2").size)
        // The fit image uses the complete 304 x 404 dp safe area at 3x.
        val stage = currentViewerPage().fetchSemanticsNode().size
        assertEquals(VIEWER_WIDTH * 3, stage.width)
        assertEquals(VIEWER_HEIGHT * 3, stage.height)
        val fitDemandPx = ceil(min(stage.width.toDouble(), stage.height * 4.0 / 3.0) - 1e-9)
        assertEquals(912.0, fitDemandPx, 0.0)
        assertSmallestCovering(requestedWidths("work-1").single(), LANDSCAPE_INLINE, fitDemandPx)
        assertSmallestCovering(requestedWidths("work-2").single(), LANDSCAPE_INLINE, fitDemandPx)
        assertEquals(2, network.seen.size)
        assertEquals(0, images.count { it.rendition!!.beyondAnchor })
        assertTrue(network.seen.none { it.path.contains("3200x2400") })

        // A zoom that needs it asks for `full` of the zoomed image, exactly once.
        currentViewerPage().performTouchInput {
            pinch(
                start0 = center - Offset(4f, 0f),
                end0 = center - Offset(width * 0.45f, 0f),
                start1 = center + Offset(4f, 0f),
                end1 = center + Offset(width * 0.45f, 0f),
            )
        }
        rule.waitForIdle()
        waitWithMainLooper { images.any { it.rendition!!.beyondAnchor } }
        rule.mainClock.advanceTimeBy(1_000)
        settle()
        assertEquals(1, images.count { it.rendition!!.beyondAnchor })
        val zoomed = requestedWidths("work-1")
        assertEquals("the fit candidate, then `full`", 2, zoomed.size)
        assertEquals(3200, zoomed.max())
        assertEquals(1, network.seen.count { it.path == "/work-1/3200x2400.webp" })
        assertEquals("the neighbour is not upgraded", 1, requestedWidths("work-2").size)
    }

    private companion object {
        const val WAIT_MS = 30_000L // generous under machine load; only bounds a hang
        const val SETTLE_ROUNDS = 10
        const val SETTLE_STEP_MS = 30L
        const val MEDIA = "https://media.example.invalid"
        const val BACKEND = "https://backend.example.invalid"
        const val WINDOW_HEIGHT = 470
        const val VIEWER_WIDTH = 304
        const val VIEWER_HEIGHT = 404
        const val AVATAR_DP = 36.0
        const val AVATAR_ID = "media-avatar"
        const val BACKGROUND_ID = "media-background"

        /** The avatar and background fixtures' rendition widths. */
        val AVATAR_WIDTHS = listOf(128, 512)
        val BACKGROUND_WIDTHS = listOf(960, 1600)

        /** `/v1/community/media/<avatar>/avatar-<w>` and `…/<background>/background-<w>`. */
        val AVATAR_RENDITION = Regex("^/v1/community/media/$AVATAR_ID/avatar-(\\d+)$")
        val BACKGROUND_RENDITION = Regex("^/v1/community/media/$BACKGROUND_ID/background-(\\d+)$")

        /** `/<path>/<w>x<h>.webp` of a rendition URL. */
        val RENDITION = Regex("^/([^/]+)/(\\d+)x(\\d+)\\.webp$")

        /** A 2:3 card ladder: thumb, cover sizes, the display anchor (1600) and a zoom level. */
        val PORTRAIT = listOf(320 to 480, 640 to 960, 1080 to 1620, 1600 to 2400, 3200 to 4800)
        val PORTRAIT_INLINE = PORTRAIT.map { it.first }.filter { it <= 1600 }

        /** A 4:3 work ladder: thumb, cover, the display anchor (1600) and `full` (3200). */
        val LANDSCAPE = listOf(480 to 360, 1080 to 810, 1600 to 1200, 3200 to 2400)
        val LANDSCAPE_INLINE = LANDSCAPE.map { it.first }.filter { it <= 1600 }

        fun rendition(path: String, w: Int, h: Int) = CardRendition("$MEDIA/$path/${w}x$h.webp", w, h, CatalogRenditionType.WEBP)

        fun portrait(path: String) = CardMedia(
            id = "media-$path",
            src = rendition(path, 1600, 2400).src,
            width = 1600,
            height = 2400,
            placeholderColor = "#8b735f",
            renditions = PORTRAIT.map { (w, h) -> rendition(path, w, h) },
        )

        fun landscapeWork(path: String, n: Int) = WorkMedia(
            id = "item-$n" + "d".repeat(27),
            src = rendition(path, 1600, 1200).src,
            width = 1600,
            height = 1200,
            placeholderColor = "#8b735f",
            renditions = LANDSCAPE.map { (w, h) -> rendition(path, w, h) },
        )

        fun profileRendition(id: String, name: String, w: Int, h: Int) =
            CardRendition("/api/community/media/$id/$name", w, h, CatalogRenditionType.WEBP)
    }
}

/** No data: the profile layer's lists stay empty. */
private object NoProfileIntents : ProfileIntents {
    override fun activate(tab: ProfileTab) = Unit

    override fun loadMore(tab: ProfileTab) = Unit

    override fun retry(tab: ProfileTab) = Unit

    override fun retryProfile() = Unit
}
