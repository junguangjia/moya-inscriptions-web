/**
 * admin-mcp-completion-v1 S8-09: a previewed run's execution, on admin_execute for a
 * reversible run and admin_execute_irreversible for an irreversible one, real JSON-RPC
 * over HTTP with the official client, through the real door and guard, to the real
 * Backend on a disposable community database. The fault matrix of S8 plan 2.6: the
 * threshold read fresh, the Owner's wait, one lease, pause, budget, expiry, staleness,
 * a ledger that stops, an effect that committed before its outcome landed, a target
 * that moved since its preview, a target tried before and withheld now, and the
 * 24-hour figure counting each target once.
 */
import { randomBytes, randomUUID } from "node:crypto";
import { createServer } from "node:http";
import type { AddressInfo } from "node:net";

import { sql } from "@payloadcms/db-postgres";
import { createLocalReq, type PayloadRequest, type TypedUser } from "payload";
import {
  afterAll,
  afterEach,
  beforeAll,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from "vitest";

import {
  acquireLease,
  EXECUTE_BUDGET_MS,
  readControlPage,
  releaseLease,
} from "admin/admin-mcp";
import { approveBatch, saveDraft } from "admin/editorial";

import { syntheticCatalogDraft } from "./admin-mcp-wire.js";
import {
  callTool,
  communitySeeds,
  startRunsHarness,
  type RunsHarness,
} from "./admin-mcp-runs-harness.js";

if (process.env.CMS_ENVIRONMENT !== "synthetic")
  throw new Error("SYNTHETIC_CMS_TARGET_REQUIRED");

type Json = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

let harness: RunsHarness;
let seeds: ReturnType<typeof communitySeeds>;
let automation: TypedUser;
const scoped: string[] = [];

beforeAll(async () => {
  harness = await startRunsHarness("runs_exec");
  seeds = communitySeeds(harness);
  automation = (await harness.payload.create({
    collection: "users",
    overrideAccess: true,
    data: {
      email: `runs-exec-automation-${harness.run}@example.invalid`,
      password: randomBytes(24).toString("hex"),
      role: "automation",
      scopeCatalogIds: [],
    } as never,
  })) as unknown as TypedUser;
}, 180_000);

beforeEach(() => harness.stubEnv());
afterEach(() => {
  vi.unstubAllEnvs();
});
afterAll(async () => {
  await harness?.stop();
});

const full = () => harness.clients.full;
const call = async (
  name: "admin_preview" | "admin_execute" | "admin_execute_irreversible",
  args: Json,
  profile: "operate" | "full" = "full",
): Promise<Json> =>
  (await callTool(harness.clients[profile], name, args)).envelope;
const preview = (args: Json, profile: "operate" | "full" = "full") =>
  call("admin_preview", { requestId: randomUUID(), ...args }, profile);
const follow = (next: Json) => call(next.tool, next.args);

const runRow = async (runId: string) =>
  (
    await harness.cms(sql`
      SELECT state, counts, next_index, lease_owner, common_input FROM mcp_runs
      WHERE run_id = ${runId}::uuid`)
  )[0]!;
const targetRows = async (runId: string) =>
  harness.cms(sql`
    SELECT idx, state, code, frozen_input, attempted_at FROM mcp_run_targets
    WHERE run_id = ${runId}::uuid ORDER BY idx`);

const control = async () =>
  (await harness.cms(sql`SELECT threshold, pause FROM mcp_control`))[0]!;
const withThreshold = async <T>(
  threshold: number,
  work: () => Promise<T>,
): Promise<T> => {
  const before = Number((await control()).threshold);
  await harness.cms(sql`UPDATE mcp_control SET threshold = ${threshold}`);
  try {
    return await work();
  } finally {
    await harness.cms(sql`UPDATE mcp_control SET threshold = ${before}`);
  }
};
const setPause = (on: boolean) =>
  harness.cms(sql`UPDATE mcp_control SET pause = ${on}`);

const reqFor = (user: TypedUser) => createLocalReq({ user }, harness.payload);
let seeded = 0;
const seedDraft = async () => {
  seeded += 1;
  const catalogId = `runs-${seeded}-${harness.run}`;
  const sourceId = `runs-source-${seeded}-${harness.run}`;
  const saved = await saveDraft(await reqFor(harness.owner), {
    idempotencyKey: `${harness.run}:seed:${seeded}`,
    content: syntheticCatalogDraft(catalogId, sourceId),
  });
  return { ...saved, catalogId, sourceId };
};
const draftOf = (id: number) =>
  harness.payload.findByID({
    collection: "catalogs",
    id,
    draft: true,
    depth: 0,
    overrideAccess: true,
  });
const editOf = (
  draft: Awaited<ReturnType<typeof seedDraft>>,
  title: string,
) => ({
  id: draft.id,
  expectedRevision: draft.revision,
  content: {
    catalogId: draft.catalogId,
    sourceId: draft.sourceId,
    kind: "calligraphy",
    title,
  },
});
const newRecord = () => {
  const catalogId = `runs-new-${randomUUID()}`;
  return {
    catalogId,
    target: {
      content: syntheticCatalogDraft(
        catalogId,
        `runs-new-source-${randomUUID()}`,
      ),
    },
  };
};
const recordsNamed = async (catalogId: string) =>
  (
    await harness.payload.find({
      collection: "catalogs",
      draft: true,
      overrideAccess: true,
      depth: 0,
      limit: 5,
      where: { catalogId: { equals: catalogId } },
    })
  ).totalDocs;

const comments = async (count: number) => {
  const author = await seeds.newUser();
  const work = await seeds.newWork(author);
  return Promise.all(
    Array.from({ length: count }, () => seeds.newComment(work, author)),
  );
};
const hide = { action: "hide", reason: "Synthetic reason" };
const moderationOf = async (ids: readonly string[]) =>
  (
    await harness.setup.query(
      "SELECT id,moderation FROM community.catalog_comments WHERE id=ANY($1::text[])",
      [ids],
    )
  ).rows.reduce<Record<string, string>>(
    (all, row) => ({ ...all, [row.id]: row.moderation }),
    {},
  );

/** Runs `after` once, when the first target's Payload transaction has committed. */
const afterFirstCommit = async <T>(
  after: () => Promise<void> | void,
  work: () => Promise<T>,
): Promise<T> => {
  const commit = harness.payload.db.commitTransaction.bind(harness.payload.db);
  let spent = false;
  const spy = vi
    .spyOn(harness.payload.db, "commitTransaction")
    .mockImplementation((async (id: never) => {
      await commit(id);
      if (!spent) {
        spent = true;
        await after();
      }
    }) as never);
  try {
    return await work();
  } finally {
    spy.mockRestore();
  }
};

/**
 * The effect commits and its outcome never lands: the ledger refuses every target's
 * move out of pending, as a crash between the two would leave it.
 */
const withOutcomesRefused = async <T>(work: () => Promise<T>): Promise<T> => {
  await harness.cms(sql`
    CREATE OR REPLACE FUNCTION runs_exec_refuse_outcome() RETURNS trigger
    LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'synthetic crash'; END $$`);
  await harness.cms(sql`
    CREATE TRIGGER runs_exec_refuse_outcome BEFORE UPDATE ON mcp_run_targets
    FOR EACH ROW WHEN (OLD.state = 'pending' AND NEW.state <> 'pending')
    EXECUTE FUNCTION runs_exec_refuse_outcome()`);
  try {
    return await work();
  } finally {
    await harness.cms(
      sql`DROP TRIGGER runs_exec_refuse_outcome ON mcp_run_targets`,
    );
    await harness.cms(sql`DROP FUNCTION runs_exec_refuse_outcome()`);
  }
};
const crashed = (name: string, args: Json) =>
  expect(full().callTool({ name, arguments: args })).rejects.toMatchObject({
    code: -32603,
  });

/**
 * What the proxy does with one Backend call: pass it, lose its answer, refuse it, or
 * answer it with a body of its own.
 */
type ProxyRule = (
  method: string,
  path: string,
) =>
  | "pass"
  | "lose"
  | { readonly status: number; readonly code: string }
  | { readonly reply: unknown };

/**
 * The Admin's Backend calls go through a proxy, which passes each one, loses its
 * answer after the Backend ran it, or answers without forwarding it: a refusal in the
 * Backend's shape, or a body of its own.
 */
const withBackendProxy = async <T>(
  rule: ProxyRule,
  work: () => Promise<T>,
): Promise<T> => {
  const proxy = createServer((incoming, outgoing) => {
    void (async () => {
      const method = incoming.method ?? "GET";
      const path = (incoming.url ?? "/").slice(1);
      const chunks: Buffer[] = [];
      for await (const chunk of incoming) chunks.push(chunk as Buffer);
      const verdict = rule(method, path);
      if (typeof verdict === "object") {
        const [status, body] =
          "reply" in verdict
            ? [200, verdict.reply]
            : [verdict.status, { error: verdict }];
        outgoing.writeHead(status, { "content-type": "application/json" });
        outgoing.end(JSON.stringify(body));
        return;
      }
      const headers = new Headers();
      for (const [name, value] of Object.entries(incoming.headers))
        if (typeof value === "string" && name !== "host")
          headers.set(name, value);
      const upstream = await fetch(new URL(path, harness.backendOrigin), {
        method,
        headers,
        ...(chunks.length === 0 ? {} : { body: Buffer.concat(chunks) }),
      });
      const text = await upstream.text();
      if (verdict === "lose") {
        outgoing.destroy();
        return;
      }
      outgoing.writeHead(upstream.status, {
        "content-type": "application/json",
      });
      outgoing.end(text);
    })().catch(() => outgoing.destroy());
  });
  await new Promise<void>((resolve) =>
    proxy.listen(0, "127.0.0.1", () => resolve()),
  );
  try {
    vi.stubEnv(
      "COMMUNITY_OPERATOR_BASE_URL",
      `http://127.0.0.1:${(proxy.address() as AddressInfo).port}/`,
    );
    return await work();
  } finally {
    vi.stubEnv("COMMUNITY_OPERATOR_BASE_URL", harness.backendOrigin);
    proxy.closeAllConnections();
    await new Promise((resolve) => proxy.close(resolve));
  }
};

/**
 * The Backend commits the first write and its answer is lost on the way back, as a
 * dropped connection leaves it: that target answers OUTCOME_UNKNOWN and stays pending,
 * tried, for the next call to repeat. Reads pass through untouched.
 */
const withLostWrite = <T>(work: () => Promise<T>): Promise<T> => {
  let losses = 1;
  return withBackendProxy((method) => {
    if (method === "GET" || losses === 0) return "pass";
    losses -= 1;
    return "lose";
  }, work);
};

/** The first read under this path times out, as a busy Backend answers it; the rest pass. */
const withReadTimedOut = <T>(
  prefix: string,
  work: () => Promise<T>,
): Promise<T> => {
  let left = 1;
  return withBackendProxy((method, path) => {
    if (left === 0 || method !== "GET" || !path.startsWith(prefix))
      return "pass";
    left -= 1;
    return { status: 503, code: "READ_TIMED_OUT" };
  }, work);
};

const withSettlementTimedOut = <T>(work: () => Promise<T>): Promise<T> =>
  withReadTimedOut("internal/community/ai/settlement", work);

/**
 * A work with one item and a withdrawal of that item: still to run, what a hide waits
 * on, or stopped, for a retry.
 */
const workWaitingOnMedia = async (jobState: "queued" | "failed" = "queued") => {
  const author = await seeds.newUser();
  const work = await seeds.newWork(author);
  const item = `media-item-${randomUUID().replaceAll("-", "")}`;
  const revision = `work-revision-${randomUUID().replaceAll("-", "")}`;
  const job = `publishing-job-${randomUUID().replaceAll("-", "")}`;
  await harness.setup.query(
    "INSERT INTO community.media_items(id,owner_id,kind,quality_mode,source,state,declared_total_bytes) VALUES($1,$2,'static','standard','upload','awaiting_upload',1000)",
    [item, author],
  );
  await harness.setup.query(
    `INSERT INTO community.work_revisions(id,work_id,author_id,sequence,origin,title,body,authorship_kind,requested_visibility,content_sha256,disposition,submitted_at)
     VALUES($1,$2,$3,50,'submission','Revision','Body','original','public',$4,'approved',CURRENT_TIMESTAMP)`,
    [revision, work, author, "a".repeat(64)],
  );
  await harness.setup.query(
    `INSERT INTO community.work_revision_items(revision_id,item_id,position,edit) VALUES($1,$2,1,'{"rotation":0,"crop":null}'::jsonb)`,
    [revision, item],
  );
  await harness.setup.query(
    "INSERT INTO community.publishing_jobs(id,kind,subject_id,state,run_after) VALUES($1,'withdraw_media',$2,$3,CURRENT_TIMESTAMP)",
    [job, item, jobState],
  );
  return { work, item, job };
};

/** A sealed reversible run hiding one work at the version it has now. */
const previewHiding = async (work: string) => {
  const { rows } = await harness.setup.query(
    "SELECT version FROM community.works WHERE id=$1",
    [work],
  );
  return preview({
    op: "community.moderate-work",
    targets: [
      {
        id: work,
        state: "hidden",
        expectedVersion: Number(rows[0].version),
        reason: "Synthetic reason",
      },
    ],
  });
};

/** The ledger refuses one run's per-target rows, and only those. */
const withRunRowsRefused = async <T>(
  runId: string,
  work: () => Promise<T>,
): Promise<T> => {
  await harness.cms(sql`
    CREATE OR REPLACE FUNCTION runs_exec_refuse_audit() RETURNS trigger
    LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'synthetic ledger failure'; END $$`);
  await harness.cms(
    sql.raw(`
    CREATE TRIGGER runs_exec_refuse_audit BEFORE INSERT ON mcp_audit_events
    FOR EACH ROW WHEN (NEW.tool IS NULL AND NEW.run_id = '${runId}')
    EXECUTE FUNCTION runs_exec_refuse_audit()`),
  );
  try {
    return await work();
  } finally {
    await harness.cms(
      sql`DROP TRIGGER runs_exec_refuse_audit ON mcp_audit_events`,
    );
    await harness.cms(sql`DROP FUNCTION runs_exec_refuse_audit()`);
  }
};

const ownerSession = (): Promise<PayloadRequest> =>
  createLocalReq(
    {
      user: {
        ...harness.owner,
        collection: "users",
        _strategy: "local-jwt",
      } as unknown as TypedUser,
      req: { headers: new Headers({ cookie: "payload-token=synthetic" }) },
    },
    harness.payload,
  );

describe("the tools on the wire", () => {
  it("lists admin_execute_irreversible on full alone, true of an irreversible tool", async () => {
    const tool = (await full().listTools()).tools.find(
      ({ name }) => name === "admin_execute_irreversible",
    );
    expect(tool?.annotations).toEqual({
      readOnlyHint: false,
      destructiveHint: true,
      idempotentHint: true,
      openWorldHint: false,
    });
    expect(Object.keys(tool!.inputSchema.properties ?? {})).toEqual([
      "requestId",
      "previewId",
      "runId",
    ]);
    expect(
      (await harness.clients.operate.listTools()).tools.map(({ name }) => name),
    ).not.toContain("admin_execute_irreversible");
    const execute = (await full().listTools()).tools.find(
      ({ name }) => name === "admin_execute",
    );
    expect(execute!.inputSchema.required).toEqual(["requestId"]);
    expect(Object.keys(execute!.inputSchema.properties ?? {})).toEqual(
      expect.arrayContaining(["previewId", "runId", "op"]),
    );
  });

  it("takes a run by one id and nothing else, and another key's run as none", async () => {
    const [id] = await comments(1);
    const made = await preview({
      op: "community.moderate-comment",
      input: hide,
      targets: [{ id }],
    });
    expect(
      await call("admin_execute", {
        requestId: randomUUID(),
        previewId: made.runId,
        op: "community.moderate-comment",
      }),
    ).toMatchObject({ ok: false, code: "INPUT_INVALID" });
    expect(
      await call("admin_execute", {
        requestId: randomUUID(),
        previewId: made.runId,
        runId: made.runId,
      }),
    ).toMatchObject({ ok: false, code: "INPUT_INVALID" });
    expect(
      await call(
        "admin_execute",
        { requestId: randomUUID(), runId: made.runId },
        "operate",
      ),
    ).toMatchObject({ ok: false, code: "NOT_FOUND" });
    expect(
      await call("admin_execute", {
        requestId: randomUUID(),
        runId: randomUUID(),
      }),
    ).toMatchObject({ ok: false, code: "NOT_FOUND" });
    expect((await moderationOf([id!]))[id!]).toBe("visible");
  });

  it("sends a call that needs a preview to admin_preview, with what it sent while that fits", async () => {
    const requestId = randomUUID();
    const answer = await call("admin_execute", {
      requestId,
      op: "editorial.save-draft",
      targets: [newRecord().target],
    });
    expect(answer).toMatchObject({
      ok: false,
      code: "PREVIEW_REQUIRED",
      next: {
        tool: "admin_preview",
        args: { requestId, op: "editorial.save-draft", targets: [{}] },
      },
    });
    const ids = await comments(101);
    const over = await call("admin_execute", {
      requestId: randomUUID(),
      op: "community.moderate-comment",
      input: hide,
      targets: ids.map((id) => ({ id })),
    });
    // Past what a next carries, it names the call and asks for the same body again.
    expect(over).toMatchObject({
      ok: false,
      code: "USE_PREVIEW",
      next: {
        tool: "admin_preview",
        args: { op: "community.moderate-comment" },
      },
    });
    expect(Object.keys(over.next.args).sort()).toEqual(["op", "requestId"]);
    expect(over.hint).toContain("send the same ones to admin_preview");
  });

  it("sends a single target given as input on as one target, and that next seals a run that runs", async () => {
    const record = newRecord();
    const requestId = randomUUID();
    const required = await call("admin_execute", {
      requestId,
      op: "editorial.save-draft",
      input: record.target,
    });
    expect(required).toMatchObject({
      ok: false,
      code: "PREVIEW_REQUIRED",
      next: {
        tool: "admin_preview",
        args: { requestId, op: "editorial.save-draft", input: record.target },
      },
    });
    // admin_preview takes targets or a selector, never input alone.
    expect(required.next.args.targets).toEqual([{}]);
    expect(Object.keys(required.next.args).sort()).toEqual([
      "input",
      "op",
      "requestId",
      "targets",
    ]);
    expect(required.hint).not.toContain("leaves out");
    const sealed = await follow(required.next);
    expect(sealed).toMatchObject({
      ok: true,
      state: "previewed",
      data: {
        op: "editorial.save-draft",
        class: "irreversible",
        count: 1,
        sealed: true,
      },
    });
    expect(await recordsNamed(record.catalogId)).toBe(0);
    expect(
      await call("admin_execute_irreversible", {
        requestId: randomUUID(),
        previewId: sealed.runId,
      }),
    ).toMatchObject({ ok: true, state: "succeeded", done: 1 });
    expect(await recordsNamed(record.catalogId)).toBe(1);
  });

  it("names targets:[{}] when a single input is too long for next, and the call it describes seals", async () => {
    const record = newRecord();
    const input = {
      content: { ...record.target.content, summary: "x".repeat(1_600) },
    };
    const required = await call("admin_execute", {
      requestId: randomUUID(),
      op: "editorial.save-draft",
      input,
    });
    expect(required).toMatchObject({
      ok: false,
      code: "PREVIEW_REQUIRED",
      next: { tool: "admin_preview", args: { op: "editorial.save-draft" } },
    });
    expect(Object.keys(required.next.args).sort()).toEqual(["op", "requestId"]);
    expect(required.hint).toContain(
      "send the same ones to admin_preview, with targets:[{}] if this call sent neither targets nor a selector",
    );
    expect(
      await call("admin_preview", {
        ...required.next.args,
        input,
        targets: [{}],
      }),
    ).toMatchObject({
      ok: true,
      data: { class: "irreversible", count: 1, sealed: true },
    });
    expect(await recordsNamed(record.catalogId)).toBe(0);
  });
});

describe("a reversible run", () => {
  it("runs 101 frozen targets to the end on admin_execute, each once, with a row for each", async () => {
    const ids = await comments(101);
    const made = await preview({
      op: "community.moderate-comment",
      input: hide,
      targets: ids.map((id) => ({ id })),
    });
    expect(made.next.tool).toBe("admin_execute");
    const answer = await follow(made.next);
    expect(answer).toMatchObject({
      ok: true,
      code: "OK",
      runId: made.runId,
      state: "succeeded",
      done: 101,
      total: 101,
      data: { moderationCases: 101 },
    });
    expect(answer.data.applied).toHaveLength(101);
    expect(new Set(Object.values(await moderationOf(ids)))).toEqual(
      new Set(["hidden"]),
    );
    expect(await runRow(made.runId)).toMatchObject({
      state: "succeeded",
      common_input: null,
      lease_owner: null,
    });
    expect(
      (await targetRows(made.runId)).every(
        ({ state, frozen_input }) =>
          state === "applied" && frozen_input === null,
      ),
    ).toBe(true);
    const audit = await harness.cms(sql`
      SELECT count(*)::int AS n FROM mcp_audit_events
      WHERE run_id = ${made.runId} AND tool IS NULL AND class = 'reversible' AND ok`);
    expect(audit[0]!.n).toBe(101);
    // Done: the same call again answers the run as it ended, and runs nothing.
    const again = await follow(made.next);
    expect(again).toMatchObject({
      ok: true,
      state: "succeeded",
      meta: { replayed: true },
    });
  });

  it("is refused by admin_execute_irreversible, which names the tool it runs on", async () => {
    const [id] = await comments(1);
    const made = await preview({
      op: "community.moderate-comment",
      input: hide,
      targets: [{ id }],
    });
    expect(
      await call("admin_execute_irreversible", {
        requestId: randomUUID(),
        previewId: made.runId,
      }),
    ).toMatchObject({
      ok: false,
      code: "WRONG_TOOL",
      data: { tool: "admin_execute" },
    });
    expect(await runRow(made.runId)).toMatchObject({ state: "previewed" });
  });

  it("checks each target's stamp once before it runs: one moved since its preview is a conflict, and the rest run", async () => {
    const ids = await comments(3);
    const made = await preview({
      op: "community.moderate-comment",
      input: hide,
      targets: ids.map((id) => ({ id })),
    });
    // The Owner hides one and shows it again after the preview: it reads as it did,
    // and only its counter says it moved, so only the stamp check can stop it.
    for (const moderation of ["hidden", "visible"])
      await harness.setup.query(
        "UPDATE community.catalog_comments SET moderation=$2 WHERE id=$1",
        [ids[1], moderation],
      );
    const answer = await follow(made.next);
    expect(answer).toMatchObject({
      ok: false,
      code: "PARTIAL",
      state: "partial",
      data: {
        applied: [ids[0], ids[2]],
        conflict: [{ index: 1, id: ids[1], code: "STATE_CONFLICT" }],
      },
      meta: { partial: true },
    });
    expect(await moderationOf(ids)).toEqual({
      [ids[0]!]: "hidden",
      [ids[1]!]: "visible",
      [ids[2]!]: "hidden",
    });
  });

  it("replays a target it tried before without its stamp check, though its own effect moved the stamp", async () => {
    const ids = await comments(2);
    const made = await preview({
      op: "community.moderate-comment",
      input: hide,
      targets: ids.map((id) => ({ id })),
    });
    await withOutcomesRefused(() => crashed("admin_execute", made.next.args));
    expect(await moderationOf([ids[0]!])).toEqual({ [ids[0]!]: "hidden" });
    const rows = await targetRows(made.runId);
    expect(rows[0]).toMatchObject({ state: "pending" });
    expect(rows[0]!.attempted_at).not.toBeNull();
    const answer = await call("admin_execute", {
      requestId: randomUUID(),
      runId: made.runId,
    });
    expect(answer).toMatchObject({ ok: true, state: "succeeded" });
    expect(answer.data.already_applied).toEqual([ids[0]]);
    expect(answer.data.applied).toEqual([ids[1]]);
    const cases = await harness.setup.query(
      "SELECT count(*)::int AS n FROM community.report_cases WHERE target_id=$1",
      [ids[0]],
    );
    expect(cases.rows[0].n).toBe(1);
  });

  it("stops at the budget with next, and a new requestId goes on with nothing run twice", async () => {
    const drafts = [await seedDraft(), await seedDraft(), await seedDraft()];
    const made = await preview({
      op: "editorial.save-draft",
      targets: drafts.map((draft) => editOf(draft, "Budgeted")),
    });
    const real = performance.now.bind(performance);
    let offset = 0;
    const clock = vi
      .spyOn(performance, "now")
      .mockImplementation(() => real() + offset);
    let first: Json;
    try {
      first = await afterFirstCommit(
        () => {
          offset = EXECUTE_BUDGET_MS + 1;
        },
        () => follow(made.next),
      );
    } finally {
      clock.mockRestore();
    }
    expect(first).toMatchObject({
      ok: false,
      code: "IN_PROGRESS",
      done: 1,
      total: 3,
      remaining: 2,
      next: { tool: "admin_execute", args: { runId: made.runId } },
    });
    const rest = await call("admin_execute", {
      requestId: randomUUID(),
      runId: made.runId,
    });
    expect(rest).toMatchObject({ ok: true, state: "succeeded", done: 3 });
    for (const draft of drafts)
      expect((await draftOf(draft.id)).revision).toBe(draft.revision + 1);
  });

  it("stops at the next target when the Owner pauses mid-run", async () => {
    const drafts = [await seedDraft(), await seedDraft()];
    const made = await preview({
      op: "editorial.save-draft",
      targets: drafts.map((draft) => editOf(draft, "Paused")),
    });
    let paused: Json;
    try {
      paused = await afterFirstCommit(
        () => setPause(true).then(() => undefined),
        () => follow(made.next),
      );
    } finally {
      await setPause(false);
    }
    expect(paused).toMatchObject({
      ok: false,
      code: "MCP_PAUSED",
      done: 1,
      remaining: 1,
      next: { tool: "admin_execute" },
    });
    expect((await draftOf(drafts[1]!.id)).revision).toBe(drafts[1]!.revision);
    expect(await follow(paused.next)).toMatchObject({ ok: true });
  });

  it("stops where the ledger could not record a target, and goes on once it can", async () => {
    const drafts = [await seedDraft(), await seedDraft()];
    const made = await preview({
      op: "editorial.save-draft",
      targets: drafts.map((draft) => editOf(draft, "Ledgered")),
    });
    const stopped = await withRunRowsRefused(made.runId, () =>
      follow(made.next),
    );
    expect(stopped).toMatchObject({
      ok: false,
      code: "AUDIT_UNAVAILABLE",
      data: { applied: [drafts[0]!.id] },
      next: { tool: "admin_execute" },
    });
    expect((await draftOf(drafts[1]!.id)).revision).toBe(drafts[1]!.revision);
    expect(await follow(stopped.next)).toMatchObject({ ok: true });
    for (const draft of drafts)
      expect((await draftOf(draft.id)).revision).toBe(draft.revision + 1);
  });

  it("settles a target that waits on its media jobs on a later call, and only then ends", async () => {
    const { work, job } = await workWaitingOnMedia();
    const made = await previewHiding(work);
    const waiting = await follow(made.next);
    expect(waiting).toMatchObject({
      ok: false,
      code: "QUEUED",
      state: "settling",
      data: { queued: [{ index: 0, id: work, state: "media_jobs_open" }] },
      next: { tool: "admin_execute", args: { runId: made.runId } },
    });
    expect(waiting.next.afterMs).toBeGreaterThan(0);
    // The work's echo holds its title, which is the author's, so the answer says so.
    expect(waiting.data.results).toEqual([
      expect.objectContaining({ index: 0, id: work }),
    ]);
    expect(waiting.untrusted).toEqual(["/data/results/*/title"]);
    expect(await follow(waiting.next)).toMatchObject({
      code: "QUEUED",
      state: "settling",
    });
    await harness.setup.query(
      "UPDATE community.publishing_jobs SET state='succeeded',finished_at=CURRENT_TIMESTAMP WHERE id=$1",
      [job],
    );
    expect(await follow(waiting.next)).toMatchObject({
      ok: true,
      state: "succeeded",
      data: { applied: [work] },
    });
    expect((await targetRows(made.runId)).map(({ state }) => state)).toEqual([
      "applied",
    ]);
  });

  it("answers a held lease with when it ends", async () => {
    const [id] = await comments(1);
    const made = await preview({
      op: "community.moderate-comment",
      input: hide,
      targets: [{ id }],
    });
    const owner = randomUUID();
    expect(
      await acquireLease(harness.payload, {
        credential: `key:${harness.keyIds.full}`,
        runId: made.runId,
        owner,
      }),
    ).toMatchObject({ ok: true });
    const busy = await follow(made.next);
    expect(busy).toMatchObject({
      ok: false,
      code: "CONCURRENT_OPERATION_BUSY",
      retryable: true,
      next: { tool: "admin_execute", args: { runId: made.runId } },
    });
    expect(busy.next.afterMs).toBeGreaterThan(0);
    await releaseLease(harness.payload, { runId: made.runId, owner });
    expect(await follow(made.next)).toMatchObject({ ok: true });
  });

  it("answers an expired run and a stale one by name, and runs neither", async () => {
    const [first, second] = await comments(2);
    const expired = await preview({
      op: "community.moderate-comment",
      input: hide,
      targets: [{ id: first }],
    });
    await harness.cms(sql`
      UPDATE mcp_runs SET expires_at = now() - interval '1 minute'
      WHERE run_id = ${expired.runId}::uuid`);
    expect(await follow(expired.next)).toMatchObject({
      ok: false,
      code: "PREVIEW_EXPIRED",
    });
    expect(await runRow(expired.runId)).toMatchObject({
      state: "expired",
      common_input: null,
    });
    const stale = await preview({
      op: "community.moderate-comment",
      input: hide,
      targets: [{ id: second }],
    });
    // As a release that changed the op's schema would leave it.
    await harness.cms(sql`ALTER TABLE mcp_runs DISABLE TRIGGER mcp_runs_guard`);
    try {
      await harness.cms(sql`
        UPDATE mcp_runs SET op_schema_hash = ${"0".repeat(64)}
        WHERE run_id = ${stale.runId}::uuid`);
    } finally {
      await harness.cms(
        sql`ALTER TABLE mcp_runs ENABLE TRIGGER mcp_runs_guard`,
      );
    }
    expect(await follow(stale.next)).toMatchObject({
      ok: false,
      code: "PREVIEW_STALE",
    });
    expect(await moderationOf([first!, second!])).toEqual({
      [first!]: "visible",
      [second!]: "visible",
    });
  });
});

describe("an irreversible run", () => {
  it("is refused by admin_execute with no way on, and runs at or under the threshold on its own tool", async () => {
    await withThreshold(2, async () => {
      const records = [newRecord(), newRecord()];
      const made = await preview({
        op: "editorial.save-draft",
        targets: records.map(({ target }) => target),
      });
      const refused = await call("admin_execute", {
        requestId: randomUUID(),
        previewId: made.runId,
      });
      expect(refused).toMatchObject({
        ok: false,
        code: "USE_EXECUTE_IRREVERSIBLE",
      });
      expect(refused.next).toBeUndefined();
      const ran = await call("admin_execute_irreversible", {
        requestId: randomUUID(),
        previewId: made.runId,
      });
      expect(ran).toMatchObject({ ok: true, state: "succeeded", done: 2 });
      for (const { catalogId } of records)
        expect(await recordsNamed(catalogId)).toBe(1);
    });
  });

  it("waits for the Owner past the threshold, also when lowered after the preview, and runs once confirmed", async () => {
    const records = [newRecord(), newRecord(), newRecord()];
    const made = await withThreshold(5, () =>
      preview({
        op: "editorial.save-draft",
        targets: records.map(({ target }) => target),
      }),
    );
    expect(made.data.needsOwnerConfirmation).toBe(false);
    const waiting = await withThreshold(2, () =>
      call("admin_execute_irreversible", {
        requestId: randomUUID(),
        previewId: made.runId,
      }),
    );
    expect(waiting).toMatchObject({
      ok: false,
      code: "AWAITING_OWNER",
      state: "awaiting_owner",
      data: { awaiting: { path: "/admin/mcp-control" } },
    });
    expect(Date.parse(waiting.data.awaiting.expiresAt)).toBeGreaterThan(
      Date.now() + 23 * 60 * 60 * 1000,
    );
    expect(waiting.next).toBeUndefined();
    expect(
      await call("admin_execute_irreversible", {
        requestId: randomUUID(),
        runId: made.runId,
      }),
    ).toMatchObject({ code: "AWAITING_OWNER" });
    for (const { catalogId } of records)
      expect(await recordsNamed(catalogId)).toBe(0);
    // The control page's confirmation (S8-11), as its trigger takes it: an Owner row,
    // the sealed hash, from awaiting_owner.
    await harness.cms(sql`
      UPDATE mcp_runs SET state = 'confirmed', confirmed_by = ${harness.owner.id},
        confirmed_at = now(), confirmed_seal_hash = seal_hash
      WHERE run_id = ${made.runId}::uuid`);
    expect(
      await call("admin_execute_irreversible", {
        requestId: randomUUID(),
        runId: made.runId,
      }),
    ).toMatchObject({ ok: true, state: "succeeded", done: 3 });
    for (const { catalogId } of records)
      expect(await recordsNamed(catalogId)).toBe(1);
  });

  it("releases a legal hold through a run, which the Backend lets through", async () => {
    const author = await seeds.newUser();
    const reporter = await seeds.newUser();
    const report = await seeds.newRightsNotice(
      await seeds.newWork(author),
      reporter,
    );
    const held = await fetch(
      `${harness.backendOrigin}internal/community/reports/${report}/metadata`,
      {
        method: "POST",
        headers: {
          authorization: `Bearer ${harness.ownerToken}`,
          "content-type": "application/json",
        },
        body: JSON.stringify({
          expectedVersion: await seeds.versionOfReport(report),
          legalHold: true,
        }),
      },
    );
    expect(held.status).toBe(200);
    const made = await preview({
      op: "community.set-report-metadata",
      targets: [
        {
          id: report,
          expectedVersion: await seeds.versionOfReport(report),
          legalHold: false,
        },
      ],
    });
    expect(made.data).toMatchObject({
      class: "irreversible",
      consequences: ["legal_hold_released"],
    });
    expect(
      await call("admin_execute_irreversible", {
        requestId: randomUUID(),
        previewId: made.runId,
      }),
    ).toMatchObject({ ok: true, data: { applied: [report] } });
    const { rows } = await harness.setup.query(
      "SELECT legal_hold FROM community.report_cases WHERE id=$1",
      [report],
    );
    expect(rows[0].legal_hold).toBe(false);
  });

  it("counts a run of 25 targets 25 times in the 24-hour figure, by its credential", async () => {
    const credential = `key:${harness.keyIds.full}`;
    const figure = async () =>
      (
        await readControlPage(await ownerSession())
      ).figures?.irreversibleByCredential.find(
        (row) => row.credential === credential,
      )?.targets ?? 0;
    const before = await figure();
    await withThreshold(30, async () => {
      const made = await preview({
        op: "editorial.save-draft",
        targets: Array.from({ length: 25 }, () => newRecord().target),
      });
      expect(
        await call("admin_execute_irreversible", {
          requestId: randomUUID(),
          previewId: made.runId,
        }),
      ).toMatchObject({ ok: true, done: 25 });
    });
    // Each target once: not again for the call's own row, which holds all 25.
    expect((await figure()) - before).toBe(25);
  });
});

// S8-13: a save that binds an identity for good. Its class and what its preview lists
// come from one function, so a direct call is sent to admin_preview, the preview names
// each identity, and the run binds it; above the threshold one confirmation covers all.
describe("a save that binds a new identity", () => {
  const IDENTITY_VALUES = "/data/newIdentities/first/*/value";
  const boundCount = async (value: string) =>
    Number(
      (
        await harness.cms(sql`
          SELECT count(*)::int AS n FROM editorial_identities
          WHERE identity_value = ${value}`)
      )[0]!.n,
    );
  const irreversible = (previewId: string) =>
    call("admin_execute_irreversible", { requestId: randomUUID(), previewId });
  const collectionsTitled = (title: string) =>
    harness.payload.find({
      collection: "article-collections",
      draft: true,
      overrideAccess: true,
      depth: 0,
      where: { title: { equals: title } },
    });
  /** Bytes already stored, named under a media id no row holds yet. */
  const registrationOf = (unique = randomUUID()) => ({
    mediaId: `runs-media-${unique}`,
    catalogId: `runs-media-catalog-${harness.run}`,
    objectKey: `approved existing/runs-${unique}/original-${unique}.webp`,
    sha256: "a".repeat(64),
    mimeType: "image/webp",
    filesize: 10,
    width: 3,
    height: 2,
    alt: "Synthetic original",
    orderConfidence: "LOW",
  });
  const mediaRowsOf = (mediaId: string) =>
    harness.payload.find({
      collection: "media",
      overrideAccess: true,
      depth: 0,
      where: { mediaId: { equals: mediaId } },
    });
  const runRows = async (runId: string) =>
    (
      await harness.cms(sql`
        SELECT count(*)::int AS n FROM mcp_audit_events
        WHERE run_id = ${runId} AND tool IS NULL`)
    )[0]!.n;

  it("sends a new provenance sourceId to a preview that lists it, and binds it once run", async () => {
    const draft = await seedDraft();
    const sourceId = `runs-provenance-${randomUUID()}`;
    const edit = {
      id: draft.id,
      expectedRevision: draft.revision,
      content: {
        catalogId: draft.catalogId,
        sourceId: draft.sourceId,
        kind: "calligraphy",
        title: "Bound",
        provenance: [{ sourceId }],
      },
    };
    const required = await call("admin_execute", {
      requestId: randomUUID(),
      op: "editorial.save-draft",
      input: edit,
    });
    expect(required).toMatchObject({
      ok: false,
      code: "PREVIEW_REQUIRED",
      next: { tool: "admin_preview" },
    });
    expect(await boundCount(sourceId)).toBe(0);
    const sealed = await follow(required.next);
    expect(sealed).toMatchObject({
      ok: true,
      data: {
        class: "irreversible",
        count: 1,
        sealed: true,
        consequences: ["identity_bound_permanently"],
        newIdentities: {
          count: 1,
          first: [{ index: 0, field: "provenance.sourceId", value: sourceId }],
        },
      },
    });
    // The record's own two are bound already, so only the new one is listed.
    expect(sealed.untrusted).toEqual([IDENTITY_VALUES]);
    expect(await boundCount(sourceId)).toBe(0);
    expect(await irreversible(sealed.runId)).toMatchObject({
      ok: true,
      state: "succeeded",
      data: { applied: [draft.id] },
    });
    expect(await boundCount(sourceId)).toBe(1);
    expect((await draftOf(draft.id)).revision).toBe(draft.revision + 1);
  });

  it("creates 25 new drafts on one Owner confirmation", async () => {
    const records = Array.from({ length: 25 }, newRecord);
    const made = await withThreshold(10, () =>
      preview({
        op: "editorial.save-draft",
        targets: records.map(({ target }) => target),
      }),
    );
    expect(made).toMatchObject({
      ok: true,
      data: {
        class: "irreversible",
        count: 25,
        needsOwnerConfirmation: true,
        consequences: ["identity_bound_permanently"],
        // Each binds its catalogId and its sourceId.
        newIdentities: { count: 50 },
      },
    });
    expect(made.data.newIdentities.first.slice(0, 2)).toEqual([
      { index: 0, field: "catalogId", value: records[0]!.catalogId },
      {
        index: 0,
        field: "sourceId",
        value: records[0]!.target.content.sourceId,
      },
    ]);
    const waiting = await withThreshold(10, () => irreversible(made.runId));
    expect(waiting).toMatchObject({ code: "AWAITING_OWNER" });
    for (const { catalogId } of records)
      expect(await recordsNamed(catalogId)).toBe(0);
    // The control page's one confirmation, as its trigger takes it, for the whole run.
    await harness.cms(sql`
      UPDATE mcp_runs SET state = 'confirmed', confirmed_by = ${harness.owner.id},
        confirmed_at = now(), confirmed_seal_hash = seal_hash
      WHERE run_id = ${made.runId}::uuid`);
    expect(
      await call("admin_execute_irreversible", {
        requestId: randomUUID(),
        runId: made.runId,
      }),
    ).toMatchObject({ ok: true, state: "succeeded", done: 25, total: 25 });
    for (const { catalogId } of records)
      expect(await recordsNamed(catalogId)).toBe(1);
    expect(await runRow(made.runId)).toMatchObject({ state: "succeeded" });
  });

  it("creates a collection through a preview, under the id its hooks generate", async () => {
    const title = `runs-collection-${randomUUID()}`;
    const required = await call("admin_execute", {
      requestId: randomUUID(),
      op: "collection.save",
      input: { content: { title } },
    });
    expect(required).toMatchObject({ ok: false, code: "PREVIEW_REQUIRED" });
    const sealed = await follow(required.next);
    expect(sealed).toMatchObject({
      ok: true,
      data: {
        class: "irreversible",
        count: 1,
        consequences: ["identity_bound_permanently"],
        newIdentities: {
          count: 1,
          first: [
            { index: 0, field: "collectionId", value: "server-generated" },
          ],
        },
      },
    });
    const collections = () => collectionsTitled(title);
    expect((await collections()).totalDocs).toBe(0);
    const args = { requestId: randomUUID(), previewId: sealed.runId };
    const created = await call("admin_execute_irreversible", args);
    expect(created).toMatchObject({ ok: true, state: "succeeded" });
    const { docs } = await collections();
    expect(docs).toHaveLength(1);
    expect(docs[0]).toMatchObject({ _status: "draft", revision: 1 });
    expect(docs[0]!.collectionId).toMatch(/^collection-[0-9a-f]{32}$/u);
    expect(created.data.applied).toEqual([docs[0]!.id]);
    expect(created.data.results).toEqual([
      expect.objectContaining({
        id: docs[0]!.id,
        collectionId: docs[0]!.collectionId,
      }),
    ]);
    // Ended: the same call again answers the run, and creates nothing more.
    expect(await call("admin_execute_irreversible", args)).toMatchObject({
      state: "succeeded",
      meta: { replayed: true },
    });
    expect((await collections()).totalDocs).toBe(1);
  });

  it("registers a new media id through a preview, and the same registration then goes straight through", async () => {
    const registration = registrationOf();
    const rows = () => mediaRowsOf(registration.mediaId);
    const required = await call("admin_execute", {
      requestId: randomUUID(),
      op: "media.register_existing",
      input: registration,
    });
    expect(required).toMatchObject({ ok: false, code: "PREVIEW_REQUIRED" });
    const sealed = await follow(required.next);
    expect(sealed).toMatchObject({
      ok: true,
      data: {
        class: "irreversible",
        count: 1,
        consequences: ["identity_bound_permanently"],
        newIdentities: {
          count: 2,
          first: [
            { index: 0, field: "mediaId", value: registration.mediaId },
            { index: 0, field: "objectKey", value: registration.objectKey },
          ],
        },
      },
    });
    expect((await rows()).totalDocs).toBe(0);
    const registered = await irreversible(sealed.runId);
    expect(registered).toMatchObject({ ok: true, state: "succeeded" });
    const { docs } = await rows();
    expect(docs).toHaveLength(1);
    // The Admin's own registration of bytes already stored: nothing was uploaded.
    expect(docs[0]).toMatchObject({
      origin: "existing",
      objectKey: registration.objectKey,
      catalogId: registration.catalogId,
      sha256: registration.sha256,
      orderConfidence: "LOW",
    });
    expect(registered.data.applied).toEqual([docs[0]!.id]);
    // Registered now, the identical registration is a replay, and needs no preview.
    expect(
      await call("admin_execute", {
        requestId: randomUUID(),
        op: "media.register_existing",
        input: registration,
      }),
    ).toMatchObject({ ok: true, data: { already_applied: [docs[0]!.id] } });
    expect((await rows()).totalDocs).toBe(1);
  });

  it("cuts a long identity at 500 UTF-16 units, never inside a pair, and a replay answers the same", async () => {
    const unique = randomUUID();
    // 61 units, then pairs: unit 499 is the first half of one, so a cut at 500 splits it.
    const objectKey = `approved existing/runs-${unique}/x${"𠮷".repeat(300)}.webp`;
    const half = objectKey.charCodeAt(499);
    expect(half >= 0xd800 && half <= 0xdbff).toBe(true);
    const args = {
      requestId: randomUUID(),
      op: "media.register_existing",
      targets: [{ ...registrationOf(unique), objectKey }],
    };
    const first = await call("admin_preview", args);
    expect(first).toMatchObject({ ok: true, data: { sealed: true } });
    const listed = first.data.newIdentities.first[1];
    expect(listed).toEqual({
      index: 0,
      field: "objectKey",
      value: objectKey.slice(0, 499),
    });
    expect(await call("admin_preview", args)).toMatchObject({
      ok: true,
      runId: first.runId,
      data: { newIdentities: first.data.newIdentities },
      meta: { replayed: true },
    });
  });

  it("refuses a new collection that expects a revision on both paths, and writes no run", async () => {
    const input = {
      content: { title: `runs-collection-${randomUUID()}` },
      expected: { revision: 1 },
    };
    const direct = await call("admin_execute", {
      requestId: randomUUID(),
      op: "collection.save",
      input,
    });
    expect(direct).toMatchObject({
      ok: false,
      code: "INPUT_INVALID",
      issues: [{ path: ["input", "expected"] }],
    });
    expect(direct.next).toBeUndefined();
    const requestId = randomUUID();
    expect(
      await call("admin_preview", {
        requestId,
        op: "collection.save",
        targets: [input],
      }),
    ).toMatchObject({
      ok: false,
      code: "INPUT_INVALID",
      issues: [{ path: ["targets", "0", "expected"] }],
    });
    expect(
      await harness.cms(
        sql`SELECT run_id FROM mcp_runs WHERE request_id = ${requestId}`,
      ),
    ).toEqual([]);
    expect((await collectionsTitled(input.content.title)).totalDocs).toBe(0);
  });

  it("lets a second registration of one new id wait on its lock, then replay the first's row", async () => {
    const registration = registrationOf();
    const first = await preview({
      op: "media.register_existing",
      targets: [registration],
    });
    const second = await preview({
      op: "media.register_existing",
      targets: [registration],
    });
    // A session waits on an advisory lock: the second, behind the first's.
    const lockWaited = async () => {
      for (let tries = 0; tries < 160; tries += 1) {
        const [row] = await harness.cms(sql`
          SELECT count(*)::int AS n FROM pg_locks
          WHERE locktype = 'advisory' AND NOT granted`);
        if (Number(row!.n) > 0) return;
        await new Promise((resolve) => setTimeout(resolve, 25));
      }
      throw new Error("The second registration never waited on the lock");
    };
    const create = harness.payload.create.bind(harness.payload);
    let racing: Promise<Json> | undefined;
    // The first holds the id's lock when it creates the row: the second starts then,
    // passes its own read, and waits on that lock until the first commits.
    const spy = vi
      .spyOn(harness.payload, "create")
      .mockImplementation((async (args: {
        collection: string;
        data?: { mediaId?: unknown };
      }) => {
        if (
          racing === undefined &&
          args.collection === "media" &&
          args.data?.mediaId === registration.mediaId
        ) {
          racing = irreversible(second.runId);
          await lockWaited();
        }
        return create(args as never);
      }) as never);
    let won: Json;
    try {
      won = await irreversible(first.runId);
    } finally {
      spy.mockRestore();
    }
    const replayed = await racing!;
    const { docs } = await mediaRowsOf(registration.mediaId);
    expect(docs).toHaveLength(1);
    expect(won).toMatchObject({
      ok: true,
      state: "succeeded",
      data: { applied: [docs[0]!.id] },
    });
    expect(replayed).toMatchObject({
      ok: true,
      state: "succeeded",
      data: { already_applied: [docs[0]!.id] },
    });
  });

  describe("an effect that committed before its outcome landed", () => {
    it("replays a collection create under its own key: one record, already applied", async () => {
      const title = `runs-collection-${randomUUID()}`;
      const sealed = await preview({
        op: "collection.save",
        targets: [{ content: { title } }],
      });
      const args = { requestId: randomUUID(), previewId: sealed.runId };
      await withOutcomesRefused(() =>
        crashed("admin_execute_irreversible", args),
      );
      const tried = await targetRows(sealed.runId);
      expect(tried[0]).toMatchObject({ state: "pending" });
      expect(tried[0]!.attempted_at).not.toBeNull();
      expect((await collectionsTitled(title)).totalDocs).toBe(1);
      const answer = await call("admin_execute_irreversible", args);
      const { docs } = await collectionsTitled(title);
      expect(docs).toHaveLength(1);
      expect(answer).toMatchObject({
        ok: true,
        state: "succeeded",
        data: { already_applied: [docs[0]!.id] },
      });
      expect(
        (await targetRows(sealed.runId)).map(({ state }) => state),
      ).toEqual(["already_applied"]);
      expect(await runRows(sealed.runId)).toBe(1);
    });

    it("replays a new media registration under its own key: one row, already applied", async () => {
      const registration = registrationOf();
      const sealed = await preview({
        op: "media.register_existing",
        targets: [registration],
      });
      const args = { requestId: randomUUID(), previewId: sealed.runId };
      await withOutcomesRefused(() =>
        crashed("admin_execute_irreversible", args),
      );
      const tried = await targetRows(sealed.runId);
      expect(tried[0]).toMatchObject({ state: "pending" });
      expect(tried[0]!.attempted_at).not.toBeNull();
      expect((await mediaRowsOf(registration.mediaId)).totalDocs).toBe(1);
      const answer = await call("admin_execute_irreversible", args);
      const { docs } = await mediaRowsOf(registration.mediaId);
      expect(docs).toHaveLength(1);
      expect(answer).toMatchObject({
        ok: true,
        state: "succeeded",
        data: { already_applied: [docs[0]!.id] },
      });
      expect(
        (await targetRows(sealed.runId)).map(({ state }) => state),
      ).toEqual(["already_applied"]);
      expect(await runRows(sealed.runId)).toBe(1);
    });
  });
});

// admin-mcp-full-control-v1, slice F2: an undo covers what the engine itself says it
// changed, so each mark here is the executor's own.
describe("what a run says it changed, to the undo that reads it", () => {
  const undoOf = async (
    runId: string,
    op: string,
    input: Json,
  ): Promise<Json> =>
    (
      await preview({
        op,
        input: { ...input, reason: "Synthetic reason" },
        selector: { listOp: "run", runId },
      })
    ).data;
  const back = ["community.moderate-work", { state: "visible" }] as const;
  const cancel = (runId: string) =>
    call("admin_execute", {
      requestId: randomUUID(),
      op: "run.cancel",
      input: { runId },
    });

  it("holds a work hidden in a run that was cancelled while its media waited", async () => {
    const { work } = await workWaitingOnMedia();
    const made = await previewHiding(work);
    expect(await follow(made.next)).toMatchObject({ code: "QUEUED" });
    expect(await cancel(made.runId)).toMatchObject({ ok: true });
    expect((await targetRows(made.runId)).map(({ state }) => state)).toEqual([
      "queued",
    ]);
    expect(await undoOf(made.runId, ...back)).toMatchObject({
      count: 1,
      sample: [{ ref: work }],
      conflicts: { count: 0 },
    });
  });

  it("holds a work whose media job stopped, and one settled on a later call", async () => {
    // Its public asset holds the time a stop is weighed against.
    const fenced = async (item: string) =>
      harness.setup.query(
        "INSERT INTO community.media_public_assets(id,item_id,desired_at,created_at,updated_at) VALUES($1,$2,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)",
        [randomUUID().replaceAll("-", ""), item],
      );
    const stopped = await workWaitingOnMedia("failed");
    await fenced(stopped.item);
    const failing = await previewHiding(stopped.work);
    expect(await follow(failing.next)).toMatchObject({
      data: { failed: [{ code: "MEDIA_JOB_FAILED" }] },
    });
    expect(await undoOf(failing.runId, ...back)).toMatchObject({ count: 1 });
    // Read again by its job refs until it stops: the mark is carried, not made anew.
    const waiting = await workWaitingOnMedia();
    await fenced(waiting.item);
    const made = await previewHiding(waiting.work);
    const queued = await follow(made.next);
    await harness.setup.query(
      "UPDATE community.publishing_jobs SET state='failed',finished_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP WHERE id=$1",
      [waiting.job],
    );
    expect(await follow(queued.next)).toMatchObject({
      data: { failed: [{ code: "MEDIA_JOB_FAILED" }] },
    });
    expect(await undoOf(made.runId, ...back)).toMatchObject({ count: 1 });
  });

  it("holds a target whose answer was replayed, and not one found already done", async () => {
    const [id, done] = (await comments(2)) as [string, string];
    const made = await preview({
      op: "community.moderate-comment",
      input: { action: "hide", reason: "Synthetic reason" },
      targets: [{ id }],
    });
    const args = { requestId: randomUUID(), previewId: made.runId };
    await withOutcomesRefused(() => crashed("admin_execute", args));
    expect(await call("admin_execute", args)).toMatchObject({
      ok: true,
      data: { already_applied: [id] },
    });
    const show = ["community.moderate-comment", { action: "unhide" }] as const;
    expect(await undoOf(made.runId, ...show)).toMatchObject({
      count: 1,
      sample: [{ ref: id }],
    });
    // A work in place before its run: nothing of it is that run's to take back.
    const author = await seeds.newUser();
    const work = await seeds.newWork(author);
    await harness.setup.query(
      "UPDATE community.works SET operator_state='hidden' WHERE id=$1",
      [work],
    );
    const idle = await previewHiding(work);
    expect(await follow(idle.next)).toMatchObject({
      data: { already_applied: [work] },
    });
    expect(
      await preview({
        op: "community.moderate-work",
        input: { state: "visible", reason: "Synthetic reason" },
        selector: { listOp: "run", runId: idle.runId },
      }),
    ).toMatchObject({
      issues: [{ path: ["selector"], code: "matches_nothing" }],
    });
    expect(done).toBeDefined();
  });

  it("names a target tried in a run that expired under it, and does not run it", async () => {
    const [id] = await comments(1);
    const made = await preview({
      op: "community.moderate-comment",
      input: { action: "hide", reason: "Synthetic reason" },
      targets: [{ id }],
    });
    await withOutcomesRefused(() =>
      crashed("admin_execute", {
        requestId: randomUUID(),
        previewId: made.runId,
      }),
    );
    await harness.cms(sql`
      UPDATE mcp_runs SET state = 'expired', lease_owner = NULL, lease_expires_at = NULL
      WHERE run_id = ${made.runId}::uuid`);
    expect(
      await undoOf(made.runId, "community.moderate-comment", {
        action: "unhide",
      }),
    ).toMatchObject({
      count: 0,
      conflicts: { count: 1, rows: [{ ref: id, code: "OUTCOME_UNKNOWN" }] },
    });
  });
});

describe("an effect that committed before its outcome landed", () => {
  // admin-mcp-full-control-v1, slice F2: what no op takes back happens once.
  it("replays a deletion by its receipt: one body gone, one case, one message", async () => {
    const author = await seeds.newUser();
    const id = await seeds.newComment(await seeds.newWork(author), author);
    const made = await preview({
      op: "community.delete-body",
      input: { reason: "Synthetic reason" },
      targets: [{ id }],
    });
    const args = { requestId: randomUUID(), previewId: made.runId };
    await withOutcomesRefused(() =>
      crashed("admin_execute_irreversible", args),
    );
    const told = async () =>
      (
        await harness.setup.query(
          "SELECT (SELECT body_deleted_at IS NOT NULL FROM community.catalog_comments WHERE id=$1) AS gone,(SELECT count(*)::integer FROM community.report_cases WHERE target_id=$1) AS cases,(SELECT count(*)::integer FROM community.report_messages m JOIN community.report_cases c ON c.id=m.case_id WHERE c.target_id=$1) AS messages",
          [id],
        )
      ).rows[0];
    expect(await told()).toEqual({ gone: true, cases: 1, messages: 1 });
    const answer = await call("admin_execute_irreversible", args);
    expect(answer).toMatchObject({
      ok: true,
      state: "succeeded",
      data: { already_applied: [id] },
    });
    // The replay opened no case of its own.
    expect(answer.data.moderationCases).toBeUndefined();
    expect(await told()).toEqual({ gone: true, cases: 1, messages: 1 });
  });

  it("replays a receipt: a Catalog created once", async () => {
    const record = newRecord();
    const made = await preview({
      op: "editorial.save-draft",
      targets: [record.target],
    });
    const args = { requestId: randomUUID(), previewId: made.runId };
    await withOutcomesRefused(() =>
      crashed("admin_execute_irreversible", args),
    );
    expect(await recordsNamed(record.catalogId)).toBe(1);
    const answer = await call("admin_execute_irreversible", args);
    expect(answer).toMatchObject({ ok: true, state: "succeeded" });
    expect(answer.data.already_applied).toHaveLength(1);
    expect(await recordsNamed(record.catalogId)).toBe(1);
  });

  it("reads back a version-checked write: a hold released once", async () => {
    const author = await seeds.newUser();
    const reporter = await seeds.newUser();
    const report = await seeds.newRightsNotice(
      await seeds.newWork(author),
      reporter,
    );
    await fetch(
      `${harness.backendOrigin}internal/community/reports/${report}/metadata`,
      {
        method: "POST",
        headers: {
          authorization: `Bearer ${harness.ownerToken}`,
          "content-type": "application/json",
        },
        body: JSON.stringify({
          expectedVersion: await seeds.versionOfReport(report),
          legalHold: true,
        }),
      },
    );
    const made = await preview({
      op: "community.set-report-metadata",
      targets: [
        {
          id: report,
          expectedVersion: await seeds.versionOfReport(report),
          legalHold: false,
        },
      ],
    });
    const args = { requestId: randomUUID(), previewId: made.runId };
    await withOutcomesRefused(() =>
      crashed("admin_execute_irreversible", args),
    );
    const answer = await call("admin_execute_irreversible", args);
    expect(answer).toMatchObject({ ok: true, state: "succeeded" });
    expect(answer.data.already_applied).toEqual([report]);
    const { rows } = await harness.setup.query(
      "SELECT count(*)::int AS n FROM community.report_audit WHERE case_id=$1 AND operator_label='ai-admin' AND action='metadata'",
      [report],
    );
    expect(rows[0].n).toBe(1);
  });

  it("finds a state already in place: an approval revoked once", async () => {
    const draft = await seedDraft();
    scoped.push(draft.catalogId);
    await harness.payload.update({
      collection: "users",
      id: automation.id,
      overrideAccess: true,
      data: { scopeCatalogIds: scoped } as never,
    });
    const { approvalId } = await approveBatch(await reqFor(harness.owner), {
      automationUserId: automation.id,
      items: [{ id: draft.id, revision: draft.revision }],
    });
    const made = await preview({
      op: "approval.revoke",
      targets: [{ approvalId, type: "catalog" }],
    });
    await withOutcomesRefused(() => crashed("admin_execute", made.next.args));
    const answer = await follow(made.next);
    expect(answer).toMatchObject({ ok: true, state: "succeeded" });
    expect(answer.data.already_applied).toEqual([approvalId]);
  });
});

// A target's first try committed and its answer was lost, so it stayed pending, tried;
// then its record was withheld from AI. Every repeat meets the same hold, so it lands
// as unknown with its audit row, the run goes on to the next target, and it ends.
describe("a target tried before and withheld now", () => {
  const triedThenWithheld = async (
    made: Json,
    ids: readonly string[],
    withhold: () => Promise<unknown>,
    hold: "SELF_ONLY_OWNER_REVIEW" | "PERSONAL_INFO_OWNER_REVIEW",
  ) => {
    expect(made.next.tool).toBe("admin_execute");
    const lost = await withLostWrite(() => follow(made.next));
    expect(lost).toMatchObject({
      ok: false,
      code: "OUTCOME_UNKNOWN",
      state: "running",
      done: 0,
      total: 2,
      data: { unknown: [{ index: 0, id: ids[0], code: "OUTCOME_UNKNOWN" }] },
      next: { tool: "admin_execute", args: { runId: made.runId } },
    });
    const tried = await targetRows(made.runId);
    expect(tried.map(({ state }) => state)).toEqual(["pending", "pending"]);
    expect(tried[0]!.attempted_at).not.toBeNull();
    expect(tried[1]!.attempted_at).toBeNull();
    await withhold();
    const ended = await follow(lost.next);
    expect(ended).toMatchObject({
      ok: false,
      code: "PARTIAL",
      runId: made.runId,
      state: "partial",
      done: 2,
      total: 2,
      data: {
        applied: [ids[1]],
        unknown: [{ index: 0, id: ids[0], code: hold }],
      },
      meta: { partial: true },
    });
    expect(ended.next).toBeUndefined();
    expect(ended.hint).toContain("It stays with the Owner");
    expect(
      (await targetRows(made.runId)).map(({ state, code }) => ({
        state,
        code,
      })),
    ).toEqual([
      { state: "unknown", code: hold },
      { state: "applied", code: "OK" },
    ]);
    expect(await runRow(made.runId)).toMatchObject({
      state: "partial",
      lease_owner: null,
    });
    // A finish row for each target, the withheld one with its hold.
    const audit = async () =>
      harness.cms(sql`
        SELECT target_id, ok, code FROM mcp_audit_events
        WHERE run_id = ${made.runId} AND tool IS NULL`);
    expect(await audit()).toHaveLength(2);
    expect(await audit()).toEqual(
      expect.arrayContaining([
        { target_id: ids[0], ok: false, code: hold },
        { target_id: ids[1], ok: true, code: "OK" },
      ]),
    );
    // Ended: the same call again answers the run as it ended, and runs nothing.
    expect(await follow(lost.next)).toMatchObject({
      ok: false,
      code: "PARTIAL",
      state: "partial",
      data: { unknown: [{ index: 0, id: ids[0], code: hold }] },
      meta: { replayed: true },
    });
    expect(await audit()).toHaveLength(2);
  };

  const versionOfWork = async (id: string) =>
    Number(
      (
        await harness.setup.query(
          "SELECT version FROM community.works WHERE id=$1",
          [id],
        )
      ).rows[0].version,
    );
  const operatorStateOf = async (id: string) =>
    String(
      (
        await harness.setup.query(
          "SELECT operator_state FROM community.works WHERE id=$1",
          [id],
        )
      ).rows[0].operator_state,
    );

  it("lands a work turned self-only as unknown, files it, and runs the next target", async () => {
    const works = [
      await seeds.newWork(await seeds.newUser()),
      await seeds.newWork(await seeds.newUser()),
    ];
    const made = await preview({
      op: "community.moderate-work",
      input: { state: "hidden", reason: "Synthetic reason" },
      targets: await Promise.all(
        works.map(async (id) => ({
          id,
          expectedVersion: await versionOfWork(id),
        })),
      ),
    });
    await triedThenWithheld(
      made,
      works,
      async () => {
        // Its write committed: only the answer was lost.
        expect(await operatorStateOf(works[0]!)).toBe("hidden");
        await seeds.makeSelfOnly(works[0]!);
      },
      "SELF_ONLY_OWNER_REVIEW",
    );
    expect(await operatorStateOf(works[1]!)).toBe("hidden");
  });

  it("lands a case turned into a person's own request about their information the same way", async () => {
    const cases: string[] = [];
    for (let made = 0; made < 2; made += 1)
      cases.push(
        (
          await harness.reporting.create(await seeds.newUser(), {
            kind: "standard",
            target: { type: "user", id: await seeds.newUser() },
            reason: "privacy",
            description: `Request ${harness.run}`,
            requestId: randomUUID(),
          })
        ).id,
      );
    const made = await preview({
      op: "community.set-report-metadata",
      input: { status: "reviewing" },
      targets: await Promise.all(
        cases.map(async (id) => ({
          id,
          expectedVersion: await seeds.versionOfReport(id),
        })),
      ),
    });
    await triedThenWithheld(
      made,
      cases,
      // Now it reads as filed by the person it names, about their own profile.
      () =>
        harness.setup.query(
          "UPDATE community.report_cases SET target_id=reporter_id WHERE id=$1",
          [cases[0]],
        ),
      "PERSONAL_INFO_OWNER_REVIEW",
    );
  });
});

// A queued target's state committed, and each later call reads its settlement again.
// Once no repeat can read it (its work withheld from AI, or gone), it lands as unknown
// under that code with its audit row, and the run ends instead of waiting for good.
describe("a queued target whose settlement can no longer be read", () => {
  type Seeded = Awaited<ReturnType<typeof workWaitingOnMedia>>;
  const auditCodes = async (runId: string) =>
    (
      await harness.cms(sql`
        SELECT code FROM mcp_audit_events WHERE run_id = ${runId} AND tool IS NULL`)
    )
      .map(({ code }) => String(code))
      .sort();
  const endsUnknown = async (
    made: Json,
    waiting: Json,
    work: string,
    code: string,
  ) => {
    const ended = await follow(waiting.next);
    expect(ended).toMatchObject({
      ok: false,
      code: "PARTIAL",
      runId: made.runId,
      state: "failed",
      done: 1,
      total: 1,
      data: { unknown: [{ index: 0, id: work, code }] },
      meta: { partial: true },
    });
    expect(ended.data.queued).toBeUndefined();
    expect(ended.data.failed).toBeUndefined();
    expect(ended.next).toBeUndefined();
    expect(ended.hint).toContain("can no longer be read here");
    expect(
      (await targetRows(made.runId)).map(({ state, code: stored }) => ({
        state,
        code: stored,
      })),
    ).toEqual([{ state: "unknown", code }]);
    expect(await runRow(made.runId)).toMatchObject({
      state: "failed",
      lease_owner: null,
    });
    // The queued row of the first call, then this one; a replay adds none.
    const filed = [code, "QUEUED"].sort();
    expect(await auditCodes(made.runId)).toEqual(filed);
    expect(await follow(waiting.next)).toMatchObject({
      ok: false,
      code: "PARTIAL",
      state: "failed",
      data: { unknown: [{ index: 0, id: work, code }] },
      meta: { replayed: true },
    });
    expect(await auditCodes(made.runId)).toEqual(filed);
  };

  const CHANGES: readonly (readonly [
    string,
    string,
    (seeded: Seeded) => Promise<unknown>,
  ])[] = [
    [
      "turned self-only",
      "SELF_ONLY_OWNER_REVIEW",
      ({ work }) => seeds.makeSelfOnly(work),
    ],
    [
      "deleted",
      "NOT_FOUND",
      async ({ work }) => {
        // Gone with its revisions, as a hard delete leaves it.
        await harness.setup.query(
          "UPDATE community.works SET public_revision_id=NULL,author_revision_id=NULL WHERE id=$1",
          [work],
        );
        await harness.setup.query(
          "DELETE FROM community.work_revision_items WHERE revision_id IN (SELECT id FROM community.work_revisions WHERE work_id=$1)",
          [work],
        );
        await harness.setup.query(
          "DELETE FROM community.work_revisions WHERE work_id=$1",
          [work],
        );
        await harness.setup.query("DELETE FROM community.works WHERE id=$1", [
          work,
        ]);
      },
    ],
  ];

  it.each(CHANGES)(
    "lands a target whose work was %s while its media jobs ran",
    async (_, code, change) => {
      const seeded = await workWaitingOnMedia();
      const made = await previewHiding(seeded.work);
      const waiting = await follow(made.next);
      expect(waiting).toMatchObject({
        ok: false,
        code: "QUEUED",
        state: "settling",
        data: {
          queued: [{ index: 0, id: seeded.work, state: "media_jobs_open" }],
        },
        next: { tool: "admin_execute", args: { runId: made.runId } },
      });
      // A read that timed out may pass later, so it waits and lands nothing.
      expect(
        await withSettlementTimedOut(() => follow(waiting.next)),
      ).toMatchObject({
        code: "QUEUED",
        state: "settling",
        data: {
          queued: [{ index: 0, id: seeded.work, state: "settlement_unread" }],
        },
        next: { tool: "admin_execute" },
      });
      await change(seeded);
      await endsUnknown(made, waiting, seeded.work, code);
    },
  );

  it("lands a replayed target whose work turned self-only after its settlement went unread", async () => {
    const work = await seeds.newWork(await seeds.newUser());
    const made = await previewHiding(work);
    const waiting = await withSettlementTimedOut(() => follow(made.next));
    expect(waiting).toMatchObject({
      ok: false,
      code: "QUEUED",
      state: "settling",
      data: { queued: [{ index: 0, id: work, state: "settlement_unread" }] },
      next: { tool: "admin_execute", args: { runId: made.runId } },
    });
    // No job refs to read: the next call replays the write under its own key.
    const [stored] = await harness.cms(sql`
      SELECT result FROM mcp_run_targets WHERE run_id = ${made.runId}::uuid`);
    expect(stored!.result).not.toHaveProperty("refs");
    await seeds.makeSelfOnly(work);
    await endsUnknown(made, waiting, work, "SELF_ONLY_OWNER_REVIEW");
  });

  // A retry asks self-only of its own job alone, and a job on a media item passes
  // whatever that item's work is. So its replay answers from its receipt, and only
  // the read of how far the item's withdrawal got is refused, for good.
  const ITEM_CHANGES: readonly (readonly [
    string,
    string,
    (seeded: Seeded) => Promise<unknown>,
  ])[] = [
    [
      "turned self-only",
      "SELF_ONLY_OWNER_REVIEW",
      ({ work }) => seeds.makeSelfOnly(work),
    ],
    [
      "deleted",
      "NOT_FOUND",
      async ({ item }) => {
        await harness.setup.query(
          "DELETE FROM community.work_revision_items WHERE item_id=$1",
          [item],
        );
        await harness.setup.query(
          "DELETE FROM community.media_items WHERE id=$1",
          [item],
        );
      },
    ],
  ];

  /** A sealed retry whose first settlement read timed out: it waits with no job refs. */
  const retryWaitingUnread = async () => {
    const seeded = await workWaitingOnMedia("failed");
    const made = await preview({
      op: "community.retry-publishing-job",
      targets: [{ id: seeded.job }],
    });
    expect(made.next.tool).toBe("admin_execute");
    const waiting = await withReadTimedOut(
      "internal/community/publishing/jobs",
      () => follow(made.next),
    );
    expect(waiting).toMatchObject({
      ok: false,
      code: "QUEUED",
      state: "settling",
      data: {
        queued: [{ index: 0, id: seeded.job, state: "settlement_unread" }],
      },
      next: { tool: "admin_execute", args: { runId: made.runId } },
    });
    // No job refs to read: the next call replays the retry under its own key.
    const [stored] = await harness.cms(sql`
      SELECT result FROM mcp_run_targets WHERE run_id = ${made.runId}::uuid`);
    expect(stored!.result).not.toHaveProperty("refs");
    // The worker finishes the withdrawal, so its item's own read decides.
    await harness.setup.query(
      "UPDATE community.publishing_jobs SET state='succeeded',finished_at=CURRENT_TIMESTAMP WHERE id=$1",
      [seeded.job],
    );
    return { seeded, made, waiting };
  };

  it.each(ITEM_CHANGES)(
    "lands a replayed retry whose item's work was %s after its first settlement read failed",
    async (_, code, change) => {
      const { seeded, made, waiting } = await retryWaitingUnread();
      await change(seeded);
      await endsUnknown(made, waiting, seeded.job, code);
    },
  );

  it("lands a replayed retry whose settlement answer breaks its contract as unknown, as the refs leg does", async () => {
    const { seeded, made, waiting } = await retryWaitingUnread();
    // The item's read answers a count that is not one.
    await withBackendProxy(
      (method, path) =>
        method === "GET" && path.startsWith("internal/community/ai/settlement")
          ? { reply: { open: "none", failed: 0, failedJobs: [] } }
          : "pass",
      () => endsUnknown(made, waiting, seeded.job, "BACKEND_CONTRACT_MISMATCH"),
    );
  });
});

// S8-10: the engine's own read and cancel, over the wire, on the key that made each run.
describe("list.runs and run.cancel", () => {
  const read = async (
    args: Json,
    profile: "read" | "operate" | "full" = "full",
  ) => callTool(harness.clients[profile], "admin_read", args);
  const cancel = (runId: string, profile: "operate" | "full" = "full") =>
    call(
      "admin_execute",
      { requestId: randomUUID(), op: "run.cancel", input: { runId } },
      profile,
    );

  it("lists this key's runs newest first, a run's targets by index and never its input, and another key's as none", async () => {
    const ids = await comments(3);
    const first = await preview({
      op: "community.moderate-comment",
      input: hide,
      targets: ids.map((id) => ({ id })),
    });
    const second = await preview({
      op: "community.moderate-comment",
      input: hide,
      targets: [{ id: ids[0] }],
    });
    const { envelope: listed } = await read({ op: "list.runs" });
    const order = (listed.data.rows as Json[]).map(({ runId }) => runId);
    expect(order).toEqual(expect.arrayContaining([first.runId, second.runId]));
    expect(order.indexOf(second.runId)).toBeLessThan(
      order.indexOf(first.runId),
    );
    expect(listed.data.rows[order.indexOf(first.runId)]).toMatchObject({
      op: "community.moderate-comment",
      class: "reversible",
      state: "previewed",
      count: 3,
      done: 0,
      counts: { pending: 3 },
      needsOwnerConfirmation: false,
    });
    for (const profile of ["read", "operate"] as const) {
      const { envelope } = await read({ op: "list.runs" }, profile);
      expect(
        (envelope.data.rows as Json[]).map(({ runId }) => runId),
      ).not.toEqual(expect.arrayContaining([first.runId]));
      expect(
        (
          await read(
            { op: "list.runs", input: { runId: first.runId } },
            profile,
          )
        ).envelope,
      ).toMatchObject({ ok: false, code: "NOT_FOUND" });
    }
    const page = await read({
      op: "list.runs",
      input: { runId: first.runId },
      pageSize: 2,
    });
    expect(page.envelope).toMatchObject({
      ok: true,
      untrusted: ["/data/about/reason"],
      data: {
        rows: [
          { index: 0, id: ids[0], state: "pending" },
          { index: 1, id: ids[1], state: "pending" },
        ],
        total: 3,
        about: {
          runId: first.runId,
          state: "previewed",
          reason: "Synthetic reason",
        },
      },
      next: { tool: "admin_read" },
    });
    const rest = await read(page.envelope.next.args);
    expect(rest.envelope.data.rows).toEqual([
      { index: 2, id: ids[2], state: "pending" },
    ]);
    expect(rest.envelope.next).toBeUndefined();
    // The frozen input, which holds the action, never comes back.
    for (const { text } of [page, rest]) expect(text).not.toContain('"action"');
  });

  it("cancels a run that waits for the Owner, once; the run then answers RUN_CANCELLED", async () => {
    const records = [newRecord(), newRecord()];
    const made = await preview({
      op: "editorial.save-draft",
      targets: records.map(({ target }) => target),
    });
    const waiting = await withThreshold(1, () =>
      call("admin_execute_irreversible", {
        requestId: randomUUID(),
        previewId: made.runId,
      }),
    );
    expect(waiting).toMatchObject({ code: "AWAITING_OWNER" });
    // Another key's cancel finds no run, and stops nothing.
    expect(await cancel(made.runId, "operate")).toMatchObject({
      ok: false,
      code: "NOT_FOUND",
    });
    const cancelled = await cancel(made.runId);
    expect(cancelled).toMatchObject({
      ok: true,
      data: {
        applied: [made.runId],
        results: [
          {
            index: 0,
            runId: made.runId,
            state: "cancelled",
            counts: { cancelled: 2 },
          },
        ],
      },
    });
    expect(await cancel(made.runId)).toMatchObject({
      ok: true,
      data: { already_applied: [made.runId] },
    });
    expect(
      await call("admin_execute_irreversible", {
        requestId: randomUUID(),
        runId: made.runId,
      }),
    ).toMatchObject({ ok: false, code: "RUN_CANCELLED" });
    for (const { catalogId } of records)
      expect(await recordsNamed(catalogId)).toBe(0);
    expect(await runRow(made.runId)).toMatchObject({
      state: "cancelled",
      common_input: null,
    });
    // Filed with the run it ended.
    const rows = await harness.cms(sql`
      SELECT count(*)::int AS n FROM mcp_audit_events
      WHERE op = 'run.cancel' AND run_id = ${made.runId} AND phase = 'finish' AND ok`);
    expect(rows[0]!.n).toBe(2);
  });

  it("cancels a run stopped part way: what ran stays, the rest never runs", async () => {
    const drafts = [await seedDraft(), await seedDraft(), await seedDraft()];
    const made = await preview({
      op: "editorial.save-draft",
      targets: drafts.map((draft) => editOf(draft, "Cancelled")),
    });
    const real = performance.now.bind(performance);
    let offset = 0;
    const clock = vi
      .spyOn(performance, "now")
      .mockImplementation(() => real() + offset);
    let first: Json;
    try {
      first = await afterFirstCommit(
        () => {
          offset = EXECUTE_BUDGET_MS + 1;
        },
        () => follow(made.next),
      );
    } finally {
      clock.mockRestore();
    }
    expect(first).toMatchObject({ code: "IN_PROGRESS", done: 1 });
    expect(await cancel(made.runId)).toMatchObject({
      ok: true,
      data: {
        results: [{ state: "cancelled", counts: { applied: 1, cancelled: 2 } }],
      },
    });
    expect(await follow(first.next)).toMatchObject({
      ok: false,
      code: "RUN_CANCELLED",
    });
    expect((await draftOf(drafts[0]!.id)).revision).toBe(
      drafts[0]!.revision + 1,
    );
    for (const draft of drafts.slice(1))
      expect((await draftOf(draft.id)).revision).toBe(draft.revision);
    const { envelope } = await read({
      op: "list.runs",
      input: { runId: made.runId },
    });
    expect(
      (envelope.data.rows as Json[]).map(({ index, state }) => ({
        index,
        state,
      })),
    ).toEqual([
      { index: 0, state: "applied" },
      { index: 1, state: "cancelled" },
      { index: 2, state: "cancelled" },
    ]);
  });

  it("refuses to cancel a run another call holds, with a way on", async () => {
    const [id] = await comments(1);
    const made = await preview({
      op: "community.moderate-comment",
      input: hide,
      targets: [{ id }],
    });
    const owner = randomUUID();
    await acquireLease(harness.payload, {
      credential: `key:${harness.keyIds.full}`,
      runId: made.runId,
      owner,
    });
    const busy = await cancel(made.runId);
    expect(busy).toMatchObject({
      ok: false,
      code: "CONCURRENT_OPERATION_BUSY",
      retryable: true,
      next: { tool: "admin_execute", args: { op: "run.cancel" } },
    });
    expect(await runRow(made.runId)).toMatchObject({ state: "previewed" });
    await releaseLease(harness.payload, { runId: made.runId, owner });
    expect(await follow(busy.next)).toMatchObject({ ok: true });
    expect(await runRow(made.runId)).toMatchObject({ state: "cancelled" });
  });
});
