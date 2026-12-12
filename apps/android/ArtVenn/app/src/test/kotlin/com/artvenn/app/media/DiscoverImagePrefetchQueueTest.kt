package com.artvenn.app.media

import androidx.compose.runtime.BroadcastFrameClock
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.ResponsiveMedia
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverImagePrefetchQueueTest {
    private class Transfer(val name: String, val complete: () -> Unit, var cancelled: Boolean = false)

    private val transfers = mutableListOf<Transfer>()
    private val gallery = DiscoverImageLookAhead.GALLERY
    private val feed = DiscoverImageLookAhead.FEED
    private val queue = DiscoverImagePrefetchQueue { request, complete ->
        val transfer = Transfer(request.source.cacheIdentity, complete)
        transfers += transfer
        val cancel: () -> Unit = { transfer.cancelled = true }
        cancel
    }

    private fun image(name: String, width: Int = 800, discoverPost: Boolean = false): DiscoverImagePrefetchQueue.Request {
        val src = "https://images.example.test/$name.webp"
        val rendition = RenditionCandidate(src, 1200, 800)
        return DiscoverImagePrefetchQueue.Request(
            ImageSource(rendition, src, name, beyondAnchor = false),
            InlineImageFrame(width, 500, ImageFraming.Cover(), discoverPost = discoverPost),
        )
    }

    private fun update(lane: DiscoverImageLookAhead, vararg requests: DiscoverImagePrefetchQueue.Request) {
        queue.update(lane, lane, requests.toList())
    }

    @Test
    fun foregroundRunsFirstAndEachLaneGetsItsNearestImageBeforeEitherSecondImage() {
        val foreground = queue.show(image("current"))
        update(gallery, image("next-slide"), image("second-slide"))
        update(feed, image("next-post"), image("second-post"))
        assertTrue(transfers.isEmpty())

        foreground.finish()
        val order = listOf("next-slide", "next-post", "second-slide", "second-post")
        for (index in order.indices) {
            assertEquals(order.take(index + 1), transfers.map { it.name })
            transfers.last().complete()
        }
        assertTrue(transfers.none { it.cancelled })
    }

    @Test
    fun discoverInterleavesTheNearestPostsAndSlidesBeforeTheThirdSlide() {
        val foreground = queue.show(image("current", discoverPost = true))
        val slides = (1..4).map { image("slide-$it", discoverPost = true) }
        val covers = (1..3).map { image("post-$it", discoverPost = true) }
        queue.update(feed, feed, covers)
        queue.update(gallery, gallery, slides)
        assertTrue(transfers.isEmpty())
        foreground.finish()

        val order = listOf("slide-1", "post-1", "slide-2", "post-2", "slide-3")
        for (index in order.indices) {
            assertEquals(order.take(index + 1), transfers.map { it.name })
            transfers.last().complete()
        }
        assertEquals(order, transfers.map { it.name })
        assertTrue(transfers.none { it.cancelled })
    }

    @Test
    fun advancingTheDiscoverWindowAdoptsTheThirdSlideAndAddsOnlyItsSuccessor() {
        val slides = (1..4).map { image("slide-$it", discoverPost = true) }
        queue.update(gallery, gallery, slides.take(3))
        repeat(2) { transfers.last().complete() }
        val visible = queue.show(slides[2])
        queue.update(gallery, gallery, slides.drop(1))
        assertFalse(transfers.last().cancelled)
        assertFalse(checkNotNull(visible.ready).isCompleted)
        transfers.last().complete()
        assertTrue(checkNotNull(visible.ready).isCompleted)
        assertEquals(3, transfers.size)
        visible.finish()
        assertEquals(listOf("slide-1", "slide-2", "slide-3", "slide-4"), transfers.map { it.name })
    }

    @Test
    fun aDetailGalleryAndGridRemainBoundedToTwoEach() {
        val foreground = queue.show(image("current"))
        update(gallery, image("a"), image("b"), image("c"))
        update(feed, image("d"), image("e"), image("f"))
        foreground.finish()
        repeat(4) { transfers.last().complete() }
        assertEquals(listOf("a", "d", "b", "e"), transfers.map { it.name })
    }

    @Test
    fun fullWidthDiscoverSlidesNeverChooseATinyRenditionForTallArt() {
        val scroll = ResponsiveMedia("display", 1365, 8192, null)
        val frame = InlineImageFrame(1080, 1440, ImageFraming.Contain)
        assertEquals(240.0, frame.demandPx(scroll), 0.0)
        assertEquals(1080.0, frame.copy(discoverPost = true).demandPx(scroll), 0.0)
        val wide = ResponsiveMedia("display", 1600, 800, null)
        assertEquals(2880.0, frame.copy(framing = ImageFraming.Cover(), discoverPost = true).demandPx(wide), 0.0)
    }

    @Test
    fun disposingTheFeedLeavesAnOverlappingDetailGalleryRegistration() {
        val visible = queue.show(image("foreground"))
        update(gallery, image("detail-gallery"))
        update(feed, image("home-post"))
        update(feed)
        visible.finish()
        transfers.single().complete()
        assertEquals(listOf("detail-gallery"), transfers.map { it.name })
    }

    @Test
    fun unrelatedVisibleImageInterruptsSpeculationAndTheRetainedWindowResumesAfterItFinishes() {
        update(gallery, image("next-slide"), image("second-slide"))
        val foreground = queue.show(image("current"))
        assertTrue(transfers.single().cancelled)
        transfers.single().complete()
        assertEquals(listOf("next-slide"), transfers.map { it.name })

        foreground.finish()
        assertEquals(listOf("next-slide", "next-slide"), transfers.map { it.name })
        transfers.last().complete()
        assertEquals(listOf("next-slide", "next-slide", "second-slide"), transfers.map { it.name })
    }

    @Test
    fun galleryWinsTheFirstIdleFrameEvenWhenFeedEffectWasRegisteredFirst() = runBlocking {
        val clock = BroadcastFrameClock()
        val feed = launch(clock, start = CoroutineStart.UNDISPATCHED) {
            awaitLookAheadFrame(DiscoverImageLookAhead.FEED)
            update(DiscoverImageLookAhead.FEED, image("next-post"))
        }
        val gallery = launch(clock, start = CoroutineStart.UNDISPATCHED) {
            awaitLookAheadFrame(DiscoverImageLookAhead.GALLERY)
            update(DiscoverImageLookAhead.GALLERY, image("next-slide"))
        }

        clock.sendFrame(1L)
        gallery.join()
        yield()
        assertTrue(clock.hasAwaiters)
        assertEquals(listOf("next-slide"), transfers.map { it.name })
        clock.sendFrame(2L)
        feed.join()
        assertEquals(listOf("next-slide"), transfers.map { it.name })
        transfers.single().complete()
        assertEquals(listOf("next-slide", "next-post"), transfers.map { it.name })
        assertFalse(transfers.first().cancelled)
    }

    @Test
    fun aVisibleSlotAdoptsTheInFlightImageEvenWhenItsSpeculativeRegistrationEnds() {
        val next = image("next-slide")
        update(gallery, next)
        val visible = queue.show(next)
        val pending = checkNotNull(visible.ready)
        assertFalse(pending.isCompleted)

        update(gallery, image("following-slide"))
        assertFalse(transfers.first().cancelled)
        transfers.first().complete()
        assertTrue(pending.isCompleted)
        assertEquals(1, transfers.size)
        visible.finish()
        assertEquals(listOf("next-slide", "following-slide"), transfers.map { it.name })
    }

    @Test
    fun aCancelledRequestKeepsItsPermitUntilItsTransferUnwinds() {
        update(gallery, image("stale"), image("still-ahead"))
        update(feed, image("next-post"))
        update(gallery, image("still-ahead"), image("following"))
        assertEquals(listOf("stale"), transfers.map { it.name })
        assertTrue(transfers.first().cancelled)
        transfers.first().complete()
        assertEquals(listOf("stale", "still-ahead"), transfers.map { it.name })
        transfers.last().complete()
        assertEquals(listOf("stale", "still-ahead", "next-post"), transfers.map { it.name })
    }

    @Test
    fun theTwoWindowsShareOneTransferForAnIdenticalFrame() {
        val same = image("same")
        update(gallery, same)
        update(feed, same, image("second-post"))
        assertEquals(listOf("same"), transfers.map { it.name })
        update(gallery)
        assertFalse(transfers.first().cancelled)
        transfers.first().complete()
        assertEquals(listOf("same", "second-post"), transfers.map { it.name })
    }

    @Test
    fun disposingThePreviousRegistrationKeepsTheNewWindow() {
        val previous = Any()
        val current = Any()
        queue.update(gallery, previous, listOf(image("previous")))
        queue.update(gallery, current, listOf(image("current")))
        queue.update(gallery, previous, emptyList())
        assertTrue(transfers.single().cancelled)
        transfers.single().complete()
        assertEquals(listOf("previous", "current"), transfers.map { it.name })
        assertFalse(transfers.last().cancelled)
    }

    @Test
    fun theSameRenditionAtADifferentDecodeSizeIsNotAdopted() {
        update(feed, image("same", width = 400))
        val visible = queue.show(image("same", width = 800))
        assertNull(visible.ready)
        assertFalse(transfers.single().cancelled)
    }

    @Test
    fun galleryFollowsTheLastSettledDirectionWithoutWrapping() {
        val first = GalleryPosition(0)
        assertEquals(listOf(1, 2), first.upcoming(4))
        assertEquals(listOf(1, 2, 3), first.upcoming(5, DISCOVER_POST_SLIDES_AHEAD))
        assertEquals(listOf(2, 1, 0), GalleryPosition(4).settledAt(3).upcoming(5, DISCOVER_POST_SLIDES_AHEAD))
        assertEquals(listOf(3), GalleryPosition(2).upcoming(4, DISCOVER_POST_SLIDES_AHEAD))
        assertTrue(GalleryPosition(4).upcoming(4, DISCOVER_POST_SLIDES_AHEAD).isEmpty())
        val third = first.settledAt(2)
        assertEquals(listOf(3), third.upcoming(4))
        val backwards = third.settledAt(1)
        assertEquals(listOf(0), backwards.upcoming(4))
        assertEquals(listOf(1, 0), GalleryPosition(3).settledAt(2).upcoming(4))
        assertTrue(backwards.settledAt(0).upcoming(4).isEmpty())
        assertTrue(third.settledAt(3).upcoming(4).isEmpty())
        assertTrue(first.upcoming(1).isEmpty())
        assertTrue(third.upcoming(1).isEmpty())
    }

    @Test
    fun speculationAcceptsNormalPublishedStillsAndRejectsProtectedOrLargerSources() {
        val edge = "https://images.example.invalid"
        val backend = "https://api.example.invalid"
        val path = "/v1/${"a".repeat(32)}/${"b".repeat(32)}/base"
        fun source(url: String, beyondAnchor: Boolean = false) =
            ImageSource(RenditionCandidate(url, 600, 400), url, "fixture", beyondAnchor)
        val display = source("$edge$path/display.r1.webp")
        assertTrue(canLookAhead(display, false, backend))
        assertFalse(canLookAhead(display.copy(beyondAnchor = true), false, backend))
        assertFalse(canLookAhead(display.copy(ownerRequest = OwnerWorkImage(display.url, "media", "account", 1L)), false, backend))
        for (url in listOf(
            "$edge$path/display.r1.webp?q=synthetic",
            "$edge$path/full.r1.webp",
            "$edge$path/block-01.r1.webp",
            "$edge$path/motion.r1.mp4",
            "$edge/unsigned-original.png",
            "$backend$path/display.r1.webp",
        )) assertFalse(canLookAhead(source(url), false, backend))

        val localhost = "http://127.0.0.1:3316"
        val fakePublished = source("$localhost$path/display.r1.webp")
        assertTrue(canLookAhead(fakePublished, true, localhost))
        assertFalse(canLookAhead(fakePublished, false, localhost))
        val relay = source("$localhost/v1/community/publishing/media/media-item-${"a".repeat(32)}/display/base")
        assertFalse(canLookAhead(relay, true, localhost))
    }
}
