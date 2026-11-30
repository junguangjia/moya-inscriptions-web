import { randomBytes, randomUUID } from "node:crypto";

import { sql, type PostgresAdapter } from "@payloadcms/db-postgres";
import {
  createLocalReq,
  getPayload,
  type Payload,
  type TypedUser,
} from "payload";
import sharp from "sharp";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";

import { readDraft, saveDraft } from "admin/editorial";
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
const rowsOf = async (query: ReturnType<typeof sql>) =>
  (await (payload.db as unknown as PostgresAdapter).drizzle.execute(query))
    .rows;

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
    ).rejects.toThrow();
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
    ).rejects.toThrow();
    const a = await create("automation-a");
    await expect(
      payload.create({
        collection: "catalog-relations",
        req: await reqFor(automation),
        overrideAccess: false,
        data: { source: a.id, type: "related", target: a.id + 1 },
      }),
    ).rejects.toThrow();
  });
});
