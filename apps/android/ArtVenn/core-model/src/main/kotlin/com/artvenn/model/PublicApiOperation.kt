package com.artvenn.model

/**
 * Every published operation this client can call. The API client issues JSON
 * requests only through these entries, the image pipeline reaches the image
 * reads only through [MediaSources], and the compatibility test checks each
 * entry against the published document.
 */
public enum class PublicApiOperation(
    public val operationId: String,
    public val method: String,
    public val pathTemplate: String,
) {
    GET_HEALTH("getHealth", "GET", "/health"),
    LIST_CATALOG("listCatalog", "GET", "/v1/catalog"),
    SEARCH_CATALOG("searchCatalog", "GET", "/v1/catalog-search"),
    GET_CATALOG("getCatalogById", "GET", "/v1/catalog/{catalogId}"),
    READ_CONTENT_CARD("readContentCard", "GET", "/v1/community/content/{type}/{id}/card"),
    DISCOVER_CONTENT("discoverContent", "GET", "/v1/community/discover"),
    GET_DISCOVER_INTEREST_OPTIONS("getDiscoverInterestOptions", "GET", "/v1/community/discover/interests"),
    SERVE_DISCOVER_QUEUE("serveDiscoverQueue", "POST", "/v1/community/discover/queue"),
    READ_PUBLISHING_MEDIA(
        "readPublishingMedia",
        "GET",
        "/v1/community/publishing/media/{itemId}/{variant}/{editKey}",
    ),
    READ_ELIGIBLE_OWNED_MEDIA("readEligibleOwnedMedia", "GET", "/v1/community/media/{mediaId}"),
    READ_AUTHOR("readAuthor", "GET", "/v1/community/authors/{authorId}"),
    READ_AUTHOR_WORKS("readAuthorWorks", "GET", "/v1/community/authors/{authorId}/works"),
    READ_AUTHOR_FAVORITES("readAuthorFavorites", "GET", "/v1/community/authors/{authorId}/favorites"),
    READ_AUTHOR_LIKES("readAuthorLikes", "GET", "/v1/community/authors/{authorId}/likes"),
    READ_FOLLOWERS("readFollowers", "GET", "/v1/community/authors/{authorId}/followers"),
    READ_FOLLOWING("readFollowing", "GET", "/v1/community/authors/{authorId}/following"),
    READ_EXISTING_WORK("readExistingWork", "GET", "/v1/community/works/{workId}"),
    READ_OWN_CONTENT_STATE("readOwnContentState", "GET", "/v1/community/content/{type}/{id}/state"),
    GET_PRODUCT_ACCESS("getProductAccess", "GET", "/v1/community/access"),
    READ_PROFILE_MEDIA_RENDITION(
        "readProfileMediaRendition",
        "GET",
        "/v1/community/media/{mediaId}/{rendition}",
    ),
    ;

    public val isImageRead: Boolean
        get() = this == READ_PUBLISHING_MEDIA || this == READ_ELIGIBLE_OWNED_MEDIA || this == READ_PROFILE_MEDIA_RENDITION
}
