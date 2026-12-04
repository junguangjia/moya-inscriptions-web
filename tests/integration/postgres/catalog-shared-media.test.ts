import { createHash, randomBytes } from "node:crypto";
import path from "node:path";
import { fileURLToPath } from "node:url";

import { currentRecipe } from "@moya/backend-production/internal/publishing-processing";
import {
  catalogPublicMembershipBucketsSql,
  listPublishedCatalogSources,
  publishedCatalogPairs,
} from "@moya/backend-production/internal/publishing-catalog";
import {
  createPostgresPool,
  parsePostgresConfig,
} from "@moya/catalog-postgres";
import {
  PostgresWorkPublishingAdapter,
  runCommunityMigrations,
} from "@moya/community-postgres";
import { afterAll, beforeAll, describe, expect, it } from "vitest";

import {
  assertSyntheticTestDatabaseUrl,
  requireSyntheticTestDatabaseUrl,
} from "./synthetic-test-database.js";

import type { CatalogRenditionIdentity } from "@moya/api";

/*
 * Shared images (amendment 2026-12-02, section 2 item 2) in the Backend's
 * Catalog asset sync: an image several published records list is one published
 * pair, so one asset. Withdrawing one record keeps the asset referenced while
 * another published record lists it; only when none does is it unreferenced,
 * and a new publication references the same asset again. The published list is
 * read by the Backend's own reader from a stand-in of the CMS `catalog_media`
 * view (one row per published record and image, as the view yields). The case
 * runs on a database this file creates, so the store-wide sync meets no other
 * suite's rows. Content is synthetic.
 */

type Pool = ReturnType<typeof createPostgresPool>;

const testDatabaseUrl = requireSyntheticTestDatabaseUrl();
const endpoint = new URL(testDatabaseUrl);
if (
  !["127.0.0.1", "localhost", "[::1]"].includes(endpoint.hostname) ||
  endpoint.search !== "" ||
  endpoint.hash !== ""
)
  throw new Error(
    "Shared Catalog media tests require a loopback TEST_DATABASE_URL without query overrides or fragments",
  );
const repositoryRoot = fileURLToPath(new URL("../../../", import.meta.url));
const disposableTarget = (await import(
  new URL("../../../scripts/disposable-test-target.mjs", import.meta.url).href
)) as {
  disposableTestTargetProbeSql: string;
  assertDisposableTestTarget: (rows: unknown, database: string) => string;
};

const SLOW = 60_000;
const t0 = new Date("2126-12-02T08:00:00.000Z");
const later = (minutes: number) => new Date(t0.getTime() + minutes * 60_000);
const hex = () => randomBytes(16).toString("hex");
const sha256 = (value: string) =>
  createHash("sha256").update(value).digest("hex");
const md5 = (value: string) => createHash("md5").update(value).digest("hex");

// Only this test-owned database is ever created or dropped.
const dedicatedDatabaseName = /^csm_[0-9a-f]{12}_synthetic_test$/;
const administration = createPostgresPool(
  parsePostgresConfig({ DATABASE_URL: testDatabaseUrl }),
);
let created: string | undefined;
let pool: Pool;
let adapter: PostgresWorkPublishingAdapter;

beforeAll(async () => {
  const probe = await administration.query(
    disposableTarget.disposableTestTargetProbeSql,
  );
  disposableTarget.assertDisposableTestTarget(
    probe.rows,
    assertSyntheticTestDatabaseUrl(testDatabaseUrl),
  );
  const name = `csm_${randomBytes(6).toString("hex")}_synthetic_test`;
  if (!dedicatedDatabaseName.test(name)) throw new Error("Unexpected name");
  const url = new URL(testDatabaseUrl);
  url.pathname = `/${name}`;
  assertSyntheticTestDatabaseUrl(url.toString());
  await administration.query(`CREATE DATABASE ${name}`);
  created = name;
  pool = createPostgresPool(
    parsePostgresConfig({ DATABASE_URL: url.toString() }),
  );
  await runCommunityMigrations(
    pool,
    path.join(repositoryRoot, "database", "community-migrations"),
  );
  // The CMS view's columns the Backend reads; rows stand for published records.
  await pool.query(
    "CREATE TABLE public.catalog_media(media_id text, catalog_id text, position integer, is_representative boolean, kind text, alt_text text, width integer, height integer, object_key text)",
  );
  adapter = new PostgresWorkPublishingAdapter(pool);
}, SLOW);

afterAll(async () => {
  await pool?.end();
  if (created !== undefined && dedicatedDatabaseName.test(created))
    await administration.query(
      `DROP DATABASE IF EXISTS ${created} WITH (FORCE)`,
    );
  await administration.end();
});

const image = (home: string) => {
  const mediaId = `media-${hex()}`;
  const sha = sha256(mediaId);
  return {
    mediaId,
    // The key stays the home's however many records list the image.
    objectKey: `editorial/${sha256(home)}/${sha256(mediaId)}-${sha}.jpg`,
    width: 3000,
    height: 2000,
  };
};
type Image = ReturnType<typeof image>;
const assetIdOf = ({ mediaId, objectKey }: Image) =>
  `catalog-asset-${md5(`${mediaId}:${objectKey}`)}`;

/** Publishes `record` with these images: one view row per image, as the CMS view. */
const publishRecord = async (record: string, images: readonly Image[]) => {
  for (const [position, item] of images.entries())
    await pool.query(
      "INSERT INTO public.catalog_media(media_id, catalog_id, position, is_representative, kind, alt_text, width, height, object_key) VALUES ($1, $2, $3, $4, 'image', $5, $6, $7, $8)",
      [
        item.mediaId,
        record,
        position,
        position === 0,
        `${record} caption`,
        item.width,
        item.height,
        item.objectKey,
      ],
    );
};
/** Withdraws `record`: its view rows go, nothing else changes. */
const withdrawRecord = (record: string) =>
  pool.query("DELETE FROM public.catalog_media WHERE catalog_id = $1", [
    record,
  ]);

const renditions: CatalogRenditionIdentity[] = (
  ["thumb", "cover", "display"] as const
).map((role) => {
  const current = currentRecipe(role);
  return { role, version: current.version, digest: current.digest };
});
const sync = async (now: Date) => {
  const sources = await listPublishedCatalogSources(pool);
  if (sources === null) throw new Error("Unexpected snapshot ceiling");
  return adapter.syncCatalogAssets(sources, now, { limit: 10, renditions });
};
const assets = async (items: readonly Image[]) =>
  (
    await pool.query<{
      id: string;
      media_id: string;
      unreferenced_since: Date | null;
    }>(
      "SELECT id, media_id, unreferenced_since FROM community.catalog_media_assets WHERE media_id = ANY($1::text[]) ORDER BY media_id",
      [items.map(({ mediaId }) => mediaId)],
    )
  ).rows;

describe("an image several published Catalog records list", () => {
  it(
    "syncs as one asset, stays referenced while any published record lists it, and only then becomes unreferenced",
    async () => {
      const homeRecord = `catalog-home-${hex()}`;
      const otherRecord = `catalog-other-${hex()}`;
      const shared = image(homeRecord);
      const onlyHome = image(homeRecord);
      await publishRecord(homeRecord, [shared, onlyHome]);
      // A private record listing it too adds no row: only published records
      // reach the view (tests/cms/catalog-shared-media.test.ts proves that side).
      await publishRecord(otherRecord, [shared]);

      const listed = await listPublishedCatalogSources(pool);
      expect(
        listed?.filter(({ mediaId }) => mediaId === shared.mediaId),
      ).toHaveLength(2);
      // The membership observation counts the pair once.
      expect(
        (
          await pool.query<{ count: number }>(catalogPublicMembershipBucketsSql)
        ).rows.reduce((total, row) => total + Number(row.count), 0),
      ).toBe(2);
      expect(
        await publishedCatalogPairs(pool, [
          { mediaId: shared.mediaId, objectKey: shared.objectKey },
        ]),
      ).toEqual(new Set([JSON.stringify([shared.mediaId, shared.objectKey])]));

      expect(await sync(t0)).toEqual({
        referenced: 2,
        skipped: 0,
        created: 2,
        unreferenced: 0,
        enqueued: 2,
      });
      expect(await assets([shared, onlyHome])).toEqual(
        [
          { id: assetIdOf(shared), media_id: shared.mediaId },
          { id: assetIdOf(onlyHome), media_id: onlyHome.mediaId },
        ]
          .map((row) => ({ ...row, unreferenced_since: null }))
          .sort((a, b) => (a.media_id < b.media_id ? -1 : 1)),
      );
      const jobs = async () =>
        (
          await pool.query<{ subject_id: string }>(
            "SELECT subject_id FROM community.publishing_jobs WHERE kind='catalog_render' AND subject_id = $1",
            [assetIdOf(shared)],
          )
        ).rows;
      expect(await jobs()).toHaveLength(1);

      // Withdrawing the home record: the image it alone listed is
      // unreferenced, the shared one stays referenced through the other record.
      await withdrawRecord(homeRecord);
      expect(await sync(later(5))).toMatchObject({
        referenced: 1,
        created: 0,
        unreferenced: 1,
      });
      const afterHome = new Map(
        (await assets([shared, onlyHome])).map((row) => [row.media_id, row]),
      );
      expect(afterHome.get(shared.mediaId)?.unreferenced_since).toBeNull();
      expect(afterHome.get(onlyHome.mediaId)?.unreferenced_since).toEqual(
        later(5),
      );

      // With no published record listing it, the shared image is unreferenced.
      await withdrawRecord(otherRecord);
      expect(await sync(later(10))).toMatchObject({
        referenced: 0,
        created: 0,
        unreferenced: 1,
      });
      expect(
        (await assets([shared])).map((row) => row.unreferenced_since),
      ).toEqual([later(10)]);

      // Publishing any record that lists it references the same asset again.
      await publishRecord(otherRecord, [shared]);
      expect(await sync(later(15))).toMatchObject({
        referenced: 1,
        created: 0,
      });
      expect(await assets([shared])).toEqual([
        {
          id: assetIdOf(shared),
          media_id: shared.mediaId,
          unreferenced_since: null,
        },
      ]);
      expect(await jobs()).toHaveLength(1);
    },
    SLOW,
  );
});
