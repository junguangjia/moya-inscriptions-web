package com.artvenn.app.media

import android.graphics.Bitmap
import android.os.Looper
import com.artvenn.app.waitWithMainLooper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil3.decode.BitmapFactoryDecoder
import coil3.memory.MemoryCache
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.FakeNetwork
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.app.graph.RequestKind
import com.artvenn.app.graph.RequestRecord
import com.artvenn.designsystem.ArtVennAppearance
import com.artvenn.designsystem.ArtVennTheme
import com.artvenn.model.CardMedia
import com.artvenn.model.CardRendition
import com.artvenn.model.CatalogRenditionType
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * P4 with a fake network: N visible slots issue exactly one rendition request each on first
 * view, none on a warm revisit (memory cache, then disk cache after the memory cache is
 * cleared, and with a new URL signature), never `full`; a relay path is fetched on the
 * configured Backend at `/v1/community/...` (D25). Clearing the identity empties the caches.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImageRequestCountTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val records = CopyOnWriteArrayList<RequestRecord>()
    /** Paths whose next request waits for its latch and then fails like a dropped connection. */
    private val resets = java.util.concurrent.ConcurrentHashMap<String, CountDownLatch>()
    private val network = FakeNetwork(onRequest = { path ->
        resets.remove(path)?.let {
            it.await(WAIT_MS, TimeUnit.MILLISECONDS)
            throw java.io.IOException("Synthetic connection reset")
        }
    })
    private lateinit var graph: AppGraph

    private var visible by mutableStateOf(true)
    private var belowFold by mutableStateOf(false)
    private var slots by mutableStateOf(media("synthetic_sig_one"))
    private var inlineFrame by mutableStateOf<InlineImageFrame?>(null)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        File(context.cacheDir, "images").deleteRecursively()
        graph = AppGraph(
            context,
            NetworkConfig(backendOrigin = BACKEND, allowCleartext = false, observer = records::add, interceptors = listOf(network)),
            imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
        )
        rule.setContent {
            CompositionLocalProvider(
                LocalImagePipeline provides graph.imagePipelineHandle,
                LocalCoordinatedInlineImages provides (inlineFrame != null),
            ) {
                ArtVennTheme(ArtVennAppearance.LIGHT) {
                    if (visible) {
                        Column {
                            slots.forEachIndexed { index, (item, demand) ->
                                ArtVennImage(
                                    item, demand, inlineFrame?.framing ?: ImageFraming.Cover(), "图像$index",
                                    Modifier.offset(y = if (belowFold) 3000.dp else 0.dp).size(48.dp),
                                    reusePreview = inlineFrame != null, frame = inlineFrame,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // These tests change their fixture outside composition, then observe only the fake network.
    // Publish those inputs before polling so no unrelated frame is needed to trigger recomposition.
    private fun changeSlots(change: () -> Unit) {
        rule.runOnIdle {
            change()
            Snapshot.sendApplyNotifications()
        }
    }

    private fun waitUntilShown() {
        rule.waitUntil(WAIT_MS) {
            rule.onAllNodes(SemanticsMatcher.expectValue(ImageSlotStateKey, ImageSlotState.SHOWN)).fetchSemanticsNodes().size == slots.size
        }
    }

    private fun revisit(between: () -> Unit = {}) {
        visible = false
        rule.waitForIdle()
        between()
        visible = true
        waitUntilShown()
    }

    @Test
    fun oneRenditionRequestPerSlotAndNoneOnAWarmRevisit() {
        waitUntilShown()
        val images = records.filter { it.kind == RequestKind.IMAGE }
        assertEquals(slots.size, network.seen.size)
        assertEquals(slots.size, images.size)
        assertEquals(slots.size, images.map { it.cacheIdentity }.toSet().size)
        // The smallest covering inline rendition of each slot; never a zoom level or `full`.
        assertEquals(listOf(480, 900, 1200, 1600), images.map { it.rendition!!.width }.sorted())
        assertTrue(images.none { it.rendition!!.beyondAnchor })
        assertTrue(network.seen.none { it.path.contains("3200x1800") || it.path.contains("/full/") })
        // Absolute URLs are fetched exactly as returned, signature included.
        assertTrue(network.seen.any { it.url == "$MEDIA/a/480x270.webp?sig=synthetic_sig_one" })
        // The relay path reaches the configured Backend under /v1/community/ (D25).
        assertTrue(network.seen.any { it.url == "$BACKEND/v1/community/publishing/media/media-item-${"b".repeat(32)}/display/base" })

        revisit()
        assertEquals("memory cache", slots.size, network.seen.size)

        revisit { graph.imagePipeline.imageLoader.memoryCache!!.clear() }
        assertEquals("disk cache", slots.size, network.seen.size)

        // A new signature on the same paths is the same image.
        revisit { slots = media("synthetic_sig_two") }
        assertEquals("query-independent identity", slots.size, network.seen.size)
    }

    @Test
    fun clearingTheIdentityEmptiesTheImageCaches() {
        waitUntilShown()
        assertEquals(slots.size, network.seen.size)
        revisit { runBlocking { assertTrue(graph.readerCaches.clear("guest")) } }
        assertEquals(slots.size * 2, network.seen.size)
    }

    @Test
    fun composingAFeedSlideBelowTheViewportDoesNotStartAnotherForegroundDownload() {
        waitUntilShown()
        val media = discoverStill("6")
        val path = media.responsive.src.removePrefix(MEDIA)
        rule.runOnIdle {
            belowFold = true
            slots = listOf(media to 1080.0)
            inlineFrame = InlineImageFrame(1080, 1440, ImageFraming.Contain, discoverPost = true)
        }
        rule.waitForIdle()
        rule.onNode(SemanticsMatcher.expectValue(ImageSlotStateKey, ImageSlotState.PLACEHOLDER)).assertExists()
        assertFalse(network.seen.any { it.path == path })
        changeSlots { belowFold = false }
        waitUntilShown()
        assertEquals(1, network.seen.count { it.path == path })
    }

    @Test
    fun reachingAPrefetchedSlideDoesNotCancelTheNextTransfer() {
        waitUntilShown()
        val images = listOf(discoverStill("4"), discoverStill("5"))
        val frame = InlineImageFrame(1080, 1320, ImageFraming.Contain, discoverPost = true)
        val pipeline = graph.imagePipeline
        val registration = Any()
        val next = images.last().responsive.src.removePrefix(MEDIA)
        val response = CountDownLatch(1)
        network.holding[next] = response
        try {
            rule.runOnIdle {
                belowFold = true
                slots = listOf(images.first() to 1080.0)
                inlineFrame = frame
            }
            rule.waitForIdle()
            pipeline.setLookAhead(DiscoverImageLookAhead.FEED, registration, images.map { InlinePrefetchTarget(it, frame) })
            rule.waitWithMainLooper(WAIT_MS) { network.seen.any { it.path == next } }
            changeSlots { belowFold = false }
            waitUntilShown()
            response.countDown()
            val target = checkNotNull(pipeline.inlineSource(images.last(), 1080.0))
            rule.waitWithMainLooper(WAIT_MS) { pipeline.inlineMemoryReady(target) }
            assertEquals(1, network.seen.count { it.path == next })
        } finally {
            response.countDown()
            pipeline.setLookAhead(DiscoverImageLookAhead.FEED, registration, emptyList())
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theSameUrlDecodedForASmallSlotIsDecodedAgainAtStageResolutionWithoutRedownloading() {
        val encoded = ByteArrayOutputStream()
        val bitmap = Bitmap.createBitmap(1440, 1440, Bitmap.Config.ARGB_8888)
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, encoded)
        bitmap.recycle()
        val fake = FakeNetwork(image = encoded.toByteArray() to "image/png")
        val local = AppGraph(
            ApplicationProvider.getApplicationContext<android.app.Application>(),
            NetworkConfig(backendOrigin = BACKEND, allowCleartext = false, interceptors = listOf(fake)),
            imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
        )
        // A non-current reader cannot write to disk. Exercise the actual active pipeline.
        val pipeline = local.imagePipeline
        val path = "/v1/${"a".repeat(32)}/${"7".repeat(32)}/base/display.r1.webp"
        val media = ImageMedia.of(CardMedia(id = "same-display", src = "$MEDIA$path", width = 1440, height = 1440))
        val cacheKey = MemoryCache.Key(checkNotNull(pipeline.inlineSource(media, 720.0)).cacheIdentity)
        val cache = checkNotNull(pipeline.imageLoader.memoryCache)
        val lane = DiscoverImageLookAhead.GALLERY
        val registration = Any()
        fun prefetch(size: Int) {
            val frame = InlineImageFrame(size, size, ImageFraming.Contain, discoverPost = true)
            pipeline.setLookAhead(lane, registration, listOf(InlinePrefetchTarget(media, frame)))
            rule.waitWithMainLooper(WAIT_MS) { (cache[cacheKey]?.image?.width ?: 0) >= size }
        }
        try {
            prefetch(128)
            assertTrue(checkNotNull(cache[cacheKey]).image.width < 720)
            prefetch(720)
            assertTrue(checkNotNull(cache[cacheKey]).image.height >= 720)
            assertEquals(1, fake.seen.count { it.path == path })
        } finally {
            pipeline.setLookAhead(lane, registration, emptyList())
            pipeline.imageLoader.shutdown()
        }
    }

    @Test
    fun aSlowDiscoverImageNeverShowsAnAlreadyCachedThumbnailEvenAfterTheOldTimeout() {
        waitUntilShown()
        val media = discoverStill("8")
        val thumb = "/thumb.r1.webp"
        val display = "/display.r1.webp"
        val prefix = media.responsive.src.removePrefix(MEDIA).substringBefore(display)
        // A different surface has already put this exact asset's thumbnail in memory and on disk.
        revisit { slots = listOf(media to 240.0) }
        val pipeline = graph.imagePipeline
        val target = checkNotNull(pipeline.inlineSource(media, 1080.0))
        assertTrue(pipeline.cachedInlinePreview(media, target) != null)
        val response = CountDownLatch(1)
        network.holding[prefix + display] = response
        try {
            rule.runOnIdle {
                inlineFrame = InlineImageFrame(1080, 1320, ImageFraming.Contain, discoverPost = true)
            }
            // The request starts from onGloballyPositioned. Commit the new frame before polling IO.
            rule.waitForIdle()
            rule.waitWithMainLooper(WAIT_MS) { network.seen.any { it.path == prefix + display } }
            shadowOf(Looper.getMainLooper()).idleFor(1_500, TimeUnit.MILLISECONDS)
            rule.onNode(SemanticsMatcher.expectValue(ImageSlotStateKey, ImageSlotState.PLACEHOLDER)).assertExists()
            response.countDown()
            waitUntilShown()
            revisit { pipeline.imageLoader.memoryCache!!.clear() }
            assertEquals(listOf(prefix + thumb, prefix + display), network.seen.map { it.path }.filter { it.startsWith(prefix) })
        } finally {
            response.countDown()
        }
    }

    @Test
    fun aFailedDiscoverImageDoesNotTurnAnOldThumbnailIntoASuccess() {
        waitUntilShown()
        val media = discoverStill("9")
        revisit { slots = listOf(media to 240.0) }
        network.failing += media.responsive.src.removePrefix(MEDIA)
        changeSlots { inlineFrame = InlineImageFrame(1080, 1440, ImageFraming.Contain, discoverPost = true) }
        rule.waitUntil(WAIT_MS) {
            rule.onAllNodes(SemanticsMatcher.expectValue(ImageSlotStateKey, ImageSlotState.FAILED)).fetchSemanticsNodes().size == 1
        }
    }

    @Test
    fun filteredAdjacentCoverCannotLeaveItsSecondPhotoBehind() {
        waitUntilShown()
        val frame = InlineImageFrame(1080, 1320, ImageFraming.Contain, discoverPost = true)
        val cover = InlinePrefetchTarget(discoverStill("4"), frame)
        val other = InlinePrefetchTarget(discoverStill("5"), frame)
        val extra = InlinePrefetchTarget(discoverStill("6"), frame, afterCoverId = cover.media.id)
        val pipeline = graph.imagePipeline
        assertEquals(1, pipeline.lookAheadRequests(listOf(other, extra)).size)
        val rejected = cover.copy(frame = frame.copy(width = 0))
        assertEquals(1, pipeline.lookAheadRequests(listOf(rejected, other, extra)).size)
        assertTrue(pipeline.lookAheadRequests(listOf(cover, other, extra)).last().afterCover)
    }

    @Test
    fun afterASlowFirstPhotoBothDirectionsPrefetchTheFinalRenditionAndReuseItOnScreen() {
        waitUntilShown()
        val images = listOf("1", "2", "3").map(::discoverStill)
        val paths = images.map { it.responsive.src.removePrefix(MEDIA) }
        val first = CountDownLatch(1)
        network.holding[paths.first()] = first
        val pipeline = graph.imagePipeline
        val frame = InlineImageFrame(1080, 1320, ImageFraming.Contain, discoverPost = true)
        val gallery = DiscoverImageLookAhead.GALLERY
        val feed = DiscoverImageLookAhead.FEED
        val registration = Any()
        try {
            changeSlots {
                inlineFrame = frame
                slots = listOf(images.first() to 1080.0)
            }
            // The request starts from onGloballyPositioned. Commit the new frame before polling IO.
            rule.waitForIdle()
            rule.waitWithMainLooper(WAIT_MS) { network.seen.any { it.path == paths.first() } }
            shadowOf(Looper.getMainLooper()).idleFor(1_500, TimeUnit.MILLISECONDS)
            first.countDown()
            waitUntilShown()
            pipeline.setLookAhead(gallery, registration, listOf(InlinePrefetchTarget(images[1], frame)))
            pipeline.setLookAhead(feed, registration, listOf(InlinePrefetchTarget(images[2], frame)))
            val keys = images.map { checkNotNull(pipeline.inlineSource(it, 1080.0)).cacheIdentity }.toSet()
            rule.waitWithMainLooper(WAIT_MS) {
                pipeline.imageLoader.memoryCache!!.keys.map { it.key }.containsAll(keys)
            }
            for (image in images.drop(1)) revisit { slots = listOf(image to 1080.0) }
            assertEquals(paths, network.seen.map { it.path }.filter { it.startsWith("/v1/") && it.contains("/base/") })
            assertFalse(records.any { it.rendition?.beyondAnchor == true })
        } finally {
            first.countDown()
            pipeline.setLookAhead(gallery, registration, emptyList())
            pipeline.setLookAhead(feed, registration, emptyList())
        }
    }

    @Test
    fun theVisibleGalleryFrameUsesTheInFlightPublishedLookAheadWithoutASecondFetch() {
        waitUntilShown()
        val path = "/v1/${"a".repeat(32)}/${"b".repeat(32)}/base/display.r1.webp"
        val media = ImageMedia.of(CardMedia(id = "prefetch-image", src = "$MEDIA$path", width = 200, height = 200))
        val frame = InlineImageFrame(128, 128, ImageFraming.Cover())
        val response = CountDownLatch(1)
        network.holding[path] = response
        rule.runOnIdle {
            slots = listOf(media to 128.0)
            inlineFrame = frame
            visible = false
        }
        val registration = Any()
        graph.imagePipeline.setLookAhead(DiscoverImageLookAhead.GALLERY, registration, listOf(InlinePrefetchTarget(media, frame)))
        try {
            rule.waitWithMainLooper(WAIT_MS) { network.seen.count { it.path == path } == 1 }
            rule.runOnIdle { visible = true }
            rule.waitForIdle()
            assertEquals(1, network.seen.count { it.path == path })
            response.countDown()
            waitUntilShown()
            assertEquals(1, network.seen.count { it.path == path })
        } finally {
            response.countDown()
            graph.imagePipeline.setLookAhead(DiscoverImageLookAhead.GALLERY, registration, emptyList())
        }
    }

    @Test
    fun aVisibleFrameThatAdoptedATransientPrefetchFailureLoadsWithItsOwnRequest() {
        waitUntilShown()
        val path = "/v1/${"a".repeat(32)}/${"d".repeat(32)}/base/display.r1.webp"
        val media = ImageMedia.of(CardMedia(id = "transient-image", src = "$MEDIA$path", width = 200, height = 200))
        val frame = InlineImageFrame(128, 128, ImageFraming.Cover())
        val reset = CountDownLatch(1)
        resets[path] = reset
        rule.runOnIdle {
            slots = listOf(media to 128.0)
            inlineFrame = frame
            visible = false
        }
        val registration = Any()
        graph.imagePipeline.setLookAhead(DiscoverImageLookAhead.GALLERY, registration, listOf(InlinePrefetchTarget(media, frame)))
        try {
            rule.waitWithMainLooper(WAIT_MS) { network.seen.count { it.path == path } == 1 }
            rule.runOnIdle { visible = true }
            rule.waitForIdle()
            assertEquals(1, network.seen.count { it.path == path })
            reset.countDown()
            waitUntilShown()
            assertEquals(2, network.seen.count { it.path == path })
        } finally {
            reset.countDown()
            graph.imagePipeline.setLookAhead(DiscoverImageLookAhead.GALLERY, registration, emptyList())
        }
    }

    @Test
    fun queuedGalleryFramesAndTheNextPostWaitForTheForegroundAndTransferOnce() {
        waitUntilShown()
        val frame = InlineImageFrame(128, 128, ImageFraming.Cover())
        val photos = List(4) { index ->
            val base = "/v1/${"a".repeat(32)}/${index.toString().repeat(32)}/base"
            val path = "$base/cover.r1.webp"
            val media = ImageMedia.of(CardMedia(
                id = "consecutive-$index", src = "$MEDIA$base/display.r1.webp", width = 400, height = 400,
                renditions = listOf(
                    CardRendition("$MEDIA$base/thumb.r1.webp", 80, 80, CatalogRenditionType.WEBP),
                    CardRendition("$MEDIA$path", 200, 200, CatalogRenditionType.WEBP),
                    CardRendition("$MEDIA$base/display.r1.webp", 400, 400, CatalogRenditionType.WEBP),
                    CardRendition("$MEDIA$base/full.r1.webp", 800, 800, CatalogRenditionType.WEBP),
                ),
            ))
            path to InlinePrefetchTarget(media, frame)
        }
        val paths = photos.map { it.first }
        val held = paths.take(2).associateWith { CountDownLatch(1) }
        network.holding.putAll(held)
        val gallery = DiscoverImageLookAhead.GALLERY
        val feed = DiscoverImageLookAhead.FEED
        val pipeline = graph.imagePipeline
        val registration = Any()
        try {
            changeSlots {
                slots = listOf(photos.first().second.media to 128.0)
                inlineFrame = frame
            }
            // The request starts from onGloballyPositioned. Commit the new frame before polling IO.
            rule.waitForIdle()
            rule.waitWithMainLooper(WAIT_MS) { network.seen.any { it.path == paths.first() } }
            val targets = photos.drop(1).map { it.second }
            pipeline.setLookAhead(gallery, registration, targets.take(2))
            pipeline.setLookAhead(feed, registration, targets.takeLast(1))
            rule.waitForIdle()
            assertEquals(listOf(paths[0]), network.seen.map { it.path }.filter { it in paths })
            held.getValue(paths[0]).countDown()
            rule.waitWithMainLooper(WAIT_MS) { network.seen.any { it.path == paths[1] } }
            assertEquals(paths.take(2), network.seen.map { it.path }.filter { it in paths })
            held.getValue(paths[1]).countDown()
            rule.waitWithMainLooper(WAIT_MS) { paths.all { path -> network.seen.any { it.path == path } } }

            rule.runOnIdle { slots = targets.map { it.media to 128.0 } }
            rule.waitForIdle()
            pipeline.setLookAhead(gallery, registration, emptyList())
            pipeline.setLookAhead(feed, registration, emptyList())
            held.values.forEach(CountDownLatch::countDown)
            waitUntilShown()
            assertEquals(listOf(paths[0], paths[1], paths[3], paths[2]),
                network.seen.map { it.path }.filter { it.startsWith("/v1/") && it.endsWith(".webp") })
        } finally {
            held.values.forEach(CountDownLatch::countDown)
            pipeline.setLookAhead(gallery, registration, emptyList())
            pipeline.setLookAhead(feed, registration, emptyList())
        }
    }

    private companion object {
        const val WAIT_MS = 10_000L
        const val MEDIA = "https://media.example.invalid"
        const val BACKEND = "https://backend.example.invalid"

        fun discoverStill(id: String): ImageMedia {
            val base = "$MEDIA/v1/${"a".repeat(32)}/${id.repeat(32)}/base"
            return ImageMedia.of(CardMedia(
                id = "discover-$id", src = "$base/display.r1.webp", width = 1365, height = 2048,
                renditions = listOf(
                    CardRendition("$base/thumb.r1.webp", 320, 480, CatalogRenditionType.WEBP),
                    CardRendition("$base/cover.r1.webp", 720, 1080, CatalogRenditionType.WEBP),
                    CardRendition("$base/display.r1.webp", 1365, 2048, CatalogRenditionType.WEBP),
                    CardRendition("$base/full.r1.webp", 2730, 4096, CatalogRenditionType.WEBP),
                ),
            ))
        }

        fun rendition(path: String, w: Int, h: Int, query: String) =
            CardRendition("$MEDIA/$path/${w}x$h.webp$query", w, h, CatalogRenditionType.WEBP)

        /** A 16:9 image with thumb, cover, display (the anchor) and zoom renditions; [query] may be empty. */
        fun landscape(path: String, query: String) = ImageMedia.of(
            CardMedia(
                id = "media-$path",
                src = rendition(path, 1600, 900, query).src,
                width = 1600,
                height = 900,
                placeholderColor = "#8b735f",
                renditions = listOf(480 to 270, 1080 to 608, 1600 to 900, 3200 to 1800).map { (w, h) -> rendition(path, w, h, query) },
            ),
        )

        /** Four slots: two rendition lists, one anchor-only Catalog-style image and one relay path. */
        fun media(signature: String): List<Pair<ImageMedia, Double>> = listOf(
            landscape("a", "?sig=$signature") to 200.0,
            landscape("b", "?sig=$signature") to 1200.0,
            ImageMedia.of(CardMedia(id = "plain", src = "$MEDIA/plain/1200x1600.jpg?sig=$signature", width = 1200, height = 1600)) to 300.0,
            ImageMedia.of(
                CardMedia(id = "relay", src = "/api/community/publishing/media/media-item-${"b".repeat(32)}/display/base", width = 900, height = 1200),
            ) to 300.0,
        )
    }
}
