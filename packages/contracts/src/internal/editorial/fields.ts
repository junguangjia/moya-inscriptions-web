import { z } from "zod";

/**
 * The Catalog field-state model and identity rules every editorial write uses.
 * They came from the retired catalog-import protocol (Issue #426); values and
 * refusals are unchanged.
 */

const exactTextSchema = (maximum: number) =>
  z
    .string()
    .min(1)
    .max(maximum)
    .refine((value) => value === value.trim(), {
      message: "Leading or trailing whitespace is not allowed",
    });

export const sourceIdSchema = z
  .string()
  .min(1)
  .max(128)
  .regex(/^\S+$/)
  .brand<"SourceId">();

export const editorialFieldStateSchema = z.enum([
  "VALUE",
  "UNSUPPLIED",
  "UNKNOWN",
  "NOT_APPLICABLE",
  "CLEAR",
]);

const statefulFieldSchema = (
  valueSchema: z.ZodString,
  absenceStates: readonly (
    "UNSUPPLIED" | "UNKNOWN" | "NOT_APPLICABLE" | "CLEAR"
  )[],
) =>
  z.discriminatedUnion("state", [
    z.strictObject({ state: z.literal("VALUE"), value: valueSchema }),
    ...absenceStates.map((state) =>
      z.strictObject({ state: z.literal(state) }),
    ),
  ]);

export const editorialFactualFieldSchema = statefulFieldSchema(
  exactTextSchema(500),
  ["UNSUPPLIED", "UNKNOWN", "NOT_APPLICABLE", "CLEAR"],
);

export const editorialDescriptionFieldSchema = statefulFieldSchema(
  exactTextSchema(20_000),
  ["UNSUPPLIED", "CLEAR"],
);

export const editorialScriptStyleFieldSchema = statefulFieldSchema(
  exactTextSchema(2_000),
  ["UNSUPPLIED", "UNKNOWN", "NOT_APPLICABLE", "CLEAR"],
);

export const editorialTranscriptionFieldSchema = statefulFieldSchema(
  exactTextSchema(100_000),
  ["UNSUPPLIED", "CLEAR"],
);

export const editorialHistoricalContextFieldSchema = statefulFieldSchema(
  exactTextSchema(20_000),
  ["UNSUPPLIED", "CLEAR"],
);

export const editorialScholarlyResearchFieldSchema = statefulFieldSchema(
  exactTextSchema(20_000),
  ["UNSUPPLIED", "CLEAR"],
);

export const CATALOG_CITATION_SCOPE_ORDER = [
  "record",
  "description",
  "transcription",
  "historicalContext",
  "scholarlyResearch",
] as const;

export const aliasTypeSchema = z.enum(["alternate", "historical"]);

export const editorialAliasSchema = z.strictObject({
  alias: exactTextSchema(500),
  aliasType: aliasTypeSchema,
});

export const editorialProvenanceSchema = z.strictObject({
  sourceId: sourceIdSchema,
  sourceTitle: exactTextSchema(500).optional(),
  sourceTypeRaw: exactTextSchema(200).optional(),
  sourceUrl: z.url().max(2_048).optional(),
  sourceNote: exactTextSchema(2_000).optional(),
});
