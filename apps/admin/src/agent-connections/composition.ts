import { UnauthorizedError } from "payload";

import { isConnectionToken } from "./contracts";

import type { MCPAccessSettings } from "@payloadcms/plugin-mcp";
import type { PayloadRequest } from "payload";

/**
 * Agent Connections V1 (Issue #141 r10) and the login door (amendment 2026-11-05)
 * — when the connection surface exists at all.
 *
 * There is one surface: the login door, where a consented token reaches the native
 * tools as `ai_operator`. It composes in Development on one explicit opt-in and in
 * Production on another, and neither opens the other. Composition is the gate, not
 * a runtime branch inside a handler, so the surface is absent rather than
 * present-and-refusing when it is not wanted.
 *
 * The plugin path never admits a connection token. Until the 2026-11-29 Admin MCP
 * consolidation amendment it did, in Development, for the `read-only` and
 * `management` presets and their `artvenn_*` tools; both were retired with them. A
 * connection token that reaches the plugin path is refused outright: it must not
 * fall through to the API-key resolver, because a caller discovering that ArtVenn
 * silently accepts its connection token as something else is exactly the surprise
 * this gate exists to prevent.
 */

export const CONNECTIONS_ENABLED_SETTING = "AGENT_CONNECTIONS_ENABLED";
export const OAUTH_SURFACE_SETTING = "ADMIN_MCP_OAUTH_ENABLED";

/**
 * The login door's Development half. Development AND an explicit opt-in. Both,
 * never either: a development default that switches itself on is how a
 * Development-only surface ends up somewhere else.
 */
export const connectionsEnabled = (
  environment: NodeJS.ProcessEnv = process.env,
): boolean =>
  environment.NODE_ENV === "development" &&
  environment[CONNECTIONS_ENABLED_SETTING] === "true";

/**
 * The login door. Each environment has its own setting and neither opens the
 * other's: `AGENT_CONNECTIONS_ENABLED` does nothing in Production, and
 * `ADMIN_MCP_OAUTH_ENABLED` does nothing in Development.
 */
export const oauthSurfaceEnabled = (
  environment: NodeJS.ProcessEnv = process.env,
): boolean =>
  connectionsEnabled(environment) ||
  (environment.NODE_ENV === "production" &&
    environment[OAUTH_SURFACE_SETTING] === "true");

/**
 * Why this deployment's name for itself cannot be used, or null. A connection row
 * carries that name, and it has to be admitted here and at the issuer. In Production
 * it is `production`: the issuer refuses any other name under NODE_ENV=production, so
 * the two cannot disagree and `admin.env` carries no copy of the issuer's setting.
 * Development can name anything, and there the issuer compares its own
 * `AGENT_AUTHORIZATION_ENVIRONMENT` with that same column when a token refreshes,
 * so the two settings have to agree. Unset, or unequal, is a refusal by name: a
 * token from another environment never gets in on a default, and a refresh never
 * starts failing with no reason anyone can read.
 */
export const environmentRefusal = (
  environment: NodeJS.ProcessEnv,
): string | null => {
  const served = environment.CMS_ENVIRONMENT ?? "development";
  if (environment.NODE_ENV === "production")
    return served === "production"
      ? null
      : "ENVIRONMENT_DISAGREES_WITH_NODE_ENV";
  return environment.AGENT_AUTHORIZATION_ENVIRONMENT !== served
    ? "ENVIRONMENT_DISAGREES_WITH_ISSUER"
    : null;
};

export type OverrideAuth = (
  req: PayloadRequest,
  getDefaultMcpAccessSettings: (
    overrideApiKey?: null | string,
  ) => Promise<MCPAccessSettings>,
) => Promise<MCPAccessSettings>;

const BEARER = /^bearer[ \t]+/iu;

export const bearerOf = (req: PayloadRequest): string | null => {
  const header = req.headers.get("Authorization");
  if (header === null || !BEARER.test(header)) return null;
  const presented = header.replace(BEARER, "").trim();
  return presented === "" ? null : presented;
};

/**
 * The `overrideAuth` the plugin receives: the API-key resolver, plus one closed
 * door. A connection token is the login door's, and one that reaches the plugin
 * path is refused rather than tried as a key.
 */
export const connectionOverrideAuth =
  (): OverrideAuth => async (req, getDefaultMcpAccessSettings) => {
    const presented = bearerOf(req);
    if (presented !== null && isConnectionToken(presented))
      throw new UnauthorizedError();
    return getDefaultMcpAccessSettings();
  };
