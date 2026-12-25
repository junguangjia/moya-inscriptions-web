package com.artvenn.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

/** An icon of an animated top tab. */
public sealed interface ArtVennTabIcon {
    @Immutable
    public class Vector(public val image: ImageVector) : ArtVennTabIcon

    /** The timeline glyph that builds with its tab's activation. */
    public data object Timeline : ArtVennTabIcon
}

/** One top tab: Home 发现/时间轴/碑刻/书帖 or 讨论 近闻/话题/专题 (labels from resources). */
@Immutable
public class ArtVennTopTab(
    public val key: String,
    public val label: String,
    public val icon: ArtVennTabIcon? = null,
)

/** The Web's category icons for the Home and 讨论 tabs. */
public object ArtVennTabIcons {
    public val Timeline: ArtVennTabIcon = ArtVennTabIcon.Timeline
    public val Inscriptions: ArtVennTabIcon by lazy { ArtVennTabIcon.Vector(ArtVennIcons.Inscriptions) }
    public val Calligraphy: ArtVennTabIcon by lazy { ArtVennTabIcon.Vector(ArtVennIcons.Calligraphy) }
    public val News: ArtVennTabIcon by lazy { ArtVennTabIcon.Vector(ArtVennIcons.News) }
    public val Threads: ArtVennTabIcon by lazy { ArtVennTabIcon.Vector(ArtVennIcons.Discussion) }
    public val Topics: ArtVennTabIcon by lazy { ArtVennTabIcon.Vector(ArtVennIcons.AcademicCap) }
}

// apps/web/features/shell/animated-top-tabs.module.css (1 px = 1 dp).
private val TabMinHeight = 48.dp
private val TabPaddingVertical = 8.dp // --yoyi-space-3
private val TabPaddingHorizontal = 12.dp // --yoyi-space-4
private val TrackGap = 8.dp // --yoyi-space-3
private val IconSize = 20.dp
private val IconGap = 4.dp // --yoyi-space-2
private val IndicatorHeight = 3.dp

/** Pager position fed to the tabs: the progress when finite, else the selection, clamped. */
public fun topTabPosition(progress: Float, selectedIndex: Int, count: Int): Float {
    val last = max(0, count - 1).toFloat()
    return (if (progress.isFinite()) progress else selectedIndex.toFloat()).coerceIn(0f, last)
}

/**
 * The underline's left and width at [position], interpolated between the measured tabs on
 * either side (animated-top-tabs.tsx: L(floor) + (L(ceil) − L(floor)) × fraction, likewise
 * for the full button width).
 */
public fun topTabIndicator(lefts: IntArray, widths: IntArray, position: Float): Pair<Float, Float> {
    if (lefts.isEmpty() || widths.size != lefts.size) return 0f to 0f
    val low = floor(position).toInt().coerceIn(0, lefts.lastIndex)
    val high = ceil(position).toInt().coerceIn(0, lefts.lastIndex)
    val fraction = position - floor(position)
    val left = lefts[low] + (lefts[high] - lefts[low]) * fraction
    val width = widths[low] + (widths[high] - widths[low]) * fraction
    return left to width
}

/** A tab's activation at [position]: 1 when selected, falling to 0 one tab away. */
public fun topTabActivation(index: Int, position: Float): Float = max(0f, 1f - abs(index - position))

/**
 * The Web's AnimatedTopTabs: centered tabs, an icon slot that opens with each tab's
 * activation, and a 3 dp seal-red underline whose left and width interpolate between the
 * measured tabs. [progress] is the pager position read frame by frame in the layout phase,
 * so following the finger recomposes nothing.
 */
@Composable
public fun ArtVennTopTabs(
    tabs: List<ArtVennTopTab>,
    selectedIndex: Int,
    progress: () -> Float,
    onSelect: (Int) -> Unit,
    tabListLabel: String,
    modifier: Modifier = Modifier,
    compactWhenNarrow: Boolean = false,
) {
    val reducedMotion = ArtVennDesign.reducedMotion
    val currentProgress by rememberUpdatedState(progress)
    val position = { topTabPosition(currentProgress(), selectedIndex, tabs.size) }
    val colors = ArtVennDesign.colors
    val indicatorColor = colors.getValue("seal-red")
    val scroll = rememberScrollState()
    val settled by remember(selectedIndex) {
        derivedStateOf { abs(position() - selectedIndex) < 0.0001f }
    }
    val geometry = remember { TrackGeometry() }

    BoxWithConstraints(modifier) {
        val viewport = constraints.maxWidth
        // A filter alongside Messages reduces the available track width. Give up gaps and
        // excess label padding before falling back to scrolling, never the 48 dp targets.
        val compact = compactWhenNarrow && maxWidth < 268.dp
        val horizontalPadding = when {
            !compact -> TabPaddingHorizontal
            maxWidth < 222.dp -> ArtVennDesign.spacing.getValue(2)
            maxWidth < 242.dp -> ArtVennDesign.spacing.getValue(3)
            else -> TabPaddingHorizontal
        }
        LaunchedEffect(selectedIndex, settled, viewport, compactWhenNarrow) {
            // Reveal the selected tab inside the strip only after the swipe settles.
            if (!settled) return@LaunchedEffect
            // The filter may appear in the same commit that selects the last tab. Let
            // the resized layout publish that tab's new bounds before revealing it.
            if (compactWhenNarrow) withFrameNanos { }
            val left = geometry.left(selectedIndex) ?: return@LaunchedEffect
            val right = left + (geometry.width(selectedIndex) ?: 0)
            val target = when {
                left < scroll.value -> left
                right > scroll.value + viewport -> right - viewport
                else -> return@LaunchedEffect
            }
            if (reducedMotion) scroll.scrollTo(target) else scroll.animateScrollTo(target)
        }
        Layout(
            modifier = Modifier
                .horizontalScroll(scroll)
                .semantics { contentDescription = tabListLabel }
                .selectableGroup(),
            content = {
                tabs.forEachIndexed { index, tab ->
                    TopTab(
                        tab = tab,
                        horizontalPadding = horizontalPadding,
                        selected = index == selectedIndex,
                        activation = { topTabActivation(index, position()) },
                        reducedMotion = reducedMotion,
                        onClick = { onSelect(index) },
                    )
                }
                Box(
                    Modifier
                        .background(indicatorColor, RoundedCornerShape(ArtVennDesign.radii.getValue("full"))),
                )
            },
        ) { measurables, constraints ->
            val gap = if (compact) 0 else TrackGap.roundToPx()
            val tabPlaceables = measurables.dropLast(1).map {
                it.measure(Constraints(minHeight = constraints.minHeight))
            }
            val total = tabPlaceables.sumOf { it.width } + gap * max(0, tabPlaceables.size - 1)
            val trackWidth = max(total, viewport)
            val height = tabPlaceables.maxOfOrNull { it.height } ?: 0
            var x = (trackWidth - total) / 2
            val lefts = IntArray(tabPlaceables.size)
            tabPlaceables.forEachIndexed { index, placeable ->
                lefts[index] = x
                x += placeable.width + gap
            }
            geometry.update(lefts, tabPlaceables.map { it.width }.toIntArray())
            val (indicatorLeft, indicatorWidth) =
                topTabIndicator(lefts, tabPlaceables.map { it.width }.toIntArray(), position())
            val indicatorHeight = IndicatorHeight.roundToPx()
            val indicator = measurables.last().measure(
                Constraints.fixed(max(0, indicatorWidth.roundToInt()), indicatorHeight),
            )
            layout(trackWidth, height) {
                tabPlaceables.forEachIndexed { index, placeable -> placeable.place(lefts[index], 0) }
                indicator.place(indicatorLeft.roundToInt(), height - indicatorHeight)
            }
        }
    }
}

private class TrackGeometry {
    private var lefts = IntArray(0)
    private var widths = IntArray(0)

    fun update(lefts: IntArray, widths: IntArray) {
        this.lefts = lefts
        this.widths = widths
    }

    fun left(index: Int): Int? = lefts.getOrNull(index)

    fun width(index: Int): Int? = widths.getOrNull(index)
}

@Composable
private fun TopTab(
    tab: ArtVennTopTab,
    horizontalPadding: Dp,
    selected: Boolean,
    activation: () -> Float,
    reducedMotion: Boolean,
    onClick: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val color = if (selected) colors.getValue("text-primary") else colors.getValue("text-secondary")
    val iconSlot = IconSize + IconGap
    Row(
        modifier = Modifier
            .defaultMinSize(minWidth = TabMinHeight, minHeight = TabMinHeight)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = horizontalPadding, vertical = TabPaddingVertical),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tab.icon != null) {
            // The slot width follows the activation in the layout phase; the icon scales
            // from its left edge and fades with it (animated-top-tabs.module.css .iconSlot).
            Box(
                Modifier
                    .layout { measurable, constraints ->
                        val width = (iconSlot.toPx() * activation()).roundToInt()
                        val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                        layout(width, placeable.height) { placeable.place(0, 0) }
                    }
                    .graphicsLayer {
                        val value = activation()
                        alpha = value
                        scaleX = value
                        scaleY = value
                        transformOrigin = TransformOrigin(0f, 0.5f)
                        clip = false
                    },
            ) {
                when (val icon = tab.icon) {
                    is ArtVennTabIcon.Vector -> Icon(
                        imageVector = icon.image,
                        contentDescription = null,
                        tint = color,
                        modifier = Modifier.size(IconSize),
                    )
                    // Under reduced motion the glyph is whole (styles.css sets
                    // --timeline-activation: 1); the slot still follows the tab.
                    ArtVennTabIcon.Timeline -> TimelineGlyph(
                        activation = if (reducedMotion) ({ 1f }) else activation,
                        color = color,
                        modifier = Modifier.size(IconSize),
                    )
                }
            }
        }
        Text(
            text = tab.label,
            color = color,
            style = ArtVennDesign.type("label").copy(lineHeight = 1.4.em, letterSpacing = 0.em),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip,
        )
    }
}
