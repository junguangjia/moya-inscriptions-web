import { admitGrant } from "./admission";
import type { AdmittedConnection } from "./admission";

import { ConnectionAuthError, verifiedGrantSchema } from "./contracts";

import type { ConnectionRecord, VerifiedGrant } from "./contracts";

/**
 * Agent Connections V1 (Issue #141 r10) — authenticating one MCP request.
 *
 * The login door calls `verifyConnection` on EVERY protected request, not only on
 * initialize, so a token revoked a second ago is refused on the next tool call
 * rather than at the next handshake.
 *
 * Four rules hold here and are each covered by a regression:
 *
 *  1. A credential that claims to be ours succeeds on its own terms or is
 *     refused. It never falls back to the API-key resolver, to an Owner session
 *     cookie, or to anonymous access.
 *  2. Every binding on the token is checked against the connection: the
 *     consenting human (`subject`), the exact registered OAuth client, the
 *     issuer, the resource, the environment and the scope set. A valid
 *     signature is not an authorization.
 *  3. The token's scope claim must equal its preset's canonical set; a token can
 *     neither widen its connection nor silently narrow it. `operator` is the one
 *     preset, and the door then serves the native tools at the person's ceiling.
 *  4. The connection's `generation` must match the token's. That is what
 *     makes disconnect effective against an unexpired token and a live
 *     session, without depending on a clock.
 *
 * Until the 2026-11-29 Admin MCP consolidation amendment this module also built
 * the plugin path's `overrideAuth` for the retired `read-only` and `management`
 * presets. That path is gone; the plugin refuses every connection token.
 */

/** Verifies the presented token's signature/format and returns its claims. */
export type AccessTokenVerifier = (
  presented: string,
) => Promise<VerifiedGrant | null>;

/**
 * Reads the current connection record together with its frozen consent
 * snapshot. Returns null when the connection does not exist.
 *
 * The record it returns is TRUSTED in the sense that it comes from ArtVenn's
 * own store rather than from a caller-supplied token — but "trusted" now
 * means "already parsed", not "unparsed". r14's PostgreSQL store parses every
 * row totally at the store boundary and refuses one that does not fit, which
 * is what the earlier version of this comment asked the persistence
 * implementer to do.
 */
export type ConnectionReader = (
  connectionId: string,
) => Promise<ConnectionRecord | null>;

export interface ConnectionAuthDependencies {
  readonly verifyAccessToken: AccessTokenVerifier;
  readonly readConnection: ConnectionReader;
  /** The issuer this deployment trusts. A token from any other is refused. */
  readonly issuer: string;
  /** The RFC 8707 resource this endpoint is. Audience binding, not decoration. */
  readonly resource: string;
  /** Which ArtVenn environment this endpoint serves. */
  readonly environment: string;
  /** Server-side refusal diagnostics. Receives a bare code, never a token. */
  readonly recordRefusal?: (code: string) => void;
  /**
   * Records that a request ACTUALLY authenticated, after admission and never
   * before it. The `AI 连接` page shows this as an observation, so stamping a
   * request that was then refused would make the page say something untrue.
   *
   * Fire-and-forget by contract: a failure to record must not refuse a valid
   * request. Until r15 nothing supplied this and nothing wrote the column, so
   * the page's "last observed" row was permanently empty — an independent
   * review found the grant for it was dead too.
   */
  readonly recordVerified?: (connectionId: string) => void;
}

/**
 * The rule applied to a presented token: it resolves, its claims parse, and the
 * connection admits it. Throws on any refusal, a `ConnectionAuthError` with a bare
 * code or whatever the store threw. What a refusal looks like on the wire, and
 * recording that a request authenticated, are the caller's own.
 */
export const verifyConnection = async (
  dependencies: ConnectionAuthDependencies,
  presented: string,
): Promise<AdmittedConnection> => {
  const verified = await dependencies.verifyAccessToken(presented);
  if (verified === null)
    throw new ConnectionAuthError("CONNECTION_TOKEN_INVALID");
  // The verifier's return is untrusted data: its fields come from a token a caller
  // supplied, and the TypeScript type is erased at runtime. Parse it rather than
  // assume it, so a malformed claim is a refusal here instead of a surprise inside
  // a comparison.
  const parsed = verifiedGrantSchema.safeParse(verified);
  if (!parsed.success)
    throw new ConnectionAuthError("CONNECTION_GRANT_MALFORMED");
  const grant = parsed.data;
  return admitGrant(
    grant,
    await dependencies.readConnection(grant.connectionId),
    {
      issuer: dependencies.issuer,
      resource: dependencies.resource,
      environment: dependencies.environment,
    },
  );
};
