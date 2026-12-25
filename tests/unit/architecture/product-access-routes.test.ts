import { readdir, readFile } from "node:fs/promises";
import path from "node:path";

import { describe, expect, it } from "vitest";

import { repositoryRoot } from "./workspace-scanner.js";

const appRoot = path.join(repositoryRoot, "apps", "web", "app");

const collectRoutes = async (directory: string): Promise<string[]> => {
  const routes: string[] = [];
  for (const entry of await readdir(directory, { withFileTypes: true })) {
    const entryPath = path.join(directory, entry.name);
    if (entry.isDirectory()) routes.push(...(await collectRoutes(entryPath)));
    else if (entry.name === "page.tsx" || entry.name === "route.ts")
      routes.push(path.relative(appRoot, entryPath).split(path.sep).join("/"));
  }
  return routes;
};

/**
 * How each Web entry point is kept behind the product access policy
 * (closed-beta-access-v1, Issue #212). A new page or route handler fails this
 * test until it is placed in one of these groups, each with its own proof:
 *
 * - `page`      decides on the server with `readVisitorAccess` before loading anything;
 * - `content`   serves files of its own and asks `isProductAccessGranted` first;
 * - `session`   relays to the Backend with the visitor's session, and the
 *               Backend's gate decides;
 * - `bootstrap` obtains, reads or ends a session and serves no product content;
 * - `operator`  answers only to a separate Admin session;
 * - `development` does not exist outside NODE_ENV=development;
 * - `embeddedExit` returns only a status under the embedded editor feature flag;
 * - `androidAssociation` serves the production host's public app signing association;
 * - `asset`     serves design-system styles and brand files only;
 * - `redirect`  carries nothing but a location.
 * - `analytics` receives bounded events through a separately verified ingress;
 *               it serves no product content and Backend verifies its relay.
 */
const routes: Readonly<Record<string, string>> = {
  "page.tsx": "page",
  "article-authoring/approval/page.tsx": "page",
  "article-authoring/consent/[uid]/page.tsx": "page",
  "docs/prototypes/mobile-preview/route.ts": "content",
  "docs/prototypes/mobile-preview/[...path]/route.ts": "content",
  "api/catalog/route.ts": "session",
  "api/catalog/[catalogId]/route.ts": "session",
  "api/catalog/[catalogId]/media/[mediaId]/zoom-blocks/route.ts": "session",
  "api/catalog/[catalogId]/comments/route.ts": "session",
  "api/catalog/[catalogId]/comments/[commentId]/replies/route.ts": "session",
  "api/catalog-search/route.ts": "session",
  "api/community/[...path]/route.ts": "session",
  "api/community/analytics/route.ts": "analytics",
  "api/community/media/[mediaId]/[rendition]/route.ts": "session",
  "api/community/discussion/images/[commentId]/[itemId]/[variant]/route.ts":
    "session",
  "api/community/notifications/stream/route.ts": "session",
  "api/community/publishing/media/[itemId]/[variant]/[editKey]/route.ts":
    "session",
  "api/community/publishing/uploads/[componentId]/route.ts": "session",
  "api/community/timeline/manifest/route.ts": "session",
  "api/community/timeline/parts/[partId]/route.ts": "session",
  "api/community/auth/[...path]/route.ts": "bootstrap",
  "api/community/me/route.ts": "bootstrap",
  // account-switching-v1: the held accounts and the switch between them.
  "api/community/accounts/route.ts": "bootstrap",
  "api/community/accounts/switch/route.ts": "bootstrap",
  "login/page.tsx": "bootstrap",
  "register/page.tsx": "bootstrap",
  "editorial-preview/[id]/page.tsx": "operator",
  "api/catalog/[catalogId]/media/[mediaId]/route.ts": "development",
  "api/community/development/sign-in/route.ts": "development",
  "api/community/development/sign-out/route.ts": "development",
  "api/development/catalog-renditions/[renditionId]/route.ts": "development",
  "api/editorial-media/[owner]/[file]/route.ts": "development",
  "article-authoring/embedded/page.tsx": "page",
  "article-authoring/embedded/exit/route.ts": "embeddedExit",
  ".well-known/assetlinks.json/route.ts": "androidAssociation",
  "dev/community/page.tsx": "development",
  "dev/community/preview/page.tsx": "development",
  "dev/t02p/page.tsx": "development",
  "dev/t02p/qa/page.tsx": "development",
  "login/agreements/page.tsx": "policy",
  "policies/page.tsx": "policy",
  "policies/[policy]/page.tsx": "policy",
  "appeal-login/page.tsx": "bootstrap",
  "docs/design-system/assets/[[...path]]/route.ts": "asset",
  "packages/design-tokens/src/theme.css/route.ts": "asset",
  "packages/ui/src/assets/[[...path]]/route.ts": "asset",
  "packages/ui/src/brand.css/route.ts": "asset",
  "packages/ui/src/styles.css/route.ts": "asset",
  "catalog/[catalogId]/route.ts": "redirect",
};

const proof: Readonly<Record<string, RegExp>> = {
  // These named routes serve only the reviewed static policy document or links.
  policy: /from ["']\.\.?\/content["']|href="\/policies\/terms"/u,
  analytics: /\brelayServerAnalytics\b/u,
  page: /\breadVisitorAccess\(\)/u,
  content: /\bisProductAccessGranted\(request\)/u,
  // Either the handler hands the session cookie on itself, or it uses a relay
  // from the server module, each of which does.
  session:
    /\breadCommunitySessionToken\(|\brelay(?:ServerAuthorCommunity|NotificationStream|ServerPublishingMedia|ServerPublishingUpload|ServerProfileMedia|ServerDiscussionImage|ServerTimelineManifest|ServerTimelinePart)\b/u,
  bootstrap:
    /\brelayServerCommunity(?:Auth|Accounts)\b|\bfetchServerCurrentUser\b|<AuthPage\b|<AppealLogin\b/u,
  operator: /\bfetchServerEditorialPreview\(/u,
  development: /NODE_ENV\s*!==\s*"development"/u,
  // The DAL handler delegates to the exact host and certificate gate.
  androidAssociation:
    /import \{ androidAppLinksResponse \} from "\.\.\/\.\.\/android-app-links-response";[\s\S]*export const GET = \(request: Request\) => androidAppLinksResponse\(request\);/u,
  embeddedExit:
    /export const GET = \(\) =>\s*new Response\(null, \{\s*status: embeddedArticleEnabled\(\) \? 204 : 404,\s*headers: \{ "Cache-Control": "no-store" \},\s*\}\);/u,
  asset: /kind: "(?:demo-assets|design-tokens|ui-styles|ui-assets)"/u,
  // A contentless 307 whose Location is the fixed same-origin template; no
  // Response.redirect (absolute URLs only), so nothing is built from the
  // proxied request origin. The route unit test pins the exact behavior.
  redirect:
    /^(?![\s\S]*\bResponse\.redirect\()[\s\S]*status: 307,\s*headers: \{\s*Location: `\/\?catalogId=\$\{encodedCatalogId\}#detail-\$\{encodedCatalogId\}`/u,
};

describe("product access covers every Web entry point", () => {
  it("places each page and route handler in exactly one access group", async () => {
    expect((await collectRoutes(appRoot)).sort()).toEqual(
      Object.keys(routes).sort(),
    );
  });

  it("finds each group's proof in the entry point itself", async () => {
    const missing: string[] = [];
    for (const [route, group] of Object.entries(routes)) {
      const pattern = proof[group];
      if (
        pattern === undefined ||
        !pattern.test(await readFile(path.join(appRoot, route), "utf8"))
      )
        missing.push(`${route} (${group})`);
    }
    expect(missing).toEqual([]);
  });

  it("keeps the Backend gate's unprotected operations at the named bootstrap list", async () => {
    const gate = await readFile(
      path.join(
        repositoryRoot,
        "services/backend-runtime/src/http/product-access-gate.ts",
      ),
      "utf8",
    );
    const listed = (name: string): string[] => {
      const body = new RegExp(
        `const ${name}: ReadonlySet<string> = new Set\\(\\[([\\s\\S]*?)\\]\\)`,
        "u",
      ).exec(gate)?.[1];
      expect(body).toBeDefined();
      return [...body!.matchAll(/"([^"]+)"/gu)].map((match) => match[1]!);
    };
    expect(listed("openPaths")).toEqual([
      "/health",
      "/v1/analytics/events",
      "/v1/me",
      "/v1/development/sign-in",
      "/v1/development/sign-out",
    ]);
    expect(listed("openAuthOperations")).toEqual([
      "GET capabilities",
      "POST challenges",
      "POST challenges/verify",
      "POST passwords/login",
      "POST passwords/reset",
      "POST registrations",
      "POST sign-out",
      "POST account/deletion",
      "POST appeals/login",
      "POST appeals/challenges",
      "POST appeals/verify",
      "GET appeals/session",
      "POST appeals/sign-out",
    ]);
    // No prefix, method or namespace is open as a whole.
    expect(gate).toContain('const operatorPrefix = "/internal/community/";');
    expect(gate).not.toMatch(/startsWith\("\/v1\/?"\)|startsWith\("\/api/u);
    expect(gate).not.toMatch(/method === "GET"\s*\)\s*return "open"/u);
    // The product router is gated. Only the signed Development part receiver
    // can dispatch ahead of it, and Production never composes that receiver.
    const application = await readFile(
      path.join(repositoryRoot, "services/backend-runtime/src/application.ts"),
      "utf8",
    );
    expect(application).toMatch(
      /const handleProduct = createProductAccessGate\(\s*\{[\s\S]*?\},\s*createRouter\(/u,
    );
    expect(application).toMatch(
      /const direct =\s*options\.nodeEnv === "development" &&\s*community\?\.publishingService\?\.directUploads !== undefined\s*\? options\.developmentPublishingDirectUploads\s*:\s*undefined;/u,
    );
    expect(application.replace(/^\s*\/\/[^\n]*$/gmu, "")).toMatch(
      /return \(request, response\) => \{\s*if \(direct\?\.handles\(request\)\) \{\s*void direct\.receive\(request, response\)\.catch\(\(\) => response\.destroy\(\)\);\s*return;\s*\}\s*handleProduct\(request, response\);\s*\};\s*\};\s*$/u,
    );
  });

  it("keeps the image optimizer closed, so no cookie-blind cache can hold a protected image", async () => {
    const config = await readFile(
      path.join(repositoryRoot, "apps/web/next.config.ts"),
      "utf8",
    );
    expect(config).toContain(
      "images: { localPatterns: [], remotePatterns: [] }",
    );
  });
});
