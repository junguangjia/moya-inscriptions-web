package com.artvenn.app.media

import com.artvenn.model.CardMedia
import com.artvenn.model.CardRendition
import com.artvenn.model.CatalogRenditionType
import com.artvenn.model.FeedFit
import com.artvenn.model.FeedFrame
import com.artvenn.reading.ReaderIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source choice, D25 resolution and cache identity (M27, P4), with synthetic media. */
class ImageSourcesTest {
    private fun rendition(w: Int, h: Int, query: String = "") =
        CardRendition("$ORIGIN/r/${w}x$h.webp$query", w, h, CatalogRenditionType.WEBP)

    private fun landscape(query: String = "") = ImageMedia.of(
        CardMedia(
            id = "media-a",
            src = rendition(1600, 900, query).src,
            width = 1600,
            height = 900,
            renditions = listOf(rendition(480, 270, query), rendition(1080, 608, query), rendition(1600, 900, query), rendition(3200, 1800, query)),
        ),
    )

    private fun inline(media: ImageMedia, demand: Double, origin: String? = BACKEND, cleartext: Boolean = false) =
        ImageSources.inline(media, demand, ReaderIdentity.GUEST, origin, cleartext)

    @Test
    fun picksTheSmallestInlineRenditionThatCoversTheSlot() {
        assertEquals(480, inline(landscape(), 200.0)!!.candidate.width)
        assertEquals(1080, inline(landscape(), 481.0)!!.candidate.width)
        assertEquals(1600, inline(landscape(), 1200.0)!!.candidate.width)
    }

    @Test
    fun neverRequestsAZoomLevelInline() {
        val source = inline(landscape(), 10_000.0)!!
        assertEquals(1600, source.candidate.width)
        assertFalse(source.beyondAnchor)
    }

    @Test
    fun fetchesTheReturnedUrlExactlyButKeysItWithoutTheQuery() {
        val first = inline(landscape("?sig=synthetic_one&exp=1"), 200.0)!!
        val second = inline(landscape("?sig=synthetic_two&exp=2"), 200.0)!!
        assertEquals("$ORIGIN/r/480x270.webp?sig=synthetic_one&exp=1", first.url)
        assertEquals(first.cacheIdentity, second.cacheIdentity)
        assertEquals("guest|url:$ORIGIN/r/480x270.webp", first.cacheIdentity)
        assertFalse(first.cacheIdentity.contains("synthetic"))
        assertFalse(first.toString().contains("sig"))
    }

    @Test
    fun usesTheMediaIdentityWhenCandidatesDifferOnlyByQuery() {
        val media = ImageMedia.of(
            CardMedia(
                id = "media-q",
                src = "$ORIGIN/r/image.webp?v=large",
                width = 1600,
                height = 900,
                renditions = listOf(
                    CardRendition("$ORIGIN/r/image.webp?v=small", 480, 270, CatalogRenditionType.WEBP),
                    CardRendition("$ORIGIN/r/image.webp?v=large", 1600, 900, CatalogRenditionType.WEBP),
                ),
            ),
        )
        val small = inline(media, 200.0)!!
        val large = inline(media, 1200.0)!!
        assertEquals("guest|media:media-q@480x270", small.cacheIdentity)
        assertNotEquals(small.cacheIdentity, large.cacheIdentity)
    }

    @Test
    fun resolvesARelayPathOnTheConfiguredBackend() {
        val media = ImageMedia.of(CardMedia(id = "m", src = RELAY, width = 900, height = 1200))
        val source = inline(media, 300.0)!!
        assertEquals("$BACKEND/v1/community/publishing/media/media-item-${"a".repeat(32)}/display/base", source.url)
        assertNull(inline(media, 300.0, origin = null))
    }

    @Test
    fun anUnusableSourceHasNoSource() {
        for (src in listOf("ftp://media.example.invalid/a.png", "/elsewhere/a.png", "http://media.example.invalid/a.png")) {
            assertNull(src, inline(ImageMedia.of(CardMedia(id = "m", src = src, width = 10, height = 10)), 10.0))
        }
        // Development loopback over cleartext is fetched only where the variant allows it.
        val loopback = ImageMedia.of(CardMedia(id = "m", src = "http://127.0.0.1:3001/a.png", width = 10, height = 10))
        assertTrue(inline(loopback, 10.0, cleartext = true) != null)
    }

    @Test
    fun viewerCandidatesMayGoBeyondTheAnchor() {
        val media = landscape()
        val zoom = media.responsive.renditions!!.last()
        val source = ImageSources.resolve(media, zoom, ReaderIdentity.GUEST, BACKEND, false)!!
        assertTrue(source.beyondAnchor)
    }

    @Test
    fun framingFollowsTheFeedFrame() {
        assertEquals(ImageFraming.Contain, ImageFraming.of(FeedFrame(FeedFit.CONTAIN), ImageFraming.Cover()))
        assertEquals(ImageFraming.Contain, ImageFraming.of(FeedFrame(FeedFit.UNKNOWN), ImageFraming.Cover()))
        assertEquals(ImageFraming.Cover(0f), ImageFraming.of(FeedFrame(FeedFit.COVER, 0.0), ImageFraming.Contain))
        assertEquals(ImageFraming.Cover(0.5f), ImageFraming.of(FeedFrame(FeedFit.COVER), ImageFraming.Contain))
        assertEquals(ImageFraming.Contain, ImageFraming.of(null, ImageFraming.Contain))
    }

    private companion object {
        const val ORIGIN = "https://media.example.invalid"
        const val BACKEND = "https://backend.example.invalid"
        val RELAY = "/api/community/publishing/media/media-item-${"a".repeat(32)}/display/base"
    }
}
