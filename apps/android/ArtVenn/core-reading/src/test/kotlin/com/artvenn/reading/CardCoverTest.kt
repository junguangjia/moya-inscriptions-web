package com.artvenn.reading

import com.artvenn.model.FeedFit
import com.artvenn.model.FeedFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Ported from apps/web/features/home/catalog-card-media.test.tsx (every case), the cover cases
 * of apps/web/features/authors/content-card.test.tsx (panoramas and scrolls, tall covers, span
 * slots), catalog-card.integration.test.tsx (failed panorama ratio) and the stage and fit
 * cases 1 to 13 of apps/web/features/authors/feed-post-strip-geometry.test.ts.
 */
class CardCoverTest {
    private val contain = FeedFrame(FeedFit.CONTAIN)
    private fun cover(y: Double) = FeedFrame(FeedFit.COVER, y)

    /** The Web test's `[data-fit, data-feed-framing, --feed-media-y]` triple. */
    private fun framing(width: Long, height: Long, feed: FeedFrame?, span: Boolean = false): Triple<CoverFit?, FeedFraming?, String> {
        val p = CardCover.presentation(width, height, feed, span)
        val y = p.positionY?.let { "${format(FeedSlides.percent(it))}%" } ?: ""
        return Triple(if (p.framing == null) null else p.fit, p.framing, y)
    }

    private fun format(value: Double): String = if (value == Math.floor(value)) value.toLong().toString() else value.toString()

    private val unchanged = Triple<CoverFit?, FeedFraming?, String>(null, null, "")

    // catalog-card-media.test.tsx

    @Test
    fun showsTheAuthorsRegionOfAStillTallerThanItsBox() {
        assertEquals(Triple(CoverFit.COVER, FeedFraming.REGION, "0%"), framing(600, 1800, cover(0.0)))
        // The box keeps its own shape: 1:3 clamps to 3:4.
        assertEquals(0.75, CardCover.aspectRatio(600, 1800))
        assertTrue(CardCover.presentation(600, 1800, cover(0.0), false).tinted)
        assertEquals(Triple(CoverFit.COVER, FeedFraming.REGION, "66.67%"), framing(600, 1800, cover(0.6667)))
    }

    @Test
    fun keepsTheWholeStillWithBlankSidesThatAreNeverTinted() {
        assertEquals(Triple(CoverFit.CONTAIN, FeedFraming.WHOLE, ""), framing(600, 1800, contain))
        assertFalse(CardCover.presentation(600, 1800, contain, false).tinted)
    }

    @Test
    fun leavesAnUnframedCentredOrUntallCoverAsItWas() {
        assertEquals(unchanged, framing(600, 1800, null))
        assertEquals(unchanged, framing(600, 1800, cover(0.5)))
        for ((width, height) in listOf(600L to 800L, 800L to 600L)) {
            for (feed in listOf(contain, cover(0.0))) assertEquals(unchanged, framing(width, height, feed))
        }
        // Without framing the still keeps its asset colour while it loads.
        assertTrue(CardCover.presentation(600, 1800, null, false).tinted)
    }

    @Test
    fun framesACoverInACardCoveringEveryColumnByThatCardsThreeToTwoBox() {
        assertEquals(Triple(CoverFit.CONTAIN, FeedFraming.WHOLE, ""), framing(600, 800, contain, span = true))
        assertEquals(Triple(CoverFit.COVER, FeedFraming.REGION, "25%"), framing(600, 800, cover(0.25), span = true))
        assertEquals(unchanged, framing(900, 600, contain, span = true))
    }

    @Test
    fun keepsAFramingGoneDormantOffACardCoveringEveryColumn() {
        for ((width, height) in listOf(600L to 600L, 800L to 1000L)) {
            for (feed in listOf(contain, cover(0.0))) {
                assertEquals(unchanged, framing(width, height, feed, span = true))
                assertTrue(CardCover.presentation(width, height, feed, true).tinted)
            }
        }
        assertEquals(Triple(CoverFit.CONTAIN, FeedFraming.WHOLE, ""), framing(900, 1600, contain, span = true))
        assertEquals(Triple(CoverFit.COVER, FeedFraming.REGION, "0%"), framing(900, 1600, cover(0.0), span = true))
    }

    @Test
    fun measuresTheCardBoxAsTheStylesheetDrawsIt() {
        assertEquals(4.0 / 3.0, CardCover.boxRatio(600, 1800, false))
        assertEquals(2.0 / 3.0, CardCover.boxRatio(3000, 300, false))
        assertEquals(1.25, CardCover.boxRatio(1000, 1250, false))
        assertEquals(2.0 / 3.0, CardCover.boxRatio(600, 1800, true))
    }

    // content-card.test.tsx and catalog-card.integration.test.tsx

    @Test
    fun clampsPanoramasAndScrollsAndFallsBackToFourByThree() {
        assertEquals(1.5, CardCover.aspectRatio(3000, 300))
        assertEquals(0.75, CardCover.aspectRatio(300, 3000))
        // A failed panorama keeps the clamped box (900 x 300 -> 1.5).
        assertEquals(1.5, CardCover.aspectRatio(900, 300))
        assertEquals(4.0 / 3.0, CardCover.aspectRatio(0, 300))
        assertEquals(4.0 / 3.0, CardCover.aspectRatio(300, 0))
        assertEquals(CoverPresentation.CENTRED_COVER, CardCover.presentation(0, 0, contain, false))
    }

    @Test
    fun spansOnlyUltraWideImages() {
        assertTrue(CardCover.isUltraWide(2400, 1000))
        assertTrue(CardCover.isUltraWide(3000, 300))
        assertFalse(CardCover.isUltraWide(2399, 1000))
        assertFalse(CardCover.isUltraWide(0, 0))
        assertFalse(CardCover.isUltraWide(1000, -1))
    }

    @Test
    fun aSpanSlotFramesByItsOwnBox() {
        // content-card.test.tsx "span slot": 800 x 1000 with contain or cover y0 -> no framing;
        // 900 x 1600 contain -> whole.
        for (feed in listOf(contain, cover(0.0))) assertEquals(unchanged, framing(800, 1000, feed, span = true))
        assertEquals(Triple(CoverFit.CONTAIN, FeedFraming.WHOLE, ""), framing(900, 1600, contain, span = true))
    }

    @Test
    fun anUnfamiliarFitKeepsTheImageWhole() {
        assertEquals(Triple(CoverFit.CONTAIN, FeedFraming.WHOLE, ""), framing(600, 1800, FeedFrame(FeedFit.UNKNOWN)))
        // A cover without y is centred.
        assertEquals(unchanged, framing(600, 1800, FeedFrame(FeedFit.COVER, null)))
    }

    // feed-post-strip-geometry.test.ts

    @Test
    fun theStageFallsBackToASquareAndStaysWithinOneToFourByFive() {
        assertEquals(1.0, FeedSlides.stageAspect(null, null))
        assertEquals(1.0, FeedSlides.STAGE_MIN_RATIO)
        assertEquals(1.0, FeedSlides.stageAspect(3.0, 2.0))
        assertEquals(1.25, FeedSlides.stageAspect(4.0, 5.0))
        assertEquals(1.1, FeedSlides.stageAspect(1.0, 1.1), 1e-9)
        assertEquals(1.0, FeedSlides.stageAspect(1.0, 1.0))
        assertEquals(1.25, FeedSlides.stageAspect(9.0, 16.0))
        assertEquals(1.25, FeedSlides.STAGE_MAX_RATIO)
        for ((w, h) in listOf(0.0 to 100.0, Double.NaN to 100.0, 100.0 to Double.NaN, 0.0 to 0.0, 100.0 to 0.0, -1.0 to 100.0)) {
            assertEquals(1.0, FeedSlides.stageAspect(w, h), "$w x $h")
        }
    }

    @Test
    fun slideFitContainsShorterAndEqualImagesAndCoversTallerOnes() {
        assertEquals(CoverFit.CONTAIN, FeedSlides.fit(3.0, 2.0, 1.0))
        assertEquals(CoverFit.CONTAIN, FeedSlides.fit(1.0, 1.1, 1.25))
        assertEquals(CoverFit.CONTAIN, FeedSlides.fit(4.0, 5.0, 1.25))
        assertEquals(CoverFit.CONTAIN, FeedSlides.fit(1.0, 1.0, 1.0))
        assertEquals(CoverFit.COVER, FeedSlides.fit(9.0, 16.0, 1.25))
        assertEquals(CoverFit.COVER, FeedSlides.fit(1.0, 1.1, 1.0))
        // Float tolerance.
        assertEquals(CoverFit.CONTAIN, FeedSlides.fit(3.0, 3.0000001 * 1.1, 1.1))
        assertEquals(CoverFit.CONTAIN, FeedSlides.fit(1000.0, 1250.5, 1.25))
        assertEquals(CoverFit.COVER, FeedSlides.fit(1000.0, 1252.0, 1.25))
    }

    @Test
    fun theAuthorKeepsATallImageWholeOnlyWithContain() {
        assertEquals(CoverFit.CONTAIN, FeedSlides.fit(1.0, 3.0, 1.25, contain))
        assertEquals(CoverFit.COVER, FeedSlides.fit(1.0, 3.0, 1.25, cover(0.0)))
        assertEquals(CoverFit.COVER, FeedSlides.fit(1.0, 3.0, 1.25, cover(0.5)))
        for (feed in listOf(contain, cover(0.0), null)) assertEquals(CoverFit.CONTAIN, FeedSlides.fit(4.0, 3.0, 1.25, feed))
    }

    @Test
    fun aRegionGivesItsPercentageAndFraming() {
        for ((y, percent) in listOf(0.0 to 0.0, 1.0 to 100.0, 0.3333 to 33.33, 0.1234 to 12.34)) {
            assertEquals(percent, FeedSlides.percent(FeedSlides.positionY(1.0, 3.0, 1.25, cover(y))!!))
        }
        assertEquals(FeedFraming.REGION, FeedSlides.framing(1.0, 3.0, 1.25, cover(0.0)))
    }

    @Test
    fun centredWholeAndUnframedImagesHaveNoPosition() {
        assertEquals(0.5, FeedSlides.CENTRE_Y)
        assertNull(FeedSlides.positionY(1.0, 3.0, 1.25, cover(0.5)))
        assertNull(FeedSlides.framing(1.0, 3.0, 1.25, cover(0.5)))
        assertNull(FeedSlides.positionY(1.0, 3.0, 1.25, contain))
        assertEquals(FeedFraming.WHOLE, FeedSlides.framing(1.0, 3.0, 1.25, contain))
        assertNull(FeedSlides.positionY(1.0, 3.0, 1.25, null))
        assertNull(FeedSlides.framing(1.0, 3.0, 1.25, null))
    }

    @Test
    fun framingIsDormantWhenTheImageIsNotTaller() {
        for (feed in listOf(contain, cover(0.0))) {
            assertNull(FeedSlides.framing(4.0, 5.0, 1.25, feed))
            assertNull(FeedSlides.framing(16.0, 9.0, 1.0, feed))
        }
        assertEquals(FeedFraming.WHOLE, FeedSlides.framing(3.0, 4.0, 2.0 / 3.0, contain))
        assertNull(FeedSlides.framing(3.0, 4.0, 4.0 / 3.0, contain))
        assertEquals(25.0, FeedSlides.percent(FeedSlides.positionY(3.0, 4.0, 2.0 / 3.0, cover(0.25))!!))
    }
}
