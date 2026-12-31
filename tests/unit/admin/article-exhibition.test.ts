import { describe, expect, it } from "vitest";

import {
  articleContentFingerprint,
  assertExhibitionPublishable,
  withEmptyGroups,
} from "admin/editorial-content";

/* article-exhibition-v1: what a publish asks of an exhibition and its works. */
const exhibition = {
  opensOn: "2026-06-27",
  closesOn: "2027-01-03",
  venue: "合成博物馆",
  hall: "二楼",
  hours: null,
  admission: null,
  booking: {
    need: "none",
    note: null,
    link: { label: "官网", url: "https://museum.example.invalid/visit" },
  },
};
const section = (role: string | null, more: object = {}) => ({
  heading: "《合成帖》",
  body: "正文",
  image: 5,
  work: { role, artist: null, date: null, onView: null },
  ...more,
});
const highlight = section("highlight");
const more = section("more", { image: null });
const plain = { heading: null, body: "正文", image: null, work: null };
const refusal = (content: object): string => {
  try {
    assertExhibitionPublishable({ presentation: "news", ...content });
    return "NONE";
  } catch (error) {
    return (error as Error).message;
  }
};

describe("publishing an exhibition", () => {
  it("takes one with its works, and an Article that has neither", () => {
    expect(
      refusal({
        exhibition,
        sections: [highlight, highlight, highlight, more, plain],
      }),
    ).toBe("NONE");
    expect(refusal({ exhibition: null, sections: [plain] })).toBe("NONE");
    // As Payload reads an Article nobody has filled these in for.
    expect(
      refusal(withEmptyGroups({ exhibition: null, sections: [plain] })),
    ).toBe("NONE");
    expect(refusal({ exhibition: { ...exhibition, closesOn: null } })).toBe(
      "NONE",
    );
  });

  it.each([
    ["no first day", { exhibition: { ...exhibition, opensOn: " " } }],
    ["no venue", { exhibition: { ...exhibition, venue: null } }],
    [
      "half a link",
      {
        exhibition: {
          ...exhibition,
          booking: {
            ...exhibition.booking,
            link: { label: null, url: "https://museum.example.invalid" },
          },
        },
      },
    ],
    [
      "an end before its start",
      { exhibition: { ...exhibition, closesOn: "2026-06-26" } },
    ],
    [
      "no room for the visit in the text",
      { exhibition, sections: Array.from({ length: 40 }, () => plain) },
    ],
    ["a work without a name", { sections: [{ ...highlight, heading: null }] }],
    [
      "a work without a place",
      { sections: [section(null, { work: { artist: "合成作者" } })] },
    ],
    [
      "four highlights",
      { sections: [highlight, highlight, highlight, highlight] },
    ],
    [
      "a highlight without a picture",
      { sections: [section("highlight", { image: null })] },
    ],
    ["a highlight after another work", { sections: [more, highlight] }],
    [
      "a work whose text leaves no room for its maker",
      {
        sections: [{ ...highlight, body: Array(400).fill("段").join("\n\n") }],
      },
    ],
    ["a highlight after plain text", { sections: [plain, highlight] }],
    [
      "an academic Article's exhibition",
      { presentation: "academic", exhibition },
    ],
    [
      "an academic Article's work",
      { presentation: "academic", sections: [highlight] },
    ],
  ])("refuses %s", (_name, content) => {
    expect(refusal(content)).toMatch(/（CONTENT_INVALID）$/u);
  });

  it("takes a Catalog record's picture for a highlight too", () => {
    expect(
      refusal({
        sections: [section("highlight", { image: null, imageCatalog: 7 })],
      }),
    ).toBe("NONE");
  });
});

describe("a save that clears a group", () => {
  it("names every field of it, and leaves out what the client did not send", () => {
    expect(withEmptyGroups({ title: "合成" })).toEqual({ title: "合成" });
    expect(
      withEmptyGroups({ exhibition: null, sections: [{ body: "正文" }] }),
    ).toEqual({
      exhibition: {
        opensOn: null,
        closesOn: null,
        venue: null,
        hall: null,
        hours: null,
        admission: null,
        booking: { need: null, note: null, link: { label: null, url: null } },
      },
      sections: [{ body: "正文" }],
    });
    expect(
      withEmptyGroups({ sections: [null, { id: "row", work: null }] }),
    ).toEqual({
      sections: [
        null,
        {
          id: "row",
          work: { role: null, artist: null, date: null, onView: null },
        },
      ],
    });
  });
});

describe("the content fingerprint", () => {
  const article = { title: "合成展讯", sections: [{ body: "正文" }] };
  it("is what it was where nothing is filled, and covers what is", () => {
    const before = articleContentFingerprint(article);
    expect(
      articleContentFingerprint(
        withEmptyGroups({ ...article, exhibition: null }),
      ),
    ).toBe(before);
    const shown = articleContentFingerprint({ ...article, exhibition });
    expect(shown).not.toBe(before);
    expect(
      articleContentFingerprint({
        ...article,
        exhibition: { ...exhibition, venue: "别处" },
      }),
    ).not.toBe(shown);
    expect(
      articleContentFingerprint({
        ...article,
        sections: [{ body: "正文", work: highlight.work }],
      }),
    ).not.toBe(before);
  });
});
