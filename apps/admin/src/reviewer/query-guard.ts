import {
  QueryError,
  type CollectionBeforeOperationHook,
  type Field,
  type SanitizedConfig,
} from "payload";

import { isReviewerAccount } from "../editorial/access";

const OPERATORS = new Set([
  "equals",
  "not_equals",
  "in",
  "not_in",
  "all",
  "exists",
  "greater_than",
  "greater_than_equal",
  "less_than",
  "less_than_equal",
  "like",
  "not_like",
  "contains",
  "near",
  "within",
  "intersects",
]);

/** What a query may still say about a related account: which one it is. */
const IDENTITY = new Set(["id", "value", "relationTo"]);

const toUsers = (field: Field): boolean =>
  (field.type === "relationship" || field.type === "upload") &&
  (Array.isArray(field.relationTo)
    ? field.relationTo.includes("users")
    : field.relationTo === "users");

/** Every field name, at any depth, that points at an Admin account. */
export const accountRelationNames = (config: SanitizedConfig): Set<string> => {
  const names = new Set<string>();
  const visit = (fields: readonly Field[]) => {
    for (const field of fields) {
      if ("name" in field && toUsers(field)) names.add(field.name);
      if ("fields" in field && Array.isArray(field.fields)) visit(field.fields);
      if (field.type === "tabs")
        for (const tab of field.tabs) visit(tab.fields);
      if (field.type === "blocks")
        for (const block of field.blocks)
          if (typeof block === "object") visit(block.fields);
    }
  };
  for (const collection of config.collections) visit(collection.fields);
  for (const global of config.globals) visit(global.fields);
  return names;
};

/** Every field path a `where` names, `and`/`or` and nested objects included. */
export const wherePaths = (where: unknown, prefix = ""): string[] => {
  if (!where || typeof where !== "object") return [];
  if (Array.isArray(where))
    return where.flatMap((item) => wherePaths(item, prefix));
  const paths: string[] = [];
  for (const [key, value] of Object.entries(where)) {
    // Payload reads the conjunctions in any case (`AND`, `Or`) and applies them.
    const conjunction = key.toLowerCase();
    if (conjunction === "and" || conjunction === "or") {
      paths.push(...wherePaths(value, prefix));
      continue;
    }
    const path = prefix ? `${prefix}.${key}` : key;
    if (value && typeof value === "object" && !Array.isArray(value)) {
      const keys = Object.keys(value);
      if (keys.some((name) => OPERATORS.has(name))) paths.push(path);
      const nested = Object.fromEntries(
        Object.entries(value).filter(([name]) => !OPERATORS.has(name)),
      );
      paths.push(...wherePaths(nested, path));
    } else paths.push(path);
  }
  return paths;
};

const sortPaths = (sort: unknown): string[] =>
  (Array.isArray(sort) ? sort : [sort])
    .filter((item): item is string => typeof item === "string")
    .flatMap((item) => item.split(","));

/**
 * True when a path reads past an account relation to anything but its identity.
 * The identity (`id`, or `value`/`relationTo` of a polymorphic relation) ends the
 * path: `user.value.lockUntil` reads past it too.
 */
export const readsAccountFields = (
  path: string,
  relations: ReadonlySet<string>,
): boolean => {
  const segments = path
    .trim()
    .replace(/^-/u, "")
    .replaceAll("__", ".")
    .split(".")
    .filter(Boolean);
  return segments.some((segment, index) => {
    if (!relations.has(segment)) return false;
    const rest = segments.slice(index + 1);
    return !(
      rest.length === 0 ||
      (rest.length === 1 && IDENTITY.has(rest[0]!))
    );
  });
};

/** The `where` and `sort` of every join a query asks for. */
const joinPaths = (joins: unknown): string[] =>
  joins && typeof joins === "object"
    ? Object.values(joins).flatMap((join) =>
        join && typeof join === "object"
          ? [
              ...wherePaths((join as { where?: unknown }).where),
              ...sortPaths((join as { sort?: unknown }).sort),
            ]
          : [],
      )
    : [];

/**
 * A reviewer's query may name an Admin account, never read one (Issue #441, I7).
 * A filter or sort through a relationship to `users` answers with row order and
 * counts, so `lastEditedBy.email`, `actor.apiKeyIndex` or `approvedBy.updatedAt`
 * would give away another account's fields, hidden ones included: Payload does
 * not validate a sort on a hidden field at all. This refuses any such path on
 * the reviewer's own queries before Payload runs them, on every collection,
 * because a path can also reach `users` through another collection
 * (`items.catalog.lastEditedBy.*`). Payload's internal lookups that skip access
 * are left alone, and nothing changes for any other role.
 */
export const guardReviewerQueries = (
  config: SanitizedConfig,
): SanitizedConfig => {
  const relations = accountRelationNames(config);
  const guard: CollectionBeforeOperationHook = ({ args, req }) => {
    // REST leaves overrideAccess unset, which Payload treats as enforcing access;
    // the Local API sets it to true for its internal lookups.
    const { overrideAccess } = args as { overrideAccess?: boolean };
    if (overrideAccess === true || !isReviewerAccount(req)) return args;
    const { where, sort, field, joins } = args as {
      where?: unknown;
      sort?: unknown;
      field?: unknown;
      joins?: unknown;
    };
    const refused = [
      ...wherePaths(where),
      ...sortPaths(sort),
      ...(typeof field === "string" ? [field] : []),
      ...joinPaths(joins),
    ].filter((path) => readsAccountFields(path, relations));
    // A QueryError (400), as for a field Payload itself refuses, so the Admin list
    // degrades instead of failing on a crafted URL; the code names the rule.
    if (refused.length > 0)
      throw new QueryError(
        refused.map((path) => ({ path: `${path} (REVIEWER_QUERY_REFUSED)` })),
      );
    return args;
  };
  for (const collection of config.collections)
    collection.hooks.beforeOperation = [
      guard,
      ...(collection.hooks.beforeOperation ?? []),
    ];
  return config;
};
