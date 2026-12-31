import {
  COMMENT_IMAGE_CAPABILITY_HEADER,
  COMMENT_IMAGE_CAPABILITY_VERSION,
} from "@moya/contracts/comment-images-protocol";
import {
  notificationPageSchema,
  mentionLookupPageSchema,
  authorProfileSchema,
  authorBadgeSchema,
  authorWorkCardPageSchema,
  authorMediaSchema,
  authorPeoplePageSchema,
  workSchema,
  workPageSchema,
  avatarUpdateResultSchema,
  guestFavoriteMergeResultSchema,
  discussionPageSchema,
  discussionReplyPageSchema,
  ownCommentPageSchema,
  discussionSubmitResultSchema,
  discussionLocationSchema,
  savedResultSchema,
  deletedResultSchema,
  publicUserProfileSchema,
  productAccessSchema,
  contentCardSchema,
  discoveryPageSchema,
  discoverQueuePageSchema,
  discoverInterestOptionsSchema,
  contentCollectionPageSchema,
  inscriptionFilterOptionsSchema,
  timelineSchema,
  timelineManifestSchema,
  timelinePartSchema,
  timelinePostCountsSchema,
  contentTimelineEntrySchema,
  contentStateSchema,
  articlePageSchema,
  ARTICLE_CREDITS_HEADER,
  ARTICLE_EXHIBITION_HEADER,
  ARTICLE_EXHIBITION_VERSION,
  ARTICLE_CREDITS_VERSION,
  articleDetailAnswerSchema,
  articleCollectionPageSchema,
  articleCollectionDetailSchema,
  threadPageSchema,
  threadSummarySchema,
  threadReadResultSchema,
  directConversationPageSchema,
  directConversationLookupSchema,
  directConversationSchema,
  directMessagePageSchema,
  directMessageSchema,
  directMessageUnreadSchema,
} from "@moya/contracts/schemas";
/** The most gallery entries one card carries (`ContentCard.gallery`). */
export { CARD_GALLERY_MAXIMUM } from "@moya/contracts/schemas";
/**
 * contextual-publish-entry-v1 (#390 r2): the shared Thread proposal text rule,
 * so the 提出话题 composer checks text the way the contract does (UTF-16
 * units, the same refused characters) before it sends. The Backend checks it
 * again.
 */
export {
  THREAD_DESCRIPTION_MAXIMUM,
  THREAD_TITLE_MAXIMUM,
  checkProposedThreadText,
  proposedThreadDescriptionRule,
  proposedThreadTitleRule,
} from "@moya/contracts/schemas";
export type {
  ProposedThreadTextCheck,
  ProposedThreadTextIssue,
  ProposedThreadTextRule,
} from "@moya/contracts/schemas";
import type {
  ArticleListQuery,
  AuthorBadge,
  AuthorProfile,
  AuthorWorkCardPage,
  ContentIdentity,
  CatalogKind,
  DiscoveryQuery,
  DiscoverQueueRequest,
  DiscussionTarget,
  MentionReference,
  CommentImageInput,
  ProposeThreadCommand,
} from "@moya/contracts";
import { linkAbortSignals } from "../platform/abort-signals";
interface Parser<T> {
  parse: (value: unknown) => T;
}
let expectedAccount: string | null = null;
let accountEpoch = 0;
/**
 * Dispatched on `window` when a request is refused with 403. A listener asks
 * the Backend again before acting: a refusal alone never changes the view.
 */
export const PRODUCT_ACCESS_REFUSED_EVENT = "yoyi:product-access-refused";

const documentReads = new WeakMap<Window, AbortController>();
// Whether the last pagehide put the document into the back/forward cache, so
// that it can come back and read again.
const restorableDocuments = new WeakMap<Window, boolean>();
const documentVisible = () =>
  typeof document !== "undefined" && document.visibilityState === "visible";
const documentReadSignal = () => {
  if (typeof window === "undefined") return undefined;
  const owner = window;
  let controller = documentReads.get(owner);
  if (!controller) {
    controller = new AbortController();
    documentReads.set(owner, controller);
    owner.addEventListener("pagehide", (event) => {
      restorableDocuments.set(owner, event.persisted === true);
      documentReads.get(owner)?.abort();
    });
    owner.addEventListener("pageshow", () => {
      // A restored back/forward-cache document may read again. Merely losing
      // focus does not cancel reads or any author command/upload.
      if (documentReads.get(owner)?.signal.aborted)
        documentReads.set(owner, new AbortController());
    });
  } else if (
    controller.signal.aborted &&
    restorableDocuments.get(owner) === true &&
    documentVisible()
  ) {
    // A restore makes the document visible before pageshow, and a listener
    // added earlier than the reset above (the product access watcher) reads
    // on visibilitychange or pageshow first. A document that came back from
    // the back/forward cache and is showing reads live; one that was unloaded
    // never reads again.
    controller = new AbortController();
    documentReads.set(owner, controller);
  }
  return controller.signal;
};
export class AuthorRequestError extends Error {
  constructor(
    readonly status: number,
    message: string,
    /**
     * The machine reason a refused request named (for example
     * `dm_request_pending`), for features that map it to their own text.
     * It is never shown as is.
     */
    readonly reason: string | null = null,
    readonly invalidInput = false,
  ) {
    super(message);
  }
}
const request = async <T>(
  path: string,
  schema: Parser<T>,
  options: {
    method?: string;
    accountScoped?: boolean;
    body?: unknown;
    signal?: AbortSignal;
    upload?: Blob;
    requestId?: string;
    /** The answer is the same for every account: a change of it refuses nothing. */
    everyAccount?: boolean;
    /** Only an answer for every account may stay in the browser's cache. */
    cache?: "default" | "no-cache" | "reload";
    timeoutMs?: number;
    /** An Article with its picture credits, exhibition and works in fields. */
    articleFacts?: boolean;
  } = {},
): Promise<T> => {
  const epoch = accountEpoch;
  const method = options.method ?? "GET";
  const queueRead = method === "POST" && path === "discover/queue";
  if (
    !queueRead &&
    (method !== "GET" || options.accountScoped) &&
    expectedAccount === null
  )
    throw new AuthorRequestError(401, "请先确认当前账户");
  const identityHeaders =
    queueRead || (method === "GET" && !options.accountScoped)
      ? {}
      : { "x-author-account": expectedAccount! };
  const signals = [AbortSignal.timeout(options.timeoutMs ?? 15000)];
  if (options.signal) signals.push(options.signal);
  if (method === "GET" || queueRead) {
    const documentSignal = documentReadSignal();
    if (documentSignal) signals.push(documentSignal);
  }
  const link = linkAbortSignals(signals);
  const { signal } = link;
  // The link is released once the answer is read, so the long-lived
  // document signal keeps no listener per finished request.
  try {
    // React need not unmount during a full navigation. Do not start another
    // read from a departed document, including its late effect/retry callbacks.
    signal.throwIfAborted();
    const response = await fetch(`/api/community/${path}`, {
      method: options.method ?? "GET",
      cache: options.cache ?? "no-store",
      credentials: "same-origin",
      redirect: "error",
      signal,
      headers: options.upload
        ? {
            ...identityHeaders,
            "content-type": "image/png",
            "x-request-id": options.requestId ?? "",
          }
        : options.body === undefined
          ? {
              ...identityHeaders,
              accept: "application/json",
              [COMMENT_IMAGE_CAPABILITY_HEADER]:
                COMMENT_IMAGE_CAPABILITY_VERSION,
              // Both: a Backend from before exhibitions still answers the credits.
              ...(options.articleFacts
                ? {
                    [ARTICLE_CREDITS_HEADER]: ARTICLE_CREDITS_VERSION,
                    [ARTICLE_EXHIBITION_HEADER]: ARTICLE_EXHIBITION_VERSION,
                  }
                : {}),
            }
          : {
              ...identityHeaders,
              "content-type": "application/json",
              [COMMENT_IMAGE_CAPABILITY_HEADER]:
                COMMENT_IMAGE_CAPABILITY_VERSION,
            },
      ...(options.upload
        ? { body: options.upload }
        : options.body === undefined
          ? {}
          : { body: JSON.stringify(options.body) }),
    });
    if (!response.ok) {
      if (response.status === 403)
        globalThis.dispatchEvent?.(new Event(PRODUCT_ACCESS_REFUSED_EVENT));
      let message =
        response.status === 401
          ? "请先登录"
          : response.status === 404
            ? "内容不可用或此列表未公开"
            : response.status === 409
              ? "状态已变化，请检查后重试"
              : "暂时无法完成，请重试";
      let reason: string | null = null;
      let invalidInput = false;
      try {
        const value = await response.json();
        invalidInput =
          response.status === 422 && value?.error?.code === "INVALID_INPUT";
        if (
          response.status === 409 &&
          typeof value?.error?.message === "string"
        )
          message = value.error.message;
        if (
          response.status === 422 &&
          typeof value?.error?.message === "string" &&
          /^[a-z][a-z0-9_]{0,63}$/u.test(value.error.message)
        )
          reason = value.error.message;
      } catch {
        /* Preserve the transport failure. */
      }
      if (queueRead && epoch !== accountEpoch)
        throw new AuthorRequestError(
          401,
          "账户状态已变化，请重试读取",
          "account_changed",
        );
      throw new AuthorRequestError(
        response.status,
        message,
        reason,
        invalidInput,
      );
    }
    const result = schema.parse(
      response.status === 204 ? null : await response.json(),
    );
    if (!options.everyAccount && epoch !== accountEpoch)
      throw new AuthorRequestError(
        401,
        "账户状态已变化，请重试读取",
        "account_changed",
      );
    return result;
  } finally {
    link.dispose();
  }
};
/** Existing session relay and account fence, reused by Article delegation. */
export { request as authorRequest };
const targetPath = (t: DiscussionTarget) =>
  `${t.type}/${encodeURIComponent(t.id)}`;
const query = (q: Record<string, string | number | undefined>) =>
  new URLSearchParams(
    Object.entries(q)
      .filter(
        (entry): entry is [string, string | number] => entry[1] !== undefined,
      )
      .map(([k, v]) => [k, String(v)]),
  ).toString();
// Servers predating the two views reject the extra query field. Remember
// only that capability for the lifetime of this page, never an answer.
const unsupportedViews = new Set<"badge" | "cards">();
const authorView = async <T>(
  view: "badge" | "cards",
  read: () => Promise<T>,
): Promise<T | null> => {
  if (unsupportedViews.has(view)) return null;
  const epoch = accountEpoch;
  try {
    return await read();
  } catch (error) {
    if (
      epoch !== accountEpoch ||
      !(error instanceof AuthorRequestError && error.invalidInput)
    )
      throw error;
    unsupportedViews.add(view);
    return null;
  }
};
// Only the provider and the currently open profile opt in. This shares a
// pending request, never a completed response or another reader's data.
let pendingProfile:
  { key: string; promise: Promise<AuthorProfile> } | undefined;
const readProfile = (id: string, signal?: AbortSignal, revision?: number) => {
  const read = () =>
    request(`authors/${encodeURIComponent(id)}`, authorProfileSchema, {
      ...(signal ? { signal } : {}),
    });
  if (signal || revision === undefined || expectedAccount !== id) return read();
  const key = `${accountEpoch}:${id}:${revision}`;
  if (pendingProfile?.key === key) return pendingProfile.promise;
  const promise = read().finally(() => {
    if (pendingProfile?.promise === promise) pendingProfile = undefined;
  });
  pendingProfile = { key, promise };
  return promise;
};
export const authorClient = {
  setAccount: (id: string | null) => {
    if (expectedAccount !== id) accountEpoch++;
    expectedAccount = id;
  },
  account: () => expectedAccount,
  /** Increases on every account change, so a late answer from an earlier account (even A→B→A) is detectable. */
  accountEpoch: () => accountEpoch,
  notifications: (
    filter: "all" | "likes" | "comments" | "mentions" = "all",
    cursor?: string,
    signal?: AbortSignal,
  ) =>
    request(
      `notifications?${query({ filter, cursor, limit: 20 })}`,
      notificationPageSchema,
      { accountScoped: true, ...(signal ? { signal } : {}) },
    ),
  readNotifications: (observation: string) =>
    request(
      "notifications/read",
      {
        parse: (value: unknown) => {
          if (
            !value ||
            typeof value !== "object" ||
            !("read" in value) ||
            value.read !== true
          )
            throw Error("Invalid read response");
          return true;
        },
      },
      { method: "POST", body: { observation } },
    ),
  mentionPeople: (q: string, signal?: AbortSignal) =>
    request(`mentions?${query({ q })}`, mentionLookupPageSchema, {
      ...(signal ? { signal } : {}),
    }),
  me: (signal?: AbortSignal) =>
    request("me", publicUserProfileSchema, { ...(signal ? { signal } : {}) }),
  /** This session's standing under the Backend's product access policy. */
  access: async (signal?: AbortSignal) =>
    (
      await request("access", productAccessSchema, {
        ...(signal ? { signal } : {}),
      })
    ).access,
  profile: readProfile,
  badge: async (id: string, signal?: AbortSignal): Promise<AuthorBadge> => {
    const epoch = accountEpoch;
    const options = signal ? { signal } : {};
    const path = `authors/${encodeURIComponent(id)}`;
    const badge = await authorView("badge", () =>
      request(`${path}?view=badge`, authorBadgeSchema, options),
    );
    if (epoch !== accountEpoch)
      throw new AuthorRequestError(
        401,
        "账户状态已变化，请重试读取",
        "account_changed",
      );
    if (badge !== null) return badge;
    const profile = await request(path, authorProfileSchema, options);
    return {
      id: profile.id,
      handle: profile.handle,
      displayName: profile.displayName,
      studioName: profile.studioName,
      avatar: profile.avatar,
      following: profile.following,
    };
  },
  people: (id: string, list: "following" | "followers" | "blocks", page = 1) =>
    request(
      `${list === "blocks" ? "me" : `authors/${encodeURIComponent(id)}`}/${list}?page=${page}&pageSize=20`,
      authorPeoplePageSchema,
    ),
  /** Null only when this server requires the original full Works read. */
  workCards: (id: string, page = 1): Promise<AuthorWorkCardPage | null> =>
    authorView("cards", () =>
      request(
        `authors/${encodeURIComponent(id)}/works?page=${page}&pageSize=12&view=cards`,
        authorWorkCardPageSchema,
      ),
    ),
  works: (id: string, page = 1) =>
    request(
      `authors/${encodeURIComponent(id)}/works?page=${page}&pageSize=12`,
      workPageSchema,
    ),
  work: (id: string, signal?: AbortSignal) =>
    request(`works/${encodeURIComponent(id)}`, workSchema, {
      ...(signal ? { signal } : {}),
    }),
  command: (path: string, body: unknown, method = "POST") =>
    request<unknown>(
      path,
      method === "DELETE" ? deletedResultSchema : savedResultSchema,
      { method, body },
    ),
  upload: (blob: Blob, requestId: string) =>
    request("media", authorMediaSchema, {
      method: "POST",
      upload: blob,
      requestId,
    }),
  avatar: (body: unknown) =>
    request("me/avatar", avatarUpdateResultSchema, { method: "POST", body }),
  background: async (body: unknown): Promise<void> => {
    await request("me/background", savedResultSchema, { method: "POST", body });
  },
  merge: (body: unknown) =>
    request("favorites/merge", guestFavoriteMergeResultSchema, {
      method: "POST",
      body,
    }),
  queuePage: (q: DiscoverQueueRequest, signal?: AbortSignal) =>
    request("discover/queue", discoverQueuePageSchema, {
      method: "POST",
      body: q,
      ...(signal ? { signal } : {}),
    }),
  discoverInterests: (signal?: AbortSignal) =>
    request(
      "discover/interests",
      discoverInterestOptionsSchema,
      signal ? { signal } : {},
    ),
  discovery: (q: DiscoveryQuery, signal?: AbortSignal) =>
    request(
      `discover?${query({ kind: q.kind, pageSize: q.pageSize, filters: JSON.stringify(q.filters), sequence: q.sequence, after: q.after, search: q.search })}`,
      discoveryPageSchema,
      { ...(signal ? { signal } : {}) },
    ),
  filters: (kind: CatalogKind, signal?: AbortSignal) =>
    request(
      `filter-options?kind=${kind}`,
      inscriptionFilterOptionsSchema,
      signal ? { signal } : {},
    ),
  timeline: () => request("timeline", timelineSchema, { everyAccount: true }),
  /**
   * timeline-fast-load-v1: the list's manifest. It is asked for every time,
   * and an unchanged one costs no body (304).
   */
  timelineManifest: () =>
    request("timeline/manifest", timelineManifestSchema, {
      everyAccount: true,
      cache: "no-cache",
    }),
  /**
   * One part of the list. Its id names its content, so the browser keeps it
   * and a later visit takes it from there. `again` reads past a kept copy.
   */
  timelinePart: (id: string, again = false) =>
    request(`timeline/parts/${encodeURIComponent(id)}`, timelinePartSchema, {
      everyAccount: true,
      cache: again ? "reload" : "default",
      timeoutMs: 45000,
    }),
  // timeline-posts-v1: posts attached to timeline rows, read per viewer (the
  // viewer's own self-only posts count for them alone), so the answers of one
  // account never stand for another's.
  timelinePostCounts: (signal?: AbortSignal) =>
    request("timeline/post-counts", timelinePostCountsSchema, {
      ...(signal ? { signal } : {}),
    }),
  timelinePosts: (
    entryId: string,
    q: { readonly page: number; readonly pageSize: number },
    signal?: AbortSignal,
  ) =>
    request(
      `timeline/${encodeURIComponent(entryId)}/posts?${query(q)}`,
      workPageSchema,
      { ...(signal ? { signal } : {}) },
    ),
  /** The visible timeline row a work is attached to, or the row of a Catalog record. */
  timelineEntryOf: (target: ContentIdentity, signal?: AbortSignal) =>
    request(
      `content/${targetPath(target)}/timeline-entry`,
      contentTimelineEntrySchema,
      { ...(signal ? { signal } : {}) },
    ),
  collection: (id: string, list: "favorites" | "likes", page: number) =>
    request(
      `authors/${id}/${list}?${query({ page, pageSize: 12, search: "", kind: "all" })}`,
      contentCollectionPageSchema,
    ),
  card: (target: ContentIdentity) =>
    request(`content/${targetPath(target)}/card`, contentCardSchema),
  state: (target: ContentIdentity) =>
    request(`content/${targetPath(target)}/state`, contentStateSchema),
  // content-community-completion-v1: direct messages (session required).
  // account-switching-v1: reads name the confirmed account, so a tab that has
  // not yet seen a switch is refused instead of shown another account's inbox.
  messages: {
    list: (cursor?: string, signal?: AbortSignal) =>
      request(
        `messages?${query({ cursor, pageSize: 20 })}`,
        directConversationPageSchema,
        { accountScoped: true, ...(signal ? { signal } : {}) },
      ),
    unread: (signal?: AbortSignal) =>
      request("messages/unread", directMessageUnreadSchema, {
        accountScoped: true,
        ...(signal ? { signal } : {}),
      }),
    with: (userId: string, signal?: AbortSignal) =>
      request(
        `messages/with/${encodeURIComponent(userId)}`,
        directConversationLookupSchema,
        { accountScoped: true, ...(signal ? { signal } : {}) },
      ),
    history: (
      id: string,
      q: { before?: number; after?: number; pageSize?: number } = {},
      signal?: AbortSignal,
    ) =>
      request(
        `messages/${encodeURIComponent(id)}?${query({ pageSize: 30, ...q })}`,
        directMessagePageSchema,
        { accountScoped: true, ...(signal ? { signal } : {}) },
      ),
    send: (
      body:
        | { requestId: string; recipientId: string; text: string }
        | { requestId: string; conversationId: string; text: string },
    ) => request("messages", directMessageSchema, { method: "POST", body }),
    participant: (
      id: string,
      action: "hide" | "unhide" | "mute" | "unmute",
      requestId: string,
    ) =>
      request(
        `messages/${encodeURIComponent(id)}/${action}`,
        directConversationSchema,
        { method: "POST", body: { requestId } },
      ),
    read: (id: string, sequence: number, requestId: string) =>
      request(
        `messages/${encodeURIComponent(id)}/read`,
        directConversationSchema,
        { method: "POST", body: { requestId, sequence } },
      ),
  },
  // content-community-completion-v1: Threads over Works.
  threads: {
    list: (
      q: { page?: number; pageSize?: number; anchor?: string } = {},
      signal?: AbortSignal,
    ) =>
      request(`threads?${query(q)}`, threadPageSchema, {
        ...(signal ? { signal } : {}),
      }),
    read: (id: string, signal?: AbortSignal) =>
      request(`threads/${encodeURIComponent(id)}`, threadSummarySchema, {
        ...(signal ? { signal } : {}),
      }),
    posts: (id: string, page: number, signal?: AbortSignal) =>
      request(
        `threads/${encodeURIComponent(id)}/posts?${query({ page, pageSize: 20 })}`,
        workPageSchema,
        { ...(signal ? { signal } : {}) },
      ),
    markRead: (id: string) =>
      request(
        `threads/${encodeURIComponent(id)}/read`,
        threadReadResultSchema,
        {
          method: "POST",
          body: {},
        },
      ),
    /**
     * contextual-publish-entry-v1 (#390 r2): the confirmed account proposes a
     * Thread. Idempotent per requestId: re-sending the same command after a
     * lost answer confirms the same Thread.
     */
    propose: (command: ProposeThreadCommand) =>
      request("threads", threadSummarySchema, {
        method: "POST",
        body: command,
      }),
  },
  // content-community-completion-v1: anonymous published editorial reads.
  editorial: {
    articles: (q: Partial<ArticleListQuery> = {}, signal?: AbortSignal) =>
      request(`editorial/articles?${query(q)}`, articlePageSchema, {
        ...(signal ? { signal } : {}),
      }),
    article: (id: string, signal?: AbortSignal) =>
      request(
        `editorial/articles/${encodeURIComponent(id)}`,
        articleDetailAnswerSchema,
        { articleFacts: true, ...(signal ? { signal } : {}) },
      ),
    collections: (
      q: { page?: number; pageSize?: number } = {},
      signal?: AbortSignal,
    ) =>
      request(
        `editorial/collections?${query(q)}`,
        articleCollectionPageSchema,
        {
          ...(signal ? { signal } : {}),
        },
      ),
    collection: (id: string, signal?: AbortSignal) =>
      request(
        `editorial/collections/${encodeURIComponent(id)}`,
        articleCollectionDetailSchema,
        { ...(signal ? { signal } : {}) },
      ),
  },
  discussion: (
    target: DiscussionTarget,
    page: number,
    pinned?: readonly string[],
    signal?: AbortSignal,
  ) =>
    request(
      `discussion/${targetPath(target)}?${query({ page, pageSize: 10, pinned: pinned?.join(",") })}`,
      discussionPageSchema,
      { ...(signal ? { signal } : {}) },
    ),
  replies: (target: DiscussionTarget, root: string, page: number) =>
    request(
      `discussion/${targetPath(target)}/replies/${root}?page=${page}&pageSize=10`,
      discussionReplyPageSchema,
    ),
  send: (
    target: DiscussionTarget,
    text: string,
    root?: string,
    replyTo?: string,
    mentions: readonly MentionReference[] = [],
    images: readonly CommentImageInput[] = [],
    requestId?: string,
  ) =>
    request(
      `discussion/${targetPath(target)}${root ? `/replies/${root}` : ""}`,
      discussionSubmitResultSchema,
      {
        method: "POST",
        body: {
          text,
          mentions,
          ...(replyTo ? { replyTo } : {}),
          ...(images.length ? { images } : {}),
          ...(requestId ? { requestId } : {}),
        },
      },
    ),
  locate: (target: DiscussionTarget, id: string, pinned: readonly string[]) =>
    request(
      `discussion/${targetPath(target)}/locate/${id}?${query({ page: 1, pageSize: 10, pinned: pinned.join(",") })}`,
      discussionLocationSchema,
    ),
  comments: (page = 1) =>
    request(`me/comments?page=${page}&pageSize=20`, ownCommentPageSchema),
};
