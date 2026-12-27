import { readFile } from "node:fs/promises";

import {
  analyticsJsonSchemas,
  reportingJsonSchemas,
  authJsonSchemas,
  feedbackJsonSchemas,
  authorCommunityJsonSchemas,
  workPublishingJsonSchemas,
  articleAuthoringJsonSchemas,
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
  catalogSearchItemJsonSchema,
  catalogSearchPageJsonSchema,
  healthResponseJsonSchema,
  productAccessJsonSchema,
  mediaIdJsonSchema,
  publicMediaJsonSchema,
  publicSourceCitationJsonSchema,
  publicUserIdJsonSchema,
  publicUserProfileJsonSchema,
} from "@moya/contracts/json-schema";
import {
  mediaVariantSchema,
  profileMediaRenditionRoleSchema,
  publishingDirectUploadPartGrantSchema,
  publishingDirectUploadStateSchema,
  signPublishingDirectUploadPartCommandSchema,
  startPublishingDirectUploadCommandSchema,
} from "@moya/contracts/schemas";
import { openApiDocument, serializeOpenApiDocument } from "@moya/public-api";
import { format, resolveConfig } from "prettier";
import { describe, expect, it } from "vitest";

type JsonObject = Record<string, unknown>;

const asObject = (value: unknown): JsonObject => value as JsonObject;
const paths = asObject(openApiDocument.paths);
const schemas = asObject(asObject(openApiDocument.components).schemas);
const getOperation = (path: string): JsonObject =>
  asObject(asObject(paths[path]).get);
const parametersFor = (path: string): JsonObject[] =>
  ((getOperation(path).parameters ?? []) as unknown[]).map(asObject);
const parameterMapFor = (path: string): Map<string, JsonObject> =>
  new Map(
    parametersFor(path).map((parameter) => [String(parameter.name), parameter]),
  );
const responseDescription = (path: string, status: string): string =>
  String(asObject(asObject(getOperation(path).responses)[status]).description);
const schemaProperty = (schema: unknown, propertyName: string): JsonObject =>
  asObject(asObject(asObject(schema).properties)[propertyName]);
const requiredProperties = (schema: unknown): string[] =>
  (asObject(schema).required ?? []) as string[];

/** Work publishing author routes (design §10); the retired Phase 4 draft routes are gone. */
const publishingMethods: Record<string, string[]> = {
  "/v1/community/publishing/limits": ["get"],
  "/v1/community/publishing/direct-upload-capabilities": ["get"],
  "/v1/community/publishing/direct-uploads/{componentId}": ["post"],
  "/v1/community/publishing/direct-uploads/{componentId}/parts": ["post"],
  "/v1/community/publishing/direct-uploads/{componentId}/complete": ["post"],
  "/v1/community/publishing/drafts": ["post", "get"],
  "/v1/community/publishing/drafts/{draftId}": ["get", "delete"],
  "/v1/community/publishing/drafts/{draftId}/save": ["post"],
  "/v1/community/publishing/drafts/{draftId}/snapshot": ["post"],
  "/v1/community/publishing/drafts/{draftId}/history": ["get"],
  "/v1/community/publishing/drafts/{draftId}/restore": ["post"],
  "/v1/community/publishing/drafts/{draftId}/resolve": ["post"],
  "/v1/community/publishing/drafts/{draftId}/readiness": ["post"],
  "/v1/community/publishing/works/{workId}/draft": ["post"],
  "/v1/community/publishing/works/{workId}/editable": ["get"],
  "/v1/community/publishing/works/{workId}/visibility": ["post"],
  "/v1/community/publishing/works/{workId}/timeline-entry": ["post"],
  "/v1/community/publishing/sessions": ["post"],
  "/v1/community/publishing/sessions/{sessionId}/heartbeat": ["post"],
  "/v1/community/publishing/sessions/{sessionId}/discard": ["post"],
  "/v1/community/publishing/sessions/{sessionId}/readiness": ["post"],
  "/v1/community/publishing/items": ["post"],
  "/v1/community/publishing/items/{itemId}": ["get"],
  "/v1/community/publishing/items/{itemId}/progress": ["get"],
  "/v1/community/publishing/items/{itemId}/processing/retry": ["post"],
  "/v1/community/publishing/items/{itemId}/cancel": ["post"],
  "/v1/community/publishing/items/{itemId}/components/{role}/reset": ["post"],
  "/v1/community/publishing/uploads/{componentId}": ["post"],
  "/v1/community/publishing/media/{itemId}/{variant}/{editKey}": ["get"],
  "/v1/community/publishing/submissions": ["post"],
  "/v1/community/publishing/submissions/{requestId}": ["get"],
};

const articleAuthoringMethods: Record<string, string[]> = {
  "/v1/community/article-authoring": ["get", "post"],
  "/v1/community/article-authoring/media": ["get"],
  "/v1/community/article-authoring/{articleId}": ["delete", "get", "put"],
  ...Object.fromEntries(
    ["blocks", "validate", "preview", "publish", "withdraw"].map((action) => [
      `/v1/community/article-authoring/{articleId}/${action}`,
      ["post"],
    ]),
  ),
  "/v1/community/article-authoring/connections": ["get"],
  "/v1/community/article-authoring/connections/{connectionId}/revoke": ["post"],
  "/v1/community/article-authoring/consents/{uid}": ["get"],
  "/v1/community/article-authoring/consents/{uid}/approve": ["post"],
  "/v1/community/article-authoring/consents/{uid}/deny": ["post"],
  "/v1/community/article-authoring/approvals/review": ["post"],
  "/v1/community/article-authoring/approvals": ["post"],
};

/** Approved authenticated reporting and restricted appeal bootstrap additions (#326). */
const reportingMethods: Record<string, string[]> = {
  "/v1/community/reports": ["get", "post"],
  "/v1/community/reports/{caseId}": ["get"],
  "/v1/community/reports/{caseId}/materials": ["post"],
  "/v1/community/reports/{caseId}/statements": ["post"],
  "/v1/community/reports/{caseId}/evidence": ["post"],
  "/v1/community/reports/{caseId}/evidence/{evidenceId}": ["get"],
  "/v1/community/decisions": ["get"],
  "/v1/community/decisions/{decisionId}/appeals": ["post"],
  "/v1/community/reporting-inbox": ["get"],
  "/v1/community/reporting-inbox/{messageId}/read": ["post"],
};
const appealAuthMethods: Record<string, string[]> = {
  "/v1/community/auth/appeals/login": ["post"],
  "/v1/community/auth/appeals/challenges": ["post"],
  "/v1/community/auth/appeals/verify": ["post"],
  "/v1/community/auth/appeals/session": ["get"],
  "/v1/community/auth/appeals/sign-out": ["post"],
};
const nativeAuthOperations = [
  ["challenges", "createSignInChallenge", "200", "AuthChallengeAccepted"],
  ["challenges/verify", "verifySignInChallenge", "200", "AuthVerifyResult"],
  ["registrations", "registerPublicAccount", "201", "AuthRegisteredResult"],
  ["sign-out", "signOutPublicSession", "204", null],
  ["factors/complete", "completeAuthFactor", "200", "AuthFactorUpdatedResult"],
  ["factors/unlink", "unlinkAuthFactor", "200", "AuthFactorUpdatedResult"],
] as const;
const nativeAuthMethods = Object.fromEntries(
  nativeAuthOperations.map(([path]) => [
    `/v1/community/auth/${path}`,
    ["post"],
  ]),
);

describe("inscription-first OpenAPI 3.1.1 contract", () => {
  it("contains exactly the approved Catalog, community, publishing, reporting and appeal routes", () => {
    expect(openApiDocument.openapi).toBe("3.1.1");
    expect(openApiDocument.jsonSchemaDialect).toBe(
      "https://json-schema.org/draft/2020-12/schema",
    );
    expect(asObject(openApiDocument.info).version).toBe("1.0.0");
    expect(Object.keys(paths).sort()).toEqual(
      [
        "/health",
        "/v1/analytics/events",
        "/v1/catalog",
        "/v1/catalog/{catalogId}",
        "/v1/catalog/{catalogId}/comments",
        "/v1/catalog/{catalogId}/comments/{commentId}/replies",
        "/v1/catalog/{catalogId}/media/{mediaId}/zoom-blocks",
        "/v1/catalog-search",
        "/v1/development/catalog-renditions/{renditionId}",
        "/v1/me",
        "/v1/community/access",
        "/v1/community/feedback",
        "/v1/community/discover",
        "/v1/community/discover/queue",
        "/v1/community/discover/interests",
        "/v1/community/filter-options",
        "/v1/community/timeline",
        "/v1/community/timeline/manifest",
        "/v1/community/timeline/parts/{partId}",
        "/v1/community/timeline/post-counts",
        "/v1/community/timeline/{entryId}/posts",
        "/v1/community/content/{type}/{id}/card",
        "/v1/community/content/{type}/{id}/state",
        "/v1/community/content/{type}/{id}/timeline-entry",
        "/v1/community/authors/{authorId}/favorites",
        "/v1/community/authors/{authorId}/likes",
        "/v1/community/discussion/images/{commentId}/{itemId}/{variant}",
        "/v1/community/discussion/{type}/{id}",
        "/v1/community/discussion/{type}/{id}/replies/{rootId}",
        "/v1/community/discussion/{type}/{id}/locate/{commentId}",
        "/v1/community/discussion/items/{commentId}/like",
        "/v1/community/discussion/items/{commentId}/body",
        "/v1/community/discussion/items/{commentId}/branch",
        "/v1/community/me/comments",
        "/v1/community/notifications",
        "/v1/community/notifications/read",
        "/v1/community/notifications/stream",
        "/v1/community/mentions",
        "/v1/community/authors/{authorId}",
        "/v1/community/authors/{authorId}/followers",
        "/v1/community/authors/{authorId}/following",
        "/v1/community/authors/{authorId}/works",
        "/v1/community/content/favorite",
        "/v1/community/content/like",
        "/v1/community/favorites/merge",
        "/v1/community/me/avatar",
        "/v1/community/me/background",
        "/v1/community/me/blocks",
        "/v1/community/me/privacy",
        "/v1/community/me/profile",
        "/v1/community/media",
        "/v1/community/media/{mediaId}",
        "/v1/community/media/{mediaId}/{rendition}",
        "/v1/community/relationships/block",
        "/v1/community/relationships/follow",
        "/v1/community/auth/account",
        "/v1/community/auth/account/deletion",
        "/v1/community/auth/capabilities",
        "/v1/community/auth/passwords/login",
        "/v1/community/auth/passwords/reset",
        "/v1/community/works/{workId}",
        "/v1/community/editorial/articles",
        "/v1/community/editorial/articles/{articleId}",
        "/v1/community/editorial/collections",
        "/v1/community/editorial/collections/{collectionId}",
        "/v1/community/threads",
        "/v1/community/threads/{threadId}",
        "/v1/community/threads/{threadId}/answers",
        "/v1/community/threads/{threadId}/answers/locate/{commentId}",
        "/v1/community/threads/{threadId}/answers/replies/{rootId}",
        "/v1/community/threads/{threadId}/posts",
        "/v1/community/threads/{threadId}/read",
        "/v1/community/messages",
        "/v1/community/messages/unread",
        "/v1/community/messages/with/{authorId}",
        "/v1/community/messages/{conversationId}",
        "/v1/community/messages/{conversationId}/hide",
        "/v1/community/messages/{conversationId}/unhide",
        "/v1/community/messages/{conversationId}/mute",
        "/v1/community/messages/{conversationId}/unmute",
        "/v1/community/messages/{conversationId}/read",
        ...Object.keys(publishingMethods),
        ...Object.keys(reportingMethods),
        ...Object.keys(appealAuthMethods),
        ...Object.keys(nativeAuthMethods),
        "/v1/community/article-authoring",
        "/v1/community/article-authoring/media",
        "/v1/community/article-authoring/{articleId}",
        ...["blocks", "validate", "preview", "publish", "withdraw"].map(
          (action) => `/v1/community/article-authoring/{articleId}/${action}`,
        ),
        "/v1/community/article-authoring/connections",
        "/v1/community/article-authoring/connections/{connectionId}/revoke",
        "/v1/community/article-authoring/consents/{uid}",
        "/v1/community/article-authoring/consents/{uid}/approve",
        "/v1/community/article-authoring/consents/{uid}/deny",
        "/v1/community/article-authoring/approvals/review",
        "/v1/community/article-authoring/approvals",
      ].sort(),
    );
    // The Development session lifecycle is not a Public API operation, and the
    // Owner's operator boundary is an internal subpath, never documented here.
    expect(paths).not.toHaveProperty("/v1/development/sign-in");
    expect(paths).not.toHaveProperty("/v1/development/sign-out");
    expect(paths).not.toHaveProperty("/v1/items");
    expect(paths).not.toHaveProperty("/v1/items/{id}");
    expect(paths).not.toHaveProperty("/v1/search");
    expect(paths).not.toHaveProperty("/v1/categories");
    expect(paths).not.toHaveProperty("/v1/taxonomies");
    for (const name of Object.keys(paths))
      expect(name).not.toMatch(/internal|moderation|publication|operator/iu);
    const operationIds = Object.values(paths).flatMap((pathItem) =>
      Object.values(asObject(pathItem)).map((operation) =>
        String(asObject(operation).operationId),
      ),
    );
    for (const operationId of operationIds)
      expect(operationId).not.toMatch(
        /internal|moderate|publication|operator|suspend/iu,
      );

    const writePaths = new Set([
      "/v1/catalog/{catalogId}/comments",
      "/v1/catalog/{catalogId}/comments/{commentId}/replies",
    ]);
    const authorMethods: Record<string, string[]> = {
      "/v1/community/feedback": ["post"],
      "/v1/community/notifications": ["get"],
      "/v1/community/notifications/read": ["post"],
      "/v1/community/notifications/stream": ["get"],
      "/v1/community/mentions": ["get"],
      "/v1/community/discover": ["get"],
      "/v1/community/filter-options": ["get"],
      "/v1/community/timeline": ["get"],
      "/v1/community/timeline/manifest": ["get"],
      "/v1/community/timeline/parts/{partId}": ["get"],
      "/v1/community/timeline/post-counts": ["get"],
      "/v1/community/timeline/{entryId}/posts": ["get"],
      "/v1/community/content/{type}/{id}/card": ["get"],
      "/v1/community/content/{type}/{id}/state": ["get"],
      "/v1/community/content/{type}/{id}/timeline-entry": ["get"],
      "/v1/community/authors/{authorId}/favorites": ["get"],
      "/v1/community/authors/{authorId}/likes": ["get"],
      "/v1/community/discussion/images/{commentId}/{itemId}/{variant}": [
        "get",
        "head",
      ],
      "/v1/community/discussion/{type}/{id}": ["get", "post"],
      "/v1/community/discussion/{type}/{id}/replies/{rootId}": ["get", "post"],
      "/v1/community/discussion/{type}/{id}/locate/{commentId}": ["get"],
      "/v1/community/discussion/items/{commentId}/like": ["post"],
      "/v1/community/discussion/items/{commentId}/body": ["delete"],
      "/v1/community/discussion/items/{commentId}/branch": ["delete"],
      "/v1/community/me/comments": ["get"],

      "/v1/community/authors/{authorId}": ["get"],
      "/v1/community/authors/{authorId}/followers": ["get"],
      "/v1/community/authors/{authorId}/following": ["get"],
      "/v1/community/authors/{authorId}/works": ["get"],
      "/v1/community/content/favorite": ["post"],
      "/v1/community/content/like": ["post"],
      "/v1/community/favorites/merge": ["post"],
      "/v1/community/me/avatar": ["post"],
      "/v1/community/me/background": ["post"],
      "/v1/community/me/blocks": ["get"],
      "/v1/community/me/privacy": ["post"],
      "/v1/community/me/profile": ["post"],
      "/v1/community/media": ["post"],
      "/v1/community/media/{mediaId}": ["get"],
      "/v1/community/media/{mediaId}/{rendition}": ["get"],
      "/v1/community/relationships/block": ["post"],
      "/v1/community/relationships/follow": ["post"],
      "/v1/community/auth/account": ["get"],
      "/v1/community/auth/account/deletion": ["post"],
      "/v1/community/auth/capabilities": ["get"],
      "/v1/community/auth/passwords/login": ["post"],
      "/v1/community/auth/passwords/reset": ["post"],
      "/v1/community/works/{workId}": ["get", "delete"],
      "/v1/community/editorial/articles": ["get"],
      "/v1/community/editorial/articles/{articleId}": ["get"],
      "/v1/community/editorial/collections": ["get"],
      "/v1/community/editorial/collections/{collectionId}": ["get"],
      "/v1/community/threads": ["get", "post"],
      "/v1/community/threads/{threadId}": ["get"],
      "/v1/community/threads/{threadId}/answers": ["get", "post"],
      "/v1/community/threads/{threadId}/answers/locate/{commentId}": ["get"],
      "/v1/community/threads/{threadId}/answers/replies/{rootId}": [
        "get",
        "post",
      ],
      "/v1/community/threads/{threadId}/posts": ["get"],
      "/v1/community/threads/{threadId}/read": ["post"],
      "/v1/community/messages": ["get", "post"],
      "/v1/community/messages/unread": ["get"],
      "/v1/community/messages/with/{authorId}": ["get"],
      "/v1/community/messages/{conversationId}": ["get"],
      "/v1/community/messages/{conversationId}/hide": ["post"],
      "/v1/community/messages/{conversationId}/unhide": ["post"],
      "/v1/community/messages/{conversationId}/mute": ["post"],
      "/v1/community/messages/{conversationId}/unmute": ["post"],
      "/v1/community/messages/{conversationId}/read": ["post"],
      ...publishingMethods,
      "/v1/community/discover/queue": ["post"],
      ...articleAuthoringMethods,
      ...reportingMethods,
      ...appealAuthMethods,
      ...nativeAuthMethods,
    };
    for (const [name, pathItem] of Object.entries(paths)) {
      expect(Object.keys(asObject(pathItem))).toEqual(
        (name === "/v1/analytics/events" ? ["post"] : authorMethods[name]) ??
          (writePaths.has(name) ? ["get", "post"] : ["get"]),
      );
    }

    expect(
      Object.keys(asObject(getOperation("/health").responses)).sort(),
    ).toEqual(["200", "400", "503"]);
    expect(
      Object.keys(asObject(getOperation("/v1/catalog").responses)).sort(),
    ).toEqual(["200", "400", "500", "503"]);
    expect(
      Object.keys(
        asObject(getOperation("/v1/catalog/{catalogId}").responses),
      ).sort(),
    ).toEqual(["200", "400", "404", "500", "503"]);
    expect(getOperation("/v1/catalog").operationId).toBe("listCatalog");
    expect(getOperation("/v1/catalog/{catalogId}").operationId).toBe(
      "getCatalogById",
    );
    expect(
      Object.keys(asObject(getOperation("/v1/me").responses)).sort(),
    ).toEqual(["200", "400", "401", "500", "503"]);
    expect(getOperation("/v1/me").operationId).toBe("getCurrentUser");
    expect(getOperation("/v1/me").security).toEqual([{ session: [] }]);
    expect(parametersFor("/v1/me")).toEqual([]);
    // closed-beta-access-v1: the access answer is how a caller without a
    // session learns that one is required, so it declares no requirement.
    const access = getOperation("/v1/community/access");
    expect(Object.keys(asObject(access.responses)).sort()).toEqual([
      "200",
      "400",
      "500",
      "503",
    ]);
    expect(access.operationId).toBe("getProductAccess");
    expect(access.security).toEqual([{}, { session: [] }]);
    expect(String(access.description)).toContain("ACCESS_RESTRICTED");
    expect(schemas.ProductAccess).toMatchObject({
      additionalProperties: false,
      required: ["mode", "access"],
    });
    expect(
      asObject(asObject(openApiDocument.components).securitySchemes),
    ).toEqual({
      analyticsRelay: expect.objectContaining({
        type: "apiKey",
        in: "header",
        name: "X-Moya-Analytics-Relay",
      }),
      session: expect.objectContaining({ type: "http", scheme: "bearer" }),
    });
    for (const operation of [
      "/health",
      "/v1/catalog",
      "/v1/catalog/{catalogId}",
      "/v1/catalog-search",
      // Comment reads stay anonymous.
      "/v1/catalog/{catalogId}/comments",
      "/v1/catalog/{catalogId}/comments/{commentId}/replies",
    ])
      expect(getOperation(operation)).not.toHaveProperty("security");
  });

  it("publishes Development rendition bytes and the closed-beta read errors", () => {
    const rendition = getOperation(
      "/v1/development/catalog-renditions/{renditionId}",
    );
    expect(rendition.operationId).toBe("readDevelopmentCatalogRendition");
    expect(rendition.parameters).toMatchObject([
      {
        name: "renditionId",
        required: true,
        in: "path",
        schema: { pattern: "^media-rendition-[0-9a-f]{32}$" },
      },
    ]);
    const renditionResponses = asObject(rendition.responses);
    expect(asObject(renditionResponses["200"]).content).toEqual({
      "image/webp": { schema: { type: "string", format: "binary" } },
      "image/jpeg": { schema: { type: "string", format: "binary" } },
    });
    expect(Object.keys(renditionResponses)).toEqual([
      "200",
      "401",
      "403",
      "404",
      "500",
      "503",
    ]);
    for (const path of [
      "/v1/development/catalog-renditions/{renditionId}",
      "/v1/catalog/{catalogId}/media/{mediaId}/zoom-blocks",
      "/v1/community/timeline",
      "/v1/community/timeline/manifest",
      "/v1/community/timeline/parts/{partId}",
      "/v1/community/timeline/post-counts",
      "/v1/community/timeline/{entryId}/posts",
      "/v1/community/content/{type}/{id}/timeline-entry",
      "/v1/community/editorial/articles",
      "/v1/community/editorial/articles/{articleId}",
      "/v1/community/editorial/collections",
      "/v1/community/editorial/collections/{collectionId}",
    ]) {
      const operation = getOperation(path);
      expect(operation.security).toEqual([{}, { session: [] }]);
      for (const status of ["401", "403"]) {
        expect(asObject(asObject(operation.responses)[status]).content).toEqual(
          {
            "application/json": {
              schema: { $ref: "#/components/schemas/ApiError" },
            },
          },
        );
      }
    }
  });

  it("documents the comment operations, their session requirement and the pending outcome", () => {
    const commentsPath = "/v1/catalog/{catalogId}/comments";
    const repliesPath = "/v1/catalog/{catalogId}/comments/{commentId}/replies";
    const postOperation = (name: string): JsonObject =>
      asObject(asObject(paths[name]).post);

    expect(getOperation(commentsPath).operationId).toBe("listCatalogComments");
    expect(getOperation(repliesPath).operationId).toBe(
      "listCatalogCommentReplies",
    );
    expect(postOperation(commentsPath).operationId).toBe(
      "createCatalogComment",
    );
    expect(postOperation(repliesPath).operationId).toBe(
      "createCatalogCommentReply",
    );

    for (const name of [commentsPath, repliesPath]) {
      expect(
        Object.keys(asObject(getOperation(name).responses)).sort(),
      ).toEqual(["200", "400", "404", "500", "503"]);
      // 202 is the truthful outcome while PRE_MODERATION holds the submission.
      expect(
        Object.keys(asObject(postOperation(name).responses)).sort(),
      ).toEqual(["201", "202", "400", "401", "404", "422", "500", "503"]);
      expect(postOperation(name).security).toEqual([{ session: [] }]);
      expect(
        asObject(asObject(postOperation(name).requestBody).content),
      ).toHaveProperty("application/json");
      const pageParameters = parametersFor(name).filter(
        (parameter) => parameter.in === "query",
      );
      // Only the root listing takes the pinned hot ids of a load-more sequence.
      const listing = name === commentsPath;
      expect(pageParameters.map((parameter) => parameter.name)).toEqual(
        listing ? ["page", "pageSize", "pinned"] : ["page", "pageSize"],
      );
      for (const parameter of pageParameters)
        expect(asObject(parameter.schema)).toEqual(
          schemaProperty(
            listing
              ? catalogCommentListingTransportQueryJsonSchema
              : catalogCommentTransportQueryJsonSchema,
            String(parameter.name),
          ),
        );
    }
    expect(getOperation(commentsPath).description).toContain("hot");
    expect(
      asObject(asObject(schemas.CatalogCommentPage).properties),
    ).toHaveProperty("hot");
    expect(
      asObject(asObject(schemas.CatalogComment).properties),
    ).toHaveProperty("replyTotal");

    expect(asObject(getOperation(commentsPath).responses)["200"]).toMatchObject(
      {
        content: {
          "application/json": {
            schema: { $ref: "#/components/schemas/CatalogCommentPage" },
          },
        },
      },
    );
    expect(asObject(getOperation(repliesPath).responses)["200"]).toMatchObject({
      content: {
        "application/json": {
          schema: { $ref: "#/components/schemas/CatalogCommentReplyPage" },
        },
      },
    });
    expect(responseDescription(commentsPath, "404")).toContain(
      "ITEM_NOT_FOUND",
    );
    expect(
      String(
        asObject(asObject(postOperation(commentsPath).responses)["422"])
          .description,
      ),
    ).toContain("INVALID_INPUT");
  });

  it("keeps moderation state and operator shapes out of the public comment DTOs", () => {
    for (const name of [
      "CatalogComment",
      "CatalogCommentReply",
      "CatalogCommentPage",
      "CatalogCommentReplyPage",
      "CommentAuthor",
    ])
      expect(JSON.stringify(schemas[name]).toLowerCase()).not.toMatch(
        /moderation|pending|hidden|status|handle|operator/u,
      );
    expect(
      Object.keys(asObject(asObject(schemas.CatalogComment).properties)),
    ).toEqual([
      "id",
      "catalogId",
      "author",
      "text",
      "images",
      "createdAt",
      "replies",
      "replyTotal",
    ]);
    expect(
      Object.keys(asObject(asObject(schemas.CatalogCommentReply).properties)),
    ).toEqual(["id", "author", "text", "images", "createdAt", "replyTo"]);
    expect(requiredProperties(schemas.CatalogCommentReply)).not.toContain(
      "replyTo",
    );
    // `deleted` marks only a deleted account (account-deletion-v1); still no
    // status, handle or avatar.
    expect(
      Object.keys(asObject(asObject(schemas.CommentAuthor).properties)),
    ).toEqual(["id", "displayName", "studioName", "deleted"]);
    expect(schemaProperty(schemas.CommentAuthor, "deleted")).toMatchObject({
      const: true,
      type: "boolean",
    });
    expect(requiredProperties(schemas.CommentAuthor)).not.toContain("deleted");
    expect(asObject(schemas.CatalogComment).additionalProperties).toBe(false);
    expect(
      asObject(
        schemaProperty(
          asObject(asObject(schemas.CatalogCommentPage).properties).pageSize
            ? schemas.CatalogCommentPage
            : {},
          "pageSize",
        ),
      ).maximum,
    ).toBe(50);
  });

  it("keeps the filter operation compatible and scopes choices by catalog kind", () => {
    const path = "/v1/community/filter-options";
    expect(getOperation(path).operationId).toBe("readInscriptionFilterOptions");
    expect(parametersFor(path)).toEqual([
      {
        name: "kind",
        in: "query",
        schema: {
          type: "string",
          enum: ["inscription", "calligraphy"],
          default: "inscription",
        },
      },
    ]);
    expect(
      parameterMapFor("/v1/community/discover").get("filters"),
    ).toMatchObject({
      in: "query",
      content: {
        "application/json": {
          schema: { $ref: "#/components/schemas/InscriptionFilters" },
        },
      },
    });
  });

  it("exposes only the approved kind and bounded page parameters", () => {
    const listParameters = parameterMapFor("/v1/catalog");

    expect([...listParameters.keys()]).toEqual(["kind", "page", "pageSize"]);
    expect(parametersFor("/v1/catalog")).toEqual(
      ["kind", "page", "pageSize"].map((name) => ({
        name,
        in: "query",
        required: false,
        schema: schemaProperty(catalogListTransportQueryJsonSchema, name),
      })),
    );
    expect(asObject(listParameters.get("kind")?.schema)).toEqual(
      schemaProperty(catalogListTransportQueryJsonSchema, "kind"),
    );
    expect(asObject(listParameters.get("page")?.schema)).toEqual(
      schemaProperty(catalogListTransportQueryJsonSchema, "page"),
    );
    expect(asObject(listParameters.get("pageSize")?.schema)).toEqual(
      schemaProperty(catalogListTransportQueryJsonSchema, "pageSize"),
    );
    expect(paths).not.toHaveProperty("/v1/search");
    expect(paths).not.toHaveProperty("/v1/categories");
  });

  it("declares strict-query errors for endpoints without query parameters", () => {
    expect(parametersFor("/health")).toEqual([]);
    expect(parametersFor("/v1/catalog/{catalogId}")).toHaveLength(1);
    expect(responseDescription("/health", "400")).toContain("INVALID_QUERY");
    expect(responseDescription("/v1/catalog/{catalogId}", "400")).toContain(
      "INVALID_QUERY",
    );
  });

  it("uses the opaque CatalogId for Catalog lookup", () => {
    const idParameter = parameterMapFor("/v1/catalog/{catalogId}").get(
      "catalogId",
    );
    expect(idParameter).toMatchObject({
      in: "path",
      required: true,
      schema: { $ref: "#/components/schemas/CatalogId" },
    });
    expect(schemas.CatalogId).toEqual(catalogIdJsonSchema);
  });

  it("keeps reporting authenticated and excludes staff identity, claimant and storage fields", () => {
    for (const name of Object.keys(reportingMethods)) {
      for (const operation of Object.values(asObject(paths[name])))
        expect(asObject(operation).security).toEqual([{ session: [] }]);
    }
    const reportProperties = Object.keys(
      asObject(asObject(schemas.CommunityReport).properties),
    );
    for (const privateField of [
      "reporterId",
      "affectedUserId",
      "claimant",
      "snapshot",
      "history",
      "legalHold",
      "allowedActions",
    ])
      expect(reportProperties).not.toContain(privateField);
    const evidenceProperties = Object.keys(
      asObject(asObject(schemas.CommunityReportEvidence).properties),
    );
    expect(evidenceProperties).toEqual([
      "id",
      "fileName",
      "mimeType",
      "size",
      "sensitive",
      "createdAt",
      "downloadPath",
    ]);
    for (const forbidden of ["objectKey", "bucket", "storageKey", "sha256"])
      expect(evidenceProperties).not.toContain(forbidden);
    const binary = asObject(
      asObject(
        getOperation("/v1/community/reports/{caseId}/evidence/{evidenceId}")
          .responses,
      )["200"],
    );
    expect(Object.keys(asObject(binary.content)).sort()).toEqual([
      "application/pdf",
      "image/jpeg",
      "image/png",
      "image/webp",
    ]);
    expect(getOperation("/v1/community/auth/appeals/session").security).toEqual(
      [{ session: [] }],
    );
  });

  it("publishes native auth grants, continuations and the existing session and source boundaries", () => {
    for (const [path, operationId, status, schema] of [
      ...nativeAuthOperations,
      ["passwords/login", "passwordSignIn", "200", "AuthSignedInResult"],
      [
        "passwords/reset",
        "resetPublicAccountPassword",
        "200",
        "AuthPasswordResetResult",
      ],
    ] as const) {
      const operation = asObject(
        asObject(paths[`/v1/community/auth/${path}`]).post,
      );
      const responses = asObject(operation.responses);
      expect(operation.operationId).toBe(operationId);
      expect(String(operation.description)).toContain("Development");
      expect(asObject(responses["401"]).description).toContain(
        "AUTH_SOURCE_UNTRUSTED",
      );
      expect(Object.hasOwn(responses, "403")).toBe(path.startsWith("factors/"));
      const success = asObject(responses[status]);
      if (schema === null) {
        expect(operation).not.toHaveProperty("requestBody");
        expect(success).not.toHaveProperty("content");
      } else {
        expect(operation.requestBody).toHaveProperty("required", true);
        expect(success.content).toEqual({
          "application/json": {
            schema: { $ref: `#/components/schemas/${schema}` },
          },
        });
      }
    }
    expect(
      asObject(asObject(paths["/v1/community/auth/challenges"]).post).security,
    ).toEqual([{}, { session: [] }]);
    for (const path of ["factors/complete", "factors/unlink", "sign-out"]) {
      expect(
        asObject(asObject(paths[`/v1/community/auth/${path}`]).post).security,
      ).toEqual([{ session: [] }]);
    }
    expect(
      asObject(asObject(paths["/v1/community/auth/sign-out"]).post).parameters,
    ).toEqual([
      expect.objectContaining({ name: "x-author-account", required: false }),
    ]);
    expect(schemas.AuthVerifyResult).toHaveProperty("oneOf", expect.any(Array));
    const verifyBranches = asObject(schemas.AuthVerifyResult)
      .oneOf as unknown[];
    expect(
      verifyBranches.map((branch) => schemaProperty(branch, "outcome").const),
    ).toEqual([
      "signed_in",
      "registration_required",
      "password_reset_required",
      "already_registered",
      "reauthenticated",
    ]);
  });

  it("documents A2b closed-beta refusals without moving the evidence upload boundary", () => {
    for (const [path, method] of [
      ["/v1/community/auth/account", "get"],
      ["/v1/community/favorites/merge", "post"],
      ["/v1/community/me/blocks", "get"],
      ["/v1/community/reports", "post"],
      ["/v1/community/media/{mediaId}", "get"],
    ]) {
      const operation = asObject(asObject(paths[path!])[method!]);
      expect(asObject(operation.responses)["403"]).toMatchObject({
        description: expect.stringContaining("ACCESS_RESTRICTED"),
        content: {
          "application/json": {
            schema: { $ref: "#/components/schemas/ApiError" },
          },
        },
      });
    }
    const evidence = asObject(
      asObject(paths["/v1/community/reports/{caseId}/evidence"]).post,
    );
    expect(evidence.responses).not.toHaveProperty("403");
    expect(evidence.parameters).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ name: "x-author-account", required: false }),
      ]),
    );
  });

  it("documents restricted grants separately from token-free Web and identity responses", () => {
    const reference = (name: string) => ({
      "application/json": { schema: { $ref: `#/components/schemas/${name}` } },
    });
    for (const suffix of ["login", "verify"]) {
      const operation = asObject(
        asObject(paths[`/v1/community/auth/appeals/${suffix}`]).post,
      );
      const responses = asObject(operation.responses);
      expect(asObject(responses["200"]).content).toEqual(
        reference("AuthAppealSignedInResult"),
      );
      expect(asObject(responses["401"]).description).toContain(
        "AUTH_SOURCE_UNTRUSTED",
      );
    }
    const grant = schemas.AuthAppealSignedInResult;
    expect(schemaProperty(grant, "outcome").const).toBe("appeal_signed_in");
    expect(
      schemaProperty(schemaProperty(grant, "session"), "token"),
    ).toMatchObject({
      pattern: "^[A-Za-z0-9_-]{43}$",
      type: "string",
    });
    expect(
      schemaProperty(schemas.CommunityAppealLoginResult, "session").properties,
    ).not.toHaveProperty("token");
    expect(
      asObject(schemas.CommunityAppealSession).properties,
    ).not.toHaveProperty("token");
  });

  it("keeps case-authorized operations separate from product admission", () => {
    for (const path of [
      "/v1/community/reports",
      "/v1/community/reporting-inbox",
      "/v1/community/reporting-inbox/{messageId}/read",
      "/v1/community/reports/{caseId}/materials",
      "/v1/community/feedback",
    ]) {
      for (const operation of Object.values(asObject(paths[path]))) {
        const responses = asObject(asObject(operation).responses);
        expect(asObject(responses["403"]).description).toContain(
          "ACCESS_RESTRICTED",
        );
        expect(asObject(responses["500"]).description).toContain(
          "INTERNAL_ERROR",
        );
      }
    }
    for (const path of [
      "/v1/community/decisions",
      "/v1/community/decisions/{decisionId}/appeals",
      "/v1/community/reports/{caseId}",
      "/v1/community/reports/{caseId}/statements",
      "/v1/community/reports/{caseId}/evidence",
      "/v1/community/reports/{caseId}/evidence/{evidenceId}",
    ]) {
      for (const operation of Object.values(asObject(paths[path]))) {
        expect(asObject(operation).parameters).toEqual(
          expect.arrayContaining([
            expect.objectContaining({
              name: "x-author-account",
              required: false,
            }),
          ]),
        );
        expect(asObject(operation).responses).not.toHaveProperty("403");
      }
    }
  });

  it("documents self-service account deletion as a session command bound to the confirmed account", () => {
    // account-deletion-v1: no account identifier in the body; the Session,
    // the required x-author-account and a single-use proof bind it.
    const deletion = asObject(
      asObject(paths["/v1/community/auth/account/deletion"]).post,
    );
    expect(deletion.operationId).toBe("deleteOwnAccount");
    expect(deletion.security).toEqual([{ session: [] }]);
    // r3: only the blocks the account set go; blocks against it stay.
    expect(deletion.description).toContain(
      "the blocks it set (blocks other users set against it stay in force)",
    );
    expect(deletion.description).not.toMatch(/follows, blocks/u);
    expect(
      ((deletion.parameters ?? []) as unknown[]).map(asObject),
    ).toMatchObject([
      { name: "x-author-account", in: "header", required: true },
    ]);
    expect(
      asObject(
        asObject(asObject(deletion.requestBody).content)["application/json"],
      ).schema,
    ).toEqual({ $ref: "#/components/schemas/AuthAccountDeletionRequest" });
    expect(Object.keys(asObject(deletion.responses)).sort()).toEqual([
      "200",
      "401",
      "422",
      "500",
      "503",
    ]);
    expect(
      asObject(
        asObject(asObject(asObject(deletion.responses)["200"]).content)[
          "application/json"
        ],
      ).schema,
    ).toEqual({ $ref: "#/components/schemas/AuthAccountDeletionResult" });
    expect(schemas.AuthAccountDeletionRequest).toMatchObject({
      additionalProperties: false,
      required: ["reauthToken", "idempotencyKey"],
    });
    expect(
      Object.keys(
        asObject(asObject(schemas.AuthAccountDeletionRequest).properties),
      ),
    ).toEqual(["reauthToken", "idempotencyKey"]);
    expect(schemas.AuthAccountDeletionResult).toMatchObject({
      additionalProperties: false,
      required: ["outcome", "deletedAt"],
    });
    expect(JSON.stringify(schemas.AuthAccountDeletionResult)).not.toMatch(
      /token|session/iu,
    );
  });

  it("documents native discussion targets, negotiated images and range delivery", () => {
    const discussion = "/v1/community/discussion/{type}/{id}";
    for (const [path, method] of [
      [discussion, "get"],
      [discussion, "post"],
      [`${discussion}/replies/{rootId}`, "get"],
      [`${discussion}/replies/{rootId}`, "post"],
    ] as const) {
      const operation = asObject(asObject(paths[path])[method]);
      expect(operation.parameters).toEqual(
        expect.arrayContaining([
          expect.objectContaining({
            name: "type",
            schema: { type: "string", enum: ["catalog", "work", "article"] },
          }),
          expect.objectContaining({
            name: "x-yoyi-comment-images",
            required: false,
            schema: { type: "string", enum: ["1"] },
          }),
        ]),
      );
      expect(
        asObject(asObject(operation.responses)["403"]).description,
      ).toContain("ACCESS_RESTRICTED");
    }
    expect(
      parameterMapFor("/v1/community/content/{type}/{id}/state").get("type"),
    ).toHaveProperty("schema.enum", ["catalog", "work"]);
    expect(
      parameterMapFor(`${discussion}/locate/{commentId}`).get("type"),
    ).toHaveProperty("schema.enum", ["catalog", "work", "article"]);
    expect(
      parameterMapFor("/v1/community/me/comments").has("x-yoyi-comment-images"),
    ).toBe(true);

    const images = asObject(
      paths["/v1/community/discussion/images/{commentId}/{itemId}/{variant}"],
    );
    const get = asObject(asObject(images.get).responses);
    const head = asObject(asObject(images.head).responses);
    expect(get["206"]).toMatchObject({
      headers: { "Content-Range": expect.any(Object) },
      content: {
        "image/webp": { schema: { type: "string", format: "binary" } },
      },
    });
    expect(get["422"]).toBeDefined();
    expect(head["206"]).toHaveProperty("headers.Content-Range");
    for (const response of Object.values(head))
      expect(response).not.toHaveProperty("content");
  });

  it("documents the legacy deletion refusal and authenticated branch deletion", () => {
    const items = "/v1/community/discussion/items/{commentId}";
    const body = asObject(asObject(paths[`${items}/body`]).delete);
    const branch = asObject(asObject(paths[`${items}/branch`]).delete);
    expect(body).toMatchObject({
      operationId: "deleteOwnCommentBody",
      deprecated: true,
      security: [{ session: [] }],
    });
    expect(
      Object.keys(asObject(body.responses)).filter((status) =>
        status.startsWith("2"),
      ),
    ).toEqual([]);
    expect(asObject(body.responses)["409"]).toMatchObject({
      content: {
        "application/json": {
          schema: { $ref: "#/components/schemas/ApiError" },
        },
      },
    });
    expect(branch).toMatchObject({
      operationId: "deleteOwnCommentBranch",
      security: [{ session: [] }],
      requestBody: {
        required: true,
        content: {
          "application/json": {
            schema: { $ref: "#/components/schemas/RequestIdentity" },
          },
        },
      },
      responses: {
        "200": {
          content: {
            "application/json": {
              schema: { $ref: "#/components/schemas/DeletedResult" },
            },
          },
        },
      },
    });
  });

  it("documents complete native messaging results and account-scoped requests", () => {
    const operations = [
      [
        "/v1/community/messages/with/{authorId}",
        "get",
        "DirectConversationLookup",
      ],
      ["/v1/community/notifications/read", "post", "NotificationReadResult"],
    ] as const;
    for (const [path, method, schema] of operations) {
      const operation = asObject(asObject(paths[path])[method]);
      expect(asObject(operation.responses)["200"]).toMatchObject({
        content: {
          "application/json": {
            schema: { $ref: `#/components/schemas/${schema}` },
          },
        },
      });
      expect(requiredProperties(schemas[schema])).toEqual([
        method === "get" ? "conversation" : "read",
      ]);
    }
    expect(schemaProperty(schemas.NotificationReadResult, "read").const).toBe(
      true,
    );
    const notificationRead = asObject(
      asObject(paths["/v1/community/notifications/read"]).post,
    );
    expect(asObject(notificationRead.responses)["404"]).toEqual({
      description: "A query string was supplied. No response body.",
    });
    const conversations = getOperation("/v1/community/messages");
    expect(asObject(conversations.responses)["400"]).toBeDefined();
    for (const path of [
      "/v1/community/messages",
      "/v1/community/notifications/stream",
      "/v1/community/mentions",
    ]) {
      const operation = getOperation(path);
      expect(parameterMapFor(path).get("x-author-account")).toHaveProperty(
        "required",
        false,
      );
      expect(asObject(operation.responses)["403"]).toBeDefined();
    }
    expect(getOperation("/v1/community/threads").responses).toHaveProperty(
      "401",
    );
    const markThread = asObject(
      asObject(paths["/v1/community/threads/{threadId}/read"]).post,
    );
    expect(markThread).not.toHaveProperty("requestBody");
    expect(markThread.parameters).toEqual(
      expect.arrayContaining([
        expect.objectContaining({ name: "x-author-account", required: false }),
      ]),
    );
  });

  it("documents Thread proposal as a session command with its refusals", () => {
    // contextual-publish-entry-v1 (Issue #390 r2): the proposer is the
    // Session account; only title or description failures name
    // thread_text_invalid, every other unusable body is the generic refusal.
    const proposal = asObject(asObject(paths["/v1/community/threads"]).post);
    expect(proposal.operationId).toBe("proposeThread");
    expect(proposal.security).toEqual([{ session: [] }]);
    expect(
      ((proposal.parameters ?? []) as unknown[]).map(asObject),
    ).toMatchObject([
      {
        name: "x-yoyi-thread-answers",
        in: "header",
        required: false,
        schema: { type: "string", enum: ["1"] },
      },
      { name: "x-author-account", in: "header", required: false },
    ]);
    expect(
      asObject(
        asObject(asObject(proposal.requestBody).content)["application/json"],
      ).schema,
    ).toEqual({ $ref: "#/components/schemas/ProposeThreadCommand" });
    const responses = asObject(proposal.responses);
    expect(Object.keys(responses).sort()).toEqual([
      "201",
      "400",
      "401",
      "403",
      "404",
      "409",
      "422",
      "503",
    ]);
    expect(
      asObject(asObject(asObject(responses["201"]).content)["application/json"])
        .schema,
    ).toEqual({
      anyOf: [
        { $ref: "#/components/schemas/ThreadSummary" },
        { $ref: "#/components/schemas/ThreadWithAnswers" },
      ],
    });
    const refusals = String(asObject(responses["422"]).description);
    expect(refusals).toContain("thread_text_invalid");
    expect(refusals).toContain("thread_proposal_restricted");
    expect(refusals).toContain("generic INVALID_INPUT message");
    // r2 sets no frequency limit.
    expect(refusals).not.toMatch(/limit/u);
    expect(String(proposal.description)).toContain(
      "There is no frequency limit",
    );
    expect(schemas.ProposeThreadCommand).toMatchObject({
      additionalProperties: false,
      required: ["requestId", "title"],
    });
    expect(
      Object.keys(asObject(asObject(schemas.ProposeThreadCommand).properties)),
    ).toEqual(["requestId", "title", "description"]);
    // The Thread reads no longer claim to be Development only.
    expect(
      String(getOperation("/v1/community/threads").description),
    ).not.toMatch(/Development only/u);
  });

  it("uses only contract-derived public components", () => {
    // Embedding changes only each component's local definition location.
    const standalone = JSON.parse(
      JSON.stringify(schemas, (key, value: unknown) =>
        key === "$ref" && typeof value === "string"
          ? value.replace(
              /^#\/components\/schemas\/[^/]+\/(\$defs\/.*)$/u,
              "#/$1",
            )
          : value,
      ),
    ) as unknown;
    expect(standalone).toEqual({
      ...analyticsJsonSchemas,
      ...reportingJsonSchemas,
      ...authorCommunityJsonSchemas,
      ...authJsonSchemas,
      ...feedbackJsonSchemas,
      ...workPublishingJsonSchemas,
      ...articleAuthoringJsonSchemas,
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
    });
    expect(schemas.PublicUserProfile).toMatchObject({
      additionalProperties: false,
      required: ["id", "handle", "displayName"],
      type: "object",
    });
    expect(
      Object.keys(asObject(asObject(schemas.PublicUserProfile).properties)),
    ).toEqual(["id", "handle", "displayName", "studioName"]);
    expect(JSON.stringify(schemas.PublicUserProfile).toLowerCase()).not.toMatch(
      /status|token|credential|email|phone|avatar/u,
    );
    expect(schemas.CatalogContributorRole).toEqual({
      $schema: "https://json-schema.org/draft/2020-12/schema",
      enum: ["textAuthor", "calligrapher"],
      type: "string",
    });
    expect(schemas.CatalogContributor).toEqual(catalogContributorJsonSchema);
    expect(schemas.CatalogContributor).toMatchObject({
      additionalProperties: false,
      required: ["name", "role"],
      type: "object",
    });
    expect(
      Object.keys(asObject(asObject(schemas.CatalogContributor).properties)),
    ).toEqual(["name", "role", "attribution"]);
    // 传 (catalog-relations-storage-v1, #438): optional, one value.
    expect(
      asObject(asObject(schemas.CatalogContributor).properties).attribution,
    ).toEqual({ enum: ["traditional"], type: "string" });
    expect(schemas.CatalogCitationScope).toEqual({
      $schema: "https://json-schema.org/draft/2020-12/schema",
      enum: [
        "record",
        "description",
        "transcription",
        "historicalContext",
        "scholarlyResearch",
      ],
      type: "string",
    });
    expect(schemas.CatalogKind).toMatchObject({
      enum: ["inscription", "calligraphy"],
      type: "string",
    });
    expect(schemas.PublicMedia).toMatchObject({
      properties: {
        src: {
          allOf: [
            { format: "uri", type: "string" },
            {
              pattern: "^[Hh][Tt][Tt][Pp][Ss]?:\\/\\/",
              type: "string",
            },
          ],
        },
      },
    });
    // unified-media-pipeline-v1: optional rendition candidates and an
    // optional placeholder colour; every candidate src has the src form.
    expect(
      Object.keys(asObject(asObject(schemas.PublicMedia).properties)),
    ).toEqual([
      "id",
      "kind",
      "src",
      "alt",
      "width",
      "height",
      "renditions",
      "placeholderColor",
    ]);
    expect(requiredProperties(schemas.PublicMedia)).toEqual([
      "id",
      "kind",
      "src",
      "alt",
      "width",
      "height",
    ]);
    const renditions = schemaProperty(schemas.PublicMedia, "renditions");
    expect(renditions).toMatchObject({
      type: "array",
      minItems: 1,
      maxItems: 8,
      items: {
        additionalProperties: false,
        required: ["src", "width", "height", "contentType"],
        type: "object",
      },
    });
    expect(
      Object.keys(asObject(asObject(renditions.items).properties)),
    ).toEqual(["src", "width", "height", "contentType"]);
    expect(schemaProperty(renditions.items, "src")).toEqual(
      schemaProperty(schemas.PublicMedia, "src"),
    );
    expect(schemaProperty(schemas.PublicMedia, "placeholderColor")).toEqual({
      pattern: "^#[0-9a-f]{6}$",
      type: "string",
    });

    // Catalog's public boundary remains unchanged. Author-owned document,
    // preview and human consent contracts intentionally use candidate/review
    // vocabulary; they do not expose staff Catalog curation fields.
    const authorSchemaNames = new Set([
      ...Object.keys(authorCommunityJsonSchemas),
      ...Object.keys(authJsonSchemas),
      ...Object.keys(workPublishingJsonSchemas),
      ...Object.keys(articleAuthoringJsonSchemas),
      // Issue #326 authenticated reporting vocabulary is not Catalog curation data.
      ...Object.keys(reportingJsonSchemas),
    ]);
    const serialized = JSON.stringify({
      paths: Object.fromEntries(
        Object.entries(paths).filter(
          ([name]) => !name.startsWith("/v1/community/"),
        ),
      ),
      schemas: Object.fromEntries(
        Object.entries(schemas).filter(
          ([name]) => !authorSchemaNames.has(name),
        ),
      ),
    }).toLowerCase();
    for (const term of [
      "rawsource",
      "candidate",
      "evidence",
      "review",
      "lifecycle",
      "objectkey",
      "object_key",
      "bucket",
      "storageprovider",
      "storage_provider",
      "resolverconfiguration",
      "images",
      "relateditem",
      "categoryids",
      "city",
      "sourceid",
      "source_id",
      "personid",
      "scriptstyleid",
      "citationid",
      "workflow",
    ]) {
      // #358 adds managed images only to comment bodies, not Catalog data.
      const approvedCommentImages = new Set([
        "CatalogComment",
        "CatalogCommentReply",
        "CatalogCommentPage",
        "CatalogCommentReplyPage",
        "CreateCatalogCommentRequest",
        "CreateCatalogCommentReplyRequest",
      ]);
      const checked =
        term === "images"
          ? JSON.stringify({
              ...JSON.parse(serialized),
              schemas: Object.fromEntries(
                Object.entries(schemas).filter(
                  ([name]) =>
                    !authorSchemaNames.has(name) &&
                    !approvedCommentImages.has(name),
                ),
              ),
            }).toLowerCase()
          : serialized;
      expect(checked).not.toContain(term);
    }
  });

  it("exposes bounded card metadata on CatalogSummary and ContentCard while keeping long content fields on CatalogDetail", () => {
    const detailProperties = asObject(
      asObject(schemas.CatalogDetail).properties,
    );
    const summaryProperties = asObject(
      asObject(schemas.CatalogSummary).properties,
    );
    const contentCardProperties = asObject(
      asObject(schemas.ContentCard).properties,
    );
    const cardSharedContentFields = ["contributors", "scriptStyle"];
    const detailOnlyContentFields = [
      "transcription",
      "historicalContext",
      "scholarlyResearch",
    ];
    const summaryOnlyFields = ["excerpt", "excerptSource"];

    expect(Object.keys(summaryProperties).sort()).toEqual(
      [
        "id",
        "kind",
        "title",
        "aliases",
        "summary",
        "periodLabel",
        "province",
        ...cardSharedContentFields,
        ...summaryOnlyFields,
        "representativeMedia",
      ].sort(),
    );
    expect(Object.keys(detailProperties).sort()).toEqual(
      [
        ...Object.keys(summaryProperties).filter(
          (name) => !summaryOnlyFields.includes(name),
        ),
        "dynasty",
        "dateText",
        "prefecture",
        "county",
        "currentLocation",
        "currentCustodian",
        "description",
        "sourceCitations",
        "media",
        ...detailOnlyContentFields,
      ].sort(),
    );

    for (const field of detailOnlyContentFields) {
      expect(detailProperties).toHaveProperty(field);
      expect(summaryProperties).not.toHaveProperty(field);
      expect(requiredProperties(schemas.CatalogDetail)).not.toContain(field);
    }
    for (const field of cardSharedContentFields) {
      expect(detailProperties).toHaveProperty(field);
      expect(summaryProperties).toHaveProperty(field);
      expect(contentCardProperties).toHaveProperty(field);
      expect(requiredProperties(schemas.CatalogDetail)).not.toContain(field);
    }
    for (const field of summaryOnlyFields) {
      expect(summaryProperties).toHaveProperty(field);
      expect(detailProperties).not.toHaveProperty(field);
      expect(contentCardProperties).toHaveProperty(field);
    }
    expect(contentCardProperties).toHaveProperty("periodLabel");

    expect(requiredProperties(schemas.CatalogSummary)).toEqual([
      "id",
      "kind",
      "title",
      "aliases",
    ]);
    expect(requiredProperties(schemas.CatalogDetail)).toEqual([
      "id",
      "kind",
      "title",
      "aliases",
      "sourceCitations",
      "media",
    ]);
    expect(schemaProperty(schemas.CatalogDetail, "contributors")).toMatchObject(
      {
        type: "array",
        minItems: 1,
        maxItems: 50,
        uniqueItems: true,
        items: {
          additionalProperties: false,
          required: ["name", "role"],
          type: "object",
        },
      },
    );
    expect(
      schemaProperty(
        schemaProperty(schemas.CatalogDetail, "contributors").items,
        "name",
      ),
    ).toMatchObject({ minLength: 1, maxLength: 500, type: "string" });
    expect(
      schemaProperty(
        schemaProperty(schemas.CatalogDetail, "contributors").items,
        "role",
      ),
    ).toMatchObject({
      enum: ["textAuthor", "calligrapher"],
      type: "string",
    });
    expect(schemaProperty(schemas.CatalogDetail, "scriptStyle")).toMatchObject({
      minLength: 1,
      maxLength: 2000,
      type: "string",
    });
    expect(
      schemaProperty(schemas.CatalogDetail, "transcription"),
    ).toMatchObject({ minLength: 1, maxLength: 100000, type: "string" });
    for (const field of ["historicalContext", "scholarlyResearch"]) {
      expect(schemaProperty(schemas.CatalogDetail, field)).toMatchObject({
        minLength: 1,
        maxLength: 20000,
        type: "string",
      });
    }
    expect(asObject(schemas.CatalogDetail).additionalProperties).toBe(false);
    expect(asObject(schemas.CatalogSummary).additionalProperties).toBe(false);
  });

  it("exposes optional bounded citation scopes without changing citation identity", () => {
    const citation = asObject(schemas.PublicSourceCitation);
    const appliesTo = schemaProperty(citation, "appliesTo");

    expect(Object.keys(asObject(citation.properties)).sort()).toEqual(
      ["label", "citation", "url", "appliesTo"].sort(),
    );
    expect(requiredProperties(citation)).toEqual(["label"]);
    expect(requiredProperties(citation)).not.toContain("appliesTo");
    expect(appliesTo).toMatchObject({
      type: "array",
      minItems: 1,
      maxItems: 5,
      uniqueItems: true,
      items: {
        enum: [
          "record",
          "description",
          "transcription",
          "historicalContext",
          "scholarlyResearch",
        ],
        type: "string",
      },
    });
    expect(citation.additionalProperties).toBe(false);
    expect(citation).not.toHaveProperty("default");
    expect(appliesTo).not.toHaveProperty("default");
  });

  it("documents the separate native Original multipart capability and lifecycle", () => {
    const publishing = "/v1/community/publishing";
    const upload = `${publishing}/direct-uploads/{componentId}`;
    const cases = [
      [
        `${publishing}/direct-upload-capabilities`,
        "get",
        "getPublishingDirectUploadCapabilities",
        null,
        "PublishingDirectUploadCapabilities",
      ],
      [
        upload,
        "post",
        "startPublishingDirectUpload",
        "StartPublishingDirectUploadCommand",
        "PublishingDirectUploadState",
      ],
      [
        `${upload}/parts`,
        "post",
        "signPublishingDirectUploadPart",
        "SignPublishingDirectUploadPartCommand",
        "PublishingDirectUploadPartGrant",
      ],
      [
        `${upload}/complete`,
        "post",
        "completePublishingDirectUpload",
        "CompletePublishingDirectUploadCommand",
        "PublishingDirectUploadState",
      ],
    ] as const;
    for (const [path, method, operationId, command, output] of cases) {
      const operation = asObject(asObject(paths[path])[method]);
      expect(operation.operationId).toBe(operationId);
      expect(operation.security).toEqual([{ session: [] }]);
      const parameters = (operation.parameters as unknown[]).map(asObject);
      if (command === null) {
        expect(parameters).toEqual([]);
        expect(operation).not.toHaveProperty("requestBody");
      } else {
        expect(parameters).toEqual(
          expect.arrayContaining([
            expect.objectContaining({
              name: "componentId",
              in: "path",
              required: true,
            }),
            expect.objectContaining({
              name: "x-author-account",
              in: "header",
              required: true,
            }),
          ]),
        );
        expect(operation.requestBody).toMatchObject({
          required: true,
          content: {
            "application/json": {
              schema: { $ref: `#/components/schemas/${command}` },
            },
          },
        });
      }
      const status = asObject(operation.responses);
      expect(status).not.toHaveProperty("201");
      expect(status["200"]).toMatchObject({
        content: {
          "application/json": {
            schema: { $ref: `#/components/schemas/${output}` },
          },
        },
      });
    }

    expect(schemas.PublishingDirectUploadCapabilities).toMatchObject({
      additionalProperties: false,
      required: ["available"],
      properties: {
        available: { type: "boolean" },
        preferredPartBytes: { const: 1048576 },
      },
    });
    expect(schemas.StartPublishingDirectUploadCommand).toMatchObject({
      additionalProperties: false,
      required: expect.arrayContaining(["requestId", "byteSize", "sha256"]),
      properties: {
        requestId: { format: "uuid" },
        byteSize: { minimum: 1, maximum: 4294967296 },
        preferredPartBytes: { const: 1048576 },
      },
    });
    expect(
      schemaProperty(
        schemas.SignPublishingDirectUploadPartCommand,
        "partNumber",
      ),
    ).toMatchObject({ minimum: 1, maximum: 512 });

    const state = asObject(schemas.PublishingDirectUploadState);
    const variants = ((state.oneOf ?? state.anyOf) as unknown[]).map(asObject);
    const byStatus = new Map(
      variants.map((variant) => [
        schemaProperty(variant, "status").const,
        variant,
      ]),
    );
    expect([...byStatus.keys()]).toEqual(["open", "finalizing", "committed"]);
    expect(byStatus.get("open")).toMatchObject({
      properties: {
        partBytes: { enum: [8388608, 1048576] },
        partCount: { minimum: 1, maximum: 512 },
        receivedParts: { maxItems: 512 },
      },
    });
    expect(byStatus.get("committed")).toMatchObject({
      required: expect.arrayContaining(["status", "result"]),
      properties: {
        result: {
          required: expect.arrayContaining([
            "componentId",
            "sha256",
            "receivedBytes",
            "item",
          ]),
        },
      },
    });
    expect(schemas.PublishingDirectUploadPartGrant).toMatchObject({
      additionalProperties: false,
      required: expect.arrayContaining(["url", "expiresAt"]),
      properties: { expiresAt: { format: "date-time" } },
    });
    expect(asObject(schemas.PublishingLimits).properties).not.toHaveProperty(
      "available",
    );
  });

  it("rejects invalid native Original multipart grants and task payloads", () => {
    const expiresAt = "2030-01-01T00:00:00Z";
    const grant = (url: string) =>
      publishingDirectUploadPartGrantSchema.safeParse({ url, expiresAt })
        .success;
    expect(grant("https://upload.example.invalid/staging?part=1")).toBe(true);
    expect(grant("http://127.0.0.1:3001/development/part")).toBe(true);
    for (const url of [
      "http://upload.example.invalid/staging",
      "http://localhost:3001/development/part",
      "http://127.1:3001/development/part",
      "https://user@upload.example.invalid/staging",
      "https://upload.example.invalid/staging#fragment",
      "https://upload.example.invalid:99999/staging",
      "file:///staging",
    ])
      expect(grant(url)).toBe(false);

    const taskId = "11111111-1111-4111-8111-111111111111";
    const start = {
      requestId: taskId,
      byteSize: 8388609,
      sha256: "a".repeat(64),
    };
    expect(
      startPublishingDirectUploadCommandSchema.safeParse(start).success,
    ).toBe(true);
    expect(
      startPublishingDirectUploadCommandSchema.safeParse({
        ...start,
        preferredPartBytes: 1048576,
      }).success,
    ).toBe(true);
    for (const preferredPartBytes of [0, 524288, 2097152, 8388608, null])
      expect(
        startPublishingDirectUploadCommandSchema.safeParse({
          ...start,
          preferredPartBytes,
        }).success,
      ).toBe(false);
    expect(
      startPublishingDirectUploadCommandSchema.safeParse({
        ...start,
        byteSize: 4294967297,
      }).success,
    ).toBe(false);
    expect(
      signPublishingDirectUploadPartCommandSchema.safeParse({
        taskId,
        partNumber: 512,
      }).success,
    ).toBe(true);
    expect(
      signPublishingDirectUploadPartCommandSchema.safeParse({
        taskId,
        partNumber: 513,
      }).success,
    ).toBe(false);
    const open = {
      status: "open",
      taskId,
      partBytes: 8388608,
      partCount: 2,
      receivedParts: [2],
    };
    expect(publishingDirectUploadStateSchema.safeParse(open).success).toBe(
      true,
    );
    expect(
      publishingDirectUploadStateSchema.safeParse({
        ...open,
        partBytes: 1048576,
      }).success,
    ).toBe(true);
    for (const receivedParts of [[1, 1], [3], [0]])
      expect(
        publishingDirectUploadStateSchema.safeParse({ ...open, receivedParts })
          .success,
      ).toBe(false);
  });

  it("documents the work publishing operations with their session, transfer and range rules", () => {
    const operationOf = (path: string, method: string): JsonObject =>
      asObject(asObject(paths[path])[method]);
    for (const [path, methods] of Object.entries(publishingMethods))
      for (const method of methods) {
        const operation = operationOf(path, method);
        const header = ((operation.parameters ?? []) as unknown[])
          .map(asObject)
          .find((parameter) => parameter.name === "x-author-account");
        if (path.endsWith("/{editKey}")) {
          // Eligible public derivatives are readable without a session.
          expect(operation.security).toEqual([{}, { session: [] }]);
          expect(header).toBeUndefined();
          continue;
        }
        expect(operation.security).toEqual([{ session: [] }]);
        // Every command asserts the session account; reads do not.
        if (method === "get") expect(header).toBeUndefined();
        else expect(header).toMatchObject({ in: "header", required: true });
        expect(Object.keys(asObject(operation.responses))).toEqual(
          expect.arrayContaining(["401", "404", "422", "503"]),
        );
      }
    for (const path of [
      "/v1/community/publishing/drafts",
      "/v1/community/publishing/sessions",
      "/v1/community/publishing/items",
    ])
      expect(
        Object.keys(asObject(operationOf(path, "post").responses)),
      ).toContain("201");

    // A draft deletion may be confirmed against the revision the author saw.
    const draftDeletion = operationOf(
      "/v1/community/publishing/drafts/{draftId}",
      "delete",
    );
    expect(asObject(draftDeletion.requestBody)).toEqual({
      required: true,
      content: {
        "application/json": {
          schema: {
            $ref: "#/components/schemas/PublishingDraftDeletionCommand",
          },
        },
      },
    });
    expect(
      asObject(asObject(draftDeletion.responses)["409"]).description,
    ).toContain("draft_changed");
    expect(schemas.PublishingDraftDeletionCommand).toMatchObject({
      additionalProperties: false,
      required: ["requestId"],
      properties: {
        expectedRevision: { type: "integer", minimum: 1 },
      },
    });
    expect(
      asObject(asObject(draftDeletion.responses)["409"]).description,
    ).toContain("unresolved conflict copy");

    // Opening an edit draft says whether this request created it.
    expect(
      asObject(
        operationOf("/v1/community/publishing/works/{workId}/draft", "post")
          .responses,
      )["200"],
    ).toMatchObject({
      content: {
        "application/json": {
          schema: { $ref: "#/components/schemas/PublishingOpenedEditDraft" },
        },
      },
    });
    expect(schemas.PublishingOpenedEditDraft).toMatchObject({
      additionalProperties: false,
      required: ["draft", "created"],
      properties: { created: { type: "boolean" } },
    });
    // Readiness checks are holder commands answering the holder's readiness.
    for (const path of [
      "/v1/community/publishing/drafts/{draftId}/readiness",
      "/v1/community/publishing/sessions/{sessionId}/readiness",
    ]) {
      const readiness = operationOf(path, "post");
      expect(asObject(readiness.requestBody)).toEqual({
        required: true,
        content: {
          "application/json": {
            schema: {
              $ref: "#/components/schemas/PublishingReadinessCommand",
            },
          },
        },
      });
      expect(asObject(readiness.responses)["200"]).toMatchObject({
        content: {
          "application/json": {
            schema: { $ref: "#/components/schemas/PublishingReadiness" },
          },
        },
      });
      expect(Object.keys(asObject(readiness.responses))).not.toContain("201");
    }
    expect(schemas.PublishingReadinessCommand).toMatchObject({
      additionalProperties: false,
      required: ["content"],
      properties: {
        content: { type: "object", additionalProperties: false },
      },
    });
    expect(schemas.PublishingReadiness).toMatchObject({
      additionalProperties: false,
      required: ["ready", "pendingItemKeys", "failedItemKeys", "editKeys"],
      properties: {
        ready: { type: "boolean" },
        editKeys: { type: "object" },
      },
    });

    // Authorship may be not set (null); a work read may name its card cover.
    expect(
      JSON.stringify(
        asObject(asObject(schemas.WorkDraftContent).properties).authorship,
      ),
    ).toContain('{"type":"null"}');
    // The card cover is an optional media path of a work read, or null;
    // unified-media-pipeline-v1 (CW6) also admits the unsigned published URL
    // of the same still (https; plain http only on a loopback host), so the
    // increment-2 delivery switch is configuration.
    expect(asObject(schemas.UserWork).required).not.toContain("coverSrc");
    expect(
      asObject(asObject(asObject(schemas.UserWork).properties).coverSrc),
    ).toEqual({
      anyOf: [
        {
          anyOf: [
            {
              type: "string",
              pattern:
                "^\\/api\\/community\\/publishing\\/media\\/(media-item-[0-9a-f]{32})\\/(thumb|display|full|motion|cover)\\/(?:base|[0-9a-f]{32})$",
            },
            {
              type: "string",
              pattern: "^\\/api\\/community\\/media\\/user-media-[0-9a-f]{32}$",
            },
            {
              allOf: [
                { type: "string", format: "uri" },
                {
                  type: "string",
                  pattern:
                    "^[Hh][Tt][Tt][Pp][Ss]:\\/\\/[^\\s/\\\\?#@]+\\/[^\\s\\\\?#]*$",
                },
              ],
            },
          ],
        },
        { type: "null" },
      ],
    });

    const upload = operationOf(
      "/v1/community/publishing/uploads/{componentId}",
      "post",
    );
    expect(Object.keys(asObject(asObject(upload.requestBody).content))).toEqual(
      ["application/octet-stream"],
    );
    expect(
      ((upload.parameters ?? []) as unknown[])
        .map(asObject)
        .filter((parameter) => parameter.in === "header")
        .map((parameter) => [parameter.name, parameter.required]),
    ).toEqual([
      ["x-author-account", true],
      ["x-upload-attempt", true],
      ["content-length", true],
    ]);
    expect(Object.keys(asObject(upload.responses)).sort()).toEqual([
      "200",
      "401",
      "403",
      "404",
      "409",
      "413",
      "422",
      "503",
    ]);

    const media = operationOf(
      "/v1/community/publishing/media/{itemId}/{variant}/{editKey}",
      "get",
    );
    expect(Object.keys(asObject(media.responses)).sort()).toEqual([
      "200",
      "206",
      "401",
      "403",
      "404",
      "416",
      "422",
      "503",
    ]);
    expect(
      Object.keys(
        asObject(asObject(asObject(media.responses)["206"]).content),
      ).sort(),
    ).toEqual(["image/webp", "video/mp4"]);
    // The relay path names exactly the contract's variants, the `viewer`
    // zoom still of the unified media pipeline included.
    expect(
      ((media.parameters ?? []) as unknown[])
        .map(asObject)
        .find((parameter) => parameter.name === "variant")?.schema,
    ).toEqual({ type: "string", enum: [...mediaVariantSchema.options] });

    const trash = operationOf("/v1/community/works/{workId}", "delete");
    expect(trash.operationId).toBe("deleteOwnWorkPermanently");
    expect(
      ((trash.parameters ?? []) as unknown[])
        .map(asObject)
        .filter((parameter) => parameter.in === "header")
        .map((parameter) => [parameter.name, parameter.required]),
    ).toEqual([["x-author-account", true]]);
    // The retired Phase 4 work-edit draft shapes are neither referenced nor
    // published as components.
    for (const retired of [
      "WorkDraftPage",
      "WorkDraftResult",
      "WorkApplyResult",
      "WorkDraftSave",
      "WorkDraftApply",
      "WorkEditDraft",
      "WorkText",
    ]) {
      expect(JSON.stringify(openApiDocument)).not.toContain(
        `#/components/schemas/${retired}"`,
      );
      expect(Object.keys(schemas)).not.toContain(retired);
    }
  });

  it("documents the profile media rendition read beside the unchanged original", () => {
    const original = getOperation("/v1/community/media/{mediaId}");
    expect(original.operationId).toBe("readEligibleOwnedMedia");
    expect(Object.keys(asObject(original.responses)).sort()).toEqual([
      "200",
      "401",
      "403",
      "404",
      "422",
      "503",
    ]);

    const path = "/v1/community/media/{mediaId}/{rendition}";
    const rendition = getOperation(path);
    expect(rendition.operationId).toBe("readProfileMediaRendition");
    expect(rendition.security).toEqual([{}, { session: [] }]);
    expect(Object.keys(asObject(rendition.responses)).sort()).toEqual([
      "200",
      "206",
      "304",
      "401",
      "403",
      "404",
      "416",
      "422",
      "503",
    ]);
    for (const status of ["200", "206"])
      expect(
        Object.keys(
          asObject(asObject(asObject(rendition.responses)[status]).content),
        ),
      ).toEqual(["image/webp"]);
    expect(asObject(asObject(rendition.responses)["304"])).not.toHaveProperty(
      "content",
    );
    const parameters = parameterMapFor(path);
    expect([...parameters.keys()]).toEqual([
      "mediaId",
      "rendition",
      "range",
      "if-none-match",
    ]);
    // The id keeps the original route's generic schema; the role names
    // exactly the contract's renditions.
    expect(parameters.get("mediaId")?.schema).toEqual(
      parameterMapFor("/v1/community/media/{mediaId}").get("mediaId")?.schema,
    );
    expect(parameters.get("rendition")?.schema).toEqual({
      type: "string",
      enum: [...profileMediaRenditionRoleSchema.options],
    });
    for (const header of ["range", "if-none-match"])
      expect(parameters.get(header)).toMatchObject({
        in: "header",
        required: false,
      });
    const description = String(rendition.description);
    expect(description).toContain("avatar renditions of the owner's current");
    expect(description).toContain("Only a current image");
    expect(description).toContain("strong ETag");
    expect(description).toContain("Private, no-store with Vary: Authorization");
  });

  it("documents the timeline reads by entity tag, with no maximum of rows", () => {
    for (const [path, operationId, schema, cacheControl] of [
      [
        "/v1/community/timeline",
        "readTimeline",
        "Timeline",
        "private, no-cache",
      ],
      [
        "/v1/community/timeline/manifest",
        "readTimelineManifest",
        "TimelineManifest",
        "private, no-cache",
      ],
      [
        "/v1/community/timeline/parts/{partId}",
        "readTimelinePart",
        "TimelinePart",
        "private, max-age=2592000, immutable",
      ],
    ] as const) {
      const read = getOperation(path);
      expect(read.operationId).toBe(operationId);
      const responses = asObject(read.responses);
      expect(Object.keys(responses)).toEqual([
        "200",
        "304",
        "401",
        "403",
        "404",
        // As before, for the installed apps that check for it.
        ...(operationId === "readTimeline" ? ["409"] : []),
        "422",
        "503",
      ]);
      expect(responses["200"]).toMatchObject({
        content: {
          "application/json": {
            schema: { $ref: `#/components/schemas/${schema}` },
          },
        },
      });
      expect(responses["304"]).not.toHaveProperty("content");
      for (const status of ["200", "304"])
        expect(asObject(responses[status]).headers).toMatchObject({
          ETag: { schema: { type: "string" } },
          "Cache-Control": { schema: { const: cacheControl } },
          Vary: { schema: { const: "Accept-Encoding" } },
        });
      expect(parameterMapFor(path).get("if-none-match")).toMatchObject({
        in: "header",
        required: false,
      });
    }
    expect(
      parameterMapFor("/v1/community/timeline/parts/{partId}").get("partId"),
    ).toMatchObject({
      in: "path",
      required: true,
      schema: { type: "string", pattern: "^[0-9a-f]{32}$" },
    });
    expect(schemaProperty(schemas.Timeline, "entries")).not.toHaveProperty(
      "maxItems",
    );
  });

  it("uses stable public error codes", () => {
    expect(
      schemaProperty(schemaProperty(schemas.ApiError, "error"), "code"),
    ).toMatchObject({
      enum: [
        "CONFLICT",
        "INVALID_QUERY",
        "INVALID_INPUT",
        "ITEM_NOT_FOUND",
        "UNAUTHENTICATED",
        "ACCESS_RESTRICTED",
        "SERVICE_UNAVAILABLE",
        "INTERNAL_ERROR",
      ],
      type: "string",
    });
    expect(responseDescription("/v1/me", "401")).toContain("UNAUTHENTICATED");
    expect(responseDescription("/v1/catalog", "400")).toContain(
      "INVALID_QUERY",
    );
    expect(responseDescription("/v1/catalog/{catalogId}", "404")).toContain(
      "ITEM_NOT_FOUND",
    );
    expect(responseDescription("/health", "503")).toContain(
      "SERVICE_UNAVAILABLE",
    );
    expect(responseDescription("/v1/catalog", "500")).toContain(
      "INTERNAL_ERROR",
    );
  });

  it("documents authenticated preview and high-resolution progress without changing the item response", () => {
    const progress = getOperation(
      "/v1/community/publishing/items/{itemId}/progress",
    );
    const retry = asObject(
      asObject(
        paths["/v1/community/publishing/items/{itemId}/processing/retry"],
      ).post,
    );
    for (const operation of [progress, retry]) {
      expect(operation.security).toEqual([{ session: [] }]);
      expect(asObject(operation.responses)["200"]).toMatchObject({
        content: {
          "application/json": {
            schema: {
              $ref: "#/components/schemas/PublishingMediaItemProgress",
            },
          },
        },
      });
    }
    expect(asObject(retry.requestBody)).toMatchObject({
      required: true,
      content: {
        "application/json": {
          schema: { $ref: "#/components/schemas/RequestIdentity" },
        },
      },
    });
    expect(asObject(schemas.PublishingMediaItem).properties).not.toHaveProperty(
      "processing",
    );
  });

  it("documents guarded upload recovery and keeps the existing reset body valid", () => {
    const path =
      "/v1/community/publishing/items/{itemId}/components/{role}/reset";
    const reset = asObject(asObject(paths[path]).post);
    expect(reset.requestBody).toMatchObject({
      required: true,
      content: {
        "application/json": {
          schema: { $ref: "#/components/schemas/ResetMediaComponentCommand" },
        },
      },
    });
    expect(requiredProperties(schemas.ResetMediaComponentCommand)).toEqual([
      "requestId",
    ]);
    expect(
      schemaProperty(schemas.ResetMediaComponentCommand, "expectedAttempt"),
    ).toMatchObject({ type: "string", pattern: expect.any(String) });
    expect(asObject(asObject(reset.responses)["409"]).description).toContain(
      "upload_attempt_changed",
    );
    expect(asObject(asObject(reset.responses)["403"]).description).toContain(
      "ACCESS_RESTRICTED",
    );
  });

  it("documents feed framing on work edits, user work media and work cards only, never on Article media", () => {
    const framing = asObject(asObject(schemas.MediaEdit).properties).feed;
    const branches = (asObject(framing).oneOf as unknown[]).map(asObject);
    expect(branches.map((branch) => branch.additionalProperties)).toEqual([
      false,
      false,
    ]);
    expect(branches.map((branch) => branch.required)).toEqual([
      ["fit"],
      ["fit", "y"],
    ]);
    expect(asObject(asObject(branches[1]!.properties).y)).toMatchObject({
      minimum: 0,
      maximum: 1,
    });
    expect(asObject(schemas.MediaEdit).required).not.toContain("feed");
    // Every component that inlines a media shape carrying the field, and
    // only those: Article components keep their unchanged media shapes.
    const carriesFeed = (node: unknown): boolean =>
      Array.isArray(node)
        ? node.some(carriesFeed)
        : typeof node === "object" && node !== null
          ? Object.entries(node).some(([key, child]) =>
              key === "properties"
                ? "feed" in asObject(child) ||
                  Object.values(asObject(child)).some(carriesFeed)
                : carriesFeed(child),
            )
          : false;
    expect(
      Object.keys(schemas)
        .filter((name) => carriesFeed(schemas[name]))
        .sort(),
    ).toEqual([
      "AuthorWorkCardPage",
      "ContentCard",
      "ContentCollectionPage",
      "CreatePublishingDraftCommand",
      "DiscoverQueuePage",
      "DiscoveryPage",
      "EditableWork",
      "MediaEdit",
      "PublishingDraft",
      "PublishingDraftSaveResult",
      "PublishingOpenedEditDraft",
      "PublishingReadinessCommand",
      "PublishingSnapshotPage",
      "SavePublishingDraftCommand",
      "UserWork",
      "WorkDraftContent",
      "WorkPage",
      "WorkSubmissionCommand",
    ]);
    // A user work's media entries and its cover; a card's image and gallery.
    const userWork = asObject(asObject(schemas.UserWork).properties);
    expect(
      asObject(asObject(asObject(userWork.media).items).properties).feed,
    ).toEqual(framing);
    expect(userWork.coverFeed).toEqual(framing);
    expect(asObject(schemas.UserWork).required).not.toContain("coverFeed");
    const card = asObject(asObject(schemas.ContentCard).properties);
    const cardImage = (asObject(card.media).anyOf as unknown[])
      .map(asObject)
      .find((branch) => branch.type === "object");
    expect(asObject(cardImage?.properties).feed).toEqual(framing);
    expect(
      asObject(asObject(asObject(card.gallery).items).properties).feed,
    ).toEqual(framing);
  });

  it("regenerates an object equal to the committed artifact", async () => {
    const artifactUrl = new URL(
      "../../../services/public-api/openapi/openapi.json",
      import.meta.url,
    );
    const committedArtifact = await readFile(artifactUrl, "utf8");
    const regenerated = serializeOpenApiDocument();
    // generate:openapi formats the serialized JSON with the repository config.
    const formatted = await format(regenerated, {
      ...(await resolveConfig(artifactUrl)),
      parser: "json",
    });

    expect(JSON.parse(regenerated)).toEqual(JSON.parse(committedArtifact));
    expect(formatted).toBe(committedArtifact);
    expect(serializeOpenApiDocument()).toBe(regenerated);
  });
});

describe("embedded Article OpenAPI document integrity", () => {
  it("resolves every local JSON pointer against the complete OpenAPI document", () => {
    let refs = 0;
    const visit = (value: unknown): void => {
      if (Array.isArray(value)) {
        value.forEach(visit);
        return;
      }
      if (value === null || typeof value !== "object") return;
      for (const [key, item] of Object.entries(value)) {
        if (
          key === "$ref" &&
          typeof item === "string" &&
          item.startsWith("#/")
        ) {
          refs++;
          let target: unknown = openApiDocument;
          for (const segment of item.slice(2).split("/")) {
            expect(target, `unresolved ${item}`).not.toBeNull();
            expect(typeof target, `unresolved ${item}`).toBe("object");
            target =
              asObject(target)[
                segment.replaceAll("~1", "/").replaceAll("~0", "~")
              ];
          }
          expect(target, `unresolved ${item}`).toBeDefined();
        } else visit(item);
      }
    };
    visit(openApiDocument);
    expect(refs).toBeGreaterThan(500);
  });
  it("requires the defined session scheme and account fence for every human Article operation", () => {
    const security = asObject(
      asObject(openApiDocument.components).securitySchemes,
    );
    for (const [name, item] of Object.entries(paths)) {
      if (!name.startsWith("/v1/community/article-authoring")) continue;
      for (const operation of Object.values(asObject(item))) {
        expect(asObject(operation).security).toEqual([{ session: [] }]);
        expect(security.session).toMatchObject({
          type: "http",
          scheme: "bearer",
        });
        expect(asObject(operation).parameters).toContainEqual({
          name: "x-author-account",
          in: "header",
          required: true,
          schema: { $ref: "#/components/schemas/PublicUserId" },
        });
      }
    }
    expect(
      asObject(
        asObject(paths["/v1/community/article-authoring/{articleId}"]).put,
      ).operationId,
    ).toBe("saveOwnedArticleDraft");
  });
});
