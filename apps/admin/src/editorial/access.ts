import type { Access, PayloadRequest, Where } from "payload";
import { parseCookies } from "payload/shared";

import { EditorialError } from "./errors";

export const isOwner = (req: PayloadRequest): boolean =>
  req.user?.collection === "users" && req.user.role === "owner";

export const isAutomation = (req: PayloadRequest): boolean =>
  req.user?.collection === "users" && req.user.role === "automation";

// Set by the server after credential lookup, never by the caller. Payload does
// not type it on req.user.
const strategyOf = (req: PayloadRequest): unknown =>
  (req.user as { _strategy?: unknown } | null | undefined)?._strategy;

/**
 * The role grants authority only through an MCP door, a key or a consented
 * connection, and only the door sets those strategies. A JWT or REST key on the row
 * grants nothing, and neither strategy grants anything on a row with another role.
 */
export const isAiOperator = (req: PayloadRequest): boolean => {
  if (req.user?.collection !== "users" || req.user.role !== "ai_operator")
    return false;
  const strategy = strategyOf(req);
  return strategy === "mcp-api-key" || strategy === "mcp-connection";
};

/** Owner authority on every gate explicitly converted (amendment 2026-11-03). */
export const actsAsOwner = (req: PayloadRequest): boolean =>
  isOwner(req) || isAiOperator(req);

/**
 * Reserved surfaces: an Owner browser session only. `local-jwt` alone is any
 * valid Owner JWT, which Payload also accepts from `Authorization: JWT` and
 * `Authorization: Bearer`, so no key and no header token passes here.
 */
export const isHumanOwner = (req: PayloadRequest): boolean =>
  isOwner(req) &&
  strategyOf(req) === "local-jwt" &&
  !req.headers.has("authorization") &&
  Boolean(
    parseCookies(req.headers).get(`${req.payload.config.cookiePrefix}-token`),
  );

/**
 * A colleague who looks at the Admin and changes nothing (Issue #441). Like
 * isHumanOwner, only a browser session counts: a reviewer JWT sent in a header or a
 * REST key on the row passes nothing. Use it only in read gates and view branches;
 * it is never part of actsAsOwner, requireActor, canEditCatalog or any write gate.
 */
export const isHumanReviewer = (req: PayloadRequest): boolean =>
  req.user?.collection === "users" &&
  req.user.role === "reviewer" &&
  strategyOf(req) === "local-jwt" &&
  !req.headers.has("authorization") &&
  Boolean(
    parseCookies(req.headers).get(`${req.payload.config.cookiePrefix}-token`),
  );

/**
 * Any credential on a reviewer row, browser or not. For refusals only: a guard that
 * keeps a reviewer from writing uses this, so no credential slips past it.
 */
export const isReviewerAccount = (req: PayloadRequest): boolean =>
  req.user?.collection === "users" && req.user.role === "reviewer";

/** Who may see an Admin view or read what it shows: the Owner, or a reviewer. */
export const canViewAdmin = (req: PayloadRequest): boolean =>
  isOwner(req) || isHumanReviewer(req);

export const catalogScope = (req: PayloadRequest): string[] => {
  const value: unknown =
    req.user?.collection === "users" ? req.user.scopeCatalogIds : undefined;
  return Array.isArray(value) && value.every((id) => typeof id === "string")
    ? value
    : [];
};

export const canEditCatalog = (
  req: PayloadRequest,
  catalogId: string,
): boolean =>
  actsAsOwner(req) ||
  (isAutomation(req) && catalogScope(req).includes(catalogId));

export const requireActor = (req: PayloadRequest) => {
  if (
    req.user?.collection !== "users" ||
    !(actsAsOwner(req) || isAutomation(req))
  ) {
    throw new EditorialError("AUTHORIZATION_REQUIRED", 403);
  }
  return req.user;
};

/**
 * The first gate of a read that a reviewer may also make: the draft preview and the
 * batch review lists. Writes keep requireActor.
 */
export const requireReader = (req: PayloadRequest) => {
  if (isHumanReviewer(req)) return req.user!;
  return requireActor(req);
};

export const catalogScopeAccess = (req: PayloadRequest): boolean | Where => {
  if (actsAsOwner(req)) return true;
  if (!isAutomation(req) || catalogScope(req).length === 0) return false;
  return { catalogId: { in: catalogScope(req) } };
};

const scoped: Access = ({ req }) => catalogScopeAccess(req);

/**
 * Reads only. Write gates keep catalogScopeAccess alone, so a reviewer read never
 * becomes update permission (Payload renders Save and Autosave from update).
 */
export const catalogReadAccess = (req: PayloadRequest): boolean | Where =>
  isHumanReviewer(req) || catalogScopeAccess(req);

const readable: Access = ({ req }) => catalogReadAccess(req);

export const catalogAccess = {
  create: ({ req }: { req: PayloadRequest }) =>
    actsAsOwner(req) || isAutomation(req),
  delete: () => false,
  read: readable,
  readVersions: readable,
  update: scoped,
};
