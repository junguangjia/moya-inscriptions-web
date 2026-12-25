import { z } from "zod";

import { adminMcpToolProfileSchema } from "./profiles.js";

/**
 * What the door names in a 401 beside the generic refusal. Only a holder of the
 * correct secret gets that far, so naming them is no oracle.
 */
export const ADMIN_MCP_DOOR_REFUSALS = [
  "KEY_EXPIRED",
  "KEY_OWNER_BOUND",
] as const;

/**
 * Kinds of byte work. Bytes and a password never travel in a tool result. Since the
 * 2026-12-02 Catalog intake upload amendment, `upload` has a channel: the
 * `media.ingest_*` ops hand out one signed staging address, and the caller's machine
 * sends the bytes straight to storage. The rest stays with the local organization and
 * the existing CLIs (amendment 2026-11-29, Issue #429). Each is a Behavior Matrix row,
 * and `download` is any other file to disk. Image views and every HTTP tool stay.
 */
export const ADMIN_MCP_BYTE_WORK = [
  "upload",
  "download",
  "canonical_export",
  "report_csv",
  "rendered_preview",
  "deep_zoom_master",
  "local_import",
  "legacy_plan",
  "account_provision",
] as const;

/** What the byte channel carries: uploads only, so download stays off. */
export const ADMIN_MCP_BYTE_DIRECTIONS = ["upload"] as const;

/** `admin_whoami` data. No email: AI gets account ids. The key secret never appears. */
export const adminWhoamiDataSchema = z.strictObject({
  path: z.enum(["native", "plugin"]),
  user: z.strictObject({
    id: z.union([z.string().min(1), z.number().int().positive()]),
    role: z.enum(["ai_operator", "automation"]),
  }),
  key: z.strictObject({
    /** A key's row id, or `conn-<hex>` for a connection someone signed in to make. */
    id: z.union([
      z.number().int().positive(),
      z.string().regex(/^conn-[0-9a-f]{32}$/u),
    ]),
    label: z.string().optional(),
    expiresAt: z.iso.datetime(),
    lastUsedAt: z.iso.datetime().optional(),
    /**
     * Present on ai_operator keys. An automation key has no profile: on the plugin
     * path it reaches admin_whoami alone (amendment 2026-11-29).
     */
    toolProfile: adminMcpToolProfileSchema.optional(),
    /** On a connection, the account that authorized it. An id, so never an email. */
    authorizedBy: z.number().int().positive().optional(),
  }),
  /** While the Owner has paused MCP, only admin_whoami stays in `tools`. */
  paused: z.boolean(),
  /** Tools this key can call on this request, in listing order. */
  tools: z.array(z.string().min(1)),
  playbook: z.array(z.string().min(1)),
  /**
   * On the native path, so byte work never fails silently. `directions` is what the
   * channel carries, upload only; `available` says whether this credential can use it
   * now (CMS_CATALOG_INGEST on, and its tools listed); `unavailable` is the work it
   * never does.
   */
  byteChannel: z
    .strictObject({
      available: z.boolean(),
      directions: z.array(z.enum(ADMIN_MCP_BYTE_DIRECTIONS)),
      unavailable: z.array(z.enum(ADMIN_MCP_BYTE_WORK)),
    })
    .optional(),
  /**
   * On the native path: the contract served, a hash of the op catalog (names, tools,
   * classes, inputs) and one of this credential's tools/list. A changed catalog means
   * admin_actions is worth reading again; a changed tools hash, tools/list.
   */
  contract: z
    .strictObject({
      version: z.string().min(1),
      catalog: z.string().regex(/^[0-9a-f]{16}$/u),
      tools: z.string().regex(/^[0-9a-f]{16}$/u),
    })
    .optional(),
});

export type AdminMcpDoorRefusal = (typeof ADMIN_MCP_DOOR_REFUSALS)[number];
export type AdminWhoamiData = z.infer<typeof adminWhoamiDataSchema>;
