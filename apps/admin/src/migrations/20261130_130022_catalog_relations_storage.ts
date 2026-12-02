import {
  sql,
  type MigrateDownArgs,
  type MigrateUpArgs,
} from "@payloadcms/db-postgres";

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
//
// up() is one plain SQL template, as the release tool requires of a CMS
// migration it runs itself (scripts/release, R1-B): no raw SQL, no
// interpolation, no backslash, no SET. The release tool runs it under its own lock timeout. The
// two views are the text of contributorAttributionViewSql and
// derivedCatalogDiscoverySql, which the CMS view tests install; a unit test
// keeps the copies equal.
export async function up({ db }: MigrateUpArgs): Promise<void> {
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
  CREATE INDEX "payload_locked_documents_rels_catalog_relations_id_idx" ON "payload_locked_documents_rels" USING btree ("catalog_relations_id");
   ALTER TABLE "catalog_relations" ADD CONSTRAINT "catalog_relations_not_self" CHECK ("source_id" <> "target_id");
  ALTER TABLE "catalog_relations" ADD CONSTRAINT "catalog_relations_symmetric_order" CHECK (
    "type"::text NOT IN ('same-text-different-carrier', 'part-of-same-work', 'same-site', 'related')
    OR "source_id" < "target_id");
  CREATE UNIQUE INDEX "catalog_relations_triple_idx" ON "catalog_relations" USING btree ("source_id", "type", "target_id");
  CREATE INDEX "catalog_relations_target_type_idx" ON "catalog_relations" USING btree ("target_id", "type");
  -- release: contraction-ok ADD_CONSTRAINT:catalogs ADD_CONSTRAINT:_catalogs_v
  -- (catalogs_private_object_never_published and its version twin; approved with
  -- the 2026-11-30 amendment, section 2: the previous release cannot write the
  -- kind 'object', which the migration before this one adds, so every row it
  -- writes passes them.)
  ALTER TABLE "catalogs" ADD CONSTRAINT "catalogs_private_object_never_published"
    CHECK (NOT ("kind"::text = 'object' AND "_status"::text = 'published'));
  ALTER TABLE "_catalogs_v" ADD CONSTRAINT "_catalogs_v_private_object_never_published"
    CHECK (NOT ("version_kind"::text = 'object' AND "version__status"::text = 'published'));
CREATE OR REPLACE VIEW catalog_contributors AS
SELECT c.catalog_id, (a._order - 1)::integer AS position, a.name, a.role::text AS role,
  a.attribution::text AS attribution
FROM catalogs_contributors a
JOIN catalogs c ON c.id = a._parent_id
WHERE c._status = 'published'
OFFSET 0;
CREATE OR REPLACE VIEW catalog_discovery AS
SELECT c.catalog_id,c.kind::text AS kind,c.title,p.first_published_at,
 COALESCE((SELECT array_agg(a.alias ORDER BY a._order) FROM catalogs_aliases a WHERE a._parent_id=c.id),ARRAY[]::varchar[]) AS aliases,
 jsonb_build_object(
 'dynasty',CASE WHEN COALESCE(c.filter_metadata_dynasty_state::text,'UNSUPPLIED')<>'UNSUPPLIED' THEN jsonb_build_object('state',c.filter_metadata_dynasty_state::text,'values',CASE WHEN c.filter_metadata_dynasty_state='VALUE' THEN to_jsonb(string_to_array(c.filter_metadata_dynasty_tokens,chr(10))) ELSE '[]'::jsonb END) ELSE CASE WHEN c.dynasty_state::text='VALUE' AND s.dynasty IS NOT NULL
    THEN jsonb_build_object('state','VALUE','values',jsonb_build_array(s.dynasty))
   WHEN c.dynasty_state::text='UNKNOWN' THEN jsonb_build_object('state','UNKNOWN','values','[]'::jsonb)
   ELSE jsonb_build_object('state','UNSUPPLIED','values','[]'::jsonb) END END,
 'textAuthor',CASE WHEN COALESCE(c.filter_metadata_text_author_state::text,'UNSUPPLIED')<>'UNSUPPLIED' THEN jsonb_build_object('state',c.filter_metadata_text_author_state::text,'values',CASE WHEN c.filter_metadata_text_author_state='VALUE' THEN to_jsonb(string_to_array(c.filter_metadata_text_author_tokens,chr(10))) ELSE '[]'::jsonb END) ELSE CASE WHEN k.text_authors IS NOT NULL THEN jsonb_build_object('state','VALUE','values',k.text_authors)
   ELSE jsonb_build_object('state','UNSUPPLIED','values','[]'::jsonb) END END,
 'calligrapher',CASE WHEN COALESCE(c.filter_metadata_calligrapher_state::text,'UNSUPPLIED')<>'UNSUPPLIED' THEN jsonb_build_object('state',c.filter_metadata_calligrapher_state::text,'values',CASE WHEN c.filter_metadata_calligrapher_state='VALUE' THEN to_jsonb(string_to_array(c.filter_metadata_calligrapher_tokens,chr(10))) ELSE '[]'::jsonb END) ELSE CASE WHEN k.calligraphers IS NOT NULL THEN jsonb_build_object('state','VALUE','values',k.calligraphers)
   ELSE jsonb_build_object('state','UNSUPPLIED','values','[]'::jsonb) END END,
 'originalRegion',CASE WHEN COALESCE(c.filter_metadata_original_region_state::text,'UNSUPPLIED')<>'UNSUPPLIED' THEN jsonb_build_object('state',c.filter_metadata_original_region_state::text,'values',CASE WHEN c.filter_metadata_original_region_state='VALUE' THEN to_jsonb(string_to_array(c.filter_metadata_original_region_tokens,chr(10))) ELSE '[]'::jsonb END) ELSE CASE WHEN c.province_state::text='VALUE' AND s.province IS NOT NULL
    THEN jsonb_build_object('state','VALUE','values',jsonb_build_array(s.province))
   WHEN c.province_state::text='UNKNOWN' THEN jsonb_build_object('state','UNKNOWN','values','[]'::jsonb)
   ELSE jsonb_build_object('state','UNSUPPLIED','values','[]'::jsonb) END END,
 'script',CASE WHEN COALESCE(c.filter_metadata_script_state::text,'UNSUPPLIED')<>'UNSUPPLIED' THEN jsonb_build_object('state',c.filter_metadata_script_state::text,'values',CASE WHEN c.filter_metadata_script_state='VALUE' THEN to_jsonb(string_to_array(c.filter_metadata_script_tokens,chr(10))) ELSE '[]'::jsonb END) ELSE CASE WHEN c.script_style_state::text='VALUE' AND s.script IS NOT NULL
    THEN jsonb_build_object('state','VALUE','values',jsonb_build_array(s.script))
   WHEN c.script_style_state::text='UNKNOWN' THEN jsonb_build_object('state','UNKNOWN','values','[]'::jsonb)
   ELSE jsonb_build_object('state','UNSUPPLIED','values','[]'::jsonb) END END
 ) AS filter_metadata
FROM catalogs c LEFT JOIN catalog_first_publications p ON p.catalog_id=c.catalog_id
CROSS JOIN LATERAL (SELECT
  CASE WHEN c.dynasty_state::text='VALUE' THEN (SELECT t FROM (SELECT btrim(normalize(c.dynasty_value,NFKC)) AS t) n
    WHERE t <> '' AND t NOT IN ('@unknown','@unsupplied')
    AND position(chr(10) IN t) = 0 AND position(chr(13) IN t) = 0
    AND CASE WHEN length(t) <= 40 THEN true WHEN length(t) > 80 THEN false
      ELSE length(t) + length(regexp_replace(t,'[^' || chr(65536) || '-' || chr(1114111) || ']','','g')) <= 80 END) END AS dynasty,
  CASE WHEN c.province_state::text='VALUE' THEN (SELECT t FROM (SELECT btrim(normalize(c.province_value,NFKC)) AS t) n
    WHERE t <> '' AND t NOT IN ('@unknown','@unsupplied')
    AND position(chr(10) IN t) = 0 AND position(chr(13) IN t) = 0
    AND CASE WHEN length(t) <= 40 THEN true WHEN length(t) > 80 THEN false
      ELSE length(t) + length(regexp_replace(t,'[^' || chr(65536) || '-' || chr(1114111) || ']','','g')) <= 80 END) END AS province,
  CASE WHEN c.script_style_state::text='VALUE' THEN (SELECT t FROM (SELECT btrim(normalize(c.script_style_value,NFKC)) AS t) n
    WHERE t <> '' AND t NOT IN ('@unknown','@unsupplied')
    AND position(chr(10) IN t) = 0 AND position(chr(13) IN t) = 0
    AND CASE WHEN length(t) <= 40 THEN true WHEN length(t) > 80 THEN false
      ELSE length(t) + length(regexp_replace(t,'[^' || chr(65536) || '-' || chr(1114111) || ']','','g')) <= 80 END) END AS script
) s
LEFT JOIN LATERAL (
 SELECT jsonb_agg(DISTINCT t.token ORDER BY t.token) FILTER (WHERE t.role='textAuthor') AS text_authors,
  jsonb_agg(DISTINCT t.token ORDER BY t.token) FILTER (WHERE t.role='calligrapher') AS calligraphers
 FROM (SELECT a.role::text AS role, (SELECT t FROM (SELECT btrim(normalize(a.name,NFKC)) AS t) n
    WHERE t <> '' AND t NOT IN ('@unknown','@unsupplied')
    AND position(chr(10) IN t) = 0 AND position(chr(13) IN t) = 0
    AND CASE WHEN length(t) <= 40 THEN true WHEN length(t) > 80 THEN false
      ELSE length(t) + length(regexp_replace(t,'[^' || chr(65536) || '-' || chr(1114111) || ']','','g')) <= 80 END) AS token
  FROM catalogs_contributors a WHERE a._parent_id=c.id) t
 WHERE t.token IS NOT NULL
) k ON true
WHERE c._status='published' OFFSET 0;`);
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
  // The Phase 4 hand-entered definition, with chr(10) for its E'\n'.
  await db.execute(sql`
CREATE OR REPLACE VIEW catalog_discovery AS
SELECT c.catalog_id,c.kind::text AS kind,c.title,p.first_published_at,
 COALESCE((SELECT array_agg(a.alias ORDER BY a._order) FROM catalogs_aliases a WHERE a._parent_id=c.id),ARRAY[]::varchar[]) AS aliases,
 jsonb_build_object(
 'dynasty',jsonb_build_object('state',COALESCE(c.filter_metadata_dynasty_state::text,'UNSUPPLIED'),'values',CASE WHEN c.filter_metadata_dynasty_state='VALUE' THEN string_to_array(c.filter_metadata_dynasty_tokens,chr(10)) ELSE ARRAY[]::text[] END),
 'textAuthor',jsonb_build_object('state',COALESCE(c.filter_metadata_text_author_state::text,'UNSUPPLIED'),'values',CASE WHEN c.filter_metadata_text_author_state='VALUE' THEN string_to_array(c.filter_metadata_text_author_tokens,chr(10)) ELSE ARRAY[]::text[] END),
 'calligrapher',jsonb_build_object('state',COALESCE(c.filter_metadata_calligrapher_state::text,'UNSUPPLIED'),'values',CASE WHEN c.filter_metadata_calligrapher_state='VALUE' THEN string_to_array(c.filter_metadata_calligrapher_tokens,chr(10)) ELSE ARRAY[]::text[] END),
 'originalRegion',jsonb_build_object('state',COALESCE(c.filter_metadata_original_region_state::text,'UNSUPPLIED'),'values',CASE WHEN c.filter_metadata_original_region_state='VALUE' THEN string_to_array(c.filter_metadata_original_region_tokens,chr(10)) ELSE ARRAY[]::text[] END),
 'script',jsonb_build_object('state',COALESCE(c.filter_metadata_script_state::text,'UNSUPPLIED'),'values',CASE WHEN c.filter_metadata_script_state='VALUE' THEN string_to_array(c.filter_metadata_script_tokens,chr(10)) ELSE ARRAY[]::text[] END)
 ) AS filter_metadata
FROM catalogs c LEFT JOIN catalog_first_publications p ON p.catalog_id=c.catalog_id
WHERE c._status='published' OFFSET 0;`);
  // CREATE OR REPLACE keeps the view's OID and grants (a DROP would cut every
  // reader off until the grant scripts ran again). The column stays as NULL,
  // which the Public read already treats as no attribution, so the base column
  // can be dropped afterwards.
  await db.execute(sql`
CREATE OR REPLACE VIEW catalog_contributors AS
SELECT c.catalog_id, (a._order - 1)::integer AS position, a.name, a.role::text AS role,
  NULL::text AS attribution
FROM catalogs_contributors a
JOIN catalogs c ON c.id = a._parent_id
WHERE c._status = 'published'
OFFSET 0;`);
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
