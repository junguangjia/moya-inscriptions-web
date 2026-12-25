import {
  ADMIN_ACTIONS_MAX_OPS,
  ADMIN_MCP_TEXT_CAP_BYTES,
  ADMIN_OP_NAMES,
  ADMIN_OP_TOOLS,
  adminActionDetailsSchema,
  adminActionsIndexSchema,
  adminActionsInputSchema,
  adminReadRowsDataSchema,
  adminToolDetailSchema,
  adminUnknownOpDataSchema,
} from "@moya/contracts/internal/admin-mcp";
import type {
  AdminActionDetail,
  AdminActionsIndex,
  AdminActionsInput,
  AdminMcpEnvelope,
  AdminMcpNativeTool,
  AdminMcpNext,
  AdminMcpSensitiveCategory,
  AdminOpName,
  AdminToolDetail,
} from "@moya/contracts/internal/admin-mcp";
import { z } from "zod";

import { failedEnvelope, inputInvalidEnvelope, okEnvelope } from "../envelope";
import { built } from "../not-built";
import {
  adminOpMeta,
  currentOpName,
  lookupOp,
  nearestOps,
  opUnavailable,
} from "../registry";
import type { AdminOpDeprecation, AdminOpEntry } from "../registry";
import { textHash } from "../text-window";
import { ADMIN_TOOL_EXAMPLES } from "./examples";
import { retiredOpEnvelope, withDeprecation } from "./read";

export const ACTIONS_TOOL_NAME = "admin_actions";

export const ACTIONS_DESCRIPTION = `Op catalog. No arguments: an index by tool, rows as name(required,fields). {ops:[up to ${ADMIN_ACTIONS_MAX_OPS}]}: each op's JSON Schema, class, recovery, completion and example. {tool}: that tool's worked examples. Inputs refuse unknown fields.`;

/** What tools/list shows: the tool names grow with the design, so `tool` is a string. */
export const actionsListedInput = adminActionsInputSchema.extend({
  tool: z.string().optional(),
});

export type ActionSwitches = Readonly<
  Partial<Record<AdminMcpSensitiveCategory, boolean>>
>;

const entryOf = (name: AdminOpName): AdminOpEntry => adminOpMeta[name];

/**
 * Noise a client does not act on, removed so a detail fits one text result: Zod's
 * safe-integer bounds, the format's own pattern, the draft name, and `strict`, which
 * the tool description states once for all.
 */
const compact = (value: unknown): unknown => {
  if (Array.isArray(value)) return value.map(compact);
  if (value === null || typeof value !== "object") return value;
  const source = value as Record<string, unknown>;
  const kept: Record<string, unknown> = {};
  for (const [key, item] of Object.entries(source)) {
    if (key === "$schema" || key === "propertyNames") continue;
    if (key === "additionalProperties" && item === false) continue;
    if (key === "pattern" && typeof source.format === "string") continue;
    if (
      (key === "maximum" || key === "minimum") &&
      Math.abs(item as number) === Number.MAX_SAFE_INTEGER
    )
      continue;
    kept[key] = key === "properties" ? compactProperties(item) : compact(item);
  }
  return kept;
};

const compactProperties = (value: unknown): unknown =>
  Object.fromEntries(
    Object.entries(value as Record<string, unknown>).map(([name, schema]) => [
      name,
      compact(schema),
    ]),
  );

const bytesOf = (value: unknown) => Buffer.byteLength(JSON.stringify(value));

// Inline reads best. Past this, repeated parts move to $defs, so the long Catalog
// draft still fits one text result.
const INLINE_SCHEMA_BYTES = 4_000;

const schemaOf = (schema: z.ZodType, io: "input" | "output") => {
  const built = (reused: "inline" | "ref") =>
    compact(
      z.toJSONSchema(schema, {
        target: "draft-2020-12",
        io,
        unrepresentable: "any",
        reused,
      }),
    ) as Record<string, unknown>;
  const inline = built("inline");
  return bytesOf(inline) <= INLINE_SCHEMA_BYTES ? inline : built("ref");
};

/** Fields required on every branch, so a union's row still names what it needs. */
const requiredOf = (schema: Record<string, unknown>): readonly string[] => {
  if (Array.isArray(schema.required)) return schema.required as string[];
  const branches = (schema.anyOf ?? schema.oneOf) as
    Record<string, unknown>[] | undefined;
  if (branches === undefined) return [];
  const [first, ...rest] = branches.map(requiredOf);
  return (first ?? []).filter((name) =>
    rest.every((other) => other.includes(name)),
  );
};

/** Built once per process, like the tool list. */
const inputSchemas = new Map<AdminOpName, Record<string, unknown>>();
const inputSchemaOf = (name: AdminOpName) => {
  const { input } = entryOf(name);
  if (input === undefined) return undefined;
  const known = inputSchemas.get(name);
  if (known !== undefined) return known;
  const built = schemaOf(input, "input");
  inputSchemas.set(name, built);
  return built;
};

const rowOf = (name: AdminOpName): string => {
  const schema = inputSchemaOf(name);
  const required = schema === undefined ? [] : requiredOf(schema);
  return required.length === 0 ? name : `${name}(${required.join(",")})`;
};

let catalogHash: string | undefined;

/**
 * The op catalog as one short hash: each name, its tool, its class and its input, as
 * admin_actions gives them. Whatever a key may call, so it says what changed in a release.
 */
export const actionsCatalogHash = (): string =>
  (catalogHash ??= textHash(
    JSON.stringify(
      ADMIN_OP_NAMES.map((name) => [
        name,
        entryOf(name).tool,
        entryOf(name).klass,
        inputSchemaOf(name) ?? null,
      ]),
    ),
  ).slice(0, 16));

/** The index a key sees: only the tools it can call now, in listing order. */
export const actionsIndex = (
  tools: readonly string[],
  switches: ActionSwitches,
  configured?: Parameters<typeof opUnavailable>[2],
  open?: Parameters<typeof opUnavailable>[3],
): AdminActionsIndex => {
  const groups = ADMIN_OP_TOOLS.filter((tool) => tools.includes(tool)).map(
    (tool) => {
      const names = ADMIN_OP_NAMES.filter(
        (name) => entryOf(name).tool === tool,
      );
      const ops: string[] = [];
      const unavailable: Record<string, string[]> = {};
      for (const name of names) {
        const code = opUnavailable(entryOf(name), switches, configured, open);
        if (code === undefined) ops.push(rowOf(name));
        else (unavailable[code] ??= []).push(rowOf(name));
      }
      return {
        tool,
        class: entryOf(names[0]!).klass,
        ops,
        ...(Object.keys(unavailable).length > 0 ? { unavailable } : {}),
      };
    },
  );
  return adminActionsIndexSchema.parse({
    count: groups.reduce((sum, { ops }) => sum + ops.length, 0),
    groups,
  });
};

// A detail alone must fit a text result with room for the envelope around it.
const DETAIL_CAP_BYTES = ADMIN_MCP_TEXT_CAP_BYTES - 500;

export const actionDetail = (
  name: AdminOpName,
  tools: readonly string[],
  switches: ActionSwitches,
): AdminActionDetail => {
  const entry = entryOf(name);
  // A queue answers rows: its route's page is what the Backend said, not this answer.
  const output =
    entry.readArgs === undefined
      ? (entry.output?.ai ?? entry.output?.owner)
      : adminReadRowsDataSchema;
  const input = inputSchemaOf(name);
  const unavailable = tools.includes(entry.tool)
    ? opUnavailable(entry, switches)
    : "tool_not_listed";
  const detail: AdminActionDetail = {
    op: name,
    summary: entry.summary,
    tool: entry.tool,
    class: entry.klass,
    ...(entry.risesWhen ? { risesWhen: entry.risesWhen } : {}),
    ...(entry.sensitive ? { sensitive: entry.sensitive } : {}),
    recovery: entry.recovery,
    completion: entry.completion.kind,
    available: unavailable === undefined,
    ...(unavailable === undefined ? {} : { unavailable }),
    ...(input === undefined ? {} : { input }),
    ...(entry.example === undefined ? {} : { example: { ...entry.example } }),
    ...(entry.selectorSources === undefined
      ? {}
      : { selectorSources: [...entry.selectorSources] }),
  };
  if (output === undefined) return detail;
  const withOutput = { ...detail, output: schemaOf(output, "output") };
  return bytesOf(withOutput) <= DETAIL_CAP_BYTES
    ? withOutput
    : { ...detail, outputOmitted: true };
};

/** A tool's worked examples, where this credential can call it, as an op detail says. */
export const toolDetail = (
  tool: AdminMcpNativeTool,
  tools: readonly string[],
): AdminToolDetail => {
  const examples = built(ADMIN_TOOL_EXAMPLES[tool]);
  return adminToolDetailSchema.parse(
    tools.includes(tool) && examples !== undefined
      ? { tool, available: true, examples: structuredClone(examples) }
      : { tool, available: false, unavailable: "tool_not_listed" },
  );
};

const askedNames = (rawInput: unknown): readonly string[] => {
  const { op, ops } = rawInput as AdminActionsInput;
  return [...new Set([...(op === undefined ? [] : [op]), ...(ops ?? [])])];
};

export const actionsEnvelope = (
  rawInput: unknown,
  tools: readonly string[],
  switches: ActionSwitches,
): AdminMcpEnvelope => {
  const names = askedNames(rawInput);
  const { tool } = rawInput as AdminActionsInput;
  if (tool !== undefined)
    return names.length === 0
      ? okEnvelope(toolDetail(tool, tools))
      : inputInvalidEnvelope([{ path: ["tool"], code: "not_with_ops" }]);
  if (names.length === 0) return okEnvelope(actionsIndex(tools, switches));
  if (names.length > ADMIN_ACTIONS_MAX_OPS)
    return inputInvalidEnvelope([{ path: ["ops"], code: "too_big" }]);
  const found = names.map((name) => ({ name, found: lookupOp(name) }));
  const unknown = found.find(({ found }) => "unknown" in found);
  if (unknown !== undefined)
    return failedEnvelope("UNKNOWN_OP", {
      data: adminUnknownOpDataSchema.parse({
        nearest: nearestOps(unknown.name),
      }),
    });
  const ops: AdminOpName[] = [];
  const deprecated: AdminOpDeprecation[] = [];
  for (const { found: one } of found) {
    if ("retired" in one) return retiredOpEnvelope(one.retired);
    if ("unknown" in one) continue;
    if (!ops.includes(one.op)) ops.push(one.op);
    if (one.deprecated !== undefined) deprecated.push(one.deprecated);
  }
  return withDeprecation(
    okEnvelope(
      adminActionDetailsSchema.parse({
        details: ops.map((name) => actionDetail(name, tools, switches)),
      }),
    ),
    deprecated,
  );
};

/** A cut detail call continues with the names it did not reach, by the registry's name. */
export const actionsContinuation = (
  rawInput: unknown,
  kept: readonly unknown[],
): AdminMcpNext | undefined => {
  const reached = new Set(kept.map((detail) => (detail as { op: string }).op));
  const rest = [...new Set(askedNames(rawInput).map(currentOpName))].filter(
    (name) => !reached.has(name),
  );
  return rest.length === 0
    ? undefined
    : { tool: ACTIONS_TOOL_NAME, args: { ops: rest } };
};
