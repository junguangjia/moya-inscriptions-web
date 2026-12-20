package com.artvenn.app.publishing

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.artvenn.app.R
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.model.PublishingQuality
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest

private val thumbSize = 54.dp
private const val LIFT_MS = 250L

/** All coordinates are in the stationary viewport. Logical photo zero is on the right. */
internal class AlbumTrack(val width: Int, val side: Int, val gap: Int, val count: Int) {
    val pitch = side + gap
    private val first = width - gap - side / 2f
    fun center(index: Int, scroll: Int) = first - index * pitch + scroll

    fun hit(x: Float, scroll: Int): Int? {
        val slot = ((first + scroll - x) / pitch).roundToInt()
        return slot.takeIf { it in 0 until count && abs(x - center(it, scroll)) <= side / 2f }
    }

    fun position(x: Float, scroll: Int): Float {
        val inset = minOf(side / 2f + 2f, width / 2f)
        val visible = x.coerceIn(inset, width - inset)
        return ((first + scroll - visible) / pitch).coerceIn(0f, (count - 1).coerceAtLeast(0).toFloat())
    }

    fun edge(x: Float): Float {
        val zone = width * .2f
        if (zone <= 0f) return 0f
        val direction = when {
            x < zone -> 1f - x / zone
            x > width - zone -> (width - x) / zone - 1f
            else -> 0f
        }.coerceIn(-1f, 1f)
        return direction * abs(direction)
    }
}

internal fun albumPlace(index: Int, from: Int, to: Int): Int = when {
    index == from -> to
    index > from && index <= to -> index - 1
    index < from && index >= to -> index + 1
    else -> index
}

private class Lift(
    val from: Int, start: Float, val grip: Float, track: AlbumTrack, scroll: ScrollState,
) {
    var finger by mutableFloatStateOf(start)
    var moved by mutableStateOf(false)
    val position by derivedStateOf { if (moved) track.position(finger - grip, scroll.value) else from.toFloat() }
    val over by derivedStateOf { position.roundToInt() }
}

private class StripAnchor { var draggedOrder: List<String>? = null }

private data class Drop(val from: Int, val to: Int)

private class AlbumSort(val track: AlbumTrack, val scroll: ScrollState) {
    var lift by mutableStateOf<Lift?>(null)
    // The model publishes a new journal only after a successful write. Keep the
    // projected slots until then so a slow disk never flashes the original order.
    var dropping by mutableStateOf<Drop?>(null)
}

/** Before lift, a tap or ordinary scroll belongs to the children. After lift,
 * own every move and the up in the initial pass, even outside the original cell. */
private fun Modifier.albumGestures(
    sort: AlbumSort, enabled: Boolean, tick: () -> Unit, drop: (Int, Int) -> Unit,
): Modifier = pointerInput(sort, enabled) {
    if (!enabled || sort.track.count < 2) return@pointerInput
    val track = sort.track
    val tolerance = 8.dp.toPx()
    val pointerThreshold = 6.dp.toPx()
    val motionThreshold = 3.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (down.isConsumed || sort.dropping != null || currentEvent.changes.size != 1) return@awaitEachGesture
        val touch = down.type == PointerType.Touch
        if (down.type == PointerType.Mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
        val x = down.position.x
        val index = track.hit(x, sort.scroll.value) ?: return@awaitEachGesture
        val grip = x - track.center(index, sort.scroll.value)
        val deadline = down.uptimeMillis + LIFT_MS
        var time = down.uptimeMillis
        var held: Lift? = null
        try {
            while (true) {
                val event = if (touch && held == null) {
                    withTimeoutOrNull(deadline - time) { awaitPointerEvent(PointerEventPass.Initial) }
                } else awaitPointerEvent(PointerEventPass.Initial)
                val change = event?.changes?.singleOrNull()
                if (event != null && (change == null || change.id != down.id || change.isConsumed)) {
                    // Suppress the child tap even if another pointer interrupts
                    // a stationary long press before its first move.
                    if (held != null) event.changes.forEach { it.consume() }
                    break
                }
                if (change != null) time = change.uptimeMillis
                if (held == null) {
                    val delta = change?.let { it.position - down.position }
                    if (touch && event != null && time < deadline) {
                        if (change?.pressed != true || delta == null || delta.getDistance() > tolerance) break
                        if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
                        continue
                    }
                    if (!touch) {
                        if (change?.pressed != true || delta == null || abs(delta.y) > abs(delta.x)) break
                        if (abs(delta.x) < pointerThreshold) continue
                    }
                    if (sort.scroll.isScrollInProgress || track.hit(x, sort.scroll.value) != index) break
                    held = Lift(index, x, grip, track, sort.scroll)
                    sort.lift = held
                    if (touch) tick()
                }
                if (change == null) continue
                change.consume()
                // A partly clipped edge cell can be long-pressed without being dragged.
                if (abs(change.position.x - x) >= motionThreshold) held.moved = true
                held.finger = change.position.x
                if (!change.pressed) {
                    val to = held.over
                    if (index != to) {
                        sort.dropping = Drop(index, to)
                        drop(index, to)
                    }
                    break
                }
            }
        } finally {
            sort.lift = null
        }
    }
}

@Composable
private fun AlbumEdgeScroll(sort: AlbumSort) {
    val held = sort.lift
    LaunchedEffect(held) {
        if (held == null) return@LaunchedEffect
        // Only run a frame loop inside an edge zone. The finger may be still as
        // new photos come into reach. Re-read the scroll offset on every frame.
        snapshotFlow { held.moved && sort.track.edge(held.finger) != 0f }.collectLatest { atEdge ->
            if (!atEdge) return@collectLatest
            var previous = withFrameNanos { it }
            while (sort.lift === held) {
                val now = withFrameNanos { it }
                val seconds = ((now - previous) / 1_000_000_000f).coerceIn(0f, .04f)
                previous = now
                val direction = sort.track.edge(held.finger)
                if (direction == 0f) break
                if (direction > 0 && !sort.scroll.canScrollForward || direction < 0 && !sort.scroll.canScrollBackward) break
                sort.scroll.scrollBy(direction * sort.track.pitch * 8f * seconds)
            }
        }
    }
}

@Composable
internal fun PublishingAlbumTrack(
    journal: PublishingJournal, actor: PublishingActor, model: PublishingModel, selected: String,
    enabled: Boolean, onSelect: (String) -> Unit, modifier: Modifier,
) {
    val album = journal.album
    val keys = album.map { it.key }
    val coverKey = journal.albumCoverKey
    val haptics = LocalHapticFeedback.current
    val reduced = ArtVennDesign.reducedMotion
    val gap = ArtVennDesign.spacing.getValue(2)
    val scroll = rememberScrollState()
    val selectedNow by rememberUpdatedState(selected)
    val selectNow by rememberUpdatedState(onSelect)
    val view by model.state.collectAsStateWithLifecycle()
    BoxWithConstraints(modifier.testTag("publishing-album")) {
        val viewport = maxWidth
        val pixels = constraints.maxWidth
        val density = LocalDensity.current
        val sort = remember(actor, keys, density, pixels, gap, scroll) {
            AlbumSort(with(density) { AlbumTrack(pixels, thumbSize.roundToPx(), gap.roundToPx(), keys.size) }, scroll)
        }
        val track = sort.track
        val dragging = sort.lift
        val pending = sort.dropping
        val from = dragging?.from ?: pending?.from
        val to = dragging?.over ?: pending?.to
        val stageIndex = keys.indexOf(selected)
        val motion = ArtVennDesign.durationMs.getValue("fast")
        val easing = ArtVennDesign.easing.getValue("standard")
        var placed by remember { mutableStateOf(false) }
        // A drag has already placed the strip. Do not pull the viewport back to
        // the stage after a long edge scroll. TalkBack moves still reveal their target.
        val anchor = remember(actor) { StripAnchor() }
        LaunchedEffect(selected, stageIndex, pixels, keys) {
            val placedByDrag = anchor.draggedOrder == keys
            anchor.draggedOrder = null
            if (stageIndex < 0 || from != null || placedByDrag) return@LaunchedEffect
            val target = (track.center(stageIndex, 0) - pixels / 2f).let { (-it).roundToInt().coerceAtLeast(0) }
            if (placed && !reduced) scroll.animateScrollTo(target, tween(motion, easing = easing))
            else scroll.scrollTo(target)
            placed = true
        }
        LaunchedEffect(pending, view.busy) {
            if (pending != null && !model.state.value.busy) {
                sort.dropping = null
                if (model.state.value.journal?.album?.map { it.key } == keys) anchor.draggedOrder = null
            }
        }
        fun move(source: Int, target: Int, dragged: Boolean): Boolean {
            val live = model.state.value
            val draft = live.journal ?: return false
            if (live.actor != actor || live.screen != PublishingScreen.MEDIA || !model.canEditPhotos(live, draft) ||
                draft.album.map { it.key } != keys || model.identity.value.publishingActor() != actor ||
                target !in keys.indices || source == target
            ) return false
            if (dragged) {
                // Keep the stage on the same picture, even if it was implicitly the first one.
                anchor.draggedOrder = keys.toMutableList().also { it.add(target, it.removeAt(source)) }
                selectNow(selectedNow)
            } else {
                if (sort.lift != null || sort.dropping != null) return false
                selectNow(keys[source])
            }
            model.movePhoto(actor, keys[source], target - source)
            return true
        }
        AlbumEdgeScroll(sort)
        Row(
            Modifier.fillMaxWidth()
                .albumGestures(sort, enabled, { haptics.performHapticFeedback(HapticFeedbackType.LongPress) }) { from, to ->
                    if (!move(from, to, dragged = true)) sort.dropping = null
                }
                .horizontalScroll(scroll, reverseScrolling = true)
                .widthIn(min = viewport).padding(horizontal = gap, vertical = gap),
            horizontalArrangement = Arrangement.spacedBy(gap, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (index in album.indices.reversed()) {
                val photo = album[index]
                key(photo.key) {
                    val moving = dragging?.takeIf { it.from == index }
                    val place = if (from == null || to == null) index else albumPlace(index, from, to)
                    AlbumTile(photo, model, actor, track, scroll, index, place, moving,
                        selected = selected == photo.key, cover = coverKey == photo.key, inTransit = from == index,
                        sorting = dragging != null, onSelect = { onSelect(photo.key) },
                        assist = if (!enabled || from != null) null else ({ to -> move(index, to, dragged = false) }),
                    )
                }
            }
        }
    }
}

@Composable
private fun AlbumTile(
    photo: PublishingAlbumPhoto, model: PublishingModel, actor: PublishingActor,
    track: AlbumTrack, scroll: ScrollState, index: Int, place: Int, moving: Lift?,
    selected: Boolean, cover: Boolean, inTransit: Boolean, sorting: Boolean, onSelect: () -> Unit,
    assist: ((Int) -> Boolean)?,
) {
    val colors = ArtVennDesign.colors
    val shape = RoundedCornerShape(ArtVennDesign.radii.getValue("md"))
    val reduced = ArtVennDesign.reducedMotion
    val fast = if (reduced) 0 else ArtVennDesign.durationMs.getValue("fast")
    val ease = ArtVennDesign.easing.getValue("standard")
    val position = remember { Animatable(index.toFloat()) }
    val raised by animateFloatAsState(if (moving != null) 1f else 0f, tween(fast, easing = ease), label = "photo-lift")
    LaunchedEffect(moving, place, reduced) {
        if (moving != null) {
            snapshotFlow { moving.position }.collect { position.snapTo(it) }
        } else if (reduced) position.snapTo(place.toFloat())
        else if (position.value != place.toFloat()) position.animateTo(place.toFloat(), tween(fast, easing = ease))
    }
    // Preserve keyed cells through a reorder. Decode only visible stills and
    // one neighbour on either side, plus the single item under the finger.
    val near by remember(index, track, scroll) {
        derivedStateOf { track.center(index, scroll.value) in -track.pitch.toFloat()..(track.width + track.pitch).toFloat() }
    }
    val local = (photo as? PublishingAlbumPhoto.Local)?.photo
    val original = local?.prepared?.originalType != null ||
        (photo as? PublishingAlbumPhoto.Retained)?.item?.qualityMode == PublishingQuality.ORIGINAL
    val name = stringResource(R.string.publishing_photo_description, place + 1)
    val detail = listOfNotNull(
        if (place == 0) stringResource(R.string.publishing_web_first_photo) else null,
        if (!sorting && cover) stringResource(R.string.publishing_photo_cover) else null,
        if (original) stringResource(R.string.publishing_web_original_quality) else null,
        if (local?.fromClipboard == true) stringResource(R.string.publishing_clipboard_origin) else null,
        local?.let { stringResource(it.phase.message) },
    ).joinToString()
    // Screen readers intercept long-press gestures. These actions are semantics only.
    val moves = if (assist == null) emptyList() else buildList {
        if (index > 0) add(CustomAccessibilityAction(stringResource(R.string.publishing_photo_move_before)) { assist(index - 1) })
        if (index < track.count - 1) add(CustomAccessibilityAction(stringResource(R.string.publishing_photo_move_after)) { assist(index + 1) })
        if (index > 1) add(CustomAccessibilityAction(stringResource(R.string.publishing_web_make_first)) { assist(0) })
    }
    val shadow = with(LocalDensity.current) { 8.dp.toPx() }
    Box(
        Modifier.size(thumbSize).zIndex(if (moving != null || raised > 0f) 1f else 0f)
            .graphicsLayer {
                translationX = (index - (moving?.position ?: position.value)) * track.pitch
                scaleX = 1f + raised * .08f
                scaleY = scaleX
                shadowElevation = shadow * raised
                this.shape = shape
            }
            .testTag("publishing-album-slot-$index")
            .clip(shape).background(colors.getValue("background-muted"))
            .then(if (moving != null || selected && !sorting) Modifier.border(2.dp, colors.getValue("seal-red"), shape) else Modifier)
            .clickable(role = Role.Button, onClick = onSelect)
            .semantics {
                contentDescription = name
                this.selected = selected
                if (moves.isNotEmpty()) customActions = moves
                if (detail.isNotEmpty()) stateDescription = detail
            },
        contentAlignment = Alignment.Center,
    ) {
        if (near || inTransit) PublishingAlbumThumbnail(photo, actor, model, thumbSize)
        if (sorting) {
            Box(Modifier.align(Alignment.BottomEnd)
                .background(colors.getValue(if (place == 0) "seal-red" else "paper-dark"), CircleShape)
                .size(18.dp), contentAlignment = Alignment.Center) {
                Text((place + 1).toString(), Modifier.testTag("publishing-album-place-$index"),
                    color = colors.getValue("paper-light"), style = ArtVennDesign.type("caption"))
            }
        } else if (index == 0 || cover) {
            PublishingGlyphView(if (cover) PublishingGlyph.COVER else PublishingGlyph.FIRST,
                Modifier.align(Alignment.BottomEnd).background(colors.getValue("paper-dark"), shape)
                    .padding(ArtVennDesign.spacing.getValue(1)).size(13.dp), colors.getValue("paper-light"))
        }
    }
}
