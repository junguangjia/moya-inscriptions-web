package com.artvenn.model

/** How an operation declares the `session` security scheme (HTTP Bearer). */
public enum class SessionSecurity {
    /** No session is declared; the client never sends a credential. */
    NONE,

    /** Anonymous or a session; the client sends a credential only when the reader has one. */
    OPTIONAL,

    /** A session is required. */
    REQUIRED,
}

/**
 * Every published operation this client can call. The API client issues JSON
 * requests only through these entries, the image pipeline reaches the image
 * reads only through [MediaSources], and the compatibility test checks each
 * entry against the published document, including its [security], its
 * success statuses and whether it declares the optional `x-author-account`
 * assertion header ([acceptsAuthorAssertion]).
 */
public enum class PublicApiOperation(
    public val operationId: String,
    public val method: String,
    public val pathTemplate: String,
    public val security: SessionSecurity,
    public val successStatus: Int = 200,
    public val acceptsAuthorAssertion: Boolean = false,
    private val additionalSuccessStatus: Int? = null,
) {
    GET_HEALTH("getHealth", "GET", "/health", SessionSecurity.NONE),
    LIST_CATALOG("listCatalog", "GET", "/v1/catalog", SessionSecurity.NONE),
    SEARCH_CATALOG("searchCatalog", "GET", "/v1/catalog-search", SessionSecurity.NONE),
    GET_CATALOG("getCatalogById", "GET", "/v1/catalog/{catalogId}", SessionSecurity.NONE),
    READ_CONTENT_CARD("readContentCard", "GET", "/v1/community/content/{type}/{id}/card", SessionSecurity.OPTIONAL),
    DISCOVER_CONTENT("discoverContent", "GET", "/v1/community/discover", SessionSecurity.OPTIONAL),
    READ_FILTER_OPTIONS("readInscriptionFilterOptions", "GET", "/v1/community/filter-options", SessionSecurity.OPTIONAL),
    GET_DISCOVER_INTEREST_OPTIONS(
        "getDiscoverInterestOptions",
        "GET",
        "/v1/community/discover/interests",
        SessionSecurity.OPTIONAL,
    ),
    SERVE_DISCOVER_QUEUE("serveDiscoverQueue", "POST", "/v1/community/discover/queue", SessionSecurity.OPTIONAL),
    READ_PUBLISHING_MEDIA(
        "readPublishingMedia",
        "GET",
        "/v1/community/publishing/media/{itemId}/{variant}/{editKey}",
        SessionSecurity.OPTIONAL,
    ),
    READ_ELIGIBLE_OWNED_MEDIA("readEligibleOwnedMedia", "GET", "/v1/community/media/{mediaId}", SessionSecurity.OPTIONAL),
    READ_AUTHOR("readAuthor", "GET", "/v1/community/authors/{authorId}", SessionSecurity.OPTIONAL),
    READ_AUTHOR_WORKS("readAuthorWorks", "GET", "/v1/community/authors/{authorId}/works", SessionSecurity.OPTIONAL),
    READ_AUTHOR_FAVORITES(
        "readAuthorFavorites",
        "GET",
        "/v1/community/authors/{authorId}/favorites",
        SessionSecurity.OPTIONAL,
    ),
    READ_AUTHOR_LIKES("readAuthorLikes", "GET", "/v1/community/authors/{authorId}/likes", SessionSecurity.OPTIONAL),
    READ_FOLLOWERS("readFollowers", "GET", "/v1/community/authors/{authorId}/followers", SessionSecurity.OPTIONAL),
    READ_FOLLOWING("readFollowing", "GET", "/v1/community/authors/{authorId}/following", SessionSecurity.OPTIONAL),
    READ_EXISTING_WORK("readExistingWork", "GET", "/v1/community/works/{workId}", SessionSecurity.OPTIONAL),
    READ_OWN_CONTENT_STATE(
        "readOwnContentState",
        "GET",
        "/v1/community/content/{type}/{id}/state",
        SessionSecurity.OPTIONAL,
    ),
    GET_PRODUCT_ACCESS("getProductAccess", "GET", "/v1/community/access", SessionSecurity.OPTIONAL),
    READ_PROFILE_MEDIA_RENDITION(
        "readProfileMediaRendition",
        "GET",
        "/v1/community/media/{mediaId}/{rendition}",
        SessionSecurity.OPTIONAL,
    ),

    // A2b: native sessions and auth (#468).
    GET_AUTH_CAPABILITIES("getAuthCapabilities", "GET", "/v1/community/auth/capabilities", SessionSecurity.NONE),
    CREATE_SIGN_IN_CHALLENGE("createSignInChallenge", "POST", "/v1/community/auth/challenges", SessionSecurity.OPTIONAL),
    VERIFY_SIGN_IN_CHALLENGE(
        "verifySignInChallenge",
        "POST",
        "/v1/community/auth/challenges/verify",
        SessionSecurity.NONE,
    ),
    PASSWORD_SIGN_IN("passwordSignIn", "POST", "/v1/community/auth/passwords/login", SessionSecurity.NONE),
    REGISTER_PUBLIC_ACCOUNT(
        "registerPublicAccount",
        "POST",
        "/v1/community/auth/registrations",
        SessionSecurity.NONE,
        successStatus = 201,
    ),
    RESET_PUBLIC_ACCOUNT_PASSWORD(
        "resetPublicAccountPassword",
        "POST",
        "/v1/community/auth/passwords/reset",
        SessionSecurity.NONE,
    ),
    COMPLETE_AUTH_FACTOR("completeAuthFactor", "POST", "/v1/community/auth/factors/complete", SessionSecurity.REQUIRED),
    UNLINK_AUTH_FACTOR("unlinkAuthFactor", "POST", "/v1/community/auth/factors/unlink", SessionSecurity.REQUIRED),
    GET_AUTH_ACCOUNT_SECURITY("getAuthAccountSecurity", "GET", "/v1/community/auth/account", SessionSecurity.REQUIRED),
    SIGN_OUT_PUBLIC_SESSION(
        "signOutPublicSession",
        "POST",
        "/v1/community/auth/sign-out",
        SessionSecurity.REQUIRED,
        successStatus = 204,
        acceptsAuthorAssertion = true,
    ),
    GET_CURRENT_USER("getCurrentUser", "GET", "/v1/me", SessionSecurity.REQUIRED),

    // A2b: community commands and the own blocked list.
    SET_CONTENT_LIKE(
        "setContentLike",
        "POST",
        "/v1/community/content/like",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    SET_CONTENT_FAVORITE(
        "setContentFavorite",
        "POST",
        "/v1/community/content/favorite",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    SET_FOLLOWING(
        "setFollowing",
        "POST",
        "/v1/community/relationships/follow",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    SET_BLOCKING(
        "setBlocking",
        "POST",
        "/v1/community/relationships/block",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    MERGE_GUEST_FAVORITES(
        "mergeGuestFavorites",
        "POST",
        "/v1/community/favorites/merge",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    UPDATE_OWN_PRIVACY(
        "updateOwnPrivacy",
        "POST",
        "/v1/community/me/privacy",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    UPDATE_OWN_PROFILE(
        "updateOwnProfile",
        "POST",
        "/v1/community/me/profile",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    CHANGE_OWN_AVATAR(
        "changeOwnAvatar",
        "POST",
        "/v1/community/me/avatar",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    CHANGE_OWN_BACKGROUND(
        "changeOwnBackground",
        "POST",
        "/v1/community/me/background",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    UPLOAD_OWNED_MEDIA(
        "uploadOwnedMedia",
        "POST",
        "/v1/community/media",
        SessionSecurity.REQUIRED,
        successStatus = 201,
        acceptsAuthorAssertion = true,
    ),
    READ_OWN_BLOCKS(
        "readOwnBlocks",
        "GET",
        "/v1/community/me/blocks",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),

    // A3: discussion reads, mutations and mentions (B2).
    READ_DISCUSSION("readDiscussion", "GET", "/v1/community/discussion/{type}/{id}", SessionSecurity.OPTIONAL),
    READ_DISCUSSION_REPLIES(
        "readDiscussionReplies",
        "GET",
        "/v1/community/discussion/{type}/{id}/replies/{rootId}",
        SessionSecurity.OPTIONAL,
    ),
    LOCATE_OWN_DISCUSSION(
        "locateOwnDiscussion",
        "GET",
        "/v1/community/discussion/{type}/{id}/locate/{commentId}",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    SUBMIT_DISCUSSION(
        "submitDiscussion",
        "POST",
        "/v1/community/discussion/{type}/{id}",
        SessionSecurity.REQUIRED,
        successStatus = 201,
        acceptsAuthorAssertion = true,
    ),
    SUBMIT_DISCUSSION_REPLY(
        "submitDiscussionReply",
        "POST",
        "/v1/community/discussion/{type}/{id}/replies/{rootId}",
        SessionSecurity.REQUIRED,
        successStatus = 201,
        acceptsAuthorAssertion = true,
    ),
    DELETE_OWN_COMMENT_BRANCH(
        "deleteOwnCommentBranch",
        "DELETE",
        "/v1/community/discussion/items/{commentId}/branch",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    SET_COMMENT_LIKE(
        "setCommentLike",
        "POST",
        "/v1/community/discussion/items/{commentId}/like",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    LOOKUP_MENTION_PEOPLE(
        "lookupMentionPeople",
        "GET",
        "/v1/community/mentions",
        SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),

    // A3: Catalog comment compatibility routes, including the moderation status.
    LIST_CATALOG_COMMENTS(
        "listCatalogComments", "GET", "/v1/catalog/{catalogId}/comments", SessionSecurity.NONE,
    ),
    LIST_CATALOG_COMMENT_REPLIES(
        "listCatalogCommentReplies", "GET", "/v1/catalog/{catalogId}/comments/{commentId}/replies", SessionSecurity.NONE,
    ),
    CREATE_CATALOG_COMMENT(
        "createCatalogComment", "POST", "/v1/catalog/{catalogId}/comments", SessionSecurity.REQUIRED,
        successStatus = 201, additionalSuccessStatus = 202,
    ),
    CREATE_CATALOG_COMMENT_REPLY(
        "createCatalogCommentReply", "POST", "/v1/catalog/{catalogId}/comments/{commentId}/replies",
        SessionSecurity.REQUIRED, successStatus = 201, additionalSuccessStatus = 202,
    ),

    // A3: private conversations and observed read state (B2).
    LIST_DIRECT_CONVERSATIONS(
        "listDirectConversations", "GET", "/v1/community/messages",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    SEND_DIRECT_MESSAGE(
        "sendDirectMessage", "POST", "/v1/community/messages",
        SessionSecurity.REQUIRED, successStatus = 201, acceptsAuthorAssertion = true,
    ),
    // Keep the explicit unread GET above {conversationId} for the contract test's route matcher.
    READ_DIRECT_MESSAGE_UNREAD(
        "readDirectMessageUnread", "GET", "/v1/community/messages/unread",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    FIND_DIRECT_CONVERSATION_WITH(
        "findDirectConversationWith", "GET", "/v1/community/messages/with/{authorId}",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    READ_DIRECT_CONVERSATION(
        "readDirectConversation", "GET", "/v1/community/messages/{conversationId}",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    HIDE_DIRECT_CONVERSATION(
        "hideDirectConversation", "POST", "/v1/community/messages/{conversationId}/hide",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    UNHIDE_DIRECT_CONVERSATION(
        "unhideDirectConversation", "POST", "/v1/community/messages/{conversationId}/unhide",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    MUTE_DIRECT_CONVERSATION(
        "muteDirectConversation", "POST", "/v1/community/messages/{conversationId}/mute",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    UNMUTE_DIRECT_CONVERSATION(
        "unmuteDirectConversation", "POST", "/v1/community/messages/{conversationId}/unmute",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    READ_DIRECT_MESSAGES_UP_TO(
        "readDirectMessagesUpTo", "POST", "/v1/community/messages/{conversationId}/read",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),

    // A3: discussion threads (B2).
    LIST_THREADS("listThreads", "GET", "/v1/community/threads", SessionSecurity.OPTIONAL),
    READ_THREAD("readThread", "GET", "/v1/community/threads/{threadId}", SessionSecurity.OPTIONAL),
    LIST_THREAD_POSTS("listThreadPosts", "GET", "/v1/community/threads/{threadId}/posts", SessionSecurity.OPTIONAL),
    PROPOSE_THREAD(
        "proposeThread", "POST", "/v1/community/threads", SessionSecurity.REQUIRED,
        successStatus = 201, acceptsAuthorAssertion = true,
    ),
    MARK_THREAD_READ(
        "markThreadRead", "POST", "/v1/community/threads/{threadId}/read", SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),

    // A3: owner-scoped notification inbox and the read receipt for a viewed snapshot.
    READ_NOTIFICATIONS(
        "readNotifications", "GET", "/v1/community/notifications",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    MARK_OBSERVED_NOTIFICATIONS_READ(
        "markObservedNotificationsRead", "POST", "/v1/community/notifications/read",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    SUBMIT_FEEDBACK(
        "submitFeedback", "POST", "/v1/community/feedback", SessionSecurity.REQUIRED,
        successStatus = 201, acceptsAuthorAssertion = true,
    ),
    DELETE_OWN_ACCOUNT(
        "deleteOwnAccount", "POST", "/v1/community/auth/account/deletion", SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),

    // A3: actor-bound private case projections and reporting-inbox read receipt (B2).
    LIST_OWN_REPORTS(
        "listOwnReports", "GET", "/v1/community/reports",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    READ_OWN_REPORT(
        "readOwnReport", "GET", "/v1/community/reports/{caseId}",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    LIST_OWN_REPORTING_DECISIONS(
        "listOwnReportingDecisions", "GET", "/v1/community/decisions",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    READ_REPORTING_INBOX(
        "readReportingInbox", "GET", "/v1/community/reporting-inbox",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    MARK_REPORTING_MESSAGE_READ(
        "markReportingMessageRead", "POST", "/v1/community/reporting-inbox/{messageId}/read",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),

    STREAM_NOTIFICATION_REFRESH(
        "streamNotificationRefresh", "GET", "/v1/community/notifications/stream",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    READ_OWN_COMMENTS(
        "readOwnComments", "GET", "/v1/community/me/comments", SessionSecurity.REQUIRED,
        acceptsAuthorAssertion = true,
    ),
    READ_DISCUSSION_IMAGE(
        "readDiscussionImage", "GET", "/v1/community/discussion/images/{commentId}/{itemId}/{variant}",
        SessionSecurity.OPTIONAL, acceptsAuthorAssertion = true, additionalSuccessStatus = 206,
    ),
    HEAD_DISCUSSION_IMAGE(
        "headDiscussionImage", "HEAD", "/v1/community/discussion/images/{commentId}/{itemId}/{variant}",
        SessionSecurity.OPTIONAL, acceptsAuthorAssertion = true, additionalSuccessStatus = 206,
    ),

    CREATE_REPORT(
        "createReport", "POST", "/v1/community/reports",
        SessionSecurity.REQUIRED, successStatus = 201, acceptsAuthorAssertion = true,
    ),
    SUPPLEMENT_OWN_REPORT(
        "supplementOwnReport", "POST", "/v1/community/reports/{caseId}/materials",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    SUBMIT_RIGHTS_STATEMENT(
        "submitRightsStatement", "POST", "/v1/community/reports/{caseId}/statements",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    UPLOAD_PRIVATE_REPORT_EVIDENCE(
        "uploadPrivateReportEvidence", "POST", "/v1/community/reports/{caseId}/evidence",
        SessionSecurity.REQUIRED, successStatus = 201, acceptsAuthorAssertion = true,
    ),
    READ_PRIVATE_REPORT_EVIDENCE(
        "readPrivateReportEvidence", "GET", "/v1/community/reports/{caseId}/evidence/{evidenceId}",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),

    // A3: restricted appeal authentication and case-scoped appeal commands.
    CREATE_APPEAL_SIGN_IN_CHALLENGE(
        "createAppealSignInChallenge", "POST", "/v1/community/auth/appeals/challenges",
        SessionSecurity.NONE,
    ),
    VERIFY_APPEAL_SIGN_IN_CHALLENGE(
        "verifyAppealSignInChallenge", "POST", "/v1/community/auth/appeals/verify",
        SessionSecurity.NONE,
    ),
    SIGN_IN_FOR_APPEAL(
        "signInForAppeal", "POST", "/v1/community/auth/appeals/login",
        SessionSecurity.NONE,
    ),
    READ_OWN_APPEAL_SESSION(
        "readOwnAppealSession", "GET", "/v1/community/auth/appeals/session",
        SessionSecurity.REQUIRED,
    ),
    SIGN_OUT_APPEAL_SESSION(
        "signOutAppealSession", "POST", "/v1/community/auth/appeals/sign-out",
        SessionSecurity.OPTIONAL, successStatus = 204,
    ),
    APPEAL_REPORTING_DECISION(
        "appealReportingDecision", "POST", "/v1/community/decisions/{decisionId}/appeals",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    READ_TIMELINE("readTimeline", "GET", "/v1/community/timeline", SessionSecurity.OPTIONAL),
    READ_TIMELINE_MANIFEST("readTimelineManifest", "GET", "/v1/community/timeline/manifest", SessionSecurity.OPTIONAL),
    READ_TIMELINE_PART("readTimelinePart", "GET", "/v1/community/timeline/parts/{partId}", SessionSecurity.OPTIONAL),
    READ_TIMELINE_POST_COUNTS("readTimelinePostCounts", "GET", "/v1/community/timeline/post-counts", SessionSecurity.OPTIONAL),
    READ_TIMELINE_ENTRY_POSTS(
        "readTimelineEntryPosts", "GET", "/v1/community/timeline/{entryId}/posts", SessionSecurity.OPTIONAL,
    ),
    READ_CONTENT_TIMELINE_ENTRY(
        "readContentTimelineEntry", "GET", "/v1/community/content/{type}/{id}/timeline-entry", SessionSecurity.OPTIONAL,
    ),
    GET_CATALOG_MEDIA_ZOOM_BLOCKS(
        "getCatalogMediaZoomBlocks", "GET", "/v1/catalog/{catalogId}/media/{mediaId}/zoom-blocks", SessionSecurity.OPTIONAL,
    ),
    LIST_PUBLISHED_ARTICLES("listPublishedArticles", "GET", "/v1/community/editorial/articles", SessionSecurity.OPTIONAL),
    READ_PUBLISHED_ARTICLE(
        "readPublishedArticle", "GET", "/v1/community/editorial/articles/{articleId}", SessionSecurity.OPTIONAL,
    ),
    LIST_PUBLISHED_ARTICLE_COLLECTIONS(
        "listPublishedArticleCollections", "GET", "/v1/community/editorial/collections", SessionSecurity.OPTIONAL,
    ),
    READ_PUBLISHED_ARTICLE_COLLECTION(
        "readPublishedArticleCollection", "GET", "/v1/community/editorial/collections/{collectionId}", SessionSecurity.OPTIONAL,
    ),


    // Human article authoring, including the account assertion on reads. Literal media precedes {articleId}.
    LIST_OWNED_ARTICLE_DRAFTS(
        "listOwnedArticleDrafts", "GET", "/v1/community/article-authoring",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    LIST_OWN_READY_ARTICLE_MEDIA(
        "listOwnReadyArticleMedia", "GET", "/v1/community/article-authoring/media",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    READ_OWNED_ARTICLE_DRAFT(
        "readOwnedArticleDraft", "GET", "/v1/community/article-authoring/{articleId}",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    CREATE_OWNED_ARTICLE_DRAFT(
        "createOwnedArticleDraft", "POST", "/v1/community/article-authoring",
        SessionSecurity.REQUIRED, successStatus = 201, acceptsAuthorAssertion = true,
    ),
    SAVE_OWNED_ARTICLE_DRAFT(
        "saveOwnedArticleDraft", "PUT", "/v1/community/article-authoring/{articleId}",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    DELETE_OWNED_ARTICLE_DRAFT(
        "deleteOwnedArticleDraft", "DELETE", "/v1/community/article-authoring/{articleId}",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    VALIDATE_OWNED_ARTICLE_CANDIDATE(
        "validateOwnedArticleCandidate", "POST", "/v1/community/article-authoring/{articleId}/validate",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    PREVIEW_OWNED_ARTICLE_CANDIDATE(
        "previewOwnedArticleCandidate", "POST", "/v1/community/article-authoring/{articleId}/preview",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    PUBLISH_OWNED_ARTICLE_CANDIDATE(
        "publishOwnedArticleCandidate", "POST", "/v1/community/article-authoring/{articleId}/publish",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    WITHDRAW_OWNED_ARTICLE(
        "withdrawOwnedArticle", "POST", "/v1/community/article-authoring/{articleId}/withdraw",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),

    // A4: Standard publishing with explicit draft saves and immutable submission receipts.
    READ_PUBLISHING_LIMITS(
        "readPublishingLimits", "GET", "/v1/community/publishing/limits", SessionSecurity.REQUIRED,
    ),
    LIST_PUBLISHING_DRAFTS(
        "listPublishingDrafts", "GET", "/v1/community/publishing/drafts", SessionSecurity.REQUIRED,
    ),
    READ_PUBLISHING_DRAFT(
        "readPublishingDraft", "GET", "/v1/community/publishing/drafts/{draftId}", SessionSecurity.REQUIRED,
    ),
    CREATE_PUBLISHING_DRAFT(
        "createPublishingDraft", "POST", "/v1/community/publishing/drafts", SessionSecurity.REQUIRED, successStatus = 201, acceptsAuthorAssertion = true,
    ),
    DELETE_PUBLISHING_DRAFT(
        "deletePublishingDraft", "DELETE", "/v1/community/publishing/drafts/{draftId}", SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    READ_PUBLISHING_DRAFT_HISTORY(
        "readPublishingDraftHistory", "GET", "/v1/community/publishing/drafts/{draftId}/history",
        SessionSecurity.REQUIRED,
    ),
    RESOLVE_PUBLISHING_CONFLICT(
        "resolvePublishingConflict", "POST", "/v1/community/publishing/drafts/{draftId}/resolve",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    RESTORE_PUBLISHING_SNAPSHOT(
        "restorePublishingSnapshot", "POST", "/v1/community/publishing/drafts/{draftId}/restore",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    SAVE_PUBLISHING_DRAFT(
        "savePublishingDraft", "POST", "/v1/community/publishing/drafts/{draftId}/save",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    OPEN_WORK_EDIT_DRAFT(
        "openWorkEditDraft", "POST", "/v1/community/publishing/works/{workId}/draft",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    READ_EDITABLE_WORK(
        "readEditableWork", "GET", "/v1/community/publishing/works/{workId}/editable",
        SessionSecurity.REQUIRED,
    ),
    SET_WORK_TIMELINE_ENTRY(
        "setWorkTimelineEntry", "POST", "/v1/community/publishing/works/{workId}/timeline-entry",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    SET_WORK_VISIBILITY(
        "setWorkVisibility", "POST", "/v1/community/publishing/works/{workId}/visibility",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    DELETE_OWN_WORK_PERMANENTLY(
        "deleteOwnWorkPermanently", "DELETE", "/v1/community/works/{workId}",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    SAVE_PUBLISHING_DRAFT_NOW(
        "savePublishingDraftNow", "POST", "/v1/community/publishing/drafts/{draftId}/snapshot", SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    CHECK_PUBLISHING_DRAFT_READINESS(
        "checkPublishingDraftReadiness", "POST", "/v1/community/publishing/drafts/{draftId}/readiness", SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    CREATE_PUBLISHING_SESSION(
        "createPublishingSession", "POST", "/v1/community/publishing/sessions", SessionSecurity.REQUIRED, successStatus = 201, acceptsAuthorAssertion = true,
    ),
    RENEW_PUBLISHING_SESSION(
        "renewPublishingSession", "POST", "/v1/community/publishing/sessions/{sessionId}/heartbeat", SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    DISCARD_PUBLISHING_SESSION(
        "discardPublishingSession", "POST", "/v1/community/publishing/sessions/{sessionId}/discard", SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    CHECK_PUBLISHING_SESSION_READINESS(
        "checkPublishingSessionReadiness", "POST", "/v1/community/publishing/sessions/{sessionId}/readiness", SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    SUBMIT_WORK(
        "submitWork", "POST", "/v1/community/publishing/submissions", SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    READ_WORK_SUBMISSION_RECEIPT(
        "readWorkSubmissionReceipt", "GET", "/v1/community/publishing/submissions/{requestId}", SessionSecurity.REQUIRED,
    ),
    REGISTER_MEDIA_ITEM(
        "registerMediaItem", "POST", "/v1/community/publishing/items", SessionSecurity.REQUIRED, successStatus = 201, acceptsAuthorAssertion = true,
    ),
    READ_MEDIA_ITEM(
        "readMediaItem", "GET", "/v1/community/publishing/items/{itemId}", SessionSecurity.REQUIRED,
    ),
    READ_MEDIA_ITEM_PROGRESS(
        "readMediaItemProgress", "GET", "/v1/community/publishing/items/{itemId}/progress", SessionSecurity.REQUIRED,
    ),
    CANCEL_MEDIA_ITEM(
        "cancelMediaItem", "POST", "/v1/community/publishing/items/{itemId}/cancel", SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    RESET_MEDIA_COMPONENT(
        "resetMediaComponent", "POST", "/v1/community/publishing/items/{itemId}/components/{role}/reset", SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    RETRY_MEDIA_ITEM_PROCESSING(
        "retryMediaItemProcessing", "POST", "/v1/community/publishing/items/{itemId}/processing/retry", SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    GET_PUBLISHING_DIRECT_CAPABILITIES(
        "getPublishingDirectUploadCapabilities", "GET", "/v1/community/publishing/direct-upload-capabilities",
        SessionSecurity.REQUIRED,
    ),
    START_PUBLISHING_DIRECT_UPLOAD(
        "startPublishingDirectUpload", "POST", "/v1/community/publishing/direct-uploads/{componentId}",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    SIGN_PUBLISHING_DIRECT_PART(
        "signPublishingDirectUploadPart", "POST", "/v1/community/publishing/direct-uploads/{componentId}/parts",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    COMPLETE_PUBLISHING_DIRECT_UPLOAD(
        "completePublishingDirectUpload", "POST", "/v1/community/publishing/direct-uploads/{componentId}/complete",
        SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    UPLOAD_MEDIA_COMPONENT(
        "uploadMediaComponent", "POST", "/v1/community/publishing/uploads/{componentId}", SessionSecurity.REQUIRED, acceptsAuthorAssertion = true,
    ),
    ;

    public fun acceptsSuccessStatus(status: Int): Boolean = status == successStatus || status == additionalSuccessStatus

    public val successStatuses: List<Int> get() = listOfNotNull(successStatus, additionalSuccessStatus)

    /** This response is consumed incrementally, never through the JSON client. */
    public val isEventStream: Boolean
        get() = this == STREAM_NOTIFICATION_REFRESH


    /** Media that can require session authorization and never passes through an image URL loader. */
    public val isBinaryRead: Boolean
        get() = this == READ_DISCUSSION_IMAGE || this == HEAD_DISCUSSION_IMAGE || this == READ_PRIVATE_REPORT_EVIDENCE

    /** These endpoints accept an appeal credential only, never ordinary account authorization. */
    public val isRestrictedAppealOnly: Boolean
        get() = this == READ_OWN_APPEAL_SESSION || this == SIGN_OUT_APPEAL_SESSION

    /** Only the published, implemented restricted routes are authorized here. */
    public val acceptsAppealCredential: Boolean
        get() = isRestrictedAppealOnly || this == APPEAL_REPORTING_DECISION ||
            this == LIST_OWN_REPORTING_DECISIONS || this == SUBMIT_RIGHTS_STATEMENT ||
            this == UPLOAD_PRIVATE_REPORT_EVIDENCE || this == READ_PRIVATE_REPORT_EVIDENCE


    public val isImageRead: Boolean
        get() = this == READ_PUBLISHING_MEDIA || this == READ_ELIGIBLE_OWNED_MEDIA || this == READ_PROFILE_MEDIA_RENDITION
}
