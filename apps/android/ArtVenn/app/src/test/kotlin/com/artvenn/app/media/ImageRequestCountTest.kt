package com.artvenn.app.media

import com.artvenn.app.waitWithMainLooper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
                                ArtVennImage(item, demand, ImageFraming.Cover(), "图像$index", Modifier.size(48.dp), frame = inlineFrame)
                            }
                        }
                    }
                }
            }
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
        val cancel = checkNotNull(graph.imagePipeline.lookAhead(DiscoverImageLookAhead.GALLERY, InlinePrefetchTarget(media, frame)))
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
            cancel()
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
