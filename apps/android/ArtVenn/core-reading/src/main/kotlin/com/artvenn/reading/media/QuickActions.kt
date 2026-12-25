package com.artvenn.reading.media

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

// The long-press quick actions (A2b ruling 16, B22): the bounded fan layout and hit testing,
// ported from apps/web/features/quick-actions/quick-action-layout.ts, and the gesture timing of
// apps/web/features/quick-actions/quick-action-card-action.tsx (QUICK_ACTION_GESTURE_TIMING and
// its pointer session). Lengths are the Web's CSS pixels, which the app reads as dp (1 px = 1 dp).

/** The three fan targets, in the Web's order (`quickActionNames`): each fan lists them in this order. */
public enum class QuickAction { LIKE, FAVORITE, SHARE }

public data class QuickActionPoint(public val x: Double, public val y: Double)

/** Safe-area insets on each side (the Web's `--quick-action-safe-*`; on Android, the window insets). */
public data class QuickActionInsets(
    public val top: Double = 0.0,
    public val right: Double = 0.0,
    public val bottom: Double = 0.0,
    public val left: Double = 0.0,
) {
    public companion object {
        public val NONE: QuickActionInsets = QuickActionInsets()
    }
}

/**
 * The visible area the fan must stay inside. [scale] is a visual zoom (the Web's
 * `visualViewport.scale`); Android passes 1. Offsets place the area in the pointer's coordinates.
 */
public data class QuickActionViewport(
    public val width: Double,
    public val height: Double,
    public val scale: Double = 1.0,
    public val offsetLeft: Double = 0.0,
    public val offsetTop: Double = 0.0,
    public val insets: QuickActionInsets = QuickActionInsets.NONE,
)

/**
 * The eight bounded fans, adapted by the Web from PR #94: the offsets of [QuickAction.LIKE],
 * [QuickAction.FAVORITE] and [QuickAction.SHARE] from the press point. Declaration order is the
 * Web's `Object.entries(fans)` order, which breaks score ties.
 */
public enum class QuickActionFan(internal val offsets: List<Pair<Double, Double>>) {
    ABOVE(listOf(-56.0 to -68.0, 0.0 to -82.0, 56.0 to -68.0)),
    BELOW(listOf(-56.0 to 68.0, 0.0 to 82.0, 56.0 to 68.0)),
    LEFT(listOf(-68.0 to -56.0, -82.0 to 0.0, -68.0 to 56.0)),
    RIGHT(listOf(68.0 to -56.0, 82.0 to 0.0, 68.0 to 56.0)),
    UPPER_LEFT(listOf(-30.0 to -76.0, -68.0 to -48.0, -82.0 to 0.0)),
    UPPER_RIGHT(listOf(30.0 to -76.0, 68.0 to -48.0, 82.0 to 0.0)),
    LOWER_LEFT(listOf(-30.0 to 76.0, -68.0 to 48.0, -82.0 to 0.0)),
    LOWER_RIGHT(listOf(30.0 to 76.0, 68.0 to 48.0, 82.0 to 0.0)),
}

/** One placed target: the centre of its hit circle. */
public data class QuickActionTarget(
    public val action: QuickAction,
    public val x: Double,
    public val y: Double,
)

/** `QuickActionLayout`: the chosen fan, translated as a whole to fit the bounds. */
public data class QuickActionLayout(
    public val anchor: QuickActionPoint,
    public val fan: QuickActionFan,
    public val hitRadius: Double,
    public val inverseScale: Double,
    public val positions: List<QuickActionTarget>,
)

public object QuickActionGeometry {
    /** The hit radius of each target, at scale 1. */
    public const val HIT_RADIUS: Double = 32.0

    /** The current candidate keeps winning this far beyond [HIT_RADIUS]. */
    public const val HYSTERESIS: Double = 10.0

    /** A pointer this close to the press point selects nothing. */
    public const val DEAD_ZONE: Double = 24.0

    /** The smallest margin on each side; a larger inset wins. */
    public const val EDGE_MARGIN: Double = 16.0

    /** `resolveQuickActionLayout`. */
    public fun layout(anchor: QuickActionPoint, viewport: QuickActionViewport): QuickActionLayout {
        val inverseScale = 1.0 / viewport.scale
        val hitRadius = HIT_RADIUS * inverseScale
        val inset = viewport.insets
        val left = viewport.offsetLeft + max(EDGE_MARGIN, inset.left) * inverseScale + hitRadius
        val top = viewport.offsetTop + max(EDGE_MARGIN, inset.top) * inverseScale + hitRadius
        val right = max(
            left,
            viewport.offsetLeft + viewport.width - max(EDGE_MARGIN, inset.right) * inverseScale - hitRadius,
        )
        val bottom = max(
            top,
            viewport.offsetTop + viewport.height - max(EDGE_MARGIN, inset.bottom) * inverseScale - hitRadius,
        )
        val preferred = if (anchor.y > viewport.offsetTop + viewport.height / 2) QuickActionFan.ABOVE else QuickActionFan.BELOW
        var best: Pair<QuickActionFan, List<QuickActionPoint>>? = null
        var bestScore = Double.POSITIVE_INFINITY
        for (fan in QuickActionFan.entries) {
            val points = fan.offsets.map { (x, y) -> QuickActionPoint(anchor.x + x * inverseScale, anchor.y + y * inverseScale) }
            val overflow = points.sumOf { abs(it.x - clamp(it.x, left, right)) + abs(it.y - clamp(it.y, top, bottom)) }
            val score = overflow * 10000 + if (fan == preferred) 0 else 1
            // The Web's reduce keeps the earlier candidate on a tie.
            if (best == null || score < bestScore) {
                best = fan to points
                bestScore = score
            }
        }
        val (fan, points) = best!!
        // Translate the whole fan: clamping targets independently crowds corners.
        val dx = clamp(0.0, left - points.minOf { it.x }, right - points.maxOf { it.x })
        val dy = clamp(0.0, top - points.minOf { it.y }, bottom - points.maxOf { it.y })
        return QuickActionLayout(
            anchor = anchor,
            fan = fan,
            hitRadius = hitRadius,
            inverseScale = inverseScale,
            positions = points.mapIndexed { i, p -> QuickActionTarget(QuickAction.entries[i], p.x + dx, p.y + dy) },
        )
    }

    /** `resolveQuickActionCandidate`: the target under [point], keeping [current] within the hysteresis. */
    public fun candidate(point: QuickActionPoint, layout: QuickActionLayout, current: QuickAction?): QuickAction? {
        if (hypot(point.x - layout.anchor.x, point.y - layout.anchor.y) <= DEAD_ZONE * layout.inverseScale) return null
        val active = layout.positions.firstOrNull { it.action == current }
        if (active != null &&
            hypot(point.x - active.x, point.y - active.y) <= layout.hitRadius + HYSTERESIS * layout.inverseScale
        ) {
            return active.action
        }
        val nearest = layout.positions.minByOrNull { hypot(point.x - it.x, point.y - it.y) } ?: return null
        return nearest.action.takeIf { hypot(point.x - nearest.x, point.y - nearest.y) <= layout.hitRadius }
    }

    /** JavaScript's `Math.max(lo, Math.min(n, hi))`: [lo] wins when the bounds cross. */
    private fun clamp(n: Double, lo: Double, hi: Double): Double = max(lo, min(n, hi))
}

/** `QUICK_ACTION_GESTURE_TIMING`. */
public object QuickActionTiming {
    /** The fan opens this long after the press, never earlier. */
    public const val LONG_PRESS_MS: Long = 400

    /** The card shows its holding feedback from this point of the press. */
    public const val HOLDING_FEEDBACK_MS: Long = 220

    /** Movement beyond this (at scale 1) before the fan opens cancels the press. */
    public const val MOVEMENT_TOLERANCE: Double = 10.0
}

/** `data-quick-action-phase`. */
public enum class QuickActionPhase { IDLE, PRESSED, HOLDING, MENU_OPEN }

/** What a release does. */
public sealed interface QuickActionRelease {
    /** A short tap before the fan opened: the card's own activation (Detail). */
    public data object Tap : QuickActionRelease

    /** A release over a target: one action, once. */
    public data class Act(public val action: QuickAction) : QuickActionRelease

    /** Nothing: a release in the centre or outside the targets, or no press under way. */
    public data object None : QuickActionRelease
}

/**
 * One card's press session, driven by the app with a monotonic clock. [press] starts it; the app
 * calls [advance] when [nextDeadline] passes (and may call it at any time); [move], [release] and
 * [cancel] follow the pointer. Every interruption the Web listens for (a second pointer, a
 * pointer cancel, losing focus, hiding, a resize, a scroll, a key) maps to [cancel]. A cancelled
 * or finished session ignores further events until the next [press], so a released action is
 * committed once.
 */
public class QuickActionGesture {
    public var phase: QuickActionPhase = QuickActionPhase.IDLE
        private set
    public var layout: QuickActionLayout? = null
        private set
    public var candidate: QuickAction? = null
        private set

    private var anchor: QuickActionPoint? = null
    private var pressedAt = 0L
    private var inverseScale = 1.0

    /** The next timing point of the press, or null when nothing is pending. */
    public val nextDeadline: Long?
        get() = when (phase) {
            QuickActionPhase.PRESSED -> pressedAt + QuickActionTiming.HOLDING_FEEDBACK_MS
            QuickActionPhase.HOLDING -> pressedAt + QuickActionTiming.LONG_PRESS_MS
            else -> null
        }

    /** A primary press at [point]; any earlier session is dropped. */
    public fun press(point: QuickActionPoint, atMillis: Long, scale: Double = 1.0) {
        reset()
        anchor = point
        pressedAt = atMillis
        inverseScale = 1.0 / scale
        phase = QuickActionPhase.PRESSED
    }

    /**
     * Applies the timing at [nowMillis]: holding feedback from 220 ms, the fan at 400 ms (laid out by
     * [layoutFor] at the press point). Returns the phase after the step.
     */
    public fun advance(nowMillis: Long, layoutFor: (QuickActionPoint) -> QuickActionLayout): QuickActionPhase {
        val start = anchor ?: return phase
        if (phase == QuickActionPhase.MENU_OPEN || phase == QuickActionPhase.IDLE) return phase
        val elapsed = nowMillis - pressedAt
        if (elapsed >= QuickActionTiming.LONG_PRESS_MS) {
            layout = layoutFor(start)
            candidate = null
            phase = QuickActionPhase.MENU_OPEN
        } else if (elapsed >= QuickActionTiming.HOLDING_FEEDBACK_MS) {
            phase = QuickActionPhase.HOLDING
        }
        return phase
    }

    /** Pointer movement: before the fan, beyond the tolerance cancels; after, it selects a candidate. */
    public fun move(point: QuickActionPoint): QuickAction? {
        val start = anchor ?: return null
        val open = layout
        if (open == null) {
            if (hypot(point.x - start.x, point.y - start.y) > QuickActionTiming.MOVEMENT_TOLERANCE * inverseScale) cancel()
            return null
        }
        candidate = QuickActionGeometry.candidate(point, open, candidate)
        return candidate
    }

    /** The pointer is lifted at [point]. */
    public fun release(point: QuickActionPoint): QuickActionRelease {
        if (anchor == null) return QuickActionRelease.None
        val open = layout
        val action = open?.let { QuickActionGeometry.candidate(point, it, candidate) }
        reset()
        return when {
            open == null -> QuickActionRelease.Tap
            action != null -> QuickActionRelease.Act(action)
            else -> QuickActionRelease.None
        }
    }

    /** Ends the session without an action. */
    public fun cancel() {
        reset()
    }

    private fun reset() {
        anchor = null
        layout = null
        candidate = null
        phase = QuickActionPhase.IDLE
    }
}
