/**
 * Pictures of an Article's own (article-own-pictures-v1, #553): which ones an Article
 * shows, whether readers would see them, and the request that brings them there.
 *
 * A picture reaches readers through the Catalog image pipeline: the worker renders a
 * bounded set and copies it to the published store while something authorizes the copy.
 * For a picture that is a request, made when the Owner or the operator AI saves an
 * Article draft that shows it. An Article is published only once every picture it shows
 * has its complete public set, so a published page never waits for one. The request
 * ends when no published Article shows the picture any more, and the copy goes with it.
 */
import { createHash, randomUUID } from "node:crypto";

import {
  articlePictureFactsSchema,
  type ArticlePictureState,
} from "@moya/contracts/internal/editorial";
import { sql } from "@payloadcms/db-postgres";
import type { PayloadRequest } from "payload";

import { actsAsOwner, isAiOperator } from "../editorial/access";
import {
  readCatalogPublishedRenditions,
  readCatalogRecipePolicy,
} from "../editorial/catalog-delivery-backend";
import { relationshipID } from "../editorial/collections";
import { EditorialError } from "../editorial/errors";
import {
  editorialTransaction,
  lockEditorialKey,
} from "../editorial/transaction";
import {
  articlePictureFactsOf,
  articlePictureRefusal,
  isArticlePicture,
  isPictureAlt,
} from "../media/article-picture";
import {
  ARTICLE_PICTURE_DOCUMENT_BASE,
  publishedArticleShowsSql,
} from "../published/article-pictures";
import { catalogDirectPublishEnabled } from "../runtime-settings";

type Content = Readonly<Record<string, unknown>>;

/** A place in an Article that takes one picture, by the path a client sent it under. */
export interface ArticlePicturePlace {
  readonly path: readonly string[];
  /** The picture of the Article's own, by its media row. */
  readonly picture?: number;
  /** A Catalog record named there too: one place takes one or the other. */
  readonly both: boolean;
}

const rowOf = (value: unknown): number | undefined => {
  const id = relationshipID(value);
  if (id === undefined || id === "") return undefined;
  const row = Number(id);
  return Number.isSafeInteger(row) && row > 0 ? row : undefined;
};

/** The cover, then the sections in order; only the places that show an own picture. */
export const articlePicturePlaces = (
  content: Content,
): readonly ArticlePicturePlace[] => {
  const place = (
    path: readonly string[],
    image: unknown,
    catalog: unknown,
  ): readonly ArticlePicturePlace[] => {
    const picture = rowOf(image);
    return picture === undefined
      ? []
      : [{ path, picture, both: rowOf(catalog) !== undefined }];
  };
  return [
    ...place(["coverImage"], content.coverImage, content.coverCatalog),
    ...(Array.isArray(content.sections)
      ? (content.sections as Content[]).flatMap((section, index) =>
          place(
            ["sections", String(index), "image"],
            section?.image,
            section?.imageCatalog,
          ),
        )
      : []),
  ];
};

const picturesOf = (places: readonly ArticlePicturePlace[]): number[] =>
  [...new Set(places.flatMap(({ picture }) => picture ?? []))].sort(
    (a, b) => a - b,
  );

/** One place, one picture: an own one and a Catalog record's never stand together. */
export const assertOnePicturePerPlace = (content: Content): void => {
  const both = articlePicturePlaces(content).filter((place) => place.both);
  if (both.length > 0)
    throw articlePictureRefusal("ARTICLE_PICTURE_TWO_SOURCES", 422, [
      ...new Set(both.map(({ path }) => path[0]!)),
    ]);
};

/**
 * Attaching, replacing and removing a picture is the Owner's and the operator AI's.
 * Another writer may edit the text around the pictures and move sections and their
 * pictures about; an approved publication changes no content.
 */
export const assertMayChangePictures = (
  req: PayloadRequest,
  content: Content,
  previous: Content,
): void => {
  if (actsAsOwner(req)) return;
  const shown = (from: Content) => {
    const places = articlePicturePlaces(from);
    const under = (field: string) =>
      places
        .filter(({ path }) => path[0] === field)
        .map(({ picture }) => picture)
        .sort((a, b) => a! - b!)
        .join();
    return { coverImage: under("coverImage"), sections: under("sections") };
  };
  const before = shown(previous);
  const after = shown(content);
  const changed = (["coverImage", "sections"] as const).filter(
    (field) => before[field] !== after[field],
  );
  if (changed.length > 0)
    throw articlePictureRefusal("ARTICLE_PICTURE_OWNER_ONLY", 403, changed);
};

interface PictureRow {
  readonly id: number;
  readonly mediaId: string;
  readonly objectKey: string;
  readonly sha256: string;
}

/**
 * The rows that are pictures, each with its description and rights facts whole. Read
 * for the system: who may attach one is asked where the Article is written, and an
 * approved publication by automation shows what the Owner approved.
 */
const readPictures = async (
  req: PayloadRequest,
  ids: readonly number[],
): Promise<ReadonlyMap<number, PictureRow>> => {
  if (ids.length === 0) return new Map();
  const { docs } = await req.payload.find({
    collection: "media",
    depth: 0,
    limit: ids.length,
    overrideAccess: true,
    pagination: false,
    req,
    where: { id: { in: [...ids] } },
  });
  return new Map(
    docs
      .filter(
        (doc) =>
          isArticlePicture(doc) &&
          isPictureAlt(doc.alt) &&
          articlePictureFactsSchema.safeParse(
            articlePictureFactsOf(doc as unknown as Content),
          ).success,
      )
      .map((doc) => [
        doc.id,
        {
          id: doc.id,
          mediaId: doc.mediaId,
          objectKey: doc.objectKey,
          sha256: doc.sha256,
        },
      ]),
  );
};

/** SQL: the picture rows among `ids` whose public copy something authorizes now. */
const authorizedPictures = async (
  req: PayloadRequest,
  ids: readonly number[],
): Promise<ReadonlySet<number>> => {
  if (ids.length === 0) return new Set();
  const { drizzle } = req.payload.db as unknown as {
    drizzle: Awaited<ReturnType<typeof editorialTransaction>>;
  };
  const db = req.transactionID ? await editorialTransaction(req) : drizzle;
  const { rows } = await db.execute(sql`
    SELECT p.id FROM media p
    WHERE p.id IN ${ids}
      AND (${sql.raw(publishedArticleShowsSql("p.id"))} OR EXISTS (
        SELECT 1 FROM article_picture_requests r
        WHERE r.media_document_id = p.id AND (r.state = 'released'
          OR (r.state = 'release_requested' AND r.expires_at > now()))))`);
  return new Set(rows.map(({ id }) => Number(id)));
};

export interface ArticlePictureStatus {
  readonly path: readonly string[];
  readonly id: number;
  readonly mediaId?: string;
  readonly state: ArticlePictureState | "invalid";
}

/**
 * Each picture place and how far its picture is. `ready` needs both halves: the
 * complete public set, and something that keeps it public. A set a withdrawal has just
 * orphaned is still there for a minute, and must not read as ready.
 */
export const articlePictureStatuses = async (
  req: PayloadRequest,
  content: Content,
): Promise<readonly ArticlePictureStatus[]> => {
  const places = articlePicturePlaces(content);
  const ids = picturesOf(places);
  if (ids.length === 0) return [];
  const pictures = await readPictures(req, ids);
  const known = ids.flatMap((id) => pictures.get(id) ?? []);
  const authorized = await authorizedPictures(req, ids);
  let complete: ReadonlySet<string> | undefined;
  try {
    const answer =
      known.length === 0
        ? { media: [] }
        : await readCatalogPublishedRenditions(
            known.map(({ mediaId, objectKey, sha256 }) => ({
              mediaId: mediaId as never,
              objectKey,
              sourceSha256: sha256,
            })),
          );
    complete =
      answer === null
        ? undefined
        : new Set(
            answer.media
              .filter((item) => item.complete)
              .map(({ mediaId }) => String(mediaId)),
          );
  } catch (error) {
    if (!(error instanceof EditorialError)) throw error;
  }
  return places.map(({ path, picture }) => {
    const id = picture!;
    const row = pictures.get(id);
    return {
      path,
      id,
      ...(row === undefined ? {} : { mediaId: row.mediaId }),
      state:
        row === undefined
          ? "invalid"
          : !authorized.has(id)
            ? "not_requested"
            : complete === undefined
              ? "unavailable"
              : complete.has(row.mediaId)
                ? "ready"
                : "preparing",
    };
  });
};

/**
 * Publication: every picture is one, says who made it and where it came from, and is
 * already there for readers. The Development switch that publishes a Catalog ahead of
 * its images covers these too, and never an AI key.
 */
export const assertArticlePicturesPublishable = async (
  req: PayloadRequest,
  content: Content,
): Promise<void> => {
  const statuses = await articlePictureStatuses(req, content);
  const fields = (states: readonly ArticlePictureStatus["state"][]) => [
    ...new Set(
      statuses
        .filter(({ state }) => states.includes(state))
        .map(({ path }) => path[0]!),
    ),
  ];
  const invalid = fields(["invalid"]);
  if (invalid.length > 0)
    throw articlePictureRefusal("ARTICLE_PICTURE_INVALID", 422, invalid);
  if (catalogDirectPublishEnabled() && !isAiOperator(req)) return;
  const unknown = fields(["unavailable"]);
  if (unknown.length > 0)
    throw articlePictureRefusal(
      "ARTICLE_PICTURE_READINESS_UNAVAILABLE",
      503,
      unknown,
    );
  const waiting = fields(["preparing", "not_requested"]);
  if (waiting.length > 0)
    throw articlePictureRefusal("ARTICLE_PICTURE_NOT_READY", 409, waiting);
};

/** How long a public copy waits for its Article. Saving the draft again renews it. */
const REQUEST_DAYS = 7;
/** A request with less than this left is renewed, so a wait never ends in a lapse. */
const RENEW_HOURS = 48;

const documentKey = (id: number) =>
  `document:${ARTICLE_PICTURE_DOCUMENT_BASE + id}`;

/**
 * Asks for the public copies of an Article draft's pictures that nothing asks for yet.
 * Idempotent. Only the Owner and the operator AI ask, because a request is what lets a
 * copy leave the private store. Without a Backend to name the render recipes there is
 * nothing to ask of: the draft is saved, and the publication says what is missing.
 */
export const requestArticlePictures = async (
  req: PayloadRequest,
  content: Content,
): Promise<void> => {
  if (!actsAsOwner(req)) return;
  const pictures = await readPictures(
    req,
    picturesOf(articlePicturePlaces(content)),
  );
  if (pictures.size === 0) return;
  const db = await editorialTransaction(req);
  const { rows: waiting } = await db.execute(sql`
    SELECT p.id FROM media p
    WHERE p.id IN ${[...pictures.keys()]}
      AND NOT ${sql.raw(publishedArticleShowsSql("p.id"))}
    ORDER BY p.id`);
  if (waiting.length === 0) return;
  let recipe: string;
  try {
    const policy = await readCatalogRecipePolicy();
    if (policy === null) return;
    recipe = policy.recipeManifestSha256;
  } catch (error) {
    if (!(error instanceof EditorialError)) throw error;
    req.payload.logger.warn({ category: "ARTICLE_PICTURE_REQUEST_SKIPPED" });
    return;
  }
  // The worker takes a request of its own recipes alone, so one from before a release
  // that changed them asks for nothing any more.
  const asked = async (id: number) => {
    const { rows } = await db.execute(sql`
      SELECT 1 FROM article_picture_requests r
      WHERE r.media_document_id = ${id} AND r.state = 'release_requested'
        AND r.recipe_manifest_sha256 = ${recipe}
        AND r.expires_at > now() + make_interval(hours => ${RENEW_HOURS})`);
    return rows.length > 0;
  };
  for (const { id: waitingId } of waiting) {
    const id = Number(waitingId);
    if (await asked(id)) continue;
    // The worker holds this key while it copies the picture under a request that
    // stands, and another save holds it while it asks: either way it is being asked for.
    const { rows } = await db.execute(sql`
      SELECT pg_try_advisory_xact_lock(
        hashtextextended(${`moya-editorial:${documentKey(id)}`}, 0)) AS held`);
    if (rows[0]?.held !== true || (await asked(id))) continue;
    const { mediaId, objectKey, sha256 } = pictures.get(id)!;
    const manifest = createHash("sha256")
      .update(JSON.stringify([mediaId, objectKey, sha256]))
      .digest("hex");
    await db.execute(sql`
      UPDATE article_picture_requests
      SET state = 'superseded', state_version = state_version + 1,
        ended_at = now(), updated_at = now()
      WHERE media_document_id = ${id} AND state IN ('release_requested', 'released')`);
    await db.execute(sql`
      INSERT INTO article_picture_requests
        (id, media_document_id, requested_by, manifest_sha256, recipe_manifest_sha256, expires_at)
      VALUES (${randomUUID()}::uuid, ${id}, ${Number(req.user!.id)},
        ${manifest},
        ${recipe}, now() + make_interval(days => ${REQUEST_DAYS}))`);
  }
};

/**
 * After a publish or a withdrawal, in its transaction: a request whose picture readers
 * now see is released, and one whose picture no published Article shows any more ends,
 * so the worker takes the copy back. A picture two Articles show stays until both let
 * go. Under the key the worker's copy holds, as a Catalog withdrawal is.
 */
export const settleArticlePictures = async (
  req: PayloadRequest,
): Promise<void> => {
  const db = await editorialTransaction(req);
  const shown = sql.raw(publishedArticleShowsSql("r.media_document_id"));
  const due = sql`((r.state = 'release_requested' AND r.expires_at > now() AND ${shown})
    OR (r.state = 'released' AND NOT ${shown}))`;
  const { rows } = await db.execute(sql`
    SELECT r.media_document_id AS id FROM article_picture_requests r
    WHERE ${due} ORDER BY r.media_document_id`);
  for (const { id } of rows)
    await lockEditorialKey(req, documentKey(Number(id)));
  if (rows.length === 0) return;
  await db.execute(sql`
    UPDATE article_picture_requests r
    SET state = CASE r.state WHEN 'released' THEN 'withdrawn' ELSE 'released' END,
      ended_at = CASE r.state WHEN 'released' THEN now() END,
      state_version = r.state_version + 1, updated_at = now()
    WHERE ${due}`);
};
