package com.artvenn.designsystem

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class DockLayoutTest {
    @Test
    fun theCoverClearanceUsesTheSameBottomOffsetAsTheExpandedDock() {
        assertEquals(68.dp, artVennBottomBarClearance(0.dp))
        assertEquals(84.dp, artVennBottomBarClearance(24.dp))
    }

    @Test
    fun phoneDockMeasuresTheRailAndCreateActionOnOneBaseline() {
        assertEquals(DockMeasure(299, 60, 10, 60), measureDock(369, 60, 44, 10, true, 0f))
        assertEquals(DockMeasure(44, 44, 10, 44), measureDock(369, 60, 44, 10, true, 1f))
        assertEquals(DockMeasure(44, 0, 0, 44), measureDock(369, 60, 44, 10, false, 1f))
    }

    @Test
    fun dragUsesTheCurrentDestinationAndClampsAtTheEnds() {
        assertEquals(1.75f, dockDragIndex(1, 75f, 100f, 3, rtl = false), 0f)
        assertEquals(2f, dockDragIndex(1, 600f, 100f, 3, rtl = false), 0f)
        assertEquals(0.25f, dockDragIndex(1, 75f, 100f, 3, rtl = true), 0f)
    }
}
