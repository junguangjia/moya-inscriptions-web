package com.artvenn.reading

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The album dot window (M24): apps/web/features/detail/media-dot-window.test.ts in full, plus the spec's worked examples. */
class MediaDotWindowTest {
    @Test
    fun keepsTheActiveImageReachableInABoundedOrderedWindow() {
        for (total in listOf(0, 1, 3, 5, 6, 50)) {
            for (active in 0 until maxOf(1, total)) {
                val dots = MediaDotWindow.window(total, active)
                assertEquals(minOf(5, total), dots.size)
                if (total > 0) assertTrue(dots.any { it.index == active && !it.edge })
                assertTrue(dots.all { it.index in 0 until total })
                assertEquals(dots.map { it.index }.sorted(), dots.map { it.index })
            }
        }
        assertEquals(PostDot(4, edge = true), MediaDotWindow.window(50, 0).last())
        assertEquals(PostDot(45, edge = true), MediaDotWindow.window(50, 49).first())
    }

    @Test
    fun matchesTheWorkedExamples() {
        fun indices(total: Int, active: Int) = MediaDotWindow.window(total, active).map { it.index }
        fun edges(total: Int, active: Int) = MediaDotWindow.window(total, active).filter { it.edge }.map { it.index }
        assertEquals(emptyList(), indices(0, 0))
        assertEquals(listOf(0), indices(1, 0))
        assertEquals(listOf(0, 1, 2), indices(3, 1))
        assertEquals(emptyList(), edges(3, 1))
        assertEquals(listOf(0, 1, 2, 3, 4), indices(5, 4))
        assertEquals(emptyList(), edges(5, 4))
        assertEquals(listOf(0, 1, 2, 3, 4), indices(6, 0))
        assertEquals(listOf(4), edges(6, 0))
        assertEquals(listOf(1, 2, 3, 4, 5), indices(6, 3))
        assertEquals(listOf(1), edges(6, 3))
        assertEquals(listOf(1, 2, 3, 4, 5), indices(6, 5))
        assertEquals(listOf(1), edges(6, 5))
        assertEquals(listOf(4), edges(50, 0))
        assertEquals(listOf(23, 24, 25, 26, 27), indices(50, 25))
        assertEquals(listOf(23, 27), edges(50, 25))
        assertEquals(listOf(45), edges(50, 49))
        // The 书法模式 post row uses the same window.
        assertEquals(MediaDotWindow.window(8, 4), PostDots.window(8, 4))
    }
}
