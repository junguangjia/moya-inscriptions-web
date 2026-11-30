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
// A usable token: NFKC first, then trimmed; one line; at most 80 UTF-16 units
// (code points plus one more for each character outside the BMP, as the Web
// query schema counts; only a token over 40 code points needs the count);
// never a filter sentinel. Each token is computed once per row.
const filterToken = (expression: string) =>
  `(SELECT t FROM (SELECT btrim(normalize(${expression},NFKC)) AS t) n
    WHERE t <> '' AND t NOT IN ('@unknown','@unsupplied')
    AND position(E'\\n' IN t) = 0 AND position(E'\\r' IN t) = 0
    AND CASE WHEN length(t) <= 40 THEN true WHEN length(t) > 80 THEN false
      ELSE length(t) + length(regexp_replace(t,'[^\\U00010000-\\U0010FFFF]','','g')) <= 80 END)`;
const statefulFilter = (field: string, token: string) =>
  `CASE WHEN c.${field}_state::text='VALUE' AND s.${token} IS NOT NULL
    THEN jsonb_build_object('state','VALUE','values',jsonb_build_array(s.${token}))
   WHEN c.${field}_state::text='UNKNOWN' THEN jsonb_build_object('state','UNKNOWN','values','[]'::jsonb)
   ELSE jsonb_build_object('state','UNSUPPLIED','values','[]'::jsonb) END`;
const contributorFilter = (column: string) =>
  `CASE WHEN k.${column} IS NOT NULL THEN jsonb_build_object('state','VALUE','values',k.${column})
   ELSE jsonb_build_object('state','UNSUPPLIED','values','[]'::jsonb) END`;
const dimension = (key: string, column: string, derived: string) =>
  `'${key}',CASE WHEN COALESCE(c.filter_metadata_${column}_state::text,'UNSUPPLIED')<>'UNSUPPLIED' THEN ${manualFilter(column)} ELSE ${derived} END`;

/**
 * Same columns as `createCatalogDiscoverySql`, so CREATE OR REPLACE keeps
 * grants. The three field tokens are computed once per row, and contributors
 * are read once per record (one lateral pass for both roles, through the
 * `_parent_id` index).
 */
export const derivedCatalogDiscoverySql = `
CREATE OR REPLACE VIEW catalog_discovery AS
SELECT c.catalog_id,c.kind::text AS kind,c.title,p.first_published_at,
 COALESCE((SELECT array_agg(a.alias ORDER BY a._order) FROM catalogs_aliases a WHERE a._parent_id=c.id),ARRAY[]::varchar[]) AS aliases,
 jsonb_build_object(
 ${dimension("dynasty", "dynasty", statefulFilter("dynasty", "dynasty"))},
 ${dimension("textAuthor", "text_author", contributorFilter("text_authors"))},
 ${dimension("calligrapher", "calligrapher", contributorFilter("calligraphers"))},
 ${dimension("originalRegion", "original_region", statefulFilter("province", "province"))},
 ${dimension("script", "script", statefulFilter("script_style", "script"))}
 ) AS filter_metadata
FROM catalogs c LEFT JOIN catalog_first_publications p ON p.catalog_id=c.catalog_id
CROSS JOIN LATERAL (SELECT
  CASE WHEN c.dynasty_state::text='VALUE' THEN ${filterToken("c.dynasty_value")} END AS dynasty,
  CASE WHEN c.province_state::text='VALUE' THEN ${filterToken("c.province_value")} END AS province,
  CASE WHEN c.script_style_state::text='VALUE' THEN ${filterToken("c.script_style_value")} END AS script
) s
LEFT JOIN LATERAL (
 SELECT jsonb_agg(DISTINCT t.token ORDER BY t.token) FILTER (WHERE t.role='textAuthor') AS text_authors,
  jsonb_agg(DISTINCT t.token ORDER BY t.token) FILTER (WHERE t.role='calligrapher') AS calligraphers
 FROM (SELECT a.role::text AS role, ${filterToken("a.name")} AS token
  FROM catalogs_contributors a WHERE a._parent_id=c.id) t
 WHERE t.token IS NOT NULL
) k ON true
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
