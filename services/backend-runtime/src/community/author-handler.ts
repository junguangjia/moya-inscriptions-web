import { createHash, randomUUID } from "node:crypto";
import { validateAuthorPng } from "./author-png.js";
import {
  CommunityNotFoundError,
  isCommunityConflictError,
  parseCommentListingQuery,
  isCommunityInputError,
  isCommunityNotFoundError,
  parseWorkPublishingCommand,
  parseWorkPublishingSegment,
} from "@moya/api";
import {
  authorListQuerySchema,
  discoveryQuerySchema,
  discoverQueueRequestSchema,
  contentIdentitySchema,
  discussionTargetSchema,
  threadAnswerTargetSchema,
  createThreadAnswerSchema,
  createThreadAnswerReplySchema,
  commentLikeUpdateSchema,
  createCatalogCommentReplyRequestSchema,
  catalogCommentIdSchema,
  catalogKindSchema,
  avatarUpdateSchema,
  backgroundUpdateSchema,
  contentRelationUpdateSchema,
  guestFavoriteMergeSchema,
  privacyUpdateSchema,
  profileMediaRenditionRoleSchema,
  profileUpdateSchema,
  relationshipUpdateSchema,
  requestIdentitySchema,
  timelineEntryIdSchema,
  userMediaIdSchema,
  workPublishingFailureCodeSchema,
} from "@moya/contracts/schemas";
import { sendApiError } from "../http/api-error-response.js";
import { sendEncodedJson } from "../http/encoded-json.js";
import { ifNoneMatchIncludes, strongEntityTag } from "../http/entity-tag.js";
import { JsonBodyError, readJsonBody } from "../http/json-body.js";
import { sendJson } from "../http/json-response.js";
import { sendCommentJson } from "../http/comment-json-response.js";
import { collectTransportQuery } from "../http/transport-query.js";
import { deliverPublishingMedia } from "./publishing-media-read.js";
import { refuseTransfer } from "./publishing-upload.js";
import { readBearerToken } from "./session-credential.js";
import { handleWorkPublishingRequest } from "./work-publishing-handler.js";
import { handleEditorialRequest } from "./editorial-handler.js";
import { handleThreadRequest } from "./thread-handler.js";
import { handleDirectMessageRequest } from "./direct-message-handler.js";
import type { TimelineSnapshots } from "./timeline-snapshots.js";
import type {
  AuthorCommunityService,
  CommunitySessionService,
  WorkPublishingService,
} from "@moya/api";
import type { IncomingMessage, ServerResponse } from "node:http";

const noStore = { "cache-control": "private, no-store", vary: "Authorization" };
/** The timeline may change at any time: a reader asks again, by its entity tag. */
const revalidated = "private, no-cache";
/**
 * A timeline part is named by its content, so its answer never changes. The 30
 * days bound how long a device shows a row that has since left the list.
 */
const immutable = "private, max-age=2592000, immutable";
const publishingFailureCodes: ReadonlySet<string> = new Set(
  workPublishingFailureCodeSchema.options,
);
class Unauthorized extends Error {}
class InvalidInput extends Error {}
const parsed = <T>(
  schema: {
    safeParse(value: unknown): { success: true; data: T } | { success: false };
  },
  value: unknown,
): T => {
  const result = schema.safeParse(value);
  if (!result.success) throw new InvalidInput();
  return result.data;
};
/** Called only from the Development environment composition. */
export const handleAuthorRequest = async (
  request: IncomingMessage,
  response: ServerResponse,
  service: AuthorCommunityService,
  sessions: CommunitySessionService,
  publishing?: WorkPublishingService,
  timeline?: TimelineSnapshots,
): Promise<void> => {
  // A component transfer whose body may still be arriving when its session
  // is refused.
  let transfer: WorkPublishingService | null = null;
  try {
    const url = new URL(request.url ?? "/", "http://request.invalid");
    const path = url.pathname.slice("/v1/community/".length).split("/");
    if (
      publishing !== undefined &&
      request.method === "POST" &&
      path.length === 3 &&
      path[0] === "publishing" &&
      path[1] === "uploads"
    )
      transfer = publishing;
    const token = readBearerToken(request);
    if (request.headers.authorization !== undefined && token === undefined)
      throw new Unauthorized();
    const session = token === undefined ? null : await sessions.identify(token);
    if (token !== undefined && session === null) throw new Unauthorized();
    const viewer = session?.id ?? null;
    if (publishing !== undefined && path[0] === "publishing") {
      await handleWorkPublishingRequest(
        request,
        response,
        path.slice(1),
        publishing,
        { viewer },
      );
      return;
    }
    // content-community-completion-v1: anonymous published editorial reads.
    if (path[0] === "editorial") {
      if (service.editorial === undefined) {
        sendJson(response, 404, {
          error: { status: 404, message: "Not Found" },
        });
        return;
      }
      await handleEditorialRequest(
        request,
        response,
        path.slice(1),
        service.editorial,
      );
      return;
    }
    // account-switching-v1: a present account assertion that no longer names
    // the session's account is refused on reads (private direct messages) as
    // on writes, so a tab that has not seen a switch never reads or writes as
    // the other account.
    const requireActor = () => {
      if (viewer === null) throw new Unauthorized();
      const expected = request.headers["x-author-account"];
      if (expected !== undefined && expected !== viewer)
        throw new Unauthorized();
      return viewer;
    };
    // content-community-completion-v1: direct messages (session required).
    if (path[0] === "messages") {
      if (service.messages === undefined) {
        sendJson(response, 404, {
          error: { status: 404, message: "Not Found" },
        });
        return;
      }
      await handleDirectMessageRequest(
        request,
        response,
        path.slice(1),
        service.messages,
        requireActor,
      );
      return;
    }
    // A new client opts into answers without changing old thread or own-comments DTOs.
    const wantsAnswers =
      request.headers["x-yoyi-thread-answers"] === "1" &&
      !!service.discussion?.threadAnswerPreviews;
    // content-community-completion-v1: Threads over Works.
    if (path[0] === "threads" && path[2] !== "answers") {
      if (service.threads === undefined) {
        sendJson(response, 404, {
          error: { status: 404, message: "Not Found" },
        });
        return;
      }
      await handleThreadRequest(
        request,
        response,
        path.slice(1),
        service.threads,
        viewer,
        requireActor,
        wantsAnswers ? service.discussion : undefined,
      );
      return;
    }
    const method = request.method;
    const responseHeaders =
      path[0] === "threads" || path.join("/") === "me/comments"
        ? { ...noStore, vary: "Authorization, X-Yoyi-Thread-Answers" }
        : noStore;
    const reply = (value: unknown, status = 200) =>
      sendJson(response, status, value, responseHeaders);
    const commentReply = (value: unknown, status = 200) =>
      sendCommentJson(request, response, status, value, responseHeaders);
    const query = (params = url.searchParams) => {
      if (
        [...params.keys()].some((key) => key !== "page" && key !== "pageSize")
      )
        throw new InvalidInput();
      return parsed(authorListQuerySchema, collectTransportQuery(params));
    };
    const listing = () => {
      const raw = collectTransportQuery(url.searchParams);
      if (raw.pinned === "") {
        const { pinned: empty, ...rest } = raw;
        void empty;
        return { ...parseCommentListingQuery(rest), pinned: [] };
      }
      return parseCommentListingQuery(raw);
    };
    const body = async () => {
      if (url.search) throw new InvalidInput();
      return readJsonBody(request, 100000);
    };
    if (path[0] === "threads" && path[2] === "answers") {
      const discussion = service.discussion;
      if (!wantsAnswers || !discussion || !service.threads)
        throw new CommunityNotFoundError();
      const target = parsed(threadAnswerTargetSchema, {
        type: "thread",
        id: path[1],
      });
      await service.assertTarget(target, viewer);
      if (path.length === 3 && method === "GET") {
        commentReply(
          await discussion.readDiscussion(target, viewer, listing()),
        );
        return;
      }
      if (path.length === 3 && method === "POST") {
        const actor = requireActor();
        const input = parsed(createThreadAnswerSchema, await body());
        commentReply(
          await discussion.submitDiscussion(
            target,
            actor,
            input.text,
            undefined,
            undefined,
            input.mentions,
            input.images,
            input.requestId,
          ),
          201,
        );
        return;
      }
      if (path.length === 5 && path[3] === "replies") {
        const root = parsed(catalogCommentIdSchema, path[4]);
        if (method === "GET") {
          commentReply(
            await discussion.readDiscussionReplies(
              target,
              root,
              viewer,
              query(),
            ),
          );
          return;
        }
        if (method === "POST") {
          const actor = requireActor();
          const input = parsed(createThreadAnswerReplySchema, await body());
          commentReply(
            await discussion.submitDiscussion(
              target,
              actor,
              input.text,
              root,
              input.replyTo,
              input.mentions,
              input.images,
              input.requestId,
            ),
            201,
          );
          return;
        }
      }
      if (path.length === 5 && path[3] === "locate" && method === "GET") {
        reply(
          await discussion.locateDiscussion(
            target,
            parsed(catalogCommentIdSchema, path[4]),
            requireActor(),
            listing(),
          ),
        );
        return;
      }
      throw new CommunityNotFoundError();
    }
    if (method === "POST" && path.join("/") === "discover/queue") {
      const input = parsed(discoverQueueRequestSchema, await body());
      reply(await service.queuePage(viewer, input));
      return;
    }
    if (
      method === "GET" &&
      path.join("/") === "discover/interests" &&
      service.discovery
    ) {
      if (url.search) throw new InvalidInput();
      reply(await service.discovery.interestOptions(viewer));
      return;
    }
    if (method === "GET" && path.join("/") === "discover") {
      const raw = collectTransportQuery(url.searchParams),
        keys = ["kind", "pageSize", "filters", "sequence", "after", "search"];
      if (
        Object.keys(raw).some((k) => !keys.includes(k)) ||
        Object.values(raw).some((v) => typeof v !== "string")
      )
        throw new InvalidInput();
      let filters: unknown;
      try {
        filters =
          raw.filters === undefined
            ? undefined
            : JSON.parse(raw.filters as string);
      } catch {
        throw new InvalidInput();
      }
      for (const name of ["pageSize", "after"] as const) {
        if (
          raw[name] !== undefined &&
          !/^(0|[1-9]\d*)$/u.test(raw[name] as string)
        )
          throw new InvalidInput();
      }
      const q = parsed(discoveryQuerySchema, {
        ...raw,
        ...(filters === undefined ? {} : { filters }),
        ...(raw.pageSize === undefined
          ? {}
          : { pageSize: Number(raw.pageSize) }),
        ...(raw.after === undefined ? {} : { after: Number(raw.after) }),
      });
      reply(await service.browse(viewer, q));
      return;
    }
    if (
      method === "GET" &&
      path.join("/") === "filter-options" &&
      service.discovery
    ) {
      const kinds = url.searchParams.getAll("kind");
      if (kinds.length > 1 || kinds.length !== url.searchParams.size)
        throw new InvalidInput();
      const kind = parsed(catalogKindSchema, kinds[0] ?? "inscription");
      reply(await service.discovery.filterOptions(kind));
      return;
    }
    // timeline-posts-v1: the posts attached to timeline rows, per viewer.
    // `post-counts` is itself a valid entry id, so it is reserved, as
    // `manifest` below is: no `timeline/{entryId}` route may join them.
    if (method === "GET" && path[0] === "timeline") {
      if (path.length === 2 && path[1] === "post-counts") {
        if (url.search) throw new InvalidInput();
        reply(await service.timelinePostCounts(viewer));
        return;
      }
      if (path.length === 3 && path[2] === "posts") {
        const entryId = parsed(timelineEntryIdSchema, path[1]);
        reply(await service.timelineEntryPosts(entryId, viewer, query()));
        return;
      }
    }
    // home-timeline-v1, timeline-fast-load-v1: the list itself, the same for
    // every admitted viewer and finished in memory; the service's mapper
    // validated it. Whole for installed apps, else a manifest and the parts it
    // names; a part that is not in the current list is not found.
    if (method === "GET" && path[0] === "timeline" && timeline !== undefined) {
      const kept = () => {
        if (url.search) throw new InvalidInput();
        return timeline.read();
      };
      if (path.length === 1) {
        const { list } = await kept();
        sendEncodedJson(request, response, list, revalidated);
        return;
      }
      if (path.length === 2 && path[1] === "manifest") {
        const { manifest } = await kept();
        sendEncodedJson(request, response, manifest, revalidated);
        return;
      }
      if (path.length === 3 && path[1] === "parts") {
        const part = (await kept()).parts.get(path[2]!);
        if (part === undefined) throw new CommunityNotFoundError();
        sendEncodedJson(request, response, part, immutable);
        return;
      }
    }
    if (
      method === "GET" &&
      path.length === 4 &&
      path[0] === "content" &&
      (path[1] === "catalog" || path[1] === "work") &&
      path[2] &&
      (path[3] === "card" ||
        path[3] === "state" ||
        path[3] === "timeline-entry")
    ) {
      if (url.search) throw new InvalidInput();
      let id: string;
      try {
        id = decodeURIComponent(path[2]);
      } catch {
        throw new InvalidInput();
      }
      const target = parsed(contentIdentitySchema, { type: path[1], id });
      if (path[3] === "card") {
        reply(await service.card(target, viewer));
        return;
      }
      // timeline-posts-v1: the row a visible work is attached to, or the row
      // linking a published Catalog record (Catalog Detail's 帖子 section).
      if (path[3] === "timeline-entry") {
        reply(await service.contentTimelineEntry(target, viewer));
        return;
      }
      await service.assertTarget(target, viewer);
      if (!service.discovery) throw new InvalidInput();
      reply(await service.discovery.state(target, viewer));
      return;
    }
    if (
      method === "GET" &&
      path.length === 3 &&
      path[0] === "authors" &&
      path[1] &&
      (path[2] === "favorites" || path[2] === "likes")
    ) {
      const raw = collectTransportQuery(url.searchParams);
      const q = parsed(authorListQuerySchema, raw);
      reply(
        await service.collection(
          path[1],
          viewer,
          path[2] === "favorites" ? "favorite" : "like",
          q,
        ),
      );
      return;
    }
    if (service.discussion && path[0] === "discussion") {
      const discussion = service.discussion;
      if (path[1] === "images" && path.length === 5) {
        if (!publishing || !discussion.resolveDiscussionImage)
          throw new CommunityNotFoundError();
        if (method !== "GET" && method !== "HEAD") {
          response.writeHead(405, { allow: "GET, HEAD", ...noStore });
          response.end();
          return;
        }
        if (
          url.search ||
          !/^comment-[0-9a-f]{32}$/u.test(path[2] ?? "") ||
          !/^media-item-[0-9a-f]{32}$/u.test(path[3] ?? "") ||
          !["thumb", "display", "full"].includes(path[4] ?? "")
        )
          throw new InvalidInput();
        if (
          request.headers["x-author-account"] !== undefined &&
          request.headers["x-author-account"] !== viewer
        )
          throw new Unauthorized();
        const target = await discussion.discussionTarget(path[2]!);
        await service.assertTarget(target, viewer);
        await deliverPublishingMedia(
          request,
          response,
          async (range) => {
            const image = await discussion.resolveDiscussionImage!(
              path[2]!,
              path[3]!,
              path[4] as "thumb" | "display" | "full",
              viewer,
            );
            if (!image) throw new CommunityNotFoundError();
            return publishing.openAuthorizedMedia(image, range);
          },
          noStore,
        );
        return;
      }
      if (
        path[1] === "items" &&
        path[2] &&
        path.length === 4 &&
        (path[3] === "like" || path[3] === "body" || path[3] === "branch")
      ) {
        const actor = requireActor(),
          id = parsed(catalogCommentIdSchema, path[2]);
        if (method === "POST" && path[3] === "like") {
          const input = parsed(commentLikeUpdateSchema, await body());
          await service.commentLike(actor, id, input.enabled, input.requestId);
          reply({ saved: true });
          return;
        }
        if (method === "DELETE" && path[3] === "body") {
          parsed(requestIdentitySchema, await body());
          // Older clients explicitly tell the author that replies will be kept.
          sendApiError(
            response,
            "CONFLICT",
            "页面版本已更新，请刷新页面后重新确认删除。",
          );
          return;
        }
        if (method === "DELETE" && path[3] === "branch") {
          await discussion.deleteDiscussionBody(
            actor,
            id,
            parsed(requestIdentitySchema, await body()).requestId,
          );
          reply({ deleted: true });
          return;
        }
      }
      // content-community-completion-v1: a published Article is the third
      // discussion target kind; content relations keep the two identities.
      if (
        (path[1] === "catalog" ||
          path[1] === "work" ||
          path[1] === "article") &&
        path[2]
      ) {
        let decoded: string;
        try {
          decoded = decodeURIComponent(path[2]);
        } catch {
          throw new InvalidInput();
        }
        const target = parsed(discussionTargetSchema, {
          type: path[1],
          id: decoded,
        });
        await service.assertTarget(target, viewer);
        if (method === "GET" && path.length === 3) {
          commentReply(
            await discussion.readDiscussion(target, viewer, listing()),
          );
          return;
        }
        if (
          method === "GET" &&
          path.length === 5 &&
          path[3] === "locate" &&
          path[4]
        ) {
          reply(
            await discussion.locateDiscussion(
              target,
              parsed(catalogCommentIdSchema, path[4]),
              requireActor(),
              listing(),
            ),
          );
          return;
        }
        const root =
          path.length === 5 && path[3] === "replies" && path[4]
            ? parsed(catalogCommentIdSchema, path[4])
            : undefined;
        if (root && method === "GET") {
          commentReply(
            await discussion.readDiscussionReplies(
              target,
              root,
              viewer,
              query(),
            ),
          );
          return;
        }
        if (method === "POST" && (path.length === 3 || root)) {
          const actor = requireActor(),
            input = parsed(
              createCatalogCommentReplyRequestSchema,
              await body(),
            );
          if (!root && input.replyTo) throw new InvalidInput();
          commentReply(
            await discussion.submitDiscussion(
              target,
              actor,
              input.text,
              root,
              input.replyTo,
              input.mentions,
              input.images,
              input.requestId,
            ),
            201,
          );
          return;
        }
      }
    }
    if (method === "GET" && path.join("/") === "me/comments") {
      commentReply(
        await service.ownComments(requireActor(), {
          ...query(),
          ...(wantsAnswers ? { includeAnswers: true } : {}),
        }),
      );
      return;
    }
    if (method === "GET" && path[0] === "authors" && path[1]) {
      if (path.length === 2) {
        if (!url.search) reply(await service.profile(path[1], viewer));
        else if (
          url.searchParams.size === 1 &&
          url.searchParams.get("view") === "badge"
        )
          reply(await service.port.readAuthorBadge(path[1], viewer));
        else throw new InvalidInput();
        return;
      }
      if (path.length === 3 && path[2] === "works") {
        if (!url.searchParams.has("view"))
          reply(await service.port.listWorks(path[1], viewer, query()));
        else {
          const params = new URLSearchParams(url.searchParams);
          if (
            params.getAll("view").length !== 1 ||
            params.get("view") !== "cards"
          )
            throw new InvalidInput();
          params.delete("view");
          reply(
            await service.port.listWorkCards(path[1], viewer, query(params)),
          );
        }
        return;
      }
      if (
        path.length === 3 &&
        (path[2] === "following" || path[2] === "followers")
      ) {
        reply(await service.port.listPeople(path[1], viewer, path[2], query()));
        return;
      }
    }
    if (path[0] === "me" && path.length === 2) {
      const actor = requireActor();
      if (method === "GET" && path[1] === "blocks") {
        reply(await service.port.listPeople(actor, actor, "blocks", query()));
        return;
      }
      if (method === "POST") {
        const value = await body();
        if (path[1] === "profile") {
          await service.port.updateProfile(
            actor,
            parsed(profileUpdateSchema, value),
          );
          reply({ saved: true });
          return;
        }
        if (path[1] === "privacy") {
          await service.port.updatePrivacy(
            actor,
            parsed(privacyUpdateSchema, value),
          );
          reply({ saved: true });
          return;
        }
        if (path[1] === "background") {
          await service.port.updateBackground(
            actor,
            parsed(backgroundUpdateSchema, value),
          );
          reply({ saved: true });
          return;
        }
        if (path[1] === "avatar") {
          reply(
            await service.port.updateAvatar(
              actor,
              parsed(avatarUpdateSchema, value),
            ),
          );
          return;
        }
      }
    }
    if (method === "POST" && path[0] === "relationships" && path.length === 2) {
      const actor = requireActor(),
        input = parsed(relationshipUpdateSchema, await body());
      if (path[1] === "follow") {
        await service.port.follow(actor, input);
        reply({ saved: true });
        return;
      }
      if (path[1] === "block") {
        await service.port.block(actor, input);
        reply({ saved: true });
        return;
      }
    }
    if (
      method === "POST" &&
      path[0] === "content" &&
      path.length === 2 &&
      (path[1] === "favorite" || path[1] === "like")
    ) {
      const actor = requireActor();
      await service.relation(
        actor,
        path[1],
        parsed(contentRelationUpdateSchema, await body()),
      );
      reply({ saved: true });
      return;
    }
    if (method === "POST" && path.join("/") === "favorites/merge") {
      const actor = requireActor();
      reply(
        await service.port.mergeGuestFavorites(
          actor,
          parsed(guestFavoriteMergeSchema, await body()),
        ),
      );
      return;
    }
    if (path[0] === "works" && path[1]) {
      const id = path[1];
      if (path.length === 2 && method === "GET") {
        if (url.search) throw new InvalidInput();
        reply(await service.port.readWork(id, viewer));
        return;
      }
      // Permanently deletes the author's work; the retired
      // Phase 4 draft routes under works/:id/drafts no longer exist. Like
      // every publishing command it requires the account assertion.
      if (path.length === 2 && method === "DELETE" && publishing) {
        const actor = requireActor();
        if (request.headers["x-author-account"] !== actor)
          throw new Unauthorized();
        const workId = parseWorkPublishingSegment("workId", id);
        reply(
          await publishing.deleteWork(
            actor,
            workId,
            parseWorkPublishingCommand("requestIdentity", await body()),
          ),
        );
        return;
      }
    }
    if (path[0] === "media") {
      if (path.length === 1 && method === "POST") {
        const actor = requireActor();
        const uploadRequest = parsed(requestIdentitySchema, {
          requestId: request.headers["x-request-id"],
        }).requestId;
        if (url.search || request.headers["content-type"] !== "image/png")
          throw new InvalidInput();
        const chunks: Buffer[] = [];
        let size = 0;
        for await (const chunk of request) {
          const b = Buffer.from(chunk);
          size += b.length;
          if (size > 4194304) throw new InvalidInput();
          chunks.push(b);
        }
        const bytes = Buffer.concat(chunks);
        const dimensions = validateAuthorPng(bytes);
        reply(
          await service.port.saveMedia({
            requestId: uploadRequest,
            id: `user-media-${randomUUID().replaceAll("-", "")}`,
            ownerId: actor,
            bytes,
            ...dimensions,
            sha256: createHash("sha256").update(bytes).digest("hex"),
          }),
          201,
        );
        return;
      }
      // Profile image renditions: GET|HEAD media/:mediaId/:rendition (Range).
      if (path.length === 3 && (method === "GET" || method === "HEAD")) {
        if (url.search) throw new InvalidInput();
        const mediaId = userMediaIdSchema.safeParse(path[1]);
        const role = profileMediaRenditionRoleSchema.safeParse(path[2]);
        if (!mediaId.success || !role.success) {
          sendApiError(response, "ITEM_NOT_FOUND", "Media is unavailable");
          return;
        }
        if (publishing === undefined) {
          sendApiError(
            response,
            "SERVICE_UNAVAILABLE",
            "Community service is temporarily unavailable",
          );
          return;
        }
        const target = await publishing.profileRenditionTarget(
          viewer,
          mediaId.data,
          role.data,
        );
        if (target === null) {
          sendApiError(response, "ITEM_NOT_FOUND", "Media is unavailable");
          return;
        }
        // Only a current image is revalidated, from its stored hash and
        // without opening the store; owner-only reads are never validated.
        const etag = target.revalidate
          ? strongEntityTag(target.sha256)
          : undefined;
        if (
          etag !== undefined &&
          ifNoneMatchIncludes(request.headers["if-none-match"], etag)
        ) {
          response.writeHead(304, {
            ...noStore,
            etag,
            "x-content-type-options": "nosniff",
          });
          response.end();
          return;
        }
        await deliverPublishingMedia(
          request,
          response,
          (range) => publishing.openProfileRendition(target, range),
          { ...noStore, ...(etag === undefined ? {} : { etag }) },
        );
        return;
      }
      if (path.length === 2 && path[1] && method === "GET") {
        if (url.search) throw new InvalidInput();
        const media = await service.port.readMedia(path[1], viewer);
        if (!media) {
          sendApiError(response, "ITEM_NOT_FOUND", "Media is unavailable");
          return;
        }
        response.writeHead(200, {
          ...noStore,
          "content-type": "image/png",
          "content-length": media.bytes.byteLength,
          "x-content-type-options": "nosniff",
        });
        response.end(media.bytes);
        return;
      }
    }
    sendApiError(response, "ITEM_NOT_FOUND", "Not found");
  } catch (error) {
    if (transfer !== null) {
      // Only the session check runs before the transfer handler, which
      // answers everything else itself.
      if (response.headersSent) {
        response.destroy();
        return;
      }
      const unauthorized = error instanceof Unauthorized;
      refuseTransfer(
        request,
        response,
        unauthorized ? 401 : 503,
        unauthorized ? "UNAUTHENTICATED" : "SERVICE_UNAVAILABLE",
        unauthorized
          ? "A valid session is required"
          : "Community service is temporarily unavailable",
        transfer.transferPolicy.refusalReadMs,
      );
    } else if (error instanceof Unauthorized)
      sendApiError(response, "UNAUTHENTICATED", "A valid session is required");
    else if (error instanceof InvalidInput || error instanceof JsonBodyError)
      sendApiError(response, "INVALID_INPUT", "Invalid community input");
    else if (isCommunityInputError(error))
      sendApiError(
        response,
        "INVALID_INPUT",
        publishingFailureCodes.has(error.message)
          ? error.message
          : "Invalid community input",
      );
    else if (isCommunityNotFoundError(error))
      sendApiError(response, "ITEM_NOT_FOUND", "This item is unavailable");
    else if (isCommunityConflictError(error))
      sendApiError(response, "CONFLICT", error.message);
    else
      sendApiError(
        response,
        "SERVICE_UNAVAILABLE",
        "Community service is temporarily unavailable",
      );
  }
};
