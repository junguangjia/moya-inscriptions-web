import {
  articleCollectionDetailSchema,
  articleCollectionPageSchema,
  articleDetailSchema,
  articleDetailWithCreditsSchema,
  articlePageSchema,
} from "@moya/contracts/schemas";

import type {
  ArticleCollectionDetail,
  ArticleCollectionPage,
  ArticleDetail,
  ArticleDetailWithCredits,
  ArticlePage,
} from "@moya/contracts";

/**
 * The editorial read DTOs are validated against the public Contracts at the
 * application boundary; the runtime schemas stay inside this mapper.
 */
export const parseArticlePage = (value: unknown): ArticlePage =>
  articlePageSchema.parse(value);
export const parseArticleDetail = (value: unknown): ArticleDetail =>
  articleDetailSchema.parse(value);
export const parseArticleDetailWithCredits = (
  value: unknown,
): ArticleDetailWithCredits => articleDetailWithCreditsSchema.parse(value);
export const parseArticleCollectionPage = (
  value: unknown,
): ArticleCollectionPage => articleCollectionPageSchema.parse(value);
export const parseArticleCollectionDetail = (
  value: unknown,
): ArticleCollectionDetail => articleCollectionDetailSchema.parse(value);
