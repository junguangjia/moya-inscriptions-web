package com.artvenn.model

/**
 * Every published operation this client can call. The API client issues JSON
 * requests only through these entries, the image pipeline reaches the two image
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
    ;

    public val isImageRead: Boolean get() = this == READ_PUBLISHING_MEDIA || this == READ_ELIGIBLE_OWNED_MEDIA
}
