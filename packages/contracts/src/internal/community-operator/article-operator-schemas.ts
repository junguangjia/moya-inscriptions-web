import { z } from "zod";
import { operatorModerationReasonSchema } from "./moderation-reason.js";
import {
  articleAuthoringArticleIdSchema,
  articleDocumentSchema,
  articleReferences,
} from "../../article-authoring.js";
import { articleResolvedReferencesSchema } from "../../schemas.js";
import { operatorContentQuerySchema } from "./content-schemas.js";
import { operatorReportSchema } from "./reporting.ts";

const version = z.number().int().min(1).max(2_147_483_647);
const fingerprint = z.string().regex(/^[0-9a-f]{64}$/u);
const nullableRefId = z
  .string()
  .min(1)
  .max(128)
  .regex(/^[A-Za-z0-9_-]+$/u)
  .nullable();

/** Server-only Article moderation, behind the existing operator boundary. */
export const articlePendingListQuerySchema = z.strictObject({
  cursor: z
    .string()
    .min(1)
    .max(512)
    .regex(/^[A-Za-z0-9_-]+$/u)
    .optional(),
  pageSize: z.coerce.number().int().min(1).max(50).default(20),
});
export const articlePendingSummarySchema = z.strictObject({
  articleId: articleAuthoringArticleIdSchema,
  ownerId: z
    .string()
    .regex(/^user-[0-9a-f]{32}$/u)
    .brand<"PublicUserId">(),
  expectedVersion: version,
  candidateVersion: version,
  fingerprint,
  title: z
    .string()
    .max(240)
    .refine((value) => [...value].length <= 120),
  publicVersion: version.nullable(),
  submittedAt: z.iso.datetime({ offset: true }),
});
export const articlePendingPageSchema = z.strictObject({
  items: z.array(articlePendingSummarySchema).max(50),
  nextCursor: z.string().nullable(),
});
export const articlePendingCandidateSchema = articlePendingSummarySchema.extend(
  {
    coverRefId: nullableRefId,
    document: articleDocumentSchema,
  },
);
export const moderateArticlePendingCommandSchema = z.strictObject({
  reason: operatorModerationReasonSchema.optional(),
  requestId: z.uuid(),
  expectedVersion: version,
  candidateVersion: version,
  fingerprint,
  action: z.enum(["approve", "reject"]),
});
/** Content-free receipt/audit: no title, body, media or private metadata. */
export const articleModerationResultSchema = z.strictObject({
  articleId: articleAuthoringArticleIdSchema,
  candidateVersion: version,
  fingerprint,
  version,
  disposition: z.enum(["approved", "rejected"]),
  status: z.enum(["published", "draft"]),
  publicVersion: version.nullable(),
});
export type ArticlePendingListQuery = z.infer<
  typeof articlePendingListQuerySchema
>;
export type ArticlePendingSummary = z.infer<typeof articlePendingSummarySchema>;
export type ArticlePendingPage = z.infer<typeof articlePendingPageSchema>;
export type ArticlePendingCandidate = z.infer<
  typeof articlePendingCandidateSchema
>;
export type ModerateArticlePendingCommand = z.infer<
  typeof moderateArticlePendingCommandSchema
>;
export type ArticleModerationResult = z.infer<
  typeof articleModerationResultSchema
>;

/** Same-origin Owner-only Admin envelopes; the acting operator is never input. */
export const adminReadArticleSubmissionRequestSchema = z.strictObject({
  id: articleAuthoringArticleIdSchema,
});
export const adminModerateArticleSubmissionRequestSchema =
  moderateArticlePendingCommandSchema.extend({
    reason: operatorModerationReasonSchema,
    id: articleAuthoringArticleIdSchema,
  });
export type AdminReadArticleSubmissionRequest = z.infer<
  typeof adminReadArticleSubmissionRequestSchema
>;
export type AdminModerateArticleSubmissionRequest = z.infer<
  typeof adminModerateArticleSubmissionRequestSchema
>;

/** Private pending preview; only the exact used body/cover references are resolved. */
export const articlePendingPreviewSchema = articlePendingCandidateSchema
  .extend({ resolvedReferences: articleResolvedReferencesSchema })
  .superRefine((candidate, context) => {
    const wanted = new Set(
      articleReferences(candidate.document, candidate.coverRefId).map(
        ({ refId }) => refId,
      ),
    );
    for (const refId of wanted)
      if (!Object.hasOwn(candidate.resolvedReferences, refId))
        context.addIssue({
          code: "custom",
          path: ["resolvedReferences", refId],
          message: "Pending Article reference resolution missing",
        });
    for (const { refId, reference } of articleReferences(
      candidate.document,
      candidate.coverRefId,
    )) {
      const resolved = candidate.resolvedReferences[refId];
      if (resolved === undefined) continue;
      const matches =
        resolved.type === "unavailable"
          ? resolved.reason ===
            (reference.type === "managed"
              ? "media_unavailable"
              : "catalog_unavailable")
          : resolved.type === reference.type &&
            resolved.media.id ===
              (reference.type === "managed"
                ? reference.itemId
                : reference.mediaId);
      if (!matches)
        context.addIssue({
          code: "custom",
          path: ["resolvedReferences", refId],
          message: "Pending Article reference resolution does not match",
        });
    }
    for (const refId of Object.keys(candidate.resolvedReferences))
      if (!wanted.has(refId))
        context.addIssue({
          code: "custom",
          path: ["resolvedReferences", refId],
          message: "Pending Article reference is not used",
        });
  });
const queryVersion = z.union([
  version,
  z
    .string()
    .regex(/^[1-9][0-9]{0,9}$/u)
    .transform(Number)
    .pipe(version),
]);
/** Candidate identity is mandatory for every private derivative read. */
export const articlePendingMediaQuerySchema = z.strictObject({
  expectedVersion: queryVersion,
  candidateVersion: queryVersion,
  fingerprint,
  refId: z
    .string()
    .min(1)
    .max(128)
    .regex(/^[A-Za-z0-9_-]+$/u),
  variant: z.enum(["display", "motion"]),
});
export type ArticlePendingPreview = z.infer<typeof articlePendingPreviewSchema>;
export type ArticlePendingMediaQuery = z.infer<
  typeof articlePendingMediaQuerySchema
>;

/**
 * admin-mcp-full-control-v1: members' Articles that were submitted, whatever became of
 * them. A working copy never reaches these shapes: a title and a document are always a
 * submitted revision's. `hidden` is an operator's hide of a public Article; `withdrawn`
 * is its author's own.
 */
export const operatorArticleStateSchema = z.enum([
  "published",
  "hidden",
  "pending",
  "withdrawn",
]);
export const operatorArticlesQuerySchema = operatorContentQuerySchema.extend({
  state: operatorArticleStateSchema.optional(),
  ownerId: z
    .string()
    .regex(/^user-[0-9a-f]{32}$/u)
    .optional(),
  id: articleAuthoringArticleIdSchema.optional(),
});
export const operatorArticleSchema = z.strictObject({
  id: articleAuthoringArticleIdSchema,
  /** The public revision's title, else the waiting candidate's, else the last one's. */
  title: z.string(),
  ownerId: z.string(),
  ownerHandle: z.string(),
  ownerName: z.string(),
  ownerStatus: z.enum(["active", "suspended"]),
  state: operatorArticleStateSchema,
  publiclyVisible: z.boolean(),
  /** What a write compares. An author's save moves it too. */
  version,
  publicVersion: version.nullable(),
  /**
   * The candidate that waits for a decision, beside a public revision or alone. Null
   * while its author is suspended, because the queue holds it back until then.
   */
  candidateVersion: version.nullable(),
  /** A decision on a report keeps it hidden, so only that case's review lifts it. */
  heldByReport: z.boolean(),
  /** The author deleted the editable draft; the public revision stays up without it. */
  draftDeleted: z.boolean(),
  firstPublishedAt: z.iso.datetime().nullable(),
  publishedAt: z.iso.datetime().nullable(),
  updatedAt: z.iso.datetime(),
});
export const operatorArticlePageSchema = z.strictObject({
  items: z.array(operatorArticleSchema).max(50),
  total: z.number().int().nonnegative(),
  page: z.number().int().positive(),
  pageSize: z.number().int().positive(),
});
/** One decision that keeps the Article hidden: its case is where it is reviewed. */
export const operatorArticleRestrictionSchema = z.strictObject({
  caseId: z.string(),
  kind: operatorReportSchema.shape.kind,
  createdAt: z.iso.datetime(),
});
export const operatorArticleDetailSchema = operatorArticleSchema.extend({
  /**
   * Whose text `document` is. A withdrawn Article answers none, and so does a document
   * of a format this release cannot read, which still says whose it is.
   */
  documentOf: z.enum(["public", "candidate"]).nullable(),
  fingerprint: fingerprint.nullable(),
  coverRefId: nullableRefId,
  document: articleDocumentSchema.nullable(),
  /**
   * The waiting candidate's own, which a decision on it must name. Its text is here only
   * beside a public revision: alone, it is `document` already.
   */
  candidateFingerprint: fingerprint.nullable(),
  candidateTitle: z.string().nullable(),
  candidateDocument: articleDocumentSchema.nullable(),
  restrictions: z.array(operatorArticleRestrictionSchema),
});
/** Hide a public Article, or bring back one that only staff hid. */
export const moderateArticleCommandSchema = z.strictObject({
  reason: operatorModerationReasonSchema.optional(),
  requestId: z.uuid(),
  state: z.enum(["visible", "hidden"]),
  expectedVersion: version,
});
/** Content-free: its receipt and audit row outlive the account they are about. */
export const moderateArticleResultSchema = operatorArticleSchema
  .pick({ id: true, state: true, version: true, publiclyVisible: true })
  .extend({
    /** The staff cases a restore closed. A hide opens one of its own. */
    closedCases: z.array(z.string()),
  });
export const adminReadArticleRequestSchema = z.strictObject({
  id: articleAuthoringArticleIdSchema,
});
export const adminModerateArticleRequestSchema =
  moderateArticleCommandSchema.extend({
    reason: operatorModerationReasonSchema,
    id: articleAuthoringArticleIdSchema,
  });
export type OperatorArticleState = z.infer<typeof operatorArticleStateSchema>;
export type OperatorArticlesQuery = z.infer<typeof operatorArticlesQuerySchema>;
export type OperatorArticle = z.infer<typeof operatorArticleSchema>;
export type OperatorArticlePage = z.infer<typeof operatorArticlePageSchema>;
export type OperatorArticleDetail = z.infer<typeof operatorArticleDetailSchema>;
export type ModerateArticleCommand = z.infer<
  typeof moderateArticleCommandSchema
>;
export type ModerateArticleResult = z.infer<typeof moderateArticleResultSchema>;
