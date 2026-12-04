package com.artvenn.network

import com.artvenn.model.ApiError
import com.artvenn.model.AuthorPeoplePage
import com.artvenn.model.AuthorProfile
import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogPage
import com.artvenn.model.CatalogSearchPage
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentCollectionPage
import com.artvenn.model.ContentState
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoverInterestOptions
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.DiscoverQueueRequest
import com.artvenn.model.DiscoveryPage
import com.artvenn.model.HealthResponse
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.ProductAccess
import com.artvenn.model.PublicApiDtoCodec
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.UserWork
import com.artvenn.model.WorkPage
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.encodedPath
import io.ktor.http.isSuccess
import kotlin.coroutines.cancellation.CancellationException

/** A Public API read failed. Messages carry no payload, URL, query or credential. */
public sealed class PublicApiException(message: String) : Exception(message)

/**
 * The Backend answered with a non-success status. [error] is null when the body
 * is not the published error envelope.
 */
public class PublicApiFailure(
    public val status: Int,
    public val error: ApiError?,
) : PublicApiException("Public API returned ${error?.code ?: "an unreadable error"} ($status)")

/** The request did not reach the Backend or no answer arrived. */
public class PublicApiUnreachable : PublicApiException("Public API unreachable")

/**
 * The client for the published Backend Public API. JSON requests go through
 * [PublicApiOperation] only. It never retries automatically, because retries are
 * the reader's action, as on the Web, and it logs nothing.
 */
public class PublicApiClient private constructor(
    baseUrl: String,
    private val client: HttpClient,
    private val ownsClient: Boolean,
    private val session: suspend () -> String?,
) : AutoCloseable {
    /** Use a client the caller owns, for example one on the app's shared connection pool. */
    public constructor(
        baseUrl: String,
        client: HttpClient,
        session: suspend () -> String? = { null },
    ) : this(baseUrl, client, ownsClient = false, session = session)

    /** Create and own a client on [engine]. */
    public constructor(
        baseUrl: String,
        engine: HttpClientEngineFactory<*>,
        session: suspend () -> String? = { null },
    ) : this(baseUrl, HttpClient(engine) { configureForPublicApi() }, ownsClient = true, session = session)

    private val base = Url(baseUrl).also { url ->
        require(url.protocol == URLProtocol.HTTP || url.protocol == URLProtocol.HTTPS)
        require(url.host.isNotEmpty() && url.user == null && url.password == null)
        require(url.encodedPath in setOf("", "/") && url.parameters.isEmpty() && url.fragment.isEmpty())
    }

    public suspend fun health(): HealthResponse =
        PublicApiDtoCodec.decodeHealth(call(PublicApiOperation.GET_HEALTH))

    public suspend fun catalog(
        kind: CatalogKind? = null,
        page: Long? = null,
        pageSize: Int? = null,
    ): CatalogPage {
        require(page == null || page in 1..MAX_SAFE_INTEGER)
        require(pageSize == null || pageSize in 1..100)
        return PublicApiDtoCodec.decodeCatalog(
            call(
                PublicApiOperation.LIST_CATALOG,
                query = mapOf("kind" to kind?.queryValue, "page" to page, "pageSize" to pageSize),
            ),
        )
    }

    /** [query] must already satisfy the Web rule of 1 to 200 characters. */
    public suspend fun searchCatalog(query: String, page: Long, pageSize: Int): CatalogSearchPage {
        require(query.length in 1..200)
        require(page in 1..MAX_SAFE_INTEGER && pageSize in 1..100)
        return PublicApiDtoCodec.decodeCatalogSearch(
            call(
                PublicApiOperation.SEARCH_CATALOG,
                query = mapOf("q" to query, "page" to page, "pageSize" to pageSize),
            ),
        )
    }

    public suspend fun catalogDetail(catalogId: String): CatalogDetail {
        require(catalogId.length in 1..128 && catalogId.none(Char::isWhitespace))
        return PublicApiDtoCodec.decodeCatalogDetail(
            call(PublicApiOperation.GET_CATALOG, path = mapOf("catalogId" to catalogId)),
        )
    }

    public suspend fun contentCard(type: ContentTargetType, id: String): ContentCard {
        require(type != ContentTargetType.UNKNOWN && id.isNotEmpty())
        return PublicApiDtoCodec.decodeContentCard(
            call(PublicApiOperation.READ_CONTENT_CARD, path = mapOf("type" to type.pathValue, "id" to id)),
        )
    }

    /** The scoped Discover read. The inscription filter stays hidden, so no filters are sent. */
    public suspend fun discover(kind: CatalogKind, pageSize: Int, sequence: String?, after: Long): DiscoveryPage {
        require(pageSize in 1..50 && after in 0..MAX_SAFE_INTEGER)
        return PublicApiDtoCodec.decodeDiscovery(
            call(
                PublicApiOperation.DISCOVER_CONTENT,
                query = mapOf("kind" to kind.queryValue, "pageSize" to pageSize, "sequence" to sequence, "after" to after),
            ),
        )
    }

    public suspend fun interestOptions(): DiscoverInterestOptions =
        PublicApiDtoCodec.decodeInterestOptions(call(PublicApiOperation.GET_DISCOVER_INTEREST_OPTIONS))

    /** The resume token travels only in the request body. */
    public suspend fun serveDiscoverQueue(request: DiscoverQueueRequest): DiscoverQueuePage {
        require(request.pageSize in 1..24 && request.passed.size <= 200 && request.after in 0..MAX_SAFE_INTEGER)
        return PublicApiDtoCodec.decodeDiscoverQueue(
            call(
                PublicApiOperation.SERVE_DISCOVER_QUEUE,
                body = PublicApiDtoCodec.encodeDiscoverQueueRequest(request),
            ),
        )
    }

    /** An author's profile. [authorId] must match the Web's author identifier. */
    public suspend fun author(authorId: String): AuthorProfile {
        requireAuthorId(authorId)
        return PublicApiDtoCodec.decodeAuthor(call(PublicApiOperation.READ_AUTHOR, path = mapOf("authorId" to authorId)))
    }

    /** One page of an author's works, 12 per page as on the Web. */
    public suspend fun authorWorks(authorId: String, page: Long): WorkPage {
        requireAuthorId(authorId)
        require(page in 1..MAX_LIST_PAGE)
        return PublicApiDtoCodec.decodeAuthorWorks(
            call(
                PublicApiOperation.READ_AUTHOR_WORKS,
                path = mapOf("authorId" to authorId),
                query = mapOf("page" to page, "pageSize" to CONTENT_PAGE_SIZE),
            ),
        )
    }

    /** One page of an author's favorites, unfiltered as the profile asks (`search=` and `kind=all`). A private list answers 404. */
    public suspend fun authorFavorites(authorId: String, page: Long): ContentCollectionPage =
        contentCollection(PublicApiOperation.READ_AUTHOR_FAVORITES, authorId, page)

    /** One page of an author's likes, unfiltered as the profile asks. A private list answers 404. */
    public suspend fun authorLikes(authorId: String, page: Long): ContentCollectionPage =
        contentCollection(PublicApiOperation.READ_AUTHOR_LIKES, authorId, page)

    /** One page of an author's followers, 20 per page. A private list answers 404. */
    public suspend fun followers(authorId: String, page: Long): AuthorPeoplePage =
        people(PublicApiOperation.READ_FOLLOWERS, authorId, page)

    /** One page of the authors an author follows, 20 per page. A private list answers 404. */
    public suspend fun following(authorId: String, page: Long): AuthorPeoplePage =
        people(PublicApiOperation.READ_FOLLOWING, authorId, page)

    /** A published work. [workId] must match the Web's work identifier. */
    public suspend fun work(workId: String): UserWork {
        require(WORK_ID.matches(workId))
        return PublicApiDtoCodec.decodeWork(call(PublicApiOperation.READ_EXISTING_WORK, path = mapOf("workId" to workId)))
    }

    /** The content state a guest's Detail actions read for their counts. */
    public suspend fun contentState(type: ContentTargetType, id: String): ContentState {
        when (type) {
            ContentTargetType.CATALOG -> require(id.length in 1..128 && id.none(Char::isWhitespace))
            ContentTargetType.WORK -> require(WORK_ID.matches(id))
            ContentTargetType.UNKNOWN -> throw IllegalArgumentException("Unknown content type")
        }
        return PublicApiDtoCodec.decodeContentState(
            call(PublicApiOperation.READ_OWN_CONTENT_STATE, path = mapOf("type" to type.pathValue, "id" to id)),
        )
    }

    /** The product access answer. It takes no query. */
    public suspend fun productAccess(): ProductAccess =
        PublicApiDtoCodec.decodeProductAccess(call(PublicApiOperation.GET_PRODUCT_ACCESS))

    private suspend fun contentCollection(
        operation: PublicApiOperation,
        authorId: String,
        page: Long,
    ): ContentCollectionPage {
        requireAuthorId(authorId)
        require(page in 1..MAX_LIST_PAGE)
        return PublicApiDtoCodec.decodeContentCollection(
            call(
                operation,
                path = mapOf("authorId" to authorId),
                query = mapOf("page" to page, "pageSize" to CONTENT_PAGE_SIZE, "search" to "", "kind" to "all"),
            ),
        )
    }

    private suspend fun people(operation: PublicApiOperation, authorId: String, page: Long): AuthorPeoplePage {
        requireAuthorId(authorId)
        require(page in 1..MAX_LIST_PAGE)
        return PublicApiDtoCodec.decodeAuthorPeople(
            call(
                operation,
                path = mapOf("authorId" to authorId),
                query = mapOf("page" to page, "pageSize" to PEOPLE_PAGE_SIZE),
            ),
        )
    }

    private fun requireAuthorId(authorId: String) = require(AUTHOR_ID.matches(authorId))

    private suspend fun call(
        operation: PublicApiOperation,
        path: Map<String, String> = emptyMap(),
        query: Map<String, Any?> = emptyMap(),
        body: String? = null,
    ): String {
        check(!operation.isImageRead)
        val encodedPath = PATH_PARAMETER.replace(operation.pathTemplate) { match ->
            requireNotNull(path[match.groupValues[1]]).encodeURLPathPart()
        }
        val target = URLBuilder(base).apply { this.encodedPath = encodedPath }.build()
        val response = try {
            client.request(target) {
                method = HttpMethod.parse(operation.method)
                accept(ContentType.Application.Json)
                timeout {
                    connectTimeoutMillis = 5_000
                    requestTimeoutMillis = 15_000
                    socketTimeoutMillis = 10_000
                }
                session()?.let { bearerAuth(it) }
                for ((key, value) in query) {
                    if (value != null) parameter(key, value)
                }
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw PublicApiUnreachable()
        }
        val text = try {
            response.bodyAsText()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw PublicApiUnreachable()
        }
        if (!response.status.isSuccess()) {
            val error = try {
                PublicApiDtoCodec.decodeError(text).error
            } catch (_: InvalidPublicApiPayload) {
                null
            }
            throw PublicApiFailure(response.status.value, error)
        }
        return text
    }

    override fun close() {
        if (ownsClient) client.close()
    }

    private companion object {
        const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L

        /** The published page maximum of the author lists. */
        const val MAX_LIST_PAGE = 10_000L
        const val CONTENT_PAGE_SIZE = 12
        const val PEOPLE_PAGE_SIZE = 20
        val AUTHOR_ID = Regex("^user-[0-9a-f]{32}$")
        val WORK_ID = Regex("^work-[0-9a-f]{32}$")
        val PATH_PARAMETER = Regex("\\{([A-Za-z]+)\\}")
    }
}

/** Settings for a Public API client: no redirects, no default success check, per-request timeouts. */
public fun HttpClientConfig<*>.configureForPublicApi() {
    followRedirects = false
    expectSuccess = false
    install(HttpTimeout)
}

/** How a failed read is presented. Each surface maps these to its Web copy. */
public enum class ReadFailure {
    /** 404: the record does not exist or is not public. */
    NOT_FOUND,

    /** 401, 403 or 503: the surface's unavailable state. A 401 or 403 is also an access refusal ([isAccessRefusal]). */
    UNAVAILABLE,

    /** 409: a version or queue refusal. */
    CONFLICT,

    /** A 2xx answer whose payload lacks a required field or has the wrong type. */
    INVALID_RESPONSE,

    /** No answer: offline, timed out or unreachable. */
    NETWORK,

    /** Any other failure. */
    UNEXPECTED,
}

/** Classify [error] for presentation. Cancellation is never a failure and must be rethrown by callers. */
public fun classifyReadFailure(error: Throwable): ReadFailure = when (error) {
    is PublicApiFailure -> when (error.status) {
        404 -> ReadFailure.NOT_FOUND
        401, 403, 503 -> ReadFailure.UNAVAILABLE
        409 -> ReadFailure.CONFLICT
        else -> ReadFailure.UNEXPECTED
    }
    is PublicApiUnreachable -> ReadFailure.NETWORK
    is InvalidPublicApiPayload -> ReadFailure.INVALID_RESPONSE
    else -> ReadFailure.UNEXPECTED
}

/**
 * True when [error] is a read refused with 401 or 403: the only answers after
 * which the product access state is read (N16). Public mode never refuses.
 */
public fun isAccessRefusal(error: Throwable): Boolean =
    error is PublicApiFailure && (error.status == 401 || error.status == 403)
