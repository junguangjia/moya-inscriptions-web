package com.artvenn.reading

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The Viewer's pure geometry, ported from the pure cases of
 * apps/web/features/detail/catalog-viewer.test.tsx (G1 to G3), and its progressive display from
 * the worked example of the same file (stage 400 x 600, a 1600 x 900 anchor with 480, 1080, 1600
 * and 3200 candidates) with the rest/upgrade rules of responsive-media.ts (M25, M27, P4).
 */
class ViewerGeometryTest {
    private val origin = "https://media.example.invalid/r"
    private fun rendition(width: Int, height: Int) = RenditionCandidate("$origin/${width}x$height.webp", width, height)
    private fun media(list: List<RenditionCandidate>?, anchor: RenditionCandidate) =
        ResponsiveMedia(anchor.src, anchor.width.toLong(), anchor.height.toLong(), list)

    private val thumb = rendition(480, 270)
    private val cover = rendition(1080, 608)
    private val display = rendition(1600, 900)
    private val zoom = rendition(3200, 1800)
    private val landscape = media(listOf(thumb, cover, display, zoom), display)

    // G1: locks a decisive axis and applies the accepted release threshold.
    @Test
    fun locksADecisiveAxisAndAppliesTheReleaseThreshold() {
        assertNull(ViewerGeometry.resolveAxis(6.0, 2.0))
        assertEquals(ViewerAxis.HORIZONTAL, ViewerGeometry.resolveAxis(20.0, 4.0))
        assertEquals(ViewerAxis.VERTICAL, ViewerGeometry.resolveAxis(4.0, 20.0))
        assertNull(ViewerGeometry.resolveAxis(20.0, 18.0))
        assertFalse(ViewerGeometry.shouldCommitSwipe(47.0, 0.0, 200.0, 0.0))
        assertTrue(ViewerGeometry.shouldCommitSwipe(48.0, 0.0, 200.0, 0.0))
        assertTrue(ViewerGeometry.shouldCommitSwipe(4.0, 0.0, 300.0, 0.56))
        assertFalse(ViewerGeometry.shouldCommitSwipe(60.0, 80.0, 200.0, 1.0))
    }

    @Test
    fun theCommitDistanceIsFortyEightOrEighteenPercentOfTheStage() {
        assertEquals(48.0, ViewerGeometry.commitDistance(200.0))
        assertEquals(72.0, ViewerGeometry.commitDistance(400.0), 1e-9)
        assertEquals(0.24, ViewerGeometry.commitFraction(200.0), 1e-9)
        assertEquals(0.18, ViewerGeometry.commitFraction(400.0), 1e-9)
        assertEquals(0.5, ViewerGeometry.commitFraction(0.0))
        // A release just short of the distance on a wide stage stays, unless it is fast.
        assertFalse(ViewerGeometry.shouldCommitSwipe(71.0, 0.0, 400.0, 0.2))
        assertTrue(ViewerGeometry.shouldCommitSwipe(72.0, 0.0, 400.0, 0.2))
    }

    // G2: contains media, bounds scale, and clamps pan to the zoomed image.
    @Test
    fun containsMediaBoundsScaleAndClampsPan() {
        val fit = ViewerGeometry.fit(400.0, 800.0, 600.0, 600.0)
        assertEquals(600.0, fit.height)
        assertEquals(300.0, fit.width)
        assertEquals(4.0, fit.maxScale)
        assertEquals(ViewerPanBounds(0.0, 300.0), ViewerGeometry.panBounds(fit, 2.0))
        assertEquals(ViewerTransform(4.0, 300.0, -900.0), ViewerGeometry.clamp(fit, ViewerTransform(9.0, 500.0, -2000.0)))
        // Below 1 the scale returns to fit, centred.
        assertEquals(ViewerTransform.FIT, ViewerGeometry.clamp(fit, ViewerTransform(0.5, 40.0, 40.0)))
    }

    // G3: sets the zoom ceiling from the widest candidate, between 4x and 8x.
    @Test
    fun setsTheZoomCeilingFromTheWidestCandidate() {
        assertEquals(4.0, ViewerGeometry.fit(1600.0, 900.0, 400.0, 600.0).maxScale)
        assertEquals(4.0, ViewerGeometry.fit(1600.0, 900.0, 400.0, 600.0, 1600.0).maxScale)
        assertEquals(6.0, ViewerGeometry.fit(1600.0, 900.0, 400.0, 600.0, 2400.0).maxScale)
        assertEquals(8.0, ViewerGeometry.fit(1600.0, 900.0, 400.0, 600.0, 3200.0).maxScale)
        assertEquals(8.0, ViewerGeometry.fit(1600.0, 900.0, 400.0, 600.0, 12800.0).maxScale)
        val fit = ViewerGeometry.fit(1600.0, 900.0, 400.0, 600.0, 3200.0)
        assertEquals(225.0, fit.height)
        assertEquals(400.0, fit.width)
    }

    @Test
    fun theDetailWidthIsTheWidestUsableCandidateElseTheMedia() {
        assertEquals(3200.0, ViewerGeometry.detailWidth(landscape))
        assertEquals(1600.0, ViewerGeometry.detailWidth(media(null, display)))
        // Worked example: max zoom 3200 / 400 = 8x; without candidates 1600 / 400 = 4x.
        assertEquals(8.0, ViewerGeometry.fit(1600.0, 900.0, 400.0, 600.0, ViewerGeometry.detailWidth(landscape)).maxScale)
        assertEquals(4.0, ViewerGeometry.fit(1600.0, 900.0, 400.0, 600.0, ViewerGeometry.detailWidth(media(null, display))).maxScale)
    }

    @Test
    fun zoomingKeepsTheFocalPointUntilClamped() {
        val fit = ViewerGeometry.fit(400.0, 600.0, 400.0, 600.0)
        // Zooming 2x at 100 px right of centre keeps that image point under the finger.
        val zoomed = ViewerGeometry.zoomAt(fit, ViewerTransform.FIT, 100.0, 0.0, 2.0)
        assertEquals(ViewerTransform(2.0, -100.0, 0.0), zoomed)
        // Past the ceiling the scale clamps.
        assertEquals(4.0, ViewerGeometry.zoomAt(fit, zoomed, 0.0, 0.0, 40.0).scale)
        assertTrue(ViewerGeometry.isZoomed(1.06))
        assertFalse(ViewerGeometry.isZoomed(1.05))
    }

    @Test
    fun aDragTowardAMissingNeighbourRubberBands() {
        // Left to right: the first image resists a rightward drag, the last a leftward one.
        assertEquals(80.0 * 0.32, ViewerGeometry.dragOffset(80.0, 0, 3, rightToLeft = false), 1e-9)
        assertEquals(-80.0, ViewerGeometry.dragOffset(-80.0, 0, 3, rightToLeft = false))
        assertEquals(-80.0 * 0.32, ViewerGeometry.dragOffset(-80.0, 2, 3, rightToLeft = false), 1e-9)
        // Right to left: the next image lies to the left, so the first resists a leftward drag.
        assertEquals(-80.0 * 0.32, ViewerGeometry.dragOffset(-80.0, 0, 3, rightToLeft = true), 1e-9)
        assertEquals(80.0, ViewerGeometry.dragOffset(80.0, 0, 3, rightToLeft = true))
    }

    @Test
    fun theCounterShowsOnlyForSeveralImagesAndPagingStopsAtTheEnds() {
        assertFalse(ViewerPaging.showsCounter(1))
        assertTrue(ViewerPaging.showsCounter(2))
        assertEquals(1, ViewerPaging.position(0))
        assertNull(ViewerPaging.previous(0))
        assertEquals(0, ViewerPaging.previous(1))
        assertEquals(2, ViewerPaging.next(1, 3))
        assertNull(ViewerPaging.next(2, 3))
        assertEquals(1, ViewerPaging.indexOf(listOf("a", "b"), "b"))
        assertNull(ViewerPaging.indexOf(listOf("a", "b"), "c"))
    }

    // Worked example rows 1 to 3: the fit candidate per density.
    @Test
    fun opensOnTheFitCandidatePerDensityWithinThePixelBound() {
        fun opening(m: ResponsiveMedia, density: Double) =
            ViewerProgression.fitCandidate(m, ViewerProgression.fitDemand(m, 400.0 * density, 600.0 * density))
        assertSame(cover, opening(landscape, 2.0))
        assertSame(display, opening(landscape, 3.0))
        val huge = rendition(6400, 3600)
        assertSame(zoom, opening(media(listOf(thumb, cover, display, zoom, huge), display), 10.0))
        // A narrower stage at density 1 opens on the thumbnail.
        assertSame(thumb, opening(landscape, 1.0))
        // Media without a usable list show their anchor and never upgrade.
        val legacy = media(null, display)
        assertEquals(display, opening(legacy, 2.0))
        assertFalse(ViewerProgression.isProgressive(legacy))
        assertNull(ViewerProgression.dueUpgrade(legacy, ViewerProgression.initial(legacy, 800.0), 99_999.0, emptySet()))
    }

    // Worked example rows 4 and 5: upgrades on zoom only, past the headroom.
    @Test
    fun upgradesOnlyOnZoomPastTheHeadroom() {
        val fitDemand = ViewerProgression.fitDemand(landscape, 800.0, 1200.0)
        var held = ViewerProgression.initial(landscape, fitDemand)
        assertEquals(HeldRendition(cover, upgraded = false), held)
        // At fit and at a small zoom nothing is due: `full` is never requested without zoom.
        assertNull(ViewerProgression.dueUpgrade(landscape, held, fitDemand, emptySet()))
        assertNull(ViewerProgression.dueUpgrade(landscape, held, 1080 * 1.15, emptySet()))
        // Pinch 2x: demand 1600 > 1080 x 1.15.
        val two = ViewerProgression.dueUpgrade(landscape, held, fitDemand * 2, emptySet())
        assertSame(display, two)
        held = ViewerProgression.accept(held, two!!)
        assertEquals(HeldRendition(display, upgraded = true), held)
        // Pinch 4x: demand 3200 > 1600 x 1.15.
        val four = ViewerProgression.dueUpgrade(landscape, held, fitDemand * 4, emptySet())
        assertSame(zoom, four)
        held = ViewerProgression.accept(held, four!!)
        // At the widest nothing more is due, whatever the zoom.
        assertNull(ViewerProgression.dueUpgrade(landscape, held, fitDemand * 8, emptySet()))
    }

    @Test
    fun theHeldRenditionNeverShrinks() {
        val held = HeldRendition(zoom, upgraded = true)
        // Zooming out, resetting or a late narrower decode keep the widest held.
        assertSame(held, ViewerProgression.accept(held, display))
        assertSame(held, ViewerProgression.accept(held, zoom))
        assertNull(ViewerProgression.dueUpgrade(landscape, held, 400.0, emptySet()))
    }

    @Test
    fun aRefusedUpgradeKeepsTheCurrentImageAndIsNeverOfferedAgain() {
        val held = ViewerProgression.initial(landscape, 800.0)
        // The 3200 candidate failed: a demand that wants it gets nothing wider than 1600 instead.
        assertSame(display, ViewerProgression.dueUpgrade(landscape, held, 3000.0, setOf(zoom.src)))
        val atDisplay = ViewerProgression.accept(held, display)
        assertNull(ViewerProgression.dueUpgrade(landscape, atDisplay, 9000.0, setOf(zoom.src)))
        // An upgraded image that fails on screen returns to the fit candidate, without failure.
        assertEquals(held, ViewerProgression.onShownFailure(atDisplay, landscape, 800.0))
        // A failing fit candidate is the failure itself.
        assertNull(ViewerProgression.onShownFailure(held, landscape, 800.0))
    }

    @Test
    fun aLongScrollOpensWithinTheBoundAndUpgradesToItsAnchor() {
        val bounded = rendition(81, 1080)
        val scroll = rendition(1200, 16000)
        val m = media(listOf(rendition(36, 480), bounded, scroll), scroll)
        assertTrue(1200L * 16000 > RenditionSelection.VIEWER_INITIAL_MAX_PIXELS)
        val held = ViewerProgression.initial(m, 190.0)
        assertSame(bounded, held.candidate)
        assertSame(scroll, ViewerProgression.dueUpgrade(m, held, 190.0, emptySet()))
    }
}
