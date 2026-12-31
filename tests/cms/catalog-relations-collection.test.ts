import { randomBytes, randomUUID } from "node:crypto";
import path from "node:path";

import { sql, type PostgresAdapter } from "@payloadcms/db-postgres";
import {
  createLocalReq,
  getPayload,
  type Payload,
  type TypedUser,
} from "payload";
import sharp from "sharp";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";

import { prepareCatalogDelivery, readDraft, saveDraft } from "admin/editorial";
import { selectedMediaSnapshot } from "admin/media-snapshot";

import { syntheticCatalogDraft } from "./admin-mcp-wire.js";

/**
 * catalog-relations-storage-v1 (#438) through the real Payload collections:
 * the new fields round-trip, an object record is never published, and the
 * relation collection keeps its rules and stays Owner-only.
 */
if (process.env.CMS_ENVIRONMENT !== "synthetic")
  throw new Error("SYNTHETIC_CMS_TARGET_REQUIRED");

const run = randomUUID();
const password = randomBytes(24).toString("hex");
const catalogId = (name: string) => `relations-${name}-${run}`;

let payload: Payload;
let owner: TypedUser;
let automation: TypedUser;
const reqFor = (user: TypedUser) => createLocalReq({ user }, payload);
const adapter = () => payload.db as unknown as PostgresAdapter;
const rowsOf = async (query: ReturnType<typeof sql>) =>
  (await adapter().drizzle.execute(query)).rows;

const create = async (
  name: string,
  extra: Record<string, unknown> = {},
  user: TypedUser = owner,
) =>
  saveDraft(await reqFor(user), {
    idempotencyKey: `${run}:${name}:create`,
    content: {
      ...syntheticCatalogDraft(catalogId(name), `source-${name}-${run}`),
      ...extra,
    },
  });

const syntheticMedia = async (name: string, owningCatalog: string) => {
  const bytes = await sharp({
    create: { width: 3, height: 2, channels: 3, background: "white" },
  })
    .png()
    .toBuffer();
  const media = await payload.create({
    collection: "media",
    req: await reqFor(owner),
    overrideAccess: false,
    data: {
      mediaId: `relations-media-${name}-${run}`,
      catalogId: owningCatalog,
      use: "catalog",
      origin: "upload",
      objectKey: "",
      sha256: "",
      alt: "Synthetic original",
      rights: "Synthetic fixture",
      orderConfidence: "HIGH",
    },
    file: {
      name: `synthetic-${name}.png`,
      data: bytes,
      mimetype: "image/png",
      size: bytes.length,
    },
  });
  return selectedMediaSnapshot({ ...media }, owningCatalog, [])!;
};

beforeAll(async () => {
  vi.stubEnv("COMMUNITY_OPERATOR_BASE_URL", "");
  vi.stubEnv("COMMUNITY_OPERATOR_TOKEN", "");
  const config = await (await import("admin/config")).default;
  payload = await getPayload({ config });
  const account = (name: string, role: "owner" | "automation") =>
    payload.create({
      collection: "users",
      overrideAccess: true,
      data: {
        email: `relations-${name}-${run}@example.invalid`,
        password,
        role,
        scopeCatalogIds:
          role === "automation" ? [catalogId("automation-a")] : [],
      },
    });
  owner = await account("owner", "owner");
  automation = await account("automation", "automation");
});

afterAll(async () => {
  vi.unstubAllEnvs();
});

describe("new Catalog fields through Payload", () => {
  it("round-trips 传, evidence and the image roles", async () => {
    const bytes = await sharp({
      create: { width: 3, height: 2, channels: 3, background: "white" },
    })
      .png()
      .toBuffer();
    const media = await payload.create({
      collection: "media",
      req: await reqFor(owner),
      overrideAccess: false,
      data: {
        mediaId: `relations-media-${run}`,
        catalogId: catalogId("fields"),
        use: "catalog",
        origin: "upload",
        objectKey: "",
        sha256: "",
        alt: "Synthetic original",
        rights: "Synthetic fixture",
        orderConfidence: "HIGH",
      },
      file: {
        name: "synthetic.png",
        data: bytes,
        mimetype: "image/png",
        size: bytes.length,
      },
    });
    const saved = await create("fields", {
      contributors: [
        { name: "合成书者", role: "calligrapher", attribution: "traditional" },
        { name: "合成撰文者", role: "textAuthor" },
      ],
      evidence: [{ text: "年代读自展签" }, { text: "书者据旧传" }],
      media: [
        {
          ...selectedMediaSnapshot({ ...media }, catalogId("fields"), [])!,
          scope: "detail",
          parts: ["碑阴", "题跋"],
        },
      ],
    });
    const { content } = await readDraft(await reqFor(owner), { id: saved.id });
    expect(content.contributors).toEqual([
      { name: "合成书者", role: "calligrapher", attribution: "traditional" },
      { name: "合成撰文者", role: "textAuthor" },
    ]);
    expect(content.evidence).toEqual([
      { text: "年代读自展签" },
      { text: "书者据旧传" },
    ]);
    expect(content.media[0]).toMatchObject({
      scope: "detail",
      parts: ["碑阴", "题跋"],
    });
  });

  it("leaves a record without the new fields exactly as before", async () => {
    const saved = await create("plain");
    const { content, fingerprint } = await readDraft(await reqFor(owner), {
      id: saved.id,
    });
    expect(fingerprint).toBe(saved.fingerprint);
    expect(Object.keys(content)).not.toContain("evidence");
    expect(content.contributors).toEqual([]);
  });
});

describe("clearing and reordering the new lists", () => {
  it("moves tags with their photo and clears the last tag", async () => {
    const id = catalogId("reorder");
    const first = await syntheticMedia("reorder-1", id);
    const second = await syntheticMedia("reorder-2", id);
    const saved = await create("reorder", {
      evidence: [{ text: "年代读自展签" }],
      media: [
        {
          ...first,
          position: 0,
          isRepresentative: true,
          parts: ["碑阳"],
          scope: "whole",
        },
        { ...second, position: 1, isRepresentative: false },
      ],
    });
    const swapped = await saveDraft(await reqFor(owner), {
      id: saved.id,
      expectedRevision: saved.revision,
      idempotencyKey: `${run}:reorder:swap`,
      content: {
        ...syntheticCatalogDraft(id, `source-reorder-${run}`),
        evidence: [],
        media: [
          { ...second, position: 0, isRepresentative: true },
          {
            ...first,
            position: 1,
            isRepresentative: false,
            parts: ["碑阳"],
            scope: "whole",
          },
        ],
      },
    });
    let { content } = await readDraft(await reqFor(owner), { id: saved.id });
    expect(
      content.media.map(({ mediaId, parts, scope }) => ({
        mediaId,
        parts,
        scope,
      })),
    ).toEqual([
      { mediaId: second.mediaId, parts: undefined, scope: undefined },
      { mediaId: first.mediaId, parts: ["碑阳"], scope: "whole" },
    ]);
    expect(content.evidence).toBeUndefined();
    await saveDraft(await reqFor(owner), {
      id: saved.id,
      expectedRevision: swapped.revision,
      idempotencyKey: `${run}:reorder:clear`,
      content: {
        ...syntheticCatalogDraft(id, `source-reorder-${run}`),
        media: [
          { ...second, position: 0, isRepresentative: true },
          { ...first, position: 1, isRepresentative: false, parts: [] },
        ],
      },
    });
    ({ content } = await readDraft(await reqFor(owner), { id: saved.id }));
    expect(content.media.map(({ parts }) => parts)).toEqual([
      undefined,
      undefined,
    ]);
  });

  it("clears published evidence when the next publication has none", async () => {
    const id = catalogId("evidence");
    const saved = await create("evidence", {
      evidence: [{ text: "年代读自展签" }],
    });
    const published = await payload.update({
      collection: "catalogs",
      id: saved.id,
      data: { revision: saved.revision, _status: "published" },
      req: await reqFor(owner),
      user: owner,
      overrideAccess: false,
    });
    expect(
      await rowsOf(
        sql`SELECT text FROM catalogs_evidence WHERE _parent_id = ${saved.id}`,
      ),
    ).toEqual([{ text: "年代读自展签" }]);
    const cleared = await saveDraft(await reqFor(owner), {
      id: saved.id,
      expectedRevision: Number(published.revision),
      idempotencyKey: `${run}:evidence:clear`,
      content: {
        ...syntheticCatalogDraft(id, `source-evidence-${run}`),
        evidence: [],
      },
    });
    await payload.update({
      collection: "catalogs",
      id: saved.id,
      data: { revision: cleared.revision, _status: "published" },
      req: await reqFor(owner),
      user: owner,
      overrideAccess: false,
    });
    expect(
      await rowsOf(
        sql`SELECT text FROM catalogs_evidence WHERE _parent_id = ${saved.id}`,
      ),
    ).toEqual([]);
  });
});

describe("private object records", () => {
  it("saves as a draft and refuses publication", async () => {
    const saved = await create("object", { kind: "object" });
    await expect(
      payload.update({
        collection: "catalogs",
        id: saved.id,
        data: { revision: saved.revision, _status: "published" },
        req: await reqFor(owner),
        user: owner,
        overrideAccess: false,
      }),
    ).rejects.toMatchObject({ data: { code: "OBJECT_NOT_PUBLISHABLE" } });
    const [row] = await rowsOf(
      sql`SELECT _status::text AS status, kind::text AS kind FROM catalogs WHERE id = ${saved.id}`,
    );
    expect(row).toEqual({ status: "draft", kind: "object" });
  });

  it("is never prepared for public delivery", async () => {
    const saved = await create("object-delivery", { kind: "object" });
    await expect(
      prepareCatalogDelivery(await reqFor(owner), {
        id: saved.id,
        expectedRevision: saved.revision,
        expectedFingerprint: saved.fingerprint,
        idempotencyKey: `${run}:object-delivery:prepare`,
      }),
    ).rejects.toMatchObject({ code: "OBJECT_NOT_PUBLISHABLE" });
  });
});

describe("catalog-relations collection", () => {
  it("stores symmetric pairs once, keeps directed ones, refuses a self relation", async () => {
    const a = await create("rel-a");
    const b = await create("rel-b");
    const req = await reqFor(owner);
    const symmetric = await payload.create({
      collection: "catalog-relations",
      req,
      overrideAccess: false,
      depth: 0,
      data: { source: b.id, type: "same-site", target: a.id },
    });
    expect([symmetric.source, symmetric.target].map(Number)).toEqual(
      [a.id, b.id].sort((x, y) => x - y),
    );
    const directed = await payload.create({
      collection: "catalog-relations",
      req: await reqFor(owner),
      overrideAccess: false,
      depth: 0,
      data: {
        source: b.id,
        type: "rubbing-of",
        target: a.id,
        note: "合成说明",
      },
    });
    expect([directed.source, directed.target].map(Number)).toEqual([
      b.id,
      a.id,
    ]);
    await expect(
      payload.create({
        collection: "catalog-relations",
        req: await reqFor(owner),
        overrideAccess: false,
        data: { source: a.id, type: "copy-of", target: a.id },
      }),
    ).rejects.toMatchObject({ data: { code: "RELATION_SELF" } });
    await expect(
      payload.create({
        collection: "catalog-relations",
        req: await reqFor(owner),
        overrideAccess: false,
        data: { source: a.id, type: "same-site", target: b.id },
      }),
    ).rejects.toMatchObject({ status: 400, name: "ValidationError" });
    const both = await payload.find({
      collection: "catalog-relations",
      req: await reqFor(owner),
      overrideAccess: false,
      depth: 0,
      where: {
        or: [{ source: { equals: a.id } }, { target: { equals: a.id } }],
      },
    });
    expect(both.docs.map(({ type }) => type).sort()).toEqual([
      "rubbing-of",
      "same-site",
    ]);
  });

  it("is invisible and closed to an automation account", async () => {
    await expect(
      payload.find({
        collection: "catalog-relations",
        req: await reqFor(automation),
        overrideAccess: false,
      }),
    ).rejects.toMatchObject({ status: 403 });
    const a = await create("automation-a");
    const b = await create("automation-b");
    await expect(
      payload.create({
        collection: "catalog-relations",
        req: await reqFor(automation),
        overrideAccess: false,
        data: { source: a.id, type: "related", target: b.id },
      }),
    ).rejects.toMatchObject({ status: 403 });
  });
});

type Migration = Record<"up" | "down", (args: unknown) => Promise<void>>;
const migration = async (name: string) =>
  (await import(
    /* @vite-ignore */
    path.join(adapter().migrationDir, `${name}.ts`)
  )) as Migration;

/**
 * The rollback contract of amendment 2026-11-30 §5.2, on the real schema in a
 * transaction that is always rolled back (CMS files run one at a time).
 */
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

describe("migrations down and up (amendment §5.2)", () => {
  const kind = "20261130_130000_catalog_object_kind";
  const storage = "20261130_130022_catalog_relations_storage";
  const state = async (tx: PostgresAdapter["drizzle"]) => {
    const { rows } = await tx.execute(sql`
      SELECT
        to_regclass('catalog_relations') IS NOT NULL AS relations,
        to_regclass('catalogs_evidence') IS NOT NULL AS evidence,
        (SELECT relacl::text FROM pg_class WHERE oid = 'catalog_contributors'::regclass) AS contributors_acl,
        (SELECT relacl::text FROM pg_class WHERE oid = 'catalog_discovery'::regclass) AS discovery_acl,
        EXISTS (SELECT 1 FROM information_schema.columns
          WHERE table_name = 'catalog_contributors' AND column_name = 'attribution') AS attribution_column,
        EXISTS (SELECT 1 FROM information_schema.columns
          WHERE table_name = 'catalogs_contributors' AND column_name = 'attribution') AS attribution_stored,
        position('jsonb_agg' IN pg_get_viewdef('catalog_discovery'::regclass)) > 0 AS derived_filters,
        'object' = ANY (enum_range(NULL::enum_catalogs_kind)::text[]) AS object_kind`);
    return rows[0] as Record<string, unknown>;
  };

  it("refuses the rollback before dropping anything while an object record exists", async () => {
    await create("rollback-object", { kind: "object" });
    const after = await inRolledBackTransaction(async (tx) => {
      // Count the statements each down sends: the refusal must be raised by
      // the guard, before any statement that drops or replaces something.
      const refused = async (name: string) => {
        const sent: string[] = [];
        const counting = {
          execute: (query: Parameters<typeof tx.execute>[0]) => {
            sent.push(
              JSON.stringify(
                (query as { queryChunks?: unknown }).queryChunks ?? query,
              ),
            );
            return tx.execute(query);
          },
        };
        await tx.execute(sql`SAVEPOINT refused`);
        const error = await (await migration(name)).down({ db: counting }).then(
          () => undefined,
          (failure: unknown) => failure,
        );
        await tx.execute(sql`ROLLBACK TO SAVEPOINT refused`);
        return { error: String(error), sent };
      };
      return { storage: await refused(storage), kind: await refused(kind) };
    });
    expect(after.storage.error).toContain("CATALOG_OBJECT_KIND_IN_USE");
    expect(after.storage.sent).toHaveLength(2);
    expect(after.storage.sent[0]).toContain("lock_timeout");
    expect(after.storage.sent[1]).toContain("CATALOG_OBJECT_KIND_IN_USE");
    expect(after.kind.error).toContain("CATALOG_OBJECT_KIND_IN_USE");
  });

  it("runs down and up again, keeping the public views' grants", async () => {
    const result = await inRolledBackTransaction(async (tx) => {
      await tx.execute(
        sql`UPDATE catalogs SET kind = 'inscription' WHERE kind::text = 'object'`,
      );
      await tx.execute(
        sql`UPDATE _catalogs_v SET version_kind = 'inscription' WHERE version_kind::text = 'object'`,
      );
      // A fresh test database has no grants on these views; give them one so
      // the comparison below checks that the grants survive, not NULL = NULL.
      await tx.execute(
        sql`GRANT SELECT ON catalog_contributors, catalog_discovery TO PUBLIC`,
      );
      const before = await state(tx);
      await (await migration(storage)).down({ db: tx });
      await (await migration(kind)).down({ db: tx });
      const down = await state(tx);
      await (await migration(kind)).up({ db: tx });
      await (await migration(storage)).up({ db: tx });
      return { before, down, up: await state(tx) };
    });
    expect(result.before.contributors_acl).toContain("=r/");
    expect(result.before.discovery_acl).toContain("=r/");
    expect(result.before).toMatchObject({
      relations: true,
      evidence: true,
      attribution_column: true,
      attribution_stored: true,
      derived_filters: true,
      object_kind: true,
    });
    expect(result.down).toEqual({
      ...result.before,
      relations: false,
      evidence: false,
      attribution_stored: false,
      derived_filters: false,
      // The view keeps an always-NULL column so its grants survive; the enum
      // value stays because PostgreSQL cannot drop it.
    });
    expect(result.up).toEqual(result.before);
  });
});
