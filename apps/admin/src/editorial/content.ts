import { createHash } from "node:crypto";

import {
  editorialContentFromDocument,
  EDITORIAL_STATEFUL_FIELDS,
  editorialDraftSchema,
  editorialPublishSchema,
  catalogFilterMetadataSchema,
  PRIVATE_OBJECT_KIND,
} from "@moya/contracts/internal/editorial";

import type { Catalog } from "../payload-types";

import { EditorialError, validationError } from "./errors";

export const draftContent = (document: object) => {
  const result = editorialDraftSchema.safeParse(
    editorialContentFromDocument(document as Record<string, unknown>),
  );
  if (!result.success) throw validationError(result.error.issues);
  return result.data;
};

/** A private object record (#438) is never published or approved for it. */
export const assertPublishableKind = (document: object): void => {
  if ((document as { kind?: unknown }).kind === PRIVATE_OBJECT_KIND)
    throw new EditorialError("OBJECT_NOT_PUBLISHABLE", 422, ["kind"]);
};

export const publishedContent = (document: object) => {
  assertPublishableKind(document);
  const result = editorialPublishSchema.safeParse(
    editorialContentFromDocument(document as Record<string, unknown>),
  );
  if (!result.success) throw validationError(result.error.issues);
  return result.data;
};

/** Schema parsing orders object keys; embedded array order is kept exactly. */
export const contentFingerprint = (document: object): string =>
  createHash("sha256")
    .update(JSON.stringify(draftContent(document)))
    .digest("hex");

export const requestFingerprint = (value: unknown): string =>
  createHash("sha256").update(JSON.stringify(value)).digest("hex");

/** Materialize a complete validated snapshot, including SQL clearing intent.
 * Patch omissions are merged with the current draft before this adapter runs.
 * Optional scalars and non-VALUE payloads must be null: PostgreSQL updates skip
 * undefined columns, which would otherwise retain the old published text.
 */
export const payloadContentData = (document: object): Partial<Catalog> => {
  const content = draftContent(document);
  const snapshot: Record<string, unknown> = JSON.parse(JSON.stringify(content));
  // A full snapshot must clear previous native filter values when the canonical
  // content represents every dimension as UNSUPPLIED.
  snapshot.filterMetadata =
    content.filterMetadata ?? catalogFilterMetadataSchema.parse({});
  // The content omits empty evidence and parts (#438) to keep fingerprints;
  // the write must state them. Payload keeps a hasMany text value per path
  // (`media.<n>.parts`) and rewrites only the paths a write names, and keeps
  // an omitted top-level array, so an omission would leave stale tags on a
  // reordered photo and old evidence on the record.
  snapshot.evidence = content.evidence ?? [];
  snapshot.media = content.media.map((item) => ({
    ...item,
    scope: item.scope ?? null,
    parts: item.parts ?? [],
  }));
  for (const key of ["title", "summary", "periodLabel", "ownerNote"] as const) {
    snapshot[key] = content[key] ?? null;
  }
  for (const key of EDITORIAL_STATEFUL_FIELDS) {
    const value = content[key];
    if (value)
      snapshot[key] = {
        ...value,
        value: value.state === "VALUE" ? value.value : null,
      };
  }
  return snapshot as Partial<Catalog>;
};
