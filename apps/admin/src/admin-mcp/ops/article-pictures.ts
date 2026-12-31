import {
  adminArticlePicturesDataSchema,
  adminArticlePicturesInputSchema,
  adminPublicationInputSchema,
} from "@moya/contracts/internal/admin-mcp";
import type {
  AdminArticlePicturesData,
  AdminPreviewIssue,
} from "@moya/contracts/internal/admin-mcp";
import type { PayloadRequest } from "payload";

import { actsAsOwner } from "../../editorial/access";
import { EditorialError } from "../../editorial/errors";
import {
  isMissingRecord,
  lockEditorialKey,
  withEditorialTransaction,
} from "../../editorial/transaction";
import { withEmptyGroups } from "../../editorial-content/exhibition";
import {
  articlePicturePlaces,
  articlePictureStatuses,
  requestArticlePictures,
} from "../../editorial-content/pictures";
import { failedEnvelope, okEnvelope } from "../envelope";
import { CMS_FAMILIES, readLatest, rowIdOf } from "../records";
import type { RecordDocument } from "../records";
import { contentIssuesOf } from "./content-check";
import type { AdminOpContext, AdminOpEntry } from "./define";
import { beforeOf } from "./saves";

/**
 * Pictures of an Article's own on Admin MCP (article-own-pictures-v1, #553). They are
 * uploaded with media.ingest_* under use "article", attached, replaced and removed by a
 * draft save, and published with their Article. These say how far each picture of a
 * draft is, and ask again for one that nothing asks for any more.
 */

const family = CMS_FAMILIES.article;

const picturesOf = async (
  req: PayloadRequest,
  latest: RecordDocument,
): Promise<AdminArticlePicturesData> => {
  const statuses = await articlePictureStatuses(req, latest);
  return adminArticlePicturesDataSchema.parse({
    id: latest.id,
    revision: latest.revision,
    ready: statuses.every(({ state }) => state === "ready"),
    pictures: statuses.map(({ path, id, mediaId, state }) => ({
      field: path.join("."),
      media: id,
      ...(mediaId === undefined ? {} : { mediaId }),
      state,
    })),
  });
};

/** A reviewer or an automation account reads NOT_FOUND, as every refused read does. */
export const readArticlePictures = async (
  raw: unknown,
  { req }: AdminOpContext,
) => {
  const { id } = adminArticlePicturesInputSchema.parse(raw);
  if (!actsAsOwner(req)) return failedEnvelope("NOT_FOUND");
  try {
    const row = await rowIdOf(req, family, id);
    return row === undefined
      ? failedEnvelope("NOT_FOUND")
      : okEnvelope(await picturesOf(req, await readLatest(req, family, row)), [
          "/data/pictures/*/mediaId",
        ]);
  } catch (error) {
    if (isMissingRecord(error)) return failedEnvelope("NOT_FOUND");
    throw error;
  }
};

/**
 * What a draft save does by itself, asked for by name: after a withdrawal, or once a
 * request has lapsed, the draft may still be the one to publish and nothing in it needs
 * a change. State idempotent: a picture already asked for, or already public, is left.
 */
export const prepareArticlePictures = async (
  raw: unknown,
  { req }: AdminOpContext,
) => {
  const { id } = adminArticlePicturesInputSchema.parse(raw);
  if (!actsAsOwner(req))
    throw new EditorialError("AUTHORIZATION_REQUIRED", 403);
  const row = await rowIdOf(req, family, id);
  if (row === undefined) throw new EditorialError("RECORD_UNAVAILABLE", 404);
  const latest = await withEditorialTransaction(req, async () => {
    await lockEditorialKey(req, `document:${row}`);
    const document = await readLatest(req, family, row);
    await requestArticlePictures(req, document);
    return document;
  });
  return okEnvelope(await picturesOf(req, latest));
};

const PREPARING =
  "Asked for. The worker renders and copies them, which takes some minutes. Read article.picture_status until ready is true, then publish. Repeating this call cannot make it faster.";

export const picturePreparation: AdminOpEntry["completion"] = {
  kind: "async",
  settle: async (_raw, result) => {
    const { id, ready } = result as AdminArticlePicturesData;
    return ready
      ? { ok: true, code: "OK" }
      : {
          ok: false,
          code: "QUEUED",
          state: "worker_sync",
          hint: PREPARING,
          next: {
            tool: "admin_read",
            args: { op: "article.picture_status", input: { id } },
          },
        };
  },
};

/** One place, one source; and each own picture is one, with its rights facts whole. */
const pictureIssuesOf = async (
  req: PayloadRequest,
  content: RecordDocument,
  { publishing }: { readonly publishing: boolean },
): Promise<readonly AdminPreviewIssue[]> => {
  const both = articlePicturePlaces(content)
    .filter((place) => place.both)
    .map(({ path }) => ({ path, code: "content_invalid" as const }));
  const statuses = await articlePictureStatuses(req, content);
  return [
    ...both,
    ...statuses.flatMap(({ path, state }): AdminPreviewIssue[] =>
      state === "invalid"
        ? [{ path, code: "content_invalid" }]
        : publishing && state !== "ready"
          ? [{ path, code: "picture_not_ready" }]
          : [],
    ),
  ];
};

const articleFieldIssues = contentIssuesOf("articles");

/** A draft save: the field rules, then the pictures the save would leave it with. */
export const articleSaveIssues = async (
  raw: unknown,
  context: AdminOpContext,
): Promise<readonly AdminPreviewIssue[]> => {
  const { id, content } = raw as {
    readonly id?: number | string;
    readonly content: RecordDocument;
  };
  const fields = await articleFieldIssues(
    { id, content: withEmptyGroups(content) },
    context,
  );
  if (fields.length > 0) return fields;
  const before =
    id === undefined ? undefined : await beforeOf(context, "articles", id);
  return pictureIssuesOf(
    context.req,
    { ...before, ...content },
    { publishing: false },
  );
};

/** A publish: every picture of the latest draft is one readers would see. */
export const articlePublishIssues = async (
  raw: unknown,
  context: AdminOpContext,
): Promise<readonly AdminPreviewIssue[]> => {
  const { id } = adminPublicationInputSchema.parse(raw);
  const { req } = context;
  try {
    const row = await rowIdOf(req, family, id);
    // No such record: the publish itself answers that.
    return row === undefined
      ? []
      : await pictureIssuesOf(req, await readLatest(req, family, row), {
          publishing: true,
        });
  } catch (error) {
    if (isMissingRecord(error)) return [];
    throw error;
  }
};
