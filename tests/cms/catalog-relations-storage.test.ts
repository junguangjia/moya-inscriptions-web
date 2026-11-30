import { randomUUID } from "node:crypto";

import { CatalogReadService } from "@moya/api";
import {
  closePostgresPool,
  createPostgresPool,
  parsePostgresConfig,
  PostgresCatalogQueryAdapter,
} from "@moya/catalog-postgres";
import {
  CATALOG_RELATION_TYPE_NAMES,
  SYMMETRIC_CATALOG_RELATION_TYPES,
} from "@moya/contracts/internal/editorial";
import { catalogIdSchema } from "@moya/contracts/schemas";
import { MappedStorageUrlResolver } from "@moya/image";
import { afterAll, beforeAll, beforeEach, describe, expect, it } from "vitest";

import {
  contributorAttributionViewSql,
  createPublishedCatalogViewsSql,
  upgradePublishedCatalogMediaViewSql,
} from "admin/published";
import { derivedCatalogDiscoverySql } from "admin/published-discovery";

/**
 * catalog-relations-storage-v1 (#438). The migrated Payload tables are cloned
 * (with their CHECK constraints and indexes) into an owned schema, and the
 * published views are installed there exactly as the migrations install them.
 * Shared CMS content is never read.
 */
const testDatabaseUrl = process.env.CMS_TEST_DATABASE_URL;
if (!testDatabaseUrl)
  throw new Error("CMS_TEST_DATABASE_URL is required for CMS view tests");
const baseConfig = parsePostgresConfig({ DATABASE_URL: testDatabaseUrl });
const schema = `cms_relations_${randomUUID().replaceAll("-", "")}`;
const schemaConnection = new URL(baseConfig.connectionString);
schemaConnection.searchParams.set("options", `-csearch_path=${schema},public`);
const adminPool = createPostgresPool(baseConfig);
const pool = createPostgresPool({
  ...baseConfig,
  connectionString: schemaConnection.toString(),
});
const service = new CatalogReadService(
  new PostgresCatalogQueryAdapter(pool),
  new MappedStorageUrlResolver(new Map()),
);

const sourceTables = [
  "catalogs",
  "catalogs_aliases",
  "catalogs_contributors",
  "catalogs_source_citations",
  "catalogs_source_citations_applies_to",
  "catalogs_media",
  "catalogs_evidence",
  "catalogs_texts",
  "catalog_relations",
  "catalog_first_publications",
  "_catalogs_v",
  "media",
] as const;

beforeAll(async () => {
  await adminPool.query(`CREATE SCHEMA "${schema}"`);
  for (const table of sourceTables)
    await pool.query(
      `CREATE TABLE "${schema}"."${table}" (LIKE public."${table}" INCLUDING ALL)`,
    );
  await pool.query(createPublishedCatalogViewsSql);
  await pool.query(upgradePublishedCatalogMediaViewSql);
  await pool.query(contributorAttributionViewSql);
  await pool.query(
    derivedCatalogDiscoverySql.replace("CREATE OR REPLACE VIEW", "CREATE VIEW"),
  );
}, 20_000);

afterAll(async () => {
  await closePostgresPool(pool);
  try {
    await adminPool.query(`DROP SCHEMA IF EXISTS "${schema}" CASCADE`);
  } finally {
    await closePostgresPool(adminPool);
  }
});

const insertCatalog = async (
  id: number,
  kind: "inscription" | "calligraphy" | "object",
  status: "draft" | "published",
) =>
  pool.query(
    `INSERT INTO catalogs (id, catalog_id, source_id, kind, title, _status)
     VALUES ($1, $2, $3, $4, $5, $6)`,
    [
      id,
      `synthetic-rel-${id}`,
      `synthetic-rel-source-${id}`,
      kind,
      `合成关系资料${id}`,
      status,
    ],
  );

const discovery = async (id: number) =>
  (
    await pool.query<{ filter_metadata: Record<string, unknown> }>(
      "SELECT filter_metadata FROM catalog_discovery WHERE catalog_id = $1",
      [`synthetic-rel-${id}`],
    )
  ).rows[0]?.filter_metadata;

beforeEach(async () => {
  for (const table of sourceTables) await pool.query(`DELETE FROM "${table}"`);
  await insertCatalog(1, "inscription", "published");
  await insertCatalog(2, "inscription", "published");
  await insertCatalog(3, "object", "draft");
  await insertCatalog(4, "inscription", "draft");
});

describe("private object records", () => {
  it("can be stored but never be the published row or a published version", async () => {
    await expect(
      pool.query(`UPDATE catalogs SET _status = 'published' WHERE id = 3`),
    ).rejects.toMatchObject({
      constraint: "catalogs_private_object_never_published",
    });
    await expect(
      pool.query(
        `INSERT INTO _catalogs_v (parent_id, version_catalog_id, version_source_id, version_kind, version__status)
         VALUES (3, 'synthetic-rel-3', 'synthetic-rel-source-3', 'object', 'published')`,
      ),
    ).rejects.toMatchObject({
      constraint: "_catalogs_v_private_object_never_published",
    });
    await pool.query(
      `INSERT INTO _catalogs_v (parent_id, version_catalog_id, version_source_id, version_kind, version__status)
       VALUES (3, 'synthetic-rel-3', 'synthetic-rel-source-3', 'object', 'draft')`,
    );
  });

  it("appears in no public view", async () => {
    for (const view of ["catalog_entries", "catalog_discovery"]) {
      const { rows } = await pool.query(
        `SELECT catalog_id FROM ${view} ORDER BY catalog_id`,
      );
      expect(rows.map(({ catalog_id }) => catalog_id)).toEqual([
        "synthetic-rel-1",
        "synthetic-rel-2",
      ]);
    }
  });
});

describe("typed relations", () => {
  it("stores one row per triple, never a self relation, symmetric pairs once", async () => {
    await pool.query(
      `INSERT INTO catalog_relations (source_id, type, target_id) VALUES
        (1, 'same-site', 3), (4, 'rubbing-of', 1), (1, 'rubbing-of', 4)`,
    );
    await expect(
      pool.query(
        `INSERT INTO catalog_relations (source_id, type, target_id) VALUES (1, 'same-site', 3)`,
      ),
    ).rejects.toMatchObject({ code: "23505" });
    await expect(
      pool.query(
        `INSERT INTO catalog_relations (source_id, type, target_id) VALUES (3, 'same-site', 1)`,
      ),
    ).rejects.toMatchObject({
      constraint: "catalog_relations_symmetric_order",
    });
    await expect(
      pool.query(
        `INSERT INTO catalog_relations (source_id, type, target_id) VALUES (2, 'copy-of', 2)`,
      ),
    ).rejects.toMatchObject({ constraint: "catalog_relations_not_self" });
    await expect(
      pool.query(
        `INSERT INTO catalog_relations (source_id, type, target_id) VALUES (1, 'sister-of', 2)`,
      ),
    ).rejects.toMatchObject({ code: "22P02" });
  });

  it("keeps every symmetric type in canonical order, every directed type free", async () => {
    for (const type of SYMMETRIC_CATALOG_RELATION_TYPES)
      await expect(
        pool.query(
          `INSERT INTO catalog_relations (source_id, type, target_id) VALUES (2, $1, 1)`,
          [type],
        ),
      ).rejects.toMatchObject({
        constraint: "catalog_relations_symmetric_order",
      });
    for (const type of CATALOG_RELATION_TYPE_NAMES.filter(
      (name) => !SYMMETRIC_CATALOG_RELATION_TYPES.includes(name),
    ))
      await pool.query(
        `INSERT INTO catalog_relations (source_id, type, target_id) VALUES (2, $1, 1)`,
        [type],
      );
  });

  it("finds a record's relations from either side through an index", async () => {
    await pool.query(
      `INSERT INTO catalog_relations (source_id, type, target_id, note) VALUES
        (4, 'rubbing-of', 1, '合成说明'), (1, 'same-site', 3, NULL)`,
    );
    const { rows } = await pool.query(
      `SELECT r.type::text AS type,
              CASE WHEN r.source_id = c.id THEN 'source' ELSE 'target' END AS side,
              other.catalog_id AS other
         FROM catalogs c
         JOIN catalog_relations r ON c.id IN (r.source_id, r.target_id)
         JOIN catalogs other ON other.id = CASE WHEN r.source_id = c.id THEN r.target_id ELSE r.source_id END
        WHERE c.catalog_id = 'synthetic-rel-1'
        ORDER BY r.type`,
    );
    expect(rows).toEqual([
      { type: "rubbing-of", side: "target", other: "synthetic-rel-4" },
      { type: "same-site", side: "source", other: "synthetic-rel-3" },
    ]);
    const indexes = (
      await pool.query<{ indexdef: string }>(
        `SELECT indexdef FROM pg_indexes WHERE schemaname = $1 AND tablename = 'catalog_relations'`,
        [schema],
      )
    ).rows.map(({ indexdef }) => indexdef);
    expect(indexes.some((d) => /\(source_id, type, target_id\)/u.test(d))).toBe(
      true,
    );
    expect(indexes.some((d) => /\(target_id, type\)/u.test(d))).toBe(true);
  });
});

describe("filter metadata derived from structured fields", () => {
  it("fills every dimension a published record has data for, including 传", async () => {
    await pool.query(
      `UPDATE catalogs SET
        dynasty_state = 'VALUE', dynasty_value = '  唐 ',
        province_state = 'VALUE', province_value = '陕西',
        script_style_state = 'UNKNOWN'
       WHERE id = 1`,
    );
    await pool.query(
      `INSERT INTO catalogs_contributors (id, _parent_id, _order, name, role, attribution) VALUES
        ('c1', 1, 1, '合成撰文者', 'textAuthor', NULL),
        ('c2', 1, 2, '合成书者', 'calligrapher', 'traditional'),
        ('c3', 1, 3, '合成书者', 'textAuthor', NULL),
        ('c4', 4, 1, '草稿书者', 'calligrapher', NULL)`,
    );
    expect(await discovery(1)).toEqual({
      dynasty: { state: "VALUE", values: ["唐"] },
      textAuthor: { state: "VALUE", values: ["合成书者", "合成撰文者"] },
      calligrapher: { state: "VALUE", values: ["合成书者"] },
      originalRegion: { state: "VALUE", values: ["陕西"] },
      script: { state: "UNKNOWN", values: [] },
    });
  });

  it("leaves a dimension unsupplied when the field has no usable value", async () => {
    await pool.query(
      `UPDATE catalogs SET
        dynasty_state = 'VALUE', dynasty_value = $1,
        province_state = 'VALUE', province_value = E'陕西\\n长安',
        script_style_state = 'NOT_APPLICABLE'
       WHERE id = 2`,
      ["长".repeat(81)],
    );
    expect(await discovery(2)).toEqual({
      dynasty: { state: "UNSUPPLIED", values: [] },
      textAuthor: { state: "UNSUPPLIED", values: [] },
      calligrapher: { state: "UNSUPPLIED", values: [] },
      originalRegion: { state: "UNSUPPLIED", values: [] },
      script: { state: "UNSUPPLIED", values: [] },
    });
  });

  it("never derives a filter sentinel or a token longer than 80 UTF-16 units", async () => {
    await pool.query(
      `INSERT INTO catalogs_contributors (id, _parent_id, _order, name, role) VALUES
        ('c1', 1, 1, '@unknown', 'calligrapher'),
        ('c2', 1, 2, $1, 'calligrapher'),
        ('c3', 1, 3, $2, 'calligrapher')`,
      ["𠮷".repeat(41), "𠮷".repeat(40)],
    );
    expect((await discovery(1))?.calligrapher).toEqual({
      state: "VALUE",
      values: ["𠮷".repeat(40)],
    });
  });

  it("keeps a hand-filled dimension exactly as entered", async () => {
    await pool.query(
      `UPDATE catalogs SET
        dynasty_state = 'VALUE', dynasty_value = '唐',
        filter_metadata_dynasty_state = 'VALUE', filter_metadata_dynasty_tokens = E'盛唐\\n唐',
        filter_metadata_calligrapher_state = 'UNKNOWN'
       WHERE id = 1`,
    );
    await pool.query(
      `INSERT INTO catalogs_contributors (id, _parent_id, _order, name, role) VALUES
        ('c1', 1, 1, '合成书者', 'calligrapher')`,
    );
    const metadata = await discovery(1);
    expect(metadata?.dynasty).toEqual({
      state: "VALUE",
      values: ["盛唐", "唐"],
    });
    expect(metadata?.calligrapher).toEqual({ state: "UNKNOWN", values: [] });
  });
});

describe("public read of 传 and private fields", () => {
  it("serves 传 on the published contributor and nothing for a plain one", async () => {
    await pool.query(
      `INSERT INTO catalogs_contributors (id, _parent_id, _order, name, role, attribution) VALUES
        ('c1', 1, 1, '合成书者', 'calligrapher', 'traditional'),
        ('c2', 1, 2, '合成撰文者', 'textAuthor', NULL)`,
    );
    const detail = await service.getById(
      catalogIdSchema.parse("synthetic-rel-1"),
    );
    expect(detail?.contributors).toEqual([
      { name: "合成书者", role: "calligrapher", attribution: "traditional" },
      { name: "合成撰文者", role: "textAuthor" },
    ]);
  });

  it("selects no evidence, photo role or relation column in any public view", async () => {
    await pool.query(
      `INSERT INTO catalogs_evidence (id, _parent_id, _order, text) VALUES ('e1', 1, 1, '年代读自展签')`,
    );
    const { rows } = await pool.query<{
      table_name: string;
      column_name: string;
    }>(
      `SELECT table_name, column_name FROM information_schema.columns
        WHERE table_schema = $1
          AND table_name IN (SELECT table_name FROM information_schema.views WHERE table_schema = $1)`,
      [schema],
    );
    expect(rows.length).toBeGreaterThan(0);
    for (const { table_name, column_name } of rows) {
      expect(column_name).not.toMatch(/evidence|parts|relation|owner_note/u);
      // `scope` exists only as the citation scope, never on an image view.
      if (column_name === "scope")
        expect(table_name).toBe("catalog_source_citation_scopes");
    }
    const definitions = (
      await pool.query<{ definition: string }>(
        `SELECT definition FROM pg_views WHERE schemaname = $1`,
        [schema],
      )
    ).rows.map(({ definition }) => definition);
    for (const definition of definitions)
      expect(definition).not.toMatch(
        /catalogs_evidence|catalogs_texts|catalog_relations/u,
      );
  });
});
