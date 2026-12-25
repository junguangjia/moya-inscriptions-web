package com.artvenn.reading

import com.artvenn.reading.MasonryLayout.Item
import com.artvenn.reading.MasonryLayout.Platform
import com.artvenn.reading.MasonryLayout.Position
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Ported from apps/web/features/home/catalog-masonry-layout.test.ts (every case). */
class MasonryLayoutTest {
    private fun items(vararg heights: Int) = heights.map { Item(it.toDouble()) }

    private fun position(height: Int, width: Int, x: Int, y: Int) =
        Position(height.toDouble(), width.toDouble(), x.toDouble(), y.toDouble())

    @Test
    fun usesTheExplicitHomePreferenceOnPhoneAndTablet() {
        for (platform in listOf(Platform.PHONE, Platform.TABLET)) {
            assertEquals(1, MasonryLayout.columns(900.0, 20.0, platform, FeedLayout.SINGLE))
            assertEquals(2, MasonryLayout.columns(900.0, 20.0, platform, FeedLayout.DOUBLE))
        }
    }

    @Test
    fun ignoresTheHomePreferenceAndAdaptsPcFromThreeToEightColumns() {
        assertEquals(3, MasonryLayout.columns(600.0, 20.0, Platform.PC, FeedLayout.SINGLE))
        assertEquals(4, MasonryLayout.columns(1_024.0, 20.0, Platform.PC, FeedLayout.SINGLE))
        assertEquals(6, MasonryLayout.columns(1_440.0, 20.0, Platform.PC, FeedLayout.DOUBLE))
        assertEquals(8, MasonryLayout.columns(3_000.0, 20.0, Platform.PC, FeedLayout.DOUBLE))
    }

    @Test
    fun placesNormalCardsDeterministicallyIntoTheShortestColumn() {
        val result = MasonryLayout.layout(items(100, 80, 120), 220.0, 2, 20.0)
        assertEquals(
            listOf(position(100, 100, 0, 0), position(80, 100, 120, 0), position(120, 100, 120, 100)),
            result.positions,
        )
        assertEquals(220.0, result.height)
        assertEquals(result, MasonryLayout.layout(items(100, 80, 120), 220.0, 2, 20.0))
    }

    @Test
    fun spansTheFullWidthAndResetsEveryColumnBelowTheSpanningCard() {
        val result = MasonryLayout.layout(
            listOf(Item(100.0), Item(80.0), Item(50.0, spanAll = true), Item(40.0)),
            220.0,
            2,
            20.0,
        )
        assertEquals(
            listOf(position(100, 100, 0, 0), position(80, 100, 120, 0), position(50, 220, 0, 120), position(40, 100, 0, 190)),
            result.positions,
        )
        assertEquals(230.0, result.height)
    }

    @Test
    fun fillsTheShorterColumnInsteadOfMakingAPanoramaLeaveALargeHole() {
        val result = MasonryLayout.layout(
            listOf(Item(240.0), Item(80.0), Item(50.0, spanAll = true), Item(60.0)),
            220.0,
            2,
            20.0,
        )
        assertEquals(position(50, 100, 120, 100), result.positions[2])
        assertEquals(170.0, result.positions[3].y)
        assertEquals(240.0, result.height)
    }

    @Test
    fun featuresTheFirstHomeCardAndTheNextItemAtEachAlignedPair() {
        val result = MasonryLayout.layout(items(100, 80, 80, 110, 60, 61, 90), 220.0, 2, 20.0, spanAtAlignedRows = true)
        assertEquals(listOf(220.0, 100.0, 100.0, 220.0, 100.0, 100.0, 220.0), result.positions.map { it.width })
        assertEquals(listOf(0.0, 120.0, 120.0, 220.0, 350.0, 350.0, 431.0), result.positions.map { it.y })
        assertEquals(521.0, result.height)
    }

    @Test
    fun waitsForAccumulatedBottomsToAlignWithoutMovingOrDuplicatingItems() {
        val heights = listOf(100, 100, 40, 40, 55, 55, 80)
        val result = MasonryLayout.layout(items(*heights.toIntArray()), 220.0, 2, 20.0, spanAtAlignedRows = true)
        assertEquals(heights.map(Int::toDouble), result.positions.map { it.height })
        assertEquals(listOf(220.0, 100.0, 100.0, 100.0, 220.0, 100.0, 100.0), result.positions.map { it.width })
        assertEquals(240.0, result.positions[4].y)
    }

    @Test
    fun doesNotTurnNearButUnequalRowsOrConsecutiveItemsIntoFeatureRows() {
        val result = MasonryLayout.layout(items(100, 80, 83, 50), 220.0, 2, 20.0, spanAtAlignedRows = true)
        assertEquals(listOf(220.0, 100.0, 100.0, 100.0), result.positions.map { it.width })
    }

    @Test
    fun preservesNonPairedLayoutsWithOneThreeOrFiveColumns() {
        for (columns in listOf(1, 3, 5)) {
            val list = items(100, 80, 80, 50)
            assertEquals(
                MasonryLayout.layout(list, 600.0, columns, 20.0),
                MasonryLayout.layout(list, 600.0, columns, 20.0, spanAtAlignedRows = true),
                "columns $columns",
            )
        }
    }

    @Test
    fun neverPlacesACardOutsideTheMeasuredContainer() {
        val width = 760.0
        val result = MasonryLayout.layout(List(18) { Item(80.0 + (it * 47) % 190) }, width, 3, 20.0)
        for (p in result.positions) {
            assertTrue(p.x >= 0)
            assertTrue(p.x + p.width <= width)
            assertTrue(p.y >= 0)
        }
        for (left in result.positions.indices) {
            for (right in left + 1 until result.positions.size) {
                val a = result.positions[left]
                val b = result.positions[right]
                val overlaps = a.x < b.x + b.width && a.x + a.width > b.x && a.y < b.y + b.height && a.y + a.height > b.y
                assertFalse(overlaps)
            }
        }
    }

    @Test
    fun spanHonouredAgreesWithTheLayoutForEveryPrefix() {
        // The lazy grid asks, before measuring a card that wants to span, whether the layout
        // would honour it; the answer must match the full layout's placement.
        val list = listOf(
            Item(100.0), Item(80.0), Item(50.0, true), Item(40.0), Item(240.0), Item(70.0, true),
            Item(90.0), Item(60.0, true), Item(30.0), Item(30.0, true),
        )
        val result = MasonryLayout.layout(list, 220.0, 2, 12.0)
        for ((index, item) in list.withIndex()) {
            if (!item.spanAll) continue
            val spans = result.positions[index].width == 220.0
            assertEquals(spans, MasonryLayout.spanHonoured(list.take(index), 2, 12.0), "item $index")
        }
        assertFalse(MasonryLayout.spanHonoured(emptyList(), 1, 12.0))
        assertTrue(MasonryLayout.spanHonoured(emptyList(), 2, 12.0))
    }

    @Test
    fun alignedFeatureAtAgreesWithTheAlignedLayoutForEveryPrefix() {
        // The 发现 grid asks before measuring each card whether it is a full-width feature; the
        // answer must match the aligned-rows layout (the cases above).
        val cases = listOf(listOf(100, 80, 80, 110, 60, 61, 90), listOf(100, 100, 40, 40, 55, 55, 80), listOf(100, 80, 83, 50))
        for (heights in cases) {
            val list = items(*heights.toIntArray())
            val result = MasonryLayout.layout(list, 220.0, 2, 20.0, spanAtAlignedRows = true)
            for (index in list.indices) {
                val feature = result.positions[index].width == 220.0
                assertEquals(feature, MasonryLayout.alignedFeatureAt(list.take(index), 2, 20.0), "$heights item $index")
            }
        }
        assertFalse(MasonryLayout.alignedFeatureAt(emptyList(), 1, 12.0))
    }

    @Test
    fun aRowThatAlwaysSpansResetsTheAlignedCount() {
        // A feature, two aligned cards, then the full-width interest card: the next two cards
        // are ordinary, and the card after them is a feature once the bottoms align again.
        val placed = listOf(Item(100.0), Item(80.0), Item(80.0), Item(200.0, spanAll = true))
        assertFalse(MasonryLayout.alignedFeatureAt(placed, 2, 20.0))
        assertFalse(MasonryLayout.alignedFeatureAt(placed + Item(60.0), 2, 20.0))
        assertTrue(MasonryLayout.alignedFeatureAt(placed + Item(60.0) + Item(61.0), 2, 20.0))
        assertFalse(MasonryLayout.alignedFeatureAt(placed + Item(60.0) + Item(70.0), 2, 20.0))
    }
}
