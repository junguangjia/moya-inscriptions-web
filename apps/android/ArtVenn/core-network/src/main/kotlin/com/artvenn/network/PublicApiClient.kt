package com.artvenn.network

import com.artvenn.model.ApiError
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogPage
import com.artvenn.model.HealthResponse
import com.artvenn.model.PublicApiDtoCodec
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodedPath
import io.ktor.http.isSuccess

public class PublicApiFailure(
    public val status: Int,
    public val error: ApiError,
) : IllegalStateException("Public API returned ${error.code} ($status)")

/** A dormant client factory. The diagnostic activity never creates a transport. */
public class PublicApiClient(
    baseUrl: String,
    engine: HttpClientEngineFactory<*>,
    private val session: suspend () -> String? = { null },
) : AutoCloseable {
    private val base = Url(baseUrl).also { url ->
        require(url.protocol == URLProtocol.HTTP || url.protocol == URLProtocol.HTTPS)
        require(url.host.isNotEmpty() && url.user == null && url.password == null)
        require(url.encodedPath in setOf("", "/") && url.parameters.isEmpty() && url.fragment.isEmpty())
    }
    private val client = HttpClient(engine) {
        followRedirects = false
        expectSuccess = false
        install(HttpTimeout) {
            connectTimeoutMillis = 5_000
            requestTimeoutMillis = 15_000
            socketTimeoutMillis = 10_000
        }
    }

    public suspend fun health(): HealthResponse =
        PublicApiDtoCodec.decodeHealth(get("/health"))

    public suspend fun catalog(
        kind: CatalogKind? = null,
        page: Long? = null,
        pageSize: Int? = null,
    ): CatalogPage {
        require(page == null || page in 1..9_007_199_254_740_991L)
        require(pageSize == null || pageSize in 1..100)
        return PublicApiDtoCodec.decodeCatalog(
            get("/v1/catalog", mapOf("kind" to kind?.queryValue, "page" to page, "pageSize" to pageSize)),
        )
    }

    private suspend fun get(path: String, query: Map<String, Any?> = emptyMap()): String {
        val target = URLBuilder(base).apply { encodedPath = path }.build()
        val response = client.get(target) {
            accept(ContentType.Application.Json)
            session()?.let { bearerAuth(it) }
            for ((key, value) in query) {
                if (value != null) parameter(key, value)
            }
        }
        val body = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw PublicApiFailure(response.status.value, PublicApiDtoCodec.decodeError(body).error)
        }
        return body
    }

    override fun close(): Unit = client.close()
}
