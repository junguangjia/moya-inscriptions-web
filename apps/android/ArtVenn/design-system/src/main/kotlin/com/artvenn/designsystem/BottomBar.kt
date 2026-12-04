package com.artvenn.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp

/** A primary destination: 首页, 讨论 or 用户 (label = the Web's aria-label, from resources). */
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

// apps/web/features/shell/primary-bottom-navigation.module.css, phone (1 px = 1 dp).
internal val BarHeight = 60.dp
internal val BarMinimizedSize = 44.dp
private val BarMaxWidth = 520.dp // without the dock action, which A1 does not have
private val BarSideGap = 12.dp // --yoyi-space-4
private val BarBottomGap = 8.dp // --yoyi-space-3
private val NavPadding = 4.dp // --yoyi-space-2
private val EntryGap = 1.dp
private val EntryPadding = 2.dp
private val EntryIcon = 23.dp
private val EntryIconMinimized = 22.dp
private val EntryLabelLine = 20.sp

// Where the selected icon travels when the bar minimizes: from the center of its icon box in
// the 52 dp entry cell (4 + (52 − 44) / 2 + 23 / 2 = 19.5 dp from the bar top) to the center
// of the 44 dp capsule resting on the bar bottom (60 − 22 = 38 dp).
private val MinimizedIconDrop = 18.5.dp

/**
 * The bottom navigation bar (M02): 首页, 讨论, 用户 in the Web order with the Web icons,
 * labels and selected bubble, 60 dp tall on regular Functional Glass, at least 48 dp targets.
 *
 * Minimize on scroll uses transform and alpha only. The Web animates width and height
 * (366 x 60 to a 44 x 44 capsule holding the selected icon); here the bar keeps its layout
 * and expresses the same look per frame:
 * - glass: a layer clip whose pill morphs from the full bar to the 44 dp capsule resting on
 *   the bar bottom (border, highlight and shadow follow the same pill in the draw phase);
 * - selected entry: translationX to the bar center, its icon translationY 18.5 dp down and
 *   scale 23 → 22 dp, its label alpha 1 → 0;
 * - other entries and the bubble: alpha 1 → 0.
 * Timing uses tokens: minimize `slow` + `standard`, expand `slow` + `emphasized` (the Web's
 * 420 ms / 520 ms curves are not tokens, see the slice report). Reduced motion snaps.
 * While minimized only the selected entry stays in the semantics tree and activating it
 * expands the bar without changing destination (as a tap on the Web's minimized capsule).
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
) {
    val reducedMotion = ArtVennDesign.reducedMotion
    val morph = animateFloatAsState(
        targetValue = if (minimized) 1f else 0f,
        animationSpec = ArtVennMotion.spec(
            MotionDuration.SLOW,
            if (minimized) MotionEasing.STANDARD else MotionEasing.EMPHASIZED,
            reducedMotion,
        ),
        label = "bottomBarMinimize",
    )
    val bubble = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = ArtVennMotion.spec(MotionDuration.FAST, MotionEasing.STANDARD, reducedMotion),
        label = "bottomBarBubble",
    )
    val direction = LocalLayoutDirection.current
    val sideInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal).asPaddingValues()
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // Without a marked backdrop there is nothing to blur: use the opaque fallback.
    val look = glassLook(if (glassMode == GlassMode.BLUR && backdrop == null) GlassMode.FALLBACK else glassMode)
    val geometry = remember(morph) { MorphGeometry(morph) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = max(BarSideGap, sideInsets.calculateLeftPadding(direction)),
                end = max(BarSideGap, sideInsets.calculateRightPadding(direction)),
                bottom = max(BarBottomGap, bottomInset),
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            Modifier
                .widthIn(max = BarMaxWidth)
                .fillMaxWidth()
                .height(BarHeight)
                .semantics {
                    contentDescription = navigationLabel
                    isTraversalGroup = true
                },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .cssShadow(look.shadow, geometry)
                    .glassBody(
                        look = look,
                        geometry = geometry,
                        backdrop = backdrop,
                        blurRadius = ArtVennDesign.blur.getValue("glassRegular"),
                        geometryKey = { morph.value },
                    ),
            )
            Box(Modifier.fillMaxSize().padding(NavPadding)) {
                SelectedBubble(count = destinations.size, index = bubble, morph = morph)
                Row(Modifier.fillMaxSize().selectableGroup()) {
                    destinations.forEachIndexed { index, destination ->
                        BarEntry(
                            destination = destination,
                            index = index,
                            count = destinations.size,
                            selected = index == selectedIndex,
                            minimized = minimized,
                            morph = morph,
                            onClick = { if (minimized) onExpand() else if (index != selectedIndex) onSelect(index) },
                        )
                    }
                }
            }
        }
    }
}

private class MorphGeometry(private val morph: State<Float>) : GlassGeometry {
    override fun bounds(size: androidx.compose.ui.geometry.Size, density: androidx.compose.ui.unit.Density): RoundRect {
        val progress = morph.value
        val target = with(density) { BarMinimizedSize.toPx() }
        val width = size.width + (target - size.width) * progress
        val height = size.height + (target - size.height) * progress
        val left = (size.width - width) / 2f
        val top = size.height - height
        return RoundRect(left, top, left + width, top + height, CornerRadius(height / 2f))
    }
}

@Composable
private fun SelectedBubble(count: Int, index: State<Float>, morph: State<Float>) {
    if (count == 0) return
    val colors = ArtVennDesign.colors
    val pill = RoundedCornerShape(ArtVennDesign.radii.getValue("full"))
    Box(
        Modifier
            .fillMaxHeight()
            .fillMaxWidth(1f / count)
            .graphicsLayer {
                translationX = index.value * size.width
                alpha = 1f - morph.value
            }
            .cssShadow(ArtVennDesign.shadows["shadow-subtle"], FullPill)
            .background(colors.getValue("background-muted"), pill)
            .border(1.dp, colors.getValue("border-default"), pill),
    )
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.BarEntry(
    destination: ArtVennDestination,
    index: Int,
    count: Int,
    selected: Boolean,
    minimized: Boolean,
    morph: State<Float>,
    onClick: () -> Unit,
) {
    val colors = ArtVennDesign.colors
    val color = if (selected) colors.getValue("seal-red") else colors.getValue("text-primary")
    val visibleWhenMinimized = selected
    val semanticsModifier = if (minimized && !visibleWhenMinimized) {
        Modifier.clearAndSetSemantics { }
    } else {
        Modifier.selectable(
            selected = selected,
            role = Role.Tab,
            interactionSource = null,
            indication = null,
            onClick = onClick,
        )
    }
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .graphicsLayer {
                val progress = morph.value
                if (selected) {
                    translationX = -(index - (count - 1) / 2f) * size.width * progress
                } else {
                    alpha = 1f - progress
                }
            }
            .then(semanticsModifier)
            .padding(EntryPadding),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = destination.icon,
            contentDescription = null,
            tint = color,
            modifier = Modifier
                .graphicsLayer {
                    val progress = morph.value
                    translationY = MinimizedIconDrop.toPx() * progress
                    val scale = 1f + (EntryIconMinimized / EntryIcon - 1f) * progress
                    scaleX = scale
                    scaleY = scale
                }
                .size(EntryIcon),
        )
        Spacer(Modifier.height(EntryGap))
        Text(
            text = destination.label,
            color = color,
            maxLines = 1,
            softWrap = false,
            style = ArtVennDesign.type("body", editorial = true).copy(
                fontWeight = FontWeight.SemiBold,
                lineHeight = EntryLabelLine,
                letterSpacing = 0.08.em,
            ),
            modifier = Modifier.graphicsLayer { alpha = 1f - morph.value },
        )
    }
}

/** The bar's footprint above the bottom inset, for content padding (60 dp + 8 dp gap). */
public val ArtVennBottomBarClearance: Dp = BarHeight + BarBottomGap
