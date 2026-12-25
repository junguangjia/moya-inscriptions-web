import { createHash } from "node:crypto";
import { createServer } from "node:http";

import { devices, expect, test } from "@playwright/test";
import sharp from "sharp";
import type {
  Browser,
  BrowserContext,
  CDPSession,
  Locator,
  Page,
  TestInfo,
} from "@playwright/test";
import type {
  CreateArticleDraftCommand,
  CreatePublishingDraftCommand,
  ProposeThreadCommand,
  SavePublishingDraftCommand,
  PublishingMediaItem,
  PublishingMediaProcessingProgress,
  PublishingReadinessCommand,
  RegisterMediaItemCommand,
  ThreadSummary,
  TimelineEntry,
  WorkSubmissionCommand,
} from "@moya/contracts";

import { prepareFormalRoutes } from "./support/prepare-formal-routes";
import { addSessionCookie } from "./support/session-cookie";

const ACTION_TIMEOUT = 10_000;

test.beforeAll(async ({ request }) => {
  await prepareFormalRoutes(request, "", Date.now() + 60_000);
});

/**
 * #244 r4: dock + → start → 编辑 → 发布. Community routes use synthetic
 * data; held registrations keep photos local and make upload waiting
 * deterministic. Every submission carries a title and a photo (#305).
 * Browser emulation complements the Owner's physical-device acceptance.
 *
 * #390 r2 adds the contextual entry: 讨论's ＋ (发起讨论) with 提出话题 ·
 * 写专题, synthetic Thread routes, and Home 时间轴's 时间轴 choice over a
 * synthetic timeline.
 */
const authorId = `user-${"7".repeat(32)}`;
const identity = {
  id: authorId,
  handle: "synthetic-composer",
  displayName: "合成作者",
};
const DRAFT_ID = `work-draft-${"d".repeat(32)}`;
const ARTICLE_ID = `article-${"a".repeat(32)}`;
const SESSION_ID = `publishing-session-${"e".repeat(32)}`;
/** The Thread a 提出话题 command creates (#390 r2). */
const THREAD_ID = `thread-${"d".repeat(32)}`;
/** What `requestIdentity` makes: a version 4 UUID. */
const UUID =
  /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/u;
const timestamp = "2026-10-10T11:00:00.000Z";
/**
 * The synthetic Home timeline (publish-screen.test.tsx's rows): enough for
 * the feed and for 关联词条, which names an entry by its full title.
 */
const TIMELINE_ENTRY_ID = "row-yongping";
const TIMELINE_ENTRY_NAME = "北魏虚构永平碑";
const timelineEntries: readonly TimelineEntry[] = [
  {
    id: TIMELINE_ENTRY_ID,
    title: "永平碑",
    fullTitle: TIMELINE_ENTRY_NAME,
    startYear: 511,
    endYear: 511,
    precision: "year",
    dateLabel: "永平四年",
    onAxis: true,
    chapter: "南北朝",
    polity: "北魏",
    disputed: false,
    groupId: null,
    groupTitle: null,
    province: "虚构东州",
    holder: null,
    catalogId: null,
    media: null,
  },
  {
    id: "row-east",
    title: "虚构东碑",
    fullTitle: "唐虚构东碑",
    startYear: 700,
    endYear: 700,
    precision: "year",
    dateLabel: null,
    onAxis: true,
    chapter: "唐",
    polity: "唐",
    disputed: false,
    groupId: null,
    groupTitle: null,
    province: "虚构东州",
    holder: null,
    catalogId: null,
    media: null,
  },
];
const session = () => ({
  id: SESSION_ID,
  state: "active",
  workId: null,
  leaseExpiresAt: "2026-10-10T12:00:00.000Z",
  createdAt: timestamp,
});

interface Fixture {
  readonly registered: () => number;
  readonly saved: () => number;
  /** The content of the account's draft as last saved, or null before a save. */
  readonly draft: () => CreatePublishingDraftCommand["content"] | null;
  readonly submitted: () => readonly WorkSubmissionCommand[];
  readonly articles: () => readonly CreateArticleDraftCommand[];
  /** Every 提出话题 command received, one whose answer was lost included. */
  readonly proposals: () => readonly ProposeThreadCommand[];
  readonly release: () => void;
  readonly uploadStarted: () => number;
  readonly uploaded: () => number;
  readonly releaseUploads: () => void;
  readonly releaseReady: () => void;
  readonly setHighResolution: (
    status: PublishingMediaProcessingProgress["highResolutionStatus"],
  ) => void;
  readonly retriedHighResolution: () => number;
  readonly resetComponents: () => number;
  /**
   * The next uploads lose their answer after the last byte (#292): `late`
   * commits 2 s later, as a slow Backend would; `nothing` stores nothing.
   */
  readonly dropAnswers: (...modes: ("late" | "nothing")[]) => void;
}

const fixture = async (
  page: Page,
  successfulPhotos = false,
  listedDrafts = false,
  threadAnswer?: "lost-once",
): Promise<Fixture> => {
  const items = new Map<string, PublishingMediaItem>();
  /** Each received photo's own size (`listedDrafts`): its derivatives keep that shape. */
  const shapes = new Map<
    string,
    { readonly width: number; readonly height: number }
  >();
  let highResolution: PublishingMediaProcessingProgress["highResolutionStatus"] =
    "ready";
  let completedRenditions = 5;
  let retriedHighResolution = 0;
  let resetComponents = 0;
  const retryRequests = new Set<string>();
  const processingProgress = (
    item: PublishingMediaItem,
  ): PublishingMediaProcessingProgress => ({
    previewStatus:
      item.state === "ready"
        ? "ready"
        : item.state === "failed"
          ? "failed"
          : item.state === "processing"
            ? "processing"
            : "waiting",
    highResolutionStatus: item.state === "ready" ? highResolution : "waiting",
    completedRenditions: item.state === "ready" ? completedRenditions : 0,
  });
  let uploadStarted = 0;
  let uploaded = 0;
  let releaseUploads: () => void = () => {};
  const uploadsHeld = new Promise<void>((resolve) => {
    releaseUploads = resolve;
  });
  const drops: ("late" | "nothing")[] = [];
  const lateCommits = new Set<ReturnType<typeof setTimeout>>();
  const commit = (itemId: string, componentId: string) => {
    const current = items.get(itemId)!;
    const components = current.components.map((entry) =>
      entry.id === componentId
        ? {
            ...entry,
            state: "received" as const,
            receivedBytes: entry.byteSize,
          }
        : entry,
    );
    const next: PublishingMediaItem = {
      ...current,
      state: components.every((entry) => entry.state === "received")
        ? "processing"
        : current.state,
      components,
    };
    items.set(itemId, next);
    uploaded += 1;
    return next;
  };
  // WebKit routing does not expose Blob bodies: receive the real browser
  // request at a task-owned loopback server instead of deriving a fake receipt.
  const receiver = createServer((request, response) => {
    void (async () => {
      // A fresh connection per request: a browser may silently resend a
      // request whose reused connection closed, which would hide a lost answer.
      response.setHeader("Connection", "close");
      response.setHeader("Access-Control-Allow-Origin", "*");
      response.setHeader("Access-Control-Allow-Headers", "*");
      response.setHeader("Access-Control-Allow-Methods", "POST, OPTIONS");
      if (request.method === "OPTIONS") {
        response.writeHead(204);
        response.end();
        return;
      }
      const componentId = request.url?.split("/").at(-1);
      const item = [...items.values()].find((i) =>
        i.components.some((component) => component.id === componentId),
      );
      if (request.method !== "POST" || !item) {
        response.writeHead(404);
        response.end();
        return;
      }
      const component = item.components.find(
        (entry) => entry.id === componentId,
      )!;
      const chunks: Buffer[] = [];
      for await (const chunk of request) chunks.push(Buffer.from(chunk));
      const bytes = Buffer.concat(chunks);
      expect(bytes.length).toBe(component.byteSize);
      uploadStarted += 1;
      const drop = drops.shift();
      if (drop !== undefined) {
        if (drop === "late") {
          // Begun and still committing when the connection ends.
          items.set(item.id, {
            ...item,
            components: item.components.map((entry) =>
              entry.id === componentId
                ? { ...entry, state: "receiving" }
                : entry,
            ),
          });
          const timer = setTimeout(() => {
            lateCommits.delete(timer);
            commit(item.id, component.id);
          }, 2_000);
          lateCommits.add(timer);
        }
        // Every byte arrived; no status line ever reaches the browser.
        request.socket.destroy();
        return;
      }
      if (listedDrafts && !shapes.has(item.id)) {
        const shape = await sharp(bytes)
          .metadata()
          .then(
            ({ width, height }) =>
              width === undefined || height === undefined
                ? null
                : { width, height },
            () => null,
          );
        if (shape !== null) shapes.set(item.id, shape);
      }
      await uploadsHeld;
      const next = commit(item.id, component.id);
      response.writeHead(200, { "Content-Type": "application/json" });
      response.end(
        JSON.stringify({
          componentId,
          sha256: createHash("sha256").update(bytes).digest("hex"),
          receivedBytes: bytes.length,
          item: next,
        }),
      );
    })().catch((error: unknown) => {
      response.writeHead(500);
      response.end(String(error));
    });
  });
  const receiverUrl = successfulPhotos
    ? await new Promise<string>((resolve, reject) => {
        receiver.once("error", reject);
        receiver.listen(0, "127.0.0.1", () => {
          const address = receiver.address();
          if (address === null || typeof address === "string") {
            reject(new Error("Missing upload fixture port"));
            return;
          }
          resolve(`http://127.0.0.1:${address.port}`);
        });
      })
    : "";
  receiver.unref();
  const makeReady = () => {
    for (const [id, item] of items) {
      if (!item.components.every((c) => c.receivedBytes === c.byteSize))
        continue;
      items.set(id, {
        ...item,
        state: "ready",
        components: item.components.map((c) => ({ ...c, state: "verified" })),
        presentation: (listedDrafts ? shapes.get(id) : undefined) ?? {
          width: 8,
          height: 8,
        },
        media: {
          thumbSrc: `/api/community/publishing/media/${id}/thumb/base`,
          displaySrc: `/api/community/publishing/media/${id}/display/base`,
        },
      });
    }
  };
  let registered = 0;
  let saved = 0;
  let draft: ReturnType<typeof draftFrom> | null = null;
  let article: ReturnType<typeof articleFrom> | null = null;
  const submitted: WorkSubmissionCommand[] = [];
  const articles: CreateArticleDraftCommand[] = [];
  const proposals: ProposeThreadCommand[] = [];
  /** The one proposed Thread: a replay of its command answers it again. */
  let proposed: ThreadSummary | null = null;
  let lostThreadAnswers = threadAnswer === "lost-once" ? 1 : 0;
  const threadFrom = (command: ProposeThreadCommand): ThreadSummary => ({
    id: THREAD_ID as ThreadSummary["id"],
    title: command.title,
    description: command.description ?? "",
    tags: [],
    status: "open",
    heat: 0,
    postCount: 0,
    latestActivityAt: null,
    createdAt: timestamp,
    unread: false,
  });
  let release: () => void = () => {};
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  const draftFrom = (
    command: Pick<CreatePublishingDraftCommand, "content" | "deviceClass">,
  ) => ({
    id: DRAFT_ID,
    kind: "new",
    workId: null,
    baseRevisionId: null,
    revision: saved,
    content: command.content,
    mediaItems: [],
    conflict: null,
    deviceClass: command.deviceClass,
    createdAt: timestamp,
    updatedAt: timestamp,
  });
  /**
   * The draft as the account reads it back: a listed draft brings its
   * photos' records along, as the account's own read does.
   */
  const reopened = () =>
    draft === null || !listedDrafts
      ? draft
      : {
          ...draft,
          mediaItems: draft.content.items.flatMap((entry) => {
            const item =
              entry.itemId === null ? undefined : items.get(entry.itemId);
            return item === undefined ? [] : [item];
          }),
        };
  const articleFrom = (command: CreateArticleDraftCommand) => ({
    id: ARTICLE_ID,
    ownerId: authorId,
    version: 1,
    title: command.title,
    coverRefId: command.coverRefId,
    document: command.document,
    status: "draft",
    publicVersion: null,
    updatedAt: timestamp,
    fingerprint: "a".repeat(64),
  });
  await page.route("**/api/community/**", async (route) => {
    const request = route.request();
    const path = new URL(request.url()).pathname;
    if (path === "/api/community/me") return route.fulfill({ json: identity });
    if (path === `/api/community/authors/${authorId}`)
      return route.fulfill({
        json: {
          ...identity,
          bio: "合成发布回归资料。",
          avatar: null,
          isOwner: true,
          following: false,
          privacy: {
            following: "public",
            followers: "public",
            favorites: "public",
            likes: "public",
          },
          totals: {
            works: 0,
            following: 0,
            followers: 0,
            favorites: 0,
            likes: 0,
          },
          nextAvatarChangeAt: null,
        },
      });
    if (path === "/api/community/publishing/limits")
      return route.fulfill({
        json: {
          maxItems: 50,
          originalItemMaxBytes: 50_000_000,
          standardComponentMaxBytes: 20_000_000,
          titleMax: 200,
          bodyMax: 10_000,
        },
      });
    if (
      path === "/api/community/publishing/sessions" &&
      request.method() === "POST"
    )
      return route.fulfill({ status: 201, json: session() });
    if (/\/publishing\/sessions\/[^/]+\/heartbeat$/u.test(path))
      return route.fulfill({ json: session() });
    if (/\/publishing\/sessions\/[^/]+\/discard$/u.test(path))
      return route.fulfill({ json: { discarded: true } });
    if (
      path === "/api/community/publishing/items" &&
      request.method() === "POST"
    ) {
      registered += 1;
      if (!successfulPhotos) {
        await held;
        return route.fulfill({ status: 503, json: { error: {} } });
      }
      const command = request.postDataJSON() as RegisterMediaItemCommand;
      const hex = (n: number) => n.toString(16).padStart(32, "0");
      const item: PublishingMediaItem = {
        id: `media-item-${hex(registered)}`,
        kind: command.kind,
        qualityMode: command.qualityMode,
        state: "awaiting_upload",
        failureCode: null,
        components: command.components.map((c, index) => ({
          id: `media-component-${hex(registered * 10 + index)}`,
          role: c.role,
          state: "awaiting",
          byteSize: c.byteSize,
          receivedBytes: 0,
        })),
        presentation: null,
        media: null,
      };
      items.set(item.id, item);
      return route.fulfill({ status: 201, json: item });
    }
    if (
      successfulPhotos &&
      /^\/api\/community\/publishing\/uploads\/(media-component-[0-9a-f]{32})$/u.test(
        path,
      ) &&
      request.method() === "POST"
    )
      return route.continue({ url: `${receiverUrl}${path}` });
    const progressMatch = path.match(
      /^\/api\/community\/publishing\/items\/(media-item-[0-9a-f]{32})\/progress$/u,
    );
    if (successfulPhotos && progressMatch && request.method() === "GET") {
      const item = items.get(progressMatch[1]!);
      return item
        ? route.fulfill({
            json: { item, processing: processingProgress(item) },
          })
        : route.fulfill({ status: 404, json: { error: {} } });
    }
    const retryMatch = path.match(
      /^\/api\/community\/publishing\/items\/(media-item-[0-9a-f]{32})\/processing\/retry$/u,
    );
    if (successfulPhotos && retryMatch && request.method() === "POST") {
      const item = items.get(retryMatch[1]!);
      const command = request.postDataJSON() as { requestId: string };
      expect(Object.keys(command)).toEqual(["requestId"]);
      expect(command.requestId).toMatch(/^[0-9a-f-]{36}$/u);
      if (
        !item ||
        item.state !== "ready" ||
        (highResolution !== "failed" && !retryRequests.has(command.requestId))
      )
        return route.fulfill({ status: 409, json: { error: {} } });
      if (!retryRequests.has(command.requestId)) {
        retryRequests.add(command.requestId);
        retriedHighResolution += 1;
        highResolution = "queued";
      }
      return route.fulfill({
        json: { item, processing: processingProgress(item) },
      });
    }
    if (
      successfulPhotos &&
      /\/publishing\/items\/[^/]+\/components\/[^/]+\/reset$/u.test(path) &&
      request.method() === "POST"
    ) {
      resetComponents += 1;
      return route.fulfill({ status: 409, json: { error: {} } });
    }
    const itemMatch = path.match(
      /^\/api\/community\/publishing\/items\/(media-item-[0-9a-f]{32})$/u,
    );
    if (successfulPhotos && itemMatch && request.method() === "GET")
      return route.fulfill({ json: items.get(itemMatch[1]!) });
    const derivativeMatch = path.match(
      /^\/api\/community\/publishing\/media\/([^/]+)\/(?:thumb|display)\/base$/u,
    );
    if (successfulPhotos && derivativeMatch) {
      // A listed draft's photos keep their own shape; any other is a small square.
      const size = (listedDrafts
        ? items.get(derivativeMatch[1]!)?.presentation
        : null) ?? { width: 8, height: 8 };
      return route.fulfill({
        contentType: "image/jpeg",
        body: (
          await photo("derivative.jpg", size.width, size.height, "#315c8d")
        ).buffer,
      });
    }
    if (
      path === "/api/community/publishing/drafts" &&
      request.method() === "POST"
    ) {
      saved += 1;
      draft = draftFrom(request.postDataJSON() as CreatePublishingDraftCommand);
      return route.fulfill({ status: 201, json: draft });
    }
    if (path === `/api/community/publishing/drafts/${DRAFT_ID}`)
      return route.fulfill({ json: reopened() });
    if (/\/publishing\/drafts\/[^/]+\/(save|snapshot)$/u.test(path)) {
      saved += 1;
      const command = request.postDataJSON() as SavePublishingDraftCommand;
      draft = draftFrom(command);
      return route.fulfill({ json: { status: "saved", draft } });
    }
    if (/\/publishing\/(drafts|sessions)\/[^/]+\/readiness$/u.test(path)) {
      const current = (request.postDataJSON() as PublishingReadinessCommand)
        .content;
      const pendingItemKeys = successfulPhotos
        ? current.items
            .filter(
              (i) =>
                i.itemId === null || items.get(i.itemId)?.state !== "ready",
            )
            .map((i) => i.key)
        : [];
      return route.fulfill({
        json: {
          ready: pendingItemKeys.length === 0,
          pendingItemKeys,
          failedItemKeys: [],
          editKeys: {},
        },
      });
    }
    if (
      path === "/api/community/publishing/submissions" &&
      request.method() === "POST"
    ) {
      const command = request.postDataJSON() as WorkSubmissionCommand;
      if (successfulPhotos)
        expect(
          command.content.items.every(
            (i) => i.itemId !== null && items.get(i.itemId)?.state === "ready",
          ),
        ).toBe(true);
      submitted.push(command);
      return route.fulfill({
        json: {
          state: "confirmed",
          requestId: command.requestId,
          workId: `work-${"b".repeat(32)}`,
          revisionId: `work-revision-${"c".repeat(32)}`,
          visibility: command.content.visibility,
          submittedAt: timestamp,
        },
      });
    }
    if (
      path === "/api/community/article-authoring" &&
      request.method() === "POST"
    ) {
      const command = request.postDataJSON() as CreateArticleDraftCommand;
      articles.push(command);
      article = articleFrom(command);
      return route.fulfill({ status: 201, json: article });
    }
    if (path === `/api/community/article-authoring/${ARTICLE_ID}`)
      return route.fulfill({ json: article });
    if (
      path === "/api/community/article-authoring" ||
      path === "/api/community/article-authoring/media"
    )
      return route.fulfill({ json: { items: [], nextCursor: null } });
    if (path === "/api/community/threads" && request.method() === "POST") {
      const command = request.postDataJSON() as ProposeThreadCommand;
      proposals.push(command);
      proposed ??= threadFrom(command);
      if (lostThreadAnswers > 0) {
        // Committed, but the answer never reaches the browser.
        lostThreadAnswers -= 1;
        return route.abort("connectionreset");
      }
      return route.fulfill({ status: 201, json: proposed });
    }
    if (path === "/api/community/threads")
      return route.fulfill({
        json: {
          items: proposed === null ? [] : [proposed],
          total: proposed === null ? 0 : 1,
          page: 1,
          pageSize: 22,
          totalPages: proposed === null ? 0 : 1,
          anchor: timestamp,
        },
      });
    if (path === `/api/community/threads/${THREAD_ID}`)
      return proposed === null
        ? route.fulfill({ status: 404, json: { error: {} } })
        : route.fulfill({ json: proposed });
    if (path === `/api/community/threads/${THREAD_ID}/posts`)
      return route.fulfill({
        json: { items: [], total: 0, page: 1, pageSize: 20 },
      });
    if (path === `/api/community/threads/${THREAD_ID}/read`)
      return route.fulfill({ json: { observedActivityAt: null } });
    // The Web server's own Backend knows another list, so this one answers as
    // a Backend without the manifest and sends its list in one piece.
    if (/^\/api\/community\/timeline\/(?:manifest|parts\/.+)$/u.test(path))
      return route.fulfill({ status: 404, json: { error: {} } });
    if (path === "/api/community/timeline")
      return route.fulfill({ json: { entries: timelineEntries } });
    if (path === "/api/community/timeline/post-counts")
      return route.fulfill({ json: { counts: {} } });
    if (path === "/api/community/notifications/stream") return route.abort();
    if (
      listedDrafts &&
      draft !== null &&
      path === "/api/community/publishing/drafts"
    )
      return route.fulfill({
        json: {
          items: [
            {
              id: draft.id,
              kind: draft.kind,
              workId: draft.workId,
              title: draft.content.title.trim(),
              excerpt: Array.from(draft.content.body.trim())
                .slice(0, 80)
                .join("")
                .trim(),
              coverSrc: null,
              itemCount: draft.content.items.length,
              missingLocalCount: 0,
              deviceClass: draft.deviceClass,
              updatedAt: draft.updatedAt,
            },
          ],
          total: 1,
          page: 1,
          pageSize: 20,
          totalPages: 1,
        },
      });
    if (
      path === "/api/community/publishing/drafts" ||
      /\/publishing\/drafts\/[^/]+\/history$/u.test(path)
    )
      return route.fulfill({
        json: { items: [], total: 0, page: 1, pageSize: 20, totalPages: 0 },
      });
    if (path === `/api/community/authors/${authorId}/works`)
      return route.fulfill({
        json: { items: [], total: 0, page: 1, pageSize: 12 },
      });
    return route.continue();
  });
  return {
    registered: () => registered,
    saved: () => saved,
    draft: () => draft?.content ?? null,
    submitted: () => submitted,
    articles: () => articles,
    proposals: () => proposals,
    uploadStarted: () => uploadStarted,
    uploaded: () => uploaded,
    releaseUploads,
    releaseReady: makeReady,
    setHighResolution: (status) => {
      highResolution = status;
      // This is a synthetic lifecycle control. Committed versions survive
      // failure/retry, just as the existing source and preview records do.
      completedRenditions =
        status === "ready"
          ? 5
          : status === "processing"
            ? 4
            : status === "failed"
              ? completedRenditions
              : 3;
    },
    retriedHighResolution: () => retriedHighResolution,
    resetComponents: () => resetComponents,
    dropAnswers: (...modes) => {
      drops.push(...modes);
    },
    release: () => {
      for (const timer of lateCommits) clearTimeout(timer);
      lateCommits.clear();
      release();
      releaseUploads();
      makeReady();
      receiver.closeAllConnections();
      receiver.close();
    },
  };
};

interface Composer {
  readonly context: BrowserContext | null;
  readonly page: Page;
  readonly cdp: CDPSession | null;
  readonly fixture: Fixture;
  readonly editor: Locator;
  readonly strip: Locator;
}
const opened: Composer[] = [];

/** Missing controls must fail finitely: global action and test timeouts are 0. */
const present = async (locator: Locator) => {
  await expect(locator).toBeVisible({ timeout: ACTION_TIMEOUT });
  return locator;
};
const click = async (locator: Locator) => {
  await (await present(locator)).click({ timeout: ACTION_TIMEOUT });
};
const fill = async (locator: Locator, value: string) => {
  await (await present(locator)).fill(value, { timeout: ACTION_TIMEOUT });
};
const press = async (locator: Locator, key: string) => {
  await (await present(locator)).press(key, { timeout: ACTION_TIMEOUT });
};
const reveal = async (locator: Locator) => {
  await (
    await present(locator)
  ).scrollIntoViewIfNeeded({ timeout: ACTION_TIMEOUT });
};
const center = async (locator: Locator) => {
  const box = await (
    await present(locator)
  ).boundingBox({ timeout: ACTION_TIMEOUT });
  if (box === null) throw new Error("Missing visible target geometry");
  return { x: box.x + box.width / 2, y: box.y + box.height / 2, box };
};
const screen = (composer: Composer, name: string) =>
  composer.editor.locator(`[data-editor-screen="${name}"]`);
const sheet = (composer: Composer, name: string) =>
  composer.editor.locator(`[data-phone-sheet="${name}"]`);
const thumb = (composer: Composer, index: number) =>
  composer.strip.locator(`[data-edit-index="${index}"] [data-edit-thumb]`);
const ratio = (composer: Composer, name: string) =>
  composer.editor
    .getByRole("radiogroup", { name: "裁剪比例", exact: true })
    .getByRole("radio", { name, exact: true });
/** 编辑's 「动态流」 tool (#341), and its choice for a photo taller than the feed's stage. */
const feedTool = (composer: Composer) =>
  composer.editor.getByRole("button", { name: "动态流", exact: true });
const feedFit = (composer: Composer, name: "局部" | "整张") =>
  composer.editor
    .getByRole("radiogroup", { name: "动态流显示", exact: true })
    .getByRole("radio", { name, exact: true });
/** 局部's shown region: a vertical slider, 100 at the top, 0 at the bottom. */
const feedRegion = (composer: Composer) =>
  composer.editor.getByRole("slider", { name: "动态流显示范围", exact: true });
const publishCard = (composer: Composer, index: number) =>
  composer.editor.locator(`[data-publish-card="${index}"]`);
/** The element's background and the colour token, both as the browser computes them. */
const backgroundAndToken = async (locator: Locator, token: string) =>
  (await present(locator)).evaluate(
    (node, name) => {
      const sample = document.createElement("span");
      sample.style.backgroundColor =
        getComputedStyle(node).getPropertyValue(name);
      return {
        background: getComputedStyle(node).backgroundColor,
        token: sample.style.backgroundColor,
      };
    },
    token,
    { timeout: ACTION_TIMEOUT },
  );
interface LocalPhoto {
  readonly name: string;
  readonly mimeType: string;
  readonly buffer: Buffer;
}
const photo = async (
  name: string,
  width: number,
  height: number,
  background: string,
): Promise<LocalPhoto> => ({
  name,
  mimeType: "image/jpeg",
  buffer: await sharp({ create: { width, height, channels: 3, background } })
    .jpeg({ quality: 80 })
    .toBuffer(),
});
const photos = () =>
  Promise.all([
    photo("red.jpg", 900, 1200, "#8b2d2d"),
    photo("green.jpg", 1600, 900, "#2d6b4a"),
  ]);

const chooseFiles = async (
  page: Page,
  opener: Locator,
  files: LocalPhoto[],
  options: { readonly multiple?: boolean } = {},
) => {
  await present(opener);
  const chooser = page.waitForEvent("filechooser", { timeout: ACTION_TIMEOUT });
  await click(opener);
  const selected = await chooser;
  // #276: 选择照片 must ask the host picker for several photos, not one.
  if (options.multiple !== undefined)
    expect(selected.isMultiple()).toBe(options.multiple);
  // The native chooser is the visible action target; its backing input is hidden.
  await selected.setFiles(files, { timeout: ACTION_TIMEOUT });
};

interface ProductOptions {
  readonly desktop?: boolean;
  readonly reducedMotion?: "reduce";
  readonly successfulPhotos?: boolean;
  /**
   * With `successfulPhotos`: 草稿箱 lists the saved draft and reopens it
   * with its photos, whose derivatives keep each photo's shape.
   */
  readonly listedDrafts?: boolean;
  /** The page opened: `/` (Home's 发现) unless given, e.g. `/?feed=timeline`. */
  readonly path?: string;
  /** `lost-once`: the first 提出话题 commits, but its answer is lost. */
  readonly threadAnswer?: "lost-once";
  /** Runs once the routes are in place, before the first navigation. */
  readonly beforeOpen?: (page: Page) => Promise<void>;
}

/** The signed-in product with the synthetic routes, booted on `options.path`. */
const openProduct = async (
  browser: Browser,
  page: Page,
  testInfo: TestInfo,
  options: ProductOptions = {},
): Promise<Composer> => {
  let context: BrowserContext | null = null;
  let target = page;
  let cdp: CDPSession | null = null;
  const baseURL = testInfo.project.use.baseURL;
  if (typeof baseURL !== "string") throw new Error("Missing E2E base URL");
  if (testInfo.project.name === "desktop-chromium" && !options.desktop) {
    context = await browser.newContext({
      ...devices["iPhone 15"],
      baseURL,
      ...(options.reducedMotion
        ? { reducedMotion: options.reducedMotion }
        : {}),
    });
    target = await context.newPage();
    cdp = await context.newCDPSession(target);
  }
  const state = await fixture(
    target,
    options.successfulPhotos,
    options.listedDrafts,
    options.threadAnswer,
  );
  const composer: Composer = {
    context,
    page: target,
    cdp,
    fixture: state,
    editor: target.locator("[data-publishing-editor]"),
    strip: target.locator("[data-edit-strip]"),
  };
  // Register cleanup before navigation or an assertion can fail.
  opened.push(composer);
  // The project's own page is signed in like a real browser, with its session
  // cookie: a wide screen shows the dock + once /me answers instead of
  // browse-only (pc-browse-only-v1). The emulated phone is never wide.
  if (context === null) await addSessionCookie(target.context(), baseURL);
  await options.beforeOpen?.(target);
  const response = await target.goto(options.path ?? "/", { timeout: 30_000 });
  expect(response?.status()).toBe(200);
  await expect(target.locator("[data-product-boot]")).toHaveCount(0);
  return composer;
};

/** Home's dock ＋ (发布内容): the phone start screen, or the desktop choice's 作品. */
const startComposer = async (composer: Composer, desktop = false) => {
  const target = composer.page;
  await click(target.getByRole("button", { name: "发布内容", exact: true }));
  if (desktop) {
    const choice = target.getByRole("dialog", {
      name: "发布内容",
      exact: true,
    });
    await present(choice);
    await click(choice.getByRole("button", { name: "作品", exact: true }));
    await expect(
      composer.editor.locator('[data-editor-layout="desktop"]'),
    ).toBeVisible();
  } else {
    await expect(
      target.getByRole("dialog", { name: "发布内容", exact: true }),
    ).toHaveCount(0);
    await present(screen(composer, "select"));
  }
  await present(composer.editor);
};

const openComposer = async (
  browser: Browser,
  page: Page,
  testInfo: TestInfo,
  options: ProductOptions = {},
): Promise<Composer> => {
  const composer = await openProduct(browser, page, testInfo, options);
  await startComposer(composer, options.desktop);
  return composer;
};
const pickPhotos = async (composer: Composer) => {
  await chooseFiles(
    composer.page,
    composer.editor.getByRole("button", { name: "选择照片", exact: true }),
    await photos(),
    { multiple: true },
  );
  await present(screen(composer, "edit"));
  await expect(composer.strip.locator("[data-edit-index]")).toHaveCount(2);
  await expect(screen(composer, "select")).toHaveCount(0);
  await expect(
    composer.editor.locator("[data-edit-stage] img").first(),
  ).toHaveAttribute("src", /^blob:/u);
};
const publishScreen = async (composer: Composer) => {
  await click(composer.editor.locator("[data-edit-next]"));
  await present(screen(composer, "publish"));
};

test.afterEach(async () => {
  for (const composer of opened.splice(0)) {
    composer.fixture.release();
    await composer.context?.close();
  }
});

const skipUnlessPhone = (testInfo: TestInfo) =>
  test.skip(
    !["desktop-chromium", "mobile-webkit"].includes(testInfo.project.name),
    "Phone flow: Chromium touch emulation and mobile WebKit.",
  );
const skipUnlessTrustedTouch = (testInfo: TestInfo) =>
  test.skip(
    testInfo.project.name !== "desktop-chromium",
    "Trusted touch injection uses Chromium CDP.",
  );

/** One trusted finger: how far it moves from the target's centre, and how it leaves. */
interface TrustedTouch {
  /** CSS pixels over 12 moves; positive is right and down. */
  readonly dx?: number | undefined;
  readonly dy?: number | undefined;
  /** Checks once the finger is down, before it moves. */
  readonly landed?: (() => Promise<void>) | undefined;
  /** Checks once it has moved, while it is still down. */
  readonly held?: (() => Promise<void>) | undefined;
  /** The system takes the touch away (touchcancel) instead of a lift. */
  readonly cancelled?: boolean | undefined;
}

/** Trusted touch input targets a visible region and always ends the gesture. */
const trustedTouch = async (
  composer: Composer,
  target: Locator,
  { dx = 0, dy = 0, landed, held, cancelled = false }: TrustedTouch,
) => {
  await reveal(target);
  const from = await center(target);
  const cdp = composer.cdp;
  if (cdp === null) throw new Error("Missing Chromium touch session");
  await present(target);
  await cdp.send("Input.dispatchTouchEvent", {
    type: "touchStart",
    touchPoints: [{ x: from.x, y: from.y }],
  });
  try {
    await landed?.();
    for (let step = 1; step <= 12; step += 1) {
      await cdp.send("Input.dispatchTouchEvent", {
        type: "touchMove",
        touchPoints: [
          { x: from.x + (dx * step) / 12, y: from.y + (dy * step) / 12 },
        ],
      });
      await composer.page.waitForTimeout(16);
    }
    await held?.();
  } finally {
    await cdp.send("Input.dispatchTouchEvent", {
      type: cancelled ? "touchCancel" : "touchEnd",
      touchPoints: [],
    });
  }
};

const trustedDrag = (
  composer: Composer,
  target: Locator,
  dx: number,
  longPress = false,
) =>
  trustedTouch(composer, target, {
    dx,
    landed: longPress
      ? async () => {
          await expect(composer.strip).toHaveAttribute("data-sorting", "", {
            timeout: 2_000,
          });
          await expect(
            composer.strip.locator(
              '[data-edit-index="1"] [data-edit-mark="order"]',
            ),
          ).toHaveText("2");
        }
      : undefined,
  });

/** A primary mouse button drag from `from` (no touch: a narrow window or a trackpad). */
const mouseDrag = async (
  page: Page,
  from: { readonly x: number; readonly y: number },
  dx: number,
  dy: number,
) => {
  await page.mouse.move(from.x, from.y);
  await page.mouse.down();
  try {
    await page.mouse.move(from.x + dx, from.y + dy, { steps: 8 });
  } finally {
    await page.mouse.up();
  }
};

/**
 * Watches for the zoom a released corner starts ([data-edit-reframe]); the
 * returned wait passes once it has run and gone.
 */
const watchReframe = async (composer: Composer) => {
  await composer.page.evaluate(() => {
    const scope = window as unknown as { reframeSeen?: boolean };
    scope.reframeSeen = false;
    new MutationObserver((_, observer) => {
      if (document.querySelector("[data-edit-reframe]") === null) return;
      scope.reframeSeen = true;
      observer.disconnect();
    }).observe(document.body, { subtree: true, childList: true });
  });
  return async () => {
    await expect
      .poll(() =>
        composer.page.evaluate(
          () =>
            (window as unknown as { reframeSeen?: boolean }).reframeSeen ===
            true,
        ),
      )
      .toBe(true);
    await expect(composer.editor.locator("[data-edit-reframe]")).toHaveCount(0);
  };
};

for (const progressOpen of [false, true])
  test(`phone Publish continues while browsing and confirms without navigation${progressOpen ? " with progress open" : ""}`, async ({
    browser,
    page,
  }, testInfo) => {
    skipUnlessPhone(testInfo);
    const composer = await openComposer(browser, page, testInfo, {
      successfulPhotos: true,
    });
    await pickPhotos(composer);
    const frozenKeys = await composer.strip
      .locator("[data-edit-index]")
      .evaluateAll((cells) =>
        cells.map((c) => c.getAttribute("data-edit-key")),
      );
    await expect.poll(composer.fixture.uploadStarted).toBe(2);
    await publishScreen(composer);
    const publish = screen(composer, "publish");
    await fill(publish.locator('[data-editor-input="title"]'), "后台发布标题");
    await fill(publish.locator('[data-editor-input="body"]'), "冻结的正文");
    await press(publish.locator('[data-editor-input="body"]'), "Tab");
    await expect(publish.locator("[data-editor-submit]")).not.toHaveAttribute(
      "aria-disabled",
      "true",
    );
    await click(publish.locator("[data-editor-submit]"));
    await expect(composer.editor).toHaveCount(0);
    expect(composer.fixture.submitted()).toHaveLength(0);
    await expect(
      composer.page.locator("[data-create-work-action]"),
    ).toHaveAttribute("aria-label", /查看后台发布进度/u);
    await click(
      composer.page
        .getByRole("navigation", { name: "主要内容" })
        .getByRole("button", { name: "用户", exact: true }),
    );
    const profile = composer.page.locator(
      `[data-author-profile="${authorId}"]`,
    );
    await present(profile);
    const browsingUrl = composer.page.url();
    composer.fixture.releaseUploads();
    await expect.poll(composer.fixture.uploaded).toBe(2);
    expect(composer.fixture.submitted()).toHaveLength(0);
    await expect(profile).toBeVisible();
    if (progressOpen) {
      await click(composer.page.locator("[data-create-work-action]"));
      await expect(
        composer.editor.locator("[data-editor-background-publication]"),
      ).toBeVisible();
    }
    composer.fixture.releaseReady();
    await expect
      .poll(() => composer.fixture.submitted().length, { timeout: 15_000 })
      .toBe(1);
    await expect(composer.page.locator(".phase4-feedback")).toContainText(
      "作品已发布",
    );
    await expect(composer.editor).toHaveCount(0);
    await expect(profile).toBeVisible();
    expect(composer.page.url()).toBe(browsingUrl);
    const command = composer.fixture.submitted()[0]!;
    expect(command.content).toMatchObject({
      title: "后台发布标题",
      body: "冻结的正文",
      visibility: "public",
    });
    expect(command.content.items.map((i) => i.key)).toEqual(frozenKeys);
    expect(command.content.items.every((i) => i.itemId !== null)).toBe(true);
    expect(composer.fixture.submitted()).toHaveLength(1);
  });

test("phone dock + opens the complete start screen directly", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  const start = screen(composer, "select");
  for (const name of ["选择照片", "拍照", "专题", "先写标题和正文", "草稿箱"])
    await expect(
      start.getByRole("button", { name, exact: true }),
    ).toBeVisible();
  await expect(start.getByRole("switch", { name: "原图画质" })).toHaveAttribute(
    "aria-checked",
    "false",
  );
  await expect(start.locator('input[aria-label="拍照"]')).toHaveAttribute(
    "capture",
    "environment",
  );
  await expect(
    start.locator('[data-start-option="topic"] [data-icon="academic-cap"]'),
  ).toBeVisible();
  await chooseFiles(
    composer.page,
    start.getByRole("button", { name: "拍照", exact: true }),
    [await photo("camera.jpg", 900, 1200, "#8b2d2d")],
  );
  await present(screen(composer, "edit"));
  await expect(composer.strip.locator("[data-edit-index]")).toHaveCount(1);
});

test("album selection goes straight to 编辑 with a red rightmost 首图 and no old grid or rail", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  await pickPhotos(composer);
  await expect(composer.strip.locator("[data-edit-strip-track]")).toHaveCSS(
    "flex-direction",
    "row-reverse",
  );
  const first = await center(thumb(composer, 0));
  const second = await center(thumb(composer, 1));
  expect(first.x).toBeGreaterThan(second.x);
  await expect(thumb(composer, 0)).toHaveAttribute("aria-current", "true");
  const mark = composer.strip.locator(
    '[data-edit-index="0"] [data-edit-mark="first"]',
  );
  await expect(mark).toHaveText("首图");
  const colors = await (
    await present(mark)
  ).evaluate((node) => {
    const styles = getComputedStyle(node);
    const sample = document.createElement("span");
    sample.style.backgroundColor = styles.getPropertyValue(
      "--yoyi-color-seal-red-hover",
    );
    return {
      background: styles.backgroundColor,
      seal: sample.style.backgroundColor,
    };
  });
  expect(colors.seal).not.toBe("");
  expect(colors.background).toBe(colors.seal);
  await expect(
    composer.editor.locator(
      "[data-order-rail], [data-photo-grid], [data-media-edit-dialog], input[type=range]",
    ),
  ).toHaveCount(0);
  // 原始比例 · 自由 · 4:5 · 3:4 · 1:1 · 4:3 (#341).
  await expect(
    composer.editor
      .getByRole("radiogroup", { name: "裁剪比例" })
      .getByRole("radio"),
  ).toHaveCount(6);
  await expect
    .poll(composer.fixture.registered, { timeout: ACTION_TIMEOUT })
    .toBeGreaterThan(0);
});

test("current-photo sheet changes the first photo and removal can be undone", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  await pickPhotos(composer);
  const secondKey = await thumb(composer, 1).getAttribute("data-edit-thumb");
  await click(thumb(composer, 1));
  await expect(thumb(composer, 1)).toHaveAttribute("aria-current", "true");
  await expect(sheet(composer, "photo-menu")).toHaveCount(0);
  await click(thumb(composer, 1));
  const menu = sheet(composer, "photo-menu");
  await present(menu);
  for (const name of ["设为首图", "前移", "后移", "移除", "取消"])
    await expect(menu.getByRole("button", { name, exact: true })).toBeVisible();
  await expect(
    menu.getByRole("button", { name: "后移", exact: true }),
  ).toBeDisabled();
  await click(menu.getByRole("button", { name: "设为首图", exact: true }));
  await expect(thumb(composer, 0)).toHaveAttribute(
    "data-edit-thumb",
    secondKey!,
  );
  await click(thumb(composer, 0));
  await expect(
    menu.getByRole("button", { name: "设为首图", exact: true }),
  ).toBeDisabled();
  await expect(
    menu.getByRole("button", { name: "前移", exact: true }),
  ).toBeDisabled();
  await expect(
    menu.getByRole("button", { name: "封面构图", exact: true }),
  ).toBeVisible();
  await click(menu.getByRole("button", { name: "移除", exact: true }));
  await expect(composer.strip.locator("[data-edit-index]")).toHaveCount(1);
  await click(
    composer.editor.getByRole("button", { name: "撤销", exact: true }),
  );
  await expect(composer.strip.locator("[data-edit-index]")).toHaveCount(2);
  await expect(thumb(composer, 0)).toHaveAttribute(
    "data-edit-thumb",
    secondKey!,
  );
});

test("long-press drag reorders the RTL strip and renumbers 首图", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessTrustedTouch(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  await pickPhotos(composer);
  const secondKey = await thumb(composer, 1).getAttribute("data-edit-thumb");
  const first = await center(thumb(composer, 0));
  const second = await center(thumb(composer, 1));
  await trustedDrag(composer, thumb(composer, 1), first.x - second.x, true);
  await expect(thumb(composer, 0)).toHaveAttribute(
    "data-edit-thumb",
    secondKey!,
  );
  await expect(
    composer.strip.locator('[data-edit-index="0"] [data-edit-mark="first"]'),
  ).toHaveText("首图");
  await expect(composer.strip).not.toHaveAttribute("data-sorting");
  await publishScreen(composer);
  await expect(
    composer.editor.locator('[data-publish-card="0"]'),
  ).toHaveAttribute("data-fit", "contain");
});

test("inline crop offers 自由 and 4:5, the 「动态流」 tool and apply-all while framing and cover composition stay separate", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  await pickPhotos(composer);
  const ratios = composer.editor.getByRole("radiogroup", {
    name: "裁剪比例",
    exact: true,
  });
  await expect(ratios.getByRole("radio")).toHaveText([
    "原始比例",
    "自由",
    "4:5",
    "3:4",
    "1:1",
    "4:3",
  ]);
  await expect(ratio(composer, "原始比例")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  const handles = composer.editor.locator("[data-crop-handle]");
  await expect(handles).toHaveCount(4);
  // 「动态流」 starts off: no window over the photo.
  const tool = feedTool(composer);
  await expect(tool).toHaveAttribute("aria-pressed", "false");
  const window = composer.editor.locator("[data-feed-window]");
  await expect(window).toHaveCount(0);
  const applyAll = composer.editor.getByRole("button", {
    name: "应用到全部",
    exact: true,
  });

  // Photo 2 at 3:4 is taller than the stage photo 1 gives the feed. Cropped,
  // the feed cuts it at its centre (局部) until its author picks 整张.
  await click(thumb(composer, 1));
  await expect(thumb(composer, 1)).toHaveAttribute("aria-current", "true");
  await click(ratio(composer, "3:4"));
  await click(tool);
  await expect(tool).toHaveAttribute("aria-pressed", "true");
  // The crop rests meanwhile: its ratios and corners are away.
  await expect(ratios).toHaveCount(0);
  await expect(handles).toHaveCount(0);
  await expect(window).toHaveAttribute("data-feed-fit", "cover");
  await expect(window.locator("[data-edge]")).toHaveCount(2);
  await expect(feedFit(composer, "局部")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  await expect(feedRegion(composer)).toHaveAttribute("aria-valuenow", "50");
  await click(feedFit(composer, "整张"));
  await expect(feedFit(composer, "整张")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  await expect(window).toHaveAttribute("data-feed-fit", "contain");
  await expect(window).toHaveAttribute("data-feed-whole", "");
  await expect(window.locator("[data-edge]")).toHaveCount(0);

  // The tool stays on for photo 1, uncropped (原始比例), which the feed
  // shows whole (#341 r3) until its author picks 局部.
  await click(thumb(composer, 0));
  await expect(thumb(composer, 0)).toHaveAttribute("aria-current", "true");
  await expect(window).toHaveAttribute("data-feed-fit", "contain");
  await expect(window).toHaveAttribute("data-feed-whole", "");
  await expect(window.locator("[data-edge]")).toHaveCount(0);
  await expect(feedFit(composer, "整张")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  await expect(feedRegion(composer)).toHaveCount(0);
  await expect(applyAll).toHaveAttribute("aria-disabled", "true");

  // Off again, the ratios are back; at 4:5 the feed fills its stage with
  // the photo and there is nothing to choose.
  await click(tool);
  await expect(tool).toHaveAttribute("aria-pressed", "false");
  await expect(window).toHaveCount(0);
  await click(ratio(composer, "4:5"));
  await click(tool);
  await expect(window).toHaveAttribute("data-feed-fit", "fill");
  await expect(
    composer.editor.locator('[data-edit-feed-note="shown"]'),
  ).toHaveText("动态流中满幅显示，无需选择");
  await expect(
    composer.editor.getByRole("radiogroup", { name: "动态流显示" }),
  ).toHaveCount(0);
  await click(tool);
  await click(applyAll);
  await click(thumb(composer, 1));
  await expect(ratio(composer, "4:5")).toHaveAttribute("aria-checked", "true");
  // 应用到全部 gave photo 2 the crop, never the framing: taller again, it is
  // still shown whole, as its author chose (cropped, it would be 局部).
  await click(ratio(composer, "3:4"));
  await click(tool);
  await expect(feedFit(composer, "整张")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  await click(tool);

  await click(thumb(composer, 0));
  await click(thumb(composer, 0));
  await click(
    sheet(composer, "photo-menu").getByRole("button", {
      name: "封面构图",
      exact: true,
    }),
  );
  const cover = composer.editor.getByRole("dialog", {
    name: "封面构图",
    exact: true,
  });
  await present(cover);
  await expect(cover.locator("[data-cover-stage]")).toBeVisible();
  await expect(cover.locator("input[type=range]")).toHaveCount(0);
  // 封面构图 keeps its whole stage: no corner handles there (#341).
  await expect(cover.locator("[data-crop-handle]")).toHaveCount(0);
  await click(cover.getByRole("button", { name: "完成", exact: true }));
  await expect(cover).toHaveCount(0);
  await present(screen(composer, "edit"));
});

test("「动态流」 framing is kept per photo across 发布 and 编辑, and is submitted with its photo", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo, {
    successfulPhotos: true,
  });
  await pickPhotos(composer);
  await expect.poll(composer.fixture.uploadStarted).toBe(2);
  const first = publishCard(composer, 0);
  const back = screen(composer, "publish").getByRole("button", {
    name: "返回编辑照片",
    exact: true,
  });
  // Unframed and uncropped (原始比例), the taller photo 1 is shown whole
  // (#341 r3), its blank sides on the feed stage's page colour.
  await publishScreen(composer);
  await expect(first).toHaveAttribute("data-fit", "contain");
  await expect(first).toHaveAttribute("data-feed-framing", "whole");
  await expect(first).not.toHaveAttribute("style", /--feed-slide-y/u);
  await expect(first.locator("img")).toHaveCSS("object-fit", "contain");
  const colours = await backgroundAndToken(
    first,
    "--yoyi-color-background-page",
  );
  expect(colours.token).not.toBe("");
  expect(colours.background).toBe(colours.token);
  await expect(publishCard(composer, 1)).toHaveAttribute("data-fit", "contain");
  await expect(publishCard(composer, 1)).not.toHaveAttribute(
    "data-feed-framing",
  );
  await click(back);
  await present(screen(composer, "edit"));
  await expect(thumb(composer, 0)).toHaveAttribute("aria-current", "true");

  // 编辑 agrees: 整张 until 局部 is picked, which starts at the centre.
  await click(feedTool(composer));
  const window = composer.editor.locator("[data-feed-window]");
  await expect(feedFit(composer, "整张")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  await expect(window).toHaveAttribute("data-feed-whole", "");
  await expect(feedRegion(composer)).toHaveCount(0);
  await click(feedFit(composer, "局部"));
  await expect(feedRegion(composer)).toHaveAttribute("aria-valuenow", "50");
  await expect(window.locator("[data-edge]")).toHaveCount(2);
  // 局部 at the top (End): only what lies below is cut.
  await press(feedRegion(composer), "End");
  await expect(feedRegion(composer)).toHaveAttribute("aria-valuenow", "100");
  await expect(window.locator('[data-edge="top"]')).toHaveCount(0);
  await expect(window.locator('[data-edge="bottom"]')).toHaveCount(1);
  await publishScreen(composer);
  await expect(first).toHaveAttribute("data-fit", "cover");
  await expect(first).toHaveAttribute("data-feed-framing", "region");
  await expect(first).toHaveAttribute("style", /--feed-slide-y:\s*0%/u);
  await expect(first.locator("img")).toHaveCSS("object-position", "50% 0%");
  await expect(publishCard(composer, 1)).not.toHaveAttribute(
    "data-feed-framing",
  );

  // 编辑 opens with the tool off; on, photo 1 is where it was left.
  await click(back);
  await present(screen(composer, "edit"));
  await expect(feedTool(composer)).toHaveAttribute("aria-pressed", "false");
  await click(feedTool(composer));
  await expect(feedRegion(composer)).toHaveAttribute("aria-valuenow", "100");
  await expect(feedFit(composer, "局部")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  await click(feedFit(composer, "整张"));
  await expect(window).toHaveAttribute("data-feed-whole", "");
  await expect(window.locator("[data-edge]")).toHaveCount(0);
  await expect(feedRegion(composer)).toHaveCount(0);
  // The back sheet's 继续编辑 finds 编辑 as it was.
  await click(
    screen(composer, "edit").getByRole("button", { name: "返回", exact: true }),
  );
  const sheetBack = sheet(composer, "edit-back");
  await click(sheetBack.getByRole("button", { name: "继续编辑", exact: true }));
  await expect(sheetBack).toHaveCount(0);
  await expect(feedFit(composer, "整张")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  // 整张 → 局部 returns to the region photo 1 had: the top.
  await click(feedFit(composer, "局部"));
  await expect(feedRegion(composer)).toHaveAttribute("aria-valuenow", "100");
  await publishScreen(composer);
  await expect(first).toHaveAttribute("data-feed-framing", "region");
  await expect(first).toHaveAttribute("style", /--feed-slide-y:\s*0%/u);

  const publish = screen(composer, "publish");
  // #305: a work needs a title as well as its photos.
  await fill(publish.locator('[data-editor-input="title"]'), "合成动态流构图");
  await fill(publish.locator('[data-editor-input="body"]'), "第一张显示上部");
  await press(publish.locator('[data-editor-input="body"]'), "Tab");
  await expect(publish.locator("[data-editor-submit]")).not.toHaveAttribute(
    "aria-disabled",
    "true",
  );
  await click(publish.locator("[data-editor-submit]"));
  await expect(composer.editor).toHaveCount(0);
  composer.fixture.releaseUploads();
  await expect.poll(composer.fixture.uploaded).toBe(2);
  composer.fixture.releaseReady();
  await expect
    .poll(() => composer.fixture.submitted().length, { timeout: 15_000 })
    .toBe(1);
  // The framing travels in the photo's edit and never touches its pixels;
  // a photo's default (an uncropped one whole) is never sent.
  const [framed, plain] = composer.fixture.submitted()[0]!.content.items;
  expect(framed!.edit).toEqual({
    rotation: 0,
    crop: null,
    feed: { fit: "cover", y: 0 },
  });
  expect(plain!.edit).not.toHaveProperty("feed");
});

test("存草稿并退出 keeps a photo's framing in the draft, and reopening the draft brings it back", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo, {
    successfulPhotos: true,
    listedDrafts: true,
  });
  composer.fixture.releaseUploads();
  await pickPhotos(composer);
  await expect.poll(composer.fixture.uploaded).toBe(2);
  composer.fixture.releaseReady();
  await expect(composer.editor.locator("[data-edit-status]")).toHaveText("", {
    timeout: ACTION_TIMEOUT,
  });
  // Photo 1 (3:4, now its derivative) is taller than the feed's 4:5 stage.
  // Uncropped, it is shown whole (#341 r3); 局部 at the centre is a choice.
  await expect(
    composer.editor.locator("[data-edit-stage] img").first(),
  ).toHaveAttribute("src", /\/display\/base$/u);
  await click(feedTool(composer));
  await expect(feedTool(composer)).toHaveAttribute("aria-pressed", "true");
  await expect(feedFit(composer, "整张")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  await click(feedFit(composer, "局部"));
  await expect(feedRegion(composer)).toHaveAttribute("aria-valuenow", "50");
  const saved = composer.fixture.saved();
  await click(
    screen(composer, "edit").getByRole("button", { name: "返回", exact: true }),
  );
  await click(
    sheet(composer, "edit-back").getByRole("button", {
      name: "存草稿并退出",
      exact: true,
    }),
  );
  await expect(composer.editor).toHaveCount(0);
  expect(composer.fixture.saved()).toBeGreaterThan(saved);
  // Stored as chosen: the centred cover is not photo 1's default.
  const content = composer.fixture.draft();
  expect(content?.items[0]?.edit.feed).toEqual({ fit: "cover", y: 0.5 });
  expect(content?.items[1]?.edit).not.toHaveProperty("feed");

  // 草稿箱 on a new work's start screen reopens the draft at 发布.
  await click(
    composer.page.getByRole("button", { name: "发布内容", exact: true }),
  );
  await click(
    screen(composer, "select").getByRole("button", {
      name: "草稿箱",
      exact: true,
    }),
  );
  const picker = composer.page.locator("[data-drafts-picker]");
  const entry = picker
    .locator(`[data-draft-id="${DRAFT_ID}"]`)
    .getByRole("button", { name: "未命名作品", exact: true });
  // The picker opens a draft once it has confirmed the account.
  await present(entry);
  await expect(entry).not.toHaveAttribute("aria-disabled", "true");
  await click(entry);
  await expect(picker).toHaveCount(0);
  const publish = screen(composer, "publish");
  await present(publish);
  // Read back as the feed reads it: a centred cover, no longer whole.
  await expect(publishCard(composer, 0)).toHaveAttribute("data-fit", "cover");
  await expect(publishCard(composer, 0)).not.toHaveAttribute(
    "data-feed-framing",
  );
  await expect(publishCard(composer, 1)).not.toHaveAttribute(
    "data-feed-framing",
  );
  await click(
    publish.getByRole("button", { name: "返回编辑照片", exact: true }),
  );
  await present(screen(composer, "edit"));
  await expect(thumb(composer, 0)).toHaveAttribute("aria-current", "true");
  await click(feedTool(composer));
  await expect(feedTool(composer)).toHaveAttribute("aria-pressed", "true");
  await expect(feedFit(composer, "局部")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  await expect(feedRegion(composer)).toHaveAttribute("aria-valuenow", "50");
});

test("「动态流」 keeps a dragged region once the finger lifts, and a cancelled drag leaves it", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessTrustedTouch(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  await pickPhotos(composer);
  const stage = composer.editor.locator("[data-edit-stage]");
  await click(feedTool(composer));
  // Uncropped, photo 1 starts whole (#341 r3); 局部 starts at the centre.
  await click(feedFit(composer, "局部"));
  const region = feedRegion(composer);
  await expect(region).toHaveAttribute("aria-valuenow", "50");
  await expect(region).toHaveAccessibleDescription(/居中/u);
  // The window follows the finger down to the bottom; what is kept (said
  // in the slider's description) changes only once it lifts.
  await trustedTouch(composer, region, {
    dy: 160,
    held: async () => {
      await expect(region).toHaveAttribute("aria-valuenow", "0");
      await expect(stage).toHaveAttribute("data-feed-drag", "");
      // The photo under it never takes the finger (no 0.94 peek).
      await expect(stage).not.toHaveAttribute("data-gesture");
      await expect(region).toHaveAccessibleDescription(/居中/u);
    },
  });
  await expect(stage).not.toHaveAttribute("data-feed-drag");
  await expect(region).toHaveAttribute("aria-valuenow", "0");
  await expect(region).toHaveAccessibleDescription(/下方裁去 0%/u);
  // Taken away mid-drag, the window goes back to the kept region.
  await trustedTouch(composer, region, {
    dy: -160,
    cancelled: true,
    held: async () => {
      await expect(region).toHaveAttribute("aria-valuenow", "100");
    },
  });
  await expect(stage).not.toHaveAttribute("data-feed-drag");
  await expect(region).toHaveAttribute("aria-valuenow", "0");
  await expect(region).toHaveAccessibleDescription(/下方裁去 0%/u);
  await publishScreen(composer);
  const first = publishCard(composer, 0);
  await expect(first).toHaveAttribute("data-feed-framing", "region");
  await expect(first).toHaveAttribute("style", /--feed-slide-y:\s*100%/u);
  await expect(first.locator("img")).toHaveCSS("object-position", "50% 100%");
});

test("a corner drag crops freely at 原始比例 and keeps a chosen ratio, and 「动态流」 rests the photo", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessTrustedTouch(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  await pickPhotos(composer);
  const stage = composer.editor.locator("[data-edit-stage]");
  const corner = (name: string) =>
    composer.editor.getByRole("button", { name, exact: true });
  await expect(ratio(composer, "原始比例")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  // Taken away mid-drag, the window goes back and nothing is kept.
  await trustedTouch(composer, corner("调整裁剪右下角"), {
    dx: -60,
    dy: -90,
    cancelled: true,
    held: async () => {
      await expect(stage).toHaveAttribute("data-resizing", "");
      // A corner never steps the photo back (no 0.94 peek).
      await expect(stage).not.toHaveAttribute("data-gesture");
    },
  });
  await expect(stage).not.toHaveAttribute("data-resizing");
  await expect(ratio(composer, "原始比例")).toHaveAttribute(
    "aria-checked",
    "true",
  );
  // Let go, the window is the crop, any shape (自由), zoomed to fill the field.
  let reframed = await watchReframe(composer);
  await trustedTouch(composer, corner("调整裁剪右下角"), { dx: -60, dy: -90 });
  await expect(ratio(composer, "自由")).toHaveAttribute("aria-checked", "true");
  await reframed();
  await expect(stage).not.toHaveAttribute("data-resizing");
  // A chosen ratio holds while a corner moves.
  await click(ratio(composer, "4:5"));
  reframed = await watchReframe(composer);
  await trustedTouch(composer, corner("调整裁剪左上角"), { dx: 50, dy: 50 });
  await reframed();
  await expect(ratio(composer, "4:5")).toHaveAttribute("aria-checked", "true");

  // While 「动态流」 has the stage, the frozen cropper ignores a mouse drag on
  // the photo, so nothing moves; with the tool off the same drag pans it.
  const picture = composer.editor.locator("[data-media-crop] img").first();
  const placement = () =>
    picture.evaluate(
      (node) => (node as HTMLElement).style.transform,
      undefined,
      {
        timeout: ACTION_TIMEOUT,
      },
    );
  await click(feedTool(composer));
  await expect(
    composer.editor.getByLabel("裁剪已暂停，关闭动态流后可调整", {
      exact: true,
    }),
  ).toHaveCount(1);
  const frame = await center(composer.editor.locator("[data-edit-frame]"));
  const before = await placement();
  await mouseDrag(composer.page, frame, 30, 30);
  // Two frames: anything the drag moved has been drawn.
  await composer.page.evaluate(
    () =>
      new Promise<void>((resolve) =>
        requestAnimationFrame(() => requestAnimationFrame(() => resolve())),
      ),
  );
  expect(await placement()).toBe(before);
  await expect(ratio(composer, "4:5")).toHaveCount(0);
  await click(feedTool(composer));
  await expect(ratio(composer, "4:5")).toHaveAttribute("aria-checked", "true");
  await mouseDrag(composer.page, frame, 30, 30);
  await expect.poll(placement).not.toBe(before);
});

test("the six-segment ratio row keeps every segment whole from 320 to 390 px", async ({
  browser,
  page,
}, testInfo) => {
  test.skip(
    testInfo.project.name !== "desktop-chromium",
    "Narrow phone widths are set on Chromium's emulated phone.",
  );
  const composer = await openComposer(browser, page, testInfo);
  await pickPhotos(composer);
  const ratios = composer.editor.getByRole("radiogroup", {
    name: "裁剪比例",
    exact: true,
  });
  const height = composer.page.viewportSize()?.height;
  if (height === undefined) throw new Error("Missing phone viewport");
  for (const width of [320, 360, 375, 390]) {
    await composer.page.setViewportSize({ width, height });
    await present(ratios);
    await expect(ratios.getByRole("radio")).toHaveCount(6);
    // No segment's word or glyph is cut, and the row stays on the screen.
    await expect
      .poll(() =>
        ratios.evaluate(
          (group) => {
            // Each segment's ::before extends its target to the track's 44px,
            // so only the width overflows, and the word and glyph boxes are
            // compared with the segment's own box.
            const inside = (inner: DOMRect, outer: DOMRect) =>
              inner.left >= outer.left - 0.5 &&
              inner.right <= outer.right + 0.5 &&
              inner.top >= outer.top - 0.5 &&
              inner.bottom <= outer.bottom + 0.5;
            const whole = (node: Element) => {
              const box = node.getBoundingClientRect();
              return (
                node.scrollWidth <= node.clientWidth + 1 &&
                [...node.children].every((child) =>
                  inside(child.getBoundingClientRect(), box),
                )
              );
            };
            const row = group.getBoundingClientRect();
            return (
              group.scrollWidth <= group.clientWidth + 1 &&
              row.left >= -0.5 &&
              row.right <= document.documentElement.clientWidth + 0.5 &&
              [...group.querySelectorAll("[role=radio]")].every(whole)
            );
          },
          undefined,
          { timeout: ACTION_TIMEOUT },
        ),
      )
      .toBe(true);
  }
});

test("发布 previews the feed right to left and card taps return to the corresponding photo", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  await pickPhotos(composer);
  await publishScreen(composer);
  const strip = composer.editor.locator("[data-publish-strip]");
  await expect(strip).toHaveCSS("direction", "rtl");
  await expect(strip).toHaveAttribute("data-count", "2");
  // The uncropped, taller photo 1 is shown whole (#341 r3).
  await expect(
    composer.editor.locator('[data-publish-card="0"]'),
  ).toHaveAttribute("data-fit", "contain");
  await expect(
    composer.editor.locator('[data-publish-card="0"]'),
  ).toHaveAttribute("data-feed-framing", "whole");
  await expect(
    composer.editor.locator('[data-publish-card="1"]'),
  ).toHaveAttribute("data-fit", "contain");
  await expect(
    composer.editor.locator('[data-publish-card="0"] img'),
  ).toHaveAttribute("src", /^blob:/u);
  await expect(
    composer.editor.locator("[data-feed-preview-caption]"),
  ).toHaveText(/^第 1 张在最右/u);
  await expect(composer.editor.locator("[data-publish-reason]")).toBeVisible();
  // #305: a work needs a title as well as its photos.
  await fill(
    composer.editor.locator('[data-editor-input="title"]'),
    "合成预览",
  );
  await expect(
    composer.editor.locator("[data-editor-submit]"),
  ).not.toHaveAttribute("aria-disabled", "true");
  await expect(composer.editor.locator("[data-publish-reason]")).toContainText(
    "完成后自动发布，可继续浏览",
  );
  await press(composer.editor.locator('[data-publish-card="0"]'), "ArrowLeft");
  await expect(
    composer.editor.locator('[data-publish-card="1"]'),
  ).toBeFocused();
  await press(composer.editor.locator('[data-publish-card="1"]'), "Enter");
  await present(screen(composer, "edit"));
  await expect(thumb(composer, 1)).toHaveAttribute("aria-current", "true");
});

test("trusted swipe and reduced-motion keyboard navigation preserve the publish strip", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessTrustedTouch(testInfo);
  const composer = await openComposer(browser, page, testInfo, {
    reducedMotion: "reduce",
  });
  await pickPhotos(composer);
  await publishScreen(composer);
  const strip = composer.editor.locator("[data-publish-strip]");
  const first = composer.editor.locator('[data-publish-card="0"]');
  await present(strip);
  expect(
    await strip.evaluate(
      () => window.matchMedia("(prefers-reduced-motion: reduce)").matches,
    ),
  ).toBe(true);
  await press(first, "ArrowLeft");
  await expect(
    composer.editor.locator('[data-publish-card="1"]'),
  ).toBeFocused();
  const offset = await strip.evaluate((node) => node.scrollLeft);
  expect(offset).toBeLessThan(0);
  await press(composer.editor.locator('[data-publish-card="1"]'), "Home");
  await expect
    .poll(() => strip.evaluate((node) => node.scrollLeft), {
      timeout: ACTION_TIMEOUT,
    })
    .toBe(0);
  const from = await center(first);
  await trustedDrag(composer, first, from.box.width * 0.6);
  await expect
    .poll(() => strip.evaluate((node) => node.scrollLeft), {
      timeout: ACTION_TIMEOUT,
    })
    .toBeLessThan(0);
  await expect(screen(composer, "publish")).toBeVisible();
});

test("编辑 + exposes quality, album and camera, then appends the new photo directly", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  await pickPhotos(composer);
  await click(
    composer.editor.getByRole("button", { name: "添加照片", exact: true }),
  );
  const add = sheet(composer, "add");
  await present(add);
  await expect(add.getByRole("switch", { name: "原图画质" })).toHaveAttribute(
    "aria-checked",
    "false",
  );
  await expect(
    add.getByRole("button", { name: "拍照", exact: true }),
  ).toBeVisible();
  await click(add.getByRole("switch", { name: "原图画质" }));
  await expect(add.getByRole("switch", { name: "原图画质" })).toHaveAttribute(
    "aria-checked",
    "true",
  );
  await chooseFiles(
    composer.page,
    add.getByRole("button", { name: "选择照片", exact: true }),
    [await photo("blue.jpg", 900, 900, "#315c8d")],
    { multiple: true },
  );
  await expect(add).toHaveCount(0);
  await expect(composer.strip.locator("[data-edit-index]")).toHaveCount(3);
  await present(screen(composer, "edit"));
});

test("Back follows 发布 → 编辑 → back sheet and an upload wait can be cancelled", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  await pickPhotos(composer);
  await publishScreen(composer);
  await click(
    screen(composer, "publish").getByRole("button", {
      name: "返回编辑照片",
      exact: true,
    }),
  );
  await click(
    screen(composer, "edit").getByRole("button", { name: "返回", exact: true }),
  );
  const back = sheet(composer, "edit-back");
  await present(back);
  for (const name of ["重新选择照片", "存草稿并退出", "继续编辑"])
    await expect(back.getByRole("button", { name, exact: true })).toBeVisible();
  const saved = composer.fixture.saved();
  await click(back.getByRole("button", { name: "存草稿并退出", exact: true }));
  await expect(back.locator("[data-back-action=leave]")).toContainText(
    "等待上传完成…",
  );
  await expect(back.locator("[data-wait-progress]")).toContainText(
    /已上传 0 \/ 2 项/u,
  );
  await click(back.getByRole("button", { name: "继续编辑", exact: true }));
  await expect(back).toHaveCount(0);
  await present(screen(composer, "edit"));
  expect(composer.fixture.saved()).toBe(saved);
  await click(
    screen(composer, "edit").getByRole("button", { name: "返回", exact: true }),
  );
  await click(back.getByRole("button", { name: "重新选择照片", exact: true }));
  const start = screen(composer, "select");
  await present(start);
  await expect(
    start.getByRole("button", { name: "撤销", exact: true }),
  ).toBeVisible();
  await chooseFiles(
    composer.page,
    start.getByRole("button", { name: "选择照片", exact: true }),
    [await photo("replacement.jpg", 800, 800, "#315c8d")],
  );
  await expect(composer.strip.locator("[data-edit-index]")).toHaveCount(1);
  await expect(back).toHaveCount(0);
});

test("先写标题和正文 keeps reference edits, visibility, preview and explicit save, and 发布 waits for a photo", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo, {
    successfulPhotos: true,
  });
  composer.fixture.releaseUploads();
  await click(
    screen(composer, "select").getByRole("button", {
      name: "先写标题和正文",
      exact: true,
    }),
  );
  const publish = screen(composer, "publish");
  await present(publish);
  await expect(publish.locator("[data-editor-submit]")).toHaveAttribute(
    "aria-disabled",
    "true",
  );
  await expect(publish.locator("[data-publish-reason]")).toHaveText(
    "请填写标题并至少添加一张图片",
  );
  await fill(publish.locator('[data-editor-input="title"]'), "合成文字作品");
  await fill(publish.locator('[data-editor-input="body"]'), "第一行\n第二行");
  // Leave text entry through keyboard navigation before the pointer click:
  // blurring the growing textarea changes the layout of its tools row.
  await press(publish.locator('[data-editor-input="body"]'), "Tab");
  await expect(publish.locator('[data-editor-input="body"]')).not.toBeFocused();
  await click(publish.getByRole("radio", { name: "临摹或练习", exact: true }));
  await expect(
    publish.getByRole("radio", { name: "临摹或练习", exact: true }),
  ).toHaveAttribute("aria-checked", "true");
  await click(publish.locator("[data-publish-references]"));
  const references = sheet(composer, "references");
  await fill(
    references.locator('[data-editor-input="referenceTitle"]'),
    "合成参考",
  );
  await fill(
    references.locator('[data-editor-input="originalAuthor"]'),
    "合成作者",
  );
  await fill(
    references.locator('[data-editor-input="sourceNote"]'),
    "本地合成回归资料",
  );
  await press(references.locator('[data-editor-input="sourceNote"]'), "Escape");
  await expect(references).toHaveCount(0);
  await click(publish.locator("[data-publish-references]"));
  await expect(
    references.locator('[data-editor-input="referenceTitle"]'),
  ).toHaveValue("合成参考");
  await click(references.getByRole("button", { name: "完成", exact: true }));
  await click(publish.getByRole("radio", { name: "仅自己可见", exact: true }));
  await expect(
    publish.getByRole("radio", { name: "仅自己可见", exact: true }),
  ).toHaveAttribute("aria-checked", "true");
  await click(publish.getByRole("button", { name: "预览", exact: true }));
  const preview = composer.page.locator('[data-editor-preview="phone"]');
  await present(preview);
  await expect(
    preview.getByText("合成文字作品", { exact: true }),
  ).toBeVisible();
  await click(preview.getByRole("button", { name: "返回", exact: true }));
  await expect(preview).toHaveCount(0);
  await expect(
    publish.getByRole("button", { name: "预览", exact: true }),
  ).toBeFocused();
  await click(publish.getByRole("button", { name: "保存草稿", exact: true }));
  await expect
    .poll(composer.fixture.saved, { timeout: ACTION_TIMEOUT })
    .toBeGreaterThan(0);
  await expect(
    publish.getByRole("button", { name: "更多操作", exact: true }),
  ).toBeVisible();
  // #305: the written work still needs a photo before 发布 can go.
  await expect(publish.locator("[data-editor-submit]")).toHaveAttribute(
    "aria-disabled",
    "true",
  );
  await expect(publish.locator("[data-publish-reason]")).toHaveText(
    "请至少添加一张图片",
  );
  expect(composer.fixture.submitted()).toHaveLength(0);
  await click(
    publish.locator("[data-publish-add]").getByRole("button", {
      name: "添加照片",
      exact: true,
    }),
  );
  await chooseFiles(
    composer.page,
    screen(composer, "select").getByRole("button", {
      name: "选择照片",
      exact: true,
    }),
    [(await photos())[0]!],
  );
  await present(screen(composer, "edit"));
  await expect(composer.strip.locator("[data-edit-index]")).toHaveCount(1);
  await expect.poll(composer.fixture.uploaded).toBe(1);
  composer.fixture.releaseReady();
  await expect(composer.editor.locator("[data-edit-status]")).toHaveText("", {
    timeout: ACTION_TIMEOUT,
  });
  await publishScreen(composer);
  await expect(publish.locator('[data-editor-input="title"]')).toHaveValue(
    "合成文字作品",
  );
  await expect(publish.locator("[data-editor-submit]")).not.toHaveAttribute(
    "aria-disabled",
    "true",
  );
  await click(publish.locator("[data-editor-submit]"));
  await expect
    .poll(() => composer.fixture.submitted().length, {
      timeout: ACTION_TIMEOUT,
    })
    .toBe(1);
  const command = composer.fixture.submitted()[0]!;
  expect(command.content).toMatchObject({
    title: "合成文字作品",
    body: "第一行\n第二行",
    visibility: "self",
    authorship: {
      kind: "copy_practice",
      referenceTitle: "合成参考",
      originalAuthor: "合成作者",
      sourceNote: "本地合成回归资料",
    },
  });
  expect(command.content.items).toHaveLength(1);
  expect(command.content.items[0]!.itemId).not.toBeNull();
  await expect(composer.editor).toHaveCount(0);
});

test("专题 creates an article draft in place and Back returns to the predecessor", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  await click(
    screen(composer, "select").getByRole("button", {
      name: "专题",
      exact: true,
    }),
  );
  await expect
    .poll(() => composer.fixture.articles().length, { timeout: ACTION_TIMEOUT })
    .toBe(1);
  await expect(composer.page.locator("[data-article-authoring]")).toBeVisible();
  await expect(composer.editor).toHaveCount(0);
  await expect(
    composer.page.getByRole("textbox", { name: "专题标题", exact: true }),
  ).toHaveValue("");
  expect(composer.fixture.articles()[0]).toMatchObject({
    title: "",
    coverRefId: null,
  });
  await click(
    composer.page.getByRole("button", { name: "返回草稿箱", exact: true }),
  );
  await expect(
    composer.page.locator("[data-article-authoring-host]"),
  ).toHaveCount(0);
  await expect(
    composer.page.getByRole("navigation", { name: "主要内容", exact: true }),
  ).toBeVisible();
});

test("start-screen 草稿箱 leaves the empty work and opens drafts", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo);
  await click(
    screen(composer, "select").getByRole("button", {
      name: "草稿箱",
      exact: true,
    }),
  );
  await expect(composer.editor).toHaveCount(0);
  await expect(composer.page.locator("[data-drafts-picker]")).toBeVisible();
  expect(composer.fixture.articles()).toHaveLength(0);
});

test("desktop preserves the entry choice, all-at-once editor, feed stage and crop dialog", async ({
  browser,
  page,
}, testInfo) => {
  test.skip(
    !["desktop-chromium", "desktop-webkit"].includes(testInfo.project.name),
    "Existing desktop editor regression.",
  );
  const composer = await openComposer(browser, page, testInfo, {
    desktop: true,
  });
  const desktop = composer.editor.locator('[data-editor-layout="desktop"]');
  await expect(desktop.locator('[data-editor-input="title"]')).toBeVisible();
  await expect(desktop.locator('[data-editor-input="body"]')).toBeVisible();
  await chooseFiles(
    composer.page,
    desktop.getByRole("button", { name: "选择文件", exact: true }),
    await photos(),
  );
  const stage = desktop.locator("[data-feed-preview-stage]");
  await expect(stage).toHaveAttribute("data-feed-stage-count", "2");
  await expect(stage).toHaveCSS("direction", "rtl");
  // The uncropped, taller photo 1 is shown whole (#341 r3).
  await expect(stage.locator('[data-feed-slide="0"]')).toHaveAttribute(
    "data-fit",
    "contain",
  );
  await expect(stage.locator('[data-feed-slide="0"]')).toHaveAttribute(
    "data-feed-framing",
    "whole",
  );
  await expect(stage.locator('[data-feed-slide="1"]')).toHaveAttribute(
    "data-fit",
    "contain",
  );
  await expect(
    desktop.locator("[data-edit-strip], [data-editor-screen]"),
  ).toHaveCount(0);
  await click(
    desktop.getByRole("button", { name: "编辑第 1 项", exact: true }),
  );
  const dialog = composer.page.getByRole("dialog", {
    name: "编辑第 1 项",
    exact: true,
  });
  await present(dialog);
  await expect(dialog.locator("input[type=range]")).toHaveCount(0);
  await expect(dialog.locator("[data-feed-window]")).toHaveAttribute(
    "data-feed-fit",
    "contain",
  );
  await (
    await present(dialog.getByRole("radio", { name: "4:5", exact: true }))
  ).check({ timeout: ACTION_TIMEOUT });
  await expect(dialog.locator("[data-feed-window]")).toHaveAttribute(
    "data-feed-fit",
    "fill",
  );
  await click(dialog.getByRole("button", { name: "完成", exact: true }));
  await expect(dialog).toHaveCount(0);
  // At 4:5 it fills the 4:5 stage: shown whole, with nothing to frame.
  await expect(stage.locator('[data-feed-slide="0"]')).toHaveAttribute(
    "data-fit",
    "contain",
  );
  await expect(stage.locator('[data-feed-slide="0"]')).not.toHaveAttribute(
    "data-feed-framing",
  );
});

test("desktop edit dialog keeps 局部 · 整张 with 完成, and 还原 resets the framing", async ({
  browser,
  page,
}, testInfo) => {
  test.skip(
    !["desktop-chromium", "desktop-webkit"].includes(testInfo.project.name),
    "Desktop feed framing (#341, Owner decision 4a).",
  );
  const composer = await openComposer(browser, page, testInfo, {
    desktop: true,
  });
  const desktop = composer.editor.locator('[data-editor-layout="desktop"]');
  await chooseFiles(
    composer.page,
    desktop.getByRole("button", { name: "选择文件", exact: true }),
    await photos(),
  );
  // Photo 1 (3:4) is taller than the 4:5 stage it sets. Uncropped, it is
  // shown whole (#341 r3).
  const slide = desktop.locator(
    '[data-feed-preview-stage] [data-feed-slide="0"]',
  );
  await expect(slide).toHaveAttribute("data-fit", "contain");
  await expect(slide).toHaveAttribute("data-feed-framing", "whole");
  const dialog = composer.page.getByRole("dialog", {
    name: "编辑第 1 项",
    exact: true,
  });
  const open = async () => {
    await click(
      desktop.getByRole("button", { name: "编辑第 1 项", exact: true }),
    );
    await present(dialog);
  };
  const fit = (name: "局部" | "整张") =>
    dialog
      .getByRole("group", { name: "动态流显示", exact: true })
      .getByRole("radio", { name, exact: true });
  const done = async () => {
    await click(dialog.getByRole("button", { name: "完成", exact: true }));
    await expect(dialog).toHaveCount(0);
  };
  await open();
  // The desktop crop has no corner handles.
  await expect(dialog.locator("[data-crop-handle]")).toHaveCount(0);
  const window = dialog.locator("[data-feed-window]");
  await expect(fit("整张")).toBeChecked();
  await expect(window).toHaveAttribute("data-feed-fit", "contain");
  await expect(window).toHaveAttribute("data-feed-whole", "");
  // 局部 starts at the centre.
  await (await present(fit("局部"))).check({ timeout: ACTION_TIMEOUT });
  const region = dialog.getByRole("slider", {
    name: "动态流显示范围",
    exact: true,
  });
  await expect(region).toHaveAttribute("aria-valuenow", "50");
  await expect(window).toHaveAttribute("data-feed-fit", "cover");
  // Pending until 完成: the stage still shows the stored framing.
  await expect(slide).toHaveAttribute("data-fit", "contain");
  await done();
  // Kept at the centre: a centred cover, read as no framing.
  await expect(slide).toHaveAttribute("data-fit", "cover");
  await expect(slide).not.toHaveAttribute("data-feed-framing");
  await expect(slide).not.toHaveAttribute("style", /--feed-slide-y/u);

  // 局部 with the region handle's End: the top of the photo.
  await open();
  await expect(fit("局部")).toBeChecked();
  await expect(region).toHaveAttribute("aria-valuenow", "50");
  await press(region, "End");
  await expect(region).toHaveAttribute("aria-valuenow", "100");
  await done();
  await expect(slide).toHaveAttribute("data-fit", "cover");
  await expect(slide).toHaveAttribute("data-feed-framing", "region");
  await expect(slide).toHaveAttribute("style", /--feed-slide-y:\s*0%/u);

  // 还原 brings back the uncropped photo's default: whole.
  await open();
  await click(dialog.getByRole("button", { name: "还原", exact: true }));
  await expect(fit("整张")).toBeChecked();
  await expect(window).toHaveAttribute("data-feed-whole", "");
  await expect(region).toHaveCount(0);
  await done();
  await expect(slide).toHaveAttribute("data-fit", "contain");
  await expect(slide).toHaveAttribute("data-feed-framing", "whole");
});

test("phone preview-first processing keeps editing usable and retries only high resolution", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openComposer(browser, page, testInfo, {
    successfulPhotos: true,
  });
  composer.fixture.setHighResolution("queued");
  await chooseFiles(
    composer.page,
    composer.editor.getByRole("button", { name: "选择照片", exact: true }),
    [(await photos())[0]!],
  );
  await present(screen(composer, "edit"));
  await expect(composer.strip.locator("[data-edit-index]")).toHaveCount(1);
  await expect.poll(composer.fixture.uploadStarted).toBe(1);
  composer.fixture.releaseUploads();
  await expect.poll(composer.fixture.uploaded).toBe(1);
  composer.fixture.releaseReady();
  const editStatus = composer.editor.locator("[data-edit-status]");
  await expect(editStatus).toContainText("预览已就绪，高清图等待处理", {
    timeout: ACTION_TIMEOUT,
  });
  await expect(editStatus).toContainText("已保存 3 个图像版本");
  await publishScreen(composer);
  const publish = screen(composer, "publish");
  await fill(
    publish.locator('[data-editor-input="title"]'),
    "合成预览先行验证",
  );
  await expect(publish.locator('[data-editor-input="title"]')).toHaveValue(
    "合成预览先行验证",
  );
  await expect(publish.locator("[data-publish-chip]")).toContainText(
    "高清图等待处理",
  );
  await expect(publish.locator("[data-editor-submit]")).not.toHaveAttribute(
    "aria-disabled",
    "true",
  );
  expect(composer.fixture.submitted()).toHaveLength(0);
  await click(
    publish.getByRole("button", { name: "返回编辑照片", exact: true }),
  );
  composer.fixture.setHighResolution("failed");
  await expect(editStatus).toContainText("预览可用，高清图处理失败", {
    timeout: ACTION_TIMEOUT,
  });
  await click(thumb(composer, 0));
  await click(
    sheet(composer, "photo-menu").getByRole("button", {
      name: "重试高清图",
      exact: true,
    }),
  );
  await expect.poll(composer.fixture.retriedHighResolution).toBe(1);
  await expect(editStatus).toContainText("高清图等待处理");
  expect(composer.fixture.registered()).toBe(1);
  expect(composer.fixture.uploadStarted()).toBe(1);
  expect(composer.fixture.uploaded()).toBe(1);
  expect(composer.fixture.resetComponents()).toBe(0);
  composer.fixture.setHighResolution("ready");
  await expect(editStatus).toHaveText("", { timeout: ACTION_TIMEOUT });
  expect(composer.fixture.submitted()).toHaveLength(0);
});

/**
 * #292: a fully sent photo whose answer is lost is confirmed by reading the
 * item; the author sees a failure only when the bounded recovery failed.
 */
const lostAnswers = {
  late: "the account commits 2 s later: no failure, one upload",
  nothing: "the account stored nothing: one automatic resend, no failure",
  twice: "both attempts are lost: today's failure, then 重试 succeeds",
} as const;
for (const [scenario, title] of Object.entries(lostAnswers) as [
  keyof typeof lostAnswers,
  string,
][])
  test(`phone upload with a lost answer after the last byte — ${title}`, async ({
    browser,
    page,
  }, testInfo) => {
    skipUnlessPhone(testInfo);
    const composer = await openComposer(browser, page, testInfo, {
      successfulPhotos: true,
    });
    composer.fixture.releaseUploads();
    if (scenario === "late") composer.fixture.dropAnswers("late");
    else if (scenario === "nothing") composer.fixture.dropAnswers("nothing");
    else composer.fixture.dropAnswers("nothing", "nothing");
    // Records any failure the author could have seen, however briefly.
    await composer.page.evaluate(() => {
      const scope = window as unknown as { failureSeen?: boolean };
      const seen = () =>
        document.querySelector(
          '[data-edit-chip="failed"], [data-edit-status] button[data-fix]',
        ) !== null;
      scope.failureSeen = seen();
      new MutationObserver(() => {
        if (seen()) scope.failureSeen = true;
      }).observe(document.body, {
        subtree: true,
        childList: true,
        attributes: true,
        characterData: true,
      });
    });
    const failureSeen = () =>
      composer.page.evaluate(
        () =>
          (window as unknown as { failureSeen?: boolean }).failureSeen === true,
      );
    await chooseFiles(
      composer.page,
      composer.editor.getByRole("button", { name: "选择照片", exact: true }),
      [(await photos())[0]!],
    );
    await present(screen(composer, "edit"));
    const editStatus = composer.editor.locator("[data-edit-status]");
    if (scenario === "late") {
      // Every byte was reported sent; the answer is awaited, not failed.
      await expect(editStatus).toContainText("文件已发送，等待确认");
      await expect.poll(composer.fixture.uploaded).toBe(1);
      expect(composer.fixture.uploadStarted()).toBe(1);
    } else if (scenario === "nothing") {
      await expect.poll(composer.fixture.uploadStarted).toBe(2);
      await expect.poll(composer.fixture.uploaded).toBe(1);
      expect(composer.fixture.uploadStarted()).toBe(2);
    } else {
      await expect.poll(composer.fixture.uploadStarted).toBe(2);
      const fix = editStatus.locator("button[data-fix]");
      await expect(fix).toHaveAttribute("aria-label", "上传失败，点按处理");
      expect(composer.fixture.uploadStarted()).toBe(2);
      await click(fix);
      const attention = sheet(composer, "photo-attention");
      await expect(attention).toContainText("网络连接中断，结果尚未确认");
      await click(attention.getByRole("button", { name: "重试", exact: true }));
      await expect.poll(composer.fixture.uploaded).toBe(1);
      expect(composer.fixture.uploadStarted()).toBe(3);
    }
    composer.fixture.releaseReady();
    await expect(editStatus).toHaveText("", { timeout: ACTION_TIMEOUT });
    expect(await failureSeen()).toBe(scenario === "twice");
    expect(composer.fixture.resetComponents()).toBe(0);
    expect(composer.fixture.registered()).toBe(1);
    await publishScreen(composer);
    // #305: a work needs a title as well as its photo.
    await fill(
      screen(composer, "publish").locator('[data-editor-input="title"]'),
      "合成上传恢复",
    );
    await expect(
      screen(composer, "publish").locator("[data-editor-submit]"),
    ).not.toHaveAttribute("aria-disabled", "true");
  });

test("desktop preview-first processing allows confirmation and HD-only retry without publishing", async ({
  browser,
  page,
}, testInfo) => {
  test.skip(
    !["desktop-chromium", "desktop-webkit"].includes(testInfo.project.name),
    "Existing desktop publishing surfaces.",
  );
  const composer = await openComposer(browser, page, testInfo, {
    desktop: true,
    successfulPhotos: true,
  });
  composer.fixture.setHighResolution("processing");
  const desktop = composer.editor.locator('[data-editor-layout="desktop"]');
  await chooseFiles(
    composer.page,
    desktop.getByRole("button", { name: "选择文件", exact: true }),
    [(await photos())[0]!],
  );
  await expect.poll(composer.fixture.uploadStarted).toBe(1);
  composer.fixture.releaseUploads();
  await expect.poll(composer.fixture.uploaded).toBe(1);
  composer.fixture.releaseReady();
  const tile = desktop.locator("[data-media-strip] [data-media-key]").first();
  await expect(tile).toHaveAttribute("data-media-status", "ready", {
    timeout: ACTION_TIMEOUT,
  });
  await expect(tile.locator("[data-media-state-label]")).toContainText(
    "高清图处理中",
  );
  await expect(tile).toContainText("已保存 4 个图像版本");
  await fill(
    desktop.locator('[data-editor-input="title"]'),
    "合成高清后台验证",
  );
  await click(composer.editor.locator("[data-editor-open-confirmation]"));
  const confirmation = composer.editor.locator(
    '[data-editor-dialog="confirmation"]',
  );
  await present(confirmation);
  await expect(confirmation.locator("[data-editor-submit]")).toBeEnabled();
  expect(composer.fixture.submitted()).toHaveLength(0);
  await click(
    confirmation.getByRole("button", { name: "返回编辑", exact: true }),
  );
  composer.fixture.setHighResolution("failed");
  await expect(tile.locator("[data-media-state-label]")).toContainText(
    "高清图处理失败",
    { timeout: ACTION_TIMEOUT },
  );
  await click(tile.locator('[data-media-action="retry-high-resolution"]'));
  await expect.poll(composer.fixture.retriedHighResolution).toBe(1);
  await expect(tile.locator("[data-media-state-label]")).toContainText(
    "高清图等待处理",
  );
  expect(composer.fixture.registered()).toBe(1);
  expect(composer.fixture.uploadStarted()).toBe(1);
  expect(composer.fixture.uploaded()).toBe(1);
  expect(composer.fixture.resetComponents()).toBe(0);
  composer.fixture.setHighResolution("ready");
  await expect(tile.locator("[data-media-state-label]")).toHaveText("已就绪", {
    timeout: ACTION_TIMEOUT,
  });
  expect(composer.fixture.submitted()).toHaveLength(0);
});

/*
 * #390 r2: the dock ＋ follows its destination. On 讨论 it is the speech
 * bubble named 发起讨论, offering 提出话题 · 写专题 (a menu on the phone, a
 * dialog on the desktop layout); on Home's 时间轴 tab 时间轴 takes 专题's place.
 */
const productShell = (composer: Composer) =>
  composer.page.locator("[data-product-shell]");
/** A primary destination chosen from the dock or the rail. */
const selectDestination = async (
  composer: Composer,
  name: "首页" | "讨论",
  destination: "home" | "discussion",
) => {
  await click(
    composer.page
      .getByRole("navigation", { name: "主要内容", exact: true })
      .getByRole("button", { name, exact: true }),
  );
  await expect(productShell(composer)).toHaveAttribute(
    "data-active-destination",
    destination,
  );
};
const discussionAction = (composer: Composer) =>
  composer.page.getByRole("button", { name: "发起讨论", exact: true });
const discussionMenu = (composer: Composer) =>
  composer.page.getByRole("menu", { name: "发起讨论", exact: true });
const proposalComposer = (composer: Composer) =>
  composer.page.getByRole("dialog", { name: "提出话题", exact: true });
const threadDetail = (composer: Composer) =>
  composer.page.locator(`[data-thread-detail="${THREAD_ID}"]`);
/** 讨论 from the booted Home: its ＋ is named 发起讨论. */
const openDiscussionEntry = async (composer: Composer) => {
  await selectDestination(composer, "讨论", "discussion");
  return present(discussionAction(composer));
};
/**
 * The phone 讨论 ＋'s menu, once the action offers it (a confirmed account
 * with no kept session: `aria-haspopup="menu"`).
 */
const openDiscussionMenu = async (composer: Composer) => {
  const action = await openDiscussionEntry(composer);
  await expect(action).toHaveAttribute("aria-haspopup", "menu");
  await click(action);
  return present(discussionMenu(composer));
};
/** The phone 讨论 ＋ → 提出话题: the full-screen composer. */
const openProposalComposer = async (composer: Composer) => {
  const menu = await openDiscussionMenu(composer);
  await click(menu.getByRole("menuitem", { name: "提出话题", exact: true }));
  await expect(menu).toHaveCount(0);
  return present(proposalComposer(composer));
};

test("phone 讨论 + is named 发起讨论 and opens the 提出话题 · 写专题 menu, and Escape returns focus", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openProduct(browser, page, testInfo);
  const action = await openDiscussionEntry(composer);
  await expect(action).toHaveAttribute("data-create-work-glyph", "discussion");
  await expect(action).toHaveAttribute("aria-haspopup", "menu");
  await expect(action).toHaveAttribute("aria-expanded", "false");
  await click(action);
  const menu = discussionMenu(composer);
  await present(menu);
  await expect(action).toHaveAttribute("aria-expanded", "true");
  await expect(menu.getByRole("menuitem")).toHaveText(["提出话题", "写专题"]);
  const propose = menu.getByRole("menuitem", { name: "提出话题", exact: true });
  const write = menu.getByRole("menuitem", { name: "写专题", exact: true });
  await expect(propose).toBeFocused();
  await press(propose, "ArrowDown");
  await expect(write).toBeFocused();
  await press(write, "ArrowDown");
  await expect(propose).toBeFocused();
  // 讨论 has no start screen.
  await expect(composer.editor).toHaveCount(0);
  await press(propose, "Escape");
  await expect(menu).toHaveCount(0);
  await expect(action).toBeFocused();
  await expect(action).toHaveAttribute("aria-expanded", "false");
  expect(composer.fixture.proposals()).toHaveLength(0);
  expect(composer.fixture.articles()).toHaveLength(0);
});

test("phone 提出话题 publishes one trimmed command, opens the new Thread, and Back lands on 讨论 → 话题 with it", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openProduct(browser, page, testInfo);
  const dialog = await openProposalComposer(composer);
  await fill(
    dialog.locator('[data-thread-proposal-input="title"]'),
    "  合成新话题  ",
  );
  await fill(
    dialog.locator('[data-thread-proposal-input="description"]'),
    "  说明第一行\n说明第二行  ",
  );
  const submit = dialog.locator("[data-thread-proposal-submit]");
  await expect(submit).toHaveText("发布");
  await expect(submit).toBeEnabled();
  await click(submit);
  await expect.poll(() => composer.fixture.proposals().length).toBe(1);
  const detail = threadDetail(composer);
  await present(detail);
  await expect(dialog).toHaveCount(0);
  await expect(
    detail.getByRole("heading", { name: "合成新话题", exact: true }),
  ).toBeVisible();
  const command = composer.fixture.proposals()[0]!;
  expect(Object.keys(command).sort()).toEqual([
    "description",
    "requestId",
    "title",
  ]);
  expect(command.requestId).toMatch(UUID);
  expect(command).toMatchObject({
    title: "合成新话题",
    description: "说明第一行\n说明第二行",
  });
  await click(detail.getByRole("button", { name: "返回讨论", exact: true }));
  await expect(detail).toHaveCount(0);
  await expect(productShell(composer)).toHaveAttribute(
    "data-active-destination",
    "discussion",
  );
  await expect(
    composer.page.locator("[data-discussion-surface]"),
  ).toHaveAttribute("data-active-discussion-feed", "threads");
  const row = composer.page.locator(
    `#discussion-panel-threads [data-topic-id="${THREAD_ID}"]`,
  );
  await expect(row).toBeVisible();
  await expect(row).toContainText("合成新话题");
  expect(composer.fixture.proposals()).toHaveLength(1);
});

test("phone 提出话题 whose answer is lost is confirmed by 重试确认发布 with the same requestId", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openProduct(browser, page, testInfo, {
    threadAnswer: "lost-once",
  });
  const dialog = await openProposalComposer(composer);
  const title = dialog.locator('[data-thread-proposal-input="title"]');
  await fill(title, "合成重试话题");
  const submit = dialog.locator("[data-thread-proposal-submit]");
  await click(submit);
  await expect.poll(() => composer.fixture.proposals().length).toBe(1);
  // Unknown outcome: the text is locked, and the retry confirms this proposal.
  await expect(dialog.locator("[data-thread-proposal-notice]")).toHaveText(
    "发布结果尚未确认，重试会确认同一次发布，不会重复发布。",
  );
  await expect(submit).toHaveText("重试确认发布");
  await expect(title).toHaveAttribute("readonly", "");
  await expect(
    dialog.getByRole("button", { name: "放弃", exact: true }),
  ).toBeVisible();
  await expect(submit).toBeEnabled();
  await click(submit);
  await present(threadDetail(composer));
  await expect(dialog).toHaveCount(0);
  const [first, second] = composer.fixture.proposals();
  expect(composer.fixture.proposals()).toHaveLength(2);
  expect(first!.requestId).toMatch(UUID);
  expect(second).toEqual(first);
});

test("phone 写专题 opens an article draft over 讨论 and Back returns to 讨论", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openProduct(browser, page, testInfo);
  const menu = await openDiscussionMenu(composer);
  await click(menu.getByRole("menuitem", { name: "写专题", exact: true }));
  await expect
    .poll(() => composer.fixture.articles().length, { timeout: ACTION_TIMEOUT })
    .toBe(1);
  await expect(composer.page.locator("[data-article-authoring]")).toBeVisible();
  await expect(menu).toHaveCount(0);
  await expect(composer.editor).toHaveCount(0);
  await expect(
    composer.page.getByRole("textbox", { name: "专题标题", exact: true }),
  ).toHaveValue("");
  expect(composer.fixture.articles()[0]).toMatchObject({
    title: "",
    coverRefId: null,
  });
  await click(
    composer.page.getByRole("button", { name: "返回草稿箱", exact: true }),
  );
  await expect(
    composer.page.locator("[data-article-authoring-host]"),
  ).toHaveCount(0);
  await expect(productShell(composer)).toHaveAttribute(
    "data-active-destination",
    "discussion",
  );
  await expect(
    composer.page.getByRole("navigation", { name: "主要内容", exact: true }),
  ).toBeVisible();
  await expect(discussionAction(composer)).toBeVisible();
});

test("phone Home 时间轴: the start screen offers 时间轴 in 专题's place, and the chosen entry is submitted", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openProduct(browser, page, testInfo, {
    path: "/?feed=timeline",
    successfulPhotos: true,
  });
  await expect(composer.page.locator("[data-home-surface]")).toHaveAttribute(
    "data-active-home-feed",
    "timeline",
  );
  await startComposer(composer);
  const start = screen(composer, "select");
  for (const name of ["选择照片", "时间轴", "先写标题和正文", "草稿箱"])
    await expect(
      start.getByRole("button", { name, exact: true }),
    ).toBeVisible();
  await expect(
    start.getByRole("button", { name: "专题", exact: true }),
  ).toHaveCount(0);
  const tile = start.locator('[data-start-option="timeline"]');
  await expect(tile.locator('[data-icon="timeline"]')).toBeVisible();
  // The photo tiles first, then the third tile.
  const options = start.locator("[data-start-option]");
  await expect(options).toHaveCount(3);
  expect(
    await options.evaluateAll((tiles) =>
      tiles.map((t) => t.getAttribute("data-start-option")),
    ),
  ).toEqual(["photos", "camera", "timeline"]);
  const entryLine = start.locator("[data-start-timeline-entry]");
  await expect(entryLine).toHaveCount(0);

  await click(tile);
  const entrySheet = sheet(composer, "timeline-entry");
  await present(entrySheet);
  await fill(
    entrySheet.getByRole("searchbox", { name: "搜索词条", exact: true }),
    "永平",
  );
  await click(
    entrySheet.locator(`[data-timeline-entry-option="${TIMELINE_ENTRY_ID}"]`),
  );
  await expect(entrySheet).toHaveCount(0);
  await expect(tile).toBeFocused();
  await expect(entryLine).toHaveText(`关联词条 · ${TIMELINE_ENTRY_NAME}`);
  // That description is heard; the tile draws the title alone on its
  // caption line.
  const drawnEntry = tile.locator('[aria-hidden="true"]', {
    hasText: TIMELINE_ENTRY_NAME,
  });
  await expect(drawnEntry).toBeVisible();
  await expect(drawnEntry).toHaveText(TIMELINE_ENTRY_NAME);
  // No picker opens by itself (R14): the start screen waits for 选择照片.
  await expect(start).toBeVisible();

  await pickPhotos(composer);
  await expect.poll(composer.fixture.uploadStarted).toBe(2);
  await publishScreen(composer);
  const publish = screen(composer, "publish");
  await expect(publish.locator("[data-publish-timeline-entry]")).toContainText(
    TIMELINE_ENTRY_NAME,
  );
  await fill(publish.locator('[data-editor-input="title"]'), "合成时间轴作品");
  await fill(publish.locator('[data-editor-input="body"]'), "关联词条回归");
  await press(publish.locator('[data-editor-input="body"]'), "Tab");
  await expect(publish.locator("[data-editor-submit]")).not.toHaveAttribute(
    "aria-disabled",
    "true",
  );
  await click(publish.locator("[data-editor-submit]"));
  await expect(composer.editor).toHaveCount(0);
  composer.fixture.releaseUploads();
  await expect.poll(composer.fixture.uploaded).toBe(2);
  composer.fixture.releaseReady();
  await expect
    .poll(() => composer.fixture.submitted().length, { timeout: 15_000 })
    .toBe(1);
  const command = composer.fixture.submitted()[0]!;
  expect(command.timelineEntryId).toBe(TIMELINE_ENTRY_ID);
  expect(command.content.title).toBe("合成时间轴作品");
});

test("desktop 讨论 offers 提出话题 · 写专题 in the 发起讨论 dialog under the bubble glyph", async ({
  browser,
  page,
}, testInfo) => {
  test.skip(
    testInfo.project.name !== "desktop-chromium",
    "Desktop editor layout (#390 r2 W5).",
  );
  const composer = await openProduct(browser, page, testInfo, {
    desktop: true,
  });
  const action = await openDiscussionEntry(composer);
  await expect(action).toHaveAttribute("data-create-work-glyph", "discussion");
  await expect(action).toHaveAttribute("aria-haspopup", "dialog");
  await expect(action).not.toHaveAttribute("aria-expanded");
  await click(action);
  const choice = composer.page.getByRole("dialog", {
    name: "发起讨论",
    exact: true,
  });
  await present(choice);
  await expect(
    choice.getByRole("button", { name: /^(提出话题|写专题)$/u }),
  ).toHaveText(["提出话题", "写专题"]);
  await expect(discussionMenu(composer)).toHaveCount(0);
  // 提出话题 is the same full-screen composer as on the phone.
  await click(choice.getByRole("button", { name: "提出话题", exact: true }));
  await expect(choice).toHaveCount(0);
  const dialog = proposalComposer(composer);
  await present(dialog);
  await click(dialog.getByRole("button", { name: "返回", exact: true }));
  await expect(dialog).toHaveCount(0);
  await expect(productShell(composer)).toHaveAttribute(
    "data-active-destination",
    "discussion",
  );
  expect(composer.fixture.proposals()).toHaveLength(0);
});

test("desktop Home 时间轴: 发布内容 offers 作品 · 时间轴 · 草稿箱, and a chosen entry opens the editor with 关联词条", async ({
  browser,
  page,
}, testInfo) => {
  test.skip(
    testInfo.project.name !== "desktop-chromium",
    "Desktop editor layout (#390 r2 W13).",
  );
  const composer = await openProduct(browser, page, testInfo, {
    desktop: true,
    path: "/?feed=timeline",
  });
  await expect(composer.page.locator("[data-home-surface]")).toHaveAttribute(
    "data-active-home-feed",
    "timeline",
  );
  await click(
    composer.page.getByRole("button", { name: "发布内容", exact: true }),
  );
  const choice = composer.page.getByRole("dialog", {
    name: "发布内容",
    exact: true,
  });
  await present(choice);
  await expect(
    choice.getByRole("button", { name: /^(作品|时间轴|专题文章|草稿箱)$/u }),
  ).toHaveText(["作品", "时间轴", "草稿箱"]);
  await click(choice.getByRole("button", { name: "时间轴", exact: true }));
  await expect(choice).toHaveCount(0);
  const picker = composer.page.locator("[data-timeline-entry-picker-sheet]");
  await present(picker);
  await fill(
    picker.getByRole("searchbox", { name: "搜索词条", exact: true }),
    "永平",
  );
  await click(
    picker.locator(`[data-timeline-entry-option="${TIMELINE_ENTRY_ID}"]`),
  );
  await expect(picker).toHaveCount(0);
  const desktop = composer.editor.locator('[data-editor-layout="desktop"]');
  await present(desktop);
  await expect(
    desktop.locator(
      '[data-editor-field="timelineEntry"] [data-editor-timeline-entry]',
    ),
  ).toHaveText(TIMELINE_ENTRY_NAME);
});

/**
 * Records each transition the dock glyph starts (#390 r2 m-13), from the
 * document's start. The stylesheet's class names are module-scoped, so the
 * local names are matched as substrings, beside the parts' data attributes,
 * and only inside the action (the dock's own bubble moves on a switch).
 */
const watchGlyphTransitions = async (page: Page) => {
  await page.addInitScript(() => {
    const scope = window as unknown as { glyphTransitions?: string[] };
    scope.glyphTransitions = [];
    const glyph = [
      "[data-create-work-glyph-part]",
      "[data-create-work-icon]",
      "[data-create-work-glyph-art]",
      '[class*="plusStroke"]',
      '[class*="bubble"]',
      '[class*="innerPlus"]',
    ]
      .map((part) => `[data-create-work-action] ${part}`)
      .join(", ");
    document.addEventListener(
      "transitionrun",
      (event) => {
        const target = event.target;
        if (!(target instanceof Element) || !target.matches(glyph)) return;
        scope.glyphTransitions?.push(
          `${target.getAttribute("data-create-work-glyph-part") ?? target.tagName}:${(event as TransitionEvent).propertyName}`,
        );
      },
      true,
    );
  });
};
const glyphTransitions = (page: Page) =>
  page.evaluate(() => [
    ...((window as unknown as { glyphTransitions?: string[] })
      .glyphTransitions ?? []),
  ]);
const clearGlyphTransitions = (page: Page) =>
  page.evaluate(() => {
    (
      window as unknown as { glyphTransitions?: string[] }
    ).glyphTransitions?.splice(0);
  });
/** The glyph parts' running animations (reading them flushes styles). */
const glyphAnimations = (action: Locator) =>
  action.evaluate(
    (node) =>
      [...node.querySelectorAll("[data-create-work-glyph-part]")].flatMap(
        (part) => part.getAnimations(),
      ).length,
    undefined,
    { timeout: ACTION_TIMEOUT },
  );
/**
 * The glyph's animations just after its last change; two frames later any
 * transitionrun that change caused has been dispatched.
 */
const settledGlyphAnimations = (action: Locator) =>
  action.evaluate(
    (node) =>
      new Promise<number>((resolve) => {
        const count = [
          ...node.querySelectorAll("[data-create-work-glyph-part]"),
        ].flatMap((part) => part.getAnimations()).length;
        requestAnimationFrame(() =>
          requestAnimationFrame(() => resolve(count)),
        );
      }),
    undefined,
    { timeout: ACTION_TIMEOUT },
  );

test("the 讨论 glyph does not move on a reload into 讨论 or under reduced motion", async ({
  browser,
  page,
}, testInfo) => {
  skipUnlessPhone(testInfo);
  const composer = await openProduct(browser, page, testInfo, {
    beforeOpen: watchGlyphTransitions,
  });
  const action = await openDiscussionEntry(composer);
  // A reload restores 讨论: the bubble shows at once, with no motion.
  const response = await composer.page.reload({ timeout: 30_000 });
  expect(response?.status()).toBe(200);
  await expect(composer.page.locator("[data-product-boot]")).toHaveCount(0);
  await expect(productShell(composer)).toHaveAttribute(
    "data-active-destination",
    "discussion",
  );
  await present(action);
  await expect(action).toHaveAttribute("data-create-work-glyph", "discussion");
  await expect(action).toHaveAttribute("data-create-work-morph", "ready");
  expect(await settledGlyphAnimations(action)).toBe(0);
  expect(await glyphTransitions(composer.page)).toEqual([]);

  // Armed, a committed switch does morph, and the record sees it.
  await selectDestination(composer, "首页", "home");
  const home = composer.page.getByRole("button", {
    name: "发布内容",
    exact: true,
  });
  await expect(home).toHaveAttribute("data-create-work-glyph", "plus");
  await expect
    .poll(async () => (await glyphTransitions(composer.page)).length)
    .toBeGreaterThan(0);
  await expect.poll(() => glyphAnimations(home)).toBe(0);
  await clearGlyphTransitions(composer.page);

  // Reduced motion: 首页 → 讨论 swaps at once; the hidden ＋ is not transformed.
  await composer.page.emulateMedia({ reducedMotion: "reduce" });
  expect(
    await composer.page.evaluate(
      () => window.matchMedia("(prefers-reduced-motion: reduce)").matches,
    ),
  ).toBe(true);
  await selectDestination(composer, "讨论", "discussion");
  await present(action);
  await expect(action).toHaveAttribute("data-create-work-glyph", "discussion");
  expect(await settledGlyphAnimations(action)).toBe(0);
  expect(await glyphTransitions(composer.page)).toEqual([]);
  await expect(
    action.locator('[data-create-work-glyph-part="plus"]'),
  ).toHaveCSS("transform", "none");
  await expect(
    action.locator('[data-create-work-glyph-part="bubble"]'),
  ).toHaveCSS("opacity", "1");
});
