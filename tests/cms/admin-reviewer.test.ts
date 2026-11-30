import { randomBytes, randomUUID } from "node:crypto";

import { afterAll, beforeAll, describe, expect, it } from "vitest";
import {
  createLocalReq,
  getPayload,
  handleEndpoints,
  type Payload,
  type SanitizedConfig,
  type TypedUser,
} from "payload";

import {
  editorialOperationDefinitions,
  REVIEWER_EDITORIAL_READS,
  saveDraft,
} from "admin/editorial";
import { saveArticleDraft } from "admin/editorial-content";

import { syntheticCatalogDraft } from "./admin-mcp-wire.js";

// Issue #441, Behavior Matrix: a reviewer signs in with a browser, reads Catalog
// drafts, versions, the preview, articles, approvals and receipts, changes its own
// password and nothing else, and leaves no lock or receipt behind. Driven through
// Payload's real REST handler on the synthetic database.

if (process.env.CMS_ENVIRONMENT !== "synthetic")
  throw new Error("SYNTHETIC_CMS_TARGET_REQUIRED");

const run = randomUUID();
const email = (name: string) => `${name}-${run}@example.invalid`;
const password = randomBytes(24).toString("hex");

let config: SanitizedConfig;
let payload: Payload;
let owner: TypedUser;
let reviewer: TypedUser;
let reviewerToken: string;
let ownerToken: string;
let baseline: Record<string, number>;
let draftId: number | string;
let draftRevision: number;
let articleId: number | string;

const call = (
  route: string,
  init: { method?: string; headers?: HeadersInit; body?: unknown } = {},
) =>
  handleEndpoints({
    config,
    request: new Request(`http://localhost/api/${route}`, {
      method: init.method ?? "GET",
      headers: {
        ...(init.body === undefined
          ? {}
          : { "content-type": "application/json" }),
        ...Object.fromEntries(new Headers(init.headers)),
      },
      ...(init.body === undefined ? {} : { body: JSON.stringify(init.body) }),
    }),
  });

const login = async (account: string, secret = password) => {
  const response = await call("users/login", {
    method: "POST",
    body: { email: account, password: secret },
  });
  expect(response.status).toBe(200);
  return ((await response.json()) as { token: string }).token;
};

const browser = () => ({ cookie: `payload-token=${reviewerToken}` });
const ownerBrowser = () => ({ cookie: `payload-token=${ownerToken}` });
const header = () => ({ authorization: `JWT ${reviewerToken}` });

/**
 * Payload's /api/access answer is sanitized: a granted operation is `true` or
 * `{ permission: true }`, a whole entity may collapse to `true`, and anything
 * refused is left out.
 */
const granted = (entity: unknown, op: string): boolean => {
  if (entity === true) return true;
  if (!entity || typeof entity !== "object") return false;
  const value = (entity as Record<string, unknown>)[op];
  return (
    value === true ||
    (typeof value === "object" &&
      value !== null &&
      (value as { permission?: unknown }).permission === true)
  );
};

const count = async (collection: string) =>
  (
    await payload.count({
      collection: collection as never,
      overrideAccess: true,
    })
  ).totalDocs;

const ledger = async () => ({
  locks: await count("payload-locked-documents"),
  receipts: await count("editorial-receipts"),
  approvals: await count("editorial-approvals"),
  catalogs: await count("catalogs"),
});

beforeAll(async () => {
  config = await (await import("admin/config")).default;
  payload = await getPayload({ config });
  const account = (name: string, role: string) =>
    payload.create({
      collection: "users",
      overrideAccess: true,
      data: {
        email: email(name),
        password,
        role: role as never,
        scopeCatalogIds: [],
      },
    });
  owner = { ...(await account("owner", "owner")), collection: "users" };
  reviewer = {
    ...(await account("reviewer", "reviewer")),
    collection: "users",
  };
  reviewerToken = await login(email("reviewer"));
  const ownerReq = await createLocalReq({ user: owner }, payload);
  const draft = await saveDraft(ownerReq, {
    idempotencyKey: `${run}:reviewer-draft`,
    content: syntheticCatalogDraft(`reviewer-${run}`, `reviewer-source-${run}`),
  });
  draftId = draft.id;
  draftRevision = draft.revision;
  const article = await saveArticleDraft(
    await createLocalReq({ user: owner }, payload),
    {
      idempotencyKey: `${run}:reviewer-article`,
      content: {
        presentation: "news",
        title: `Synthetic reviewer article ${run}`,
        summary: "Synthetic summary",
        section: "Synthetic",
        byline: "Synthetic",
        sections: [{ body: "Synthetic body" }],
        citations: [],
      },
    },
  );
  articleId = article.id;
  ownerToken = await login(email("owner"));
  // Counted before a reviewer opens anything: every read below is inside it.
  baseline = await ledger();
});

afterAll(async () => {
  await payload?.db?.destroy?.();
});

describe("a reviewer's permissions", () => {
  it("enters the Admin and reads, and may write nothing but its own row", async () => {
    const response = await call("access", { headers: browser() });
    expect(response.status).toBe(200);
    const access = (await response.json()) as {
      canAccessAdmin?: boolean;
      collections?: Record<string, unknown>;
      globals?: Record<string, unknown>;
    };
    expect(access.canAccessAdmin).toBe(true);
    const can = (slug: string, op: string) =>
      granted(access.collections?.[slug], op);
    for (const slug of [
      "catalogs",
      "media",
      "articles",
      "article-collections",
      "editorial-approvals",
      "editorial-article-approvals",
      "editorial-receipts",
    ]) {
      expect([slug, "read", can(slug, "read")]).toEqual([slug, "read", true]);
      for (const op of ["create", "update", "delete"])
        expect([slug, op, can(slug, op)]).toEqual([slug, op, false]);
    }
    for (const slug of ["payload-mcp-api-keys", "mcp-audit-events"])
      for (const op of ["read", "create", "update", "delete"])
        expect([slug, op, can(slug, op)]).toEqual([slug, op, false]);
    expect(can("users", "create")).toBe(false);
    expect(can("users", "unlock")).toBe(false);
    for (const op of ["read", "update"])
      expect(granted(access.globals?.["mcp-control"], op)).toBe(false);
  });

  it("grants nothing to the same token sent in a header", async () => {
    const response = await call("access", { headers: header() });
    expect(
      ((await response.json()) as { canAccessAdmin?: boolean })
        .canAccessAdmin ?? false,
    ).toBe(false);
    for (const route of [
      "catalogs?draft=true",
      "media",
      "articles",
      "editorial-receipts",
    ])
      expect([
        route,
        (await call(route, { headers: header() })).status,
      ]).toEqual([route, 403]);
    const preview = await call(`editorial/preview/${draftId}`, {
      headers: header(),
    });
    expect(preview.status).toBe(403);
  });
});

describe("what a reviewer reads", () => {
  it("lists drafts and opens one with its versions", async () => {
    const list = await call("catalogs?draft=true&limit=100", {
      headers: browser(),
    });
    expect(list.status).toBe(200);
    const ids = ((await list.json()) as { docs: { id: unknown }[] }).docs.map(
      ({ id }) => id,
    );
    expect(ids).toContain(draftId);
    const one = await call(`catalogs/${draftId}?draft=true`, {
      headers: browser(),
    });
    expect(one.status).toBe(200);
    expect(((await one.json()) as { title: string }).title).toBe(
      "Synthetic record",
    );
    const versions = await call(
      `catalogs/versions?where[parent][equals]=${draftId}`,
      { headers: browser() },
    );
    expect(versions.status).toBe(200);
    expect(
      ((await versions.json()) as { totalDocs: number }).totalDocs,
    ).toBeGreaterThan(0);
  });

  it("opens the draft preview", async () => {
    const response = await call(`editorial/preview/${draftId}`, {
      headers: browser(),
    });
    expect(response.status).toBe(200);
    expect(((await response.json()) as { title: string }).title).toBe(
      "Synthetic record",
    );
    expect(response.headers.get("cache-control")).toContain("no-store");
  });

  it("reads media, articles, approvals and receipts", async () => {
    for (const route of [
      "media",
      "articles?draft=true",
      "article-collections",
      "editorial-approvals",
      "editorial-article-approvals",
      "editorial-receipts",
    ])
      expect([
        route,
        (await call(route, { headers: browser() })).status,
      ]).toEqual([route, 200]);
  });

  it("reads the batch review pages and no other editorial route", async () => {
    const post = (name: string, body: unknown) =>
      call(`editorial/${name}`, {
        method: "POST",
        headers: browser(),
        body,
      });
    const drafts = await post("owner-drafts", { page: 1, pageSize: 20 });
    expect(drafts.status).toBe(200);
    // Accounts are for approving, which a reviewer cannot do.
    expect(
      ((await drafts.json()) as { result: { automationUsers: unknown[] } })
        .result.automationUsers,
    ).toEqual([]);
    expect((await post("owner-history", { id: draftId, page: 1 })).status).toBe(
      200,
    );
    // Every other route in the registry, so a new one is covered as it lands.
    const others = Object.keys(editorialOperationDefinitions).filter(
      (name) => !REVIEWER_EDITORIAL_READS.has(name),
    );
    expect(others.length).toBeGreaterThan(10);
    for (const name of others)
      expect([name, (await post(name, { id: draftId })).status]).toEqual([
        name,
        403,
      ]);
  });

  it("reads its own account and no other", async () => {
    const me = await call("users/me", { headers: browser() });
    expect(me.status).toBe(200);
    const body = (await me.json()) as { user: Record<string, unknown> };
    expect(body.user.id).toBe(reviewer.id);
    // Its own fields stay readable, which the Account page needs.
    expect(body.user.email).toBe(email("reviewer"));
    expect(body.user.role).toBe("reviewer");
    expect(body.user.apiKey ?? null).toBeNull();
    const list = await call("users?limit=100", { headers: browser() });
    expect(list.status).toBe(200);
    expect(
      ((await list.json()) as { docs: { id: unknown }[] }).docs.map(
        ({ id }) => id,
      ),
    ).toEqual([reviewer.id]);
    expect(
      [403, 404].includes(
        (await call(`users/${owner.id}`, { headers: browser() })).status,
      ),
    ).toBe(true);
    for (const route of ["payload-mcp-api-keys", "mcp-audit-events"])
      expect([
        route,
        (await call(route, { headers: browser() })).status,
      ]).toEqual([route, 403]);
  });
});

describe("other accounts behind a relationship", () => {
  // I7: a filter through a relationship to users is answered by row counts, so
  // an allowed path would give away another account's fields one character at a
  // time. Each probe works for the Owner (control) and is refused for a reviewer.
  const prefix = () => email("owner").slice(0, 6);
  const probes = () => [
    `catalogs?draft=true&depth=0&where[lastEditedBy.email][like]=${prefix()}`,
    `catalogs/count?draft=true&where[lastEditedBy.role][equals]=owner`,
    `catalogs/versions?depth=0&where[version.lastEditedBy.email][like]=${prefix()}`,
    `articles?draft=true&depth=0&where[lastEditedBy.email][like]=${prefix()}`,
    `editorial-receipts?depth=0&where[actor.email][like]=${prefix()}`,
    `editorial-receipts/count?where[actor.role][equals]=owner`,
    `editorial-approvals?depth=0&where[approvedBy.email][exists]=true`,
    `editorial-approvals?depth=0&where[automationUser.enableAPIKey][equals]=true`,
    `payload-locked-documents?depth=0&where[user.email][like]=${prefix()}`,
    `users?where[email][like]=${prefix()}`,
    `users?where[role][equals]=owner`,
  ];

  it("answers the Owner, so each probe would leak if it were allowed", async () => {
    const found = await call(
      `catalogs?draft=true&depth=0&where[lastEditedBy.email][equals]=${email("owner")}`,
      { headers: ownerBrowser() },
    );
    expect(found.status).toBe(200);
    expect(
      ((await found.json()) as { totalDocs: number }).totalDocs,
    ).toBeGreaterThan(0);
  });

  it("refuses every such filter for a reviewer", async () => {
    for (const route of probes()) {
      const response = await call(route, { headers: browser() });
      expect([route, response.status >= 400]).toEqual([route, true]);
    }
  });
});

describe("what a reviewer cannot change", () => {
  it("writes nothing anywhere, and leaves no lock or receipt", async () => {
    const version = (
      await payload.findVersions({
        collection: "catalogs",
        where: { parent: { equals: draftId } },
        limit: 1,
        overrideAccess: true,
      })
    ).docs[0]!;
    const attempts: [string, string, unknown][] = [
      ["POST", "catalogs", syntheticCatalogDraft(`r2-${run}`, `rs2-${run}`)],
      ["PATCH", `catalogs/${draftId}?draft=true`, { title: "changed" }],
      [
        "PATCH",
        `catalogs/${draftId}?draft=true&autosave=true`,
        { title: "changed" },
      ],
      ["PATCH", `catalogs/${draftId}`, { _status: "published" }],
      ["POST", `catalogs/${draftId}/duplicate`, {}],
      ["POST", `catalogs/versions/${version.id}`, {}],
      ["DELETE", `catalogs/${draftId}`, undefined],
      ["POST", "media", { catalogId: `reviewer-${run}`, alt: "x" }],
      ["POST", "articles", { title: "x" }],
      ["POST", "editorial-approvals", { label: "x", items: [] }],
      ["POST", "users", { email: email("new"), password, role: "owner" }],
      ["PATCH", `users/${owner.id}`, { email: email("taken") }],
      ["POST", "users/unlock", { email: email("owner") }],
      ["POST", "payload-mcp-api-keys", { user: reviewer.id, label: "x" }],
      ["POST", "globals/mcp-control", { paused: true }],
      [
        "POST",
        "payload-locked-documents",
        {
          document: { relationTo: "catalogs", value: draftId },
          user: { relationTo: "users", value: reviewer.id },
        },
      ],
    ];
    for (const [method, route, body] of attempts) {
      const response = await call(route, {
        method,
        headers: browser(),
        body,
      });
      expect([method, route, response.status < 400]).toEqual([
        method,
        route,
        false,
      ]);
    }
    // Since before the reads: browsing drafts, versions, the preview and the batch
    // review pages, then every refused write, left nothing behind.
    expect(await ledger()).toEqual(baseline);
    const draft = await payload.findByID({
      collection: "catalogs",
      id: draftId,
      draft: true,
      overrideAccess: true,
    });
    expect(draft.title).toBe("Synthetic record");
    expect(draft.revision).toBe(draftRevision);
    expect(draft._status).not.toBe("published");
  });

  it("creates no media row, whatever the upload says", async () => {
    // The media hooks check the input before Payload checks access, so a bare
    // body is refused by them; the create rule itself is unit-tested
    // (reviewer-access.test.ts). Either way nothing is stored.
    const before = await count("media");
    const response = await call("media", {
      method: "POST",
      headers: browser(),
      body: { catalogId: `reviewer-${run}`, alt: "x" },
    });
    expect([400, 403]).toContain(response.status);
    expect(await count("media")).toBe(before);
  });

  it("cannot move or drop someone else's lock", async () => {
    const lock = await payload.create({
      collection: "payload-locked-documents",
      overrideAccess: true,
      data: {
        document: { relationTo: "catalogs", value: draftId },
        user: { relationTo: "users", value: owner.id },
      } as never,
    });
    try {
      for (const method of ["PATCH", "DELETE"]) {
        const response = await call(`payload-locked-documents/${lock.id}`, {
          method,
          headers: browser(),
          body:
            method === "PATCH"
              ? { user: { relationTo: "users", value: reviewer.id } }
              : undefined,
        });
        expect([method, response.status < 400]).toEqual([method, false]);
      }
      const kept = await payload.findByID({
        collection: "payload-locked-documents",
        id: lock.id,
        overrideAccess: true,
        depth: 0,
      });
      expect((kept.user as { value: unknown }).value).toBe(owner.id);
    } finally {
      await payload.delete({
        collection: "payload-locked-documents",
        id: lock.id,
        overrideAccess: true,
      });
    }
  });

  it("accepts the Account page form exactly as the Admin sends it", async () => {
    const row = await payload.findByID({
      collection: "users",
      id: reviewer.id,
      overrideAccess: true,
    });
    const response = await call(`users/${reviewer.id}`, {
      method: "PATCH",
      headers: browser(),
      body: {
        email: row.email,
        role: row.role,
        agentPrincipal: row.agentPrincipal ?? null,
        scopeCatalogIds: row.scopeCatalogIds,
        enableAPIKey: false,
        apiKey: null,
        password,
        "confirm-password": password,
      },
    });
    expect(response.status).toBe(200);
    reviewerToken = await login(email("reviewer"));
  });

  it("changes its own password and nothing else on its row", async () => {
    const refused = [
      { email: email("renamed") },
      { enableAPIKey: true },
      { apiKey: randomBytes(16).toString("hex"), enableAPIKey: true },
    ];
    for (const body of refused) {
      const response = await call(`users/${reviewer.id}`, {
        method: "PATCH",
        headers: browser(),
        body,
      });
      expect([body, response.status < 400]).toEqual([body, false]);
    }
    // Field access drops a role change silently, as for every non-Owner.
    await call(`users/${reviewer.id}`, {
      method: "PATCH",
      headers: browser(),
      body: { role: "owner" },
    });
    const row = await payload.findByID({
      collection: "users",
      id: reviewer.id,
      overrideAccess: true,
    });
    expect(row.role).toBe("reviewer");
    expect(row.email).toBe(email("reviewer"));
    expect(row.enableAPIKey ?? false).toBe(false);

    const next = randomBytes(24).toString("hex");
    const changed = await call(`users/${reviewer.id}`, {
      method: "PATCH",
      headers: browser(),
      body: { password: next },
    });
    expect(changed.status).toBe(200);
    reviewerToken = await login(email("reviewer"), next);
    expect((await call("users/me", { headers: browser() })).status).toBe(200);
  });

  it("is refused a REST key on its row when the Owner saves one, ticked or not", async () => {
    await expect(
      payload.update({
        collection: "users",
        id: reviewer.id,
        overrideAccess: true,
        data: { enableAPIKey: true, apiKey: randomBytes(16).toString("hex") },
      }),
    ).rejects.toMatchObject({ status: 400 });
    // Payload accepts a key by its index alone, so a key without the box is
    // refused too.
    const keyOnly = await call(`users/${reviewer.id}`, {
      method: "PATCH",
      headers: ownerBrowser(),
      body: { apiKey: randomBytes(16).toString("hex") },
    });
    expect(keyOnly.status).toBe(400);
  });

  it("cannot overwrite another account's interface preferences", async () => {
    // Payload sets a preference's owner from the request, as the Admin does.
    const preference = await payload.create({
      collection: "payload-preferences",
      overrideAccess: true,
      req: await createLocalReq({ user: owner }, payload),
      data: {
        key: `reviewer-test-${run}`,
        user: { relationTo: "users", value: owner.id },
        value: { kept: true },
      } as never,
    });
    try {
      const response = await call(`payload-preferences/${preference.id}`, {
        method: "PATCH",
        headers: browser(),
        body: { value: { taken: true } },
      });
      expect(response.status < 400).toBe(false);
      const kept = await payload.findByID({
        collection: "payload-preferences",
        id: preference.id,
        overrideAccess: true,
        depth: 0,
      });
      expect(kept.value).toEqual({ kept: true });
      expect((kept.user as { value: unknown }).value).toBe(owner.id);
    } finally {
      await payload.delete({
        collection: "payload-preferences",
        id: preference.id,
        overrideAccess: true,
      });
    }
  });

  it("sees no other account, even on a Payload lookup that skips access", async () => {
    const req = await createLocalReq({ user: reviewer }, payload);
    const seen = await payload.findByID({
      collection: "users",
      id: owner.id,
      req,
      overrideAccess: true,
      select: { email: true },
    });
    expect(seen).toEqual({ id: owner.id });
  });

  it("keeps the Article the Owner saved unchanged", async () => {
    const response = await call(`articles/${articleId}?draft=true`, {
      method: "PATCH",
      headers: browser(),
      body: { title: "changed" },
    });
    expect(response.status < 400).toBe(false);
    const article = await payload.findByID({
      collection: "articles",
      id: articleId,
      draft: true,
      overrideAccess: true,
    });
    expect(article.title).toBe(`Synthetic reviewer article ${run}`);
  });

  it("loses its open session as soon as the Owner sets a new password", async () => {
    expect((await call("users/me", { headers: browser() })).status).toBe(200);
    const next = randomBytes(24).toString("hex");
    const reset = await call(`users/${reviewer.id}`, {
      method: "PATCH",
      headers: ownerBrowser(),
      body: { password: next },
    });
    expect(reset.status).toBe(200);
    const me = await call("users/me", { headers: browser() });
    expect(((await me.json()) as { user: unknown }).user ?? null).toBeNull();
    const refresh = await call("users/refresh-token", {
      method: "POST",
      headers: browser(),
    });
    expect(refresh.status < 400).toBe(false);
    expect(
      (
        (await (await call("access", { headers: browser() })).json()) as {
          canAccessAdmin?: boolean;
        }
      ).canAccessAdmin ?? false,
    ).toBe(false);
  });
});
