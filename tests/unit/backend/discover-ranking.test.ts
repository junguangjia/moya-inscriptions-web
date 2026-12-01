import { describe, expect, it } from "vitest";
import {
  fillWindow,
  queueNoise,
  selectNewPage,
  rowKey,
  servingScore,
  type QueueCandidate,
} from "@moya/community-postgres";
const date = new Date("2026-12-01");
function candidate(
  i: number,
  kind: QueueCandidate["content_type"] = "catalog",
): QueueCandidate {
  return {
    content_type: kind,
    content_id: String(i),
    author_id: null,
    first_published_at: null,
    featured_order: null,
    fresh_at: null,
    labels: {},
    hot: 0,
    noise: -i,
    run_key: null,
  };
}
import {
  resolveLabels,
  hotScore,
  effectiveInterests,
} from "@moya/community-postgres";
describe("Discover labels and weights", () => {
  it("keeps titles conservative and inherits attached fields first", () => {
    const rows = [
      {
        ...candidate(1),
        content_type: "catalog" as const,
        kind: "inscription" as const,
        title: "碑",
        aliases: [],
        filter_metadata: {
          calligrapher: { state: "VALUE", values: ["测试书家"] },
        },
      },
    ];
    const entries = [
      { entry_id: "a", chapter: "唐", catalog_id: "1", title: "测试碑名" },
      { entry_id: "b", chapter: "清", catalog_id: null, title: "测试帖名" },
    ];
    const post = (
      id: string,
      title: string,
      entry_id: string | null = null,
    ) => ({
      id,
      title,
      entry_id,
      original_author: null,
      reference_title: null,
    });
    const result = resolveLabels(rows, entries, [
      post("a", "唐寅与宋克"),
      post("b", "测试碑名 测试帖名"),
      post("c", "行草 测试书家"),
      post("d", "测试帖名", "a"),
    ]);
    expect(result.get("work:a")?.era).toEqual([]);
    expect(result.get("work:b")?.era).toEqual([]);
    expect(result.get("work:c")).toMatchObject({
      era: ["唐"],
      script: ["行书", "草书"],
      calligrapher: ["测试书家"],
    });
    expect(result.get("work:d")).toMatchObject({
      era: ["唐"],
      category: ["inscription"],
    });
    expect(effectiveInterests({ interests: { script: ["无此书体"] } })).toEqual(
      {},
    );
  });
  it("caps tag and hot weights and honors the thirty-day half-life", () => {
    expect(
      [0, 1, 3, 0.5].map((e) => Number(Math.exp(hotScore(e)).toFixed(2))),
    ).toEqual([1, 1.41, 2, 1.22]);
    const row = {
      ...candidate(0),
      labels: { category: ["inscription"], script: ["行书"], era: ["唐"] },
    };
    expect(Math.exp(servingScore(row, { era: ["唐"] }))).toBe(2);
    expect(Math.exp(servingScore(row, row.labels))).toBe(4);
    expect(
      Math.exp(servingScore({ ...row, hot: hotScore(3) }, { era: ["唐"] })),
    ).toBe(4);
  });
});
describe("Discover rotation", () => {
  it("samples reproducibly across 2000 fixed queue ids", () => {
    const uniform = Array<number>(10).fill(0),
      weighted = Array<number>(10).fill(0);
    for (let q = 0; q < 2000; q++) {
      const rows = Array.from({ length: 10 }, (_, i) => ({
        ...candidate(i),
        noise: queueNoise(String(q), "catalog", String(i)),
        labels: i === 0 ? { category: ["inscription"], era: ["唐"] } : {},
      }));
      const first = (tags: boolean) =>
        Number(
          selectNewPage(
            rows,
            1,
            tags ? { category: ["inscription"], era: ["唐"] } : {},
            [],
          )[0]!.content_id,
        );
      const plain = first(false),
        tagged = first(true);
      uniform[plain] = uniform[plain]! + 1;
      weighted[tagged] = weighted[tagged]! + 1;
    }
    expect(uniform.every((n) => n >= 140 && n <= 260)).toBe(true);
    expect(weighted[0]! / 2000).toBeGreaterThanOrEqual(0.268);
    expect(weighted[0]! / 2000).toBeLessThanOrEqual(0.348);
  });
  it("reserves places for both kinds even with unlimited editorial pins", () => {
    const rows = [
      ...Array.from({ length: 300 }, (_, i) => ({
        ...candidate(i),
        featured_order: i + 1,
      })),
      ...Array.from({ length: 45 }, (_, i) => candidate(i, "work")),
    ];
    const first = fillWindow(rows, new Set(), date, null);
    expect(
      first
        .filter((r) => r.content_type === "catalog")
        .map((r) => r.featured_order),
    ).toEqual(Array.from({ length: 200 }, (_, i) => i + 1));
    expect(first.filter((r) => r.content_type === "work")).toHaveLength(40);
    expect(
      selectNewPage(first, 12, {}, []).filter((r) => r.content_type === "work"),
    ).toHaveLength(2);
  });
  it("reserves fresh arrivals before ordinary admission and limits one per author", () => {
    const old = Array.from({ length: 240 }, (_, i) => candidate(i));
    const additions = Array.from({ length: 3 }, (_, i) => ({
      ...candidate(i, "work"),
      noise: -999,
      author_id: "a",
      run_key: "work:a",
      first_published_at: date,
    }));
    const window = fillWindow(
      [...old, ...additions],
      new Set(old.map(rowKey)),
      date,
      new Date(+date - 600000),
    );
    expect(window).toHaveLength(240);
    expect(window.filter((r) => r.fresh_at)).toHaveLength(1);
    expect(selectNewPage(window, 12, {}, [])[0]?.fresh_at).toEqual(date);
  });
  it("admits a fresh record by replacing an ordinary row beside a full single-kind editorial batch", () => {
    const old = Array.from({ length: 240 }, (_, i) => ({
      ...candidate(i),
      featured_order: i < 200 ? i + 1 : null,
    }));
    const fresh = { ...candidate(240), noise: -9999, first_published_at: date };
    const window = fillWindow(
      [...old, fresh],
      new Set(old.map(rowKey)),
      date,
      new Date(+date - 600000),
    );
    expect(window).toHaveLength(240);
    expect(window.filter((r) => r.featured_order !== null)).toHaveLength(200);
    expect(window.find((r) => rowKey(r) === rowKey(fresh))?.fresh_at).toEqual(
      date,
    );
  });
  it("never evicts already pinned editorial rows for fresh candidates", () => {
    const editorial = Array.from({ length: 240 }, (_, i) => ({
      ...candidate(i, i % 2 ? "work" : "catalog"),
      featured_order: i + 1,
    }));
    const news = Array.from({ length: 3 }, (_, i) => ({
      ...candidate(240 + i),
      first_published_at: date,
    }));
    const full = fillWindow(
      [...editorial, ...news],
      new Set(editorial.map(rowKey)),
      date,
      new Date(+date - 600000),
    );
    expect(full.filter((r) => r.featured_order !== null)).toHaveLength(240);
    expect(full.filter((r) => r.fresh_at !== null)).toHaveLength(0);
  });
  it("continues a run across pages while room takes precedence", () => {
    const rows = Array.from({ length: 5 }, (_, i) => ({
      ...candidate(i, "work"),
      run_key: i === 4 ? "work:b" : "work:a",
    }));
    expect(selectNewPage(rows, 1, {}, ["work:a", "work:a"])[0]?.run_key).toBe(
      "work:b",
    );
    expect(Math.exp(servingScore(candidate(0), {}))).toBe(1);
  });
});
