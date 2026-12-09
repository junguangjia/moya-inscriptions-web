import type { Metadata } from "next";
import { notFound } from "next/navigation";
import {
  EmbeddedArticle,
  EmbeddedArticleUnavailable,
} from "../../../features/editorial-content/article-authoring/article-embedded";
import { fetchServerCurrentUser } from "../../../lib/public-api/server";
import { readFormalRequestContext } from "../../formal-request-context";
import { readVisitorAccess } from "../../product-access";
import { embeddedArticleEnabled } from "./admission";

export const dynamic = "force-dynamic";
export const metadata: Metadata = {
  robots: { index: false, follow: false },
};

export default async function EmbeddedArticlePage({
  searchParams,
}: {
  readonly searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  if (!embeddedArticleEnabled()) notFound();
  const query = await searchParams;
  const mode = query.mode ?? "drafts";
  if (
    Object.keys(query).some((name) => name !== "mode") ||
    (mode !== "drafts" && mode !== "new" && mode !== "connections")
  )
    notFound();

  const access = await readVisitorAccess();
  if (access.state === "unavailable")
    return (
      <EmbeddedArticleUnavailable message="暂时无法连接编辑器，请返回 App 后重试。" />
    );
  if (access.state === "restricted")
    return <EmbeddedArticleUnavailable message="当前账号尚未获得访问权限。" />;
  if (access.state === "sign_in_required" || access.token === undefined)
    return (
      <EmbeddedArticleUnavailable message="请在 App 登录后打开专题编辑器。" />
    );
  // An open site can admit a guest. Check the session before mounting even
  // when the product-access endpoint admits any visitor.
  const owner = await fetchServerCurrentUser(access.token);
  if (owner.state !== "success")
    return (
      <EmbeddedArticleUnavailable
        message={
          owner.state === "unauthenticated"
            ? "请在 App 登录后打开专题编辑器。"
            : "暂时无法连接编辑器，请返回 App 后重试。"
        }
      />
    );
  const { initialPlatform } = await readFormalRequestContext();
  return <EmbeddedArticle mode={mode} platform={initialPlatform} />;
}
