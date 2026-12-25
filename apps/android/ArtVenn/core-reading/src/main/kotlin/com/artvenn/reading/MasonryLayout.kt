package com.artvenn.reading

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The Home masonry (M12, M18, M19), ported from apps/web/features/home/catalog-masonry-layout.ts:
 * the column count, and the placement of measured cards into the shortest column with the
 * full-row rules. Lengths are in any one unit (the app uses pixels).
 */
public object MasonryLayout {
    /** `HOME_ALIGNED_ROW_TOLERANCE`: column bottoms this close count as aligned. */
    public const val ALIGNED_ROW_TOLERANCE: Double = 2.0
    public const val PC_MIN_COLUMNS: Int = 3
    public const val PC_MAX_COLUMNS: Int = 8
    public const val PC_MIN_CARD_WIDTH: Double = 220.0
    public const val PC_MAX_CARD_WIDTH: Double = 320.0

    public enum class Platform { PHONE, TABLET, PC }

    /** One card: its measured [height], and whether it asks to span every column. */
    public data class Item(public val height: Double, public val spanAll: Boolean = false)

    public data class Position(
        public val height: Double,
        public val width: Double,
        public val x: Double,
        public val y: Double,
    )

    public data class Result(public val height: Double, public val positions: List<Position>)

    /**
     * `resolveHomeMasonryColumns`: phone and tablet follow the layout setting (1 or 2); PC
     * adapts from three to eight columns. 碑刻 and 书帖 pass [FeedLayout.DOUBLE] on a phone.
     */
    public fun columns(availableWidth: Double, gap: Double, platform: Platform, layout: FeedLayout): Int {
        if (platform != Platform.PC) return if (layout == FeedLayout.SINGLE) 1 else 2
        val width = if (availableWidth.isFinite()) max(0.0, availableWidth) else 0.0
        val safeGap = if (gap.isFinite()) max(0.0, gap) else 0.0
        var columns = max(
            PC_MIN_COLUMNS,
            min(PC_MAX_COLUMNS, floor((width + safeGap) / (PC_MIN_CARD_WIDTH + safeGap)).toInt()),
        )
        var cardWidth = (width - safeGap * max(0, columns - 1)) / columns
        while (columns < PC_MAX_COLUMNS && cardWidth > PC_MAX_CARD_WIDTH) {
            columns += 1
            cardWidth = (width - safeGap * max(0, columns - 1)) / columns
        }
        return columns
    }

    /**
     * `layoutHomeMasonry`. A normal card goes to the shortest column (the first on a tie).
     * With [spanAtAlignedRows] (发现 全部, two columns) the first card and the next card once
     * ordinary cards have brought the bottoms back into line are full-width features. Without
     * it, a card asking to span (碑刻's ultra-wide image) spans only while the column bottoms
     * differ by at most [gap]; otherwise it is placed like a normal card, leaving no hole.
     * A full-width card starts at the tallest bottom and resets every column below it.
     */
    public fun layout(
        items: List<Item>,
        availableWidth: Double,
        columns: Int,
        gap: Double,
        spanAtAlignedRows: Boolean = false,
    ): Result {
        val safeColumns = max(1, columns)
        val safeGap = if (gap.isFinite()) max(0.0, gap) else 0.0
        val safeWidth = if (availableWidth.isFinite()) max(0.0, availableWidth) else 0.0
        val columnWidth = (safeWidth - safeGap * max(0, safeColumns - 1)) / safeColumns
        val heights = DoubleArray(safeColumns)
        val positions = ArrayList<Position>(items.size)
        var columnCardsSinceSpan = 0
        for (item in items) {
            val height = if (item.height.isFinite()) max(0.0, item.height) else 0.0
            val difference = heights.max() - heights.min()
            val alignedFeature = spanAtAlignedRows &&
                safeColumns == 2 &&
                (positions.isEmpty() || (columnCardsSinceSpan >= safeColumns && difference <= ALIGNED_ROW_TOLERANCE))
            val requestedSpan = !spanAtAlignedRows && item.spanAll && difference <= safeGap
            if (safeColumns > 1 && (alignedFeature || requestedSpan)) {
                val y = heights.max()
                positions += Position(height, safeWidth, 0.0, y)
                heights.fill(y + height + safeGap)
                columnCardsSinceSpan = 0
                continue
            }
            val shortest = heights.min()
            val column = heights.indexOfFirst { it == shortest }
            positions += Position(height, columnWidth, column * (columnWidth + safeGap), shortest)
            heights[column] = shortest + height + safeGap
            columnCardsSinceSpan += 1
        }
        val tallest = max(0.0, heights.maxOrNull() ?: 0.0)
        return Result(if (tallest > 0) max(0.0, tallest - safeGap) else 0.0, positions)
    }

    /**
     * Whether the card after [placed] spans every column when it asks to (the
     * `requestedSpan` rule of [layout] with aligned rows off): true while the column bottoms
     * after [placed] differ by at most [gap]. Used by a lazy grid that places cards itself in
     * the shortest column and needs this decision before measuring the next card.
     */
    public fun spanHonoured(placed: List<Item>, columns: Int, gap: Double): Boolean {
        val safeColumns = max(1, columns)
        if (safeColumns < 2) return false
        val safeGap = if (gap.isFinite()) max(0.0, gap) else 0.0
        val heights = DoubleArray(safeColumns)
        for (item in placed) {
            val height = if (item.height.isFinite()) max(0.0, item.height) else 0.0
            if (item.spanAll && heights.max() - heights.min() <= safeGap) {
                heights.fill(heights.max() + height + safeGap)
            } else {
                val shortest = heights.min()
                val column = heights.indexOfFirst { it == shortest }
                heights[column] = shortest + height + safeGap
            }
        }
        return heights.max() - heights.min() <= safeGap
    }

    /**
     * Whether the card after [placed] is a full-width feature of the aligned-rows layout (发现
     * 全部 in two columns, the `alignedFeature` rule of [layout]): the first card, or a card
     * once at least two ordinary cards followed the last full-width one and the column bottoms
     * differ by at most [ALIGNED_ROW_TOLERANCE]. An item of [placed] with `spanAll` is a row
     * that always takes the full width (the interest card); it resets the count like a feature.
     * Used by a lazy grid that needs this decision before measuring the next card.
     */
    public fun alignedFeatureAt(placed: List<Item>, columns: Int, gap: Double): Boolean {
        if (columns != 2) return false
        val safeGap = if (gap.isFinite()) max(0.0, gap) else 0.0
        val heights = DoubleArray(columns)
        var columnCardsSinceSpan = 0
        fun featureDue(first: Boolean): Boolean =
            first || (columnCardsSinceSpan >= columns && heights.max() - heights.min() <= ALIGNED_ROW_TOLERANCE)
        placed.forEachIndexed { index, item ->
            val height = if (item.height.isFinite()) max(0.0, item.height) else 0.0
            if (item.spanAll || featureDue(index == 0)) {
                heights.fill(heights.max() + height + safeGap)
                columnCardsSinceSpan = 0
            } else {
                val shortest = heights.min()
                val column = heights.indexOfFirst { it == shortest }
                heights[column] = shortest + height + safeGap
                columnCardsSinceSpan += 1
            }
        }
        return featureDue(placed.isEmpty())
    }
}
