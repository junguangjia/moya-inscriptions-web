import { beforeEach, describe, expect, it, vi } from "vitest";

import {
  createTimelineFixture,
  cutTimeline,
} from "../../../qa/home/timeline-fixture";
import { MEDIA_SIZES } from "../../media/responsive-media";
import {
  TIMELINE_CHAPTERS,
  TIMELINE_ERAS,
  TIMELINE_RAIL,
  buildChapterSegments,
  buildRailCells,
  buildTimelineIndex,
  buildTimelineRows,
  buildYearBars,
  closedTimelineEras,
  estimateRowHeight,
  estimateTextWidth,
  foldTimelineGroups,
  listedTimelineEras,
  lookupReign,
  measureByRuns,
  prefixOffsets,
  railCellIndexOfEra,
  railRowAt,
  rowIndexAtOffset,
  rowIndexForEra,
  rowIndexForYear,
  rowIndexInEra,
  timelineColumns,
  timelineContentWidth,
  TIMELINE_NOW_YEAR,
  timelineEntryDate,
  timelineEntryMeta,
  timelineEntryRegime,
  timelineEntryTag,
  timelineEraInfo,
  timelineEraOf,
  timelineMarkerYear,
  timelineMediaBox,
  timelinePositionAt,
  timelinePostCountText,
  timelineStartOf,
  timelineTitleWidth,
  TIMELINE_TITLE_COUNT_GAP,
  timelineWindowRange,
  timelineYearFraction,
} from "./timeline-model";

import type { MediaId, TimelineEntry, TimelineManifest } from "@moya/contracts";
import type { TimelineEra, TimelineRow } from "./timeline-model";

const media = (width: number, height: number) => ({
  alt: "虚构图",
  height,
  id: "media-fixture" as MediaId,
  kind: "image" as const,
  src: "https://media.invalid/fixture.jpg",
  width,
});

let serial = 0;
const entry = (overrides: Partial<TimelineEntry> = {}): TimelineEntry => {
  serial += 1;
  return {
    id: `row-${serial}`,
    title: `虚构南寺碑${serial}`,
    fullTitle: `唐虚构南寺碑${serial}`,
    startYear: 700,
    endYear: 700,
    precision: "year",
    dateLabel: "虚元八年",
    onAxis: true,
    chapter: "唐",
    polity: "唐",
    disputed: false,
    groupId: null,
    groupTitle: null,
    province: "虚构西州",
    holder: "虚构碑林",
    catalogId: null,
    media: null,
    ...overrides,
  } as TimelineEntry;
};

const groupMembers = (
  count: number,
  id: string,
  overrides: Partial<TimelineEntry> = {},
) =>
  Array.from({ length: count }, () =>
    entry({ groupId: id, groupTitle: `虚构${id}诸刻`, ...overrides }),
  );

const kinds = (rows: readonly TimelineRow[]) => rows.map((row) => row.kind);

const inEra = (rows: readonly TimelineRow[], era: TimelineEra) =>
  rows.filter((row) => row.era === era);

/** A generated archive larger than the real one, with every row kind. */
const largeDataset = (): readonly TimelineEntry[] => {
  const rows: TimelineEntry[] = [];
  const chapters = TIMELINE_CHAPTERS.filter(
    ({ chapter }) => !["商", "西周", "春秋", "民国", "当代"].includes(chapter),
  );
  chapters.forEach(({ chapter, startYear, endYear }, chapterIndex) => {
    const end = endYear ?? 2000;
    for (let at = 0; at < 120; at += 1) {
      const year = startYear + Math.floor(((end - startYear) * at) / 120);
      const startsAt = year === 0 ? 1 : year;
      rows.push(
        entry({
          chapter,
          polity: chapter,
          startYear: startsAt,
          endYear: at % 5 === 0 ? Math.max(startsAt + 3, 1) : startsAt,
          precision:
            at % 11 === 0
              ? "multi"
              : at % 5 === 0
                ? "reign"
                : at % 7 === 0
                  ? "period"
                  : "year",
          disputed: at % 13 === 0,
          ...(at % 17 === 0
            ? {
                catalogId: `catalog-${chapterIndex}-${at}` as never,
                media: at % 2 === 0 ? media(600, 420) : media(360, 520),
              }
            : {}),
        }),
      );
    }
    rows.push(
      entry({
        chapter,
        polity: chapter,
        onAxis: false,
        precision: "dynasty",
        startYear,
        endYear: end,
        dateLabel: null,
      }),
    );
  });
  rows.push(
    ...groupMembers(23, "yunfeng", {
      chapter: "南北朝",
      startYear: 511,
      endYear: 511,
    }),
    ...groupMembers(10, "shijing", {
      chapter: "东汉",
      startYear: 175,
      endYear: 183,
      precision: "reign",
    }),
    ...groupMembers(4, "longmen", {
      chapter: "南北朝",
      onAxis: false,
      startYear: 500,
      endYear: 520,
    }),
    ...Array.from({ length: 9 }, () =>
      entry({ chapter: "唐", startYear: 720, endYear: 720 }),
    ),
    entry({ chapter: "民国", startYear: 1912, endYear: 1912 }),
    entry({ chapter: "民国", startYear: 1940, endYear: 1940 }),
  );
  return rows;
};

const metrics = {
  layout: "phone",
  listWidth: 390,
  measure: estimateTextWidth,
} as const;

const CONTRACT_CHAPTERS = [
  "商",
  "西周",
  "春秋",
  "战国",
  "秦",
  "西汉",
  "东汉",
  "三国",
  "两晋",
  "南北朝",
  "隋",
  "唐",
  "五代十国",
  "宋辽金夏",
  "元",
  "明",
  "清",
  "民国",
  "当代",
];

/** Every heading in display order, a chapter's own name last where it is a rest. */
const DISPLAY_ERAS = [
  "商",
  "西周",
  "春秋",
  "战国",
  "秦",
  "西汉",
  "新莽",
  "东汉",
  "曹魏",
  "蜀汉",
  "孙吴",
  "三国",
  "西晋",
  "东晋",
  "十六国",
  "高句丽",
  "两晋",
  "北魏",
  "东魏",
  "西魏",
  "北齐",
  "北周",
  "南朝宋",
  "南朝齐",
  "南朝梁",
  "南朝陈",
  "南北朝",
  "隋",
  "唐",
  "五代",
  "十国",
  "五代十国",
  "辽",
  "宋",
  "高丽",
  "宋辽金夏",
  "西夏",
  "金",
  "元",
  "明",
  "清",
  "民国",
  "当代",
];

describe("chapter and era tables", () => {
  it("keeps the contract's chapters and splits them into eras in order", () => {
    expect(TIMELINE_CHAPTERS.map(({ chapter }) => chapter)).toEqual(
      CONTRACT_CHAPTERS,
    );
    expect(TIMELINE_ERAS.map(({ era }) => era)).toEqual(DISPLAY_ERAS);
    expect([...new Set(TIMELINE_ERAS.map(({ chapter }) => chapter))]).toEqual(
      CONTRACT_CHAPTERS,
    );
    expect(timelineEraInfo("商").name).toBe("晚商");
    expect(timelineEraInfo("西汉")).toMatchObject({
      name: "西汉",
      startYear: -206,
      endYear: 8,
    });
    expect(timelineEraInfo("新莽")).toMatchObject({
      startYear: 9,
      endYear: 23,
    });
    expect(timelineEraInfo("当代").endYear).toBeNull();
    // The rests: a split chapter's own name, last resort for its rows.
    expect(
      TIMELINE_ERAS.filter(({ rest }) => rest).map(({ era }) => era),
    ).toEqual(["三国", "两晋", "南北朝", "五代十国", "宋辽金夏"]);
  });

  it("maps the rail glyphs in order onto every era once", () => {
    expect(TIMELINE_RAIL.map(({ glyph }) => glyph).join("")).toBe(
      "商周春战秦汉三晋北南隋唐五辽宋夏金元明清民今",
    );
    expect(TIMELINE_RAIL.flatMap(({ eras }) => eras)).toEqual(DISPLAY_ERAS);
    expect(railCellIndexOfEra("东汉")).toBe(railCellIndexOfEra("西汉"));
    // 辽, 宋, 西夏 and 金 each have a cell of their own.
    expect(
      new Set(
        (["辽", "宋", "西夏", "金"] as const).map((era) =>
          railCellIndexOfEra(era),
        ),
      ).size,
    ).toBe(4);
  });
});

describe("eras", () => {
  const eraOf = (chapter: TimelineEntry["chapter"], polity: string | null) =>
    timelineEraOf({ chapter, polity });

  it("puts each dynasty of a mixed chapter under its own heading", () => {
    expect(eraOf("宋辽金夏", "北宋")).toBe("宋");
    expect(eraOf("宋辽金夏", "南宋")).toBe("宋");
    expect(eraOf("宋辽金夏", "辽")).toBe("辽");
    expect(eraOf("宋辽金夏", "金")).toBe("金");
    expect(eraOf("宋辽金夏", "西夏")).toBe("西夏");
    expect(eraOf("宋辽金夏", "大理国")).toBe("宋");
    expect(eraOf("宋辽金夏", "高丽")).toBe("高丽");
    expect(eraOf("南北朝", "北魏")).toBe("北魏");
    expect(eraOf("南北朝", "刘宋")).toBe("南朝宋");
    expect(eraOf("南北朝", "梁")).toBe("南朝梁");
    expect(eraOf("两晋", "前秦")).toBe("十六国");
    expect(eraOf("三国", "吴")).toBe("孙吴");
    expect(eraOf("五代十国", "后蜀")).toBe("十国");
    expect(eraOf("西汉", "新莽")).toBe("新莽");
  });

  it("reads a name that two periods share by the row's chapter", () => {
    // 吴 of 春秋 is not 孙吴, and a 宋 text recut under 清 stays with 清.
    expect(eraOf("春秋", "吴")).toBe("春秋");
    expect(eraOf("五代十国", "吴")).toBe("十国");
    expect(eraOf("清", "宋")).toBe("清");
    // Neighbours that share only the border year: a recut stays with its
    // chapter, and 秦 the state is not 秦 the dynasty.
    expect(eraOf("清", "明")).toBe("清");
    expect(eraOf("明", "元")).toBe("明");
    expect(eraOf("战国", "秦")).toBe("战国");
    expect(eraOf("南北朝", "宋")).toBe("南北朝");
    expect(eraOf("西汉", "汉")).toBe("西汉");
    expect(eraOf("东汉", "汉")).toBe("东汉");
  });

  it("keeps a dynasty whole across a chapter's border", () => {
    // The chapter follows a row's year, so one dynasty can carry two of them.
    expect(eraOf("五代十国", "辽")).toBe("辽");
    expect(eraOf("两晋", "北魏")).toBe("北魏");
    expect(eraOf("南北朝", "北凉")).toBe("十六国");
    expect(eraOf("南北朝", "高句丽")).toBe("高句丽");
    expect(eraOf("宋辽金夏", "蒙古")).toBe("元");
    expect(eraOf("元", "南宋")).toBe("宋");
    const splitOff: string[] = [];
    for (const { era, own, holds, rest, startYear, endYear } of TIMELINE_ERAS) {
      if (rest) continue;
      for (const chapter of TIMELINE_CHAPTERS) {
        const overlaps =
          chapter.startYear < (endYear ?? 3000) &&
          startYear < (chapter.endYear ?? 3000);
        // 汉 and 吴 name two dynasties each; the row's chapter tells which.
        for (const polity of [...own, ...holds])
          if (
            overlaps &&
            !["汉", "吴"].includes(polity) &&
            eraOf(chapter.chapter, polity) !== era
          )
            splitOff.push(`${polity} in ${chapter.chapter}`);
      }
    }
    expect(splitOff).toEqual([]);
  });

  it("keeps a row whose dynasty is unknown under its chapter's name", () => {
    expect(eraOf("宋辽金夏", null)).toBe("宋辽金夏");
    expect(eraOf("南北朝", "北朝")).toBe("南北朝");
    expect(eraOf("唐", "吐蕃")).toBe("唐");
    expect(eraOf("唐", null)).toBe("唐");
  });

  it("lists held eras only, and an empty chapter once under its own name", () => {
    const listed = listedTimelineEras(
      buildTimelineIndex([
        entry({ chapter: "宋辽金夏", polity: "金", startYear: 1150 }),
        entry({ chapter: "宋辽金夏", polity: "辽", startYear: 1000 }),
      ]),
    ).map(({ era }) => era);
    expect(listed).toEqual(
      CONTRACT_CHAPTERS.flatMap((chapter) =>
        chapter === "宋辽金夏" ? ["辽", "金"] : [chapter],
      ),
    );
  });

  it("names on the row only what the heading and the date do not say", () => {
    const regime = (overrides: Partial<TimelineEntry>) =>
      timelineEntryRegime(entry(overrides));
    expect(regime({ chapter: "两晋", polity: "前秦" })).toBe("前秦");
    expect(regime({ chapter: "唐", polity: "武周" })).toBe("武周");
    expect(regime({ chapter: "宋辽金夏", polity: "大理国" })).toBe("大理国");
    expect(regime({ chapter: "宋辽金夏", polity: "北宋" })).toBeNull();
    expect(regime({ chapter: "三国", polity: "魏" })).toBeNull();
    expect(regime({ polity: null })).toBeNull();
    expect(
      regime({ chapter: "两晋", polity: "后燕", dateLabel: "后燕虚元十年" }),
    ).toBeNull();
  });
});

describe("rows", () => {
  it("gives empty chapters a text row and ends on the 今 marker", () => {
    const rows = buildTimelineRows(buildTimelineIndex([entry()]));
    expect(rows[0]).toMatchObject({ kind: "empty", era: "商" });
    expect(rows.at(-2)).toMatchObject({ kind: "empty", era: "当代" });
    expect(rows.at(-1)).toMatchObject({ kind: "marker", era: "当代" });
    expect(inEra(rows, "唐").map(({ kind }) => kind)).toEqual([
      "head",
      "entry",
    ]);
  });

  it("gives a chapter of off-axis rows only its head, then 年代不详", () => {
    const first = entry({
      chapter: "战国",
      onAxis: false,
      startYear: -300,
      endYear: -300,
    });
    const second = entry({
      chapter: "战国",
      onAxis: false,
      startYear: -250,
      endYear: -250,
    });
    const rows = inEra(
      buildTimelineRows(buildTimelineIndex([second, first])),
      "战国",
    );
    expect(kinds(rows)).toEqual(["head", "undated", "entry", "entry"]);
    expect(rows[1]).toMatchObject({ key: "undated:战国" });
    // The index's order: by start year, then the API's position.
    expect(rows.slice(2)).toMatchObject([{ entry: first }, { entry: second }]);
  });

  it("closes a chapter with its off-axis rows, which carry no year", () => {
    const offAxis = entry({
      onAxis: false,
      precision: "dynasty",
      dateLabel: null,
      startYear: 618,
      endYear: 907,
    });
    const rows = inEra(
      buildTimelineRows(
        buildTimelineIndex([offAxis, entry({ startYear: 700, endYear: 700 })]),
      ),
      "唐",
    );
    expect(kinds(rows)).toEqual(["head", "entry", "undated", "entry"]);
    expect(rows[3]).toEqual({
      kind: "entry",
      key: `entry:${offAxis.id}`,
      era: "唐",
      entry: offAxis,
      year: null,
      yearLines: null,
      mark: "none",
    });
  });

  it("keeps the index's order under 年代不详, with no media first", () => {
    const plain = entry({ onAxis: false, title: "甲" });
    const pictured = entry({
      onAxis: false,
      title: "乙",
      catalogId: "catalog-undated" as never,
      media: media(600, 400),
    });
    const disputed = entry({ onAxis: false, title: "丙", disputed: true });
    const rows = inEra(
      buildTimelineRows(buildTimelineIndex([plain, pictured, disputed])),
      "唐",
    ).slice(2);
    expect(
      rows.map((row) => (row.kind === "entry" ? row.entry.title : row.kind)),
    ).toEqual(["甲", "乙", "丙"]);
    // A dispute keeps its tag in the meta, but no ring: it has no year.
    expect(rows.map((row) => row.kind === "entry" && row.mark)).toEqual([
      "none",
      "none",
      "none",
    ]);
    const tagged = rows[2]!;
    expect(tagged.kind === "entry" && timelineEntryTag(tagged.entry)).toEqual({
      kind: "disputed",
      text: "异说",
    });
    expect(
      rows
        .slice(0, 2)
        .map((row) => row.kind === "entry" && timelineEntryTag(row.entry)),
    ).toEqual([null, null]);
  });

  it("orders one year by media, then group, then position", () => {
    const plainFirst = entry({ title: "甲" });
    const group = groupMembers(3, "g1");
    const withMedia = entry({
      title: "乙",
      catalogId: "catalog-a" as never,
      media: media(600, 400),
    });
    const plainLast = entry({ title: "丙" });
    const rows = inEra(
      buildTimelineRows(
        buildTimelineIndex([plainFirst, ...group, withMedia, plainLast]),
      ),
      "唐",
    ).slice(1);
    expect(
      rows.map((row) =>
        row.kind === "entry"
          ? row.entry.title
          : row.kind === "group"
            ? "组"
            : row.kind,
      ),
    ).toEqual(["乙", "组", "甲", "丙"]);
  });

  it("prints each year text once in a year and marks only its first row", () => {
    const rows = inEra(
      buildTimelineRows(
        buildTimelineIndex([
          entry({ startYear: 147, endYear: 147 }),
          entry({ startYear: 147, endYear: 147 }),
          entry({
            startYear: 147,
            endYear: 149,
            precision: "reign",
            chapter: "唐",
          }),
          entry({ startYear: 147, endYear: 147, disputed: true }),
        ]),
      ),
      "唐",
    ).slice(1);
    expect(
      rows.map((row) => (row.kind === "entry" ? row.yearLines : "other")),
    ).toEqual([["147"], null, ["147", "–149"], null]);
    expect(
      rows.map((row) => (row.kind === "entry" ? row.mark : "other")),
    ).toEqual(["dot", "none", "bar", "ring"]);
  });

  it("picks marks from precision, with a dispute overriding", () => {
    const marks = (overrides: Partial<TimelineEntry>) => {
      const rows = buildTimelineRows(buildTimelineIndex([entry(overrides)]));
      return rows.find((row) => row.kind === "entry");
    };
    expect(marks({ precision: "year" })).toMatchObject({ mark: "dot" });
    expect(marks({ precision: "reign" })).toMatchObject({ mark: "bar" });
    expect(marks({ precision: "period" })).toMatchObject({ mark: "bar" });
    expect(marks({ precision: "multi" })).toMatchObject({ mark: "multi" });
    expect(marks({ precision: "multi", disputed: true })).toMatchObject({
      mark: "ring",
    });
  });

  it("adds gap rows of 20 or more inside a chapter, never across chapters", () => {
    const rows = buildTimelineRows(
      buildTimelineIndex([
        entry({ chapter: "西汉", startYear: -149, endYear: -149 }),
        entry({ chapter: "西汉", startYear: -56, endYear: -56 }),
        entry({ chapter: "西汉", startYear: -26, endYear: -26 }),
        entry({ chapter: "西汉", startYear: -7, endYear: -7 }),
        entry({ chapter: "西汉", startYear: 7, endYear: 7 }),
        entry({ chapter: "东汉", startYear: 200, endYear: 200 }),
      ]),
    );
    expect(
      rows.filter((row) => row.kind === "gap").map((row) => row.years),
    ).toEqual([93, 30]);
    expect(kinds(inEra(rows, "东汉"))).toEqual(["head", "entry"]);
  });

  it("does not count a gap against a year the group has folded away", () => {
    const rows = inEra(
      buildTimelineRows(
        buildTimelineIndex([
          entry({ startYear: 640, endYear: 640 }),
          ...groupMembers(3, "g2", { startYear: 650, endYear: 700 }),
          entry({ startYear: 660, endYear: 660 }),
        ]),
      ),
      "唐",
    ).slice(1);
    expect(kinds(rows)).toEqual(["entry", "group", "entry"]);
  });
});

describe("group folding", () => {
  it("folds three members and leaves two alone", () => {
    const rows = inEra(
      buildTimelineRows(
        buildTimelineIndex([
          ...groupMembers(3, "fold"),
          ...groupMembers(2, "keep", { startYear: 701, endYear: 701 }),
        ]),
      ),
      "唐",
    );
    expect(kinds(rows)).toEqual(["head", "group", "entry", "entry"]);
    expect(rows[1]).toMatchObject({
      expanded: false,
      title: "虚构fold诸刻",
      mark: "dot",
    });
  });

  it("folds a group spanning years under its first member with a reign bar", () => {
    const members = [
      entry({
        groupId: "s",
        groupTitle: "虚构石经",
        startYear: 175,
        endYear: 175,
      }),
      entry({
        groupId: "s",
        groupTitle: "虚构石经",
        startYear: 176,
        endYear: 180,
      }),
      entry({
        groupId: "s",
        groupTitle: "虚构石经",
        startYear: 178,
        endYear: 183,
      }),
    ];
    const rows = inEra(buildTimelineRows(buildTimelineIndex(members)), "唐");
    expect(rows[1]).toMatchObject({
      kind: "group",
      year: 175,
      endYear: 183,
      mark: "bar",
      yearLines: ["175", "–183"],
    });
  });

  it("summarises whole member names and marks what it cuts", () => {
    const long = groupMembers(23, "yunfeng");
    const row = buildTimelineRows(buildTimelineIndex(long)).find(
      (candidate) => candidate.kind === "group",
    );
    expect(row?.kind === "group" && row.summary.endsWith("……")).toBe(true);
    const short = groupMembers(3, "short");
    const shortRow = buildTimelineRows(buildTimelineIndex(short)).find(
      (candidate) => candidate.kind === "group",
    );
    expect(shortRow?.kind === "group" && shortRow.summary).toBe(
      short.map(({ title }) => title).join("、"),
    );
  });

  it("treats on-axis and off-axis members of one id separately", () => {
    const items = foldTimelineGroups(groupMembers(4, "g3"), "scope");
    expect(items).toHaveLength(1);
    expect(items[0]).toMatchObject({ type: "group", groupKey: "scope:g3" });
    const index = buildTimelineIndex([
      ...groupMembers(2, "split"),
      ...groupMembers(3, "split", { onAxis: false }),
    ]);
    const rows = inEra(buildTimelineRows(index), "唐");
    expect(kinds(rows)).toEqual(["head", "entry", "entry", "undated", "group"]);
  });

  it("folds a group of three under 年代不详 and leaves a pair plain", () => {
    const index = buildTimelineIndex([
      entry({ onAxis: false, title: "前" }),
      ...groupMembers(3, "caves", { onAxis: false }),
      ...groupMembers(2, "pair", { onAxis: false }),
    ]);
    const rows = inEra(buildTimelineRows(index), "唐");
    expect(kinds(rows)).toEqual([
      "head",
      "undated",
      "entry",
      "group",
      "entry",
      "entry",
    ]);
    // The group stands where its first member does, with no year or mark.
    expect(rows[3]).toMatchObject({
      key: "group:undated:唐:caves",
      groupKey: "undated:唐:caves",
      title: "虚构caves诸刻",
      year: null,
      endYear: null,
      yearLines: null,
      mark: "none",
      expanded: false,
    });
    const opened = inEra(
      buildTimelineRows(index, new Set(["undated:唐:caves"])),
      "唐",
    );
    expect(opened.map(({ key }) => key)).toEqual(rows.map(({ key }) => key));
    expect(opened[3]).toMatchObject({
      expanded: true,
      sizeKey: "group:undated:唐:caves:open",
    });
  });

  it("keeps rows above and below in order when a group expands", () => {
    const dataset = largeDataset();
    const index = buildTimelineIndex(dataset);
    const collapsed = buildTimelineRows(index);
    const groupAt = collapsed.findIndex((row) => row.kind === "group");
    const group = collapsed[groupAt];
    if (group?.kind !== "group") throw new Error("No group row");
    const opened = buildTimelineRows(index, new Set([group.groupKey]));

    expect(opened).toHaveLength(collapsed.length);
    expect(opened.map(({ key }) => key)).toEqual(
      collapsed.map(({ key }) => key),
    );
    expect(opened[groupAt]).toMatchObject({ kind: "group", expanded: true });

    const collapsedHeights = collapsed.map((row) =>
      estimateRowHeight(row, metrics),
    );
    const openedHeights = opened.map((row) => estimateRowHeight(row, metrics));
    const before = prefixOffsets(collapsedHeights);
    const after = prefixOffsets(openedHeights);
    const growth = openedHeights[groupAt]! - collapsedHeights[groupAt]!;
    expect(growth).toBeGreaterThan(0);
    for (let at = 0; at <= groupAt; at += 1) expect(after[at]).toBe(before[at]);
    for (let at = groupAt + 1; at < before.length; at += 1)
      expect(after[at]).toBe(before[at]! + growth);
    for (let at = 1; at < after.length; at += 1)
      expect(after[at]).toBeGreaterThan(after[at - 1]!);
  });
});

describe("a crowded year", () => {
  const crowded = (count: number) =>
    Array.from({ length: count }, () =>
      entry({ startYear: 720, endYear: 720 }),
    );

  it("shows every row of a year, however many share it", () => {
    for (const count of [7, 8, 9, 40]) {
      const rows = inEra(
        buildTimelineRows(buildTimelineIndex(crowded(count))),
        "唐",
      );
      expect(kinds(rows)).toEqual([
        "head",
        ...Array.from({ length: count }, () => "entry"),
      ]);
    }
  });

  it("folds only a group, in the media, group, text order", () => {
    const withMedia = entry({
      startYear: 720,
      endYear: 720,
      catalogId: "catalog-crowded" as never,
      media: media(600, 400),
    });
    const rows = inEra(
      buildTimelineRows(
        buildTimelineIndex([
          ...crowded(6),
          ...groupMembers(3, "g4", { startYear: 720, endYear: 720 }),
          ...groupMembers(2, "pair", { startYear: 720, endYear: 720 }),
          withMedia,
        ]),
      ),
      "唐",
    ).slice(1);
    expect(kinds(rows)).toEqual([
      "entry",
      "group",
      ...Array.from({ length: 8 }, () => "entry"),
    ]);
    expect(rows[0]).toMatchObject({ kind: "entry", entry: withMedia });
    expect(rows[1]).toMatchObject({ kind: "group", groupKey: "axis:唐:g4" });
  });

  it("reads each of its rows as that year, and jumps to its first row", () => {
    const list = buildTimelineRows(
      buildTimelineIndex([
        ...crowded(12),
        entry({ startYear: 730, endYear: 730 }),
      ]),
    );
    const first = list.findIndex((row) => row.kind === "entry");
    for (let at = first; at < first + 12; at += 1)
      expect(timelinePositionAt(list, at)).toMatchObject({
        label: "720 · 唐",
        year: 720,
      });
    expect(rowIndexForYear(list, 720)).toBe(first);
    expect(rowIndexForYear(list, 721)).toBe(first + 12);
  });
});

describe("positions", () => {
  const dataset = largeDataset();
  const index = buildTimelineIndex(dataset);
  const rows = buildTimelineRows(index);

  it("covers every row kind in the generated dataset", () => {
    expect(new Set(kinds(rows))).toEqual(
      new Set(["head", "empty", "marker", "entry", "group", "gap", "undated"]),
    );
    expect(new Set(rows.map(({ key }) => key)).size).toBe(rows.length);
  });

  it("shows every entry once, on the axis or under 年代不详", () => {
    const shown = rows.flatMap((row) =>
      row.kind === "entry"
        ? [row.entry.id]
        : row.kind === "group"
          ? row.entries.map(({ id }) => id)
          : [],
    );
    expect(shown).toHaveLength(dataset.length);
    expect(new Set(shown)).toEqual(new Set(dataset.map(({ id }) => id)));
    expect(rows.filter(({ kind }) => kind === "undated")).toHaveLength(
      index.offAxis.size,
    );
  });

  it("reads the row's own year and polity", () => {
    const row = buildTimelineRows(
      buildTimelineIndex([
        entry({
          startYear: 511,
          endYear: 511,
          polity: "北魏",
          chapter: "南北朝",
        }),
      ]),
    );
    const at = row.findIndex((candidate) => candidate.kind === "entry");
    expect(timelinePositionAt(row, at)).toMatchObject({
      label: "511 · 北魏",
      year: 511,
    });
  });

  it("reads a head and a gap as the row they introduce", () => {
    const list = buildTimelineRows(
      buildTimelineIndex([
        entry({
          chapter: "西汉",
          polity: "西汉",
          startYear: -149,
          endYear: -149,
        }),
        entry({
          chapter: "西汉",
          polity: "西汉",
          startYear: -56,
          endYear: -56,
        }),
      ]),
    );
    const head = list.findIndex((row) => row.key === "head:西汉");
    const gap = list.findIndex((row) => row.kind === "gap");
    expect(timelinePositionAt(list, head)?.label).toBe("前149 · 西汉");
    expect(timelinePositionAt(list, gap)?.label).toBe("前56 · 西汉");
  });

  it("reads 年代不详, an empty chapter and the final marker", () => {
    const list = buildTimelineRows(
      buildTimelineIndex([
        entry({ onAxis: false, chapter: "唐" }),
        ...groupMembers(3, "undated-position", { onAxis: false }),
      ]),
    );
    const heading = list.findIndex((row) => row.kind === "undated");
    for (const at of [heading, heading + 1, heading + 2])
      expect(timelinePositionAt(list, at)).toEqual({
        era: "唐",
        name: "唐",
        yearText: "年代不详",
        label: "唐 · 年代不详",
        year: null,
      });
    expect(list[heading + 2]).toMatchObject({ kind: "group" });
    expect(timelinePositionAt(list, 0)).toMatchObject({
      label: "约前1250 · 晚商",
      year: null,
    });
    expect(timelinePositionAt(list, list.length - 1)?.label).toBe(
      `${new Date().getFullYear()} · 今`,
    );
    const head = list.findIndex((row) => row.key === "head:唐");
    expect(timelinePositionAt(list, head)?.label).toBe("唐");
    expect(timelinePositionAt(list, list.length)).toBeNull();
  });

  it("keeps the markers at the chapter's last on-axis year under 年代不详", () => {
    const list = buildTimelineRows(
      buildTimelineIndex([
        entry({ startYear: 650, endYear: 650 }),
        entry({ startYear: 720, endYear: 760 }),
        entry({ onAxis: false, startYear: 618, endYear: 907 }),
        entry({ onAxis: false, startYear: 618, endYear: 907 }),
        // A chapter with no axis row at all.
        entry({
          chapter: "五代十国",
          polity: null,
          onAxis: false,
          startYear: 907,
        }),
      ]),
    );
    const marker = (at: number) =>
      timelineMarkerYear(list, at, timelinePositionAt(list, at));
    const heading = list.findIndex((row) => row.key === "undated:唐");
    for (const at of [heading, heading + 1, heading + 2]) {
      // The URL keeps the last year it wrote; the markers stay put.
      expect(timelinePositionAt(list, at)?.year).toBeNull();
      expect(marker(at)).toBe(720);
    }
    // An axis row stands at its own year, as before.
    expect(marker(heading - 1)).toBe(720);
    expect(marker(list.findIndex((row) => row.kind === "entry"))).toBe(650);
    // Without an axis row, the chapter's end; a head alone, its start.
    const fiveDynasties = list.findIndex(
      (row) => row.key === "undated:五代十国",
    );
    expect(marker(fiveDynasties)).toBe(timelineEraInfo("五代十国").endYear);
    expect(marker(fiveDynasties - 1)).toBe(
      timelineEraInfo("五代十国").startYear,
    );
    // An empty chapter keeps its start, and nothing past the rows has one.
    const empty = list.findIndex((row) => row.kind === "empty");
    expect(marker(empty)).toBe(timelineEraInfo(list[empty]!.era).startYear);
    expect(timelineMarkerYear(list, list.length, null)).toBeNull();
  });

  it("reads a head over axis rows as its first row, not as 年代不详", () => {
    const list = buildTimelineRows(
      buildTimelineIndex([
        entry({ onAxis: false, startYear: 618, endYear: 907 }),
        entry({ startYear: 700, endYear: 700 }),
      ]),
    );
    const head = list.findIndex((row) => row.key === "head:唐");
    expect(timelinePositionAt(list, head)).toMatchObject({
      label: "700 · 唐",
      year: 700,
    });
  });

  it("never lands a year or a reign choice on a row with no year", () => {
    const list = buildTimelineRows(
      buildTimelineIndex([
        entry({ startYear: 700, endYear: 700 }),
        entry({ onAxis: false, startYear: 720, endYear: 720 }),
        entry({
          chapter: "明",
          onAxis: false,
          startYear: 1400,
          endYear: 1400,
        }),
      ]),
    );
    const axis = list.findIndex((row) => row.kind === "entry");
    expect(rowIndexForYear(list, 710)).toBe(axis);
    expect(rowIndexForYear(list, 1400)).toBe(axis);
    // A chapter with no axis row lands on its head.
    expect(rowIndexInEra(list, "明", 1400)).toBe(
      list.findIndex((row) => row.key === "head:明"),
    );
  });

  it("lands a year with no entry on the next entry", () => {
    const list = buildTimelineRows(
      buildTimelineIndex([
        entry({ startYear: 700, endYear: 700 }),
        entry({ startYear: 720, endYear: 720 }),
      ]),
    );
    const year = (target: number) => {
      const row = list[rowIndexForYear(list, target)];
      return row?.kind === "entry" ? row.entry.startYear : null;
    };
    expect(year(700)).toBe(700);
    expect(year(701)).toBe(720);
    expect(year(-300)).toBe(700);
    // Past the last entry the jump rests on it.
    expect(year(2000)).toBe(720);
  });

  it("prefers the nearest later year across overlapping eras", () => {
    const list = buildTimelineRows(
      buildTimelineIndex([
        entry({ chapter: "三国", startYear: 270, endYear: 270 }),
        entry({ chapter: "两晋", startYear: 266, endYear: 266 }),
      ]),
    );
    expect(list[rowIndexForYear(list, 265)]).toMatchObject({
      era: "两晋",
      year: 266,
    });
    expect(rowIndexInEra(list, "三国", 265)).toBe(
      list.findIndex((row) => row.kind === "entry" && row.era === "三国"),
    );
  });

  it("finds an era's first row", () => {
    expect(rows[rowIndexForEra(rows, "东汉")]?.key).toBe("head:东汉");
    expect(rows[rowIndexForEra(rows, "春秋")]?.key).toBe("empty:春秋");
  });

  it("partitions the rows into rail cells that count their eras", () => {
    const cells = buildRailCells(index, rows);
    expect(cells).toHaveLength(22);
    expect(cells[0]).toMatchObject({ glyph: "商", count: 0 });
    expect(cells[0]?.firstRow).toBe(0);
    cells.slice(1).forEach((cell, at) => {
      expect(cell.firstRow).toBe(cells[at]?.endRow);
    });
    expect(cells.at(-1)?.endRow).toBe(rows.length);
    const han = cells.find(({ glyph }) => glyph === "汉");
    expect(han?.count).toBe(
      (index.counts.get("西汉") ?? 0) + (index.counts.get("东汉") ?? 0),
    );
    expect(han?.label).toBe("西汉、东汉");
    // No row of this list says 辽: its cell is empty and takes no row.
    const liao = cells.find(({ glyph }) => glyph === "辽")!;
    expect(liao).toMatchObject({ count: 0, eras: [], label: "辽" });
    expect(liao.endRow).toBe(liao.firstRow);
  });

  it("maps a finger inside a cell onto its rows", () => {
    const cell = {
      glyph: "唐",
      label: "唐",
      eras: ["唐"] as const,
      count: 10,
      firstRow: 100,
      endRow: 110,
    };
    expect(railRowAt(cell, 0)).toBe(100);
    expect(railRowAt(cell, 0.55)).toBe(105);
    expect(railRowAt(cell, 1)).toBe(109);
    expect(railRowAt(cell, -1)).toBe(100);
    expect(railRowAt({ ...cell, endRow: 100 }, 0.5)).toBe(100);
  });
});

describe("the list's beginning (timeline-fast-load-v1)", () => {
  /** A manifest whose parts begin at these years; only the second one counts. */
  const manifestOf = (...fromYears: readonly number[]): TimelineManifest => ({
    version: "f".repeat(32),
    parts: fromYears.map((fromYear, at) => ({
      id: String(at).repeat(32),
      fromYear,
      entries: 1,
    })),
  });
  const closedBefore = (year: number) => [
    ...closedTimelineEras(manifestOf(-4096, year, 4000)),
  ];
  const upTo = (era: TimelineEra) =>
    DISPLAY_ERAS.slice(0, DISPLAY_ERAS.indexOf(era) + 1);

  it("takes the headings that end before the second part, and stops at the first that may grow", () => {
    expect(closedBefore(-4000)).toEqual([]);
    expect(closedBefore(-1046)).toEqual([]);
    expect(closedBefore(-1045)).toEqual(upTo("商"));
    expect(closedBefore(-256)).toEqual(upTo("春秋"));
    // A row of 秦 can still start in its last year, -207.
    expect(closedBefore(-207)).toEqual(upTo("战国"));
    expect(closedBefore(-206)).toEqual(upTo("秦"));
    expect(closedBefore(0)).toEqual(upTo("秦"));
    // 西汉 and 新莽 are one chapter, which ends in 23.
    expect(closedBefore(9)).toEqual(upTo("秦"));
    expect(closedBefore(24)).toEqual(upTo("新莽"));
    expect(closedBefore(256)).toEqual(upTo("东汉"));
    // A row filed under 两晋 can still stand under 孙吴.
    expect(closedBefore(300)).toEqual(upTo("蜀汉"));
    // 当代 has no end.
    expect(closedBefore(3000)).toEqual(upTo("民国"));
  });

  it("closes every heading when there is one part, or none", () => {
    expect([...closedTimelineEras(manifestOf(-4096))]).toEqual(DISPLAY_ERAS);
    expect([...closedTimelineEras(manifestOf())]).toEqual(DISPLAY_ERAS);
  });

  it("never closes a heading that a row of a later part can stand under", () => {
    const polities = [
      null,
      "无名之国",
      ...TIMELINE_ERAS.flatMap(({ own, holds }) => [...own, ...holds]),
    ];
    // Every heading a chapter's rows can stand under. No year decides it, so
    // each is looked up once and not again in each of the 3,301 years.
    const chapters = TIMELINE_CHAPTERS.map(({ chapter, endYear }) => ({
      chapter,
      endYear,
      eras: new Set(
        polities.map((polity) => timelineEraOf({ chapter, polity })),
      ),
    }));
    const late: string[] = [];
    for (let year = -1300; year <= 2000; year += 1) {
      const closed = closedTimelineEras(manifestOf(-4096, year));
      for (const { chapter, endYear, eras } of chapters) {
        if (endYear !== null && endYear < year) continue;
        for (const era of eras)
          if (closed.has(era)) late.push(`${year}: ${era} in ${chapter}`);
      }
    }
    expect(late).toEqual([]);
  });

  it("brings the rows of those headings only, and all of them with one part", () => {
    const qin = entry({ chapter: "秦", polity: "秦", startYear: -210 });
    const han = entry({ chapter: "西汉", polity: "西汉", startYear: -100 });
    const manifest = manifestOf(-4096, 0);
    expect(timelineStartOf(manifest, [qin, han])).toEqual({
      manifest,
      entries: [qin],
    });
    expect(timelineStartOf(manifestOf(-4096, -300), [qin]).entries).toEqual([]);
    expect(timelineStartOf(manifestOf(-4096), [qin, han]).entries).toEqual([
      qin,
      han,
    ]);
  });

  const lists = [
    ["the generated archive", largeDataset()],
    ["the QA list", createTimelineFixture("http://localhost:3100")],
  ] as const;
  const layouts = [
    ["phone", 390],
    ["phone", 320],
    ["tablet", 834],
    ["wide", 996],
    ["wide", 520],
  ] as const;
  it.each(lists)(
    "is row for row the start of %s, at the same offsets on every layout",
    (_, unsorted) => {
      const all = [...unsorted].sort((a, b) => a.startYear - b.startYear);
      const whole = buildTimelineIndex(all);
      const sizes = new Set<number>();
      const cuts = [
        // As the Backend cuts it, and at years that end the beginning at one
        // heading after another.
        ...[20, 300, 5000].map((most) => cutTimeline(all, most).manifest),
        ...[-1000, -400, -206, 24, 256, 282, 600, 908, 1300, 1912, 2010].map(
          (year) => manifestOf(-4096, year),
        ),
      ];
      for (const manifest of cuts) {
        const next = manifest.parts[1]?.fromYear ?? Number.POSITIVE_INFINITY;
        const start = timelineStartOf(
          manifest,
          all.filter(({ startYear }) => startYear < next),
        );
        const closed = closedTimelineEras(manifest);
        const index = buildTimelineIndex(start.entries);
        const opened = new Set(
          buildTimelineRows(whole).flatMap((row) =>
            row.kind === "group" ? [row.groupKey] : [],
          ),
        );
        for (const expanded of [new Set<string>(), opened]) {
          const first = buildTimelineRows(index, expanded, closed);
          const rows = buildTimelineRows(whole, expanded);
          sizes.add(first.length);
          expect(first).toEqual(rows.slice(0, first.length));
          for (const [layout, listWidth] of layouts) {
            const offsets = (list: readonly TimelineRow[]) => [
              ...prefixOffsets(
                list.map((row) =>
                  estimateRowHeight(row, { ...metrics, layout, listWidth }),
                ),
              ),
            ];
            expect(offsets(first)).toEqual(
              offsets(rows).slice(0, first.length + 1),
            );
          }
        }
      }
      // The cuts did end it in different places.
      expect(sizes.size).toBeGreaterThan(8);
    },
  );

  it("draws no heading that is not here yet, not even an empty one", () => {
    const manifest = manifestOf(-4096, 0);
    const closed = closedTimelineEras(manifest);
    const rows = buildTimelineRows(
      buildTimelineIndex([entry({ chapter: "秦", polity: "秦" })]),
      new Set(),
      closed,
    );
    expect(rows.map(({ key }) => key)).toEqual([
      "empty:商",
      "empty:西周",
      "empty:春秋",
      "empty:战国",
      "head:秦",
      expect.stringMatching(/^entry:/u),
    ]);
  });

  it("lets a rail cell wait while its headings are not all here", () => {
    const closed = closedTimelineEras(manifestOf(-4096, 24));
    const index = buildTimelineIndex([
      entry({ chapter: "秦", polity: "秦", startYear: -210 }),
    ]);
    const cells = buildRailCells(
      index,
      buildTimelineRows(index, new Set(), closed),
      closed,
    );
    const waits = cells.filter((cell) => cell.waits).map(({ glyph }) => glyph);
    // 西汉 and 新莽 are here and empty, but 东汉 may still fill 汉.
    expect(waits.join("")).toBe("汉三晋北南隋唐五辽宋夏金元明清民今");
    expect(cells.find(({ glyph }) => glyph === "秦")).toMatchObject({
      count: 1,
      waits: false,
    });
    expect(cells.find(({ glyph }) => glyph === "商")).toMatchObject({
      count: 0,
      waits: false,
    });
    // The whole list knows: nothing waits.
    expect(
      buildRailCells(index, buildTimelineRows(index)).some(
        (cell) => cell.waits,
      ),
    ).toBe(false);
  });
});

describe("reign lookup", () => {
  const index = buildTimelineIndex([
    entry({
      chapter: "东汉",
      dateLabel: "太玄三年",
      startYear: 90,
      endYear: 90,
    }),
    entry({
      chapter: "东汉",
      dateLabel: "太玄五年",
      startYear: 92,
      endYear: 92,
    }),
    entry({
      chapter: "唐",
      dateLabel: "太玄元年",
      startYear: 700,
      endYear: 700,
    }),
    entry({
      chapter: "唐",
      dateLabel: "开宁八年",
      startYear: 720,
      endYear: 720,
    }),
    entry({
      chapter: "元",
      dateLabel: "传统定年开宁",
      startYear: 1300,
      endYear: 1300,
    }),
    entry({ chapter: "元", dateLabel: null, startYear: 1301, endYear: 1301 }),
    entry({ chapter: "明", dateLabel: "太玄", onAxis: false }),
  ]);

  it("returns one match for a reign in one era", () => {
    expect(lookupReign(index, "开宁")).toEqual([
      { era: "唐", year: 720, polity: "唐", dateLabel: "开宁八年" },
    ]);
  });

  it("returns a choice for each era that shares a reign title", () => {
    expect(
      lookupReign(index, " 太玄 ").map(({ era, year }) => [era, year]),
    ).toEqual([
      ["东汉", 90],
      ["唐", 700],
    ]);
  });

  it("returns nothing for an unknown or empty reign", () => {
    expect(lookupReign(index, "没有")).toEqual([]);
    expect(lookupReign(index, "   ")).toEqual([]);
  });
});

describe("row text", () => {
  it("joins phone meta and omits a missing value", () => {
    expect(timelineEntryMeta(entry(), "phone")).toBe(
      "虚元八年 · 虚构西州 · 虚构碑林",
    );
    expect(timelineEntryMeta(entry({ province: null }), "phone")).toBe(
      "虚元八年 · 虚构碑林",
    );
    expect(timelineEntryMeta(entry(), "tablet")).toBe("虚元八年");
  });

  it("starts with the regime its heading does not name", () => {
    const formerQin = entry({ chapter: "两晋", polity: "前秦" });
    expect(timelineEntryMeta(formerQin, "phone")).toBe(
      "前秦 · 虚元八年 · 虚构西州 · 虚构碑林",
    );
    expect(timelineEntryMeta(formerQin, "tablet")).toBe("前秦 · 虚元八年");
    expect(timelineEntryMeta(formerQin, "wide")).toBe("前秦 · 虚元八年");
    expect(
      timelineEntryMeta(
        entry({ chapter: "宋辽金夏", polity: "金", dateLabel: null }),
        "tablet",
      ),
    ).toBe("");
  });

  it("tags a dispute over a multi-period entry", () => {
    expect(timelineEntryTag(entry())).toBeNull();
    expect(timelineEntryTag(entry({ precision: "multi" }))).toEqual({
      kind: "multi",
      text: "多期",
    });
    expect(
      timelineEntryTag(entry({ precision: "multi", disputed: true })),
    ).toEqual({ kind: "disputed", text: "异说" });
  });

  it("writes a card's date from what the entry knows", () => {
    expect(timelineEntryDate(entry({ startYear: 511, endYear: 511 }))).toBe(
      "511 · 虚元八年",
    );
    expect(
      timelineEntryDate(
        entry({
          startYear: 147,
          endYear: 149,
          precision: "reign",
          dateLabel: null,
        }),
      ),
    ).toBe("147–149");
    expect(
      timelineEntryDate(
        entry({ precision: "dynasty", dateLabel: "唐代", onAxis: false }),
      ),
    ).toBe("唐代");
    expect(
      timelineEntryDate(
        entry({ precision: "dynasty", dateLabel: null, onAxis: false }),
      ),
    ).toBe("唐");
    expect(
      timelineEntryDate(
        entry({
          precision: "dynasty",
          dateLabel: null,
          onAxis: false,
          polity: null,
        }),
      ),
    ).toBeNull();
  });
});

describe("post counts on rows (timeline-posts-v1)", () => {
  const row = (overrides: Partial<TimelineEntry>) => {
    const found = buildTimelineRows(
      buildTimelineIndex([entry(overrides)]),
    ).find((candidate) => candidate.kind === "entry");
    if (found === undefined || found.kind !== "entry")
      throw new Error("No entry row");
    return found;
  };

  it("says 「N 篇帖子」 for posts and nothing for none", () => {
    expect(timelinePostCountText(1)).toBe("1 篇帖子");
    expect(timelinePostCountText(128)).toBe("128 篇帖子");
    expect(timelinePostCountText(0)).toBeNull();
    expect(timelinePostCountText(-1)).toBeNull();
    expect(timelinePostCountText(1.5)).toBeNull();
  });

  it("ends a phone meta on the count instead of 保管 (Figma C2)", () => {
    expect(timelineEntryMeta(entry(), "phone", 3)).toBe(
      "虚元八年 · 虚构西州 · 3 篇帖子",
    );
    expect(timelineEntryMeta(entry({ holder: null }), "phone", 2)).toBe(
      "虚元八年 · 虚构西州 · 2 篇帖子",
    );
    expect(timelineEntryMeta(entry(), "phone", 0)).toBe(
      "虚元八年 · 虚构西州 · 虚构碑林",
    );
    // Tablet and wide print the count after the name, not in the meta.
    expect(timelineEntryMeta(entry(), "tablet", 3)).toBe("虚元八年");
    expect(timelineEntryMeta(entry(), "wide", 3)).toBe("虚元八年");
  });

  it("estimates a phone row from the meta it renders with its count", () => {
    // A tagged meta wraps; the count replaces 保管, so the estimate must
    // measure the count's text, which the row then prints.
    const tagged = row({
      id: "row-tagged",
      title: "虚构南寺碑",
      disputed: true,
      dateLabel: "虚构定年",
      province: "虚构西州",
      holder: "虚构".repeat(30),
    });
    const counts = new Map([["row-tagged", 3]]);
    const metaWidth = (count: number) =>
      estimateTextWidth(
        timelineEntryMeta(tagged.entry, "phone", count),
        "meta",
      );
    const column = timelineContentWidth("phone", 390) - 30;
    const lines = (count: number) =>
      Math.min(2, Math.max(1, Math.ceil(metaWidth(count) / column)));
    expect(lines(0)).toBe(2);
    expect(lines(3)).toBe(1);
    expect(estimateRowHeight(tagged, metrics)).toBe(20 + 24 + 2 + 18 * 2);
    expect(estimateRowHeight(tagged, { ...metrics, postCounts: counts })).toBe(
      20 + 24 + 2 + 18 * lines(3),
    );
  });

  it("measures a wide or tablet name with the count after it", () => {
    const named = row({ id: "row-named", title: "虚构南寺碑".repeat(5) });
    const title = estimateTextWidth(named.entry.title, "title");
    expect(timelineTitleWidth(named.entry, "wide", estimateTextWidth, 0)).toBe(
      title,
    );
    expect(timelineTitleWidth(named.entry, "wide", estimateTextWidth, 7)).toBe(
      title + TIMELINE_TITLE_COUNT_GAP + estimateTextWidth("7 篇帖子", "meta"),
    );
    // A phone row carries its count in the meta, never after the name.
    expect(timelineTitleWidth(named.entry, "phone", estimateTextWidth, 7)).toBe(
      title,
    );
    // 400 of title in a 392 tablet column: two lines once the count follows.
    const tablet = { ...metrics, layout: "tablet", listWidth: 834 } as const;
    const fits = row({ id: "row-fits", title: "虚构南寺碑".repeat(4) + "碑" });
    expect(estimateRowHeight(fits, tablet)).toBe(16 + 24 + 18);
    expect(
      estimateRowHeight(fits, {
        ...tablet,
        postCounts: new Map([["row-fits", 12]]),
      }),
    ).toBe(16 + 48 + 18);
  });
});

describe("row heights", () => {
  const row = (overrides: Partial<TimelineEntry>) => {
    const found = buildTimelineRows(
      buildTimelineIndex([entry(overrides)]),
    ).find((candidate) => candidate.kind === "entry");
    if (found === undefined) throw new Error("No entry row");
    return found;
  };

  it("matches the frames on a 390 phone", () => {
    expect(timelineContentWidth("phone", 390)).toBe(268);
    expect(estimateRowHeight(row({ title: "虚构南寺碑" }), metrics)).toBe(64);
    expect(
      estimateRowHeight(row({ title: "虚构南寺碑".repeat(6) }), metrics),
    ).toBe(88);
    expect(
      estimateRowHeight(
        row({
          title: "虚构南寺碑",
          catalogId: "catalog-a" as never,
          media: media(600, 420),
        }),
        metrics,
      ),
    ).toBe(64 + 8 + 179);
    expect(
      estimateRowHeight(
        row({
          title: "虚构南寺碑",
          catalogId: "catalog-a" as never,
          media: media(360, 520),
        }),
        metrics,
      ),
    ).toBe(64 + 8 + 357);
    expect(
      estimateRowHeight({ kind: "head", key: "h", era: "唐" }, metrics),
    ).toBe(55);
    expect(
      estimateRowHeight(
        { kind: "gap", key: "g", era: "唐", years: 30 },
        metrics,
      ),
    ).toBe(24);
    expect(
      estimateRowHeight({ kind: "undated", key: "u", era: "唐" }, metrics),
    ).toBe(34);
    expect(
      estimateRowHeight({ kind: "empty", key: "e", era: "商" }, metrics),
    ).toBe(64);
    expect(
      estimateRowHeight({ kind: "empty", key: "e", era: "春秋" }, metrics),
    ).toBe(46);
    expect(
      estimateRowHeight({ kind: "marker", key: "m", era: "当代" }, metrics),
    ).toBe(46);
  });

  it("sizes a 年代不详 row with no year lines in its gutter", () => {
    const undated = buildTimelineRows(
      buildTimelineIndex([entry({ onAxis: false, title: "虚构南寺碑" })]),
    ).find((candidate) => candidate.kind === "entry");
    if (undated === undefined) throw new Error("No entry row");
    expect(undated).toMatchObject({ year: null, yearLines: null });
    expect(estimateRowHeight(undated, metrics)).toBe(64);
    expect(
      estimateRowHeight(undated, {
        ...metrics,
        layout: "wide",
        listWidth: 996,
      }),
    ).toBe(58);
  });

  it("wraps a tagged meta to two lines and keeps a plain meta on one", () => {
    const longLabel = "虚构定年".repeat(12);
    expect(
      estimateRowHeight(
        row({ title: "虚构南寺碑", dateLabel: longLabel }),
        metrics,
      ),
    ).toBe(64);
    expect(
      estimateRowHeight(
        row({ title: "虚构南寺碑", dateLabel: longLabel, disputed: true }),
        metrics,
      ),
    ).toBe(82);
  });

  it("scales phone images with the column and keeps the tablet boxes", () => {
    expect(timelineMediaBox(media(600, 420), "phone", 430)).toEqual({
      width: 308,
      height: Math.round((308 * 179) / 268),
    });
    expect(timelineMediaBox(media(600, 420), "tablet", 834)).toEqual({
      width: 360,
      height: 240,
    });
    expect(timelineMediaBox(media(360, 520), "tablet", 834)).toEqual({
      width: 180,
      height: 240,
    });
    expect(timelineMediaBox(media(600, 600), "phone", 390).height).toBe(179);
  });

  it("uses the tablet row and its data columns", () => {
    const tablet = { ...metrics, layout: "tablet", listWidth: 834 } as const;
    expect(timelineContentWidth("tablet", 834)).toBe(392);
    expect(estimateRowHeight(row({ title: "虚构南寺碑" }), tablet)).toBe(58);
    expect(
      estimateRowHeight(
        row({
          title: "虚构南寺碑",
          catalogId: "catalog-a" as never,
          media: media(600, 420),
        }),
        tablet,
      ),
    ).toBe(58 + 8 + 240);
    // 32 characters of 13 px in a 150 column take three lines.
    expect(
      estimateRowHeight(
        row({ title: "虚构南寺碑", holder: "虚构".repeat(16) }),
        tablet,
      ),
    ).toBe(11 + 60 + 8);
  });

  it("uses the wide table and narrows its columns in a small window", () => {
    const wide = { ...metrics, layout: "wide", listWidth: 996 } as const;
    expect(timelineColumns("wide", 996)).toEqual({ place: 120, holder: 150 });
    expect(timelineColumns("wide", 566)).toEqual({ place: 120, holder: 150 });
    expect(timelineColumns("wide", 565)).toEqual({ place: 64, holder: 96 });
    expect(timelineColumns("tablet", 444)).toEqual({ place: 120, holder: 150 });
    // Frame P1's name column is 646, and 16 of that is its own right padding.
    expect(timelineContentWidth("wide", 996)).toBe(630);
    expect(timelineContentWidth("wide", 444)).toBe(188);
    expect(estimateRowHeight(row({ title: "虚构南寺碑" }), wide)).toBe(58);
    expect(timelineMediaBox(media(600, 420), "wide", 996)).toEqual({
      width: 360,
      height: 240,
    });
    expect(timelineMediaBox(media(360, 520), "wide", 996)).toEqual({
      width: 180,
      height: 240,
    });
    expect(
      estimateRowHeight(
        row({
          title: "虚构南寺碑",
          catalogId: "catalog-a" as never,
          media: media(600, 420),
        }),
        wide,
      ),
    ).toBe(58 + 8 + 240);
    // The narrowed 保管 column takes more lines for the same text.
    const holder = row({ title: "虚构南寺碑", holder: "虚构".repeat(16) });
    expect(estimateRowHeight(holder, wide)).toBe(11 + 60 + 8);
    expect(estimateRowHeight(holder, { ...wide, listWidth: 444 })).toBe(
      11 + 80 + 8,
    );
  });

  it("sizes an opened group as frame P2 does", () => {
    const wide = { ...metrics, layout: "wide", listWidth: 996 } as const;
    const index = buildTimelineIndex(groupMembers(23, "yunfeng"));
    const fold = buildTimelineRows(index).find(
      (candidate) => candidate.kind === "group",
    )!;
    expect(estimateRowHeight(fold, wide)).toBe(81);
    const key = fold.kind === "group" ? fold.groupKey : "";
    const open = buildTimelineRows(index, new Set([key])).find(
      (candidate) => candidate.kind === "group",
    )!;
    expect(estimateRowHeight(open, wide)).toBe(44 + 448);
  });

  it("sizes a group fold and an opened group", () => {
    const members = groupMembers(23, "yunfeng");
    const index = buildTimelineIndex(members);
    const find = (rows: readonly TimelineRow[]) =>
      rows.find((candidate) => candidate.kind === "group")!;
    const closed = find(buildTimelineRows(index));
    expect(estimateRowHeight(closed, metrics)).toBe(99);
    const key = closed.kind === "group" ? closed.groupKey : "";
    const open = find(buildTimelineRows(index, new Set([key])));
    expect(estimateRowHeight(open, metrics)).toBe(64 + 48 * 23);
    expect(
      estimateRowHeight(open, { ...metrics, layout: "tablet", listWidth: 834 }),
    ).toBe(68 + 42 * 12);
    expect(open.kind === "group" && open.sizeKey).toBe(
      closed.kind === "group" ? `${closed.sizeKey}:open` : "",
    );
  });

  it("estimates text by character class", () => {
    expect(estimateTextWidth("碑碑", "title")).toBe(32);
    expect(estimateTextWidth("ab", "meta")).toBeCloseTo(13.2);
  });

  describe("measureByRuns (timeline-fast-load-v1)", () => {
    // A font whose Han characters are 11.9 wide; every other one is 4.
    const widthOf = vi.fn((text: string) =>
      text === "永" ? 11.9 : text.length * 4,
    );
    const asked = () => widthOf.mock.calls.map(([text]) => text);
    beforeEach(() => {
      widthOf.mockClear();
    });

    it("takes every full-width character as wide as one Han character", () => {
      const measure = measureByRuns(widthOf);
      for (const text of [
        "虚构南寺碑",
        "《虚构碑》（甲）、乙",
        "々〇碑",
        "虚构\u3000碑",
        "カナ碑",
        "虚构\u{20000}碑",
        "",
      ])
        // Astral characters are one character too.
        expect(measure(text, "title")).toBeCloseTo([...text].length * 11.9);
      expect(asked()).toEqual(["永"]);
    });

    it("adds the runs of other characters, each asked for once in a style", () => {
      const measure = measureByRuns(widthOf);
      expect(measure("虚元八年 · 虚构西州 · 碑林", "meta")).toBeCloseTo(
        10 * 11.9 + 2 * 12,
      );
      expect(measure("虚构 · 甲“乙”1890年", "meta")).toBeCloseTo(
        5 * 11.9 + 12 + 4 + 20,
      );
      expect(measure("碑·A", "title")).toBeCloseTo(11.9 + 8);
      // Half-width kana and marks are not one em wide.
      expect(measure("虚构\uff76碑", "title")).toBeCloseTo(3 * 11.9 + 4);
      expect(widthOf.mock.calls).toEqual([
        ["永", "meta"],
        [" · ", "meta"],
        ["“", "meta"],
        ["”1890", "meta"],
        ["永", "title"],
        ["·A", "title"],
        ["\uff76", "title"],
      ]);
    });
  });
});

describe("window arithmetic", () => {
  const offsets = prefixOffsets([10, 20, 30, 40]);

  it("builds prefix offsets", () => {
    expect([...offsets]).toEqual([0, 10, 30, 60, 100]);
    expect([...prefixOffsets([])]).toEqual([0]);
  });

  it("finds the row at an offset by binary search and clamps", () => {
    expect(rowIndexAtOffset(offsets, -5)).toBe(0);
    expect(rowIndexAtOffset(offsets, 0)).toBe(0);
    expect(rowIndexAtOffset(offsets, 9.5)).toBe(0);
    expect(rowIndexAtOffset(offsets, 10)).toBe(1);
    expect(rowIndexAtOffset(offsets, 59)).toBe(2);
    expect(rowIndexAtOffset(offsets, 60)).toBe(3);
    expect(rowIndexAtOffset(offsets, 1000)).toBe(3);
    expect(rowIndexAtOffset(prefixOffsets([]), 0)).toBe(0);
  });

  it("renders the viewport plus overscan", () => {
    expect(timelineWindowRange(offsets, 30, 10, 0)).toEqual({
      start: 2,
      end: 3,
    });
    expect(timelineWindowRange(offsets, 30, 10, 25)).toEqual({
      start: 0,
      end: 4,
    });
    expect(timelineWindowRange(offsets, 0, 1000, 600)).toEqual({
      start: 0,
      end: 4,
    });
    expect(timelineWindowRange(prefixOffsets([]), 0, 100, 10)).toEqual({
      start: 0,
      end: 0,
    });
  });

  it("stays small over a large generated list", () => {
    const rows = buildTimelineRows(buildTimelineIndex(largeDataset()));
    const large = prefixOffsets(
      rows.map((row) => estimateRowHeight(row, metrics)),
    );
    const middle = large[Math.floor(rows.length / 2)]!;
    const range = timelineWindowRange(large, middle, 800, 600);
    expect(rows.length).toBeGreaterThan(1500);
    expect(range.end - range.start).toBeLessThan(80);
    expect(range.start).toBeGreaterThan(0);
    expect(range.end).toBeLessThan(rows.length);
  });
});

describe("the row image's sizes", () => {
  it("follows each layout's box and bounds a panorama", () => {
    expect(MEDIA_SIZES.timelineRow({ width: 600, height: 420 })).toBe(
      "(min-width: 768px) 360px, calc(100vw - 122px)",
    );
    expect(MEDIA_SIZES.timelineRow({ width: 360, height: 610 })).toBe(
      "(min-width: 768px) 180px, calc(100vw - 122px)",
    );
    expect(MEDIA_SIZES.timelineRow({ width: 960, height: 280 })).toBe(
      "(min-width: 768px) 720px, calc(200vw - 244px)",
    );
  });
});

describe("the 总尺", () => {
  it("places years on the true scale", () => {
    expect(timelineYearFraction(-1250)).toBe(0);
    expect(timelineYearFraction(TIMELINE_NOW_YEAR)).toBe(1);
    expect(timelineYearFraction(-475)).toBeCloseTo(775 / 3276);
    expect(timelineYearFraction(-3000)).toBe(0);
  });

  it("buckets on-axis rows and scales bars to the tallest", () => {
    const index = buildTimelineIndex([
      ...Array.from({ length: 16 }, () =>
        entry({ startYear: 720, endYear: 720 }),
      ),
      entry({ startYear: 100, endYear: 100, chapter: "东汉" }),
      entry({ startYear: 300, endYear: 300, chapter: "两晋", onAxis: false }),
    ]);
    const bars = buildYearBars(index);
    expect(bars).toHaveLength(2);
    expect(bars[0]?.height).toBe(2);
    expect(bars[1]?.height).toBe(32);
    expect(bars[0]?.fraction).toBeLessThan(bars[1]!.fraction);
  });

  it("segments only the chapters that hold entries", () => {
    const segments = buildChapterSegments(
      buildTimelineIndex([
        entry({ chapter: "秦", startYear: -210, endYear: -210 }),
        entry({ chapter: "当代", startYear: 1950, endYear: 1950 }),
      ]),
    );
    expect(segments.map(({ chapter }) => chapter)).toEqual(["秦", "当代"]);
    expect(segments[0]?.from).toBeCloseTo(timelineYearFraction(-221));
    expect(segments[1]?.to).toBe(1);
  });
});
