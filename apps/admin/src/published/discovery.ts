import { sql, type MigrateUpArgs } from "@payloadcms/db-postgres";
/** One immutable ledger, outside mutable drafts and retained-version limits. */
export const createCatalogDiscoverySql = `
CREATE TABLE catalog_first_publications (
 catalog_id VARCHAR(128) PRIMARY KEY REFERENCES catalogs(catalog_id),
 first_published_at TIMESTAMPTZ
);
-- Existing records have unknown first-publication provenance. Never label their
-- migration, next edit or restoration as an original publication.
INSERT INTO catalog_first_publications(catalog_id,first_published_at) SELECT catalog_id,NULL FROM catalogs;
CREATE VIEW catalog_discovery AS
SELECT c.catalog_id,c.kind::text AS kind,c.title,p.first_published_at,
 COALESCE((SELECT array_agg(a.alias ORDER BY a._order) FROM catalogs_aliases a WHERE a._parent_id=c.id),ARRAY[]::varchar[]) AS aliases,
 jsonb_build_object(
 'dynasty',jsonb_build_object('state',COALESCE(c.filter_metadata_dynasty_state::text,'UNSUPPLIED'),'values',CASE WHEN c.filter_metadata_dynasty_state='VALUE' THEN string_to_array(c.filter_metadata_dynasty_tokens,E'\\n') ELSE ARRAY[]::text[] END),
 'textAuthor',jsonb_build_object('state',COALESCE(c.filter_metadata_text_author_state::text,'UNSUPPLIED'),'values',CASE WHEN c.filter_metadata_text_author_state='VALUE' THEN string_to_array(c.filter_metadata_text_author_tokens,E'\\n') ELSE ARRAY[]::text[] END),
 'calligrapher',jsonb_build_object('state',COALESCE(c.filter_metadata_calligrapher_state::text,'UNSUPPLIED'),'values',CASE WHEN c.filter_metadata_calligrapher_state='VALUE' THEN string_to_array(c.filter_metadata_calligrapher_tokens,E'\\n') ELSE ARRAY[]::text[] END),
 'originalRegion',jsonb_build_object('state',COALESCE(c.filter_metadata_original_region_state::text,'UNSUPPLIED'),'values',CASE WHEN c.filter_metadata_original_region_state='VALUE' THEN string_to_array(c.filter_metadata_original_region_tokens,E'\\n') ELSE ARRAY[]::text[] END),
 'script',jsonb_build_object('state',COALESCE(c.filter_metadata_script_state::text,'UNSUPPLIED'),'values',CASE WHEN c.filter_metadata_script_state='VALUE' THEN string_to_array(c.filter_metadata_script_tokens,E'\\n') ELSE ARRAY[]::text[] END)
 ) AS filter_metadata
FROM catalogs c LEFT JOIN catalog_first_publications p ON p.catalog_id=c.catalog_id
WHERE c._status='published' OFFSET 0;
`;
/**
 * catalog-relations-storage-v1 (#438). Phase 4 made filter metadata a separate
 * hand-entered group that no import, editor or publish path ever filled, so
 * every published record kept all five dimensions UNSUPPLIED, even with a
 * 朝代. The view now derives each dimension from the record's own structured
 * fields when that dimension was not filled by hand; a hand-filled dimension
 * (state VALUE or UNKNOWN) still wins. Contributors marked 传 count as that
 * person. Tokens follow the hand-entered rules: NFKC, trimmed, one line,
 * at most 80 characters, distinct.
 */
const manualFilter = (column: string) =>
  `jsonb_build_object('state',c.filter_metadata_${column}_state::text,'values',CASE WHEN c.filter_metadata_${column}_state='VALUE' THEN to_jsonb(string_to_array(c.filter_metadata_${column}_tokens,E'\\n')) ELSE '[]'::jsonb END)`;
const filterToken = (expression: string) =>
  `NULLIF(CASE WHEN length(normalize(btrim(${expression}),NFKC)) <= 80 AND position(E'\\n' IN ${expression}) = 0 AND position(E'\\r' IN ${expression}) = 0 THEN normalize(btrim(${expression}),NFKC) END,'')`;
const statefulFilter = (field: string) =>
  `CASE WHEN c.${field}_state::text='VALUE' AND ${filterToken(`c.${field}_value`)} IS NOT NULL
    THEN jsonb_build_object('state','VALUE','values',jsonb_build_array(${filterToken(`c.${field}_value`)}))
   WHEN c.${field}_state::text='UNKNOWN' THEN jsonb_build_object('state','UNKNOWN','values','[]'::jsonb)
   ELSE jsonb_build_object('state','UNSUPPLIED','values','[]'::jsonb) END`;
const contributorFilter = (role: string) =>
  `(SELECT CASE WHEN count(t.token) > 0
     THEN jsonb_build_object('state','VALUE','values',jsonb_agg(DISTINCT t.token ORDER BY t.token))
     ELSE jsonb_build_object('state','UNSUPPLIED','values','[]'::jsonb) END
   FROM (SELECT ${filterToken("a.name")} AS token FROM catalogs_contributors a
     WHERE a._parent_id=c.id AND a.role::text='${role}') t WHERE t.token IS NOT NULL)`;
const dimension = (key: string, column: string, derived: string) =>
  `'${key}',CASE WHEN COALESCE(c.filter_metadata_${column}_state::text,'UNSUPPLIED')<>'UNSUPPLIED' THEN ${manualFilter(column)} ELSE ${derived} END`;

/** Same columns as `createCatalogDiscoverySql`, so CREATE OR REPLACE keeps grants. */
export const derivedCatalogDiscoverySql = `
CREATE OR REPLACE VIEW catalog_discovery AS
SELECT c.catalog_id,c.kind::text AS kind,c.title,p.first_published_at,
 COALESCE((SELECT array_agg(a.alias ORDER BY a._order) FROM catalogs_aliases a WHERE a._parent_id=c.id),ARRAY[]::varchar[]) AS aliases,
 jsonb_build_object(
 ${dimension("dynasty", "dynasty", statefulFilter("dynasty"))},
 ${dimension("textAuthor", "text_author", contributorFilter("textAuthor"))},
 ${dimension("calligrapher", "calligrapher", contributorFilter("calligrapher"))},
 ${dimension("originalRegion", "original_region", statefulFilter("province"))},
 ${dimension("script", "script", statefulFilter("script_style"))}
 ) AS filter_metadata
FROM catalogs c LEFT JOIN catalog_first_publications p ON p.catalog_id=c.catalog_id
WHERE c._status='published' OFFSET 0;
`;

/** The Phase 4 definition, restored by the down migration. */
export const handEnteredCatalogDiscoverySql = createCatalogDiscoverySql.replace(
  /^[\s\S]*?CREATE VIEW catalog_discovery AS/u,
  "CREATE OR REPLACE VIEW catalog_discovery AS",
);

export async function recordFirstCatalogPublication(
  db: Pick<MigrateUpArgs["db"], "execute">,
  catalogId: string,
) {
  await db.execute(
    sql`INSERT INTO catalog_first_publications(catalog_id,first_published_at) VALUES(${catalogId},CURRENT_TIMESTAMP) ON CONFLICT(catalog_id) DO NOTHING`,
  );
}
