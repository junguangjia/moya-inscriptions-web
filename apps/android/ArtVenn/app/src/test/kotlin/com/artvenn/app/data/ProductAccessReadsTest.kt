package com.artvenn.app.data

import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.model.CatalogKind
import com.artvenn.reading.ProductAccessState
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The app's read seam reports refusals to one product access watcher (N16): only 401 and 403
 * create it, the access question is asked only in the foreground, and nothing else is read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProductAccessReadsTest {
    private val paths = CopyOnWriteArrayList<String>()
    private val statuses = ConcurrentHashMap<String, Int>()

    @Volatile
    private var access = """{"mode":"closed_beta","access":"sign_in_required"}"""

    private val network = Interceptor { chain ->
        val request = chain.request()
        val path = request.url.encodedPath
        paths += path
        val status = statuses[path] ?: 200
        val body = if (path == ACCESS && status == 200) access else "{}"
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("synthetic")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }

    private lateinit var graph: AppGraph

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        File(context.filesDir, "reader").deleteRecursively()
        graph = AppGraph(context, NetworkConfig(backendOrigin = BACKEND, allowCleartext = false, interceptors = listOf(network)))
    }

    private fun readCatalog(status: Int) {
        statuses[CATALOG] = status
        runBlocking { runCatching { graph.listSources.catalog.list(CatalogKind.CALLIGRAPHY, 1, 24) } }
        settle()
    }

    /** Runs the main thread until the access question (if any) has answered. */
    private fun settle() {
        repeat(SETTLE_ROUNDS) {
            shadowOf(Looper.getMainLooper()).idle()
            if (graph.productAccessGate.value?.view?.value?.asking != true) return
            Thread.sleep(SETTLE_STEP_MS)
        }
    }

    private fun accessReads() = paths.count { it == ACCESS }

    @Test
    fun otherFailuresCreateNothing() {
        graph.setForeground(true)
        for (status in listOf(404, 409, 500, 503)) readCatalog(status)
        assertFalse(graph.productAccessHandle.isInitialized())
        assertNull(graph.productAccessGate.value)
        assertEquals(0, accessReads())
    }

    @Test
    fun a401AsksOnceInTheForegroundAndShowsTheNotice() {
        graph.setForeground(true)
        readCatalog(401)
        assertTrue(graph.productAccessHandle.isInitialized())
        assertEquals(1, accessReads())
        assertEquals(ProductAccessState.CLOSED_BETA, graph.productAccessGate.value?.view?.value?.state)

        // The notice asks nothing more on a refusal.
        readCatalog(403)
        assertEquals(1, accessReads())
    }

    @Test
    fun aRefusalInTheBackgroundIsAskedOnReturn() {
        readCatalog(403)
        assertEquals(0, accessReads())
        graph.setForeground(true)
        settle()
        assertEquals(1, accessReads())
        assertEquals(ProductAccessState.CLOSED_BETA, graph.productAccessGate.value?.view?.value?.state)
    }

    @Test
    fun aRefusedAccessQuestionIsNotItselfARefusal() {
        statuses[ACCESS] = 401
        graph.setForeground(true)
        readCatalog(401)
        // One question only (it is never reported as a refusal itself); without an answer the
        // product cannot be used, so 暂时无法访问 shows (N16).
        assertEquals(1, accessReads())
        assertEquals(ProductAccessState.UNAVAILABLE, graph.productAccessGate.value?.view?.value?.state)
    }

    private companion object {
        const val BACKEND = "https://backend.example.invalid"
        const val ACCESS = "/v1/community/access"
        const val CATALOG = "/v1/catalog"
        const val SETTLE_ROUNDS = 500
        const val SETTLE_STEP_MS = 10L
    }
}
