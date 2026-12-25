package com.artvenn.reading

import com.artvenn.model.DiscoverInterestOption
import com.artvenn.model.InterestDimension

/**
 * A laid-out card box and the viewport, in the same pixel coordinates, with the
 * viewport starting at (0, 0).
 */
public data class CardBox(
    public val left: Float,
    public val top: Float,
    public val right: Float,
    public val bottom: Float,
) {
    public val width: Float get() = right - left
    public val height: Float get() = bottom - top
}

/** The passed rule of `discover-passed.ts` (M13). */
public object DiscoverPassedRule {
    /**
     * A card counts as passed once it has scrolled entirely above the top of the
     * viewport, or once at least half of its area lies inside the viewport. There
     * is no dwell time. A box without area (not laid out yet) never counts.
     */
    public fun isPassed(box: CardBox, viewportWidth: Float, viewportHeight: Float): Boolean {
        if (box.width <= 0f || box.height <= 0f) return false
        val visibleWidth = maxOf(0f, minOf(box.right, viewportWidth) - maxOf(box.left, 0f))
        val visibleHeight = maxOf(0f, minOf(box.bottom, viewportHeight) - maxOf(box.top, 0f))
        return box.bottom <= 0f || visibleWidth * visibleHeight >= (box.width * box.height) / 2f
    }

    /**
     * The ordinals among [boxes] that newly count as passed, skipping those in
     * [seen]. Report them in one batch; reporting an ordinal again is harmless.
     */
    public fun newlyPassed(
        boxes: Map<Long, CardBox>,
        viewportWidth: Float,
        viewportHeight: Float,
        seen: Set<Long>,
    ): List<Long> = boxes.filter { (ordinal, box) ->
        ordinal !in seen && isPassed(box, viewportWidth, viewportHeight)
    }.keys.toList()
}

/** A row of 发现: a card, or the interest card. */
public sealed interface DiscoverRow<out T> {
    public data class Card<T>(public val item: T) : DiscoverRow<T>

    public data object InterestCard : DiscoverRow<Nothing>
}

/** The interest card of 发现 (M16), from `discovery-feed.tsx` and `discover-recommendations.tsx`. */
public object InterestCardRules {
    /** The card follows this many cards. */
    public const val POSITION: Int = 6

    /** The fewest options for which the card is shown. */
    public const val MIN_OPTIONS: Int = 4

    /**
     * Whether the card may be offered: 发现 is active, personalization is on, the
     * card was not dismissed and no interest is chosen. The options are requested
     * only while this holds.
     */
    public fun offered(preferences: DiscoverPreferences, active: Boolean): Boolean =
        active && preferences.enabled && !preferences.dismissed && preferences.interests.isEmpty()

    /** Whether the card is shown: offered, at least [MIN_OPTIONS] options and at least [POSITION] cards. */
    public fun shown(offered: Boolean, optionCount: Int, cardCount: Int): Boolean =
        offered && optionCount >= MIN_OPTIONS && cardCount >= POSITION

    /** The rows of the feed, with the full-width interest card after the sixth card when [shown]. */
    public fun <T> rows(items: List<T>, shown: Boolean): List<DiscoverRow<T>> {
        val cards = items.map { DiscoverRow.Card(it) }
        return if (shown) cards.take(POSITION) + DiscoverRow.InterestCard + cards.drop(POSITION) else cards
    }

    /**
     * The option groups in the order 类别, 书体, 时代, each in server order; a
     * dimension without options has no group.
     */
    public fun groups(options: List<DiscoverInterestOption>): List<Pair<InterestDimension, List<DiscoverInterestOption>>> =
        InterestDimension.entries.mapNotNull { dimension ->
            options.filter { it.dimension == dimension }.takeIf { it.isNotEmpty() }?.let { dimension to it }
        }
}
