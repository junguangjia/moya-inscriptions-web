import { describe, expect, it } from "vitest";

import { PostgresCommunityDiscoveryAdapter } from "@moya/community-postgres";

type DiscoveryPool = ConstructorParameters<
  typeof PostgresCommunityDiscoveryAdapter
>[0];

interface MockQueryCall {
  readonly pool: "community" | "catalog";
  readonly sql: string;
  readonly params: readonly unknown[] | undefined;
}

const createMockPool = (
  name: "community" | "catalog",
  calls: MockQueryCall[],
  handler: (
    sql: string,
    params?: readonly unknown[],
  ) => { rows: unknown[]; rowCount?: number },
): DiscoveryPool => {
  const query = async (sql: string, params?: readonly unknown[]) => {
    calls.push({ pool: name, sql, params });
    const result = handler(sql, params);
    return {
      rows: result.rows,
      rowCount: result.rowCount ?? result.rows.length,
    };
  };
  return {
    query,
    connect: async () => ({
      query,
      release: () => undefined,
    }),
  } as unknown as DiscoveryPool;
};

describe("catalog filter options", () => {
  it.each(["inscription", "calligraphy"] as const)(
    "reads %s choices once through the published view without loading the full catalog",
    async (kind) => {
      const calls: MockQueryCall[] = [];
      const emptyPool = (role: MockQueryCall["pool"]) =>
        createMockPool(role, calls, () => ({ rows: [] }));
      const adapter = new PostgresCommunityDiscoveryAdapter(
        emptyPool("community"),
        {
          catalogPool: emptyPool("catalog"),
        },
      );
      const options = await adapter.filterOptions(kind);
      const empty = { values: [], unknown: 0, unsupplied: 0 };
      expect(options).toEqual({
        dynasty: empty,
        script: empty,
        calligrapher: empty,
        textAuthor: empty,
        originalRegion: empty,
      });
      const reads = calls.filter(({ sql }) =>
        sql.includes("catalog_discovery"),
      );
      expect(reads).toHaveLength(1);
      expect(reads[0]?.pool).toBe("catalog");
      expect(reads[0]?.params?.[0]).toBe(kind);
    },
  );
});

describe("PostgresCommunityDiscoveryAdapter catalog card enrichment", () => {
  it("routes Catalog metadata and contributor reads to catalogPool and enriches Catalog cards only", async () => {
    const calls: MockQueryCall[] = [];
    const communityPool = createMockPool("community", calls, (sql) => {
      if (sql.includes("FROM eligible e")) {
        return {
          rows: [
            {
              content_type: "catalog",
              content_id: "catalog-rich-001",
              kind: "inscription",
              title: "九成宫醴泉铭",
              aliases: ["醴泉铭"],
              author_id: null,
              first_published_at: new Date("2026-01-01T00:00:00.000Z"),
            },
          ],
        };
      }
      return { rows: [] };
    });
    const catalogPool = createMockPool("catalog", calls, (sql) => {
      if (sql.includes("FROM catalog_entries")) {
        return {
          rows: [
            {
              catalog_id: "catalog-rich-001",
              province: "陕西",
              summary: null,
              period_label: null,
              dynasty: "唐",
              dynasty_state: "VALUE",
              date_text: "贞观六年",
              date_text_state: "VALUE",
              script_style: "楷书",
              script_style_state: "VALUE",
              description: null,
              transcription: "维大唐贞观六年岁次壬辰四月己亥朔十六日甲寅。",
              transcription_state: "VALUE",
            },
          ],
        };
      }
      if (sql.includes("FROM catalog_contributors")) {
        return {
          rows: [
            {
              catalog_id: "catalog-rich-001",
              position: "2",
              name: "魏徵",
              role: "textAuthor",
              attribution: null,
            },
            {
              catalog_id: "catalog-rich-001",
              position: "1",
              name: "欧阳询",
              role: "calligrapher",
              attribution: "traditional",
            },
          ],
        };
      }
      return { rows: [] };
    });

    const adapter = new PostgresCommunityDiscoveryAdapter(communityPool, {
      catalogPool,
    });
    const card = await adapter.card(
      { type: "catalog", id: "catalog-rich-001" },
      null,
    );

    expect(card).toMatchObject({
      target: { type: "catalog", id: "catalog-rich-001" },
      title: "九成宫醴泉铭",
      province: "陕西",
      periodLabel: "唐 · 贞观六年",
      scriptStyle: "楷书",
      contributors: [
        { name: "欧阳询", role: "calligrapher", attribution: "traditional" },
        { name: "魏徵", role: "textAuthor" },
      ],
      excerpt: "维大唐贞观六年岁次壬辰四月己亥朔十六日甲寅。",
      excerptSource: "transcription",
    });

    const catalogEntryCalls = calls.filter((c) =>
      c.sql.includes("FROM catalog_entries"),
    );
    const contributorCalls = calls.filter((c) =>
      c.sql.includes("FROM catalog_contributors"),
    );
    expect(catalogEntryCalls).toHaveLength(1);
    expect(catalogEntryCalls[0]?.pool).toBe("catalog");
    expect(contributorCalls).toHaveLength(1);
    expect(contributorCalls[0]?.pool).toBe("catalog");
  });

  it("stays on the minimal province-only query when catalogPool is absent (app_role least privilege)", async () => {
    const calls: MockQueryCall[] = [];
    const communityPool = createMockPool("community", calls, (sql) => {
      if (sql.includes("FROM eligible e")) {
        return {
          rows: [
            {
              content_type: "catalog",
              content_id: "catalog-minimal-001",
              kind: "inscription",
              title: "最小视图碑刻",
              aliases: [],
              author_id: null,
              first_published_at: null,
            },
          ],
        };
      }
      if (sql.includes("FROM catalog_entries")) {
        return {
          rows: [{ catalog_id: "catalog-minimal-001", province: "山东" }],
        };
      }
      return { rows: [] };
    });

    const adapter = new PostgresCommunityDiscoveryAdapter(communityPool);
    const card = await adapter.card(
      { type: "catalog", id: "catalog-minimal-001" },
      null,
    );

    expect(card.province).toBe("山东");
    expect(card).not.toHaveProperty("periodLabel");
    expect(card).not.toHaveProperty("contributors");
    expect(card).not.toHaveProperty("scriptStyle");
    expect(card).not.toHaveProperty("excerpt");
    expect(card).not.toHaveProperty("excerptSource");
    expect(calls.some((c) => c.sql.includes("FROM catalog_contributors"))).toBe(
      false,
    );
  });

  it("omits non-VALUE fields and caps long excerpts cleanly", async () => {
    const calls: MockQueryCall[] = [];
    const communityPool = createMockPool("community", calls, (sql) => {
      if (sql.includes("FROM eligible e")) {
        return {
          rows: [
            {
              content_type: "catalog",
              content_id: "catalog-sparse-001",
              kind: "calligraphy",
              title: "法帖甲",
              aliases: [],
              author_id: null,
              first_published_at: null,
            },
          ],
        };
      }
      return { rows: [] };
    });
    const catalogPool = createMockPool("catalog", calls, (sql) => {
      if (sql.includes("FROM catalog_entries")) {
        return {
          rows: [
            {
              catalog_id: "catalog-sparse-001",
              province: null,
              summary: null,
              period_label: null,
              dynasty: "唐",
              dynasty_state: "UNKNOWN",
              date_text: null,
              date_text_state: "UNSUPPLIED",
              script_style: "楷书",
              script_style_state: "CLEAR",
              description: "字".repeat(220),
              transcription: "不应选用",
              transcription_state: "VALUE",
            },
          ],
        };
      }
      return { rows: [] };
    });

    const adapter = new PostgresCommunityDiscoveryAdapter(communityPool, {
      catalogPool,
    });
    const card = await adapter.card(
      { type: "catalog", id: "catalog-sparse-001" },
      null,
    );

    expect(card).not.toHaveProperty("province");
    expect(card).not.toHaveProperty("periodLabel");
    expect(card).not.toHaveProperty("scriptStyle");
    expect(card).not.toHaveProperty("contributors");
    expect(card.excerptSource).toBe("description");
    expect([...(card.excerpt ?? "")].length).toBe(160);
  });

  it("skips catalog_contributors when the split catalog view reports has_contributors=false", async () => {
    const calls: MockQueryCall[] = [];
    const communityPool = createMockPool("community", calls, (sql) => {
      if (sql.includes("FROM eligible e")) {
        return {
          rows: [
            {
              content_type: "catalog",
              content_id: "catalog-no-contrib-001",
              kind: "inscription",
              title: "无人物视图碑刻",
              aliases: [],
              author_id: null,
              first_published_at: null,
            },
          ],
        };
      }
      return { rows: [] };
    });
    const catalogPool = createMockPool("catalog", calls, (sql) => {
      if (sql.includes("FROM catalog_entries")) {
        return {
          rows: [
            {
              catalog_id: "catalog-no-contrib-001",
              province: "河南",
              summary: null,
              period_label: "北魏",
              dynasty: null,
              dynasty_state: null,
              date_text: null,
              date_text_state: null,
              script_style: null,
              script_style_state: null,
              description: null,
              transcription: null,
              transcription_state: null,
              has_contributors: false,
            },
          ],
        };
      }
      return { rows: [] };
    });

    const adapter = new PostgresCommunityDiscoveryAdapter(communityPool, {
      catalogPool,
    });
    const card = await adapter.card(
      { type: "catalog", id: "catalog-no-contrib-001" },
      null,
    );

    expect(card.province).toBe("河南");
    expect(card.periodLabel).toBe("北魏");
    expect(card).not.toHaveProperty("contributors");
    expect(calls.some((c) => c.sql.includes("FROM catalog_contributors"))).toBe(
      false,
    );
  });
});
