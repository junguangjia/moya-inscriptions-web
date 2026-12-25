package com.artvenn.reading

import com.artvenn.model.CardGalleryItem
import com.artvenn.model.CardMedia
import com.artvenn.model.CardRendition
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.ProfileMedia
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The cover geometry from the cover cases of apps/web/features/authors/author-profile.test.tsx
 * (cover 700, bar 52, panel top 500, head top 96, viewport 800; jsdom measures the tabs and the
 * panel's bottom padding as 0), the images of profile-image.ts as that test checks them, and the
 * reading card's text rules of profile-reading-card.tsx (N02, N03).
 */
class ProfilePresentationTest {
    private fun measure(reading: Boolean, photo: Boolean = true, cover: Float = 700f) = ProfileCoverMeasure(
        photo = photo,
        reading = reading,
        coverHeight = cover,
        barHeight = 52f,
        panelTop = 500f,
        headTop = 96f,
        pinShift = 0f,
        tabsHeight = 0f,
        viewport = 800f,
        footGap = 40f,
    )

    @Test
    fun pinsTheNormalIdentityAndLetsTheReadingCoverRunFree() {
        val normal = ProfileCover.layout(measure(reading = false))
        assertFalse(normal.free)
        assertTrue(normal.snap)
        assertEquals(532f, normal.restTop)
        assertEquals(532f, normal.collapse)
        assertEquals(532f, normal.rest)
        assertEquals(168f, normal.pinnedHeight)

        val reading = ProfileCover.layout(measure(reading = true))
        assertTrue(reading.free)
        assertTrue(reading.snap)
        assertEquals(532f, reading.restTop)
        assertEquals(648f, reading.collapse)
        assertEquals(648f, reading.rest)
        assertEquals(52f, reading.pinnedHeight)
    }

    @Test
    fun aPinnedCoverReservesTheSameGapsRegardlessOfDensityAndDock() {
        for (scale in listOf(1f, 2.5f, 3f)) for (inset in listOf(0f, 84f)) {
            val input = ProfileCoverMeasure(
                photo = true, reading = false, coverHeight = 852 * scale, barHeight = 52 * scale,
                panelTop = (532 - inset) * scale, headTop = 96 * scale, pinShift = (24 + inset) * scale,
                tabsHeight = 48 * scale, viewport = 852 * scale, footGap = 40 * scale, density = scale,
            )
            val normal = ProfileCover.layout(input)
            assertFalse(normal.free)
            val avatar = input.panelTop + input.headTop - ProfileCover.identityShift(normal, normal.collapse)
            assertEquals(64f * scale, avatar, 0.01f)
            val glass = ProfileCover.card(normal)
            assertEquals(avatar - 10 * scale, glass.top, 0.01f)
            assertEquals(normal.pinnedHeight - 6f * scale, glass.top + glass.height, 0.01f)
            val reading = ProfileCover.layout(input.copy(reading = true))
            assertEquals(reading.collapse, ProfileCover.identityShift(reading, reading.collapse))
            assertTrue(ProfileCover.layout(input.copy(viewport = normal.pinnedHeight + input.tabsHeight + 159 * scale)).free)
        }
    }

    @Test
    fun keepsTheIdentityOnThePhotoThroughBothStages() {
        val normal = ProfileCover.layout(measure(reading = false))
        val reading = ProfileCover.layout(measure(reading = true))
        for (layout in listOf(normal, reading)) {
            assertEquals(0f, ProfileCover.progress(layout, 0f))
            assertEquals(ProfileStage.COVER, ProfileCover.stage(layout, 0f))
        }
        assertEquals(ProfileStage.CONTENT, ProfileCover.stage(normal, 300f))
        assertEquals(ProfileStage.CONTENT, ProfileCover.stage(reading, 400f))
        assertEquals(1f, ProfileCover.progress(normal, 532f))
        assertEquals(1f, ProfileCover.progress(reading, 648f))
        // The bar stays clear over a pinned photo; a free one passes at its collapse.
        assertFalse(ProfileCover.passed(normal, 532f))
        assertFalse(ProfileCover.passed(reading, 646f))
        assertTrue(ProfileCover.passed(reading, 647f))
    }

    @Test
    fun placesTheGlassCardWhereTheIdentityRests() {
        val card = ProfileCover.card(ProfileCover.layout(measure(reading = false)))
        assertEquals(54f, card.top)
        assertEquals(108f, card.height)
        assertEquals(0f, ProfileCover.cardFade(0.92f), 0.0001f)
        assertEquals(1f, ProfileCover.cardFade(1f), 0.0001f)
        assertEquals(1f, ProfileCover.identityShade(0.92f), 0.0001f)
        assertEquals(0f, ProfileCover.identityShade(1f))
    }

    @Test
    fun letsAnIdentityTooTallToPinScrollFreely() {
        val tall = ProfileCover.layout(measure(reading = false, cover = 1200f))
        assertTrue(tall.free)
        assertFalse(tall.snap)
        assertEquals(1148f, tall.collapse)
        // The bar passes once the identity panel reaches it and is clear again at the top.
        assertTrue(ProfileCover.passed(tall, 447f))
        assertFalse(ProfileCover.passed(tall, 0f))
        // The photo holds until the identity rests, then scrolls away with it.
        assertEquals(0f, ProfileCover.photoShift(tall, 532f))
        assertEquals(100f, ProfileCover.photoShift(tall, 632f))
        assertEquals(0f, ProfileCover.photoShift(ProfileCover.layout(measure(reading = false)), 532f))
    }

    @Test
    fun keepsThePageThemeWithoutAPhoto() {
        val plain = ProfileCover.layout(measure(reading = true, photo = false, cover = 300f))
        assertFalse(plain.free)
        assertFalse(plain.snap)
        assertEquals(1f, ProfileCover.progress(plain, 0f))
        assertEquals(ProfileStage.CONTENT, ProfileCover.stage(plain, 0f))
        assertEquals(248f, plain.collapse)
        // Never snaps without a photo.
        assertEquals(100f, ProfileCover.snapTarget(plain, 100f))
    }

    @Test
    fun condensesTheReadingSummaryOnlyOnceTheCoverHasCollapsed() {
        val reading = ProfileCover.layout(measure(reading = true, photo = false, cover = 400f))
        assertFalse(ProfileCover.condensed(reading, 346f, loaded = true))
        assertTrue(ProfileCover.condensed(reading, 347f, loaded = true))
        assertFalse(ProfileCover.condensed(reading, 400f, loaded = false))
        val normal = ProfileCover.layout(measure(reading = false, photo = false, cover = 400f))
        assertFalse(ProfileCover.condensed(normal, 400f, loaded = true))
    }

    @Test
    fun snapsARestingCoverToTheNearerPlace() {
        val normal = ProfileCover.layout(measure(reading = false))
        assertEquals(0f, ProfileCover.snapTarget(normal, 200f))
        assertEquals(532f, ProfileCover.snapTarget(normal, 300f))
        assertEquals(0f, ProfileCover.snapTarget(normal, 0f))
        assertEquals(900f, ProfileCover.snapTarget(normal, 900f))
    }

    @Test
    fun sharesTheHeaderCollapseWhilePreservingBodyOffsets() {
        // author-profile.test.tsx "Primary user profile": cover 600.4 in the reading profile.
        val layout = ProfileCover.layout(measure(reading = true, photo = false, cover = 652.4f))
        assertEquals(600.4f, layout.collapse, 0.001f)
        assertEquals(layout.collapse, ProfileCover.tabSwitchTop(layout, 1260f, null))
        assertEquals(1260f, ProfileCover.tabSwitchTop(layout, layout.collapse, 1260f))
        assertEquals(130f, ProfileCover.tabSwitchTop(layout, 130f, 1260f))
        assertEquals(0f, ProfileCover.tabSwitchTop(layout, 0f, 900f))
    }

    @Test
    fun offersTheHeaderAvatarAndTheCoverFromTheirRenditionsBySlot() {
        val renditions = listOf(
            CardRendition("/api/community/media/user-media-a/avatar-512", 512, 512, CatalogRenditionType.WEBP),
            CardRendition("/api/community/media/user-media-a/avatar-128", 128, 128, CatalogRenditionType.WEBP),
        )
        val avatar = ProfileMedia("user-media-a", "/api/community/media/user-media-a", 900, 900, renditions)
        val header = ProfileMediaChoice.header(avatar)
        assertEquals("/api/community/media/user-media-a/avatar-512", header.src)
        // Both candidates are offered: the smallest covering the 80 dp slot is chosen.
        assertEquals("/api/community/media/user-media-a/avatar-128", RenditionSelection.inlineRendition(header, 80.0).src)
        assertEquals("/api/community/media/user-media-a/avatar-512", RenditionSelection.inlineRendition(header, 240.0).src)
        // Without renditions, the original.
        val bare = ProfileMediaChoice.header(avatar.copy(renditions = null))
        assertEquals("/api/community/media/user-media-a", bare.src)
        assertNull(bare.renditions)

        val background = ProfileMedia(
            "user-media-b",
            "/api/community/media/user-media-b",
            2400,
            1800,
            listOf(
                CardRendition("/api/community/media/user-media-b/background-960", 960, 720, CatalogRenditionType.WEBP),
                CardRendition("/api/community/media/user-media-b/background-1600", 1600, 1200, CatalogRenditionType.WEBP),
            ),
        )
        val cover = ProfileMediaChoice.cover(background)
        assertEquals("/api/community/media/user-media-b/background-1600", cover.src)
        // The cover's box decides (record section 6): the smallest rendition covering the cropped,
        // top-anchored photo in physical pixels. A window-tall portrait cover (360 x 800 dp at
        // xxhdpi) crops a 4:3 photo to 3200 px wide, beyond every rendition, so the widest; a short
        // wide box (900 x 500 px) is covered by 960.
        val tall = SlotDemand.cover(1080.0, 2400.0, cover.width, cover.height)
        assertEquals(3200.0, tall)
        assertEquals("/api/community/media/user-media-b/background-1600", RenditionSelection.inlineRendition(cover, tall).src)
        val wide = SlotDemand.cover(900.0, 500.0, cover.width, cover.height)
        assertEquals(900.0, wide)
        assertEquals("/api/community/media/user-media-b/background-960", RenditionSelection.inlineRendition(cover, wide).src)
        fun coverFor(widthPx: Double, heightPx: Double) =
            RenditionSelection.inlineRendition(cover, SlotDemand.cover(widthPx, heightPx, cover.width, cover.height)).src
        assertEquals("/api/community/media/user-media-b/background-960", coverFor(320.0, 400.0))
        assertEquals("/api/community/media/user-media-b/background-960", coverFor(960.0, 720.0))
        // A 390 dp phone at 3x needs 1170 px across: only background-1600 covers it.
        assertEquals("/api/community/media/user-media-b/background-1600", coverFor(1170.0, 877.0))
        assertEquals("/api/community/media/user-media-b/background-1600", coverFor(961.0, 500.0))
        // Nothing covers it: the widest, never an upscaled smaller one and never the original.
        assertEquals("/api/community/media/user-media-b/background-1600", coverFor(2000.0, 1500.0))
        assertEquals("/api/community/media/user-media-b", ProfileMediaChoice.cover(background.copy(renditions = emptyList())).src)
    }

    @Test
    fun splitsEditionNotesFromTitles() {
        assertEquals(ReadingCardText.TitleParts("临《兰亭序》", "10日 A4"), ReadingCardText.titleParts("临《兰亭序》10日 A4"))
        assertEquals(ReadingCardText.TitleParts("《兰亭序》", ""), ReadingCardText.titleParts("《兰亭序》"))
        assertEquals(ReadingCardText.TitleParts("九成宫", "（局部）"), ReadingCardText.titleParts("九成宫（局部）"))
        assertEquals(ReadingCardText.TitleParts("九成宫（这是一段超过十个字的长注释说明）", ""), ReadingCardText.titleParts("九成宫（这是一段超过十个字的长注释说明）"))
        assertEquals(ReadingCardText.TitleParts("", ""), ReadingCardText.titleParts(""))
    }

    @Test
    fun keepsLatinTitlesHorizontalAndHanTitlesVertical() {
        assertFalse(ReadingCardText.vertical("a still photo, then set it to private"))
        assertTrue(ReadingCardText.vertical("10月9日 A4临帖"))
        assertTrue(ReadingCardText.vertical("𠀀"))
        assertFalse(ReadingCardText.vertical(""))
    }

    @Test
    fun countsTheRealImageTotal() {
        val media = CardMedia("m", "/m", 800, 1200)
        val base = ContentCard(ContentTarget(ContentTargetType.WORK, "work-" + "a".repeat(32)), "作品", emptyList(), null, null, null, media)
        val gallery = listOf(CardGalleryItem("a", "/a", 1, 1), CardGalleryItem("b", "/b", 1, 1))
        assertEquals(7L, ReadingCardText.imageCount(base.copy(mediaCount = 7, gallery = gallery)))
        assertEquals(2L, ReadingCardText.imageCount(base.copy(gallery = gallery)))
        assertEquals(1L, ReadingCardText.imageCount(base))
        assertEquals(0L, ReadingCardText.imageCount(base.copy(media = null)))
    }
}
