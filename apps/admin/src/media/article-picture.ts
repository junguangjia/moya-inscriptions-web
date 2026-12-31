import {
  ARTICLE_PICTURE_FIELDS,
  articlePictureFactsSchema,
  type ArticlePictureFacts,
} from "@moya/contracts/internal/editorial";

import { publicMediaSchema } from "@moya/contracts/schemas";

import { EditorialError } from "../editorial/errors";
import { linkCarriesCredential } from "../editorial/link-credential";

/**
 * A picture of an Article's own, as a media row holds it (article-own-pictures-v1).
 */

/**
 * What a picture of an Article's own holds where a Catalog original names its record.
 * No Catalog id holds a space, so no record and no scope can ever be this one, and the
 * column stays what every released reader expects of it: never empty.
 */
export const ARTICLE_PICTURE_HOME = "article pictures";

export const isArticlePicture = (record: { readonly use?: unknown }): boolean =>
  record.use === "article";

/** A form sends an empty field as null or "": neither is a fact. */
export const given = (value: unknown): unknown =>
  value === null || value === "" ? undefined : value;

/**
 * Whether readers can be given this description. The public list answers it beside
 * other Articles, and one that breaks its rule would take the whole page down.
 */
export const isPictureAlt = (value: unknown): boolean =>
  publicMediaSchema.shape.alt.safeParse(value).success;

/** The facts a media row holds of a picture, unread and unchecked. */
export const articlePictureFactsOf = (
  record: Readonly<Record<string, unknown>>,
): Record<string, unknown> =>
  Object.fromEntries(
    ARTICLE_PICTURE_FIELDS.flatMap((field) => {
      const value = given(record[field]);
      return value === undefined ? [] : [[field, value]];
    }),
  );

/** What each refusal says to a person at a form in the Admin. */
const REFUSALS = {
  ARTICLE_PICTURE_RIGHTS_REQUIRED:
    "请填写完整：署名、来源、权利状态；CC BY 和 CC BY-SA 还要填许可协议链接；链接须以 https 开头",
  ARTICLE_PICTURE_LINK_REFUSED:
    "链接里带有登录凭据或签名，读者会看到它，请换成公开的网页地址",
  ARTICLE_PICTURE_TWO_SOURCES:
    "同一个位置只能用一张图：自己的图片，或引用一件资料记录",
  ARTICLE_PICTURE_INVALID:
    "选中的图片不存在、不是「文章配图」，或缺少说明、署名、来源、权利状态",
  ARTICLE_PICTURE_OWNER_ONLY: "这个账号不能更换文章自己的配图",
  ARTICLE_PICTURE_READINESS_UNAVAILABLE:
    "暂时查不到配图是否准备好，请过一会儿再发布",
  ARTICLE_PICTURE_NOT_READY:
    "配图还没准备好，请过几分钟再发布；如果文章撤下过，或草稿放了超过七天，先再保存一次草稿",
} as const;

export const articlePictureRefusal = (
  code: keyof typeof REFUSALS,
  status: number,
  fields: string[],
) => new EditorialError(code, status, fields, REFUSALS[code]);

/** Refused by the field at fault, so a form and a client both learn which. */
export const assertArticlePictureFacts = (
  record: Readonly<Record<string, unknown>>,
): ArticlePictureFacts => {
  const parsed = articlePictureFactsSchema.safeParse(
    articlePictureFactsOf(record),
  );
  if (!parsed.success)
    throw articlePictureRefusal("ARTICLE_PICTURE_RIGHTS_REQUIRED", 400, [
      ...new Set(parsed.error.issues.map(({ path }) => String(path[0]))),
    ]);
  // Readers follow these: an address copied with its token would hand the token out.
  const leaking = (["sourceUrl", "licenceUrl"] as const).filter((field) => {
    const link = parsed.data[field];
    return link !== undefined && linkCarriesCredential(link);
  });
  if (leaking.length > 0)
    throw articlePictureRefusal("ARTICLE_PICTURE_LINK_REFUSED", 400, leaking);
  return parsed.data;
};

/** Checked facts as a row takes them: an address nobody gave is left out, not undefined. */
export const storedArticlePictureFacts = ({
  sourceUrl,
  licenceUrl,
  ...facts
}: ArticlePictureFacts) => ({
  ...facts,
  ...(sourceUrl === undefined ? {} : { sourceUrl }),
  ...(licenceUrl === undefined ? {} : { licenceUrl }),
});
