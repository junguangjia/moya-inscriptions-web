import {
  sql,
  type MigrateDownArgs,
  type MigrateUpArgs,
} from "@payloadcms/db-postgres";

// catalog-intake-upload-v1 (#454, amendment 2026-12-02 section 2 item 1). A record
// is a part of at most one whole. The relations hook refuses a second whole (and a
// loop of wholes) under one lock; this index is the second net. Plain SQL with
// nothing interpolated, so the release tool can take it out of this file as it
// stands.
export async function up({ db }: MigrateUpArgs): Promise<void> {
  await db.execute(sql`
  -- release: contraction-ok UNIQUE_INDEX:catalog_relations
  -- (approved with the 2026-12-02 amendment, section 2 item 1: the previous
  -- release cannot write the type 'part-of', which the migration before this one
  -- adds, so every row it writes is outside this partial index.)
  CREATE UNIQUE INDEX IF NOT EXISTS "catalog_relations_one_whole_idx" ON "catalog_relations" USING btree ("source_id") WHERE "type" = 'part-of';`);
}

export async function down({ db }: MigrateDownArgs): Promise<void> {
  await db.execute(sql`
  DROP INDEX IF EXISTS "catalog_relations_one_whole_idx";`);
}
