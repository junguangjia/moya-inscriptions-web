import { z } from "zod";

import { catalogKindSchema } from "../../schemas.js";

/**
 * catalog-relations-storage-v1 (#438, step B of #429): the server vocabulary
 * that the Catalog photo intake manifest (`scripts/intake/manifest.py`,
 * version 1) maps onto one to one. A change here is a change there, and the
 * contract test keeps both lists equal.
 */

/**
 * The editorial kinds. `object` (物件，未入目录) holds a thing that has no
 * Catalog entry yet: an environment view, a painting, a stone animal. It is
 * private: such a record can never be published, so no public view, API or
 * page can show it. The public `catalogKindSchema` is unchanged.
 */
export const PRIVATE_OBJECT_KIND = "object" as const;
export const editorialCatalogKindSchema = z.enum([
  ...catalogKindSchema.options,
  PRIVATE_OBJECT_KIND,
]);
export type EditorialCatalogKind = z.infer<typeof editorialCatalogKindSchema>;

/** 拍摄范围 of one image of a record. Optional; absent means 未指定. */
export const CATALOG_PHOTO_SCOPES = [
  "environment",
  "whole",
  "detail",
  "label",
  "other",
] as const;
export const catalogPhotoScopeSchema = z.enum(CATALOG_PHOTO_SCOPES);
export type CatalogPhotoScope = z.infer<typeof catalogPhotoScopeSchema>;
export const CATALOG_PHOTO_SCOPE_LABELS: Readonly<
  Record<CatalogPhotoScope, string>
> = {
  environment: "环境",
  whole: "整体",
  detail: "局部",
  label: "展签或说明牌",
  other: "其他",
};

const tag = (maximum: number) =>
  z
    .string()
    .min(1)
    .max(maximum)
    .refine((value) => value === value.trim() && !/[\n\r]/u.test(value), {
      message: "One trimmed line",
    });

/**
 * Limits are UTF-16 units (zod, Payload) and at least twice the manifest's
 * code-point limits, so every manifest that passes `validate` fits even when
 * every character is outside the BMP. An empty list clears the field.
 */
/** 物件部位: free tags such as 碑阳, 碑阴, 碑额, 志盖, 卷首, 题跋, 印章. */
export const CATALOG_PHOTO_PART_MAX_LENGTH = 80;
export const CATALOG_PHOTO_PARTS_MAX = 20;
export const catalogPhotoPartsSchema = z
  .array(tag(CATALOG_PHOTO_PART_MAX_LENGTH))
  .max(CATALOG_PHOTO_PARTS_MAX)
  .refine((parts) => new Set(parts).size === parts.length, {
    message: "Each part once",
  });

/** 依据: private short texts per record, e.g. 「年代读自展签」. Never public. */
export const CATALOG_EVIDENCE_MAX = 200;
export const CATALOG_EVIDENCE_TEXT_MAX_LENGTH = 8_000;
export const catalogEvidenceSchema = z
  .array(
    z.strictObject({
      text: z
        .string()
        .min(1)
        .max(CATALOG_EVIDENCE_TEXT_MAX_LENGTH)
        .refine((value) => value === value.trim(), {
          message: "Leading or trailing whitespace is not allowed",
        }),
    }),
  )
  .max(CATALOG_EVIDENCE_MAX);

/**
 * Typed relations between two Catalog records. A directed type reads
 * "source <label> target" (a rubbing-of row: the source is the rubbing, the
 * target the original stone). A symmetric type is stored once, with the
 * endpoints in canonical order, and reads the same from either side.
 */
export const CATALOG_RELATION_TYPES = {
  "same-text-different-carrier": {
    label: "同文异载体",
    reverse: "同文异载体",
    symmetric: true,
  },
  "rubbing-of": { label: "是…的拓本", reverse: "有拓本", symmetric: false },
  "copy-of": {
    label: "是…的摹刻或翻刻",
    reverse: "有摹刻或翻刻",
    symmetric: false,
  },
  "part-of-same-work": {
    label: "同一件的不同部分",
    reverse: "同一件的不同部分",
    symmetric: true,
  },
  "same-site": { label: "同处", reverse: "同处", symmetric: true },
  related: { label: "相关", reverse: "相关", symmetric: true },
  // catalog-intake-upload-v1 (#454): the source is a part of the target, such as
  // one inscription on a cliff face. A record has at most one whole, and a chain
  // of wholes never loops back (amendment 2026-12-02, section 2 item 1).
  "part-of": { label: "是…的一部分", reverse: "有部分", symmetric: false },
} as const satisfies Record<
  string,
  { label: string; reverse: string; symmetric: boolean }
>;
export type CatalogRelationType = keyof typeof CATALOG_RELATION_TYPES;
export const CATALOG_RELATION_TYPE_NAMES = Object.keys(
  CATALOG_RELATION_TYPES,
) as [CatalogRelationType, ...CatalogRelationType[]];
export const catalogRelationTypeSchema = z.enum(CATALOG_RELATION_TYPE_NAMES);
export const SYMMETRIC_CATALOG_RELATION_TYPES =
  CATALOG_RELATION_TYPE_NAMES.filter(
    (type) => CATALOG_RELATION_TYPES[type].symmetric,
  );
export const CATALOG_RELATION_NOTE_MAX_LENGTH = 4_000;
/** The directed type whose target is the whole its source belongs to. */
export const CATALOG_PART_OF_RELATION = "part-of" satisfies CatalogRelationType;
/**
 * The most `part-of` links one chain holds, from its deepest part to its top
 * whole. A write that would make a longer chain is refused.
 */
export const CATALOG_PART_OF_DEPTH_MAX = 64;

/**
 * The stored orientation of a relation. A symmetric pair is kept with the
 * smaller endpoint first, so the same pair can never be stored twice; a
 * directed pair keeps the caller's order.
 */
export const canonicalRelationEndpoints = <T extends number | string>(
  type: CatalogRelationType,
  source: T,
  target: T,
): { source: T; target: T } =>
  CATALOG_RELATION_TYPES[type].symmetric && compareEndpoints(target, source) < 0
    ? { source: target, target: source }
    : { source, target };

const compareEndpoints = (a: number | string, b: number | string): number =>
  typeof a === "number" && typeof b === "number"
    ? a - b
    : String(a) < String(b)
      ? -1
      : String(a) > String(b)
        ? 1
        : 0;

/** How a relation reads from one of its records. */
export const relationLabelFrom = (
  type: CatalogRelationType,
  side: "source" | "target",
): string =>
  side === "source"
    ? CATALOG_RELATION_TYPES[type].label
    : CATALOG_RELATION_TYPES[type].reverse;
