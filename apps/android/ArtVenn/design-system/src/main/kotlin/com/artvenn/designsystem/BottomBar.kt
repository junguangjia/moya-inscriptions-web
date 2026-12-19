package com.artvenn.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/** One destination in the Web primary navigation. */
@Immutable
public class ArtVennDestination(
    public val key: String,
    public val label: String,
    public val icon: ImageVector,
)

/** The Web's primary destination icons, in the Web order. */
public object ArtVennDestinationIcons {
    public val Home: ImageVector get() = ArtVennIcons.Home
    public val Discussion: ImageVector get() = ArtVennIcons.Discussion
    public val User: ImageVector get() = ArtVennIcons.User
}

// apps/web/features/shell/primary-bottom-navigation.module.css (phone).
internal val BarHeight = 60.dp
internal val BarMinimizedSize = 44.dp
private val DockMaxWidth = 600.dp
private val DockMaxWidthWithoutAction = 520.dp
private val DockGap = 10.dp
private val BarSideGap = 12.dp
private val BarBottomGap = 8.dp
private val NavPadding = 4.dp
private val EntryIcon = 23.dp
private val TabletBarHeight = 56.dp
private val TabletDockMaxWidth = 560.dp
private val TabletDockMaxWidthWithoutAction = 480.dp
private val TabletEntryIcon = 21.dp
private val DragThreshold = 8.dp

internal data class DockMeasure(val rail: Int, val action: Int, val gap: Int, val height: Int) {
    val width: Int get() = rail + gap + action
}

/** Both slots use the same collapsed bounds, baseline and center as the Web dock. */
internal fun measureDock(
    available: Int,
    expandedHeight: Int,
    compactHeight: Int,
    actionGap: Int,
    hasAction: Boolean,
    collapse: Float,
): DockMeasure {
    val progress = collapse.coerceIn(0f, 1f)
    val height = (expandedHeight + (compactHeight - expandedHeight) * progress).roundToInt()
    val gap = if (hasAction) minOf(actionGap, available) else 0
    val action = if (hasAction) minOf(height, ((available - gap) / 2).coerceAtLeast(0)) else 0
    val expandedRail = (available - gap - if (hasAction) expandedHeight else 0).coerceAtLeast(0)
    val compactRail = minOf(compactHeight, available - gap - action)
    val rail = (expandedRail + (compactRail - expandedRail) * progress).roundToInt()
        .coerceIn(0, available - gap - action)
    return DockMeasure(rail, action, gap, height)
}

internal fun dockDragIndex(start: Int, dx: Float, itemWidth: Float, count: Int, rtl: Boolean): Float {
    if (count < 1 || itemWidth <= 0f) return 0f
    val displacement = if (rtl) -dx else dx
    return (start + displacement / itemWidth).coerceIn(0f, count - 1f)
}

/**
 * One dock owns both the glass navigation and the trailing action. Layout reads scroll animation
 * progress locally, so the destinations and their pagers do not recompose during the transition.
 */
@Composable
public fun ArtVennBottomBar(
    destinations: List<ArtVennDestination>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    minimized: Boolean,
    onExpand: () -> Unit,
    navigationLabel: String,
    modifier: Modifier = Modifier,
    glassMode: GlassMode = rememberGlassMode(),
    backdrop: GlassBackdrop? = null,
    tablet: Boolean = false,
    onReselect: () -> Unit = {},
    action: (@Composable () -> Unit)? = null,
) {
    val reducedMotion = ArtVennDesign.reducedMotion
    val morph = animateFloatAsState(
        targetValue = if (minimized) 1f else 0f,
        animationSpec = ArtVennMotion.spec(
            MotionDuration.SLOW, if (minimized) MotionEasing.STANDARD else MotionEasing.EMPHASIZED, reducedMotion,
        ),
        label = "primaryDockSize",
    )
    val direction = LocalLayoutDirection.current
    val sides = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val hasAction = action != null
    val sideGap = if (tablet) ArtVennDesign.spacing.getValue(8) else BarSideGap
    val expandedHeight = if (tablet) TabletBarHeight else BarHeight
    val maxWidth = when {
        tablet && hasAction -> TabletDockMaxWidth
        tablet -> TabletDockMaxWidthWithoutAction
        hasAction -> DockMaxWidth
        else -> DockMaxWidthWithoutAction
    }
    Box(
        modifier.fillMaxWidth().padding(
            start = max(sideGap, sides.calculateLeftPadding(direction)),
            end = max(sideGap, sides.calculateRightPadding(direction)),
            bottom = dockBottomOffset(bottom),
        ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Layout(
            content = {
                DockRail(destinations, selectedIndex, onSelect, onReselect, minimized, onExpand, navigationLabel, glassMode, backdrop, morph,
                    if (tablet) TabletEntryIcon else EntryIcon)
                if (action != null) Box(Modifier.fillMaxSize()) { action() }
            },
        ) { measurables, constraints ->
            val available = minOf(constraints.maxWidth, maxWidth.roundToPx())
            val bounds = measureDock(available, expandedHeight.roundToPx(), BarMinimizedSize.roundToPx(), DockGap.roundToPx(), hasAction, morph.value)
            val rail = measurables.first().measure(Constraints.fixed(bounds.rail, bounds.height))
            val tail = measurables.getOrNull(1)?.measure(Constraints.fixed(bounds.action, bounds.action))
            layout(bounds.width, bounds.height) {
                rail.placeRelative(0, 0)
                tail?.placeRelative(bounds.rail + bounds.gap, (bounds.height - bounds.action) / 2)
            }
        }
    }
}

@Composable
private fun DockRail(
    destinations: List<ArtVennDestination>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onReselect: () -> Unit,
    minimized: Boolean,
    onExpand: () -> Unit,
    label: String,
    glassMode: GlassMode,
    backdrop: GlassBackdrop?,
    morph: State<Float>,
    entryIcon: Dp,
) {
    val colors = ArtVennDesign.colors
    val reducedMotion = ArtVennDesign.reducedMotion
    val direction = LocalLayoutDirection.current
    val preview = remember { mutableStateOf<Float?>(null) }
    val selection = rememberUpdatedState(selectedIndex)
    val commit = rememberUpdatedState(onSelect)
    val bubble = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = ArtVennMotion.spec(MotionDuration.FAST, MotionEasing.STANDARD, reducedMotion),
        label = "primaryDockSelection",
    )
    val look = glassLook(if (glassMode == GlassMode.BLUR && backdrop == null) GlassMode.FALLBACK else glassMode)
    val drag = if (minimized || destinations.size < 2) Modifier else Modifier.pointerInput(destinations.size, direction) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val startingIndex = selection.value
            val itemWidth = (size.width - NavPadding.toPx() * 2) / destinations.size
            var dragging = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.size != 1) break
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    val delta = change.position - down.position
                    if (!change.pressed) {
                        if (dragging) {
                            change.consume()
                            val destination = dockDragIndex(startingIndex, delta.x, itemWidth, destinations.size, direction == LayoutDirection.Rtl).roundToInt()
                            if (destination != selection.value) commit.value(destination)
                        }
                        break
                    }
                    if (!dragging && abs(delta.x) > DragThreshold.toPx() && abs(delta.x) > abs(delta.y)) dragging = true
                    if (!dragging && change.isConsumed) break
                    if (dragging) {
                        preview.value = dockDragIndex(startingIndex, delta.x, itemWidth, destinations.size, direction == LayoutDirection.Rtl)
                        change.consume()
                    }
                }
            } finally {
                preview.value = null
            }
        }
    }
    Box(Modifier.fillMaxSize().semantics { contentDescription = label; isTraversalGroup = true }.then(drag)) {
        Box(
            Modifier.fillMaxSize()
                .cssShadow(look.shadow, FullPill)
                .glassBody(look, FullPill, backdrop, ArtVennDesign.blur.getValue("glassRegular")),
        )
        Box(Modifier.fillMaxSize().clipToBounds()) {
            Box(
                Modifier.fillMaxSize().padding(NavPadding)
                    .graphicsLayer { alpha = 1f - morph.value },
            ) {
                if (destinations.isNotEmpty()) {
                    val pill = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
                    Box(
                        Modifier.fillMaxHeight().fillMaxWidth(1f / destinations.size).align(Alignment.CenterStart)
                            .graphicsLayer {
                                val position = preview.value ?: bubble.value
                                translationX = position * size.width * if (direction == LayoutDirection.Rtl) -1 else 1
                            }
                            .cssShadow(ArtVennDesign.shadows["shadow-subtle"], FullPill)
                            .background(colors.getValue("background-muted"), pill)
                            .border(1.dp, colors.getValue("border-default"), pill),
                    )
                }
                Row(
                    Modifier.fillMaxSize().then(if (minimized) Modifier.clearAndSetSemantics { } else Modifier.selectableGroup()),
                ) {
                    destinations.forEachIndexed { index, destination ->
                        val selected = index == selectedIndex
                        Column(
                            Modifier.weight(1f).fillMaxHeight()
                                .then(if (minimized) Modifier else Modifier.dockTab(selected) {
                                    if (selected) onReselect() else onSelect(index)
                                }),
                            verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val color = colors.getValue(if (selected) "seal-red" else "text-primary")
                            Icon(destination.icon, null, Modifier.size(entryIcon), tint = color)
                            Text(
                                destination.label,
                                color = color,
                                maxLines = 1,
                                softWrap = false,
                                style = ArtVennDesign.type("body", editorial = true).copy(
                                    fontWeight = FontWeight.SemiBold, lineHeight = 20.sp, letterSpacing = 0.08.em,
                                ),
                                modifier = Modifier.layout { measurable, constraints ->
                                    // Surplus slot width cannot affect the single unwrapped line.
                                    // Retain the slot's constraint when the label needs clipping.
                                    val width = measurable.maxIntrinsicWidth(Constraints.Infinity)
                                        .coerceIn(constraints.minWidth, constraints.maxWidth)
                                    val label = measurable.measure(constraints.copy(maxWidth = width))
                                    layout(label.width, label.height) { label.place(0, 0) }
                                },
                            )
                        }
                    }
                }
            }
            val compact = destinations.getOrNull(selectedIndex)
            if (compact != null) {
                val touch = LocalInputModeManager.current.inputMode == InputMode.Touch
                val fade = Modifier.graphicsLayer { alpha = morph.value }
                // The touch-mode compact tab paints only the icon. Keep its alpha layer local
                // to that icon as the rail resizes; in keyboard mode the focus ring fades too.
                Box(
                    Modifier.fillMaxSize().then(if (touch) Modifier else fade).then(
                        if (minimized) Modifier.dockTab(selected = true) { onExpand(); onReselect() }
                            .semantics { contentDescription = compact.label }
                        else Modifier.clearAndSetSemantics { },
                    ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        compact.icon,
                        null,
                        Modifier.size(22.dp).then(if (touch) fade else Modifier),
                        tint = colors.getValue("seal-red"),
                    )
                }
            }
        }
    }
}

@Composable
private fun Modifier.dockTab(selected: Boolean, onClick: () -> Unit): Modifier {
    var focused by remember { mutableStateOf(false) }
    val keyboardFocus = focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    return onFocusChanged { focused = it.isFocused }
        .then(if (keyboardFocus) Modifier.border(2.dp, ArtVennDesign.colors.getValue("focus-ring"), CircleShape) else Modifier)
        // The moving pill is the touch feedback. Keep a separate outline for keyboard focus.
        .selectable(
            selected = selected,
            interactionSource = null,
            indication = null,
            role = Role.Tab,
            onClick = onClick,
        )
}

/** The expanded dock and its bottom gap, for content scroll clearance. */
public val ArtVennBottomBarClearance: Dp = BarHeight + BarBottomGap

private fun dockBottomOffset(navigationBottomInset: Dp): Dp = max(BarBottomGap, navigationBottomInset)

/** Distance from the window bottom to the dock at its largest size. */
public fun artVennBottomBarClearance(navigationBottomInset: Dp): Dp = BarHeight + dockBottomOffset(navigationBottomInset)
