package com.artvenn.app.data

import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.model.CatalogMatchKind
import com.artvenn.reading.CatalogSearch
import com.artvenn.reading.ReadingFailure
import com.artvenn.reading.ReadingRequestException
import com.artvenn.reading.SearchStatus
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Search read on the app's Public API client with an in-process network (M21, M33). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SearchReadsTest {
    private val urls = CopyOnWriteArrayList<HttpUrl>()
    private var status = 200

    private val network = Interceptor { chain ->
        val request = chain.request()
        urls += request.url
        val body = if (status == 200 && request.url.encodedPath == "/v1/catalog-search") SEARCH else "{}"
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("synthetic")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }

    private fun search(origin: String = BACKEND) = AppGraph(
        ApplicationProvider.getApplicationContext(),
        NetworkConfig(backendOrigin = origin, allowCleartext = false, interceptors = listOf(network)),
    ).catalogSearchHandle.value

    @Test
    fun theReadSendsTheWebsQuery() = runBlocking {
        val page = search().search("正文", 2, 20)
        val url = urls.single()
        assertEquals("/v1/catalog-search", url.encodedPath)
        assertEquals(listOf("q", "page", "pageSize"), url.queryParameterNames.toList())
        assertEquals("正文", url.queryParameter("q"))
        assertEquals("2", url.queryParameter("page"))
        assertEquals("20", url.queryParameter("pageSize"))
        assertEquals(CatalogMatchKind.BODY, page.items.single().matchKind)
    }

    @Test
    fun failuresCarryTheirStatusAndA400IsTheInvalidQuery() = runBlocking {
        for ((code, expected) in listOf(400 to ReadingFailure.UNEXPECTED, 403 to ReadingFailure.UNAVAILABLE, 503 to ReadingFailure.UNAVAILABLE)) {
            status = code
            try {
                search().search("正文", 1, 20)
                fail("status $code")
            } catch (error: ReadingRequestException) {
                assertEquals(code, error.status)
                assertEquals("status $code", expected, error.failure)
                // The message names only the classification, never the query.
                assertTrue(!error.message.orEmpty().contains("正文"))
            }
        }
        status = 400
        val refused = CatalogSearch(this, search())
        refused.edit("正文")
        refused.submit()!!.join()
        assertEquals(SearchStatus.INVALID_QUERY, refused.state.value.status)
        status = 503
        val unavailable = CatalogSearch(this, search())
        unavailable.edit("正文")
        unavailable.submit()!!.join()
        assertEquals(SearchStatus.ERROR, unavailable.state.value.status)
    }

    @Test
    fun withoutABackendOriginSearchIsUnavailable() = runBlocking {
        try {
            search(origin = "").search("正文", 1, 20)
            fail("no origin")
        } catch (error: ReadingRequestException) {
            assertEquals(ReadingFailure.UNAVAILABLE, error.failure)
        }
        assertTrue(urls.isEmpty())
    }

    private companion object {
        const val BACKEND = "https://api.example.test"
        const val SEARCH =
            """{"items":[{"id":"synthetic-search-1","kind":"inscription","title":"合成搜索资料","aliases":[],"matchKind":"body"}],"total":1,"page":2,"pageSize":20,"totalPages":1}"""
    }
}
