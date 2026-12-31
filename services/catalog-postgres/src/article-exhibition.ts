import {
  articleExhibitionSchema,
  articleWorkSchema,
} from "@moya/contracts/schemas";

import type { ArticleExhibition, ArticleWork } from "@moya/contracts";

/*
 * The exhibition an Article reports on and the work a section is about, as the published
 * Article views answer them (article-exhibition-v1, CMS migration 20261231_220346): one
 * jsonb in the shape readers get, or null.
 */

/** A blank text says nothing, whichever white space it is made of. */
const said = (value: unknown): unknown =>
  typeof value === "string"
    ? value.trim() || null
    : value !== null && typeof value === "object"
      ? Object.fromEntries(
          Object.entries(value).map(([key, entry]) => [key, said(entry)]),
        )
      : (value ?? null);

const exhibition = articleExhibitionSchema.nullable();

/** One that cannot be read fails the read of its Article. */
export const readArticleExhibition = (
  value: unknown,
): ArticleExhibition | null => exhibition.parse(said(value));

/** In a list, one that cannot be read is left out: it must not cost the others. */
export const listedArticleExhibition = (
  value: unknown,
): ArticleExhibition | null => exhibition.catch(null).parse(said(value));

export const readArticleWork = (value: unknown): ArticleWork | null =>
  articleWorkSchema.nullable().parse(said(value));
