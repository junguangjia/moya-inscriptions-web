/** The standalone renderer is separate from the ordinary Web editor. */
export const embeddedArticleEnabled = (): boolean =>
  process.env.NODE_ENV === "development" ||
  (process.env.NODE_ENV === "production" &&
    process.env.MOYA_EMBEDDED_ARTICLE_EDITOR_ENABLED === "true");
