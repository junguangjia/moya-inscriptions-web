import { describe, expect, it } from "vitest";

import { buildDetailReadingSections } from "./detail-reading-structure";
import type { CatalogDetailPresentation } from "./catalog-detail-presentation";

const completeCatalog: CatalogDetailPresentation = {
  id: "catalog-1",
  kind: "inscription",
  title: "泰山经石峪金刚经",
  periodLabel: "北齐",
  aliases: ["经石峪刻经"],
  summary: "摩崖巨字刻经。",
  facts: [
    { label: "书者", value: "传安道壹" },
    { label: "书体", value: "隶楷之间" },
    { label: "空值项", value: "   " },
  ],
  sections: [
    { key: "description", title: "简介", text: "简介内容" },
    { key: "transcription", title: "释文", text: "释文内容" },
    { key: "historicalContext", title: "历史背景", text: "背景内容" },
    { key: "scholarlyResearch", title: "学术研究", text: "研究内容" },
  ],
  source: "qa",
  sourceCitations: [{ label: "泰山石刻大全", scopeLabel: "简介、释文" }],
  media: [],
};

const baseWork: Extract<CatalogDetailPresentation, { contentType: "work" }> = {
  contentType: "work",
  id: "work-1",
  authorId: "author-1",
  authorName: "临帖人",
  canEdit: false,
  available: true,
  title: "",
  aliases: [],
  facts: [],
  sections: [{ key: "description", title: "正文", text: "试写小楷数行。" }],
  source: "runtime",
  sourceCitations: [],
  media: [],
};

describe("buildDetailReadingSections", () => {
  it("lists only present 详情 sections in order and never duplicates comments/题跋", () => {
    const sections = buildDetailReadingSections(completeCatalog);
    expect(sections.map((section) => section.key)).toEqual([
      "overview",
      "facts",
      "description",
      "transcription",
      "historicalContext",
      "scholarlyResearch",
      "sources",
    ]);
    expect(
      sections.some(
        (section) =>
          section.key === "comments" ||
          section.key === "colophon" ||
          section.label.includes("题跋") ||
          section.label.includes("评论"),
      ),
    ).toBe(false);
  });

  it("omits missing catalog sections instead of reserving empty slots", () => {
    const partialCatalog: CatalogDetailPresentation = {
      ...completeCatalog,
      facts: [],
      sections: [{ key: "transcription", title: "释文", text: "只有释文" }],
      sourceCitations: [],
    };
    expect(buildDetailReadingSections(partialCatalog)).toEqual([
      { key: "overview", label: "题要" },
      { key: "transcription", label: "释文" },
    ]);
  });

  it("omits facts when every fact value is blank", () => {
    const blankFactsCatalog: CatalogDetailPresentation = {
      ...completeCatalog,
      facts: [{ label: "书者", value: "   " }],
      sections: [{ key: "transcription", title: "释文", text: "只有释文" }],
      sourceCitations: [],
    };
    expect(buildDetailReadingSections(blankFactsCatalog)).toEqual([
      { key: "overview", label: "题要" },
      { key: "transcription", label: "释文" },
    ]);
  });

  it("keeps sparse works to a single section and adds 性质 only when authorship exists", () => {
    expect(buildDetailReadingSections(baseWork)).toEqual([
      { key: "overview", label: "正文" },
    ]);
    expect(
      buildDetailReadingSections({
        ...baseWork,
        authorship: {
          kind: "original" as const,
          label: "原创",
          references: [],
        },
      }),
    ).toEqual([
      { key: "overview", label: "正文" },
      { key: "authorship", label: "性质" },
    ]);
  });
});
