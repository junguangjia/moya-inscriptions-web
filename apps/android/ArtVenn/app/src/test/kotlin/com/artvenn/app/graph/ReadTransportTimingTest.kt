package com.artvenn.app.graph

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ReadTransportTimingTest {
    @Test
    fun recordsStatusAndBytesForARealReadAndReportsReuseSeparately() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val payload = """{"status":"fixture"}""".toByteArray()
        server.createContext("/v1/catalog-search") { exchange ->
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
            exchange.close()
        }
        server.start()
        val received = mutableListOf<ReadTransportTiming>()
        val registry = RequestObservation(null)
        val origin = "http://127.0.0.1:${server.address.port}"
        val search = Request.Builder().url("$origin/v1/catalog-search?q=opaque-fixture-query").build()
        val client = OkHttpClient.Builder()
            .eventListenerFactory(readTransportEvents(registry, ReadTransportObserver { received += it }))
            .callTimeout(4, TimeUnit.SECONDS)
            .build()
        try {
            repeat(2) {
                client.newCall(search).execute().use { response ->
                    assertEquals(200, response.code)
                    assertEquals(payload.size, response.body.bytes().size)
                }
            }
            assertEquals(2, received.size)
            for (timing in received) {
                assertEquals(RequestKind.PUBLIC_API, timing.kind)
                assertEquals(200, timing.status)
                assertEquals(Protocol.HTTP_1_1, timing.protocol)
                assertEquals(payload.size.toLong(), timing.bodyBytes)
                assertEquals(ReadTransportOutcome.COMPLETED, timing.outcome)
                assertNotNull(timing.responseHeadersMillis)
                assertNotNull(timing.bodyReadMillis)
                assertNull(timing.tlsMillis)
            }
            assertEquals(false, received[0].reusedConnection)
            assertNotNull(received[0].connectMillis)
            assertEquals(true, received[1].reusedConnection)
            assertNull(received[1].connectMillis)
            assertFalse(received.toString().contains("opaque-fixture-query"))
        } finally {
            client.connectionPool.evictAll()
            client.dispatcher.executorService.shutdown()
            server.stop(0)
        }
    }

    @Test
    fun projectsOnlyAllowedFieldsForCancelledImageReadAndIgnoresWrites() {
        val registry = RequestObservation(null)
        val received = mutableListOf<ReadTransportTiming>()
        val client = OkHttpClient()
        var millis = 0L
        val listener = readTransportEvents(registry, ReadTransportObserver { received += it }) {
            TimeUnit.MILLISECONDS.toNanos(millis)
        }
        val url = "https://images.example.test/public-fixture.webp?opaque=local-synthetic-marker"
        registry.registerImage(url, "fixture-account-cache-key", RenditionTag(128, 256, false))
        val read = client.newCall(Request.Builder().url(url).build())
        val events = listener.create(read)
        events.callStart(read)
        millis = 8
        read.cancel()
        events.callFailed(read, IOException("fixture-detail-must-not-be-recorded"))

        val write = client.newCall(
            Request.Builder().url("https://api.example.test/v1/community/auth/passwords/login")
                .post("fixture".toRequestBody()).build(),
        )
        val ignored = listener.create(write)
        ignored.callStart(write)
        ignored.callEnd(write)

        val sample = received.single()
        assertEquals(RequestKind.IMAGE, sample.kind)
        assertEquals(RenditionTag(128, 256, false), sample.rendition)
        assertEquals(ReadTransportOutcome.CANCELLED, sample.outcome)
        assertEquals(8L, sample.elapsedMillis)
        assertNull(sample.responseHeadersMillis)
        assertNull(sample.bodyBytes)
        assertFalse(sample.toString().contains("fixture"))
        assertNull(sample.operation)
    }
}
