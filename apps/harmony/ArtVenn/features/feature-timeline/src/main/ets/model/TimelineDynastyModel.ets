import {
  TimelineChapter,
  TimelineEntry,
  TimelineManifest
} from '@artvenn/core-model';

const FIRST_SECURE_YEAR: number = -841;
const YEAR_LIMIT: number = 3000;
const SCALE_START_YEAR: number = -1250;
const GROUP_FOLD_MINIMUM: number = 3;
const GAP_MINIMUM_YEARS: number = 20;
const GROUP_SUMMARY_LENGTH: number = 40;
const BAR_BUCKET_YEARS: number = 25;
const BAR_MAX_HEIGHT: number = 32;
const BAR_MIN_HEIGHT: number = 2;

export const TIMELINE_NOW_YEAR: number = new Date().getFullYear();
export const TIMELINE_UNDATED_TEXT: string = '年代不详';

export type TimelineEra =
  | TimelineChapter
  | '新莽'
  | '曹魏'
  | '蜀汉'
  | '孙吴'
  | '西晋'
  | '东晋'
  | '十六国'
  | '高句丽'
  | '北魏'
  | '东魏'
  | '西魏'
  | '北齐'
  | '北周'
  | '南朝宋'
  | '南朝齐'
  | '南朝梁'
  | '南朝陈'
  | '五代'
  | '十国'
  | '辽'
  | '宋'
  | '高丽'
  | '西夏'
  | '金';

export interface TimelineChapterInfo {
  readonly chapter: TimelineChapter;
  readonly startYear: number;
  readonly endYear: number | null;
}

export interface TimelineEraInfo {
  readonly era: TimelineEra;
  readonly chapter: TimelineChapter;
  readonly name: string;
  readonly startYear: number;
  readonly endYear: number | null;
  readonly note: string | null;
  readonly own: ReadonlyArray<string>;
  readonly holds: ReadonlyArray<string>;
  readonly rest: boolean;
}

export interface TimelineRailDefinition {
  readonly glyph: string;
  readonly eras: ReadonlyArray<TimelineEra>;
}

export const TIMELINE_CHAPTERS: ReadonlyArray<TimelineChapterInfo> = [
  { chapter: '商', startYear: -1250, endYear: -1046 },
  { chapter: '西周', startYear: -1046, endYear: -771 },
  { chapter: '春秋', startYear: -770, endYear: -476 },
  { chapter: '战国', startYear: -475, endYear: -221 },
  { chapter: '秦', startYear: -221, endYear: -207 },
  { chapter: '西汉', startYear: -206, endYear: 23 },
  { chapter: '东汉', startYear: 25, endYear: 220 },
  { chapter: '三国', startYear: 220, endYear: 280 },
  { chapter: '两晋', startYear: 265, endYear: 420 },
  { chapter: '南北朝', startYear: 420, endYear: 589 },
  { chapter: '隋', startYear: 581, endYear: 618 },
  { chapter: '唐', startYear: 618, endYear: 907 },
  { chapter: '五代十国', startYear: 907, endYear: 979 },
  { chapter: '宋辽金夏', startYear: 960, endYear: 1279 },
  { chapter: '元', startYear: 1271, endYear: 1368 },
  { chapter: '明', startYear: 1368, endYear: 1644 },
  { chapter: '清', startYear: 1644, endYear: 1911 },
  { chapter: '民国', startYear: 1912, endYear: 1949 },
  { chapter: '当代', startYear: 1949, endYear: null }
];

function makeEra(
  chapter: TimelineChapter,
  era: TimelineEra,
  startYear: number,
  endYear: number | null,
  name?: string,
  note: string | null = null,
  ownExtra: ReadonlyArray<string> = [],
  holds: ReadonlyArray<string> = [],
  rest: boolean = false
): TimelineEraInfo {
  const own: string[] = [era];
  for (let i = 0; i < ownExtra.length; i++) {
    own.push(ownExtra[i]);
  }
  return {
    era,
    chapter,
    name: name ?? era,
    startYear,
    endYear,
    note,
    own,
    holds,
    rest
  };
}

const SPLIT_CHAPTER_MAP: Map<TimelineChapter, ReadonlyArray<TimelineEraInfo>> = new Map<TimelineChapter, ReadonlyArray<TimelineEraInfo>>([
  ['西汉', [
    makeEra('西汉', '西汉', -206, 8, undefined, null, ['汉']),
    makeEra('西汉', '新莽', 9, 23, undefined, null, ['新'])
  ]],
  ['三国', [
    makeEra('三国', '曹魏', 220, 265, undefined, null, ['魏', '三国魏']),
    makeEra('三国', '蜀汉', 221, 263, undefined, null, ['蜀', '三国蜀']),
    makeEra('三国', '孙吴', 222, 280, undefined, null, ['吴', '东吴', '三国吴']),
    makeEra('三国', '三国', 220, 280, undefined, null, [], [], true)
  ]],
  ['两晋', [
    makeEra('两晋', '西晋', 265, 317),
    makeEra('两晋', '东晋', 317, 420),
    makeEra('两晋', '十六国', 304, 439, undefined, null, [], [
      '成汉', '前赵', '后赵', '冉魏', '前燕', '前凉', '前秦', '后秦', '后燕',
      '西燕', '西秦', '后凉', '南凉', '北凉', '南燕', '西凉', '胡夏', '北燕'
    ]),
    makeEra('两晋', '高句丽', -37, 668),
    makeEra('两晋', '两晋', 265, 420, undefined, null, ['晋'], [], true)
  ]],
  ['南北朝', [
    makeEra('南北朝', '北魏', 386, 534),
    makeEra('南北朝', '东魏', 534, 550),
    makeEra('南北朝', '西魏', 535, 556),
    makeEra('南北朝', '北齐', 550, 577),
    makeEra('南北朝', '北周', 557, 581),
    makeEra('南北朝', '南朝宋', 420, 479, undefined, null, ['刘宋']),
    makeEra('南北朝', '南朝齐', 479, 502, undefined, null, ['南齐']),
    makeEra('南北朝', '南朝梁', 502, 557, undefined, null, ['梁', '南梁']),
    makeEra('南北朝', '南朝陈', 557, 589, undefined, null, ['陈', '南陈']),
    makeEra('南北朝', '南北朝', 420, 589, undefined, null, [], [], true)
  ]],
  ['五代十国', [
    makeEra('五代十国', '五代', 907, 960, undefined, null, [], ['后梁', '后唐', '后晋', '后汉', '后周']),
    makeEra('五代十国', '十国', 902, 979, undefined, null, [], [
      '杨吴', '吴', '前蜀', '吴越', '闽', '马楚', '楚', '南汉', '荆南', '后蜀', '南唐', '北汉'
    ]),
    makeEra('五代十国', '五代十国', 907, 979, undefined, null, [], [], true)
  ]],
  ['宋辽金夏', [
    makeEra('宋辽金夏', '辽', 907, 1125),
    makeEra('宋辽金夏', '宋', 960, 1279, undefined, null, ['北宋', '南宋'], ['大理国']),
    makeEra('宋辽金夏', '高丽', 918, 1392),
    makeEra('宋辽金夏', '宋辽金夏', 960, 1279, undefined, null, [], [], true),
    makeEra('宋辽金夏', '西夏', 1038, 1227),
    makeEra('宋辽金夏', '金', 1115, 1234)
  ]]
]);

function buildAllEras(): TimelineEraInfo[] {
  const out: TimelineEraInfo[] = [];
  for (let i = 0; i < TIMELINE_CHAPTERS.length; i++) {
    const ch = TIMELINE_CHAPTERS[i];
    const split = SPLIT_CHAPTER_MAP.get(ch.chapter);
    if (split !== undefined) {
      for (let j = 0; j < split.length; j++) {
        out.push(split[j]);
      }
    } else if (ch.chapter === '商') {
      out.push(makeEra('商', '商', ch.startYear, ch.endYear, '晚商', '甲骨文与金文并见'));
    } else if (ch.chapter === '西周') {
      out.push(makeEra('西周', '西周', ch.startYear, ch.endYear, undefined, '金文鼎盛'));
    } else if (ch.chapter === '东汉') {
      out.push(makeEra('东汉', '东汉', ch.startYear, ch.endYear, undefined, null, ['汉']));
    } else if (ch.chapter === '元') {
      out.push(makeEra('元', '元', ch.startYear, ch.endYear, undefined, null, [], ['蒙古', '大蒙古国']));
    } else {
      out.push(makeEra(ch.chapter, ch.chapter, ch.startYear, ch.endYear));
    }
  }
  return out;
}

/** Complete ordered list of independent dynasty headings (#526). */
export const TIMELINE_ERAS: ReadonlyArray<TimelineEraInfo> = buildAllEras();

const ERA_INFO_MAP: Map<TimelineEra, TimelineEraInfo> = new Map<TimelineEra, TimelineEraInfo>();
for (let i = 0; i < TIMELINE_ERAS.length; i++) {
  ERA_INFO_MAP.set(TIMELINE_ERAS[i].era, TIMELINE_ERAS[i]);
}

const CHAPTER_SPAN_MAP: Map<TimelineChapter, TimelineChapterInfo> = new Map<TimelineChapter, TimelineChapterInfo>();
for (let i = 0; i < TIMELINE_CHAPTERS.length; i++) {
  CHAPTER_SPAN_MAP.set(TIMELINE_CHAPTERS[i].chapter, TIMELINE_CHAPTERS[i]);
}

export function timelineEraInfo(era: TimelineEra): TimelineEraInfo {
  const found = ERA_INFO_MAP.get(era);
  return found !== undefined ? found : TIMELINE_ERAS[0];
}

function erasOfChapter(chapter: TimelineChapter): ReadonlyArray<TimelineEraInfo> {
  const split = SPLIT_CHAPTER_MAP.get(chapter);
  if (split !== undefined) {
    return split;
  }
  return [timelineEraInfo(chapter)];
}

function spansOverlap(startA: number, endA: number | null, startB: number, endB: number | null): boolean {
  const effEndA = endA === null ? Number.POSITIVE_INFINITY : endA;
  const effEndB = endB === null ? Number.POSITIVE_INFINITY : endB;
  return startA < effEndB && startB < effEndA;
}

function eraMatchesPolity(info: TimelineEraInfo, polity: string): boolean {
  for (let i = 0; i < info.own.length; i++) {
    if (info.own[i] === polity) {
      return true;
    }
  }
  for (let i = 0; i < info.holds.length; i++) {
    if (info.holds[i] === polity) {
      return true;
    }
  }
  return false;
}

/**
 * Resolves the independent dynasty heading an entry stands under (#526).
 * Matches `apps/web/features/home/timeline/timeline-model.ts` identically.
 */
export function timelineEraOf(chapter: TimelineChapter, polity: string | null): TimelineEra {
  if (polity === null) {
    return chapter;
  }
  const chEras = erasOfChapter(chapter);
  for (let i = 0; i < chEras.length; i++) {
    if (eraMatchesPolity(chEras[i], polity)) {
      return chEras[i].era;
    }
  }
  const chSpan = CHAPTER_SPAN_MAP.get(chapter);
  if (chSpan !== undefined) {
    for (let i = 0; i < TIMELINE_ERAS.length; i++) {
      const info = TIMELINE_ERAS[i];
      if (
        eraMatchesPolity(info, polity) &&
        spansOverlap(info.startYear, info.endYear, chSpan.startYear, chSpan.endYear)
      ) {
        return info.era;
      }
    }
  }
  return chapter;
}

/**
 * First headings guaranteed complete from part 0 alone (#537).
 */
export function closedTimelineEras(manifest: TimelineManifest): Set<TimelineEra> {
  const nextFromYear: number | undefined = manifest.parts.length > 1 ? manifest.parts[1].fromYear : undefined;
  const closed = new Set<TimelineEra>();
  for (let i = 0; i < TIMELINE_ERAS.length; i++) {
    const info = TIMELINE_ERAS[i];
    let grows = false;
    if (nextFromYear !== undefined) {
      for (let j = 0; j < TIMELINE_CHAPTERS.length; j++) {
        const span = TIMELINE_CHAPTERS[j];
        const effEnd = span.endYear === null ? Number.POSITIVE_INFINITY : span.endYear;
        if (
          effEnd >= nextFromYear &&
          (span.chapter === info.chapter || spansOverlap(info.startYear, info.endYear, span.startYear, span.endYear))
        ) {
          grows = true;
          break;
        }
      }
    }
    if (grows) {
      break;
    }
    closed.add(info.era);
  }
  return closed;
}

export function timelineEntryRegime(entry: TimelineEntry): string | null {
  if (entry.polity === null) {
    return null;
  }
  if (entry.dateLabel !== null && entry.dateLabel.indexOf(entry.polity) >= 0) {
    return null;
  }
  const info = timelineEraInfo(timelineEraOf(entry.chapter, entry.polity));
  for (let i = 0; i < info.own.length; i++) {
    if (info.own[i] === entry.polity) {
      return null;
    }
  }
  return entry.polity;
}

/** 22-glyph right-edge dynasty section index rail (exact Web #526 parity). */
export const TIMELINE_RAIL: ReadonlyArray<TimelineRailDefinition> = [
  { glyph: '商', eras: ['商'] },
  { glyph: '周', eras: ['西周'] },
  { glyph: '春', eras: ['春秋'] },
  { glyph: '战', eras: ['战国'] },
  { glyph: '秦', eras: ['秦'] },
  { glyph: '汉', eras: ['西汉', '新莽', '东汉'] },
  { glyph: '三', eras: ['曹魏', '蜀汉', '孙吴', '三国'] },
  { glyph: '晋', eras: ['西晋', '东晋', '十六国', '高句丽', '两晋'] },
  { glyph: '北', eras: ['北魏', '东魏', '西魏', '北齐', '北周'] },
  { glyph: '南', eras: ['南朝宋', '南朝齐', '南朝梁', '南朝陈', '南北朝'] },
  { glyph: '隋', eras: ['隋'] },
  { glyph: '唐', eras: ['唐'] },
  { glyph: '五', eras: ['五代', '十国', '五代十国'] },
  { glyph: '辽', eras: ['辽'] },
  { glyph: '宋', eras: ['宋', '高丽', '宋辽金夏'] },
  { glyph: '夏', eras: ['西夏'] },
  { glyph: '金', eras: ['金'] },
  { glyph: '元', eras: ['元'] },
  { glyph: '明', eras: ['明'] },
  { glyph: '清', eras: ['清'] },
  { glyph: '民', eras: ['民国'] },
  { glyph: '今', eras: ['当代'] }
];

// ---------------------------------------------------------------------------
// Year formatting & signed arithmetic (no year 0)
// ---------------------------------------------------------------------------

function plainYear(year: number): string {
  return year < 0 ? `前${-year}` : `${year}`;
}

export function formatTimelineYear(year: number): string {
  return year < FIRST_SECURE_YEAR ? `约${plainYear(year)}` : plainYear(year);
}

export function formatTimelineYearRange(start: number, end: number | null): string {
  if (end === null) {
    return `${formatTimelineYear(start)}–`;
  }
  if (start === end) {
    return formatTimelineYear(start);
  }
  const until = start < 0 && end > 0 ? `公元${end}` : plainYear(end);
  return `${formatTimelineYear(start)}–${until}`;
}

export function formatTimelineYearLines(start: number, end: number): string[] {
  if (start === end) {
    return [formatTimelineYear(start)];
  }
  return [formatTimelineYear(start), `–${plainYear(end)}`];
}

export function elapsedTimelineYears(fromYear: number, toYear: number): number {
  return toYear - fromYear - (fromYear < 0 && toYear > 0 ? 1 : 0);
}

export function formatTimelineGap(years: number): string {
  return `隔 ${years} 年`;
}

export function parseTimelineYearInput(rawText: string, beforeCommonEra: boolean): number | null {
  let normalized = '';
  const trimmed = rawText.trim();
  for (let i = 0; i < trimmed.length; i++) {
    const code = trimmed.charCodeAt(i);
    if (code >= 0xff10 && code <= 0xff19) {
      normalized += String.fromCharCode(code - 0xfee0);
    } else {
      normalized += trimmed.charAt(i);
    }
  }
  const match = /^(前|-|−)?([0-9]{1,4})$/.exec(normalized);
  if (match === null) {
    return null;
  }
  const year = Number(match[2]);
  if (!Number.isFinite(year) || year === 0 || year > YEAR_LIMIT) {
    return null;
  }
  return beforeCommonEra || (match[1] !== undefined && match[1].length > 0) ? -year : year;
}

export function timelinePostCountText(count: number): string | null {
  return Number.isInteger(count) && count > 0 ? `${count} 篇帖子` : null;
}

export function timelineEntryDateText(entry: TimelineEntry): string | null {
  let years: string | null = null;
  if (entry.precision !== 'dynasty') {
    years = formatTimelineYearRange(entry.startYear, entry.endYear);
  } else if (entry.dateLabel === null) {
    years = entry.polity;
  }
  const parts: string[] = [];
  if (years !== null && years.length > 0) {
    parts.push(years);
  }
  if (entry.dateLabel !== null && entry.dateLabel.length > 0) {
    parts.push(entry.dateLabel);
  }
  return parts.length === 0 ? null : parts.join(' · ');
}

export function timelineEntryMetaLine(entry: TimelineEntry, postCount: number = 0): string {
  const parts: string[] = [];
  const regime = timelineEntryRegime(entry);
  if (regime !== null) {
    parts.push(regime);
  }
  if (entry.dateLabel !== null) {
    parts.push(entry.dateLabel);
  }
  if (entry.province !== null) {
    parts.push(entry.province);
  }
  const countText = timelinePostCountText(postCount);
  if (countText !== null) {
    parts.push(countText);
  } else if (entry.holder !== null) {
    parts.push(entry.holder);
  }
  return parts.join(' · ');
}

// ---------------------------------------------------------------------------
// Index, Row List, Folding, Gaps, Rail Cells & Year Bars
// ---------------------------------------------------------------------------

export type TimelineMark = 'dot' | 'bar' | 'multi' | 'ring' | 'none';
export type TimelineRowKind = 'head' | 'empty' | 'marker' | 'entry' | 'group' | 'gap' | 'undated';

export interface TimelineRow {
  readonly kind: TimelineRowKind;
  readonly key: string;
  readonly era: TimelineEra;
  readonly entry?: TimelineEntry;
  readonly groupKey?: string;
  readonly groupTitle?: string;
  readonly groupSummary?: string;
  readonly groupEntries?: ReadonlyArray<TimelineEntry>;
  readonly groupExpanded?: boolean;
  readonly year: number | null;
  readonly endYear: number | null;
  readonly yearLines: ReadonlyArray<string> | null;
  readonly mark: TimelineMark;
  readonly gapYears: number;
}

export interface TimelineIndex {
  readonly onAxis: Map<TimelineEra, TimelineEntry[]>;
  readonly offAxis: Map<TimelineEra, TimelineEntry[]>;
  readonly counts: Map<TimelineEra, number>;
}

interface TimelineFoldItem {
  readonly isGroup: boolean;
  readonly entry?: TimelineEntry;
  readonly groupKey?: string;
  readonly title?: string;
  readonly entries?: TimelineEntry[];
}

export function buildTimelineIndex(entries: ReadonlyArray<TimelineEntry>): TimelineIndex {
  const onAxis = new Map<TimelineEra, TimelineEntry[]>();
  const offAxis = new Map<TimelineEra, TimelineEntry[]>();
  const counts = new Map<TimelineEra, number>();
  const sorted = entries.slice().sort((a: TimelineEntry, b: TimelineEntry) => a.startYear - b.startYear);
  for (let i = 0; i < sorted.length; i++) {
    const entry = sorted[i];
    const era = timelineEraOf(entry.chapter, entry.polity);
    const map = entry.onAxis ? onAxis : offAxis;
    const bucket = map.get(era);
    if (bucket !== undefined) {
      bucket.push(entry);
    } else {
      map.set(era, [entry]);
    }
    counts.set(era, (counts.get(era) ?? 0) + 1);
  }
  return { onAxis, offAxis, counts };
}

export function listedTimelineEras(
  index: TimelineIndex,
  closed?: Set<TimelineEra>
): TimelineEraInfo[] {
  const out: TimelineEraInfo[] = [];
  for (let i = 0; i < TIMELINE_CHAPTERS.length; i++) {
    const chapter = TIMELINE_CHAPTERS[i].chapter;
    const chEras = erasOfChapter(chapter);
    const held: TimelineEraInfo[] = [];
    for (let j = 0; j < chEras.length; j++) {
      if (index.counts.has(chEras[j].era)) {
        held.push(chEras[j]);
      }
    }
    const candidates = held.length === 0 ? [timelineEraInfo(chapter)] : held;
    for (let j = 0; j < candidates.length; j++) {
      if (closed === undefined || closed.has(candidates[j].era)) {
        out.push(candidates[j]);
      }
    }
  }
  return out;
}

function entryMark(entry: TimelineEntry): TimelineMark {
  if (entry.disputed) {
    return 'ring';
  }
  if (entry.precision === 'year') {
    return 'dot';
  }
  return entry.precision === 'multi' ? 'multi' : 'bar';
}

function foldTimelineGroups(entries: ReadonlyArray<TimelineEntry>, scope: string): TimelineFoldItem[] {
  const members = new Map<string, TimelineEntry[]>();
  for (let i = 0; i < entries.length; i++) {
    const entry = entries[i];
    if (entry.groupId === null) {
      continue;
    }
    const list = members.get(entry.groupId);
    if (list !== undefined) {
      list.push(entry);
    } else {
      members.set(entry.groupId, [entry]);
    }
  }
  const emitted = new Set<string>();
  const items: TimelineFoldItem[] = [];
  for (let i = 0; i < entries.length; i++) {
    const entry = entries[i];
    const group = entry.groupId === null ? undefined : members.get(entry.groupId);
    if (entry.groupId === null || group === undefined || group.length < GROUP_FOLD_MINIMUM) {
      items.push({ isGroup: false, entry });
      continue;
    }
    if (emitted.has(entry.groupId)) {
      continue;
    }
    emitted.add(entry.groupId);
    items.push({
      isGroup: true,
      groupKey: `${scope}:${entry.groupId}`,
      title: entry.groupTitle ?? entry.title,
      entries: group
    });
  }
  return items;
}

function foldItemYear(item: TimelineFoldItem): number {
  if (!item.isGroup && item.entry !== undefined) {
    return item.entry.startYear;
  }
  if (item.entries !== undefined && item.entries.length > 0) {
    return item.entries[0].startYear;
  }
  return 0;
}

function foldItemRank(item: TimelineFoldItem): number {
  if (item.isGroup) {
    return 1;
  }
  return item.entry !== undefined && item.entry.media === null ? 2 : 0;
}

function makeGroupSummary(entries: ReadonlyArray<TimelineEntry>): string {
  const names: string[] = [];
  let len = 0;
  for (let i = 0; i < entries.length; i++) {
    const title = entries[i].title;
    if (names.length > 0 && len + title.length > GROUP_SUMMARY_LENGTH) {
      break;
    }
    names.push(title);
    len += title.length + 1;
  }
  const text = names.join('、');
  return names.length < entries.length ? `${text}……` : text;
}

export function buildTimelineRows(
  index: TimelineIndex,
  expanded: Set<string> = new Set<string>(),
  closed?: Set<TimelineEra>
): TimelineRow[] {
  const rows: TimelineRow[] = [];
  const eras = listedTimelineEras(index, closed);
  for (let i = 0; i < eras.length; i++) {
    const era = eras[i].era;
    const axis = index.onAxis.get(era) ?? [];
    const offAxis = index.offAxis.get(era) ?? [];
    if (axis.length === 0 && offAxis.length === 0) {
      rows.push({
        kind: 'empty',
        key: `empty:${era}`,
        era,
        year: null,
        endYear: null,
        yearLines: null,
        mark: 'none',
        gapYears: 0
      });
    } else {
      rows.push({
        kind: 'head',
        key: `head:${era}`,
        era,
        year: null,
        endYear: null,
        yearLines: null,
        mark: 'none',
        gapYears: 0
      });
      const folded = foldTimelineGroups(axis, `axis:${era}`);
      const clusterYears: number[] = [];
      const clusterMap = new Map<number, TimelineFoldItem[]>();
      for (let j = 0; j < folded.length; j++) {
        const y = foldItemYear(folded[j]);
        const bucket = clusterMap.get(y);
        if (bucket !== undefined) {
          bucket.push(folded[j]);
        } else {
          clusterYears.push(y);
          clusterMap.set(y, [folded[j]]);
        }
      }
      let prevYear: number | null = null;
      for (let c = 0; c < clusterYears.length; c++) {
        const year = clusterYears[c];
        const cluster = clusterMap.get(year) ?? [];
        if (prevYear !== null) {
          const gap = elapsedTimelineYears(prevYear, year);
          if (gap >= GAP_MINIMUM_YEARS) {
            rows.push({
              kind: 'gap',
              key: `gap:${era}:${year}`,
              era,
              year: null,
              endYear: null,
              yearLines: null,
              mark: 'none',
              gapYears: gap
            });
          }
        }
        const ordered = cluster.slice().sort((a: TimelineFoldItem, b: TimelineFoldItem) => foldItemRank(a) - foldItemRank(b));
        const printed = new Set<string>();
        for (let k = 0; k < ordered.length; k++) {
          const item = ordered[k];
          if (!item.isGroup && item.entry !== undefined) {
            const e = item.entry;
            const rangeLbl = formatTimelineYearRange(e.startYear, e.endYear);
            const yearLines = printed.has(rangeLbl) ? null : formatTimelineYearLines(e.startYear, e.endYear);
            if (yearLines !== null) {
              printed.add(rangeLbl);
            }
            rows.push({
              kind: 'entry',
              key: `entry:${e.id}`,
              era,
              entry: e,
              year,
              endYear: e.endYear,
              yearLines,
              mark: yearLines === null && !e.disputed ? 'none' : entryMark(e),
              gapYears: 0
            });
          } else if (item.isGroup && item.entries !== undefined && item.groupKey !== undefined && item.title !== undefined) {
            let maxEnd = year;
            for (let m = 0; m < item.entries.length; m++) {
              if (item.entries[m].endYear > maxEnd) {
                maxEnd = item.entries[m].endYear;
              }
            }
            const rangeLbl = formatTimelineYearRange(year, maxEnd);
            const yearLines = printed.has(rangeLbl) ? null : formatTimelineYearLines(year, maxEnd);
            if (yearLines !== null) {
              printed.add(rangeLbl);
            }
            const isExp = expanded.has(item.groupKey);
            rows.push({
              kind: 'group',
              key: `group:${item.groupKey}`,
              era,
              groupKey: item.groupKey,
              groupTitle: item.title,
              groupSummary: makeGroupSummary(item.entries),
              groupEntries: item.entries,
              groupExpanded: isExp,
              year,
              endYear: maxEnd,
              yearLines,
              mark: yearLines === null ? 'none' : (maxEnd === year ? 'dot' : 'bar'),
              gapYears: 0
            });
          }
        }
        prevYear = year;
      }

      if (offAxis.length > 0) {
        rows.push({
          kind: 'undated',
          key: `undated:${era}`,
          era,
          year: null,
          endYear: null,
          yearLines: null,
          mark: 'none',
          gapYears: 0
        });
        const undatedFolded = foldTimelineGroups(offAxis, `undated:${era}`);
        for (let u = 0; u < undatedFolded.length; u++) {
          const item = undatedFolded[u];
          if (!item.isGroup && item.entry !== undefined) {
            rows.push({
              kind: 'entry',
              key: `entry:${item.entry.id}`,
              era,
              entry: item.entry,
              year: null,
              endYear: null,
              yearLines: null,
              mark: 'none',
              gapYears: 0
            });
          } else if (item.isGroup && item.entries !== undefined && item.groupKey !== undefined && item.title !== undefined) {
            rows.push({
              kind: 'group',
              key: `group:${item.groupKey}`,
              era,
              groupKey: item.groupKey,
              groupTitle: item.title,
              groupSummary: makeGroupSummary(item.entries),
              groupEntries: item.entries,
              groupExpanded: expanded.has(item.groupKey),
              year: null,
              endYear: null,
              yearLines: null,
              mark: 'none',
              gapYears: 0
            });
          }
        }
      }
    }
    if (era === '当代') {
      rows.push({
        kind: 'marker',
        key: 'marker:now',
        era,
        year: TIMELINE_NOW_YEAR,
        endYear: TIMELINE_NOW_YEAR,
        yearLines: [formatTimelineYear(TIMELINE_NOW_YEAR)],
        mark: 'dot',
        gapYears: 0
      });
    }
  }
  return rows;
}

export interface TimelinePosition {
  readonly era: TimelineEra;
  readonly name: string;
  readonly yearText: string | null;
  readonly label: string;
  readonly year: number | null;
}

function positionOfRow(row: TimelineRow): TimelinePosition | null {
  const info = timelineEraInfo(row.era);
  if (row.kind === 'entry' && row.entry !== undefined) {
    if (row.year === null) {
      return {
        era: row.era,
        name: info.name,
        yearText: TIMELINE_UNDATED_TEXT,
        label: `${info.name} · ${TIMELINE_UNDATED_TEXT}`,
        year: null
      };
    }
    const name = row.entry.polity ?? info.name;
    const yt = formatTimelineYear(row.year);
    return { era: row.era, name, yearText: yt, label: `${yt} · ${name}`, year: row.year };
  }
  if (row.kind === 'group') {
    if (row.year === null) {
      return {
        era: row.era,
        name: info.name,
        yearText: TIMELINE_UNDATED_TEXT,
        label: `${info.name} · ${TIMELINE_UNDATED_TEXT}`,
        year: null
      };
    }
    const firstPolity = row.groupEntries !== undefined && row.groupEntries.length > 0
      ? row.groupEntries[0].polity
      : null;
    const name = firstPolity ?? info.name;
    const yt = formatTimelineYear(row.year);
    return { era: row.era, name, yearText: yt, label: `${yt} · ${name}`, year: row.year };
  }
  if (row.kind === 'empty') {
    const yt = formatTimelineYear(info.startYear);
    return { era: row.era, name: info.name, yearText: yt, label: `${yt} · ${info.name}`, year: null };
  }
  if (row.kind === 'marker') {
    const yt = formatTimelineYear(TIMELINE_NOW_YEAR);
    return { era: row.era, name: '今', yearText: yt, label: `${yt} · 今`, year: null };
  }
  if (row.kind === 'undated') {
    return {
      era: row.era,
      name: info.name,
      yearText: TIMELINE_UNDATED_TEXT,
      label: `${info.name} · ${TIMELINE_UNDATED_TEXT}`,
      year: null
    };
  }
  return null;
}

export function timelinePositionAt(rows: ReadonlyArray<TimelineRow>, index: number): TimelinePosition | null {
  if (index < 0 || index >= rows.length) {
    return null;
  }
  const own = positionOfRow(rows[index]);
  if (own !== null) {
    return own;
  }
  const row = rows[index];
  for (let at = index + 1; at < rows.length; at++) {
    const candidate = rows[at];
    if (candidate.era !== row.era || candidate.kind === 'undated') {
      break;
    }
    const pos = positionOfRow(candidate);
    if (pos !== null) {
      return pos;
    }
  }
  const info = timelineEraInfo(row.era);
  return { era: row.era, name: info.name, yearText: null, label: info.name, year: null };
}

export interface TimelineRailCell {
  readonly glyph: string;
  readonly label: string;
  readonly eras: ReadonlyArray<TimelineEra>;
  readonly count: number;
  readonly firstRow: number;
  readonly endRow: number;
  readonly waits: boolean;
}

export function buildRailCells(
  index: TimelineIndex,
  rows: ReadonlyArray<TimelineRow>,
  closed?: Set<TimelineEra>
): TimelineRailCell[] {
  const endMap = new Map<TimelineEra, number>();
  for (let i = 0; i < rows.length; i++) {
    endMap.set(rows[i].era, i + 1);
  }
  let firstRow = 0;
  const cells: TimelineRailCell[] = [];
  for (let i = 0; i < TIMELINE_RAIL.length; i++) {
    const def = TIMELINE_RAIL[i];
    const presentEras: TimelineEra[] = [];
    for (let j = 0; j < def.eras.length; j++) {
      if (endMap.has(def.eras[j])) {
        presentEras.push(def.eras[j]);
      }
    }
    const from = firstRow;
    if (presentEras.length > 0) {
      const lastEnd = endMap.get(presentEras[presentEras.length - 1]);
      if (lastEnd !== undefined) {
        firstRow = lastEnd;
      }
    }
    const labelSource = presentEras.length > 0 ? presentEras : [def.eras[0]];
    const names: string[] = [];
    for (let j = 0; j < labelSource.length; j++) {
      names.push(timelineEraInfo(labelSource[j]).name);
    }
    let count = 0;
    for (let j = 0; j < presentEras.length; j++) {
      count += index.counts.get(presentEras[j]) ?? 0;
    }
    let waits = false;
    if (closed !== undefined) {
      for (let j = 0; j < def.eras.length; j++) {
        if (!closed.has(def.eras[j])) {
          waits = true;
          break;
        }
      }
    }
    cells.push({
      glyph: def.glyph,
      label: names.join('、'),
      eras: presentEras,
      count,
      firstRow: from,
      endRow: firstRow,
      waits
    });
  }
  return cells;
}

export function rowIndexForEra(rows: ReadonlyArray<TimelineRow>, era: TimelineEra): number {
  for (let i = 0; i < rows.length; i++) {
    if (rows[i].era === era) {
      return i;
    }
  }
  return 0;
}

export function rowIndexForYear(rows: ReadonlyArray<TimelineRow>, year: number): number {
  let best = -1;
  let bestYear = Number.POSITIVE_INFINITY;
  let last = -1;
  for (let i = 0; i < rows.length; i++) {
    const row = rows[i];
    if ((row.kind === 'entry' || row.kind === 'group') && row.year !== null) {
      last = i;
      if (row.year >= year && row.year < bestYear) {
        best = i;
        bestYear = row.year;
      }
    }
  }
  if (best >= 0) {
    return best;
  }
  return last >= 0 ? last : Math.max(0, rows.length - 1);
}

export function rowIndexInEra(rows: ReadonlyArray<TimelineRow>, era: TimelineEra, year: number): number {
  for (let i = 0; i < rows.length; i++) {
    const row = rows[i];
    if (row.era === era && (row.kind === 'entry' || row.kind === 'group') && row.year !== null && row.year >= year) {
      return i;
    }
  }
  return rowIndexForEra(rows, era);
}

export interface TimelineReignMatch {
  readonly era: TimelineEra;
  readonly year: number;
  readonly polity: string | null;
  readonly dateLabel: string;
}

export function lookupReign(index: TimelineIndex, query: string): TimelineReignMatch[] {
  const title = query.trim();
  if (title.length === 0) {
    return [];
  }
  const matches: TimelineReignMatch[] = [];
  for (let i = 0; i < TIMELINE_ERAS.length; i++) {
    const era = TIMELINE_ERAS[i].era;
    const list = index.onAxis.get(era);
    if (list === undefined) {
      continue;
    }
    for (let j = 0; j < list.length; j++) {
      const e = list[j];
      if (e.dateLabel !== null && e.dateLabel.startsWith(title)) {
        matches.push({
          era,
          year: e.startYear,
          polity: e.polity,
          dateLabel: e.dateLabel
        });
        break;
      }
    }
  }
  return matches;
}

export interface TimelineYearBar {
  readonly bucket: number;
  readonly fraction: number;
  readonly width: number;
  readonly height: number;
}

export function buildYearBars(index: TimelineIndex): TimelineYearBar[] {
  const spanYears = Math.max(1, TIMELINE_NOW_YEAR - SCALE_START_YEAR);
  const buckets = new Map<number, number>();
  let largest = 1;
  index.onAxis.forEach((entries: TimelineEntry[]) => {
    for (let i = 0; i < entries.length; i++) {
      const b = Math.floor((entries[i].startYear - SCALE_START_YEAR) / BAR_BUCKET_YEARS);
      const next = (buckets.get(b) ?? 0) + 1;
      buckets.set(b, next);
      if (next > largest) {
        largest = next;
      }
    }
  });
  const keys: number[] = [];
  buckets.forEach((_v: number, k: number) => {
    keys.push(k);
  });
  keys.sort((a: number, b: number) => a - b);
  const bars: TimelineYearBar[] = [];
  for (let i = 0; i < keys.length; i++) {
    const b = keys[i];
    const count = buckets.get(b) ?? 0;
    bars.push({
      bucket: b,
      fraction: (b * BAR_BUCKET_YEARS) / spanYears,
      width: BAR_BUCKET_YEARS / spanYears,
      height: Math.max(BAR_MIN_HEIGHT, Math.round((count / largest) * BAR_MAX_HEIGHT))
    });
  }
  return bars;
}
