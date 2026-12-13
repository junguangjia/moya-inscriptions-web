package com.artvenn.app.detail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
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
import com.artvenn.app.discussion.CalligraphyColophonPresentation
import com.artvenn.app.media.ImageFraming
import com.artvenn.app.media.ImageSlotState
import com.artvenn.app.media.MediaFallback
import com.artvenn.app.media.PostImageStage
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.CatalogDetailPresentation
import com.artvenn.reading.DetailReadingSection
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.readingSections
import com.artvenn.reading.PostImage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// The Calligraphy Detail (default phone composition, M23, M24): apps/web/features/detail/
// calligraphy-detail-layout.tsx with catalog-detail.module.css: width min(100%, 760 px)
// (--yoyi-container-reading), grid gap --yoyi-space-4, no inline padding, 52 px below. The media
// stage is the post stage (FeedPostStage, imageFit contain); without media the missing box (4:3).
// The 详情与评论 navigation is sticky under the header: two equal columns, min-height 48 px,
// padding 0 12 px, weight 650, text-secondary, the pressed button text-primary with a 3 px seal-red
// bar at 28 % insets, page background, 1 px border-subtle rule. The tabs scroll to the
// prose or the colophon in the same reading strip. The actions slot (.calligraphyActions,
// padding-inline --yoyi-space-5) sits between media and navigation.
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
internal fun CalligraphyDetail(
    detail: CatalogDetailPresentation,
    viewerMediaId: String?,
    onOpenViewer: (String) -> Unit,
    colophon: (@Composable (Boolean) -> CalligraphyColophonPresentation)? = null,
    openColophon: Boolean = false,
) {
    val list = rememberLazyListState()
    val strip = rememberLazyListState()
    var approached by rememberSaveable(detail.id) { mutableStateOf(openColophon) }
    val folio = colophon?.invoke(approached)
    val pager = stagePager(detail.media.map { it.id }, viewerMediaId)
    val target = remember(detail.id) { ContentTarget(ContentTargetType.CATALOG, detail.id) }
    val actions = hasDetailActions(target)
    // The navigation's index in the list: after the media and, when present, the actions slot.
    val navigationItem = if (actions || folio != null) 2 else 1
    val sections = remember(detail) { detail.readingSections() }
    val navigation = rememberCalligraphyReadingNavigation(list, strip, navigationItem, folio, openColophon, sections) { approached = true }
    val sectionGap = ArtVennDesign.spacing.getValue(4)
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = list,
            contentPadding = PaddingValues(bottom = ContentBottom),
            modifier = Modifier.widthIn(max = ReadingWidth).fillMaxSize().testTag(CALLIGRAPHY_DETAIL_TAG),
        ) {
            item(key = "media", contentType = "media") {
                Column {
                    CalligraphyMedia(detail, pager, viewerMediaId != null, onOpenViewer)
                    Spacer(Modifier.height(sectionGap))
                }
            }
            if (actions || folio != null) {
                item(key = "actions", contentType = "actions") {
                    Column {
                        DetailContentActions(target, detail.title, FeedLayout.SINGLE,
                            Modifier.padding(horizontal = ArtVennDesign.spacing.getValue(5)), onComment = navigation.onComments)
                        Spacer(Modifier.height(sectionGap))
                    }
                }
            }
            stickyHeader(key = "navigation", contentType = "navigation") {
                StickyReadingNavigation(navigation)
            }
            item(key = "strip", contentType = "strip") {
                VerticalReadingStrip(stripBlocks(detail), strip, colophon = folio, navigation = navigation,
                    onColophonAnchor = navigation.onAnchor, onColophonApproached = { approached = true })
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

internal class CalligraphyReadingNavigation(
    val onInformation: () -> Unit,
    val onComments: (() -> Unit)?,
    val commentsSelected: Boolean,
    val onAnchor: (Int) -> Unit,
    val directory: ReadingDirectory,
    val motion: DirectoryMotion,
    val onSection: (DetailReadingSection) -> Unit,
)

/** The controls move the outer scroll and the shared prose/colophon strip together. */
@Composable
internal fun rememberCalligraphyReadingNavigation(
    list: LazyListState,
    strip: LazyListState,
    navigationItem: Int,
    folio: CalligraphyColophonPresentation?,
    initiallyOpen: Boolean,
    sections: List<DetailReadingSection>,
    onApproach: () -> Unit,
): CalligraphyReadingNavigation {
    val scope = rememberCoroutineScope()
    val reduced = ArtVennDesign.reducedMotion
    var anchor by remember { mutableIntStateOf(-1) }
    var opened by rememberSaveable { mutableStateOf(false) }
    var jumped by rememberSaveable { mutableStateOf(false) }
    var observed by rememberSaveable { mutableStateOf(false) }
    val directory = remember(strip, sections) { ReadingDirectory(sections, strip) }
    DisposableEffect(directory) { onDispose { directory.release() } }
    val selected by remember(strip) { derivedStateOf { anchor >= 0 && strip.firstVisibleItemIndex >= anchor } }
    val motion = directoryMotion(directory.available && selected)
    suspend fun revealReading() {
        list.scrollToItem(navigationItem)
    }
    suspend fun revealCommentAnchor(): Int {
        directory.release()
        // The icon can be used before the LazyColumn has composed the reading strip.
        revealReading()
        return snapshotFlow { anchor }.first { it >= 0 }
    }
    suspend fun scrollReading(index: Int) {
        if (reduced) strip.scrollToItem(index) else strip.animateScrollToItem(index)
    }
    val onLocated = folio?.onLocated
    LaunchedEffect(initiallyOpen, folio != null, folio?.highlightOffset, onLocated != null) {
        if (!initiallyOpen || folio == null) return@LaunchedEffect
        val offset = folio.highlightOffset
        if (offset != null && !jumped) {
            strip.scrollToItem(revealCommentAnchor() + offset)
            jumped = true
            opened = true
        } else if (!opened) {
            strip.scrollToItem(revealCommentAnchor())
            opened = true
        }
        if (jumped && !observed && onLocated != null) {
            onLocated()
            observed = true
        }
    }
    val published = folio?.publishedReveal
    LaunchedEffect(published?.id, published?.offset) {
        if (published != null) {
            scrollReading(revealCommentAnchor() + published.offset)
            published.onRevealed()
        }
    }
    return CalligraphyReadingNavigation(
        onInformation = {
            directory.release()
            scope.launch {
                revealReading()
                scrollReading(0)
            }
        },
        onComments = if (folio != null) ({
            onApproach()
            scope.launch { scrollReading(revealCommentAnchor()) }
        }) else null,
        commentsSelected = selected,
        onAnchor = { anchor = it },
        directory = directory,
        motion = motion,
        onSection = { section ->
            directory.jumpTo(section, scope, { revealReading() }, { scrollReading(it) })
        },
    )
}

@Composable
internal fun ReadingNavigation(
    onInformation: () -> Unit,
    onComments: (() -> Unit)? = null,
    commentsSelected: Boolean = false,
) {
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
        NavigationButton(
            stringResource(R.string.discussion_title), commentsSelected, onComments, Modifier.weight(1f),
        )
        NavigationButton(stringResource(R.string.detail_reading_information), pressed = !commentsSelected,
            onClick = onInformation, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun NavigationButton(text: String, pressed: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = ArtVennDesign.colors
    val seal = colors.getValue("seal-red")
    Box(
        modifier
            .heightIn(min = NavigationMinHeight)
            .clickable(enabled = onClick != null, role = Role.Button, onClick = { onClick?.invoke() })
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
            color = colors.getValue(if (pressed) "text-primary" else "text-secondary")
                .let { if (onClick == null) it.copy(alpha = 0.45f) else it },
            style = ArtVennDesign.type("body").copy(fontWeight = FontWeight(650)),
        )
    }
}
