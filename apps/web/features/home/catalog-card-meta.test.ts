import { describe, expect, it } from "vitest";

import {
  formatCatalogCardColophon,
  formatCatalogCardMeta,
  formatCatalogContributor,
  formatCatalogContributorsLabel,
  resolveCatalogCardExcerpt,
} from "./catalog-card-meta";

describe("Catalog card metadata and excerpt formatting", () => {
  it("prefixes traditional attribution with 传 and prefers calligraphers over text authors", () => {
    expect(
      formatCatalogContributor({
        name: "王羲之",
        attribution: "traditional",
      }),
    ).toBe("传王羲之");
    expect(formatCatalogContributor({ name: "欧阳询" })).toBe("欧阳询");

    expect(
      formatCatalogContributorsLabel([
        { name: "魏徵", role: "textAuthor" },
        { name: "欧阳询", role: "calligrapher" },
      ]),
    ).toBe("欧阳询");

    expect(
      formatCatalogContributorsLabel([
        { name: "魏徵", role: "textAuthor" },
        { name: "褚遂良", role: "textAuthor", attribution: "traditional" },
      ]),
    ).toBe("魏徵、传褚遂良");

    expect(
      formatCatalogContributorsLabel([
        { name: "苏轼", role: "calligrapher" },
        { name: "黄庭坚", role: "calligrapher" },
        { name: "米芾", role: "calligrapher" },
      ]),
    ).toBe("苏轼、黄庭坚等");

    expect(formatCatalogContributorsLabel([])).toBeUndefined();
    expect(formatCatalogContributorsLabel(undefined)).toBeUndefined();
  });

  it("joins present period, contributor, and script cleanly and falls back to kind only for meta", () => {
    expect(
      formatCatalogCardMeta({
        kind: "calligraphy",
        periodLabel: "北宋",
        contributors: [{ name: "苏轼", role: "calligrapher" }],
        scriptStyle: "行书",
      }),
    ).toBe("北宋 · 苏轼 · 行书");

    expect(
      formatCatalogCardMeta({
        kind: "inscription",
        periodLabel: "唐 · 贞观六年",
        scriptStyle: "楷书",
      }),
    ).toBe("唐 · 贞观六年 · 楷书");

    expect(formatCatalogCardColophon({ kind: "inscription" })).toBeUndefined();
    expect(formatCatalogCardMeta({ kind: "inscription" })).toBe("碑刻");
    expect(formatCatalogCardMeta({ kind: "calligraphy" })).toBe("书帖");
  });

  it("resolves excerpt priority, transcription badge flag, and legacy summary fallback", () => {
    expect(
      resolveCatalogCardExcerpt({
        excerpt: "永和九年，岁在癸丑。",
        excerptSource: "transcription",
      }),
    ).toEqual({ text: "永和九年，岁在癸丑。", isTranscription: true });

    expect(
      resolveCatalogCardExcerpt({
        excerpt: "碑刻简介摘录",
        excerptSource: "description",
      }),
    ).toEqual({ text: "碑刻简介摘录", isTranscription: false });

    expect(
      resolveCatalogCardExcerpt({
        summary: "仅含旧版 summary 的摘要",
      }),
    ).toEqual({ text: "仅含旧版 summary 的摘要", isTranscription: false });

    expect(resolveCatalogCardExcerpt({ excerpt: "   " })).toBeNull();
    expect(resolveCatalogCardExcerpt({})).toBeNull();
  });
});
