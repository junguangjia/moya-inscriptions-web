package com.artvenn.app.discover

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.artvenn.app.catalog.MasonrySlot
import com.artvenn.app.catalog.cardCoverFrame
import com.artvenn.app.media.DISCOVER_LOOK_AHEAD_COUNT
import com.artvenn.app.media.DiscoverImageLookAhead
import com.artvenn.app.media.DiscoverImageLookAheadEffect
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.InlineImageFrame
import com.artvenn.app.media.InlinePrefetchTarget
import com.artvenn.app.media.LocalDiscoverPrefetchEnabled
import com.artvenn.app.media.LocalImagePipeline
import com.artvenn.app.media.LocalOwnerWorkImageReader
import com.artvenn.designsystem.ArtVennCardDefaults
import com.artvenn.model.ContentCard
import com.artvenn.reading.DiscoverEntry
import com.artvenn.reading.DiscoverRow
import com.artvenn.reading.FeedLayout
import com.artvenn.reading.FeedPostMedia
import com.artvenn.reading.FeedSlides
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
private fun postWidthOffset(padding: PaddingValues): Int {
    val direction = LocalLayoutDirection.current
    return with(LocalDensity.current) {
        ArtVennCardDefaults.PostBleed.roundToPx() * 2 -
            padding.calculateLeftPadding(direction).roundToPx() - padding.calculateRightPadding(direction).roundToPx()
    }
}

/** Every page uses the first slide's stage size and its own crop, just like PostImageStage. */
internal fun discoverPostTarget(card: ContentCard, width: Int, page: Int = 0): InlinePrefetchTarget? {
    if (width <= 0) return null
    val images = FeedPostMedia.images(card)
    val image = images.getOrNull(page) ?: return null
    val media = ImageMedia(image.id, image.responsive, image.placeholderColor)
    val first = images.first().responsive
    val ratio = FeedSlides.stageAspect(first.width.toDouble(), first.height.toDouble())
    val height = (width / (1.0 / ratio).toFloat()).roundToInt()
    return InlinePrefetchTarget(media, InlineImageFrame(width, height, postFraming(image, ratio), discoverPost = true))
}

/**
 * Start from the feed's accepted cards, before the nested rows have finished composing.
 * Do not read a raw snapshot, advance the queue or guess the screen width.
 */
@Composable
internal fun DiscoverLeadImage(
    model: DiscoverViewModel,
    list: LazyListState,
    width: State<Int>,
    padding: PaddingValues,
) {
    if (!LocalDiscoverPrefetchEnabled.current) return
    val handle = LocalImagePipeline.current ?: return
    val offset = postWidthOffset(padding)
    val ownerIds = LocalOwnerWorkImageReader.current?.mediaIds.orEmpty()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, list, handle, offset, ownerIds, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val registration = Any()
            var priming = false
            try {
                val viewport = snapshotFlow { if (list.restsAtTop() && width.value > 0) width.value + offset else 0 }
                combine(viewport, model.state) { pixels, state ->
                    if (pixels == 0 || !state.restored || state.layout != FeedLayout.SINGLE || state.feed.failure != null) null
                    else state.feed.entries.firstOrNull()?.card?.let { discoverPostTarget(it, pixels) }
                        ?.takeUnless { it.media.id in ownerIds }
                }.distinctUntilChanged().collect { target ->
                    if (!priming && (target == null || !model.claimLaunchImage())) return@collect
                    priming = target != null
                    handle.value.setLookAhead(DiscoverImageLookAhead.LEAD, registration, listOfNotNull(target))
                }
            } finally {
                if (handle.isInitialized()) handle.value.setLookAhead(DiscoverImageLookAhead.LEAD, registration, emptyList())
            }
        }
    }
}

/** The leading gallery and upcoming posts are determined from measured viewport overlap. */
internal data class DiscoverPostWindow(val primaryKey: String?, val nextCards: List<ContentCard>, val stageWidth: Int)

@Composable
internal fun rememberDiscoverPostWindow(
    state: LazyListState,
    rows: List<DiscoverRow<DiscoverEntry>>,
    padding: PaddingValues,
): State<DiscoverPostWindow?> {
    val widthOffset = postWidthOffset(padding)
    return remember(state, rows, widthOffset) {
        derivedStateOf(structuralEqualityPolicy()) {
            val layout = state.layoutInfo
            val stageWidth = layout.viewportSize.width + widthOffset
            if (layout.totalItemsCount != rows.size + 1 || stageWidth <= 0) return@derivedStateOf null
            var primary: LazyListItemInfo? = null
            var primaryHeight = 0
            for (item in layout.visibleItemsInfo) {
                val overlap = visibleHeight(item.offset, item.size, layout.viewportStartOffset, layout.viewportEndOffset)
                if (overlap <= 0) continue
                if (overlap > primaryHeight) {
                    primary = item
                    primaryHeight = overlap
                }
            }
            // A sliver of the following author header does not mean its photo is on screen.
            val lead = primary ?: return@derivedStateOf null
            val primaryRow = rows.getOrNull(lead.index) as? DiscoverRow.Card
            val primaryKey = primaryRow?.item?.key?.takeIf { lead.key == "card:$it" }
            val next = nextDiscoverCards(rows, lead.index, lead.key)
            DiscoverPostWindow(primaryKey, next.map { it.value }, stageWidth)
        }
    }
}

@Composable
internal fun DiscoverPostLookAhead(active: Boolean, window: State<DiscoverPostWindow?>) {
    if (!active) return
    val next = window.value
    val targets = remember(next?.nextCards, next?.stageWidth) {
        if (next == null) return@remember emptyList()
        buildList<InlinePrefetchTarget> {
            for (card in next.nextCards) {
                add(discoverPostTarget(card, next.stageWidth) ?: break)
            }
            // A vertical swipe can turn into a horizontal one before the next gallery
            // becomes primary. Only the very next post gets this idle-time slot.
            val cover = firstOrNull() ?: return@buildList
            discoverPostTarget(next.nextCards.first(), next.stageWidth, page = 1)?.let {
                add(it.copy(afterCoverId = cover.media.id))
            }
        }
    }
    DiscoverImageLookAheadEffect(DiscoverImageLookAhead.FEED, targets)
}

@Composable
internal fun DiscoverCardLookAhead(
    active: Boolean,
    state: LazyStaggeredGridState,
    rows: List<DiscoverRow<DiscoverEntry>>,
    slotForItem: (Int) -> MasonrySlot?,
) {
    if (!active) return
    val slot by rememberUpdatedState(slotForItem)
    val next by remember(state, rows) {
        derivedStateOf(structuralEqualityPolicy()) {
            val layout = state.layoutInfo
            if (layout.totalItemsCount != rows.size + 1) return@derivedStateOf emptyList()
            val lastVisible = layout.visibleItemsInfo.asSequence()
                .filter { visibleHeight(it.offset.y, it.size.height, layout.viewportStartOffset, layout.viewportEndOffset) > 0 }
                .maxByOrNull { it.index } ?: return@derivedStateOf emptyList()
            buildList {
                for (card in nextDiscoverCards(rows, lastVisible.index, lastVisible.key)) {
                    val geometry = slot(card.index)?.takeIf { it.widthPx > 0 } ?: break
                    add(card.value to geometry)
                }
            }
        }
    }
    val targets = remember(next) {
        buildList {
            for ((card, geometry) in next) {
                val cover = card.media ?: break
                val media = ImageMedia.of(cover)
                add(InlinePrefetchTarget(media, cardCoverFrame(media, cover.feed, geometry.widthPx, geometry.span)))
            }
        }
    }
    DiscoverImageLookAheadEffect(DiscoverImageLookAhead.FEED, targets)
}

private fun visibleHeight(top: Int, height: Int, viewportStart: Int, viewportEnd: Int): Int =
    minOf(top + height, viewportEnd) - maxOf(top, viewportStart)

/** Step over structural rows only. A text-only next post does not warrant looking any farther. */
private fun nextDiscoverCards(
    rows: List<DiscoverRow<DiscoverEntry>>,
    lastIndex: Int,
    lastKey: Any,
): List<IndexedValue<ContentCard>> {
    val row = rows.getOrNull(lastIndex) ?: return emptyList()
    // The visible layout can still describe the preceding set of rows after a queue refresh.
    if (lastKey != "card:${discoverRowKey(row)}") return emptyList()
    return buildList {
        for (index in lastIndex + 1 until rows.size) {
            val next = rows[index]
            if (next is DiscoverRow.Card) add(IndexedValue(index, next.item.card))
            if (size == DISCOVER_LOOK_AHEAD_COUNT) break
        }
    }
}
