import {
  ADMIN_OP_GATES,
  adminMediaIngestIntentSchema,
  adminMediaIngestVerifyInputSchema,
} from "@moya/contracts/internal/admin-mcp";
import { ARTICLE_PICTURE_FIELDS } from "@moya/contracts/internal/editorial";
import type { PayloadRequest } from "payload";

import { actsAsOwner } from "../../editorial/access";
import { EditorialError } from "../../editorial/errors";
import type { CatalogIngest } from "../../media/catalog-ingest";
import { failedEnvelope, okEnvelope } from "../envelope";
import { envelopeCodeOf } from "../refusal";
import { requireAdmission, type AdminOpContext } from "./define";

/**
 * The Catalog ingest path on Admin MCP (catalog-intake-upload-v1, #454; amendment
 * 2026-12-02 section 2 item 4). Each op calls the one CatalogIngest the configuration
 * composed for its REST routes, so the two share its budgets, mutexes and outstanding
 * ingests, and every check of the REST path holds as it is. The bytes never pass
 * through here: start hands out one signed staging PUT, the caller's machine sends the
 * bytes straight to storage, and complete reads them there.
 *
 * The signed address and its headers appear in media.ingest_start's answer and nowhere
 * else. The audit rows name only fixed fields, a run freezes the intent (which holds
 * no address) and keeps only ids of an outcome, and no op logs or echoes an address in
 * a refusal: an ingest error is a fixed code.
 *
 * Only the Owner and the operator AI reach these ops; a reviewer or an automation
 * account is refused before anything is read, though REST lets automation ingest
 * within its scope.
 */

/** Every user-authored string an ingest answer can hold. */
const MEDIA_STRINGS = [
  "alt",
  "rights",
  "mediaId",
  "catalogId",
  "filename",
  ...ARTICLE_PICTURE_FIELDS.map((field) => `picture/${field}`),
];
export const INGEST_ECHO_UNTRUSTED = MEDIA_STRINGS.map(
  (name) => `/data/results/*/media/${name}`,
);
export const INGEST_VERIFY_UNTRUSTED = MEDIA_STRINGS.map(
  (name) => `/data/media/${name}`,
);

/**
 * The CatalogIngest the configuration composed, carried by its own start route under
 * the key catalog-ingest.ts names (CATALOG_INGEST_CARRIER), so it exists exactly when
 * CMS_CATALOG_INGEST=on composed the routes. Read here by that key, so Admin MCP never
 * loads the storage clients for a configuration that composed none.
 */
const composedIngest = (req: PayloadRequest): CatalogIngest | undefined => {
  const route = req.payload.config.endpoints.find(
    (item) =>
      item.path === "/editorial/media-ingest/start" && item.method === "post",
  );
  const custom = route?.custom as Record<string, unknown> | undefined;
  return custom?.catalogIngest as CatalogIngest | undefined;
};

/**
 * The gate answers NOT_AVAILABLE before an op runs (opUnavailable); a configuration
 * that composed no routes while the switch reads on, which only a changed environment
 * after load can make, is refused the same way.
 */
const ingestOf = (req: PayloadRequest): CatalogIngest => {
  const ingest = composedIngest(req);
  if (ingest === undefined) throw new EditorialError("NOT_AVAILABLE", 503);
  return ingest;
};

/** A write refuses every role but the Owner's and the operator AI's, as relations do. */
const requireOwner = (req: PayloadRequest) => {
  if (!actsAsOwner(req))
    throw new EditorialError("AUTHORIZATION_REQUIRED", 403);
};

/**
 * Reversible and binding nothing: the registered media when the media id already holds
 * this content, or one signed staging PUT bound to one key, the exact length and
 * checksum, no overwrite and a short expiry. A repeat signs the same key again.
 */
export const startIngest = async (raw: unknown, { req }: AdminOpContext) => {
  requireOwner(req);
  const intent = adminMediaIngestIntentSchema.parse(raw);
  const result = await ingestOf(req).start(req, intent);
  // Registered already: the image is there, so nothing is left to upload.
  return okEnvelope(
    result.state === "registered" ? { ...result, replayed: true } : result,
  );
};

/**
 * Irreversible: one new media id is one target, bound for good, so only a run admits
 * it, after a preview. Everything is recomputed from the stored bytes, as on REST; a
 * media id registered already with this content answers as already applied.
 */
export const completeIngest = async (raw: unknown, context: AdminOpContext) => {
  requireAdmission(context);
  const { req } = context;
  requireOwner(req);
  const intent = adminMediaIngestIntentSchema.parse(raw);
  const result = await ingestOf(req).complete(req, intent);
  return okEnvelope({
    ...result,
    id: result.media.id,
    ...(result.reused ? { replayed: true } : {}),
  });
};

/** Reversible: the caller's own staging key is gone, whether or not it held bytes. */
export const abandonIngest = async (raw: unknown, { req }: AdminOpContext) => {
  requireOwner(req);
  const intent = adminMediaIngestIntentSchema.parse(raw);
  return okEnvelope(await ingestOf(req).abandon(req, intent));
};

/** Ingest refusals a client acts on by name; the rest are the operation's own. */
const READ_MISSES: ReadonlySet<string> = new Set([
  "MEDIA_NOT_FOUND",
  "INGEST_FORBIDDEN",
]);

/**
 * A read: the registered object hashed again where it is stored. A refusal is an
 * answer, never a thrown error, and names only its fixed code; a reviewer or an
 * automation account reads NOT_FOUND, as every refused admin_read does.
 */
export const verifyIngest = async (raw: unknown, { req }: AdminOpContext) => {
  if (!actsAsOwner(req)) return failedEnvelope("NOT_FOUND");
  const { mediaId } = adminMediaIngestVerifyInputSchema.parse(raw);
  try {
    return okEnvelope(
      await ingestOf(req).verify(req, mediaId),
      INGEST_VERIFY_UNTRUSTED,
    );
  } catch (error) {
    if (!(error instanceof EditorialError)) throw error;
    if (READ_MISSES.has(error.code)) return failedEnvelope("NOT_FOUND");
    const code = envelopeCodeOf(error.code);
    return failedEnvelope(
      code,
      code === "NOT_AVAILABLE"
        ? { data: { unavailable: ADMIN_OP_GATES.catalog_ingest } }
        : code === "OPERATION_REFUSED"
          ? { data: { code: error.code } }
          : {},
    );
  }
};
