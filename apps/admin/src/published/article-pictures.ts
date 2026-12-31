import {
  CATALOG_PREPARE_RETENTION_HOURS,
  catalogDeliveryLivePrepareMediaSelectSql,
  catalogDeliveryPrepareMediaSelectSql,
  keyedPublishedCatalogMediaSelectSql,
} from "./views";

/**
 * article-own-pictures-v1 (#553): a picture of an Article's own in the published
 * projections. It is a `media` row whose `use` is `article`, and it is public exactly
 * while a published Article shows it, as its cover or in a section.
 *
 * The worker renders and publishes what `catalog_media` and the two private prepare
 * views name, by media id and object key, so the pictures join those three views and
 * the image pipeline stays one. A picture's row there names no Catalog record: its
 * `catalog_id` is NULL and it is never representative, so no reader by record, which is
 * every reader of the archive, search and deep zoom, can meet it.
 */

/** SQL: a published Article shows the picture `picture` (a media row id) now. */
export const publishedArticleShowsSql = (picture: string) => `(
  EXISTS (SELECT 1 FROM articles pa
    WHERE pa.cover_image_id = ${picture} AND pa._status = 'published')
  OR EXISTS (SELECT 1 FROM articles_sections ps JOIN articles pa ON pa.id = ps._parent_id
    WHERE ps.image_id = ${picture} AND pa._status = 'published'))`;

/**
 * The document number a picture's request carries in the private views. The worker's
 * publication fence locks `document:<number>`, the key Catalog and Article writes take,
 * so a picture gets a range of its own and never waits for an unrelated record.
 */
export const ARTICLE_PICTURE_DOCUMENT_BASE = 1_000_000_000;

/** Casts are guarded by the row's own condition, as the Catalog's rows guard theirs. */
const publishedArticlePictureSelectSql = `SELECT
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
WHERE p.use = 'article' AND ${publishedArticleShowsSql("p.id")}`;

/**
 * One row per request, in the columns and order of the Catalog intents it joins. A
 * picture is one image, so a live request has one member and an ended one is a header
 * alone, as theirs are.
 */
const articlePictureRequestSelectSql = `SELECT r.id AS intent_id,
  (${ARTICLE_PICTURE_DOCUMENT_BASE} + r.media_document_id)::integer AS catalog_document_id,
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
  OR (r.state = 'release_requested' AND r.expires_at > now()) AS member) live`;

const licenceSql = (picture: string) =>
  `CASE ${picture}.rights_state::text WHEN 'cc_by' THEN 'cc-by' WHEN 'cc_by_sa' THEN 'cc-by-sa'
    WHEN 'cc0' THEN 'cc0' WHEN 'public_domain' THEN 'public-domain' END`;

/**
 * What a reader may learn of a picture. A rights state that is no licence stays in the
 * Admin: `licence` is null for it, never a licence nobody gave.
 */
const pictureJsonSql = (picture: string) => `CASE WHEN ${picture}.id IS NOT NULL
    THEN jsonb_build_object(
      'mediaId', ${picture}.media_id, 'objectKey', ${picture}.object_key,
      'alt', ${picture}.alt, 'width', ${picture}.width::integer, 'height', ${picture}.height::integer,
      'credit', ${picture}.credit, 'source', ${picture}.source, 'sourceUrl', ${picture}.source_url,
      'licence', ${licenceSql(picture)}, 'licenceUrl', ${picture}.licence_url) END`;

/**
 * The columns are appended, so CREATE OR REPLACE keeps each view's grants, and a
 * Backend that does not know them reads as before. The migration holds this text as it
 * stands, because the release tool takes plain SQL out of its file; a unit test keeps
 * the two equal.
 */
export const publishedPictureImagesViewSql = `CREATE OR REPLACE VIEW catalog_media WITH (security_barrier = true) AS
${keyedPublishedCatalogMediaSelectSql}
UNION ALL
${publishedArticlePictureSelectSql};`;

/** The worker's private projections: what a picture's request asks for. */
export const preparedPictureViewsSql = `CREATE OR REPLACE VIEW catalog_delivery_prepare_media WITH (security_barrier = true) AS
${catalogDeliveryPrepareMediaSelectSql(true)}
UNION ALL
${articlePictureRequestSelectSql};

CREATE OR REPLACE VIEW catalog_delivery_live_prepare_media WITH (security_barrier = true) AS
${catalogDeliveryLivePrepareMediaSelectSql}
UNION ALL
${articlePictureRequestSelectSql}
WHERE r.state = 'released'
  OR (r.state = 'release_requested'
    AND r.expires_at > now() - interval '${CATALOG_PREPARE_RETENTION_HOURS} hours')
  OR (r.state IN ('superseded', 'withdrawn')
    AND r.ended_at > now() - interval '${CATALOG_PREPARE_RETENTION_HOURS} hours');`;

/** What the published Article views say of a picture, and of a lending record. */
export const articlesWithPicturesViewsSql = `CREATE OR REPLACE VIEW article_entries AS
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
  ${pictureJsonSql("cp")} AS cover_picture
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
  ${pictureJsonSql("ip")} AS image_picture
FROM articles_sections s
JOIN articles a ON a.id = s._parent_id
LEFT JOIN catalogs ic ON ic.id = s.image_catalog_id AND ic._status = 'published'
LEFT JOIN media ip ON ip.id = s.image_id AND ip.use = 'article'
WHERE a._status = 'published'
OFFSET 0;`;

export const articlePictureViewsSql = [
  publishedPictureImagesViewSql,
  preparedPictureViewsSql,
  articlesWithPicturesViewsSql,
].join("\n\n");
