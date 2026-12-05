package com.artvenn.reading

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CatalogZoomGeometryTest {
    @Test
    fun rowMajorCellsIncludeOnlyAvailableOverlapAtTheFarEdge() {
        assertEquals(ZoomTileRect(0, 0, 1026, 1025), CatalogZoomGeometry.tile(2050, 1025, 1024, 2, 0))
        assertEquals(ZoomTileRect(1024, 0, 1026, 1025), CatalogZoomGeometry.tile(2050, 1025, 1024, 2, 1))
        assertEquals(ZoomTileRect(2048, 1024, 2, 1), CatalogZoomGeometry.tile(2050, 1025, 1024, 2, 5))
        assertFailsWith<IllegalArgumentException> { CatalogZoomGeometry.tile(2050, 1025, 1024, 2, 6) }
    }

    @Test
    fun transformedBoundsPrioritizeVisibleCellsAndClipOffstageMedia() {
        val left = ZoomStageRect(left = -1024.0, top = 0.0, width = 2048.0, height = 2048.0)
        val topLeft = ZoomStageRect(left = 0.0, top = 0.0, width = 2048.0, height = 2048.0)
        val offscreen = topLeft.copy(left = 512.0)
        assertEquals(listOf(1), CatalogZoomGeometry.visible(2048, 2048, 1024, 2, left, 512, 512))
        assertEquals(listOf(0), CatalogZoomGeometry.visible(2048, 2048, 1024, 2, topLeft, 512, 512))
        assertEquals(emptyList(), CatalogZoomGeometry.visible(2048, 2048, 1024, 2, offscreen, 512, 512))
    }

    @Test
    fun theViewerFallsBackWhenItsVisibleGridCannotFitTheDecodeBudget() {
        val allVisible = ZoomStageRect(0.0, 0.0, 512.0, 512.0)
        assertNull(CatalogZoomGeometry.visible(8192, 8192, 1024, 2, allVisible, 512, 512))
        val badTransform = allVisible.copy(width = Double.NaN)
        assertEquals(emptyList(), CatalogZoomGeometry.visible(8192, 8192, 1024, 2, badTransform, 512, 512))
    }
}
