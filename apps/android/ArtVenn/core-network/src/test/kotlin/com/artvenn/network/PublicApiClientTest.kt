package com.artvenn.network

import com.artvenn.model.ApiErrorCode
import com.artvenn.model.CatalogKind
import com.artvenn.model.HealthStatus
import com.artvenn.model.SessionCredential
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.ktor.client.engine.cio.CIO
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.runBlocking

class PublicApiClientTest {
    @Test
    fun sendsBearerOnlyOnSessionOperationsAndMapsTheErrorEnvelope() = runBlocking<Unit> {
        val credential = SessionCredential(SYNTHETIC_SESSION)
        val requests = FixtureRequestCounts()
        val catalogQuery = AtomicReference<String>()
        val catalogAuthorized = AtomicReference<Boolean>()
        val userAuthorized = AtomicReference<Boolean>()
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
            catalogAuthorized.set(exchange.requestHeaders.containsKey("Authorization"))
            exchange.respond(400, """
                {"error":{"code":"INVALID_QUERY","message":"Synthetic failure","requestId":"fixture-id"}}
            """.trimIndent())
        }
        server.createContext("/v1/me") { exchange ->
            requests.observe(exchange)
            userAuthorized.set(exchange.requestHeaders.getFirst("Authorization") == "Bearer $SYNTHETIC_SESSION")
            exchange.respond(401, """
                {"error":{"code":"UNAUTHENTICATED","message":"AUTH_UNAUTHENTICATED","requestId":"fixture-id"}}
            """.trimIndent())
        }

        server.start()
        try {
            PublicApiClient("http://127.0.0.1:${server.address.port}", CIO).use { api ->
                assertEquals(HealthStatus.OK, api.health().status)
                val failure = assertFailsWith<PublicApiFailure> {
                    api.catalog(CatalogKind.INSCRIPTION, page = 2, pageSize = 12)
                }
                assertEquals(400, failure.status)
                assertEquals(ApiErrorCode.INVALID_QUERY, failure.code)
                assertEquals(false, catalogAuthorized.get())
                assertEquals(setOf("kind=inscription", "page=2", "pageSize=12"), catalogQuery.get().split('&').toSet())
                val refused = assertFailsWith<PublicApiFailure> { api.currentUser(credential) }
                assertEquals(401, refused.status)
                assertEquals("AUTH_UNAUTHENTICATED", refused.reason)
                assertEquals(true, userAuthorized.get())
                assertFalse(refused.message.orEmpty().contains(SYNTHETIC_SESSION))
                assertEquals(
                    mapOf(("GET" to "/health") to 1, ("GET" to "/v1/catalog") to 1, ("GET" to "/v1/me") to 1),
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
