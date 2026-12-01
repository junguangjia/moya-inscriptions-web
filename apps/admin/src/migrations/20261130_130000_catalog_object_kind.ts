import {
  sql,
  type MigrateDownArgs,
  type MigrateUpArgs,
} from "@payloadcms/db-postgres";

// catalog-relations-storage-v1 (#438). The private `object` kind, alone in its
// migration: PostgreSQL cannot use a new enum value in the transaction that
// adds it, and Payload runs each migration in its own transaction. The next
// migration adds the CHECK that keeps such a record from ever being published.
// IF NOT EXISTS: down leaves the value in place, so up must run again after a
// rollback.
export async function up({ db }: MigrateUpArgs): Promise<void> {
  await db.execute(sql`
   ALTER TYPE "public"."enum_catalogs_kind" ADD VALUE IF NOT EXISTS 'object';
  ALTER TYPE "public"."enum__catalogs_v_version_kind" ADD VALUE IF NOT EXISTS 'object';`);
}

export async function down({ db }: MigrateDownArgs): Promise<void> {
  // PostgreSQL cannot drop one enum value, and rebuilding the type would mean
  // dropping every published view that reads the kind. The unused value stays;
  // rollback only refuses while a record or version still uses it.
  await db.execute(sql`
   DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM "catalogs" WHERE "kind"::text = 'object')
      OR EXISTS (SELECT 1 FROM "_catalogs_v" WHERE "version_kind"::text = 'object') THEN
      RAISE EXCEPTION 'CATALOG_OBJECT_KIND_IN_USE';
    END IF;
  END $$;`);
}
