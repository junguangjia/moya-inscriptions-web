import { createRequire } from "node:module";
import {
  createProviderAdapter,
  createWrapperStore,
  parseRegisteredClients,
  createArticleConsentStore,
  assertArticleScopes,
} from "@moya/community-postgres";
import { installAccessTokenWrapper, providerGrantLifecycle } from "./wrap.js";
import {
  articleDatabaseRoleTarget,
  prepareArticleAuthorizationKeys,
} from "./article-runtime-config.js";
import type {
  OidcProvider,
  ProviderInteraction as ScalarProviderInteraction,
} from "./provider.js";
import type { Pool } from "pg";
import type { ArticleAuthoringGrant } from "@moya/contracts";
import type { IncomingMessage, ServerResponse } from "node:http";

type ProviderInteraction = Omit<ScalarProviderInteraction, "params"> & {
  readonly params: {
    readonly scope?: string;
    readonly client_id?: string;
    readonly resource?: string | readonly string[];
  };
};

/**
 * Same maintained oidc-provider and encrypted store implementation, with a
 * separate issuer/resource, protocol store, keys and public-user consent UI.
 * No admin presets are extended and no public user becomes a Payload user.
 */
export interface ArticleAuthorizationConfig {
  readonly issuer: string;
  readonly resource: string;
  readonly consentBaseUrl: string;
  readonly environment: ArticleAuthoringGrant["environment"];
  readonly host: "127.0.0.1";
  readonly port: number;
  readonly databaseUrl: string;
  readonly clients: ReturnType<typeof parseRegisteredClients>;
}

const origin = (
  raw: string | undefined,
  key: string,
  production: boolean,
): URL => {
  if (raw === undefined) throw new Error(`${key}: required`);
  let value: URL;
  try {
    value = new URL(raw);
  } catch {
    throw new Error(`${key}: invalid URL`);
  }
  if (raw.trim() !== raw || /\s/u.test(raw))
    throw new Error(`${key}: invalid URL`);
  if (
    !["http:", "https:"].includes(value.protocol) ||
    value.username ||
    value.password ||
    value.hash ||
    value.search
  )
    throw new Error(`${key}: invalid URL`);
  if (production && value.protocol !== "https:")
    throw new Error(`${key}: Production HTTPS required`);
  if (
    !production &&
    !["127.0.0.1", "localhost", "[::1]"].includes(value.hostname) &&
    !value.hostname.endsWith(".localhost")
  )
    throw new Error(`${key}: loopback required`);
  return value;
};
export const articleAuthorizationConfigFrom = (
  environment: NodeJS.ProcessEnv,
  options: { readonly databaseRole?: "issuer" | "resource" } = {},
): ArticleAuthorizationConfig | null => {
  if (
    !["development", "production"].includes(environment.NODE_ENV ?? "") ||
    environment.ARTICLE_AUTHORING_ENABLED !== "true"
  )
    return null;
  const production = environment.NODE_ENV === "production";
  const issuer = origin(
    environment.ARTICLE_AUTHORING_ISSUER,
    "ARTICLE_AUTHORING_ISSUER",
    production,
  );
  const resource = origin(
    environment.ARTICLE_AUTHORING_RESOURCE,
    "ARTICLE_AUTHORING_RESOURCE",
    production,
  );
  const consent = origin(
    environment.ARTICLE_AUTHORING_CONSENT_ORIGIN,
    "ARTICLE_AUTHORING_CONSENT_ORIGIN",
    production,
  );
  if (
    issuer.pathname !== "/" ||
    consent.pathname !== "/" ||
    issuer.hostname === consent.hostname ||
    (production && resource.pathname !== "/mcp/article-authoring")
  )
    throw new Error(
      "Article issuer must have a separate cookie host from human consent",
    );
  const port = Number(environment.ARTICLE_AUTHORIZATION_PORT);
  if (
    !Number.isInteger(port) ||
    port < 1 ||
    port > 65535 ||
    (!production &&
      Number(issuer.port || (issuer.protocol === "https:" ? 443 : 80)) !==
        port) ||
    (production && port === Number(issuer.port || 443))
  )
    throw new Error(
      "ARTICLE_AUTHORIZATION_PORT: explicit issuer/listener port must agree",
    );
  if (!production && issuer.protocol !== "http:")
    throw new Error("Local Article issuer listener requires http");
  // The resource process only needs the issuer's role and database identity.
  // Keep the old Development-only input for direct composition callers.
  const resourceMetadata =
    options.databaseRole === "resource" &&
    (production ||
      environment.ARTICLE_AUTHORIZATION_DATABASE_TARGET !== undefined);
  const databaseKey = resourceMetadata
    ? "ARTICLE_AUTHORIZATION_DATABASE_TARGET"
    : "ARTICLE_AUTHORIZATION_DATABASE_URL";
  const databaseUrl = environment[databaseKey];
  if (databaseUrl === undefined || databaseUrl === "")
    throw new Error(
      `${databaseKey}: required protected issuer-role configuration`,
    );
  if (production || resourceMetadata)
    articleDatabaseRoleTarget(databaseUrl, {
      production,
      metadata: resourceMetadata,
    });
  if (
    environment.AGENT_AUTHORIZATION_ENABLED === "true" &&
    environment.AGENT_AUTHORIZATION_ISSUER !== undefined &&
    new URL(environment.AGENT_AUTHORIZATION_ISSUER).hostname === issuer.hostname
  )
    throw new Error(
      "Article issuer must have a separate cookie host from Admin issuer",
    );
  return {
    issuer: issuer.origin,
    resource: resource.href,
    consentBaseUrl: consent.origin,
    host: "127.0.0.1",
    port,
    databaseUrl,
    environment: production ? "production" : "development",
    clients: parseRegisteredClients(
      environment.ARTICLE_AUTHORING_CLIENTS ?? "",
    ),
  };
};

/** Omission uses the configured default; duplicate exact targets are one resource. */
export const articleResourceMatches = (
  value: unknown,
  configured: string,
): boolean =>
  value === undefined ||
  value === configured ||
  (Array.isArray(value) &&
    value.length > 0 &&
    Array.from(value).every((entry) => entry === configured));

// oidc-provider normalizes an explicit empty parameter to undefined. Inspect
// its already-parsed input at the native resource hooks before applying a default.
const requestedArticleResourceMatches = (
  context: unknown,
  configured: string,
): boolean => {
  if (context === null || typeof context !== "object") return false;
  const ctx = context as {
    method?: string;
    query?: { resource?: unknown };
    oidc?: { body?: { resource?: unknown } };
  };
  const source = ctx.method === "POST" ? ctx.oidc?.body : ctx.query;
  return articleResourceMatches(source?.resource, configured);
};

export const ARTICLE_CONSENT_PREFIX = "/article-authoring/consent";
export const ARTICLE_RESUME_PATH =
  /^\/article-authoring\/consent\/([A-Za-z0-9_-]{1,256})\/resume$/u;
/** Empty, or the one secret the decision minted. Any other query is not resume. */
export const ARTICLE_RESUME_QUERY = /^(?:\?secret=([A-Za-z0-9_-]{43}))?$/u;

const CONSENT_VOIDED_PAGE = `<!doctype html>
<html lang="zh-CN">
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>这次授权已作废</title>
<h1>这次授权已作废</h1>
<p>授权只能在发起它的浏览器里完成，而这里不是那个浏览器。为了保护你的账户，这次授权已经作废，没有任何工具因此获得权限。</p>
<p>如果是你本人在连接工具，请回到该工具重新发起，并在同一个浏览器里完成。如果你没有发起过，可能是别人发来的链接，关闭此页即可。</p>
</html>
`;

const sendConsentVoided = (response: ServerResponse): void => {
  response.writeHead(403, {
    "content-type": "text/html; charset=utf-8",
    "cache-control": "no-store",
    "referrer-policy": "no-referrer",
    "content-security-policy": "default-src 'none'",
    "x-content-type-options": "nosniff",
  });
  response.end(CONSENT_VOIDED_PAGE);
};

export const createArticleAuthorizationProvider = async (options: {
  readonly config: ArticleAuthorizationConfig;
  readonly pool: Pool;
  readonly environment: NodeJS.ProcessEnv;
  readonly recordFailure?: (code: string) => void;
  readonly preparedKeys?: ReturnType<typeof prepareArticleAuthorizationKeys>;
}) => {
  const { config, pool, environment } = options;
  const keys =
    options.preparedKeys ??
    prepareArticleAuthorizationKeys(config, environment);
  if (config.environment === "production" && keys.jwks === undefined)
    throw new Error("ARTICLE_AUTHORIZATION_KEYS_REFUSED");
  const require_ = createRequire(import.meta.url);
  const loaded = (await import(require_.resolve("oidc-provider"))) as {
    errors: {
      InvalidTarget: new (description: string) => Error;
      SessionNotFound: new (description: string) => Error;
    };
    default: new (
      issuer: string,
      configuration: unknown,
    ) => OidcProvider & {
      proxy: boolean;
      proxyIpHeader: string;
      maxIpsCount: number;
      on(
        event: string,
        listener: (context: unknown, error: unknown) => void,
      ): void;
    };
  };
  const { providerKeys, wrapperKeys, cookieKey, jwks } = keys;
  const consents = createArticleConsentStore(pool, config);
  const wrappers = createWrapperStore({
    pool,
    keys: wrapperKeys,
    namespace: "article-authoring",
  });
  const provider = new loaded.default(config.issuer, {
    adapter: createProviderAdapter({
      pool,
      keys: providerKeys,
      namespace: "article-authoring",
    }),
    clients: [...config.clients.values()].map((client) => ({
      client_id: client.clientId,
      token_endpoint_auth_method: "none",
      grant_types: ["authorization_code", "refresh_token"],
      response_types: ["code"],
      redirect_uris: [...client.redirectUris],
      application_type: "native",
    })),
    pkce: { required: () => true, methods: ["S256"] },
    ...(jwks === undefined ? {} : { jwks }),
    cookies: {
      keys: [cookieKey],
      ...(config.environment === "production"
        ? { long: { secure: true }, short: { secure: true } }
        : {}),
    },
    rotateRefreshToken: true,
    scopes: [
      "artvenn:article:draft",
      "artvenn:article:publish",
      "offline_access",
    ],
    features: {
      resourceIndicators: {
        enabled: true,
        defaultResource: (
          ctx: unknown,
          _client: unknown,
          resources: unknown,
        ) => {
          if (
            !requestedArticleResourceMatches(ctx, config.resource) ||
            !articleResourceMatches(resources, config.resource)
          )
            throw new loaded.errors.InvalidTarget(
              "Article audience is unavailable",
            );
          return config.resource;
        },
        getResourceServerInfo: (ctx: unknown, resource: string) => {
          if (
            !requestedArticleResourceMatches(ctx, config.resource) ||
            resource !== config.resource
          )
            throw new loaded.errors.InvalidTarget(
              "Article audience is unavailable",
            );
          return {
            scope: "artvenn:article:draft artvenn:article:publish",
            audience: config.resource,
            accessTokenTTL: 300,
            accessTokenFormat: "opaque",
          };
        },
      },
      revocation: { enabled: true },
      devInteractions: { enabled: false },
    },
    ttl: { AccessToken: 300, AuthorizationCode: 60, Grant: 2592000 },
    issueRefreshToken: async (
      _ctx: unknown,
      client: { grantTypeAllowed(type: string): boolean },
      source: { scopes: Set<string> },
    ) =>
      client.grantTypeAllowed("refresh_token") &&
      source.scopes.has("artvenn:article:draft"),
    expiresWithSession: async (
      _ctx: unknown,
      source: { scopes: Set<string> },
    ) => !source.scopes.has("artvenn:article:draft"),
    findAccount: async (_ctx: unknown, id: string) => ({
      accountId: id,
      claims: async () => ({ sub: id }),
    }),
    interactions: {
      url: async (_ctx: unknown, interaction: ProviderInteraction) => {
        const raw = (interaction.params.scope ?? "").split(" ").filter(Boolean);
        if (
          raw.some(
            (scope) =>
              scope !== "offline_access" &&
              !scope.startsWith("artvenn:article:"),
          )
        )
          throw new Error("Article scope is unavailable");
        const scopes = assertArticleScopes(
          raw.filter((scope) => scope !== "offline_access"),
        );
        const resource: unknown = interaction.params.resource;
        if (
          !articleResourceMatches(resource, config.resource) ||
          !config.clients.has(interaction.params.client_id ?? "")
        )
          throw new Error("Article authorization request is unavailable");
        try {
          await consents.open({
            interactionUid: interaction.uid,
            clientId: interaction.params.client_id!,
            scopes,
            expiresAt: new Date(Date.now() + 10 * 60_000),
          });
        } catch (error) {
          recordCategory("ARTICLE_CONSENT_OPEN", error);
          throw error;
        }
        return `${config.consentBaseUrl}${ARTICLE_CONSENT_PREFIX}/${encodeURIComponent(interaction.uid)}`;
      },
    },
  });
  // Category-only diagnostics: never serialize provider context, messages,
  // authorization URLs, cookies, queries, credentials or protocol artifacts.
  function recordCategory(operation: string, error: unknown): void {
    const code =
      error !== null && typeof error === "object" && "code" in error
        ? error.code
        : undefined;
    const sqlState =
      typeof code === "string" && /^[0-9A-Z]{5}$/u.test(code)
        ? code
        : "unclassified";
    options.recordFailure?.(`${operation}_${sqlState}`);
  }
  provider.on("server_error", (_context, error) =>
    recordCategory("ARTICLE_OAUTH_SERVER", error),
  );
  provider.on("authorization.error", (_context, error) =>
    recordCategory("ARTICLE_OAUTH_AUTHORIZATION", error),
  );
  installAccessTokenWrapper(
    { provider, wrappers },
    {
      ...(options.recordFailure === undefined
        ? {}
        : { recordFailure: options.recordFailure }),
      assertGrantCurrent: async (grantId) => {
        const current = await pool.query(
          `SELECT c.id FROM community.article_authoring_connections c
        JOIN community.article_authoring_grants g ON g.grant_id=c.current_grant_id
        JOIN community.public_users u ON u.id=c.owner_id
        WHERE g.grant_id=$1 AND c.status='authorized' AND c.revoked_at IS NULL
          AND c.generation=g.generation AND u.status='active' AND g.issuer=$2 AND g.resource=$3
          AND c.environment=$4`,
          [grantId, config.issuer, config.resource, config.environment],
        );
        if (current.rowCount === 0) return false;
        if (current.rowCount !== 1)
          throw new Error("ARTICLE_GRANT_LOOKUP_INVALID");
      },
    },
  );
  const lifecycle = providerGrantLifecycle(provider);

  /**
   * An approval is finished only by the browser that began the request AND
   * clicked: the provider's cookie proves the first, the secret the second. A
   * stranger can begin a real request and send the author its consent link, so
   * the cookie alone must never inherit what the author approved.
   */
  const resume = async (
    request: IncomingMessage,
    response: ServerResponse,
    uid: string,
    secret: string | null,
  ): Promise<void> => {
    const deny = () =>
      provider.interactionFinished(
        request,
        response,
        {
          error: "access_denied",
          error_description: "consent was not granted",
        },
        { mergeWithLastSubmission: false },
      );
    let interaction: ProviderInteraction | null = null;
    try {
      interaction = await provider.interactionDetails(request, response);
    } catch (error) {
      // No interaction the provider can read for this browser: no cookie, a bad
      // one or an expired one. Only those void below. A lookup failure says
      // nothing about this browser and must not cost the author a good consent.
      if (!(error instanceof loaded.errors.SessionNotFound)) throw error;
    }
    if (
      interaction?.uid !== uid &&
      secret !== null &&
      (await consents.voidResume(uid, secret))
    ) {
      sendConsentVoided(response);
      return;
    }
    if (interaction === null) {
      response.writeHead(400);
      response.end();
      return;
    }
    if (secret === null) {
      await deny();
      return;
    }
    const consent = await consents.readForResume(uid, secret);
    if (
      interaction.uid !== uid ||
      !articleResourceMatches(interaction.params.resource, config.resource) ||
      consent === null ||
      consent.decision !== "approved" ||
      consent.ownerId === null ||
      consent.generation === null ||
      consent.connectionId === null ||
      consent.resumedAt !== null ||
      Date.parse(consent.expiresAt) <= Date.now() ||
      consent.clientId !== interaction.params.client_id ||
      consent.resource !== config.resource
    ) {
      await deny();
      return;
    }
    const requestScopes = assertArticleScopes(
      (interaction.params.scope ?? "")
        .split(" ")
        .filter((scope) => scope && scope !== "offline_access"),
    );
    if (requestScopes.join(" ") !== [...consent.scopes].sort().join(" ")) {
      await deny();
      return;
    }
    const grant = new provider.Grant({
      accountId: consent.ownerId,
      clientId: consent.clientId,
    });
    for (const scope of consent.scopes) {
      grant.addOIDCScope(scope);
      grant.addResourceScope(config.resource, scope);
    }
    if ((interaction.params.scope ?? "").split(" ").includes("offline_access"))
      grant.addOIDCScope("offline_access");
    const grantId = await grant.save();
    try {
      await consents.finalizeGrant(uid, secret, grantId, new Date());
    } catch {
      await lifecycle.revokeIssued(grantId).catch(() => undefined);
      await lifecycle.destroyGrant(grantId).catch(() => undefined);
      await deny();
      return;
    }
    await provider.interactionFinished(
      request,
      response,
      { login: { accountId: consent.ownerId }, consent: { grantId } },
      { mergeWithLastSubmission: false },
    );
  };
  return { provider, wrappers, consents, config, resume };
};
