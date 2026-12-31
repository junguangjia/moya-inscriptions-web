import { z } from "zod";

import {
  articleBookingNeedSchema,
  articleWorkRoleSchema,
} from "../../schemas.js";
import {
  CATALOG_RELATION_NOTE_MAX_LENGTH,
  catalogRelationTypeSchema,
} from "../editorial/catalog-model.js";
import {
  ARTICLE_PICTURE_STATES,
  articlePictureEditSchema,
} from "../editorial/article-picture.js";
import {
  editorialMediaIngestAbandonResultSchema,
  editorialMediaIngestCompleteResultSchema,
  editorialMediaIngestStartResultSchema,
  editorialMediaIngestStartSchema,
  editorialMediaIngestVerifyRequestSchema,
  editorialMediaIngestVerifyResultSchema,
} from "../editorial/ingest.js";
import {
  EDITORIAL_STATEFUL_FIELDS,
  isWellFormedEditorialText,
} from "../editorial/schemas.js";
import { adminSaveEchoSchema } from "./execute.js";
import { ADMIN_CMS_RECORD_TYPES } from "./locate.js";

/**
 * The CMS ops of admin_execute (admin-mcp-completion-v1 section 10). Each runs the
 * operation the Admin runs; these are only what a client sends for it and reads back.
 */

const wellFormed = (maximum: number) =>
  z.string().max(maximum).refine(isWellFormedEditorialText);

/** A picture's description, as it is stored: without a space at either end. */
const description = wellFormed(2_000).trim().min(1);

/** A number is the record's row id; a string is its public identity. */
const recordId = z.union([
  z.number().int().positive().max(Number.MAX_SAFE_INTEGER),
  wellFormed(128).min(1),
]);
const rowId = z.union([
  z.number().int().positive().max(Number.MAX_SAFE_INTEGER),
  z.string().regex(/^[1-9]\d{0,15}$/u),
]);
const revision = z.number().int().nonnegative().max(Number.MAX_SAFE_INTEGER);
const digest = z.string().regex(/^[a-f0-9]{64}$/u);

/** What the record was when the caller decided. A record that moved is refused. */
export const adminExpectedSchema = z.strictObject({
  revision,
  fingerprint: digest.optional(),
});

export const adminPublicationInputSchema = z.strictObject({
  id: recordId,
  expected: adminExpectedSchema,
});

export const adminRestoreInputSchema = z.strictObject({
  id: recordId,
  versionId: rowId,
  expected: adminExpectedSchema,
});

/** The long text fields of a Catalog: a window of any of them can be read and sent. */
export const ADMIN_PATCH_TEXT_FIELDS = [
  "title",
  "summary",
  "periodLabel",
  "ownerNote",
  ...EDITORIAL_STATEFUL_FIELDS,
] as const;

const PATCH_TEXT_MAX_UNITS = 100_000;
const PATCH_MAX_EDITS = 50;

/** No normalization of any kind: what is sent is what is compared, unit by unit. */
export const adminPatchTextInputSchema = z.strictObject({
  catalogId: recordId,
  field: z.enum(ADMIN_PATCH_TEXT_FIELDS),
  edits: z
    .array(
      z
        .strictObject({
          oldText: wellFormed(PATCH_TEXT_MAX_UNITS).min(1),
          newText: wellFormed(PATCH_TEXT_MAX_UNITS),
          /** From 1. Says which place when oldText is in several on purpose. */
          occurrence: z.number().int().positive().max(1_000_000).optional(),
        })
        .refine(({ oldText, newText }) => oldText !== newText, {
          path: ["newText"],
          message: "An edit changes the text",
        }),
    )
    .min(1)
    .max(PATCH_MAX_EDITS),
  expected: z.strictObject({ revision, fingerprint: digest }),
});

const adminPatchRangeSchema = z.strictObject({
  /** In code points, in the new text, as admin_get's windows count. */
  offset: z.number().int().nonnegative(),
  oldLength: z.number().int().nonnegative(),
  newLength: z.number().int().nonnegative(),
  /** What surrounds it now, for the first edits: no more would fit one answer. */
  before: z.string().optional(),
  after: z.string().optional(),
});

/** Absent on a replay: a receipt keeps the revision and fingerprint, not the text. */
export const adminPatchEchoSchema = adminSaveEchoSchema.extend({
  field: z.enum(ADMIN_PATCH_TEXT_FIELDS).optional(),
  oldHash: digest.optional(),
  newHash: digest.optional(),
  newTotalLength: z.number().int().nonnegative().optional(),
  ranges: z.array(adminPatchRangeSchema).optional(),
});

const collectionText = (maximum: number) => wellFormed(maximum).nullable();

const collectionMemberSchema = z.discriminatedUnion("kind", [
  z.strictObject({ kind: z.literal("article"), article: rowId }),
  z.strictObject({ kind: z.literal("catalog"), catalogId: wellFormed(160) }),
]);

/**
 * Field lengths and what must exist stay with the collection's own validation. A new
 * collection has no revision to expect, so `expected` comes only with `id`: refused
 * here, a create that sends one never reaches a preview or a run.
 */
export const adminCollectionSaveInputSchema = z
  .strictObject({
    id: recordId.optional(),
    expected: adminExpectedSchema.optional(),
    content: z
      .strictObject({
        title: wellFormed(120),
        subtitle: collectionText(120),
        summary: collectionText(1_000),
        category: collectionText(60),
        issue: collectionText(40),
        coverCatalog: rowId.nullable(),
        members: z.array(collectionMemberSchema).max(200),
      })
      .partial()
      .refine((content) => Object.keys(content).length > 0, {
        message: "A save names a field",
      }),
  })
  .refine(({ id, expected }) => id !== undefined || expected === undefined, {
    path: ["expected"],
    message: "Only an edit expects a revision",
  });

const articleText = z.string().refine(isWellFormedEditorialText).nullable();

/** Whole or not at all: a part left out would keep what an earlier save said of it. */
const articleExhibitionInput = z.strictObject({
  /** YYYY-MM-DD, as `closesOn` is. */
  opensOn: articleText,
  closesOn: articleText,
  venue: articleText,
  hall: articleText,
  hours: articleText,
  admission: articleText,
  booking: z.strictObject({
    need: articleBookingNeedSchema.nullable(),
    note: articleText,
    link: z.strictObject({ label: articleText, url: articleText }).nullable(),
  }),
});
const articleWorkInput = z.strictObject({
  role: articleWorkRoleSchema,
  artist: articleText,
  date: articleText,
  onView: articleText,
});

/**
 * What a key may send of an Article: the fields its fingerprint covers, each of its
 * own kind, so a wrong one never reads as an emptied list. Nothing the server sets is
 * here. Field lengths and what must exist stay with the collection's own validation.
 */
export const adminArticleContentSchema = z
  .strictObject({
    presentation: articleText,
    title: articleText,
    subtitle: articleText,
    summary: articleText,
    section: articleText,
    issue: articleText,
    byline: articleText,
    coverCatalog: rowId.nullable(),
    /** The media row of a picture of its own, in place of coverCatalog. */
    coverImage: rowId.nullable(),
    coverAlt: articleText,
    intro: articleText,
    /** As readers get it; null takes the whole of it away. */
    exhibition: articleExhibitionInput.nullable(),
    sections: z.array(
      z
        .strictObject({
          heading: articleText,
          /** The exhibited work the section is about; its name is the heading. */
          work: articleWorkInput.nullable(),
          body: articleText,
          imageCatalog: rowId.nullable(),
          image: rowId.nullable(),
          imageCaption: articleText,
        })
        .partial(),
    ),
    citations: z.array(
      z.strictObject({ text: articleText, url: articleText }).partial(),
    ),
  })
  .partial();

/**
 * A media row's other fields are permanent. `picture` is for a picture of an Article's
 * own alone: its credit, source and rights state, which published pages show at once.
 */
export const adminMediaUpdateInputSchema = z
  .strictObject({
    id: recordId,
    alt: description.optional(),
    picture: articlePictureEditSchema.optional(),
    expected: z.strictObject({ fingerprint: digest }),
  })
  .refine(({ alt, picture }) => alt !== undefined || picture !== undefined, {
    path: ["alt"],
    message: "An edit names a field",
  });

/** An Article whose pictures are asked about, by row id or articleId. */
export const adminArticlePicturesInputSchema = z.strictObject({ id: recordId });

/** Every picture place of the latest draft, and how far its picture is. */
export const adminArticlePicturesDataSchema = z.strictObject({
  id: z.number().int().positive(),
  revision,
  /** True once the Article's pictures no longer hold up its publication. */
  ready: z.boolean(),
  pictures: z.array(
    z.strictObject({
      /** `coverImage`, or `sections.<n>.image`. */
      field: z.string(),
      media: z.number().int().positive(),
      mediaId: z.string().optional(),
      state: z.enum([...ARTICLE_PICTURE_STATES, "invalid"]),
    }),
  ),
});
export type AdminArticlePicturesData = z.infer<
  typeof adminArticlePicturesDataSchema
>;

/** Registering a new id is irreversible: only a row that exists answers directly. */
export const adminMediaRegisterInputSchema = z.strictObject({
  mediaId: wellFormed(128).min(1),
  catalogId: wellFormed(160).min(1),
  objectKey: wellFormed(2_048).min(1),
  sha256: digest,
  mimeType: z.enum(["image/jpeg", "image/png", "image/webp"]),
  filesize: z.number().int().positive().max(Number.MAX_SAFE_INTEGER),
  width: z.number().int().positive().max(2_147_483_647),
  height: z.number().int().positive().max(2_147_483_647),
  alt: description,
  rights: wellFormed(2_000).optional(),
  orderConfidence: z.enum(["HIGH", "LOW"]).optional(),
});

export const adminApprovalRevokeInputSchema = z.strictObject({
  approvalId: rowId,
  /** Catalog and Article approvals are numbered apart, so this picks which. */
  type: z.enum(["catalog", "article"]),
});

const positiveInteger = z
  .number()
  .int()
  .positive()
  .max(Number.MAX_SAFE_INTEGER);

/** The lock as it was read: a holder still working moves it, and is not taken from. */
export const adminLockTakeoverInputSchema = z.strictObject({
  type: z.enum(ADMIN_CMS_RECORD_TYPES),
  id: recordId,
  expected: z.strictObject({
    lockId: positiveInteger,
    holderUserId: positiveInteger,
    // Year 0000 passes the format and no PostgreSQL timestamp can hold it.
    lastEditedAt: z.iso.datetime().refine((value) => !value.startsWith("0000")),
  }),
  reason: wellFormed(500).min(1),
});

export const adminLockReleaseInputSchema = z.strictObject({
  type: z.enum(ADMIN_CMS_RECORD_TYPES),
  id: recordId,
});

/** The revision and fingerprint to save on: the holder's last autosave may have moved them. */
export const adminLockTakeoverEchoSchema = z.strictObject({
  type: z.enum(ADMIN_CMS_RECORD_TYPES),
  id: z.number().int().positive(),
  title: z.string().optional(),
  lockId: z.number().int().positive(),
  expiresAt: z.string(),
  /** A media row has no revision. */
  revision: z.number().int().nonnegative().optional(),
  /** Null where stored content no longer parses, as admin_get says. */
  fingerprint: z.string().nullable(),
  replayed: z.literal(true).optional(),
});

export const adminLockReleaseEchoSchema = z.strictObject({
  type: z.enum(ADMIN_CMS_RECORD_TYPES),
  id: z.number().int().positive(),
  released: z.literal(true),
});

/**
 * catalog-intake-upload-v1 (#454, amendment 2026-12-02 section 2 item 3): typed
 * relations between two Catalog records. An endpoint is a record's row id or its
 * catalogId, as every CMS op names a record; the answer names both.
 */
export const adminRelationCreateInputSchema = z.strictObject({
  source: recordId,
  type: catalogRelationTypeSchema,
  target: recordId,
  note: wellFormed(CATALOG_RELATION_NOTE_MAX_LENGTH).min(1).optional(),
});

/**
 * By the relation's own row id, with what the caller read it to be (list.relations
 * answers both). A row that now says something else is refused as moved; a relation
 * no longer stored under the id or the triple is already deleted, so a repeat after a
 * lost answer finds its effect in place.
 */
export const adminRelationDeleteInputSchema = z.strictObject({
  id: rowId,
  expected: z.strictObject({
    source: recordId,
    type: catalogRelationTypeSchema,
    target: recordId,
  }),
});

/** The most relations one page of list.relations holds. */
export const ADMIN_RELATION_PAGE_MAX = 100;

export const adminRelationListInputSchema = z.strictObject({
  catalogId: recordId,
  page: z.number().int().positive().max(100_000).optional(),
  pageSize: z.number().int().positive().max(ADMIN_RELATION_PAGE_MAX).optional(),
});

const relationEndpointSchema = z.strictObject({
  id: z.number().int().positive(),
  catalogId: z.string(),
  title: z.string().optional(),
});

/** The stored relation: a symmetric one in its stored order, smaller id first. */
export const adminRelationEchoSchema = z.strictObject({
  id: z.number().int().positive(),
  type: catalogRelationTypeSchema,
  source: relationEndpointSchema,
  target: relationEndpointSchema,
  note: z.string().optional(),
  /** What was deleted, on relation.delete. */
  deleted: z.literal(true).optional(),
});

/**
 * One record's relations, as read from it: `outgoing` where it is the source of a
 * directed type, `incoming` where it is the target, `symmetric` for the rest. The
 * label is how the relation reads from this record.
 */
export const adminRelationListDataSchema = z.strictObject({
  record: relationEndpointSchema,
  relations: z.array(
    z.strictObject({
      id: z.number().int().positive(),
      type: catalogRelationTypeSchema,
      direction: z.enum(["outgoing", "incoming", "symmetric"]),
      label: z.string(),
      other: relationEndpointSchema,
      note: z.string().optional(),
    }),
  ),
  totalDocs: z.number().int().nonnegative(),
  page: z.number().int().positive(),
  totalPages: z.number().int().nonnegative(),
});

/**
 * catalog-intake-upload-v1 (#454, amendment 2026-12-02 section 2 item 4): the
 * Catalog ingest path on Admin MCP. Start, complete and abandon take the ingest
 * intent itself, the body REST start takes, so one intent names one staging key
 * and one new media id; verify takes the media id.
 */
export const adminMediaIngestIntentSchema = editorialMediaIngestStartSchema;
export const adminMediaIngestVerifyInputSchema =
  editorialMediaIngestVerifyRequestSchema;

/**
 * media.ingest_start: the registered media, or one staging PUT. The signed address
 * and its headers appear in this answer and nowhere else: no audit row, run record,
 * receipt, log or error holds them.
 */
export const adminMediaIngestStartEchoSchema =
  editorialMediaIngestStartResultSchema;

/** media.ingest_complete: the registered media and the facts read from its bytes. */
export const adminMediaIngestCompleteEchoSchema =
  editorialMediaIngestCompleteResultSchema.and(
    z.object({
      /** The media row's id, as every CMS echo names its record. */
      id: z.number().int().positive(),
    }),
  );

export const adminMediaIngestAbandonEchoSchema =
  editorialMediaIngestAbandonResultSchema;
export const adminMediaIngestVerifyDataSchema =
  editorialMediaIngestVerifyResultSchema;

export type AdminPublicationInput = z.infer<typeof adminPublicationInputSchema>;
export type AdminRestoreInput = z.infer<typeof adminRestoreInputSchema>;
export type AdminPatchTextInput = z.infer<typeof adminPatchTextInputSchema>;
export type AdminPatchEcho = z.infer<typeof adminPatchEchoSchema>;
export type AdminCollectionSaveInput = z.infer<
  typeof adminCollectionSaveInputSchema
>;
export type AdminMediaUpdateInput = z.infer<typeof adminMediaUpdateInputSchema>;
export type AdminMediaRegisterInput = z.infer<
  typeof adminMediaRegisterInputSchema
>;
export type AdminApprovalRevokeInput = z.infer<
  typeof adminApprovalRevokeInputSchema
>;
export type AdminLockTakeoverInput = z.infer<
  typeof adminLockTakeoverInputSchema
>;
export type AdminLockTakeoverEcho = z.infer<typeof adminLockTakeoverEchoSchema>;
export type AdminRelationCreateInput = z.infer<
  typeof adminRelationCreateInputSchema
>;
export type AdminRelationDeleteInput = z.infer<
  typeof adminRelationDeleteInputSchema
>;
export type AdminRelationListInput = z.infer<
  typeof adminRelationListInputSchema
>;
export type AdminRelationEcho = z.infer<typeof adminRelationEchoSchema>;
export type AdminRelationListData = z.infer<typeof adminRelationListDataSchema>;
export type AdminMediaIngestIntent = z.infer<
  typeof adminMediaIngestIntentSchema
>;
export type AdminMediaIngestVerifyInput = z.infer<
  typeof adminMediaIngestVerifyInputSchema
>;
export type AdminMediaIngestCompleteEcho = z.infer<
  typeof adminMediaIngestCompleteEchoSchema
>;
