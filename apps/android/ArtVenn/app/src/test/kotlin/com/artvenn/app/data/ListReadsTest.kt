package com.artvenn.app.data

import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.model.CatalogKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.ScopedDiscoverQuery
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The 碑刻 and 书帖 reads on the app's Public API client with an in-process network: the request
 * shapes (M18, M19), the failure classification (ruling 8, an empty origin) and the first-page
 * snapshots (M28).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ListReadsTest {
    private val urls = CopyOnWriteArrayList<String>()
    private var status = 200

    private val network = Interceptor { chain ->
        val request = chain.request()
        urls += request.url.toString()
        val path = request.url.encodedPath
        val body = when {
            status != 200 -> "{}"
            path == "/v1/community/discover" -> DISCOVERY
            path == "/v1/catalog" -> CATALOG
            path.startsWith("/v1/community/content/") -> CARD
            else -> "{}"
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("synthetic")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }

    private lateinit var context: android.app.Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "reader").deleteRecursively()
    }

    private fun graph(origin: String = BACKEND) =
        AppGraph(context, NetworkConfig(backendOrigin = origin, allowCleartext = false, interceptors = listOf(network)))

    @Test
    fun theReadsSendTheWebsQueries() = runBlocking {
        val sources = graph().listSources
        val first = sources.discover.discover(ScopedDiscoverQuery(sequence = null, after = 0))
        sources.discover.discover(ScopedDiscoverQuery(sequence = first.sequence, after = first.nextAfter))
        sources.catalog.list(CatalogKind.CALLIGRAPHY, 1, 24)
        sources.cards.card(ContentTarget(ContentTargetType.CATALOG, "stele-1"))
        assertEquals(
            listOf(
                "$BACKEND/v1/community/discover?kind=inscription&pageSize=12&after=0",
                "$BACKEND/v1/community/discover?kind=inscription&pageSize=12&sequence=$SEQUENCE&after=12",
                "$BACKEND/v1/catalog?kind=calligraphy&page=1&pageSize=24",
                "$BACKEND/v1/community/content/catalog/stele-1/card",
            ),
            urls.toList(),
        )
    }

    @Test
    fun failuresCarryTheirClassification() = runBlocking {
        val sources = graph().listSources
        for ((code, expected) in listOf(401 to ReadingFailure.UNAVAILABLE, 403 to ReadingFailure.UNAVAILABLE, 503 to ReadingFailure.UNAVAILABLE, 404 to ReadingFailure.NOT_FOUND, 409 to ReadingFailure.CONFLICT, 500 to ReadingFailure.UNEXPECTED)) {
            status = code
            try {
                sources.catalog.list(CatalogKind.CALLIGRAPHY, 1, 24)
                fail("status $code")
            } catch (error: ReadingRequestException) {
                assertEquals("status $code", expected, error.failure)
                assertEquals(code, error.status)
                // The message names only the classification.
                assertTrue(error.message!!.endsWith(expected.name))
            }
        }
    }

    @Test
    fun withoutABackendOriginEveryReadIsUnavailable() = runBlocking {
        val sources = graph(origin = "").listSources
        try {
            sources.discover.discover(ScopedDiscoverQuery(sequence = null, after = 0))
            fail("no origin")
        } catch (error: ReadingRequestException) {
            assertEquals(ReadingFailure.UNAVAILABLE, error.failure)
        }
        assertTrue(urls.isEmpty())
    }

    @Test
    fun theFirstPagesAreStoredForTheNextStart() = runBlocking {
        val graph = graph()
        val sources = graph.listSources
        assertNull(sources.storedInscriptions())
        assertNull(sources.storedCalligraphy())
        sources.storeInscriptions(sources.discover.discover(ScopedDiscoverQuery(sequence = null, after = 0)))
        sources.storeCalligraphy(sources.catalog.list(CatalogKind.CALLIGRAPHY, 1, 24))
        val reopened = graph().listSources
        assertEquals(listOf("stele-1"), reopened.storedInscriptions()!!.items.map { it.target.id })
        assertEquals(listOf("tie-1"), reopened.storedCalligraphy()!!.items.map { it.id })
    }

    private companion object {
        const val BACKEND = "https://api.example.test"
        const val SEQUENCE = "0f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
        const val CARD_JSON =
            """{"target":{"type":"catalog","id":"stele-1"},"title":"合成碑刻","aliases":[],"authorId":null,"firstPublishedAt":null,"kind":"inscription","media":null,"province":"山东"}"""
        const val DISCOVERY = """{"items":[$CARD_JSON],"sequence":"$SEQUENCE","nextAfter":12,"hasMore":true}"""
        const val CARD = CARD_JSON
        const val CATALOG =
            """{"items":[{"id":"tie-1","kind":"calligraphy","title":"合成书帖","aliases":[]}],"total":1,"page":1,"pageSize":24,"totalPages":1}"""
    }
}
