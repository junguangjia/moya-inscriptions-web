package com.artvenn.network

import com.artvenn.model.ApiError
import com.artvenn.model.ApiErrorCode
import com.artvenn.model.AuthAccountSecurity
import com.artvenn.model.AuthCapabilities
import com.artvenn.model.AuthChallengeAccepted
import com.artvenn.model.AuthChallengeRequest
import com.artvenn.model.AuthFactorCompleteRequest
import com.artvenn.model.AuthFactorUpdated
import com.artvenn.model.AuthPasswordLoginRequest
import com.artvenn.model.AuthPasswordResetRequest
import com.artvenn.model.AuthRegistrationRequest
import com.artvenn.model.AuthSession
import com.artvenn.model.AuthUnlinkRequest
import com.artvenn.model.AuthVerifyRequest
import com.artvenn.model.AuthVerifyResult
import com.artvenn.model.AuthorPeoplePage
import com.artvenn.model.AuthorProfile
import com.artvenn.model.AvatarUpdate
import com.artvenn.model.AvatarUpdateResult
import com.artvenn.model.BackgroundUpdate
import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogPage
import com.artvenn.model.CatalogSearchPage
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentCollectionPage
import com.artvenn.model.ContentRelationUpdate
import com.artvenn.model.ContentState
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.DiscoverInterestOptions
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.DiscoverQueueRequest
import com.artvenn.model.DiscoveryPage
import com.artvenn.model.GuestFavoriteMerge
import com.artvenn.model.HealthResponse
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.PrivacyUpdate
import com.artvenn.model.ProductAccess
import com.artvenn.model.ProfileUpdate
import com.artvenn.model.PublicApiDtoCodec
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.PublicUserProfile
import com.artvenn.model.RelationshipUpdate
import com.artvenn.model.RequestIdentity
import com.artvenn.model.SessionCredential
import com.artvenn.model.SessionSecurity
import com.artvenn.model.UploadedMedia
import com.artvenn.model.isPublicUserId
import com.artvenn.model.UserWork
import com.artvenn.model.WorkPage
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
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

/** A Public API request failed. Messages carry no payload, URL, query, header or credential. */
public sealed class PublicApiException(message: String) : Exception(message)

/**
 * The Backend answered with a non-success status. [error] is null when the body
 * is not the published error envelope. Only the status, the error code and the
 * reason are exposed, never the body.
 */
public class PublicApiFailure(
    public val status: Int,
    public val error: ApiError?,
) : PublicApiException("Public API returned ${error?.code ?: "an unreadable error"} ($status)") {
    /** The envelope's `error.code`, or null without an envelope. */
    public val code: ApiErrorCode? get() = error?.code

    /** The envelope's `error.message`: the machine reason of an auth refusal (for example `AUTH_UNAUTHENTICATED`). */
    public val reason: String? get() = error?.message
}

/**
 * The request did not reach the Backend or no answer arrived. [timedOut] is
 * true when the request may have reached the Backend but no answer came in
 * time (the request or socket timeout), and false for a connection failure.
 * The sign-in layer shows different copy for the two (ruling 9).
 */
public class PublicApiUnreachable(public val timedOut: Boolean = false) : PublicApiException("Public API unreachable")

/**
 * The client for the published Backend Public API. JSON requests go through
 * [PublicApiOperation] only. It never retries automatically, because retries are
 * the reader's action, as on the Web, and it logs nothing.
 *
 * A session credential is a per-request parameter. It is sent as
 * `Authorization: Bearer` only on operations that declare session security
 * ([SessionSecurity]), never on `verifySignInChallenge`, and never in a URL. The
 * optional `x-author-account` assertion is a per-request parameter on the
 * operations that declare it.
 */
public class PublicApiClient private constructor(
    baseUrl: String,
    private val client: HttpClient,
    private val ownsClient: Boolean,
) : AutoCloseable {
    /** Use a client the caller owns, for example one on the app's shared connection pool. */
    public constructor(baseUrl: String, client: HttpClient) : this(baseUrl, client, ownsClient = false)

    /** Create and own a client on [engine]. */
    public constructor(
        baseUrl: String,
        engine: HttpClientEngineFactory<*>,
    ) : this(baseUrl, HttpClient(engine) { configureForPublicApi() }, ownsClient = true)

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

    /** A card. [credential] personalizes it when the reader is signed in. */
    public suspend fun contentCard(type: ContentTargetType, id: String, credential: SessionCredential? = null): ContentCard {
        require(type != ContentTargetType.UNKNOWN && id.isNotEmpty())
        return PublicApiDtoCodec.decodeContentCard(
            call(
                PublicApiOperation.READ_CONTENT_CARD,
                path = mapOf("type" to type.pathValue, "id" to id),
                credential = credential,
            ),
        )
    }

    /** The scoped Discover read. The inscription filter stays hidden, so no filters are sent. */
    public suspend fun discover(
        kind: CatalogKind,
        pageSize: Int,
        sequence: String?,
        after: Long,
        credential: SessionCredential? = null,
    ): DiscoveryPage {
        require(pageSize in 1..50 && after in 0..MAX_SAFE_INTEGER)
        return PublicApiDtoCodec.decodeDiscovery(
            call(
                PublicApiOperation.DISCOVER_CONTENT,
                query = mapOf("kind" to kind.queryValue, "pageSize" to pageSize, "sequence" to sequence, "after" to after),
                credential = credential,
            ),
        )
    }

    public suspend fun interestOptions(credential: SessionCredential? = null): DiscoverInterestOptions =
        PublicApiDtoCodec.decodeInterestOptions(
            call(PublicApiOperation.GET_DISCOVER_INTEREST_OPTIONS, credential = credential),
        )

    /** The resume token travels only in the request body. A signed-in queue carries [credential] (B20). */
    public suspend fun serveDiscoverQueue(
        request: DiscoverQueueRequest,
        credential: SessionCredential? = null,
    ): DiscoverQueuePage {
        require(request.pageSize in 1..24 && request.passed.size <= 200 && request.after in 0..MAX_SAFE_INTEGER)
        return PublicApiDtoCodec.decodeDiscoverQueue(
            call(
                PublicApiOperation.SERVE_DISCOVER_QUEUE,
                body = PublicApiDtoCodec.encodeDiscoverQueueRequest(request),
                credential = credential,
            ),
        )
    }

    /** An author's profile. [authorId] must match the Web's author identifier. */
    public suspend fun author(authorId: String, credential: SessionCredential? = null): AuthorProfile {
        requireAuthorId(authorId)
        return PublicApiDtoCodec.decodeAuthor(
            call(PublicApiOperation.READ_AUTHOR, path = mapOf("authorId" to authorId), credential = credential),
        )
    }

    /** One page of an author's works, 12 per page as on the Web. */
    public suspend fun authorWorks(authorId: String, page: Long, credential: SessionCredential? = null): WorkPage {
        requireAuthorId(authorId)
        require(page in 1..MAX_LIST_PAGE)
        return PublicApiDtoCodec.decodeAuthorWorks(
            call(
                PublicApiOperation.READ_AUTHOR_WORKS,
                path = mapOf("authorId" to authorId),
                query = mapOf("page" to page, "pageSize" to CONTENT_PAGE_SIZE),
                credential = credential,
            ),
        )
    }

    /** One page of an author's favorites, unfiltered as the profile asks (`search=` and `kind=all`). A private list answers 404. */
    public suspend fun authorFavorites(
        authorId: String,
        page: Long,
        credential: SessionCredential? = null,
    ): ContentCollectionPage = contentCollection(PublicApiOperation.READ_AUTHOR_FAVORITES, authorId, page, credential)

    /** One page of an author's likes, unfiltered as the profile asks. A private list answers 404. */
    public suspend fun authorLikes(
        authorId: String,
        page: Long,
        credential: SessionCredential? = null,
    ): ContentCollectionPage = contentCollection(PublicApiOperation.READ_AUTHOR_LIKES, authorId, page, credential)

    /** One page of an author's followers, 20 per page. A private list answers 404. */
    public suspend fun followers(authorId: String, page: Long, credential: SessionCredential? = null): AuthorPeoplePage =
        people(PublicApiOperation.READ_FOLLOWERS, authorId, page, credential)

    /** One page of the authors an author follows, 20 per page. A private list answers 404. */
    public suspend fun following(authorId: String, page: Long, credential: SessionCredential? = null): AuthorPeoplePage =
        people(PublicApiOperation.READ_FOLLOWING, authorId, page, credential)

    /** A published work. [workId] must match the Web's work identifier. */
    public suspend fun work(workId: String, credential: SessionCredential? = null): UserWork {
        require(WORK_ID.matches(workId))
        return PublicApiDtoCodec.decodeWork(
            call(PublicApiOperation.READ_EXISTING_WORK, path = mapOf("workId" to workId), credential = credential),
        )
    }

    /** The content state: the counts for a guest, and the reader's own like and favorite with [credential]. */
    public suspend fun contentState(
        type: ContentTargetType,
        id: String,
        credential: SessionCredential? = null,
    ): ContentState {
        when (type) {
            ContentTargetType.CATALOG -> require(id.length in 1..128 && id.none(Char::isWhitespace))
            ContentTargetType.WORK -> require(WORK_ID.matches(id))
            ContentTargetType.UNKNOWN -> throw IllegalArgumentException("Unknown content type")
        }
        return PublicApiDtoCodec.decodeContentState(
            call(
                PublicApiOperation.READ_OWN_CONTENT_STATE,
                path = mapOf("type" to type.pathValue, "id" to id),
                credential = credential,
            ),
        )
    }

    /** The product access answer. It takes no query; with [credential] it is this account's standing. */
    public suspend fun productAccess(credential: SessionCredential? = null): ProductAccess =
        PublicApiDtoCodec.decodeProductAccess(call(PublicApiOperation.GET_PRODUCT_ACCESS, credential = credential))

    // A2b: native sessions and auth (#468). Auth refusals carry their reason in
    // `error.message` ([PublicApiFailure.reason]).

    /** The auth capabilities. An unfamiliar profile reads as UNKNOWN, which the sign-in layer treats as an error. */
    public suspend fun authCapabilities(): AuthCapabilities =
        PublicApiDtoCodec.decodeAuthCapabilities(call(PublicApiOperation.GET_AUTH_CAPABILITIES))

    /**
     * Send or resend a code. Reauthentication, link and replace carry the
     * current [credential]; sign-in, registration and reset never do (ruling 25).
     */
    public suspend fun createSignInChallenge(
        request: AuthChallengeRequest,
        credential: SessionCredential?,
    ): AuthChallengeAccepted {
        require((credential != null) == request.purpose.needsSession)
        return PublicApiDtoCodec.decodeChallengeAccepted(
            call(
                PublicApiOperation.CREATE_SIGN_IN_CHALLENGE,
                body = PublicApiDtoCodec.encodeChallengeRequest(request),
                credential = credential,
            ),
        )
    }

    /** Check a code. It declares no security, so no credential is ever sent. */
    public suspend fun verifySignInChallenge(request: AuthVerifyRequest): AuthVerifyResult =
        PublicApiDtoCodec.decodeVerifyResult(
            call(PublicApiOperation.VERIFY_SIGN_IN_CHALLENGE, body = PublicApiDtoCodec.encodeVerifyRequest(request)),
        )

    /** Password sign-in. The answer is the new session. */
    public suspend fun passwordSignIn(request: AuthPasswordLoginRequest): AuthSession =
        PublicApiDtoCodec.decodeSessionResult(
            call(PublicApiOperation.PASSWORD_SIGN_IN, body = PublicApiDtoCodec.encodePasswordLoginRequest(request)),
        ).session

    /** Create the account (201 registered). The answer is the new session. */
    public suspend fun registerPublicAccount(request: AuthRegistrationRequest): AuthSession =
        PublicApiDtoCodec.decodeSessionResult(
            call(PublicApiOperation.REGISTER_PUBLIC_ACCOUNT, body = PublicApiDtoCodec.encodeRegistrationRequest(request)),
        ).session

    /** Save a new password. Any answer but `reset: true` is an invalid payload. */
    public suspend fun resetPublicAccountPassword(request: AuthPasswordResetRequest) {
        PublicApiDtoCodec.decodePasswordResetResult(
            call(
                PublicApiOperation.RESET_PUBLIC_ACCOUNT_PASSWORD,
                body = PublicApiDtoCodec.encodePasswordResetRequest(request),
            ),
        )
    }

    /** Finish a link or a replacement. The answer reissues the session (ruling 25). */
    public suspend fun completeAuthFactor(
        request: AuthFactorCompleteRequest,
        credential: SessionCredential,
    ): AuthFactorUpdated = PublicApiDtoCodec.decodeFactorUpdated(
        call(
            PublicApiOperation.COMPLETE_AUTH_FACTOR,
            body = PublicApiDtoCodec.encodeFactorCompleteRequest(request),
            credential = credential,
        ),
    )

    /** Unlink a factor. The answer reissues the session (ruling 25). */
    public suspend fun unlinkAuthFactor(request: AuthUnlinkRequest, credential: SessionCredential): AuthFactorUpdated =
        PublicApiDtoCodec.decodeFactorUpdated(
            call(
                PublicApiOperation.UNLINK_AUTH_FACTOR,
                body = PublicApiDtoCodec.encodeUnlinkRequest(request),
                credential = credential,
            ),
        )

    /** The signed-in account's own factors and capabilities. */
    public suspend fun authAccountSecurity(credential: SessionCredential): AuthAccountSecurity =
        PublicApiDtoCodec.decodeAccountSecurity(call(PublicApiOperation.GET_AUTH_ACCOUNT_SECURITY, credential = credential))

    /**
     * End the presented session (204). The request has no body. [authorAccount]
     * is the credential's own account; it is null only for the single retry
     * after `AUTH_ACCOUNT_SUSPENDED` (ruling 7).
     */
    public suspend fun signOutPublicSession(credential: SessionCredential, authorAccount: String?) {
        call(PublicApiOperation.SIGN_OUT_PUBLIC_SESSION, credential = credential, authorAccount = authorAccount)
    }

    /** The identity check: the account [credential] belongs to (ruling 2). */
    public suspend fun currentUser(credential: SessionCredential): PublicUserProfile =
        PublicApiDtoCodec.decodeCurrentUser(call(PublicApiOperation.GET_CURRENT_USER, credential = credential))

    // A2b: community commands. Each is one attempt; the caller passes a fresh
    // request identity per tap (ruling 8) and the confirmed account as
    // [authorAccount].

    public suspend fun setContentLike(request: ContentRelationUpdate, credential: SessionCredential, authorAccount: String) {
        command(PublicApiOperation.SET_CONTENT_LIKE, PublicApiDtoCodec.encodeContentRelationUpdate(request), credential, authorAccount)
    }

    public suspend fun setContentFavorite(request: ContentRelationUpdate, credential: SessionCredential, authorAccount: String) {
        command(PublicApiOperation.SET_CONTENT_FAVORITE, PublicApiDtoCodec.encodeContentRelationUpdate(request), credential, authorAccount)
    }

    public suspend fun setFollowing(request: RelationshipUpdate, credential: SessionCredential, authorAccount: String) {
        command(PublicApiOperation.SET_FOLLOWING, PublicApiDtoCodec.encodeRelationshipUpdate(request), credential, authorAccount)
    }

    public suspend fun setBlocking(request: RelationshipUpdate, credential: SessionCredential, authorAccount: String) {
        command(PublicApiOperation.SET_BLOCKING, PublicApiDtoCodec.encodeRelationshipUpdate(request), credential, authorAccount)
    }

    /** Merge one reserved batch of device favorites. The answer lists the acknowledged items. */
    public suspend fun mergeGuestFavorites(
        request: GuestFavoriteMerge,
        credential: SessionCredential,
        authorAccount: String,
    ): List<ContentTarget> = PublicApiDtoCodec.decodeGuestFavoriteMerge(
        call(
            PublicApiOperation.MERGE_GUEST_FAVORITES,
            body = PublicApiDtoCodec.encodeGuestFavoriteMerge(request),
            credential = credential,
            authorAccount = authorAccount,
        ),
    ).acknowledged

    public suspend fun updateOwnPrivacy(request: PrivacyUpdate, credential: SessionCredential, authorAccount: String) {
        command(PublicApiOperation.UPDATE_OWN_PRIVACY, PublicApiDtoCodec.encodePrivacyUpdate(request), credential, authorAccount)
    }

    public suspend fun updateOwnProfile(request: ProfileUpdate, credential: SessionCredential, authorAccount: String) {
        command(PublicApiOperation.UPDATE_OWN_PROFILE, PublicApiDtoCodec.encodeProfileUpdate(request), credential, authorAccount)
    }

    public suspend fun changeOwnAvatar(
        request: AvatarUpdate,
        credential: SessionCredential,
        authorAccount: String,
    ): AvatarUpdateResult = PublicApiDtoCodec.decodeAvatarUpdate(
        call(
            PublicApiOperation.CHANGE_OWN_AVATAR,
            body = PublicApiDtoCodec.encodeAvatarUpdate(request),
            credential = credential,
            authorAccount = authorAccount,
        ),
    )

    /** Bind a background, or remove it with a null media id. */
    public suspend fun changeOwnBackground(request: BackgroundUpdate, credential: SessionCredential, authorAccount: String) {
        command(PublicApiOperation.CHANGE_OWN_BACKGROUND, PublicApiDtoCodec.encodeBackgroundUpdate(request), credential, authorAccount)
    }

    /**
     * Upload an exported PNG (201). [requestId] is the stable upload identity
     * (`x-request-id`): a replay with the same bytes is safe, other bytes conflict.
     */
    public suspend fun uploadOwnedMedia(
        png: ByteArray,
        requestId: String,
        credential: SessionCredential,
        authorAccount: String,
    ): UploadedMedia {
        require(png.size in 1..UploadedMedia.MAX_PNG_BYTES)
        require(RequestIdentity.isValid(requestId))
        return PublicApiDtoCodec.decodeUploadedMedia(
            call(
                PublicApiOperation.UPLOAD_OWNED_MEDIA,
                upload = png,
                requestId = requestId,
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
    }

    /** One page of the reader's own blocked accounts, 20 per page as on the Web. */
    public suspend fun ownBlocks(
        page: Long,
        credential: SessionCredential,
        authorAccount: String? = null,
    ): AuthorPeoplePage {
        require(page in 1..MAX_LIST_PAGE)
        return PublicApiDtoCodec.decodeAuthorPeople(
            call(
                PublicApiOperation.READ_OWN_BLOCKS,
                query = mapOf("page" to page, "pageSize" to PEOPLE_PAGE_SIZE),
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
    }

    private suspend fun command(
        operation: PublicApiOperation,
        body: String,
        credential: SessionCredential,
        authorAccount: String,
    ) {
        PublicApiDtoCodec.decodeSaved(call(operation, body = body, credential = credential, authorAccount = authorAccount))
    }

    private suspend fun contentCollection(
        operation: PublicApiOperation,
        authorId: String,
        page: Long,
        credential: SessionCredential?,
    ): ContentCollectionPage {
        requireAuthorId(authorId)
        require(page in 1..MAX_LIST_PAGE)
        return PublicApiDtoCodec.decodeContentCollection(
            call(
                operation,
                path = mapOf("authorId" to authorId),
                query = mapOf("page" to page, "pageSize" to CONTENT_PAGE_SIZE, "search" to "", "kind" to "all"),
                credential = credential,
            ),
        )
    }

    private suspend fun people(
        operation: PublicApiOperation,
        authorId: String,
        page: Long,
        credential: SessionCredential?,
    ): AuthorPeoplePage {
        requireAuthorId(authorId)
        require(page in 1..MAX_LIST_PAGE)
        return PublicApiDtoCodec.decodeAuthorPeople(
            call(
                operation,
                path = mapOf("authorId" to authorId),
                query = mapOf("page" to page, "pageSize" to PEOPLE_PAGE_SIZE),
                credential = credential,
            ),
        )
    }

    private fun requireAuthorId(authorId: String) = require(AUTHOR_ID.matches(authorId))

    /**
     * One request. [credential] is sent only where [operation] declares session
     * security, and [authorAccount] only where it declares the assertion. A JSON
     * [body] or a PNG [upload] (with its [requestId]) is the whole payload; a
     * request with neither sends no body. The answer must carry the operation's
     * success status.
     */
    private suspend fun call(
        operation: PublicApiOperation,
        path: Map<String, String> = emptyMap(),
        query: Map<String, Any?> = emptyMap(),
        body: String? = null,
        upload: ByteArray? = null,
        requestId: String? = null,
        credential: SessionCredential? = null,
        authorAccount: String? = null,
    ): String {
        check(!operation.isImageRead)
        check(body == null || upload == null)
        check((upload != null) == (requestId != null))
        when (operation.security) {
            SessionSecurity.NONE -> check(credential == null)
            SessionSecurity.OPTIONAL -> Unit
            SessionSecurity.REQUIRED -> checkNotNull(credential)
        }
        if (authorAccount != null) {
            check(operation.acceptsAuthorAssertion)
            // The published PublicUserId grammar, which also keeps the header value safe.
            require(isPublicUserId(authorAccount))
        }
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
                credential?.let { bearerAuth(it.value) }
                authorAccount?.let { header(AUTHOR_ASSERTION_HEADER, it) }
                for ((key, value) in query) {
                    if (value != null) parameter(key, value)
                }
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
                if (upload != null) {
                    header(REQUEST_ID_HEADER, requestId)
                    contentType(ContentType.Image.PNG)
                    setBody(upload)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            throw unreachable(failure)
        }
        val text = try {
            response.bodyAsText()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            throw unreachable(failure)
        }
        if (!response.status.isSuccess()) {
            val error = try {
                PublicApiDtoCodec.decodeError(text).error
            } catch (_: InvalidPublicApiPayload) {
                null
            }
            throw PublicApiFailure(response.status.value, error)
        }
        if (response.status.value != operation.successStatus) throw InvalidPublicApiPayload()
        return text
    }

    /** A connection failure, or a timeout after the request may have reached the Backend (ruling 9). */
    private fun unreachable(failure: Exception): PublicApiUnreachable = PublicApiUnreachable(
        timedOut = failure !is ConnectTimeoutException &&
            (failure is HttpRequestTimeoutException || failure is java.net.SocketTimeoutException),
    )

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
        const val AUTHOR_ASSERTION_HEADER = "x-author-account"
        const val REQUEST_ID_HEADER = "x-request-id"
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
