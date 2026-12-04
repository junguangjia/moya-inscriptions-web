package com.artvenn.app.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennLiveBadge
import com.artvenn.designsystem.MediaSlotSurface
import com.artvenn.reading.FeedSlides
import com.artvenn.reading.PostImage
import com.artvenn.reading.SlotDemand
import kotlinx.coroutines.launch

// The right-to-left image stage of apps/web/features/authors/feed-post-stage.tsx with its dots
// (feed-post-dots.tsx), shared by the 书法模式 post (M12) and the Calligraphy Detail (M24), with
// the styles of apps/web/features/home/home-screen.module.css (.postStage, .postDots: min-height
// 24 px, padding-top --yoyi-space-2). A1 ruling 1: no double-tap like, so a tap opens the Viewer
// at once.
private val DotsWebHeight = 28.dp

/** The test tag of a post's paged gallery (several images), for the Viewer benchmark journey. */
internal const val POST_GALLERY_TAG = "post-gallery"

/**
 * The stage: one box, 1:1 to 4:5 from the first image, on background-page. Two or more images page
 * right to left (the first at the right edge), one per fling, and swipes never reach a pager
 * beneath; the dots follow below, the first image's dot at the right. [pager] is null for a single
 * image (no paging, no dots). [framingOf] frames an image in the stage of the given height/width
 * ratio; [labelOf] is the image's label (the post title, or the Detail image's alt) for
 * `查看图像：label`, `图像无法加载：label` and the dots. A tap on an image opens the Viewer on it
 * through [onOpenViewer] (index, media id), unless it failed. [live] badges the first image;
 * [overlay] draws over the stage (the province badge).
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
    overlay: @Composable BoxScope.() -> Unit = {},
) {
    val first = images.first().responsive
    val ratio = FeedSlides.stageAspect(first.width.toDouble(), first.height.toDouble())
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .aspectRatio((1.0 / ratio).toFloat())
            .background(ArtVennDesign.colors.getValue("background-page"))
            .clipToBounds(),
    ) {
        val demand = SlotDemand.postStage(constraints.maxWidth.toDouble())
        if (pager == null) {
            StageSlide(images[0], 0, 1, framingOf(images[0], ratio), demand, labelOf(0), live, onOpenViewer)
        } else {
            val mediaLabel = stringResource(R.string.post_media_label)
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                HorizontalPager(
                    state = pager,
                    key = { images[it].id },
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(KeepSwipesLocal)
                        .semantics {
                            contentDescription = mediaLabel
                            isTraversalGroup = true
                            testTag = POST_GALLERY_TAG
                        },
                ) { page ->
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        StageSlide(images[page], page, images.size, framingOf(images[page], ratio), demand, labelOf(page), live, onOpenViewer)
                    }
                }
            }
        }
        overlay()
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

/** One image of the stage. A tap opens the Viewer on it, unless it failed. */
@Composable
private fun StageSlide(
    image: PostImage,
    index: Int,
    count: Int,
    framing: ImageFraming,
    demand: Double,
    label: String,
    live: Boolean,
    onOpenViewer: (Int, String) -> Unit,
) {
    var slot by remember(image.id) { mutableStateOf(ImageSlotState.PLACEHOLDER) }
    val failed = slot == ImageSlotState.FAILED
    val viewLabel = stringResource(R.string.post_view_image, label)
    val slideLabel = if (count > 1) stringResource(R.string.post_slide_label, index + 1, count) else null
    val open = { onOpenViewer(index, image.id) }
    Box(Modifier.fillMaxSize()) {
        // The image button (`查看图像：label`); a failed image keeps its fallback and no button.
        val button = if (failed) {
            Modifier
        } else {
            Modifier
                .clickable(role = Role.Button, onClick = open)
                .clearAndSetSemantics {
                    contentDescription = viewLabel
                    if (slideLabel != null) stateDescription = slideLabel
                    role = Role.Button
                    onClick { open(); true }
                }
        }
        Box(Modifier.fillMaxSize().then(button)) {
            ArtVennImage(
                media = ImageMedia(image.id, image.responsive, image.placeholderColor),
                demandPx = demand,
                framing = framing,
                label = label,
                modifier = Modifier.fillMaxSize(),
                surface = MediaSlotSurface.STAGE,
                onStateChange = { slot = it },
            )
        }
        if (index == 0 && live && !failed) {
            ArtVennLiveBadge(
                text = stringResource(R.string.card_live_badge),
                contentDescription = stringResource(R.string.card_live_label),
            )
        }
    }
}
