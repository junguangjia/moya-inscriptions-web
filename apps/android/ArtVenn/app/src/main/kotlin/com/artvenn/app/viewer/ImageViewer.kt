package com.artvenn.app.viewer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennMotion
import com.artvenn.designsystem.MotionDuration
import com.artvenn.designsystem.MotionEasing
import com.artvenn.reading.ViewerGeometry
import com.artvenn.reading.ViewerPaging
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

// The phone Viewer (catalog-detail.module.css .viewer and its parts, 1 px = 1 dp): the stage inset
// 12 px (below 768 px) on the page background; the counter 12 px from the stage's top right,
// padding 4 px 9 px, paper-light on overlay, radius full, metadata size, tabular figures; hidden it
// is transparent and 4 px higher. No arrows, dots or close button: they are desktop-only.
private val StageInset = 12.dp
private val CounterInset = 12.dp
private val CounterPaddingInline = 9.dp
private val CounterPaddingBlock = 4.dp
private val CounterHiddenShift = 4.dp

/** The test tag (and UiAutomator resource id) of the Viewer's image pager, for the P2 benchmark. */
internal const val VIEWER_PAGER_TAG = "viewer-pager"

/** Test-only semantics: whether the `n / N` counter is visible (it stays in the tree, as on the Web). */
val ViewerCounterVisibleKey = SemanticsPropertyKey<Boolean>("ArtVennViewerCounterVisible")
private var SemanticsPropertyReceiver.counterVisible by ViewerCounterVisibleKey

/**
 * The full-screen Viewer (M25, M26) on the image at [index] of [content]: one page per image, paged
 * horizontally (right to left when [ViewerContent.rightToLeft]: the next image on the left), each
 * fitted with pinch zoom and pan. A settled page reports its index through [onIndexChange]; a single
 * unmoved tap calls [onClose] (Back is the shell's). Peers load only their fit candidate. The
 * `n / N` counter exists only for several images; it shows while paging and hides 2 s after the
 * last paging movement. TalkBack reads the current image's alt text with the actions 上一张图像 and
 * 下一张图像, and the counter as `第 n 张图像：alt`.
 */
@Composable
internal fun ImageViewer(
    content: ViewerContent,
    index: Int,
    session: ViewerSession,
    onIndexChange: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    top: Boolean = true,
) {
    val images = content.images
    val count = images.size
    val pager = rememberPagerState(initialPage = index.coerceIn(0, count - 1)) { count }
    val latestIndex by rememberUpdatedState(index)
    val report by rememberUpdatedState(onIndexChange)
    val dismiss by rememberUpdatedState(onClose)
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { if (it != latestIndex) report(it) }
    }
    // The owner may move the Viewer (a restored or replaced image list).
    LaunchedEffect(index, count) {
        if (index in 0 until count && pager.settledPage != index && !pager.isScrollInProgress) pager.scrollToPage(index)
    }
    // `revealPager`: every paging movement and every page change shows the counter and restarts
    // its 2 s timer; it is not shown on open.
    val scope = rememberCoroutineScope()
    val counter = remember(scope) { ViewerCounterReveal(scope) }
    LaunchedEffect(pager) {
        snapshotFlow { Triple(pager.isScrollInProgress, pager.currentPageOffsetFraction, pager.settledPage) }
            .drop(1)
            .collect { (scrolling, _, _) -> counter.reveal(scrolling) }
    }

    BoxWithConstraints(modifier.fillMaxSize().padding(StageInset).clipToBounds()) {
        val stageWidth = constraints.maxWidth
        val stageHeight = constraints.maxHeight
        val stageWidthDp = with(LocalDensity.current) { stageWidth.toDp().value.toDouble() }
        val actions = pagingActions(pager, count)
        CompositionLocalProvider(LocalLayoutDirection provides if (content.rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            HorizontalPager(
                state = pager,
                key = { images[it].media.id },
                beyondViewportPageCount = 1,
                flingBehavior = PagerDefaults.flingBehavior(
                    state = pager,
                    snapPositionalThreshold = ViewerGeometry.commitFraction(stageWidthDp).toFloat(),
                ),
                modifier = Modifier.fillMaxSize().testTag(VIEWER_PAGER_TAG),
            ) { page ->
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    val current = page == pager.settledPage
                    // Only the current image is exposed (the Web marks the peers aria-hidden and inert).
                    val exposure = if (current) {
                        Modifier.semantics(mergeDescendants = true) { customActions = actions(page) }
                    } else {
                        Modifier.clearAndSetSemantics { }
                    }
                    Box(Modifier.fillMaxSize().then(exposure)) {
                        ViewerPage(
                            image = images[page],
                            current = current,
                            liveActive = top && current && page == pager.currentPage,
                            stageWidthPx = stageWidth,
                            stageHeightPx = stageHeight,
                            session = session,
                            onClose = remember(pager, page) {
                                {
                                    if (page == pager.currentPage && page == pager.settledPage && !pager.isScrollInProgress) {
                                        dismiss()
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }
        if (ViewerPaging.showsCounter(count)) {
            val settled = pager.settledPage.coerceIn(0, count - 1)
            ViewerCounter(
                position = ViewerPaging.position(settled),
                count = count,
                alt = images[settled].alt,
                visible = counter.visible,
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

/**
 * The counter's visibility (`revealPager`, `VIEWER_PAGER_HIDE_MS`): shown by each paging movement or
 * page change, hidden 2 s after the last one; it stays shown while a paging gesture is running.
 */
internal class ViewerCounterReveal(private val scope: CoroutineScope) {
    var visible by mutableStateOf(false)
        private set

    private var hide: Job? = null

    /** A paging movement ([scrolling] while the gesture or settle runs) or a page change. */
    fun reveal(scrolling: Boolean) {
        visible = true
        hide?.cancel()
        hide = if (scrolling) {
            null
        } else {
            scope.launch {
                delay(ViewerGeometry.PAGER_HIDE_MS)
                visible = false
            }
        }
    }
}

/** 上一张图像 and 下一张图像 for the image at a page, where that neighbour exists. */
@Composable
private fun pagingActions(pager: PagerState, count: Int): (Int) -> List<CustomAccessibilityAction> {
    val scope = rememberCoroutineScope()
    val reducedMotion = ArtVennDesign.reducedMotion
    val previous = stringResource(R.string.viewer_previous)
    val next = stringResource(R.string.viewer_next)
    return { page ->
        fun goTo(target: Int): Boolean {
            scope.launch { if (reducedMotion) pager.scrollToPage(target) else pager.animateScrollToPage(target) }
            return true
        }
        listOfNotNull(
            ViewerPaging.previous(page)?.let { target -> CustomAccessibilityAction(previous) { goTo(target) } },
            ViewerPaging.next(page, count)?.let { target -> CustomAccessibilityAction(next) { goTo(target) } },
        )
    }
}

@Composable
private fun ViewerCounter(position: Int, count: Int, alt: String, visible: Boolean, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val reducedMotion = ArtVennDesign.reducedMotion
    // The Web's 180 ms opacity and transform transition, on the nearest token (fast).
    val shown by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = ArtVennMotion.spec(MotionDuration.FAST, MotionEasing.STANDARD, reducedMotion),
        label = "viewer-counter",
    )
    val label = stringResource(R.string.viewer_position, position, alt)
    Text(
        text = stringResource(R.string.viewer_counter, position, count),
        color = colors.getValue("paper-light"),
        style = ArtVennDesign.type("metadata").copy(fontFeatureSettings = "tnum"),
        modifier = modifier
            .padding(CounterInset)
            .graphicsLayer {
                alpha = shown
                translationY = -CounterHiddenShift.toPx() * (1f - shown)
            }
            .background(colors.getValue("overlay"), RoundedCornerShape(ArtVennDesign.radii.getValue("full")))
            .padding(horizontal = CounterPaddingInline, vertical = CounterPaddingBlock)
            .semantics {
                contentDescription = label
                liveRegion = LiveRegionMode.Polite
                counterVisible = visible
            },
    )
}
