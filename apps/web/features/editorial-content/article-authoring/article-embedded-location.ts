import { parseProductEditorTarget } from "../../product-shell/product-history";

import type { ArticleEditorTarget } from "../../product-shell/product-history";

export const embeddedArticlePath = "/article-authoring/embedded";
export const embeddedArticleExitPath = `${embeddedArticlePath}/exit`;
export const embeddedArticleBackEvent = "moya-android-article-back";

export const exitToApp = () => window.location.assign(embeddedArticleExitPath);

export type EmbeddedArticleMode = "drafts" | "new" | "connections";

export const articleDraftList: ArticleEditorTarget = { type: "article-list" };

export const readEmbeddedArticleTarget = (
  state: unknown,
): ArticleEditorTarget => {
  const value =
    typeof state === "object" &&
    state !== null &&
    "artvennArticleTarget" in state
      ? parseProductEditorTarget(state.artvennArticleTarget)
      : null;
  return value?.type === "article-draft" ? value : articleDraftList;
};

export const replaceEmbeddedArticleTarget = (target: ArticleEditorTarget) => {
  // Preserve Next's own history keys without putting a private draft ID in its URL.
  window.history.replaceState(
    { ...window.history.state, artvennArticleTarget: target },
    "",
    embeddedArticlePath,
  );
};
