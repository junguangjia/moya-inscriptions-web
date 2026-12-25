import {
  CommunityConflictError,
  CommunityIdempotencyConflictError,
  CommunityNamedConflictError,
  CommunityNotFoundError,
  CommunityStoreUnavailableError,
} from "@moya/api";
import {
  createBackendApplication,
  createBackendServer,
  startServer,
  stopServer,
} from "@moya/backend-runtime";
import {
  operatorTimelinePageSchema,
  operatorTimelinePostPageSchema,
  operatorTimelinePostSchema,
  operatorTimelineQuerySchema,
  operatorTimelineSummarySchema,
} from "@moya/contracts/internal/community-operator";
import {
  TIMELINE_CHAPTER_SPANS,
  timelineChapterSchema,
  timelineSchema,
} from "@moya/contracts/schemas";
import { MappedStorageUrlResolver } from "@moya/image";
import { afterEach, describe, expect, it, vi } from "vitest";

import { TIMELINE_CHAPTERS } from "../../../apps/web/features/home/timeline/timeline-model";

import { InMemoryCommunityCommentPort } from "./community-comment-fixture.js";
import { InMemoryCommunityIdentityPort } from "./community-identity-fixture.js";

import type {
  AuthorCommunityPort,
  CommunityDiscoveryPort,
  StorageUrlResolver,
  TimelineOperatorPort,
} from "@moya/api";
import type { CatalogId, MediaId, TimelineChapter } from "@moya/contracts";
import type { AiOperatorReader } from "@moya/contracts/internal/admin-mcp";
import type {
  CreateTimelineEntryCommand,
  OperatorReadScope,
  OperatorTimelineEntry,
  OperatorTimelinePost,
  OperatorTimelinePostQuery,
  ReorderTimelineCommand,
  SetTimelinePostCommand,
  UpdateTimelineEntryCommand,
} from "@moya/contracts/internal/community-operator";
import type { Server } from "node:http";

/*
 * home-timeline-v1 (Issue #384 r3): the timeline operator routes over the real
 * router, operator boundary, handler and service, with a fixture port. The
 * service filters, pages and counts what the port loads; the handler refuses a
 * query string on a command and passes a refusal's contract code, never more.
 * Content is synthetic.
 */

const servers = new Set<Server>();
afterEach(async () => {
  await Promise.all(
    [...servers].map(async (server) => {
      await stopServer(server);
      servers.delete(server);
    }),
  );
});

/** Synthetic credentials for this unit test only. */
const ownerToken = "synthetic-owner-credential-0123456789abcdef";
const communityToken = "synthetic-community-credential-0123456789ab";
const baseToken = "synthetic-base-credential-0123456789abcdef";

const row = (
  id: string,
  overrides: Partial<OperatorTimelineEntry> = {},
): OperatorTimelineEntry => ({
  id,
  title: `合成${id}`,
  fullTitle: `合成朝合成${id}`,
  startYear: 618,
  endYear: 618,
  precision: "year",
  dateLabel: null,
  onAxis: true,
  chapter: "唐",
  polity: null,
  disputed: false,
  groupId: null,
  groupTitle: null,
  province: null,
  holder: null,
  catalogId: null,
  position: 0,
  version: 1,
  hidden: false,
  linkState: "unlinked",
  createdBy: "import",
  updatedBy: "import",
  createdAt: "2026-11-06T00:00:00.000Z",
  updatedAt: "2026-11-06T00:00:00.000Z",
  ...overrides,
});

const workId = `work-${"0a".repeat(16)}`;
/** timeline-posts-v1: one post's row, attached by its author. */
const post = (
  overrides: Partial<OperatorTimelinePost> = {},
): OperatorTimelinePost => ({
  workId,
  title: "合成帖子",
  authorId: `user-${"0b".repeat(16)}`,
  workState: "visible",
  publiclyVisible: true,
  entryId: "tang-a",
  withheldEntryId: null,
  state: "attached",
  attachedBy: "author",
  updatedBy: "author",
  version: 1,
  attachedAt: "2026-11-07T00:00:00.000Z",
  updatedAt: "2026-11-07T00:00:00.000Z",
  ...overrides,
});

class FixturePort implements TimelineOperatorPort {
  rows: OperatorTimelineEntry[] = [];
  postCounts: Record<string, number> = {};
  readonly calls: unknown[][] = [];
  failure: unknown = null;
  async operatorTimelineEntries() {
    return this.rows;
  }
  async operatorTimelinePostCounts() {
    return this.postCounts;
  }
  async operatorTimelinePosts(
    query: OperatorTimelinePostQuery,
    scope?: OperatorReadScope,
  ) {
    this.calls.push(["posts", query, scope]);
    if (this.failure !== null) throw this.failure;
    return { items: [post()], total: 1, page: query.page, pageSize: 20 };
  }
  async operatorSetTimelinePost(
    operator: string,
    id: string,
    command: SetTimelinePostCommand,
  ) {
    this.calls.push(["post", operator, id, command]);
    if (this.failure !== null) throw this.failure;
    return post({ updatedBy: operator as "owner", version: 2 });
  }
  /** As the adapter: told after the change, never for a replayed receipt. */
  private stored(changed?: () => void) {
    if (!this.replaying) changed?.();
  }
  replaying = false;
  private answer(
    call: unknown[],
    id: string,
    operator: string,
    changed?: () => void,
  ) {
    this.calls.push(call);
    if (this.failure !== null) throw this.failure;
    this.stored(changed);
    return row(id, { createdBy: "owner", updatedBy: operator as "owner" });
  }
  async operatorCreateTimelineEntry(
    operator: string,
    command: CreateTimelineEntryCommand,
    changed?: () => void,
  ) {
    return this.answer(
      ["create", operator, command],
      command.id,
      operator,
      changed,
    );
  }
  async operatorUpdateTimelineEntry(
    operator: string,
    id: string,
    command: UpdateTimelineEntryCommand,
    changed?: () => void,
  ) {
    return this.answer(
      ["update", operator, id, command],
      id,
      operator,
      changed,
    );
  }
  async operatorReorderTimeline(
    operator: string,
    command: ReorderTimelineCommand,
    changed?: () => void,
  ) {
    this.calls.push(["reorder", operator, command]);
    if (this.failure !== null) throw this.failure;
    this.stored(changed);
    return { startYear: command.startYear, count: command.entries.length };
  }
}

const start = async (
  port?: TimelineOperatorPort,
  aiOperatorReader?: AiOperatorReader,
  timeline?: CommunityDiscoveryPort["timeline"],
  storageUrlResolver: StorageUrlResolver = new MappedStorageUrlResolver(
    new Map(),
  ),
) => {
  const identity = new InMemoryCommunityIdentityPort();
  const server = createBackendServer(
    createBackendApplication({
      nodeEnv: "production",
      communityIdentityPort: identity,
      communityCommentPort: new InMemoryCommunityCommentPort(),
      authorCommunityPort: {} as unknown as AuthorCommunityPort,
      storageUrlResolver,
      catalogQueryPort: {
        list: async () => ({
          items: [],
          total: 0,
          page: 1,
          pageSize: 1,
          totalPages: 0,
        }),
        getById: async () => null,
      },
      ...(port ? { timelineOperatorPort: port } : {}),
      ...(aiOperatorReader ? { aiOperatorReader } : {}),
      ...(timeline
        ? { discoveryPort: { timeline } as unknown as CommunityDiscoveryPort }
        : {}),
      communityOperatorCredential: ownerToken,
      operatorAiCommunityCredential: communityToken,
      operatorAiBaseCredential: baseToken,
    }),
  );
  servers.add(server);
  const address = await startServer(server, { host: "127.0.0.1", port: 0 });
  const send = async (
    route: string,
    {
      method = "GET",
      body,
      token = ownerToken,
      raw,
    }: {
      method?: string;
      body?: unknown;
      token?: string;
      raw?: string;
    } = {},
  ) => {
    const response = await fetch(
      `http://127.0.0.1:${address.port}/internal/community/${route}`,
      {
        method,
        headers: {
          authorization: `Bearer ${token}`,
          ...(body === undefined && raw === undefined
            ? {}
            : { "content-type": "application/json" }),
        },
        ...(raw !== undefined
          ? { body: raw }
          : body === undefined
            ? {}
            : { body: JSON.stringify(body) }),
      },
    );
    const json = (await response.json()) as {
      error?: { code?: string };
    } & Record<string, unknown>;
    return { status: response.status, json, code: json.error?.code };
  };
  return { send, base: `http://127.0.0.1:${address.port}` };
};

const requestId = "00000000-0000-4000-8000-000000000001";
const create = {
  requestId,
  id: "tang-new",
  title: "合成新条",
  fullTitle: "合成朝合成新条",
  startYear: 700,
  endYear: 700,
  precision: "year",
  onAxis: true,
  chapter: "唐",
};

describe("the timeline operator read", () => {
  const seeded = () => {
    const port = new FixturePort();
    const stele = {
      chapter: "东汉",
      groupId: "stele",
      groupTitle: "合成碑群",
    } as const;
    port.rows = [
      // Another chapter and other precisions: a group of three visible rows.
      row("han-a", {
        ...stele,
        startYear: 150,
        endYear: 150,
        precision: "reign",
      }),
      row("han-b", {
        ...stele,
        startYear: 160,
        endYear: 160,
        precision: "reign",
      }),
      row("han-c", {
        ...stele,
        startYear: 170,
        endYear: 180,
        precision: "period",
      }),
      row("tang-a", { position: 0, polity: "合成国", province: "陕西" }),
      // Two visible members and a hidden one, under two titles.
      row("tang-b", {
        position: 1024,
        hidden: true,
        updatedBy: "ai-admin",
        groupId: "pair",
        groupTitle: "合成组",
      }),
      row("tang-c", {
        position: 2048,
        groupId: "pair",
        groupTitle: "另一组名",
        onAxis: false,
      }),
      row("tang-d", { position: 3072, groupId: "pair", groupTitle: "合成组" }),
      row("linked", {
        startYear: 700,
        endYear: 760,
        catalogId: `catalog-${"a".repeat(8)}`,
        linkState: "published",
        disputed: true,
      }),
      row("linked-off", {
        startYear: 701,
        endYear: 701,
        catalogId: `catalog-${"b".repeat(8)}`,
        linkState: "not_published",
        updatedBy: "owner",
        updatedAt: "2026-11-06T08:00:00.000Z",
      }),
      // A Song row filed under 唐, and one the contract would refuse.
      row("misplaced", { startYear: 1000, endYear: 1000 }),
      row("broken", { startYear: 650, endYear: 640 }),
    ];
    return port;
  };
  const ids = (json: unknown) =>
    operatorTimelinePageSchema.parse(json).items.map(({ id }) => id);

  it("pages every stored row in stored order, hidden ones included by default", async () => {
    const { send } = await start(seeded());
    const all = await send("timeline-entries");
    expect(all.status).toBe(200);
    expect(operatorTimelinePageSchema.parse(all.json)).toMatchObject({
      total: 11,
      page: 1,
      pageSize: 20,
    });
    expect(ids(all.json)).toEqual([
      "han-a",
      "han-b",
      "han-c",
      "tang-a",
      "tang-b",
      "tang-c",
      "tang-d",
      "linked",
      "linked-off",
      "misplaced",
      "broken",
    ]);
    const second = await send("timeline-entries?page=2&pageSize=3");
    expect(ids(second.json)).toEqual(["tang-a", "tang-b", "tang-c"]);
    expect(second.json).toMatchObject({ total: 11, page: 2, pageSize: 3 });
    expect(
      ids((await send("timeline-entries?page=9&pageSize=50")).json),
    ).toEqual([]);
  });

  it.each([
    ["id=tang-b", ["tang-b"]],
    ["ids=linked,tang-a", ["tang-a", "linked"]],
    ["ids=linked&ids=tang-a", ["tang-a", "linked"]],
    ["search=%E9%99%95%E8%A5%BF", ["tang-a"]],
    ["search=LINKED-OFF", ["linked-off"]],
    ["yearFrom=701", ["linked", "linked-off", "misplaced"]],
    ["yearFrom=720&yearTo=900", ["linked"]],
    ["yearFrom=-3000&yearTo=160", ["han-a", "han-b"]],
    ["polity=%E5%90%88%E6%88%90%E5%9B%BD", ["tang-a"]],
    ["onAxis=false", ["tang-c"]],
    ["disputed=true", ["linked"]],
    ["groupId=pair", ["tang-b", "tang-c", "tang-d"]],
    ["linked=linked", ["linked", "linked-off"]],
    ["linked=unlinked&pageSize=3", ["han-a", "han-b", "han-c"], 9],
    ["linked=unlinked&yearFrom=700", ["misplaced"]],
    ["linked=not_published", ["linked-off"]],
    [`catalogId=catalog-${"a".repeat(8)}`, ["linked"]],
    ["hidden=only", ["tang-b"]],
    ["chapter=%E4%B8%9C%E6%B1%89", ["han-a", "han-b", "han-c"]],
    ["hidden=exclude&chapter=%E5%94%90&pageSize=2", ["tang-a", "tang-c"], 7],
    ["precision=reign", ["han-a", "han-b"]],
    ["precision=period", ["han-c"]],
    ["updatedBy=ai-admin", ["tang-b"]],
    ["issue=contract", ["broken"]],
    ["issue=group", ["tang-b", "tang-c", "tang-d"]],
    ["issue=chapter_year", ["misplaced"]],
    ["issue=not_published", ["linked-off"]],
  ] as [string, string[], number?][])(
    "narrows by %s",
    async (query, expected, total = expected.length) => {
      const { send } = await start(seeded());
      const read = await send(`timeline-entries?${query}`);
      expect(read.status, query).toBe(200);
      expect(ids(read.json), query).toEqual(expected);
      expect(read.json.total, query).toBe(total);
    },
  );

  it.each([
    "pageSize=51",
    "page=0",
    "view=compact",
    "hidden=maybe",
    "onAxis=yes",
    "id=Not_A_Slug",
    "page=1&page=2",
    "yearFrom=900&yearTo=700",
    // An empty or blank number is not 0, and only decimal digits are a number.
    "yearTo=",
    "yearFrom=",
    "yearFrom=%20",
    "yearTo=1e3",
    "page=",
    "pageSize=%20",
    // Keys an object inherits.
    "constructor=1",
    "__proto__=1",
    "toString=1",
    "hasOwnProperty=1",
  ])("refuses the query %s", async (query) => {
    const { send } = await start(seeded());
    expect(await send(`timeline-entries?${query}`)).toMatchObject({
      status: 400,
      code: "INVALID_QUERY",
    });
  });

  it("takes a number as a number or its decimal text, never an empty value as 0", () => {
    for (const field of ["page", "pageSize", "yearFrom", "yearTo"])
      for (const value of [null, "", " ", "0x10", "1e3", 1.5])
        expect(
          operatorTimelineQuerySchema.safeParse({ [field]: value }).success,
          `${field} ${JSON.stringify(value)}`,
        ).toBe(false);
    expect(
      operatorTimelineQuerySchema.parse({
        page: "2",
        pageSize: 5,
        yearFrom: "-3000",
        yearTo: 0,
      }),
    ).toMatchObject({ page: 2, pageSize: 5, yearFrom: -3000, yearTo: 0 });
  });

  it("counts every row and its issues in the summary", async () => {
    const { send } = await start(seeded());
    const read = await send("timeline-summary");
    expect(read.status).toBe(200);
    const summary = operatorTimelineSummarySchema.parse(read.json);
    expect(summary.entries).toEqual({
      total: 11,
      visible: 10,
      hidden: 1,
      onAxis: 10,
      shelf: 1,
      disputed: 1,
    });
    expect(summary.chapters.map(({ chapter }) => chapter)).toEqual(
      timelineChapterSchema.options,
    );
    expect(summary.chapters.find(({ chapter }) => chapter === "唐")).toEqual({
      chapter: "唐",
      total: 8,
      hidden: 1,
      onAxis: 7,
      shelf: 1,
    });
    expect(summary.chapters.find(({ chapter }) => chapter === "东汉")).toEqual({
      chapter: "东汉",
      total: 3,
      hidden: 0,
      onAxis: 3,
      shelf: 0,
    });
    expect(summary.links).toEqual({
      unlinked: 9,
      published: 1,
      notPublished: 1,
    });
    // Three visible members fold, as on the Web. Two visible and a hidden one
    // do not: the hidden member is not counted.
    expect(summary.groups).toEqual({ total: 2, folding: 1 });
    expect(summary.updatedBy).toEqual({
      import: 9,
      owner: 1,
      "ai-admin": 1,
    });
    expect(summary.issues).toEqual({
      contract: 1,
      group: 3,
      chapterYear: 1,
      notPublished: 1,
    });
    expect(summary.lastUpdatedAt).toBe("2026-11-06T08:00:00.000Z");
    expect(await send("timeline-summary?range=30d")).toMatchObject({
      status: 400,
      code: "INVALID_QUERY",
    });
  });

  // timeline-posts-v1: each row's public posts, as the port counts them.
  it("reads each row's post count, narrows by it, and sums it in the summary", async () => {
    const port = seeded();
    port.postCounts = { "tang-a": 2, linked: 1, gone: 4 };
    const { send } = await start(port);
    const page = operatorTimelinePageSchema.parse(
      (await send("timeline-entries?pageSize=50")).json,
    );
    expect(
      Object.fromEntries(
        page.items.map(({ id, postCount }) => [id, postCount]),
      ),
    ).toMatchObject({ "tang-a": 2, linked: 1, "han-a": 0, broken: 0 });
    expect(ids((await send("timeline-entries?posts=with")).json)).toEqual([
      "tang-a",
      "linked",
    ]);
    const without = await send("timeline-entries?posts=without&pageSize=3");
    expect(ids(without.json)).toEqual(["han-a", "han-b", "han-c"]);
    expect(without.json.total).toBe(9);
    expect(
      ids((await send("timeline-entries?posts=any&chapter=%E5%94%90")).json),
    ).toHaveLength(8);
    expect(await send("timeline-entries?posts=some")).toMatchObject({
      status: 400,
      code: "INVALID_QUERY",
    });
    // A count for an id no stored row has is no row's.
    expect(
      operatorTimelineSummarySchema.parse((await send("timeline-summary")).json)
        .posts,
    ).toEqual({ total: 3, entries: 2 });
  });

  it("answers an empty timeline with zero counts", async () => {
    const { send } = await start(new FixturePort());
    const summary = operatorTimelineSummarySchema.parse(
      (await send("timeline-summary")).json,
    );
    expect(summary.entries.total).toBe(0);
    expect(summary.posts).toEqual({ total: 0, entries: 0 });
    expect(summary.lastUpdatedAt).toBeNull();
  });

  it("keeps the Web's chapter table on the shared chapter spans", () => {
    expect(
      Object.fromEntries(
        TIMELINE_CHAPTERS.map(({ chapter, startYear, endYear }) => [
          chapter,
          [startYear, endYear],
        ]),
      ),
    ).toEqual(TIMELINE_CHAPTER_SPANS);
  });

  it("places a start year in its chapter by the shared chapter spans", async () => {
    const port = new FixturePort();
    const expected: string[] = [];
    for (const [chapter, [startYear, endYear]] of Object.entries(
      TIMELINE_CHAPTER_SPANS,
    ) as [TimelineChapter, readonly [number, number | null]][]) {
      const inside = [startYear, endYear ?? 3000];
      const outside = [
        startYear - 1,
        ...(endYear === null ? [] : [endYear + 1]),
      ];
      for (const year of [...inside, ...outside].filter((y) => y !== 0)) {
        const id = `c${port.rows.length}`;
        port.rows.push(row(id, { chapter, startYear: year, endYear: year }));
        if (outside.includes(year)) expected.push(id);
      }
    }
    const { send } = await start(port);
    const found: string[] = [];
    for (let page = 1; ; page += 1) {
      const read = operatorTimelinePageSchema.parse(
        (
          await send(
            `timeline-entries?issue=chapter_year&pageSize=50&page=${page}`,
          )
        ).json,
      );
      found.push(...read.items.map(({ id }) => id));
      if (found.length >= read.total) break;
    }
    expect(found).toEqual(expected);
  });
});

describe("the timeline operator commands", () => {
  it("hands each command to the port, parsed, with the caller's label", async () => {
    const port = new FixturePort();
    const { send } = await start(port);
    expect(
      await send("timeline-entries", { method: "POST", body: create }),
    ).toMatchObject({ status: 200, json: { id: "tang-new" } });
    const update = { requestId, expectedVersion: 2, hidden: true };
    expect(
      (
        await send("timeline-entries/tang-new", {
          method: "POST",
          body: update,
          token: communityToken,
        })
      ).status,
    ).toBe(200);
    const reorder = {
      requestId,
      startYear: 618,
      entries: [
        { id: "tang-b", expectedVersion: 1 },
        { id: "tang-a", expectedVersion: 3 },
      ],
    };
    expect(
      await send("timeline-order", { method: "POST", body: reorder }),
    ).toMatchObject({ status: 200, json: { startYear: 618, count: 2 } });
    expect(port.calls).toEqual([
      [
        "create",
        "owner",
        {
          ...create,
          dateLabel: null,
          polity: null,
          disputed: false,
          groupId: null,
          groupTitle: null,
          province: null,
          holder: null,
          catalogId: null,
        },
      ],
      ["update", "ai-admin", "tang-new", update],
      ["reorder", "owner", reorder],
    ]);
  });

  it.each([
    ["timeline-entries", create],
    [
      "timeline-entries/tang-a",
      { requestId, expectedVersion: 1, title: "合成" },
    ],
    [
      "timeline-order",
      { requestId, startYear: 618, entries: [{ id: "a", expectedVersion: 1 }] },
    ],
  ])(
    "refuses %s with a query string, a bad body or no body",
    async (route, body) => {
      const port = new FixturePort();
      const { send } = await start(port);
      for (const attempt of [
        send(`${route}?requestId=${requestId}`, { method: "POST", body }),
        send(route, { method: "POST", body: { ...body, extra: true } }),
        send(route, { method: "POST", body: { ...body, requestId: "x" } }),
        send(route, { method: "POST", raw: "{" }),
        send(route, { method: "POST", raw: "null" }),
        send(route, { method: "POST" }),
      ])
        expect(await attempt, route).toMatchObject({
          status: 400,
          code: "INVALID_COMMAND",
        });
      expect(port.calls).toEqual([]);
    },
  );

  it("refuses a change without the version it was read at, or a reorder listing an entry twice", async () => {
    const port = new FixturePort();
    const { send } = await start(port);
    expect(
      await send("timeline-entries/tang-a", {
        method: "POST",
        body: { requestId, title: "合成" },
      }),
    ).toMatchObject({ status: 400, code: "INVALID_COMMAND" });
    expect(
      await send("timeline-order", {
        method: "POST",
        body: {
          requestId,
          startYear: 618,
          entries: [
            { id: "a", expectedVersion: 1 },
            { id: "a", expectedVersion: 1 },
          ],
        },
      }),
    ).toMatchObject({ status: 400, code: "INVALID_COMMAND" });
    expect(port.calls).toEqual([]);
  });

  it("answers an id no row could have as not found, and other paths by their method", async () => {
    const port = new FixturePort();
    const { send } = await start(port);
    const update = { requestId, expectedVersion: 1, title: "合成" };
    for (const id of ["Tang", "%E5%94%90", "%ZZ", "a".repeat(65)])
      expect(
        await send(`timeline-entries/${id}`, { method: "POST", body: update }),
        id,
      ).toMatchObject({ status: 404, code: "NOT_FOUND" });
    for (const [route, method] of [
      ["timeline-entries", "PUT"],
      ["timeline-entries/tang-a", "GET"],
      ["timeline-summary", "POST"],
      ["timeline-order", "GET"],
    ] as const)
      expect(
        await send(route, { method, body: method === "GET" ? undefined : {} }),
        `${method} ${route}`,
      ).toMatchObject({ status: 405, code: "METHOD_NOT_ALLOWED" });
    for (const route of [
      "timeline-entries/tang-a/extra",
      "timeline-summary/extra",
      "timeline-order/extra",
    ])
      expect(
        await send(route, { method: "POST", body: {} }),
        route,
      ).toMatchObject({ status: 404, code: "NOT_FOUND" });
    expect(port.calls).toEqual([]);
  });

  it.each([
    [
      "a named refusal",
      422,
      "ENTRY_EXISTS",
      new CommunityNamedConflictError("ENTRY_EXISTS"),
    ],
    [
      "another named refusal",
      422,
      "SET_CHANGED",
      new CommunityNamedConflictError("SET_CHANGED"),
    ],
    // A refusal code outside the contract leaves as a plain conflict.
    [
      "a refusal named by text",
      409,
      "STATE_CONFLICT",
      new CommunityNamedConflictError("合成 text"),
    ],
    [
      "a reused key",
      409,
      "IDEMPOTENCY_CONFLICT",
      new CommunityIdempotencyConflictError(),
    ],
    ["a stale version", 409, "STATE_CONFLICT", new CommunityConflictError()],
    ["a missing row", 404, "NOT_FOUND", new CommunityNotFoundError()],
    [
      "a lost store",
      503,
      "OPERATOR_UNAVAILABLE",
      new CommunityStoreUnavailableError(),
    ],
    ["anything else", 500, "INTERNAL_ERROR", new Error("synthetic")],
  ] as const)(
    "answers %s with %i %s for the Owner and AI alike",
    async (_label, status, code, failure) => {
      const port = new FixturePort();
      port.failure = failure;
      const { send } = await start(port);
      for (const token of [ownerToken, communityToken])
        expect(
          await send("timeline-entries", {
            method: "POST",
            body: create,
            token,
          }),
        ).toMatchObject({ status, code });
    },
  );

  it("is unrouted without a port", async () => {
    const { send } = await start();
    expect(await send("timeline-entries")).toMatchObject({
      status: 404,
      code: "NOT_FOUND",
    });
    expect(
      await send("timeline-entries", { method: "POST", body: create }),
    ).toMatchObject({ status: 404, code: "NOT_FOUND" });
  });
});

// timeline-fast-load-v1: the public list is finished in memory.
describe("the public list after an operator write", () => {
  const visible = (title: string) => ({
    entries: [
      {
        id: "tang-a",
        title,
        fullTitle: "合成朝合成碑",
        startYear: 618,
        endYear: 618,
        precision: "year" as const,
        dateLabel: null,
        onAxis: true,
        chapter: "唐" as const,
        polity: null,
        disputed: false,
        groupId: null,
        groupTitle: null,
        province: null,
        holder: null,
        catalogId: null,
      },
    ],
    cards: [],
  });
  const setUp = async () => {
    const port = new FixturePort();
    let title = "合成旧题";
    const timeline = vi.fn(async () => visible(title));
    const { send, base } = await start(port, undefined, timeline);
    return {
      port,
      send,
      timeline,
      rename: (next: string) => {
        title = next;
      },
      titles: async () =>
        timelineSchema
          .parse(await (await fetch(`${base}/v1/community/timeline`)).json())
          .entries.map((entry) => entry.title),
    };
  };
  const update = { requestId, expectedVersion: 1, title: "合成新题" };
  const reorder = {
    requestId,
    startYear: 618,
    entries: [{ id: "tang-a", expectedVersion: 1 }],
  };

  it.each([
    ["timeline-entries", create],
    ["timeline-entries/tang-a", update],
    ["timeline-order", reorder],
  ])("shows what %s stored within two seconds", async (route, body) => {
    const { send, timeline, rename, titles } = await setUp();
    expect(await titles()).toEqual(["合成旧题"]);
    rename("合成新题");
    // Nothing says the row changed yet: the reader gets the kept list.
    expect(await titles()).toEqual(["合成旧题"]);
    const stored = performance.now();
    expect((await send(route, { method: "POST", body })).status).toBe(200);
    await vi.waitFor(async () => expect(await titles()).toEqual(["合成新题"]), {
      timeout: 2_000,
      interval: 20,
    });
    expect(performance.now() - stored).toBeLessThan(2_000);
    expect(timeline).toHaveBeenCalledTimes(2);
  });

  // Hiding a row is how one is taken down, for a rights request for example.
  it("leaves out a hidden row within two seconds while another row's image does not resolve", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => undefined);
    const [plain] = visible("合成旧题").entries;
    const linked = {
      ...plain!,
      id: "tang-b",
      catalogId: "catalog-b" as CatalogId,
    };
    let taken = false;
    const { send, base } = await start(
      new FixturePort(),
      undefined,
      async () => ({
        entries: taken ? [linked] : [plain!, linked],
        cards: [
          {
            target: { type: "catalog", id: "catalog-b" },
            title: "合成记录",
            aliases: [],
            kind: "inscription",
            authorId: null,
            firstPublishedAt: null,
            media: {
              type: "catalog",
              id: "media-b" as MediaId,
              objectKey: "display/media-b",
              width: 1200,
              height: 800,
            },
          },
        ],
      }),
      {
        resolveMany: async (locators) => {
          if (taken) throw new Error("synthetic signing fault");
          return new Map(
            locators.map(({ mediaId }) => [
              mediaId,
              "https://media.example.invalid/b.webp",
            ]),
          );
        },
      },
    );
    const rows = async () =>
      timelineSchema
        .parse(await (await fetch(`${base}/v1/community/timeline`)).json())
        .entries.map(({ id, media }) => [id, media?.src ?? null]);
    const image = ["tang-b", "https://media.example.invalid/b.webp"];
    expect(await rows()).toEqual([["tang-a", null], image]);
    // Both at once: the row is hidden, and the other row's image fails.
    taken = true;
    const stored = await send("timeline-entries/tang-a", {
      method: "POST",
      body: { requestId, expectedVersion: 1, hidden: true },
    });
    expect(stored.status).toBe(200);
    await vi.waitFor(async () => expect(await rows()).toEqual([image]), {
      timeout: 2_000,
      interval: 20,
    });
    // The other row kept its image, and the log names the fault.
    expect(warn.mock.calls).toEqual([["[timeline] linked_image_fallback"]]);
    warn.mockRestore();
  });

  it("is not built again for a replayed receipt, a refusal or a post", async () => {
    const { port, send, timeline, titles } = await setUp();
    await titles();
    port.replaying = true;
    for (const token of [ownerToken, communityToken])
      expect(
        (
          await send("timeline-entries", {
            method: "POST",
            body: create,
            token,
          })
        ).status,
      ).toBe(200);
    port.replaying = false;
    port.failure = new CommunityNamedConflictError("ENTRY_EXISTS");
    expect(
      (await send("timeline-entries", { method: "POST", body: create })).status,
    ).toBe(422);
    port.failure = null;
    expect(
      (
        await send(`timeline-posts/${workId}`, {
          method: "POST",
          body: { requestId, expectedVersion: 0, entryId: "tang-a" },
        })
      ).status,
    ).toBe(200);
    await new Promise((resolve) => setTimeout(resolve, 1_200));
    expect(await titles()).toEqual(["合成旧题"]);
    expect(timeline).toHaveBeenCalledOnce();
  });
});

describe("the timeline routes on an AI credential", () => {
  it("open on the community credential only, and on no path beside the five", async () => {
    const port = new FixturePort();
    port.rows = [row("tang-a")];
    const { send } = await start(port);
    const routes = [
      ["timeline-entries", "GET", undefined],
      ["timeline-summary", "GET", undefined],
      ["timeline-entries", "POST", create],
      [
        "timeline-entries/tang-a",
        "POST",
        { requestId, expectedVersion: 1, hidden: true },
      ],
      [
        "timeline-order",
        "POST",
        {
          requestId,
          startYear: 618,
          entries: [{ id: "tang-a", expectedVersion: 1 }],
        },
      ],
    ] as const;
    for (const [route, method, body] of routes) {
      expect(
        (await send(route, { method, body, token: communityToken })).status,
        `${method} ${route}`,
      ).toBe(200);
      expect(
        await send(route, { method, body, token: baseToken }),
        `${method} ${route}`,
      ).toMatchObject({ status: 403, code: "AI_ROUTE_FORBIDDEN" });
    }
    for (const [route, method] of [
      ["timeline-entries/tang-a", "GET"],
      ["timeline-entries/tang-a/extra", "POST"],
      ["timeline-summary", "POST"],
      ["timeline-order", "PUT"],
      ["timeline-entries", "PUT"],
    ] as const)
      expect(
        await send(route, {
          method,
          body: method === "GET" ? undefined : {},
          token: communityToken,
        }),
        `${method} ${route}`,
      ).toMatchObject({ status: 403, code: "AI_ROUTE_FORBIDDEN" });
    expect(port.calls).toHaveLength(3);
  });
});

// timeline-posts-v1: posts on timeline rows, over the same router and handler.
describe("the timeline post routes", () => {
  const reader = (selfOnly: boolean): AiOperatorReader => ({
    find: async () => ({ items: [], sources: {}, excluded: ["self_only"] }),
    count: async () => ({ total: 0, oldestAt: null }),
    select: async () => ({ items: [], excluded: ["self_only"] }),
    settlement: async () => ({ open: 0, failed: 0, failedJobs: [] }),
    isSelfOnly: async () => selfOnly,
    isPersonalInfoRequest: async () => false,
    hasCommentReceipt: async () => false,
  });
  const withhold = {
    requestId,
    expectedVersion: 1,
    entryId: null,
    state: "withheld",
  };

  it("hands a read its parsed query, and AI's read withholds self-only works", async () => {
    const port = new FixturePort();
    const { send } = await start(port);
    const owner = await send(
      `timeline-posts?entryId=tang-a&state=withheld&pageSize=5&from=2026-11-01T00:00:00.000Z`,
    );
    expect(owner.status).toBe(200);
    expect(operatorTimelinePostPageSchema.parse(owner.json).items).toEqual([
      post(),
    ]);
    expect(
      (await send("timeline-posts", { token: communityToken })).status,
    ).toBe(200);
    expect(port.calls).toEqual([
      [
        "posts",
        {
          page: 1,
          pageSize: 5,
          entryId: "tang-a",
          state: "withheld",
          from: "2026-11-01T00:00:00.000Z",
        },
        undefined,
      ],
      ["posts", { page: 1, pageSize: 20 }, { withholdSelfOnly: true }],
    ]);
    expect(await send("timeline-posts", { token: baseToken })).toMatchObject({
      status: 403,
      code: "AI_ROUTE_FORBIDDEN",
    });
  });

  it.each([
    "pageSize=51",
    "page=0",
    "state=hidden",
    "attachedBy=import",
    "entryId=Not_A_Slug",
    "workId=work-1",
    "authorId=user-1",
    "from=2026-11-07T00:00:00.000Z&to=2026-11-01T00:00:00.000Z",
    "view=full",
    "constructor=1",
  ])("refuses the post query %s", async (query) => {
    const port = new FixturePort();
    const { send } = await start(port);
    expect(await send(`timeline-posts?${query}`)).toMatchObject({
      status: 400,
      code: "INVALID_QUERY",
    });
    expect(port.calls).toEqual([]);
  });

  it("hands a write its work, its parsed command and the caller's label", async () => {
    const port = new FixturePort();
    const { send } = await start(port, reader(false));
    const attach = { requestId, expectedVersion: 0, entryId: "tang-a" };
    const answered = await send(`timeline-posts/${workId}`, {
      method: "POST",
      body: attach,
    });
    expect(answered.status).toBe(200);
    expect(operatorTimelinePostSchema.parse(answered.json)).toMatchObject({
      updatedBy: "owner",
      version: 2,
    });
    expect(
      (
        await send(`timeline-posts/${workId}`, {
          method: "POST",
          body: withhold,
          token: communityToken,
        })
      ).status,
    ).toBe(200);
    expect(port.calls).toEqual([
      ["post", "owner", workId, attach],
      ["post", "ai-admin", workId, withhold],
    ]);
  });

  it("refuses a malformed write before the port, and a withhold that names a row", async () => {
    const port = new FixturePort();
    const { send } = await start(port);
    const route = `timeline-posts/${workId}`;
    for (const attempt of [
      send(`${route}?requestId=${requestId}`, {
        method: "POST",
        body: withhold,
      }),
      send(route, { method: "POST", body: { ...withhold, extra: true } }),
      send(route, { method: "POST", body: { ...withhold, state: "detached" } }),
      send(route, {
        method: "POST",
        body: { ...withhold, expectedVersion: -1 },
      }),
      send(route, {
        method: "POST",
        body: { ...withhold, entryId: "tang-a" },
      }),
      send(route, { method: "POST", raw: "{" }),
      send(route, { method: "POST" }),
    ])
      expect(await attempt).toMatchObject({
        status: 400,
        code: "INVALID_COMMAND",
      });
    for (const id of ["work-1", "Tang", "%ZZ", `work-${"A".repeat(32)}`])
      expect(
        await send(`timeline-posts/${id}`, { method: "POST", body: withhold }),
        id,
      ).toMatchObject({ status: 404, code: "NOT_FOUND" });
    for (const [path, method] of [
      ["timeline-posts", "POST"],
      [route, "GET"],
      [route, "PUT"],
    ] as const)
      expect(
        await send(path, { method, body: method === "GET" ? undefined : {} }),
        `${method} ${path}`,
      ).toMatchObject({ status: 405, code: "METHOD_NOT_ALLOWED" });
    expect(
      await send(`${route}/withhold`, { method: "POST", body: withhold }),
    ).toMatchObject({ status: 404, code: "NOT_FOUND" });
    expect(port.calls).toEqual([]);
  });

  it.each([
    ["WORK_NOT_PUBLIC", 422, "WORK_NOT_PUBLIC"],
    ["ENTRY_UNAVAILABLE", 422, "ENTRY_UNAVAILABLE"],
    ["POST_NOT_ATTACHED", 422, "POST_NOT_ATTACHED"],
  ] as const)(
    "answers the refusal %s by its code for the Owner and AI alike",
    async (refusal, status, code) => {
      const port = new FixturePort();
      port.failure = new CommunityNamedConflictError(refusal);
      const { send } = await start(port, reader(false));
      for (const token of [ownerToken, communityToken])
        expect(
          await send(`timeline-posts/${workId}`, {
            method: "POST",
            body: withhold,
            token,
          }),
        ).toMatchObject({ status, code });
    },
  );

  it("answers a stale version as a state conflict", async () => {
    const port = new FixturePort();
    port.failure = new CommunityConflictError();
    const { send } = await start(port);
    expect(
      await send(`timeline-posts/${workId}`, {
        method: "POST",
        body: withhold,
      }),
    ).toMatchObject({ status: 409, code: "STATE_CONFLICT" });
  });

  it("answers AI's write on a self-only work by its refusal, before the port", async () => {
    const port = new FixturePort();
    const { send } = await start(port, reader(true));
    expect(
      await send(`timeline-posts/${workId}`, {
        method: "POST",
        body: withhold,
        token: communityToken,
      }),
    ).toMatchObject({ status: 403, code: "SELF_ONLY_OWNER_REVIEW" });
    expect(port.calls).toEqual([]);
    // The Owner reads and writes everything.
    expect(
      (
        await send(`timeline-posts/${workId}`, {
          method: "POST",
          body: withhold,
        })
      ).status,
    ).toBe(200);
    expect(
      await send(`timeline-posts/${workId}`, {
        method: "POST",
        body: withhold,
        token: baseToken,
      }),
    ).toMatchObject({ status: 403, code: "AI_ROUTE_FORBIDDEN" });
  });
});
