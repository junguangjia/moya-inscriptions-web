import { randomBytes, randomUUID } from "node:crypto";
import { readFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";

import {
  AuthorCommunityService,
  CommunityConflictError,
  CommunityIdempotencyConflictError,
  CommunityInputError,
  CommunityNamedConflictError,
  CommunityNotFoundError,
} from "@moya/api";
import { TimelineSnapshots } from "@moya/backend-runtime";
import {
  createPostgresPool,
  parsePostgresConfig,
} from "@moya/catalog-postgres";
import {
  PostgresCommunityDiscoveryAdapter,
  PostgresTimelineOperatorAdapter,
  runCommunityMigrations,
} from "@moya/community-postgres";
import { timelineSchema } from "@moya/contracts/schemas";
import {
  createTimelineEntryCommandSchema,
  updateTimelineEntryCommandSchema,
} from "@moya/contracts/internal/community-operator";
import { afterAll, beforeAll, describe, expect, it, vi } from "vitest";

import {
  assertSyntheticTestDatabaseUrl,
  requireSyntheticTestDatabaseUrl,
} from "./synthetic-test-database.js";

import type {
  AuthorCommunityPort,
  CatalogPublicationPort,
  DiscoveryCardRecord,
  StorageUrlResolver,
} from "@moya/api";

/*
 * home-timeline-v1 (Issue #384 r3) on a dedicated synthetic database with its
 * own App and public read roles, so reads and writes run with exactly the named
 * grants and no other suite meets its rows: the migration's checks and indexes,
 * the App role's column grants, the public read over both connections (linked
 * published, linked unpublished, unlinked, ordering, hidden rows left out), the
 * operator writes (receipts, versions, named refusals, any number of rows),
 * the Backend's kept list over them and the guarded import. Each case seeds the
 * rows it reads, so it passes alone. The published Catalog relations are
 * stand-in tables. Content is synthetic.
 */

type Pool = ReturnType<typeof createPostgresPool>;

interface ImportCounts {
  readonly entries: number;
  readonly replaced: number;
  readonly operatorEdited: number;
  readonly hidden: number;
}
interface ImportScript {
  applyImport(
    pool: Pool,
    entries: readonly ImportEntry[],
    options?: { readonly replaceOperatorEdits?: boolean },
  ): Promise<ImportCounts>;
  TIMELINE_MIGRATION_ID: string;
}
interface ImportEntry {
  readonly id: string;
  readonly title: string;
  readonly fullTitle: string;
  readonly startYear: number;
  readonly endYear: number;
  readonly precision: string;
  readonly dateLabel: string | null;
  readonly onAxis: boolean;
  readonly chapter: string;
  readonly polity: string | null;
  readonly disputed: boolean;
  readonly groupId: string | null;
  readonly groupTitle: string | null;
  readonly province: string | null;
  readonly holder: string | null;
  readonly catalogId: string | null;
  readonly position: number;
}

const root = fileURLToPath(new URL("../../../", import.meta.url));
const targetUrl = requireSyntheticTestDatabaseUrl();
const guard = (await import(
  new URL("../../../scripts/disposable-test-target.mjs", import.meta.url).href
)) as {
  disposableTestTargetProbeSql: string;
  assertDisposableTestTarget(rows: unknown, database: string): string;
};
const importScript = (await import(
  new URL("../../../scripts/import-timeline.mjs", import.meta.url).href
)) as ImportScript;

const poolFor = (url: string) =>
  createPostgresPool(parsePostgresConfig({ DATABASE_URL: url }));
const administration = poolFor(targetUrl);
const SLOW = 120_000;
const hex = (bytes = 16) => randomBytes(bytes).toString("hex");

const suffix = hex(6);
const database = `timeline_${suffix}_synthetic_test`;
const appRole = `timeline_app_${suffix}`;
const publicRole = `timeline_pub_${suffix}`;
let setup: Pool;
let app: Pool;
let publicRead: Pool;
let created = { database: false, app: false, public: false };

const runtimeGrant = async () =>
  (
    await readFile(
      `${root}/infra/development/work-publishing/grant-runtime.sql`,
      "utf8",
    )
  ).replaceAll(':"app_role"', `"${appRole}"`);

beforeAll(async () => {
  guard.assertDisposableTestTarget(
    (await administration.query(guard.disposableTestTargetProbeSql)).rows,
    assertSyntheticTestDatabaseUrl(targetUrl),
  );
  const appPassword = hex(32);
  const publicPassword = hex(32);
  await administration.query(
    `CREATE ROLE ${appRole} LOGIN PASSWORD '${appPassword}' NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOREPLICATION NOINHERIT`,
  );
  created = { ...created, app: true };
  await administration.query(
    `CREATE ROLE ${publicRole} LOGIN PASSWORD '${publicPassword}' NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE NOREPLICATION NOINHERIT`,
  );
  created = { ...created, public: true };
  await administration.query(`CREATE DATABASE ${database}`);
  created = { ...created, database: true };
  const url = (login?: {
    readonly role: string;
    readonly password: string;
  }) => {
    const value = new URL(targetUrl);
    value.pathname = `/${database}`;
    if (login !== undefined) {
      value.username = login.role;
      value.password = login.password;
    }
    return value.toString();
  };
  setup = poolFor(url());
  await runCommunityMigrations(setup, `${root}/database/community-migrations`);
  await setup.query(
    "CREATE TABLE public.catalog_entries(catalog_id text PRIMARY KEY,province text,province_state text); CREATE TABLE public.catalog_discovery(catalog_id text PRIMARY KEY,kind text,title text,aliases varchar[],first_published_at timestamptz,filter_metadata jsonb); CREATE TABLE public.catalog_media(catalog_id text,media_id text,object_key text,width integer,height integer,is_representative boolean,position integer NOT NULL DEFAULT 0); CREATE TABLE public.article_entries(article_id text PRIMARY KEY,title text)",
  );
  await setup.query(await runtimeGrant());
  await setup.query(
    (
      await readFile(
        `${root}/infra/development/catalog-media/grant-public-read.sql`,
        "utf8",
      )
    ).replaceAll(':"public_read_role"', `"${publicRole}"`),
  );
  await setup.query(
    `GRANT SELECT ON public.catalog_entries, public.catalog_discovery, public.catalog_media TO "${publicRole}"`,
  );
  app = poolFor(url({ role: appRole, password: appPassword }));
  publicRead = poolFor(url({ role: publicRole, password: publicPassword }));
}, SLOW);

afterAll(async () => {
  await app?.end();
  await publicRead?.end();
  await setup?.end();
  if (created.database)
    await administration.query(
      `DROP DATABASE IF EXISTS ${database} WITH (FORCE)`,
    );
  if (created.app) await administration.query(`DROP ROLE IF EXISTS ${appRole}`);
  if (created.public)
    await administration.query(`DROP ROLE IF EXISTS ${publicRole}`);
  await administration.end();
}, SLOW);

const entry = (
  id: string,
  overrides: Partial<ImportEntry> = {},
): ImportEntry => ({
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
  ...overrides,
});
const code = async (attempt: Promise<unknown>) =>
  attempt.then(
    () => "committed",
    (error: { readonly code?: string }) => error.code,
  );
const storedIds = async () =>
  (
    await setup.query<{ entry_id: string }>(
      "SELECT entry_id FROM community.timeline_entries ORDER BY entry_id",
    )
  ).rows.map(({ entry_id }) => entry_id);
/**
 * A case's own rows: the set emptied, then imported, so every row starts at
 * version 1 whatever ran before.
 */
const seed = async (rows: readonly ImportEntry[]) => {
  await setup.query("DELETE FROM community.timeline_entries");
  await importScript.applyImport(setup, rows);
};

describe("timeline migration", () => {
  it("records the migration in the ledger the import checks", async () => {
    expect(
      (
        await setup.query(
          "SELECT migration_id FROM community.schema_migrations WHERE migration_id=$1",
          [importScript.TIMELINE_MIGRATION_ID],
        )
      ).rows,
    ).toHaveLength(1);
  });

  it("creates the unique link and the read order indexes", async () => {
    const definitions = (
      await setup.query<{ indexdef: string }>(
        "SELECT indexdef FROM pg_indexes WHERE schemaname='community' AND tablename='timeline_entries' AND indexname<>'timeline_entries_pkey' ORDER BY indexname",
      )
    ).rows.map(({ indexdef }) => indexdef);
    expect(definitions).toHaveLength(2);
    expect(definitions[0]).toMatch(
      /^CREATE UNIQUE INDEX timeline_entries_catalog_id_unique .*\(catalog_id\) WHERE \(catalog_id IS NOT NULL\)$/u,
    );
    expect(definitions[1]).toMatch(
      /timeline_entries_order .*\(start_year, "?position"?, entry_id\)$/u,
    );
  });

  it.each([
    ["year 0", { startYear: 0, endYear: 1 }],
    ["an end before the start", { startYear: 700, endYear: 650 }],
    ["an unknown precision", { precision: "decade" }],
    ["an unknown chapter", { chapter: "未知" }],
    ["a group id without a title", { groupId: "group-a" }],
    ["a group title without an id", { groupTitle: "合成组" }],
    ["an invalid id", { id: "Not Valid" }],
    ["a blank title", { title: "" }],
    ["a padded title", { title: " 合成 " }],
    ["a negative position", { position: -1 }],
  ] satisfies readonly [string, Partial<ImportEntry>][])(
    "refuses %s",
    async (_name, overrides) => {
      // Refused or not, the flag lets the import reach its insert whatever is stored.
      await expect(
        code(
          importScript.applyImport(setup, [entry("check", overrides)], {
            replaceOperatorEdits: true,
          }),
        ),
      ).resolves.toBe("23514");
    },
    SLOW,
  );

  it("refuses a second row linking one Catalog record", async () => {
    await expect(
      code(
        importScript.applyImport(
          setup,
          [
            entry("first", { catalogId: "catalog-one" }),
            entry("second", { catalogId: "catalog-one" }),
          ],
          { replaceOperatorEdits: true },
        ),
      ),
    ).resolves.toBe("23505");
  });

  it("starts a row at version 1 by the import, and refuses other actors and versions", async () => {
    const insert = (columns: string, values: string) =>
      code(
        setup.query(
          `INSERT INTO community.timeline_entries(entry_id,title,full_title,start_year,end_year,precision,on_axis,chapter,disputed,position${columns})
           VALUES('actor-check','合成','合成',618,618,'year',true,'唐',false,0${values})`,
        ),
      );
    for (const [columns, values] of [
      [",version", ",0"],
      [",created_by", ",'someone'"],
      [",updated_by", ",'ai'"],
    ] as const)
      await expect(insert(columns, values)).resolves.toBe("23514");
    try {
      await expect(insert("", "")).resolves.toBe("committed");
      expect(
        (
          await setup.query(
            "SELECT version,hidden_at,created_by,updated_by,created_at=updated_at AS same FROM community.timeline_entries WHERE entry_id='actor-check'",
          )
        ).rows,
      ).toEqual([
        {
          version: 1,
          hidden_at: null,
          created_by: "import",
          updated_by: "import",
          same: true,
        },
      ]);
    } finally {
      await setup.query(
        "DELETE FROM community.timeline_entries WHERE entry_id='actor-check'",
      );
    }
  });
});

describe("timeline grants", () => {
  const tableLevel = async () =>
    (
      await setup.query<{ privilege_type: string }>(
        "SELECT privilege_type FROM information_schema.role_table_grants WHERE grantee=$1 AND table_schema='community' AND table_name='timeline_entries' ORDER BY 1",
        [appRole],
      )
    ).rows.map(({ privilege_type }) => privilege_type);
  const columnLevel = async () =>
    (
      await setup.query<{ name: string; insert: boolean; update: boolean }>(
        `SELECT a.attname AS name,
           has_column_privilege($1, a.attrelid, a.attnum, 'INSERT') AS insert,
           has_column_privilege($1, a.attrelid, a.attnum, 'UPDATE') AS update
         FROM pg_attribute a
         WHERE a.attrelid='community.timeline_entries'::regclass AND a.attnum>0 AND NOT a.attisdropped
         ORDER BY a.attnum`,
        [appRole],
      )
    ).rows;
  // The columns the operator adapter's INSERT names; a new row takes its
  // version, visibility and times from the column defaults.
  const inserted = [
    "entry_id",
    "title",
    "full_title",
    "start_year",
    "end_year",
    "precision",
    "date_label",
    "on_axis",
    "chapter",
    "polity",
    "disputed",
    "group_id",
    "group_title",
    "province",
    "holder",
    "catalog_id",
    "position",
    "created_by",
    "updated_by",
  ];
  const fixed = ["entry_id", "created_by", "created_at"];
  const expectRuntimeGrants = async () => {
    expect(await tableLevel()).toEqual(["SELECT"]);
    const columns = await columnLevel();
    expect(columns).toHaveLength(23);
    for (const { name, insert, update } of columns)
      expect({ name, insert, update }).toEqual({
        name,
        insert: inserted.includes(name),
        update: !fixed.includes(name),
      });
  };

  it("gives the App role reads, column inserts and column updates, idempotently, and the public role nothing", async () => {
    await expectRuntimeGrants();
    await setup.query(await runtimeGrant());
    await expectRuntimeGrants();
    for (const write of [
      "UPDATE community.timeline_entries SET entry_id='renamed'",
      "UPDATE community.timeline_entries SET created_by='owner'",
      "UPDATE community.timeline_entries SET created_at=now()",
      "DELETE FROM community.timeline_entries",
      "TRUNCATE community.timeline_entries",
      ...[
        ["version", "7"],
        ["hidden_at", "now()"],
        ["created_at", "now()"],
        ["updated_at", "now()"],
      ].map(
        ([column, value]) =>
          `INSERT INTO community.timeline_entries(entry_id,title,full_title,start_year,end_year,precision,on_axis,chapter,disputed,position,${column})
           VALUES('grant-check','合成','合成',618,618,'year',true,'唐',false,0,${value})`,
      ),
    ])
      await expect(code(app.query(write))).resolves.toBe("42501");
    await expect(
      code(publicRead.query("SELECT 1 FROM community.timeline_entries")),
    ).resolves.toBe("42501");
  });

  it("narrows an earlier table-level or wider column grant back to the columns", async () => {
    await setup.query(
      `GRANT INSERT, UPDATE ON community.timeline_entries TO "${appRole}"`,
    );
    expect(await tableLevel()).toEqual(["INSERT", "SELECT", "UPDATE"]);
    await setup.query(await runtimeGrant());
    await expectRuntimeGrants();
    // The column inserts an earlier draft of these grants gave.
    await setup.query(
      `GRANT INSERT (version, hidden_at, created_at, updated_at) ON community.timeline_entries TO "${appRole}"`,
    );
    await setup.query(await runtimeGrant());
    await expectRuntimeGrants();
  });

  it("reads the design doc's App-role preflight all true, and false for each residue", async () => {
    const sql =
      /App-role preflight, read-only, after step 2[\s\S]*?```sql\n([\s\S]*?)```/u.exec(
        await readFile(`${root}/docs/development/home-timeline-v1.md`, "utf8"),
      )?.[1];
    expect(sql).toBeTypeOf("string");
    const preflight = async () =>
      (await setup.query(sql!.replaceAll(":'app_role'", `'${appRole}'`))).rows;
    const granted = {
      reads: true,
      creates: true,
      edits: true,
      no_delete: true,
      no_truncate: true,
      events: true,
      receipts: true,
    };
    expect(await preflight()).toEqual([granted]);
    // What an older or wider grant path could leave on a retained role.
    const residue =
      "INSERT (version), UPDATE (created_by), DELETE, TRUNCATE ON community.timeline_entries";
    try {
      await setup.query(`GRANT ${residue} TO "${appRole}"`);
      expect(await preflight()).toEqual([
        {
          ...granted,
          creates: false,
          edits: false,
          no_delete: false,
          no_truncate: false,
        },
      ]);
    } finally {
      await setup.query(`REVOKE ${residue} FROM "${appRole}"`);
    }
    expect(await preflight()).toEqual([granted]);
    await expectRuntimeGrants();
  });
});

describe("timeline read and import", () => {
  const published = `catalog-${hex(8)}`;
  const textOnly = `catalog-${hex(8)}`;
  const unpublished = `catalog-${hex(8)}`;
  const mediaId = `media-${hex(8)}`;
  const objectKey = `display/v1/media_${hex(16)}/${hex(32)}.webp`;
  const adapter = () =>
    new PostgresCommunityDiscoveryAdapter(app, { catalogPool: publicRead });

  beforeAll(async () => {
    await setup.query(
      "INSERT INTO public.catalog_media(catalog_id,media_id,object_key,width,height,is_representative,position) VALUES($1,$2,$3,1200,800,true,0)",
      [published, mediaId, objectKey],
    );
  }, SLOW);
  /** Each case's rows and published records: a case may withdraw one or replace the rows. */
  const seedRead = async () => {
    await setup.query(
      "INSERT INTO public.catalog_discovery(catalog_id,kind,title,aliases,first_published_at,filter_metadata) VALUES($1,'inscription','合成已发布',ARRAY[]::varchar[],NULL,'{}'::jsonb),($2,'inscription','合成无图',ARRAY[]::varchar[],NULL,'{}'::jsonb) ON CONFLICT (catalog_id) DO NOTHING",
      [published, textOnly],
    );
    await seed([
      entry("year-later", { startYear: 650, endYear: 650 }),
      entry("same-year-b", { startYear: -221, endYear: -221, position: 1 }),
      entry("same-year-a", { startYear: -221, endYear: -221, position: 1 }),
      entry("same-year-first", {
        startYear: -221,
        endYear: -221,
        position: 0,
        chapter: "秦",
      }),
      entry("shelf-tang", {
        onAxis: false,
        precision: "dynasty",
        endYear: 907,
        startYear: 618,
        position: 5,
      }),
      entry("linked-published", {
        startYear: 700,
        endYear: 700,
        catalogId: published,
      }),
      entry("linked-text-only", {
        startYear: 701,
        endYear: 701,
        catalogId: textOnly,
      }),
      entry("linked-unpublished", {
        startYear: 702,
        endYear: 702,
        catalogId: unpublished,
      }),
    ]);
  };

  it("returns rows ordered by start year, position and id", async () => {
    await seedRead();
    const { entries } = await adapter().timeline();
    expect(entries.map(({ id }) => id)).toEqual([
      "same-year-first",
      "same-year-a",
      "same-year-b",
      "shelf-tang",
      "year-later",
      "linked-published",
      "linked-text-only",
      "linked-unpublished",
    ]);
  });

  it("keeps a link only for a published record and resolves its image", async () => {
    await seedRead();
    const resolver: StorageUrlResolver = {
      resolveMany: async (locators) =>
        new Map(
          locators.map(({ mediaId: id }) => [
            id,
            "https://media.example.invalid/approved.webp",
          ]),
        ),
    };
    const assembled = await new AuthorCommunityService(
      {} as AuthorCommunityPort,
      {} as CatalogPublicationPort,
      undefined,
      adapter(),
      resolver,
    ).timeline();
    expect(assembled.complete).toBe(true);
    const timeline = timelineSchema.parse(assembled.timeline);
    const byId = new Map(timeline.entries.map((item) => [item.id, item]));
    expect(byId.get("linked-published")).toMatchObject({
      catalogId: published,
      media: {
        id: mediaId,
        kind: "image",
        src: "https://media.example.invalid/approved.webp",
        alt: "合成朝合成linked-published",
        width: 1200,
        height: 800,
      },
    });
    expect(byId.get("linked-text-only")).toMatchObject({
      catalogId: textOnly,
      media: null,
    });
    expect(byId.get("linked-unpublished")).toMatchObject({
      catalogId: null,
      media: null,
    });
    expect(byId.get("year-later")).toMatchObject({
      catalogId: null,
      media: null,
    });
  });

  it("withdrawing a record drops its link on the next read", async () => {
    await seedRead();
    await setup.query(
      "DELETE FROM public.catalog_discovery WHERE catalog_id=$1",
      [textOnly],
    );
    const { entries } = await adapter().timeline();
    expect(entries.find(({ id }) => id === "linked-text-only")).toMatchObject({
      catalogId: null,
    });
  });

  it("replaces all rows at once, and a failed import changes nothing", async () => {
    await seedRead();
    const before = await storedIds();
    await expect(
      code(
        importScript.applyImport(setup, [
          entry("replaced"),
          entry("broken", { startYear: 0, endYear: 1 }),
        ]),
      ),
    ).resolves.toBe("23514");
    expect(await storedIds()).toEqual(before);
    await importScript.applyImport(setup, [entry("replaced")]);
    expect(await storedIds()).toEqual(["replaced"]);
  });
});

// timeline-fast-load-v1: the timeline reads one image a linked record in one
// statement of its own. What it gives for a record is what the card read gives.
describe("one image a linked record", () => {
  const run = hex(4);
  const id = (name: string) => `one-image-${name}-${run}`;
  const image = (name: string, at: number) => ({
    mediaId: `media-${name}-${at}-${run}`,
    objectKey: `display/v1/media_${hex(16)}/${hex(32)}.webp`,
  });
  type Image = ReturnType<typeof image>;
  /** A published image of a record, at a position. */
  const listed = (
    name: string,
    { mediaId, objectKey }: Image,
    position: number,
    representative: boolean,
  ) =>
    setup.query(
      "INSERT INTO public.catalog_media(catalog_id,media_id,object_key,width,height,is_representative,position) VALUES($1,$2,$3,4096,2731,$4,$5)",
      [id(name), mediaId, objectKey, representative, position],
    );
  /** Its App asset (the key ends in its bytes' SHA-256) with card renditions. */
  const rendered = async (
    { mediaId, objectKey }: Image,
    state: "ready" | "pending" = "ready",
  ) => {
    const asset = (
      await setup.query<{ id: string }>(
        `INSERT INTO community.catalog_media_assets(id,media_id,source_object_key,source_sha256,state,master_sha256,master_width,master_height,placeholder_color)
         VALUES('catalog-asset-'||md5($1||':'||$2),$1,$2,$3,$4,
           CASE WHEN $4='ready' THEN $3 END,CASE WHEN $4='ready' THEN 4096 END,CASE WHEN $4='ready' THEN 2731 END,'#3a2f28')
         RETURNING id`,
        [mediaId, objectKey, objectKey.slice(-69, -5), state],
      )
    ).rows[0]!.id;
    for (const [role, width, height] of [
      ["thumb", 480, 320],
      ["cover", 1080, 720],
      ["display", 2048, 1365],
    ] as const) {
      const blob = `media-blob-${hex()}`;
      await setup.query(
        `INSERT INTO community.media_blobs(id,owner_id,purpose,storage_key,byte_size,sha256,content_type,state)
         VALUES($1,NULL,'catalog_derivative',$2,2048,$3,'image/webp','committed')`,
        [blob, `blobs/${hex(1)}/${hex(1)}/${hex()}`, hex(32)],
      );
      await setup.query(
        `INSERT INTO community.media_renditions(id,catalog_asset_id,edit_key,role,recipe_version,recipe_digest,blob_id,width,height,content_type,state)
         VALUES($1,$2,'base',$3,1,'0123456789abcdef',$4,$5,$6,'image/webp','ready')`,
        [`media-rendition-${hex()}`, asset, role, blob, width, height],
      );
    }
  };
  const published = [
    "several",
    "late",
    "two-marked",
    "none-marked",
    "no-image",
    "not-deliverable",
    "withdrawn",
  ];
  const several = Array.from({ length: 12 }, (_, at) => image("several", at));
  const late = Array.from({ length: 12 }, (_, at) => image("late", at));
  const marked = [1, 2, 3].map((at) => image("two-marked", at));

  beforeAll(async () => {
    for (const name of published)
      await setup.query(
        "INSERT INTO public.catalog_discovery(catalog_id,kind,title,aliases,first_published_at,filter_metadata) VALUES($1,'calligraphy',$2,ARRAY['合成别名','又名']::varchar[],'2026-01-02T03:04:05Z','{}'::jsonb)",
        [id(name), `合成${name}`],
      );
    for (const [at, one] of several.entries())
      await listed("several", one, at, at === 3);
    // Past the ten images a card's gallery reads.
    for (const [at, one] of late.entries())
      await listed("late", one, at, at === 11);
    // Stored out of order: the first by position is the one a card shows.
    await listed("two-marked", marked[2]!, 9, true);
    await listed("two-marked", marked[1]!, 4, true);
    await listed("two-marked", marked[0]!, 0, false);
    await listed("none-marked", image("none-marked", 0), 0, false);
    const pending = image("not-deliverable", 0);
    await listed("not-deliverable", pending, 0, true);
    await listed("unpublished", image("unpublished", 0), 0, true);
    // Its image was withdrawn from the record; the App still holds the asset.
    const withdrawn = image("withdrawn", 0);
    await listed("withdrawn", withdrawn, 0, true);
    for (const one of [several[3]!, late[11]!, ...marked, withdrawn])
      await rendered(one);
    await rendered(pending, "pending");
    await setup.query("DELETE FROM public.catalog_media WHERE media_id=$1", [
      withdrawn.mediaId,
    ]);
  }, SLOW);

  it.each([
    [
      "over its own Catalog connection",
      () =>
        new PostgresCommunityDiscoveryAdapter(app, { catalogPool: publicRead }),
    ],
    [
      "beside the community tables",
      () => new PostgresCommunityDiscoveryAdapter(app),
    ],
  ])(
    "is exactly what the card read gives, %s",
    async (_name, discovery) => {
      const names = [...published, "unpublished"];
      await seed(
        names.map((name, position) =>
          entry(name, { catalogId: id(name), position }),
        ),
      );
      const { entries, cards } = await discovery().timeline();
      expect(entries.map(({ catalogId }) => catalogId)).toEqual([
        ...published.map(id),
        null,
      ]);
      /** A card without what only a card shows. */
      const identity = ({
        target,
        title,
        aliases,
        kind,
        authorId,
        firstPublishedAt,
        media,
      }: DiscoveryCardRecord) => ({
        target,
        title,
        aliases,
        kind,
        authorId,
        firstPublishedAt,
        media,
      });
      const byId = new Map(cards.map((card) => [card.target.id, card]));
      expect(byId.size).toBe(published.length);
      for (const name of published)
        expect(byId.get(id(name)), name).toEqual(
          identity(
            await discovery().card({ type: "catalog", id: id(name) }, null),
          ),
        );
      await expect(
        discovery().card({ type: "catalog", id: id("unpublished") }, null),
      ).rejects.toBeInstanceOf(CommunityNotFoundError);
      expect(
        published.map((name) => byId.get(id(name))!.media?.id ?? null),
      ).toEqual([
        several[3]!.mediaId,
        late[11]!.mediaId,
        marked[1]!.mediaId,
        null,
        null,
        `media-not-deliverable-0-${run}`,
        null,
      ]);
    },
    SLOW,
  );

  it("carries the delivery facts of the shown image alone", async () => {
    await seed([
      entry("several", { catalogId: id("several") }),
      entry("pending", { catalogId: id("not-deliverable"), position: 1 }),
    ]);
    const { cards } = await new PostgresCommunityDiscoveryAdapter(
      app,
    ).timeline();
    const media = new Map(cards.map((card) => [card.target.id, card.media]));
    expect(media.get(id("several"))).toMatchObject({
      id: several[3]!.mediaId,
      renditions: [
        { width: 480, level: "card" },
        { width: 1080, level: "card" },
        { width: 2048, level: "display" },
      ],
      placeholderColor: "#3a2f28",
    });
    expect(media.get(id("not-deliverable"))).not.toHaveProperty("renditions");
  });
});

// The operator side: what the Backend's Owner and AI routes call.
const operator = () =>
  new PostgresTimelineOperatorAdapter(app, { catalogPool: publicRead });
const publicIds = async () =>
  (
    await new PostgresCommunityDiscoveryAdapter(app, {
      catalogPool: publicRead,
    }).timeline()
  ).entries.map(({ id }) => id);
/** The public list as the Backend assembles it: one visible row that fails the contract fails it. */
const assembled = () =>
  new AuthorCommunityService(
    {} as AuthorCommunityPort,
    {} as CatalogPublicationPort,
    undefined,
    new PostgresCommunityDiscoveryAdapter(app, { catalogPool: publicRead }),
    { resolveMany: async () => new Map() },
  ).timeline();
const publicTimeline = async () => (await assembled()).timeline;
/** A create command as the route parses it, from an import row without its position. */
const createOf = (row: ImportEntry, extra: Record<string, unknown> = {}) =>
  createTimelineEntryCommandSchema.parse({
    requestId: randomUUID(),
    ...row,
    position: undefined,
    ...extra,
  });
const updateOf = (fields: Record<string, unknown>) =>
  updateTimelineEntryCommandSchema.parse({
    requestId: randomUUID(),
    ...fields,
  });
const failure = async (attempt: Promise<unknown>) =>
  attempt.then(
    () => undefined,
    (error: unknown) => error,
  );
/** The named refusal of a write; anything else fails the expectation. */
const refusal = async (attempt: Promise<unknown>) => {
  const error = await failure(attempt);
  expect(error).toBeInstanceOf(CommunityNamedConflictError);
  return (error as CommunityNamedConflictError).refusal;
};
interface EventRow {
  readonly operator_label: string;
  readonly action: string;
  readonly content_id: string | null;
  readonly detail: { readonly command?: { readonly requestId: string } };
}
const timelineEvents = async () =>
  (
    await setup.query<EventRow>(
      "SELECT operator_label,action,content_id,detail FROM community.content_operator_events WHERE content_type='timeline_entry' ORDER BY occurred_at,id",
    )
  ).rows;
const receipts = async (label: string, requestId: string) =>
  (
    await setup.query(
      "SELECT 1 FROM community.content_operator_receipts WHERE operator_label=$1 AND request_id=$2",
      [label, requestId],
    )
  ).rowCount;
/** A Tang row of start year 618 at a position. */
const tang = (id: string, position: number) => entry(id, { position });
/** 150 code points for the database, 300 UTF-16 units for the contract. */
const breakTitle = (id: string) =>
  setup.query(
    "UPDATE community.timeline_entries SET title=$1 WHERE entry_id=$2",
    ["\u{20000}".repeat(150), id],
  );

describe("timeline operator writes", () => {
  const published = `catalog-${hex(8)}`;
  const unpublished = `catalog-${hex(8)}`;
  const song = entry("song", {
    startYear: 960,
    endYear: 960,
    chapter: "宋辽金夏",
  });
  const linked = entry("linked", {
    startYear: 700,
    endYear: 700,
    catalogId: published,
  });

  beforeAll(async () => {
    await setup.query(
      "INSERT INTO public.catalog_discovery(catalog_id,kind,title,aliases,first_published_at,filter_metadata) VALUES($1,'inscription','合成已发布',ARRAY[]::varchar[],NULL,'{}'::jsonb)",
      [published],
    );
  }, SLOW);

  it("reads every row with its version, actors, visibility and link state", async () => {
    await seed([
      tang("tang-a", 0),
      tang("tang-b", 1024),
      tang("tang-c", 2048),
      linked,
      entry("linked-off", {
        startYear: 701,
        endYear: 701,
        catalogId: unpublished,
      }),
      song,
    ]);
    const rows = await operator().operatorTimelineEntries();
    expect(rows.map(({ id }) => id)).toEqual([
      "tang-a",
      "tang-b",
      "tang-c",
      "linked",
      "linked-off",
      "song",
    ]);
    expect(rows[0]).toMatchObject({
      title: "合成tang-a",
      position: 0,
      version: 1,
      hidden: false,
      createdBy: "import",
      updatedBy: "import",
      linkState: "unlinked",
    });
    const states = rows.map(({ linkState }) => linkState);
    expect(states.slice(3, 5)).toEqual(["published", "not_published"]);
    // Without a Catalog connection the App role reads the same projection.
    expect(
      (
        await new PostgresTimelineOperatorAdapter(app).operatorTimelineEntries()
      ).map(({ linkState }) => linkState),
    ).toEqual(states);
  });

  it("creates a row at the end of its year with one event and one receipt, and replays it", async () => {
    await seed([tang("tang-a", 0), tang("tang-b", 1024), tang("tang-c", 2048)]);
    const before = (await timelineEvents()).length;
    const command = createOf(entry("tang-d"));
    const created = await operator().operatorCreateTimelineEntry(
      "ai-admin",
      command,
    );
    expect(created).toMatchObject({
      id: "tang-d",
      position: 3072,
      version: 1,
      hidden: false,
      createdBy: "ai-admin",
      updatedBy: "ai-admin",
      linkState: "unlinked",
    });
    const events = await timelineEvents();
    expect(events).toHaveLength(before + 1);
    expect(events.at(-1)).toMatchObject({
      operator_label: "ai-admin",
      action: "timeline.create",
      content_id: "tang-d",
      detail: { command: { requestId: command.requestId } },
    });
    expect(await receipts("ai-admin", command.requestId)).toBe(1);
    await expect(
      operator().operatorCreateTimelineEntry("ai-admin", command),
    ).resolves.toEqual({ ...created, replayed: true });
    expect(await timelineEvents()).toHaveLength(before + 1);
    expect(
      await failure(
        operator().operatorCreateTimelineEntry("ai-admin", {
          ...command,
          title: "合成改题",
        }),
      ),
    ).toBeInstanceOf(CommunityIdempotencyConflictError);
    // The Owner's answers carry no AI marks.
    const owners = createOf(
      entry("year-empty", {
        startYear: 1001,
        endYear: 1001,
        chapter: "宋辽金夏",
      }),
    );
    const first = await operator().operatorCreateTimelineEntry("owner", owners);
    expect(first).toMatchObject({ position: 0, createdBy: "owner" });
    await expect(
      operator().operatorCreateTimelineEntry("owner", owners),
    ).resolves.toEqual(first);
  });

  it("refuses an existing id and a second link by name, writing nothing", async () => {
    await seed([tang("tang-a", 0), linked, song]);
    const before = (await timelineEvents()).length;
    expect(
      await refusal(
        operator().operatorCreateTimelineEntry(
          "owner",
          createOf(entry("tang-a")),
        ),
      ),
    ).toBe("ENTRY_EXISTS");
    expect(
      await refusal(
        operator().operatorCreateTimelineEntry(
          "owner",
          createOf(entry("second-link", { catalogId: published })),
        ),
      ),
    ).toBe("CATALOG_ALREADY_LINKED");
    expect(
      await refusal(
        operator().operatorUpdateTimelineEntry(
          "ai-admin",
          "song",
          updateOf({ expectedVersion: 1, catalogId: published }),
        ),
      ),
    ).toBe("CATALOG_ALREADY_LINKED");
    expect(await timelineEvents()).toHaveLength(before);
    expect(await storedIds()).toEqual(["linked", "song", "tang-a"]);
  });

  it("refuses a new row that breaks a rule across its fields, writing nothing", async () => {
    await seed([tang("tang-a", 0)]);
    const before = (await timelineEvents()).length;
    for (const command of [
      createOf(entry("ends-early", { startYear: 700, endYear: 650 })),
      createOf(entry("half-group", { groupId: "group-a" })),
    ]) {
      expect(
        await refusal(
          operator().operatorCreateTimelineEntry("ai-admin", command),
        ),
      ).toBe("ENTRY_INVALID");
      expect(await receipts("ai-admin", command.requestId)).toBe(0);
    }
    expect(await timelineEvents()).toHaveLength(before);
    expect(await storedIds()).toEqual(["tang-a"]);
  });

  it("updates against the version it read, and moves a row to the end of a new year", async () => {
    await seed([
      tang("tang-a", 0),
      tang("tang-b", 1024),
      tang("tang-c", 2048),
      song,
    ]);
    const edited = await operator().operatorUpdateTimelineEntry(
      "owner",
      "song",
      updateOf({ expectedVersion: 1, title: "合成改题" }),
    );
    expect(edited).toMatchObject({
      title: "合成改题",
      fullTitle: "合成朝合成song",
      version: 2,
      createdBy: "import",
      updatedBy: "owner",
    });
    expect(Date.parse(edited.updatedAt)).toBeGreaterThan(
      Date.parse(edited.createdAt),
    );
    const stale = await failure(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "song",
        updateOf({ expectedVersion: 1, title: "合成再改" }),
      ),
    );
    expect(stale).toBeInstanceOf(CommunityConflictError);
    expect(stale).not.toBeInstanceOf(CommunityNamedConflictError);
    expect(
      await failure(
        operator().operatorUpdateTimelineEntry(
          "owner",
          "missing",
          updateOf({ expectedVersion: 1, title: "合成" }),
        ),
      ),
    ).toBeInstanceOf(CommunityNotFoundError);
    expect(
      await failure(
        operator().operatorUpdateTimelineEntry(
          "owner",
          "song",
          updateOf({ expectedVersion: 2 }),
        ),
      ),
    ).toBeInstanceOf(CommunityInputError);
    await expect(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "song",
        updateOf({
          expectedVersion: 2,
          startYear: 618,
          endYear: 618,
          chapter: "唐",
        }),
      ),
    ).resolves.toMatchObject({ startYear: 618, position: 3072, version: 3 });
  });

  it("places a row at the position it is given, in its year or a new one, and takes it off the axis", async () => {
    await seed([
      tang("tang-a", 0),
      tang("tang-b", 1024),
      tang("tang-c", 2048),
      song,
    ]);
    await expect(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "tang-c",
        updateOf({ expectedVersion: 1, position: 512 }),
      ),
    ).resolves.toMatchObject({ position: 512, version: 2 });
    await expect(
      operator().operatorUpdateTimelineEntry(
        "ai-admin",
        "song",
        updateOf({
          expectedVersion: 1,
          startYear: 618,
          endYear: 618,
          chapter: "唐",
          position: 1536,
        }),
      ),
    ).resolves.toMatchObject({ startYear: 618, position: 1536, version: 2 });
    await expect(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "tang-b",
        updateOf({ expectedVersion: 1, onAxis: false }),
      ),
    ).resolves.toMatchObject({ onAxis: false, position: 1024, version: 2 });
    expect(
      (await operator().operatorTimelineEntries()).map(({ id }) => id),
    ).toEqual(["tang-a", "tang-c", "tang-b", "song"]);
    expect(
      (
        await setup.query(
          "SELECT entry_id,position,on_axis FROM community.timeline_entries ORDER BY start_year,position,entry_id",
        )
      ).rows,
    ).toEqual([
      { entry_id: "tang-a", position: 0, on_axis: true },
      { entry_id: "tang-c", position: 512, on_axis: true },
      { entry_id: "tang-b", position: 1024, on_axis: false },
      { entry_id: "song", position: 1536, on_axis: true },
    ]);
  });

  it("checks the row as it would be stored, so half a change is refused", async () => {
    await seed([tang("tang-a", 0)]);
    expect(
      await refusal(
        operator().operatorUpdateTimelineEntry(
          "owner",
          "tang-a",
          updateOf({ expectedVersion: 1, startYear: 700 }),
        ),
      ),
    ).toBe("ENTRY_INVALID");
    expect(
      await refusal(
        operator().operatorUpdateTimelineEntry(
          "owner",
          "tang-a",
          updateOf({ expectedVersion: 1, groupId: "group-a" }),
        ),
      ),
    ).toBe("ENTRY_INVALID");
    await expect(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "tang-a",
        updateOf({
          expectedVersion: 1,
          groupId: "group-a",
          groupTitle: "合成组",
        }),
      ),
    ).resolves.toMatchObject({
      groupId: "group-a",
      groupTitle: "合成组",
      version: 2,
    });
  });

  it("hides and shows a row, and the public read leaves a hidden row out", async () => {
    await seed([tang("tang-a", 0), tang("tang-b", 1024)]);
    await expect(
      operator().operatorUpdateTimelineEntry(
        "ai-admin",
        "tang-b",
        updateOf({ expectedVersion: 1, hidden: true }),
      ),
    ).resolves.toMatchObject({ hidden: true, version: 2 });
    expect(await publicIds()).toEqual(["tang-a"]);
    expect(
      (await operator().operatorTimelineEntries()).find(
        ({ id }) => id === "tang-b",
      ),
    ).toMatchObject({ hidden: true, updatedBy: "ai-admin" });
    await expect(
      operator().operatorUpdateTimelineEntry(
        "ai-admin",
        "tang-b",
        updateOf({ expectedVersion: 2, hidden: false }),
      ),
    ).resolves.toMatchObject({ hidden: false, version: 3 });
    expect(await publicIds()).toEqual(["tang-a", "tang-b"]);
  });

  it("unlinks a record and links it to another row", async () => {
    await seed([linked, tang("tang-c", 2048)]);
    await expect(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "linked",
        updateOf({ expectedVersion: 1, catalogId: null }),
      ),
    ).resolves.toMatchObject({ catalogId: null, linkState: "unlinked" });
    await expect(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "tang-c",
        updateOf({ expectedVersion: 1, catalogId: published }),
      ),
    ).resolves.toMatchObject({ catalogId: published, linkState: "published" });
  });

  it("answers the same key and body sent to another row as a conflict, and leaves that row", async () => {
    await seed([tang("tang-a", 0), tang("tang-b", 1024)]);
    // The update body names no row: the route's id is what tells the two apart.
    const command = updateOf({ expectedVersion: 1, hidden: true });
    const hidden = await operator().operatorUpdateTimelineEntry(
      "ai-admin",
      "tang-a",
      command,
    );
    expect(hidden).toMatchObject({ id: "tang-a", hidden: true, version: 2 });
    expect(
      await failure(
        operator().operatorUpdateTimelineEntry("ai-admin", "tang-b", command),
      ),
    ).toBeInstanceOf(CommunityIdempotencyConflictError);
    expect(
      (await operator().operatorTimelineEntries()).find(
        ({ id }) => id === "tang-b",
      ),
    ).toMatchObject({ hidden: false, version: 1, updatedBy: "import" });
    await expect(
      operator().operatorUpdateTimelineEntry("ai-admin", "tang-a", command),
    ).resolves.toEqual({ ...hidden, replayed: true });
  });

  it("reorders one start year at once under one receipt and one event", async () => {
    await seed([
      tang("tang-a", 0),
      tang("tang-b", 1024),
      tang("tang-c", 2048),
      tang("tang-d", 3072),
      tang("tang-e", 4096),
      entry("linked-off", { startYear: 701, endYear: 701 }),
    ]);
    const year = (await operator().operatorTimelineEntries()).filter(
      ({ startYear }) => startYear === 618,
    );
    expect(year.map(({ id }) => id)).toEqual([
      "tang-a",
      "tang-b",
      "tang-c",
      "tang-d",
      "tang-e",
    ]);
    const reversed = [...year].reverse();
    const command = {
      requestId: randomUUID(),
      startYear: 618,
      entries: reversed.map(({ id, version }) => ({
        id,
        expectedVersion: version,
      })),
    };
    const before = (await timelineEvents()).length;
    await expect(
      operator().operatorReorderTimeline("ai-admin", command),
    ).resolves.toEqual({ startYear: 618, count: 5 });
    const after = (await operator().operatorTimelineEntries()).filter(
      ({ startYear }) => startYear === 618,
    );
    expect(after.map(({ id }) => id)).toEqual(reversed.map(({ id }) => id));
    expect(after.map(({ position }) => position)).toEqual([
      0, 1024, 2048, 3072, 4096,
    ]);
    expect(after.map(({ version }) => version)).toEqual(
      reversed.map(({ version }) => version + 1),
    );
    expect(after.every(({ updatedBy }) => updatedBy === "ai-admin")).toBe(true);
    const events = await timelineEvents();
    expect(events).toHaveLength(before + 1);
    expect(events.at(-1)).toMatchObject({
      action: "timeline.reorder",
      content_id: null,
    });
    await expect(
      operator().operatorReorderTimeline("ai-admin", command),
    ).resolves.toEqual({ startYear: 618, count: 5, replayed: true });
    const current = after.map(({ id, version }) => ({
      id,
      expectedVersion: version,
    }));
    for (const entries of [
      current.slice(1),
      [...current, { id: "linked-off", expectedVersion: 1 }],
    ])
      expect(
        await refusal(
          operator().operatorReorderTimeline("owner", {
            requestId: randomUUID(),
            startYear: 618,
            entries,
          }),
        ),
      ).toBe("SET_CHANGED");
    const stale = await failure(
      operator().operatorReorderTimeline("owner", {
        ...command,
        requestId: randomUUID(),
      }),
    );
    expect(stale).toBeInstanceOf(CommunityConflictError);
    expect(stale).not.toBeInstanceOf(CommunityNamedConflictError);
    expect(await timelineEvents()).toHaveLength(before + 1);
  });

  it("lists a year's hidden rows in its order, and refuses a list of that length naming another row", async () => {
    await seed([
      tang("tang-a", 0),
      tang("tang-b", 1024),
      tang("tang-c", 2048),
      song,
    ]);
    await operator().operatorUpdateTimelineEntry(
      "owner",
      "tang-b",
      updateOf({ expectedVersion: 1, hidden: true }),
    );
    const listed = (ids: readonly string[]) => ({
      requestId: randomUUID(),
      startYear: 618,
      entries: ids.map((id) => ({
        id,
        expectedVersion: id === "tang-b" ? 2 : 1,
      })),
    });
    // A hidden row belongs to its year's list, so it keeps a place for when it
    // is shown again: three rows, with another year's row in its place, or the
    // visible rows alone, are not the year.
    for (const ids of [
      ["tang-c", "song", "tang-a"],
      ["tang-c", "tang-a"],
    ])
      expect(
        await refusal(operator().operatorReorderTimeline("owner", listed(ids))),
      ).toBe("SET_CHANGED");
    await expect(
      operator().operatorReorderTimeline(
        "owner",
        listed(["tang-c", "tang-b", "tang-a"]),
      ),
    ).resolves.toEqual({ startYear: 618, count: 3 });
    expect(
      (
        await setup.query(
          "SELECT entry_id,position,version,hidden_at IS NOT NULL AS hidden FROM community.timeline_entries WHERE start_year=618 ORDER BY position",
        )
      ).rows,
    ).toEqual([
      { entry_id: "tang-c", position: 0, version: 2, hidden: false },
      { entry_id: "tang-b", position: 1024, version: 3, hidden: true },
      { entry_id: "tang-a", position: 2048, version: 2, hidden: false },
    ]);
    expect(await publicIds()).toEqual(["tang-c", "tang-a", "song"]);
  });

  it("fixes two stored rows that fail the contract one after the other, and other writes pass meanwhile", async () => {
    await seed([
      tang("tang-a", 0),
      tang("broken-a", 1024),
      tang("broken-b", 2048),
      song,
    ]);
    await breakTitle("broken-a");
    await breakTitle("broken-b");
    expect(
      (await operator().operatorTimelineEntries())
        .filter(({ title }) => title.length === 300)
        .map(({ id }) => id),
    ).toEqual(["broken-a", "broken-b"]);
    await expect(publicTimeline()).rejects.toThrow();
    // Writes elsewhere pass: an edit and a new row in another year.
    await expect(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "song",
        updateOf({ expectedVersion: 1, dateLabel: "合成纪年" }),
      ),
    ).resolves.toMatchObject({ dateLabel: "合成纪年", version: 2 });
    await expect(
      operator().operatorCreateTimelineEntry(
        "owner",
        createOf(
          entry("song-b", {
            startYear: 960,
            endYear: 960,
            chapter: "宋辽金夏",
          }),
        ),
      ),
    ).resolves.toMatchObject({ id: "song-b", position: 1024 });
    // A reorder writes every row it lists, and a listed row left visible must pass.
    expect(
      await refusal(
        operator().operatorReorderTimeline("owner", {
          requestId: randomUUID(),
          startYear: 618,
          entries: ["broken-b", "broken-a", "tang-a"].map((id) => ({
            id,
            expectedVersion: 1,
          })),
        }),
      ),
    ).toBe("ENTRY_INVALID");
    // Each broken row is fixed while the other is still broken.
    await expect(
      operator().operatorUpdateTimelineEntry(
        "ai-admin",
        "broken-a",
        updateOf({ expectedVersion: 1, title: "合成修正甲" }),
      ),
    ).resolves.toMatchObject({ title: "合成修正甲", version: 2 });
    await expect(publicTimeline()).rejects.toThrow();
    await expect(
      operator().operatorUpdateTimelineEntry(
        "ai-admin",
        "broken-b",
        updateOf({ expectedVersion: 1, title: "合成修正乙" }),
      ),
    ).resolves.toMatchObject({ title: "合成修正乙", version: 2 });
    expect((await publicTimeline()).entries.map(({ id }) => id)).toEqual([
      "tang-a",
      "broken-a",
      "broken-b",
      "song",
      "song-b",
    ]);
  });

  it("hides a visible row that fails the contract at once, refuses to show it, and lets other writes pass", async () => {
    await seed([
      tang("tang-a", 0),
      tang("tang-b", 1024),
      entry("broken", { startYear: 701, endYear: 701 }),
      entry("beside", { startYear: 701, endYear: 701, position: 1024 }),
    ]);
    await breakTitle("broken");
    await expect(publicTimeline()).rejects.toThrow();
    await expect(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "broken",
        updateOf({ expectedVersion: 1, hidden: true }),
      ),
    ).resolves.toMatchObject({ hidden: true, version: 2 });
    expect((await publicTimeline()).entries.map(({ id }) => id)).toEqual([
      "tang-a",
      "tang-b",
      "beside",
    ]);
    // Showing it, changing a field while it still fails, or moving it is refused.
    for (const fields of [{ hidden: false }, { dateLabel: "合成纪年" }])
      expect(
        await refusal(
          operator().operatorUpdateTimelineEntry(
            "owner",
            "broken",
            updateOf({ expectedVersion: 2, ...fields }),
          ),
        ),
      ).toBe("ENTRY_INVALID");
    expect(
      await refusal(
        operator().operatorReorderTimeline("owner", {
          requestId: randomUUID(),
          startYear: 701,
          entries: [
            { id: "beside", expectedVersion: 1 },
            { id: "broken", expectedVersion: 2 },
          ],
        }),
      ),
    ).toBe("ENTRY_INVALID");
    // While it stays stored, writes elsewhere pass: an edit, a new row, a reorder.
    await expect(
      operator().operatorUpdateTimelineEntry(
        "ai-admin",
        "tang-a",
        updateOf({ expectedVersion: 1, dateLabel: "合成纪年" }),
      ),
    ).resolves.toMatchObject({ version: 2 });
    await expect(
      operator().operatorCreateTimelineEntry(
        "ai-admin",
        createOf(entry("tang-c")),
      ),
    ).resolves.toMatchObject({ position: 2048 });
    await expect(
      operator().operatorReorderTimeline("ai-admin", {
        requestId: randomUUID(),
        startYear: 618,
        entries: [
          { id: "tang-c", expectedVersion: 1 },
          { id: "tang-b", expectedVersion: 1 },
          { id: "tang-a", expectedVersion: 2 },
        ],
      }),
    ).resolves.toEqual({ startYear: 618, count: 3 });
    // Fixed while hidden, then shown again.
    await expect(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "broken",
        updateOf({ expectedVersion: 2, title: "合成修正" }),
      ),
    ).resolves.toMatchObject({ hidden: true, version: 3 });
    await expect(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "broken",
        updateOf({ expectedVersion: 3, hidden: false }),
      ),
    ).resolves.toMatchObject({ hidden: false, version: 4 });
    expect((await publicTimeline()).entries.map(({ id }) => id)).toEqual([
      "tang-c",
      "tang-b",
      "tang-a",
      "broken",
      "beside",
    ]);
  });
});

// timeline-fast-load-v1: a stored write is told once, after its commit, so the
// finished public list can be built again.
describe("what tells that the rows changed", () => {
  it("is each committed create, update and reorder, never its replay", async () => {
    await seed([tang("tang-a", 0), tang("tang-b", 1024)]);
    // What another connection reads once it is told: the change is committed.
    let seen: Promise<string[]> | undefined;
    const changed = vi.fn(() => {
      seen = publicIds();
    });
    const create = createOf(entry("tang-c"));
    const update = updateOf({ expectedVersion: 1, hidden: true });
    const reorder = {
      requestId: randomUUID(),
      startYear: 618,
      entries: [
        { id: "tang-c", expectedVersion: 1 },
        { id: "tang-b", expectedVersion: 1 },
        { id: "tang-a", expectedVersion: 2 },
      ],
    };
    const writes = [
      () => operator().operatorCreateTimelineEntry("owner", create, changed),
      () =>
        operator().operatorUpdateTimelineEntry(
          "owner",
          "tang-a",
          update,
          changed,
        ),
      () => operator().operatorReorderTimeline("owner", reorder, changed),
    ];
    const read: (string[] | undefined)[] = [];
    for (const write of writes) {
      await write();
      read.push(await seen);
    }
    expect(read).toEqual([
      ["tang-a", "tang-b", "tang-c"],
      ["tang-b", "tang-c"],
      ["tang-c", "tang-b"],
    ]);
    for (const write of writes) await write();
    expect(changed).toHaveBeenCalledTimes(3);
  });

  it("is no refused write", async () => {
    await seed([tang("tang-a", 0)]);
    const changed = vi.fn();
    const refusals = [
      () =>
        operator().operatorCreateTimelineEntry(
          "ai-admin",
          createOf(entry("tang-a")),
          changed,
        ),
      () =>
        operator().operatorUpdateTimelineEntry(
          "owner",
          "tang-a",
          updateOf({ expectedVersion: 7, hidden: true }),
          changed,
        ),
      () =>
        operator().operatorReorderTimeline(
          "owner",
          {
            requestId: randomUUID(),
            startYear: 618,
            entries: [{ id: "tang-b", expectedVersion: 1 }],
          },
          changed,
        ),
    ];
    for (const attempt of refusals)
      expect(await failure(attempt())).toBeInstanceOf(CommunityConflictError);
    expect(changed).not.toHaveBeenCalled();
  });
});

describe("the kept list over these tables", () => {
  it(
    "follows an operator's edit at once, and a withdrawn record after its minute",
    async () => {
      const catalogId = `kept-${hex(4)}`;
      await setup.query(
        "INSERT INTO public.catalog_discovery(catalog_id,kind,title,aliases,first_published_at,filter_metadata) VALUES($1,'inscription','合成发布碑',ARRAY[]::varchar[],'2026-01-01','{}'::jsonb)",
        [catalogId],
      );
      await seed([
        entry("tang-a", { catalogId }),
        tang("tang-b", 1024),
        tang("tang-c", 2048),
      ]);
      let now = 0;
      const kept = new TimelineSnapshots(() => now).buildWith(assembled);
      /** What a reader gets now, without waiting for a build. */
      const listed = async () =>
        timelineSchema
          .parse(JSON.parse((await kept.read()).list.json.toString("utf8")))
          .entries.map((row) => [row.id, row.catalogId]);
      expect(await listed()).toEqual([
        ["tang-a", catalogId],
        ["tang-b", null],
        ["tang-c", null],
      ]);

      now += 1_000;
      await operator().operatorUpdateTimelineEntry(
        "owner",
        "tang-b",
        updateOf({ expectedVersion: 1, hidden: true }),
        () => kept.changed(),
      );
      await vi.waitFor(async () =>
        expect(await listed()).toEqual([
          ["tang-a", catalogId],
          ["tang-c", null],
        ]),
      );

      await setup.query(
        "DELETE FROM public.catalog_discovery WHERE catalog_id=$1",
        [catalogId],
      );
      now += 59_999;
      expect((await listed())[0]).toEqual(["tang-a", catalogId]);
      now += 1;
      // This reader still gets the last list; its read starts the next one.
      expect((await listed())[0]).toEqual(["tang-a", catalogId]);
      await vi.waitFor(async () =>
        expect((await listed())[0]).toEqual(["tang-a", null]),
      );
    },
    SLOW,
  );
});

// Amendment 2026-12-24-timeline-without-ceilings: neither the number of rows
// nor the size of the list refuses a write or shortens a read.
describe("a timeline of any size", () => {
  it(
    "takes rows, links and longer texts past the retired limits, and reads every row",
    async () => {
      const long = "长".repeat(200);
      // 5,000 linked rows with the longest titles: the old row maximum, and
      // several times the old limit of the response estimate.
      const rows = Array.from({ length: 5_000 }, (_, index) =>
        entry(`row-${index}`, {
          title: long,
          fullTitle: long,
          catalogId: `size-catalog-${index}`,
          position: index,
        }),
      );
      await seed(rows);
      await expect(
        operator().operatorCreateTimelineEntry(
          "ai-admin",
          createOf(
            entry("one-more", {
              title: long,
              fullTitle: long,
              catalogId: "size-catalog-one-more",
            }),
          ),
        ),
      ).resolves.toMatchObject({ id: "one-more", position: 4_999 + 1_024 });
      await expect(
        operator().operatorUpdateTimelineEntry(
          "owner",
          "row-0",
          updateOf({ expectedVersion: 1, dateLabel: long }),
        ),
      ).resolves.toMatchObject({ dateLabel: long, version: 2 });
      expect(await operator().operatorTimelineEntries()).toHaveLength(5_001);
      const { entries } = await publicTimeline();
      expect(entries).toHaveLength(5_001);
      expect(entries.at(-1)?.id).toBe("one-more");
    },
    SLOW,
  );
});

describe("timeline import guard", () => {
  it("keeps operator edits unless told to discard them, and records counts only", async () => {
    await seed([entry("seed-a"), entry("seed-b")]);
    await operator().operatorUpdateTimelineEntry(
      "owner",
      "seed-a",
      updateOf({ expectedVersion: 1, hidden: true }),
    );
    await operator().operatorCreateTimelineEntry(
      "ai-admin",
      createOf(entry("seed-c")),
    );
    await expect(
      importScript.applyImport(setup, [entry("fresh")]),
    ).rejects.toThrow(
      "The timeline holds 2 operator-edited and 1 hidden rows; --replace-operator-edits discards them",
    );
    expect(await storedIds()).toEqual(["seed-a", "seed-b", "seed-c"]);
    const counts = {
      entries: 1,
      replaced: 3,
      operatorEdited: 2,
      hidden: 1,
    };
    await expect(
      importScript.applyImport(setup, [entry("fresh")], {
        replaceOperatorEdits: true,
      }),
    ).resolves.toEqual(counts);
    expect(
      (
        await setup.query(
          "SELECT entry_id,version,hidden_at,created_by,updated_by FROM community.timeline_entries",
        )
      ).rows,
    ).toEqual([
      {
        entry_id: "fresh",
        version: 1,
        hidden_at: null,
        created_by: "import",
        updated_by: "import",
      },
    ]);
    expect((await timelineEvents()).at(-1)).toEqual({
      operator_label: "import",
      action: "timeline.import",
      content_id: null,
      detail: counts,
    });
  });

  it("brings a replaced row back one version on, so a version read before an import never matches after it", async () => {
    await seed([entry("kept"), entry("dropped")]);
    const read = (await operator().operatorTimelineEntries()).find(
      ({ id }) => id === "kept",
    );
    expect(read?.version).toBe(1);
    await importScript.applyImport(setup, [
      entry("kept", { title: "合成改订" }),
      entry("added"),
    ]);
    const stored = async () =>
      (
        await setup.query(
          "SELECT entry_id,version,title FROM community.timeline_entries ORDER BY entry_id",
        )
      ).rows;
    expect(await stored()).toEqual([
      { entry_id: "added", version: 1, title: "合成added" },
      { entry_id: "kept", version: 2, title: "合成改订" },
    ]);
    const stale = await failure(
      operator().operatorUpdateTimelineEntry(
        "ai-admin",
        "kept",
        updateOf({ expectedVersion: read?.version, title: "合成旧读" }),
      ),
    );
    expect(stale).toBeInstanceOf(CommunityConflictError);
    expect(stale).not.toBeInstanceOf(CommunityNamedConflictError);
    // After an operator edit, a replacing import is one version past the edit.
    await expect(
      operator().operatorUpdateTimelineEntry(
        "owner",
        "kept",
        updateOf({ expectedVersion: 2, dateLabel: "合成纪年" }),
      ),
    ).resolves.toMatchObject({ version: 3 });
    await importScript.applyImport(setup, [entry("kept")], {
      replaceOperatorEdits: true,
    });
    expect(
      await failure(
        operator().operatorUpdateTimelineEntry(
          "owner",
          "kept",
          updateOf({ expectedVersion: 3, title: "合成旧读" }),
        ),
      ),
    ).toBeInstanceOf(CommunityConflictError);
    expect(await stored()).toEqual([
      { entry_id: "kept", version: 4, title: "合成kept" },
    ]);
  });

  it("waits for an operator write in progress, and then counts what it wrote", async () => {
    await seed([entry("seed-a")]);
    /** Who waits in this database: for the shared lock, or for a row. */
    const waits = async () =>
      (
        await setup.query<{ shared_lock: number; row_lock: number }>(
          `SELECT count(*) FILTER (WHERE l.locktype='advisory')::integer AS shared_lock,
                  count(*) FILTER (WHERE l.locktype='transactionid')::integer AS row_lock
           FROM pg_locks l JOIN pg_stat_activity a USING (pid)
           WHERE a.datname=current_database() AND NOT l.granted`,
        )
      ).rows[0]!;
    const until = async (
      done: (now: { shared_lock: number; row_lock: number }) => boolean,
    ) => {
      const deadline = Date.now() + 4_000;
      while (!done(await waits()) && Date.now() < deadline)
        await new Promise((resolve) => setTimeout(resolve, 50));
      return waits();
    };
    const holder = await setup.connect();
    const pending: Promise<unknown>[] = [];
    try {
      await holder.query("BEGIN");
      await holder.query(
        "SELECT 1 FROM community.timeline_entries WHERE entry_id='seed-a' FOR UPDATE",
      );
      // The write takes the shared lock, then waits on the held row.
      const writing = operator().operatorUpdateTimelineEntry(
        "owner",
        "seed-a",
        updateOf({ expectedVersion: 1, dateLabel: "合成纪年" }),
      );
      pending.push(writing.catch(() => undefined));
      expect(await until(({ row_lock }) => row_lock === 1)).toEqual({
        shared_lock: 0,
        row_lock: 1,
      });
      const importing = importScript
        .applyImport(setup, [entry("after-lock")])
        .then(
          () => "committed",
          (error: Error) => error.message,
        );
      pending.push(importing);
      expect(await until(({ shared_lock }) => shared_lock === 1)).toEqual({
        shared_lock: 1,
        row_lock: 1,
      });
      expect(await storedIds()).toEqual(["seed-a"]);
      await holder.query("COMMIT");
      await expect(writing).resolves.toMatchObject({
        dateLabel: "合成纪年",
        version: 2,
      });
      // The import ran once the write committed, so it saw the edit and kept it.
      expect(await importing).toBe(
        "The timeline holds 1 operator-edited and 0 hidden rows; --replace-operator-edits discards them",
      );
      expect(await storedIds()).toEqual(["seed-a"]);
      expect(
        (
          await setup.query(
            "SELECT updated_by FROM community.timeline_entries WHERE entry_id='seed-a'",
          )
        ).rows,
      ).toEqual([{ updated_by: "owner" }]);
    } finally {
      await holder.query("ROLLBACK").catch(() => undefined);
      holder.release();
      await Promise.allSettled(pending);
    }
  });
});
