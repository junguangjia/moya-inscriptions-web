import { enqueueNotification } from "./notifications/source.js";
import { publishedArticleItemSql } from "./article-authoring/published-media.js";
import { asCommunityOperationError } from "./availability.js";
import { createHash, randomUUID } from "node:crypto";
import { CommunityConflictError, CommunityNotFoundError } from "@moya/api";
import {
  PROFILE_MEDIA_RENDITION_ROLES,
  WORK_EXCERPT_MAXIMUM,
  authorBadgeSchema,
  authorWorkCardPageSchema,
  authorMediaSchema,
  authorProfileSchema,
  profileMediaFamilyOf,
  profileUpdateSchema,
} from "@moya/contracts/schemas";
import type {
  AuthorCommunityPort,
  AuthorListItem,
  AuthorPage,
  OwnedMediaInput,
  OwnedMediaRead,
} from "@moya/api";
import type {
  AuthorBadge,
  AuthorListQuery,
  AuthorMedia,
  AuthorProfile,
  AuthorWorkCard,
  AuthorWorkCardPage,
  AvatarUpdate,
  BackgroundUpdate,
  ContentIdentity,
  ContentRelationUpdate,
  GuestFavoriteMerge,
  PrivacyUpdate,
  ProfileMediaFamily,
  ProfileMediaRenditionRole,
  ProfileUpdate,
  RelationshipUpdate,
  UserWork,
} from "@moya/contracts";
import type { Pool, PoolClient, QueryResultRow } from "pg";

import {
  revisionCover,
  revisionCoverColumns,
  revisionCoverJoin,
  shownRevisionItemsSql,
  workExcerpt,
} from "./publishing/media-read.js";
import type {
  RevisionCover,
  RevisionCoverColumns,
} from "./publishing/media-read.js";
import {
  workAccessColumns,
  workAccessOf,
  workColumns,
  workDtos,
  workVisibleTo,
} from "./work-dto.js";
import type { WorkRow } from "./work-dto.js";

interface UserRow extends QueryResultRow {
  id: string;
  handle: string;
  display_name: string;
  studio_name: string;
  studio_name_suffix: string;
  bio: string;
  following_privacy: "public" | "private";
  followers_privacy: "public" | "private";
  favorites_privacy: "public" | "private";
  likes_privacy: "public" | "private";
  avatar_media_id: string | null;
  background_media_id: string | null;
}
const accessibleAuthor = `FROM community.public_users u
  WHERE u.id=$1 AND u.status='active' AND community.accounts_can_interact($2,u.id)`;
const visibleWork = `FROM community.works w JOIN community.public_users u ON u.id=w.author_id
  WHERE w.id=$1 AND ${workVisibleTo("$2")}`;

// Once the author is admitted, apply the profile total's rule to this one
// author in the same snapshot. Public revisions always have a publication
// date (works_public_revision_published), so visitors can use works_author_idx.
// Only the owner's page needs the submission-time fallback.
const authorWorksWhere = (owner: boolean) =>
  `w.author_id=$1 AND ${owner ? "w.deleted_at IS NULL AND w.trashed_at IS NULL" : "community.work_is_public(w)"}`;
const workOrder =
  "COALESCE(w.first_published_at,w.first_submitted_at) DESC NULLS LAST,w.id DESC";
const authorWorksPage = (owner: boolean) =>
  `FROM (
     SELECT w.id FROM community.works w WHERE ${authorWorksWhere(owner)}
     ORDER BY ${owner ? workOrder : "w.first_published_at DESC,w.id DESC"} LIMIT $2 OFFSET $3
   ) page JOIN community.works w ON w.id=page.id`;

type WorkAccessRow = Pick<
  WorkRow,
  "author_id" | "operator_state" | "is_public"
>;
interface WorkCardRow extends RevisionCoverColumns, WorkAccessRow {
  id: string;
  title: string;
  excerpt: string;
  first_published_at: Date | null;
  visibility: WorkRow["visibility"];
  same_revision: boolean;
  media_count: number;
}

// Legacy rows may predate normalization. Match JS trimStart before PostgreSQL
// cuts the excerpt by code point; workExcerpt trims the result after cutting.
const trimCharacters =
  "\t\n\v\f\r \u00a0\u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006\u2007\u2008\u2009\u200a\u2028\u2029\u202f\u205f\u3000\ufeff";
const workCardImage = ({ live, ...media }: RevisionCover) => ({ live, media });
const authorWorkCard = (
  row: WorkCardRow,
  viewer: string | null,
): AuthorWorkCard => {
  const { canEdit, available } = workAccessOf(row, viewer);
  const cover = row.media_count === 0 ? null : revisionCover(row);
  const excerpt = workExcerpt(row.excerpt);
  return {
    card: {
      target: { type: "work", id: row.id },
      aliases: [],
      kind: null,
      authorId: row.author_id,
      title: row.title.trim(),
      ...(excerpt === "" ? {} : { excerpt }),
      firstPublishedAt: row.first_published_at?.toISOString() ?? null,
      ...(cover ? workCardImage(cover) : { live: false, media: null }),
    },
    mediaCount: row.media_count,
    available,
    // An older revision may remain public while the author's edit is not.
    // Never infer permission to fetch that edit from the work's audience.
    ownerVersion: canEdit && (!row.is_public || !row.same_revision),
    ...(canEdit
      ? { visibility: row.visibility, publiclyVisible: row.is_public }
      : {}),
  };
};

const offset = (q: AuthorListQuery) => (q.page - 1) * q.pageSize;
const opaque = (prefix: string) =>
  `${prefix}-${randomUUID().replaceAll("-", "")}`;
const mediaDto = (r: {
  id: string;
  width: number;
  height: number;
}): AuthorMedia => ({
  id: r.id,
  width: r.width,
  height: r.height,
  src: `/api/community/media/${r.id}`,
});

/** A family's roles, ascending by size: the first, its anchor, is always rendered. */
const familyRoles = (family: ProfileMediaFamily): ProfileMediaRenditionRole[] =>
  PROFILE_MEDIA_RENDITION_ROLES.filter(
    (role) => profileMediaFamilyOf(role) === family,
  );

interface RenderedMediaRow {
  id: string;
  width: number;
  height: number;
  renditions:
    | { role: string; width: number; height: number; contentType: string }[]
    | null;
}

/**
 * The DTO of a profile image with its family's ready renditions, listed only
 * when the anchor is among them. A list the contract refuses is dropped with
 * one content-free log line, so a bad row never fails a profile read.
 */
const renderedMediaDto = (
  row: RenderedMediaRow,
  anchor: ProfileMediaRenditionRole,
): AuthorMedia => {
  const media = mediaDto(row);
  const rows = row.renditions ?? [];
  if (!rows.some((rendition) => rendition.role === anchor)) return media;
  const parsed = authorMediaSchema.safeParse({
    ...media,
    renditions: rows.map(({ role, width, height, contentType }) => ({
      src: `/api/community/media/${row.id}/${role}`,
      width,
      height,
      contentType,
    })),
  });
  if (parsed.success) return parsed.data;
  console.warn("[community-media] profile_rendition_fallback");
  return media;
};

export class PostgresAuthorCommunityAdapter implements AuthorCommunityPort {
  /**
   * `profileRenditions` (the Backend's MEDIA_PROFILE_RENDITIONS switch) adds
   * ready profile renditions to profile and people JSON; off, both stay byte
   * for byte what they were before (unified media pipeline increment 3a).
   */
  constructor(
    private readonly pool: Pool,
    private readonly options: { readonly profileRenditions?: boolean } = {},
  ) {}

  private async read<T>(
    run: (db: PoolClient) => Promise<T>,
    scope: "snapshot" | "statement" = "snapshot",
  ): Promise<T> {
    const db = await this.pool.connect().catch((error) => {
      throw asCommunityOperationError(error, "connect");
    });
    try {
      if (scope === "statement") return await run(db);
      await db.query("BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY");
      const result = await run(db);
      await db.query("COMMIT");
      return result;
    } catch (error) {
      if (scope === "snapshot")
        await db.query("ROLLBACK").catch(() => undefined);
      throw asCommunityOperationError(error, "query");
    } finally {
      db.release();
    }
  }

  /** Lock the actor before the receipt: retries and device concurrency serialize. */
  private async mutate<T>(
    actor: string,
    request: string,
    action: string,
    subject: string,
    input: unknown,
    run: (db: PoolClient) => Promise<T>,
  ): Promise<T> {
    const db = await this.pool.connect().catch((error) => {
      throw asCommunityOperationError(error, "connect");
    });
    try {
      await db.query("BEGIN");
      await this.active(db, actor, "actor");
      const fingerprint = createHash("sha256")
        .update(JSON.stringify([action, subject, input]))
        .digest("hex");
      const receipt = (
        await db.query<{ fingerprint: string; result: T }>(
          "SELECT fingerprint,result FROM community.author_command_receipts WHERE actor_id=$1 AND request_id=$2",
          [actor, request],
        )
      ).rows[0];
      if (receipt !== undefined) {
        if (receipt.fingerprint !== fingerprint)
          throw new CommunityConflictError(
            "Request identity was already used for different content",
          );
        await db.query("COMMIT");
        return receipt.result;
      }
      const result = await run(db);
      await db.query(
        "INSERT INTO community.author_events(id,actor_id,action,subject_id) VALUES($1,$2,$3,$4)",
        [opaque("author-event"), actor, action, subject],
      );
      await db.query(
        "INSERT INTO community.author_command_receipts(actor_id,request_id,fingerprint,result) VALUES($1,$2,$3,$4::jsonb)",
        [actor, request, fingerprint, JSON.stringify(result ?? null)],
      );
      await db.query("COMMIT");
      return result;
    } catch (error) {
      await db.query("ROLLBACK").catch(() => undefined);
      throw asCommunityOperationError(error, "query");
    } finally {
      db.release();
    }
  }

  /**
   * `lock` "actor" locks the actor's own row (FOR NO KEY UPDATE) so its
   * commands serialize. "target" reads another account after the pair lock
   * with FOR KEY SHARE, the lock the relation foreign keys take anyway
   * (account-deletion-v1): it waits for the FOR UPDATE row lock an account
   * deletion in progress holds and then sees the committed status; it never
   * conflicts with that account's own command lock, which is taken before
   * its pair lock, so two commands on one pair cannot deadlock.
   */
  private async active(
    db: PoolClient,
    id: string,
    lock?: "actor" | "target",
  ): Promise<void> {
    const r = await db.query(
      `SELECT id FROM community.public_users WHERE id=$1 AND status='active'${lock === "actor" ? " FOR NO KEY UPDATE" : lock === "target" ? " FOR KEY SHARE" : ""}`,
      [id],
    );
    if (r.rowCount !== 1) throw new CommunityNotFoundError();
  }
  /** `lock` reads the account as a command target (see `active`). */
  private async accessible(
    db: PoolClient,
    viewer: string | null,
    target: string,
    lock = false,
  ): Promise<UserRow> {
    const row = (
      await db.query<UserRow>(
        `SELECT u.* ${accessibleAuthor}${lock ? " FOR KEY SHARE" : ""}`,
        [target, viewer],
      )
    ).rows[0];
    if (!row) throw new CommunityNotFoundError();
    return row;
  }
  /**
   * The images of `ids` that are not erased, in order. With renditions on and
   * a `family`, an image whose family anchor is ready on a committed blob
   * also lists every ready role of that family, smallest first; otherwise the
   * DTO is the one before renditions. An anchor of an older recipe version
   * still counts until the sweep renders it again.
   */
  private async media(
    db: PoolClient,
    ids: string[],
    family: ProfileMediaFamily | null,
  ): Promise<AuthorMedia[]> {
    if (this.options.profileRenditions !== true || family === null) {
      const r = await db.query<{ id: string; width: number; height: number }>(
        "SELECT m.id,m.width,m.height FROM unnest($1::text[]) WITH ORDINALITY a(id,n) JOIN community.user_media m ON m.id=a.id WHERE m.deleted_at IS NULL ORDER BY a.n",
        [ids],
      );
      return r.rows.map(mediaDto);
    }
    const roles = familyRoles(family);
    const r = await db.query<RenderedMediaRow>(
      `SELECT m.id,m.width,m.height,f.renditions FROM unnest($1::text[]) WITH ORDINALITY a(id,n) JOIN community.user_media m ON m.id=a.id
      LEFT JOIN LATERAL (
        SELECT jsonb_agg(jsonb_build_object('role',r.role,'width',r.width,'height',r.height,'contentType',r.content_type) ORDER BY r.width,r.height,r.role) AS renditions
        FROM community.media_renditions r JOIN community.media_blobs b ON b.id=r.blob_id AND b.state='committed'
        WHERE r.user_media_id=m.id AND r.state='ready' AND r.role=ANY($2::text[])) f ON TRUE
      WHERE m.deleted_at IS NULL ORDER BY a.n`,
      [ids, roles],
    );
    return r.rows.map((row) => renderedMediaDto(row, roles[0]!));
  }
  private async ownedMedia(
    db: PoolClient,
    actor: string,
    ids: string[],
  ): Promise<void> {
    const r = await db.query(
      "SELECT id FROM community.user_media WHERE owner_id=$1 AND id=ANY($2::text[]) AND deleted_at IS NULL FOR SHARE",
      [actor, ids],
    );
    if (r.rowCount !== ids.length || new Set(ids).size !== ids.length)
      throw new CommunityNotFoundError("Media is unavailable to this author");
  }
  private async accessRow(
    db: PoolClient,
    id: string,
    viewer: string | null,
    lock = false,
  ): Promise<WorkAccessRow> {
    const row = (
      await db.query<WorkAccessRow>(
        `SELECT ${workAccessColumns} ${visibleWork}${lock ? " FOR SHARE OF w" : ""}`,
        [id, viewer],
      )
    ).rows[0];
    if (!row) throw new CommunityNotFoundError();
    return row;
  }

  /** No background, location, privacy settings or profile totals. */
  async readAuthorBadge(
    id: string,
    viewer: string | null,
  ): Promise<AuthorBadge> {
    // At most two independent statements, no snapshot: an avatar erased in
    // between just reads as null (as readWorkAccess).
    return this.read(async (db) => {
      const row = (
        await db.query<
          Pick<
            UserRow,
            "id" | "handle" | "display_name" | "studio_name" | "avatar_media_id"
          > & { following: boolean }
        >(
          `SELECT u.id,u.handle,u.display_name,u.studio_name,u.avatar_media_id,
            EXISTS (SELECT 1 FROM community.follows f
              WHERE f.follower_id=$2 AND f.followed_id=u.id) AS following
           ${accessibleAuthor}`,
          [id, viewer],
        )
      ).rows[0];
      if (!row) throw new CommunityNotFoundError();
      return authorBadgeSchema.parse({
        id: row.id,
        handle: row.handle,
        displayName: row.display_name,
        studioName: row.studio_name,
        avatar: await this.avatar(db, row.avatar_media_id),
        following: row.following,
      });
    }, "statement");
  }

  private async avatar(db: PoolClient, id: string | null) {
    return id ? ((await this.media(db, [id], "avatar"))[0] ?? null) : null;
  }

  async readProfile(id: string, viewer: string | null): Promise<AuthorProfile> {
    return this.read(async (db) => {
      const u = await this.accessible(db, viewer, id);
      const owner = viewer === id;
      const count = async (sql: string) =>
        Number(
          (await db.query<{ total: string }>(sql, [id])).rows[0]?.total ?? 0,
        );
      // Every total counts exactly what the corresponding list shows this
      // viewer, in this one snapshot. People: active accounts the viewer may
      // interact with (the listPeople rule; a suspended follower or one the
      // viewer blocked is neither listed nor counted). Relations: the
      // discovery collection rule; a Catalog relation counts only while the
      // record is still published, a work relation only while the work is
      // effectively public for this viewer. The relation rows themselves are
      // kept whatever their target's state.
      const peopleCount = async (list: "following" | "followers") =>
        Number(
          (
            await db.query<{ total: string }>(
              list === "following"
                ? "SELECT count(*) AS total FROM community.follows r JOIN community.public_users u ON u.id=r.followed_id WHERE r.follower_id=$1 AND u.status='active' AND community.accounts_can_interact($2,u.id)"
                : "SELECT count(*) AS total FROM community.follows r JOIN community.public_users u ON u.id=r.follower_id WHERE r.followed_id=$1 AND u.status='active' AND community.accounts_can_interact($2,u.id)",
              [id, viewer],
            )
          ).rows[0]?.total ?? 0,
        );
      const relationCount = async (relation: "favorite" | "like") =>
        Number(
          (
            await db.query<{ total: string }>(
              `SELECT count(*) AS total FROM community.content_relations r
              WHERE r.user_id=$1 AND r.relation=$2 AND (
                (r.content_type='catalog' AND EXISTS (SELECT 1 FROM catalog_discovery c WHERE c.catalog_id=r.content_id))
                OR (r.content_type='work' AND EXISTS (
                SELECT 1 FROM community.works w JOIN community.public_users wu ON wu.id=w.author_id
                WHERE w.id=r.content_id AND community.work_is_public(w) AND wu.status='active'
                  AND community.accounts_can_interact($3::text,w.author_id))))`,
              [id, relation, viewer],
            )
          ).rows[0]?.total ?? 0,
        );
      const following =
        viewer === null
          ? false
          : (
              await db.query(
                "SELECT 1 FROM community.follows WHERE follower_id=$1 AND followed_id=$2",
                [viewer, id],
              )
            ).rowCount === 1;
      const location =
        (
          await db.query<{ label: string }>(
            "SELECT label FROM community.profile_ip_locations WHERE user_id=$1",
            [id],
          )
        ).rows[0]?.label ?? null;
      return authorProfileSchema.parse({
        ipLocation: location,
        id,
        handle: u.handle,
        displayName: u.display_name,
        studioName: u.studio_name,
        studioNameSuffix: u.studio_name_suffix,
        bio: u.bio,
        avatar: await this.avatar(db, u.avatar_media_id),
        background: u.background_media_id
          ? ((await this.media(db, [u.background_media_id], "background"))[0] ??
            null)
          : null,
        isOwner: owner,
        following,
        privacy: {
          following: u.following_privacy,
          followers: u.followers_privacy,
          favorites: u.favorites_privacy,
          likes: u.likes_privacy,
        },
        totals: {
          works: await count(
            `SELECT count(*) AS total FROM community.works w WHERE ${authorWorksWhere(owner)}`,
          ),
          following:
            owner || u.following_privacy === "public"
              ? await peopleCount("following")
              : null,
          followers:
            owner || u.followers_privacy === "public"
              ? await peopleCount("followers")
              : null,
          favorites:
            owner || u.favorites_privacy === "public"
              ? await relationCount("favorite")
              : null,
          likes:
            owner || u.likes_privacy === "public"
              ? await relationCount("like")
              : null,
        },
        // Kept for older clients; always null since 2026-10-13.
        nextAvatarChangeAt: null,
      });
    });
  }
  async updateProfile(actor: string, input: ProfileUpdate): Promise<void> {
    input = profileUpdateSchema.parse(input);
    await this.mutate(
      actor,
      input.requestId,
      "profile.update",
      actor,
      input,
      async (db) => {
        await db.query(
          "UPDATE community.public_users SET display_name=$2,bio=$3,studio_name=CASE WHEN $4::text IS NULL THEN studio_name ELSE $4 END,studio_name_suffix=CASE WHEN $4::text IS NULL THEN studio_name_suffix ELSE $5 END,updated_at=CURRENT_TIMESTAMP WHERE id=$1",
          [
            actor,
            input.displayName,
            input.bio,
            input.studioName ?? null,
            input.studioNameSuffix ?? "",
          ],
        );
      },
    );
  }
  async updatePrivacy(actor: string, input: PrivacyUpdate): Promise<void> {
    await this.mutate(
      actor,
      input.requestId,
      "privacy.update",
      actor,
      input,
      async (db) => {
        const p = input.privacy;
        await db.query(
          "UPDATE community.public_users SET following_privacy=$2,followers_privacy=$3,favorites_privacy=$4,likes_privacy=$5,updated_at=CURRENT_TIMESTAMP WHERE id=$1",
          [actor, p.following, p.followers, p.favorites, p.likes],
        );
      },
    );
  }
  async updateBackground(
    actor: string,
    input: BackgroundUpdate,
  ): Promise<void> {
    await this.mutate(
      actor,
      input.requestId,
      "background.update",
      actor,
      input,
      async (db) => {
        if (input.mediaId !== null)
          await this.ownedMedia(db, actor, [input.mediaId]);
        await db.query(
          "UPDATE community.public_users SET background_media_id=$2,updated_at=CURRENT_TIMESTAMP WHERE id=$1",
          [actor, input.mediaId],
        );
      },
    );
  }
  async updateAvatar(
    actor: string,
    input: AvatarUpdate,
  ): Promise<{ nextChangeAt: string }> {
    return this.mutate(
      actor,
      input.requestId,
      "avatar.update",
      actor,
      input,
      async (db) => {
        await this.ownedMedia(db, actor, [input.mediaId]);
        // No daily limit since 2026-10-13. The date is still written, so an
        // older release reads current data; the reply carries this change's time.
        const row = (
          await db.query<{ changed_at: Date }>(
            `UPDATE community.public_users SET avatar_media_id=$2,
        avatar_changed_on=(statement_timestamp() AT TIME ZONE 'America/New_York')::date,updated_at=CURRENT_TIMESTAMP
        WHERE id=$1 RETURNING statement_timestamp() AS changed_at`,
            [actor, input.mediaId],
          )
        ).rows[0];
        if (!row) throw new CommunityNotFoundError();
        return { nextChangeAt: row.changed_at.toISOString() };
      },
    );
  }
  async saveMedia(input: OwnedMediaInput): Promise<AuthorMedia> {
    return this.mutate(
      input.ownerId,
      input.requestId ?? randomUUID(),
      "media.upload",
      input.ownerId,
      { sha256: input.sha256, width: input.width, height: input.height },
      async (db) => {
        await db.query(
          "INSERT INTO community.user_media(id,owner_id,mime_type,width,height,sha256,bytes) VALUES($1,$2,'image/png',$3,$4,$5,$6)",
          [
            input.id,
            input.ownerId,
            input.width,
            input.height,
            input.sha256,
            input.bytes,
          ],
        );
        return mediaDto(input);
      },
    );
  }
  /**
   * A user media PNG: the owner always; others for profile media, or while a
   * legacy item of it is in the public revision of an effectively public work
   * with its unedited form (edit key `base` without the cover crop). An edited
   * legacy item is shown only through its derivatives, so a rotation or crop
   * never leaves the uncut PNG readable under its old id; a cover crop alone
   * keeps it (the card uses the cover derivative, the work its PNG).
   * An authored Article exposes only ready, owner-matched base media retained
   * by its exact current public snapshot. Its envelope has no crop/edit fields.
   */
  async readMedia(
    id: string,
    viewer: string | null,
  ): Promise<OwnedMediaRead | null> {
    return this.read(async (db) => {
      const row = (
        await db.query<{ bytes: Buffer; width: number; height: number }>(
          `SELECT m.bytes,m.width,m.height FROM community.user_media m
        JOIN community.public_users u ON u.id=m.owner_id WHERE m.id=$1 AND u.status='active' AND m.deleted_at IS NULL
        AND community.accounts_can_interact($2,m.owner_id) AND (m.owner_id=$2 OR u.avatar_media_id=m.id OR u.background_media_id=m.id OR EXISTS (
          SELECT 1 FROM community.media_items i
          JOIN community.work_revision_items ri ON ri.item_id=i.id
          JOIN community.work_revisions r ON r.id=ri.revision_id
          JOIN community.works w ON w.id=r.work_id AND w.public_revision_id=r.id AND w.author_id=m.owner_id
          WHERE i.legacy_media_id=m.id AND i.owner_id=m.owner_id AND community.work_is_public(w)
            AND community.media_edit_key(ri.edit,NULL)='base') OR EXISTS (
          SELECT 1 FROM community.media_items i
          WHERE i.legacy_media_id=m.id AND i.owner_id=m.owner_id AND i.state='ready'
            AND ${publishedArticleItemSql("i.id", "$2", "i.owner_id")} ))`,
          [id, viewer],
        )
      ).rows[0];
      return row ?? null;
    });
  }

  async follow(actor: string, input: RelationshipUpdate): Promise<void> {
    if (actor === input.targetId)
      throw new CommunityConflictError("Cannot follow yourself");
    await this.mutate(
      actor,
      input.requestId,
      "follow",
      input.targetId,
      input,
      async (db) => {
        // Pair advisory lock prevents a concurrent block from racing a new follow.
        await this.lockPair(db, actor, input.targetId);
        // Read as a target: a follow that waited on the account's deletion is
        // refused instead of committing after it.
        await this.accessible(db, actor, input.targetId, true);
        if (input.enabled)
          await db.query(
            "INSERT INTO community.follows(follower_id,followed_id) VALUES($1,$2) ON CONFLICT DO NOTHING",
            [actor, input.targetId],
          );
        else
          await db.query(
            "DELETE FROM community.follows WHERE follower_id=$1 AND followed_id=$2",
            [actor, input.targetId],
          );
      },
    );
  }
  private async lockPair(db: PoolClient, a: string, b: string): Promise<void> {
    await db.query("SELECT pg_advisory_xact_lock(hashtextextended($1,0))", [
      [a, b].sort().join(":"),
    ]);
  }
  async block(actor: string, input: RelationshipUpdate): Promise<void> {
    if (actor === input.targetId)
      throw new CommunityConflictError("Cannot block yourself");
    await this.mutate(
      actor,
      input.requestId,
      "block",
      input.targetId,
      input,
      async (db) => {
        await this.lockPair(db, actor, input.targetId);
        // Both directions read the account as a target (see `active`), so a
        // block that waited on its deletion is refused.
        if (input.enabled) await this.active(db, input.targetId, "target");
        else {
          // A block set against an account that was later deleted stays in
          // force (account-deletion-v1 r3): it keeps the account's retained
          // comments hidden and could never be set again.
          const target = (
            await db.query<{ status: string }>(
              "SELECT status FROM community.public_users WHERE id=$1 FOR KEY SHARE",
              [input.targetId],
            )
          ).rows[0];
          if (target?.status === "deleted")
            throw new CommunityConflictError(
              "A block on a deleted account stays in force",
            );
        }
        if (input.enabled) {
          await db.query(
            "INSERT INTO community.blocks(blocker_id,blocked_id) VALUES($1,$2) ON CONFLICT DO NOTHING",
            [actor, input.targetId],
          );
          await db.query(
            "DELETE FROM community.follows WHERE (follower_id=$1 AND followed_id=$2) OR (follower_id=$2 AND followed_id=$1)",
            [actor, input.targetId],
          );
        } else
          await db.query(
            "DELETE FROM community.blocks WHERE blocker_id=$1 AND blocked_id=$2",
            [actor, input.targetId],
          );
      },
    );
  }
  async listPeople(
    id: string,
    viewer: string | null,
    list: "following" | "followers" | "blocks",
    q: AuthorListQuery,
  ): Promise<AuthorPage<AuthorListItem>> {
    return this.read(async (db) => {
      const u = await this.accessible(db, viewer, id);
      if (
        viewer !== id &&
        (list === "blocks" ||
          u[
            list === "following" ? "following_privacy" : "followers_privacy"
          ] !== "public")
      )
        throw new CommunityNotFoundError();
      const from =
        list === "blocks"
          ? "community.blocks r JOIN community.public_users u ON u.id=r.blocked_id WHERE r.blocker_id=$1"
          : list === "following"
            ? "community.follows r JOIN community.public_users u ON u.id=r.followed_id WHERE r.follower_id=$1"
            : "community.follows r JOIN community.public_users u ON u.id=r.follower_id WHERE r.followed_id=$1";
      // A deleted account stays blocked (account-deletion-v1 r3: its retained
      // comments stay hidden from the blocker) but is no longer listed or
      // counted; a suspended one is listed as before.
      const eligible = `${from}${list === "blocks" ? " AND u.status<>'deleted'" : " AND u.status='active' AND community.accounts_can_interact($2,u.id)"}`;
      const values = list === "blocks" ? [id] : [id, viewer];
      const total = Number(
        (
          await db.query<{ total: string }>(
            `SELECT count(*) AS total FROM ${eligible}`,
            values,
          )
        ).rows[0]?.total ?? 0,
      );
      const rows = (
        await db.query<UserRow>(
          `SELECT u.* FROM ${eligible} ORDER BY r.created_at DESC,u.id DESC LIMIT $${values.length + 1} OFFSET $${values.length + 2}`,
          [...values, q.pageSize, offset(q)],
        )
      ).rows;
      // One statement resolves every avatar of the page; rows keep their order.
      // Blocked accounts keep the original only: their renditions, like the
      // original, answer 404 to the blocker.
      const avatars = new Map(
        (
          await this.media(
            db,
            rows.flatMap((row) =>
              row.avatar_media_id ? [row.avatar_media_id] : [],
            ),
            list === "blocks" ? null : "avatar",
          )
        ).map((m) => [m.id, m] as const),
      );
      const items = rows.map((row) => ({
        id: row.id,
        handle: row.handle,
        displayName: row.display_name,
        studioName: row.studio_name,
        avatar: row.avatar_media_id
          ? (avatars.get(row.avatar_media_id) ?? null)
          : null,
      }));
      return { items, total, page: q.page, pageSize: q.pageSize };
    });
  }
  /** A single SELECT admits the viewer and supplies both interaction flags. */
  async readWorkAccess(
    id: string,
    viewer: string | null,
  ): Promise<Pick<UserWork, "available" | "canEdit">> {
    return this.read(
      async (db) => workAccessOf(await this.accessRow(db, id, viewer), viewer),
      "statement",
    );
  }

  async readWork(id: string, viewer: string | null): Promise<UserWork> {
    return this.read(async (db) => {
      const row = (
        await db.query<WorkRow>(`SELECT ${workColumns} ${visibleWork}`, [
          id,
          viewer,
        ])
      ).rows[0];
      if (!row) throw new CommunityNotFoundError();
      return (await workDtos(db, [row], viewer))[0]!;
    });
  }

  /** A missing or blocked author must differ from an empty page. */
  private async authorWorksTotal(
    db: PoolClient,
    id: string,
    viewer: string | null,
  ): Promise<number> {
    const row = (
      await db.query<{ total: string }>(
        `SELECT (SELECT count(*) FROM community.works w
          WHERE ${authorWorksWhere(id === viewer)}) AS total ${accessibleAuthor}`,
        [id, viewer],
      )
    ).rows[0];
    if (!row) throw new CommunityNotFoundError();
    return Number(row.total);
  }

  /** Per page, resolve the cover only, counting other shown items in SQL. */
  async listWorkCards(
    id: string,
    viewer: string | null,
    q: AuthorListQuery,
  ): Promise<AuthorWorkCardPage> {
    return this.read(async (db) => {
      const total = await this.authorWorksTotal(db, id, viewer);
      const owner = id === viewer;
      const rows =
        offset(q) >= total
          ? []
          : (
              await db.query<WorkCardRow>(
                `SELECT w.id,w.first_published_at,w.visibility,${workAccessColumns},
            w.author_revision_id IS NOT DISTINCT FROM w.public_revision_id AS same_revision,
            COALESCE(r.title,w.title) AS title,
            left(CASE WHEN r.origin='submission' THEN r.body
              ELSE ltrim(replace(replace(COALESCE(r.body,w.text),E'\\r\\n',E'\\n'),E'\\r',E'\\n'),$4)
              END,${WORK_EXCERPT_MAXIMUM}) AS excerpt,
            ${revisionCoverColumns("cov")},
            (SELECT count(*)::integer ${shownRevisionItemsSql("ri.revision_id=r.id")}) AS media_count
           ${authorWorksPage(owner)}
           LEFT JOIN community.work_revisions r ON r.id=${owner ? "w.author_revision_id" : "w.public_revision_id"}
           ${revisionCoverJoin("r", "cov")}
           ORDER BY ${workOrder}`,
                [id, q.pageSize, offset(q), trimCharacters],
              )
            ).rows;
      return authorWorkCardPageSchema.parse({
        items: rows.map((row) => authorWorkCard(row, viewer)),
        total,
        page: q.page,
        pageSize: q.pageSize,
      });
    });
  }

  async listWorks(
    id: string,
    viewer: string | null,
    q: AuthorListQuery,
  ): Promise<AuthorPage<UserWork>> {
    return this.read(async (db) => {
      const total = await this.authorWorksTotal(db, id, viewer);
      const rows =
        offset(q) >= total
          ? []
          : (
              await db.query<WorkRow>(
                `SELECT ${workColumns} ${authorWorksPage(id === viewer)}
           JOIN community.public_users u ON u.id=w.author_id ORDER BY ${workOrder}`,
                [id, q.pageSize, offset(q)],
              )
            ).rows;
      const items = await workDtos(db, rows, viewer);
      return {
        items,
        total,
        page: q.page,
        pageSize: q.pageSize,
      };
    });
  }
  async changeRelation(
    actor: string,
    relation: "favorite" | "like",
    input: ContentRelationUpdate,
  ): Promise<void> {
    await this.mutate(
      actor,
      input.requestId,
      relation,
      input.target.id,
      input,
      async (db) => {
        if (input.target.type === "work" && input.enabled) {
          // Relations are public interactions: never on a work others cannot see.
          const work = await this.accessRow(db, input.target.id, actor, true);
          if (!work.is_public) throw new CommunityNotFoundError();
          await this.lockPair(db, actor, work.author_id);
          await this.accessible(db, actor, work.author_id);
        }
        const changed = input.enabled
          ? await db.query(
              "INSERT INTO community.content_relations(user_id,content_type,content_id,relation) VALUES($1,$2,$3,$4) ON CONFLICT DO NOTHING",
              [actor, input.target.type, input.target.id, relation],
            )
          : await db.query(
              "DELETE FROM community.content_relations WHERE user_id=$1 AND content_type=$2 AND content_id=$3 AND relation=$4",
              [actor, input.target.type, input.target.id, relation],
            );
        if (
          changed.rowCount &&
          relation === "like" &&
          input.target.type === "work"
        )
          await enqueueNotification(db, "work_like", input.target.id, actor);
      },
    );
  }
  async mergeGuestFavorites(
    actor: string,
    input: GuestFavoriteMerge,
  ): Promise<{ acknowledged: readonly ContentIdentity[] }> {
    if (input.expectedAccountId !== actor)
      throw new CommunityConflictError("账户已变化，请重新确认收藏导入账户");
    return this.mutate(
      actor,
      input.requestId,
      "guest-favorites.merge",
      actor,
      input,
      async (db) => {
        const acknowledged: ContentIdentity[] = [];
        for (const target of input.items) {
          // Unavailable relations are retained without claiming public availability.
          await db.query(
            "INSERT INTO community.content_relations(user_id,content_type,content_id,relation) VALUES($1,$2,$3,'favorite') ON CONFLICT DO NOTHING",
            [actor, target.type, target.id],
          );
          acknowledged.push(target);
        }
        return { acknowledged };
      },
    );
  }
}
