import type { PayloadRequest } from "payload";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

// Issue #441: a reviewer reads every Admin area and changes nothing. These are the
// predicate, collection and endpoint gates without a database; the CMS suite drives
// the same rules through Payload's REST handler (tests/cms/admin-reviewer.test.ts).

const operator = vi.hoisted(() => vi.fn());
vi.mock("../../../apps/admin/src/community/backend", async (original) => ({
  ...(await original<Record<string, unknown>>()),
  callCommunityOperator: operator,
}));

import {
  actsAsOwner,
  canEditCatalog,
  canViewAdmin,
  catalogAccess,
  catalogReadAccess,
  catalogScopeAccess,
  CatalogRelations,
  EditorialError,
  EditorialApprovals,
  EditorialReceipts,
  isHumanOwner,
  isHumanReviewer,
  isOwner,
  isReviewerAccount,
  REVIEWER_EDITORIAL_READS,
} from "admin/editorial";
import { ArticleCollections, Articles } from "admin/editorial-content";
import { createMediaCollection } from "admin/media";
import { Users } from "admin/users";
import {
  communityOperationDefinitions,
  createCommunityEndpoints,
  REVIEWER_COMMUNITY_READS,
} from "admin/community-endpoints";
import type { OperatorMediaCall } from "admin/community-endpoints";
import { analyticsEndpoints } from "admin/analytics-endpoints";
import { createCatalogThumbnailEndpoint } from "admin/media-thumbnail-endpoint";
import { workspacePages, workspaces } from "admin/workspace-routes";
import { guardReviewerWrites } from "admin/reviewer-lock-guard";
import {
  accountRelationNames,
  guardReviewerQueries,
  readsAccountFields,
  wherePaths,
} from "admin/reviewer-query-guard";
import { reviewerServerFunctions } from "admin/reviewer-server-functions";

const formState = vi.fn(async (args: unknown) => args);
const schedulePublish = vi.fn(async () => "scheduled");
const guarded = reviewerServerFunctions({
  formState: formState as never,
  schedulePublish: schedulePublish as never,
});

const signedValue = ["signed", "value"].join("-");
// Synthetic values built at runtime, so no credential-shaped literal is tracked.
const nextPassword = ["next", "synthetic", "value"].join("-");
const mintedKey = ["minted", "synthetic"].join("-");
const session = { cookie: `theme=dark; payload-token=${signedValue}` };

const request = (
  user: Record<string, unknown> | null,
  headers: Record<string, string> = {},
  extra: Record<string, unknown> = {},
) =>
  ({
    headers: new Headers(headers),
    payload: {
      config: { cookiePrefix: "payload" },
      logger: { error: () => undefined },
    },
    t: () => "denied",
    user: user && { collection: "users", id: 12, ...user },
    ...extra,
  }) as unknown as PayloadRequest;

const reviewer = (strategy = "local-jwt") => ({
  role: "reviewer",
  _strategy: strategy,
});

const callers = {
  browserReviewer: request(reviewer(), session),
  reviewerJwtHeader: request(reviewer(), {
    ...session,
    authorization: `JWT ${signedValue}`,
  }),
  reviewerNoCookie: request(reviewer()),
  reviewerRestKey: request(reviewer("api-key"), {
    authorization: "users API-Key secret",
  }),
  reviewerMcpKey: request(reviewer("mcp-api-key")),
  reviewerConnection: request(reviewer("mcp-connection")),
  reviewerOtherCollection: request(
    { ...reviewer(), collection: "payload-mcp-api-keys" },
    session,
  ),
};
const browserOwner = request(
  { role: "owner", _strategy: "local-jwt" },
  session,
);
const automation = request({
  role: "automation",
  _strategy: "api-key",
  scopeCatalogIds: ["cat-1"],
});

describe("reviewer predicates", () => {
  it("count only a reviewer's browser session", () => {
    for (const [name, req] of Object.entries(callers))
      expect([name, isHumanReviewer(req)]).toEqual([
        name,
        name === "browserReviewer",
      ]);
    expect(isHumanReviewer(browserOwner)).toBe(false);
    expect(isHumanReviewer(automation)).toBe(false);
  });

  it("never grant Owner or automation authority to any reviewer credential", () => {
    for (const req of Object.values(callers)) {
      expect(isOwner(req)).toBe(false);
      expect(isHumanOwner(req)).toBe(false);
      expect(actsAsOwner(req)).toBe(false);
      expect(canEditCatalog(req, "cat-1")).toBe(false);
      expect(catalogScopeAccess(req)).toBe(false);
    }
  });

  it("let views and reads in for the Owner and a browser reviewer only", () => {
    expect(canViewAdmin(browserOwner)).toBe(true);
    expect(canViewAdmin(request({ role: "owner", _strategy: "api-key" }))).toBe(
      true,
    );
    expect(canViewAdmin(callers.browserReviewer)).toBe(true);
    expect(canViewAdmin(automation)).toBe(false);
    for (const [name, req] of Object.entries(callers))
      if (name !== "browserReviewer")
        expect([name, canViewAdmin(req)]).toEqual([name, false]);
  });

  it("recognise every credential on a reviewer row for refusals", () => {
    for (const [name, req] of Object.entries(callers))
      expect([name, isReviewerAccount(req)]).toEqual([
        name,
        name !== "reviewerOtherCollection",
      ]);
    expect(isReviewerAccount(browserOwner)).toBe(false);
  });
});

describe("collection access for a reviewer", () => {
  const call = (rule: unknown, req: PayloadRequest) =>
    (rule as (args: { req: PayloadRequest }) => unknown)({ req });

  it("reads Catalog records and versions, and never updates or creates them", () => {
    expect(catalogReadAccess(callers.browserReviewer)).toBe(true);
    expect(call(catalogAccess.read, callers.browserReviewer)).toBe(true);
    expect(call(catalogAccess.readVersions, callers.browserReviewer)).toBe(
      true,
    );
    expect(call(catalogAccess.update, callers.browserReviewer)).toBe(false);
    expect(call(catalogAccess.create, callers.browserReviewer)).toBe(false);
    expect((catalogAccess.delete as () => unknown)()).toBe(false);
    for (const req of [
      callers.reviewerJwtHeader,
      callers.reviewerRestKey,
      callers.reviewerMcpKey,
    ])
      expect(call(catalogAccess.read, req)).toBe(false);
    // Unchanged for the roles that already had it.
    expect(call(catalogAccess.read, automation)).toEqual({
      catalogId: { in: ["cat-1"] },
    });
    expect(call(catalogAccess.update, automation)).toEqual({
      catalogId: { in: ["cat-1"] },
    });
    expect(call(catalogAccess.update, browserOwner)).toBe(true);
  });

  it("keeps media update on its own rule, so a read grant is never an update", async () => {
    const media = createMediaCollection({
      read: ({ req }) => catalogReadAccess(req),
      update: ({ req }) => catalogScopeAccess(req),
      canWrite: canEditCatalog,
      canRegister: actsAsOwner,
      localDirectory: "/nonexistent",
    });
    const read = media.access!.read as (args: object) => Promise<unknown>;
    const update = media.access!.update as (args: object) => unknown;
    const create = media.access!.create as (args: object) => Promise<unknown>;
    expect(await read({ req: callers.browserReviewer })).toBe(true);
    expect(update({ req: callers.browserReviewer })).toBe(false);
    expect(
      await create({
        req: callers.browserReviewer,
        data: { catalogId: "cat-1" },
      }),
    ).toBe(false);
    expect(update({ req: browserOwner })).toBe(true);
  });

  it("reads Articles and Collections and writes neither", () => {
    for (const collection of [Articles, ArticleCollections]) {
      const access = collection.access!;
      expect(call(access.read, callers.browserReviewer)).toBe(true);
      expect(call(access.readVersions, callers.browserReviewer)).toBe(true);
      expect(call(access.create, callers.browserReviewer)).toBe(false);
      expect(call(access.update, callers.browserReviewer)).toBe(false);
      expect(call(access.read, callers.reviewerJwtHeader)).toBe(false);
    }
  });

  it("reads approval batches and receipts and changes neither", () => {
    for (const collection of [EditorialApprovals, EditorialReceipts]) {
      const access = collection.access!;
      expect(call(access.read, callers.browserReviewer)).toBe(true);
      expect(call(access.read, callers.reviewerJwtHeader)).toBe(false);
      expect(call(access.create, callers.browserReviewer)).toBe(false);
      expect(call(access.update, callers.browserReviewer)).toBe(false);
    }
  });

  it("reads Catalog relations and writes none; automation does neither", () => {
    const access = CatalogRelations.access!;
    expect(call(access.read, callers.browserReviewer)).toBe(true);
    for (const req of [
      callers.reviewerJwtHeader,
      callers.reviewerRestKey,
      callers.reviewerMcpKey,
      automation,
    ])
      expect(call(access.read, req)).toBe(false);
    for (const op of ["create", "update", "delete"] as const) {
      expect(call(access[op], callers.browserReviewer)).toBe(false);
      expect(call(access[op], automation)).toBe(false);
      expect(call(access[op], browserOwner)).toBe(true);
    }
  });

  it("enters the Admin, reads and updates only its own account row", () => {
    const access = Users.access!;
    expect(call(access.admin, callers.browserReviewer)).toBe(true);
    for (const req of [
      callers.reviewerJwtHeader,
      callers.reviewerNoCookie,
      callers.reviewerRestKey,
      callers.reviewerMcpKey,
      callers.reviewerConnection,
    ]) {
      expect(call(access.admin, req)).toBe(false);
      expect(call(access.read, req)).toBe(false);
      expect(call(access.update, req)).toBe(false);
    }
    expect(call(access.read, callers.browserReviewer)).toEqual({
      id: { equals: 12 },
    });
    expect(call(access.update, callers.browserReviewer)).toEqual({
      id: { equals: 12 },
    });
    expect(call(access.create, callers.browserReviewer)).toBe(false);
    expect(call(access.unlock, callers.browserReviewer)).toBe(false);
    expect((access.delete as () => unknown)()).toBe(false);
  });

  it("keeps the role and binding fields away from a reviewer", () => {
    const fields = [
      Users.fields[0],
      ...(Users.fields[1] as { fields: unknown[] }).fields,
    ] as { access: Record<"create" | "update", unknown> }[];
    for (const field of fields) {
      expect(call(field.access.create, callers.browserReviewer)).toBe(false);
      expect(call(field.access.update, callers.browserReviewer)).toBe(false);
    }
  });

  it("lets a reviewer read account fields on its own row only, never through a filter", () => {
    const named = (name: string) =>
      (Users.fields as { name?: string; fields?: unknown[] }[])
        .flatMap((field) =>
          field.fields ? (field.fields as { name?: string }[]) : [field],
        )
        .find((field) => field.name === name) as {
        access: { read: (args: object) => unknown };
      };
    for (const name of [
      "role",
      "agentPrincipal",
      "scopeCatalogIds",
      "email",
      "enableAPIKey",
      "apiKey",
    ]) {
      const read = named(name).access.read;
      expect([
        name,
        read({ req: callers.browserReviewer, doc: { id: 12 } }),
      ]).toEqual([name, true]);
      // Payload's form state passes the row as `id` and no `doc`.
      for (const id of [12, "12"])
        expect([name, read({ req: callers.browserReviewer, id })]).toEqual([
          name,
          true,
        ]);
      expect([name, read({ req: callers.browserReviewer, id: 7 })]).toEqual([
        name,
        false,
      ]);
      // A relationship filter is checked with no document.
      for (const doc of [undefined, { id: 7 }])
        for (const req of [callers.browserReviewer, callers.reviewerJwtHeader])
          expect([name, read({ req, doc })]).toEqual([name, false]);
      for (const doc of [undefined, { id: 7 }])
        expect([name, read({ req: browserOwner, doc })]).toEqual([name, true]);
      expect([name, read({ req: automation, doc: undefined })]).toEqual([
        name,
        true,
      ]);
    }
  });

  describe("the reviewer's own account change", () => {
    const hooks = Users.hooks!.beforeChange!;
    const run = async (args: Record<string, unknown>) => {
      let data = args.data as Record<string, unknown>;
      for (const hook of hooks.slice(0, 2))
        data = (await (hook as (input: object) => unknown)({
          ...args,
          data,
        })) as Record<string, unknown>;
      return data;
    };
    const ownRow = {
      id: 12,
      email: "reviewer@example.invalid",
      role: "reviewer",
      scopeCatalogIds: [],
      enableAPIKey: null,
    };

    it("accepts the Account form as Payload sends it: unchanged fields, password and confirm-password", async () => {
      await expect(
        run({
          req: callers.browserReviewer,
          operation: "update",
          originalDoc: ownRow,
          data: {
            ...ownRow,
            enableAPIKey: false,
            apiKey: null,
            password: nextPassword,
            "confirm-password": nextPassword,
          },
        }),
      ).resolves.toMatchObject({ password: nextPassword });
    });

    it("accepts the password alone, with the rest of the form unchanged", async () => {
      await expect(
        run({
          req: callers.browserReviewer,
          operation: "update",
          originalDoc: ownRow,
          data: { ...ownRow, enableAPIKey: false, password: nextPassword },
        }),
      ).resolves.toMatchObject({ password: nextPassword });
    });

    it.each([
      ["email", { email: "other@example.invalid" }, "REVIEWER_PASSWORD_ONLY"],
      ["enableAPIKey", { enableAPIKey: true }, "REVIEWER_REST_KEY_REFUSED"],
      ["apiKey", { apiKey: mintedKey }, "REVIEWER_REST_KEY_REFUSED"],
      [
        "scopeCatalogIds",
        { scopeCatalogIds: ["cat-1"] },
        "REVIEWER_PASSWORD_ONLY",
      ],
    ])("refuses a change of %s", async (_name, change, code) => {
      await expect(
        run({
          req: callers.browserReviewer,
          operation: "update",
          originalDoc: ownRow,
          data: { ...ownRow, ...change },
        }),
      ).rejects.toMatchObject({ code });
    });

    it("refuses another row and any create", async () => {
      await expect(
        run({
          req: callers.browserReviewer,
          operation: "update",
          originalDoc: { ...ownRow, id: 7, role: "owner" },
          data: { password: nextPassword },
        }),
      ).rejects.toBeInstanceOf(EditorialError);
      await expect(
        run({
          req: callers.browserReviewer,
          operation: "create",
          data: { email: "new@example.invalid", role: "reviewer" },
        }),
      ).rejects.toBeInstanceOf(EditorialError);
    });

    it("refuses an enabled REST key on a reviewer row, whoever saves it", async () => {
      for (const [originalDoc, data] of [
        [undefined, { role: "reviewer", enableAPIKey: true }],
        [{ role: "automation", enableAPIKey: true }, { role: "reviewer" }],
      ] as const)
        await expect(
          run({
            req: browserOwner,
            operation: originalDoc ? "update" : "create",
            originalDoc,
            data,
          }),
        ).rejects.toMatchObject({ code: "REVIEWER_REST_KEY_REFUSED" });
      // Payload accepts a key by its index alone, ticked or not.
      for (const [originalDoc, data] of [
        [{ role: "reviewer", id: 12 }, { apiKey: mintedKey }],
        [{ role: "automation", apiKey: mintedKey }, { role: "reviewer" }],
      ] as const)
        await expect(
          run({ req: browserOwner, operation: "update", originalDoc, data }),
        ).rejects.toMatchObject({ code: "REVIEWER_REST_KEY_REFUSED" });
      await expect(
        run({
          req: browserOwner,
          operation: "update",
          originalDoc: { role: "automation", enableAPIKey: true },
          data: { role: "reviewer", enableAPIKey: false, apiKey: null },
        }),
      ).resolves.toMatchObject({ role: "reviewer" });
    });

    it("ends a reviewer's open sessions when the Owner changes its password or role", async () => {
      const end = hooks[2] as (input: object) => Record<string, unknown>;
      const other = { id: 30, role: "reviewer" };
      expect(
        end({
          req: browserOwner,
          operation: "update",
          originalDoc: other,
          data: { password: nextPassword },
        }),
      ).toMatchObject({ sessions: [] });
      expect(
        end({
          req: browserOwner,
          operation: "update",
          originalDoc: other,
          data: { role: "automation" },
        }),
      ).toMatchObject({ sessions: [] });
      // Saving the form unchanged, the reviewer's own change, and other roles keep
      // their sessions.
      for (const [req, originalDoc, data] of [
        [browserOwner, other, { role: "reviewer", email: "x@example.invalid" }],
        [callers.browserReviewer, ownRow, { password: nextPassword }],
        [
          browserOwner,
          { id: 31, role: "automation" },
          { password: nextPassword },
        ],
      ] as const)
        expect(
          end({ req, operation: "update", originalDoc, data }),
        ).not.toHaveProperty("sessions");
    });

    it("shows a reviewer no other account, even on lookups that skip access", () => {
      const hide = Users.hooks!.afterRead![0] as (input: object) => unknown;
      const owner = { id: 7, email: "owner@example.invalid", role: "owner" };
      expect(hide({ req: callers.browserReviewer, doc: owner })).toEqual({
        id: 7,
      });
      expect(hide({ req: callers.reviewerJwtHeader, doc: owner })).toEqual({
        id: 7,
      });
      expect(hide({ req: callers.browserReviewer, doc: ownRow })).toBe(ownRow);
      expect(hide({ req: browserOwner, doc: owner })).toBe(owner);
    });
  });
});

describe("community routes for a reviewer", () => {
  const userA = `user-${"a".repeat(32)}`;
  const userB = `user-${"b".repeat(32)}`;
  const bodyFor = (name: string): unknown =>
    name === "read-dm-conversation"
      ? { id: `dm-${"a".repeat(32)}`, purpose: "  核对举报  " }
      : name === "lookup-dm-conversation"
        ? { userIds: [userA, userB], purpose: "核对举报" }
        : {};
  const post = (req: PayloadRequest, name: string) =>
    Object.assign(req, {
      routeParams: {},
      json: async () => bodyFor(name),
    }) as PayloadRequest;

  it("names only reads, each a defined route", () => {
    const defined = new Set(Object.keys(communityOperationDefinitions));
    for (const name of REVIEWER_COMMUNITY_READS)
      expect([name, defined.has(name)]).toEqual([name, true]);
    // Exactly every read the Owner route has, and nothing else.
    expect([...REVIEWER_COMMUNITY_READS].sort()).toEqual(
      [
        ...Object.keys(communityOperationDefinitions).filter((name) =>
          name.startsWith("read-"),
        ),
        "lookup-dm-conversation",
      ].sort(),
    );
  });

  it("refuses every other route before any Backend call, and allows the reads", async () => {
    const call = vi.fn<(...args: unknown[]) => Promise<unknown>>(
      async () => ({}),
    );
    const endpoints = createCommunityEndpoints(call as never);
    for (const endpoint of endpoints.filter((item) => item.method === "post")) {
      const name = endpoint.path.replace("/community-moderation/", "");
      call.mockClear();
      const response = await endpoint.handler(
        post(request(reviewer(), session), name),
      );
      if (REVIEWER_COMMUNITY_READS.has(name)) {
        expect([name, response.status]).not.toEqual([name, 403]);
      } else {
        expect([name, response.status]).toEqual([name, 403]);
        expect([name, (await response.json()).error.code]).toEqual([
          name,
          "REVIEWER_READ_ONLY",
        ]);
        expect([name, call.mock.calls.length]).toEqual([name, 0]);
      }
    }
  });

  it("refuses a reviewer token sent in a header on every route", async () => {
    const call = vi.fn<(...args: unknown[]) => Promise<unknown>>(
      async () => ({}),
    );
    for (const endpoint of createCommunityEndpoints(call as never)) {
      const response = await endpoint.handler(
        Object.assign(callers.reviewerJwtHeader, {
          routeParams: {},
          json: async () => ({}),
          url: "http://localhost/api/x",
        }) as PayloadRequest,
      );
      expect([endpoint.path, response.status]).toEqual([endpoint.path, 403]);
    }
    expect(call).not.toHaveBeenCalled();
  });

  it("names the reviewer in a DM read's audit purpose", async () => {
    const call = vi.fn<(...args: unknown[]) => Promise<unknown>>(
      async () => ({}),
    );
    const endpoints = createCommunityEndpoints(call as never);
    for (const name of ["read-dm-conversation", "lookup-dm-conversation"]) {
      call.mockClear();
      const endpoint = endpoints.find(
        (item) => item.path === `/community-moderation/${name}`,
      )!;
      await endpoint.handler(post(request(reviewer(), session), name));
      expect(call).toHaveBeenCalledTimes(1);
      expect(call.mock.calls[0]).toEqual([
        "POST",
        expect.stringMatching(/^messages\//u),
        expect.objectContaining({ purpose: "审核员 #12：核对举报" }),
      ]);
    }
    // The Owner's purpose is forwarded as typed.
    call.mockClear();
    await endpoints
      .find(
        (item) => item.path === "/community-moderation/lookup-dm-conversation",
      )!
      .handler(post(browserOwner, "lookup-dm-conversation"));
    expect(call.mock.calls[0]?.[2]).toEqual(
      expect.objectContaining({ purpose: "核对举报" }),
    );
  });

  it("does not let an empty purpose through on the strength of the prefix", async () => {
    const call = vi.fn<(...args: unknown[]) => Promise<unknown>>(
      async () => ({}),
    );
    const endpoint = createCommunityEndpoints(call as never).find(
      (item) => item.path === "/community-moderation/lookup-dm-conversation",
    )!;
    const response = await endpoint.handler(
      Object.assign(request(reviewer(), session), {
        json: async () => ({ userIds: [userA, userB], purpose: "   " }),
      }) as PayloadRequest,
    );
    expect(response.status).toBe(400);
    expect(call).not.toHaveBeenCalled();
  });

  it("opens the read-only media relays to a browser reviewer", async () => {
    const open = vi.fn<OperatorMediaCall>(async () => {
      throw new Error("stub");
    });
    const relays = createCommunityEndpoints(undefined, open, open).filter(
      (item) => item.method === "get",
    );
    expect(relays).toHaveLength(5);
    for (const relay of relays) {
      open.mockClear();
      const response = await relay.handler(
        Object.assign(request(reviewer(), session), {
          routeParams: {},
          url: "http://localhost/api/x",
        }) as PayloadRequest,
      );
      expect([relay.path, response.status]).not.toEqual([relay.path, 403]);
    }
  });
});

describe("editorial routes for a reviewer", () => {
  it("allows only the two batch review reads", () => {
    expect([...REVIEWER_EDITORIAL_READS].sort()).toEqual([
      "owner-drafts",
      "owner-history",
    ]);
  });
});

describe("analytics and thumbnails for a reviewer", () => {
  beforeEach(() => {
    operator.mockReset();
  });
  afterEach(() => vi.unstubAllEnvs());
  const endpoint = (path: string) =>
    analyticsEndpoints.find((item) => item.path === path)!;
  const reviewerRequest = (path: string) =>
    request(reviewer(), session, {
      url: `https://catalog.example.invalid/api${path}`,
    });

  it("reads status and IP records, and never sets a device exclusion", async () => {
    operator.mockImplementation(async () => {
      throw new Error("stub");
    });
    for (const path of ["/analytics/status", "/analytics/ips"]) {
      const response = await endpoint(path).handler(reviewerRequest(path));
      expect([path, response.status]).toEqual([path, 503]);
    }
    expect(operator).toHaveBeenCalledTimes(2);
    // Same origin, so only the role can refuse it.
    const exclusion = await endpoint("/analytics/exclude-device").handler(
      request(
        reviewer(),
        { ...session, origin: "https://catalog.example.invalid" },
        { url: "https://catalog.example.invalid/api/analytics/exclude-device" },
      ),
    );
    expect(exclusion.status).toBe(403);
    expect(await exclusion.json()).toEqual({ error: "OWNER_ONLY" });
    expect(exclusion.headers.get("set-cookie")).toBeNull();
    operator.mockClear();
    const header = await endpoint("/analytics/ips").handler(
      request(
        reviewer(),
        { authorization: `JWT ${signedValue}` },
        {
          url: "https://catalog.example.invalid/api/analytics/ips",
        },
      ),
    );
    expect(header.status).toBe(403);
    expect(operator).not.toHaveBeenCalled();
  });

  it("serves Catalog thumbnails to a browser reviewer only", async () => {
    const open = vi.fn<OperatorMediaCall>(async () => ({
      status: 200,
      contentType: "image/webp",
      contentLength: "1",
      contentRange: null,
      acceptsRanges: false,
      body: new ReadableStream({
        start(c) {
          c.enqueue(new Uint8Array([1]));
          c.close();
        },
      }),
    }));
    const query = new URLSearchParams({
      mediaId: "synthetic-small-image",
      objectKey: `editorial/${"a".repeat(64)}/${"b".repeat(64)}-${"c".repeat(64)}.jpg`,
      sourceSha256: "c".repeat(64),
    });
    const url = `https://catalog.example.invalid/api/catalog-media-thumbnail?${query}`;
    const handler = createCatalogThumbnailEndpoint(open).handler;
    const extra = { url, signal: new AbortController().signal };
    expect((await handler(request(reviewer(), session, extra))).status).toBe(
      200,
    );
    expect(
      (
        await handler(
          request(reviewer(), { authorization: `JWT ${signedValue}` }, extra),
        )
      ).status,
    ).toBe(403);
    expect(open).toHaveBeenCalledTimes(1);
  });
});

describe("reviewer navigation", () => {
  it("leaves out exactly the Owner-only pages", () => {
    const all = workspaces.flatMap((workspace) =>
      workspacePages(workspace, true, true).map((page) => page.href),
    );
    const seen = workspaces.flatMap((workspace) =>
      workspacePages(workspace, true, true, true).map((page) => page.href),
    );
    expect(all.filter((href) => !seen.includes(href)).sort()).toEqual(
      [
        "/admin/agent-connections",
        "/admin/collections/mcp-audit-events",
        "/admin/collections/payload-mcp-api-keys",
        "/admin/collections/users",
        "/admin/community-moderation/agent-operations",
        "/admin/mcp-control",
      ].sort(),
    );
    for (const workspace of workspaces)
      expect([
        workspace.id,
        workspacePages(workspace, true, true, true).length > 0,
      ]).toEqual([workspace.id, true]);
  });
});

describe("reviewer write guards outside collection access", () => {
  it("refuses a reviewer's document locks and leaves everyone else's rule alone", () => {
    const original = vi.fn(() => true);
    const locks = {
      slug: "payload-locked-documents",
      access: { create: original, update: original, delete: original },
    };
    guardReviewerWrites({ collections: [locks] } as never);
    for (const operation of ["create", "update", "delete"] as const) {
      const rule = locks.access[operation] as unknown as (args: {
        req: PayloadRequest;
      }) => unknown;
      for (const req of Object.values(callers).slice(0, 6))
        expect(rule({ req })).toBe(false);
      expect(rule({ req: browserOwner })).toBe(true);
      expect(rule({ req: automation })).toBe(true);
    }
  });

  it("keeps a reviewer's preference updates on its own rows", () => {
    const preferences = {
      slug: "payload-preferences",
      access: {} as Record<string, unknown>,
    };
    guardReviewerWrites({ collections: [preferences] } as never);
    const update = preferences.access.update as (args: {
      req: PayloadRequest;
    }) => unknown;
    expect(update({ req: callers.browserReviewer })).toEqual({
      and: [
        { "user.value": { equals: 12 } },
        { "user.relationTo": { equals: "users" } },
      ],
    });
    // Unchanged for everyone else: Payload's default, any signed-in account.
    expect(update({ req: browserOwner })).toBe(true);
    expect(update({ req: request(null) })).toBe(false);
  });

  it("builds a reviewer's form state without taking or touching a lock", async () => {
    const args = {
      req: callers.browserReviewer,
      returnLockStatus: true,
      updateLastEdited: true,
    };
    await guarded["form-state"](args as never);
    expect(formState).toHaveBeenLastCalledWith(
      expect.objectContaining({
        returnLockStatus: false,
        updateLastEdited: false,
      }),
    );
    await guarded["form-state"]({ ...args, req: browserOwner } as never);
    expect(formState).toHaveBeenLastCalledWith(
      expect.objectContaining({
        returnLockStatus: true,
        updateLastEdited: true,
      }),
    );
  });

  it("is wired where Payload reads it: the Admin layout and the config", async () => {
    const { readFile } = await import("node:fs/promises");
    const admin = new URL("../../../apps/admin/", import.meta.url);
    const layout = await readFile(
      new URL("app/(payload)/layout.tsx", admin),
      "utf8",
    );
    expect(layout).toMatch(
      /reviewerServerFunctions\(\{\s*formState: buildFormStateHandler as ServerFunction,\s*schedulePublish: schedulePublishHandler as ServerFunction,?\s*\}\)/u,
    );
    expect(layout).toMatch(/handleServerFunctions\(\{[^}]*serverFunctions,/u);
    const config = await readFile(new URL("payload.config.ts", admin), "utf8");
    expect(config.trimEnd()).toMatch(
      /\}\)\s*\.then\(guardReviewerWrites\)\s*\.then\(guardReviewerQueries\);$/u,
    );
  });

  it("schedules nothing for a reviewer", async () => {
    expect(() =>
      guarded["schedule-publish"]({ req: callers.browserReviewer } as never),
    ).toThrow("REVIEWER_READ_ONLY");
    expect(schedulePublish).not.toHaveBeenCalled();
    await guarded["schedule-publish"]({ req: browserOwner } as never);
    expect(schedulePublish).toHaveBeenCalledTimes(1);
  });
});

describe("reviewer queries that would read an account", () => {
  const relations = new Set(["lastEditedBy", "actor", "approvedBy", "user"]);

  it("finds every account relation, nested ones included", () => {
    const found = accountRelationNames({
      collections: [
        {
          fields: [
            { name: "lastEditedBy", type: "relationship", relationTo: "users" },
            { name: "catalog", type: "relationship", relationTo: "catalogs" },
            {
              type: "collapsible",
              fields: [
                {
                  name: "items",
                  type: "array",
                  fields: [
                    {
                      name: "owner",
                      type: "relationship",
                      relationTo: ["users", "catalogs"],
                    },
                  ],
                },
              ],
            },
            {
              type: "tabs",
              tabs: [
                {
                  fields: [
                    { name: "actor", type: "upload", relationTo: "users" },
                  ],
                },
              ],
            },
          ],
        },
      ],
      globals: [],
    } as never);
    expect([...found].sort()).toEqual(["actor", "lastEditedBy", "owner"]);
  });

  it("reads every path a where names, through and/or and nested objects", () => {
    expect(
      wherePaths({
        title: { like: "x" },
        or: [
          { "approvedBy.updatedAt": { greater_than: "2000-01-01" } },
          { and: [{ actor: { email: { like: "a" } } }] },
        ],
      }).sort(),
    ).toEqual(["actor.email", "approvedBy.updatedAt", "title"]);
    // Payload reads the conjunctions in any case and applies them.
    expect(
      wherePaths({
        AND: [{ "lastEditedBy.updatedAt": { greater_than: "2000-01-01" } }],
        Or: [{ OR: [{ lastEditedBy__createdAt: { less_than: "2021" } }] }],
        aNd: [{ and: [{ "actor.updatedAt": { exists: true } }] }],
      }).sort(),
    ).toEqual([
      "actor.updatedAt",
      "lastEditedBy.updatedAt",
      "lastEditedBy__createdAt",
    ]);
  });

  it.each([
    "lastEditedBy.apiKeyIndex",
    "-lastEditedBy.lockUntil",
    "lastEditedBy__resetPasswordToken",
    "version.lastEditedBy.hash",
    "items.catalog.lastEditedBy.email",
    "actor.createdAt",
    "approvedBy.updatedAt",
    "user.value.lockUntil",
    "lastEditedBy.id.apiKeyIndex",
  ])("refuses %s", (path) => {
    expect(readsAccountFields(path, relations)).toBe(true);
  });

  it.each([
    "lastEditedBy",
    "lastEditedBy.id",
    "-updatedAt",
    "title",
    "user.value",
    "user.relationTo",
    "version.title",
  ])("allows %s", (path) => {
    expect(readsAccountFields(path, relations)).toBe(false);
  });

  it("refuses a reviewer's own query, any credential, and leaves the rest alone", () => {
    const collection = {
      slug: "catalogs",
      fields: [
        { name: "lastEditedBy", type: "relationship", relationTo: "users" },
      ],
      hooks: { beforeOperation: [] as unknown[] },
    };
    guardReviewerQueries({ collections: [collection], globals: [] } as never);
    const guard = collection.hooks.beforeOperation[0] as (input: {
      args: Record<string, unknown>;
      req: PayloadRequest;
    }) => unknown;
    for (const args of [
      { sort: "lastEditedBy.apiKeyIndex" },
      { sort: ["title", "-lastEditedBy.lockUntil"] },
      { sort: "title,lastEditedBy.hash" },
      { where: { or: [{ "lastEditedBy.updatedAt": { exists: true } }] } },
      { where: { AND: [{ "lastEditedBy.updatedAt": { exists: true } }] } },
      { where: { Or: [{ "lastEditedBy.createdAt": { less_than: "2021" } }] } },
      { field: "lastEditedBy.email" },
      { joins: { relations: { sort: "lastEditedBy.lockUntil" } } },
      {
        joins: {
          relations: { where: { "lastEditedBy.email": { like: "a" } } },
        },
      },
    ])
      for (const req of [callers.browserReviewer, callers.reviewerJwtHeader])
        expect(() => guard({ args, req })).toThrow(
          expect.objectContaining({
            // The Admin list view tolerates exactly this error by name.
            name: "QueryError",
            status: 400,
            message: expect.stringContaining("REVIEWER_QUERY_REFUSED"),
          }),
        );
    const allowed = {
      sort: "-updatedAt",
      where: { lastEditedBy: { equals: 7 } },
    };
    expect(guard({ args: allowed, req: callers.browserReviewer })).toBe(
      allowed,
    );
    // Payload's internal lookups that skip access, and every other role.
    const internal = { sort: "lastEditedBy.email", overrideAccess: true };
    expect(guard({ args: internal, req: callers.browserReviewer })).toBe(
      internal,
    );
    const owner = { sort: "lastEditedBy.apiKeyIndex" };
    expect(guard({ args: owner, req: browserOwner })).toBe(owner);
  });
});
