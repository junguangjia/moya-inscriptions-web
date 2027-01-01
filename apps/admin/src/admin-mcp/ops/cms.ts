import {
  adminApprovalRevokeInputSchema,
  adminArticlePicturesDataSchema,
  adminArticlePicturesInputSchema,
  adminCollectionSaveInputSchema,
  adminLockReleaseEchoSchema,
  adminLockReleaseInputSchema,
  adminLockTakeoverEchoSchema,
  adminLockTakeoverInputSchema,
  adminMediaIngestAbandonEchoSchema,
  adminMediaIngestCompleteEchoSchema,
  adminMediaIngestIntentSchema,
  adminMediaIngestStartEchoSchema,
  adminMediaIngestVerifyDataSchema,
  adminMediaIngestVerifyInputSchema,
  adminMediaRegisterInputSchema,
  adminMediaUpdateInputSchema,
  adminPatchEchoSchema,
  adminPatchTextInputSchema,
  adminPublicationInputSchema,
  adminRelationCreateInputSchema,
  adminRelationDeleteInputSchema,
  adminRelationEchoSchema,
  adminRestoreInputSchema,
  adminSaveEchoSchema,
} from "@moya/contracts/internal/admin-mcp";
import type {
  AdminCmsSelectMovable,
  AdminOpName,
} from "@moya/contracts/internal/admin-mcp";

import {
  articlePublishIssues,
  picturePreparation,
  prepareArticlePictures,
  readArticlePictures,
} from "./article-pictures";
import {
  answerMediaRegistration,
  catalogWithdrawal,
  newIdentitiesOfCollectionSave,
  newIdentitiesOfMediaRegistration,
  publishRecord,
  restoreRecord,
  revokeApproval,
  saveCollection,
  updateMediaMetadata,
  withdrawRecord,
} from "./cms-writes";
import { contentIssuesOf } from "./content-check";
import {
  bindingIdentities,
  example,
  irreversibleOp,
  onField,
  readOp,
  reversibleOp,
  type AdminOpEntry,
} from "./define";
import {
  INGEST_ECHO_UNTRUSTED,
  INGEST_VERIFY_UNTRUSTED,
  abandonIngest,
  completeIngest,
  startIngest,
  verifyIngest,
} from "./ingest";
import { onLockedRecord, releaseLock, takeOverLock } from "./locks";
import { patchCatalogText } from "./patch-text";
import {
  RELATION_ECHO_UNTRUSTED,
  createRelation,
  deleteRelation,
  relationDeleteImpact,
} from "./relations";

type CmsOpName = Extract<
  AdminOpName,
  `${"catalog" | "approval" | "article" | "collection" | "media" | "relation" | "document" | "catalog_search"}.${string}`
>;

/**
 * A Catalog drawn from its list: its row, and the revision its write compares
 * (admin-mcp-full-control-v1, slice F2). A restore takes a version no list row names.
 */
const fromCatalogs = (movable: AdminCmsSelectMovable) =>
  ({
    selectorSources: ["list.catalogs"],
    previewHooks: {
      // Its state is the revision the input carries.
      stampSource: "none",
      consequences: () => [],
      selectorTarget: {
        "list.catalogs": {
          movable: () => movable,
          target: (row) => ({
            id: row.id,
            expected: { revision: (row as { revision: number }).revision },
          }),
        },
      },
    },
  }) satisfies Partial<AdminOpEntry>;

/** A synthetic ingest intent: 64 hex digits, a canonical MD5 and no address. */
const ingestIntent = {
  transferId: "b".repeat(64),
  catalogId: "synthetic-catalog",
  mediaId: "synthetic-media",
  sha256: example.digest,
  bytes: 1024,
  mimeType: "image/jpeg",
  md5Base64: "AAAAAAAAAAAAAAAAAAAAAA==",
  alt: "Synthetic original",
} as const;

/** Every upload op needs CMS_CATALOG_INGEST, and names its media id as its target. */
const ingest = {
  gate: "catalog_ingest",
  input: adminMediaIngestIntentSchema,
  target: onField("media", "mediaId"),
  untrusted: INGEST_ECHO_UNTRUSTED,
  example: ingestIntent,
} as const;

const expected = { revision: 4, fingerprint: example.digest };

const onRecord = (type: "catalog" | "article" | "collection") =>
  ({
    target: onField(type, "id"),
    output: { ai: adminSaveEchoSchema },
    untrusted: [
      "/data/results/*/title",
      `/data/results/*/${type}Id`,
      "/data/results/*/removedItems/media/*",
      "/data/results/*/removedItems/provenance/*",
    ],
  }) as const;

const publication = (type: "catalog" | "article" | "collection") =>
  ({
    ...onRecord(type),
    input: adminPublicationInputSchema,
    example: { id: 7, expected },
  }) as const;

const restoration = (type: "catalog" | "article" | "collection") =>
  ({
    ...onRecord(type),
    input: adminRestoreInputSchema,
    run: restoreRecord(type),
    example: { id: 7, versionId: 21, expected },
  }) as const;

/** Thin wrappers over the Local API under this key's user, with receipts. */
export const cmsOps: Readonly<Record<CmsOpName, AdminOpEntry>> = {
  "catalog.publish": reversibleOp(
    "Publish one Catalog; refuses until its images are ready.",
    "receipt",
    {
      ...fromCatalogs("unpublished"),
      ...publication("catalog"),
      run: publishRecord("catalog"),
    },
  ),
  "catalog.withdraw": reversibleOp(
    "Withdraw one Catalog from public reads.",
    "receipt",
    {
      ...fromCatalogs("live"),
      ...publication("catalog"),
      completion: catalogWithdrawal,
      run: withdrawRecord("catalog"),
    },
  ),
  "catalog.restore": reversibleOp(
    "Restore a Catalog version as a new draft.",
    "receipt",
    restoration("catalog"),
  ),
  "catalog.patch_text": reversibleOp(
    "Replace exact text in one long field, all or nothing.",
    "receipt",
    {
      input: adminPatchTextInputSchema,
      output: { ai: adminPatchEchoSchema },
      run: patchCatalogText,
      target: onField("catalog", "catalogId"),
      untrusted: [
        "/data/results/*/title",
        "/data/results/*/catalogId",
        "/data/results/*/ranges/*/before",
        "/data/results/*/ranges/*/after",
      ],
      example: {
        catalogId: 7,
        field: "transcription",
        edits: [{ oldText: "Synthetic", newText: "Corrected" }],
        expected,
      },
    },
  ),
  "catalog.duplicate": irreversibleOp(
    "Copy a Catalog under a new caller-supplied identity.",
    "receipt",
  ),
  "approval.revoke": reversibleOp(
    "Revoke an approval batch.",
    "state_idempotent",
    {
      input: adminApprovalRevokeInputSchema,
      run: revokeApproval,
      target: onField("approval", "approvalId"),
      example: { approvalId: 3, type: "catalog" },
    },
  ),
  "article.publish": reversibleOp(
    "Publish one Article; refuses until its own pictures are ready.",
    "receipt",
    {
      ...publication("article"),
      previewHooks: {
        // Its state is the revision the input carries.
        stampSource: "none",
        consequences: () => [],
        contentIssues: articlePublishIssues,
      },
      run: publishRecord("article"),
    },
  ),
  // article-own-pictures-v1 (#553): the Owner and the operator AI only.
  "article.picture_status": readOp(
    "How far each own picture of an Article's draft is on its way to readers.",
    {
      input: adminArticlePicturesInputSchema,
      output: { ai: adminArticlePicturesDataSchema },
      run: readArticlePictures,
      untrusted: ["/data/pictures/*/mediaId"],
      example: { id: 7 },
    },
  ),
  "article.prepare_pictures": reversibleOp(
    "Ask again for an Article draft's own pictures; a draft save does it by itself.",
    "state_idempotent",
    {
      completion: picturePreparation,
      input: adminArticlePicturesInputSchema,
      output: { ai: adminArticlePicturesDataSchema },
      run: prepareArticlePictures,
      target: onField("article", "id"),
      untrusted: ["/data/results/*/pictures/*/mediaId"],
      example: { id: 7 },
    },
  ),
  "article.withdraw": reversibleOp("Withdraw one Article.", "receipt", {
    ...publication("article"),
    run: withdrawRecord("article"),
  }),
  "article.restore": reversibleOp(
    "Restore an Article version.",
    "receipt",
    restoration("article"),
  ),
  "article.duplicate": irreversibleOp(
    "Copy an Article under a new identity.",
    "receipt",
  ),
  "collection.save": reversibleOp("Create or edit one collection.", "receipt", {
    ...onRecord("collection"),
    risesWhen: "the save binds an identity not yet bound",
    ...bindingIdentities(newIdentitiesOfCollectionSave, {
      contentIssues: contentIssuesOf("article-collections"),
    }),
    input: adminCollectionSaveInputSchema,
    run: saveCollection,
    example: { id: 7, expected, content: { title: "Synthetic title" } },
  }),
  "collection.publish": reversibleOp("Publish one collection.", "receipt", {
    ...publication("collection"),
    run: publishRecord("collection"),
  }),
  "collection.withdraw": reversibleOp("Withdraw one collection.", "receipt", {
    ...publication("collection"),
    run: withdrawRecord("collection"),
  }),
  "collection.restore": reversibleOp(
    "Restore a collection version.",
    "receipt",
    restoration("collection"),
  ),
  "collection.duplicate": irreversibleOp(
    "Copy a collection under a new identity.",
    "receipt",
  ),
  "media.register_existing": reversibleOp(
    "Register bytes already stored under a media id.",
    "state_idempotent",
    {
      risesWhen: "the media id is not yet registered",
      ...bindingIdentities(newIdentitiesOfMediaRegistration),
      input: adminMediaRegisterInputSchema,
      run: answerMediaRegistration,
      target: onField("media", "mediaId"),
      untrusted: ["/data/results/*/mediaId"],
      example: {
        mediaId: "synthetic-media",
        catalogId: "synthetic-catalog",
        objectKey: "catalog/synthetic.png",
        sha256: example.digest,
        mimeType: "image/png",
        filesize: 1024,
        width: 3,
        height: 2,
        alt: "Synthetic original",
      },
    },
  ),
  "media.update_metadata": reversibleOp(
    "Edit a media row's alt, or an Article picture's credit, source and rights.",
    "cas_read_back",
    {
      input: adminMediaUpdateInputSchema,
      run: updateMediaMetadata,
      target: onField("media", "id"),
      untrusted: [
        "/data/results/*/title",
        "/data/results/*/mediaId",
        "/data/results/*/catalogId",
      ],
      example: {
        id: 7,
        alt: "Synthetic original",
        expected: { fingerprint: example.digest },
      },
    },
  ),
  // catalog-intake-upload-v1 (#454): the Owner and the operator AI only.
  "relation.create": reversibleOp(
    "Relate two Catalog records; an identical stored one is returned.",
    "state_idempotent",
    {
      input: adminRelationCreateInputSchema,
      output: { ai: adminRelationEchoSchema },
      run: createRelation,
      target: () => ({ type: "relation" }),
      untrusted: [...RELATION_ECHO_UNTRUSTED],
      example: {
        source: "synthetic-part",
        type: "part-of",
        target: "synthetic-whole",
      },
    },
  ),
  "relation.delete": irreversibleOp(
    "Delete one relation by its id; its note is lost.",
    "state_idempotent",
    {
      input: adminRelationDeleteInputSchema,
      output: { ai: adminRelationEchoSchema },
      run: deleteRelation,
      target: onField("relation", "id"),
      untrusted: [...RELATION_ECHO_UNTRUSTED],
      previewHooks: {
        stampSource: "none",
        consequences: () => ["relation_deleted_permanently"],
        impact: relationDeleteImpact,
      },
      example: {
        id: 7,
        expected: {
          source: "synthetic-part",
          type: "part-of",
          target: "synthetic-whole",
        },
      },
    },
  ),
  // catalog-intake-upload-v1 (#454): the Catalog ingest path, for the Owner and the
  // operator AI only. The bytes go from the caller's machine straight to storage.
  "media.ingest_start": reversibleOp(
    "Get one signed staging PUT for an image, or the image already registered.",
    "state_idempotent",
    {
      ...ingest,
      output: { ai: adminMediaIngestStartEchoSchema },
      run: startIngest,
    },
  ),
  "media.ingest_complete": irreversibleOp(
    "Register staged bytes under a new media id, read back from storage.",
    "state_idempotent",
    {
      ...ingest,
      output: { ai: adminMediaIngestCompleteEchoSchema },
      run: completeIngest,
      previewHooks: {
        stampSource: "none",
        // A new media id is bound to its bytes for good.
        consequences: () => ["identity_bound_permanently"],
      },
    },
  ),
  "media.ingest_abandon": reversibleOp(
    "Remove this credential's staged bytes for an intent.",
    "state_idempotent",
    {
      ...ingest,
      output: { ai: adminMediaIngestAbandonEchoSchema },
      run: abandonIngest,
      untrusted: [],
    },
  ),
  "media.ingest_verify": readOp(
    "Hash a registered image again where it is stored.",
    {
      gate: "catalog_ingest",
      input: adminMediaIngestVerifyInputSchema,
      output: { ai: adminMediaIngestVerifyDataSchema },
      run: verifyIngest,
      untrusted: INGEST_VERIFY_UNTRUSTED,
      example: { mediaId: "synthetic-media" },
    },
  ),
  "document.lock_takeover": reversibleOp(
    "Take over a lock, get the revision; the holder's unsaved edits are not kept.",
    "cas_read_back",
    {
      input: adminLockTakeoverInputSchema,
      output: { ai: adminLockTakeoverEchoSchema },
      run: takeOverLock,
      target: onLockedRecord,
      untrusted: ["/data/results/*/title"],
      example: {
        type: "catalog",
        id: 7,
        expected: {
          lockId: 3,
          holderUserId: 1,
          lastEditedAt: "2026-11-04T10:00:00.000Z",
        },
        reason: "Synthetic reason",
      },
    },
  ),
  "document.lock_release": reversibleOp(
    "Give back a lock this credential's account holds, after a takeover with no save.",
    "state_idempotent",
    {
      input: adminLockReleaseInputSchema,
      output: { ai: adminLockReleaseEchoSchema },
      run: releaseLock,
      target: onLockedRecord,
      example: { type: "catalog", id: 7 },
    },
  ),
  "catalog_search.status": readOp("Search index counts and stale rows."),
  "catalog_search.rebuild": reversibleOp(
    "Rebuild the Catalog search index per record.",
    "state_idempotent",
  ),
};
