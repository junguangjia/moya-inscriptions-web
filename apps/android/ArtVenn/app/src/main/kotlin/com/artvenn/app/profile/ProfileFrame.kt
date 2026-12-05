package com.artvenn.app.profile

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.artvenn.reading.ProfileCover
import com.artvenn.reading.ProfileCoverLayout
import com.artvenn.reading.ProfileCoverMeasure
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The profile page's scroll position over its cover (the Web's `scrollTop` while the collections
 * rest at their top): [top] runs from 0 (the whole cover) to the layout's collapse (the tabs pinned
 * under the top bar). The collections' own scroll lives in each tab's grid; the two meet through
 * [connection] (the cover collapses before a grid scrolls forward and opens after it reaches its
 * top), so per-tab body offsets survive tab switches and the summary's 资料 round trip. [header]
 * drags and flings the cover itself. A layout change never reopens a collapsed cover.
 */
@Stable
internal class ProfileScroll(initialTop: Float, private val restoredCollapsed: Boolean) {
    var top by mutableFloatStateOf(initialTop)
        private set

    /** The cover's layout from the latest measurement, or null before the first. */
    var layout by mutableStateOf<ProfileCoverLayout?>(null)
        private set

    /** The cover rests collapsed: the tabs are pinned under the top bar. */
    val collapsed: Boolean get() = layout?.let { top >= it.collapse - 1f } ?: restoredCollapsed

    /** Drags of the cover, the tabs and the photo; positive deltas open the cover. */
    val header: ScrollableState = ScrollableState { delta ->
        val limit = layout?.collapse ?: return@ScrollableState 0f
        val old = top
        top = (top - delta).coerceIn(0f, limit)
        old - top
    }

    val connection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
            if (available.y < 0f) Offset(0f, header.dispatchRawDelta(available.y)) else Offset.Zero

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (available.y > 0f) Offset(0f, header.dispatchRawDelta(available.y)) else Offset.Zero
    }

    /** Applies a new measurement: a collapsed cover stays collapsed; otherwise the position is kept within range. */
    fun update(next: ProfileCoverLayout) {
        val previous = layout
        if (previous == next) return
        val keepCollapsed = if (previous == null) restoredCollapsed else top >= previous.collapse - 1f
        layout = next
        top = if (keepCollapsed) next.collapse else top.coerceIn(0f, next.collapse)
    }

    /** Moves the cover to [target], smoothly unless [instant] (reduced motion, the summary's jump to the top). */
    suspend fun moveTo(target: Float, instant: Boolean) {
        val delta = top - target
        if (delta == 0f) return
        if (instant) header.scroll { scrollBy(delta) } else header.animateScrollBy(delta)
    }

    companion object {
        val Saver = listSaver<ProfileScroll, Any>(
            save = { listOf(it.top, it.collapsed) },
            restore = { ProfileScroll(it[0] as Float, it[1] as Boolean) },
        )
    }
}

/** The fixed geometry the cover measurement needs, in pixels (from author-profile and its styles). */
internal data class ProfileFrameMetrics(
    val photo: Boolean,
    val reading: Boolean,
    val bar: Dp,
    /** The identity panel's top padding: the avatar row's offset in it. */
    val headTop: Dp,
    /** The panel's bottom padding less PIN_GAP. */
    val pinShift: Dp,
    /** `--yoyi-space-9`. */
    val footGap: Dp,
    /** The scroll hint's distance from the cover's bottom. */
    val hintBottom: Dp,
    /** The fixed navigation dock present on the primary user page. */
    val coverBottomInset: Dp,
)

/** The photo's share of the viewport below the top bar (`padding-top: calc(header + 36svh)`). */
private const val PHOTO_TOP_SHARE = 0.36f

/**
 * The profile page: [cover] (the photo layer, as tall as the cover, held at the top while the
 * identity rises over it), [panel] (the identity, at the cover's bottom), [tabs] (pinned under the
 * top bar once the cover collapses), [pager] (the collections, exactly filling what remains below
 * the pinned tabs) and [hint] (the scroll hint at the cover's foot). With a photo the cover fills
 * the viewport, its identity starting 36 % below the bar; without one it is the bar's height and
 * the identity. Scrolling moves the pieces at placement only.
 */
@Composable
internal fun ProfileFrame(
    scroll: ProfileScroll,
    metrics: ProfileFrameMetrics,
    cover: @Composable () -> Unit,
    panel: @Composable () -> Unit,
    tabs: @Composable () -> Unit,
    pager: @Composable () -> Unit,
    hint: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onMeasured: ((width: Int, cover: Int, panelTop: Int) -> Unit)? = null,
) {
    Layout(
        contents = listOf(cover, panel, tabs, pager, hint),
        modifier = modifier.nestedScroll(scroll.connection).clipToBounds(),
    ) { (coverMeasurables, panelMeasurables, tabsMeasurables, pagerMeasurables, hintMeasurables), constraints ->
        val width = constraints.maxWidth
        val height = if (constraints.hasBoundedHeight) constraints.maxHeight else 0
        val bar = metrics.bar.roundToPx()
        val loose = Constraints(minWidth = width, maxWidth = width)
        val panels = panelMeasurables.map { it.measure(loose) }
        val panelHeight = panels.maxOfOrNull { it.height } ?: 0
        val section = if (metrics.photo) {
            max(height, bar + (height * PHOTO_TOP_SHARE).roundToInt() + panelHeight)
        } else {
            bar + panelHeight
        }
        val panelTop = section - panelHeight
        val tabPlaceables = tabsMeasurables.map { it.measure(Constraints.fixedWidth(width)) }
        val tabsHeight = tabPlaceables.maxOfOrNull { it.height } ?: 0
        val measured = ProfileCover.layout(
            ProfileCoverMeasure(
                photo = metrics.photo,
                reading = metrics.reading,
                coverHeight = section.toFloat(),
                barHeight = bar.toFloat(),
                panelTop = panelTop.toFloat(),
                headTop = metrics.headTop.toPx(),
                pinShift = metrics.pinShift.toPx(),
                tabsHeight = tabsHeight.toFloat(),
                viewport = height.toFloat(),
                footGap = metrics.footGap.toPx(),
            ),
        )
        val dockedCover = metrics.photo && metrics.coverBottomInset > 0.dp
        // Short windows and longer introductions need an intermediate scroll position
        // so the owner can read the full identity above the dock before it collapses.
        val layout = if (dockedCover && section > height) measured.copy(snap = false) else measured
        scroll.update(layout)
        onMeasured?.invoke(width, section, panelTop)
        val pinnedTabs = section - layout.collapse.roundToInt()
        val pagerHeight = max(0, height - pinnedTabs - tabsHeight)
        val pagers = pagerMeasurables.map { it.measure(Constraints.fixed(width, pagerHeight)) }
        val covers = coverMeasurables.map { it.measure(Constraints.fixed(width, section)) }
        val hints = hintMeasurables.map { it.measure(Constraints(maxWidth = width)) }
        val hintBottom = metrics.hintBottom.roundToPx()
        layout(width, height) {
            val top = scroll.top.coerceIn(0f, layout.collapse)
            val offset = top.roundToInt()
            val shift = ProfileCover.photoShift(layout, top).roundToInt()
            covers.forEach { it.place(0, -shift) }
            pagers.forEach { it.place(0, section - offset + tabsHeight) }
            panels.forEach { it.place(0, panelTop - offset) }
            val hintEdge = if (dockedCover) minOf(height, section - offset) else section - offset
            hints.forEach { it.place((width - it.width) / 2, hintEdge - hintBottom - it.height) }
            tabPlaceables.forEach { it.place(0, section - offset) }
        }
    }
}
