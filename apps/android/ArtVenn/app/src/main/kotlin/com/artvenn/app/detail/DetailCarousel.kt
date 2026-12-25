package com.artvenn.app.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import com.artvenn.app.R
import com.artvenn.app.media.ArtVennImage
import com.artvenn.app.media.DetailImageBounds
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.InlineImageFrame
import com.artvenn.app.media.InlinePrefetchTarget
import com.artvenn.app.media.LivePhotoStage
import com.artvenn.app.media.livePhotoImageFrame
import com.artvenn.model.PublishedLivePhoto
import com.artvenn.app.media.ImageSlotState
import com.artvenn.app.media.KeepSwipesLocal
import com.artvenn.app.media.MediaDotRow
import com.artvenn.app.media.MediaDotTarget
import com.artvenn.app.media.PagerImageLookAhead
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.designsystem.ArtVennIcons
import com.artvenn.designsystem.MediaSlotSurface
import com.artvenn.reading.CatalogDetailPresentation
import com.artvenn.reading.ResponsiveMedia
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

// The 正常模式 Carousel (M24): apps/web/features/detail/catalog-media-carousel.tsx with the phone
// styles of catalog-detail.module.css: the stage edge to edge, transparent (the page shows
// around a contained image, never a tint), one slide per width; the dots below in a row of 28 px
// (here grown to the 48 dp target) and the `n / N` counter at 12 px from the top right (padding
// 4 px 8 px, paper-light on overlay, radius full, metadata size, tabular figures). A failed image
// shows the error icon and 图像无法加载 (min-height 180 px, text-secondary, gap 10 px) without
// breaking paging; without media the 图像 section shows 暂无公开图像 (min-height 280 px, the card
// look: radius 16 px, background-surface).
private val DotsWebHeight = 28.dp
private val CounterInset = 12.dp
private val CounterPaddingInline = 8.dp
private val CounterPaddingBlock = 4.dp
private val StateGap = 10.dp
private val FailedMinHeight = 180.dp
private val MissingMinHeight = 280.dp
private val MissingRadius = 16.dp
private val StateIcon = 28.dp
private val ContentInline = 16.dp

/** One image of a Detail's stage or Carousel: a Catalog image or a work image, with its alt. */
@Immutable
internal data class DetailImage(
    val id: String,
    val responsive: ResponsiveMedia,
    val placeholderColor: String?,
    val alt: String,
    val livePhoto: PublishedLivePhoto? = null,
) {
    val media: ImageMedia get() = ImageMedia(id, responsive, placeholderColor)

    fun inlineFrame(size: IntSize): InlineImageFrame = InlineImageFrame(
        size.width,
        size.height,
        ImageFraming.Contain,
    )
}

/** Size the media against the detail body below the header, before the lazy list
 * removes its height constraint. Keep the page selector reachable for a tall album. */
@Composable
internal fun DetailViewport(pager: PagerState?, list: LazyListState, content: @Composable (DetailImageBounds) -> Unit) {
    if (pager != null) {
        LaunchedEffect(pager, list) {
            // A tall image may be partly scrolled away when the next page is much shorter.
            // Keep a restored position or a reader already past the gallery undisturbed.
            snapshotFlow { pager.settledPage }.drop(1).collect {
                if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset > 0) list.scrollToItem(0)
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val touch = with(LocalDensity.current) { MediaDotTarget.roundToPx() }
        val available = constraints.maxHeight - if (pager == null) 0 else touch
        content(DetailImageBounds(constraints.maxWidth, available, touch))
    }
}

/** The Catalog record's Carousel; without media the 图像 section shows 暂无公开图像. */
@Composable
internal fun DetailCarousel(
    detail: CatalogDetailPresentation,
    pager: PagerState?,
    bounds: DetailImageBounds,
    onOpenViewer: (String) -> Unit,
) {
    if (detail.media.isEmpty()) {
        MissingMedia()
        return
    }
    val images = remember(detail.media) { detail.media.map { DetailImage(it.id, it.responsive, it.placeholderColor, it.alt) } }
    DetailCarousel(images, pager, bounds, onOpenViewer)
}

/** The Carousel of [media] (at least one image). */
@Composable
internal fun DetailCarousel(
    media: List<DetailImage>,
    pager: PagerState?,
    bounds: DetailImageBounds,
    onOpenViewer: (String) -> Unit,
    liveActive: Boolean = false,
) {
    // The failed images; the set starts again when the media change.
    val failed = remember(media) { mutableStateMapOf<String, Boolean>() }
    val label = stringResource(R.string.detail_carousel_label)
    Column(Modifier.fillMaxWidth().semantics { contentDescription = label; isTraversalGroup = true }) {
        val selected = media[(pager?.settledPage ?: 0).coerceIn(media.indices)]
        val stageSize = bounds.sizeFor(selected.responsive)
        val height = with(LocalDensity.current) { stageSize.height.toDp() }
        Box(Modifier.fillMaxWidth().height(height).clipToBounds()) {
            if (pager == null) {
                CarouselSlide(media[0], stageSize, active = true, failed, onOpenViewer, liveActive)
            } else {
                PagerImageLookAhead(pager, media.size) { index ->
                    val image = media[index]
                    if (failed[image.id] == true) null
                    else InlinePrefetchTarget(image.media, image.inlineFrame(bounds.sizeFor(image.responsive)))
                }
                HorizontalPager(
                    state = pager,
                    key = { media[it].id },
                    modifier = Modifier.fillMaxSize().nestedScroll(KeepSwipesLocal),
                ) { page ->
                    CarouselSlide(
                        media[page], bounds.sizeFor(media[page].responsive), active = pager.currentPage == page, failed, onOpenViewer,
                        liveActive && pager.currentPage == page && pager.settledPage == page,
                    )
                }
                Counter(pager.currentPage + 1, media.size, Modifier.align(Alignment.TopEnd))
            }
        }
        if (pager != null) {
            val scope = rememberCoroutineScope()
            val reducedMotion = ArtVennDesign.reducedMotion
            MediaDotRow(
                count = media.size,
                progress = { pager.currentPage + pager.currentPageOffsetFraction.toDouble() },
                settled = pager.currentPage,
                rightToLeft = false,
                labelOf = { media[it].alt },
                onSelect = { index ->
                    scope.launch { if (reducedMotion) pager.scrollToPage(index) else pager.animateScrollToPage(index) }
                },
                webMinHeight = DotsWebHeight,
            )
        }
    }
}

/**
 * One slide: the whole image (contain) as the `查看图像：alt` button, which opens the Viewer only
 * on the active slide; inactive slides are hidden from accessibility. A failed image shows its
 * failed state instead, a disabled `图像无法加载` button.
 */
@Composable
private fun CarouselSlide(
    item: DetailImage,
    stageSize: IntSize,
    active: Boolean,
    failed: MutableMap<String, Boolean>,
    onOpenViewer: (String) -> Unit,
    liveActive: Boolean,
) {
    if (failed[item.id] == true) {
        FailedSlide(active)
        return
    }
    var stillReady by remember(item.id) { mutableStateOf(false) }
    val imageFrame = remember(item, stageSize) { item.inlineFrame(stageSize) }
    val viewLabel = stringResource(R.string.post_view_image, item.alt)
    val open = { onOpenViewer(item.id) }
    val button = if (active) {
        Modifier
            .clickable(role = Role.Button, onClick = open)
            .clearAndSetSemantics {
                contentDescription = viewLabel
                role = Role.Button
                onClick { open(); true }
            }
    } else {
        Modifier.clearAndSetSemantics { }
    }
    LivePhotoStage(
        photo = item.livePhoto,
        active = liveActive,
        stillReady = stillReady,
        videoFrame = { livePhotoImageFrame(it, item.responsive.width, item.responsive.height, ImageFraming.Contain) },
    ) {
        Box(Modifier.fillMaxSize().then(button)) {
            ArtVennImage(
                media = item.media,
                demandPx = imageFrame.demandPx(item.responsive),
                framing = ImageFraming.Contain,
                label = item.alt,
                modifier = Modifier.fillMaxSize(),
                surface = MediaSlotSurface.STAGE,
                reusePreview = true,
                frame = imageFrame,
                onStateChange = {
                    stillReady = it == ImageSlotState.SHOWN
                    if (it == ImageSlotState.FAILED) failed[item.id] = true
                },
            )
        }
    }
}

@Composable
private fun FailedSlide(active: Boolean) {
    val secondary = ArtVennDesign.colors.getValue("text-secondary")
    val label = stringResource(R.string.media_failed)
    Column(
        Modifier
            .fillMaxSize()
            .heightIn(min = FailedMinHeight)
            .clearAndSetSemantics {
                if (active) {
                    contentDescription = label
                    role = Role.Button
                    disabled()
                }
            },
        verticalArrangement = Arrangement.spacedBy(StateGap, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(ArtVennIcons.Error, contentDescription = null, tint = secondary, modifier = Modifier.size(StateIcon))
        Text(label, color = secondary, style = ArtVennDesign.type("body"))
    }
}

@Composable
private fun Counter(current: Int, total: Int, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    Text(
        text = stringResource(R.string.detail_carousel_counter, current, total),
        color = colors.getValue("paper-light"),
        style = ArtVennDesign.type("metadata").copy(fontFeatureSettings = "tnum"),
        modifier = modifier
            .padding(CounterInset)
            .background(colors.getValue("overlay"), RoundedCornerShape(ArtVennDesign.radii.getValue("full")))
            .padding(horizontal = CounterPaddingInline, vertical = CounterPaddingBlock),
    )
}

@Composable
private fun MissingMedia() {
    val colors = ArtVennDesign.colors
    val secondary = colors.getValue("text-secondary")
    val label = stringResource(R.string.detail_media_label)
    Box(Modifier.padding(horizontal = ContentInline)) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = MissingMinHeight)
                .background(colors.getValue("background-surface"), RoundedCornerShape(MissingRadius))
                .semantics {
                    contentDescription = label
                    isTraversalGroup = true
                },
            verticalArrangement = Arrangement.spacedBy(StateGap, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(ArtVennIcons.Image, contentDescription = null, tint = secondary, modifier = Modifier.size(StateIcon))
            Text(stringResource(R.string.media_missing), color = secondary, style = ArtVennDesign.type("body"))
        }
    }
}
