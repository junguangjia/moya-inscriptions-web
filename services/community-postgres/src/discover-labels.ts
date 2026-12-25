import type { PoolClient } from "pg";
import type {
  DiscoverInterestOptions,
  DiscoverInterests,
  DiscoverQueueRequest,
} from "@moya/contracts";
import { timelineChapterSchema } from "@moya/contracts/schemas";
import { discoverRules as rules, rowKey } from "./discover-ranking.js";
import type { QueueCandidate } from "./discover-ranking.js";
import type { CardRow } from "./discovery-adapter.js";
import { rootPublic } from "./discussion-visibility.js";

type Labels = QueueCandidate["labels"];
const normalize = (s: string) => s.normalize("NFKC").trim();
const scriptBuckets: Record<string, string[]> = {
  隶书: [
    "隶书",
    "隶书；碑额篆书",
    "隶书（兼具篆楷笔意，书体尚待考证）",
    "汉代刻文含隶书；清代大字及题款另有书写层次",
    "隶楷",
    "篆书、隶书",
  ],
  楷书: ["楷书", "楷书；碑额篆书", "行楷书", "隶楷"],
  行书: [
    "行书",
    "行书；碑额篆书",
    "行书；馆方介绍亦称草书。",
    "碑额篆书；碑文行书（部分资料称行楷）",
    "行草书",
    "行楷书",
  ],
  草书: [
    "草书",
    "草书（圆笔为主，间用隶法）",
    "草书（第六幅《县户帖》正文）；旁有小楷释文",
    "行草书",
  ],
  篆书: ["篆书、隶书"],
};
const byToken = new Map<string, string[]>();
for (const [bucket, tokens] of Object.entries(scriptBuckets))
  for (const token of tokens) {
    const key = normalize(token);
    byToken.set(key, [...(byToken.get(key) ?? []), bucket]);
  }
const aliases: Record<string, string[]> = {
  行草: ["行书", "草书"],
  行楷: ["行书", "楷书"],
  隶楷: ["隶书", "楷书"],
  篆隶: ["篆书", "隶书"],
};
const dimensions = ["category", "script", "era"] as const;
const categories: Record<string, string> = {
  inscription: "碑刻",
  calligraphy: "书帖",
};
const known = {
  category: new Set(Object.keys(categories)),
  script: new Set(Object.keys(scriptBuckets)),
  era: new Set<string>(timelineChapterSchema.options),
};
const unique = (a: string[]) => [...new Set(a)];
export function effectiveInterests(
  q: Pick<DiscoverQueueRequest, "interests" | "personalization">,
) {
  const result: DiscoverInterests = {};
  if (q.personalization !== "off")
    for (const d of dimensions) {
      const values = unique(
        (q.interests?.[d] ?? []).filter((v) => known[d].has(v)),
      );
      if (values.length) result[d] = values;
    }
  return result;
}
type Metadata = Record<string, { state?: string; values?: unknown }>;
function metadataValues(meta: Metadata | undefined, key: string) {
  const field = meta?.[key];
  return field?.state === "VALUE" && Array.isArray(field.values)
    ? unique(
        field.values
          .filter((x): x is string => typeof x === "string")
          .map(normalize)
          .filter(Boolean),
      )
    : [];
}
interface Entry {
  entry_id: string;
  title: string;
  chapter: string;
  catalog_id: string | null;
}
interface Post {
  id: string;
  title: string;
  original_author: string | null;
  reference_title: string | null;
  entry_id: string | null;
}
export function resolveLabels(
  cards: readonly CardRow[],
  entries: Entry[],
  posts: Post[],
) {
  const catalog = new Map<string, Labels>(),
    linked = new Map<string, Entry>();
  const byEntry = new Map(entries.map((e) => [e.entry_id, e]));
  for (const e of entries)
    if (e.catalog_id && !linked.has(e.catalog_id)) linked.set(e.catalog_id, e);
  const artists = new Map<string, Set<string | null>>();
  const labels = new Map<string, Labels>();
  for (const card of cards) {
    if (card.content_type !== "catalog") continue;
    const chapter = linked.get(card.content_id)?.chapter;
    const scripts = metadataValues(
      card.filter_metadata as Metadata,
      "script",
    ).flatMap((s) => byToken.get(s) ?? []);
    const names = metadataValues(
      card.filter_metadata as Metadata,
      "calligrapher",
    );
    const item: Labels = {
      category: card.kind ? [card.kind] : [],
      script: unique(scripts),
      era: chapter ? [chapter] : [],
      calligrapher: names,
    };
    catalog.set(card.content_id, item);
    labels.set(rowKey(card), item);
    for (const name of names) {
      if (!artists.has(name)) artists.set(name, new Set());
      artists.get(name)!.add(chapter ?? null);
    }
  }
  const entryLabels = (e: Entry | undefined): Labels => {
    if (!e) return {};
    const inherited = e.catalog_id ? catalog.get(e.catalog_id) : undefined;
    return { ...inherited, era: [e.chapter] };
  };
  const titles = entries
    .map((entry) => ({
      entry,
      title: normalize(entry.title),
      length: [...normalize(entry.title)].length,
    }))
    .filter((e) => e.length >= 3);
  for (const post of posts) {
    const fields = [post.title, post.original_author, post.reference_title]
      .filter((s): s is string => !!s)
      .map(normalize);
    const matches = (token: string) => fields.some((s) => s.includes(token));
    const direct = entryLabels(byEntry.get(post.entry_id ?? ""));
    const names = [...artists.keys()].filter(
      (name) => [...name].length >= 2 && matches(name),
    );
    const matchesTitle = titles.filter((e) => matches(e.title));
    const longest = matchesTitle.reduce((n, e) => Math.max(n, e.length), 0);
    const best = matchesTitle.filter((e) => e.length === longest);
    const inferred = entryLabels(
      best.length === 1 ? best[0]!.entry : undefined,
    );
    const ambiguousEra = new Set(best.map((e) => e.entry.chapter)).size > 1;
    const chapters = new Set(names.flatMap((n) => [...artists.get(n)!]));
    const singleEra = chapters.size === 1 ? [...chapters][0] : null;
    const script = unique([
      ...Object.keys(scriptBuckets).filter(matches),
      ...Object.entries(aliases)
        .filter(([s]) => matches(s))
        .flatMap(([, v]) => v),
    ]);
    const choose = (...values: (string[] | undefined)[]) =>
      values.find((v) => v?.length) ?? [];
    labels.set("work:" + post.id, {
      category: choose(direct.category, inferred.category),
      script: choose(direct.script, script, inferred.script),
      era: choose(
        direct.era,
        inferred.era,
        !ambiguousEra && singleEra ? [singleEra] : [],
      ),
      calligrapher: choose(direct.calligrapher, inferred.calligrapher, names),
    });
  }
  return labels;
}

export async function readLabels(db: PoolClient, cards: CardRow[]) {
  const entries = (
    await db.query<Entry>(
      "SELECT entry_id,title,chapter,catalog_id FROM community.timeline_entries WHERE hidden_at IS NULL ORDER BY position,entry_id",
    )
  ).rows;
  const ids = cards
    .filter((c) => c.content_type === "work")
    .map((c) => c.content_id);
  const posts = ids.length
    ? (
        await db.query<Post>(
          `SELECT w.id,COALESCE(r.title,w.title) AS title,
 CASE WHEN r.authorship_kind IS NOT NULL THEN r.original_author END AS original_author,
 CASE WHEN r.authorship_kind IS NOT NULL THEN r.reference_title END AS reference_title,p.entry_id
 FROM community.works w LEFT JOIN community.work_revisions r ON r.id=w.public_revision_id
 LEFT JOIN community.timeline_entry_posts p ON p.work_id=w.id AND p.state='attached' WHERE w.id=ANY($1::text[])`,
          [ids],
        )
      ).rows
    : [];
  return resolveLabels(cards, entries, posts);
}
export function optionsFrom(
  labels: Map<string, Labels>,
): DiscoverInterestOptions {
  const options: DiscoverInterestOptions["options"] = [];
  for (const dimension of dimensions) {
    const counts = new Map<string, number>();
    for (const item of labels.values())
      for (const value of new Set(item[dimension]))
        counts.set(value, (counts.get(value) ?? 0) + 1);
    for (const [value, count] of [...counts]
      .filter(([, n]) => n >= rules.optionThreshold)
      .sort((a, b) => b[1] - a[1] || (a[0] < b[0] ? -1 : 1))) {
      options.push({
        dimension,
        value,
        count,
        label: dimension === "category" ? categories[value]! : value,
      });
    }
  }
  return { options };
}
export const hotScore = (engagement: number) =>
  Math.min(rules.hotCap, rules.hotFactor * Math.log1p(engagement));
export async function postHeat(db: PoolClient, ids: string[], now: Date) {
  const heat = new Map<string, number>();
  if (!ids.length) return heat;
  const events = await db.query<{ id: string; engagement: number }>(
    `WITH events AS (
 SELECT r.content_id AS id,r.user_id AS actor,r.created_at,1 AS weight FROM community.content_relations r
 WHERE r.content_type='work' AND r.content_id=ANY($1::text[]) AND r.relation IN ('like','favorite')
 UNION ALL SELECT c.catalog_id,c.author_id,c.created_at,2 FROM community.catalog_comments c
 WHERE c.target_type='work' AND c.catalog_id=ANY($1::text[]) AND c.thread_removed_at IS NULL AND c.author_deleted_at IS NULL AND c.moderation='visible' AND c.body_deleted_at IS NULL
 UNION ALL SELECT c.catalog_id,r.author_id,r.created_at,2 FROM community.catalog_comment_replies r JOIN community.catalog_comments c ON c.id=r.root_comment_id
 WHERE c.target_type='work' AND c.catalog_id=ANY($1::text[]) AND c.thread_removed_at IS NULL AND c.author_deleted_at IS NULL AND ${rootPublic}
 AND r.moderation='visible' AND r.body_deleted_at IS NULL AND r.author_deleted_at IS NULL)
 SELECT e.id,sum(e.weight*power(2::float8,-greatest(0,extract(epoch FROM ($2::timestamptz-e.created_at)))/86400/$3)) AS engagement
 FROM events e JOIN community.works w ON w.id=e.id AND w.author_id<>e.actor JOIN community.public_users u ON u.id=e.actor AND u.status='active' GROUP BY e.id`,
    [ids, now, rules.hotHalfLife],
  );
  for (const r of events.rows) heat.set(r.id, hotScore(Number(r.engagement)));
  return heat;
}
