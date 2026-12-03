package com.artvenn.reading

import com.artvenn.model.CardRendition
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.ProfileMedia
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The community identifiers (product-shell.tsx, `userIdSchema` / `workIdSchema`) and the avatar
 * thumbnail, ported from apps/web/features/media/profile-image.test.ts ("draws a small avatar from
 * the smallest rendition", "keeps the original src without renditions", "uses published URLs as
 * given").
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
    fun drawsASmallAvatarFromTheSmallestRendition() {
        val media = ProfileMedia("avatar", source, 1024, 1024, listOf(rendition("avatar-512", 512), rendition("avatar-128", 128)))
        assertEquals(ResponsiveMedia("$source/avatar-128", 128, 128, null), ProfileAvatars.thumb(media))
        // By width, then height.
        val tied = ProfileMedia(
            "avatar",
            source,
            1024,
            1024,
            listOf(CardRendition("$source/tall", 128, 200, CatalogRenditionType.WEBP), CardRendition("$source/short", 128, 120, CatalogRenditionType.WEBP)),
        )
        assertEquals("$source/short", ProfileAvatars.thumb(tied).src)
    }

    @Test
    fun keepsTheOriginalWithoutRenditionsAndPublishedUrlsAsGiven() {
        assertEquals(ResponsiveMedia(source, 640, 480, null), ProfileAvatars.thumb(ProfileMedia("avatar", source, 640, 480)))
        assertEquals(ResponsiveMedia(source, 640, 480, null), ProfileAvatars.thumb(ProfileMedia("avatar", source, 640, 480, emptyList())))
        val published = "https://media.example.test/avatar.webp"
        assertEquals(published, ProfileAvatars.thumb(ProfileMedia("avatar", published, 64, 64)).src)
    }
}
