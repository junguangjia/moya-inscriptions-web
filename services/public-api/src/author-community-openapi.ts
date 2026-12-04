/** Phase 4 and work publishing application routes. Composition remains Development-only. */
const reference = (name: string) => ({ $ref: `#/components/schemas/${name}` });
const response = (schema: string) => ({
  description: "Committed result; private responses are never cached.",
  content: { "application/json": { schema: reference(schema) } },
});
const failure = (description: string) => ({
  description,
  content: { "application/json": { schema: reference("ApiError") } },
});
const closedBetaRestricted = failure(
  "Valid session whose account is not admitted to closed beta. ApiErrorCode ACCESS_RESTRICTED.",
);
const a2bAuthorOperations = new Set([
  "readAuthor",
  "readAuthorWorks",
  "readAuthorFavorites",
  "readAuthorLikes",
  "readFollowers",
  "readFollowing",
  "readOwnContentState",
  "readOwnBlocks",
  "updateOwnProfile",
  "updateOwnPrivacy",
  "changeOwnAvatar",
  "changeOwnBackground",
  "setFollowing",
  "setBlocking",
  "setContentFavorite",
  "setContentLike",
  "mergeGuestFavorites",
  "uploadOwnedMedia",
  "readEligibleOwnedMedia",
]);
const authorRequestRules =
  "Optional sessions personalize eligibility; malformed supplied credentials reject. All reads are private, no-store with Vary: Authorization. Unknown or duplicate query fields reject. JSON writes accept no query. RequestIdentity commands are replay-safe for their actor; comment submissions do not have a replay receipt. Removing an own work moves it to the recycle bin.";
const listParameters = [
  {
    name: "page",
    in: "query",
    schema: { type: "integer", minimum: 1, maximum: 10000, default: 1 },
  },
  {
    name: "pageSize",
    in: "query",
    schema: { type: "integer", minimum: 1, maximum: 50, default: 20 },
  },
];
const opaquePathPrefixes: Record<string, string> = {
  workId: "work",
  draftId: "work-draft",
  itemId: "media-item",
  componentId: "media-component",
  sessionId: "publishing-session",
  articleId: "article",
  collectionId: "collection",
  threadId: "thread",
  conversationId: "dm",
  messageId: "dmsg",
};
const pathSchema = (name: string) => {
  if (name === "type") return { type: "string", enum: ["catalog", "work"] };
  if (name === "commentId" || name === "rootId")
    return reference("CatalogCommentId");
  if (name === "authorId") return reference("PublicUserId");
  const opaque = opaquePathPrefixes[name];
  if (opaque !== undefined)
    return { type: "string", pattern: `^${opaque}-[0-9a-f]{32}$` };
  if (name === "requestId") return { type: "string", format: "uuid" };
  if (name === "entryId")
    return { type: "string", pattern: "^[a-z0-9-]{1,64}$" };
  if (name === "role")
    return { type: "string", enum: ["still", "motion", "package"] };
  // The relay serves every media variant, the `viewer` zoom still included.
  if (name === "variant")
    return {
      type: "string",
      enum: ["thumb", "display", "full", "motion", "cover", "viewer"],
    };
  if (name === "editKey")
    return { type: "string", pattern: "^(?:base|[0-9a-f]{32})$" };
  if (name === "rendition")
    return {
      type: "string",
      enum: ["avatar-128", "avatar-512", "background-960", "background-1600"],
    };
  return {
    type: "string",
    minLength: 1,
    description:
      "Stored opaque identity; never derive a Catalog identity from a user work.",
  };
};
const discussionParameters = [
  {
    name: "page",
    in: "query",
    schema: {
      type: "integer",
      minimum: 1,
      maximum: Number.MAX_SAFE_INTEGER,
      default: 1,
    },
  },
  listParameters[1],
  {
    name: "pinned",
    in: "query",
    description:
      "Up to 3 distinct root comment IDs separated by commas. Omission selects current hot roots; an explicitly empty string pins none. Reuse the same IDs for paging and location.",
    schema: { type: "string", maxLength: 387 },
  },
];
const discoveryParameters = [
  {
    name: "kind",
    in: "query",
    schema: {
      type: "string",
      enum: ["all", "inscription", "calligraphy"],
      default: "all",
    },
  },
  {
    name: "pageSize",
    in: "query",
    schema: { type: "integer", minimum: 1, maximum: 50, default: 12 },
  },
  {
    name: "search",
    in: "query",
    schema: { type: "string", maxLength: 200, default: "" },
  },
  {
    name: "sequence",
    in: "query",
    description:
      "24-hour viewer/query-bound browsing sequence. A new sequence fixes membership order; live eligibility is rechecked at each page.",
    schema: { type: "string", format: "uuid" },
  },
  {
    name: "after",
    in: "query",
    schema: {
      type: "integer",
      minimum: 0,
      maximum: Number.MAX_SAFE_INTEGER,
      default: 0,
    },
  },
  {
    name: "filters",
    in: "query",
    description:
      "JSON-encoded InscriptionFilters; nonempty only for inscription. OR within each dimension, AND across dimensions. @unknown and @unsupplied are reserved states, not historical values.",
    content: {
      "application/json": { schema: reference("InscriptionFilters") },
    },
  },
];
/** Routes served in Production too carry their own description. */
const routeDescriptions: Readonly<Record<string, string>> = {
  "/v1/community/discover/queue":
    "Create or continue a private Discover queue. A continuation requires the original resume token in the JSON body and the same bound viewer. Unknown, expired or refused queues return the same 409. Off disables interest weighting.",
  "/v1/community/discover/interests":
    "Eligible interest options for this viewer. Private, no-store.",
  "/v1/community/timeline":
    "Read-only reference rows of the Home timeline, the same for every viewer; a row links a Catalog record and its image only while that record is published. Private and no-store.",
  // timeline-posts-v1: per-viewer reads of posts attached to timeline rows.
  "/v1/community/timeline/post-counts":
    "How many posts each visible Home timeline row shows this viewer; rows with none are left out. A count always equals the total of that row's post list for the same viewer. Private and no-store.",
  "/v1/community/timeline/{entryId}/posts":
    "The posts attached to a visible Home timeline row that this viewer may see, newest attachment first: public works with active, unblocked authors, plus the viewer's own works outside the recycle bin. A hidden or unknown row answers 404. Private and no-store.",
  "/v1/community/content/{type}/{id}/timeline-entry":
    "The visible Home timeline row a work is attached to, or the row that links a published Catalog record, by id and titles; entry is null when there is none. A target this viewer may not see answers 404. Private and no-store.",
};
const operation = (
  name: string,
  path: string,
  output: string | null,
  input: string | null,
  privateOnly: boolean,
  list: boolean | "collection" | "discussion" | "discovery" = false,
) => ({
  operationId: name,
  description:
    routeDescriptions[path] ??
    (a2bAuthorOperations.has(name)
      ? `Direct native use is available in Development before S1. ${authorRequestRules}`
      : `Phase 4 Development only; absent in Production. ${authorRequestRules}`),
  security: privateOnly ? [{ session: [] }] : [{}, { session: [] }],
  parameters: [
    ...[...path.matchAll(/\{([^}]+)\}/g)].map((m) => ({
      name: m[1],
      in: "path",
      required: true,
      schema: pathSchema(m[1]!),
    })),
    ...((input && path !== "/v1/community/discover/queue") ||
    name === "readOwnBlocks"
      ? [
          {
            name: "x-author-account",
            in: "header",
            required: false,
            description:
              "Optional assertion of the authenticated account; mismatch rejects. Does not authorize a request.",
            schema: { type: "string" },
          },
        ]
      : []),
    ...(list === "discovery"
      ? discoveryParameters
      : list === "discussion"
        ? discussionParameters
        : list
          ? listParameters
          : []),
    ...(list === "collection"
      ? [
          {
            name: "search",
            in: "query",
            schema: { type: "string", maxLength: 200, default: "" },
          },
          {
            name: "kind",
            in: "query",
            schema: {
              type: "string",
              enum: ["all", "inscription", "calligraphy"],
              default: "all",
            },
          },
        ]
      : []),
  ],
  ...(input
    ? {
        requestBody: {
          required: true,
          content: { "application/json": { schema: reference(input) } },
        },
      }
    : {}),
  responses: {
    [output === "DiscussionSubmitResult" ? "201" : "200"]: output
      ? response(output)
      : { description: "Mutation and audit committed." },
    "401": failure(
      a2bAuthorOperations.has(name) && (input || name === "readOwnBlocks")
        ? "A valid session is required. When supplied, x-author-account must name its account. ApiErrorCode UNAUTHENTICATED."
        : "A valid session is required",
    ),
    ...(a2bAuthorOperations.has(name) ? { "403": closedBetaRestricted } : {}),
    "404": failure("Unavailable or private subject"),
    "409": failure("Version or request identity conflict"),
    "422": failure("Strict input validation failed"),
    "503": failure("Service unavailable; no success is claimed"),
  },
});
const routes: readonly [
  string,
  string,
  string,
  string | null,
  string | null,
  boolean,
  (boolean | "collection" | "discussion" | "discovery")?,
][] = [
  [
    "/v1/community/discover/queue",
    "post",
    "serveDiscoverQueue",
    "DiscoverQueuePage",
    "DiscoverQueueRequest",
    false,
  ],
  [
    "/v1/community/discover/interests",
    "get",
    "getDiscoverInterestOptions",
    "DiscoverInterestOptions",
    null,
    false,
  ],
  [
    "/v1/community/discover",
    "get",
    "discoverContent",
    "DiscoveryPage",
    null,
    false,
    "discovery",
  ],
  [
    "/v1/community/filter-options",
    "get",
    "readInscriptionFilterOptions",
    "InscriptionFilterOptions",
    null,
    false,
  ],
  ["/v1/community/timeline", "get", "readTimeline", "Timeline", null, false],
  [
    "/v1/community/timeline/post-counts",
    "get",
    "readTimelinePostCounts",
    "TimelinePostCounts",
    null,
    false,
  ],
  [
    "/v1/community/timeline/{entryId}/posts",
    "get",
    "readTimelineEntryPosts",
    "WorkPage",
    null,
    false,
    true,
  ],
  [
    "/v1/community/content/{type}/{id}/card",
    "get",
    "readContentCard",
    "ContentCard",
    null,
    false,
  ],
  [
    "/v1/community/content/{type}/{id}/state",
    "get",
    "readOwnContentState",
    "ContentState",
    null,
    false,
  ],
  [
    "/v1/community/content/{type}/{id}/timeline-entry",
    "get",
    "readContentTimelineEntry",
    "ContentTimelineEntry",
    null,
    false,
  ],
  [
    "/v1/community/authors/{authorId}/favorites",
    "get",
    "readAuthorFavorites",
    "ContentCollectionPage",
    null,
    false,
    "collection",
  ],
  [
    "/v1/community/authors/{authorId}/likes",
    "get",
    "readAuthorLikes",
    "ContentCollectionPage",
    null,
    false,
    "collection",
  ],
  [
    "/v1/community/discussion/{type}/{id}",
    "get",
    "readDiscussion",
    "DiscussionPage",
    null,
    false,
    "discussion",
  ],
  [
    "/v1/community/discussion/{type}/{id}",
    "post",
    "submitDiscussion",
    "DiscussionSubmitResult",
    "CreateCatalogCommentRequest",
    true,
  ],
  [
    "/v1/community/discussion/{type}/{id}/replies/{rootId}",
    "get",
    "readDiscussionReplies",
    "DiscussionReplyPage",
    null,
    false,
    true,
  ],
  [
    "/v1/community/discussion/{type}/{id}/replies/{rootId}",
    "post",
    "submitDiscussionReply",
    "DiscussionSubmitResult",
    "CreateCatalogCommentReplyRequest",
    true,
  ],
  [
    "/v1/community/discussion/{type}/{id}/locate/{commentId}",
    "get",
    "locateOwnDiscussion",
    "DiscussionLocation",
    null,
    true,
    "discussion",
  ],
  [
    "/v1/community/discussion/items/{commentId}/like",
    "post",
    "setCommentLike",
    "SavedResult",
    "CommentLikeUpdate",
    true,
  ],
  [
    "/v1/community/discussion/items/{commentId}/body",
    "delete",
    "deleteOwnCommentBody",
    "DeletedResult",
    "RequestIdentity",
    true,
  ],
  [
    "/v1/community/me/comments",
    "get",
    "readOwnComments",
    "OwnCommentPage",
    null,
    true,
    true,
  ],

  [
    "/v1/community/authors/{authorId}",
    "get",
    "readAuthor",
    "AuthorProfile",
    null,
    false,
  ],
  [
    "/v1/community/authors/{authorId}/works",
    "get",
    "readAuthorWorks",
    "WorkPage",
    null,
    false,
    true,
  ],
  [
    "/v1/community/authors/{authorId}/following",
    "get",
    "readFollowing",
    "AuthorPeoplePage",
    null,
    false,
    true,
  ],
  [
    "/v1/community/authors/{authorId}/followers",
    "get",
    "readFollowers",
    "AuthorPeoplePage",
    null,
    false,
    true,
  ],
  [
    "/v1/community/me/blocks",
    "get",
    "readOwnBlocks",
    "AuthorPeoplePage",
    null,
    true,
    true,
  ],
  [
    "/v1/community/me/profile",
    "post",
    "updateOwnProfile",
    "SavedResult",
    "ProfileUpdate",
    true,
  ],
  [
    "/v1/community/me/privacy",
    "post",
    "updateOwnPrivacy",
    "SavedResult",
    "PrivacyUpdate",
    true,
  ],
  [
    "/v1/community/me/avatar",
    "post",
    "changeOwnAvatar",
    "AvatarUpdateResult",
    "AvatarUpdate",
    true,
  ],
  [
    "/v1/community/me/background",
    "post",
    "changeOwnBackground",
    "SavedResult",
    "BackgroundUpdate",
    true,
  ],
  [
    "/v1/community/relationships/follow",
    "post",
    "setFollowing",
    "SavedResult",
    "RelationshipUpdate",
    true,
  ],
  [
    "/v1/community/relationships/block",
    "post",
    "setBlocking",
    "SavedResult",
    "RelationshipUpdate",
    true,
  ],
  [
    "/v1/community/content/favorite",
    "post",
    "setContentFavorite",
    "SavedResult",
    "ContentRelationUpdate",
    true,
  ],
  [
    "/v1/community/content/like",
    "post",
    "setContentLike",
    "SavedResult",
    "ContentRelationUpdate",
    true,
  ],
  [
    "/v1/community/favorites/merge",
    "post",
    "mergeGuestFavorites",
    "GuestFavoriteMergeResult",
    "GuestFavoriteMerge",
    true,
  ],
  [
    "/v1/community/works/{workId}",
    "get",
    "readExistingWork",
    "UserWork",
    null,
    false,
  ],
  [
    "/v1/community/works/{workId}",
    "delete",
    "deleteOwnWorkPermanently",
    "DeletedResult",
    "RequestIdentity",
    true,
  ],
];
export const authorCommunityPaths: Record<string, Record<string, unknown>> = {};
for (const [path, method, name, output, input, privateOnly, list] of routes) {
  authorCommunityPaths[path] ??= {};
  authorCommunityPaths[path][method] = operation(
    name,
    path,
    output,
    input,
    privateOnly,
    list,
  );
}
authorCommunityPaths["/v1/community/media"] = {
  post: {
    ...operation(
      "uploadOwnedMedia",
      "/v1/community/media",
      "AuthorMedia",
      null,
      true,
    ),
    parameters: [
      {
        name: "x-request-id",
        in: "header",
        required: true,
        schema: { type: "string", format: "uuid" },
        description:
          "Stable upload request identity; a replay with different bytes conflicts.",
      },
      {
        name: "x-author-account",
        in: "header",
        required: false,
        schema: { type: "string" },
        description: "Optional assertion of the authenticated account.",
      },
    ],
    requestBody: {
      required: true,
      content: {
        "image/png": {
          schema: {
            type: "string",
            format: "binary",
            description:
              "Bounded RGB/RGBA PNG, at most 4 MiB, 8192 pixels per dimension and 16 megapixels.",
          },
        },
      },
    },
    responses: {
      "201": response("AuthorMedia"),
      "401": failure(
        "Authentication required, or x-author-account does not name the presented session's account. ApiErrorCode UNAUTHENTICATED.",
      ),
      "403": closedBetaRestricted,
      "409": failure("Upload identity reused with different bytes"),
      "422": failure("Invalid or oversized PNG"),
      "503": failure("Service unavailable"),
    },
  },
};
authorCommunityPaths["/v1/community/media/{mediaId}"] = {
  get: {
    ...operation(
      "readEligibleOwnedMedia",
      "/v1/community/media/{mediaId}",
      null,
      null,
      false,
    ),
    responses: {
      "200": {
        description: "Authorized PNG; private, no-store.",
        content: {
          "image/png": { schema: { type: "string", format: "binary" } },
        },
      },
      "401": failure("Invalid credential"),
      "403": closedBetaRestricted,
      "404": failure("Unavailable media"),
      "422": failure(
        "A query string was supplied. ApiErrorCode INVALID_INPUT.",
      ),
      "503": failure("Service unavailable"),
    },
  },
};
// profile-media-renditions-v1: the WebP renditions of a profile image.
authorCommunityPaths["/v1/community/media/{mediaId}/{rendition}"] = {
  get: {
    ...operation(
      "readProfileMediaRendition",
      "/v1/community/media/{mediaId}/{rendition}",
      null,
      null,
      false,
    ),
    description:
      "One ready rendition of a profile image; the original PNG stays at /v1/community/media/{mediaId}. The owner reads every rendition of its own images, replaced avatars and cleared backgrounds included. Anyone else reads only the avatar renditions of the owner's current avatar and the background renditions of the current background, while the owner is active, the image is not erased and neither account blocks the other. Only a current image, one its family's profile pointer still selects, carries a strong ETag (the quoted SHA-256 of the rendition), and a matching If-None-Match is answered 304 without reading the bytes; any other read carries no ETag and ignores If-None-Match. Supports one byte range; a Range header with another unit or several ranges is ignored and the whole rendition is sent. Accepts no query. Private, no-store with Vary: Authorization.",
    parameters: [
      ...["mediaId", "rendition"].map((name) => ({
        name,
        in: "path",
        required: true,
        schema: pathSchema(name),
      })),
      {
        name: "range",
        in: "header",
        required: false,
        description:
          "One byte range: bytes=start-end, bytes=start- or bytes=-length. Other units and several ranges are ignored.",
        schema: { type: "string" },
      },
      {
        name: "if-none-match",
        in: "header",
        required: false,
        description:
          "Entity tags compared weakly, as a list or *. Considered only for a current image.",
        schema: { type: "string" },
      },
    ],
    responses: {
      "200": {
        description:
          "The whole rendition; private, no-store. A current image carries its ETag.",
        content: {
          "image/webp": { schema: { type: "string", format: "binary" } },
        },
      },
      "206": {
        description:
          "The requested byte range with Content-Range. A current image carries its ETag.",
        content: {
          "image/webp": { schema: { type: "string", format: "binary" } },
        },
      },
      "304": {
        description:
          "Authorized and unchanged: If-None-Match names the ETag of a current image. No body; private, no-store with the ETag.",
      },
      "401": failure("Invalid credential"),
      "403": closedBetaRestricted,
      "404": failure("Unavailable rendition"),
      "416": {
        description:
          "The byte range is malformed or outside the rendition; Content-Range names its length.",
      },
      "422": failure("A query string was supplied"),
      "503": failure("Service or media unavailable"),
    },
  },
};

// content-community-completion-v1: anonymous reads of the exact published
// editorial revisions. Development only; absent in Production.
const editorialDescription =
  "Published editorial content, Development only; absent in Production. Anonymous reads return only the exact currently published revision; drafts, pending replacements and withdrawn documents are absent (404). Collection members that are no longer published are omitted without reordering the rest. Responses are private, no-store.";
const editorialOperation = (
  name: string,
  path: string,
  output: string,
  parameters: readonly Record<string, unknown>[],
) => ({
  operationId: name,
  description: editorialDescription,
  security: [{}],
  parameters: [
    ...[...path.matchAll(/\{([^}]+)\}/g)].map((m) => ({
      name: m[1],
      in: "path",
      required: true,
      schema: pathSchema(m[1]!),
    })),
    ...parameters,
  ],
  responses: {
    "200": response(output),
    "400": failure("Invalid query"),
    "404": failure("No published revision"),
    "503": failure("Service unavailable"),
  },
});
const editorialListParameters = [
  {
    name: "page",
    in: "query",
    schema: { type: "integer", minimum: 1, default: 1 },
  },
  {
    name: "pageSize",
    in: "query",
    schema: { type: "integer", minimum: 1, maximum: 50, default: 12 },
  },
];
authorCommunityPaths["/v1/community/editorial/articles"] = {
  get: editorialOperation(
    "listPublishedArticles",
    "/v1/community/editorial/articles",
    "ArticlePage",
    [
      ...editorialListParameters,
      {
        name: "presentation",
        in: "query",
        schema: { type: "string", enum: ["news", "academic"] },
      },
    ],
  ),
};
authorCommunityPaths["/v1/community/editorial/articles/{articleId}"] = {
  get: editorialOperation(
    "readPublishedArticle",
    "/v1/community/editorial/articles/{articleId}",
    "ArticleDetail",
    [],
  ),
};
authorCommunityPaths["/v1/community/editorial/collections"] = {
  get: editorialOperation(
    "listPublishedArticleCollections",
    "/v1/community/editorial/collections",
    "ArticleCollectionPage",
    editorialListParameters,
  ),
};
authorCommunityPaths["/v1/community/editorial/collections/{collectionId}"] = {
  get: editorialOperation(
    "readPublishedArticleCollection",
    "/v1/community/editorial/collections/{collectionId}",
    "ArticleCollectionDetail",
    [],
  ),
};

// content-community-completion-v1: Threads over Works.
const threadDescription =
  "Threads over Works. A Thread post is a Work published through the publishing submission with threadId. Lists are ranked at a server anchor instant (heat = Σ weight·2^(-age_days/7); work 1, comment/reply 2, active like 1; ties by latest activity then id) and only count publicly eligible activity; pass the returned anchor back for later pages. `unread` is null for anonymous readers. Responses are private, no-store.";
const threadOperation = (
  name: string,
  path: string,
  output: string,
  parameters: readonly Record<string, unknown>[],
  method: "get" | "post" = "get",
) => ({
  operationId: name,
  description: threadDescription,
  security: method === "post" ? [{ session: [] }] : [{}, { session: [] }],
  parameters: [
    ...[...path.matchAll(/\{([^}]+)\}/g)].map((m) => ({
      name: m[1],
      in: "path",
      required: true,
      schema: pathSchema(m[1]!),
    })),
    ...parameters,
  ],
  responses: {
    "200": response(output),
    "400": failure("Invalid query"),
    ...(method === "post"
      ? { "401": failure("A valid session is required") }
      : {}),
    "404": failure("Unavailable Thread"),
    "503": failure("Service unavailable"),
  },
});
// contextual-publish-entry-v1 (Issue #390 r2): a member proposes a Thread.
const proposeThreadOperation = {
  operationId: "proposeThread",
  description:
    "Proposes a Thread as the session account, which is always the proposer (never a body field). The title is 1-120 UTF-16 code units on one line and the description 0-2,000, both after CRLF and CR become LF and outer whitespace is trimmed; NUL, lone surrogates, control characters other than the description's line breaks, the zero width space, direction marks, bidi controls and the line and paragraph separators are refused. Operator fields (tags, position, status, hidden) are refused. The Thread is public at once: open, at position 0, without tags, ranked by the existing heat rule with no boost; no public read names its proposer. There is no frequency limit. Idempotent per account and requestId: the same text answers the same Thread with 201, also once an operator has hidden it; other text answers 409. An operator withdraws a Thread by hiding it and may restore it; a report decision may also hide it, and only that case reverses it. Responses are private, no-store.",
  security: [{ session: [] }],
  parameters: [
    {
      name: "x-author-account",
      in: "header",
      required: false,
      schema: { type: "string" },
    },
  ],
  requestBody: {
    required: true,
    content: {
      "application/json": { schema: reference("ProposeThreadCommand") },
    },
  },
  responses: {
    "201": response("ThreadSummary"),
    "400": failure("Unexpected query parameters"),
    "401": failure(
      "A valid session is required, and x-author-account, when sent, must name its account",
    ),
    "403": failure("Product access restricted in closed beta"),
    "404": failure("The session account is not active"),
    "409": failure("Request identity reused with different content"),
    "422": failure(
      "Refused: thread_text_invalid (the title or the description breaks the text rule) or thread_proposal_restricted (the account's comments are restricted). Any other unusable body (not JSON, another content type, over the size bound, a bad requestId or an operator field) answers the generic INVALID_INPUT message",
    ),
    "503": failure("Service unavailable"),
  },
};
authorCommunityPaths["/v1/community/threads"] = {
  get: threadOperation("listThreads", "/v1/community/threads", "ThreadPage", [
    {
      name: "page",
      in: "query",
      schema: { type: "integer", minimum: 1, default: 1 },
    },
    {
      name: "pageSize",
      in: "query",
      schema: { type: "integer", minimum: 1, maximum: 50, default: 22 },
    },
    {
      name: "anchor",
      in: "query",
      schema: { type: "string", format: "date-time" },
    },
  ]),
  post: proposeThreadOperation,
};
authorCommunityPaths["/v1/community/threads/{threadId}"] = {
  get: threadOperation(
    "readThread",
    "/v1/community/threads/{threadId}",
    "ThreadSummary",
    [],
  ),
};
authorCommunityPaths["/v1/community/threads/{threadId}/posts"] = {
  get: threadOperation(
    "listThreadPosts",
    "/v1/community/threads/{threadId}/posts",
    "WorkPage",
    listParameters,
  ),
};
authorCommunityPaths["/v1/community/threads/{threadId}/read"] = {
  post: threadOperation(
    "markThreadRead",
    "/v1/community/threads/{threadId}/read",
    "ThreadReadResult",
    [],
    "post",
  ),
};

// content-community-completion-v1: one-to-one direct messages (Development only).
const dmDescription =
  "Direct messages, Development only; absent in Production. Every route requires the session; the sender is the session account. A new pair is a request: the initiator commits exactly one message until the recipient's committed reply activates it (later sends answer INVALID_INPUT dm_request_pending). Limits: 2,000 code points, 20 new conversations per UTC day, 20 accepted messages per minute (dm_daily_limit, dm_rate_limited). Hide is for the viewer only; read markers are monotonic and clamped. Responses are private, no-store.";
const dmOperation = (
  name: string,
  path: string,
  output: string | null,
  input: string | null,
  parameters: readonly Record<string, unknown>[] = [],
  status: "200" | "201" = "200",
) => ({
  operationId: name,
  description: dmDescription,
  security: [{ session: [] }],
  parameters: [
    ...[...path.matchAll(/\{([^}]+)\}/g)].map((m) => ({
      name: m[1],
      in: "path",
      required: true,
      schema: pathSchema(m[1]!),
    })),
    ...(input
      ? [
          {
            name: "x-author-account",
            in: "header",
            required: false,
            schema: { type: "string" },
          },
        ]
      : []),
    ...parameters,
  ],
  ...(input
    ? {
        requestBody: {
          required: true,
          content: { "application/json": { schema: reference(input) } },
        },
      }
    : {}),
  responses: {
    [status]: output ? response(output) : { description: "Committed." },
    "401": failure("A valid session is required"),
    "404": failure("Unavailable conversation"),
    "409": failure("Request identity reused with different content"),
    "422": failure(
      "Refused: dm_self, dm_recipient_unavailable, dm_blocked, dm_request_pending, dm_daily_limit, dm_rate_limited or dm_text_invalid",
    ),
    "503": failure("Service unavailable"),
  },
});
authorCommunityPaths["/v1/community/messages"] = {
  get: dmOperation(
    "listDirectConversations",
    "/v1/community/messages",
    "DirectConversationPage",
    null,
    [
      {
        name: "cursor",
        in: "query",
        schema: { type: "string", maxLength: 200 },
      },
      {
        name: "pageSize",
        in: "query",
        schema: { type: "integer", minimum: 1, maximum: 50, default: 20 },
      },
    ],
  ),
  post: dmOperation(
    "sendDirectMessage",
    "/v1/community/messages",
    "DirectMessage",
    "SendDirectMessageCommand",
    [],
    "201",
  ),
};
authorCommunityPaths["/v1/community/messages/unread"] = {
  get: dmOperation(
    "readDirectMessageUnread",
    "/v1/community/messages/unread",
    "DirectMessageUnread",
    null,
  ),
};
authorCommunityPaths["/v1/community/messages/with/{authorId}"] = {
  get: dmOperation(
    "findDirectConversationWith",
    "/v1/community/messages/with/{authorId}",
    null,
    null,
  ),
};
authorCommunityPaths["/v1/community/messages/{conversationId}"] = {
  get: dmOperation(
    "readDirectConversation",
    "/v1/community/messages/{conversationId}",
    "DirectMessagePage",
    null,
    [
      { name: "before", in: "query", schema: { type: "integer", minimum: 1 } },
      { name: "after", in: "query", schema: { type: "integer", minimum: 0 } },
      {
        name: "pageSize",
        in: "query",
        schema: { type: "integer", minimum: 1, maximum: 50, default: 30 },
      },
    ],
  ),
};
for (const leaf of ["hide", "unhide", "mute", "unmute"] as const)
  authorCommunityPaths[`/v1/community/messages/{conversationId}/${leaf}`] = {
    post: dmOperation(
      `${leaf}DirectConversation`,
      `/v1/community/messages/{conversationId}/${leaf}`,
      "DirectConversation",
      "RequestIdentity",
    ),
  };
authorCommunityPaths["/v1/community/messages/{conversationId}/read"] = {
  post: dmOperation(
    "readDirectMessagesUpTo",
    "/v1/community/messages/{conversationId}/read",
    "DirectConversation",
    "DirectMessageReadCommand",
  ),
};

const publishingDescription =
  "Direct native use is available in Development before S1. Requires a session and returns private, no-store responses with Vary: Authorization. Commands require x-author-account equal to the session account and accept no query. JSON command bodies are capped at 100000 bytes. List reads accept only page and pageSize. Other reads accept no query. A rule rejection answers INVALID_INPUT with the rule code in error.message. Stale state answers CONFLICT. A conflicting draft save answers 200 with status conflict and keeps both versions. RequestIdentity commands are replay-safe for their actor. Readiness checks start missing edit derivatives and return waiting or failed item keys and the thumb edit key of ready edited items. Readiness checks have no receipt.";
const publishingFailures = {
  "401": failure("A valid session is required"),
  "403": closedBetaRestricted,
  "404": failure(
    "Unavailable, private, deleted or not owned subject; includes a late write to a deleted draft",
  ),
  "409": failure(
    "Stale state (for example a draft already submitted or an ended session), or a request identity reused with different content",
  ),
  "422": failure(
    "Strict input validation failed or a publishing rule rejected the command; the message carries the rule code",
  ),
  "503": failure("Service or media unavailable; no success is claimed"),
};
const accountAssertion = {
  name: "x-author-account",
  in: "header",
  required: true,
  description:
    "The authenticated account; a missing or different account rejects. Does not authorize a request.",
  schema: { type: "string", pattern: "^user-[0-9a-f]{32}$" },
};
interface PublishingOperationOptions {
  readonly list?: boolean;
  readonly created?: boolean;
  /** Replaces the generic CONFLICT description. */
  readonly conflict?: string;
  readonly details?: string;
}
const publishingOperation = (
  name: string,
  path: string,
  output: string,
  input: string | null,
  options: PublishingOperationOptions = {},
) => {
  const base = operation(name, path, output, input, true, options.list);
  return {
    ...base,
    description:
      options.details === undefined
        ? publishingDescription
        : `${publishingDescription} ${options.details}`,
    parameters: base.parameters.map((parameter) =>
      parameter?.name === "x-author-account" ? accountAssertion : parameter,
    ),
    responses: {
      [options.created ? "201" : "200"]: response(output),
      ...publishingFailures,
      ...(options.conflict === undefined
        ? {}
        : { "409": failure(options.conflict) }),
    },
  };
};
const publishingRoutes: readonly [
  string,
  string,
  string,
  string,
  string | null,
  PublishingOperationOptions?,
][] = [
  [
    "/v1/community/publishing/limits",
    "get",
    "readPublishingLimits",
    "PublishingLimits",
    null,
  ],
  [
    "/v1/community/publishing/drafts",
    "post",
    "createPublishingDraft",
    "PublishingDraft",
    "CreatePublishingDraftCommand",
    { created: true },
  ],
  [
    "/v1/community/publishing/drafts",
    "get",
    "listPublishingDrafts",
    "PublishingDraftPage",
    null,
    { list: true },
  ],
  [
    "/v1/community/publishing/drafts/{draftId}",
    "get",
    "readPublishingDraft",
    "PublishingDraft",
    null,
  ],
  [
    "/v1/community/publishing/drafts/{draftId}",
    "delete",
    "deletePublishingDraft",
    "PublishingDraftDeletionResult",
    "PublishingDraftDeletionCommand",
    {
      conflict:
        "With expectedRevision, the draft revision differs from it or the draft has an unresolved conflict copy (message draft_changed; nothing was deleted); or the draft is no longer active, or a request identity was reused with different content",
    },
  ],
  [
    "/v1/community/publishing/drafts/{draftId}/save",
    "post",
    "savePublishingDraft",
    "PublishingDraftSaveResult",
    "SavePublishingDraftCommand",
  ],
  [
    "/v1/community/publishing/drafts/{draftId}/snapshot",
    "post",
    "savePublishingDraftNow",
    "PublishingDraftSaveResult",
    "SavePublishingDraftCommand",
  ],
  [
    "/v1/community/publishing/drafts/{draftId}/history",
    "get",
    "readPublishingDraftHistory",
    "PublishingSnapshotPage",
    null,
    { list: true },
  ],
  [
    "/v1/community/publishing/drafts/{draftId}/restore",
    "post",
    "restorePublishingSnapshot",
    "PublishingDraft",
    "RestorePublishingSnapshotCommand",
  ],
  [
    "/v1/community/publishing/drafts/{draftId}/resolve",
    "post",
    "resolvePublishingConflict",
    "PublishingDraft",
    "ResolvePublishingConflictCommand",
  ],
  [
    "/v1/community/publishing/drafts/{draftId}/readiness",
    "post",
    "checkPublishingDraftReadiness",
    "PublishingReadiness",
    "PublishingReadinessCommand",
    { conflict: "The draft is no longer active (already submitted)" },
  ],
  [
    "/v1/community/publishing/works/{workId}/draft",
    "post",
    "openWorkEditDraft",
    "PublishingOpenedEditDraft",
    "OpenWorkEditDraftCommand",
  ],
  [
    "/v1/community/publishing/works/{workId}/editable",
    "get",
    "readEditableWork",
    "EditableWork",
    null,
  ],
  [
    "/v1/community/publishing/works/{workId}/visibility",
    "post",
    "setWorkVisibility",
    "WorkVisibilityResult",
    "WorkVisibilityCommand",
  ],
  [
    "/v1/community/publishing/works/{workId}/timeline-entry",
    "post",
    "setWorkTimelineEntry",
    "WorkTimelineEntryResult",
    "WorkTimelineEntryCommand",
  ],
  [
    "/v1/community/publishing/sessions",
    "post",
    "createPublishingSession",
    "PublishingSession",
    "CreatePublishingSessionCommand",
    { created: true },
  ],
  [
    "/v1/community/publishing/sessions/{sessionId}/heartbeat",
    "post",
    "renewPublishingSession",
    "PublishingSession",
    "PublishingSessionHeartbeatCommand",
  ],
  [
    "/v1/community/publishing/sessions/{sessionId}/discard",
    "post",
    "discardPublishingSession",
    "DiscardedResult",
    "RequestIdentity",
  ],
  [
    "/v1/community/publishing/sessions/{sessionId}/readiness",
    "post",
    "checkPublishingSessionReadiness",
    "PublishingReadiness",
    "PublishingReadinessCommand",
    { conflict: "The session has ended (discarded or submitted)" },
  ],
  [
    "/v1/community/publishing/items",
    "post",
    "registerMediaItem",
    "PublishingMediaItem",
    "RegisterMediaItemCommand",
    {
      created: true,
      details:
        "For Standard stills use standard-image-v1. Reuse the original requestId and declaration after an unknown registration response. A successful replay returns the original item and component identities.",
    },
  ],
  [
    "/v1/community/publishing/items/{itemId}",
    "get",
    "readMediaItem",
    "PublishingMediaItem",
    null,
    {
      details:
        "Read the current component state before deciding to retransmit after an unknown upload or reset answer. A received or verified component already has its bytes. An unavailable read leaves recovery unresolved.",
    },
  ],
  [
    "/v1/community/publishing/items/{itemId}/progress",
    "get",
    "readMediaItemProgress",
    "PublishingMediaItemProgress",
    null,
    {
      details:
        "While processing is active, use the existing 1, 2, 3 and 5 second polling delays with a 5 second cap. Failed reads back off at 5, 8, 13, 20 and 30 seconds with a 30 second cap. Continue while preview or high-resolution processing is pending, including after a Standard preview is ready. Stop on cancellation, pause, or once neither lane needs polling.",
    },
  ],
  [
    "/v1/community/publishing/items/{itemId}/processing/retry",
    "post",
    "retryMediaItemProcessing",
    "PublishingMediaItemProgress",
    "RequestIdentity",
    {
      details:
        "Retries eligible high-resolution processing of verified media and retains the existing previews. The client supplies no bytes.",
    },
  ],
  [
    "/v1/community/publishing/items/{itemId}/cancel",
    "post",
    "cancelMediaItem",
    "PublishingMediaItem",
    "RequestIdentity",
  ],
  [
    "/v1/community/publishing/items/{itemId}/components/{role}/reset",
    "post",
    "resetMediaComponent",
    "PublishingMediaItem",
    "ResetMediaComponentCommand",
    {
      conflict:
        "CONFLICT with upload_attempt_changed when guarded recovery finds committed bytes, a different active attempt or a component that is no longer eligible. A reused request identity with different content or an unsafe explicit reset also conflicts.",
      details:
        "For interrupted transfers send expectedAttempt from the saved x-upload-attempt. The Backend resets that receiving attempt atomically. An already awaiting component is returned as is. Exact retries return the original item snapshot without stopping a newer transfer. After an unknown reset result, read current state before starting a fresh transfer. Omitting expectedAttempt retains the existing explicit reset behavior.",
    },
  ],
  [
    "/v1/community/publishing/submissions",
    "post",
    "submitWork",
    "WorkSubmissionResult",
    "WorkSubmissionCommand",
    {
      details:
        "Persist one requestId and the immutable submission data. If the response is lost, query readWorkSubmissionReceipt before retrying. An exact retry uses the original requestId and submission data so it cannot create a second work.",
    },
  ],
  [
    "/v1/community/publishing/submissions/{requestId}",
    "get",
    "readWorkSubmissionReceipt",
    "WorkSubmissionReceipt",
    null,
    {
      details:
        "Returns the committed confirmation for this account and requestId. A 404 means no receipt is currently available to that account. Retry an unconfirmed submission only with the same request identity and immutable payload.",
    },
  ],
];
// Permanently deleting an own work is a publishing command: the account
// assertion is required like on every other publishing command.
const deleteOperation = authorCommunityPaths["/v1/community/works/{workId}"]!
  .delete as {
  readonly parameters: readonly { readonly name?: string }[];
  readonly responses: object;
};
authorCommunityPaths["/v1/community/works/{workId}"]!.delete = {
  ...deleteOperation,
  parameters: deleteOperation.parameters.map((parameter) =>
    parameter.name === "x-author-account" ? accountAssertion : parameter,
  ),
  responses: { ...deleteOperation.responses, "403": closedBetaRestricted },
};
for (const [path, method, name, output, input, options] of publishingRoutes) {
  authorCommunityPaths[path] ??= {};
  authorCommunityPaths[path][method] = publishingOperation(
    name,
    path,
    output,
    input,
    options,
  );
}
authorCommunityPaths["/v1/community/publishing/uploads/{componentId}"] = {
  post: {
    ...publishingOperation(
      "uploadMediaComponent",
      "/v1/community/publishing/uploads/{componentId}",
      "PublishingUploadResult",
      null,
    ),
    description:
      "Direct native use is available in Development before S1. Send one registered media component as a raw stream. Content-Length must equal the declared component size and the server checksum is authoritative. A cancelled or superseded attempt answers CONFLICT without storing bytes. After a lost answer to a fully sent transfer, read the item state for at most 30 seconds before considering one recovery attempt. Send a new attempt UUID with the complete body only when a successful read confirms missing bytes. Reset a still-receiving prior attempt with its persisted UUID first. A refusal may arrive during the upload. The server discards bytes for a bounded interval before closing the connection. A transfer with no bytes for two minutes closes without an answer. Private, no-store.",
    parameters: [
      {
        name: "componentId",
        in: "path",
        required: true,
        schema: pathSchema("componentId"),
      },
      accountAssertion,
      {
        name: "x-upload-attempt",
        in: "header",
        required: true,
        description:
          "UUID of this transfer attempt. Persist it for guarded reset and use a fresh UUID for a new transfer.",
        schema: { type: "string", format: "uuid" },
      },
      {
        name: "content-length",
        in: "header",
        required: true,
        description: "Exactly the declared component bytes.",
        schema: { type: "integer", minimum: 1 },
      },
    ],
    requestBody: {
      required: true,
      content: {
        "application/octet-stream": {
          schema: { type: "string", format: "binary" },
        },
      },
    },
    responses: {
      "200": response("PublishingUploadResult"),
      ...publishingFailures,
      "409": failure(
        "The transfer was cancelled or superseded, or another transfer of the component is in progress; nothing was stored",
      ),
      "413": failure("More bytes than the declared component size"),
      "422": failure(
        "Missing or invalid transfer headers, a length other than the declared size, or fewer bytes than declared",
      ),
    },
  },
};
authorCommunityPaths[
  "/v1/community/publishing/media/{itemId}/{variant}/{editKey}"
] = {
  get: {
    ...operation(
      "readPublishingMedia",
      "/v1/community/publishing/media/{itemId}/{variant}/{editKey}",
      null,
      null,
      false,
    ),
    description:
      "Direct native use is available in Development before S1. One derivative of a media item for its edit key; sources and originals are never addressable. The owner reads its own items; anyone else only derivatives of an eligible public work. Supports one byte range; a Range header with another unit or several ranges is ignored and the whole derivative is sent. Accepts no query. Private, no-store with Vary: Authorization.",
    parameters: [
      ...["itemId", "variant", "editKey"].map((name) => ({
        name,
        in: "path",
        required: true,
        schema: pathSchema(name),
      })),
      {
        name: "range",
        in: "header",
        required: false,
        description:
          "One byte range: bytes=start-end, bytes=start- or bytes=-length. Other units and several ranges are ignored.",
        schema: { type: "string" },
      },
    ],
    responses: {
      "200": {
        description: "The whole derivative; private, no-store.",
        content: {
          "image/webp": { schema: { type: "string", format: "binary" } },
          "video/mp4": { schema: { type: "string", format: "binary" } },
        },
      },
      "206": {
        description: "The requested byte range with Content-Range.",
        content: {
          "image/webp": { schema: { type: "string", format: "binary" } },
          "video/mp4": { schema: { type: "string", format: "binary" } },
        },
      },
      "401": failure("Invalid credential"),
      "403": closedBetaRestricted,
      "404": failure("Unavailable media"),
      "416": {
        description:
          "The byte range is malformed or outside the derivative; Content-Range names its length.",
      },
      "422": failure("A query string was supplied"),
      "503": failure("Service or media unavailable"),
    },
  },
};

// messaging-notification-foundation-v1: authenticated Development activity only.
for (const [path, method, id, result, body] of [
  [
    "/v1/community/notifications",
    "get",
    "readNotifications",
    "NotificationPage",
    null,
  ],
  [
    "/v1/community/notifications/read",
    "post",
    "markObservedNotificationsRead",
    null,
    "NotificationRead",
  ],
  [
    "/v1/community/mentions",
    "get",
    "lookupMentionPeople",
    "MentionLookupPage",
    null,
  ],
] as const)
  authorCommunityPaths[path] = {
    [method]: operation(id, path, result, body, true),
  };
authorCommunityPaths["/v1/community/notifications"]!.get = {
  ...(authorCommunityPaths["/v1/community/notifications"]!.get as object),
  parameters: [
    {
      name: "filter",
      in: "query",
      schema: {
        type: "string",
        enum: ["all", "likes", "comments", "mentions"],
        default: "all",
      },
    },
    {
      name: "limit",
      in: "query",
      schema: { type: "integer", minimum: 1, maximum: 50, default: 20 },
    },
    {
      name: "cursor",
      in: "query",
      schema: { type: "string", maxLength: 4096 },
      description:
        "Owner/filter-scoped signed snapshot cursor; resync when expired.",
    },
  ],
};
authorCommunityPaths["/v1/community/mentions"]!.get = {
  ...(authorCommunityPaths["/v1/community/mentions"]!.get as object),
  parameters: [
    {
      name: "q",
      in: "query",
      required: true,
      schema: { type: "string", minLength: 2, maxLength: 40 },
    },
  ],
};
authorCommunityPaths["/v1/community/notifications/stream"] = {
  get: {
    operationId: "streamNotificationRefresh",
    security: [{ session: [] }],
    description:
      "Development only; one backend process. Authenticated refresh signals, no bodies or resume IDs. Reconnect performs a bounded HTTP resync. Session is revalidated before each signal and every 15 seconds.",
    responses: {
      "200": {
        description: "Unbuffered private stream; disconnect cancels upstream.",
        content: { "text/event-stream": { schema: { type: "string" } } },
      },
      "401": failure("Valid session required"),
      "422": failure("Queries and Last-Event-ID are not accepted"),
      "503": failure("Connection bound reached"),
    },
  },
};

// #358: derivatives remain private to the currently authorized comment audience.
const commentImagePath =
  "/v1/community/discussion/images/{commentId}/{itemId}/{variant}";
const commentImageRead = {
  ...operation("readDiscussionImage", commentImagePath, null, null, false),
  description:
    "Rechecks comment, root, target publication, blocks and moderation on every read. Own pending images are private; hidden or deleted bodies and removed threads are unavailable. Sources and arbitrary media IDs are never served. No query; private, no-store; GET/HEAD and one byte range supported.",
  parameters: [
    ...["commentId", "itemId", "variant"].map((name) => ({
      name,
      in: "path",
      required: true,
      schema:
        name === "variant"
          ? { type: "string", enum: ["thumb", "display", "full"] }
          : pathSchema(name),
    })),
    {
      name: "Range",
      in: "header",
      required: false,
      schema: { type: "string" },
    },
  ],
  responses: {
    "200": {
      description: "Authorized processed still image; private, no-store.",
      content: {
        "image/webp": { schema: { type: "string", format: "binary" } },
      },
    },
    "206": { description: "Authorized byte range" },
    "401": failure("Invalid session"),
    "404": failure("Image or its comment/target unavailable"),
    "416": failure("Unsatisfiable range"),
    "503": failure("Media unavailable"),
  },
};
authorCommunityPaths[commentImagePath] = {
  get: commentImageRead,
  head: { ...commentImageRead, operationId: "headDiscussionImage" },
};
