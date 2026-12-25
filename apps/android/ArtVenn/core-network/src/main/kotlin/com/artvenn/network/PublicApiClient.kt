package com.artvenn.network

import com.artvenn.model.ApiError
import com.artvenn.model.ApiErrorCode
import com.artvenn.model.AppealCredential
import com.artvenn.model.AppealSessionGrant
import com.artvenn.model.ArticleCandidateCommand
import com.artvenn.model.ArticleDraft
import com.artvenn.model.ArticleDraftDeletionResult
import com.artvenn.model.ArticleDraftPage
import com.artvenn.model.ArticleOwnMediaPage
import com.artvenn.model.ArticlePreview
import com.artvenn.model.ArticlePublicationResult
import com.artvenn.model.ArticleValidationResult
import com.artvenn.model.CreateArticleDraftCommand
import com.artvenn.model.DeleteArticleDraftCommand
import com.artvenn.model.UpdateArticleDraftCommand
import com.artvenn.model.ArticleCollectionPage
import com.artvenn.model.ArticlePage
import com.artvenn.model.ArticlePresentation
import com.artvenn.model.AuthAccountDeletionRequest
import com.artvenn.model.AuthAccountDeletionResult
import com.artvenn.model.AuthAccountSecurity
import com.artvenn.model.AuthCapabilities
import com.artvenn.model.AuthChallengeAccepted
import com.artvenn.model.AuthChallengePurpose
import com.artvenn.model.AuthChallengeRequest
import com.artvenn.model.AuthChannel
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
import com.artvenn.model.AuthorBadge
import com.artvenn.model.AuthorWorkCardPage
import com.artvenn.model.badge
import com.artvenn.model.AvatarUpdate
import com.artvenn.model.AvatarUpdateResult
import com.artvenn.model.BackgroundUpdate
import com.artvenn.model.CatalogComment
import com.artvenn.model.CatalogCommentPage
import com.artvenn.model.CatalogCommentReply
import com.artvenn.model.CatalogCommentReplyPage
import com.artvenn.model.CatalogCommentSubmission
import com.artvenn.model.CatalogDetail
import com.artvenn.model.CatalogFilterOptions
import com.artvenn.model.CatalogFilters
import com.artvenn.model.CatalogKind
import com.artvenn.model.CatalogPage
import com.artvenn.model.CatalogSearchPage
import com.artvenn.model.CatalogZoomBlocks
import com.artvenn.model.CommentLikeUpdate
import com.artvenn.model.CommunityAppealSession
import com.artvenn.model.CommunityReport
import com.artvenn.model.CommunityReportKind
import com.artvenn.model.CommunityReportAppealRequest
import com.artvenn.model.CommunityReportEvidence
import com.artvenn.model.CommunityReportEvidenceMimeType
import com.artvenn.model.CommunityReportEvidenceUploadRequest
import com.artvenn.model.CommunityReportMaterialRequest
import com.artvenn.model.CommunityReportPage
import com.artvenn.model.CommunityReportingDecision
import com.artvenn.model.CommunityReportingDecisionPage
import com.artvenn.model.CommunityReportingInbox
import com.artvenn.model.ContentCard
import com.artvenn.model.ContentCollectionPage
import com.artvenn.model.ContentRelationUpdate
import com.artvenn.model.ContentState
import com.artvenn.model.ContentTarget
import com.artvenn.model.ContentTargetType
import com.artvenn.model.ContentTimelineEntry
import com.artvenn.model.CreateCommunityReportRequest
import com.artvenn.model.DirectConversation
import com.artvenn.model.DirectConversationActionCommand
import com.artvenn.model.DirectConversationLookup
import com.artvenn.model.DirectConversationPage
import com.artvenn.model.DirectMessage
import com.artvenn.model.DirectMessagePage
import com.artvenn.model.DirectMessageReadCommand
import com.artvenn.model.DirectMessageUnread
import com.artvenn.model.DiscoverInterestOptions
import com.artvenn.model.DiscoverQueuePage
import com.artvenn.model.DiscoverQueueRequest
import com.artvenn.model.DiscoveryPage
import com.artvenn.model.DiscussionCreateRequest
import com.artvenn.model.DiscussionImageIdentity
import com.artvenn.model.DiscussionImageVariant
import com.artvenn.model.DiscussionLocation
import com.artvenn.model.DiscussionPage
import com.artvenn.model.DiscussionReplyPage
import com.artvenn.model.DiscussionReplyRequest
import com.artvenn.model.DiscussionSubmitResult
import com.artvenn.model.DiscussionTarget
import com.artvenn.model.FeedbackReceipt
import com.artvenn.model.GuestFavoriteMerge
import com.artvenn.model.HealthResponse
import com.artvenn.model.InvalidPublicApiPayload
import com.artvenn.model.MAX_REPORT_EVIDENCE_BYTES
import com.artvenn.model.MentionLookupPage
import com.artvenn.model.NotificationCursor
import com.artvenn.model.NotificationFilter
import com.artvenn.model.NotificationObservation
import com.artvenn.model.NotificationPage
import com.artvenn.model.NotificationReadCommand
import com.artvenn.model.OwnCommentPage
import com.artvenn.model.PrivacyUpdate
import com.artvenn.model.ProductAccess
import com.artvenn.model.ProfileUpdate
import com.artvenn.model.ProposeThreadCommand
import com.artvenn.model.PublicApiDtoCodec
import com.artvenn.model.PublishedMotionSource
import com.artvenn.model.PublicApiOperation
import com.artvenn.model.OpenWorkEditDraft
import com.artvenn.model.ResolvePublishingConflict
import com.artvenn.model.RestorePublishingSnapshot
import com.artvenn.model.SetWorkTimelineEntry
import com.artvenn.model.SetWorkVisibility
import com.artvenn.model.EditablePublishedWork
import com.artvenn.model.PublishingOpenedEditDraft
import com.artvenn.model.PublishingSnapshotPage
import com.artvenn.model.WorkTimelineEntryUpdate
import com.artvenn.model.WorkVisibilityUpdate
import com.artvenn.model.PublicUserProfile
import com.artvenn.model.PublishedArticleCollectionDetail
import com.artvenn.model.PublishedArticleDetail
import com.artvenn.model.RelationshipUpdate
import com.artvenn.model.ReportingReadResult
import com.artvenn.model.RequestIdentity
import com.artvenn.model.SendDirectMessageCommand
import com.artvenn.model.SessionCredential
import com.artvenn.model.SessionSecurity
import com.artvenn.model.SubmitFeedbackRequest
import com.artvenn.model.ThreadPage
import com.artvenn.model.ThreadReadResult
import com.artvenn.model.ThreadSummary
import com.artvenn.model.Timeline
import com.artvenn.model.TimelineManifest
import com.artvenn.model.TimelinePartRef
import com.artvenn.model.TimelinePostCounts
import com.artvenn.model.UploadedMedia
import com.artvenn.model.UserWork
import com.artvenn.model.WorkPage
import com.artvenn.model.isDirectConversationId
import com.artvenn.model.isPrivateReportEvidenceId
import com.artvenn.model.isPublicUserId
import com.artvenn.model.isPublishedArticleId
import com.artvenn.model.isPublishedCollectionId
import com.artvenn.model.isReportCaseId
import com.artvenn.model.isReportingDecisionId
import com.artvenn.model.isReportingMessageId
import com.artvenn.model.isThreadId
import com.artvenn.model.isTimelineEntryId
import com.artvenn.model.normalizeMentionLookupQuery
import com.artvenn.model.CreatePublishingSession
import com.artvenn.model.DeletePublishingDraft
import com.artvenn.model.DiscardPublishingSession
import com.artvenn.model.NewPublishingDraft
import com.artvenn.model.PublishingDraft
import com.artvenn.model.PublishingDraftDeletion
import com.artvenn.model.PublishingDraftPage
import com.artvenn.model.PublishingDraftSaveResult
import com.artvenn.model.PublishingLimits
import com.artvenn.model.PublishingReadiness
import com.artvenn.model.PublishingReadinessCommand
import com.artvenn.model.PublishingSession
import com.artvenn.model.PublishingSubmissionCommand
import com.artvenn.model.PublishingSubmissionResult
import com.artvenn.model.SavePublishingDraft
import com.artvenn.model.WorkSubmissionReceipt
import com.artvenn.model.isPublishingDraftId
import com.artvenn.model.isPublishingSessionId
import com.artvenn.model.PublishingComponentRole
import com.artvenn.model.PublishingMediaItem
import com.artvenn.model.PublishingMediaProgress
import com.artvenn.model.PublishingUploadReceipt
import com.artvenn.model.CompletePublishingDirectUpload
import com.artvenn.model.PublishingDirectCapabilities
import com.artvenn.model.PublishingDirectStatus
import com.artvenn.model.PublishingSignedPart
import com.artvenn.model.RegisterOriginalImage
import com.artvenn.model.RegisterOriginalAppleLivePhoto
import com.artvenn.model.RegisterOriginalMotionPhoto
import com.artvenn.model.RegisterStandardImage
import com.artvenn.model.RegisterStandardLivePhoto
import com.artvenn.model.SignPublishingDirectPart
import com.artvenn.model.StartPublishingDirectUpload
import com.artvenn.model.ResetPublishingComponent
import com.artvenn.model.isPublishingMediaComponentId
import com.artvenn.model.isPublishingMediaItemId
import com.artvenn.model.MediaSources
import kotlinx.serialization.json.Json
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.accept
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import io.ktor.http.encodedPath
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.charsets.TooLongLineException
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readBuffer
import java.io.InputStream
import java.io.OutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.io.readByteArray

private val NOTIFICATION_EVENT_STREAM = ContentType("text", "event-stream")

private val DISCUSSION_WEBP = ContentType("image", "webp")
private val DISCUSSION_BYTE_RANGE = Regex("""^bytes=(?:[0-9]{1,19}-[0-9]{0,19}|-[0-9]{1,19})$""")
private val DISCUSSION_CONTENT_RANGE = Regex("""^bytes ([0-9]{1,19})-([0-9]{1,19})/([0-9]{1,19}|\*)$""")

/** The validated range and byte length of an authorized WebP response. */
public data class DiscussionImageResponse(public val contentLength: Long?, public val contentRange: String?)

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
    private val notificationStreamClient: (() -> HttpClient)? = null,
    private val publishingTransferClient: (() -> HttpClient)? = null,
) : AutoCloseable {
    /** Use a client the caller owns, for example one on the app's shared connection pool. */
    public constructor(baseUrl: String, client: HttpClient) : this(baseUrl, client, ownsClient = false)

    /**
     * Use an additional lazy, Backend-only Public API client for event streams
     * when the ordinary client's engine has an overall call timeout. Both
     * clients are owned by the caller and use configureForPublicApi.
     */
    public constructor(
        baseUrl: String,
        client: HttpClient,
        notificationStreamClient: () -> HttpClient,
        publishingTransferClient: (() -> HttpClient)? = null,
    ) : this(
        baseUrl, client, ownsClient = false, notificationStreamClient = notificationStreamClient,
        publishingTransferClient = publishingTransferClient,
    )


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

    public suspend fun filterOptions(kind: CatalogKind, credential: SessionCredential? = null): CatalogFilterOptions =
        PublicApiDtoCodec.decodeCatalogFilterOptions(
            call(PublicApiOperation.READ_FILTER_OPTIONS, query = mapOf("kind" to kind.queryValue), credential = credential),
        )

    /** Filtered pages repeat the original criteria alongside the sequence and cursor. */
    public suspend fun discover(
        kind: CatalogKind,
        pageSize: Int,
        sequence: String?,
        after: Long,
        credential: SessionCredential? = null,
        filters: CatalogFilters? = null,
        search: String = "",
    ): DiscoveryPage {
        require(pageSize in 1..50 && after in 0..MAX_SAFE_INTEGER)
        require(kind == CatalogKind.INSCRIPTION || filters?.originalRegion.isNullOrEmpty())
        require(search.length <= 200 && search == search.trim() && '\u0000' !in search)
        return PublicApiDtoCodec.decodeDiscovery(
            call(
                PublicApiOperation.DISCOVER_CONTENT,
                query = mapOf(
                    "kind" to kind.queryValue,
                    "pageSize" to pageSize,
                    "sequence" to sequence,
                    "after" to after,
                    "filters" to filters?.let(PublicApiDtoCodec::encodeCatalogFilters),
                    "search" to search.takeIf { it.isNotEmpty() },
                ),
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

    // Servers predating these two views reject unknown query parameters. Only
    // that explicit refusal can enable legacy reads for this client instance.
    @Volatile private var legacyProfileViews = false

    private suspend fun <T> profileView(read: suspend () -> T): T? {
        if (legacyProfileViews) return null
        return try {
            read()
        } catch (error: PublicApiFailure) {
            if (error.status != 422 || error.code != ApiErrorCode.INVALID_INPUT) throw error
            legacyProfileViews = true
            null
        }
    }

    public suspend fun authorBadge(authorId: String, credential: SessionCredential? = null): AuthorBadge {
        requireAuthorId(authorId)
        return profileView {
            PublicApiDtoCodec.decodeAuthorBadge(
                call(PublicApiOperation.READ_AUTHOR, path = mapOf("authorId" to authorId),
                    query = mapOf("view" to "badge"), credential = credential),
            )
        } ?: author(authorId, credential).badge()
    }

    /** Null only for servers that rejected the opt-in representation. */
    public suspend fun workCardPage(
        authorId: String, page: Long, credential: SessionCredential? = null,
    ): AuthorWorkCardPage? {
        requireAuthorId(authorId)
        require(page in 1..MAX_LIST_PAGE)
        return profileView {
            PublicApiDtoCodec.decodeAuthorWorkCards(
                call(
                    PublicApiOperation.READ_AUTHOR_WORKS,
                    path = mapOf("authorId" to authorId),
                    query = mapOf("page" to page, "pageSize" to CONTENT_PAGE_SIZE, "view" to "cards"),
                    credential = credential,
                ),
            )
        }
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

    /**
     * Discussion roots. A null [pinnedRootIds] lets the Backend select the current hot roots.
     * An empty list explicitly pins none. Reuse the same roots when paging or locating a comment.
     */
    public suspend fun readDiscussion(
        target: DiscussionTarget,
        page: Long? = null,
        pageSize: Int? = null,
        pinnedRootIds: List<String>? = null,
        canonicalImages: Boolean = false,
        credential: SessionCredential? = null,
    ): DiscussionPage = PublicApiDtoCodec.decodeDiscussionPage(
        call(
            PublicApiOperation.READ_DISCUSSION,
            path = target.discussionPath(),
            query = discussionPageQuery(page, pageSize, pinnedRootIds),
            credential = credential,
            canonicalDiscussionImages = canonicalImages,
        ),
    )

    public suspend fun readDiscussionReplies(
        target: DiscussionTarget,
        rootId: String,
        page: Long? = null,
        pageSize: Int? = null,
        canonicalImages: Boolean = false,
        credential: SessionCredential? = null,
    ): DiscussionReplyPage = PublicApiDtoCodec.decodeDiscussionReplyPage(
        call(
            PublicApiOperation.READ_DISCUSSION_REPLIES,
            path = target.discussionPath() + ("rootId" to checkedCommentId(rootId)),
            query = discussionPageQuery(page, pageSize, maxPage = MAX_LIST_PAGE),
            credential = credential,
            canonicalDiscussionImages = canonicalImages,
        ),
    )

    public suspend fun locateOwnDiscussion(
        target: DiscussionTarget,
        commentId: String,
        credential: SessionCredential,
        authorAccount: String,
        page: Long? = null,
        pageSize: Int? = null,
        pinnedRootIds: List<String>? = null,
    ): DiscussionLocation = PublicApiDtoCodec.decodeDiscussionLocation(
        call(
            PublicApiOperation.LOCATE_OWN_DISCUSSION,
            path = target.discussionPath() + ("commentId" to checkedCommentId(commentId)),
            query = discussionPageQuery(page, pageSize, pinnedRootIds),
            credential = credential,
            authorAccount = authorAccount,
        ),
    )

    public suspend fun submitDiscussion(
        target: DiscussionTarget,
        request: DiscussionCreateRequest,
        credential: SessionCredential,
        authorAccount: String,
        canonicalImages: Boolean = false,
    ): DiscussionSubmitResult = PublicApiDtoCodec.decodeDiscussionSubmitResult(
        call(
            PublicApiOperation.SUBMIT_DISCUSSION,
            path = target.discussionPath(),
            body = PublicApiDtoCodec.encodeDiscussionCreate(request),
            credential = credential,
            authorAccount = authorAccount,
            canonicalDiscussionImages = canonicalImages,
        ),
    )

    public suspend fun submitDiscussionReply(
        target: DiscussionTarget,
        rootId: String,
        request: DiscussionReplyRequest,
        credential: SessionCredential,
        authorAccount: String,
        canonicalImages: Boolean = false,
    ): DiscussionSubmitResult = PublicApiDtoCodec.decodeDiscussionSubmitResult(
        call(
            PublicApiOperation.SUBMIT_DISCUSSION_REPLY,
            path = target.discussionPath() + ("rootId" to checkedCommentId(rootId)),
            body = PublicApiDtoCodec.encodeDiscussionReply(request),
            credential = credential,
            authorAccount = authorAccount,
            canonicalDiscussionImages = canonicalImages,
        ),
    )

    public suspend fun deleteOwnCommentBranch(
        commentId: String,
        requestId: String,
        credential: SessionCredential,
        authorAccount: String,
    ) {
        PublicApiDtoCodec.decodeDiscussionDeleted(
            call(
                PublicApiOperation.DELETE_OWN_COMMENT_BRANCH,
                path = mapOf("commentId" to checkedCommentId(commentId)),
                body = PublicApiDtoCodec.encodeDiscussionDelete(requestId),
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
    }

    public suspend fun setCommentLike(
        commentId: String,
        request: CommentLikeUpdate,
        credential: SessionCredential,
        authorAccount: String,
    ) {
        PublicApiDtoCodec.decodeSaved(
            call(
                PublicApiOperation.SET_COMMENT_LIKE,
                path = mapOf("commentId" to checkedCommentId(commentId)),
                body = PublicApiDtoCodec.encodeCommentLikeUpdate(request),
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
    }

    public suspend fun lookupMentionPeople(
        query: String,
        credential: SessionCredential,
        authorAccount: String,
    ): MentionLookupPage {
        val normalized = normalizeMentionLookupQuery(query)
        return PublicApiDtoCodec.decodeMentionLookupPage(
            call(
                PublicApiOperation.LOOKUP_MENTION_PEOPLE,
                query = mapOf("q" to normalized),
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
    }

    private fun DiscussionTarget.discussionPath(): Map<String, String> =
        mapOf("type" to requireNotNull(type.wire), "id" to checkedCommentId(id))

    private fun checkedCommentId(id: String): String {
        require(isPublicUserId(id) && id != "." && id != "..")
        return id
    }

    private fun discussionPageQuery(
        page: Long?,
        pageSize: Int?,
        pinnedRootIds: List<String>? = null,
        maxPage: Long = MAX_SAFE_INTEGER,
    ): Map<String, Any?> {
        require(page == null || page in 1..maxPage)
        require(pageSize == null || pageSize in 1..50)
        val pinned = pinnedRootIds?.let { ids ->
            require(ids.size <= 3 && ids.toSet().size == ids.size)
            ids.joinToString(",") { id ->
                require(',' !in id)
                checkedCommentId(id)
            }
        }
        return mapOf("page" to page, "pageSize" to pageSize, "pinned" to pinned)
    }

    /** The Catalog-only compatibility reads. Empty pinned roots are only supported by the modern route. */
    public suspend fun listCatalogComments(
        catalogId: String,
        page: Long? = null,
        pageSize: Int? = null,
        pinnedRootIds: List<String>? = null,
    ): CatalogCommentPage {
        require(pinnedRootIds == null || pinnedRootIds.isNotEmpty())
        return PublicApiDtoCodec.decodeCatalogCommentPage(
            call(
                PublicApiOperation.LIST_CATALOG_COMMENTS,
                path = mapOf("catalogId" to checkedCommentId(catalogId)),
                query = discussionPageQuery(page, pageSize, pinnedRootIds),
            ),
        )
    }

    public suspend fun listCatalogCommentReplies(
        catalogId: String,
        commentId: String,
        page: Long? = null,
        pageSize: Int? = null,
    ): CatalogCommentReplyPage = PublicApiDtoCodec.decodeCatalogCommentReplyPage(
        call(
            PublicApiOperation.LIST_CATALOG_COMMENT_REPLIES,
            path = mapOf("catalogId" to checkedCommentId(catalogId), "commentId" to checkedCommentId(commentId)),
            query = discussionPageQuery(page, pageSize),
        ),
    )

    public suspend fun createCatalogComment(
        catalogId: String,
        request: DiscussionCreateRequest,
        credential: SessionCredential,
    ): CatalogCommentSubmission<CatalogComment> = submitCatalogComment(
        PublicApiOperation.CREATE_CATALOG_COMMENT,
        mapOf("catalogId" to checkedCommentId(catalogId)),
        PublicApiDtoCodec.encodeDiscussionCreate(request),
        credential,
        PublicApiDtoCodec::decodeCatalogComment,
    )

    public suspend fun createCatalogCommentReply(
        catalogId: String,
        commentId: String,
        request: DiscussionReplyRequest,
        credential: SessionCredential,
    ): CatalogCommentSubmission<CatalogCommentReply> = submitCatalogComment(
        PublicApiOperation.CREATE_CATALOG_COMMENT_REPLY,
        mapOf("catalogId" to checkedCommentId(catalogId), "commentId" to checkedCommentId(commentId)),
        PublicApiDtoCodec.encodeDiscussionReply(request),
        credential,
        PublicApiDtoCodec::decodeCatalogCommentReply,
    )

    private suspend fun <T> submitCatalogComment(
        operation: PublicApiOperation,
        path: Map<String, String>,
        body: String,
        credential: SessionCredential,
        decode: (String) -> T,
    ): CatalogCommentSubmission<T> {
        var awaitingApproval = false
        val response = call(operation, path = path, body = body, credential = credential) { status ->
            awaitingApproval = status == 202
        }
        return CatalogCommentSubmission(decode(response), awaitingApproval)
    }

    // Direct messages are private. Every call carries the active account's
    // assertion, including reads, so a switch cannot return another inbox.

    public suspend fun listDirectConversations(
        credential: SessionCredential,
        authorAccount: String,
        cursor: String? = null,
        pageSize: Int = 20,
    ): DirectConversationPage {
        require(cursor == null || cursor.length <= 200)
        require(pageSize in 1..50)
        return PublicApiDtoCodec.decodeDirectConversationPage(
            call(
                PublicApiOperation.LIST_DIRECT_CONVERSATIONS,
                query = mapOf("cursor" to cursor, "pageSize" to pageSize),
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
    }

    public suspend fun readDirectMessageUnread(
        credential: SessionCredential,
        authorAccount: String,
    ): DirectMessageUnread = PublicApiDtoCodec.decodeDirectMessageUnread(
        call(PublicApiOperation.READ_DIRECT_MESSAGE_UNREAD, credential = credential, authorAccount = authorAccount),
    )

    /** Reads the existing pair. An absent pair stays null and is never created by this call. */
    public suspend fun findDirectConversationWith(
        authorId: String,
        credential: SessionCredential,
        authorAccount: String,
    ): DirectConversationLookup {
        require(isPublicUserId(authorId))
        val result = PublicApiDtoCodec.decodeDirectConversationLookup(
            call(
                PublicApiOperation.FIND_DIRECT_CONVERSATION_WITH,
                path = mapOf("authorId" to authorId),
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
        val conversation = result.conversation
        if (conversation != null && conversation.participant.id != authorId) throw InvalidPublicApiPayload()
        return result
    }

    /** The API returns newest first. Forward [before] for older messages or [after] for refresh. */
    public suspend fun readDirectConversation(
        conversationId: String,
        credential: SessionCredential,
        authorAccount: String,
        before: Long? = null,
        after: Long? = null,
        pageSize: Int = 30,
    ): DirectMessagePage {
        require(before == null || before in 1..MAX_SAFE_INTEGER)
        require(after == null || after in 0..MAX_SAFE_INTEGER)
        require(pageSize in 1..50)
        val result = PublicApiDtoCodec.decodeDirectMessagePage(
            call(
                PublicApiOperation.READ_DIRECT_CONVERSATION,
                path = directConversationPath(conversationId),
                query = mapOf("before" to before, "after" to after, "pageSize" to pageSize),
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
        if (result.conversation.id != conversationId) throw InvalidPublicApiPayload()
        return result
    }

    public suspend fun sendDirectMessage(
        request: SendDirectMessageCommand,
        credential: SessionCredential,
        authorAccount: String,
    ): DirectMessage {
        val result = PublicApiDtoCodec.decodeDirectMessage(
            call(
                PublicApiOperation.SEND_DIRECT_MESSAGE,
                body = PublicApiDtoCodec.encodeSendDirectMessage(request),
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
        if (result.senderId != authorAccount ||
            (request.conversationId != null && result.conversationId != request.conversationId)
        ) throw InvalidPublicApiPayload()
        return result
    }

    public suspend fun hideDirectConversation(
        conversationId: String,
        requestId: String,
        credential: SessionCredential,
        authorAccount: String,
    ): DirectConversation = directConversationCommand(
        PublicApiOperation.HIDE_DIRECT_CONVERSATION, conversationId, requestId, credential, authorAccount,
    )

    public suspend fun unhideDirectConversation(
        conversationId: String,
        requestId: String,
        credential: SessionCredential,
        authorAccount: String,
    ): DirectConversation = directConversationCommand(
        PublicApiOperation.UNHIDE_DIRECT_CONVERSATION, conversationId, requestId, credential, authorAccount,
    )

    public suspend fun muteDirectConversation(
        conversationId: String,
        requestId: String,
        credential: SessionCredential,
        authorAccount: String,
    ): DirectConversation = directConversationCommand(
        PublicApiOperation.MUTE_DIRECT_CONVERSATION, conversationId, requestId, credential, authorAccount,
    )

    public suspend fun unmuteDirectConversation(
        conversationId: String,
        requestId: String,
        credential: SessionCredential,
        authorAccount: String,
    ): DirectConversation = directConversationCommand(
        PublicApiOperation.UNMUTE_DIRECT_CONVERSATION, conversationId, requestId, credential, authorAccount,
    )

    public suspend fun readDirectMessagesUpTo(
        conversationId: String,
        request: DirectMessageReadCommand,
        credential: SessionCredential,
        authorAccount: String,
    ): DirectConversation = directConversationCommand(
        PublicApiOperation.READ_DIRECT_MESSAGES_UP_TO,
        conversationId,
        credential,
        authorAccount,
        body = PublicApiDtoCodec.encodeDirectMessageRead(request),
    )

    private suspend fun directConversationCommand(
        operation: PublicApiOperation,
        conversationId: String,
        requestId: String,
        credential: SessionCredential,
        authorAccount: String,
    ): DirectConversation = directConversationCommand(
        operation,
        conversationId,
        credential,
        authorAccount,
        body = PublicApiDtoCodec.encodeDirectConversationAction(DirectConversationActionCommand(requestId)),
    )

    private suspend fun directConversationCommand(
        operation: PublicApiOperation,
        conversationId: String,
        credential: SessionCredential,
        authorAccount: String,
        body: String,
    ): DirectConversation {
        val result = PublicApiDtoCodec.decodeDirectConversation(
            call(
                operation,
                path = directConversationPath(conversationId),
                body = body,
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
        if (result.id != conversationId) throw InvalidPublicApiPayload()
        return result
    }

    private fun directConversationPath(conversationId: String): Map<String, String> {
        require(isDirectConversationId(conversationId))
        return mapOf("conversationId" to conversationId)
    }

    // A3: the published Thread index, detail, associated works and account read observation.

    public suspend fun listThreads(
        page: Long? = null,
        pageSize: Int? = null,
        anchor: String? = null,
        credential: SessionCredential? = null,
    ): ThreadPage {
        require(page == null || page in 1..MAX_SAFE_INTEGER)
        require(pageSize == null || pageSize in 1..50)
        return PublicApiDtoCodec.decodeThreadPage(
            call(
                PublicApiOperation.LIST_THREADS,
                query = mapOf("page" to page, "pageSize" to pageSize, "anchor" to anchor),
                credential = credential,
            ),
        )
    }

    public suspend fun readThread(threadId: String, credential: SessionCredential? = null): ThreadSummary {
        val result = PublicApiDtoCodec.decodeThreadSummary(
            call(PublicApiOperation.READ_THREAD, path = threadPath(threadId), credential = credential),
        )
        if (result.id != threadId) throw InvalidPublicApiPayload()
        return result
    }

    public suspend fun listThreadPosts(
        threadId: String,
        page: Long? = null,
        pageSize: Int? = null,
        credential: SessionCredential? = null,
    ): WorkPage {
        require(page == null || page in 1..MAX_LIST_PAGE)
        require(pageSize == null || pageSize in 1..50)
        return PublicApiDtoCodec.decodeAuthorWorks(
            call(
                PublicApiOperation.LIST_THREAD_POSTS,
                path = threadPath(threadId),
                query = mapOf("page" to page, "pageSize" to pageSize),
                credential = credential,
            ),
        )
    }

    public suspend fun proposeThread(
        request: ProposeThreadCommand,
        credential: SessionCredential,
        authorAccount: String,
    ): ThreadSummary = PublicApiDtoCodec.decodeThreadSummary(
        call(
            PublicApiOperation.PROPOSE_THREAD,
            body = PublicApiDtoCodec.encodeProposeThread(request),
            credential = credential,
            authorAccount = authorAccount,
        ),
    )

    public suspend fun markThreadRead(
        threadId: String,
        credential: SessionCredential,
        authorAccount: String,
    ): ThreadReadResult = PublicApiDtoCodec.decodeThreadReadResult(
        call(
            PublicApiOperation.MARK_THREAD_READ,
            path = threadPath(threadId),
            credential = credential,
            authorAccount = authorAccount,
        ),
    )

    private fun threadPath(threadId: String): Map<String, String> {
        require(isThreadId(threadId))
        return mapOf("threadId" to threadId)
    }

    /** A private inbox page. Reuse the same account and filter with the returned cursor. */
    public suspend fun readNotifications(
        credential: SessionCredential,
        authorAccount: String,
        filter: NotificationFilter = NotificationFilter.ALL,
        limit: Int = 20,
        cursor: NotificationCursor? = null,
    ): NotificationPage {
        require(limit in 1..50)
        return PublicApiDtoCodec.decodeNotificationPage(
            call(
                PublicApiOperation.READ_NOTIFICATIONS,
                query = mapOf("filter" to filter.wire, "limit" to limit, "cursor" to cursor?.value),
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
    }

    /** Mark only the revisions in [observation], from the snapshot actually viewed. */
    public suspend fun markObservedNotificationsRead(
        observation: NotificationObservation,
        credential: SessionCredential,
        authorAccount: String,
    ) {
        PublicApiDtoCodec.decodeNotificationReadResult(
            call(
                PublicApiOperation.MARK_OBSERVED_NOTIFICATIONS_READ,
                body = PublicApiDtoCodec.encodeNotificationRead(NotificationReadCommand(observation)),
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
    }



    public suspend fun submitFeedback(
        request: SubmitFeedbackRequest,
        credential: SessionCredential,
        authorAccount: String,
    ): FeedbackReceipt = PublicApiDtoCodec.decodeFeedbackReceipt(
        call(
            PublicApiOperation.SUBMIT_FEEDBACK,
            body = PublicApiDtoCodec.encodeSubmitFeedback(request),
            credential = credential,
            authorAccount = authorAccount,
        ),
    )

    /** Validate the receipt before the UI clears any of the confirmed account's local state. */
    public suspend fun deleteOwnAccount(
        request: AuthAccountDeletionRequest,
        credential: SessionCredential,
        authorAccount: String,
    ): AuthAccountDeletionResult = PublicApiDtoCodec.decodeAccountDeletion(
        call(
            PublicApiOperation.DELETE_OWN_ACCOUNT,
            body = PublicApiDtoCodec.encodeAccountDeletion(request),
            credential = credential,
            authorAccount = authorAccount,
        ),
    )

    /** Only reports filed by the asserted ordinary account. */
    public suspend fun listOwnReports(
        credential: SessionCredential,
        authorAccount: String,
        page: Long = 1,
        pageSize: Int = 20,
    ): CommunityReportPage = PublicApiDtoCodec.decodeCommunityReportPage(
        call(
            PublicApiOperation.LIST_OWN_REPORTS,
            query = reportingPageQuery(page, pageSize),
            credential = credential,
            authorAccount = authorAccount,
        ),
    ).also {
        if (it.page != page || it.pageSize != pageSize.toLong()) throw InvalidPublicApiPayload()
    }

    /** The asserted reporter's own case. No evidence download is started by this call. */
    public suspend fun readOwnReport(
        caseId: String,
        credential: SessionCredential,
        authorAccount: String,
    ): CommunityReport {
        require(isReportCaseId(caseId))
        return PublicApiDtoCodec.decodeCommunityReport(
            call(
                PublicApiOperation.READ_OWN_REPORT,
                path = mapOf("caseId" to caseId),
                credential = credential,
                authorAccount = authorAccount,
            ),
        ).also {
            if (it.id != caseId) throw InvalidPublicApiPayload()
        }
    }

    /** Separate case projection for the affected account. */
    public suspend fun listOwnReportingDecisions(
        credential: SessionCredential,
        authorAccount: String,
        page: Long = 1,
        pageSize: Int = 20,
    ): CommunityReportingDecisionPage = PublicApiDtoCodec.decodeCommunityReportingDecisionPage(
        call(
            PublicApiOperation.LIST_OWN_REPORTING_DECISIONS,
            query = reportingPageQuery(page, pageSize),
            credential = credential,
            authorAccount = authorAccount,
        ),
    ).also {
        if (it.page != page || it.pageSize != pageSize.toLong()) throw InvalidPublicApiPayload()
    }

    /** The published case projection also permits the separate restricted appeal credential. */
    public suspend fun listOwnReportingDecisions(
        credential: AppealCredential,
        authorAccount: String,
        page: Long = 1,
        pageSize: Int = 20,
    ): CommunityReportingDecisionPage = PublicApiDtoCodec.decodeCommunityReportingDecisionPage(
        call(
            PublicApiOperation.LIST_OWN_REPORTING_DECISIONS,
            query = reportingPageQuery(page, pageSize),
            appealCredential = credential,
            authorAccount = authorAccount,
        ),
    ).also {
        if (it.page != page || it.pageSize != pageSize.toLong()) throw InvalidPublicApiPayload()
    }

    public suspend fun readReportingInbox(
        credential: SessionCredential,
        authorAccount: String,
    ): CommunityReportingInbox = PublicApiDtoCodec.decodeCommunityReportingInbox(
        call(PublicApiOperation.READ_REPORTING_INBOX, credential = credential, authorAccount = authorAccount),
    )

    /** No request body. The Backend preserves the original read time on an exact repeat. */
    public suspend fun markReportingMessageRead(
        messageId: String,
        credential: SessionCredential,
        authorAccount: String,
    ): ReportingReadResult {
        require(isReportingMessageId(messageId))
        return PublicApiDtoCodec.decodeReportingReadResult(
            call(
                PublicApiOperation.MARK_REPORTING_MESSAGE_READ,
                path = mapOf("messageId" to messageId),
                credential = credential,
                authorAccount = authorAccount,
            ),
        )
    }

    private fun reportingPageQuery(page: Long, pageSize: Int): Map<String, Any> {
        require(page in 1..100_000 && pageSize in 1..100)
        return mapOf("page" to page, "pageSize" to pageSize)
    }

    /**
     * One connection to the Backend for the confirmed account. A refresh is
     * only an invalidation signal. The foreground owner handles reload and retry.
     */
    public fun streamNotificationRefresh(
        credential: SessionCredential,
        authorAccount: String,
    ): Flow<Unit> = channelFlow {
        require(isPublicUserId(authorAccount))
        val operation = PublicApiOperation.STREAM_NOTIFICATION_REFRESH
        val target = URLBuilder(base).apply { encodedPath = operation.pathTemplate }.build()

        try {
            val streamClient = notificationStreamClient?.invoke() ?: client
            streamClient.prepareRequest(target) {
                method = HttpMethod.parse(operation.method)
                accept(NOTIFICATION_EVENT_STREAM)
                bearerAuth(credential.value)
                header(AUTHOR_ASSERTION_HEADER, authorAccount)
                timeout {
                    connectTimeoutMillis = 5_000
                    socketTimeoutMillis = 35_000
                    requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                }
            }.execute { response ->
                val status = response.status
                if (!status.isSuccess()) throw PublicApiFailure(status.value, null)
                if (!operation.acceptsSuccessStatus(status.value) ||
                    response.contentType()?.withoutParameters() != NOTIFICATION_EVENT_STREAM
                ) throw InvalidPublicApiPayload()

                response.bodyAsChannel().readNotificationRefreshes { send(Unit) }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: PublicApiException) {
            throw failure
        } catch (failure: InvalidPublicApiPayload) {
            throw failure
        } catch (_: TooLongLineException) {
            throw InvalidPublicApiPayload()
        } catch (failure: Exception) {
            throw unreachable(failure)
        }
    }.buffer(Channel.CONFLATED)

    public suspend fun readOwnComments(
        credential: SessionCredential,
        authorAccount: String,
        page: Long? = null,
        pageSize: Int? = null,
        canonicalImages: Boolean = false,
    ): OwnCommentPage = PublicApiDtoCodec.decodeOwnComments(
        call(
            PublicApiOperation.READ_OWN_COMMENTS,
            query = discussionPageQuery(page, pageSize, maxPage = MAX_LIST_PAGE),
            credential = credential,
            authorAccount = authorAccount,
            canonicalDiscussionImages = canonicalImages,
        ),
    )

    /** The channel is scoped to [consume]. The caller decides how much to decode or retain. */
    public suspend fun <T> readDiscussionImage(
        identity: DiscussionImageIdentity,
        range: String? = null,
        credential: SessionCredential? = null,
        authorAccount: String? = null,
        consume: suspend (DiscussionImageResponse, ByteReadChannel) -> T,
    ): T = discussionImageResponse(PublicApiOperation.READ_DISCUSSION_IMAGE, identity, range, credential, authorAccount, consume)

    public suspend fun readBoundedDiscussionImage(
        identity: DiscussionImageIdentity, credential: SessionCredential?,
    ): ByteArray = readDiscussionImage(identity, credential = credential) { response, channel ->
        val limit = if (identity.variant == DiscussionImageVariant.THUMB) 1_048_576L else 8_388_608L
        val length = response.contentLength
        if (length != null && length !in 1..limit) throw InvalidPublicApiPayload()
        val bytes = channel.readBuffer(limit + 1).readByteArray()
        if (bytes.isEmpty() || bytes.size > limit || (length != null && bytes.size.toLong() != length)) {
            bytes.fill(0)
            throw InvalidPublicApiPayload()
        }
        bytes
    }

    public suspend fun headDiscussionImage(
        identity: DiscussionImageIdentity,
        range: String? = null,
        credential: SessionCredential? = null,
        authorAccount: String? = null,
    ): DiscussionImageResponse = discussionImageResponse(
        PublicApiOperation.HEAD_DISCUSSION_IMAGE, identity, range, credential, authorAccount,
    ) { response, _ -> response }

    private suspend fun <T> discussionImageResponse(
        operation: PublicApiOperation,
        identity: DiscussionImageIdentity,
        range: String?,
        credential: SessionCredential?,
        authorAccount: String?,
        consume: suspend (DiscussionImageResponse, ByteReadChannel) -> T,
    ): T {
        require(range == null || DISCUSSION_BYTE_RANGE.matches(range))
        require(authorAccount == null || (credential != null && isPublicUserId(authorAccount)))
        val values = mapOf("commentId" to identity.commentId, "itemId" to identity.itemId, "variant" to identity.variant.wire)
        val path = PATH_PARAMETER.replace(operation.pathTemplate) { values.getValue(it.groupValues[1]).encodeURLPathPart() }
        val target = URLBuilder(base).apply { encodedPath = path }.build()
        return try {
            client.prepareRequest(target) {
                method = HttpMethod.parse(operation.method)
                accept(DISCUSSION_WEBP)
                credential?.let { bearerAuth(it.value) }
                authorAccount?.let { header(AUTHOR_ASSERTION_HEADER, it) }
                range?.let { header(HttpHeaders.Range, it) }
            }.execute { response ->
                val status = response.status
                if (!status.isSuccess()) throw PublicApiFailure(status.value, null)
                if (!operation.acceptsSuccessStatus(status.value)) throw InvalidPublicApiPayload()
                if (operation == PublicApiOperation.READ_DISCUSSION_IMAGE &&
                    response.contentType()?.withoutParameters() != DISCUSSION_WEBP
                ) throw InvalidPublicApiPayload()
                val length = response.headers[HttpHeaders.ContentLength]?.let {
                    it.toLongOrNull()?.takeIf { count -> count >= 0 } ?: throw InvalidPublicApiPayload()
                }
                val contentRange = if (status.value == 206) {
                    checkedDiscussionContentRange(response.headers[HttpHeaders.ContentRange], length, range)
                } else {
                    null
                }
                consume(DiscussionImageResponse(length, contentRange), response.bodyAsChannel())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: PublicApiException) {
            throw failure
        } catch (failure: InvalidPublicApiPayload) {
            throw failure
        } catch (failure: Exception) {
            throw unreachable(failure)
        }
    }

    /** Read the published work's MP4 derivative on this client's configured Backend origin. */
    public suspend fun readPublishedWorkMotion(
        source: PublishedMotionSource.Relay,
        credential: SessionCredential? = null,
        consume: suspend (Long?, ByteReadChannel) -> Unit,
    ) {
        require(Regex("^media-item-[0-9a-f]{32}$").matches(source.itemId))
        require(Regex("^(?:base|[0-9a-f]{32})$").matches(source.editKey))
        val operation = PublicApiOperation.READ_PUBLISHING_MEDIA
        val values = mapOf("itemId" to source.itemId, "variant" to "motion", "editKey" to source.editKey)
        val path = PATH_PARAMETER.replace(operation.pathTemplate) { values.getValue(it.groupValues[1]).encodeURLPathPart() }
        val target = URLBuilder(base).apply { encodedPath = path }.build()
        val mp4 = ContentType("video", "mp4")
        client.prepareRequest(target) {
            method = HttpMethod.Get
            accept(mp4)
            credential?.let { bearerAuth(it.value) }
        }.execute { response ->
            val status = response.status
            if (!status.isSuccess()) throw PublicApiFailure(status.value, null)
            if (status.value != 200 || response.contentType()?.withoutParameters() != mp4) {
                throw InvalidPublicApiPayload()
            }
            val length = response.headers[HttpHeaders.ContentLength]?.let {
                it.toLongOrNull()?.takeIf { count -> count > 0 } ?: throw InvalidPublicApiPayload()
            }
            consume(length, response.bodyAsChannel())
        }
    }

    /** Read a still from the author's work revision, on the configured Backend only. */
    public suspend fun readOwnerWorkStill(source: String, mediaId: String, credential: SessionCredential, output: OutputStream): String {
        val relay = MediaSources.resolve(source, base.toString().trimEnd('/'), base.protocol == URLProtocol.HTTP)
        val target = relay?.let { Url(it.url) } ?: throw InvalidPublicApiPayload()
        val parts = target.encodedPath.split('/')
        val matches = when (relay.operation) {
            PublicApiOperation.READ_PUBLISHING_MEDIA -> parts.size == 8 && parts[5] == mediaId && parts[6] != "motion"
            PublicApiOperation.READ_ELIGIBLE_OWNED_MEDIA -> parts.size == 5 && parts[4] == mediaId
            else -> false
        }
        if (!matches) throw InvalidPublicApiPayload()
        return client.prepareRequest(target) {
            method = HttpMethod.Get
            accept(ContentType.Image.Any)
            bearerAuth(credential.value)
        }.execute { response ->
            val status = response.status
            if (!status.isSuccess()) throw PublicApiFailure(status.value, null)
            val contentType = response.contentType()?.withoutParameters()?.toString()
            if (status != HttpStatusCode.OK || contentType !in setOf("image/webp", "image/jpeg", "image/png")) throw InvalidPublicApiPayload()
            // Worker per-file output limit. The older owned PNG endpoint is limited to 4 MiB.
            val limit = (if (relay.operation == PublicApiOperation.READ_ELIGIBLE_OWNED_MEDIA) 4L else 128L) * 1_024 * 1_024
            val length = response.headers[HttpHeaders.ContentLength]?.let {
                it.toLongOrNull()?.takeIf { count -> count in 1..limit } ?: throw InvalidPublicApiPayload()
            }
            val channel = response.bodyAsChannel()
            val buffer = ByteArray(32 * 1_024)
            var total = 0L
            try {
                while (true) {
                    val count = channel.readAvailable(buffer, 0, buffer.size)
                    if (count == -1) break
                    total += count
                    if (total > (length ?: limit)) throw InvalidPublicApiPayload()
                    output.write(buffer, 0, count)
                }
                if (total == 0L || (length != null && total != length)) throw InvalidPublicApiPayload()
            } finally {
                buffer.fill(0)
            }
            checkNotNull(contentType)
        }
    }

    /** Create a report as the asserted ordinary account. */
    public suspend fun createReport(
        request: CreateCommunityReportRequest,
        credential: SessionCredential,
        authorAccount: String,
    ): CommunityReport = PublicApiDtoCodec.decodeCommunityReport(
        call(
            PublicApiOperation.CREATE_REPORT,
            body = PublicApiDtoCodec.encodeCreateReport(request),
            credential = credential,
            authorAccount = authorAccount,
        ),
    ).also {
        // An ordinary report may reuse the reporter's existing active case for this target.
        if (it.target != request.target ||
            (request.kind == CommunityReportKind.RIGHTS_NOTICE && it.kind != CommunityReportKind.RIGHTS_NOTICE)
        ) throw InvalidPublicApiPayload()
    }

    /** Add material as the ordinary account that filed this case. */
    public suspend fun supplementOwnReport(
        caseId: String,
        request: CommunityReportMaterialRequest,
        credential: SessionCredential,
        authorAccount: String,
    ): CommunityReport = PublicApiDtoCodec.decodeCommunityReport(
        call(
            PublicApiOperation.SUPPLEMENT_OWN_REPORT,
            path = reportingCasePath(caseId),
            body = PublicApiDtoCodec.encodeReportMaterial(request),
            credential = credential,
            authorAccount = authorAccount,
        ),
    ).also {
        if (it.id != caseId) throw InvalidPublicApiPayload()
    }

    public suspend fun submitRightsStatement(
        caseId: String,
        request: CommunityReportMaterialRequest,
        credential: AppealCredential,
        authorAccount: String,
    ): CommunityReportingDecision = PublicApiDtoCodec.decodeCommunityReportingDecision(
        call(
            PublicApiOperation.SUBMIT_RIGHTS_STATEMENT,
            path = reportingCasePath(caseId),
            body = PublicApiDtoCodec.encodeReportMaterial(request),
            appealCredential = credential,
            authorAccount = authorAccount,
        ),
    ).also {
        if (it.caseId != caseId) throw InvalidPublicApiPayload()
    }

    /** Case-only operation; the calling transport chooses the affected account's eligible credential. */
    public suspend fun submitRightsStatement(
        caseId: String,
        request: CommunityReportMaterialRequest,
        credential: SessionCredential,
        authorAccount: String,
    ): CommunityReportingDecision = PublicApiDtoCodec.decodeCommunityReportingDecision(
        call(
            PublicApiOperation.SUBMIT_RIGHTS_STATEMENT,
            path = reportingCasePath(caseId),
            body = PublicApiDtoCodec.encodeReportMaterial(request),
            credential = credential,
            authorAccount = authorAccount,
        ),
    ).also {
        if (it.caseId != caseId) throw InvalidPublicApiPayload()
    }

    /** Authenticated, case-scoped upload. The stable request ID is part of the published JSON body. */
    public suspend fun uploadPrivateReportEvidence(
        caseId: String,
        request: CommunityReportEvidenceUploadRequest,
        credential: SessionCredential,
        authorAccount: String,
    ): CommunityReportEvidence = sendPrivateReportEvidence(caseId, request, authorAccount, credential, null)

    /** Same case-only upload scope, using the isolated restricted appeal grant. */
    public suspend fun uploadPrivateReportEvidence(
        caseId: String,
        request: CommunityReportEvidenceUploadRequest,
        credential: AppealCredential,
        authorAccount: String,
    ): CommunityReportEvidence = sendPrivateReportEvidence(caseId, request, authorAccount, null, credential)

    private suspend fun sendPrivateReportEvidence(
        caseId: String,
        request: CommunityReportEvidenceUploadRequest,
        authorAccount: String,
        credential: SessionCredential?,
        appealCredential: AppealCredential?,
    ): CommunityReportEvidence = PublicApiDtoCodec.decodeCommunityReportEvidence(
        call(
            PublicApiOperation.UPLOAD_PRIVATE_REPORT_EVIDENCE,
            path = reportingCasePath(caseId),
            body = PublicApiDtoCodec.encodeReportEvidenceUpload(request),
            credential = credential,
            appealCredential = appealCredential,
            authorAccount = authorAccount,
        ),
    ).also {
        val fixedPath = privateEvidencePath(caseId, it.id)
        if (it.downloadPath != fixedPath || it.mimeType != request.mimeType.wire ||
            it.size != request.size.toLong() || it.fileName != request.fileName || !it.sensitive
        ) throw InvalidPublicApiPayload()
    }

    /**
     * Fetch only this case's authorized attachment. The metadata route is an
     * assertion, never a URL to follow. The returned bytes stay in memory.
     */
    public suspend fun readPrivateReportEvidence(
        caseId: String,
        evidence: CommunityReportEvidence,
        credential: SessionCredential,
        authorAccount: String,
    ): PrivateReportEvidenceContent = fetchPrivateReportEvidence(caseId, evidence, credential.value, authorAccount)

    /** Read a case attachment as the isolated restricted appeal account. */
    public suspend fun readPrivateReportEvidence(
        caseId: String,
        evidence: CommunityReportEvidence,
        credential: AppealCredential,
        authorAccount: String,
    ): PrivateReportEvidenceContent = fetchPrivateReportEvidence(caseId, evidence, credential.value, authorAccount)

    private suspend fun fetchPrivateReportEvidence(
        caseId: String,
        evidence: CommunityReportEvidence,
        bearer: String,
        authorAccount: String,
    ): PrivateReportEvidenceContent {
        require(isPublicUserId(authorAccount))
        val path = privateEvidencePath(caseId, evidence.id)
        require(evidence.downloadPath == path && evidence.size in 4..MAX_REPORT_EVIDENCE_BYTES.toLong())
        val mediaType = CommunityReportEvidenceMimeType.fromWire(evidence.mimeType)
            ?: throw IllegalArgumentException("Unsupported evidence media type")
        val contentType = ContentType.parse(mediaType.wire)
        val operation = PublicApiOperation.READ_PRIVATE_REPORT_EVIDENCE
        val target = URLBuilder(base).apply { encodedPath = path }.build()
        try {
            return client.prepareRequest(target) {
                method = HttpMethod.parse(operation.method)
                accept(contentType)
                bearerAuth(bearer)
                header(AUTHOR_ASSERTION_HEADER, authorAccount)
                timeout {
                    connectTimeoutMillis = 5_000
                    requestTimeoutMillis = 15_000
                    socketTimeoutMillis = 10_000
                }
            }.execute { response ->
                val status = response.status
                if (!status.isSuccess()) throw PublicApiFailure(status.value, null)
                if (!operation.acceptsSuccessStatus(status.value) ||
                    response.contentType()?.withoutParameters() != contentType ||
                    response.headers[HttpHeaders.ContentLength]?.toLongOrNull() != evidence.size
                ) throw InvalidPublicApiPayload()

                val bytes = response.bodyAsChannel().readBuffer(evidence.size + 1).readByteArray()
                if (bytes.size.toLong() != evidence.size || !mediaType.accepts(bytes)) {
                    bytes.fill(0)
                    throw InvalidPublicApiPayload()
                }
                PrivateReportEvidenceContent(mediaType, bytes)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: PublicApiException) {
            throw failure
        } catch (failure: InvalidPublicApiPayload) {
            throw failure
        } catch (failure: Exception) {
            throw unreachable(failure)
        }
    }

    private fun reportingCasePath(caseId: String): Map<String, String> {
        require(isReportCaseId(caseId))
        return mapOf("caseId" to caseId)
    }

    private fun privateEvidencePath(caseId: String, evidenceId: String): String {
        require(isReportCaseId(caseId) && isPrivateReportEvidenceId(evidenceId))
        return PublicApiOperation.READ_PRIVATE_REPORT_EVIDENCE.pathTemplate
            .replace("{caseId}", caseId)
            .replace("{evidenceId}", evidenceId)
    }

    /** Send a signed-out appeal challenge. This route only permits sign-in purpose. */
    public suspend fun createAppealSignInChallenge(
        channel: AuthChannel,
        identifier: String,
        idempotencyKey: String,
    ): AuthChallengeAccepted {
        val request = AuthChallengeRequest(channel, AuthChallengePurpose.SIGN_IN, idempotencyKey, identifier)
        return PublicApiDtoCodec.decodeChallengeAccepted(
            call(PublicApiOperation.CREATE_APPEAL_SIGN_IN_CHALLENGE, body = PublicApiDtoCodec.encodeChallengeRequest(request)),
        )
    }

    public suspend fun verifyAppealSignInChallenge(request: AuthVerifyRequest): AppealSessionGrant =
        PublicApiDtoCodec.decodeAppealSignInResult(
            call(PublicApiOperation.VERIFY_APPEAL_SIGN_IN_CHALLENGE, body = PublicApiDtoCodec.encodeVerifyRequest(request)),
        ).session

    public suspend fun signInForAppeal(request: AuthPasswordLoginRequest): AppealSessionGrant =
        PublicApiDtoCodec.decodeAppealSignInResult(
            call(PublicApiOperation.SIGN_IN_FOR_APPEAL, body = PublicApiDtoCodec.encodePasswordLoginRequest(request)),
        ).session

    public suspend fun readOwnAppealSession(credential: AppealCredential): CommunityAppealSession =
        PublicApiDtoCodec.decodeOwnAppealSession(
            call(PublicApiOperation.READ_OWN_APPEAL_SESSION, appealCredential = credential),
        )

    /** No body. An absent or expired restricted grant has no ordinary sign-out effect. */
    public suspend fun signOutAppealSession(credential: AppealCredential? = null) {
        call(PublicApiOperation.SIGN_OUT_APPEAL_SESSION, appealCredential = credential)
    }

    /** Use the ordinary account's existing confirmed session and its matching assertion. */
    public suspend fun appealReportingDecision(
        decisionId: String,
        request: CommunityReportAppealRequest,
        credential: SessionCredential,
        authorAccount: String,
    ): CommunityReportingDecision =
        submitReportingAppeal(decisionId, request, authorAccount, credential, appealCredential = null)

    /** This case endpoint explicitly allows an appeal grant, with its matching account assertion. */
    public suspend fun appealReportingDecision(
        decisionId: String,
        request: CommunityReportAppealRequest,
        credential: AppealCredential,
        authorAccount: String,
    ): CommunityReportingDecision =
        submitReportingAppeal(decisionId, request, authorAccount, credential = null, appealCredential = credential)

    private suspend fun submitReportingAppeal(
        decisionId: String,
        request: CommunityReportAppealRequest,
        authorAccount: String,
        credential: SessionCredential?,
        appealCredential: AppealCredential?,
    ): CommunityReportingDecision {
        require(isReportingDecisionId(decisionId))
        return PublicApiDtoCodec.decodeCommunityReportingDecision(
            call(
                PublicApiOperation.APPEAL_REPORTING_DECISION,
                path = mapOf("decisionId" to decisionId),
                body = PublicApiDtoCodec.encodeCommunityReportAppeal(request),
                credential = credential,
                authorAccount = authorAccount,
                appealCredential = appealCredential,
            ),
        ).also {
            if (it.decision.id != decisionId) throw InvalidPublicApiPayload()
        }
    }


    private fun checkedDiscussionContentRange(value: String?, length: Long?, requested: String?): String {
        val match = value?.let(DISCUSSION_CONTENT_RANGE::matchEntire) ?: throw InvalidPublicApiPayload()
        val start = match.groupValues[1].toLongOrNull() ?: throw InvalidPublicApiPayload()
        val end = match.groupValues[2].toLongOrNull() ?: throw InvalidPublicApiPayload()
        val total = match.groupValues[3].toLongOrNull()?.takeIf { it > 0 } ?: throw InvalidPublicApiPayload()
        val requestedBounds = requested?.removePrefix("bytes=")?.split('-', limit = 2)
            ?: throw InvalidPublicApiPayload()
        val (first, last) = requestedBounds
        val expectedStart: Long
        val expectedEnd: Long
        if (first.isEmpty()) {
            val suffix = last.toLongOrNull()?.takeIf { it > 0 } ?: throw InvalidPublicApiPayload()
            expectedStart = (total - suffix).coerceAtLeast(0L)
            expectedEnd = total - 1
        } else {
            expectedStart = first.toLongOrNull() ?: throw InvalidPublicApiPayload()
            expectedEnd = if (last.isEmpty()) total - 1
            else minOf(last.toLongOrNull() ?: throw InvalidPublicApiPayload(), total - 1)
        }
        if (end < start || start != expectedStart || end != expectedEnd ||
            (length != null && end - start != length - 1)
        ) throw InvalidPublicApiPayload()
        return value
    }

    public suspend fun readTimeline(credential: SessionCredential? = null): Timeline =
        PublicApiDtoCodec.decodeTimeline(call(PublicApiOperation.READ_TIMELINE, credential = credential))

    /** A null manifest is a conditional 304. Keep the server's opaque validator verbatim. */
    public suspend fun readTimelineManifest(
        credential: SessionCredential?, validator: String?,
    ): Pair<TimelineManifest?, String?> {
        var tag: String? = null
        var unchanged = false
        val body = call(PublicApiOperation.READ_TIMELINE_MANIFEST, credential = credential,
            validator = validator, onManifest = { status, etag -> tag = etag; unchanged = status == 304 })
        return (if (unchanged) null else PublicApiDtoCodec.decodeTimelineManifest(body)) to tag
    }

    public suspend fun readTimelinePart(part: TimelinePartRef, credential: SessionCredential?): String =
        call(PublicApiOperation.READ_TIMELINE_PART, path = mapOf("partId" to part.id), credential = credential)

    public suspend fun readTimelinePostCounts(credential: SessionCredential? = null): TimelinePostCounts =
        PublicApiDtoCodec.decodeTimelinePostCounts(call(PublicApiOperation.READ_TIMELINE_POST_COUNTS, credential = credential))

    public suspend fun readTimelineEntryPosts(
        entryId: String,
        page: Long = 1,
        pageSize: Int = 20,
        credential: SessionCredential? = null,
    ): WorkPage {
        require(isTimelineEntryId(entryId) && page in 1..MAX_LIST_PAGE && pageSize in 1..50)
        return PublicApiDtoCodec.decodeAuthorWorks(
            call(
                PublicApiOperation.READ_TIMELINE_ENTRY_POSTS,
                path = mapOf("entryId" to entryId),
                query = mapOf("page" to page, "pageSize" to pageSize),
                credential = credential,
            ),
        ).also { if (it.page != page || it.pageSize != pageSize) throw InvalidPublicApiPayload() }
    }

    public suspend fun readContentTimelineEntry(
        target: ContentTarget,
        credential: SessionCredential? = null,
    ): ContentTimelineEntry {
        require(
            when (target.type) {
                ContentTargetType.CATALOG -> isSafeReadingPathId(target.id)
                ContentTargetType.WORK -> WORK_ID.matches(target.id)
                ContentTargetType.UNKNOWN -> false
            },
        )
        return PublicApiDtoCodec.decodeContentTimelineEntry(
            call(
                PublicApiOperation.READ_CONTENT_TIMELINE_ENTRY,
                path = mapOf("type" to target.type.pathValue, "id" to target.id),
                credential = credential,
            ),
        )
    }

    public suspend fun getCatalogMediaZoomBlocks(
        catalogId: String,
        mediaId: String,
        credential: SessionCredential? = null,
    ): CatalogZoomBlocks {
        require(isSafeReadingPathId(catalogId) && isSafeReadingPathId(mediaId))
        return PublicApiDtoCodec.decodeCatalogZoomBlocks(
            call(
                PublicApiOperation.GET_CATALOG_MEDIA_ZOOM_BLOCKS,
                path = mapOf("catalogId" to catalogId, "mediaId" to mediaId),
                credential = credential,
            ),
        )
    }

    private fun isSafeReadingPathId(value: String): Boolean =
        isPublicUserId(value) && value != "." && value != ".."
    public suspend fun listPublishedArticles(
        page: Long = 1,
        pageSize: Int = 12,
        presentation: ArticlePresentation? = null,
        credential: SessionCredential? = null,
    ): ArticlePage {
        require(page in 1..MAX_SAFE_INTEGER && pageSize in 1..50 && presentation != ArticlePresentation.UNKNOWN)
        return PublicApiDtoCodec.decodeArticlePage(
            call(
                PublicApiOperation.LIST_PUBLISHED_ARTICLES,
                query = mapOf("page" to page, "pageSize" to pageSize, "presentation" to presentation?.wire),
                credential = credential,
            ),
        ).also {
            if (it.page != page || it.pageSize != pageSize ||
                (presentation != null && it.items.any { item ->
                    item.presentation != presentation && item.presentation != ArticlePresentation.UNKNOWN
                })
            ) throw InvalidPublicApiPayload()
        }
    }

    public suspend fun readPublishedArticle(
        articleId: String,
        credential: SessionCredential? = null,
    ): PublishedArticleDetail {
        require(isPublishedArticleId(articleId))
        return PublicApiDtoCodec.decodePublishedArticleDetail(
            call(
                PublicApiOperation.READ_PUBLISHED_ARTICLE,
                path = mapOf("articleId" to articleId),
                credential = credential,
            ),
        ).also { if (it.id != articleId) throw InvalidPublicApiPayload() }
    }

    public suspend fun listPublishedArticleCollections(
        page: Long = 1,
        pageSize: Int = 12,
        credential: SessionCredential? = null,
    ): ArticleCollectionPage {
        require(page in 1..MAX_SAFE_INTEGER && pageSize in 1..50)
        return PublicApiDtoCodec.decodeArticleCollectionPage(
            call(
                PublicApiOperation.LIST_PUBLISHED_ARTICLE_COLLECTIONS,
                query = mapOf("page" to page, "pageSize" to pageSize),
                credential = credential,
            ),
        ).also { if (it.page != page || it.pageSize != pageSize) throw InvalidPublicApiPayload() }
    }

    public suspend fun readPublishedArticleCollection(
        collectionId: String,
        credential: SessionCredential? = null,
    ): PublishedArticleCollectionDetail {
        require(isPublishedCollectionId(collectionId))
        return PublicApiDtoCodec.decodePublishedArticleCollectionDetail(
            call(
                PublicApiOperation.READ_PUBLISHED_ARTICLE_COLLECTION,
                path = mapOf("collectionId" to collectionId),
                credential = credential,
            ),
        ).also { if (it.id != collectionId) throw InvalidPublicApiPayload() }
    }

    // Human authoring only. Every read and command carries the active account assertion.
    // Request IDs are assigned by the caller so retries can replay exactly the same operation.
    public suspend fun listOwnedArticleDrafts(
        cursor: String? = null, credential: SessionCredential, authorAccount: String,
    ): ArticleDraftPage {
        require(cursor == null || cursor.length in 1..512)
        val page = PublicApiDtoCodec.decodeWith(call(
            PublicApiOperation.LIST_OWNED_ARTICLE_DRAFTS, query = mapOf("cursor" to cursor, "pageSize" to 20),
            credential = credential, authorAccount = authorAccount,
        ), ArticleDraftPage.serializer())
        if (page.items.any { it.ownerId != authorAccount } || (cursor != null && cursor == page.nextCursor)) {
            throw InvalidPublicApiPayload()
        }
        return page
    }

    public suspend fun listOwnReadyArticleMedia(
        cursor: String? = null, credential: SessionCredential, authorAccount: String,
    ): ArticleOwnMediaPage {
        require(cursor == null || Regex("[A-Za-z0-9_-]{1,512}").matches(cursor))
        val page = PublicApiDtoCodec.decodeWith(call(
            PublicApiOperation.LIST_OWN_READY_ARTICLE_MEDIA, query = mapOf("cursor" to cursor, "pageSize" to 20),
            credential = credential, authorAccount = authorAccount,
        ), ArticleOwnMediaPage.serializer())
        if (cursor != null && cursor == page.nextCursor) throw InvalidPublicApiPayload()
        return page
    }

    public suspend fun readOwnedArticleDraft(
        articleId: String, credential: SessionCredential, authorAccount: String,
    ): ArticleDraft = PublicApiDtoCodec.decodeWith(call(
        PublicApiOperation.READ_OWNED_ARTICLE_DRAFT, path = ownedArticlePath(articleId),
        credential = credential, authorAccount = authorAccount,
    ), ArticleDraft.serializer()).requireOwnedArticle(articleId, authorAccount)

    public suspend fun createOwnedArticleDraft(
        request: CreateArticleDraftCommand, credential: SessionCredential, authorAccount: String,
    ): ArticleDraft {
        val draft = PublicApiDtoCodec.decodeWith(call(
            PublicApiOperation.CREATE_OWNED_ARTICLE_DRAFT,
            body = Json.encodeToString(CreateArticleDraftCommand.serializer(), request),
            credential = credential, authorAccount = authorAccount,
        ), ArticleDraft.serializer())
        if (draft.ownerId != authorAccount || draft.version != 1 || draft.status != "draft" ||
            draft.title != request.title || draft.coverRefId != request.coverRefId
        ) throw InvalidPublicApiPayload()
        return draft
    }

    public suspend fun saveOwnedArticleDraft(
        articleId: String, request: UpdateArticleDraftCommand, credential: SessionCredential, authorAccount: String,
    ): ArticleDraft {
        val draft = PublicApiDtoCodec.decodeWith(call(
            PublicApiOperation.SAVE_OWNED_ARTICLE_DRAFT, path = ownedArticlePath(articleId),
            body = Json.encodeToString(UpdateArticleDraftCommand.serializer(), request),
            credential = credential, authorAccount = authorAccount,
        ), ArticleDraft.serializer()).requireOwnedArticle(articleId, authorAccount)
        if (draft.version != request.expectedVersion + 1 || draft.status != "draft" ||
            draft.title != request.title || draft.coverRefId != request.coverRefId
        ) throw InvalidPublicApiPayload()
        return draft
    }

    public suspend fun deleteOwnedArticleDraft(
        articleId: String, request: DeleteArticleDraftCommand, credential: SessionCredential, authorAccount: String,
    ): ArticleDraftDeletionResult {
        val result = PublicApiDtoCodec.decodeWith(call(
            PublicApiOperation.DELETE_OWNED_ARTICLE_DRAFT, path = ownedArticlePath(articleId),
            body = Json.encodeToString(DeleteArticleDraftCommand.serializer(), request),
            credential = credential, authorAccount = authorAccount,
        ), ArticleDraftDeletionResult.serializer())
        if (result.id != articleId) throw InvalidPublicApiPayload()
        return result
    }

    public suspend fun validateOwnedArticleCandidate(
        articleId: String, request: ArticleCandidateCommand, credential: SessionCredential, authorAccount: String,
    ): ArticleValidationResult {
        val result = PublicApiDtoCodec.decodeWith(articleCandidate(
            PublicApiOperation.VALIDATE_OWNED_ARTICLE_CANDIDATE, articleId, request, credential, authorAccount,
        ), ArticleValidationResult.serializer())
        if (result.id != articleId || result.version != request.expectedVersion || result.fingerprint != request.fingerprint) {
            throw InvalidPublicApiPayload()
        }
        return result
    }

    public suspend fun previewOwnedArticleCandidate(
        articleId: String, request: ArticleCandidateCommand, credential: SessionCredential, authorAccount: String,
    ): ArticlePreview {
        val result = PublicApiDtoCodec.decodeWith(articleCandidate(
            PublicApiOperation.PREVIEW_OWNED_ARTICLE_CANDIDATE, articleId, request, credential, authorAccount,
        ), ArticlePreview.serializer())
        result.draft.requireOwnedArticle(articleId, authorAccount, request, advance = false)
        return result
    }

    public suspend fun publishOwnedArticleCandidate(
        articleId: String, request: ArticleCandidateCommand, credential: SessionCredential, authorAccount: String,
    ): ArticlePublicationResult {
        val result = PublicApiDtoCodec.decodeWith(articleCandidate(
            PublicApiOperation.PUBLISH_OWNED_ARTICLE_CANDIDATE, articleId, request, credential, authorAccount,
        ), ArticlePublicationResult.serializer())
        result.draft.requireOwnedArticle(articleId, authorAccount, request, advance = true)
        if (result.requestId != request.requestId ||
            (result.status == "published" && result.draft.publicVersion != request.expectedVersion)
        ) throw InvalidPublicApiPayload()
        return result
    }

    public suspend fun withdrawOwnedArticle(
        articleId: String, request: ArticleCandidateCommand, credential: SessionCredential, authorAccount: String,
    ): ArticleDraft {
        val draft = PublicApiDtoCodec.decodeWith(articleCandidate(
            PublicApiOperation.WITHDRAW_OWNED_ARTICLE, articleId, request, credential, authorAccount,
        ), ArticleDraft.serializer()).requireOwnedArticle(articleId, authorAccount, request, advance = true)
        if (draft.status != "withdrawn" || draft.publicVersion != null) throw InvalidPublicApiPayload()
        return draft
    }

    private suspend fun articleCandidate(
        operation: PublicApiOperation, articleId: String, request: ArticleCandidateCommand,
        credential: SessionCredential, authorAccount: String,
    ): String = call(
        operation, path = ownedArticlePath(articleId), body = Json.encodeToString(ArticleCandidateCommand.serializer(), request),
        credential = credential, authorAccount = authorAccount,
    )

    private fun ownedArticlePath(articleId: String): Map<String, String> {
        require(isPublishedArticleId(articleId))
        return mapOf("articleId" to articleId)
    }

    private fun ArticleDraft.requireOwnedArticle(
        articleId: String, authorAccount: String, request: ArticleCandidateCommand? = null, advance: Boolean = false,
    ): ArticleDraft {
        if (id != articleId || ownerId != authorAccount) throw InvalidPublicApiPayload()
        if (request != null) {
            val expected = if (advance) request.expectedVersion + 1 else request.expectedVersion
            if (version != expected || fingerprint != request.fingerprint) throw InvalidPublicApiPayload()
        }
        return this
    }

    public suspend fun publishingLimits(credential: SessionCredential): PublishingLimits =
        PublicApiDtoCodec.decodePublishingLimits(call(PublicApiOperation.READ_PUBLISHING_LIMITS, credential = credential))

    public suspend fun publishingDrafts(credential: SessionCredential, page: Long = 1, pageSize: Int = 20): PublishingDraftPage {
        require(page in 1..10_000 && pageSize in 1..50)
        val result = PublicApiDtoCodec.decodePublishingDraftPage(call(
            PublicApiOperation.LIST_PUBLISHING_DRAFTS,
            query = mapOf("page" to page, "pageSize" to pageSize),
            credential = credential,
        ))
        if (result.page != page) throw InvalidPublicApiPayload()
        return result
    }

    public suspend fun publishingDraft(draftId: String, credential: SessionCredential): PublishingDraft =
        PublicApiDtoCodec.decodePublishingDraft(call(
            PublicApiOperation.READ_PUBLISHING_DRAFT, path = publishingDraftPath(draftId), credential = credential,
        )).requireDraft(draftId)

    public suspend fun createPublishingDraft(
        request: NewPublishingDraft, credential: SessionCredential, authorAccount: String,
    ): PublishingDraft = PublicApiDtoCodec.decodePublishingDraft(call(
        PublicApiOperation.CREATE_PUBLISHING_DRAFT,
        body = PublicApiDtoCodec.encodeNewPublishingDraft(request),
        credential = credential, authorAccount = authorAccount,
    ))

    public suspend fun deletePublishingDraft(
        draftId: String, request: DeletePublishingDraft, credential: SessionCredential, authorAccount: String,
    ): PublishingDraftDeletion = PublicApiDtoCodec.decodePublishingDraftDeletion(call(
        PublicApiOperation.DELETE_PUBLISHING_DRAFT,
        path = publishingDraftPath(draftId), body = PublicApiDtoCodec.encodeDeletePublishingDraft(request),
        credential = credential, authorAccount = authorAccount,
    ))

    public suspend fun readPublishingDraftHistory(
        draftId: String, page: Int, pageSize: Int, credential: SessionCredential,
    ): PublishingSnapshotPage {
        require(page in 1..10_000 && pageSize in 1..50)
        return PublicApiDtoCodec.decodePublishingSnapshotPage(call(
            PublicApiOperation.READ_PUBLISHING_DRAFT_HISTORY,
            path = publishingDraftPath(draftId), query = mapOf("page" to page, "pageSize" to pageSize),
            credential = credential,
        )).also { history ->
            if (history.page != page.toLong()) throw InvalidPublicApiPayload()
        }
    }

    public suspend fun resolvePublishingConflict(
        draftId: String, request: ResolvePublishingConflict, credential: SessionCredential, authorAccount: String,
    ): PublishingDraft = PublicApiDtoCodec.decodePublishingDraft(call(
        PublicApiOperation.RESOLVE_PUBLISHING_CONFLICT,
        path = publishingDraftPath(draftId), body = PublicApiDtoCodec.encodeResolvePublishingConflict(request),
        credential = credential, authorAccount = authorAccount,
    )).requireDraft(draftId)

    public suspend fun restorePublishingSnapshot(
        draftId: String, request: RestorePublishingSnapshot, credential: SessionCredential, authorAccount: String,
    ): PublishingDraft = PublicApiDtoCodec.decodePublishingDraft(call(
        PublicApiOperation.RESTORE_PUBLISHING_SNAPSHOT,
        path = publishingDraftPath(draftId), body = PublicApiDtoCodec.encodeRestorePublishingSnapshot(request),
        credential = credential, authorAccount = authorAccount,
    )).requireDraft(draftId)

    public suspend fun savePublishingDraft(
        draftId: String, request: SavePublishingDraft, credential: SessionCredential, authorAccount: String,
    ): PublishingDraftSaveResult = PublicApiDtoCodec.decodePublishingDraftSaveResult(call(
        PublicApiOperation.SAVE_PUBLISHING_DRAFT,
        path = publishingDraftPath(draftId), body = PublicApiDtoCodec.encodeSavePublishingDraft(request),
        credential = credential, authorAccount = authorAccount,
    )).also { it.draft.requireDraft(draftId) }

    public suspend fun openWorkEditDraft(
        workId: String, request: OpenWorkEditDraft, credential: SessionCredential, authorAccount: String,
    ): PublishingOpenedEditDraft = PublicApiDtoCodec.decodePublishingOpenedEditDraft(call(
        PublicApiOperation.OPEN_WORK_EDIT_DRAFT,
        path = managedWorkPath(workId), body = PublicApiDtoCodec.encodeOpenWorkEditDraft(request),
        credential = credential, authorAccount = authorAccount,
    )).also { if (it.draft.workId != workId) throw InvalidPublicApiPayload() }

    public suspend fun readEditableWork(workId: String, credential: SessionCredential): EditablePublishedWork =
        PublicApiDtoCodec.decodeEditablePublishedWork(call(
            PublicApiOperation.READ_EDITABLE_WORK,
            path = managedWorkPath(workId), credential = credential,
        )).also { if (it.workId != workId) throw InvalidPublicApiPayload() }

    public suspend fun setWorkTimelineEntry(
        workId: String, request: SetWorkTimelineEntry, credential: SessionCredential, authorAccount: String,
    ): WorkTimelineEntryUpdate = PublicApiDtoCodec.decodeWorkTimelineEntryUpdate(call(
        PublicApiOperation.SET_WORK_TIMELINE_ENTRY,
        path = managedWorkPath(workId), body = PublicApiDtoCodec.encodeSetWorkTimelineEntry(request),
        credential = credential, authorAccount = authorAccount,
    )).also { if (it.workId != workId) throw InvalidPublicApiPayload() }

    public suspend fun setWorkVisibility(
        workId: String, request: SetWorkVisibility, credential: SessionCredential, authorAccount: String,
    ): WorkVisibilityUpdate = PublicApiDtoCodec.decodeWorkVisibilityUpdate(call(
        PublicApiOperation.SET_WORK_VISIBILITY,
        path = managedWorkPath(workId), body = PublicApiDtoCodec.encodeSetWorkVisibility(request),
        credential = credential, authorAccount = authorAccount,
    )).also { if (it.workId != workId) throw InvalidPublicApiPayload() }

    public suspend fun deleteOwnWorkPermanently(
        workId: String, requestId: String, credential: SessionCredential, authorAccount: String,
    ): Unit = PublicApiDtoCodec.decodeDiscussionDeleted(call(
        PublicApiOperation.DELETE_OWN_WORK_PERMANENTLY,
        path = managedWorkPath(workId), body = encodePublishingRequestId(requestId),
        credential = credential, authorAccount = authorAccount,
    ))

    private fun managedWorkPath(workId: String): Map<String, String> {
        require(Regex("^work-[0-9a-f]{32}$").matches(workId))
        return mapOf("workId" to workId)
    }

    public suspend fun savePublishingDraftNow(
        draftId: String, request: SavePublishingDraft, credential: SessionCredential, authorAccount: String,
    ): PublishingDraftSaveResult = PublicApiDtoCodec.decodePublishingDraftSaveResult(call(
        PublicApiOperation.SAVE_PUBLISHING_DRAFT_NOW,
        path = publishingDraftPath(draftId), body = PublicApiDtoCodec.encodeSavePublishingDraft(request),
        credential = credential, authorAccount = authorAccount,
    )).also { it.draft.requireDraft(draftId) }

    public suspend fun createPublishingSession(
        request: CreatePublishingSession, credential: SessionCredential, authorAccount: String,
    ): PublishingSession = PublicApiDtoCodec.decodePublishingSession(call(
        PublicApiOperation.CREATE_PUBLISHING_SESSION,
        body = PublicApiDtoCodec.encodeCreatePublishingSession(request),
        credential = credential, authorAccount = authorAccount,
    )).also { if (it.workId != request.workId) throw InvalidPublicApiPayload() }

    public suspend fun renewPublishingSession(
        sessionId: String, credential: SessionCredential, authorAccount: String,
    ): PublishingSession = PublicApiDtoCodec.decodePublishingSession(call(
        PublicApiOperation.RENEW_PUBLISHING_SESSION,
        path = publishingSessionPath(sessionId), body = "{}",
        credential = credential, authorAccount = authorAccount,
    )).also { if (it.id != sessionId) throw InvalidPublicApiPayload() }

    public suspend fun discardPublishingSession(
        sessionId: String, request: DiscardPublishingSession, credential: SessionCredential, authorAccount: String,
    ): Boolean = PublicApiDtoCodec.decodeDiscardedPublishingSession(call(
        PublicApiOperation.DISCARD_PUBLISHING_SESSION,
        path = publishingSessionPath(sessionId), body = PublicApiDtoCodec.encodeDiscardPublishingSession(request),
        credential = credential, authorAccount = authorAccount,
    )).discarded

    public suspend fun publishingDraftReadiness(
        draftId: String, request: PublishingReadinessCommand, credential: SessionCredential, authorAccount: String,
    ): PublishingReadiness = PublicApiDtoCodec.decodePublishingReadiness(call(
        PublicApiOperation.CHECK_PUBLISHING_DRAFT_READINESS,
        path = publishingDraftPath(draftId), body = PublicApiDtoCodec.encodePublishingReadiness(request),
        credential = credential, authorAccount = authorAccount,
    ))

    public suspend fun publishingSessionReadiness(
        sessionId: String, request: PublishingReadinessCommand, credential: SessionCredential, authorAccount: String,
    ): PublishingReadiness = PublicApiDtoCodec.decodePublishingReadiness(call(
        PublicApiOperation.CHECK_PUBLISHING_SESSION_READINESS,
        path = publishingSessionPath(sessionId), body = PublicApiDtoCodec.encodePublishingReadiness(request),
        credential = credential, authorAccount = authorAccount,
    ))

    public suspend fun submitWork(
        request: PublishingSubmissionCommand, credential: SessionCredential, authorAccount: String,
    ): PublishingSubmissionResult = PublicApiDtoCodec.decodePublishingSubmission(call(
        PublicApiOperation.SUBMIT_WORK, body = PublicApiDtoCodec.encodePublishingSubmission(request),
        credential = credential, authorAccount = authorAccount,
    )).also { if (it is WorkSubmissionReceipt && it.requestId != request.requestId) throw InvalidPublicApiPayload() }

    public suspend fun workSubmissionReceipt(requestId: String, credential: SessionCredential): WorkSubmissionReceipt {
        require(RequestIdentity.isValid(requestId))
        val result = PublicApiDtoCodec.decodeWorkSubmissionReceipt(call(
            PublicApiOperation.READ_WORK_SUBMISSION_RECEIPT,
            path = mapOf("requestId" to requestId), credential = credential,
        ))
        if (result.requestId != requestId) throw InvalidPublicApiPayload()
        return result
    }

    private fun publishingDraftPath(draftId: String): Map<String, String> {
        require(isPublishingDraftId(draftId))
        return mapOf("draftId" to draftId)
    }

    private fun publishingSessionPath(sessionId: String): Map<String, String> {
        require(isPublishingSessionId(sessionId))
        return mapOf("sessionId" to sessionId)
    }

    private fun PublishingDraft.requireDraft(expected: String): PublishingDraft {
        if (id != expected) throw InvalidPublicApiPayload()
        return this
    }

    public suspend fun registerStandardImage(
        request: RegisterStandardImage, credential: SessionCredential, authorAccount: String,
    ): PublishingMediaItem = PublicApiDtoCodec.decodePublishingMediaItem(call(
        PublicApiOperation.REGISTER_MEDIA_ITEM,
        body = PublicApiDtoCodec.encodeRegisterStandardImage(request), credential = credential, authorAccount = authorAccount,
    ))

    public suspend fun registerOriginalImage(
        request: RegisterOriginalImage, credential: SessionCredential, authorAccount: String,
    ): PublishingMediaItem = PublicApiDtoCodec.decodePublishingMediaItem(call(
        PublicApiOperation.REGISTER_MEDIA_ITEM,
        body = PublicApiDtoCodec.encodeRegisterOriginalImage(request), credential = credential, authorAccount = authorAccount,
    ))

    public suspend fun registerStandardLivePhoto(
        request: RegisterStandardLivePhoto, credential: SessionCredential, authorAccount: String,
    ): PublishingMediaItem = PublicApiDtoCodec.decodePublishingMediaItem(call(
        PublicApiOperation.REGISTER_MEDIA_ITEM,
        body = PublicApiDtoCodec.encodeRegisterStandardLivePhoto(request), credential = credential, authorAccount = authorAccount,
    ))

    public suspend fun registerOriginalMotionPhoto(
        request: RegisterOriginalMotionPhoto, credential: SessionCredential, authorAccount: String,
    ): PublishingMediaItem = PublicApiDtoCodec.decodePublishingMediaItem(call(
        PublicApiOperation.REGISTER_MEDIA_ITEM,
        body = PublicApiDtoCodec.encodeRegisterOriginalMotionPhoto(request), credential = credential, authorAccount = authorAccount,
    ))

    public suspend fun registerOriginalAppleLivePhoto(
        request: RegisterOriginalAppleLivePhoto, credential: SessionCredential, authorAccount: String,
    ): PublishingMediaItem = PublicApiDtoCodec.decodePublishingMediaItem(call(
        PublicApiOperation.REGISTER_MEDIA_ITEM,
        body = PublicApiDtoCodec.encodeRegisterOriginalAppleLivePhoto(request), credential = credential, authorAccount = authorAccount,
    ))

    public suspend fun publishingDirectCapabilities(credential: SessionCredential): PublishingDirectCapabilities =
        PublicApiDtoCodec.decodePublishingDirectCapabilities(call(
            PublicApiOperation.GET_PUBLISHING_DIRECT_CAPABILITIES, credential = credential,
        ))

    public suspend fun startPublishingDirectUpload(
        componentId: String, request: StartPublishingDirectUpload, credential: SessionCredential, authorAccount: String,
    ): PublishingDirectStatus = PublicApiDtoCodec.decodePublishingDirectStatus(call(
        PublicApiOperation.START_PUBLISHING_DIRECT_UPLOAD,
        path = publishingComponentPath(componentId), body = PublicApiDtoCodec.encodeStartPublishingDirectUpload(request),
        credential = credential, authorAccount = authorAccount,
    ))

    public suspend fun signPublishingDirectPart(
        componentId: String, request: SignPublishingDirectPart, credential: SessionCredential, authorAccount: String,
    ): PublishingSignedPart = PublicApiDtoCodec.decodePublishingSignedPart(call(
        PublicApiOperation.SIGN_PUBLISHING_DIRECT_PART,
        path = publishingComponentPath(componentId), body = PublicApiDtoCodec.encodeSignPublishingDirectPart(request),
        credential = credential, authorAccount = authorAccount,
    ))

    public suspend fun completePublishingDirectUpload(
        componentId: String, request: CompletePublishingDirectUpload, credential: SessionCredential, authorAccount: String,
    ): PublishingDirectStatus = PublicApiDtoCodec.decodePublishingDirectStatus(call(
        PublicApiOperation.COMPLETE_PUBLISHING_DIRECT_UPLOAD,
        path = publishingComponentPath(componentId), body = PublicApiDtoCodec.encodeCompletePublishingDirectUpload(request),
        credential = credential, authorAccount = authorAccount,
    ))

    private fun publishingComponentPath(componentId: String): Map<String, String> {
        require(isPublishingMediaComponentId(componentId))
        return mapOf("componentId" to componentId)
    }

    public suspend fun publishingMediaItem(itemId: String, credential: SessionCredential): PublishingMediaItem =
        PublicApiDtoCodec.decodePublishingMediaItem(call(
            PublicApiOperation.READ_MEDIA_ITEM,
            path = publishingItemPath(itemId), credential = credential,
        )).requirePublishingItem(itemId)

    public suspend fun publishingMediaProgress(itemId: String, credential: SessionCredential): PublishingMediaProgress =
        PublicApiDtoCodec.decodePublishingMediaProgress(call(
            PublicApiOperation.READ_MEDIA_ITEM_PROGRESS,
            path = publishingItemPath(itemId), credential = credential,
        )).also { it.item.requirePublishingItem(itemId) }

    public suspend fun cancelPublishingMedia(
        itemId: String, requestId: String, credential: SessionCredential, authorAccount: String,
    ): PublishingMediaItem = PublicApiDtoCodec.decodePublishingMediaItem(call(
        PublicApiOperation.CANCEL_MEDIA_ITEM,
        path = publishingItemPath(itemId), body = encodePublishingRequestId(requestId),
        credential = credential, authorAccount = authorAccount,
    )).requirePublishingItem(itemId)

    public suspend fun resetPublishingMedia(
        itemId: String, role: PublishingComponentRole, request: ResetPublishingComponent,
        credential: SessionCredential, authorAccount: String,
    ): PublishingMediaItem = PublicApiDtoCodec.decodePublishingMediaItem(call(
        PublicApiOperation.RESET_MEDIA_COMPONENT,
        path = publishingItemPath(itemId) + ("role" to requireNotNull(role.wire)),
        body = PublicApiDtoCodec.encodeResetPublishingComponent(request),
        credential = credential, authorAccount = authorAccount,
    )).requirePublishingItem(itemId)

    public suspend fun retryPublishingMediaProcessing(
        itemId: String, requestId: String, credential: SessionCredential, authorAccount: String,
    ): PublishingMediaProgress = PublicApiDtoCodec.decodePublishingMediaProgress(call(
        PublicApiOperation.RETRY_MEDIA_ITEM_PROCESSING,
        path = publishingItemPath(itemId), body = encodePublishingRequestId(requestId),
        credential = credential, authorAccount = authorAccount,
    )).also { it.item.requirePublishingItem(itemId) }

    /**
     * Streams one already registered component to its fixed Backend path. [open] must return
     * exactly the bytes declared during registration, and is closed after this attempt.
     */
    public suspend fun uploadPublishingMediaComponent(
        componentId: String, attemptId: String, length: Long,
        credential: SessionCredential, authorAccount: String,
        open: () -> InputStream, bytesSent: (Long) -> Unit = {},
    ): PublishingUploadReceipt {
        require(isPublishingMediaComponentId(componentId) && RequestIdentity.isValid(attemptId))
        require(length in 1..MAX_SAFE_INTEGER)
        return PublicApiDtoCodec.decodePublishingUploadReceipt(call(
            PublicApiOperation.UPLOAD_MEDIA_COMPONENT,
            path = mapOf("componentId" to componentId), credential = credential, authorAccount = authorAccount,
            publishingUpload = PublishingUploadStream(length, open, bytesSent), uploadAttempt = attemptId,
        )).also {
            if (it.componentId != componentId || it.receivedBytes != length) throw InvalidPublicApiPayload()
        }
    }

    private fun encodePublishingRequestId(id: String): String =
        PublicApiDtoCodec.encodeDiscardPublishingSession(DiscardPublishingSession(id))

    private fun publishingItemPath(id: String): Map<String, String> {
        require(isPublishingMediaItemId(id))
        return mapOf("itemId" to id)
    }

    private fun PublishingMediaItem.requirePublishingItem(expected: String): PublishingMediaItem {
        if (id != expected) throw InvalidPublicApiPayload()
        return this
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
        canonicalDiscussionImages: Boolean = false,
        appealCredential: AppealCredential? = null,
        publishingUpload: PublishingUploadStream? = null,
        uploadAttempt: String? = null,
        validator: String? = null,
        onManifest: ((Int, String?) -> Unit)? = null,
        onSuccess: ((Int) -> Unit)? = null,
    ): String {
        check(!operation.isImageRead && !operation.isEventStream && !operation.isBinaryRead)
        check(body == null || upload == null)
        check((upload != null) == (requestId != null))
        check((publishingUpload != null) == (operation == PublicApiOperation.UPLOAD_MEDIA_COMPONENT))
        check((publishingUpload != null) == (uploadAttempt != null))
        check(publishingUpload == null || (upload == null && body == null))
        check(appealCredential == null || operation.acceptsAppealCredential)
        check(credential == null || (appealCredential == null && !operation.isRestrictedAppealOnly))
        val bearer = credential?.value ?: appealCredential?.value
        when (operation.security) {
            SessionSecurity.NONE -> check(bearer == null)
            SessionSecurity.OPTIONAL -> Unit
            SessionSecurity.REQUIRED -> checkNotNull(bearer)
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
            val finalizingPartUpload = operation == PublicApiOperation.COMPLETE_PUBLISHING_DIRECT_UPLOAD
            val transport = if (publishingUpload == null && !finalizingPartUpload) client
                else publishingTransferClient?.invoke() ?: client
            transport.request(target) {
                method = HttpMethod.parse(operation.method)
                accept(ContentType.Application.Json)
                validator?.let { header("If-None-Match", it) }
                timeout {
                    connectTimeoutMillis = 5_000
                    requestTimeoutMillis = when {
                        publishingUpload != null -> HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                        finalizingPartUpload -> 150_000
                        else -> 15_000
                    }
                    socketTimeoutMillis = if (publishingUpload != null || finalizingPartUpload) 120_000 else 10_000
                }
                bearer?.let { bearerAuth(it) }
                authorAccount?.let { header(AUTHOR_ASSERTION_HEADER, it) }
                if (canonicalDiscussionImages) header("x-yoyi-comment-images", "1")
                for ((key, value) in query) {
                    if (value != null) parameter(key, value)
                }
                if (body != null) {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
                if (publishingUpload != null) {
                    header("x-upload-attempt", uploadAttempt)
                    setBody(publishingUpload)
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
        onManifest?.invoke(response.status.value, response.headers["ETag"])
        if (validator != null && response.status.value == 304) return ""
        if (!response.status.isSuccess()) {
            val error = try {
                PublicApiDtoCodec.decodeError(text).error
            } catch (_: InvalidPublicApiPayload) {
                null
            }
            throw PublicApiFailure(response.status.value, error)
        }
        if (!operation.acceptsSuccessStatus(response.status.value)) throw InvalidPublicApiPayload()
        onSuccess?.invoke(response.status.value)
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
