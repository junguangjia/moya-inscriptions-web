package com.artvenn.app.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.app.actions.DetailContentActions
import com.artvenn.app.actions.hasDetailActions
import com.artvenn.app.actions.rememberDetailDoubleTap
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageSlotState
import com.artvenn.app.media.MediaFallback
import com.artvenn.app.media.PostImageStage
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.CatalogDetailPresentation
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.PostImage
import kotlinx.coroutines.launch

// The Calligraphy Detail (default phone composition, M23, M24): apps/web/features/detail/
// calligraphy-detail-layout.tsx with catalog-detail.module.css: width min(100%, 760 px)
// (--yoyi-container-reading), grid gap --yoyi-space-4, no inline padding, 52 px below. The media
// stage is the post stage (FeedPostStage, imageFit contain); without media the missing box (4:3).
// The 详情与评论 navigation is sticky under the header: two equal columns, min-height 48 px,
// padding 0 12 px, weight 650, text-secondary, the pressed button text-primary with a 3 px seal-red
// bar at 28 % insets, page background, 1 px border-subtle rule. A1 ruling 1: there are no colophons,
// so the 评论 button is absent (its column stays empty) and 详情 keeps its place on the right. The
// actions slot (.calligraphyActions, padding-inline --yoyi-space-5) between the media and the
// navigation holds the guest's content actions (N13); the 帖子 section is A5.
private val ReadingWidth = 760.dp
private val ContentBottom = 52.dp
private val NavigationMinHeight = 48.dp
private val NavigationPadding = 12.dp
private val PressedBar = 3.dp
private const val PRESSED_BAR_INSET = 0.28f
private val Rule = 1.dp
private const val MISSING_RATIO = 4f / 3f

const val CALLIGRAPHY_DETAIL_TAG: String = "detail-calligraphy"


@Composable
internal fun CalligraphyDetail(detail: CatalogDetailPresentation, viewerMediaId: String?, onOpenViewer: (String) -> Unit) {
    val list = rememberLazyListState()
    val strip = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val reducedMotion = ArtVennDesign.reducedMotion
    val pager = stagePager(detail.media.map { it.id }, viewerMediaId)
    val target = remember(detail.id) { ContentTarget(ContentTargetType.CATALOG, detail.id) }
    val actions = hasDetailActions(target)
    // The navigation's index in the list: after the media and, when present, the actions slot.
    val navigationItem = if (actions) 2 else 1
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(bottom = ContentBottom),
            verticalArrangement = Arrangement.spacedBy(ArtVennDesign.spacing.getValue(4)),
            modifier = Modifier.widthIn(max = ReadingWidth).fillMaxSize().testTag(CALLIGRAPHY_DETAIL_TAG),
        ) {
            item(key = "media", contentType = "media") {
                CalligraphyMedia(detail, pager, viewerMediaId != null, onOpenViewer)
            }
            if (actions) {
                item(key = "actions", contentType = "actions") {
                    DetailContentActions(target, detail.title, FeedLayout.SINGLE, Modifier.padding(horizontal = ArtVennDesign.spacing.getValue(5)))
                }
            }
            stickyHeader(key = "navigation", contentType = "navigation") {
                ReadingNavigation(
                    onInformation = {
                        // 详情: the strip back to its start (the right edge), then the reading region
                        // revealed just under the header.
                        scope.launch {
                            if (reducedMotion) strip.scrollToItem(0) else strip.animateScrollToItem(0)
                            if (reducedMotion) list.scrollToItem(navigationItem) else list.animateScrollToItem(navigationItem)
                        }
                    },
                )
            }
            item(key = "strip", contentType = "strip") {
                VerticalReadingStrip(detail, strip)
            }
        }
    }
}

/**
 * The stage's pager over the images [ids], saved with the layer; it follows the Viewer above to
 * its current image.
 */
@Composable
internal fun stagePager(ids: List<String>, viewerMediaId: String?): PagerState? {
    if (ids.size < 2) return null
    val pager = rememberPagerState(0) { ids.size }
    LaunchedEffect(viewerMediaId, ids) {
        val index = ids.indexOf(viewerMediaId)
        if (index >= 0 && pager.currentPage != index) pager.scrollToPage(index)
    }
    return pager
}

@Composable
private fun CalligraphyMedia(detail: CatalogDetailPresentation, pager: PagerState?, viewerOpen: Boolean, onOpenViewer: (String) -> Unit) {
    if (detail.media.isEmpty()) {
        MediaFallback(ImageSlotState.MISSING, detail.title, Modifier.fillMaxWidth().aspectRatio(MISSING_RATIO))
        return
    }
    val images = remember(detail.media) { detail.media.map { PostImage(it.id, it.responsive, it.placeholderColor, feed = null) } }
    PostImageStage(
        images = images,
        pager = pager,
        // imageFit="contain": a Detail image is always shown whole.
        framingOf = { _, _ -> ImageFraming.Contain },
        labelOf = { detail.media[it].alt },
        onOpenViewer = { _, mediaId -> onOpenViewer(mediaId) },
        // The stage's double tap likes (B23); a guest's opens the sign-in layer.
        doubleTap = rememberDetailDoubleTap(remember(detail.id) { ContentTarget(ContentTargetType.CATALOG, detail.id) }),
        viewerOpen = viewerOpen,
    )
}

/** The sticky 详情与评论 navigation with only 详情 (the 评论 column stays empty, A1 ruling 1). */
@Composable
internal fun ReadingNavigation(onInformation: () -> Unit) {
    val colors = ArtVennDesign.colors
    val rule = colors.getValue("border-subtle")
    val label = stringResource(R.string.detail_reading_navigation)
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.getValue("background-page"))
            .drawBehind {
                val y = size.height - Rule.toPx() / 2f
                drawLine(rule, Offset(0f, y), Offset(size.width, y), Rule.toPx())
            }
            .semantics {
                contentDescription = label
                isTraversalGroup = true
            },
    ) {
        // The 评论 column (absent in A1), then 详情.
        Box(Modifier.weight(1f))
        NavigationButton(stringResource(R.string.detail_reading_information), pressed = true, onClick = onInformation, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun NavigationButton(text: String, pressed: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val seal = colors.getValue("seal-red")
    Box(
        modifier
            .heightIn(min = NavigationMinHeight)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { toggleableState = if (pressed) ToggleableState.On else ToggleableState.Off }
            .drawBehind {
                if (pressed) {
                    val inset = size.width * PRESSED_BAR_INSET
                    val bar = PressedBar.toPx()
                    drawRoundRect(seal, Offset(inset, size.height - bar), Size(size.width - inset * 2, bar), CornerRadius(bar / 2f))
                }
            }
            .padding(horizontal = NavigationPadding),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = colors.getValue(if (pressed) "text-primary" else "text-secondary"),
            style = ArtVennDesign.type("body").copy(fontWeight = FontWeight(650)),
        )
    }
}
