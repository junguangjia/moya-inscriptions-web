import { describe, expect, it } from "vitest";

import {
  articleDetailAnswerSchema,
  articleDetailWithExhibitionSchema,
  articleExhibitionSchema,
  articleWorkSchema,
  exhibitionDatesText,
} from "@moya/contracts/schemas";

/* article-exhibition-v1: what a client that asks for exhibitions is answered. */
const exhibition = {
  opensOn: "2026-06-27",
  closesOn: "2027-01-03",
  venue: "合成博物馆",
  hall: "二楼",
  hours: null,
  admission: "免费",
  booking: {
    need: "none",
    note: null,
    link: { label: "官网", url: "https://museum.example.invalid/visit" },
  },
};
const work = {
  role: "highlight",
  artist: "合成作者",
  date: null,
  onView: null,
};
const detail = {
  id: `article-${"a".repeat(32)}`,
  presentation: "news",
  title: "合成展讯",
  subtitle: null,
  summary: null,
  section: null,
  issue: null,
  byline: "合成编辑部",
  cover: null,
  coverCredit: null,
  firstPublishedAt: "2026-12-31T00:00:00.000Z",
  publishedAt: "2026-12-31T00:00:00.000Z",
  updatedAt: "2026-12-31T00:00:00.000Z",
  intro: null,
  exhibition,
  sections: [
    {
      heading: "《合成帖》",
      paragraphs: ["正文"],
      image: null,
      imageCaption: null,
      imageCredit: null,
      work,
    },
  ],
  citations: [],
};

describe("the days of an exhibition", () => {
  it.each([
    ["2026-06-27", "2027-01-03", "2026年6月27日至2027年1月3日"],
    ["2027-01-01", "2027-03-22", "2027年1月1日至3月22日"],
    ["2026-11-27", null, "2026年11月27日起"],
  ])("%s to %s read %s", (opensOn, closesOn, text) => {
    expect(exhibitionDatesText({ opensOn, closesOn })).toBe(text);
  });
});

describe("an Article with its exhibition", () => {
  it("is read whole, and is not taken for an answer with less", () => {
    expect(articleDetailWithExhibitionSchema.parse(detail)).toEqual(detail);
    expect(articleDetailAnswerSchema.parse(detail)).toEqual(detail);
  });

  it("says null where there is no exhibition and no work", () => {
    const none = {
      ...detail,
      exhibition: null,
      sections: [{ ...detail.sections[0], work: null }],
    };
    expect(articleDetailWithExhibitionSchema.parse(none)).toEqual(none);
    const absent: Record<string, unknown> = { ...detail };
    delete absent.exhibition;
    expect(articleDetailWithExhibitionSchema.safeParse(absent).success).toBe(
      false,
    );
  });

  it("takes no day that is none, no plain address and no unknown role", () => {
    const refused = (change: object) =>
      articleExhibitionSchema.safeParse({ ...exhibition, ...change }).success;
    expect(refused({})).toBe(true);
    expect(refused({ opensOn: "2026-02-30" })).toBe(false);
    expect(refused({ opensOn: "2026年6月27日" })).toBe(false);
    expect(
      refused({
        booking: {
          ...exhibition.booking,
          link: { label: "官网", url: "http://museum.example.invalid" },
        },
      }),
    ).toBe(false);
    expect(articleWorkSchema.safeParse({ ...work, role: "main" }).success).toBe(
      false,
    );
  });
});
