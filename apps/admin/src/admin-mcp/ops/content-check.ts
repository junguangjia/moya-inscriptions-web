import type { AdminPreviewIssue } from "@moya/contracts/internal/admin-mcp";
import {
  beforeChangeTraverseFields,
  beforeValidateTraverseFields,
  type JsonObject,
  type PayloadRequest,
  type ValidationFieldError,
} from "payload";

import { isMissingRecord } from "../../editorial/transaction";
import type { AdminOpContext } from "./define";
import { beforeOf, type SaveSlug } from "./saves";

/**
 * What a collection's own fields would refuse of a draft save, asked before a preview
 * seals it (admin-mcp-full-control-v1). It is Payload's own pass over the fields, with
 * the defaults and the merge a save gets, over a copy: nothing is written, no
 * collection hook runs, and these collections' fields have no hooks of their own. So it
 * says what the field rules say and no more; the save keeps every check it has.
 */

const PATH_PART = /^[\w-]{1,64}$/u;

const isEmpty = (value: unknown): boolean =>
  value === undefined ||
  value === null ||
  (typeof value === "string" && value.trim() === "") ||
  (Array.isArray(value) && value.length === 0);

const valueAt = (data: unknown, path: readonly string[]): unknown =>
  path.reduce<unknown>(
    (value, part) =>
      value === null || typeof value !== "object"
        ? undefined
        : (value as Record<string, unknown>)[part],
    data,
  );

/** The name of each refused field, and whether it is missing. Never a sentence or a value. */
export const fieldIssuesOf = async (
  req: PayloadRequest,
  slug: SaveSlug,
  content: Readonly<Record<string, unknown>>,
  before?: Readonly<Record<string, unknown>>,
): Promise<readonly AdminPreviewIssue[]> => {
  const collection = req.payload.collections[slug].config;
  const data = structuredClone({ ...content, _status: "draft" }) as JsonObject;
  const doc = structuredClone(before ?? {}) as JsonObject;
  const errors: ValidationFieldError[] = [];
  const shared = {
    ...(before === undefined ? {} : { id: before.id as number }),
    collection,
    // A context of its own, so nothing here reaches the request's.
    context: {},
    data,
    doc,
    fields: collection.fields,
    global: null,
    operation: before === undefined ? ("create" as const) : ("update" as const),
    overrideAccess: false,
    parentIndexPath: "",
    parentIsLocalized: false,
    parentPath: "",
    parentSchemaPath: "",
    req,
    siblingData: data,
    siblingDoc: doc,
  };
  await beforeValidateTraverseFields(shared);
  await beforeChangeTraverseFields({
    ...shared,
    docWithLocales: doc,
    errors,
    fieldLabelPath: "",
    mergeLocaleActions: [],
    siblingDocWithLocales: doc,
  });
  return errors.map(({ path }) => {
    const parts = path.split(".");
    return {
      path: parts.filter((part) => PATH_PART.test(part)),
      code: isEmpty(valueAt(data, parts)) ? "required" : "content_invalid",
    };
  });
};

/** A save's content against the record it would leave. No such record: the save says so. */
export const contentIssuesOf =
  (slug: SaveSlug) =>
  async (
    raw: unknown,
    context: AdminOpContext,
  ): Promise<readonly AdminPreviewIssue[]> => {
    const { id, content } = raw as {
      readonly id?: number | string;
      readonly content: Readonly<Record<string, unknown>>;
    };
    if (id === undefined) return fieldIssuesOf(context.req, slug, content);
    try {
      const before = await beforeOf(context, slug, id);
      return before === undefined
        ? []
        : await fieldIssuesOf(context.req, slug, content, before);
    } catch (error) {
      if (isMissingRecord(error)) return [];
      throw error;
    }
  };
