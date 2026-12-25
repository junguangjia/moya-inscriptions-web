import { reportingPaths } from "./reporting-openapi.js";
import { reportingJsonSchemas } from "@moya/contracts/json-schema";
import { authPaths } from "./auth-openapi.js";
import { authorCommunityPaths } from "./author-community-openapi.js";
import { articleAuthoringPaths } from "./article-authoring-openapi.js";
import {
  authJsonSchemas,
  feedbackJsonSchemas,
  analyticsJsonSchemas,
  authorCommunityJsonSchemas,
  workPublishingJsonSchemas,
  articleAuthoringJsonSchemas,
} from "@moya/contracts/json-schema";
import type { ApiErrorCode } from "@moya/contracts";
import {
  apiErrorJsonSchema,
  catalogCitationScopeJsonSchema,
  catalogCommentIdJsonSchema,
  catalogCommentJsonSchema,
  catalogCommentPageJsonSchema,
  catalogCommentReplyJsonSchema,
  catalogCommentReplyPageJsonSchema,
  catalogCommentListingTransportQueryJsonSchema,
  catalogCommentTransportQueryJsonSchema,
  catalogContributorJsonSchema,
  catalogContributorRoleJsonSchema,
  catalogDetailJsonSchema,
  catalogZoomBlocksJsonSchema,
  catalogIdJsonSchema,
  commentAuthorJsonSchema,
  createCatalogCommentReplyRequestJsonSchema,
  createCatalogCommentRequestJsonSchema,
  catalogKindJsonSchema,
  catalogListTransportQueryJsonSchema,
  catalogPageJsonSchema,
  catalogSummaryJsonSchema,
  catalogSearchMatchKindJsonSchema,
  catalogSearchTransportQueryJsonSchema,
  catalogSearchItemJsonSchema,
  catalogSearchPageJsonSchema,
  healthResponseJsonSchema,
  mediaIdJsonSchema,
  productAccessJsonSchema,
  publicMediaJsonSchema,
  publicSourceCitationJsonSchema,
  publicUserIdJsonSchema,
  publicUserProfileJsonSchema,
} from "@moya/contracts/json-schema";

type JsonObject = Record<string, unknown>;
type JsonValue = JsonObject | JsonValue[] | boolean | number | string | null;

const asJsonObject = (value: unknown): JsonObject => value as JsonObject;

/** Standalone Contracts/MCP schemas retain local refs; embedding gives them a document location. */
const componentSchemas = (schemas: Record<string, unknown>): JsonObject =>
  Object.fromEntries(
    Object.entries(schemas).map(([name, schema]) => {
      const prefix = `#/components/schemas/${name.replaceAll("~", "~0").replaceAll("/", "~1")}/`;
      const embed = (value: unknown): unknown => {
        if (Array.isArray(value)) return value.map(embed);
        if (value !== null && typeof value === "object")
          return Object.fromEntries(
            Object.entries(value).map(([key, item]) => [
              key,
              key === "$ref" &&
              typeof item === "string" &&
              item.startsWith("#/$defs/")
                ? prefix + item.slice(2)
                : embed(item),
            ]),
          );
        return value;
      };
      return [name, embed(schema)];
    }),
  );

const schemaProperty = (schema: unknown, propertyName: string): JsonObject => {
  const properties = asJsonObject(asJsonObject(schema).properties);
  const property = properties[propertyName];
  if (property === undefined) {
    throw new Error(`Missing contract schema property: ${propertyName}`);
  }
  return asJsonObject(property);
};

const queryParameter = (name: string, schema: JsonObject) => ({
  name,
  in: "query",
  required: false,
  schema,
});

const jsonResponse = (description: string, schemaName: string) => ({
  description,
  content: {
    "application/json": {
      schema: { $ref: `#/components/schemas/${schemaName}` },
    },
  },
});

const apiErrorResponse = (description: string, code: ApiErrorCode) =>
  jsonResponse(`${description}; error code ${code}.`, "ApiError");

const listQueryParameters = ["kind", "page", "pageSize"].map((name) =>
  queryParameter(
    name,
    schemaProperty(catalogListTransportQueryJsonSchema, name),
  ),
);

const pathParameter = (
  name: string,
  schemaName: string,
  description: string,
) => ({
  name,
  in: "path",
  required: true,
  description,
  schema: { $ref: `#/components/schemas/${schemaName}` },
});

const jsonRequestBody = (description: string, schemaName: string) => ({
  description,
  required: true,
  content: {
    "application/json": {
      schema: { $ref: `#/components/schemas/${schemaName}` },
    },
  },
});

const catalogIdPathParameter = pathParameter(
  "catalogId",
  "CatalogId",
  "Opaque platform CatalogId of a currently published record.",
);
const mediaIdPathParameter = pathParameter(
  "mediaId",
  "MediaId",
  "Opaque platform MediaId of one image of the record.",
);
const commentIdPathParameter = pathParameter(
  "commentId",
  "CatalogCommentId",
  "Opaque platform id of a visible root comment.",
);
const commentPageParameters = ["page", "pageSize"].map((name) =>
  queryParameter(
    name,
    schemaProperty(catalogCommentTransportQueryJsonSchema, name),
  ),
);

/** The root listing adds `pinned`; the reply page keeps the plain page query. */
const commentListingParameters = ["page", "pageSize", "pinned"].map((name) =>
  queryParameter(
    name,
    schemaProperty(catalogCommentListingTransportQueryJsonSchema, name),
  ),
);

/** Shared by both comment write operations (amendment decision 1). */
const commentWriteResponses = (
  createdDescription: string,
  schemaName: string,
) => ({
  "201": jsonResponse(createdDescription, schemaName),
  "202": jsonResponse(
    `${createdDescription} It entered moderation under PRE_MODERATION and is not visible until the Owner approves it.`,
    schemaName,
  ),
  "400": apiErrorResponse("Invalid query", "INVALID_QUERY"),
  "401": apiErrorResponse("A valid session is required", "UNAUTHENTICATED"),
  "404": apiErrorResponse(
    "The Catalog record or root comment is not available",
    "ITEM_NOT_FOUND",
  ),
  "422": apiErrorResponse("The submitted body is invalid", "INVALID_INPUT"),
  "500": apiErrorResponse("Internal service error", "INTERNAL_ERROR"),
  "503": apiErrorResponse(
    "Service is temporarily unavailable",
    "SERVICE_UNAVAILABLE",
  ),
});

const commentReadResponses = (description: string, schemaName: string) => ({
  "200": jsonResponse(description, schemaName),
  "400": apiErrorResponse("Invalid query", "INVALID_QUERY"),
  "404": apiErrorResponse(
    "The Catalog record or root comment is not available",
    "ITEM_NOT_FOUND",
  ),
  "500": apiErrorResponse("Internal service error", "INTERNAL_ERROR"),
  "503": apiErrorResponse(
    "Service is temporarily unavailable",
    "SERVICE_UNAVAILABLE",
  ),
});

export const openApiDocument: JsonObject = {
  openapi: "3.1.1",
  jsonSchemaDialect: "https://json-schema.org/draft/2020-12/schema",
  info: {
    title: "由艺（Yoyi）Public API",
    version: "1.0.0",
    description:
      "Inscription-first, read-only access to the public Catalog, plus the Community V1 current-user identity. Operational health is unversioned; public contracts use /v1.",
  },
  paths: {
    "/v1/analytics/events": {
      post: {
        operationId: "collectProductAnalyticsBatch",
        summary:
          "Bounded first-party product events through the trusted Web relay",
        description:
          "Called by the same-origin Web relay, not directly by browsers. Maximum 20 events and 32768 UTF-8 bytes; no query parameters. Client IP comes only from the independently verified ingress/relay and optional user identity from the Backend session. Client-provided IP or user identity fields are rejected. Development and disabled collection store nothing; Owner, configured test accounts and opted-out devices are excluded before persistence. This endpoint serves no product content and is independently admitted in closed-beta mode.",
        security: [{ analyticsRelay: [] }],
        requestBody: {
          required: true,
          content: {
            "application/json": {
              schema: { $ref: "#/components/schemas/AnalyticsBatch" },
            },
          },
        },
        responses: {
          "202": jsonResponse(
            "Accepted or excluded without storing events.",
            "AnalyticsBatchResult",
          ),
          "400": {
            description: "Invalid envelope, timestamp, query or body size.",
          },
          "401": { description: "Untrusted analytics relay." },
          "405": { description: "Only POST is supported." },
          "500": {
            description:
              "Storage temporarily unavailable; the browser uses bounded retries.",
          },
        },
      },
    },
    ...reportingPaths,
    ...authorCommunityPaths,
    ...articleAuthoringPaths,
    ...authPaths,
    "/health": {
      get: {
        operationId: "getHealth",
        summary: "Operational readiness",
        description:
          "Unversioned operational endpoint. Query parameters are not accepted.",
        responses: {
          "200": jsonResponse("Service is ready.", "HealthResponse"),
          "400": apiErrorResponse("Invalid query", "INVALID_QUERY"),
          "503": apiErrorResponse(
            "Service is temporarily unavailable",
            "SERVICE_UNAVAILABLE",
          ),
        },
      },
    },
    "/v1/catalog": {
      get: {
        operationId: "listCatalog",
        summary: "List public Catalog entries",
        description:
          "Only kind, page, and pageSize are accepted. Unknown, duplicate, or invalid query parameters return INVALID_QUERY.",
        parameters: listQueryParameters,
        responses: {
          "200": jsonResponse(
            "A page of public Catalog entries.",
            "CatalogPage",
          ),
          "400": apiErrorResponse("Invalid query", "INVALID_QUERY"),
          "500": apiErrorResponse("Internal service error", "INTERNAL_ERROR"),
          "503": apiErrorResponse(
            "Service is temporarily unavailable",
            "SERVICE_UNAVAILABLE",
          ),
        },
      },
    },
    "/v1/catalog-search": {
      get: {
        operationId: "searchCatalog",
        summary: "Search the public Catalog",
        description:
          "Required nonblank q (at most 200 UTF-16 code units), optional kind/page/pageSize. Unknown, duplicate or invalid parameters return INVALID_QUERY. Fixed OpenCC 1.4.1 t2s normalization and whitespace-separated same-record AND; percent, underscore and backslash are literal. Original title exact, existing alias exact, normalized exact, title/alias partial, structured and body tiers apply before deterministic CatalogId pagination. No typo correction, unapproved variants, historicalContext or scholarlyResearch. Missing/stale derived data is SERVICE_UNAVAILABLE, never an empty-result fallback.",
        parameters: ["q", "kind", "page", "pageSize"].map((name) => ({
          ...queryParameter(
            name,
            schemaProperty(catalogSearchTransportQueryJsonSchema, name),
          ),
          required: name === "q",
        })),
        responses: {
          "200": jsonResponse(
            "A page of ordered Catalog search results with truthful matchKind; query text is not echoed.",
            "CatalogSearchPage",
          ),
          "400": apiErrorResponse("Invalid query", "INVALID_QUERY"),
          "500": apiErrorResponse("Internal service error", "INTERNAL_ERROR"),
          "503": apiErrorResponse(
            "Service is temporarily unavailable",
            "SERVICE_UNAVAILABLE",
          ),
        },
      },
    },
    "/v1/catalog/{catalogId}": {
      get: {
        operationId: "getCatalogById",
        summary: "Get one public Catalog entry",
        description: "Catalog detail lookup accepts no query parameters.",
        parameters: [
          {
            name: "catalogId",
            in: "path",
            required: true,
            description: "Opaque platform CatalogId.",
            schema: { $ref: "#/components/schemas/CatalogId" },
          },
        ],
        responses: {
          "200": jsonResponse(
            "The requested public Catalog entry.",
            "CatalogDetail",
          ),
          "400": apiErrorResponse("Invalid query", "INVALID_QUERY"),
          "404": apiErrorResponse("Catalog entry not found", "ITEM_NOT_FOUND"),
          "500": apiErrorResponse("Internal service error", "INTERNAL_ERROR"),
          "503": apiErrorResponse(
            "Service is temporarily unavailable",
            "SERVICE_UNAVAILABLE",
          ),
        },
      },
    },
    "/v1/catalog/{catalogId}/media/{mediaId}/zoom-blocks": {
      get: {
        operationId: "getCatalogMediaZoomBlocks",
        summary: "Get the deep-zoom blocks of one Catalog image",
        description:
          "Answers only while the image's Catalog Detail entry carries a `zoom` frame: the frame, block edge and overlap, and one opaque URL per block in row-major order. A client derives each block's rectangle from its index and fetches the returned URL as-is. A configured Development Backend serves local block URLs through readDevelopmentCatalogRendition. Any other image, or an image whose blocks cannot all be delivered now, answers 404. Accepts no query parameters.",
        security: [{}, { session: [] }],
        parameters: [catalogIdPathParameter, mediaIdPathParameter],
        responses: {
          "200": jsonResponse(
            "The blocks of the requested image.",
            "CatalogZoomBlocks",
          ),
          "400": apiErrorResponse("Invalid query", "INVALID_QUERY"),
          "401": apiErrorResponse(
            "Closed beta requires a valid session",
            "UNAUTHENTICATED",
          ),
          "403": apiErrorResponse(
            "The account is not admitted to closed beta",
            "ACCESS_RESTRICTED",
          ),
          "404": apiErrorResponse("No deliverable blocks", "ITEM_NOT_FOUND"),
          "500": apiErrorResponse("Internal service error", "INTERNAL_ERROR"),
          "503": apiErrorResponse(
            "Service is temporarily unavailable",
            "SERVICE_UNAVAILABLE",
          ),
        },
      },
    },
    "/v1/development/catalog-renditions/{renditionId}": {
      get: {
        operationId: "readDevelopmentCatalogRendition",
        summary: "Read a published Development Catalog rendition or zoom block",
        description:
          "Available in synthetic Development with a local publishing store. Fetch the exact returned URL with GET and no query. Delivers the whole committed rendition or zoom block only while its media is in the current published Catalog projection. Send the session only to the configured Backend origin, including when closed beta requires it. If the bytes become unavailable, use another image variant already listed in the parent response.",
        security: [{}, { session: [] }],
        parameters: [
          {
            name: "renditionId",
            in: "path",
            required: true,
            description: "Opaque rendition identity from the returned URL.",
            schema: {
              type: "string",
              pattern: "^media-rendition-[0-9a-f]{32}$",
            },
          },
        ],
        responses: {
          "200": {
            description:
              "Whole committed image. JPEG is used only for zoom blocks.",
            headers: {
              "Content-Length": { schema: { type: "integer", minimum: 1 } },
              "Cache-Control": { schema: { const: "private, no-store" } },
              "X-Content-Type-Options": { schema: { const: "nosniff" } },
            },
            content: {
              "image/webp": { schema: { type: "string", format: "binary" } },
              "image/jpeg": { schema: { type: "string", format: "binary" } },
            },
          },
          "401": apiErrorResponse(
            "Closed beta requires a valid session",
            "UNAUTHENTICATED",
          ),
          "403": apiErrorResponse(
            "The account is not admitted to closed beta",
            "ACCESS_RESTRICTED",
          ),
          "404": apiErrorResponse(
            "Unavailable rendition or zoom block, or a query was supplied",
            "ITEM_NOT_FOUND",
          ),
          "500": apiErrorResponse("Internal service error", "INTERNAL_ERROR"),
          "503": apiErrorResponse(
            "Closed beta session or admission store is temporarily unavailable",
            "SERVICE_UNAVAILABLE",
          ),
        },
      },
    },
    "/v1/catalog/{catalogId}/comments": {
      get: {
        operationId: "listCatalogComments",
        summary: "List visible comments on one Catalog record",
        description:
          "Anonymous read returning one combined list: `hot`, at most three visible root comments ranked by their number of currently visible replies (positive scores only; ties to the newer comment, then the greater id), followed by `items`, the remaining visible roots newest first. A root never appears in both. Each root carries a bounded first page of its visible replies (oldest first) and its visible reply total. Without `pinned` the hot section is selected afresh; a load-more request passes the hot ids it already holds as `pinned`, receives an empty `hot` and pages the latest list with exactly those roots excluded, so the sequence neither repeats nor drops a root when the hot selection moves. Offset pagination is still not stable under concurrent inserts; a client refreshes the whole list to resynchronize. Pending and hidden items never count and never appear.",
        parameters: [catalogIdPathParameter, ...commentListingParameters],
        responses: commentReadResponses(
          "The hot section and one page of the latest visible comments.",
          "CatalogCommentPage",
        ),
      },
      post: {
        operationId: "createCatalogComment",
        summary: "Create a comment on one Catalog record",
        description:
          "Requires the session credential. Plain text only, trimmed and bounded; no rich text, mentions, links, media or attachments. Under PRE_MODERATION the comment enters moderation and the response is 202.",
        security: [{ session: [] }],
        parameters: [catalogIdPathParameter],
        requestBody: jsonRequestBody(
          "The comment text.",
          "CreateCatalogCommentRequest",
        ),
        responses: commentWriteResponses(
          "The created comment.",
          "CatalogComment",
        ),
      },
    },
    "/v1/catalog/{catalogId}/comments/{commentId}/replies": {
      get: {
        operationId: "listCatalogCommentReplies",
        summary: "List visible replies under one root comment",
        description:
          "Anonymous read supporting bounded load-more. Reply depth is one: a reply never owns children, and a reply under a root that is not visible is never returned.",
        parameters: [
          catalogIdPathParameter,
          commentIdPathParameter,
          ...commentPageParameters,
        ],
        responses: commentReadResponses(
          "A page of visible replies.",
          "CatalogCommentReplyPage",
        ),
      },
      post: {
        operationId: "createCatalogCommentReply",
        summary: "Reply to one root comment",
        description:
          "Requires the session credential. An answer to a sibling reply stays a sibling under the same root and carries its author as replyTo. Under PRE_MODERATION the reply enters moderation and the response is 202.",
        security: [{ session: [] }],
        parameters: [catalogIdPathParameter, commentIdPathParameter],
        requestBody: jsonRequestBody(
          "The reply text and an optional sibling reply to answer.",
          "CreateCatalogCommentReplyRequest",
        ),
        responses: commentWriteResponses(
          "The created reply.",
          "CatalogCommentReply",
        ),
      },
    },
    "/v1/community/feedback": {
      post: {
        operationId: "submitFeedback",
        summary: "Submit private feedback from settings",
        parameters: [
          {
            name: "x-author-account",
            in: "header",
            required: true,
            description:
              "The authenticated account; omission or mismatch rejects. This header does not authorize a request.",
            schema: { type: "string", pattern: "^user-[0-9a-f]{32}$" },
          },
        ],
        description:
          "Requires a valid account session and x-author-account equal to that account. Saves trimmed text and up to three ready private feedback-purpose images atomically before returning the receipt. Images must be static, uploaded through a no-work temporary publishing session with purpose feedback, and at most 10 MiB each. Retry the same submissionId, message and ordered imageIds to recover the same receipt; changing text or images under the same identity returns CONFLICT. Accepts at most 64 KiB of JSON and no query parameters. No public feedback read route exists.",
        security: [{ session: [] }],
        requestBody: {
          required: true,
          content: {
            "application/json": {
              schema: { $ref: "#/components/schemas/SubmitFeedbackRequest" },
            },
          },
        },
        responses: {
          "201": jsonResponse("Saved feedback receipt", "FeedbackReceipt"),
          "400": apiErrorResponse("Unexpected query", "INVALID_QUERY"),
          "401": apiErrorResponse(
            "Invalid session or missing/mismatched account header",
            "UNAUTHENTICATED",
          ),
          "403": apiErrorResponse(
            "The session account is not admitted to closed beta",
            "ACCESS_RESTRICTED",
          ),
          "409": apiErrorResponse(
            "Submission identity already used",
            "CONFLICT",
          ),
          "422": apiErrorResponse("Invalid feedback body", "INVALID_INPUT"),
          "500": apiErrorResponse(
            "Unexpected feedback error",
            "INTERNAL_ERROR",
          ),
          "503": apiErrorResponse(
            "Feedback store unavailable",
            "SERVICE_UNAVAILABLE",
          ),
        },
      },
    },
    "/v1/me": {
      get: {
        operationId: "getCurrentUser",
        summary: "Current public user",
        description:
          "Identifies the session owner behind the opaque Bearer credential. The Web relay reads it from its HttpOnly cookie. Native clients supply it directly in Development. This identity check remains available to a closed-beta account without product access. It returns the profile only. Expiry comes from the original authentication grant. Accepts no query parameters.",
        security: [{ session: [] }],
        responses: {
          "200": jsonResponse(
            "The session owner's public profile.",
            "PublicUserProfile",
          ),
          "400": apiErrorResponse("Invalid query", "INVALID_QUERY"),
          "401": apiErrorResponse(
            "Missing, malformed, expired, revoked or suspended session",
            "UNAUTHENTICATED",
          ),
          "500": apiErrorResponse("Internal service error", "INTERNAL_ERROR"),
          "503": apiErrorResponse(
            "Service is temporarily unavailable",
            "SERVICE_UNAVAILABLE",
          ),
        },
      },
    },
    "/v1/community/access": {
      get: {
        operationId: "getProductAccess",
        summary: "Product access for the presented session",
        description:
          "Accepts an optional Bearer session and answers current product access standing. In public mode access is granted. In closed_beta mode an absent or unaccepted session yields sign_in_required, a valid unapproved account yields restricted, and an approved account yields granted. Protected operations return 401 UNAUTHENTICATED or 403 ACCESS_RESTRICTED for those first two states respectively. Bootstrap, termination and separately authorized boundaries keep their own rules. Carries no content and no account data. Accepts no query parameters.",
        security: [{}, { session: [] }],
        responses: {
          "200": jsonResponse(
            "The access mode and this session's standing.",
            "ProductAccess",
          ),
          "400": apiErrorResponse("Invalid query", "INVALID_QUERY"),
          "500": apiErrorResponse("Internal service error", "INTERNAL_ERROR"),
          "503": apiErrorResponse(
            "Service is temporarily unavailable",
            "SERVICE_UNAVAILABLE",
          ),
        },
      },
    },
  },
  components: {
    securitySchemes: {
      analyticsRelay: {
        type: "apiKey",
        in: "header",
        name: "X-Moya-Analytics-Relay",
        description:
          "Dedicated server-only relay admission marker; grants neither user nor Owner identity. Never sent to browser code.",
      },
      session: {
        type: "http",
        scheme: "bearer",
        description:
          "Opaque Backend-issued session credential; never a JWT and never readable by browser JavaScript.",
      },
    },
    schemas: {
      ...reportingJsonSchemas,
      ...analyticsJsonSchemas,
      ...componentSchemas(authorCommunityJsonSchemas),
      ...authJsonSchemas,
      ...feedbackJsonSchemas,
      ...workPublishingJsonSchemas,
      ...componentSchemas(articleAuthoringJsonSchemas),
      CatalogId: catalogIdJsonSchema,
      CatalogKind: catalogKindJsonSchema,
      CatalogContributorRole: catalogContributorRoleJsonSchema,
      CatalogContributor: catalogContributorJsonSchema,
      CatalogCitationScope: catalogCitationScopeJsonSchema,
      MediaId: mediaIdJsonSchema,
      PublicMedia: publicMediaJsonSchema,
      PublicSourceCitation: publicSourceCitationJsonSchema,
      CatalogSummary: catalogSummaryJsonSchema,
      CatalogDetail: catalogDetailJsonSchema,
      CatalogZoomBlocks: catalogZoomBlocksJsonSchema,
      CatalogPage: catalogPageJsonSchema,
      CatalogSearchMatchKind: catalogSearchMatchKindJsonSchema,
      CatalogSearchItem: catalogSearchItemJsonSchema,
      CatalogSearchPage: catalogSearchPageJsonSchema,
      PublicUserId: publicUserIdJsonSchema,
      PublicUserProfile: publicUserProfileJsonSchema,
      CatalogCommentId: catalogCommentIdJsonSchema,
      CommentAuthor: commentAuthorJsonSchema,
      CatalogCommentReply: catalogCommentReplyJsonSchema,
      CatalogComment: catalogCommentJsonSchema,
      CatalogCommentPage: catalogCommentPageJsonSchema,
      CatalogCommentReplyPage: catalogCommentReplyPageJsonSchema,
      CreateCatalogCommentRequest: createCatalogCommentRequestJsonSchema,
      CreateCatalogCommentReplyRequest:
        createCatalogCommentReplyRequestJsonSchema,
      HealthResponse: healthResponseJsonSchema,
      ProductAccess: productAccessJsonSchema,
      ApiError: apiErrorJsonSchema,
    },
  },
};

const canonicalize = (value: JsonValue): JsonValue => {
  if (Array.isArray(value)) return value.map(canonicalize);
  if (value !== null && typeof value === "object") {
    return Object.fromEntries(
      Object.entries(value)
        .sort(([left], [right]) => left.localeCompare(right))
        .map(([key, entry]) => [key, canonicalize(entry as JsonValue)]),
    );
  }
  return value;
};

export const serializeOpenApiDocument = (): string =>
  `${JSON.stringify(canonicalize(openApiDocument as JsonValue), null, 2)}\n`;
