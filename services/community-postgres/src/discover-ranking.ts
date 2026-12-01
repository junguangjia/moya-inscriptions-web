import { createHash } from "node:crypto";
import type { DiscoverInterests } from "@moya/contracts";

export const discoverRules = Object.freeze({
  id: "d1",
  window: 240,
  reserve: 40,
  refill: 24,
  page: 12,
  visitMinutes: 10,
  freshDays: 14,
  freshCount: 3,
  roomEvery: 6,
  maximumRun: 2,
  hoursBeforeContinuation: 24,
  continuedDays: 14,
  cleanupRows: 5000,
  cleanupQueues: 20,
  tag: Math.log(2),
  clamp: Math.log(4),
  hotCap: Math.log(2),
  hotFactor: 0.5,
  hotHalfLife: 30,
  optionThreshold: 3,
});
export interface QueueCandidate {
  content_type: "work" | "catalog";
  content_id: string;
  author_id: string | null;
  first_published_at: Date | null;
  featured_order: number | null;
  fresh_at: Date | null;
  labels: DiscoverInterests & { calligrapher?: string[] };
  hot: number;
  noise: number;
  run_key: string | null;
}
export const rowKey = (
  r: Pick<QueueCandidate, "content_type" | "content_id">,
) => r.content_type + ":" + r.content_id;
export function queueNoise(queue: string, type: string, id: string) {
  const bits = createHash("sha256")
    .update(JSON.stringify([queue, type, id]))
    .digest()
    .readUIntBE(0, 6);
  return -Math.log(-Math.log((bits + 0.5) / 2 ** 48));
}
function compareText(a: string, b: string) {
  return a < b ? -1 : Number(a > b);
}
const admission = (r: QueueCandidate) => r.noise + r.hot;
const byAdmission = (a: QueueCandidate, b: QueueCandidate) =>
  admission(b) - admission(a) || compareText(rowKey(a), rowKey(b));

export function servingScore(
  item: QueueCandidate,
  interests: DiscoverInterests,
) {
  const matches = (["category", "era", "script"] as const).filter((d) =>
    interests[d]?.some((value) => item.labels[d]?.includes(value)),
  ).length;
  return Math.min(
    discoverRules.clamp,
    Math.max(-discoverRules.clamp, item.hot + matches * discoverRules.tag),
  );
}

/** Both the retained window and potential arrivals have current eligibility and features. */
export function fillWindow(
  all: QueueCandidate[],
  retained: ReadonlySet<string>,
  now: Date,
  lastFill: Date | null,
) {
  const { window: limit, reserve, freshCount, freshDays } = discoverRules;
  const sorted = [...all].sort(byAdmission);
  const selected = new Map<string, QueueCandidate>();
  const total = { work: 0, catalog: 0 },
    counts = { work: 0, catalog: 0 };
  for (const r of all) total[r.content_type]++;
  // Claims for the other kind have priority over any single-kind batch.
  function admit(r: QueueCandidate) {
    const key = rowKey(r),
      kind = r.content_type,
      other = kind === "work" ? "catalog" : "work";
    if (
      selected.has(key) ||
      selected.size >= limit ||
      counts[kind] >= limit - Math.min(reserve, total[other])
    )
      return false;
    selected.set(key, r);
    counts[kind]++;
    return true;
  }
  const featured = all
    .filter((r) => r.featured_order !== null)
    .sort((a, b) => a.featured_order! - b.featured_order!);
  const priorFresh = all
    .filter((r) => r.fresh_at !== null)
    .sort(
      (a, b) => Number(b.fresh_at) - Number(a.fresh_at) || byAdmission(a, b),
    );
  // Keep space for the current fill's new pins even when editorial selection is unlimited.
  const cutoff = now.getTime() - freshDays * 86400000;
  const recent = all
    .filter(
      (r) =>
        !retained.has(rowKey(r)) &&
        r.featured_order === null &&
        r.first_published_at !== null &&
        +r.first_published_at >= cutoff &&
        +r.first_published_at <= +now &&
        (!lastFill || +r.first_published_at > +lastFill),
    )
    .sort(
      (a, b) =>
        Number(b.first_published_at) - Number(a.first_published_at) ||
        compareText(rowKey(a), rowKey(b)),
    );
  const authors = new Set<string>();
  let pins = 0;
  for (const row of recent) {
    if (pins === freshCount) break;
    if (row.author_id && authors.has(row.author_id)) continue;
    if (admit(row)) {
      row.fresh_at = row.first_published_at;
      if (row.author_id) authors.add(row.author_id);
      pins++;
    }
  }
  for (const row of featured) admit(row);
  for (const row of priorFresh) admit(row);
  for (const row of sorted) if (retained.has(rowKey(row))) admit(row);
  for (const row of sorted) admit(row);
  return [...selected.values()];
}

export function selectNewPage(
  window: QueueCandidate[],
  need: number,
  interests: DiscoverInterests,
  preceding: (string | null)[],
) {
  const rows = [...window].sort(
    (a, b) =>
      (a.featured_order ?? Infinity) - (b.featured_order ?? Infinity) ||
      (b.fresh_at?.getTime() ?? -Infinity) -
        (a.fresh_at?.getTime() ?? -Infinity) ||
      servingScore(b, interests) +
        b.noise -
        (servingScore(a, interests) + a.noise) ||
      compareText(rowKey(a), rowKey(b)),
  );
  const count = Math.min(need, rows.length),
    quota = Math.floor(count / discoverRules.roomEvery);
  const remaining = {
    work: Math.min(quota, rows.filter((r) => r.content_type === "work").length),
    catalog: Math.min(
      quota,
      rows.filter((r) => r.content_type === "catalog").length,
    ),
  };
  const keys = [...preceding];
  const selected: QueueCandidate[] = [];
  while (selected.length < count) {
    const left = count - selected.length - 1;
    const allowed = (r: QueueCandidate) =>
      remaining[r.content_type === "work" ? "catalog" : "work"] <= left;
    const diverse = (r: QueueCandidate) =>
      !r.run_key || r.run_key !== keys.at(-1) || r.run_key !== keys.at(-2);
    let index = rows.findIndex((r) => allowed(r) && diverse(r));
    if (index < 0) index = rows.findIndex(allowed);
    const row = rows.splice(index, 1)[0]!;
    selected.push(row);
    keys.push(row.run_key);
    remaining[row.content_type] = Math.max(0, remaining[row.content_type] - 1);
  }
  return selected;
}
