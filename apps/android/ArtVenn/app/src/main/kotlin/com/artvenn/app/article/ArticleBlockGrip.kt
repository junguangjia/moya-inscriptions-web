package com.artvenn.app.article

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import kotlin.math.roundToInt

private data class DropSlot(val delta: Int, val line: Int)

/** Use sibling positions, not flat indices. Descendants travel with their parent. */
private fun dropSlot(
    visible: List<LazyListItemInfo>, siblings: Map<String, Int>, source: Int, y: Float,
): DropSlot? {
    var result: DropSlot? = null
    for (item in visible) {
        val index = siblings[item.key as? String ?: continue] ?: continue
        val center = item.offset + item.size / 2
        if (index < source && y < center) return DropSlot(index - source, item.offset)
        if (index > source && y > center) {
            val after = visible.firstOrNull { it.index > item.index && (it.key as? String)?.let(siblings::containsKey) == true }
            result = DropSlot(index - source, after?.offset ?: (item.offset + item.size))
        }
    }
    return result
}

/**
 * Overlay the gutter so a scroll never disposes the gesture's owner. Only release creates a
 * history entry. A cancellation, changed document or a pointer left on its source is a no-op.
 */
@Composable
internal fun ArticleBlockGrip(
    model: ArticleWritingModel, row: ArticleBlock, selection: ArticleSelection,
    list: LazyListState, selectText: () -> Unit,
) {
    val page = model.copy
    val siblings = remember(page.document, row.id) { page.siblings(row).mapIndexed { i, block -> block.id to i }.toMap() }
    if (siblings.size < 2) return
    val origin = siblings.getValue(row.id)
    val inView by remember(list, row.id) {
        derivedStateOf { list.layoutInfo.visibleItemsInfo.any { it.key == row.id } }
    }
    var pointer by remember(row.id, page.document) { mutableStateOf<Float?>(null) }
    if (!inView && pointer == null) return
    val red = ArtVennDesign.colors.getValue("seal-red")
    val active = pointer != null
    val ink = if (active) red else ArtVennDesign.colors.getValue("text-tertiary")
    val paper = if (active) ArtVennDesign.colors.getValue("seal-red-muted") else ArtVennDesign.colors.getValue("background-muted")
    val edge = with(LocalDensity.current) { 36.dp.toPx() }
    val label = stringResource(R.string.canvas_drag)
    fun target(): DropSlot? = pointer?.let { dropSlot(list.layoutInfo.visibleItemsInfo, siblings, origin, it) }
    val direction = pointer?.let { y ->
        when {
            y < edge -> -1
            y > list.layoutInfo.viewportEndOffset - edge -> 1
            else -> 0
        }
    } ?: 0
    LaunchedEffect(direction, list) {
        if (direction == 0) return@LaunchedEffect
        while (pointer != null) {
            withFrameNanos { }
            if (list.scrollBy(direction * edge / 4f) == 0f) break
        }
    }
    if (active) {
        Box(Modifier.fillMaxWidth().padding(start = 36.dp, end = ArtVennDesign.spacing.getValue(5))
            .offset { IntOffset(0, target()?.line?.coerceAtMost(list.layoutInfo.viewportEndOffset - 2.dp.roundToPx()) ?: -100) }
            .height(2.dp).background(red))
    }
    val click = if (row.textual && page.flat.count { it.textual } > 1) {
        Modifier.clickable(onClickLabel = stringResource(R.string.canvas_multiple), onClick = selectText)
    } else Modifier
    Box(
        Modifier.offset {
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == row.id }
            val y = pointer?.roundToInt()?.minus(20.dp.roundToPx()) ?: item?.offset?.coerceAtLeast(0) ?: -1000
            IntOffset(0, y)
        }.size(36.dp, 40.dp).testTag("article-grip").semantics { contentDescription = label }
            .pointerInput(row.id, page.document, list) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { start ->
                        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == row.id }
                        if (item != null) pointer = item.offset.coerceAtLeast(0) + start.y
                    },
                    onDragCancel = { pointer = null },
                    onDragEnd = {
                        val slot = target()
                        pointer = null
                        if (slot != null && model.selected == row.id && model.copy.document == page.document) {
                            model.edit(model.copy.move(row.id, slot.delta))
                            selection.reveal = row.id
                        }
                    },
                ) { change, amount ->
                    change.consume()
                    pointer = pointer?.plus(amount.y)
                }
            }.then(click),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(26.dp).background(paper, CircleShape)) {
            for (x in listOf(-3, 3)) for (y in listOf(-5, 0, 5)) {
                drawCircle(ink, 1.3.dp.toPx(), center + Offset(x.dp.toPx(), y.dp.toPx()))
            }
        }
    }
}
