package com.artvenn.app.media

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.discussion.COLOPHON_TAG
import com.artvenn.app.discussion.CalligraphyColophonPresentation
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennLiveBadge
import com.artvenn.model.PublishedLivePhoto
import com.artvenn.designsystem.MediaSlotSurface
import com.artvenn.reading.FeedSlides
import com.artvenn.reading.PostImage
import com.artvenn.reading.media.PostTapGate
import com.artvenn.reading.media.PostTapResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

// The right-to-left image stage of apps/web/features/authors/feed-post-stage.tsx with its dots
// (feed-post-dots.tsx), shared by the 书法模式 post (M12) and the Calligraphy Detail (M24), with
// the styles of apps/web/features/home/home-screen.module.css (.postStage, .postDots: min-height
// 24 px, padding-top --yoyi-space-2). With a double tap (A2b B23) the stage's taps run through the
// core-reading PostTapGate (`tap` and the `viewerOpen` effect of feed-post-stage.tsx): a single
// tap opens the Viewer after 300 ms, a second tap within them is the double tap (with the heart
// burst when enabled), further taps of that burst are absorbed, TalkBack and keyboard activation
// open the Viewer at once and never like, and taps are ignored for 500 ms after the Viewer closes
// or after a touch moved the strip by 10 px or more (the `onScroll` handler: the pending single tap
// is dropped). Without one (no session in the composition) a tap opens the Viewer at once, as in A1.
private val DotsWebHeight = 28.dp

/**
 * The double tap of a stage (A2b B23): [onDoubleTap] runs on every double tap; the heart bursts
 * when [burst] (the Web's `burstEnabled`).
 */
internal class PostDoubleTap(val burst: Boolean, val onDoubleTap: () -> Unit)

/** The stage taps' monotonic clock in milliseconds (the Web's `performance.now()`); tests use the test clock. */
internal val LocalTapClock = staticCompositionLocalOf<() -> Long> { SystemClock::uptimeMillis }

/** The test tag of a post's paged gallery (several images), for the Viewer benchmark journey. */
internal const val POST_GALLERY_TAG = "post-gallery"
internal const val POST_FIRST_PAGEABLE_IMAGE_TAG = "post-first-pageable-image"

internal fun postStripImageKey(id: String): String = "post-strip:image:$id"

/** A discovered post starts on its first image when its card is composed. */
internal class PostStripState(val imageCount: Int) {
    val list = LazyListState()

    fun progress(): Double {
        val first = list.firstVisibleItemIndex
        val width = list.layoutInfo.viewportSize.width
        if (first >= imageCount) return imageCount.toDouble()
        return first + if (width > 0) list.firstVisibleItemScrollOffset.toDouble() / width else 0.0
    }

    fun inColophons(): Boolean = progress() >= imageCount - 0.5

    fun approachesColophons(): Boolean = list.layoutInfo.run {
        visibleItemsInfo.any { it.index >= imageCount && it.offset < viewportEndOffset }
    }

    suspend fun moveTo(index: Int, instant: Boolean) {
        if (instant) list.scrollToItem(index) else list.animateScrollToItem(index)
    }
}

/**
 * The 书法模式 feed has one RTL strip. A colophon is an actual continuation inserted immediately
 * after the last full-width image. This makes a single drag reveal both at their boundary and lets
 * the reader move directly back to the photos from the colophon heading.
 */
@Composable
internal fun ContinuousPostImageStage(
    images: List<PostImage>,
    strip: PostStripState,
    framingOf: (PostImage, Double) -> ImageFraming,
    labelOf: (Int) -> String,
    onOpenViewer: (Int, String) -> Unit,
    live: Boolean,
    doubleTap: PostDoubleTap?,
    viewerOpen: Boolean,
    colophon: CalligraphyColophonPresentation?,
    overlay: @Composable BoxScope.() -> Unit,
) {
    val hasColophons = colophon != null
    val count = images.size
    var settled by remember(strip) { mutableIntStateOf(0) }
    var readingDirection by remember(strip) { mutableIntStateOf(1) }
    var burst by remember(strip) { mutableIntStateOf(0) }
    val tap = rememberStageTap(doubleTap, viewerOpen, onOpenViewer) { burst += 1 }
    val first = images.first().responsive
    val ratio = FeedSlides.stageAspect(first.width.toDouble(), first.height.toDouble())
    val commentsShown by remember(strip, hasColophons) {
        derivedStateOf { hasColophons && strip.inColophons() }
    }
    val indicated by remember(strip, count, hasColophons) {
        derivedStateOf { strip.progress().roundToInt().coerceIn(0, if (hasColophons) count else count - 1) }
    }
    LaunchedEffect(strip, hasColophons) {
        snapshotFlow { if (strip.list.isScrollInProgress) null else indicated }.collect { index ->
            if (index != null && index != settled) {
                readingDirection = if (index > settled) 1 else -1
                settled = index
            }
        }
    }
    val touch = rememberStripTouch(strip, tap) {
        (strip.progress() * strip.list.layoutInfo.viewportSize.width).toFloat()
    }
    val snapProvider = remember(strip) {
        val standard = SnapLayoutInfoProvider(strip.list, SnapPosition.Start)
        object : SnapLayoutInfoProvider {
            override fun calculateApproachOffset(velocity: Float, decayOffset: Float): Float {
                // Images are single-step stops. Inside long unfolded colophons, retain the
                // native decay so text between a row's lead and its signature stays readable.
                if (strip.list.firstVisibleItemIndex < count) return 0f
                val approach = standard.calculateApproachOffset(velocity, decayOffset)
                if (approach >= 0f) return approach
                val info = strip.list.layoutInfo
                val head = info.visibleItemsInfo.firstOrNull { it.index == count } ?: return approach
                // On the way back through the heading, keep the last photo as a stop.
                return approach.coerceAtLeast(head.offset - info.viewportSize.width * 0.5f)
            }

            override fun calculateSnapOffset(velocity: Float): Float {
                val info = strip.list.layoutInfo
                val readingInsideRow = info.visibleItemsInfo.any {
                    it.index >= count && it.offset < 0 && it.offset + it.size > info.viewportEndOffset
                }
                return if (readingInsideRow) 0f else standard.calculateSnapOffset(velocity)
            }
        }
    }
    val fling = rememberSnapFlingBehavior(snapProvider)
    BoxWithConstraints(
        Modifier.fillMaxWidth().aspectRatio((1.0 / ratio).toFloat())
            .background(ArtVennDesign.colors.getValue("background-page")).clipToBounds(),
    ) {
        val width = maxWidth
        val height = maxHeight
        val stageSize = IntSize(constraints.maxWidth, constraints.maxHeight)
        if (LocalDiscoverGalleryLookAhead.current && !viewerOpen) {
            val upcoming = remember(images, settled, readingDirection, stageSize, framingOf, ratio) {
                GalleryPosition(settled, readingDirection).upcoming(count, DISCOVER_POST_SLIDES_AHEAD).map { index ->
                    val image = images[index]
                    InlinePrefetchTarget(
                        ImageMedia(image.id, image.responsive, image.placeholderColor),
                        InlineImageFrame(stageSize.width, stageSize.height, framingOf(image, ratio), discoverPost = true),
                    )
                }
            }
            DiscoverImageLookAheadEffect(DiscoverImageLookAhead.GALLERY, upcoming)
        }
        val mediaLabel = stringResource(R.string.post_media_label)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
            LazyRow(
                state = strip.list,
                flingBehavior = fling,
                modifier = Modifier.fillMaxSize().stripTouch(touch).nestedScroll(KeepSwipesLocal).semantics {
                    contentDescription = mediaLabel
                    isTraversalGroup = true
                    testTag = POST_GALLERY_TAG
                },
            ) {
                itemsIndexed(images, key = { _, image -> postStripImageKey(image.id) }, contentType = { _, _ -> "image" }) { page, image ->
                    Box(Modifier.width(width).fillMaxHeight()) {
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            StageSlide(
                                image, page, count, framingOf(image, ratio), stageSize, labelOf(page), live, tap,
                                photo = null, liveActive = false, interactable = indicated == page,
                            )
                        }
                    }
                }
                colophon?.rows?.invoke(this, width, height)
            }
            if (commentsShown && colophon != null) {
                Box(Modifier.matchParentSize().semantics { testTag = COLOPHON_TAG }) { colophon.writer() }
            }
        }
        if (!commentsShown) overlay()
        if (burst > 0) key(burst) { HeartBurst(onEnd = { burst = 0 }) }
    }
    val scope = rememberCoroutineScope()
    val reducedMotion = ArtVennDesign.reducedMotion
    val published = colophon?.publishedReveal
    LaunchedEffect(strip, published?.id, published?.offset, viewerOpen) {
        if (published != null && !viewerOpen && strip.inColophons()) {
            strip.moveTo(count + published.offset, reducedMotion)
            published.onRevealed()
        }
    }
    MediaDotRow(
        count = count,
        progress = strip::progress,
        settled = if (commentsShown) count else settled.coerceAtMost(count - 1),
        rightToLeft = true,
        labelOf = labelOf,
        onSelect = { index -> scope.launch { strip.moveTo(index, reducedMotion) } },
        webMinHeight = DotsWebHeight,
        hasColophon = hasColophons,
    )
}

/**
 * The photo-only stage: one box, 1:1 to 4:5 from the first image, on background-page. Two or more
 * images page right to left (the first at the right edge), one per fling, and swipes never reach a
 * pager beneath; the dots follow below, the first image's dot at the right. [pager] is null for a single
 * image (no paging, no dots). [framingOf] frames an image in the stage of the given height/width
 * ratio; [labelOf] is the image's label (the post title, or the Detail image's alt) for
 * `查看图像：label`, `图像无法加载：label` and the dots. A tap on an image opens the Viewer on it
 * through [onOpenViewer] (index, media id), unless it failed: at once without [doubleTap], else
 * through the tap gate. [viewerOpen] is a Viewer open over this stage. [live] badges the first
 * image; [overlay] draws over the media.
 */
@Composable
internal fun PostImageStage(
    images: List<PostImage>,
    pager: PagerState?,
    framingOf: (PostImage, Double) -> ImageFraming,
    labelOf: (Int) -> String,
    onOpenViewer: (Int, String) -> Unit,
    modifier: Modifier = Modifier,
    live: Boolean = false,
    doubleTap: PostDoubleTap? = null,
    viewerOpen: Boolean = false,
    livePhotos: (Int) -> PublishedLivePhoto? = { null },
    liveActive: Boolean = false,
    detailBounds: DetailImageBounds? = null,
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    var burst by remember { mutableIntStateOf(0) }
    val tap = rememberStageTap(doubleTap, viewerOpen, onOpenViewer) { burst += 1 }
    val first = images.first().responsive
    // A Discover post keeps the author's framing. A detail follows the settled
    // page, without changing layout or requesting new sizes during the drag.
    val selected = detailBounds?.sizeFor(images[(pager?.settledPage ?: 0).coerceIn(images.indices)].responsive)
    val ratio = if (selected == null) FeedSlides.stageAspect(first.width.toDouble(), first.height.toDouble())
        else selected.height.toDouble() / selected.width.coerceAtLeast(1)
    val sizing = if (selected == null) Modifier.aspectRatio((1.0 / ratio).toFloat())
        else Modifier.height(with(LocalDensity.current) { selected.height.toDp() })
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .then(sizing)
            .background(ArtVennDesign.colors.getValue("background-page"))
            .clipToBounds(),
    ) {
        val stageSize = IntSize(constraints.maxWidth, constraints.maxHeight)
        fun imageSize(image: PostImage) = detailBounds?.sizeFor(image.responsive) ?: stageSize
        if (pager == null) {
            StageSlide(images[0], 0, 1, framingOf(images[0], ratio), stageSize, labelOf(0), live, tap, livePhotos(0), liveActive)
        } else {
            if (!viewerOpen) PagerImageLookAhead(pager, images.size) { index ->
                val image = images[index]
                val target = imageSize(image)
                InlinePrefetchTarget(
                    ImageMedia(image.id, image.responsive, image.placeholderColor),
                    InlineImageFrame(target.width, target.height, framingOf(image, ratio)),
                )
            }
            val mediaLabel = stringResource(R.string.post_media_label)
            val strip = rememberStripTouch(pager, tap)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                HorizontalPager(
                    state = pager,
                    key = { images[it].id },
                    modifier = Modifier
                        .fillMaxSize()
                        .stripTouch(strip)
                        .nestedScroll(KeepSwipesLocal)
                        .semantics {
                            contentDescription = mediaLabel
                            isTraversalGroup = true
                            testTag = POST_GALLERY_TAG
                        },
                ) { page ->
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        val image = images[page]
                        StageSlide(
                            image, page, images.size, framingOf(image, ratio), imageSize(image), labelOf(page), live, tap,
                            livePhotos(page), liveActive && page == pager.currentPage && page == pager.settledPage,
                        )
                    }
                }
            }
        }
        overlay()
        // Each double tap restarts the heart; it removes itself when its animation ends.
        if (burst > 0) key(burst) { HeartBurst(onEnd = { burst = 0 }) }
    }
    if (pager != null) {
        val scope = rememberCoroutineScope()
        val reducedMotion = ArtVennDesign.reducedMotion
        MediaDotRow(
            count = images.size,
            progress = { pager.currentPage + pager.currentPageOffsetFraction.toDouble() },
            settled = pager.settledPage,
            rightToLeft = true,
            labelOf = labelOf,
            onSelect = { index ->
                scope.launch {
                    if (reducedMotion) pager.scrollToPage(index) else pager.animateScrollToPage(index)
                }
            },
            webMinHeight = DotsWebHeight,
        )
    }
}

/** The strip consumes what is left of a horizontal swipe, so a pager beneath never moves with it. */
internal val KeepSwipesLocal = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset = Offset(available.x, 0f)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = Velocity(available.x, 0f)
}

/**
 * What a tap on image (index, media id) does: [StageTap.tap] with `assistive` for TalkBack and
 * keyboard activation (the Web's `detail === 0`). [StageTap.stripMoved]: a touch moved the strip by
 * the tap tolerance; the pending single tap is dropped and taps are suppressed briefly.
 */
private interface StageTap {
    fun tap(index: Int, mediaId: String, assistive: Boolean)

    fun stripMoved()
}

/**
 * The strip's touch watch (the `onScroll` handler of feed-post-stage.tsx): while a touch is down
 * on the strip, a strip offset [PostTapGate.TAP_TOLERANCE_PX] (dp, as Web px) or more from the
 * offset at its start reports [StageTap.stripMoved]. Applied with [stripTouch]; the touch is
 * observed, never consumed.
 */
@Composable
private fun rememberStripTouch(pager: PagerState, tap: StageTap): StripTouch = rememberStripTouch(pager, tap) {
    (pager.currentPage + pager.currentPageOffsetFraction) * (pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing)
}

@Composable
private fun rememberStripTouch(owner: Any, tap: StageTap, offsetPx: () -> Float): StripTouch {
    val tolerancePx = with(LocalDensity.current) { PostTapGate.TAP_TOLERANCE_PX.toFloat().dp.toPx() }
    val currentTap by rememberUpdatedState(tap)
    val currentOffset by rememberUpdatedState(offsetPx)
    val touch = remember(owner, tolerancePx) { StripTouch(tolerancePx, { currentOffset() }) { currentTap.stripMoved() } }
    LaunchedEffect(touch) {
        snapshotFlow { touch.offsetPx() }.collect(touch::check)
    }
    return touch
}

/** Watches each touch on the strip for [touch] (see [rememberStripTouch]). */
private fun Modifier.stripTouch(touch: StripTouch): Modifier = pointerInput(touch) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        touch.active = true
        touch.moved = false
        touch.startOffset = touch.offsetPx()
        do {
            val event = awaitPointerEvent(PointerEventPass.Final)
            // The strip as of this event, also when its offset flow has not been collected yet.
            touch.check(touch.offsetPx())
        } while (event.changes.any { it.pressed })
        touch.active = false
    }
}

/** One touch on the strip: whether it is down, the strip offset at its start, and whether it moved it. */
private class StripTouch(
    private val tolerancePx: Float,
    val offsetPx: () -> Float,
    private val onMoved: () -> Unit,
) {
    var active = false
    var moved = false
    var startOffset = 0f

    fun check(offset: Float) {
        if (active && !moved && abs(offset - startOffset) >= tolerancePx) {
            moved = true
            onMoved()
        }
    }
}

/**
 * The stage's taps: without [doubleTap] the Viewer opens at once; with it, through the tap gate,
 * the delayed single tap, the double tap ([onBurst] when it bursts) and the suppression after the
 * Viewer closes ([viewerOpen] turning false).
 */
@Composable
private fun rememberStageTap(
    doubleTap: PostDoubleTap?,
    viewerOpen: Boolean,
    onOpenViewer: (Int, String) -> Unit,
    onBurst: () -> Unit,
): StageTap {
    val gate = remember { PostTapGate() }
    val clock = LocalTapClock.current
    val scope = rememberCoroutineScope()
    val currentDoubleTap by rememberUpdatedState(doubleTap)
    val open by rememberUpdatedState(onOpenViewer)
    val burst by rememberUpdatedState(onBurst)
    val pending = remember { arrayOfNulls<Job>(1) }
    val wasOpen = remember { booleanArrayOf(viewerOpen) }
    LaunchedEffect(viewerOpen) {
        if (viewerOpen) {
            gate.viewerOpened()
            pending[0]?.cancel()
        } else if (wasOpen[0]) {
            // The tap that closed the Viewer must not reopen it.
            gate.viewerClosed(clock())
        }
        wasOpen[0] = viewerOpen
    }
    return remember(gate, scope, clock) {
        object : StageTap {
            override fun tap(index: Int, mediaId: String, assistive: Boolean) {
                val handler = currentDoubleTap
                if (handler == null) {
                    open(index, mediaId)
                    return
                }
                when (gate.tap(clock(), assistive)) {
                    PostTapResult.OPEN_VIEWER_NOW -> open(index, mediaId)
                    PostTapResult.PENDING -> {
                        pending[0]?.cancel()
                        pending[0] = scope.launch {
                            delay(PostTapGate.DOUBLE_TAP_MS)
                            val due = gate.pendingDeadline ?: return@launch
                            if (gate.takeDue(due)) open(index, mediaId)
                        }
                    }
                    PostTapResult.DOUBLE_TAP -> {
                        pending[0]?.cancel()
                        handler.onDoubleTap()
                        if (handler.burst) burst()
                    }
                    PostTapResult.ABSORBED, PostTapResult.SUPPRESSED -> Unit
                }
            }

            override fun stripMoved() {
                // Only the gated taps wait; without a double tap a tap has already opened the Viewer.
                if (currentDoubleTap == null) return
                gate.stripMoved(clock())
                pending[0]?.cancel()
            }
        }
    }
}

private val ActivationKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

/** One image of the stage. A tap goes to [tap], unless the image failed. */
@Composable
private fun StageSlide(
    image: PostImage,
    index: Int,
    count: Int,
    framing: ImageFraming,
    stageSize: IntSize,
    label: String,
    live: Boolean,
    tap: StageTap,
    photo: PublishedLivePhoto?,
    liveActive: Boolean,
    interactable: Boolean = true,
) {
    var slot by remember(image.id) { mutableStateOf(ImageSlotState.PLACEHOLDER) }
    val failed = slot == ImageSlotState.FAILED
    val discoverPost = LocalDiscoverPost.current
    val frame = remember(stageSize, framing, discoverPost) {
        InlineImageFrame(stageSize.width, stageSize.height, framing, discoverPost = discoverPost)
    }
    val demand = frame.demandPx(image.responsive)
    val viewLabel = stringResource(R.string.post_view_image, label)
    val slideLabel = if (count > 1) stringResource(R.string.post_slide_label, index + 1, count) else null
    Box(Modifier.fillMaxSize()) {
        // The image button (`查看图像：label`); a failed image keeps its fallback and no button. A
        // touch tap is timed by the gate; TalkBack and keyboard activation are assistive.
        val button = if (!interactable || failed) {
            Modifier
        } else {
            Modifier
                .pointerInput(image.id, tap) { detectTapGestures(onTap = { tap.tap(index, image.id, assistive = false) }) }
                .onKeyEvent { event ->
                    if (event.key !in ActivationKeys) return@onKeyEvent false
                    if (event.type == KeyEventType.KeyUp) tap.tap(index, image.id, assistive = true)
                    true
                }
                .focusable()
                .clearAndSetSemantics {
                    contentDescription = viewLabel
                    if (slideLabel != null) stateDescription = slideLabel
                    if (index == 0 && count > 1) testTag = POST_FIRST_PAGEABLE_IMAGE_TAG
                    role = Role.Button
                    onClick { tap.tap(index, image.id, assistive = true); true }
                }
        }
        LivePhotoStage(
            photo = photo,
            active = liveActive,
            stillReady = slot == ImageSlotState.SHOWN,
            videoFrame = { livePhotoImageFrame(it, image.responsive.width, image.responsive.height, framing) },
        ) {
            Box(Modifier.fillMaxSize().then(button)) {
                ArtVennImage(
                    media = ImageMedia(image.id, image.responsive, image.placeholderColor),
                    demandPx = demand,
                    framing = framing,
                    label = label,
                    modifier = Modifier.fillMaxSize(),
                    surface = MediaSlotSurface.STAGE,
                    reusePreview = true,
                    onStateChange = { slot = it },
                    frame = frame,
                )
            }
        }
        if (index == 0 && live && !failed && photo == null) {
            ArtVennLiveBadge(
                text = stringResource(R.string.card_live_badge),
                contentDescription = stringResource(R.string.card_live_label),
            )
        }
    }
}
