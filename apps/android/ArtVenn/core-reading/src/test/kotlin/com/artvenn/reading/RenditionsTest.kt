package com.artvenn.reading

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Ported from apps/web/features/media/responsive-media.test.ts. Selection, the
 * Viewer and the placeholder are ported case by case; `srcset` writing becomes
 * the anchor fallback it causes; `sizes` strings become slot demands for the A1
 * phone surfaces (M24, M25, M27).
 */
class RenditionsTest {
    private val origin = "https://media.example.invalid/r"
    private fun rendition(width: Int, height: Int) = RenditionCandidate("$origin/${width}x$height.webp", width, height)
    private fun detail(list: List<RenditionCandidate>?, anchor: RenditionCandidate) =
        ResponsiveMedia(anchor.src, anchor.width.toLong(), anchor.height.toLong(), list)

    private val thumb = rendition(480, 270)
    private val cover = rendition(1080, 608)
    private val display = rendition(1600, 900)
    private val zoom = rendition(3200, 1800)
    private val landscape = detail(listOf(thumb, cover, display, zoom), display)

    // rendition selection: picks the smallest candidate covering the demand, else the widest.
    @Test
    fun picksTheSmallestCoveringCandidateElseTheWidest() {
        val list = listOf(thumb, cover, display)
        assertSame(thumb, RenditionSelection.pick(list, 1.0))
        assertSame(thumb, RenditionSelection.pick(list, 480.0))
        assertSame(cover, RenditionSelection.pick(list, 481.0))
        assertSame(display, RenditionSelection.pick(list, 1600.0))
        assertSame(display, RenditionSelection.pick(list, 9000.0))
        assertNull(RenditionSelection.pick(emptyList(), 100.0))
    }

    // rendition selection: offers inline surfaces the candidates up to the anchor, never a zoom level.
    @Test
    fun offersInlineSurfacesCandidatesUpToTheAnchor() {
        assertEquals(listOf(thumb, cover, display), RenditionSelection.inline(landscape))
        assertEquals(listOf(thumb, cover), RenditionSelection.inline(detail(listOf(thumb, cover, display), cover)))
        val scrollThumb = rendition(480, 36)
        val scrollCover = rendition(1080, 81)
        val scrollDisplay = rendition(16000, 1200)
        assertEquals(
            listOf(scrollThumb, scrollCover, scrollDisplay),
            RenditionSelection.inline(detail(listOf(scrollThumb, scrollCover, scrollDisplay), scrollDisplay)),
        )
    }

    // rendition selection: orders candidates, keeps one per width and refuses an unusable list.
    @Test
    fun ordersKeepsOnePerWidthAndRefusesAnUnusableList() {
        assertEquals(listOf(thumb, cover, display), RenditionSelection.inline(detail(listOf(display, thumb, cover, rendition(480, 271)), display)))
        assertEquals(emptyList(), RenditionSelection.inline(landscape.copy(src = "$origin/legacy.webp")))
        assertEquals(emptyList(), RenditionSelection.inline(landscape.copy(renditions = null)))
        // A malformed candidate (the Web's string width) cannot be typed here; a zero size or empty source can.
        assertEquals(emptyList(), RenditionSelection.inline(detail(listOf(thumb, display.copy(width = 0)), display)))
        assertEquals(emptyList(), RenditionSelection.inline(detail(listOf(thumb.copy(src = ""), display), display)))
    }

    // srcset: writes w descriptors, one per width -> the slot picks among the same candidates.
    @Test
    fun aSlotChoosesAmongTheInlineCandidates() {
        assertEquals(thumb, RenditionSelection.inlineRendition(landscape, 400.0))
        assertEquals(cover, RenditionSelection.inlineRendition(landscape, 1000.0))
        assertEquals(display, RenditionSelection.inlineRendition(landscape, 3000.0))
    }

    // srcset: emits no srcset when a URL cannot be written into it -> the anchor is used.
    @Test
    fun usesTheAnchorWhenACandidateSourceHasWhitespaceOrAComma() {
        for (src in listOf("$origin/with space.webp", "$origin/with,comma.webp", "$origin/tab\tseparated.webp", "$origin/trailing.webp,")) {
            val anchor = display.copy(src = src)
            val media = detail(listOf(thumb, anchor), anchor)
            assertEquals(anchor, RenditionSelection.inlineRendition(media, 100.0), src)
        }
    }

    // responsive image: keeps src as the anchor and offers a choice only from two inline candidates.
    @Test
    fun keepsTheAnchorWithoutTwoInlineCandidates() {
        assertEquals(display, RenditionSelection.inlineRendition(ResponsiveMedia(display.src, 1600, 900, null), 100.0))
        assertEquals(display, RenditionSelection.inlineRendition(detail(listOf(display), display), 100.0))
        assertEquals(thumb, RenditionSelection.inlineRendition(detail(listOf(thumb, cover, display), thumb), 3000.0))
    }

    // responsive image: never rewrites a URL, a signed query included.
    @Test
    fun neverRewritesASignedUrl() {
        val signed = display.copy(src = "$origin/1600x900.webp?q-sign-algorithm=sha1&q-ak=synthetic")
        assertEquals(signed.src, RenditionSelection.inlineRendition(detail(listOf(thumb, signed), signed), 1200.0).src)
    }

    // placeholder colour: paints only a valid lowercase colour.
    @Test
    fun paintsOnlyAValidLowercaseColour() {
        assertEquals(0xFF8B735F.toInt(), PlaceholderColor.parse("#8b735f"))
        for (color in listOf(null, "", "#8B735F", "#abc", "red", "#8b735f00")) assertNull(PlaceholderColor.parse(color), color)
    }

    // list priority: the first card eagerly at high priority and the second eagerly; none while inactive.
    @Test
    fun prioritizesTheFirstTwoListImagesWhileActive() {
        assertEquals(listOf(MediaPriority.HIGH, MediaPriority.EAGER, null, null), listOf(0, 1, 2, 12).map { RenditionSelection.listPriority(it) })
        assertEquals(listOf(null, null, null), listOf(0, 1, 2).map { RenditionSelection.listPriority(it, active = false) })
    }

    private val anchor = rendition(2048, 1365)
    private val viewer = rendition(4096, 2731)
    private val full = rendition(8192, 5461)
    private val work = detail(listOf(rendition(480, 320), anchor, viewer, full), anchor)

    // Viewer candidates: pins the progressive Viewer constants.
    @Test
    fun pinsTheProgressiveViewerConstants() {
        assertEquals(4096L * 4096L, RenditionSelection.VIEWER_INITIAL_MAX_PIXELS)
        assertEquals(1.15, RenditionSelection.VIEWER_UPGRADE_HEADROOM)
        assertEquals(120L, RenditionSelection.VIEWER_UPGRADE_SETTLE_MS)
        assertEquals(listOf(480, 2048, 4096, 8192), RenditionSelection.viewerRenditions(work).map { it.width })
    }

    // Viewer candidates: opens on the fit candidate within the 4096² bound.
    @Test
    fun opensOnTheFitCandidateWithinTheBound() {
        assertEquals(anchor, RenditionSelection.viewerInitial(work, 1170.0))
        assertEquals(viewer, RenditionSelection.viewerInitial(work, 3000.0))
        assertEquals(viewer, RenditionSelection.viewerInitial(work, 6000.0))
        assertNull(RenditionSelection.viewerInitial(ResponsiveMedia(anchor.src, 2048, 1365, null), 1.0))
    }

    // Viewer candidates: opens a long scroll within the pixel bound and upgrades to its anchor.
    @Test
    fun opensALongScrollWithinTheBoundAndUpgradesToItsAnchor() {
        val bounded = rendition(81, 1080)
        val scroll = rendition(1200, 16000)
        val media = detail(listOf(rendition(36, 480), bounded, scroll), scroll)
        assertTrue(scroll.width.toLong() * scroll.height > RenditionSelection.VIEWER_INITIAL_MAX_PIXELS)
        assertEquals(bounded, RenditionSelection.viewerInitial(media, 190.0))
        assertEquals(scroll, RenditionSelection.viewerUpgrade(media, bounded, 190.0))
    }

    // Viewer candidates: upgrades only past the headroom, to the smallest wider candidate covering the demand.
    @Test
    fun upgradesOnlyPastTheHeadroom() {
        assertNull(RenditionSelection.viewerUpgrade(work, anchor, 2048 * 1.15))
        assertEquals(viewer, RenditionSelection.viewerUpgrade(work, anchor, 2048 * 1.15 + 1))
        assertEquals(full, RenditionSelection.viewerUpgrade(work, anchor, 6000.0))
        assertEquals(full, RenditionSelection.viewerUpgrade(work, viewer, 20000.0))
        assertNull(RenditionSelection.viewerUpgrade(work, full, 20000.0))
        assertEquals(full, RenditionSelection.viewerUpgrade(work, anchor, 3000.0, setOf(viewer.src)))
        assertNull(RenditionSelection.viewerUpgrade(work, viewer, 9000.0, setOf(full.src)))
    }

    // sizes: scales feed cards by the cover-fit factor of the 3:2-clamped box.
    @Test
    fun scalesFeedCardsByTheCoverFitFactor() {
        assertEquals(1.0, SlotDemand.coverFitFactor(1200, 1600))
        assertEquals(1.0, SlotDemand.coverFitFactor(1080, 1080))
        assertEquals(1.2, SlotDemand.coverFitFactor(1800, 1000), 1e-9)
        assertEquals(2.0, SlotDemand.coverFitFactor(3000, 1000))
        assertEquals(1.0, SlotDemand.coverFitFactor(0, 0))
    }

    // sizes: follows the masonry slot of a feed card (phone), measured in physical pixels.
    @Test
    fun followsTheMeasuredSlotOfAFeedCard() {
        // 181 dp double-layout column at density 3: the Web's calc(50vw - 14px) at 390 px.
        assertEquals(543.0, SlotDemand.feedCard(543.0, 1200, 1600))
        assertEquals(1086.0, SlotDemand.feedCard(543.0, 3000, 1000))
        assertEquals(644.0, SlotDemand.feedCard(543.0, 1600, 900))
        assertEquals(1170.0, SlotDemand.postStage(1170.0))
    }

    // sizes: bounds the contain-fit Detail carousel by stage width and height (phone).
    @Test
    fun fitsTheCompleteImageToTheMeasuredWidthAndHeight() {
        assertEquals(1170.0, SlotDemand.contain(1170.0, 659.0, 1600, 900))
        assertEquals(520.0, SlotDemand.contain(1170.0, 1560.0, 600, 1800))
        assertEquals(680.0, SlotDemand.contain(1170.0, 2040.0, 600, 1800))
        assertEquals(681.0, SlotDemand.contain(1170.0, 2041.0, 600, 1800))
    }

    // sizes: draws inscription thumbnails by their covered fixed boxes (phone, 88 × 104).
    @Test
    fun drawsSearchThumbnailsByTheirCoveredBox() {
        assertEquals(88.0 * 3, SlotDemand.inscriptionThumbnail(3.0, 1200, 1600))
        assertEquals(104.0 * 3, SlotDemand.inscriptionThumbnail(3.0, 1080, 1080))
        assertEquals(555.0, SlotDemand.inscriptionThumbnail(3.0, 1600, 900))
    }

    // Android (record section 6): an image covering a box draws at the larger of the box width and
    // the box height times its aspect ratio (the profile cover, top-anchored).
    @Test
    fun coversABoxByItsWidthOrItsCroppedHeight() {
        assertEquals(1440.0, SlotDemand.cover(960.0, 1080.0, 1600, 1200))
        assertEquals(960.0, SlotDemand.cover(960.0, 600.0, 1600, 1200))
        assertEquals(960.0, SlotDemand.cover(960.0, 1410.0, 900, 1600))
        assertEquals(1411.0, SlotDemand.cover(960.0, 1410.5, 1, 1))
    }

    @Test
    fun scopesCacheIdentitiesToTheReaderAndIgnoresQueries() {
        val signed = "$origin/a.webp?sig=1#x"
        assertEquals("guest|url:$origin/a.webp", MediaCacheIdentity.ofUrl(ReaderIdentity.GUEST, signed))
        assertEquals(MediaCacheIdentity.ofUrl("guest", "$origin/a.webp?sig=2"), MediaCacheIdentity.ofUrl("guest", signed))
        assertEquals("guest|media:media-1@480x270", MediaCacheIdentity.ofRendition("guest", "media-1", thumb))
        assertFalse(MediaCacheIdentity.needsMediaIdentity(listOf(thumb, cover, display)))
        val byQuery = listOf(RenditionCandidate("$origin/i?w=480", 480, 270), RenditionCandidate("$origin/i?w=1600", 1600, 900))
        assertTrue(MediaCacheIdentity.needsMediaIdentity(byQuery))
        assertEquals(
            "guest|media:media-1@1600x900",
            MediaCacheIdentity.of("guest", "media-1", byQuery[1], byQuery, byQuery[1].src),
        )
        assertEquals("guest|url:${thumb.src}", MediaCacheIdentity.of("guest", "media-1", thumb, listOf(thumb, cover), thumb.src))
    }
}
