package com.artvenn.app.media

import androidx.compose.runtime.BroadcastFrameClock
import com.artvenn.reading.RenditionCandidate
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
    private val queue = DiscoverImagePrefetchQueue { request, complete ->
        val transfer = Transfer(request.source.cacheIdentity, complete)
        transfers += transfer
        val cancel: () -> Unit = { transfer.cancelled = true }
        cancel
    }

    private fun image(name: String, width: Int = 800): DiscoverImagePrefetchQueue.Request {
        val src = "https://images.example.test/$name.webp"
        val rendition = RenditionCandidate(src, 1200, 800)
        return DiscoverImagePrefetchQueue.Request(
            ImageSource(rendition, src, name, beyondAnchor = false),
            InlineImageFrame(width, 500, ImageFraming.Cover()),
        )
    }

    @Test
    fun visibleHasPriorityAndTheGalleryUsesTheOnlyPermitBeforeTheFeed() {
        val foreground = queue.show(image("current"))
        queue.submit(DiscoverImageLookAhead.FEED, image("next-post"))
        queue.submit(DiscoverImageLookAhead.GALLERY, image("next-slide"))
        assertTrue(transfers.isEmpty())

        foreground.finish()
        assertEquals(listOf("next-slide"), transfers.map { it.name })
        transfers.single().complete()
        assertEquals(listOf("next-slide", "next-post"), transfers.map { it.name })
        transfers.last().complete()
        assertEquals(2, transfers.size)
    }

    @Test
    fun galleryWinsTheFirstIdleFrameEvenWhenFeedEffectWasRegisteredFirst() = runBlocking {
        val clock = BroadcastFrameClock()
        val feed = launch(clock, start = CoroutineStart.UNDISPATCHED) {
            awaitLookAheadFrame(DiscoverImageLookAhead.FEED)
            queue.submit(DiscoverImageLookAhead.FEED, image("next-post"))
        }
        val gallery = launch(clock, start = CoroutineStart.UNDISPATCHED) {
            awaitLookAheadFrame(DiscoverImageLookAhead.GALLERY)
            queue.submit(DiscoverImageLookAhead.GALLERY, image("next-slide"))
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
        val discard = queue.submit(DiscoverImageLookAhead.GALLERY, next)
        val visible = queue.show(next)
        val pending = checkNotNull(visible.ready)
        assertFalse(pending.isCompleted)

        discard()
        queue.submit(DiscoverImageLookAhead.GALLERY, image("following-slide"))
        assertFalse(transfers.single().cancelled)
        transfers.single().complete()
        assertTrue(pending.isCompleted)
        assertEquals(1, transfers.size)

        visible.finish()
        assertEquals(listOf("next-slide", "following-slide"), transfers.map { it.name })
    }

    @Test
    fun aCancelledRequestKeepsThePermitUntilItsTransferUnwinds() {
        val discard = queue.submit(DiscoverImageLookAhead.GALLERY, image("stale"))
        discard()
        queue.submit(DiscoverImageLookAhead.FEED, image("next-post"))
        assertTrue(transfers.single().cancelled)
        transfers.single().complete()
        assertEquals(listOf("stale", "next-post"), transfers.map { it.name })
    }

    @Test
    fun theSameRenditionAtADifferentDecodeSizeIsNotAdopted() {
        queue.submit(DiscoverImageLookAhead.FEED, image("same", width = 400))
        val visible = queue.show(image("same", width = 800))
        assertNull(visible.ready)
        assertTrue(transfers.single().cancelled)
    }

    @Test
    fun galleryFollowsTheLastSettledDirectionWithoutWrapping() {
        val first = GalleryPosition(0)
        assertEquals(1, first.adjacent(4))
        val third = first.settledAt(2)
        assertEquals(3, third.adjacent(4))
        val backwards = third.settledAt(1)
        assertEquals(0, backwards.adjacent(4))
        assertNull(backwards.settledAt(0).adjacent(4))
        assertNull(third.settledAt(3).adjacent(4))
        assertNull(first.adjacent(1))
        assertNull(third.adjacent(1))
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
