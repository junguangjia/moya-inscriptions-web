package com.artvenn.app.data

import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.discover.DiscoverViewModel
import com.artvenn.app.graph.AppGraph
import com.artvenn.app.graph.NetworkConfig
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentKind
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.RankingVersion
import com.artvenn.reading.DiscoverEntry
import com.artvenn.reading.DiscoverSnapshot
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** A synthetic resume value of the Backend's length, for this test only. */
private const val SYNTHETIC_RESUME_NET = "synthetic_resume_net_cccccccccccccccccccccc"

/**
 * 发现 on the app's Public API client with an in-process network (M11, M13, acceptance criterion 7):
 * the queue is a POST without a query, the resume value travels only in the request body, and it
 * appears in no URL, state text, log or content snapshot.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DiscoverReadsTest {
    private val urls = CopyOnWriteArrayList<String>()
    private val bodies = CopyOnWriteArrayList<String>()

    private val network = Interceptor { chain ->
        val request = chain.request()
        val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() }.orEmpty()
        urls += request.url.toString()
        bodies += body
        val json = when (request.url.encodedPath) {
            "/v1/community/discover/queue" -> if (body.contains("\"queue\"")) CONTINUATION else CREATION
            "/v1/community/discover/interests" -> """{"options":[]}"""
            else -> "{}"
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
            .body(json.toResponseBody("application/json".toMediaType())).build()
    }

    private lateinit var context: android.app.Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "reader").deleteRecursively()
        ShadowLog.clear()
    }

    @Test
    fun theResumeValueTravelsOnlyInTheRequestBody() = runBlocking {
        val graph = AppGraph(context, NetworkConfig(backendOrigin = BACKEND, allowCleartext = false, interceptors = listOf(network)), webOrigin = "")
        val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + thread)
        try {
            val model = withContext(thread) { DiscoverViewModel(graph.discoverSources, scope) }
            withTimeout(WAIT_MS) {
                withContext(thread) { model.setActive(true) }?.join()
                model.state.first { it.feed.entries.size == 12 }
                withContext(thread) { model.loadMore() }
                model.state.first { it.feed.entries.size == 13 && !it.feed.loading }
            }
            val queueCalls = urls.filter { it.contains("/discover/queue") }
            assertEquals(listOf("$BACKEND/v1/community/discover/queue", "$BACKEND/v1/community/discover/queue"), queueCalls)
            assertTrue(urls.none { it.contains(SYNTHETIC_RESUME_NET) || it.contains("token") })
            val queueBodies = bodies.filter { it.contains("pageSize") }
            assertFalse("a new queue sends no resume value", queueBodies[0].contains("token"))
            assertFalse(queueBodies[0].contains("\"queue\""))
            assertTrue(queueBodies[0].contains("\"pageSize\":12"))
            assertTrue("the continuation carries it in its body", queueBodies[1].contains("\"token\":\"$SYNTHETIC_RESUME_NET\""))
            assertFalse(model.state.value.toString().contains(SYNTHETIC_RESUME_NET))
            assertTrue(ShadowLog.getLogs().none { it.msg.orEmpty().contains(SYNTHETIC_RESUME_NET) })
            // The content snapshot holds cards, never the resume value; progress stays on the device.
            withTimeout(WAIT_MS) { while (graph.snapshots.readDiscover()?.entries?.size != 13) kotlinx.coroutines.delay(10) }
            File(context.filesDir, "reader").walkTopDown().filter { it.isFile }.forEach { file ->
                assertFalse(file.name, file.readText().contains(SYNTHETIC_RESUME_NET))
            }
            assertNull("no Web origin: no policy link", graph.discoverSources.privacyPolicyUrl)
        } finally {
            scope.cancel()
            thread.close()
        }
    }

    // M28, A1 ruling 5: a warm relaunch (a new 发现 in a live process) restores what the previous
    // 发现 stored, not the cards read when the process started.
    @Test
    fun aWarmRelaunchReadsTheCurrentSnapshotNotTheColdStartRead() = runBlocking {
        val graph = AppGraph(context, NetworkConfig(backendOrigin = BACKEND, allowCleartext = false, interceptors = listOf(network)), webOrigin = "")
        val first = DiscoverSnapshot(QUEUE, listOf(entry(1), entry(2)))
        assertTrue(graph.snapshots.writeDiscover(first))
        // The cold start: the splash waits for the process's read, and the first 发现 restores from it.
        assertEquals(first, graph.discoverSnapshot.await())
        assertEquals(first, graph.discoverSources.storedSnapshot())
        // That 发现 stores newer cards; the activity finishes while the process lives on.
        val second = DiscoverSnapshot(OTHER_QUEUE, listOf(entry(3)))
        assertTrue(graph.snapshots.writeDiscover(second))
        assertEquals("the relaunched 发现 sees the current cards", second, graph.discoverSources.storedSnapshot())
        assertTrue(graph.snapshots.writeDiscover(null))
        assertNull(graph.discoverSources.storedSnapshot())
        assertTrue("reading the store sends nothing", urls.isEmpty())
    }

    @Test
    fun thePolicyLinkUsesTheWebOrigin() {
        val graph = AppGraph(context, NetworkConfig(backendOrigin = BACKEND, allowCleartext = false, interceptors = listOf(network)), webOrigin = "https://web.example.test/")
        assertEquals("https://web.example.test/policies/privacy", graph.discoverSources.privacyPolicyUrl)
        assertTrue("creating the sources sends nothing", urls.isEmpty())
    }

    private companion object {
        const val BACKEND = "https://api.example.test"
        const val QUEUE = "6f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
        const val OTHER_QUEUE = "7f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f"
        const val WAIT_MS = 10_000L

        fun entry(n: Long) = DiscoverEntry(
            ContentCard(ContentTarget(ContentTargetType.CATALOG, "stele-$n"), "合成碑刻$n", emptyList(), null, null, ContentKind.INSCRIPTION, null),
            n,
            RankingVersion.OPEN,
        )

        fun card(n: Int) =
            """{"target":{"type":"catalog","id":"stele-$n"},"title":"合成碑刻$n","aliases":[],"authorId":null,"firstPublishedAt":null,"kind":"inscription","media":null}"""

        val CREATION =
            """{"items":[${(1..12).joinToString(",") { card(it) }}],"ordinals":[${(1..12).joinToString(",")}],"hasMore":true,""" +
                """"queue":"$QUEUE","rankingVersion":"d1:open","token":"$SYNTHETIC_RESUME_NET"}"""
        val CONTINUATION =
            """{"items":[${card(13)}],"ordinals":[13],"hasMore":false,"queue":"$QUEUE","rankingVersion":"d1:open"}"""
    }
}
