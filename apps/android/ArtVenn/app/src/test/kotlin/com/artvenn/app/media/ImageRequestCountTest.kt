package com.artvenn.app.media

import android.os.Looper
import com.artvenn.app.waitWithMainLooper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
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
import com.artvenn.reading.RenditionCandidate
import com.artvenn.reading.ResponsiveMedia
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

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
    private val network = FakeNetwork()
    private lateinit var graph: AppGraph

    private var visible by mutableStateOf(true)
    private var slots by mutableStateOf(media("synthetic_sig_one"))
    private var inlineFrame by mutableStateOf<InlineImageFrame?>(null)
    private var home by mutableStateOf<HomeImageProgressive?>(null)
    private var allowUpgrade by mutableStateOf(false)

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
                LocalHomeImageProgressive provides home,
            ) {
                ArtVennTheme(ArtVennAppearance.LIGHT) {
                    if (visible) {
                        Column {
                            slots.forEachIndexed { index, (item, demand) ->
                                CompositionLocalProvider(LocalHomeImageUpgradeAllowed provides (allowUpgrade && index == 0)) {
                                    ArtVennImage(item, demand, ImageFraming.Cover(), "图像$index", Modifier.size(48.dp), frame = inlineFrame)
                                }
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
    fun prefetchRequestsOnlyCardRenditions() {
        waitUntilShown()
        val before = network.seen.size
        val next = listOf(landscape("c", "?sig=synthetic_next") to 10_000.0, landscape("d", "") to 100.0)
        graph.imagePipeline.prefetchCards(next)
        rule.waitWithMainLooper(WAIT_MS) { network.seen.size == before + 2 }
        val fetched = network.seen.drop(before).map { it.path }.sorted()
        assertEquals(listOf("/c/1600x900.webp", "/d/480x270.webp"), fetched)
        assertFalse(records.any { it.rendition?.beyondAnchor == true })
    }

    @Test
    fun aHomePreviewRequiresTheSameOriginAssetEditVersionAndFrame() {
        val prefix = "$MEDIA/v1/${"a".repeat(32)}/${"b".repeat(32)}/base"
        val display = RenditionCandidate("$prefix/display.r1.webp", 1600, 800)
        val thumb = RenditionCandidate("$prefix/thumb.r1.webp", 160, 80)
        val cover = RenditionCandidate("$prefix/cover.r1.webp", 400, 200)
        val media = ResponsiveMedia(display.src, 1600, 800, listOf(thumb, cover, display))
        assertEquals(thumb, homePreviewCandidate(media, display))
        val differentImages = listOf(
            thumb.copy(src = thumb.src.replace(MEDIA, BACKEND)),
            thumb.copy(src = thumb.src.replace("b".repeat(32), "c".repeat(32))),
            thumb.copy(src = thumb.src.replace("/base/", "/${"c".repeat(32)}/")),
            thumb.copy(src = thumb.src.replace(".r1.", ".r2.")),
            thumb.copy(src = thumb.src.replace("/thumb.", "/motion.")),
            thumb.copy(src = thumb.src + "?sig=synthetic_preview"),
            thumb.copy(height = 100),
        )
        for (different in differentImages) {
            assertEquals(cover, homePreviewCandidate(media.copy(renditions = listOf(different, cover, display)), display))
        }
        assertNull(homePreviewCandidate(media, cover))
        assertNull(homePreviewCandidate(media, display.copy(src = display.src + "?sig=synthetic_display")))
    }

    @Test
    fun aSettledHomePreviewStaysShownUntilOneFullDecodeAndCanWarmFromDisk() {
        waitUntilShown()
        val prefix = "/v1/${"a".repeat(32)}/${"8".repeat(32)}/base"
        val display = "$prefix/display.r1.webp"
        val thumb = "$prefix/thumb.r1.webp"
        val media = ImageMedia.of(CardMedia(
            id = "progressive-home", src = "$MEDIA$display", width = 400, height = 400,
            renditions = listOf(
                CardRendition("$MEDIA$thumb", 40, 40, CatalogRenditionType.WEBP),
                CardRendition("$MEDIA$display", 400, 400, CatalogRenditionType.WEBP),
            ),
        ))
        val frame = InlineImageFrame(128, 128, ImageFraming.Cover())
        val response = CountDownLatch(1)
        network.holding[display] = response
        try {
            revisit {
                inlineFrame = frame
                home = HomeImageProgressive().apply { recordNetworkLoad(1_250) }
                slots = listOf(media to 128.0)
            }
            assertEquals(listOf(thumb), network.seen.map { it.path }.filter { it.startsWith(prefix) })
            val pipeline = graph.imagePipeline
            pipeline.imageLoader.memoryCache!!.clear()
            val cached = pipeline.lookAheadRequests(listOf(InlinePrefetchTarget(media, frame, homeStill = true)), homeSlow = false)
            assertEquals("$MEDIA$thumb", cached.single().source.url)

            changeSlots { allowUpgrade = true }
            rule.mainClock.advanceTimeBy(HOME_IMAGE_UPGRADE_SETTLE_MS + 100)
            rule.waitWithMainLooper(WAIT_MS) { network.seen.any { it.path == display } }
            waitUntilShown()
            response.countDown()
            val displayKey = checkNotNull(pipeline.inlineSource(media, 128.0)).cacheIdentity
            rule.waitWithMainLooper(WAIT_MS) { pipeline.imageLoader.memoryCache!!.keys.any { it.key == displayKey } }
            waitUntilShown()
            assertEquals(listOf(thumb, display), network.seen.map { it.path }.filter { it.startsWith(prefix) })
        } finally {
            response.countDown()
        }
    }

    @Test
    fun anAlreadyComposedHomeSlotCanAdoptTheSlowPreview() {
        waitUntilShown()
        val prefix = "/v1/${"a".repeat(32)}/${"9".repeat(32)}/base"
        val display = "$prefix/display.r1.webp"
        val thumb = "$prefix/thumb.r1.webp"
        val media = ImageMedia.of(CardMedia(
            id = "progressive-composed", src = "$MEDIA$display", width = 400, height = 400,
            renditions = listOf(
                CardRendition("$MEDIA$thumb", 40, 40, CatalogRenditionType.WEBP),
                CardRendition("$MEDIA$display", 400, 400, CatalogRenditionType.WEBP),
            ),
        ))
        val initialResponse = CountDownLatch(1)
        network.holding[display] = initialResponse
        val scope = HomeImageProgressive()
        try {
            changeSlots {
                inlineFrame = InlineImageFrame(128, 128, ImageFraming.Cover())
                home = scope
                slots = listOf(media to 128.0)
            }
            rule.waitWithMainLooper(WAIT_MS) { network.seen.any { it.path == display } }
            rule.runOnIdle { scope.recordNetworkLoad(1_250) }
            waitUntilShown()
            assertEquals(listOf(display, thumb), network.seen.map { it.path }.filter { it.startsWith(prefix) })
        } finally {
            initialResponse.countDown()
        }
    }

    @Test
    fun aSlowNeighborCannotReplaceThePrimaryDisplayBeforeItIsCached() {
        waitUntilShown()
        val base = "/v1/${"a".repeat(32)}/"
        val displays = listOf("d", "e").map { "$base${it.repeat(32)}/base/display.r1.webp" }
        val media = displays.mapIndexed { index, display ->
            ImageMedia.of(CardMedia(
                id = "home-primary-race-$index", src = "$MEDIA$display", width = 400, height = 400,
                renditions = listOf(
                    CardRendition("$MEDIA${display.replace("/display.", "/thumb.")}", 40, 40, CatalogRenditionType.WEBP),
                    CardRendition("$MEDIA$display", 400, 400, CatalogRenditionType.WEBP),
                ),
            ))
        }
        val responses = displays.associateWith { CountDownLatch(1) }
        network.holding.putAll(responses)
        val scope = HomeImageProgressive()
        try {
            changeSlots {
                inlineFrame = InlineImageFrame(128, 128, ImageFraming.Cover())
                home = scope
                allowUpgrade = true
                slots = media.map { it to 128.0 }
            }
            rule.waitWithMainLooper(WAIT_MS) { network.seen.map { it.path }.containsAll(displays) }
            shadowOf(Looper.getMainLooper()).idleFor(1_300, TimeUnit.MILLISECONDS)
            responses.getValue(displays.last()).countDown()
            rule.waitUntil(WAIT_MS) {
                rule.onAllNodes(SemanticsMatcher.expectValue(ImageSlotStateKey, ImageSlotState.SHOWN)).fetchSemanticsNodes().size == 1
            }
            assertFalse(scope.slow)
            assertEquals(displays.toSet(), network.seen.map { it.path }.filter { it.startsWith(base) }.toSet())

            responses.getValue(displays.first()).countDown()
            rule.waitWithMainLooper(WAIT_MS) { scope.slow }
            waitUntilShown()
            revisit {
                home = HomeImageProgressive()
                graph.imagePipeline.imageLoader.memoryCache!!.clear()
            }
            val requests = network.seen.map { it.path }.filter { it.startsWith(base) }
            assertEquals(displays.sorted(), requests.sorted())
            assertFalse(checkNotNull(home).slow)
        } finally {
            responses.values.forEach(CountDownLatch::countDown)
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
