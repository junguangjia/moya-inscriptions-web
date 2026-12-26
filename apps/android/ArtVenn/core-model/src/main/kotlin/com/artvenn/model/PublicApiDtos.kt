package com.artvenn.model

import java.net.URI
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialInfo
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

public object PublicApiContract {
    public const val version: String = "1.0.0"
}

/**
 * Marks the property that decides whether a list item is readable. A list item
 * whose marked enum value, or a marked object's marked value, is unfamiliar is
 * omitted from its list (D24).
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
public annotation class OmitItemWhenUnknown

/**
 * Marks an optional property whose explicit null differs from its absence, so
 * the projection keeps the null instead of dropping it. The property's
 * serializer must accept null (D24 otherwise reads an optional null as absent).
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
public annotation class KeepExplicitNull

/** Preserve an unfamiliar health status without treating it as OK. */
@Serializable
public enum class HealthStatus {
    @SerialName("ok") OK,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class HealthResponse(public val status: HealthStatus)

/** Omit Catalog items with unfamiliar kinds. Only known kinds may be sent as query filters. */
@Serializable
public enum class CatalogKind(public val queryValue: String) {
    @SerialName("inscription") INSCRIPTION("inscription"),
    @SerialName("calligraphy") CALLIGRAPHY("calligraphy"),
}

@Serializable
public data class CatalogPage(
    public val items: List<CatalogSummary>,
    public val total: Long,
    public val page: Long,
    public val pageSize: Int,
    public val totalPages: Long,
)

@Serializable
public data class CatalogSummary(
    public val id: String,
    @OmitItemWhenUnknown public val kind: CatalogKind,
    public val title: String,
    public val aliases: List<String>,
    public val periodLabel: String? = null,
    public val province: String? = null,
    public val representativeMedia: CatalogMedia? = null,
    public val summary: String? = null,
)

/** Expose an unfamiliar representative-media kind for generic presentation. */
@Serializable
public enum class MediaKind {
    @SerialName("image") IMAGE,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class CatalogMedia(
    public val id: String,
    public val kind: MediaKind,
    public val src: String,
    public val alt: String,
    public val width: Long,
    public val height: Long,
    public val placeholderColor: String? = null,
    public val renditions: List<CatalogRendition>? = null,
) {
    init {
        src.requireHttpUri()
    }
}

/** Preserve the rendition when its format hint is unfamiliar. */
@Serializable
public enum class CatalogRenditionType {
    @SerialName("image/jpeg") JPEG,
    @SerialName("image/webp") WEBP,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class CatalogRendition(
    public val src: String,
    public val width: Int,
    public val height: Int,
    public val contentType: CatalogRenditionType,
) {
    init {
        src.requireHttpUri()
    }
}

/** Route unrecognized codes to the generic error presentation. */
@Serializable
public enum class ApiErrorCode {
    CONFLICT,
    INVALID_QUERY,
    INVALID_INPUT,
    ITEM_NOT_FOUND,
    UNAUTHENTICATED,
    ACCESS_RESTRICTED,
    SERVICE_UNAVAILABLE,
    INTERNAL_ERROR,
    @SerialName(UNKNOWN_WIRE_VALUE) UNKNOWN,
}

@Serializable
public data class ApiErrorResponse(public val error: ApiError)

/** The published error envelope. For auth operations [message] is the machine reason (for example `AUTH_UNAUTHENTICATED`). */
@Serializable
public data class ApiError(
    public val code: ApiErrorCode,
    public val message: String,
    public val requestId: String,
)

public class InvalidPublicApiPayload : IllegalArgumentException("Invalid Public API payload")

public object PublicApiDtoCodec {
    private val writer = Json { explicitNulls = false; encodeDefaults = true }

    public fun decodeHealth(body: String): HealthResponse = decode(body, HealthResponse.serializer())

    public fun decodeCatalog(body: String): CatalogPage = decode(body, CatalogPage.serializer())

    public fun decodeCatalogSearch(body: String): CatalogSearchPage = decode(body, CatalogSearchPage.serializer())

    public fun decodeCatalogDetail(body: String): CatalogDetail = decode(body, CatalogDetail.serializer())

    public fun decodeContentCard(body: String): ContentCard = decode(body, ContentCard.serializer())

    public fun decodeDiscovery(body: String): DiscoveryPage = decode(body, DiscoveryPage.serializer())

    public fun decodeCatalogFilterOptions(body: String): CatalogFilterOptions =
        decode(body, CatalogFilterOptions.serializer())

    public fun encodeCatalogFilters(filters: CatalogFilters): String =
        writer.encodeToString(CatalogFilters.serializer(), filters)

    public fun decodeDiscoverQueue(body: String): DiscoverQueuePage = decode(body, DiscoverQueuePage.serializer())

    public fun decodeInterestOptions(body: String): DiscoverInterestOptions =
        decode(body, DiscoverInterestOptions.serializer())

    public fun decodeAuthor(body: String): AuthorProfile = decode(body, AuthorProfile.serializer())

    public fun decodeAuthorBadge(body: String): AuthorBadge = decode(body, AuthorBadge.serializer())

    public fun decodeAuthorWorkCards(body: String): AuthorWorkCardPage =
        decode(body, AuthorWorkCardPage.serializer())

    public fun decodeAuthorWorks(body: String): WorkPage = decode(body, WorkPage.serializer())

    public fun decodeContentCollection(body: String): ContentCollectionPage =
        decode(body, ContentCollectionPage.serializer())

    public fun decodeAuthorPeople(body: String): AuthorPeoplePage = decode(body, AuthorPeoplePage.serializer())

    public fun decodeWork(body: String): UserWork = decode(body, UserWork.serializer())

    public fun decodeContentState(body: String): ContentState = decode(body, ContentState.serializer())

    public fun decodeProductAccess(body: String): ProductAccess = decode(body, ProductAccess.serializer())

    public fun decodeError(body: String): ApiErrorResponse = decode(body, ApiErrorResponse.serializer())

    public fun encodeDiscoverQueueRequest(request: DiscoverQueueRequest): String =
        writer.encodeToString(DiscoverQueueRequest.serializer(), request)

    // A2b auth (#468).

    public fun decodeAuthCapabilities(body: String): AuthCapabilities = decode(body, AuthCapabilities.serializer())

    public fun decodeChallengeAccepted(body: String): AuthChallengeAccepted =
        decode(body, AuthChallengeAccepted.serializer())

    /** Choose the variant by `outcome`; an unfamiliar outcome is [AuthVerifyResult.Unknown]. */
    public fun decodeVerifyResult(body: String): AuthVerifyResult = sanitized {
        val json = Json.parseToJsonElement(body)
        require(json is JsonObject)
        val outcome = json["outcome"]
        require(outcome is JsonPrimitive && outcome.isString)
        val variant = AuthVerifyResult.outcomes[outcome.content] ?: return@sanitized AuthVerifyResult.Unknown
        Json.decodeFromJsonElement(variant, json.forReading(variant.descriptor))
    }

    public fun decodeSessionResult(body: String): AuthSessionResult = decode(body, AuthSessionResult.serializer())

    public fun decodePasswordResetResult(body: String): AuthPasswordResetResult =
        decode(body, AuthPasswordResetResult.serializer())

    public fun decodeFactorUpdated(body: String): AuthFactorUpdated = decode(body, AuthFactorUpdated.serializer())

    public fun decodeAccountSecurity(body: String): AuthAccountSecurity = decode(body, AuthAccountSecurity.serializer())

    public fun decodeCurrentUser(body: String): PublicUserProfile = decode(body, PublicUserProfile.serializer())

    public fun encodeChallengeRequest(request: AuthChallengeRequest): String =
        writer.encodeToString(AuthChallengeRequest.serializer(), request)

    public fun encodeVerifyRequest(request: AuthVerifyRequest): String =
        writer.encodeToString(AuthVerifyRequest.serializer(), request)

    public fun encodePasswordLoginRequest(request: AuthPasswordLoginRequest): String =
        writer.encodeToString(AuthPasswordLoginRequest.serializer(), request)

    public fun encodeRegistrationRequest(request: AuthRegistrationRequest): String =
        writer.encodeToString(AuthRegistrationRequest.serializer(), request)

    public fun encodePasswordResetRequest(request: AuthPasswordResetRequest): String =
        writer.encodeToString(AuthPasswordResetRequest.serializer(), request)

    public fun encodeFactorCompleteRequest(request: AuthFactorCompleteRequest): String =
        writer.encodeToString(AuthFactorCompleteRequest.serializer(), request)

    public fun encodeUnlinkRequest(request: AuthUnlinkRequest): String =
        writer.encodeToString(AuthUnlinkRequest.serializer(), request)

    // A2b community commands.

    public fun decodeSaved(body: String): SavedResult = decode(body, SavedResult.serializer())

    public fun decodeGuestFavoriteMerge(body: String): GuestFavoriteMergeResult =
        decode(body, GuestFavoriteMergeResult.serializer())

    public fun decodeAvatarUpdate(body: String): AvatarUpdateResult = decode(body, AvatarUpdateResult.serializer())

    public fun decodeUploadedMedia(body: String): UploadedMedia = decode(body, UploadedMedia.serializer())

    public fun encodeContentRelationUpdate(request: ContentRelationUpdate): String =
        writer.encodeToString(ContentRelationUpdate.serializer(), request)

    public fun encodeRelationshipUpdate(request: RelationshipUpdate): String =
        writer.encodeToString(RelationshipUpdate.serializer(), request)

    public fun encodeGuestFavoriteMerge(request: GuestFavoriteMerge): String =
        writer.encodeToString(GuestFavoriteMerge.serializer(), request)

    public fun encodePrivacyUpdate(request: PrivacyUpdate): String =
        writer.encodeToString(PrivacyUpdate.serializer(), request)

    public fun encodeProfileUpdate(request: ProfileUpdate): String =
        writer.encodeToString(ProfileUpdate.serializer(), request)

    public fun encodeAvatarUpdate(request: AvatarUpdate): String =
        writer.encodeToString(AvatarUpdate.serializer(), request)

    /** The published body requires `mediaId`, so a removal writes an explicit null. */
    public fun encodeBackgroundUpdate(request: BackgroundUpdate): String =
        nullWriter.encodeToString(BackgroundUpdate.serializer(), request)

    public fun decodeCatalogCommentPage(body: String): CatalogCommentPage =
        decode(body, CatalogCommentPage.serializer())

    public fun decodeCatalogCommentReplyPage(body: String): CatalogCommentReplyPage =
        decode(body, CatalogCommentReplyPage.serializer())

    public fun decodeCatalogComment(body: String): CatalogComment =
        decode(body, CatalogComment.serializer())

    public fun decodeCatalogCommentReply(body: String): CatalogCommentReply =
        decode(body, CatalogCommentReply.serializer())

    public fun decodeDiscussionPage(body: String): DiscussionPage = decode(body, DiscussionPage.serializer())

    public fun decodeDiscussionReplyPage(body: String): DiscussionReplyPage =
        decode(body, DiscussionReplyPage.serializer())

    public fun decodeDiscussionLocation(body: String): DiscussionLocation =
        decode(body, DiscussionLocation.serializer())

    public fun decodeDiscussionSubmitResult(body: String): DiscussionSubmitResult =
        decode(body, DiscussionSubmitResult.serializer())

    public fun decodeMentionLookupPage(body: String): MentionLookupPage = decode(body, MentionLookupPage.serializer())

    public fun encodeDiscussionCreate(request: DiscussionCreateRequest): String =
        writer.encodeToString(DiscussionCreateRequest.serializer(), request)

    public fun encodeDiscussionReply(request: DiscussionReplyRequest): String =
        writer.encodeToString(DiscussionReplyRequest.serializer(), request)

    public fun encodeCommentLikeUpdate(request: CommentLikeUpdate): String =
        writer.encodeToString(CommentLikeUpdate.serializer(), request)

    public fun encodeDiscussionDelete(requestId: String): String =
        writer.encodeToString(DiscussionDeleteRequest.serializer(), DiscussionDeleteRequest(requestId))

    public fun decodeDiscussionDeleted(body: String) {
        decode(body, DiscussionDeleted.serializer())
    }

    // A3: direct messages. Keep this inside PublicApiDtoCodec so the ordinary
    // D24 projection and sanitized decoding apply to all private responses.
    public fun decodeDirectConversationPage(body: String): DirectConversationPage =
        decode(body, DirectConversationPage.serializer())

    public fun decodeDirectConversationLookup(body: String): DirectConversationLookup =
        decode(body, DirectConversationLookup.serializer())

    public fun decodeDirectConversation(body: String): DirectConversation =
        decode(body, DirectConversation.serializer())

    public fun decodeDirectMessagePage(body: String): DirectMessagePage =
        decode(body, DirectMessagePage.serializer())

    public fun decodeDirectMessage(body: String): DirectMessage =
        decode(body, DirectMessage.serializer())

    public fun decodeDirectMessageUnread(body: String): DirectMessageUnread =
        decode(body, DirectMessageUnread.serializer())

    public fun encodeSendDirectMessage(request: SendDirectMessageCommand): String =
        writer.encodeToString(SendDirectMessageCommand.serializer(), request)

    public fun encodeDirectMessageRead(request: DirectMessageReadCommand): String =
        writer.encodeToString(DirectMessageReadCommand.serializer(), request)

    public fun encodeDirectConversationAction(request: DirectConversationActionCommand): String =
        writer.encodeToString(DirectConversationActionCommand.serializer(), request)

    public fun decodeThreadPage(body: String): ThreadPage = decode(body, ThreadPage.serializer())

    public fun decodeThreadSummary(body: String): ThreadSummary = decode(body, ThreadSummary.serializer())

    public fun decodeThreadReadResult(body: String): ThreadReadResult = decode(body, ThreadReadResult.serializer())

    public fun encodeProposeThread(request: ProposeThreadCommand): String =
        writer.encodeToString(ProposeThreadCommand.serializer(), request)

    public fun decodeNotificationPage(body: String): NotificationPage = decode(body, NotificationPage.serializer())

    public fun decodeNotificationReadResult(body: String): NotificationReadResult =
        decode(body, NotificationReadResult.serializer())

    public fun encodeNotificationRead(request: NotificationReadCommand): String {
        val body = writer.encodeToString(NotificationReadCommand.serializer(), request)
        require(body.encodeToByteArray().size <= 4_096)
        return body
    }


    public fun encodeSubmitFeedback(request: SubmitFeedbackRequest): String =
        writer.encodeToString(SubmitFeedbackRequest.serializer(), request)

    public fun decodeFeedbackReceipt(body: String): FeedbackReceipt = decode(body, FeedbackReceipt.serializer())

    public fun encodeAccountDeletion(request: AuthAccountDeletionRequest): String =
        writer.encodeToString(AuthAccountDeletionRequest.serializer(), request)

    public fun decodeAccountDeletion(body: String): AuthAccountDeletionResult =
        decode(body, AuthAccountDeletionResult.serializer())

    public fun decodeCommunityReport(body: String): CommunityReport = decode(body, CommunityReport.serializer())

    public fun decodeCommunityReportPage(body: String): CommunityReportPage =
        decode(body, CommunityReportPage.serializer())

    public fun decodeCommunityReportingDecisionPage(body: String): CommunityReportingDecisionPage =
        decode(body, CommunityReportingDecisionPage.serializer())

    public fun decodeCommunityReportingInbox(body: String): CommunityReportingInbox =
        decode(body, CommunityReportingInbox.serializer())

    public fun decodeReportingReadResult(body: String): ReportingReadResult = decode(body, ReportingReadResult.serializer())

    public fun decodeOwnComments(body: String): OwnCommentPage = decode(body, OwnCommentPage.serializer())

    public fun encodeCreateReport(request: CreateCommunityReportRequest): String =
        boundedReportingJson(writer.encodeToString(CreateCommunityReportRequest.serializer(), request))

    public fun encodeReportMaterial(request: CommunityReportMaterialRequest): String =
        boundedReportingJson(writer.encodeToString(CommunityReportMaterialRequest.serializer(), request))

    public fun encodeReportEvidenceUpload(request: CommunityReportEvidenceUploadRequest): String =
        writer.encodeToString(ReportEvidenceUploadWire.serializer(), request.wire()).also {
            // The Base64 value from the bounded factory is ASCII. The remaining
            // fields have bounded lengths and keep the body under 12 MiB.
            require(it.length <= 12 * 1024 * 1024)
        }

    public fun decodeCommunityReportEvidence(body: String): CommunityReportEvidence =
        decode(body, CommunityReportEvidence.serializer())

    public fun decodeCommunityReportingDecision(body: String): CommunityReportingDecision =
        decode(body, CommunityReportingDecision.serializer())

    private fun boundedReportingJson(body: String): String {
        require(body.encodeToByteArray().size <= 64 * 1024)
        return body
    }

    public fun decodeAppealSignInResult(body: String): AppealSignInResult =
        decode(body, AppealSignInResult.serializer())

    public fun decodeOwnAppealSession(body: String): CommunityAppealSession =
        decode(body, CommunityAppealSession.serializer())

    public fun encodeCommunityReportAppeal(request: CommunityReportAppealRequest): String {
        val body = writer.encodeToString(CommunityReportAppealRequest.serializer(), request)
        require(body.encodeToByteArray().size <= 65_536)
        return body
    }


    public fun decodeTimelineManifest(body: String): TimelineManifest = decode(body, TimelineManifest.serializer())
    public fun decodeTimeline(body: String): Timeline = decode(body, Timeline.serializer())
    public fun decodeTimelinePostCounts(body: String): TimelinePostCounts =
        decode(body, TimelinePostCounts.serializer())
    public fun decodeContentTimelineEntry(body: String): ContentTimelineEntry =
        decode(body, ContentTimelineEntry.serializer())
    public fun decodeCatalogZoomBlocks(body: String): CatalogZoomBlocks = sanitized {
        decode(body, CatalogZoomBlocksWire.serializer()).toBlocks()
    }
    public fun decodeArticlePage(body: String): ArticlePage = decode(body, ArticlePage.serializer())

    public fun decodePublishedArticleDetail(body: String): PublishedArticleDetail = sanitized {
        val objectBody = Json.parseToJsonElement(body) as? JsonObject ?: throw InvalidPublicApiPayload()
        val detail = decode(body, PublishedArticleDetail.serializer())
        val document = objectBody["document"]?.takeUnless { it == JsonNull }?.let(::readPublishedArticleDocument)
        val resolutions = objectBody["resolvedReferences"]?.takeUnless { it == JsonNull }?.let(::readPublishedArticleResolutions)
        if (document == null) {
            require(detail.sections.isNotEmpty() && resolutions == null)
        } else {
            require(detail.sections.isEmpty() && resolutions != null)
        }
        detail.copy(document = document, resolvedReferences = resolutions.orEmpty())
    }

    public fun decodeArticleCollectionPage(body: String): ArticleCollectionPage =
        decode(body, ArticleCollectionPage.serializer())

    public fun decodePublishedArticleCollectionDetail(body: String): PublishedArticleCollectionDetail = sanitized {
        val value = Json.parseToJsonElement(body) as? JsonObject ?: throw InvalidPublicApiPayload()
        val details = decode(body, PublishedArticleCollectionDetail.serializer())
        val members = readPublishedArticleCollectionsMembers(value["members"] ?: throw InvalidPublicApiPayload())
        details.copy(members = members)
    }
    // Required nulls are part of the publishing commands; optional fields keep their defaults omitted.
    private val publishingWriter = Json { explicitNulls = true; encodeDefaults = false }

    public fun encodeNewPublishingDraft(request: NewPublishingDraft): String =
        boundedPublishingBody(publishingWriter.encodeToString(NewPublishingDraft.serializer(), request))

    public fun encodeSavePublishingDraft(request: SavePublishingDraft): String =
        boundedPublishingBody(publishingWriter.encodeToString(SavePublishingDraft.serializer(), request))

    public fun encodeDeletePublishingDraft(request: DeletePublishingDraft): String =
        publishingWriter.encodeToString(DeletePublishingDraft.serializer(), request)

    public fun encodeCreatePublishingSession(request: CreatePublishingSession): String =
        publishingWriter.encodeToString(CreatePublishingSession.serializer(), request)

    public fun encodeDiscardPublishingSession(request: DiscardPublishingSession): String =
        publishingWriter.encodeToString(DiscardPublishingSession.serializer(), request)

    public fun encodePublishingReadiness(request: PublishingReadinessCommand): String =
        boundedPublishingBody(publishingWriter.encodeToString(PublishingReadinessCommand.serializer(), request))

    public fun encodePublishingSubmission(request: PublishingSubmissionCommand): String =
        boundedPublishingBody(publishingWriter.encodeToString(PublishingSubmissionCommand.serializer(), request))

    private fun boundedPublishingBody(body: String): String {
        require(body.encodeToByteArray().size <= 100_000)
        return body
    }

    public fun decodePublishingLimits(body: String): PublishingLimits = decode(body, PublishingLimits.serializer())

    public fun decodePublishingSnapshotPage(body: String): PublishingSnapshotPage =
        decode(body, PublishingSnapshotPage.serializer())

    public fun encodeResolvePublishingConflict(request: ResolvePublishingConflict): String =
        publishingWriter.encodeToString(ResolvePublishingConflict.serializer(), request)

    public fun encodeRestorePublishingSnapshot(request: RestorePublishingSnapshot): String =
        publishingWriter.encodeToString(RestorePublishingSnapshot.serializer(), request)

    public fun encodeOpenWorkEditDraft(request: OpenWorkEditDraft): String =
        publishingWriter.encodeToString(OpenWorkEditDraft.serializer(), request)

    public fun decodePublishingOpenedEditDraft(body: String): PublishingOpenedEditDraft =
        decode(body, PublishingOpenedEditDraft.serializer())

    public fun decodeEditablePublishedWork(body: String): EditablePublishedWork =
        decode(body, EditablePublishedWork.serializer())

    public fun encodeSetWorkTimelineEntry(request: SetWorkTimelineEntry): String =
        publishingWriter.encodeToString(SetWorkTimelineEntry.serializer(), request)

    public fun decodeWorkTimelineEntryUpdate(body: String): WorkTimelineEntryUpdate =
        decode(body, WorkTimelineEntryUpdate.serializer())

    public fun encodeSetWorkVisibility(request: SetWorkVisibility): String =
        publishingWriter.encodeToString(SetWorkVisibility.serializer(), request)

    public fun decodeWorkVisibilityUpdate(body: String): WorkVisibilityUpdate =
        decode(body, WorkVisibilityUpdate.serializer())


    public fun decodePublishingDraftPage(body: String): PublishingDraftPage = decode(body, PublishingDraftPage.serializer())

    public fun decodePublishingDraft(body: String): PublishingDraft = decode(body, PublishingDraft.serializer())

    public fun decodePublishingDraftDeletion(body: String): PublishingDraftDeletion =
        decode(body, PublishingDraftDeletion.serializer())

    public fun decodePublishingDraftSaveResult(body: String): PublishingDraftSaveResult =
        decode(body, PublishingDraftSaveResult.serializer())

    public fun decodePublishingSession(body: String): PublishingSession = decode(body, PublishingSession.serializer())

    public fun decodeDiscardedPublishingSession(body: String): DiscardedPublishingSession =
        decode(body, DiscardedPublishingSession.serializer())

    public fun decodePublishingReadiness(body: String): PublishingReadiness = decode(body, PublishingReadiness.serializer())

    public fun decodePublishingSubmission(body: String): PublishingSubmissionResult = sanitized {
        val value = Json.parseToJsonElement(body)
        val state = (value as? JsonObject)?.get("state") as? JsonPrimitive
        require(state?.isString == true)
        when (state?.content) {
            "confirmed" -> decodeWorkSubmissionReceipt(body)
            "not_ready" -> decode(body, PublishingNotReady.serializer())
            else -> throw InvalidPublicApiPayload()
        }
    }

    public fun decodeWorkSubmissionReceipt(body: String): WorkSubmissionReceipt = decode(body, WorkSubmissionReceipt.serializer())

    public fun encodeRegisterStandardImage(request: RegisterStandardImage): String =
        boundedPublishingBody(publishingWriter.encodeToString(
            WireRegisterStandard.serializer(),
            WireRegisterStandard(
                request.requestId, request.holder, PublishingItemKind.STATIC, PublishingQuality.STANDARD,
                "standard-image-v1", request.purpose,
                listOf(WireStandardComponent(request.byteSize, request.contentType, request.standardOutcome, "still")),
                metadata = clipboardPublishingMetadata(request.fromClipboard),
            ),
        ))

    public fun encodeRegisterOriginalImage(request: RegisterOriginalImage): String =
        boundedPublishingBody(publishingWriter.encodeToString(
            WireRegisterOriginal.serializer(),
            WireRegisterOriginal(
                request.requestId, request.holder, PublishingItemKind.STATIC, PublishingQuality.ORIGINAL,
                listOf(WireOriginalComponent("still", request.byteSize, request.contentType.wire)),
                metadata = clipboardPublishingMetadata(request.fromClipboard),
            ),
        ))

    public fun encodeRegisterStandardLivePhoto(request: RegisterStandardLivePhoto): String {
        val method = if (request.identifierSha256 == null) "motion-photo-container" else "apple-content-identifier"
        return boundedPublishingBody(publishingWriter.encodeToString(
            WireRegisterStandardLivePhoto.serializer(),
            WireRegisterStandardLivePhoto(
                request.requestId, request.holder, PublishingItemKind.LIVE, PublishingQuality.STANDARD, "standard-live-v1",
                listOf(
                    WireStandardLiveComponent("still", request.stillBytes, request.stillType.wire, request.stillOutcome),
                    WireStandardLiveComponent("motion", request.motionBytes, "video/mp4", StandardStillOutcome.OPTIMIZED),
                ),
                WireMotionPhotoPairing(method, request.stillTimeMs, request.identifierSha256),
            ),
        ))
    }

    public fun encodeRegisterOriginalMotionPhoto(request: RegisterOriginalMotionPhoto): String =
        boundedPublishingBody(publishingWriter.encodeToString(
            WireRegisterOriginal.serializer(),
            WireRegisterOriginal(
                request.requestId, request.holder, PublishingItemKind.LIVE, PublishingQuality.ORIGINAL,
                listOf(WireOriginalComponent("package", request.byteSize, request.contentType.wire)),
                clientPairing = WireMotionPhotoPairing("motion-photo-container", request.stillTimeMs),
            ),
        ))

    public fun encodeRegisterOriginalAppleLivePhoto(request: RegisterOriginalAppleLivePhoto): String =
        boundedPublishingBody(publishingWriter.encodeToString(
            WireRegisterOriginal.serializer(),
            WireRegisterOriginal(
                request.requestId, request.holder, PublishingItemKind.LIVE, PublishingQuality.ORIGINAL,
                listOf(
                    WireOriginalComponent("still", request.stillBytes, request.stillType.wire),
                    WireOriginalComponent("motion", request.motionBytes, request.motionType.wire),
                ),
                clientPairing = WireMotionPhotoPairing("apple-content-identifier", request.stillTimeMs, request.identifierSha256),
            ),
        ))

    private fun clipboardPublishingMetadata(fromClipboard: Boolean): WireClipboardMetadata? =
        if (fromClipboard) WireClipboardMetadata(
            WireClipboardProvenance("client", "android-image-decoder", "absent", "clipboard"), emptyMap(),
        ) else null

    public fun decodePublishingDirectCapabilities(body: String): PublishingDirectCapabilities =
        decode(body, PublishingDirectCapabilities.serializer())

    public fun encodeStartPublishingDirectUpload(request: StartPublishingDirectUpload): String =
        publishingWriter.encodeToString(StartPublishingDirectUpload.serializer(), request)

    public fun encodeSignPublishingDirectPart(request: SignPublishingDirectPart): String =
        publishingWriter.encodeToString(SignPublishingDirectPart.serializer(), request)

    public fun encodeCompletePublishingDirectUpload(request: CompletePublishingDirectUpload): String =
        publishingWriter.encodeToString(CompletePublishingDirectUpload.serializer(), request)

    public fun decodePublishingSignedPart(body: String): PublishingSignedPart =
        decode(body, PublishingSignedPart.serializer())

    public fun decodePublishingDirectStatus(body: String): PublishingDirectStatus = sanitized {
        val value = Json.parseToJsonElement(body) as? JsonObject ?: throw InvalidPublicApiPayload()
        val status = value["status"] as? JsonPrimitive
        require(status?.isString == true)
        val payload = JsonObject(value - "status").toString()
        when (status.content) {
            "open" -> decode(payload, PublishingDirectStatus.Open.serializer())
            "finalizing" -> decode(payload, PublishingDirectStatus.Finalizing.serializer())
            "committed" -> decode(payload, PublishingDirectStatus.Committed.serializer())
            else -> throw InvalidPublicApiPayload()
        }
    }

    public fun encodeResetPublishingComponent(request: ResetPublishingComponent): String =
        publishingWriter.encodeToString(ResetPublishingComponent.serializer(), request)

    public fun decodePublishingMediaItem(body: String): PublishingMediaItem = decode(body, PublishingMediaItem.serializer())

    public fun decodePublishingMediaProgress(body: String): PublishingMediaProgress = decode(body, PublishingMediaProgress.serializer())

    public fun decodePublishingUploadReceipt(body: String): PublishingUploadReceipt = decode(body, PublishingUploadReceipt.serializer())

    /** Decode any modeled type, for snapshots written by this client. */
    public fun <T> decodeWith(body: String, type: DeserializationStrategy<T>): T = decode(body, type)

    private val nullWriter = Json { explicitNulls = true; encodeDefaults = true }

    private fun <T> decode(body: String, type: DeserializationStrategy<T>): T = sanitized {
        val json = Json.parseToJsonElement(body)
        Json.decodeFromJsonElement(type, json.forReading(type.descriptor))
    }

    private inline fun <T> sanitized(block: () -> T): T {
        try {
            return block()
        } catch (_: IllegalArgumentException) {
            // Serialization failures can contain the original payload, including resolved media URLs
            // and credentials. DTO validation messages never name a value; they are dropped as well.
            throw InvalidPublicApiPayload()
        }
    }
}

private val PUBLISHED_OFFSET_DATE_TIME = Regex(
    """^[0-9]{4}-[0-9]{2}-[0-9]{2}T(?:[01][0-9]|2[0-3]):[0-5][0-9](?::[0-5][0-9](?:\.[0-9]+)?)?(?:Z|[+-](?:[01][0-9]|2[0-3]):[0-5][0-9])$""",
)

internal fun requirePublishedOffsetDateTime(value: String) {
    require(PUBLISHED_OFFSET_DATE_TIME.matches(value))
    try {
        java.time.LocalDate.parse(value.substring(0, 10))
    } catch (_: java.time.format.DateTimeParseException) {
        throw IllegalArgumentException("Malformed published date-time")
    }
}

internal const val UNKNOWN_WIRE_VALUE = "__unknown"

internal fun String.requireHttpUri() {
    val parsed = try {
        URI(this)
    } catch (_: java.net.URISyntaxException) {
        throw InvalidPublicApiPayload()
    }
    require(parsed.scheme.equals("https", ignoreCase = true) || parsed.scheme.equals("http", ignoreCase = true))
    require(parsed.rawAuthority?.isNotEmpty() == true)
}

/**
 * Project onto the DTO's wire shape before decoding. In particular, Kotlinx
 * accepts some quoted numbers, so check the primitive token type here.
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
private fun JsonElement.forReading(shape: SerialDescriptor): JsonElement {
    if (this == JsonNull) {
        require(shape.isNullable)
        return this
    }
    // These two opaque JSON values are validated by ArticleDraft and ArticleValidationIssue.
    // Recursively projecting a canonical document would discard fields on a subsequent save.
    if (shape == JsonObject.serializer().descriptor) return this as? JsonObject ?: throw InvalidPublicApiPayload()
    if (shape == JsonArray.serializer().descriptor) return this as? JsonArray ?: throw InvalidPublicApiPayload()
    return when (shape.kind) {
        StructureKind.CLASS -> {
            require(this is JsonObject)
            JsonObject(buildMap {
                for ((key, value) in this@forReading) {
                    val index = shape.getElementIndex(key)
                    if (index != CompositeDecoder.UNKNOWN_NAME &&
                        !(value == JsonNull && shape.isElementOptional(index) &&
                            shape.getElementAnnotations(index).none { it is KeepExplicitNull })
                    ) {
                        put(key, value.forReading(shape.getElementDescriptor(index)))
                    }
                }
            })
        }
        StructureKind.MAP -> {
            require(this is JsonObject && shape.getElementDescriptor(0).kind == PrimitiveKind.STRING)
            val valueShape = shape.getElementDescriptor(1)
            JsonObject(mapValues { (_, value) -> value.forReading(valueShape) })
        }
        StructureKind.LIST -> {
            require(this is JsonArray)
            val itemShape = shape.getElementDescriptor(0)
            JsonArray(filterNot { it.hasUnfamiliarDiscriminator(itemShape) }.map { it.forReading(itemShape) })
        }
        SerialKind.ENUM -> {
            require(this is JsonPrimitive && isString)
            if (shape.getElementIndex(content) != CompositeDecoder.UNKNOWN_NAME) {
                this
            } else {
                require(shape.getElementIndex(UNKNOWN_WIRE_VALUE) != CompositeDecoder.UNKNOWN_NAME)
                JsonPrimitive(UNKNOWN_WIRE_VALUE)
            }
        }
        PrimitiveKind.STRING -> {
            require(this is JsonPrimitive && isString)
            this
        }
        PrimitiveKind.INT, PrimitiveKind.LONG -> {
            require(this is JsonPrimitive && !isString && content.toLongOrNull() != null)
            this
        }
        PrimitiveKind.DOUBLE, PrimitiveKind.FLOAT -> {
            require(this is JsonPrimitive && !isString && content.toDoubleOrNull()?.isFinite() == true)
            this
        }
        PrimitiveKind.BOOLEAN -> {
            require(this is JsonPrimitive && !isString && (content == "true" || content == "false"))
            this
        }
        else -> throw InvalidPublicApiPayload()
    }
}

/** True when a marked discriminator holds a string value this client does not model. */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
private fun JsonElement.hasUnfamiliarDiscriminator(shape: SerialDescriptor): Boolean {
    if (this !is JsonObject || shape.kind != StructureKind.CLASS) return false
    for (index in 0 until shape.elementsCount) {
        if (shape.getElementAnnotations(index).none { it is OmitItemWhenUnknown }) continue
        val value = this[shape.getElementName(index)] ?: continue
        val element = shape.getElementDescriptor(index)
        val unfamiliar = when (element.kind) {
            SerialKind.ENUM -> value is JsonPrimitive && value.isString &&
                element.getElementIndex(value.content) == CompositeDecoder.UNKNOWN_NAME
            StructureKind.CLASS -> value.hasUnfamiliarDiscriminator(element)
            else -> false
        }
        if (unfamiliar) return true
    }
    return false
}
