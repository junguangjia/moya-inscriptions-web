import {
  ARTICLE_PICTURE_RIGHTS_LABELS,
  ARTICLE_PICTURE_RIGHTS_STATES,
  articlePictureEditSchema,
  articlePictureFactsSchema,
  articlePictureLicenceOf,
  editorialMediaIngestStartSchema,
  editorialRegisteredMediaSchema,
} from "@moya/contracts/internal/editorial";
import {
  articleDetailAnswerSchema,
  articleDetailSchema,
  articlePictureCreditSchema,
} from "@moya/contracts/schemas";
import { describe, expect, it } from "vitest";

/* article-own-pictures-v1 (#553): what a picture of an Article's own must say. */

const facts = {
  credit: "合成博物馆",
  source: "合成图录，第 12 页",
  rightsState: "other_unconfirmed",
} as const;
const accepts = (value: object) =>
  articlePictureFactsSchema.safeParse({ ...facts, ...value }).success;

describe("the facts of a picture", () => {
  it("accept every rights state, and name a licence for the four that are one", () => {
    for (const rightsState of ARTICLE_PICTURE_RIGHTS_STATES) {
      const licence = articlePictureLicenceOf(rightsState);
      expect(
        accepts({
          rightsState,
          ...(licence === undefined
            ? {}
            : { licenceUrl: "https://licence.example.invalid/4.0" }),
        }),
        rightsState,
      ).toBe(true);
      expect(ARTICLE_PICTURE_RIGHTS_LABELS[rightsState]).toBeTruthy();
    }
    expect(
      ARTICLE_PICTURE_RIGHTS_STATES.filter(
        (state) => articlePictureLicenceOf(state) !== undefined,
      ),
    ).toEqual(["cc_by", "cc_by_sa", "cc0", "public_domain"]);
  });

  it("refuse a missing credit or source, more than a line, and an address that is not https", () => {
    for (const refused of [
      { credit: undefined },
      { credit: "" },
      { credit: " 合成 " },
      { credit: "合成\n博物馆" },
      { credit: "合".repeat(201) },
      { source: undefined },
      { source: "源".repeat(301) },
      { source: "\ud800" },
      { sourceUrl: "http://museum.example.invalid/" },
      { sourceUrl: "javascript:alert(1)" },
      { sourceUrl: "https://name@museum.example.invalid/" },
      { rightsState: "all_rights_reserved" },
      { rightsState: "cc_by" },
      { licenceUrl: "https://licence.example.invalid/4.0" },
    ])
      expect(accepts(refused), JSON.stringify(refused)).toBe(false);
  });

  it("are edited one at a time, an address cleared by null", () => {
    expect(
      articlePictureEditSchema.safeParse({ sourceUrl: null }).success,
    ).toBe(true);
    for (const refused of [{}, { credit: null }, { mediaId: "x" }])
      expect(articlePictureEditSchema.safeParse(refused).success).toBe(false);
  });
});

describe("an upload's owner", () => {
  const intent = {
    transferId: "1".repeat(64),
    mediaId: "synthetic-picture",
    sha256: "2".repeat(64),
    bytes: 1024,
    mimeType: "image/jpeg",
    md5Base64: "AAAAAAAAAAAAAAAAAAAAAA==",
    alt: "合成配图",
  };
  const starts = (value: object) =>
    editorialMediaIngestStartSchema.safeParse({ ...intent, ...value }).success;

  it("is a Catalog record or an Article's picture, never both or neither", () => {
    expect(starts({ catalogId: "synthetic-catalog" })).toBe(true);
    expect(starts({ use: "article", picture: facts })).toBe(true);
    for (const refused of [
      {},
      { use: "article" },
      { picture: facts },
      { catalogId: "synthetic-catalog", picture: facts },
      { catalogId: "synthetic-catalog", use: "article", picture: facts },
      { use: "article", picture: facts, orderConfidence: "HIGH" },
      { use: "catalog", catalogId: "synthetic-catalog" },
    ])
      expect(starts(refused), JSON.stringify(refused)).toBe(false);
  });

  it("is read back the same way", () => {
    const media = {
      id: 7,
      mediaId: "synthetic-picture",
      objectKey: "editorial/synthetic.jpg",
      sha256: "2".repeat(64),
      mimeType: "image/jpeg",
      filesize: 1024,
      filename: "synthetic.jpg",
      width: 3,
      height: 2,
      alt: "合成配图",
    };
    const reads = (value: object) =>
      editorialRegisteredMediaSchema.safeParse({ ...media, ...value }).success;
    expect(reads({ catalogId: "synthetic-catalog" })).toBe(true);
    expect(reads({ use: "article", picture: facts })).toBe(true);
    expect(reads({})).toBe(false);
  });
});

describe("the public credit", () => {
  const detail = {
    id: `article-${"a".repeat(32)}`,
    presentation: "news",
    title: "合成近闻",
    subtitle: null,
    summary: null,
    section: null,
    issue: null,
    byline: "合成编辑部",
    cover: null,
    firstPublishedAt: "2026-12-31T00:00:00.000Z",
    publishedAt: "2026-12-31T00:00:00.000Z",
    updatedAt: "2026-12-31T00:00:00.000Z",
    intro: null,
    sections: [
      { heading: null, paragraphs: ["正文"], image: null, imageCaption: null },
    ],
    citations: [],
  };
  const credited = {
    ...detail,
    coverCredit: null,
    sections: [{ ...detail.sections[0], imageCredit: null }],
  };

  it("never carries a rights state that is no licence", () => {
    const credit = {
      type: "picture",
      credit: "合成博物馆",
      source: "官网",
      sourceUrl: null,
      licence: null,
    };
    expect(articlePictureCreditSchema.safeParse(credit).success).toBe(true);
    expect(
      articlePictureCreditSchema.safeParse({
        ...credit,
        rightsState: "official_unconfirmed",
      }).success,
    ).toBe(false);
    expect(
      articlePictureCreditSchema.safeParse({
        ...credit,
        licence: { code: "official_unconfirmed", url: null },
      }).success,
    ).toBe(false);
  });

  it("is a shape of its own: a released client's schema refuses it, a new client reads both", () => {
    expect(articleDetailSchema.safeParse(detail).success).toBe(true);
    expect(articleDetailSchema.safeParse(credited).success).toBe(false);
    expect(articleDetailAnswerSchema.safeParse(detail).success).toBe(true);
    expect(articleDetailAnswerSchema.safeParse(credited).success).toBe(true);
  });
});
