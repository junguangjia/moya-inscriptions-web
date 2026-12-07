package com.artvenn.app.discover

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import com.artvenn.app.catalog.MasonrySlot
import com.artvenn.app.catalog.cardCoverFrame
import com.artvenn.app.media.DiscoverImageLookAhead
import com.artvenn.app.media.DiscoverImageLookAheadEffect
import com.artvenn.app.media.ImageMedia
import com.artvenn.app.media.InlineImageFrame
import com.artvenn.app.media.InlinePrefetchTarget
import com.artvenn.designsystem.ArtVennCardDefaults
import com.artvenn.model.ContentCard
import com.artvenn.reading.DiscoverEntry
import com.artvenn.reading.DiscoverRow
import com.artvenn.reading.FeedPostMedia
import com.artvenn.reading.FeedSlides
import kotlin.math.roundToInt

/** The leading gallery and the next post are determined from measured viewport overlap. */
internal data class DiscoverPostWindow(val primaryKey: String?, val nextCard: ContentCard?, val stageWidth: Int)

@Composable
internal fun rememberDiscoverPostWindow(
    state: LazyListState,
    rows: List<DiscoverRow<DiscoverEntry>>,
    padding: PaddingValues,
): State<DiscoverPostWindow?> {
    val direction = LocalLayoutDirection.current
    val widthOffset = with(LocalDensity.current) {
        ArtVennCardDefaults.PostBleed.roundToPx() * 2 -
            padding.calculateLeftPadding(direction).roundToPx() - padding.calculateRightPadding(direction).roundToPx()
    }
    return remember(state, rows, widthOffset) {
        derivedStateOf(structuralEqualityPolicy()) {
            val layout = state.layoutInfo
            val stageWidth = layout.viewportSize.width + widthOffset
            if (layout.totalItemsCount != rows.size + 1 || stageWidth <= 0) return@derivedStateOf null
            var primary: LazyListItemInfo? = null
            var primaryHeight = 0
            var last: LazyListItemInfo? = null
            for (item in layout.visibleItemsInfo) {
                val overlap = visibleHeight(item.offset, item.size, layout.viewportStartOffset, layout.viewportEndOffset)
                if (overlap <= 0) continue
                if (overlap > primaryHeight) {
                    primary = item
                    primaryHeight = overlap
                }
                if (last == null || item.index > last.index) last = item
            }
            val lastVisible = last ?: return@derivedStateOf null
            val primaryRow = primary?.let { rows.getOrNull(it.index) } as? DiscoverRow.Card
            val primaryKey = primaryRow?.item?.key?.takeIf { primary.key == "card:$it" }
            val next = nextDiscoverCard(rows, lastVisible.index, lastVisible.key)?.value
            DiscoverPostWindow(primaryKey, next, stageWidth)
        }
    }
}

@Composable
internal fun DiscoverPostLookAhead(active: Boolean, window: State<DiscoverPostWindow?>) {
    val next = if (active) window.value else null
    val target = remember(next?.nextCard, next?.stageWidth) {
        if (next == null) return@remember null
        val image = next.nextCard?.let(FeedPostMedia::images)?.firstOrNull() ?: return@remember null
        val media = ImageMedia(image.id, image.responsive, image.placeholderColor)
        val ratio = FeedSlides.stageAspect(media.responsive.width.toDouble(), media.responsive.height.toDouble())
        // Match the stage's AspectRatioModifier, including its Float ratio and pixel rounding.
        val height = (next.stageWidth / (1.0 / ratio).toFloat()).roundToInt()
        InlinePrefetchTarget(media, InlineImageFrame(next.stageWidth, height, postFraming(image, ratio)))
    }
    DiscoverImageLookAheadEffect(DiscoverImageLookAhead.FEED, target)
}

@Composable
internal fun DiscoverCardLookAhead(
    active: Boolean,
    state: LazyStaggeredGridState,
    rows: List<DiscoverRow<DiscoverEntry>>,
    slotForItem: (Int) -> MasonrySlot?,
) {
    val slot by rememberUpdatedState(slotForItem)
    val next by remember(state, rows) {
        derivedStateOf(structuralEqualityPolicy()) {
            val layout = state.layoutInfo
            if (layout.totalItemsCount != rows.size + 1) return@derivedStateOf null
            val lastVisible = layout.visibleItemsInfo.asSequence()
                .filter { visibleHeight(it.offset.y, it.size.height, layout.viewportStartOffset, layout.viewportEndOffset) > 0 }
                .maxByOrNull { it.index } ?: return@derivedStateOf null
            val card = nextDiscoverCard(rows, lastVisible.index, lastVisible.key) ?: return@derivedStateOf null
            val geometry = slot(card.index)?.takeIf { it.widthPx > 0 } ?: return@derivedStateOf null
            card.value to geometry
        }
    }
    val candidate = if (active) next else null
    val target = remember(candidate) {
        val (card, geometry) = candidate ?: return@remember null
        val cover = card.media ?: return@remember null
        val media = ImageMedia.of(cover)
        InlinePrefetchTarget(media, cardCoverFrame(media, cover.feed, geometry.widthPx, geometry.span))
    }
    DiscoverImageLookAheadEffect(DiscoverImageLookAhead.FEED, target)
}

private fun visibleHeight(top: Int, height: Int, viewportStart: Int, viewportEnd: Int): Int =
    minOf(top + height, viewportEnd) - maxOf(top, viewportStart)

/** Step over structural rows only. A text-only next post does not warrant looking any farther. */
private fun nextDiscoverCard(
    rows: List<DiscoverRow<DiscoverEntry>>,
    lastIndex: Int,
    lastKey: Any,
): IndexedValue<ContentCard>? {
    val row = rows.getOrNull(lastIndex) ?: return null
    // The visible layout can still describe the preceding set of rows after a queue refresh.
    if (lastKey != "card:${discoverRowKey(row)}") return null
    for (index in lastIndex + 1 until rows.size) {
        val next = rows[index]
        if (next is DiscoverRow.Card) return IndexedValue(index, next.item.card)
    }
    return null
}
