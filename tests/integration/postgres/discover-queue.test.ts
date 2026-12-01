import { randomUUID } from "node:crypto";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";
import {
  createPostgresPool,
  parsePostgresConfig,
} from "@moya/catalog-postgres";
import { PostgresCommunityDiscoveryAdapter } from "@moya/community-postgres";
import {
  createBackendApplication,
  startBackendProcess,
} from "@moya/backend-runtime";
import {
  PostgresCommunityIdentityAdapter,
  PostgresAuthorCommunityAdapter,
} from "@moya/community-postgres";
import {
  loadDiscoverPage,
  savePassed,
} from "../../../apps/web/features/authors/discover-queue-state.js";
import { authorClient } from "../../../apps/web/lib/public-api/author-community-client.js";
import { relayServerAuthorCommunity } from "../../../apps/web/lib/public-api/server.js";
import { vi } from "vitest";
vi.mock("../../../apps/web/node_modules/server-only/index.js", () => ({}));
import { CommunityConflictError } from "@moya/api";
import { discoverQueueRequestSchema } from "@moya/contracts/schemas";
import {
  createCatalogScaleDatabase,
  createQueryRecorder,
  type CatalogScaleDatabase,
} from "./catalog-scale-fixture.js";
import { requireSyntheticTestDatabaseUrl } from "./synthetic-test-database.js";

const target = requireSyntheticTestDatabaseUrl();
const openPool = (url: string) =>
  createPostgresPool(parsePostgresConfig({ DATABASE_URL: url }));
let fixture: CatalogScaleDatabase;
let now = new Date("2026-12-01T00:00:00Z");
const read = (size: number) => ({ pageSize: size, after: 0, passed: [] });
const seed = async (count: number) => {
  await fixture.setup.query(
    `INSERT INTO catalog_discovery
 SELECT 'scale-catalog-'||i,'inscription','合成碑刻'||i,ARRAY[]::varchar[],'2025-01-01','{}'::jsonb FROM generate_series(1,$1::int) i`,
    [count],
  );
};
const actor = "user-" + "b".repeat(32);
beforeAll(async () => {
  fixture = await createCatalogScaleDatabase({
    target,
    openPool,
    label: "discover",
  });
  const { rows } = await fixture.publicRead.query<{ grant_sql: string }>(
    "SELECT format('GRANT SELECT ON public.catalog_discovery, public.catalog_entries TO %I',current_user) AS grant_sql",
  );
  await fixture.setup.query(rows[0]!.grant_sql);
  await fixture.setup.query(
    "INSERT INTO community.public_users(id,handle,display_name) VALUES ($1,'discover-fixture','测试账户')",
    [actor],
  );
}, 120000);
beforeEach(async () => {
  now = new Date("2026-12-01T00:00:00Z");
  await fixture.setup.query(
    "TRUNCATE community.discover_queues CASCADE; TRUNCATE catalog_discovery",
  );
});
afterAll(async () => {
  await fixture?.close();
}, 120000);
describe("Discover queue", () => {
  it.each([true, false])(
    "paginates 500 items and resumes sparse passes; separate Catalog pool %s",
    async (split) => {
      await seed(500);
      const queueId = randomUUID();
      const port = new PostgresCommunityDiscoveryAdapter(fixture.app, {
        ...(split ? { catalogPool: fixture.publicRead } : {}),
        now: () => now,
        queueId: () => queueId,
      });
      const first = await port.queuePage(null, read(24));
      expect(first.ordinals).toEqual(
        Array.from({ length: 24 }, (_, i) => i + 1),
      );
      const q = { ...read(24), queue: first.queue, token: first.token! };
      const [second, retry] = await Promise.all([
        port.queuePage(null, { ...q, after: 24 }),
        port.queuePage(null, { ...q, after: 24 }),
      ]);
      expect(second.ordinals).toEqual(retry.ordinals);
      expect(second.items.map((i) => i.target)).toEqual(
        retry.items.map((i) => i.target),
      );
      const sparse = await port.queuePage(null, {
        ...q,
        after: 1,
        passed: [3, 20],
        pageSize: 12,
      });
      expect(sparse.ordinals).toEqual([
        2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14,
      ]);
      const ids = [...first.items, ...second.items].map((i) => i.target.id);
      let cursor = second;
      while (cursor.hasMore) {
        cursor = await port.queuePage(null, { ...q, after: ids.length });
        ids.push(...cursor.items.map((i) => i.target.id));
      }
      expect(new Set(ids).size).toBe(500);
      expect(ids).toHaveLength(500);
      const last = await port.queuePage(null, { ...q, after: 499 });
      expect(last.ordinals).toEqual([500]);
      expect(last.hasMore).toBe(false);
      expect(
        (await port.queuePage(null, { ...q, after: 500 })).ordinals,
      ).toEqual([]);
    },
    60000,
  );
  it("binds the guest queue, rejects all other viewers, and expires at the continued deadline", async () => {
    await seed(13);
    const port = new PostgresCommunityDiscoveryAdapter(fixture.app, {
      now: () => now,
    });
    const initial = await port.queuePage(null, read(12));
    const q = { ...read(12), queue: initial.queue, after: 12 };
    await expect(port.queuePage(null, q)).rejects.toBeInstanceOf(
      CommunityConflictError,
    );
    await expect(
      port.queuePage(null, { ...q, token: "synthetic-invalid" }),
    ).rejects.toBeInstanceOf(CommunityConflictError);
    const bound = { ...q, token: initial.token! };
    expect((await port.queuePage(actor, bound)).ordinals).toEqual([13]);
    await expect(port.queuePage(null, bound)).rejects.toBeInstanceOf(
      CommunityConflictError,
    );
    now = new Date(+now + 14 * 86400000);
    await expect(port.queuePage(actor, bound)).rejects.toBeInstanceOf(
      CommunityConflictError,
    );
  });
  it("connects the browser queue client, cookie relay and real handler for guest reads and session expiry", async () => {
    await seed(30);
    const discovery = new PostgresCommunityDiscoveryAdapter(fixture.app);
    const handle = await startBackendProcess({
      listen: { host: "127.0.0.1", port: 0 },
      requestListener: createBackendApplication({
        nodeEnv: "development",
        communityIdentityPort: new PostgresCommunityIdentityAdapter(
          fixture.app,
        ),
        authorCommunityPort: new PostgresAuthorCommunityAdapter(fixture.app),
        discoveryPort: discovery,
      }),
    });
    const upstream = globalThis.fetch;
    const base = "http://127.0.0.1:" + handle.address.port;
    vi.stubEnv("MOYA_PUBLIC_API_BASE_URL", base);
    const statuses: number[] = [];
    let refusedCookie = false;
    vi.stubGlobal(
      "fetch",
      async (input: RequestInfo | URL, init?: RequestInit) => {
        if (typeof input !== "string" || !input.startsWith("/api/community/"))
          return upstream(input, init);
        const headers = new Headers(init?.headers);
        expect(headers.has("x-author-account")).toBe(false);
        expect(input.includes("?")).toBe(false);
        if (refusedCookie)
          headers.set("cookie", "yoyi-session=" + "x".repeat(43));
        const result = await relayServerAuthorCommunity(
          new Request("https://fixture.invalid" + input, { ...init, headers }),
        );
        if (result.headers.has("set-cookie")) refusedCookie = false;
        statuses.push(result.status);
        return result;
      },
    );
    const load = {
      owner: null,
      cursor: null,
      start: null,
      restore: false,
      reset: false,
      current: () => true,
      preferences: () => ({}),
    };
    try {
      const first = await loadDiscoverPage(load);
      expect(first.page.items).toHaveLength(12);
      await savePassed(first.page.queue, [1, 3]);
      const resumed = await loadDiscoverPage(load);
      expect(resumed.page.ordinals.slice(0, 3)).toEqual([2, 4, 5]);
      expect(resumed.page.queue).toBe(first.page.queue);
      refusedCookie = true;
      const statusesBefore = statuses.length;
      const recovered = await loadDiscoverPage({ ...load, owner: actor });
      expect(statuses.slice(statusesBefore)).toEqual([401, 200]);
      expect(recovered.guestRecovery).toBe(true);
      expect(recovered.page.queue).not.toBe(first.page.queue);
      expect(recovered.page.ordinals[0]).toBe(1);
      expect(authorClient.account()).toBeNull();
    } finally {
      vi.unstubAllGlobals();
      vi.unstubAllEnvs();
      await handle.shutdown();
    }
  });
  it("deletes 5001 expired deliveries in two sweeps", async () => {
    const port = new PostgresCommunityDiscoveryAdapter(fixture.app, {
      now: () => now,
    });
    const old = await port.queuePage(null, read(12));
    await fixture.setup.query(
      `INSERT INTO community.discover_queue_rows(queue_id,content_type,content_id,noise,labels,hot,ordinal,delivered_at)
      SELECT $1,'catalog','fixture-'||n,0,'{}',0,n,$2 FROM generate_series(1,5001)n`,
      [old.queue, now],
    );
    now = new Date(+now + 86400000);
    const count = async () =>
      Number(
        (
          await fixture.setup.query(
            "SELECT count(*) FROM community.discover_queue_rows WHERE queue_id=$1",
            [old.queue],
          )
        ).rows[0]?.count,
      );
    await expect(
      port.queuePage(null, {
        ...read(12),
        queue: old.queue,
        token: old.token!,
      }),
    ).rejects.toBeInstanceOf(CommunityConflictError);
    await port.queuePage(null, read(12));
    expect(await count()).toBe(1);
    await port.queuePage(null, read(12));
    expect(await count()).toBe(0);
    expect(
      (
        await fixture.setup.query(
          "SELECT id FROM community.discover_queues WHERE id=$1",
          [old.queue],
        )
      ).rowCount,
    ).toBe(0);
  });
  it("validates the request before creating a queue", () => {
    expect(
      discoverQueueRequestSchema.safeParse({ ...read(12), passed: [1, 1] })
        .success,
    ).toBe(false);
    expect(
      discoverQueueRequestSchema.safeParse({
        ...read(12),
        token: "synthetic-invalid",
      }).success,
    ).toBe(false);
  });
  it("bounds writes and complete Catalog reads across 500 eligible records", async () => {
    await seed(500);
    const recorder = createQueryRecorder();
    const port = new PostgresCommunityDiscoveryAdapter(
      recorder.wrap("app", fixture.app),
      {
        catalogPool: recorder.wrap("catalog", fixture.publicRead),
        now: () => now,
      },
    );
    async function measure(
      name: string,
      q: Parameters<typeof port.queuePage>[1],
    ) {
      const start = recorder.queries.length,
        t = performance.now();
      const page = await port.queuePage(null, q);
      const tookMs = performance.now() - t;
      const statements = recorder.queries.slice(start);
      const full = statements.filter(
        (r) => r.pool === "catalog" && r.sql.includes("LIMIT 10001"),
      ).length;
      const written = (pattern: RegExp) =>
        statements
          .filter((r) => r.pool === "app" && pattern.test(r.sql))
          .reduce((sum, r) => sum + (r.rows ?? 0), 0);
      const serving = written(
        /^(UPDATE community\.discover_queue_rows r SET ordinal|UPDATE community\.discover_queues|INSERT INTO community\.discover_queues\()/,
      );
      const fill = written(
        /^(DELETE FROM community\.discover_queue_rows|INSERT INTO community\.discover_queue_rows AS)/,
      );
      const sweep = written(/^WITH expired AS/);
      expect(full).toBeLessThanOrEqual(1);
      expect(serving).toBeLessThanOrEqual(q.pageSize + 1);
      if (name === "continue") {
        expect(full).toBe(0);
        expect(fill).toBe(0);
      }
      console.info(
        "Discover cost",
        JSON.stringify({
          name,
          statements: statements.length,
          ms: Math.round(tookMs * 10) / 10,
          serving,
          fill,
          sweep,
          total: serving + fill + sweep,
          completeCatalogReads: full,
        }),
      );
      return page;
    }
    const start = await measure("creation", read(24));
    const q = { ...read(24), queue: start.queue, token: start.token! };
    await measure("continue", { ...q, after: 24 });
    for (let after = 48; after < 216; after += 24)
      await port.queuePage(null, { ...q, after });
    await measure("refill", { ...q, after: 216 });
    now = new Date(+now + 600001);
    await measure("visit", { ...q, after: 240 });
  }, 60000);
});
