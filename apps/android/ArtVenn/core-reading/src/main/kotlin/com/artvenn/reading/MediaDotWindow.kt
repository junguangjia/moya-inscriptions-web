package com.artvenn.reading

import kotlin.math.max
import kotlin.math.min

/**
 * `mediaDotWindow` (apps/web/features/detail/media-dot-window.ts): the dots under a post's stage
 * and the Detail Carousel. At most [MAXIMUM] dots around the active image, in order; a dot at the
 * window's edge is smaller ([PostDot.edge]) where more images continue beyond it.
 */
public object MediaDotWindow {
    public const val MAXIMUM: Int = 5

    public fun window(total: Int, active: Int): List<PostDot> {
        val length = min(MAXIMUM, total)
        val start = max(0, min(active - 2, total - length))
        return List(max(0, length)) { offset ->
            val index = start + offset
            PostDot(
                index = index,
                edge = index != active && ((offset == 0 && start > 0) || (offset == length - 1 && index < total - 1)),
            )
        }
    }
}
