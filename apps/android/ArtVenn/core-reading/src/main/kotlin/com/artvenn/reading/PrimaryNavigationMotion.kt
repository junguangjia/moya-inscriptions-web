package com.artvenn.reading

import kotlin.math.max
import kotlin.math.sign

// The bottom bar's minimize-on-scroll intent (M02), ported from
// apps/web/features/shell/primary-navigation-motion.ts. Distances are Web CSS pixels,
// which the app reads as dp (1 px = 1 dp): convert scroll positions before resolving.

/** The scroll intent behind the bottom bar's minimized state. */
public data class PrimaryNavigationScrollState(
    /** Accumulated scroll in the current direction (positive = down). */
    public val intent: Float,
    /** The last scroll position seen, never negative. */
    public val lastScrollTop: Float,
    public val minimized: Boolean,
)

public object PrimaryNavigationMotion {
    /** Downward intent that minimizes the bar. */
    public const val COLLAPSE: Float = 12f

    /** Upward intent that expands it again. */
    public const val EXPAND: Float = 24f

    /** At or above this position from the top the bar is always expanded. */
    public const val TOP: Float = 8f

    /** The bar expands again this long after the last scroll event. */
    public const val IDLE_EXPAND_MS: Long = 400L

    /** `createPrimaryNavigationScrollState`. */
    public fun create(scrollTop: Float, minimized: Boolean = false): PrimaryNavigationScrollState =
        PrimaryNavigationScrollState(intent = 0f, lastScrollTop = max(0f, scrollTop), minimized = minimized)

    /**
     * `resolvePrimaryNavigationScrollState`: near the top the bar expands and the intent
     * resets; otherwise the intent accumulates while the direction holds (and restarts when
     * it turns), minimizing at [COLLAPSE] down and expanding at [EXPAND] up. A change of
     * state resets the intent.
     */
    public fun resolve(state: PrimaryNavigationScrollState, nextScrollTop: Float): PrimaryNavigationScrollState {
        val scrollTop = max(0f, nextScrollTop)
        val delta = scrollTop - state.lastScrollTop
        if (scrollTop <= TOP) return create(scrollTop)
        if (delta == 0f) return state
        val intent = if (sign(delta) == sign(state.intent)) state.intent + delta else delta
        val minimized = when {
            intent >= COLLAPSE -> true
            intent <= -EXPAND -> false
            else -> state.minimized
        }
        return PrimaryNavigationScrollState(
            intent = if (minimized == state.minimized) intent else 0f,
            lastScrollTop = scrollTop,
            minimized = minimized,
        )
    }
}
