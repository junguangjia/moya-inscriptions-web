import {
  CATALOG_RELATION_NOTE_MAX_LENGTH,
  CATALOG_RELATION_TYPES,
  CATALOG_RELATION_TYPE_NAMES,
  canonicalRelationEndpoints,
  catalogRelationTypeSchema,
} from "@moya/contracts/internal/editorial";
import type { CollectionBeforeValidateHook, CollectionConfig } from "payload";

import { actsAsOwner, isHumanReviewer } from "./access";
import { EditorialError } from "./errors";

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

export const canonicalizeRelation: CollectionBeforeValidateHook = ({
  data,
  originalDoc,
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
  return { ...data, type: type.data, ...ordered };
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
      "两条资料之间的关系。对称关系（同文异载体、同一件的不同部分、同处、相关）只存一次，从哪一边看都一样。不公开。",
  },
  access: {
    read: ownerOrReviewer,
    create: ownerOnly,
    update: ownerOnly,
    delete: ownerOnly,
  },
  hooks: { beforeValidate: [canonicalizeRelation] },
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
