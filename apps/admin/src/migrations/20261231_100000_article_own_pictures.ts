import {
  sql,
  type MigrateDownArgs,
  type MigrateUpArgs,
} from "@payloadcms/db-postgres";

// article-own-pictures-v1 (#553, amendment 2026-12-31). Pictures of an Article's own.
// Payload-generated: what a media row is for (`use`), who made it, where it came from
// and its rights state; the cover and section picture of an Article. Then, by hand:
// - article_picture_requests: what lets a picture's public copy be made before its
//   Article is published, and ends it once no published Article shows it;
// - the published and private image views gain the pictures, and the Article views what
//   a reader may learn of them.
// Every existing media row is a Catalog original and reads so by the column's default;
// no row is rewritten and nothing is dropped.
//
// up() is one plain SQL template, as the release tool requires of a CMS migration it
// runs itself (scripts/release, R1-B). The views are the text of articlePictureViewsSql,
// which a unit test holds equal. CREATE OR REPLACE keeps each view's grants; the new
// table's grants are in infra/development/grant-cms-runtime.sql.
export async function up({ db }: MigrateUpArgs): Promise<void> {
  await db.execute(sql`
   CREATE TYPE "public"."enum_media_use" AS ENUM('catalog', 'article');
  CREATE TYPE "public"."enum_media_rights_state" AS ENUM('own_work', 'permission_given', 'cc_by', 'cc_by_sa', 'cc0', 'public_domain', 'press_picture', 'official_unconfirmed', 'other_unconfirmed');
  ALTER TABLE "media" ADD COLUMN "use" "enum_media_use" DEFAULT 'catalog' NOT NULL;
  ALTER TABLE "media" ADD COLUMN "credit" varchar;
  ALTER TABLE "media" ADD COLUMN "source" varchar;
  ALTER TABLE "media" ADD COLUMN "source_url" varchar;
  ALTER TABLE "media" ADD COLUMN "rights_state" "enum_media_rights_state";
  ALTER TABLE "media" ADD COLUMN "licence_url" varchar;
  ALTER TABLE "articles_sections" ADD COLUMN "image_id" integer;
  ALTER TABLE "articles" ADD COLUMN "cover_image_id" integer;
  ALTER TABLE "_articles_v_version_sections" ADD COLUMN "image_id" integer;
  ALTER TABLE "_articles_v" ADD COLUMN "version_cover_image_id" integer;
  ALTER TABLE "articles_sections" ADD CONSTRAINT "articles_sections_image_id_media_id_fk" FOREIGN KEY ("image_id") REFERENCES "public"."media"("id") ON DELETE set null ON UPDATE no action;
  ALTER TABLE "articles" ADD CONSTRAINT "articles_cover_image_id_media_id_fk" FOREIGN KEY ("cover_image_id") REFERENCES "public"."media"("id") ON DELETE set null ON UPDATE no action;
  ALTER TABLE "_articles_v_version_sections" ADD CONSTRAINT "_articles_v_version_sections_image_id_media_id_fk" FOREIGN KEY ("image_id") REFERENCES "public"."media"("id") ON DELETE set null ON UPDATE no action;
  ALTER TABLE "_articles_v" ADD CONSTRAINT "_articles_v_version_cover_image_id_media_id_fk" FOREIGN KEY ("version_cover_image_id") REFERENCES "public"."media"("id") ON DELETE set null ON UPDATE no action;
  CREATE INDEX "articles_sections_image_idx" ON "articles_sections" USING btree ("image_id");
  CREATE INDEX "articles_cover_image_idx" ON "articles" USING btree ("cover_image_id");
  CREATE INDEX "_articles_v_version_sections_image_idx" ON "_articles_v_version_sections" USING btree ("image_id");
  CREATE INDEX "_articles_v_version_version_cover_image_idx" ON "_articles_v" USING btree ("version_cover_image_id");
  CREATE TABLE "article_picture_requests" (
    "id" uuid PRIMARY KEY,
    "media_document_id" integer NOT NULL REFERENCES "media"("id") ON DELETE RESTRICT,
    "requested_by" integer NOT NULL REFERENCES "users"("id") ON DELETE RESTRICT,
    "manifest_sha256" char(64) NOT NULL CHECK ("manifest_sha256" ~ '^[a-f0-9]{64}$'),
    "recipe_manifest_sha256" char(64) NOT NULL CHECK ("recipe_manifest_sha256" ~ '^[a-f0-9]{64}$'),
    "state" varchar NOT NULL DEFAULT 'release_requested' CHECK ("state" IN
      ('release_requested', 'released', 'superseded', 'withdrawn')),
    "state_version" integer NOT NULL DEFAULT 1 CHECK ("state_version" > 0),
    "expires_at" timestamptz NOT NULL,
    "ended_at" timestamptz,
    "created_at" timestamptz NOT NULL DEFAULT now(),
    "updated_at" timestamptz NOT NULL DEFAULT now(),
    CHECK (("state" IN ('superseded', 'withdrawn')) = ("ended_at" IS NOT NULL))
  );
  CREATE UNIQUE INDEX "article_picture_requests_one_open"
    ON "article_picture_requests" ("media_document_id")
    WHERE "state" IN ('release_requested', 'released');
CREATE OR REPLACE VIEW catalog_media WITH (security_barrier = true) AS
SELECT
  m.media_id,
  c.catalog_id,
  CASE WHEN c._status = 'published' THEN m.position::integer END AS position,
  m.is_representative,
  'image'::text AS kind,
  m.alt AS alt_text,
  CASE WHEN c._status = 'published' THEN m.width::integer END AS width,
  CASE WHEN c._status = 'published' THEN m.height::integer END AS height,
  m.object_key
FROM catalogs_media m
JOIN catalogs c ON c.id = m._parent_id
WHERE c._status = 'published'
UNION ALL
SELECT
  p.media_id,
  NULL::varchar AS catalog_id,
  NULL::integer AS position,
  false AS is_representative,
  'image'::text AS kind,
  p.alt AS alt_text,
  CASE WHEN p.use = 'article' THEN p.width::integer END AS width,
  CASE WHEN p.use = 'article' THEN p.height::integer END AS height,
  p.object_key
FROM media p
WHERE p.use = 'article' AND (
  EXISTS (SELECT 1 FROM articles pa
    WHERE pa.cover_image_id = p.id AND pa._status = 'published')
  OR EXISTS (SELECT 1 FROM articles_sections ps JOIN articles pa ON pa.id = ps._parent_id
    WHERE ps.image_id = p.id AND pa._status = 'published'));

CREATE OR REPLACE VIEW catalog_delivery_prepare_media WITH (security_barrier = true) AS
SELECT i.id AS intent_id, i.catalog_document_id, i.catalog_id, i.draft_revision,
  i.draft_fingerprint, i.media_manifest_sha256,
  i.recipe_manifest_sha256, i.state_version,
  CASE WHEN i.state IN ('prepared', 'release_requested') AND i.expires_at <= now()
    THEN 'expired' ELSE i.state END AS state,
  jsonb_array_length(i.media_manifest)::integer AS media_count,
  i.expires_at, m.ordinal::integer AS media_ordinal,
  m.value->>'mediaId' AS media_id, m.value->>'objectKey' AS object_key,
  m.value->>'sourceSha256' AS source_sha256,
  CASE WHEN i.recipe_manifest_sha256 IS NOT NULL THEN (m.value->>'width')::integer END AS width, CASE WHEN i.recipe_manifest_sha256 IS NOT NULL THEN (m.value->>'height')::integer END AS height
FROM catalog_delivery_intents i
LEFT JOIN LATERAL jsonb_array_elements(CASE
  WHEN i.state = 'released' OR (i.state IN ('prepared', 'release_requested') AND i.expires_at > now())
  THEN i.media_manifest ELSE '[]'::jsonb END) WITH ORDINALITY AS m(value, ordinal) ON true
WHERE i.recipe_manifest_sha256 IS NOT NULL
UNION ALL
SELECT r.id AS intent_id,
  (1000000000 + r.media_document_id)::integer AS catalog_document_id,
  ('article-picture-' || r.media_document_id)::varchar AS catalog_id,
  1 AS draft_revision,
  r.manifest_sha256 AS draft_fingerprint, r.manifest_sha256 AS media_manifest_sha256,
  r.recipe_manifest_sha256, r.state_version,
  CASE WHEN r.state = 'release_requested' AND r.expires_at <= now()
    THEN 'expired' ELSE r.state END AS state,
  1 AS media_count,
  r.expires_at,
  CASE WHEN live.member THEN 1 END AS media_ordinal,
  CASE WHEN live.member THEN p.media_id::text END AS media_id,
  CASE WHEN live.member THEN p.object_key::text END AS object_key,
  CASE WHEN live.member THEN p.sha256::text END AS source_sha256,
  CASE WHEN live.member THEN p.width::integer END AS width,
  CASE WHEN live.member THEN p.height::integer END AS height
FROM article_picture_requests r
JOIN media p ON p.id = r.media_document_id
CROSS JOIN LATERAL (SELECT r.state = 'released'
  OR (r.state = 'release_requested' AND r.expires_at > now()) AS member) live;

CREATE OR REPLACE VIEW catalog_delivery_live_prepare_media WITH (security_barrier = true) AS
SELECT i.id AS intent_id, i.catalog_document_id, i.catalog_id, i.draft_revision,
  i.draft_fingerprint, i.media_manifest_sha256,
  i.recipe_manifest_sha256, i.state_version,
  CASE WHEN i.state IN ('prepared', 'release_requested') AND i.expires_at <= now()
    THEN 'expired' ELSE i.state END AS state,
  jsonb_array_length(i.media_manifest)::integer AS media_count,
  i.expires_at, m.ordinal::integer AS media_ordinal,
  m.value->>'mediaId' AS media_id, m.value->>'objectKey' AS object_key,
  m.value->>'sourceSha256' AS source_sha256,
  CASE WHEN i.recipe_manifest_sha256 IS NOT NULL THEN (m.value->>'width')::integer END AS width, CASE WHEN i.recipe_manifest_sha256 IS NOT NULL THEN (m.value->>'height')::integer END AS height
FROM catalog_delivery_intents i
LEFT JOIN LATERAL jsonb_array_elements(CASE
  WHEN i.state = 'released' OR (i.state IN ('prepared', 'release_requested') AND i.expires_at > now())
  THEN i.media_manifest ELSE '[]'::jsonb END) WITH ORDINALITY AS m(value, ordinal) ON true
WHERE i.recipe_manifest_sha256 IS NOT NULL
  AND (i.state = 'released'
    OR (i.state IN ('prepared', 'release_requested')
      AND i.expires_at > now() - interval '96 hours')
    OR (i.state IN ('cancelled', 'superseded', 'expired', 'withdrawn')
      AND i.ended_at > now() - interval '96 hours'))
UNION ALL
SELECT r.id AS intent_id,
  (1000000000 + r.media_document_id)::integer AS catalog_document_id,
  ('article-picture-' || r.media_document_id)::varchar AS catalog_id,
  1 AS draft_revision,
  r.manifest_sha256 AS draft_fingerprint, r.manifest_sha256 AS media_manifest_sha256,
  r.recipe_manifest_sha256, r.state_version,
  CASE WHEN r.state = 'release_requested' AND r.expires_at <= now()
    THEN 'expired' ELSE r.state END AS state,
  1 AS media_count,
  r.expires_at,
  CASE WHEN live.member THEN 1 END AS media_ordinal,
  CASE WHEN live.member THEN p.media_id::text END AS media_id,
  CASE WHEN live.member THEN p.object_key::text END AS object_key,
  CASE WHEN live.member THEN p.sha256::text END AS source_sha256,
  CASE WHEN live.member THEN p.width::integer END AS width,
  CASE WHEN live.member THEN p.height::integer END AS height
FROM article_picture_requests r
JOIN media p ON p.id = r.media_document_id
CROSS JOIN LATERAL (SELECT r.state = 'released'
  OR (r.state = 'release_requested' AND r.expires_at > now()) AS member) live
WHERE r.state = 'released'
  OR (r.state = 'release_requested'
    AND r.expires_at > now() - interval '96 hours')
  OR (r.state IN ('superseded', 'withdrawn')
    AND r.ended_at > now() - interval '96 hours');

CREATE OR REPLACE VIEW article_entries AS
SELECT
  a.article_id,
  a.presentation::text AS presentation,
  a.title,
  a.subtitle,
  a.summary,
  a.section,
  a.issue,
  a.byline,
  a.intro,
  a.cover_alt,
  cc.catalog_id AS cover_catalog_id,
  a.revision::integer AS revision,
  a.first_published_at,
  a.published_at,
  a.updated_at,
  cc.title AS cover_catalog_title,
  CASE WHEN cp.id IS NOT NULL
    THEN jsonb_build_object(
      'mediaId', cp.media_id, 'objectKey', cp.object_key,
      'alt', cp.alt, 'width', cp.width::integer, 'height', cp.height::integer,
      'credit', cp.credit, 'source', cp.source, 'sourceUrl', cp.source_url,
      'licence', CASE cp.rights_state::text WHEN 'cc_by' THEN 'cc-by' WHEN 'cc_by_sa' THEN 'cc-by-sa'
    WHEN 'cc0' THEN 'cc0' WHEN 'public_domain' THEN 'public-domain' END, 'licenceUrl', cp.licence_url) END AS cover_picture
FROM articles a
LEFT JOIN catalogs cc ON cc.id = a.cover_catalog_id AND cc._status = 'published'
LEFT JOIN media cp ON cp.id = a.cover_image_id AND cp.use = 'article'
WHERE a._status = 'published'
OFFSET 0;

CREATE OR REPLACE VIEW article_sections AS
SELECT
  a.article_id,
  (s._order - 1)::integer AS position,
  s.heading,
  s.body,
  ic.catalog_id AS image_catalog_id,
  s.image_caption,
  ic.title AS image_catalog_title,
  CASE WHEN ip.id IS NOT NULL
    THEN jsonb_build_object(
      'mediaId', ip.media_id, 'objectKey', ip.object_key,
      'alt', ip.alt, 'width', ip.width::integer, 'height', ip.height::integer,
      'credit', ip.credit, 'source', ip.source, 'sourceUrl', ip.source_url,
      'licence', CASE ip.rights_state::text WHEN 'cc_by' THEN 'cc-by' WHEN 'cc_by_sa' THEN 'cc-by-sa'
    WHEN 'cc0' THEN 'cc0' WHEN 'public_domain' THEN 'public-domain' END, 'licenceUrl', ip.licence_url) END AS image_picture
FROM articles_sections s
JOIN articles a ON a.id = s._parent_id
LEFT JOIN catalogs ic ON ic.id = s.image_catalog_id AND ic._status = 'published'
LEFT JOIN media ip ON ip.id = s.image_id AND ip.use = 'article'
WHERE a._status = 'published'
OFFSET 0;`);
}

// The two Article views lose columns, so they are dropped and made again without their
// grants: run infra/development/grant-public-read.sql and grant-cms-runtime.sql after.
export async function down({ db }: MigrateDownArgs): Promise<void> {
  await db.execute(sql`
  DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM "media" WHERE "use"::text = 'article') THEN
      RAISE EXCEPTION 'ARTICLE_PICTURES_IN_USE';
    END IF;
  END $$;
CREATE OR REPLACE VIEW catalog_media WITH (security_barrier = true) AS
SELECT
  m.media_id,
  c.catalog_id,
  CASE WHEN c._status = 'published' THEN m.position::integer END AS position,
  m.is_representative,
  'image'::text AS kind,
  m.alt AS alt_text,
  CASE WHEN c._status = 'published' THEN m.width::integer END AS width,
  CASE WHEN c._status = 'published' THEN m.height::integer END AS height,
  m.object_key
FROM catalogs_media m
JOIN catalogs c ON c.id = m._parent_id
WHERE c._status = 'published';
CREATE OR REPLACE VIEW catalog_delivery_prepare_media WITH (security_barrier = true) AS
SELECT i.id AS intent_id, i.catalog_document_id, i.catalog_id, i.draft_revision,
  i.draft_fingerprint, i.media_manifest_sha256,
  i.recipe_manifest_sha256, i.state_version,
  CASE WHEN i.state IN ('prepared', 'release_requested') AND i.expires_at <= now()
    THEN 'expired' ELSE i.state END AS state,
  jsonb_array_length(i.media_manifest)::integer AS media_count,
  i.expires_at, m.ordinal::integer AS media_ordinal,
  m.value->>'mediaId' AS media_id, m.value->>'objectKey' AS object_key,
  m.value->>'sourceSha256' AS source_sha256,
  CASE WHEN i.recipe_manifest_sha256 IS NOT NULL THEN (m.value->>'width')::integer END AS width, CASE WHEN i.recipe_manifest_sha256 IS NOT NULL THEN (m.value->>'height')::integer END AS height
FROM catalog_delivery_intents i
LEFT JOIN LATERAL jsonb_array_elements(CASE
  WHEN i.state = 'released' OR (i.state IN ('prepared', 'release_requested') AND i.expires_at > now())
  THEN i.media_manifest ELSE '[]'::jsonb END) WITH ORDINALITY AS m(value, ordinal) ON true
WHERE i.recipe_manifest_sha256 IS NOT NULL;
CREATE OR REPLACE VIEW catalog_delivery_live_prepare_media WITH (security_barrier = true) AS
SELECT i.id AS intent_id, i.catalog_document_id, i.catalog_id, i.draft_revision,
  i.draft_fingerprint, i.media_manifest_sha256,
  i.recipe_manifest_sha256, i.state_version,
  CASE WHEN i.state IN ('prepared', 'release_requested') AND i.expires_at <= now()
    THEN 'expired' ELSE i.state END AS state,
  jsonb_array_length(i.media_manifest)::integer AS media_count,
  i.expires_at, m.ordinal::integer AS media_ordinal,
  m.value->>'mediaId' AS media_id, m.value->>'objectKey' AS object_key,
  m.value->>'sourceSha256' AS source_sha256,
  CASE WHEN i.recipe_manifest_sha256 IS NOT NULL THEN (m.value->>'width')::integer END AS width, CASE WHEN i.recipe_manifest_sha256 IS NOT NULL THEN (m.value->>'height')::integer END AS height
FROM catalog_delivery_intents i
LEFT JOIN LATERAL jsonb_array_elements(CASE
  WHEN i.state = 'released' OR (i.state IN ('prepared', 'release_requested') AND i.expires_at > now())
  THEN i.media_manifest ELSE '[]'::jsonb END) WITH ORDINALITY AS m(value, ordinal) ON true
WHERE i.recipe_manifest_sha256 IS NOT NULL
  AND (i.state = 'released'
    OR (i.state IN ('prepared', 'release_requested')
      AND i.expires_at > now() - interval '96 hours')
    OR (i.state IN ('cancelled', 'superseded', 'expired', 'withdrawn')
      AND i.ended_at > now() - interval '96 hours'));
DROP VIEW article_sections;
DROP VIEW article_entries;
CREATE VIEW article_entries AS
SELECT
  a.article_id,
  a.presentation::text AS presentation,
  a.title,
  a.subtitle,
  a.summary,
  a.section,
  a.issue,
  a.byline,
  a.intro,
  a.cover_alt,
  cc.catalog_id AS cover_catalog_id,
  a.revision::integer AS revision,
  a.first_published_at,
  a.published_at,
  a.updated_at
FROM articles a
LEFT JOIN catalogs cc ON cc.id = a.cover_catalog_id AND cc._status = 'published'
WHERE a._status = 'published'
OFFSET 0;
CREATE VIEW article_sections AS
SELECT
  a.article_id,
  (s._order - 1)::integer AS position,
  s.heading,
  s.body,
  ic.catalog_id AS image_catalog_id,
  s.image_caption
FROM articles_sections s
JOIN articles a ON a.id = s._parent_id
LEFT JOIN catalogs ic ON ic.id = s.image_catalog_id AND ic._status = 'published'
WHERE a._status = 'published'
OFFSET 0;
  DROP TABLE "article_picture_requests";
   ALTER TABLE "articles_sections" DROP CONSTRAINT "articles_sections_image_id_media_id_fk";
  ALTER TABLE "articles" DROP CONSTRAINT "articles_cover_image_id_media_id_fk";
  ALTER TABLE "_articles_v_version_sections" DROP CONSTRAINT "_articles_v_version_sections_image_id_media_id_fk";
  ALTER TABLE "_articles_v" DROP CONSTRAINT "_articles_v_version_cover_image_id_media_id_fk";
  DROP INDEX "articles_sections_image_idx";
  DROP INDEX "articles_cover_image_idx";
  DROP INDEX "_articles_v_version_sections_image_idx";
  DROP INDEX "_articles_v_version_version_cover_image_idx";
  ALTER TABLE "media" DROP COLUMN "use";
  ALTER TABLE "media" DROP COLUMN "credit";
  ALTER TABLE "media" DROP COLUMN "source";
  ALTER TABLE "media" DROP COLUMN "source_url";
  ALTER TABLE "media" DROP COLUMN "rights_state";
  ALTER TABLE "media" DROP COLUMN "licence_url";
  ALTER TABLE "articles_sections" DROP COLUMN "image_id";
  ALTER TABLE "articles" DROP COLUMN "cover_image_id";
  ALTER TABLE "_articles_v_version_sections" DROP COLUMN "image_id";
  ALTER TABLE "_articles_v" DROP COLUMN "version_cover_image_id";
  DROP TYPE "public"."enum_media_use";
  DROP TYPE "public"."enum_media_rights_state";`);
}
