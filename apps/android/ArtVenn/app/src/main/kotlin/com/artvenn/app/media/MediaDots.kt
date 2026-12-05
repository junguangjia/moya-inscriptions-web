package com.artvenn.app.media

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.MediaDotWindow
import com.artvenn.reading.PostDots
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

// The dot row of the 书法模式 post (apps/web/features/authors/feed-post-dots.tsx, .postDots) and
// of the Detail stages (feed-post-stage.tsx in 书法模式, catalog-media-carousel.tsx .mediaDots).
// The visible dots keep the Web's 22 px pitch (.postDotTarget, .mediaDotTarget 22 x 22 px); each
// dot's hit area is 48 x 48 dp (M30), centred on the dot and overlapping its neighbours, and a tap
// selects the nearest dot (position-based selection) so overlapping areas never pick a farther one.
private val DotPitch = 22.dp
val MediaDotTarget: Dp = 48.dp

/**
 * The dots of a paged stage: at most five (`mediaDotWindow`) around the dot the live [progress]
 * points at, smaller at an edge where more images continue; each grows from 6 to 8 dp (an edge dot
 * from 4) and darkens from border-strong to text-primary with its nearness to [progress]. [settled]
 * is the current image (`aria-current`). [rightToLeft] puts the first image's dot at the right (the
 * RTL strip, `row-reverse`). [labelOf] is the image's alt or title for `第 n 张图像：label`.
 * [webMinHeight] is the Web row's height; the row grows to the 48 dp target. With one image and
 * colophons, the Web shows just the seal.
 */
@Composable
internal fun MediaDotRow(
    count: Int,
    progress: () -> Double,
    settled: Int,
    rightToLeft: Boolean,
    labelOf: (Int) -> String,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    webMinHeight: Dp = 0.dp,
    hasColophon: Boolean = false,
) {
    val colors = ArtVennDesign.colors
    val idle = colors.getValue("border-strong")
    val lit = colors.getValue("text-primary")
    val currentProgress by rememberUpdatedState(progress)
    // Only the indicated dot changes the window; the dots' size and color follow in the draw phase.
    val indicated by remember(count) { derivedStateOf { PostDots.indicated(currentProgress(), count) } }
    val window = if (count == 1 && hasColophon) emptyList() else MediaDotWindow.window(count, indicated)
    val slotCount = window.size + if (hasColophon) 1 else 0
    val select by rememberUpdatedState(onSelect)
    val groupLabel = stringResource(if (hasColophon) R.string.post_dots_with_colophon else R.string.post_dots_label)
    val colophonLabel = stringResource(R.string.post_colophon_marker)
    val seal = colors.getValue("seal-red")
    Layout(
        content = {
            for (dot in window) {
                val dotLabel = stringResource(R.string.post_dot_label, dot.index + 1, labelOf(dot.index))
                Box(
                    Modifier
                        .semantics {
                            contentDescription = dotLabel
                            role = Role.Button
                            selected = settled == dot.index
                            onClick { select(dot.index); true }
                        }
                        .drawBehind {
                            val near = PostDots.nearness(progress(), dot.index)
                            drawCircle(lerp(idle, lit, near.toFloat()), PostDots.size(dot.edge, near).dp.toPx() / 2f)
                        },
                )
            }
            if (hasColophon) Box(
                Modifier
                    .semantics {
                        contentDescription = colophonLabel
                        role = Role.Button
                        selected = settled == count
                        onClick { select(count); true }
                    }
                    .drawBehind {
                        val near = PostDots.nearness(progress(), count).toFloat()
                        val edge = (8f + 2f * near).dp.toPx()
                        drawRoundRect(
                            lerp(idle, seal, near), Offset(center.x - edge / 2f, center.y - edge / 2f),
                            Size(edge, edge), CornerRadius(2.dp.toPx()),
                        )
                    },
            )
        },
        modifier = modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = groupLabel
                isTraversalGroup = true
                val imageDotCount = if (count == 1 && hasColophon) 0 else count
                collectionInfo = CollectionInfo(rowCount = 1, columnCount = imageDotCount + if (hasColophon) 1 else 0)
            }
            .pointerInput(window, hasColophon, rightToLeft) {
                detectTapGestures { offset ->
                    val pitch = DotPitch.toPx()
                    val start = (size.width - pitch * slotCount) / 2f
                    val nearest = (0 until slotCount).minByOrNull { slot ->
                        abs(start + pitch * visualSlot(slot, slotCount, rightToLeft) + pitch / 2f - offset.x)
                    } ?: return@detectTapGestures
                    val centre = start + pitch * visualSlot(nearest, slotCount, rightToLeft) + pitch / 2f
                    if (abs(centre - offset.x) <= MediaDotTarget.toPx() / 2f) select(window.getOrNull(nearest)?.index ?: count)
                }
            },
    ) { measurables, constraints ->
        val target = MediaDotTarget.roundToPx()
        val pitch = DotPitch.toPx()
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else (pitch * slotCount).roundToInt() + target
        val height = max(max(webMinHeight.roundToPx(), target), constraints.minHeight)
        val placeables = measurables.map { it.measure(Constraints.fixed(target, target)) }
        val start = (width - pitch * placeables.size) / 2f
        layout(width, height) {
            placeables.forEachIndexed { slot, placeable ->
                val centre = start + pitch * visualSlot(slot, placeables.size, rightToLeft) + pitch / 2f
                placeable.place((centre - target / 2f).roundToInt(), (height - target) / 2)
            }
        }
    }
}

/** The left-to-right position of the window's [slot]: mirrored for the right-to-left strip. */
private fun visualSlot(slot: Int, size: Int, rightToLeft: Boolean): Int = if (rightToLeft) size - 1 - slot else slot
