package com.artvenn.app.settings

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

// The Settings right swipe = Back (A2b B28): apps/web/features/settings/settings-motion.ts
// (`settingsSwipeIntent`, `shouldCommitSettingsBack`) and `useSettingsSwipe`, with Web px read as
// dp. A touch that starts within 24 dp of the left edge belongs to the system back gesture; the
// intent needs 8 dp of travel and dx > 1.25·|dy|; a release commits at min(120 dp, 28 % of the
// width), or at 32 dp when the average speed since the touch is at least 0.5 dp/ms.
//
// As use-settings-swipe.ts, the swipe never starts on an interactive control (the Web's
// `input, textarea, select, button, a, [contenteditable], [role='slider'], [data-settings-no-swipe]`)
// or while a text field has focus, and a second touch ends it without going back. Compose has no
// `closest()`: each Settings control carries [settingsNoSwipe] (a text field
// `settingsNoSwipe(textField = true)`), which records the touches that land on it, through
// Compose's own hit testing, in the [SettingsSwipeGuard] of the screen.

internal enum class SwipeIntent { PENDING, BACK, CANCEL }

internal object SettingsSwipe {
    val EDGE: Dp = 24.dp
    val INTENT: Dp = 8.dp
    const val RATIO = 1.25f
    val DISTANCE_CAP: Dp = 120.dp
    const val WIDTH_SHARE = 0.28f
    val FLICK_DISTANCE: Dp = 32.dp
    const val FLICK_SPEED = 0.5f

    /** Whether a touch starting [startX] dp from the left edge may become the Settings swipe. */
    fun startsInside(startX: Float): Boolean = startX >= EDGE.value

    /** `settingsSwipeIntent`, in dp. */
    fun intent(dx: Float, dy: Float): SwipeIntent {
        if (max(abs(dx), abs(dy)) < INTENT.value) return SwipeIntent.PENDING
        return if (dx > 0 && dx > abs(dy) * RATIO) SwipeIntent.BACK else SwipeIntent.CANCEL
    }

    /** `shouldCommitSettingsBack`: [distance] and [width] in dp, [elapsedMillis] since the touch. */
    fun commits(distance: Float, width: Float, elapsedMillis: Long): Boolean =
        distance >= min(DISTANCE_CAP.value, width * WIDTH_SHARE) ||
            (distance >= FLICK_DISTANCE.value && distance / max(1L, elapsedMillis) >= FLICK_SPEED)
}

/**
 * What the Settings controls tell the swipe: the last touch that landed on a control, and the text
 * fields that hold focus (`document.activeElement` matching an input on the Web).
 */
internal class SettingsSwipeGuard {
    private var controlTouch: PointerId? = null
    private val focusedFields = HashSet<Any>()

    /** A control was touched by [pointer]. */
    fun touchedControl(pointer: PointerId) {
        controlTouch = pointer
    }

    /** Whether the touch [pointer] began on a control. */
    fun onControl(pointer: PointerId): Boolean = controlTouch == pointer

    fun fieldFocus(field: Any, focused: Boolean) {
        if (focused) focusedFields.add(field) else focusedFields.remove(field)
    }

    /** Whether a text field has focus. */
    val fieldFocused: Boolean get() = focusedFields.isNotEmpty()
}

/** The guard of the Settings screen; null outside Settings, where [settingsNoSwipe] does nothing. */
internal val LocalSettingsSwipeGuard = staticCompositionLocalOf<SettingsSwipeGuard?> { null }

/**
 * Marks an interactive control: a touch that begins on it never becomes the Settings swipe. With
 * [textField], the swipe is also off while the field (or anything inside it) has focus. The touch
 * still reaches the control unchanged.
 */
internal fun Modifier.settingsNoSwipe(textField: Boolean = false): Modifier = this then NoSwipeElement(textField)

private data class NoSwipeElement(val textField: Boolean) : ModifierNodeElement<NoSwipeNode>() {
    override fun create(): NoSwipeNode = NoSwipeNode(textField)

    override fun update(node: NoSwipeNode) {
        node.textField = textField
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "settingsNoSwipe"
        properties["textField"] = textField
    }
}

private class NoSwipeNode(var textField: Boolean) :
    Modifier.Node(),
    PointerInputModifierNode,
    FocusEventModifierNode,
    CompositionLocalConsumerModifierNode {
    private var guard: SettingsSwipeGuard? = null

    private fun guard(): SettingsSwipeGuard? = guard ?: currentValueOf(LocalSettingsSwipeGuard).also { guard = it }

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        // The Initial pass of the down reaches this node during the down's own dispatch, so the
        // swipe knows before it sees any move of that touch.
        if (pass != PointerEventPass.Initial) return
        val guard = guard() ?: return
        for (change in pointerEvent.changes) if (change.changedToDownIgnoreConsumed()) guard.touchedControl(change.id)
    }

    override fun onCancelPointerInput() = Unit

    override fun onFocusEvent(focusState: FocusState) {
        if (textField && isAttached) guard()?.fieldFocus(this, focusState.hasFocus)
    }

    override fun onDetach() {
        guard?.fieldFocus(this, false)
        guard = null
    }
}

/**
 * The right swipe on a Settings page: once the intent is Back the gesture is claimed (the page no
 * longer scrolls with it) and a committing release runs [onBack]. Off while [enabled] is false
 * (Settings is blocked), for a touch that begins on a control marked in [guard], and while a
 * marked text field has focus; a second touch ends it without going back.
 */
@Composable
internal fun rememberSettingsSwipeBack(enabled: Boolean, guard: SettingsSwipeGuard?, onBack: () -> Unit): Modifier {
    val back by rememberUpdatedState(onBack)
    val on by rememberUpdatedState(enabled)
    return Modifier.pointerInput(guard) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (!on || guard?.fieldFocused == true) return@awaitEachGesture
            val startX = down.position.x.toDp().value
            if (!SettingsSwipe.startsInside(startX)) return@awaitEachGesture
            val started = down.uptimeMillis
            var claimed = false
            var dx = 0f
            var dy = 0f
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                // A control under the touch recorded it while the down was dispatched.
                if (guard?.onControl(down.id) == true) break
                // `useSettingsSwipe` resets on a second touch: no Back from a pinch or a two-finger move.
                if (event.changes.any { it.id != down.id && it.changedToDownIgnoreConsumed() }) break
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) {
                    if (claimed && on) {
                        val width = size.width.toDp().value
                        if (SettingsSwipe.commits(dx, width, change.uptimeMillis - started)) back()
                    }
                    break
                }
                val delta = change.positionChange()
                dx += delta.x.toDp().value
                dy += delta.y.toDp().value
                if (!claimed) {
                    when (SettingsSwipe.intent(dx, dy)) {
                        SwipeIntent.PENDING -> Unit
                        SwipeIntent.CANCEL -> break
                        SwipeIntent.BACK -> claimed = true
                    }
                }
                if (claimed) change.consume()
            }
        }
    }
}
