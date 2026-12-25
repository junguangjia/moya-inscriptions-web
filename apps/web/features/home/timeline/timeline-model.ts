import {
  elapsedYears,
  formatYear,
  formatYearLines,
  formatYearRange,
} from "./timeline-format";

import type {
  TimelineChapter,
  TimelineEntry,
  TimelineManifest,
} from "@moya/contracts";

/*
 * The Home timeline as pure data: the chapter and era tables, the row list
 * built from API entries, per-layout row heights and every lookup the feed
 * needs. Nothing here reads the DOM; `timeline-feed.tsx` injects the text
 * measure.
 */

/** The contract's periods, with the span of start years each one takes. */
export interface TimelineChapterInfo {
  readonly chapter: TimelineChapter;
  readonly startYear: number;
  /** Open-ended only for 当代. */
  readonly endYear: number | null;
}

export const TIMELINE_CHAPTERS: readonly TimelineChapterInfo[] = [
  { chapter: "商", startYear: -1250, endYear: -1046 },
  { chapter: "西周", startYear: -1046, endYear: -771 },
  { chapter: "春秋", startYear: -770, endYear: -476 },
  { chapter: "战国", startYear: -475, endYear: -221 },
  { chapter: "秦", startYear: -221, endYear: -207 },
  { chapter: "西汉", startYear: -206, endYear: 23 },
  { chapter: "东汉", startYear: 25, endYear: 220 },
  { chapter: "三国", startYear: 220, endYear: 280 },
  { chapter: "两晋", startYear: 265, endYear: 420 },
  { chapter: "南北朝", startYear: 420, endYear: 589 },
  { chapter: "隋", startYear: 581, endYear: 618 },
  { chapter: "唐", startYear: 618, endYear: 907 },
  { chapter: "五代十国", startYear: 907, endYear: 979 },
  { chapter: "宋辽金夏", startYear: 960, endYear: 1279 },
  { chapter: "元", startYear: 1271, endYear: 1368 },
  { chapter: "明", startYear: 1368, endYear: 1644 },
  { chapter: "清", startYear: 1644, endYear: 1911 },
  { chapter: "民国", startYear: 1912, endYear: 1949 },
  { chapter: "当代", startYear: 1949, endYear: null },
];

/**
 * What one heading of the timeline stands for. Some chapters are periods that
 * hold several dynasties (宋辽金夏, 南北朝, 两晋, 三国, 五代十国, and 西汉 with
 * 新莽). The Owner asked on 2026-12-24 that each dynasty stand on its own: 金 is
 * 金, 宋 is 宋, 辽 is 辽. The page therefore splits those chapters by the row's
 * `polity`. The API, the database and the Admin keep the chapters.
 */
export type TimelineEra =
  | TimelineChapter
  | "新莽"
  | "曹魏"
  | "蜀汉"
  | "孙吴"
  | "西晋"
  | "东晋"
  | "十六国"
  | "高句丽"
  | "北魏"
  | "东魏"
  | "西魏"
  | "北齐"
  | "北周"
  | "南朝宋"
  | "南朝齐"
  | "南朝梁"
  | "南朝陈"
  | "五代"
  | "十国"
  | "辽"
  | "宋"
  | "高丽"
  | "西夏"
  | "金";

export interface TimelineEraInfo {
  readonly era: TimelineEra;
  readonly chapter: TimelineChapter;
  /** The era's head, its empty row, the 纪年 grid and the position bar. */
  readonly name: string;
  readonly startYear: number;
  /** Open-ended only for 当代. */
  readonly endYear: number | null;
  readonly note: string | null;
  /** The `polity` values the heading already says; a row names any other. */
  readonly own: readonly string[];
  /** Regimes that stand under this heading and are named on their rows. */
  readonly holds: readonly string[];
  /** A split chapter's own name: it takes the rows no dynasty of it claims. */
  readonly rest: boolean;
}

const eraInfo = (
  chapter: TimelineChapter,
  era: TimelineEra,
  startYear: number,
  endYear: number | null,
  {
    name = era,
    note = null,
    own = [],
    holds = [],
    rest = false,
  }: {
    readonly name?: string;
    readonly note?: string | null;
    readonly own?: readonly string[];
    readonly holds?: readonly string[];
    readonly rest?: boolean;
  } = {},
): TimelineEraInfo => ({
  era,
  chapter,
  name,
  startYear,
  endYear,
  note,
  own: [era, ...own],
  holds,
  rest,
});

/**
 * The chapters that hold several dynasties, in display order, which is the
 * Catalog's 时代 filter's; the years are the usual ones. Each list keeps the
 * chapter's own name as a `rest`: it takes a row whose `polity` names no
 * dynasty, and it shows only when there is such a row.
 */
const SPLIT_CHAPTERS: Partial<
  Record<TimelineChapter, readonly TimelineEraInfo[]>
> = {
  西汉: [
    eraInfo("西汉", "西汉", -206, 8, { own: ["汉"] }),
    eraInfo("西汉", "新莽", 9, 23, { own: ["新"] }),
  ],
  三国: [
    eraInfo("三国", "曹魏", 220, 265, { own: ["魏", "三国魏"] }),
    eraInfo("三国", "蜀汉", 221, 263, { own: ["蜀", "三国蜀"] }),
    eraInfo("三国", "孙吴", 222, 280, { own: ["吴", "东吴", "三国吴"] }),
    eraInfo("三国", "三国", 220, 280, { rest: true }),
  ],
  两晋: [
    eraInfo("两晋", "西晋", 265, 317),
    eraInfo("两晋", "东晋", 317, 420),
    eraInfo("两晋", "十六国", 304, 439, {
      holds: [
        "成汉",
        "前赵",
        "后赵",
        "冉魏",
        "前燕",
        "前凉",
        "前秦",
        "后秦",
        "后燕",
        "西燕",
        "西秦",
        "后凉",
        "南凉",
        "北凉",
        "南燕",
        "西凉",
        "胡夏",
        "北燕",
      ],
    }),
    eraInfo("两晋", "高句丽", -37, 668),
    eraInfo("两晋", "两晋", 265, 420, { own: ["晋"], rest: true }),
  ],
  南北朝: [
    eraInfo("南北朝", "北魏", 386, 534),
    eraInfo("南北朝", "东魏", 534, 550),
    eraInfo("南北朝", "西魏", 535, 556),
    eraInfo("南北朝", "北齐", 550, 577),
    eraInfo("南北朝", "北周", 557, 581),
    eraInfo("南北朝", "南朝宋", 420, 479, { own: ["刘宋"] }),
    eraInfo("南北朝", "南朝齐", 479, 502, { own: ["南齐"] }),
    eraInfo("南北朝", "南朝梁", 502, 557, { own: ["梁", "南梁"] }),
    eraInfo("南北朝", "南朝陈", 557, 589, { own: ["陈", "南陈"] }),
    eraInfo("南北朝", "南北朝", 420, 589, { rest: true }),
  ],
  五代十国: [
    eraInfo("五代十国", "五代", 907, 960, {
      holds: ["后梁", "后唐", "后晋", "后汉", "后周"],
    }),
    eraInfo("五代十国", "十国", 902, 979, {
      holds: [
        "杨吴",
        "吴",
        "前蜀",
        "吴越",
        "闽",
        "马楚",
        "楚",
        "南汉",
        "荆南",
        "后蜀",
        "南唐",
        "北汉",
      ],
    }),
    eraInfo("五代十国", "五代十国", 907, 979, { rest: true }),
  ],
  宋辽金夏: [
    eraInfo("宋辽金夏", "辽", 907, 1125),
    eraInfo("宋辽金夏", "宋", 960, 1279, {
      own: ["北宋", "南宋"],
      holds: ["大理国"],
    }),
    eraInfo("宋辽金夏", "高丽", 918, 1392),
    eraInfo("宋辽金夏", "宋辽金夏", 960, 1279, { rest: true }),
    eraInfo("宋辽金夏", "西夏", 1038, 1227),
    eraInfo("宋辽金夏", "金", 1115, 1234),
  ],
};

/** The chapters that are one dynasty, where they need more than their name. */
const WHOLE_CHAPTERS: Partial<
  Record<TimelineChapter, Parameters<typeof eraInfo>[4]>
> = {
  商: { name: "晚商", note: "甲骨文与金文并见" },
  西周: { note: "金文鼎盛" },
  东汉: { own: ["汉"] },
  元: { holds: ["蒙古", "大蒙古国"] },
};

/** Every heading the page can show, in display order. */
export const TIMELINE_ERAS: readonly TimelineEraInfo[] =
  TIMELINE_CHAPTERS.flatMap(
    ({ chapter, startYear, endYear }) =>
      SPLIT_CHAPTERS[chapter] ?? [
        eraInfo(chapter, chapter, startYear, endYear, WHOLE_CHAPTERS[chapter]),
      ],
  );

const eraInfoByName = new Map(TIMELINE_ERAS.map((info) => [info.era, info]));

export const timelineEraInfo = (era: TimelineEra): TimelineEraInfo =>
  eraInfoByName.get(era)!;

const erasOfChapter = (chapter: TimelineChapter): readonly TimelineEraInfo[] =>
  SPLIT_CHAPTERS[chapter] ?? [timelineEraInfo(chapter)];

type YearSpan = Pick<TimelineChapterInfo, "startYear" | "endYear">;

/** More than a shared border year: 秦 begins as 战国 ends, and 明 ends as 清 begins. */
const spansOverlap = (a: YearSpan, b: YearSpan): boolean =>
  a.startYear < (b.endYear ?? Number.POSITIVE_INFINITY) &&
  b.startYear < (a.endYear ?? Number.POSITIVE_INFINITY);

const chapterSpans = new Map(
  TIMELINE_CHAPTERS.map((info) => [info.chapter, info]),
);

/**
 * The heading an entry stands under: the dynasty its `polity` names. The
 * entry's chapter comes first, since two periods can share a name (吴, 汉).
 * A dynasty crosses a chapter's border, and the chapter follows a row's year
 * (辽 in 942 is filed under 五代十国, 北凉 in 高昌 under 南北朝), so a dynasty
 * of another chapter counts where its years overlap the entry's chapter. Any
 * other entry stays under its chapter's own name: a 明 text recut under 清.
 */
export const timelineEraOf = ({
  chapter,
  polity,
}: Pick<TimelineEntry, "chapter" | "polity">): TimelineEra => {
  if (polity === null) return chapter;
  const named = ({ own, holds }: TimelineEraInfo) =>
    own.includes(polity) || holds.includes(polity);
  const found =
    erasOfChapter(chapter).find(named) ??
    TIMELINE_ERAS.find(
      (info) => named(info) && spansOverlap(info, chapterSpans.get(chapter)!),
    );
  return found?.era ?? chapter;
};

/**
 * timeline-fast-load-v1: what the home page brings of the list, so that the
 * feed opens on its first rows: the manifest, and the rows of the beginning
 * (none when no heading is surely whole, every row when there is one part).
 */
export interface TimelineStart {
  readonly manifest: TimelineManifest;
  readonly entries: readonly TimelineEntry[];
}

/**
 * The first headings, in display order, that take no row from beyond the
 * manifest's first part. A heading takes the rows of its own chapter and, by
 * `timelineEraOf`, of any chapter its years overlap, so all of those must end
 * before the second part begins. The first heading that may still grow ends
 * the beginning, held or not: nothing is ever added above a row shown early.
 */
export const closedTimelineEras = (
  manifest: TimelineManifest,
): ReadonlySet<TimelineEra> => {
  const next = manifest.parts[1]?.fromYear;
  const closed = new Set<TimelineEra>();
  for (const info of TIMELINE_ERAS) {
    const grows =
      next !== undefined &&
      TIMELINE_CHAPTERS.some(
        (span) =>
          (span.endYear ?? Number.POSITIVE_INFINITY) >= next &&
          (span.chapter === info.chapter || spansOverlap(info, span)),
      );
    if (grows) break;
    closed.add(info.era);
  }
  return closed;
};

/** The beginning of a list, from its manifest and its first part's rows. */
export const timelineStartOf = (
  manifest: TimelineManifest,
  firstPart: readonly TimelineEntry[],
): TimelineStart => {
  const closed = closedTimelineEras(manifest);
  return {
    manifest,
    entries: firstPart.filter((entry) => closed.has(timelineEraOf(entry))),
  };
};

/**
 * The regime a row names itself, or null when its heading or its date already
 * says it: 前秦 under 十六国, 后周 under 五代, 大理国 under 宋, 吐蕃 under 唐.
 */
export const timelineEntryRegime = (entry: TimelineEntry): string | null => {
  const { polity, dateLabel } = entry;
  if (polity === null || dateLabel?.includes(polity)) return null;
  return timelineEraInfo(timelineEraOf(entry)).own.includes(polity)
    ? null
    : polity;
};

export const TIMELINE_RAIL: readonly {
  readonly glyph: string;
  readonly eras: readonly TimelineEra[];
}[] = [
  { glyph: "商", eras: ["商"] },
  { glyph: "周", eras: ["西周"] },
  { glyph: "春", eras: ["春秋"] },
  { glyph: "战", eras: ["战国"] },
  { glyph: "秦", eras: ["秦"] },
  { glyph: "汉", eras: ["西汉", "新莽", "东汉"] },
  { glyph: "三", eras: ["曹魏", "蜀汉", "孙吴", "三国"] },
  { glyph: "晋", eras: ["西晋", "东晋", "十六国", "高句丽", "两晋"] },
  { glyph: "北", eras: ["北魏", "东魏", "西魏", "北齐", "北周"] },
  { glyph: "南", eras: ["南朝宋", "南朝齐", "南朝梁", "南朝陈", "南北朝"] },
  { glyph: "隋", eras: ["隋"] },
  { glyph: "唐", eras: ["唐"] },
  { glyph: "五", eras: ["五代", "十国", "五代十国"] },
  { glyph: "辽", eras: ["辽"] },
  { glyph: "宋", eras: ["宋", "高丽", "宋辽金夏"] },
  { glyph: "夏", eras: ["西夏"] },
  { glyph: "金", eras: ["金"] },
  { glyph: "元", eras: ["元"] },
  { glyph: "明", eras: ["明"] },
  { glyph: "清", eras: ["清"] },
  { glyph: "民", eras: ["民国"] },
  { glyph: "今", eras: ["当代"] },
];

/** The final 今 row and the right end of the 总尺. */
export const TIMELINE_NOW_YEAR = new Date().getFullYear();
const SCALE_START_YEAR = -1250;
const GROUP_FOLD_MINIMUM = 3;
const GAP_MINIMUM_YEARS = 20;
const GROUP_SUMMARY_LENGTH = 40;

export type TimelineMark = "dot" | "bar" | "multi" | "ring" | "none";

interface RowBase {
  /** React identity; stable while a group opens and closes. */
  readonly key: string;
  readonly era: TimelineEra;
}

export type TimelineEntryRow = RowBase & {
  readonly kind: "entry";
  readonly entry: TimelineEntry;
  /** Null under 年代不详, where a row has no place on the axis. */
  readonly year: number | null;
  /** Null when an earlier row of this year already printed the same text. */
  readonly yearLines: readonly string[] | null;
  readonly mark: TimelineMark;
};

export type TimelineGroupRow = RowBase & {
  readonly kind: "group";
  readonly groupKey: string;
  readonly title: string;
  readonly summary: string;
  readonly entries: readonly TimelineEntry[];
  /** Both null under 年代不详. */
  readonly year: number | null;
  readonly endYear: number | null;
  readonly yearLines: readonly string[] | null;
  readonly mark: TimelineMark;
  readonly expanded: boolean;
  /** A measured height belongs to one state of the group. */
  readonly sizeKey: string;
};

export type TimelineRow =
  | (RowBase & { readonly kind: "head" })
  | (RowBase & { readonly kind: "empty" })
  | (RowBase & { readonly kind: "marker" })
  | TimelineEntryRow
  | TimelineGroupRow
  | (RowBase & { readonly kind: "gap"; readonly years: number })
  /** The small 年代不详 heading over an era's off-axis rows. */
  | (RowBase & { readonly kind: "undated" });

export interface TimelineIndex {
  readonly onAxis: ReadonlyMap<TimelineEra, readonly TimelineEntry[]>;
  /** Rows dated only by their dynasty or polity. */
  readonly offAxis: ReadonlyMap<TimelineEra, readonly TimelineEntry[]>;
  readonly counts: ReadonlyMap<TimelineEra, number>;
}

export const buildTimelineIndex = (
  entries: readonly TimelineEntry[],
): TimelineIndex => {
  const onAxis = new Map<TimelineEra, TimelineEntry[]>();
  const offAxis = new Map<TimelineEra, TimelineEntry[]>();
  const counts = new Map<TimelineEra, number>();
  // The API orders by (startYear, position, id); a stable sort keeps that.
  for (const entry of [...entries].sort((a, b) => a.startYear - b.startYear)) {
    const list = entry.onAxis ? onAxis : offAxis;
    const era = timelineEraOf(entry);
    const bucket = list.get(era);
    if (bucket) bucket.push(entry);
    else list.set(era, [entry]);
    counts.set(era, (counts.get(era) ?? 0) + 1);
  }
  return { onAxis, offAxis, counts };
};

/**
 * The headings a list shows, in display order: every era with rows, and a
 * chapter without a single row once, under its own name. With `closed`, only
 * the list's beginning is here, and nothing stands for the rest of it.
 */
export const listedTimelineEras = (
  index: TimelineIndex,
  closed?: ReadonlySet<TimelineEra>,
): readonly TimelineEraInfo[] =>
  TIMELINE_CHAPTERS.flatMap(({ chapter }) => {
    const held = erasOfChapter(chapter).filter(({ era }) =>
      index.counts.has(era),
    );
    return held.length === 0 ? [timelineEraInfo(chapter)] : held;
  }).filter(({ era }) => closed?.has(era) ?? true);

const entryMark = (entry: TimelineEntry): TimelineMark => {
  if (entry.disputed) return "ring";
  if (entry.precision === "year") return "dot";
  return entry.precision === "multi" ? "multi" : "bar";
};

type TimelineFoldItem =
  | { readonly type: "entry"; readonly entry: TimelineEntry }
  | {
      readonly type: "group";
      readonly groupKey: string;
      readonly title: string;
      readonly entries: readonly TimelineEntry[];
    };

/** Folds a group of three or more where its first member stands. */
export const foldTimelineGroups = (
  entries: readonly TimelineEntry[],
  scope: string,
): readonly TimelineFoldItem[] => {
  const members = new Map<string, TimelineEntry[]>();
  for (const entry of entries) {
    if (entry.groupId === null) continue;
    const list = members.get(entry.groupId);
    if (list) list.push(entry);
    else members.set(entry.groupId, [entry]);
  }
  const emitted = new Set<string>();
  const items: TimelineFoldItem[] = [];
  for (const entry of entries) {
    const group =
      entry.groupId === null ? undefined : members.get(entry.groupId);
    if (
      entry.groupId === null ||
      group === undefined ||
      group.length < GROUP_FOLD_MINIMUM
    ) {
      items.push({ type: "entry", entry });
      continue;
    }
    if (emitted.has(entry.groupId)) continue;
    emitted.add(entry.groupId);
    items.push({
      type: "group",
      groupKey: `${scope}:${entry.groupId}`,
      title: entry.groupTitle ?? entry.title,
      entries: group,
    });
  }
  return items;
};

const itemYear = (item: TimelineFoldItem): number =>
  item.type === "entry" ? item.entry.startYear : item.entries[0]!.startYear;

const itemRank = (item: TimelineFoldItem): number => {
  if (item.type === "group") return 1;
  return item.entry.media === null ? 2 : 0;
};

const groupSummary = (entries: readonly TimelineEntry[]): string => {
  const names: string[] = [];
  let length = 0;
  for (const { title } of entries) {
    if (names.length > 0 && length + title.length > GROUP_SUMMARY_LENGTH) break;
    names.push(title);
    length += title.length + 1;
  }
  const text = names.join("、");
  return names.length < entries.length ? `${text}……` : text;
};

const pushYearCluster = (
  rows: TimelineRow[],
  era: TimelineEra,
  year: number,
  cluster: readonly TimelineFoldItem[],
  expanded: ReadonlySet<string>,
) => {
  // Every item of a year shows; only a group folds (Owner, 2026-11-07).
  // Array.prototype.sort is stable: equal ranks keep the API's position order.
  const ordered = [...cluster].sort((a, b) => itemRank(a) - itemRank(b));
  const printed = new Set<string>();
  const yearText = (start: number, end: number) => {
    const label = formatYearRange(start, end);
    if (printed.has(label)) return null;
    printed.add(label);
    return formatYearLines(start, end);
  };
  for (const item of ordered) {
    if (item.type === "entry") {
      const { entry } = item;
      const yearLines = yearText(entry.startYear, entry.endYear);
      rows.push({
        kind: "entry",
        key: `entry:${entry.id}`,
        era,
        entry,
        year,
        yearLines,
        // A repeated year stays unmarked; a dispute still reads at its row.
        mark: yearLines === null && !entry.disputed ? "none" : entryMark(entry),
      });
      continue;
    }
    const endYear = Math.max(...item.entries.map((entry) => entry.endYear));
    const yearLines = yearText(year, endYear);
    const isExpanded = expanded.has(item.groupKey);
    const key = `group:${item.groupKey}`;
    rows.push({
      kind: "group",
      key,
      sizeKey: isExpanded ? `${key}:open` : key,
      era,
      groupKey: item.groupKey,
      title: item.title,
      summary: groupSummary(item.entries),
      entries: item.entries,
      year,
      endYear,
      yearLines,
      mark: yearLines === null ? "none" : endYear === year ? "dot" : "bar",
      expanded: isExpanded,
    });
  }
};

/**
 * 年代不详: every off-axis row shows, in the index's order, with no year and
 * no mark; a group folds exactly as on the axis (Owner, 2026-11-07). Entry
 * keys name the entry, which sits in one bucket only, and group keys carry
 * their own scope, so neither meets an axis key.
 */
const pushUndated = (
  rows: TimelineRow[],
  era: TimelineEra,
  entries: readonly TimelineEntry[],
  expanded: ReadonlySet<string>,
) => {
  rows.push({ kind: "undated", key: `undated:${era}`, era });
  for (const item of foldTimelineGroups(entries, `undated:${era}`)) {
    if (item.type === "entry") {
      rows.push({
        kind: "entry",
        key: `entry:${item.entry.id}`,
        era,
        entry: item.entry,
        year: null,
        yearLines: null,
        mark: "none",
      });
      continue;
    }
    const isExpanded = expanded.has(item.groupKey);
    const key = `group:${item.groupKey}`;
    rows.push({
      kind: "group",
      key,
      sizeKey: isExpanded ? `${key}:open` : key,
      era,
      groupKey: item.groupKey,
      title: item.title,
      summary: groupSummary(item.entries),
      entries: item.entries,
      year: null,
      endYear: null,
      yearLines: null,
      mark: "none",
      expanded: isExpanded,
    });
  }
};

/**
 * Every row in display order. `expanded` holds the opened group keys; a row's
 * position only ever depends on earlier rows, so the rows of the beginning
 * (`closed`) are the first rows of the whole list.
 */
export const buildTimelineRows = (
  index: TimelineIndex,
  expanded: ReadonlySet<string> = new Set(),
  closed?: ReadonlySet<TimelineEra>,
): readonly TimelineRow[] => {
  const rows: TimelineRow[] = [];
  for (const { era } of listedTimelineEras(index, closed)) {
    const axis = index.onAxis.get(era) ?? [];
    const offAxis = index.offAxis.get(era) ?? [];
    if (axis.length === 0 && offAxis.length === 0)
      rows.push({ kind: "empty", key: `empty:${era}`, era });
    else {
      rows.push({ kind: "head", key: `head:${era}`, era });
      const clusters = new Map<number, TimelineFoldItem[]>();
      for (const item of foldTimelineGroups(axis, `axis:${era}`)) {
        const year = itemYear(item);
        const cluster = clusters.get(year);
        if (cluster) cluster.push(item);
        else clusters.set(year, [item]);
      }
      let previousYear: number | null = null;
      for (const [year, cluster] of clusters) {
        if (previousYear !== null) {
          const years = elapsedYears(previousYear, year);
          if (years >= GAP_MINIMUM_YEARS)
            rows.push({
              kind: "gap",
              key: `gap:${era}:${year}`,
              era,
              years,
            });
        }
        pushYearCluster(rows, era, year, cluster, expanded);
        previousYear = year;
      }
      if (offAxis.length > 0) pushUndated(rows, era, offAxis, expanded);
    }
    if (era === "当代") rows.push({ kind: "marker", key: "marker:now", era });
  }
  return rows;
};

export const timelineEntryTag = (
  entry: TimelineEntry,
): { readonly kind: "disputed" | "multi"; readonly text: string } | null => {
  if (entry.disputed) return { kind: "disputed", text: "异说" };
  return entry.precision === "multi" ? { kind: "multi", text: "多期" } : null;
};

export type TimelineRowLayout = "phone" | "tablet" | "wide";

/**
 * timeline-posts-v1: 「N 篇帖子」 for a row with posts, null for none (a row
 * never says it has none).
 */
export const timelinePostCountText = (count: number): string | null =>
  Number.isInteger(count) && count > 0 ? `${count} 篇帖子` : null;

/**
 * Phone meta carries the columns tablet and wide print on their own. A phone
 * row with posts ends on their count instead of 保管 (Figma C2), so the meta
 * stays one line; tablet and wide print the count after the name. A regime
 * the heading does not name comes first.
 */
export const timelineEntryMeta = (
  entry: TimelineEntry,
  layout: TimelineRowLayout,
  postCount = 0,
): string =>
  (layout === "phone"
    ? [
        timelineEntryRegime(entry),
        entry.dateLabel,
        entry.province,
        timelinePostCountText(postCount) ?? entry.holder,
      ]
    : [timelineEntryRegime(entry), entry.dateLabel]
  )
    .filter((part) => part !== null)
    .join(" · ");

/** The 年代 row of a card: absent when a dynasty-level entry has no label. */
export const timelineEntryDate = (entry: TimelineEntry): string | null => {
  // A dynasty-only entry states its polity, not a span it does not claim.
  const years =
    entry.precision !== "dynasty"
      ? formatYearRange(entry.startYear, entry.endYear)
      : entry.dateLabel === null
        ? entry.polity
        : null;
  const parts = [years, entry.dateLabel].filter((part) => part !== null);
  return parts.length === 0 ? null : parts.join(" · ");
};

export interface TimelinePosition {
  readonly era: TimelineEra;
  readonly name: string;
  /** Null only for an era that has a head and no on-axis row. */
  readonly yearText: string | null;
  /** The position bar text. */
  readonly label: string;
  /** The year this position writes to the URL; null keeps the last one. */
  readonly year: number | null;
}

/** The heading over an era's off-axis rows, and what they read as. */
export const TIMELINE_UNDATED_TEXT = "年代不详";

/** A 年代不详 row has no year to write: the URL keeps the last one. */
const undatedPosition = (era: TimelineEra): TimelinePosition => {
  const { name } = timelineEraInfo(era);
  return {
    era,
    name,
    yearText: TIMELINE_UNDATED_TEXT,
    label: `${name} · ${TIMELINE_UNDATED_TEXT}`,
    year: null,
  };
};

const positionOf = (row: TimelineRow): TimelinePosition | null => {
  const info = timelineEraInfo(row.era);
  const at = (name: string, year: number, urlYear: number | null) => ({
    era: row.era,
    name,
    yearText: formatYear(year),
    label: `${formatYear(year)} · ${name}`,
    year: urlYear,
  });
  switch (row.kind) {
    case "entry":
      return row.year === null
        ? undatedPosition(row.era)
        : at(row.entry.polity ?? info.name, row.year, row.year);
    case "group":
      return row.year === null
        ? undatedPosition(row.era)
        : at(row.entries[0]!.polity ?? info.name, row.year, row.year);
    case "empty":
      return at(info.name, info.startYear, null);
    case "marker":
      return at("今", TIMELINE_NOW_YEAR, null);
    case "undated":
      return undatedPosition(row.era);
    default:
      return null;
  }
};

/** What the position bar and the rail bubble read for a row at the top. */
export const timelinePositionAt = (
  rows: readonly TimelineRow[],
  index: number,
): TimelinePosition | null => {
  const row = rows[index];
  if (row === undefined) return null;
  const own = positionOf(row);
  if (own !== null) return own;
  // A head or a gap reads as the row it introduces; a head over 年代不详
  // alone reads as its era.
  for (let at = index + 1; at < rows.length; at += 1) {
    const candidate = rows[at]!;
    if (candidate.era !== row.era || candidate.kind === "undated") break;
    const position = positionOf(candidate);
    if (position !== null) return position;
  }
  const info = timelineEraInfo(row.era);
  return {
    era: row.era,
    name: info.name,
    yearText: null,
    label: info.name,
    year: null,
  };
};

export interface TimelineRailCell {
  readonly glyph: string;
  /** The names of the eras the cell shows, for a screen reader. */
  readonly label: string;
  /** The cell's eras that have a heading in `rows`, in display order. */
  readonly eras: readonly TimelineEra[];
  readonly count: number;
  readonly firstRow: number;
  /** One past the last row of the cell. */
  readonly endRow: number;
  /**
   * timeline-fast-load-v1: the list's beginning does not say yet whether the
   * cell has rows. Nearly every cell does, so it looks and answers as if.
   */
  readonly waits: boolean;
}

/** The rail's cells partition the rows; a cell without a heading has none. */
export const buildRailCells = (
  index: TimelineIndex,
  rows: readonly TimelineRow[],
  closed?: ReadonlySet<TimelineEra>,
): readonly TimelineRailCell[] => {
  const end = new Map<TimelineEra, number>();
  rows.forEach((row, at) => end.set(row.era, at + 1));
  let firstRow = 0;
  return TIMELINE_RAIL.map((cell) => {
    const eras = cell.eras.filter((era) => end.has(era));
    const from = firstRow;
    firstRow = eras.length === 0 ? from : end.get(eras.at(-1)!)!;
    return {
      glyph: cell.glyph,
      eras,
      label: (eras.length === 0 ? cell.eras.slice(0, 1) : eras)
        .map((era) => timelineEraInfo(era).name)
        .join("、"),
      count: eras.reduce(
        (total, era) => total + (index.counts.get(era) ?? 0),
        0,
      ),
      firstRow: from,
      endRow: firstRow,
      waits: closed !== undefined && !cell.eras.every((era) => closed.has(era)),
    };
  });
};

export const railCellIndexOfEra = (era: TimelineEra): number =>
  TIMELINE_RAIL.findIndex(({ eras }) => eras.includes(era));

/** The row a finger selects at `fraction` (0 to 1) down a rail cell. */
export const railRowAt = (
  cell: Pick<TimelineRailCell, "firstRow" | "endRow">,
  fraction: number,
): number => {
  const span = cell.endRow - cell.firstRow;
  if (span <= 0) return cell.firstRow;
  return Math.min(
    cell.endRow - 1,
    cell.firstRow + Math.floor(Math.max(0, fraction) * span),
  );
};

type TimelineDatedRow = (TimelineEntryRow | TimelineGroupRow) & {
  readonly year: number;
};

/** A row on the axis; 年代不详 rows have no year to land on. */
const isYearRow = (row: TimelineRow): row is TimelineDatedRow =>
  (row.kind === "entry" || row.kind === "group") && row.year !== null;

/**
 * The year the 时代尺 and 纪年 markers stand at while `position` (the row at
 * `index`) is at the top: its own year, an era's start for a row that writes
 * none, and under 年代不详 the era's last on-axis year (its end when it has
 * none), so the marker does not jump back to the era's start while the URL
 * keeps the last year it wrote.
 */
export const timelineMarkerYear = (
  rows: readonly TimelineRow[],
  index: number,
  position: TimelinePosition | null,
): number | null => {
  if (position === null) return null;
  if (position.year !== null) return position.year;
  const info = timelineEraInfo(position.era);
  if (position.yearText !== TIMELINE_UNDATED_TEXT) return info.startYear;
  for (let at = Math.min(index, rows.length - 1); at >= 0; at -= 1) {
    const row = rows[at]!;
    if (row.era !== position.era) break;
    if (isYearRow(row)) return row.year;
  }
  return info.endYear ?? TIMELINE_NOW_YEAR;
};

/**
 * The row of `year`, or of the next year that has one. Eras overlap (辽, 宋 and
 * 金), so the nearest later year wins over the first in display order.
 */
export const rowIndexForYear = (
  rows: readonly TimelineRow[],
  year: number,
): number => {
  let best = -1;
  let bestYear = Number.POSITIVE_INFINITY;
  let last = -1;
  rows.forEach((row, at) => {
    if (!isYearRow(row)) return;
    last = at;
    if (row.year >= year && row.year < bestYear) {
      best = at;
      bestYear = row.year;
    }
  });
  if (best >= 0) return best;
  return last >= 0 ? last : Math.max(0, rows.length - 1);
};

export const rowIndexForEra = (
  rows: readonly TimelineRow[],
  era: TimelineEra,
): number => {
  const at = rows.findIndex((row) => row.era === era);
  return at < 0 ? 0 : at;
};

/** A reign choice lands on its own era even when another shares the year. */
export const rowIndexInEra = (
  rows: readonly TimelineRow[],
  era: TimelineEra,
  year: number,
): number => {
  const at = rows.findIndex(
    (row) => row.era === era && isYearRow(row) && row.year >= year,
  );
  return at < 0 ? rowIndexForEra(rows, era) : at;
};

export interface TimelineReignMatch {
  readonly era: TimelineEra;
  readonly year: number;
  readonly polity: string | null;
  readonly dateLabel: string;
}

/** The first on-axis entry of each era whose dateLabel starts with `query`. */
export const lookupReign = (
  index: TimelineIndex,
  query: string,
): readonly TimelineReignMatch[] => {
  const title = query.trim();
  if (title === "") return [];
  const matches: TimelineReignMatch[] = [];
  for (const { era } of TIMELINE_ERAS) {
    const entry = index.onAxis
      .get(era)
      ?.find(({ dateLabel }) => dateLabel?.startsWith(title));
    if (entry?.dateLabel)
      matches.push({
        era,
        year: entry.startYear,
        polity: entry.polity,
        dateLabel: entry.dateLabel,
      });
  }
  return matches;
};

const SCALE_SPAN_YEARS = TIMELINE_NOW_YEAR - SCALE_START_YEAR;
const BAR_BUCKET_YEARS = 25;
const BAR_MAX_HEIGHT = 32;
const BAR_MIN_HEIGHT = 2;

/** A year's place on the true-scale 总尺, 0 to 1. */
export const timelineYearFraction = (year: number): number =>
  Math.min(1, Math.max(0, (year - SCALE_START_YEAR) / SCALE_SPAN_YEARS));

export interface TimelineYearBar {
  readonly fraction: number;
  readonly width: number;
  readonly height: number;
}

export const buildYearBars = (
  index: TimelineIndex,
): readonly TimelineYearBar[] => {
  const buckets = new Map<number, number>();
  for (const entries of index.onAxis.values())
    for (const { startYear } of entries) {
      const bucket = Math.floor(
        (startYear - SCALE_START_YEAR) / BAR_BUCKET_YEARS,
      );
      buckets.set(bucket, (buckets.get(bucket) ?? 0) + 1);
    }
  const largest = Math.max(1, ...buckets.values());
  return [...buckets]
    .sort(([a], [b]) => a - b)
    .map(([bucket, count]) => ({
      fraction: (bucket * BAR_BUCKET_YEARS) / SCALE_SPAN_YEARS,
      width: BAR_BUCKET_YEARS / SCALE_SPAN_YEARS,
      height: Math.max(
        BAR_MIN_HEIGHT,
        Math.round((count / largest) * BAR_MAX_HEIGHT),
      ),
    }));
};

export interface TimelineChapterSegment {
  readonly chapter: TimelineChapter;
  readonly from: number;
  readonly to: number;
}

/**
 * Chapters that hold entries, proportional to their years on the 总尺. The
 * strip carries no names and keeps the periods, which hardly overlap; the
 * eras inside one do.
 */
export const buildChapterSegments = (
  index: TimelineIndex,
): readonly TimelineChapterSegment[] => {
  const held = new Set(
    [...index.counts.keys()].map((era) => timelineEraInfo(era).chapter),
  );
  return TIMELINE_CHAPTERS.filter(({ chapter }) => held.has(chapter)).map(
    ({ chapter, startYear, endYear }) => ({
      chapter,
      from: timelineYearFraction(startYear),
      to: timelineYearFraction(endYear ?? TIMELINE_NOW_YEAR),
    }),
  );
};

export type TimelineTextStyle = "title" | "groupTitle" | "meta" | "column";

/** Width in CSS pixels of a text in one of the row's type styles. */
export type TimelineTextMeasure = (
  text: string,
  style: TimelineTextStyle,
) => number;

export const TIMELINE_TEXT_SIZES: Readonly<Record<TimelineTextStyle, number>> =
  {
    title: 16,
    groupTitle: 15,
    meta: 12,
    column: 13,
  };

/** The character estimate used when no canvas can measure. */
export const estimateTextWidth: TimelineTextMeasure = (text, style) => {
  let units = 0;
  for (const character of text)
    units += (character.codePointAt(0) ?? 0) < 0x2e80 ? 0.55 : 1;
  return units * TIMELINE_TEXT_SIZES[style];
};

/** Anything but Han characters, kana, full-width punctuation and forms. */
const NOT_FULL_WIDTH =
  /[^\p{Script=Han}\u3000-\u3029\u3041-\u3096\u30a1-\u30fe\uff01-\uff60]+/gu;

/**
 * timeline-fast-load-v1: a measure that asks `widthOf` for few texts. A text is
 * as wide as its full-width characters, each like any one Han character, and
 * the runs of others between them: a middle dot in its spaces, a quotation
 * mark, a year. Both recur, so some twenty widths answer for thousands of
 * texts. On the public list's texts that is the width of the whole text in
 * Chromium, WebKit and Firefox, but for 〇 in WebKit's interface font (0.8 px).
 * A drawn row corrects its own height in any case.
 */
export const measureByRuns = (
  widthOf: TimelineTextMeasure,
): TimelineTextMeasure => {
  const widths = new Map<string, number>();
  const widthOnce: TimelineTextMeasure = (text, style) => {
    const key = `${style}\n${text}`;
    const known = widths.get(key);
    if (known !== undefined) return known;
    const width = widthOf(text, style);
    widths.set(key, width);
    return width;
  };
  return (text, style) => {
    const others = text.match(NOT_FULL_WIDTH) ?? [];
    const fullWidth = [...text].length - [...others.join("")].length;
    return others.reduce(
      (sum, run) => sum + widthOnce(run, style),
      fullWidth * widthOnce("永", style),
    );
  };
};

/*
 * Phone: start 16 | year 44 | slot 18 | content | end 44 (8 plus the 36 rail).
 * Tablet: start 16 | year 56 | slot 24 | name | 地点 120 | 保管 150 | end 60
 * (16 plus the 44 rail), and the name column keeps 16 of its own on the right.
 * Wide: the list is the table, so year 56 | slot 24 | name | 地点 | 保管 with
 * nothing outside them; a PC window just over 896 px narrows the two columns.
 */
const PHONE_CHROME = 16 + 44 + 18 + 44;
const TABLET_CHROME = 16 + 56 + 24 + 60;
const WIDE_CHROME = 56 + 24;
const NAME_END = 16;
/** Below this a wide table cannot hold a 200 px name beside 120 and 150. */
const WIDE_FULL_COLUMNS_WIDTH = WIDE_CHROME + 200 + NAME_END + 120 + 150;
const TAG_WIDTH = 30;
const MEDIA_GAP = 8;

const atLeast = (minimum: number, value: number) => Math.max(minimum, value);

export interface TimelineColumns {
  readonly place: number;
  readonly holder: number;
}

/** The 地点 and 保管 column widths; phone has neither and never asks. */
export const timelineColumns = (
  layout: TimelineRowLayout,
  listWidth: number,
): TimelineColumns =>
  layout === "wide" && listWidth < WIDE_FULL_COLUMNS_WIDTH
    ? { place: 64, holder: 96 }
    : { place: 120, holder: 150 };

/** The text column of an entry row. */
export const timelineContentWidth = (
  layout: TimelineRowLayout,
  listWidth: number,
): number => {
  if (layout === "phone") return atLeast(120, listWidth - PHONE_CHROME);
  const { place, holder } = timelineColumns(layout, listWidth);
  const chrome = layout === "wide" ? WIDE_CHROME : TABLET_CHROME;
  return atLeast(120, listWidth - chrome - place - holder - NAME_END);
};

/** A group card: past phone it runs across the name and both data columns. */
const timelineGroupWidth = (layout: TimelineRowLayout, listWidth: number) => {
  if (layout === "phone") return timelineContentWidth("phone", listWidth);
  return atLeast(
    120,
    listWidth - (layout === "wide" ? WIDE_CHROME : TABLET_CHROME),
  );
};

export interface TimelineMediaBox {
  readonly width: number;
  readonly height: number;
}

/** Phone images fill the column at 268:179 or 268:357; wider layouts cap at 360 or 180. */
export const timelineMediaBox = (
  media: { readonly width: number; readonly height: number },
  layout: TimelineRowLayout,
  listWidth: number,
): TimelineMediaBox => {
  const portrait = media.height > media.width;
  const column = Math.floor(timelineContentWidth(layout, listWidth));
  if (layout === "phone")
    return {
      width: column,
      height: Math.round(column * ((portrait ? 357 : 179) / 268)),
    };
  const width = Math.min(portrait ? 180 : 360, column);
  return { width, height: Math.round(width * (portrait ? 4 / 3 : 2 / 3)) };
};

const lineCount = (width: number, available: number, maximum: number) =>
  Math.min(maximum, Math.max(1, Math.ceil(width / Math.max(1, available))));

export interface TimelineRowMetrics {
  readonly layout: TimelineRowLayout;
  readonly listWidth: number;
  readonly measure: TimelineTextMeasure;
  /**
   * timeline-posts-v1: the viewer's post count per entry id. The rows print
   * the same counts, so an estimate and a rendered row agree.
   */
  readonly postCounts?: ReadonlyMap<string, number> | undefined;
}

/** The gap before the count that follows the name on tablet and wide rows. */
export const TIMELINE_TITLE_COUNT_GAP = 6;

/** The width the name takes on its lines, the count after it included. */
export const timelineTitleWidth = (
  entry: TimelineEntry,
  layout: TimelineRowLayout,
  measure: TimelineTextMeasure,
  postCount = 0,
): number => {
  // Issue #422: 年代不详 rows print the short title too, as the axis does.
  const count = layout === "phone" ? null : timelinePostCountText(postCount);
  return (
    measure(entry.title, "title") +
    (count === null ? 0 : TIMELINE_TITLE_COUNT_GAP + measure(count, "meta"))
  );
};

const entryRowHeight = (
  row: TimelineEntryRow,
  { layout, listWidth, measure, postCounts }: TimelineRowMetrics,
): number => {
  const { entry } = row;
  const postCount = postCounts?.get(entry.id) ?? 0;
  const content = timelineContentWidth(layout, listWidth);
  const titleLines = lineCount(
    timelineTitleWidth(entry, layout, measure, postCount),
    content,
    2,
  );
  const meta = timelineEntryMeta(entry, layout, postCount);
  const tag = timelineEntryTag(entry);
  const metaLines =
    tag !== null
      ? lineCount(measure(meta, "meta"), content - TAG_WIDTH, 2)
      : meta === ""
        ? 0
        : 1;
  const media =
    entry.media === null
      ? 0
      : MEDIA_GAP + timelineMediaBox(entry.media, layout, listWidth).height;
  const gutterLines = row.yearLines?.length ?? 0;
  if (layout === "phone")
    return Math.max(
      20 + 24 * titleLines + (metaLines === 0 ? 0 : 2 + 18 * metaLines) + media,
      13 + 18 * gutterLines,
    );
  const { place, holder } = timelineColumns(layout, listWidth);
  const columns = [
    entry.province === null
      ? 0
      : lineCount(measure(entry.province, "column"), place, 4),
    entry.holder === null
      ? 0
      : lineCount(measure(entry.holder, "column"), holder, 4),
  ];
  return Math.max(
    16 + 24 * titleLines + 18 * metaLines + media,
    11 + 20 * gutterLines,
    11 + 20 * Math.max(...columns) + 8,
  );
};

const groupRowHeight = (
  row: TimelineGroupRow,
  { layout, listWidth, measure }: TimelineRowMetrics,
): number => {
  const count = row.entries.length;
  if (row.expanded) {
    if (layout === "phone") return 4 + 44 + 48 * count + 8 + 8;
    const lines = Math.ceil(count / 2);
    // Frame P2 has no air around the group: head 44, then 4 + lines + 12.
    return layout === "wide"
      ? 44 + 4 + 36 * lines + 12
      : 4 + 44 + 42 * lines + 12 + 8;
  }
  const inner = timelineGroupWidth(layout, listWidth) - 12 - 8;
  const lines = lineCount(measure(row.summary, "meta"), inner, 2);
  // 6 above the card, 8 + 22 + 2 + 10 inside it, 4 + 3 of page edges, 8 below.
  return 63 + 18 * lines;
};

/** The estimated height of a row; a rendered row corrects its own estimate. */
export const estimateRowHeight = (
  row: TimelineRow,
  metrics: TimelineRowMetrics,
): number => {
  switch (row.kind) {
    case "head":
      return 55;
    case "empty":
      return timelineEraInfo(row.era).note === null ? 46 : 64;
    case "marker":
      return 46;
    case "gap":
      return 24;
    case "undated":
      return 34;
    case "entry":
      return entryRowHeight(row, metrics);
    case "group":
      return groupRowHeight(row, metrics);
  }
};

/** `heights.length + 1` offsets: where each row starts, then the total. */
export const prefixOffsets = (heights: readonly number[]): Float64Array => {
  const offsets = new Float64Array(heights.length + 1);
  heights.forEach((height, at) => {
    offsets[at + 1] = offsets[at]! + height;
  });
  return offsets;
};

/** The row covering offset `y`, clamped to the list. */
export const rowIndexAtOffset = (offsets: Float64Array, y: number): number => {
  const rowCount = offsets.length - 1;
  if (rowCount <= 0) return 0;
  let low = 0;
  let high = rowCount - 1;
  while (low < high) {
    const middle = Math.ceil((low + high) / 2);
    if (offsets[middle]! <= y) low = middle;
    else high = middle - 1;
  }
  return low;
};

export interface TimelineWindowRange {
  readonly start: number;
  /** One past the last row to render. */
  readonly end: number;
}

export const timelineWindowRange = (
  offsets: Float64Array,
  viewTop: number,
  viewHeight: number,
  overscan: number,
): TimelineWindowRange => {
  const rowCount = offsets.length - 1;
  if (rowCount <= 0) return { start: 0, end: 0 };
  return {
    start: rowIndexAtOffset(offsets, viewTop - overscan),
    end: Math.min(
      rowCount,
      rowIndexAtOffset(offsets, viewTop + viewHeight + overscan) + 1,
    ),
  };
};
