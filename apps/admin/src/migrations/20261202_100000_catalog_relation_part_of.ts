import {
  sql,
  type MigrateDownArgs,
  type MigrateUpArgs,
} from "@payloadcms/db-postgres";

// catalog-intake-upload-v1 (#454, amendment 2026-12-02 section 2 item 1). The
// directed relation type `part-of`, alone in its migration: PostgreSQL cannot use a
// new enum value in the transaction that adds it, and the next migration's index
// names it. IF NOT EXISTS: down leaves the value in place, so up must run again
// after a rollback. Plain SQL with nothing interpolated, so the release tool can
// take it out of this file as it stands.
export async function up({ db }: MigrateUpArgs): Promise<void> {
  await db.execute(sql`
  ALTER TYPE "public"."enum_catalog_relations_type" ADD VALUE IF NOT EXISTS 'part-of';`);
}

export async function down({ db }: MigrateDownArgs): Promise<void> {
  // PostgreSQL cannot drop one enum value, and rebuilding the type would mean
  // rewriting every relation row. The unused value stays; rollback only refuses
  // while a relation still uses it.
  await db.execute(sql`
  DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM "catalog_relations" WHERE "type"::text = 'part-of') THEN
      RAISE EXCEPTION 'CATALOG_RELATION_PART_OF_IN_USE';
    END IF;
  END $$;`);
}
