import { randomBytes, randomUUID } from "node:crypto";
import path from "node:path";

import type { Client } from "@modelcontextprotocol/sdk/client/index.js";
import {
  ADMIN_MCP_TEXT_CAP_BYTES,
  adminMcpEnvelopeSchema,
} from "@moya/contracts/internal/admin-mcp";
import { CATALOG_PART_OF_DEPTH_MAX } from "@moya/contracts/internal/editorial";
import { sql, type PostgresAdapter } from "@payloadcms/db-postgres";
import {
  createLocalReq,
  getPayload,
  type Payload,
  type SanitizedConfig,
  type TypedUser,
} from "payload";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";

import {
  adminOpMeta,
  issueRunTicket,
  runTarget,
  type AdminOpContext,
} from "admin/admin-mcp";
import { saveDraft } from "admin/editorial";

import {
  connectClient,
  serveRoutes,
  syntheticCatalogDraft,
} from "./admin-mcp-wire.js";

/**
 * catalog-intake-upload-v1 S1 (#454, amendment 2026-12-02 section 2 items 1 and
 * 3): the directed `part-of` relation through the real collection, and the three
 * relation ops as real JSON-RPC over a real socket with the official client. Behavior
 * Matrix rows: "A part-of cycle or a second whole" and "Relation op as a reviewer or
 * automation account". Every test seeds its own records, so it passes alone on an
 * empty database and on a used one.
 */
if (process.env.CMS_ENVIRONMENT !== "synthetic")
  throw new Error("SYNTHETIC_CMS_TARGET_REQUIRED");

type Json = Record<string, any>; // eslint-disable-line @typescript-eslint/no-explicit-any

const run = randomUUID();
const password = randomBytes(24).toString("hex");

let config: SanitizedConfig;
let payload: Payload;
let server: Awaited<ReturnType<typeof serveRoutes>>;
let owner: TypedUser;
let automation: TypedUser;
let reviewer: TypedUser;
let client: Client;

const adapter = () => payload.db as unknown as PostgresAdapter;
const rowsOf = async (query: ReturnType<typeof sql>) =>
  (await adapter().drizzle.execute(query)).rows;
const reqFor = (user: TypedUser) => createLocalReq({ user }, payload);

let seeded = 0;
const seed = async (name: string) => {
  seeded += 1;
  const catalogId = `relation-ops-${name}-${seeded}-${run}`;
  const saved = await saveDraft(await reqFor(owner), {
    idempotencyKey: `${run}:seed:${seeded}`,
    content: {
      ...syntheticCatalogDraft(
        catalogId,
        `relation-ops-source-${seeded}-${run}`,
      ),
      title: `合成${name}`,
    },
  });
  return { id: saved.id, catalogId };
};

/** One relation through the collection, as the Admin's own form writes it. */
const relate = async (
  source: number,
  type: string,
  target: number,
  user: TypedUser = owner,
) =>
  payload.create({
    collection: "catalog-relations",
    req: await reqFor(user),
    overrideAccess: false,
    depth: 0,
    data: { source, type: type as never, target },
  });

const call = async (name: string, args: Json): Promise<Json> => {
  const result = await client.callTool({ name, arguments: args });
  const text = (result.content as { text: string }[])[0]!.text;
  expect(Buffer.byteLength(text)).toBeLessThanOrEqual(ADMIN_MCP_TEXT_CAP_BYTES);
  const envelope = adminMcpEnvelopeSchema.parse(result.structuredContent);
  expect(result.isError === true).toBe(!envelope.ok);
  return envelope as Json;
};
const execute = (op: string, input: Json) =>
  call("admin_execute", { requestId: randomUUID(), op, input });
const read = (op: string, input: Json) => call("admin_read", { op, input });
const rowOf = (answer: Json) => answer.data.results[0] as Json;
/** The one target's refusal, wherever its state files it. */
const refusalOf = (answer: Json) =>
  [
    ...(answer.data?.failed ?? []),
    ...(answer.data?.conflict ?? []),
    ...(answer.data?.unknown ?? []),
  ][0] as Json;

const contextFor = async (user: TypedUser): Promise<AdminOpContext> => ({
  req: await reqFor(user),
  key: {} as never,
  requestKey: `${run}:${randomUUID()}`,
});

const relationsBetween = async (a: number, b: number) =>
  rowsOf(sql`
    SELECT source_id, type::text AS type, target_id FROM catalog_relations
    WHERE (source_id = ${a} AND target_id = ${b}) OR (source_id = ${b} AND target_id = ${a})
    ORDER BY id`);

beforeAll(async () => {
  vi.stubEnv("COMMUNITY_OPERATOR_BASE_URL", "");
  vi.stubEnv("COMMUNITY_OPERATOR_TOKEN", "");
  config = await (await import("admin/config")).default;
  payload = await getPayload({ config });
  const account = (name: string, role: string) =>
    payload.create({
      collection: "users",
      overrideAccess: true,
      data: {
        email: `relation-ops-${name}-${run}@example.invalid`,
        password,
        role: role as never,
        scopeCatalogIds: [],
      },
    });
  owner = await account("owner", "owner");
  automation = await account("automation", "automation");
  reviewer = await account("reviewer", "reviewer");
  const ai = await account("ai", "ai_operator");
  const secret = randomBytes(32).toString("hex");
  await payload.create({
    collection: "payload-mcp-api-keys",
    overrideAccess: true,
    data: {
      user: ai.id,
      label: "synthetic-relation-ops-full",
      enableAPIKey: true,
      apiKey: secret,
      toolProfile: "full",
    } as never,
  });
  server = await serveRoutes(config);
  client = (
    await connectClient(server.endpoint, {
      authorization: ["Bearer", secret].join(" "),
    })
  ).client;
}, 60_000);

afterAll(async () => {
  await client?.close();
  await server?.close();
  await payload?.destroy();
  vi.unstubAllEnvs();
});

describe("part-of through the collection", () => {
  it("is directed and gives a record at most one whole", async () => {
    const part = await seed("part");
    const whole = await seed("whole");
    const other = await seed("other-whole");
    const sibling = await seed("sibling");
    const stored = await relate(part.id, "part-of", whole.id);
    expect([stored.source, stored.target].map(Number)).toEqual([
      part.id,
      whole.id,
    ]);
    // A whole has many parts.
    await relate(sibling.id, "part-of", whole.id);
    await expect(relate(part.id, "part-of", other.id)).rejects.toMatchObject({
      data: { code: "RELATION_WHOLE_EXISTS" },
    });
    // The index refuses a second whole even where the hook is not asked.
    await expect(
      adapter().drizzle.execute(sql`
        INSERT INTO catalog_relations (source_id, type, target_id, updated_at, created_at)
        VALUES (${part.id}, 'part-of', ${other.id}, now(), now())`),
    ).rejects.toMatchObject({ cause: { code: "23505" } });
    expect(await relationsBetween(part.id, other.id)).toEqual([]);
  });

  it("refuses a loop of two and of three", async () => {
    const a = await seed("loop-a");
    const b = await seed("loop-b");
    await relate(a.id, "part-of", b.id);
    await expect(relate(b.id, "part-of", a.id)).rejects.toMatchObject({
      data: { code: "RELATION_CYCLE" },
    });
    const c = await seed("loop-c");
    const d = await seed("loop-d");
    const e = await seed("loop-e");
    await relate(c.id, "part-of", d.id);
    await relate(d.id, "part-of", e.id);
    await expect(relate(e.id, "part-of", c.id)).rejects.toMatchObject({
      data: { code: "RELATION_CYCLE" },
    });
    expect(await relationsBetween(e.id, c.id)).toEqual([]);
  });

  it("lets a part-of's own note be edited, and refuses editing it into a loop", async () => {
    const a = await seed("edit-a");
    const b = await seed("edit-b");
    const c = await seed("edit-c");
    const ab = await relate(a.id, "part-of", b.id);
    await relate(b.id, "part-of", c.id);
    const req = await reqFor(owner);
    const edited = await payload.update({
      collection: "catalog-relations",
      id: ab.id,
      req,
      overrideAccess: false,
      depth: 0,
      data: { note: "合成说明" },
    });
    expect(edited.note).toBe("合成说明");
    const bc = (
      await payload.find({
        collection: "catalog-relations",
        req: await reqFor(owner),
        overrideAccess: false,
        depth: 0,
        where: { source: { equals: b.id } },
      })
    ).docs[0]!;
    await expect(
      payload.update({
        collection: "catalog-relations",
        id: bc.id,
        req: await reqFor(owner),
        overrideAccess: false,
        depth: 0,
        data: { target: a.id },
      }),
    ).rejects.toMatchObject({ data: { code: "RELATION_CYCLE" } });
  });

  it("leaves the symmetric and the other directed types as they were", async () => {
    const part = await seed("sym-part");
    const whole = await seed("sym-whole");
    const third = await seed("sym-third");
    await relate(part.id, "part-of", whole.id);
    // Beside a part-of, the same pair may hold other relations.
    const symmetric = await relate(whole.id, "same-site", part.id);
    expect([symmetric.source, symmetric.target].map(Number)).toEqual(
      [part.id, whole.id].sort((x, y) => x - y),
    );
    await relate(part.id, "related", third.id);
    await relate(part.id, "same-site", third.id);
    await relate(part.id, "rubbing-of", third.id);
    await relate(third.id, "copy-of", part.id);
    expect(
      (await relationsBetween(part.id, third.id)).map(({ type }) => type),
    ).toEqual(["related", "same-site", "rubbing-of", "copy-of"]);
  });

  it("stays closed to a reviewer's and an automation account's write", async () => {
    const a = await seed("closed-a");
    const b = await seed("closed-b");
    for (const user of [reviewer, automation])
      await expect(relate(a.id, "part-of", b.id, user)).rejects.toMatchObject({
        status: 403,
      });
    expect(await relationsBetween(a.id, b.id)).toEqual([]);
  });
});

describe("part-of under writes that run together", () => {
  it("refuses a bulk update that would relink rows, and stores no loop", async () => {
    const a = await seed("bulk-a");
    const b = await seed("bulk-b");
    const r1 = await relate(a.id, "rubbing-of", b.id);
    const r2 = await relate(b.id, "copy-of", a.id);
    const where = { id: { in: [r1.id, r2.id] } };
    await expect(
      payload.update({
        collection: "catalog-relations",
        where,
        data: { type: "part-of" },
        req: await reqFor(owner),
        overrideAccess: false,
      }),
    ).rejects.toMatchObject({ status: 403 });
    await expect(
      payload.update({
        collection: "catalog-relations",
        where,
        data: { type: "part-of" },
        req: await reqFor(owner),
        overrideAccess: true,
      }),
    ).rejects.toMatchObject({ data: { code: "RELATION_BULK_EDIT_REFUSED" } });
    expect(
      (await relationsBetween(a.id, b.id)).map(({ type }) => type),
    ).toEqual(["rubbing-of", "copy-of"]);
    // Notes alone may still be edited in bulk where the API allows it.
    const notes = await payload.update({
      collection: "catalog-relations",
      where,
      data: { note: "合成批量说明" },
      req: await reqFor(owner),
      overrideAccess: true,
    });
    expect(notes.errors).toEqual([]);
  });

  it("lets at most one of two writes at once close a loop, on either path", async () => {
    const a = await seed("race-a");
    const b = await seed("race-b");
    const settled = await Promise.allSettled([
      relate(a.id, "part-of", b.id),
      relate(b.id, "part-of", a.id),
    ]);
    expect(settled.filter(({ status }) => status === "fulfilled")).toHaveLength(
      1,
    );
    expect(
      settled.flatMap((result) =>
        result.status === "rejected"
          ? [(result.reason as { data?: { code?: string } }).data?.code]
          : [],
      ),
    ).toEqual(["RELATION_CYCLE"]);
    expect(await relationsBetween(a.id, b.id)).toHaveLength(1);
    const c = await seed("race-c");
    const d = await seed("race-d");
    const answers = await Promise.all([
      execute("relation.create", {
        source: c.catalogId,
        type: "part-of",
        target: d.catalogId,
      }),
      execute("relation.create", {
        source: d.catalogId,
        type: "part-of",
        target: c.catalogId,
      }),
    ]);
    expect(answers.map(({ ok }) => ok).sort()).toEqual([false, true]);
    expect(refusalOf(answers.find(({ ok }) => !ok)!)).toMatchObject({
      code: "RELATION_CYCLE",
    });
    expect(await relationsBetween(c.id, d.id)).toHaveLength(1);
  });

  it("bounds a chain at its link limit, joined chains included, and never refuses a note edit for it", async () => {
    // 66 records; links 0→1 … 62→63 written straight to the table, as 63 links.
    const chain = [];
    for (let index = 0; index < CATALOG_PART_OF_DEPTH_MAX + 2; index += 1)
      chain.push(await seed(`chain-${index}`));
    for (let index = 0; index < CATALOG_PART_OF_DEPTH_MAX - 1; index += 1)
      await adapter().drizzle.execute(sql`
        INSERT INTO catalog_relations (source_id, type, target_id, updated_at, created_at)
        VALUES (${chain[index]!.id}, 'part-of', ${chain[index + 1]!.id}, now(), now())`);
    const top = CATALOG_PART_OF_DEPTH_MAX - 1;
    // 63 parts below the source, nothing above the target: 64 links in all.
    await relate(chain[top]!.id, "part-of", chain[top + 1]!.id);
    // One more link on top makes 65.
    await expect(
      relate(chain[top + 1]!.id, "part-of", chain[top + 2]!.id),
    ).rejects.toMatchObject({ data: { code: "RELATION_CHAIN_TOO_DEEP" } });
    const [first] = await rowsOf(sql`
      SELECT id FROM catalog_relations
      WHERE source_id = ${chain[0]!.id} AND type::text = 'part-of'`);
    const edited = await payload.update({
      collection: "catalog-relations",
      id: Number(first!.id),
      req: await reqFor(owner),
      overrideAccess: false,
      depth: 0,
      data: { note: "链底" },
    });
    expect(edited.note).toBe("链底");
  });

  it("offers no duplicate of a relation", async () => {
    const a = await seed("duplicate-a");
    const b = await seed("duplicate-b");
    const stored = await relate(a.id, "related", b.id);
    await expect(
      payload.duplicate({
        collection: "catalog-relations",
        id: stored.id,
        req: await reqFor(owner),
        overrideAccess: false,
      }),
    ).rejects.toBeDefined();
    expect(await relationsBetween(a.id, b.id)).toHaveLength(1);
  });
});

describe("relation.create", () => {
  it("writes a part-of by catalogId and returns the same row for the same relation", async () => {
    const part = await seed("create-part");
    const whole = await seed("create-whole");
    const input = {
      source: part.catalogId,
      type: "part-of",
      target: whole.catalogId,
      note: "合成依据",
    };
    const first = await execute("relation.create", input);
    expect(first).toMatchObject({ ok: true, code: "OK" });
    expect(rowOf(first)).toMatchObject({
      type: "part-of",
      source: {
        id: part.id,
        catalogId: part.catalogId,
        title: "合成create-part",
      },
      target: { id: whole.id, catalogId: whole.catalogId },
      note: "合成依据",
    });
    const id = rowOf(first).id as number;
    expect(first.data.applied).toEqual([id]);
    const again = await execute("relation.create", input);
    expect(again).toMatchObject({ ok: true, code: "OK" });
    expect(rowOf(again)).toMatchObject({ id, type: "part-of" });
    expect(again.data.already_applied).toEqual([id]);
    expect(await relationsBetween(part.id, whole.id)).toEqual([
      { source_id: part.id, type: "part-of", target_id: whole.id },
    ]);
    // The same triple with another note is not this op's to change.
    const changed = await execute("relation.create", {
      ...input,
      note: "另一说明",
    });
    expect(changed.ok).toBe(false);
    expect(refusalOf(changed)).toMatchObject({ code: "RELATION_EXISTS" });
  });

  it("stores a symmetric pair once, whichever way it is sent", async () => {
    const a = await seed("create-sym-a");
    const b = await seed("create-sym-b");
    const [low, high] = a.id < b.id ? [a, b] : [b, a];
    const first = await execute("relation.create", {
      source: high.id,
      type: "same-site",
      target: low.catalogId,
    });
    expect(rowOf(first)).toMatchObject({
      source: { id: low.id },
      target: { id: high.id },
    });
    const reversed = await execute("relation.create", {
      source: low.catalogId,
      type: "same-site",
      target: high.catalogId,
    });
    expect(rowOf(reversed).id).toBe(rowOf(first).id);
    expect(await relationsBetween(a.id, b.id)).toHaveLength(1);
  });

  it("refuses a loop, a second whole, a self relation and an unknown record by name", async () => {
    const a = await seed("create-loop-a");
    const b = await seed("create-loop-b");
    const c = await seed("create-loop-c");
    expect(
      (
        await execute("relation.create", {
          source: a.catalogId,
          type: "part-of",
          target: b.catalogId,
        })
      ).ok,
    ).toBe(true);
    for (const [input, code] of [
      [{ source: b.id, type: "part-of", target: a.id }, "RELATION_CYCLE"],
      [
        { source: a.id, type: "part-of", target: c.id },
        "RELATION_WHOLE_EXISTS",
      ],
      [{ source: c.id, type: "related", target: c.catalogId }, "RELATION_SELF"],
      [
        { source: `missing-${run}`, type: "related", target: c.id },
        "NOT_FOUND",
      ],
    ] as const) {
      const answer = await execute("relation.create", input);
      expect(answer.ok, code).toBe(false);
      expect(refusalOf(answer), code).toMatchObject({ code });
    }
    expect(await relationsBetween(a.id, c.id)).toEqual([]);
  });
});

describe("list.relations", () => {
  it("reads a record's relations from its own side, both directions, a page at a time", async () => {
    const whole = await seed("list-whole");
    const first = await seed("list-first");
    const second = await seed("list-second");
    const site = await seed("list-site");
    await relate(first.id, "part-of", whole.id);
    await relate(second.id, "part-of", whole.id);
    const note = await payload.create({
      collection: "catalog-relations",
      req: await reqFor(owner),
      overrideAccess: false,
      depth: 0,
      data: {
        source: site.id,
        type: "same-site",
        target: whole.id,
        note: "合成同处",
      },
    });
    const ofWhole = await read("list.relations", {
      catalogId: whole.catalogId,
    });
    expect(ofWhole).toMatchObject({ ok: true });
    expect(ofWhole.data.record).toEqual({
      id: whole.id,
      catalogId: whole.catalogId,
      title: "合成list-whole",
    });
    expect(ofWhole.data.totalDocs).toBe(3);
    expect(
      ofWhole.data.relations.map(
        ({ type, direction, label, other }: Json) =>
          `${type} ${direction} ${label} ${other.catalogId}`,
      ),
    ).toEqual([
      `part-of incoming 有部分 ${first.catalogId}`,
      `part-of incoming 有部分 ${second.catalogId}`,
      `same-site symmetric 同处 ${site.catalogId}`,
    ]);
    expect(ofWhole.data.relations[2]).toMatchObject({
      id: note.id,
      note: "合成同处",
    });
    const ofPart = await read("list.relations", { catalogId: first.id });
    expect(ofPart.data.relations).toEqual([
      expect.objectContaining({
        type: "part-of",
        direction: "outgoing",
        label: "是…的一部分",
        other: {
          id: whole.id,
          catalogId: whole.catalogId,
          title: "合成list-whole",
        },
      }),
    ]);
    const paged = await read("list.relations", {
      catalogId: whole.catalogId,
      pageSize: 2,
    });
    expect(paged.data.relations).toHaveLength(2);
    expect(paged.data.totalPages).toBe(2);
    expect(paged.next).toMatchObject({
      tool: "admin_read",
      args: { op: "list.relations", input: { page: 2, pageSize: 2 } },
    });
    const rest = await call("admin_read", paged.next.args);
    expect(rest.data.relations.map(({ id }: Json) => id)).toEqual([note.id]);
    expect(rest.next).toBeUndefined();
    expect(
      (await read("list.relations", { catalogId: `missing-${run}` })).code,
    ).toBe("NOT_FOUND");
  });
});

describe("relation.delete", () => {
  const previewDelete = (targets: readonly Json[]) =>
    call("admin_preview", {
      requestId: randomUUID(),
      op: "relation.delete",
      targets,
    });
  const executeRun = (previewId: string) =>
    call("admin_execute_irreversible", { requestId: randomUUID(), previewId });

  it("runs only after a preview, names what it loses and its type, and deletes the one relation", async () => {
    const a = await seed("delete-a");
    const b = await seed("delete-b");
    const stored = await relate(a.id, "part-of", b.id);
    const kept = await relate(a.id, "related", b.id);
    const target = {
      id: stored.id,
      expected: { source: a.catalogId, type: "part-of", target: b.catalogId },
    };
    const direct = await call("admin_execute", {
      requestId: randomUUID(),
      op: "relation.delete",
      input: target,
    });
    expect(direct).toMatchObject({ ok: false });
    expect([
      "USE_PREVIEW",
      "USE_EXECUTE_IRREVERSIBLE",
      "PREVIEW_REQUIRED",
    ]).toContain(direct.code);
    expect(await relationsBetween(a.id, b.id)).toHaveLength(2);
    const preview = await previewDelete([target]);
    expect(preview).toMatchObject({
      ok: true,
      data: {
        op: "relation.delete",
        class: "irreversible",
        count: 1,
        sealed: true,
        consequences: ["relation_deleted_permanently"],
        impact: { "part-of": 1 },
      },
    });
    expect(await relationsBetween(a.id, b.id)).toHaveLength(2);
    expect(await executeRun(preview.data.previewId)).toMatchObject({
      ok: true,
      state: "succeeded",
      done: 1,
    });
    expect(await relationsBetween(a.id, b.id)).toEqual([
      { source_id: a.id, type: "related", target_id: b.id },
    ]);
    expect(
      (await rowsOf(sql`SELECT 1 FROM catalog_relations WHERE id = ${kept.id}`))
        .length,
    ).toBe(1);
    // The same delete again, as a repeat after a lost answer sends it: its effect
    // is already in place, so it lands as applied and deletes nothing else.
    const again = await previewDelete([target]);
    expect(await executeRun(again.data.previewId)).toMatchObject({
      ok: true,
      state: "succeeded",
      done: 1,
    });
    expect(await relationsBetween(a.id, b.id)).toHaveLength(1);
  });

  it("finds its own effect on a repeat of the same target after a lost answer", async () => {
    const a = await seed("delete-repeat-a");
    const b = await seed("delete-repeat-b");
    const stored = await relate(b.id, "same-site", a.id);
    const input = {
      id: stored.id,
      expected: { source: b.id, type: "same-site", target: a.catalogId },
    };
    const context = {
      ...(await contextFor(owner)),
      run: issueRunTicket(randomUUID()),
    };
    const first = await runTarget(
      adminOpMeta["relation.delete"],
      input,
      0,
      context,
      "irreversible",
    );
    expect(first).toMatchObject({ state: "applied", id: stored.id });
    const repeat = await runTarget(
      adminOpMeta["relation.delete"],
      input,
      0,
      { ...context, requestKey: `${run}:${randomUUID()}` },
      "irreversible",
    );
    expect(repeat).toMatchObject({ state: "already_applied" });
    expect(await relationsBetween(a.id, b.id)).toEqual([]);
  });

  it("refuses a row that no longer is the relation the caller read", async () => {
    const a = await seed("delete-moved-a");
    const b = await seed("delete-moved-b");
    const c = await seed("delete-moved-c");
    const stored = await relate(a.id, "rubbing-of", b.id);
    const moved = await previewDelete([
      {
        id: stored.id,
        expected: { source: a.id, type: "rubbing-of", target: c.id },
      },
    ]);
    const answer = await executeRun(moved.data.previewId);
    expect(answer.ok).toBe(false);
    expect(JSON.stringify(answer)).toContain("STATE_CONFLICT");
    expect(await relationsBetween(a.id, b.id)).toHaveLength(1);
  });
});

describe("the relation ops refuse every role but the Owner's and the operator AI's", () => {
  it("refuses a reviewer and an automation account before anything is read or written", async () => {
    const a = await seed("role-a");
    const b = await seed("role-b");
    const stored = await relate(a.id, "related", b.id);
    for (const user of [reviewer, automation]) {
      const create = await runTarget(
        adminOpMeta["relation.create"],
        { source: a.id, type: "part-of", target: b.id },
        0,
        await contextFor(user),
        "reversible",
      );
      expect(create).toMatchObject({
        state: "failed",
        code: "AUTHORIZATION_REQUIRED",
      });
      const remove = await runTarget(
        adminOpMeta["relation.delete"],
        {
          id: stored.id,
          expected: { source: a.id, type: "related", target: b.id },
        },
        0,
        {
          ...(await contextFor(user)),
          run: issueRunTicket(randomUUID()),
        },
        "irreversible",
      );
      expect(remove).toMatchObject({
        state: "failed",
        code: "AUTHORIZATION_REQUIRED",
      });
      const list = await adminOpMeta["list.relations"].run!(
        { catalogId: a.id },
        await contextFor(user),
      );
      expect(list).toMatchObject({ ok: false, code: "NOT_FOUND" });
    }
    expect(await relationsBetween(a.id, b.id)).toEqual([
      { source_id: a.id, type: "related", target_id: b.id },
    ]);
  });
});

type Migration = Record<"up" | "down", (args: unknown) => Promise<void>>;
const migration = async (name: string) =>
  (await import(
    /* @vite-ignore */
    path.join(adapter().migrationDir, `${name}.ts`)
  )) as Migration;

/** On the real schema, in a transaction that is always rolled back. */
const inRolledBackTransaction = async <T>(
  work: (tx: PostgresAdapter["drizzle"]) => Promise<T>,
): Promise<T> => {
  let result: { value: T } | undefined;
  await adapter()
    .drizzle.transaction(async (tx) => {
      await tx.execute(sql`SET LOCAL lock_timeout = '5s'`);
      result = {
        value: await work(tx as unknown as PostgresAdapter["drizzle"]),
      };
      tx.rollback();
    })
    .catch((error: unknown) => {
      if (result === undefined) throw error;
    });
  return result!.value;
};

describe("migrations down and up (amendment 2026-12-02 section 5)", () => {
  const partOf = "20261202_100000_catalog_relation_part_of";
  const oneWhole = "20261202_100100_catalog_relation_one_whole";
  const state = async (tx: PostgresAdapter["drizzle"]) => {
    const { rows } = await tx.execute(sql`
      SELECT
        to_regclass('catalog_relations_one_whole_idx') IS NOT NULL AS one_whole,
        'part-of' = ANY (enum_range(NULL::enum_catalog_relations_type)::text[]) AS part_of`);
    return rows[0] as Record<string, unknown>;
  };

  it("refuses the rollback while a part-of exists, and runs down and up again without one", async () => {
    const a = await seed("rollback-a");
    const b = await seed("rollback-b");
    await relate(a.id, "part-of", b.id);
    const result = await inRolledBackTransaction(async (tx) => {
      await tx.execute(sql`SAVEPOINT refused`);
      const refused = await (await migration(partOf)).down({ db: tx }).then(
        () => undefined,
        (failure: unknown) => String(failure),
      );
      await tx.execute(sql`ROLLBACK TO SAVEPOINT refused`);
      await tx.execute(
        sql`DELETE FROM catalog_relations WHERE type::text = 'part-of'`,
      );
      const before = await state(tx);
      await (await migration(oneWhole)).down({ db: tx });
      await (await migration(partOf)).down({ db: tx });
      const down = await state(tx);
      await (await migration(partOf)).up({ db: tx });
      await (await migration(oneWhole)).up({ db: tx });
      return { refused, before, down, up: await state(tx) };
    });
    expect(result.refused).toContain("CATALOG_RELATION_PART_OF_IN_USE");
    expect(result.before).toEqual({ one_whole: true, part_of: true });
    // PostgreSQL cannot drop one enum value: it stays, unused.
    expect(result.down).toEqual({ one_whole: false, part_of: true });
    expect(result.up).toEqual(result.before);
    expect(await relationsBetween(a.id, b.id)).toHaveLength(1);
  });
});
