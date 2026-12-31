import { describe, expect, it } from "vitest";

import { articleContentFingerprint } from "admin/editorial-content";

/*
 * article-own-pictures-v1 (#553). An approval binds an Article by this digest. Adding
 * the picture fields must not move the digest of an Article that has none, or every
 * approval given before the release would name something else.
 */
const article = {
  presentation: "news",
  title: "合成近闻",
  subtitle: null,
  summary: "摘要",
  section: "田野观察",
  issue: null,
  byline: "合成编辑部",
  coverCatalog: 7,
  coverAlt: null,
  intro: null,
  sections: [
    {
      id: "row-1",
      heading: null,
      body: "第一段。",
      imageCatalog: 9,
      imageCaption: "说明",
    },
    {
      id: "row-2",
      heading: "二",
      body: "第二段。",
      imageCatalog: null,
      imageCaption: null,
    },
  ],
  citations: [{ id: "row-3", text: "合成引用", url: null }],
};
/** What the code released before the fields existed (a32dfcc6) answered for it. */
const RELEASED =
  "9b85a33784d04ed64e98704e73a1dcc2099b7fb17d7e7be448f42cb0b5b5bd89";

describe("an Article's content fingerprint", () => {
  it("is what it was for an Article without pictures of its own", () => {
    expect(articleContentFingerprint(article)).toBe(RELEASED);
    // As the document reads once the columns are there.
    expect(
      articleContentFingerprint({
        ...article,
        coverImage: null,
        sections: article.sections.map((section) => ({
          ...section,
          image: null,
        })),
      }),
    ).toBe(RELEASED);
    expect(articleContentFingerprint({ title: "只有标题" })).toBe(
      "1612a580ba2947a2bb0e16111d7d1a1d5b3a1f2960d83037d1eeb03d4f9722a1",
    );
  });

  it("covers a cover picture and a section's, by row whether populated or not", () => {
    const cover = articleContentFingerprint({ ...article, coverImage: 5 });
    expect(cover).not.toBe(RELEASED);
    expect(
      articleContentFingerprint({
        ...article,
        coverImage: { id: 5, mediaId: "synthetic" },
      }),
    ).toBe(cover);
    const section = (image: unknown) =>
      articleContentFingerprint({
        ...article,
        sections: [{ ...article.sections[0], image }, article.sections[1]],
      });
    expect(section(5)).not.toBe(RELEASED);
    expect(section(5)).not.toBe(section(6));
    expect(section({ id: 5, mediaId: "synthetic" })).toBe(section(5));
  });
});
