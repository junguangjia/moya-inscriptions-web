package com.artvenn.app.graph

import androidx.test.core.app.ApplicationProvider
import coil3.decode.BitmapFactoryDecoder
import coil3.request.SuccessResult
import com.artvenn.app.media.ImageMedia
import com.artvenn.model.CardMedia
import com.artvenn.model.CatalogKind
import com.artvenn.model.DiscoverQueueRequest
import com.artvenn.model.PublicApiOperation
import com.artvenn.network.ReadFailure
import com.artvenn.network.classifyReadFailure
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val SYNTHETIC_RESUME = "synthetic_resume_rrrrrrrrrrrrrrrrrrrrrrrr"
private const val SYNTHETIC_SIGNATURE = "synthetic_signature_ssssssss"

/**
 * The request-counting hook records operations and image cache identities only: no URL query,
 * header, body or resume token (acceptance criterion 7). The resume token travels in the body.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RequestObservationTest {
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val records = CopyOnWriteArrayList<RequestRecord>()
    private val network = FakeNetwork(
        json = { path ->
            when (path) {
                "/v1/community/discover/queue" ->
                    """{"items":[],"ordinals":[],"hasMore":false,"queue":"queue-1","rankingVersion":"d1:open","token":"synthetic_next"}"""
                "/v1/catalog" -> """{"items":[],"total":0,"page":1,"pageSize":24,"totalPages":0}"""
                else -> null
            }
        },
    )

    private fun graph(origin: String = BACKEND) = AppGraph(
        context,
        NetworkConfig(backendOrigin = origin, allowCleartext = false, observer = records::add, interceptors = listOf(network)),
        imageDecoders = listOf(BitmapFactoryDecoder.Factory()),
    )

    @Test
    fun recordsOperationsAndIdentitiesButNoQueryOrToken() = runBlocking {
        File(context.cacheDir, "images").deleteRecursively()
        val graph = graph()
        graph.publicApi.read {
            it.serveDiscoverQueue(DiscoverQueueRequest(after = 0, pageSize = 12, passed = emptyList(), queue = "queue-1", token = SYNTHETIC_RESUME))
        }
        graph.publicApi.read { it.catalog(CatalogKind.CALLIGRAPHY, page = 1, pageSize = 24) }
        val media = ImageMedia.of(CardMedia(id = "m", src = "$MEDIA/x.png?sig=$SYNTHETIC_SIGNATURE&exp=1", width = 10, height = 10))
        val pipeline = graph.imagePipeline
        val result = pipeline.imageLoader.execute(pipeline.request(pipeline.inlineSource(media, 10.0)!!))
        assertTrue(result is SuccessResult)

        assertEquals(
            listOf(PublicApiOperation.SERVE_DISCOVER_QUEUE, PublicApiOperation.LIST_CATALOG, null),
            records.map { it.operation },
        )
        assertEquals(listOf(RequestKind.PUBLIC_API, RequestKind.PUBLIC_API, RequestKind.IMAGE), records.map { it.kind })
        assertEquals("guest|url:$MEDIA/x.png", records.last().cacheIdentity)
        val logged = records.toString()
        for (secret in listOf(SYNTHETIC_RESUME, SYNTHETIC_SIGNATURE, "synthetic", "?", "sig=", "calligraphy", "page=")) {
            assertFalse(secret, logged.contains(secret))
        }

        // The resume token is only in the request body, never in a URL.
        val queue = network.seen.first { it.path == "/v1/community/discover/queue" }
        assertFalse(queue.url.contains(SYNTHETIC_RESUME))
        assertTrue(queue.body!!.contains(SYNTHETIC_RESUME))
        assertTrue(network.seen.none { it.url.contains(SYNTHETIC_RESUME) })
    }

    @Test
    fun anUnconfiguredOriginReadsAsUnavailable() = runBlocking {
        val graph = graph(origin = "")
        assertFalse(graph.publicApi.configured)
        try {
            graph.publicApi.read { it.health() }
            fail("expected a failure")
        } catch (failure: Exception) {
            assertEquals(ReadFailure.UNAVAILABLE, classifyReadFailure(failure))
        }
        assertTrue(network.seen.isEmpty())
    }

    private companion object {
        const val BACKEND = "https://backend.example.invalid"
        const val MEDIA = "https://media.example.invalid"
    }
}
