package com.artvenn.reading

import com.artvenn.model.CardRendition
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.ProfileMedia
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The community identifiers (product-shell.tsx, `userIdSchema` / `workIdSchema`) and the small
 * avatar, ported from apps/web/features/media/profile-image.test.ts ("keeps the original src without
 * renditions", "uses published URLs as given"). Where the Web draws a small avatar from the smallest
 * rendition, Android offers every rendition and the slot picks the smallest covering one (record
 * section 6, D22).
 */
class CommunityIdentityTest {
    @Test
    fun acceptsOnlyTheWebAuthorAndWorkIdentifiers() {
        assertTrue(CommunityIdentifiers.isAuthorId("user-" + "a".repeat(32)))
        assertTrue(CommunityIdentifiers.isWorkId("work-" + "0123456789abcdef".repeat(2)))
        for (bad in listOf(null, "", "user-" + "a".repeat(31), "user-" + "A".repeat(32), " user-" + "a".repeat(32), "work-" + "a".repeat(32))) {
            assertFalse(CommunityIdentifiers.isAuthorId(bad), "author $bad")
        }
        for (bad in listOf(null, "", "work-" + "g".repeat(32), "work-" + "a".repeat(33), "user-" + "a".repeat(32), "catalog-one")) {
            assertFalse(CommunityIdentifiers.isWorkId(bad), "work $bad")
        }
    }

    private val source = "/api/community/media/user-media-" + "e".repeat(32)

    private fun rendition(suffix: String, size: Int) = CardRendition("$source/$suffix", size, size, CatalogRenditionType.WEBP)

    @Test
    fun offersEveryRenditionAndTheSlotPicksTheSmallestCoveringOne() {
        val media = ProfileMedia("avatar", source, 1024, 1024, listOf(rendition("avatar-512", 512), rendition("avatar-128", 128)))
        val thumb = ProfileAvatars.thumb(media)
        assertEquals(
            ResponsiveMedia(
                "$source/avatar-512",
                512,
                512,
                listOf(RenditionCandidate("$source/avatar-128", 128, 128), RenditionCandidate("$source/avatar-512", 512, 512)),
            ),
            thumb,
        )
        // 36 dp at xxhdpi (108 px) and at xxxhdpi (144 px); the 48 dp people-list avatar at xxxhdpi.
        assertEquals("$source/avatar-128", RenditionSelection.inlineRendition(thumb, 108.0).src)
        assertEquals("$source/avatar-512", RenditionSelection.inlineRendition(thumb, 144.0).src)
        assertEquals("$source/avatar-512", RenditionSelection.inlineRendition(thumb, 192.0).src)
        // Beyond every rendition: the widest.
        assertEquals("$source/avatar-512", RenditionSelection.inlineRendition(thumb, 600.0).src)
        // One per width (the lower height kept), so a tie leaves a single candidate.
        val tied = ProfileMedia(
            "avatar",
            source,
            1024,
            1024,
            listOf(CardRendition("$source/tall", 128, 200, CatalogRenditionType.WEBP), CardRendition("$source/short", 128, 120, CatalogRenditionType.WEBP)),
        )
        assertEquals("$source/short", RenditionSelection.inlineRendition(ProfileAvatars.thumb(tied), 108.0).src)
    }

    @Test
    fun keepsTheOriginalWithoutRenditionsAndPublishedUrlsAsGiven() {
        assertEquals(ResponsiveMedia(source, 640, 480, null), ProfileAvatars.thumb(ProfileMedia("avatar", source, 640, 480)))
        assertEquals(ResponsiveMedia(source, 640, 480, null), ProfileAvatars.thumb(ProfileMedia("avatar", source, 640, 480, emptyList())))
        val published = "https://media.example.test/avatar.webp"
        assertEquals(published, ProfileAvatars.thumb(ProfileMedia("avatar", published, 64, 64)).src)
    }
}
