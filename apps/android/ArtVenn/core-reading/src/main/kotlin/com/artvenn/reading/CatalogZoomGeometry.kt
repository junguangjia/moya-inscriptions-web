package com.artvenn.reading

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

public data class ZoomStageRect(public val left: Double, public val top: Double, public val width: Double, public val height: Double)
public data class ZoomTileRect(public val left: Int, public val top: Int, public val width: Int, public val height: Int)

/** Cell geometry for the published non-pyramidal Web grid. Bounds are expressed in device pixels. */
public object CatalogZoomGeometry {
    public const val MOUNT_RATIO: Double = 1.15
    public const val CELL_BUDGET: Int = 24
    public const val IN_FLIGHT: Int = 4
    public const val FAILURE_LIMIT: Int = 3
    public const val SCALE_CAP: Double = 40.0

    public fun tile(width: Int, height: Int, edge: Int, overlap: Int, cell: Int): ZoomTileRect {
        require(width > 0 && height > 0 && edge > 0 && overlap >= 0)
        val columns = cellsAcross(width, edge)
        require(cell >= 0 && cell.toLong() < columns.toLong() * cellsAcross(height, edge))
        val left = (cell % columns) * edge
        val top = (cell / columns) * edge
        return ZoomTileRect(left, top, minOf(edge + overlap, width - left), minOf(edge + overlap, height - top))
    }

    /**
     * Returns null if the visible region would exceed the bounded decoded-cell budget. An empty
     * list is a valid viewport with no intersection. Overlaps belong to the cells on their left
     * and top, as in the Web list.
     */
    public fun visible(
        width: Int,
        height: Int,
        edge: Int,
        overlap: Int,
        bounds: ZoomStageRect,
        stageWidth: Int,
        stageHeight: Int,
    ): List<Int>? {
        if (width <= 0 || height <= 0 || edge <= 0 || stageWidth <= 0 || stageHeight <= 0 ||
            !bounds.width.isFinite() || !bounds.height.isFinite() || !bounds.left.isFinite() || !bounds.top.isFinite() ||
            bounds.width <= 0 || bounds.height <= 0
        ) return emptyList()
        val x = width / bounds.width
        val y = height / bounds.height
        val left = (-bounds.left * x).coerceIn(0.0, width.toDouble())
        val top = (-bounds.top * y).coerceIn(0.0, height.toDouble())
        val right = ((stageWidth - bounds.left) * x).coerceIn(0.0, width.toDouble())
        val bottom = ((stageHeight - bounds.top) * y).coerceIn(0.0, height.toDouble())
        if (right <= left || bottom <= top) return emptyList()
        val columns = cellsAcross(width, edge)
        val rows = cellsAcross(height, edge)
        val firstColumn = floor(left / edge).toInt()
        val firstRow = floor(top / edge).toInt()
        val lastColumn = (ceil(right / edge).toInt() - 1).coerceAtMost(columns - 1)
        val lastRow = (ceil(bottom / edge).toInt() - 1).coerceAtMost(rows - 1)
        val count = (lastColumn - firstColumn + 1).toLong() * (lastRow - firstRow + 1)
        if (count > CELL_BUDGET || columns.toLong() * rows > Int.MAX_VALUE) return null
        val centreX = (left + right) / 2
        val centreY = (top + bottom) / 2
        return buildList {
            for (row in firstRow..lastRow) {
                for (column in firstColumn..lastColumn) add(row * columns + column)
            }
        }.sortedWith(compareBy<Int> { index ->
            val rect = tile(width, height, edge, overlap, index)
            hypot(rect.left + rect.width / 2.0 - centreX, rect.top + rect.height / 2.0 - centreY)
        }.thenBy { it })
    }

    private fun cellsAcross(length: Int, edge: Int): Int = 1 + (length - 1) / edge
}
