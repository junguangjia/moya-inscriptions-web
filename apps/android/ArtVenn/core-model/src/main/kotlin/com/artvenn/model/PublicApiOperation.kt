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
 * [successStatus] and whether it declares the optional `x-author-account`
 * assertion header ([acceptsAuthorAssertion]).
 */
public enum class PublicApiOperation(
    public val operationId: String,
    public val method: String,
    public val pathTemplate: String,
    public val security: SessionSecurity,
    public val successStatus: Int = 200,
    public val acceptsAuthorAssertion: Boolean = false,
) {
    GET_HEALTH("getHealth", "GET", "/health", SessionSecurity.NONE),
    LIST_CATALOG("listCatalog", "GET", "/v1/catalog", SessionSecurity.NONE),
    SEARCH_CATALOG("searchCatalog", "GET", "/v1/catalog-search", SessionSecurity.NONE),
    GET_CATALOG("getCatalogById", "GET", "/v1/catalog/{catalogId}", SessionSecurity.NONE),
    READ_CONTENT_CARD("readContentCard", "GET", "/v1/community/content/{type}/{id}/card", SessionSecurity.OPTIONAL),
    DISCOVER_CONTENT("discoverContent", "GET", "/v1/community/discover", SessionSecurity.OPTIONAL),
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
    ;

    public val isImageRead: Boolean
        get() = this == READ_PUBLISHING_MEDIA || this == READ_ELIGIBLE_OWNED_MEDIA || this == READ_PROFILE_MEDIA_RENDITION
}
