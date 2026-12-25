import { asCommunityOperationError } from "./availability.js";
import { effectiveFeatured } from "./featured-content.js";
import { readLabels, optionsFrom } from "./discover-labels.js";
import { serveQueue, sweepQueues } from "./discover-queue.js";
import { randomUUID } from "node:crypto";
import {
  CommunityNotFoundError,
  CommunityConflictError,
  deriveCatalogCardExcerpt,
  deriveCatalogPeriodLabel,
} from "@moya/api";
import type {
  CatalogCardExcerptSource,
  CatalogStatefulTextProjection,
  CommunityDiscoveryPort,
  DiscoveryCardRecord,
  TimelineRecord,
} from "@moya/api";
import type {
  AuthorListQuery,
  CatalogContributor,
  CatalogId,
  CatalogKind,
  ContentIdentity,
  DiscoveryQuery,
  DiscoverQueueRequest,
  DiscoverInterestOptions,
  InscriptionFilterOptions,
  MediaId,
  TimelineEntry,
} from "@moya/contracts";
import { CARD_GALLERY_MAXIMUM } from "@moya/contracts/schemas";
import type { Pool, PoolClient, QueryResultRow } from "pg";

import { visibleDiscussionCountSql } from "./discussion-visibility.js";

import {
  mapCatalogMediaDelivery,
  catalogMediaDeliveryJoinSql,
} from "./publishing/catalog-delivery.js";
import {
  revisionCover,
  revisionCoverColumns,
  revisionCoverJoin,
  revisionsGallery,
  workExcerpt,
} from "./publishing/media-read.js";
import type { RevisionCoverColumns } from "./publishing/media-read.js";
/**
 * App-role SELECT is granted only on published Catalog projections, never
 * Payload tables. In feeds, search and collections works are eligible for
 * every viewer (their author included) only when effectively public
 * (community.work_is_public) with an active, unblocked author: self-only,
 * pending first, trashed, hidden, removed and purged works never appear
 * there. A single card follows the work read rule instead: third parties the
 * same public rule, the author also their own works outside the recycle bin
 * (design §2.4 author branch). A card's title, excerpt and cover come from
 * the public revision (the denormalized public title) for everyone except the
 * work's author, who sees the author revision (P07: the latest own
 * submission, never a pending label).
 */
const eligibleCatalog = `
 SELECT 'catalog'::text AS content_type,c.catalog_id AS content_id,c.kind,c.title,c.aliases,c.first_published_at,NULL::text AS author_id,c.filter_metadata
 FROM catalog_discovery c`;
/**
 * The two eligible branches. `item` narrows each branch to one materialized
 * sequence item (`s.content_type`, `s.content_id`) so a page read can be driven
 * by the items index instead of re-scanning every eligible row; the
 * predicates are otherwise identical, so membership and live eligibility have
 * one definition.
 */
const eligibleBranches = (
  authorBranch: boolean,
  item = false,
) => `${eligibleCatalog}${item ? " WHERE s.content_type='catalog' AND c.catalog_id=s.content_id" : ""}
 UNION ALL
 SELECT 'work',w.id,NULL,COALESCE(ar.title,w.title),ARRAY[]::varchar[],w.first_published_at,w.author_id,'{}'::jsonb FROM community.works w
 JOIN community.public_users u ON u.id=w.author_id
 LEFT JOIN community.work_revisions ar ON w.author_id=$1 AND ar.id=w.author_revision_id
 WHERE ${item ? "s.content_type='work' AND w.id=s.content_id AND " : ""}u.status='active' AND community.accounts_can_interact($1,w.author_id) AND (community.work_is_public(w)${
   authorBranch
     ? " OR (w.author_id=$1 AND w.deleted_at IS NULL AND w.trashed_at IS NULL)"
     : ""
 })`;
const eligibleFor = (authorBranch: boolean) =>
  `WITH eligible AS (${eligibleBranches(authorBranch)}\n)`;
const eligible = eligibleFor(false);
/** Per-item live eligibility for one sequence row `s` (LATERAL). */
const eligibleItem = `LATERAL (${eligibleBranches(false, true)}\n) e`;
/**
 * Expired sequences are removed in bounded batches: at most 100 parents per
 * first-page browse, oldest first, and the batch stops at the first parent
 * whose items would not fit this budget, so one call cascades at most the
 * budget plus one sequence (the first parent always goes, however large).
 */
export const DISCOVERY_CLEANUP_ITEM_BUDGET = 20_000;
const filter = `($2='all' OR e.kind=$2) AND ($3='' OR position(lower($3) IN lower(e.title||' '||array_to_string(e.aliases,' ')))>0)
 AND NOT EXISTS(SELECT 1 FROM jsonb_each($4::jsonb) f WHERE jsonb_array_length(f.value)>0 AND (
 (e.filter_metadata->f.key->'values') ?| ARRAY(SELECT jsonb_array_elements_text(f.value))
 OR (f.value ? '@unknown' AND e.filter_metadata->f.key->>'state'='UNKNOWN')
 OR (f.value ? '@unsupplied' AND e.filter_metadata->f.key->>'state'='UNSUPPLIED')
 ) IS NOT TRUE)`;
export interface CardRow extends QueryResultRow {
  content_type: "catalog" | "work";
  content_id: string;
  kind: "inscription" | "calligraphy" | null;
  title: string;
  aliases: string[];
  author_id: string | null;
  first_published_at: Date | null;
  ordinal?: string;
}
interface WorkCardRow extends RevisionCoverColumns {
  work_id: string;
  revision_id: string;
  body: string;
}
interface CatalogCardMetaRow extends QueryResultRow {
  catalog_id: string;
  province: string | null;
  summary: string | null;
  period_label: string | null;
  dynasty: string | null;
  dynasty_state: string | null;
  date_text: string | null;
  date_text_state: string | null;
  script_style: string | null;
  script_style_state: string | null;
  description: string | null;
  transcription: string | null;
  transcription_state: string | null;
  has_contributors?: boolean | null;
}
interface CatalogCardContributorRow extends QueryResultRow {
  catalog_id: string;
  position: string | null;
  name: string | null;
  role: string | null;
  attribution: string | null;
}
interface CatalogCardMetadata {
  readonly province?: string;
  readonly periodLabel?: string;
  readonly scriptStyle?: string;
  readonly contributors?: CatalogContributor[];
  readonly excerpt?: string;
  readonly excerptSource?: CatalogCardExcerptSource;
}

const cleanCardText = (
  value: string | null | undefined,
  maxLength: number,
): string | undefined => {
  if (typeof value !== "string") return undefined;
  const trimmed = value.trim();
  return trimmed.length > 0 && trimmed.length <= maxLength
    ? trimmed
    : undefined;
};

const statefulCardText = (
  value: string | null | undefined,
  state: string | null | undefined,
  maxLength: number,
): CatalogStatefulTextProjection | undefined => {
  if (state !== "VALUE") return undefined;
  const cleaned = cleanCardText(value, maxLength);
  return cleaned === undefined ? undefined : { state: "VALUE", value: cleaned };
};

const mapCatalogCardMeta = (
  row: CatalogCardMetaRow,
  contributors?: CatalogContributor[],
): CatalogCardMetadata => {
  const province = cleanCardText(row.province, 500);
  const dynasty = statefulCardText(row.dynasty, row.dynasty_state, 500);
  const dateText = statefulCardText(row.date_text, row.date_text_state, 500);
  const storedPeriodLabel = cleanCardText(row.period_label, 200);
  const derivedPeriod = deriveCatalogPeriodLabel({
    ...(dynasty === undefined ? {} : { dynasty }),
    ...(dateText === undefined ? {} : { dateText }),
    ...(storedPeriodLabel === undefined ? {} : { storedPeriodLabel }),
  });
  const periodLabel =
    cleanCardText(derivedPeriod, 200) ?? cleanCardText(dynasty?.value, 200);
  const scriptStyle = statefulCardText(
    row.script_style,
    row.script_style_state,
    2_000,
  )?.value;
  const transcription =
    row.transcription_state === "VALUE"
      ? (row.transcription ?? undefined)
      : undefined;
  const derivedExcerpt = deriveCatalogCardExcerpt({
    summary: row.summary ?? undefined,
    description: row.description ?? undefined,
    transcription,
  });
  return {
    ...(province === undefined ? {} : { province }),
    ...(periodLabel === undefined ? {} : { periodLabel }),
    ...(scriptStyle === undefined ? {} : { scriptStyle }),
    ...(contributors === undefined || contributors.length === 0
      ? {}
      : { contributors }),
    ...(derivedExcerpt === undefined ? {} : derivedExcerpt),
  };
};

const groupCatalogCardContributors = (
  rows: readonly CatalogCardContributorRow[],
): ReadonlyMap<string, CatalogContributor[]> => {
  const byCatalog = new Map<string, CatalogCardContributorRow[]>();
  for (const row of rows) {
    const list = byCatalog.get(row.catalog_id);
    if (list === undefined) byCatalog.set(row.catalog_id, [row]);
    else list.push(row);
  }
  const result = new Map<string, CatalogContributor[]>();
  for (const [catalogId, list] of byCatalog) {
    list.sort((a, b) => Number(a.position ?? 0) - Number(b.position ?? 0));
    const contributors: CatalogContributor[] = [];
    const seen = new Set<string>();
    for (const row of list) {
      if (contributors.length >= 50) break;
      const name = cleanCardText(row.name, 500);
      if (
        name === undefined ||
        (row.role !== "textAuthor" && row.role !== "calligrapher")
      ) {
        continue;
      }
      const key = JSON.stringify([name, row.role]);
      if (seen.has(key)) continue;
      seen.add(key);
      contributors.push(
        row.attribution === "traditional"
          ? { name, role: row.role, attribution: "traditional" }
          : { name, role: row.role },
      );
    }
    if (contributors.length > 0) result.set(catalogId, contributors);
  }
  return result;
};

interface CatalogImageRow {
  media_id: MediaId;
  object_key: string;
  width: number;
  height: number;
  renditions: unknown;
  placeholder_color: unknown;
}
interface CatalogCardMediaRow extends QueryResultRow, CatalogImageRow {
  catalog_id: string;
  is_representative: boolean;
  rn: string;
  total: string;
}
/** A linked record's card row beside its representative image, if it has one. */
type TimelineCardRow = CardRow & (CatalogImageRow | { media_id: null });
interface TimelineRow extends QueryResultRow {
  entry_id: string;
  title: string;
  full_title: string;
  start_year: number;
  end_year: number;
  precision: TimelineEntry["precision"];
  date_label: string | null;
  on_axis: boolean;
  chapter: TimelineEntry["chapter"];
  polity: string | null;
  disputed: boolean;
  group_id: string | null;
  group_title: string | null;
  province: string | null;
  holder: string | null;
  catalog_id: string | null;
}
const cardIdentity = (row: CardRow) => ({
  target: {
    type: row.content_type,
    id: row.content_id,
  } as DiscoveryCardRecord["target"],
  title: row.title,
  aliases: row.aliases,
  kind: row.kind,
  authorId: row.author_id,
  firstPublishedAt: row.first_published_at?.toISOString() ?? null,
});
const catalogImage = (row: CatalogImageRow) => ({
  type: "catalog" as const,
  id: row.media_id,
  objectKey: row.object_key,
  width: row.width,
  height: row.height,
  ...mapCatalogMediaDelivery(row.renditions, row.placeholder_color),
});
const emptyFilters = {
  dynasty: [],
  textAuthor: [],
  calligrapher: [],
  originalRegion: [],
  script: [],
};
const queryIdentity = (q: DiscoveryQuery) => ({
  kind: q.kind,
  filters: q.filters,
  search: q.search,
  pageSize: q.pageSize,
});
export class PostgresCommunityDiscoveryAdapter implements CommunityDiscoveryPort {
  /**
   * The rendition delivery facts of the media rows aliased `cm`: joined here,
   * or left to the service when Catalog is read over its own connection.
   */
  private readonly delivery: {
    readonly columns: string;
    readonly join: string;
  };
  constructor(
    private readonly pool: Pool,
    private readonly options: {
      catalogPool?: Pool;
      now?: () => Date;
      queueId?: () => string;
    } = {},
  ) {
    this.delivery = options.catalogPool
      ? {
          columns: "NULL::jsonb AS renditions,NULL::text AS placeholder_color",
          join: "",
        }
      : {
          columns: "delivery.renditions,delivery.placeholder_color",
          join: catalogMediaDeliveryJoinSql("cm"),
        };
  }
  private async run<T>(
    write: boolean,
    fn: (
      db: PoolClient,
      loadCatalog: (ids?: string[]) => Promise<void>,
    ) => Promise<T>,
    // "linked" sends targeted reads and aggregates straight to the Catalog
    // reader without copying the discovery source across connections.
    scope: "catalog" | "linked" | "app" | "queue" = "catalog",
  ): Promise<T> {
    const db = await this.pool.connect().catch((error) => {
      throw asCommunityOperationError(error, "connect");
    });
    let catalog: PoolClient | undefined;
    let source: readonly Record<string, unknown>[] = [];
    try {
      if (scope !== "app" && this.options.catalogPool) {
        catalog = await this.options.catalogPool.connect();
        await catalog.query("BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY");
      }
      if (scope === "catalog" && catalog) {
        source = (
          await catalog.query(
            "SELECT catalog_id,kind,title,aliases,first_published_at,filter_metadata FROM public.catalog_discovery ORDER BY catalog_id LIMIT 10001",
          )
        ).rows;
        if (source.length > 10000)
          throw new Error(
            "Catalog discovery source exceeds its complete bound",
          );
      }
      let sourceJson = JSON.stringify(source);
      if (Buffer.byteLength(sourceJson) > 8 * 1024 * 1024)
        throw new Error("Catalog discovery source byte bound exceeded");
      const reader = catalog;
      let complete = false;
      const loadCatalog = async (ids?: string[]) => {
        if (!reader || complete) return;
        const fields =
          "SELECT catalog_id,kind,title,aliases,first_published_at,filter_metadata FROM public.catalog_discovery";
        const result =
          ids === undefined
            ? await reader.query(fields + " ORDER BY catalog_id LIMIT 10001")
            : await reader.query(fields + " WHERE catalog_id=ANY($1::text[])", [
                ids,
              ]);
        sourceJson = JSON.stringify(result.rows);
        if (
          result.rows.length > 10000 ||
          Buffer.byteLength(sourceJson) > 8 * 1024 * 1024
        )
          throw new Error(
            "Catalog discovery source exceeds its complete bound",
          );
        complete = ids === undefined;
      };
      const scoped = reader
        ? new Proxy(db, {
            get(target, key) {
              if (key !== "query") {
                const value = Reflect.get(target, key);
                return typeof value === "function" ? value.bind(target) : value;
              }
              return async (text: string, values: unknown[] = []) => {
                if (typeof text !== "string")
                  throw new TypeError("Discovery SQL must be static text");
                if (
                  (text.includes("FROM catalog_media") ||
                    text.includes("FROM catalog_entries") ||
                    text.includes("FROM catalog_contributors")) &&
                  !text.includes("community.")
                )
                  return reader.query(text, values);
                if (text.includes("catalog_discovery")) {
                  if (!text.includes("community."))
                    return reader.query(text, values);
                  const cte = `catalog_discovery AS (SELECT * FROM jsonb_to_recordset($${values.length + 1}::jsonb) AS c(catalog_id text,kind text,title text,aliases varchar[],first_published_at timestamptz,filter_metadata jsonb))`;
                  const sql = /^\s*WITH\s/i.test(text)
                    ? text.replace(/^\s*WITH\s/i, `WITH ${cte}, `)
                    : `WITH ${cte} ${text}`;
                  return target.query(sql, [...values, sourceJson]);
                }
                return target.query(text, values);
              };
            },
          })
        : db;
      await db.query(
        scope === "queue"
          ? "BEGIN ISOLATION LEVEL READ COMMITTED"
          : write
            ? "BEGIN ISOLATION LEVEL REPEATABLE READ"
            : "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY",
      );
      const result = await fn(scoped, loadCatalog);
      await db.query("COMMIT");
      return result;
    } catch (error) {
      await db.query("ROLLBACK").catch(() => undefined);
      throw asCommunityOperationError(error, "query");
    } finally {
      if (catalog) {
        await catalog.query("ROLLBACK").catch(() => undefined);
        catalog.release();
      }
      db.release();
    }
  }
  private async project(
    db: PoolClient,
    rows: readonly CardRow[],
    viewer: string | null,
  ): Promise<DiscoveryCardRecord[]> {
    const catalogs = rows
        .filter((r) => r.content_type === "catalog")
        .map((r) => r.content_id),
      works = rows
        .filter((r) => r.content_type === "work")
        .map((r) => r.content_id);
    // Catalog cards carry the rendition delivery facts of their images (the
    // published-only community view); the service resolves card candidates.
    // One read lists each item's representative image and its first gallery
    // images by position, with the item's image total.
    const catalogMedia = new Map<string, CatalogCardMediaRow[]>();
    for (const row of (
      await db.query<CatalogCardMediaRow>(
        `SELECT cm.catalog_id,cm.media_id,cm.object_key,cm.width,cm.height,cm.is_representative,cm.rn,cm.total,
          ${this.delivery.columns}
        FROM (
          SELECT m.*,
            row_number() OVER (PARTITION BY m.catalog_id ORDER BY m.position) AS rn,
            count(*) OVER (PARTITION BY m.catalog_id) AS total
          FROM catalog_media m WHERE m.catalog_id=ANY($1::text[])
        ) cm${this.delivery.join}
        WHERE cm.is_representative OR cm.rn<=$2
        ORDER BY cm.catalog_id,cm.position`,
        [catalogs, CARD_GALLERY_MAXIMUM],
      )
    ).rows) {
      const list = catalogMedia.get(row.catalog_id);
      if (list === undefined) catalogMedia.set(row.catalog_id, [row]);
      else list.push(row);
    }
    const catalogMeta = new Map<string, CatalogCardMetadata>();
    if (catalogs.length > 0) {
      if (this.options.catalogPool) {
        const entryRows = await db.query<CatalogCardMetaRow>(
          `SELECT catalog_id,
              CASE WHEN province_state='VALUE' THEN province END AS province,
              LEFT(to_jsonb(catalog_entries) ->> 'summary', 400) AS summary,
              to_jsonb(catalog_entries) ->> 'period_label' AS period_label,
              to_jsonb(catalog_entries) ->> 'dynasty' AS dynasty,
              to_jsonb(catalog_entries) ->> 'dynasty_state' AS dynasty_state,
              to_jsonb(catalog_entries) ->> 'date_text' AS date_text,
              to_jsonb(catalog_entries) ->> 'date_text_state' AS date_text_state,
              to_jsonb(catalog_entries) ->> 'script_style' AS script_style,
              to_jsonb(catalog_entries) ->> 'script_style_state' AS script_style_state,
              LEFT(to_jsonb(catalog_entries) ->> 'description', 400) AS description,
              LEFT(to_jsonb(catalog_entries) ->> 'transcription', 400) AS transcription,
              to_jsonb(catalog_entries) ->> 'transcription_state' AS transcription_state,
              CASE
                WHEN to_regclass('catalog_contributors') IS NOT NULL
                  THEN has_table_privilege(to_regclass('catalog_contributors'), 'SELECT')
                ELSE false
              END AS has_contributors
            FROM catalog_entries
            WHERE catalog_id=ANY($1::text[])`,
          [catalogs],
        );
        const canReadContributors =
          entryRows.rows.length > 0 &&
          entryRows.rows[0]?.has_contributors !== false;
        const contributorRows = canReadContributors
          ? await db.query<CatalogCardContributorRow>(
              `SELECT catalog_id,
              to_jsonb(catalog_contributors) ->> 'position' AS position,
              to_jsonb(catalog_contributors) ->> 'name' AS name,
              to_jsonb(catalog_contributors) ->> 'role' AS role,
              to_jsonb(catalog_contributors) ->> 'attribution' AS attribution
            FROM catalog_contributors
            WHERE catalog_id=ANY($1::text[])`,
              [catalogs],
            )
          : { rows: [] as CatalogCardContributorRow[] };
        const contributorsByCatalog = groupCatalogCardContributors(
          contributorRows.rows,
        );
        for (const row of entryRows.rows) {
          catalogMeta.set(
            row.catalog_id,
            mapCatalogCardMeta(row, contributorsByCatalog.get(row.catalog_id)),
          );
        }
      } else {
        for (const row of (
          await db.query<{ catalog_id: string; province: string }>(
            "SELECT catalog_id,province FROM catalog_entries WHERE catalog_id=ANY($1::text[]) AND province_state='VALUE'",
            [catalogs],
          )
        ).rows) {
          const province = cleanCardText(row.province, 500);
          if (province !== undefined) {
            catalogMeta.set(row.catalog_id, { province });
          }
        }
      }
    }
    // Cards read the viewer's revision (the author revision for the work's
    // author, else the public revision): its excerpt and its cover (the chosen
    // cover item under its cover crop, else the first item), static even for
    // a Live Photo, with the card candidates of the cover's own framing and,
    // without a cover crop, the cover item's feed framing.
    const wm = (
      await db.query<WorkCardRow>(
        `SELECT w.id AS work_id,r.id AS revision_id,r.body,${revisionCoverColumns("cov")}
        FROM community.works w JOIN community.work_revisions r
          ON r.id=CASE WHEN w.author_id=$2::text THEN COALESCE(w.author_revision_id,w.public_revision_id) ELSE w.public_revision_id END
        ${revisionCoverJoin("r", "cov")}
        WHERE w.id=ANY($1::text[])`,
        [works, viewer],
      )
    ).rows;
    const workRows = new Map(wm.map((row) => [row.work_id, row]));
    // The gallery comes from the same revision as the cover, so an author's
    // newer revision never reaches anyone else.
    const galleries = await revisionsGallery(
      db,
      [...new Set(wm.map((row) => row.revision_id))],
      CARD_GALLERY_MAXIMUM,
    );
    return rows.map((r): DiscoveryCardRecord => {
      const card = cardIdentity(r);
      if (r.content_type === "catalog") {
        const list = catalogMedia.get(r.content_id) ?? [];
        const representative = list.find((row) => row.is_representative);
        // An item without a representative image keeps no card image and
        // therefore no gallery.
        const gallery =
          representative === undefined
            ? []
            : list
                .filter((row) => Number(row.rn) <= CARD_GALLERY_MAXIMUM)
                .map(catalogImage);
        const meta = catalogMeta.get(r.content_id);
        return {
          ...card,
          ...(meta === undefined ? {} : meta),
          media: representative ? catalogImage(representative) : null,
          ...(gallery.length === 0
            ? {}
            : { gallery, mediaCount: Number(list[0]!.total) }),
        };
      }
      const w = workRows.get(r.content_id);
      const cover = w ? revisionCover(w) : null;
      const excerpt = workExcerpt(w?.body ?? "");
      const media = cover
        ? {
            type: "work" as const,
            id: cover.id,
            // Unedited legacy covers keep their user media path; every other
            // cover uses its derivative path.
            src: cover.src,
            width: cover.width,
            height: cover.height,
            ...(cover.renditions === undefined
              ? {}
              : { renditions: cover.renditions }),
            ...(cover.placeholderColor === undefined
              ? {}
              : { placeholderColor: cover.placeholderColor }),
            // Only without a cover composition (revisionCover).
            ...(cover.feed === undefined ? {} : { feed: cover.feed }),
          }
        : null;
      const view =
        media === null || w === undefined
          ? undefined
          : galleries.get(w.revision_id);
      return {
        ...card,
        ...(excerpt === "" ? {} : { excerpt }),
        live: cover?.live ?? false,
        media,
        ...(view === undefined
          ? {}
          : {
              gallery: view.entries.map((entry) => ({
                type: "work" as const,
                id: entry.id,
                src: entry.src,
                width: entry.width,
                height: entry.height,
                ...(entry.live ? { live: true } : {}),
                ...(entry.renditions === undefined
                  ? {}
                  : { renditions: entry.renditions }),
                ...(entry.placeholderColor === undefined
                  ? {}
                  : { placeholderColor: entry.placeholderColor }),
                ...(entry.feed === undefined ? {} : { feed: entry.feed }),
              })),
              mediaCount: Math.max(view.total, view.entries.length),
            }),
      };
    });
  }
  async queuePage(viewer: string | null, request: DiscoverQueueRequest) {
    const now = this.options.now?.() ?? new Date();
    const { page, sweep } = await this.run(
      true,
      async (db, loadCatalog) => {
        const result = await serveQueue(
          db,
          viewer,
          request,
          now,
          this.options.queueId ?? randomUUID,
          { eligible, eligibleItem, loadCatalog },
        );
        return {
          sweep: result.sweep,
          page: {
            ...result.page,
            items: await this.project(db, result.cards, viewer),
          },
        };
      },
      "queue",
    );
    if (sweep) await sweepQueues(this.pool, now);
    return page;
  }
  async interestOptions(
    viewer: string | null,
  ): Promise<DiscoverInterestOptions> {
    return this.run(false, async (db) => {
      const cards = (
        await db.query<CardRow>(eligible + " SELECT * FROM eligible", [viewer])
      ).rows;
      return optionsFrom(await readLabels(db, cards));
    });
  }
  async browse(viewer: string | null, q: DiscoveryQuery) {
    // Bounded maintenance in its own READ COMMITTED statement. A concurrent
    // cleanup can wait for deletion without invalidating a browsing snapshot.
    // Oldest first; the batch stops once the cascaded items would exceed the
    // budget (the first parent always goes), so a backlog of large sequences
    // is drained over several browses instead of one long request.
    if (!q.sequence)
      await this.pool.query(
        `DELETE FROM community.discovery_sequences WHERE id IN (
      SELECT id FROM (
        SELECT x.id,x.n,sum(x.n) OVER (ORDER BY x.created_at,x.id) AS run FROM (
          SELECT id,created_at,(SELECT count(*) FROM community.discovery_sequence_items i WHERE i.sequence_id=s.id) AS n
          FROM community.discovery_sequences s WHERE created_at<CURRENT_TIMESTAMP-INTERVAL '24 hours'
          ORDER BY created_at,id LIMIT 100
        ) x
      ) y WHERE run-n<$1::bigint
    )`,
        [DISCOVERY_CLEANUP_ITEM_BUDGET],
      );
    return this.run(true, async (db) => {
      const sequence = q.sequence ?? randomUUID(),
        fingerprint = JSON.stringify(queryIdentity(q));
      if (q.sequence) {
        const state = (
          await db.query<{ query: unknown }>(
            "SELECT query FROM community.discovery_sequences WHERE id=$1 AND viewer_id IS NOT DISTINCT FROM $2::text AND created_at>CURRENT_TIMESTAMP-INTERVAL '24 hours'",
            [sequence, viewer],
          )
        ).rows[0];
        if (
          !state ||
          JSON.stringify(state.query) !==
            JSON.stringify(JSON.parse(fingerprint))
        ) {
          // JSONB sorts object keys; compare JSONB rather than JavaScript serialization below.
          const matches =
            state &&
            (
              await db.query("SELECT $1::jsonb=$2::jsonb AS equal", [
                JSON.stringify(state.query),
                fingerprint,
              ])
            ).rows[0]?.equal;
          if (!matches)
            throw new CommunityConflictError(
              "This browsing sequence expired or belongs to another view; refresh to continue",
            );
        }
      } else {
        if (q.after !== 0)
          throw new CommunityConflictError("A new sequence starts at the top");
        await db.query(
          "INSERT INTO community.discovery_sequences(id,viewer_id,query) VALUES($1,$2,$3::jsonb)",
          [sequence, viewer, fingerprint],
        );
        await db.query(
          `${eligible}, ${effectiveFeatured}, filtered AS (SELECT e.* FROM eligible e WHERE ${filter}), featured AS (
      SELECT f.content_type,f.content_id,row_number() OVER(ORDER BY f.position,f.content_type,f.content_id) AS featured_order
      FROM effective_featured f JOIN filtered e USING(content_type,content_id) WHERE f.enabled
      ORDER BY f.position,f.content_type,f.content_id LIMIT (SELECT enabled_quantity FROM community.featured_settings WHERE id=TRUE)
     ), ordered AS (SELECT e.content_type,e.content_id,row_number() OVER(ORDER BY (f.featured_order IS NULL),f.featured_order,e.first_published_at DESC NULLS LAST,e.content_type,e.content_id) AS ordinal
      FROM filtered e LEFT JOIN featured f USING(content_type,content_id))
     INSERT INTO community.discovery_sequence_items(sequence_id,ordinal,content_type,content_id) SELECT $5::uuid,ordinal,content_type,content_id FROM ordered`,
          [viewer, q.kind, q.search, JSON.stringify(q.filters), sequence],
        );
      }
      // Sequence membership and order stay fixed; live eligibility suppresses
      // withdrawals. The items index drives the read (ordinal order, LIMIT)
      // and eligibility is re-checked per item, so a page costs its own rows
      // rather than a scan of every eligible row.
      const rows = (
        await db.query<CardRow>(
          `SELECT e.*,s.ordinal FROM community.discovery_sequence_items s CROSS JOIN ${eligibleItem}
    WHERE ${filter} AND s.sequence_id=$5 AND s.ordinal>$6 ORDER BY s.ordinal LIMIT $7`,
          [
            viewer,
            q.kind,
            q.search,
            JSON.stringify(q.filters),
            sequence,
            q.after,
            q.pageSize + 1,
          ],
        )
      ).rows;
      const page = rows.slice(0, q.pageSize),
        nextAfter = Number(page.at(-1)?.ordinal ?? q.after);
      return {
        items: await this.project(db, page, viewer),
        sequence,
        nextAfter,
        hasMore: rows.length > q.pageSize,
      };
    });
  }
  async collection(
    owner: string,
    viewer: string | null,
    list: "favorite" | "like",
    q: AuthorListQuery,
  ) {
    return this.run(false, async (db) => {
      const privacyColumn =
        list === "favorite" ? "favorites_privacy" : "likes_privacy";
      if (
        (
          await db.query(
            `SELECT id FROM community.public_users WHERE id=$1 AND status='active' AND community.accounts_can_interact($2,id) AND (id=$2 OR ${privacyColumn}='public')`,
            [owner, viewer],
          )
        ).rowCount !== 1
      )
        throw new CommunityNotFoundError();
      const from = `FROM eligible e JOIN community.content_relations r ON r.content_type=e.content_type AND r.content_id=e.content_id WHERE ${filter} AND r.user_id=$5 AND r.relation=$6`,
        args = [
          viewer,
          q.kind,
          q.search,
          JSON.stringify(emptyFilters),
          owner,
          list,
        ];
      const total = Number(
        (await db.query(`${eligible} SELECT count(*) AS n ${from}`, args))
          .rows[0]?.n ?? 0,
      );
      const rows = (
        await db.query<CardRow>(
          `${eligible} SELECT e.* ${from} ORDER BY r.created_at DESC,e.content_type,e.content_id LIMIT $7 OFFSET $8`,
          [...args, q.pageSize, (q.page - 1) * q.pageSize],
        )
      ).rows;
      return {
        items: await this.project(db, rows, viewer),
        total,
        page: q.page,
        pageSize: q.pageSize,
      };
    });
  }
  async card(target: ContentIdentity, viewer: string | null) {
    return this.run(false, async (db) => {
      const rows = (
        await db.query<CardRow>(
          `${eligibleFor(true)} SELECT e.* FROM eligible e WHERE content_type=$2 AND content_id=$3`,
          [viewer, target.type, target.id],
        )
      ).rows;
      const item = (await this.project(db, rows, viewer))[0];
      if (!item) throw new CommunityNotFoundError();
      return item;
    });
  }
  async state(target: ContentIdentity, actor: string | null) {
    return this.run(
      false,
      async (db) => {
        const row = (
          await db.query<{
            favorite: boolean;
            liked: boolean;
            favorite_count: string;
            like_count: string;
          }>(
            `SELECT COALESCE(bool_or(r.user_id=$1 AND r.relation='favorite'),false) AS favorite,
           COALESCE(bool_or(r.user_id=$1 AND r.relation='like'),false) AS liked,
           count(*) FILTER(WHERE r.relation='favorite') AS favorite_count,
           count(*) FILTER(WHERE r.relation='like') AS like_count
           FROM community.content_relations r
           JOIN community.public_users u ON u.id=r.user_id AND u.status='active'
           WHERE r.content_type=$2 AND r.content_id=$3`,
            [actor, target.type, target.id],
          )
        ).rows[0]!;
        const comments = (
          await db.query<{ n: string }>(visibleDiscussionCountSql, [
            target.type,
            target.id,
            actor,
          ])
        ).rows[0];
        return {
          favorite: row.favorite,
          liked: row.liked,
          favoriteCount: Number(row.favorite_count),
          likeCount: Number(row.like_count),
          commentCount: Number(comments?.n ?? 0),
        };
      },
      "app",
    );
  }
  async filterOptions(
    kind: CatalogKind = "inscription",
  ): Promise<InscriptionFilterOptions> {
    return this.run(
      false,
      async (db) => {
        const empty = () => ({ values: [], unknown: 0, unsupplied: 0 });
        const result: InscriptionFilterOptions = {
          dynasty: empty(),
          textAuthor: empty(),
          calligrapher: empty(),
          originalRegion: empty(),
          script: empty(),
        };
        const dimensions = Object.keys(result).filter(
          (key) => kind === "inscription" || key !== "originalRegion",
        );
        // Expand all requested dimensions in one pass over the published view.
        // Keep a single row for each UNKNOWN or UNSUPPLIED field with no tokens.
        const { rows } = await db.query<{
          dimension: keyof InscriptionFilterOptions;
          tokens: string[];
          unknown: number;
          unsupplied: number;
        }>(
          `SELECT f.dimension,
            COALESCE(array_agg(DISTINCT t.token ORDER BY t.token)
              FILTER (WHERE t.token IS NOT NULL), ARRAY[]::text[]) AS tokens,
            (count(*) FILTER (WHERE f.field->>'state'='UNKNOWN'))::int AS unknown,
            (count(*) FILTER (WHERE f.field->>'state'='UNSUPPLIED'))::int AS unsupplied
          FROM catalog_discovery c
          CROSS JOIN LATERAL jsonb_each(c.filter_metadata) AS f(dimension,field)
          LEFT JOIN LATERAL jsonb_array_elements_text(f.field->'values') AS t(token)
            ON f.field->>'state'='VALUE'
          WHERE c.kind=$1 AND f.dimension=ANY($2::text[])
          GROUP BY f.dimension`,
          [kind, dimensions],
        );
        for (const { dimension, tokens, unknown, unsupplied } of rows)
          result[dimension] = { values: tokens, unknown, unsupplied };
        return result;
      },
      "linked",
    );
  }
  /**
   * home-timeline-v1. The rows live on the App connection; a row an operator
   * hid is left out. Linked ids then read their cards on the Catalog
   * connection, so a link stays only while its record is eligible and its image
   * follows the card rules; a timeline with no linked row never opens that
   * connection.
   */
  async timeline(): Promise<TimelineRecord> {
    const rows = await this.run(
      false,
      async (db) =>
        (
          await db.query<TimelineRow>(
            `SELECT entry_id,title,full_title,start_year,end_year,precision,date_label,on_axis,chapter,polity,disputed,group_id,group_title,province,holder,catalog_id
            FROM community.timeline_entries WHERE hidden_at IS NULL ORDER BY start_year,position,entry_id`,
          )
        ).rows,
      "app",
    );
    const linked = rows.flatMap(({ catalog_id }) =>
      catalog_id === null ? [] : [catalog_id],
    );
    const cards =
      linked.length === 0
        ? []
        : await this.run(
            false,
            async (db) => this.timelineCards(db, linked),
            "linked",
          );
    const eligible = new Set(cards.map(({ target }) => target.id));
    return {
      entries: rows.map((row) => ({
        id: row.entry_id,
        title: row.title,
        fullTitle: row.full_title,
        startYear: row.start_year,
        endYear: row.end_year,
        precision: row.precision,
        dateLabel: row.date_label,
        onAxis: row.on_axis,
        chapter: row.chapter,
        polity: row.polity,
        disputed: row.disputed,
        groupId: row.group_id,
        groupTitle: row.group_title,
        province: row.province,
        holder: row.holder,
        catalogId:
          row.catalog_id !== null && eligible.has(row.catalog_id)
            ? (row.catalog_id as CatalogId)
            : null,
      })),
      cards,
    };
  }
  /**
   * The eligible records among `linked` as the cards `project` gives, without
   * the gallery, texts and contributors no timeline row shows: one statement,
   * one image a record.
   */
  private async timelineCards(
    db: PoolClient,
    linked: readonly string[],
  ): Promise<DiscoveryCardRecord[]> {
    const { rows } = await db.query<TimelineCardRow>(
      `SELECT e.content_type,e.content_id,e.kind,e.title,e.aliases,e.author_id,e.first_published_at,
        cm.media_id,cm.object_key,cm.width,cm.height,${this.delivery.columns}
      FROM (${eligibleCatalog} WHERE c.catalog_id=ANY($1::text[])) e
      LEFT JOIN (
        SELECT DISTINCT ON (m.catalog_id) m.catalog_id,m.media_id,m.object_key,m.width,m.height
        FROM catalog_media m WHERE m.catalog_id=ANY($1::text[]) AND m.is_representative
        ORDER BY m.catalog_id,m.position
      ) cm ON cm.catalog_id=e.content_id${this.delivery.join}`,
      [linked],
    );
    return rows.map((row) => ({
      ...cardIdentity(row),
      media: row.media_id === null ? null : catalogImage(row),
    }));
  }
}
