import {
  sql,
  type MigrateDownArgs,
  type MigrateUpArgs,
} from "@payloadcms/db-postgres";

// article-exhibition-v1. What a visitor needs to know of the exhibition an Article
// reports on, and which work a section is about. Payload-generated columns, all of them
// empty; then, by hand, the two published Article views gain what a reader gets of them.
// No row is rewritten and nothing is dropped: the generator also offered to drop columns
// earlier migrations keep on purpose, and that part is left out.
//
// up() is one plain SQL template, as the release tool requires of a CMS migration it
// runs itself. The views are the text of articlesWithExhibitionViewsSql, which a unit
// test holds equal. CREATE OR REPLACE keeps each view's grants, and no table is new, so
// no grant changes.
export async function up({ db }: MigrateUpArgs): Promise<void> {
  await db.execute(sql`
   CREATE TYPE "public"."enum_articles_sections_work_role" AS ENUM('highlight', 'more');
  CREATE TYPE "public"."enum_articles_exhibition_booking_need" AS ENUM('none', 'optional', 'required');
  CREATE TYPE "public"."enum__articles_v_version_sections_work_role" AS ENUM('highlight', 'more');
  CREATE TYPE "public"."enum__articles_v_version_exhibition_booking_need" AS ENUM('none', 'optional', 'required');
  ALTER TABLE "articles_sections" ADD COLUMN "work_role" "enum_articles_sections_work_role";
  ALTER TABLE "articles_sections" ADD COLUMN "work_artist" varchar;
  ALTER TABLE "articles_sections" ADD COLUMN "work_date" varchar;
  ALTER TABLE "articles_sections" ADD COLUMN "work_on_view" varchar;
  ALTER TABLE "articles" ADD COLUMN "exhibition_opens_on" varchar;
  ALTER TABLE "articles" ADD COLUMN "exhibition_closes_on" varchar;
  ALTER TABLE "articles" ADD COLUMN "exhibition_venue" varchar;
  ALTER TABLE "articles" ADD COLUMN "exhibition_hall" varchar;
  ALTER TABLE "articles" ADD COLUMN "exhibition_hours" varchar;
  ALTER TABLE "articles" ADD COLUMN "exhibition_admission" varchar;
  ALTER TABLE "articles" ADD COLUMN "exhibition_booking_need" "enum_articles_exhibition_booking_need";
  ALTER TABLE "articles" ADD COLUMN "exhibition_booking_note" varchar;
  ALTER TABLE "articles" ADD COLUMN "exhibition_booking_link_label" varchar;
  ALTER TABLE "articles" ADD COLUMN "exhibition_booking_link_url" varchar;
  ALTER TABLE "_articles_v_version_sections" ADD COLUMN "work_role" "enum__articles_v_version_sections_work_role";
  ALTER TABLE "_articles_v_version_sections" ADD COLUMN "work_artist" varchar;
  ALTER TABLE "_articles_v_version_sections" ADD COLUMN "work_date" varchar;
  ALTER TABLE "_articles_v_version_sections" ADD COLUMN "work_on_view" varchar;
  ALTER TABLE "_articles_v" ADD COLUMN "version_exhibition_opens_on" varchar;
  ALTER TABLE "_articles_v" ADD COLUMN "version_exhibition_closes_on" varchar;
  ALTER TABLE "_articles_v" ADD COLUMN "version_exhibition_venue" varchar;
  ALTER TABLE "_articles_v" ADD COLUMN "version_exhibition_hall" varchar;
  ALTER TABLE "_articles_v" ADD COLUMN "version_exhibition_hours" varchar;
  ALTER TABLE "_articles_v" ADD COLUMN "version_exhibition_admission" varchar;
  ALTER TABLE "_articles_v" ADD COLUMN "version_exhibition_booking_need" "enum__articles_v_version_exhibition_booking_need";
  ALTER TABLE "_articles_v" ADD COLUMN "version_exhibition_booking_note" varchar;
  ALTER TABLE "_articles_v" ADD COLUMN "version_exhibition_booking_link_label" varchar;
  ALTER TABLE "_articles_v" ADD COLUMN "version_exhibition_booking_link_url" varchar;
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
    WHEN 'cc0' THEN 'cc0' WHEN 'public_domain' THEN 'public-domain' END, 'licenceUrl', cp.licence_url) END AS cover_picture,
  CASE WHEN NULLIF(btrim(a.exhibition_opens_on), '') IS NOT NULL
    THEN jsonb_build_object(
      'opensOn', NULLIF(btrim(a.exhibition_opens_on), ''), 'closesOn', NULLIF(btrim(a.exhibition_closes_on), ''),
      'venue', NULLIF(btrim(a.exhibition_venue), ''), 'hall', NULLIF(btrim(a.exhibition_hall), ''), 'hours', NULLIF(btrim(a.exhibition_hours), ''),
      'admission', NULLIF(btrim(a.exhibition_admission), ''),
      'booking', jsonb_build_object(
        'need', a.exhibition_booking_need::text, 'note', NULLIF(btrim(a.exhibition_booking_note), ''),
        'link', CASE WHEN NULLIF(btrim(a.exhibition_booking_link_url), '') IS NOT NULL
          THEN jsonb_build_object('label', NULLIF(btrim(a.exhibition_booking_link_label), ''),
            'url', NULLIF(btrim(a.exhibition_booking_link_url), '')) END)) END AS exhibition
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
    WHEN 'cc0' THEN 'cc0' WHEN 'public_domain' THEN 'public-domain' END, 'licenceUrl', ip.licence_url) END AS image_picture,
  CASE WHEN s.work_role IS NOT NULL
    THEN jsonb_build_object('role', s.work_role::text, 'artist', NULLIF(btrim(s.work_artist), ''),
      'date', NULLIF(btrim(s.work_date), ''), 'onView', NULLIF(btrim(s.work_on_view), '')) END AS work
FROM articles_sections s
JOIN articles a ON a.id = s._parent_id
LEFT JOIN catalogs ic ON ic.id = s.image_catalog_id AND ic._status = 'published'
LEFT JOIN media ip ON ip.id = s.image_id AND ip.use = 'article'
WHERE a._status = 'published'
OFFSET 0;`);
}

// The two Article views lose a column each, so they are dropped and made again without
// their grants: run infra/development/grant-public-read.sql and grant-cms-runtime.sql
// after.
export async function down({ db }: MigrateDownArgs): Promise<void> {
  await db.execute(sql`
  DO $$ BEGIN
    IF EXISTS (SELECT 1 FROM "articles" WHERE "exhibition_opens_on" IS NOT NULL)
      OR EXISTS (SELECT 1 FROM "articles_sections" WHERE "work_role" IS NOT NULL)
      OR EXISTS (SELECT 1 FROM "_articles_v" WHERE "version_exhibition_opens_on" IS NOT NULL)
      OR EXISTS (SELECT 1 FROM "_articles_v_version_sections" WHERE "work_role" IS NOT NULL) THEN
      RAISE EXCEPTION 'ARTICLE_EXHIBITIONS_IN_USE';
    END IF;
  END $$;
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

CREATE VIEW article_sections AS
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
OFFSET 0;
  ALTER TABLE "articles_sections" DROP COLUMN "work_role";
  ALTER TABLE "articles_sections" DROP COLUMN "work_artist";
  ALTER TABLE "articles_sections" DROP COLUMN "work_date";
  ALTER TABLE "articles_sections" DROP COLUMN "work_on_view";
  ALTER TABLE "articles" DROP COLUMN "exhibition_opens_on";
  ALTER TABLE "articles" DROP COLUMN "exhibition_closes_on";
  ALTER TABLE "articles" DROP COLUMN "exhibition_venue";
  ALTER TABLE "articles" DROP COLUMN "exhibition_hall";
  ALTER TABLE "articles" DROP COLUMN "exhibition_hours";
  ALTER TABLE "articles" DROP COLUMN "exhibition_admission";
  ALTER TABLE "articles" DROP COLUMN "exhibition_booking_need";
  ALTER TABLE "articles" DROP COLUMN "exhibition_booking_note";
  ALTER TABLE "articles" DROP COLUMN "exhibition_booking_link_label";
  ALTER TABLE "articles" DROP COLUMN "exhibition_booking_link_url";
  ALTER TABLE "_articles_v_version_sections" DROP COLUMN "work_role";
  ALTER TABLE "_articles_v_version_sections" DROP COLUMN "work_artist";
  ALTER TABLE "_articles_v_version_sections" DROP COLUMN "work_date";
  ALTER TABLE "_articles_v_version_sections" DROP COLUMN "work_on_view";
  ALTER TABLE "_articles_v" DROP COLUMN "version_exhibition_opens_on";
  ALTER TABLE "_articles_v" DROP COLUMN "version_exhibition_closes_on";
  ALTER TABLE "_articles_v" DROP COLUMN "version_exhibition_venue";
  ALTER TABLE "_articles_v" DROP COLUMN "version_exhibition_hall";
  ALTER TABLE "_articles_v" DROP COLUMN "version_exhibition_hours";
  ALTER TABLE "_articles_v" DROP COLUMN "version_exhibition_admission";
  ALTER TABLE "_articles_v" DROP COLUMN "version_exhibition_booking_need";
  ALTER TABLE "_articles_v" DROP COLUMN "version_exhibition_booking_note";
  ALTER TABLE "_articles_v" DROP COLUMN "version_exhibition_booking_link_label";
  ALTER TABLE "_articles_v" DROP COLUMN "version_exhibition_booking_link_url";
  DROP TYPE "public"."enum_articles_sections_work_role";
  DROP TYPE "public"."enum_articles_exhibition_booking_need";
  DROP TYPE "public"."enum__articles_v_version_sections_work_role";
  DROP TYPE "public"."enum__articles_v_version_exhibition_booking_need";`);
}
