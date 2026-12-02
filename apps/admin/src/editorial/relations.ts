import {
  CATALOG_PART_OF_DEPTH_MAX,
  CATALOG_PART_OF_RELATION,
  CATALOG_RELATION_NOTE_MAX_LENGTH,
  CATALOG_RELATION_TYPES,
  CATALOG_RELATION_TYPE_NAMES,
  canonicalRelationEndpoints,
  catalogRelationTypeSchema,
} from "@moya/contracts/internal/editorial";
import { sql } from "@payloadcms/db-postgres";
import type {
  CollectionBeforeOperationHook,
  CollectionBeforeValidateHook,
  CollectionConfig,
  PayloadRequest,
} from "payload";

import { actsAsOwner, isHumanReviewer } from "./access";
import { EditorialError } from "./errors";
import { editorialTransaction, lockEditorialKey } from "./transaction";

/**
 * catalog-relations-storage-v1 (#438): one typed relation between two Catalog
 * records — source, type, target — as structured rows, indexed on both
 * endpoints so either record can find it. Admin-only: no public view reads
 * this table and the public reader has no grant on it. The Owner writes; a
 * reviewer (Issue #441) reads, like every Catalog record, and writes nothing.
 * Automation accounts neither read nor write: a relation has no single
 * catalog scope to check.
 *
 * Symmetric types are stored once with the smaller record id as the source,
 * so a pair can never be stored twice. The migration adds the same rules as
 * database constraints (no self relation, unique triple, symmetric order).
 *
 * catalog-intake-upload-v1 (#454): `part-of` reads "source is a part of target".
 * A record has at most one whole (RELATION_WHOLE_EXISTS; a partial unique index
 * is the second net), a chain of wholes never loops back (RELATION_CYCLE), and a
 * chain holds at most CATALOG_PART_OF_DEPTH_MAX links (RELATION_CHAIN_TOO_DEEP).
 * Every `part-of` write checks these under one transaction-scoped advisory lock.
 * That serializes separate transactions: the second waits for the first to
 * commit, then reads its row. It does not serialize writes that run at once
 * inside one transaction, which the lock admits again: Payload's bulk update
 * runs its rows that way, so a bulk update that would change a relation's type
 * or endpoints is refused (refuseBulkRelink, and disableBulkEdit on the API),
 * and nothing else here writes relations in parallel on one transaction.
 */

const endpointId = (value: unknown): number | undefined => {
  const raw =
    value !== null && typeof value === "object" && "id" in value
      ? (value as { id: unknown }).id
      : value;
  const id =
    typeof raw === "string" && /^[1-9]\d*$/u.test(raw) ? Number(raw) : raw;
  return typeof id === "number" && Number.isSafeInteger(id) && id > 0
    ? id
    : undefined;
};

export const canonicalizeRelation: CollectionBeforeValidateHook = async ({
  data,
  originalDoc,
  req,
}) => {
  if (!data) return data;
  const merged = { ...(originalDoc ?? {}), ...data } as Record<string, unknown>;
  const type = catalogRelationTypeSchema.safeParse(merged.type);
  const source = endpointId(merged.source);
  const target = endpointId(merged.target);
  if (!type.success || source === undefined || target === undefined)
    throw new EditorialError("RELATION_INVALID", 400, [
      ...(type.success ? [] : ["type"]),
      ...(source === undefined ? ["source"] : []),
      ...(target === undefined ? ["target"] : []),
    ]);
  if (source === target)
    throw new EditorialError("RELATION_SELF", 400, ["target"]);
  const ordered = canonicalRelationEndpoints(type.data, source, target);
  // A row already stored as this same part-of passed these checks when it was
  // written: an edit of its note alone is never refused by them.
  const unchanged =
    originalDoc?.type === CATALOG_PART_OF_RELATION &&
    endpointId(originalDoc.source) === ordered.source &&
    endpointId(originalDoc.target) === ordered.target;
  if (type.data === CATALOG_PART_OF_RELATION && !unchanged)
    await assertPartOfFits(req, ordered, endpointId(originalDoc?.id) ?? 0);
  return { ...data, type: type.data, ...ordered };
};

const LINK_FIELDS = ["source", "type", "target"] as const;

/**
 * A bulk update runs each row's hooks at once on one transaction, where the
 * part-of lock serializes nothing, so it may not change what a relation links.
 * A bulk edit of notes alone stays allowed. Payload names a bulk update
 * `update` with a `where` and no `id`; an update by id carries its id.
 */
export const refuseBulkRelink: CollectionBeforeOperationHook = ({
  args,
  operation,
}) => {
  if (operation !== "update") return args;
  const { id, where, data } = args as {
    id?: unknown;
    where?: unknown;
    data?: Record<string, unknown>;
  };
  const touched = LINK_FIELDS.filter(
    (name) => data !== undefined && Object.hasOwn(data, name),
  );
  if (id === undefined && where !== undefined && touched.length > 0)
    throw new EditorialError("RELATION_BULK_EDIT_REFUSED", 400, touched);
  return args;
};

/** Every `part-of` write takes this one key, so the checks below see a still graph. */
const PART_OF_LOCK = "catalog-relations:part-of";

/**
 * The source has no other whole, the target's chain of wholes never reaches the
 * source, and the chain this link joins stays within CATALOG_PART_OF_DEPTH_MAX
 * links: the wholes above the target, plus the parts below the source at their
 * deepest, plus this link. `self` is the row being edited (0 on create): its own
 * link is neither another whole nor part of either walk. Both walks stop at the
 * bound, so a chain is refused rather than read without end.
 */
const assertPartOfFits = async (
  req: PayloadRequest,
  { source, target }: { source: number; target: number },
  self: number,
) => {
  await lockEditorialKey(req, PART_OF_LOCK);
  const db = await editorialTransaction(req);
  const { rows: wholes } = await db.execute(sql`
    SELECT 1 FROM catalog_relations
    WHERE source_id = ${source} AND type::text = ${CATALOG_PART_OF_RELATION}
      AND id <> ${self}
    LIMIT 1`);
  if (wholes.length > 0)
    throw new EditorialError("RELATION_WHOLE_EXISTS", 409, ["source"]);
  const { rows } = await db.execute(sql`
    WITH RECURSIVE chain (id, depth) AS (
      SELECT ${target}::integer, 0
      UNION ALL
      SELECT r.target_id, c.depth + 1
      FROM catalog_relations r JOIN chain c ON r.source_id = c.id
      WHERE r.type::text = ${CATALOG_PART_OF_RELATION} AND r.id <> ${self}
        AND c.id <> ${source} AND c.depth < ${CATALOG_PART_OF_DEPTH_MAX}
    )
    SELECT coalesce(bool_or(id = ${source}), false) AS cycle,
      max(depth)::integer AS depth
    FROM chain`);
  const { cycle, depth: above } = rows[0] as {
    cycle: boolean;
    depth: number;
  };
  if (cycle) throw new EditorialError("RELATION_CYCLE", 409, ["target"]);
  const { rows: parts } = await db.execute(sql`
    WITH RECURSIVE parts (id, depth) AS (
      SELECT ${source}::integer, 0
      UNION ALL
      SELECT r.source_id, p.depth + 1
      FROM catalog_relations r JOIN parts p ON r.target_id = p.id
      WHERE r.type::text = ${CATALOG_PART_OF_RELATION} AND r.id <> ${self}
        AND p.depth < ${CATALOG_PART_OF_DEPTH_MAX}
    )
    SELECT max(depth)::integer AS depth FROM parts`);
  const below = (parts[0] as { depth: number }).depth;
  if (above + below + 1 > CATALOG_PART_OF_DEPTH_MAX)
    throw new EditorialError("RELATION_CHAIN_TOO_DEEP", 409, ["target"]);
};

const ownerOnly = ({ req }: { req: Parameters<typeof actsAsOwner>[0] }) =>
  actsAsOwner(req);
const ownerOrReviewer = ({ req }: { req: Parameters<typeof actsAsOwner>[0] }) =>
  actsAsOwner(req) || isHumanReviewer(req);

export const CatalogRelations: CollectionConfig = {
  slug: "catalog-relations",
  labels: { singular: "物件关系", plural: "物件关系" },
  admin: {
    group: "内容",
    defaultColumns: ["source", "type", "target", "note"],
    description:
      "两条资料之间的关系。对称关系（同文异载体、同一件的不同部分、同处、相关）只存一次，从哪一边看都一样。「是…的一部分」：一条资料最多属于一个整体，整体之间不能绕回自己。不公开。",
  },
  access: {
    read: ownerOrReviewer,
    create: ownerOnly,
    update: ownerOnly,
    delete: ownerOnly,
  },
  // A bulk edit runs its rows in parallel on one transaction (refuseBulkRelink),
  // and a duplicate would only meet the unique triple as a database error.
  disableBulkEdit: true,
  disableDuplicate: true,
  hooks: {
    beforeOperation: [refuseBulkRelink],
    beforeValidate: [canonicalizeRelation],
  },
  fields: [
    {
      name: "source",
      label: "资料 A",
      type: "relationship",
      relationTo: "catalogs",
      required: true,
      index: true,
    },
    {
      name: "type",
      label: "关系",
      type: "select",
      required: true,
      index: true,
      options: CATALOG_RELATION_TYPE_NAMES.map((value) => ({
        label: CATALOG_RELATION_TYPES[value].symmetric
          ? CATALOG_RELATION_TYPES[value].label
          : `A ${CATALOG_RELATION_TYPES[value].label.replace("…", " B ")}`,
        value,
      })),
    },
    {
      name: "target",
      label: "资料 B",
      type: "relationship",
      relationTo: "catalogs",
      required: true,
      index: true,
    },
    {
      name: "note",
      label: "说明",
      type: "textarea",
      maxLength: CATALOG_RELATION_NOTE_MAX_LENGTH,
    },
  ],
};
