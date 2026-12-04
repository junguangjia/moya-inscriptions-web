import { describe, expect, it } from "vitest";

import { deriveCatalogCardExcerpt, deriveCatalogPeriodLabel } from "@moya/api";

describe("Catalog read projections", () => {
  it("prefers an explicit stored periodLabel before deriving chronology", () => {
    expect(
      deriveCatalogPeriodLabel({
        dynasty: { state: "VALUE", value: "唐" },
        dateText: { state: "VALUE", value: "贞观十年" },
        storedPeriodLabel: "唐贞观十年（636）",
      }),
    ).toBe("唐贞观十年（636）");
    expect(
      deriveCatalogPeriodLabel({
        dynasty: { state: "VALUE", value: "唐" },
        dateText: { state: "VALUE", value: "贞观十年" },
      }),
    ).toBe("唐 · 贞观十年");
    expect(
      deriveCatalogPeriodLabel({
        dynasty: { state: "VALUE", value: "唐" },
      }),
    ).toBe("唐");
    expect(
      deriveCatalogPeriodLabel({
        dateText: { state: "VALUE", value: "贞观十年" },
      }),
    ).toBe("贞观十年");
    expect(
      deriveCatalogPeriodLabel({
        dynasty: { state: "UNKNOWN" },
        dateText: { state: "CLEAR" },
      }),
    ).toBeUndefined();
    expect(
      deriveCatalogPeriodLabel({
        dynasty: { state: "UNSUPPLIED" },
        dateText: { state: "NOT_APPLICABLE" },
      }),
    ).toBeUndefined();
  });

  it("derives card excerpts in summary → description → transcription priority and caps at 160 code points", () => {
    expect(
      deriveCatalogCardExcerpt({
        summary: "  简介优先  ",
        description: "详情说明",
        transcription: { state: "VALUE", value: "碑文释文" },
      }),
    ).toEqual({ excerpt: "简介优先", excerptSource: "summary" });

    expect(
      deriveCatalogCardExcerpt({
        summary: "   ",
        description: "详情说明兜底",
        transcription: { state: "VALUE", value: "碑文释文" },
      }),
    ).toEqual({ excerpt: "详情说明兜底", excerptSource: "description" });

    expect(
      deriveCatalogCardExcerpt({
        transcription: { state: "VALUE", value: "永和九年，岁在癸丑。" },
      }),
    ).toEqual({
      excerpt: "永和九年，岁在癸丑。",
      excerptSource: "transcription",
    });

    for (const state of [
      "UNSUPPLIED",
      "UNKNOWN",
      "CLEAR",
      "NOT_APPLICABLE",
    ] as const) {
      expect(
        deriveCatalogCardExcerpt({
          transcription: { state, value: "must-not-leak" },
        }),
      ).toBeUndefined();
    }

    const longCjk = "𠀀".repeat(180);
    const capped = deriveCatalogCardExcerpt({ description: longCjk });
    expect(capped?.excerptSource).toBe("description");
    expect([...(capped?.excerpt ?? "")].length).toBe(160);
  });
});
