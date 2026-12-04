package com.artvenn.reading

import com.artvenn.model.DiscoverInterestOption
import com.artvenn.model.InterestDimension
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The passed rule of discover-passed.ts and the interest card rules of discovery-feed.tsx (M13, M16). */
class DiscoverRulesTest {
    private val width = 390f
    private val height = 800f

    @Test
    fun aCardIsPassedOnceHalfOfItHasBeenInsideTheViewport() {
        assertTrue(DiscoverPassedRule.isPassed(CardBox(0f, 700f, 390f, 900f), width, height))
        assertFalse(DiscoverPassedRule.isPassed(CardBox(0f, 701f, 390f, 901f), width, height))
        assertTrue(DiscoverPassedRule.isPassed(CardBox(0f, 0f, 80f, 80f), width, height))
        // Partly beside the viewport horizontally: only the inside share counts.
        assertFalse(DiscoverPassedRule.isPassed(CardBox(300f, 0f, 500f, 100f), width, height))
        assertTrue(DiscoverPassedRule.isPassed(CardBox(290f, 0f, 490f, 100f), width, height))
    }

    @Test
    fun aCardIsPassedOnceItHasScrolledAboveTheTop() {
        assertTrue(DiscoverPassedRule.isPassed(CardBox(0f, -300f, 390f, 0f), width, height))
        assertTrue(DiscoverPassedRule.isPassed(CardBox(0f, -300f, 390f, -1f), width, height))
        // Tall card mostly above the top but not entirely: neither rule holds.
        assertFalse(DiscoverPassedRule.isPassed(CardBox(0f, -3000f, 390f, 10f), width, height))
    }

    @Test
    fun aBoxWithoutAreaNeverCounts() {
        assertFalse(DiscoverPassedRule.isPassed(CardBox(0f, -100f, 0f, -50f), width, height))
        assertFalse(DiscoverPassedRule.isPassed(CardBox(0f, 10f, 100f, 10f), width, height))
    }

    @Test
    fun reportsOnlyNewlyPassedOrdinals() {
        val boxes = mapOf(
            1L to CardBox(0f, -200f, 390f, -10f),
            2L to CardBox(0f, 0f, 390f, 200f),
            3L to CardBox(0f, 750f, 390f, 950f),
        )
        assertEquals(listOf(2L), DiscoverPassedRule.newlyPassed(boxes, width, height, seen = setOf(1L)))
    }

    @Test
    fun offersTheInterestCardOnlyUnderEveryCondition() {
        val open = DiscoverPreferences.DEFAULT
        assertTrue(InterestCardRules.offered(open, active = true))
        assertFalse(InterestCardRules.offered(open, active = false))
        assertFalse(InterestCardRules.offered(open.copy(enabled = false), active = true))
        assertFalse(InterestCardRules.offered(open.skipped(), active = true))
        assertFalse(InterestCardRules.offered(open.copy(interests = InterestChoices(era = listOf("唐"))), active = true))
        assertTrue(InterestCardRules.shown(offered = true, optionCount = 4, cardCount = 6))
        assertFalse(InterestCardRules.shown(offered = true, optionCount = 3, cardCount = 12))
        assertFalse(InterestCardRules.shown(offered = true, optionCount = 4, cardCount = 5))
        assertFalse(InterestCardRules.shown(offered = false, optionCount = 9, cardCount = 12))
    }

    @Test
    fun placesTheInterestCardAfterTheSixthCard() {
        val rows = InterestCardRules.rows((1..8).toList(), shown = true)
        assertEquals(9, rows.size)
        assertIs<DiscoverRow.InterestCard>(rows[6])
        assertEquals(DiscoverRow.Card(7), rows[7])
        assertEquals(8, InterestCardRules.rows((1..8).toList(), shown = false).size)
    }

    @Test
    fun groupsOptionsByDimensionInTheWebOrder() {
        val options = listOf(
            DiscoverInterestOption(InterestDimension.ERA, "唐", "唐", 3),
            DiscoverInterestOption(InterestDimension.CATEGORY, "碑刻", "碑刻", 3),
            DiscoverInterestOption(InterestDimension.ERA, "宋", "宋", 3),
        )
        val groups = InterestCardRules.groups(options)
        assertEquals(listOf(InterestDimension.CATEGORY, InterestDimension.ERA), groups.map { it.first })
        assertEquals(listOf("唐", "宋"), groups[1].second.map { it.value })
    }
}
