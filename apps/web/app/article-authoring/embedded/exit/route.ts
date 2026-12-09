import { embeddedArticleEnabled } from "../admission";

export const dynamic = "force-dynamic";

/** Native intercepts this navigation after the editor finishes its existing leave flow. */
export const GET = () =>
  new Response(null, {
    status: embeddedArticleEnabled() ? 204 : 404,
    headers: { "Cache-Control": "no-store" },
  });
