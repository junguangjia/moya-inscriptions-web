package com.artvenn.network

import com.artvenn.model.ApiErrorCode
import com.artvenn.model.CatalogKind
import com.artvenn.model.HealthStatus
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.ktor.client.engine.cio.CIO
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking

class PublicApiClientTest {
    @Test
    fun usesScopedBearerAndQueriesAndMapsTheErrorEnvelope() = runBlocking<Unit> {
        val fixtureSession = "placeholder"
        val requests = FixtureRequestCounts()
        val catalogQuery = AtomicReference<String>()
        val hasFixtureAuth = AtomicReference(false)
        val server = HttpServer.create(
            InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0),
            0,
        )
        server.createContext("/health") { exchange ->
            requests.observe(exchange)
            exchange.respond(200, """{"status":"ok"}""")
        }
        server.createContext("/v1/catalog") { exchange ->
            requests.observe(exchange)
            catalogQuery.set(exchange.requestURI.rawQuery)
            hasFixtureAuth.set(exchange.requestHeaders.getFirst("Authorization") == "Bearer $fixtureSession")
            exchange.respond(400, """
                {"error":{"code":"INVALID_QUERY","message":"Synthetic failure","requestId":"fixture-id"}}
            """.trimIndent())
        }

        server.start()
        try {
            PublicApiClient("http://127.0.0.1:${server.address.port}", CIO) { fixtureSession }.use { api ->
                assertEquals(HealthStatus.OK, api.health().status)
                val failure = assertFailsWith<PublicApiFailure> {
                    api.catalog(CatalogKind.INSCRIPTION, page = 2, pageSize = 12)
                }
                assertEquals(400, failure.status)
                assertEquals(ApiErrorCode.INVALID_QUERY, failure.error?.code)
                assertEquals(true, hasFixtureAuth.get())
                assertEquals(setOf("kind=inscription", "page=2", "pageSize=12"), catalogQuery.get().split('&').toSet())
                assertEquals(
                    mapOf(("GET" to "/health") to 1, ("GET" to "/v1/catalog") to 1),
                    requests.snapshot(),
                )
            }
        } finally {
            server.stop(0)
        }
    }

    private fun HttpExchange.respond(status: Int, json: String) {
        val bytes = json.encodeToByteArray()
        responseHeaders.set("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }
}
