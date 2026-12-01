import { createHash, randomBytes, timingSafeEqual } from "node:crypto";
import { CommunityConflictError } from "@moya/api";
import type {
  DiscoverQueueRequest,
  DiscoverQueuePage,
  DiscoverInterests,
} from "@moya/contracts";
import type { Pool, PoolClient } from "pg";
import type { CardRow } from "./discovery-adapter.js";
import { readLabels, postHeat, effectiveInterests } from "./discover-labels.js";
import { effectiveFeatured } from "./featured-content.js";
import {
  discoverRules as rules,
  fillWindow,
  queueNoise,
  rowKey,
  selectNewPage,
} from "./discover-ranking.js";
import type { QueueCandidate } from "./discover-ranking.js";

type Entry = Pick<QueueCandidate, "content_type" | "content_id">;
interface Stored extends Entry {
  ordinal: string | null;
  featured_order: string | null;
  fresh_at: Date | null;
  noise: number;
  labels: QueueCandidate["labels"];
  hot: number;
  run_key: string | null;
}
interface Source {
  eligible: string;
  eligibleItem: string;
  loadCatalog(ids?: string[]): Promise<void>;
}
const expired = `CASE WHEN continued THEN last_used_at + interval '${rules.continuedDays} days'
  ELSE created_at + interval '${rules.hoursBeforeContinuation} hours' END <= $1`;
const digest = (token: string) => createHash("sha256").update(token).digest();
const refuse = () =>
  new CommunityConflictError("This Discover queue cannot be continued");
export async function sweepQueues(pool: Pool, now: Date) {
  await pool.query(
    `WITH expired AS MATERIALIZED (
    SELECT id,created_at FROM community.discover_queues WHERE ${expired}
    ORDER BY created_at,id LIMIT ${rules.cleanupQueues} FOR UPDATE SKIP LOCKED
  ), victims AS MATERIALIZED (
    SELECT r.ctid AS tid,r.queue_id FROM expired e JOIN community.discover_queue_rows r ON r.queue_id=e.id
    ORDER BY e.created_at,e.id,r.content_type,r.content_id LIMIT ${rules.cleanupRows}
  ), removed AS (DELETE FROM community.discover_queue_rows r USING victims v WHERE r.ctid=v.tid RETURNING r.queue_id)
  DELETE FROM community.discover_queues q USING expired e
  WHERE q.id=e.id AND NOT EXISTS(SELECT FROM community.discover_queue_rows r WHERE r.queue_id=q.id
    AND NOT EXISTS(SELECT FROM victims v WHERE v.tid=r.ctid))`,
    [now],
  );
}
async function liveCards(
  db: PoolClient,
  source: Source,
  viewer: string | null,
  rows: Entry[],
) {
  const map = new Map<string, CardRow>();
  if (!rows.length) return map;
  await source.loadCatalog(
    rows.filter((r) => r.content_type === "catalog").map((r) => r.content_id),
  );
  const projected = await db.query<CardRow>(
    `SELECT e.* FROM unnest($2::text[],$3::text[]) AS s(content_type,content_id)
    CROSS JOIN ${source.eligibleItem}`,
    [viewer, rows.map((r) => r.content_type), rows.map((r) => r.content_id)],
  );
  for (const card of projected.rows) map.set(rowKey(card), card);
  return map;
}
/** A mixed page can exhaust one kind while many rows of the other remain. */
async function lacksRoom(
  db: PoolClient,
  source: Source,
  viewer: string | null,
  queue: string,
  live: Map<string, CardRow>,
  need: number,
) {
  const target = Math.floor(need / rules.roomEvery);
  if (!target) return false;
  const catalogs = [...live.values()].filter(
    (r) => r.content_type === "catalog",
  ).length;
  if (live.size - catalogs < target) {
    const work = await db.query(
      `${source.eligible} SELECT 1 FROM eligible e WHERE e.content_type='work' AND NOT EXISTS (
     SELECT FROM community.discover_queue_rows r WHERE r.queue_id=$2 AND r.content_type='work' AND r.content_id=e.content_id) LIMIT 1`,
      [viewer, queue],
    );
    if (work.rowCount) return true;
  }
  if (catalogs < target) {
    const held = (
      await db.query<{ content_id: string }>(
        "SELECT content_id FROM community.discover_queue_rows WHERE queue_id=$1 AND content_type='catalog'",
        [queue],
      )
    ).rows;
    const catalog = await db.query(
      "SELECT 1 FROM catalog_discovery WHERE catalog_id <> ALL($1::text[]) LIMIT 1",
      [held.map((r) => r.content_id)],
    );
    if (catalog.rowCount) return true;
  }
  return false;
}
async function getReplay(
  db: PoolClient,
  source: Source,
  viewer: string | null,
  queue: string,
  q: DiscoverQueueRequest,
) {
  const cards: CardRow[] = [],
    ordinals: number[] = [];
  let cursor = q.after;
  while (cards.length <= q.pageSize) {
    const size = q.pageSize + 1;
    const batch = (
      await db.query<Stored>(
        `SELECT content_type,content_id,ordinal FROM community.discover_queue_rows
      WHERE queue_id=$1 AND ordinal>$2 AND ordinal<>ALL($3::bigint[]) ORDER BY ordinal LIMIT $4`,
        [queue, cursor, q.passed, size],
      )
    ).rows;
    const live = await liveCards(db, source, viewer, batch);
    for (const r of batch) {
      const card = live.get(rowKey(r));
      if (card) {
        cards.push(card);
        ordinals.push(Number(r.ordinal));
      }
    }
    if (batch.length < size) break;
    cursor = Number(batch.at(-1)!.ordinal);
  }
  return { cards, ordinals };
}
async function saveWindow(
  db: PoolClient,
  queue: string,
  rows: QueueCandidate[],
) {
  const data = JSON.stringify(
    rows.map((r) => ({
      type: r.content_type,
      id: r.content_id,
      noise: r.noise,
      hot: r.hot,
      labels: r.labels,
      run_key: r.run_key,
      featured: r.featured_order,
      fresh: r.fresh_at,
    })),
  );
  const recordset =
    "jsonb_to_recordset($2::jsonb) AS x(type text,id text,noise float8,hot float8,labels jsonb,run_key text,featured bigint,fresh timestamptz)";
  await db.query(
    `DELETE FROM community.discover_queue_rows r WHERE queue_id=$1 AND ordinal IS NULL AND NOT EXISTS
    (SELECT FROM ${recordset} WHERE x.type=r.content_type AND x.id=r.content_id)`,
    [queue, data],
  );
  await db.query(
    `INSERT INTO community.discover_queue_rows AS r
    (queue_id,content_type,content_id,noise,hot,labels,run_key,featured_order,fresh_at)
    SELECT $1,type,id,noise,hot,labels,run_key,featured,fresh FROM ${recordset}
    ON CONFLICT(queue_id,content_type,content_id) DO UPDATE SET
    (hot,labels,run_key,featured_order,fresh_at)=(excluded.hot,excluded.labels,excluded.run_key,excluded.featured_order,excluded.fresh_at)
    WHERE r.ordinal IS NULL AND (r.hot,r.labels,r.run_key,r.featured_order,r.fresh_at)
    IS DISTINCT FROM (excluded.hot,excluded.labels,excluded.run_key,excluded.featured_order,excluded.fresh_at)`,
    [queue, data],
  );
}
export async function serveQueue(
  db: PoolClient,
  viewer: string | null,
  q: DiscoverQueueRequest,
  now: Date,
  newId: () => string,
  source: Source,
) {
  const queue = q.queue ?? newId();
  let issued: string | undefined;
  let lastFill: Date | null = null,
    visit = false;
  if (viewer) {
    const active = await db.query(
      "SELECT id FROM community.public_users WHERE id=$1 AND status='active' FOR SHARE",
      [viewer],
    );
    if (!active.rowCount) throw refuse();
  }
  if (q.queue) {
    if (!q.token) throw refuse();
    const state = (
      await db.query<{
        token_digest: Buffer;
        viewer_id: string | null;
        last_used_at: Date;
        last_fill_at: Date | null;
      }>(
        `SELECT token_digest,viewer_id,last_used_at,last_fill_at FROM community.discover_queues WHERE id=$2 AND NOT (${expired}) FOR UPDATE`,
        [now, queue],
      )
    ).rows[0];
    if (
      !state ||
      !timingSafeEqual(state.token_digest, digest(q.token)) ||
      (state.viewer_id !== null && state.viewer_id !== viewer)
    )
      throw refuse();
    lastFill = state.last_fill_at;
    visit = +now - +state.last_used_at >= rules.visitMinutes * 60000;
  } else {
    issued = randomBytes(32).toString("base64url");
    await db.query(
      "INSERT INTO community.discover_queues(id,token_digest,viewer_id,created_at,last_used_at,last_fill_at) VALUES($1,$2,$3,$4,$4,$4)",
      [queue, digest(issued), viewer, now],
    );
  }
  const replay = q.queue
    ? await getReplay(db, source, viewer, queue, q)
    : { cards: [], ordinals: [] };
  const cards = replay.cards.slice(0, q.pageSize),
    ordinals = replay.ordinals.slice(0, q.pageSize);
  const need = q.pageSize - cards.length;
  const retained = (
    await db.query<Stored>(
      "SELECT * FROM community.discover_queue_rows WHERE queue_id=$1 AND ordinal IS NULL",
      [queue],
    )
  ).rows;
  const prior = new Map(retained.map((r) => [rowKey(r), r]));
  let live = await liveCards(db, source, viewer, retained);
  let window: QueueCandidate[] = [];
  const fill =
    !q.queue ||
    visit ||
    retained.length < need + rules.refill ||
    live.size < need ||
    (await lacksRoom(db, source, viewer, queue, live, need));
  if (fill) {
    await source.loadCatalog();
    // Number editorial pins against the whole eligible set before removing deliveries.
    const all = (
      await db.query<
        CardRow & { featured_order: string | null; delivered: boolean }
      >(
        `${source.eligible}, ${effectiveFeatured},
      featured AS (SELECT f.content_type,f.content_id,row_number() OVER(ORDER BY f.position,f.content_type,f.content_id) AS featured_order
      FROM effective_featured f JOIN eligible e USING(content_type,content_id) WHERE f.enabled
      ORDER BY f.position,f.content_type,f.content_id LIMIT (SELECT enabled_quantity FROM community.featured_settings WHERE id=TRUE))
      SELECT e.*,f.featured_order, EXISTS (SELECT FROM community.discover_queue_rows r WHERE r.queue_id=$2 AND r.ordinal IS NOT NULL AND r.content_type=e.content_type AND r.content_id=e.content_id) AS delivered FROM eligible e LEFT JOIN featured f USING(content_type,content_id)`,
        [viewer, queue],
      )
    ).rows;
    live = new Map(all.map((r) => [rowKey(r), r]));
    const labelsByItem = await readLabels(db, all);
    const available = all.filter((card) => !card.delivered);
    const heat = await postHeat(
      db,
      available
        .filter((c) => c.content_type === "work")
        .map((c) => c.content_id),
      now,
    );
    const candidates = available.map((card): QueueCandidate => {
      const labels = labelsByItem.get(rowKey(card)) ?? {};
      const artist =
        labels.calligrapher?.length === 1 ? labels.calligrapher[0] : null;
      const old = prior.get(rowKey(card));
      return {
        ...card,
        featured_order:
          card.featured_order === null ? null : Number(card.featured_order),
        fresh_at: old?.fresh_at ?? null,
        noise:
          old?.noise ?? queueNoise(queue, card.content_type, card.content_id),
        hot:
          card.content_type === "work" ? (heat.get(card.content_id) ?? 0) : 0,
        labels,
        run_key: card.author_id
          ? "work:" + card.author_id
          : artist
            ? "calligrapher:" + artist
            : null,
      };
    });
    window = fillWindow(candidates, new Set(prior.keys()), now, lastFill);
    await saveWindow(db, queue, window);
  } else {
    for (const row of retained) {
      const card = live.get(rowKey(row));
      if (card)
        window.push({
          ...card,
          ...row,
          featured_order:
            row.featured_order === null ? null : Number(row.featured_order),
        });
    }
  }
  const interests: DiscoverInterests = effectiveInterests(q);
  if (need && window.length) {
    const tail = (
      await db.query<{ ordinal: string; run_key: string | null }>(
        "SELECT ordinal,run_key FROM community.discover_queue_rows WHERE queue_id=$1 AND ordinal IS NOT NULL ORDER BY ordinal DESC LIMIT 2",
        [queue],
      )
    ).rows;
    const last = Number(tail[0]?.ordinal ?? 0);
    const selected = selectNewPage(
      window,
      need,
      interests,
      tail.reverse().map((r) => r.run_key),
    );
    await db.query(
      `UPDATE community.discover_queue_rows r SET ordinal=$4::bigint+s.n,delivered_at=$5 FROM
      unnest($2::text[],$3::text[]) WITH ORDINALITY AS s(type,id,n)
      WHERE queue_id=$1 AND content_type=s.type AND content_id=s.id AND ordinal IS NULL`,
      [
        queue,
        selected.map((r) => r.content_type),
        selected.map((r) => r.content_id),
        last,
        now,
      ],
    );
    for (const [index, row] of selected.entries()) {
      cards.push(live.get(rowKey(row))!);
      ordinals.push(last + index + 1);
    }
  }
  if (q.queue)
    await db.query(
      `UPDATE community.discover_queues SET last_used_at=GREATEST(last_used_at,$2),
    last_fill_at=CASE WHEN $3 THEN GREATEST(last_fill_at,$2) ELSE last_fill_at END,
    viewer_id=COALESCE(viewer_id,$4),continued=true WHERE id=$1`,
      [queue, now, fill, viewer],
    );
  const page: Omit<DiscoverQueuePage, "items"> = {
    queue,
    ...(issued ? { token: issued } : {}),
    ordinals,
    hasMore:
      replay.cards.length > q.pageSize ||
      (fill ? window.length : retained.length) > need,
    rankingVersion: Object.keys(interests).length ? "d1:tags" : "d1:open",
  };
  return { cards, page, sweep: !q.queue || visit };
}
