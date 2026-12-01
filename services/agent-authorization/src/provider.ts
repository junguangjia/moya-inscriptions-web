import { createRequire } from "node:module";

import {
  createAgentConnectionStore,
  createConsentStore,
  createProviderAdapter,
  createWrapperStore,
} from "@moya/community-postgres";

import { prepareAdminAuthorizationKeys } from "./admin-runtime-config.js";
import { articleResourceMatches } from "./article-provider.js";
import { plainPageHeaders, plainPageHtml } from "./plain-page.js";

import type { PreparedAdminKeys } from "./admin-runtime-config.js";
import type { AuthorizationConfig, AuthorizationProfile } from "./config.js";
import type { ConsentPreset } from "@moya/community-postgres";
import type { Pool } from "pg";

/**
 * Agent Connections V1 (Issue #141 r15 §5) — the provider, configured from
 * what r11 chose and r12 proved rather than from a fresh reading of the docs.
 *
 * Three settings here are load-bearing and each was learned the hard way, so
 * they are stated with their consequence rather than left as options:
 *
 *  - `devInteractions: { enabled: false }`. Without it the provider IGNORES
 *    `interactions.url` entirely and only warns, so consent silently goes to
 *    the quick-start screens instead of the Owner's Admin.
 *  - `prompt=consent` on the authorize request (the client's job, asserted in
 *    the tests). Without it `offline_access` does not survive consent and NO
 *    refresh token is issued — which would make the whole revocation story
 *    untestable.
 *  - The audience is on `token.aud`, NOT `token.resourceServer.audience`.
 *
 * Design B lives in `wrapAccessToken`: the provider cannot be made to emit a
 * prefixed token, so the token endpoint's successful responses are
 * post-processed and the access token replaced with an ArtVenn-minted opaque
 * value whose mapping is bound to the consent grant.
 */

export interface ProviderBundle {
  readonly provider: OidcProvider;
  readonly connections: ReturnType<typeof createAgentConnectionStore>;
  readonly wrappers: ReturnType<typeof createWrapperStore>;
  readonly consents: ReturnType<typeof createConsentStore>;
  readonly config: AuthorizationConfig;
  /** The artifact store's adapter class, for whatever sweeps it per model. */
  readonly Adapter: ReturnType<typeof createProviderAdapter>;
}

/**
 * The provider's surface this service uses. Deliberately NOT `any`: a public
 * security interface typed as unrestricted `any` is how a contract change
 * becomes a runtime surprise instead of a compile error.
 */
export interface OidcProvider {
  callback: () => (
    request: import("node:http").IncomingMessage,
    response: import("node:http").ServerResponse,
  ) => void;
  use: (
    middleware: (
      ctx: ProviderContext,
      next: () => Promise<void>,
    ) => Promise<void>,
  ) => void;
  on: (
    event: string,
    listener: (context: unknown, value: unknown) => void,
  ) => void;
  proxy: boolean;
  proxyIpHeader: string;
  maxIpsCount: number;
  interactionDetails: (
    request: unknown,
    response: unknown,
  ) => Promise<ProviderInteraction>;
  interactionFinished: (
    request: unknown,
    response: unknown,
    result: unknown,
    options: { mergeWithLastSubmission: boolean },
  ) => Promise<void>;
  Grant: new (options: { accountId: string; clientId: string }) => {
    addOIDCScope: (scope: string) => void;
    addResourceScope: (resource: string, scope: string) => void;
    save: () => Promise<string>;
  };
  AccessToken: {
    find: (jti: string) => Promise<ProviderAccessToken | undefined>;
    revokeByGrantId?: (grantId: string) => Promise<void>;
  };
  RefreshToken: { revokeByGrantId?: (grantId: string) => Promise<void> };
}

export interface ProviderAccessToken {
  readonly jti?: string;
  readonly accountId?: string;
  readonly clientId?: string;
  readonly aud?: string;
  readonly scope?: string;
  readonly exp?: number;
  readonly grantId?: string;
}

export interface ProviderInteraction {
  readonly uid: string;
  readonly params: Record<string, string>;
}

export interface ProviderContext {
  readonly oidc?: {
    route?: string;
    params?: { token?: unknown };
    client?: { clientId: string };
  };
  status?: number;
  body?:
    | {
        access_token?: string;
        expires_in?: number;
        error?: "invalid_grant";
        scopes_supported?: readonly string[];
        client_id_metadata_document_supported?: boolean;
      }
    | undefined;
}

/**
 * The path both hosts share, and the reason they must.
 *
 * oidc-provider scopes its `_interaction` cookie to the PATHNAME of whatever
 * `interactions.url` returns (lib/actions/authorization/interactions.js:137,
 * `path: new URL(destination, ctx.oidc.issuer).pathname`) — on the ISSUER's
 * host, using the destination's path. So the route that resumes the
 * interaction has to live under that same pathname, or the browser never
 * sends the cookie and the resume cannot find its own interaction.
 *
 * This cost a real failure to learn: the Node-level regression passed because
 * it replayed every cookie in its jar regardless of path, and only a real
 * browser refused. The resume route is therefore a descendant of this prefix
 * on the authorization host, mirroring the Admin path the human sees.
 */
export const CONSENT_PATH_PREFIX = "/agent-connections/consent";

/**
 * What a consent grants. Never read from the request. The `read-only` profile of
 * #141 is retired (amendment 2026-11-29), so `operator` is the one entry.
 */
export const PROFILE_GRANTS: Readonly<
  Record<
    AuthorizationProfile,
    { readonly preset: ConsentPreset; readonly capability: string }
  >
> = {
  operator: { preset: "operator", capability: "artvenn:admin" },
};

const OPERATOR_SCOPES = [PROFILE_GRANTS.operator.capability, "offline_access"];

/**
 * How long a person has to decide: an abandoned tab is not a standing permission,
 * and the person may have to find their password on the way through.
 */
const OPERATOR_INTERACTION_TTL_MS = 30 * 60 * 1000;

/**
 * Amendment 2026-11-05, decision 4, and the record's section 22. Every request
 * re-reads the connection, so revoking does not wait for an access token to run
 * out; an hour keeps a tool from refreshing on nearly every use. The refresh
 * lifetime restarts with each rotation, which makes it the idle limit, and the
 * grant's does not, which makes it the hard one.
 */
const OPERATOR_TTL = {
  AccessToken: 60 * 60,
  AuthorizationCode: 60,
  RefreshToken: 30 * 24 * 60 * 60,
  Grant: 180 * 24 * 60 * 60,
  Interaction: OPERATOR_INTERACTION_TTL_MS / 1000,
  Session: 60 * 60,
};

const OPERATOR_REFRESH_REUSE_GRACE_MS = 30_000;

interface ProviderModule {
  default: new (issuer: string, configuration: unknown) => OidcProvider;
  errors: { InvalidTarget: new (description: string) => Error };
}

/** Loaded through the workspace's own dependency, never a deep import. */
const loadProvider = async (): Promise<ProviderModule> => {
  const require_ = createRequire(import.meta.url);
  const entry = require_.resolve("oidc-provider");
  return (await import(entry)) as ProviderModule;
};

// oidc-provider normalizes an explicit empty parameter to undefined. Inspect its
// already-parsed input at the native resource hooks before applying a default.
// The same check as the Article issuer's, for the same reason.
const requestedResourceMatches = (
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

interface PlainPageContext {
  set: (headers: object) => void;
  body: unknown;
}

/** What makes this issuer fit to face the internet. */
const operatorConfiguration = (
  config: AuthorizationConfig,
  keys: PreparedAdminKeys,
  errors: ProviderModule["errors"],
) => ({
  ...(keys.jwks === undefined ? {} : { jwks: keys.jwks }),
  cookies: {
    keys: [keys.cookieKey],
    ...(config.environment === "production"
      ? { long: { secure: true }, short: { secure: true } }
      : {}),
  },
  clientAuthMethods: ["none"],
  responseTypes: ["code"],
  rotateRefreshToken: true,
  scopes: OPERATOR_SCOPES,
  features: {
    resourceIndicators: {
      enabled: true,
      defaultResource: (ctx: unknown, _client: unknown, resources: unknown) => {
        if (
          !requestedResourceMatches(ctx, config.resource) ||
          !articleResourceMatches(resources, config.resource)
        )
          throw new errors.InvalidTarget("resource is unavailable");
        return config.resource;
      },
      getResourceServerInfo: (ctx: unknown, resource: string) => {
        if (
          !requestedResourceMatches(ctx, config.resource) ||
          resource !== config.resource
        )
          throw new errors.InvalidTarget("resource is unavailable");
        return {
          scope: PROFILE_GRANTS.operator.capability,
          audience: config.resource,
          accessTokenTTL: OPERATOR_TTL.AccessToken,
          accessTokenFormat: "opaque",
        };
      },
      // A token request may leave `resource` out. It still means the one the
      // grant was made for, never a token with no audience.
      useGrantedResource: () => true,
    },
    revocation: { enabled: true },
    userinfo: { enabled: false },
    devInteractions: { enabled: false },
    // On by default in the library, and each needs a model the adapter does not
    // store. Left on, discovery offers them and every use answers 500.
    pushedAuthorizationRequests: { enabled: false },
    dPoP: { enabled: false },
    // The routes stay, because two administrators on one browser pass through
    // them. The library's own pages import the web font its error page does.
    rpInitiatedLogout: {
      enabled: true,
      logoutSource: async (ctx: PlainPageContext, form: string) => {
        ctx.set(plainPageHeaders);
        ctx.body = plainPageHtml(
          "退出这个浏览器的登录",
          "已经连接的工具不受影响。不想退出的话，关闭这个页面就好。",
          undefined,
          `${form}<p><button type="submit" form="op.logoutForm" name="logout" value="yes">退出</button></p>`,
        );
      },
      postLogoutSuccessSource: async (ctx: PlainPageContext) => {
        ctx.set(plainPageHeaders);
        ctx.body = plainPageHtml(
          "已经退出",
          "这个浏览器已经退出。已经连接的工具不受影响，可以关闭这个页面。",
        );
      },
    },
  },
  ttl: OPERATOR_TTL,
  // Consent is the only thing that builds a grant, and a connection with no way
  // to renew would ask a person to sign in again every hour.
  issueRefreshToken: async (
    _ctx: unknown,
    client: { grantTypeAllowed: (type: string) => boolean },
  ) => client.grantTypeAllowed("refresh_token"),
  expiresWithSession: async () => false,
  // The library's own error page imports a web font from a third party. This
  // one says the same in a sentence, with the code in small text. Only the code:
  // the description can repeat parts of the request.
  renderError: async (ctx: PlainPageContext, out: { error?: unknown }) => {
    ctx.set(plainPageHeaders);
    ctx.body = plainPageHtml(
      "这次连接没有完成",
      "没有任何工具因此获得权限。请回到你的工具，重新点一次连接。",
      typeof out.error === "string" && /^[a-z_]+$/u.test(out.error)
        ? out.error
        : "server_error",
    );
  },
});

export const createAuthorizationProvider = async (options: {
  readonly config: AuthorizationConfig;
  readonly pool: Pool;
  readonly environment: NodeJS.ProcessEnv;
  readonly preparedKeys?: PreparedAdminKeys;
  readonly recordFailure?: (code: string) => void;
}): Promise<ProviderBundle> => {
  const { config, pool, environment } = options;
  const { default: Provider, errors } = await loadProvider();

  // Keys are read before anything listens. A missing key fails startup rather
  // than silently generating a new one — which would make every previously
  // sealed row unreadable and look exactly like everyone being logged out.
  const prepared =
    options.preparedKeys ?? prepareAdminAuthorizationKeys(config, environment);
  const { providerKeys, wrapperKeys } = prepared;
  if (config.environment === "production" && prepared.jwks === undefined)
    throw new Error("ADMIN_AUTHORIZATION_KEYS_REFUSED");

  const connections = createAgentConnectionStore({ pool });
  const wrappers = createWrapperStore({ pool, keys: wrapperKeys });
  const consents = createConsentStore({ pool });
  const Adapter = createProviderAdapter({
    pool,
    keys: providerKeys,
    refreshReuseGraceMs: OPERATOR_REFRESH_REUSE_GRACE_MS,
  });

  const provider = new Provider(config.issuer, {
    adapter: Adapter,
    clients: [...config.clients.values()].map((client) => ({
      client_id: client.clientId,
      token_endpoint_auth_method: "none",
      grant_types: ["authorization_code", "refresh_token"],
      response_types: ["code"],
      redirect_uris: [...client.redirectUris],
      // Native on every entry, the hosted ones too. `native_client_prompt` is
      // what forces a consent screen on every connect (prompts/consent.js): a
      // `web` client with a live provider session and grant gets no screen, and
      // after a disconnect would skip consent into `invalid_grant`, leaving a
      // person unable to reconnect until the session ran out. Only `http:`
      // loopback ignores the port, so a hosted `https:` callback matches exactly.
      application_type: "native",
    })),
    pkce: { required: () => true, methods: ["S256"] },
    ...operatorConfiguration(config, prepared, errors),
    findAccount: async (_ctx: unknown, id: string) => ({
      accountId: id,
      claims: async () => ({ sub: id }),
    }),
    interactions: {
      /**
       * Where the browser goes, and where this interaction becomes a row the
       * Admin can decide from.
       *
       * The target is the LANDING page, which lives outside `/admin`: on this
       * navigation the browser withholds the Owner's `SameSite=Strict`
       * session, so anything inside the admin shell would bounce a signed-in
       * Owner to a login they do not need. The landing authenticates nobody
       * and offers one same-origin step, which is the navigation the cookie
       * does survive.
       *
       * The row written here carries ONLY what this provider will enforce.
       * There is deliberately no field for who is consenting: this service
       * never authenticates a human, and it holds no privilege on the decision
       * columns, so it could not record one even if it tried.
       */
      url: async (
        _ctx: unknown,
        interaction: ProviderInteraction & {
          save: (ttlSeconds: number) => Promise<unknown>;
        },
      ) => {
        // What is granted is the profile's, whatever the client asked for.
        // The strict resource hooks have already answered a wrong target;
        // this is the last place an unlisted client could still be stopped.
        const resource: unknown = interaction.params.resource;
        if (
          !articleResourceMatches(resource, config.resource) ||
          !config.clients.has(interaction.params.client_id ?? "")
        )
          throw new Error("authorization request is unavailable");
        // And what the provider resumes with has to say so. A client asking
        // for nothing, or for nothing we grant, would otherwise reach the end
        // of the flow with "no scope was granted": told `access_denied` after
        // the person clicked allow. `openid` stays only if it was asked for.
        const asked = (interaction.params.scope ?? "").split(" ");
        interaction.params.scope = [
          ...OPERATOR_SCOPES,
          ...(asked.includes("openid") ? ["openid"] : []),
        ].join(" ");
        await interaction.save(OPERATOR_TTL.Interaction);
        await consents.open({
          interactionUid: interaction.uid,
          oauthClientId: interaction.params.client_id ?? "",
          resource: config.resource,
          capabilityScopes: [PROFILE_GRANTS.operator.capability],
          protocolScopes: ["offline_access"],
          preset: PROFILE_GRANTS.operator.preset,
          expiresAt: new Date(
            Date.now() + OPERATOR_INTERACTION_TTL_MS,
          ).toISOString(),
        });
        return `${config.consentBaseUrl}${CONSENT_PATH_PREFIX}/${encodeURIComponent(interaction.uid)}`;
      },
    },
  });

  // The library's discovery document lists what the provider can do, which
  // includes `openid` and leaves this out. Saying what we mean takes a post-
  // route step. The flag is true of a client id that is a URL on our closed
  // list; `features.clientIdMetadataDocument` stays off, so no document is
  // ever fetched and an unlisted URL is simply an unknown client.
  provider.use(async (ctx, next) => {
    await next();
    if (ctx.oidc?.route !== "discovery" || ctx.body === undefined) return;
    ctx.body.scopes_supported = OPERATOR_SCOPES;
    ctx.body.client_id_metadata_document_supported = true;
  });
  // A replay past the grace window revokes the grant inside the provider, and
  // live access tokens have to stop with it. `invalidateByGrant` is a one-way
  // stamp, so a failure here leaves the token until its hour runs out and the
  // connection until someone disconnects it, which is why it is recorded.
  provider.on("grant.revoked", (_context, grantId) => {
    void wrappers
      .invalidateByGrant(String(grantId), new Date())
      .catch(() => options.recordFailure?.("WRAPPER_INVALIDATION_FAILED"));
  });
  // Category-only, as Article: never a provider context, message or URL.
  provider.on("server_error", () =>
    options.recordFailure?.("OAUTH_SERVER_ERROR"),
  );

  return { provider, connections, wrappers, consents, config, Adapter };
};
