import {
  sql,
  type MigrateDownArgs,
  type MigrateUpArgs,
} from "@payloadcms/db-postgres";

import {
  derivedCatalogDiscoverySql,
  handEnteredCatalogDiscoverySql,
} from "../published/discovery";
import {
  contributorAttributionViewSql,
  contributorViewWithoutAttributionSql,
} from "../published/views";

// catalog-relations-storage-v1 (#438, amendment 2026-11-30). Payload-generated
// columns and tables for: contributor 传 (attribution), image 拍摄范围 (scope)
// and 物件部位 (parts, Payload's hasMany text tables), private 依据 (evidence)
// and the catalog-relations collection. Then, by hand:
// - relation rules as constraints: no self relation, one row per triple, and
//   symmetric types stored once with the smaller record id first;
// - a CHECK that a private `object` record is never the published row;
// - catalog_contributors gains `attribution`; catalog_discovery derives filter
//   metadata from structured fields where it was not entered by hand.
// No existing row is rewritten.
export async function up({ db }: MigrateUpArgs): Promise<void> {
  // The CHECKs and view replaces take ACCESS EXCLUSIVE locks on live tables.
  await db.execute(sql`SET LOCAL lock_timeout = '5s'`);
  await db.execute(sql`
   CREATE TYPE "public"."enum_catalogs_contributors_attribution" AS ENUM('traditional');
  CREATE TYPE "public"."enum_catalogs_media_scope" AS ENUM('environment', 'whole', 'detail', 'label', 'other');
  CREATE TYPE "public"."enum__catalogs_v_version_contributors_attribution" AS ENUM('traditional');
  CREATE TYPE "public"."enum__catalogs_v_version_media_scope" AS ENUM('environment', 'whole', 'detail', 'label', 'other');
  CREATE TYPE "public"."enum_catalog_relations_type" AS ENUM('same-text-different-carrier', 'rubbing-of', 'copy-of', 'part-of-same-work', 'same-site', 'related');
  CREATE TABLE "catalogs_evidence" (
  	"_order" integer NOT NULL,
  	"_parent_id" integer NOT NULL,
  	"id" varchar PRIMARY KEY NOT NULL,
  	"text" varchar
  );
  
  CREATE TABLE "catalogs_texts" (
  	"id" serial PRIMARY KEY NOT NULL,
  	"order" integer NOT NULL,
  	"parent_id" integer NOT NULL,
  	"path" varchar NOT NULL,
  	"text" varchar
  );
  
  CREATE TABLE "_catalogs_v_version_evidence" (
  	"_order" integer NOT NULL,
  	"_parent_id" integer NOT NULL,
  	"id" serial PRIMARY KEY NOT NULL,
  	"text" varchar,
  	"_uuid" varchar
  );
  
  CREATE TABLE "_catalogs_v_texts" (
  	"id" serial PRIMARY KEY NOT NULL,
  	"order" integer NOT NULL,
  	"parent_id" integer NOT NULL,
  	"path" varchar NOT NULL,
  	"text" varchar
  );
  
  CREATE TABLE "catalog_relations" (
  	"id" serial PRIMARY KEY NOT NULL,
  	"source_id" integer NOT NULL,
  	"type" "enum_catalog_relations_type" NOT NULL,
  	"target_id" integer NOT NULL,
  	"note" varchar,
  	"updated_at" timestamp(3) with time zone DEFAULT now() NOT NULL,
  	"created_at" timestamp(3) with time zone DEFAULT now() NOT NULL
  );
  
  ALTER TABLE "catalogs_contributors" ADD COLUMN "attribution" "enum_catalogs_contributors_attribution";
  ALTER TABLE "catalogs_media" ADD COLUMN "scope" "enum_catalogs_media_scope";
  ALTER TABLE "_catalogs_v_version_contributors" ADD COLUMN "attribution" "enum__catalogs_v_version_contributors_attribution";
  ALTER TABLE "_catalogs_v_version_media" ADD COLUMN "scope" "enum__catalogs_v_version_media_scope";
  ALTER TABLE "payload_locked_documents_rels" ADD COLUMN "catalog_relations_id" integer;
  ALTER TABLE "catalogs_evidence" ADD CONSTRAINT "catalogs_evidence_parent_id_fk" FOREIGN KEY ("_parent_id") REFERENCES "public"."catalogs"("id") ON DELETE cascade ON UPDATE no action;
  ALTER TABLE "catalogs_texts" ADD CONSTRAINT "catalogs_texts_parent_fk" FOREIGN KEY ("parent_id") REFERENCES "public"."catalogs"("id") ON DELETE cascade ON UPDATE no action;
  ALTER TABLE "_catalogs_v_version_evidence" ADD CONSTRAINT "_catalogs_v_version_evidence_parent_id_fk" FOREIGN KEY ("_parent_id") REFERENCES "public"."_catalogs_v"("id") ON DELETE cascade ON UPDATE no action;
  ALTER TABLE "_catalogs_v_texts" ADD CONSTRAINT "_catalogs_v_texts_parent_fk" FOREIGN KEY ("parent_id") REFERENCES "public"."_catalogs_v"("id") ON DELETE cascade ON UPDATE no action;
  ALTER TABLE "catalog_relations" ADD CONSTRAINT "catalog_relations_source_id_catalogs_id_fk" FOREIGN KEY ("source_id") REFERENCES "public"."catalogs"("id") ON DELETE set null ON UPDATE no action;
  ALTER TABLE "catalog_relations" ADD CONSTRAINT "catalog_relations_target_id_catalogs_id_fk" FOREIGN KEY ("target_id") REFERENCES "public"."catalogs"("id") ON DELETE set null ON UPDATE no action;
  CREATE INDEX "catalogs_evidence_order_idx" ON "catalogs_evidence" USING btree ("_order");
  CREATE INDEX "catalogs_evidence_parent_id_idx" ON "catalogs_evidence" USING btree ("_parent_id");
  CREATE INDEX "catalogs_texts_order_parent" ON "catalogs_texts" USING btree ("order","parent_id");
  CREATE INDEX "_catalogs_v_version_evidence_order_idx" ON "_catalogs_v_version_evidence" USING btree ("_order");
  CREATE INDEX "_catalogs_v_version_evidence_parent_id_idx" ON "_catalogs_v_version_evidence" USING btree ("_parent_id");
  CREATE INDEX "_catalogs_v_texts_order_parent" ON "_catalogs_v_texts" USING btree ("order","parent_id");
  CREATE INDEX "catalog_relations_source_idx" ON "catalog_relations" USING btree ("source_id");
  CREATE INDEX "catalog_relations_type_idx" ON "catalog_relations" USING btree ("type");
  CREATE INDEX "catalog_relations_target_idx" ON "catalog_relations" USING btree ("target_id");
  CREATE INDEX "catalog_relations_updated_at_idx" ON "catalog_relations" USING btree ("updated_at");
  CREATE INDEX "catalog_relations_created_at_idx" ON "catalog_relations" USING btree ("created_at");
  ALTER TABLE "payload_locked_documents_rels" ADD CONSTRAINT "payload_locked_documents_rels_catalog_relations_fk" FOREIGN KEY ("catalog_relations_id") REFERENCES "public"."catalog_relations"("id") ON DELETE cascade ON UPDATE no action;
  CREATE INDEX "payload_locked_documents_rels_catalog_relations_id_idx" ON "payload_locked_documents_rels" USING btree ("catalog_relations_id");`);
  await db.execute(sql`
   ALTER TABLE "catalog_relations" ADD CONSTRAINT "catalog_relations_not_self" CHECK ("source_id" <> "target_id");
  ALTER TABLE "catalog_relations" ADD CONSTRAINT "catalog_relations_symmetric_order" CHECK (
    "type"::text NOT IN ('same-text-different-carrier', 'part-of-same-work', 'same-site', 'related')
    OR "source_id" < "target_id");
  CREATE UNIQUE INDEX "catalog_relations_triple_idx" ON "catalog_relations" USING btree ("source_id", "type", "target_id");
  CREATE INDEX "catalog_relations_target_type_idx" ON "catalog_relations" USING btree ("target_id", "type");
  ALTER TABLE "catalogs" ADD CONSTRAINT "catalogs_private_object_never_published"
    CHECK (NOT ("kind"::text = 'object' AND "_status"::text = 'published'));
  ALTER TABLE "_catalogs_v" ADD CONSTRAINT "_catalogs_v_private_object_never_published"
    CHECK (NOT ("version_kind"::text = 'object' AND "version__status"::text = 'published'));`);
  await db.execute(sql.raw(contributorAttributionViewSql));
  await db.execute(sql.raw(derivedCatalogDiscoverySql));
}

export async function down({ db }: MigrateDownArgs): Promise<void> {
  await db.execute(sql`SET LOCAL lock_timeout = '5s'`);
  // The same refusal as 20261130_130000's down, made first: this down commits
  // before that one runs, so a refused rollback must not have dropped anything.
  await db.execute(sql`
   DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM "catalogs" WHERE "kind"::text = 'object')
      OR EXISTS (SELECT 1 FROM "_catalogs_v" WHERE "version_kind"::text = 'object') THEN
      RAISE EXCEPTION 'CATALOG_OBJECT_KIND_IN_USE';
    END IF;
  END $$;`);
  await db.execute(sql.raw(handEnteredCatalogDiscoverySql));
  await db.execute(sql.raw(contributorViewWithoutAttributionSql));
  await db.execute(sql`
   ALTER TABLE "_catalogs_v" DROP CONSTRAINT "_catalogs_v_private_object_never_published";
  ALTER TABLE "catalogs" DROP CONSTRAINT "catalogs_private_object_never_published";
   ALTER TABLE "catalogs_evidence" DISABLE ROW LEVEL SECURITY;
  ALTER TABLE "catalogs_texts" DISABLE ROW LEVEL SECURITY;
  ALTER TABLE "_catalogs_v_version_evidence" DISABLE ROW LEVEL SECURITY;
  ALTER TABLE "_catalogs_v_texts" DISABLE ROW LEVEL SECURITY;
  ALTER TABLE "catalog_relations" DISABLE ROW LEVEL SECURITY;
  DROP TABLE "catalogs_evidence" CASCADE;
  DROP TABLE "catalogs_texts" CASCADE;
  DROP TABLE "_catalogs_v_version_evidence" CASCADE;
  DROP TABLE "_catalogs_v_texts" CASCADE;
  DROP TABLE "catalog_relations" CASCADE;
  -- DROP TABLE ... CASCADE above already removed this foreign key.
  ALTER TABLE "payload_locked_documents_rels" DROP CONSTRAINT IF EXISTS "payload_locked_documents_rels_catalog_relations_fk";
  
  DROP INDEX "payload_locked_documents_rels_catalog_relations_id_idx";
  ALTER TABLE "catalogs_contributors" DROP COLUMN "attribution";
  ALTER TABLE "catalogs_media" DROP COLUMN "scope";
  ALTER TABLE "_catalogs_v_version_contributors" DROP COLUMN "attribution";
  ALTER TABLE "_catalogs_v_version_media" DROP COLUMN "scope";
  ALTER TABLE "payload_locked_documents_rels" DROP COLUMN "catalog_relations_id";
  DROP TYPE "public"."enum_catalogs_contributors_attribution";
  DROP TYPE "public"."enum_catalogs_media_scope";
  DROP TYPE "public"."enum__catalogs_v_version_contributors_attribution";
  DROP TYPE "public"."enum__catalogs_v_version_media_scope";
  DROP TYPE "public"."enum_catalog_relations_type";`);
}
