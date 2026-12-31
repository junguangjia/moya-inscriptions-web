import { z } from "zod";

import {
  ARTICLE_PICTURE_CREDIT_MAXIMUM,
  ARTICLE_PICTURE_SOURCE_MAXIMUM,
  ARTICLE_PICTURE_URL_MAXIMUM,
  isArticlePictureText,
  isArticlePictureUrl,
  type ArticlePictureLicence,
} from "../../schemas.js";

/**
 * A picture of an Article's own (article-own-pictures-v1, #553): a row of the media
 * collection whose `use` is `article`. It belongs to no Catalog record, and says who
 * made it, where it came from and on what footing it is shown.
 */

/** What a media row is for. Fixed when the row is made. */
export const EDITORIAL_MEDIA_USES = ["catalog", "article"] as const;
export type EditorialMediaUse = (typeof EDITORIAL_MEDIA_USES)[number];

/**
 * On what footing a picture is shown, as it is known. The two `unconfirmed` states are
 * for official pictures and for pictures from other material whose permission nobody has
 * confirmed: they are accepted, and they never read as a licence.
 */
export const ARTICLE_PICTURE_RIGHTS_STATES = [
  "own_work",
  "permission_given",
  "cc_by",
  "cc_by_sa",
  "cc0",
  "public_domain",
  "press_picture",
  "official_unconfirmed",
  "other_unconfirmed",
] as const;
export type ArticlePictureRightsState =
  (typeof ARTICLE_PICTURE_RIGHTS_STATES)[number];

export const ARTICLE_PICTURE_RIGHTS_LABELS: Readonly<
  Record<ArticlePictureRightsState, string>
> = {
  own_work: "自有作品",
  permission_given: "已获授权",
  cc_by: "CC BY（署名）",
  cc_by_sa: "CC BY-SA（署名、相同方式共享）",
  cc0: "CC0（放弃权利）",
  public_domain: "公有领域",
  press_picture: "媒体资料图（主办方供报道使用）",
  official_unconfirmed: "官方图片（博物馆、主办方），授权未确认",
  other_unconfirmed: "其他资料图片（书籍、图录、网页），授权未确认",
};

/** The states that name a licence a reader may be told, and its public code. */
const LICENCE_OF_STATE: Readonly<
  Partial<Record<ArticlePictureRightsState, ArticlePictureLicence["code"]>>
> = {
  cc_by: "cc-by",
  cc_by_sa: "cc-by-sa",
  cc0: "cc0",
  public_domain: "public-domain",
};

export const articlePictureLicenceOf = (
  state: ArticlePictureRightsState,
): ArticlePictureLicence["code"] | undefined => LICENCE_OF_STATE[state];

/** CC BY and CC BY-SA ask for the licence's address beside the credit. */
const LICENCE_URL_REQUIRED: ReadonlySet<ArticlePictureRightsState> = new Set([
  "cc_by",
  "cc_by_sa",
]);

const pictureText = (maximum: number) =>
  z
    .string()
    .min(1)
    .max(maximum)
    .refine(isArticlePictureText, { message: "One trimmed line of text" });
const pictureUrl = z
  .string()
  .max(ARTICLE_PICTURE_URL_MAXIMUM)
  .refine(isArticlePictureUrl, { message: "An https address" });

const factsShape = {
  /** Who made it or holds it, as readers see it. */
  credit: pictureText(ARTICLE_PICTURE_CREDIT_MAXIMUM),
  /** Where it was taken from: a site, a book and page, a press kit. Readers see it. */
  source: pictureText(ARTICLE_PICTURE_SOURCE_MAXIMUM),
  sourceUrl: pictureUrl.optional(),
  /** Kept in the Admin; readers are told only a licence that is one. */
  rightsState: z.enum(ARTICLE_PICTURE_RIGHTS_STATES),
  licenceUrl: pictureUrl.optional(),
};

export type ArticlePictureField = keyof typeof factsShape;
export const ARTICLE_PICTURE_FIELDS = Object.keys(
  factsShape,
) as readonly ArticlePictureField[];

/** Whether a licence address is required, allowed or out of place for a state. */
export const articlePictureLicenceUrlRule = (
  state: ArticlePictureRightsState,
): "required" | "optional" | "none" =>
  LICENCE_URL_REQUIRED.has(state)
    ? "required"
    : articlePictureLicenceOf(state) === undefined
      ? "none"
      : "optional";

export const articlePictureFactsSchema = z
  .strictObject(factsShape)
  .superRefine(({ rightsState, licenceUrl }, context) => {
    const rule = articlePictureLicenceUrlRule(rightsState);
    if (rule === "required" && licenceUrl === undefined)
      context.addIssue({
        code: "custom",
        path: ["licenceUrl"],
        message: "This licence needs its address",
      });
    if (rule === "none" && licenceUrl !== undefined)
      context.addIssue({
        code: "custom",
        path: ["licenceUrl"],
        message: "Only a licence has an address",
      });
  });
export type ArticlePictureFacts = z.infer<typeof articlePictureFactsSchema>;

/** What an edit may send: any of the facts, and null clears an address. */
export const articlePictureEditSchema = z
  .strictObject({
    credit: factsShape.credit,
    source: factsShape.source,
    sourceUrl: pictureUrl.nullable(),
    rightsState: factsShape.rightsState,
    licenceUrl: pictureUrl.nullable(),
  })
  .partial()
  .refine((value) => Object.keys(value).length > 0, {
    message: "An edit names a field",
  });
export type ArticlePictureEdit = z.infer<typeof articlePictureEditSchema>;

/**
 * Where a picture of an Article stands on its way to readers.
 * `ready`: its public copies are complete, so the Article can be published.
 * `preparing`: asked for, and the worker has not finished.
 * `not_requested`: nobody has asked yet; saving the draft or the prepare op asks.
 * `unavailable`: the service that knows did not answer.
 */
export const ARTICLE_PICTURE_STATES = [
  "ready",
  "preparing",
  "not_requested",
  "unavailable",
] as const;
export type ArticlePictureState = (typeof ARTICLE_PICTURE_STATES)[number];
