import { articlePictureCreditSchema } from "@moya/contracts/schemas";

import type { EditorialMediaRecord } from "@moya/api";
import type { ArticlePictureCredit, MediaId } from "@moya/contracts";

/*
 * A picture of an Article's own, as the published Article views answer it
 * (article-own-pictures-v1, CMS migration 20261231_100000): one jsonb of its image
 * facts, credit, source and licence, or null. The view states a licence only where the
 * picture has one.
 */

export interface ArticlePicture {
  readonly media: EditorialMediaRecord;
  readonly credit: ArticlePictureCredit;
}

const string = (value: unknown): value is string =>
  typeof value === "string" && value.length > 0;
const size = (value: unknown): value is number =>
  typeof value === "number" && Number.isSafeInteger(value) && value > 0;
const link = (value: unknown): string | null => (string(value) ? value : null);

/**
 * Null for no picture. A row that cannot be read as one fails the read, as a Catalog
 * image row does: a picture without its credit is never shown in silence.
 */
export const readArticlePicture = (value: unknown): ArticlePicture | null => {
  if (value === null || value === undefined) return null;
  const row = value as Record<string, unknown>;
  if (
    typeof value !== "object" ||
    !string(row.mediaId) ||
    !string(row.objectKey) ||
    !string(row.alt) ||
    !size(row.width) ||
    !size(row.height)
  )
    throw new Error("Invalid PostgreSQL Article picture");
  return {
    media: {
      id: row.mediaId as MediaId,
      objectKey: row.objectKey,
      alt: row.alt,
      width: row.width,
      height: row.height,
    },
    credit: articlePictureCreditSchema.parse({
      type: "picture",
      credit: row.credit,
      source: row.source,
      sourceUrl: link(row.sourceUrl),
      licence: string(row.licence)
        ? { code: row.licence, url: link(row.licenceUrl) }
        : null,
    }),
  };
};

/** The published Catalog record whose picture stands there, by its title. */
export const catalogPictureCredit = (
  catalogId: string | null,
  title: string | null,
): ArticlePictureCredit | null =>
  catalogId === null || title === null
    ? null
    : articlePictureCreditSchema.parse({ type: "catalog", catalogId, title });
