import { discussionTables } from "./discussion-tables.js";
import {
  captureStaffSubject,
  captureStaffThread,
  recordStaffModeration,
} from "./staff-moderation-reporting.js";
import {
  enqueueNotification,
  validateMentionUsers,
} from "./notifications/source.js";
import {
  normalizeMentionText,
  createCatalogCommentReplyRequestSchema,
} from "@moya/contracts/schemas";
import {
  commentImagesSql,
  pinCommentImages,
  releaseCommentImages,
} from "./comment-images.js";
import { derivativeReadSql, mediaReadTarget } from "./publishing/media-read.js";
import { withinPublicPolicySql } from "./publishing/rendition-read.js";
import type {
  ArticleId,
  MentionReference,
  CommentImageInput,
  CommentImage,
} from "@moya/contracts";
import { markForAiOperator } from "@moya/contracts/internal/community-operator";
import { limitAiWrite } from "./ai-write-limit.js";
import { asCommunityOperationError } from "./availability.js";
import { createHash, randomUUID } from "node:crypto";
import {
  CommunityConflictError,
  CommunityNotFoundError,
  CommunityInputError,
} from "@moya/api";
import {
  discussionCommentSchema,
  discussionReplySchema,
  answerAwareTargetSchema as discussionTargetSchema,
  threadAnswerItemSchema,
  threadAnswerSchema,
  threadAnswerPreviewSchema,
  createThreadAnswerSchema,
  ownThreadAnswerSchema,
  ownCommentSchema,
} from "@moya/contracts/schemas";
import type { DiscussionPort, DiscussionQuery } from "@moya/api";
import type {
  AnswerAwareTarget as ContentIdentity,
  ThreadAnswerPreview,
  DiscussionReply,
} from "@moya/contracts";
import type { Pool, PoolClient, QueryResultRow } from "pg";

import {
  replyAudience,
  rootEligible,
  rootFrom,
  rootPublic,
  visibleDiscussionCountSql,
} from "./discussion-visibility.js";

const opaque = (prefix: string) =>
  `${prefix}-${randomUUID().replaceAll("-", "")}`;
const deletedText = "This comment has been deleted";
const pageMeta = (total: number, q: DiscussionQuery) => ({
  total,
  page: q.page,
  pageSize: q.pageSize,
  totalPages: Math.ceil(total / q.pageSize),
});
/** Effective work visibility for `$2`; reads also admit the author's own hidden-from-others work. */
const workVisible = (lock: boolean) =>
  `u.status='active' AND community.accounts_can_interact($2,w.author_id)
 AND (community.work_is_public(w)${lock ? "" : " OR (w.author_id=$2 AND w.deleted_at IS NULL AND w.trashed_at IS NULL AND w.operator_state='visible')"})`;
const likeCount = (
  alias: string,
) => `(SELECT count(*)::integer FROM community.comment_likes l JOIN community.public_users lu ON lu.id=l.user_id
 WHERE l.comment_id=${alias}.id AND lu.status='active' AND community.accounts_can_interact(l.user_id,${alias}.author_id))`;
const rootProjection = `c.id,c.author_id,u.display_name,u.studio_name,u.status AS author_status,c.text,c.created_at,c.body_deleted_at,c.moderation,${commentImagesSql("c")} AS images,
 CASE WHEN ${rootPublic} AND c.body_deleted_at IS NULL THEN ${likeCount("c")} ELSE 0 END AS like_count,
 EXISTS(SELECT 1 FROM community.comment_likes WHERE comment_id=c.id AND user_id=$3) AS liked`;
const replyFromFor = (roots: string) =>
  `FROM community.discussion_replies r JOIN community.discussion_roots c ON c.id=r.root_comment_id
 JOIN community.public_users u ON u.id=c.author_id JOIN community.public_users ru ON ru.id=r.author_id
 WHERE c.target_type=$1 AND c.catalog_id=$2 AND ${rootEligible} AND ${roots} AND ${replyAudience}`;
const replyFrom = replyFromFor("r.root_comment_id=$4");
/** The same audience rules over every root of a page (`$4` text[]). */
const groupedReplyFrom = replyFromFor("r.root_comment_id=ANY($4::text[])");
const replyVisible = `${rootPublic} AND r.moderation='visible' AND r.body_deleted_at IS NULL`;
const replyProjection = `r.id,r.author_id,ru.display_name,ru.studio_name,ru.status AS author_status,r.text,r.created_at,r.body_deleted_at,r.moderation,${commentImagesSql("r")} AS images,
 CASE WHEN ${rootPublic} AND r.moderation='visible' AND r.body_deleted_at IS NULL THEN ${likeCount("r")} ELSE 0 END AS like_count,
 EXISTS(SELECT 1 FROM community.comment_likes WHERE comment_id=r.id AND user_id=$3) AS liked,
 (SELECT json_strip_nulls(json_build_object('id',tu.id,'displayName',tu.display_name,'studioName',tu.studio_name,
  'deleted',CASE WHEN tu.status='deleted' THEN TRUE END)) FROM community.discussion_replies tr
 JOIN community.public_users tu ON tu.id=tr.author_id WHERE tr.id=r.reply_to_reply_id AND tr.author_deleted_at IS NULL
 AND community.accounts_can_interact($3,tu.id) AND (tr.moderation='visible' OR (tr.author_id=$3 AND tu.status='active'))) AS reply_to`;
interface ItemRow extends QueryResultRow {
  id: string;
  author_id: string;
  display_name: string;
  studio_name: string;
  author_status: string;
  text: string;
  images?: CommentImage[];
  created_at: Date;
  body_deleted_at: Date | null;
  moderation: string;
  like_count: number;
  liked: boolean;
  reply_to?: unknown;
}
/**
 * One discussion item. A deleted author's account (account-deletion-v1) keeps
 * the text under its anonymized name and is marked `deleted`, so no client
 * links to a profile; the reply-to author is marked the same way in SQL.
 */
const item = (r: ItemRow, answer = false): DiscussionReply =>
  (answer ? threadAnswerItemSchema : discussionReplySchema).parse({
    id: r.id,
    author: {
      id: r.author_id,
      displayName: r.display_name,
      studioName: r.studio_name,
      ...(r.author_status === "deleted" ? { deleted: true } : {}),
    },
    text: r.body_deleted_at ? deletedText : r.text,
    images: r.body_deleted_at ? [] : (r.images ?? []),
    createdAt: r.created_at.toISOString(),
    deleted: r.body_deleted_at !== null,
    likeCount: r.like_count,
    liked: r.body_deleted_at === null && r.like_count > 0 && r.liked,
    ...(r.reply_to ? { replyTo: r.reply_to } : {}),
  });

/** Shared persistence extension of the existing community comment adapter. */
export class PostgresDiscussionStore implements DiscussionPort {
  constructor(protected readonly pool: Pool) {}
  private async run<T>(
    write: boolean,
    fn: (db: PoolClient) => Promise<T>,
  ): Promise<T> {
    const db = await this.pool.connect().catch((error) => {
      throw asCommunityOperationError(error, "connect");
    });
    try {
      await db.query(
        write ? "BEGIN" : "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY",
      );
      const result = await fn(db);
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
   * Work discussions follow effective work visibility (community.work_is_public
   * with an active, unblocked author). Reads (`lock` false) also admit the
   * work's author on their own self-only or pending work outside the recycle
   * bin that no operator hid or removed; writes and likes
   * (`lock` true) never happen on a work others cannot see. Comment rows are
   * never rewritten by visibility changes.
   */
  private async workAllowed(
    db: PoolClient,
    target: ContentIdentity,
    viewer: string | null,
    lock = false,
  ): Promise<void> {
    if (target.type === "thread") {
      const result = await db.query(
        `SELECT 1 FROM community.threads WHERE id=$1 AND hidden_at IS NULL ${lock ? "FOR SHARE" : ""}`,
        [target.id],
      );
      if (result.rowCount !== 1) throw new CommunityNotFoundError();
      return;
    }
    if (target.type === "article")
      return this.articleAllowed(db, target.id, viewer, lock);
    if (target.type !== "work") return;
    const r = await db.query(
      `SELECT w.id FROM community.works w JOIN community.public_users u ON u.id=w.author_id WHERE w.id=$1 AND ${workVisible(lock)}${lock ? " FOR SHARE OF w" : ""}`,
      [target.id, viewer],
    );
    if (r.rowCount !== 1) throw new CommunityNotFoundError();
  }
  /**
   * Current authored publication and owner eligibility are checked inside the
   * discussion transaction. Writes share-lock the mutable document row, so
   * withdrawal/republication cannot pass admission and commit ahead of them.
   * Existing staff Articles remain admitted only when no authored id exists.
   */
  private async articleAllowed(
    db: PoolClient,
    id: string,
    viewer: string | null,
    lock: boolean,
  ): Promise<void> {
    const authored = await db.query<{ allowed: boolean }>(
      `SELECT (r.article_id IS NOT NULL AND a.status<>'withdrawn'
        AND u.status='active' AND community.accounts_can_interact($2,a.owner_id)) AS allowed
      FROM community.article_documents a
      LEFT JOIN community.article_revisions r ON r.article_id=a.id
        AND r.version=a.published_version AND r.owner_id=a.owner_id AND NOT a.reporting_hidden
      LEFT JOIN community.public_users u ON u.id=a.owner_id
      WHERE a.id=$1${lock ? " FOR SHARE OF a" : ""}`,
      [id, viewer],
    );
    if (authored.rowCount) {
      if (!authored.rows[0]?.allowed) throw new CommunityNotFoundError();
      return;
    }
    if (
      (
        await db.query(
          "SELECT article_id FROM public.article_entries WHERE article_id=$1",
          [id],
        )
      ).rowCount !== 1
    )
      throw new CommunityNotFoundError();
  }
  /** Retained own records hide unavailable Article targets in one page query. */
  private async allowedArticles(
    db: PoolClient,
    ids: readonly string[],
    viewer: string | null,
  ): Promise<Set<string>> {
    if (!ids.length) return new Set();
    const rows = await db.query<{ id: string }>(
      `SELECT a.article_id AS id FROM community.published_authored_articles a
      WHERE a.article_id=ANY($1::text[]) AND community.accounts_can_interact($2,a.owner_id)
      UNION SELECT s.article_id FROM public.article_entries s
      WHERE s.article_id=ANY($1::text[]) AND NOT EXISTS (
        SELECT 1 FROM community.article_documents a WHERE a.id=s.article_id)`,
      [[...new Set(ids)], viewer],
    );
    return new Set(rows.rows.map((row) => row.id));
  }
  /** The read-side `workAllowed` answer for every distinct work id in one statement. */
  private async allowedWorks(
    db: PoolClient,
    ids: readonly string[],
    viewer: string | null,
  ): Promise<Set<string>> {
    if (ids.length === 0) return new Set();
    const r = await db.query<{ id: string }>(
      `SELECT w.id FROM community.works w JOIN community.public_users u ON u.id=w.author_id WHERE w.id=ANY($1::text[]) AND ${workVisible(false)}`,
      [[...new Set(ids)], viewer],
    );
    return new Set(r.rows.map((row) => row.id));
  }
  /**
   * The embedded first page of replies and both reply totals for every root
   * of a listing: two grouped statements instead of three per root, under the
   * same audience rules (`groupedReplyFrom`) and the same reply order.
   */
  private async replyGroups(
    db: PoolClient,
    target: ContentIdentity,
    roots: readonly string[],
    viewer: string | null,
    pageSize: number,
  ): Promise<
    Map<
      string,
      { items: DiscussionReply[]; total: number; visibleTotal: number }
    >
  > {
    const groups = new Map<
      string,
      { items: DiscussionReply[]; total: number; visibleTotal: number }
    >();
    if (roots.length === 0) return groups;
    const args = [target.type, target.id, viewer, [...roots]];
    const group = (root: string) => {
      let g = groups.get(root);
      if (!g) {
        g = { items: [], total: 0, visibleTotal: 0 };
        groups.set(root, g);
      }
      return g;
    };
    const totals = await db.query<{
      root_id: string;
      total: string;
      visible_total: string;
    }>(
      `SELECT r.root_comment_id AS root_id,count(*) AS total,count(*) FILTER (WHERE ${replyVisible}) AS visible_total ${groupedReplyFrom} GROUP BY r.root_comment_id`,
      args,
    );
    for (const row of totals.rows) {
      const g = group(row.root_id);
      g.total = Number(row.total);
      g.visibleTotal = Number(row.visible_total);
    }
    const rows = await db.query<ItemRow & { root_id: string }>(
      `SELECT * FROM (SELECT ${replyProjection},r.root_comment_id AS root_id,row_number() OVER (PARTITION BY r.root_comment_id ORDER BY r.created_at,r.id) AS position ${groupedReplyFrom}) x
   WHERE position<=$5 ORDER BY root_id,created_at,id`,
      [...args, pageSize],
    );
    for (const row of rows.rows) group(row.root_id).items.push(item(row));
    return groups;
  }
  private async interactionLocks(
    db: PoolClient,
    target: ContentIdentity,
    actor: string,
    root?: string,
    reply?: string,
  ): Promise<void> {
    const people = (
      await db.query<{ id: string }>(
        `SELECT author_id AS id FROM community.works WHERE $1='work' AND id=$2
   UNION SELECT owner_id FROM community.article_documents WHERE $1='article' AND id=$2
   UNION SELECT author_id FROM community.discussion_roots WHERE id=$3
   UNION SELECT author_id FROM community.discussion_replies WHERE id=$4`,
        [target.type, target.id, root ?? null, reply ?? null],
      )
    ).rows.map((r) => r.id);
    for (const other of [...new Set(people)].sort()) {
      await db.query("SELECT pg_advisory_xact_lock(hashtextextended($1,0))", [
        [actor, other].sort().join(":"),
      ]);
      if (
        !(
          await db.query(
            "SELECT community.accounts_can_interact($1,$2) AS allowed",
            [actor, other],
          )
        ).rows[0]?.allowed
      )
        throw new CommunityNotFoundError();
    }
  }
  private async active(db: PoolClient, actor: string): Promise<void> {
    if (
      (
        await db.query(
          "SELECT id FROM community.public_users WHERE id=$1 AND status='active' FOR NO KEY UPDATE",
          [actor],
        )
      ).rowCount !== 1
    )
      throw new CommunityNotFoundError();
  }
  private async receipt<T>(
    db: PoolClient,
    actor: string,
    request: string,
    command: unknown,
    fn: () => Promise<T>,
    /** Told when the receipt answers, so nothing ran this time. */
    onReplay?: () => void,
  ): Promise<T> {
    await db.query("SELECT pg_advisory_xact_lock(hashtextextended($1,1))", [
      `${actor}:${request}`,
    ]);
    const fingerprint = createHash("sha256")
      .update(JSON.stringify(command))
      .digest("hex");
    const old = (
      await db.query<{ fingerprint: string; result: T }>(
        "SELECT fingerprint,result FROM community.discussion_command_receipts WHERE actor_label=$1 AND request_id=$2",
        [actor, request],
      )
    ).rows[0];
    if (old) {
      if (old.fingerprint !== fingerprint)
        throw new CommunityConflictError("Request identity was reused");
      onReplay?.();
      return old.result;
    }
    const result = await fn();
    // Columns are named so the row keeps its default created_at (migration
    // 20260916011000) and a later column never shifts this positional insert.
    await db.query(
      "INSERT INTO community.discussion_command_receipts(actor_label,request_id,fingerprint,result) VALUES($1,$2,$3,$4::jsonb)",
      [actor, request, fingerprint, JSON.stringify(result ?? null)],
    );
    return result;
  }
  private async authorAudit(
    db: PoolClient,
    actor: string,
    action: string,
    subject: string,
  ): Promise<void> {
    await db.query(
      "INSERT INTO community.author_events(id,actor_id,action,subject_id) VALUES($1,$2,$3,$4)",
      [opaque("author-event"), actor, action, subject],
    );
  }
  private async root(
    db: PoolClient,
    target: ContentIdentity,
    id: string,
    viewer: string | null,
    lock = false,
  ): Promise<void> {
    await this.workAllowed(db, target, viewer, lock);
    // Lock the real root before evaluating its audience, never a UNION view.
    if (lock)
      await db.query(
        `SELECT id FROM ${discussionTables(target.type).roots} WHERE id=$1 FOR UPDATE`,
        [id],
      );
    if (
      (
        await db.query(`SELECT c.id ${rootFrom} AND c.id=$4`, [
          target.type,
          target.id,
          viewer,
          id,
        ])
      ).rowCount !== 1
    )
      throw new CommunityNotFoundError();
  }
  private async replyPage(
    db: PoolClient,
    target: ContentIdentity,
    root: string,
    viewer: string | null,
    q: DiscussionQuery,
  ) {
    const args = [target.type, target.id, viewer, root];
    const total = Number(
      (await db.query(`SELECT count(*) AS n ${replyFrom}`, args)).rows[0]?.n ??
        0,
    );
    const rows = (
      await db.query<ItemRow>(
        `SELECT ${replyProjection} ${replyFrom} ORDER BY r.created_at,r.id LIMIT $5 OFFSET $6`,
        [...args, q.pageSize, (q.page - 1) * q.pageSize],
      )
    ).rows;
    const visibleTotal = Number(
      (
        await db.query(
          `SELECT count(*) AS n ${replyFrom} AND ${replyVisible}`,
          args,
        )
      ).rows[0]?.n ?? 0,
    );
    return {
      items: rows.map((row) => item(row)),
      ...pageMeta(total, q),
      visibleTotal,
    };
  }
  private async hotIds(
    db: PoolClient,
    target: ContentIdentity,
    viewer: string | null,
    q: DiscussionQuery,
  ): Promise<string[]> {
    if (q.pinned !== undefined) return [...q.pinned];
    const rows = await db.query<{ id: string }>(
      `SELECT c.id,${likeCount("c")} AS score ${rootFrom}
   AND ${rootPublic} AND c.body_deleted_at IS NULL AND ${likeCount("c")}>0 ORDER BY score DESC,c.created_at DESC,c.id DESC LIMIT 3`,
      [target.type, target.id, viewer],
    );
    return rows.rows.map((r) => r.id);
  }
  // One parameterised read for a whole page. The public count includes only
  // visible roots, independent of visible replies and of the older Works list.
  async threadAnswerPreviews(
    ids: readonly string[],
    viewer: string | null,
    anchor?: string,
  ): Promise<ReadonlyMap<string, ThreadAnswerPreview>> {
    if (!ids.length) return new Map();
    if (ids.length > 50) throw new CommunityInputError("Page too large");
    return this.run(false, async (db) => {
      const query = `WITH eligible AS (
        SELECT c.catalog_id AS thread, c.id,c.author_id,c.created_at,c.moderation,
          (${likeCount("c")}) AS likes
        FROM community.discussion_roots c
        JOIN community.public_users u ON u.id=c.author_id
        WHERE c.target_type='thread' AND c.catalog_id=ANY($1::text[]) AND ${rootEligible}
          AND c.body_deleted_at IS NULL AND c.moderation='visible'
          AND c.created_at<=LEAST(COALESCE($2::timestamptz,now()),now())
      ), ranked AS (
        SELECT *,row_number() OVER (PARTITION BY thread ORDER BY likes DESC,created_at DESC,id DESC) AS place
        FROM eligible
      )
      SELECT t.id AS thread,
        (SELECT COUNT(*)::integer FROM eligible WHERE thread=t.id) AS answer_count,
        (SELECT id FROM eligible WHERE thread=t.id AND author_id=$3 ORDER BY created_at DESC,id DESC LIMIT 1) AS own_id,
        ${rootProjection}
      FROM community.threads t
      LEFT JOIN ranked k ON k.thread=t.id AND k.place=1
      LEFT JOIN community.discussion_roots c ON c.id=k.id
      LEFT JOIN community.public_users u ON u.id=c.author_id
      WHERE t.id=ANY($1::text[]) AND t.hidden_at IS NULL`;
      const { rows } = await db.query<
        ItemRow & {
          thread: string;
          answer_count: number;
          own_id: string | null;
        }
      >(query, [ids, anchor ?? null, viewer]);
      return new Map(
        rows.map((r) => [
          r.thread,
          threadAnswerPreviewSchema.parse({
            answerCount: r.answer_count,
            ownAnswerId: r.own_id,
            leadingAnswer: r.id ? item(r, true) : null,
          }),
        ]),
      );
    });
  }

  async readDiscussion(
    target: ContentIdentity,
    viewer: string | null,
    q: DiscussionQuery,
  ) {
    return this.run(false, async (db) => {
      await this.workAllowed(db, target, viewer);
      const pinned = await this.hotIds(db, target, viewer, q),
        args = [target.type, target.id, viewer, pinned];
      const hot =
        q.pinned === undefined || (target.type === "thread" && q.page === 1)
          ? (
              await db.query<ItemRow>(
                `SELECT ${rootProjection} ${rootFrom} AND c.id=ANY($4::text[]) ORDER BY array_position($4::text[],c.id)`,
                args,
              )
            ).rows
          : [];
      const total = Number(
        (
          await db.query(
            `SELECT count(*) AS n ${rootFrom} AND c.id<>ALL($4::text[])`,
            args,
          )
        ).rows[0]?.n ?? 0,
      );
      const latest = (
        await db.query<ItemRow>(
          `SELECT ${rootProjection} ${rootFrom} AND c.id<>ALL($4::text[]) ORDER BY c.created_at DESC,c.id DESC LIMIT $5 OFFSET $6`,
          [...args, q.pageSize, (q.page - 1) * q.pageSize],
        )
      ).rows;
      const replies = await this.replyGroups(
        db,
        target,
        [...hot, ...latest].map((r) => r.id),
        viewer,
        3,
      );
      const attach = (r: ItemRow) => {
        const group = replies.get(r.id);
        return (
          target.type === "thread"
            ? threadAnswerSchema
            : discussionCommentSchema
        ).parse({
          ...item(r, target.type === "thread"),
          target,
          replies: group?.items ?? [],
          replyTotal: group?.visibleTotal ?? 0,
          replyPageTotal: group?.total ?? 0,
        });
      };
      const hotItems = hot.map(attach),
        items = latest.map(attach);
      const stats = pageMeta(total, q);
      if (target.type === "thread") {
        const answerTotal = Number(
          (
            await db.query(
              `SELECT count(*) AS n ${rootFrom} AND c.moderation='visible' AND c.body_deleted_at IS NULL`,
              [target.type, target.id, viewer],
            )
          ).rows[0]?.n ?? 0,
        );
        return {
          hot: hotItems.map((r) => threadAnswerSchema.parse(r)),
          items: items.map((r) => threadAnswerSchema.parse(r)),
          ...stats,
          visibleTotal: answerTotal,
        };
      }
      const visibleTotal = Number(
        (
          await db.query(visibleDiscussionCountSql, [
            target.type,
            target.id,
            viewer,
          ])
        ).rows[0]?.n ?? 0,
      );
      return {
        hot: hotItems.map((r) => discussionCommentSchema.parse(r)),
        items: items.map((r) => discussionCommentSchema.parse(r)),
        ...stats,
        visibleTotal,
      };
    });
  }
  async readDiscussionReplies(
    target: ContentIdentity,
    rootId: string,
    viewer: string | null,
    q: DiscussionQuery,
  ) {
    return this.run(false, async (db) => {
      await this.root(db, target, rootId, viewer);
      return this.replyPage(db, target, rootId, viewer, q);
    });
  }
  async submitDiscussion(
    target: ContentIdentity,
    actor: string,
    text: string,
    rootId?: string,
    replyTo?: string,
    mentions: readonly MentionReference[] = [],
    images: readonly CommentImageInput[] = [],
    requestId?: string,
  ) {
    text = normalizeMentionText(text);
    if (
      !(
        target.type === "thread" && !rootId
          ? createThreadAnswerSchema
          : createCatalogCommentReplyRequestSchema
      ).safeParse({
        text,
        mentions,
        images: [...images],
        ...(requestId ? { requestId } : {}),
        ...(replyTo ? { replyTo } : {}),
      }).success
    )
      throw new CommunityInputError("Invalid comment body");
    return this.run(true, async (db) => {
      await this.active(db, actor);
      const fingerprint = createHash("sha256")
        .update(
          JSON.stringify({
            action: "comment_images_submit",
            target,
            text,
            rootId: rootId ?? null,
            replyTo: replyTo ?? null,
            mentions,
            images,
          }),
        )
        .digest("hex");
      if (requestId) {
        await db.query("SELECT pg_advisory_xact_lock(hashtextextended($1,0))", [
          `${actor}:${requestId}`,
        ]);
        const old = (
          await db.query<{
            fingerprint: string;
            result: {
              id: string;
              rootId: string;
            };
          }>(
            "SELECT fingerprint,result FROM community.discussion_command_receipts WHERE actor_label=$1 AND request_id=$2",
            [actor, requestId],
          )
        ).rows[0];
        if (old) {
          if (old.fingerprint !== fingerprint)
            throw new CommunityConflictError(
              "Submission identity already used",
            );
          await this.workAllowed(db, target, actor, true);
          // A receipt establishes the command identity, never permission to replay
          // an obsolete body, author label or attachment projection.
          const current = await this.subject(db, old.result.id, false);
          if (current.thread_removed_at || current.author_deleted_at)
            throw new CommunityNotFoundError();
          const rows = rootId
            ? await db.query<ItemRow>(
                `SELECT ${replyProjection} ${replyFrom} AND r.id=$5 AND r.body_deleted_at IS NULL AND r.moderation<>'hidden' AND c.moderation<>'hidden'`,
                [target.type, target.id, actor, rootId, old.result.id],
              )
            : await db.query<ItemRow>(
                `SELECT ${rootProjection} ${rootFrom} AND c.id=$4 AND c.body_deleted_at IS NULL AND c.moderation<>'hidden'`,
                [target.type, target.id, actor, old.result.id],
              );
          const canonical = rows.rows[0];
          if (!canonical) throw new CommunityNotFoundError();
          return {
            id: old.result.id,
            rootId: old.result.rootId,
            item: item(canonical, target.type === "thread" && !rootId),
            awaitingApproval: canonical.moderation === "pending",
          };
        }
      }
      await validateMentionUsers(db, actor, text, mentions);
      await this.active(db, actor);
      await this.interactionLocks(db, target, actor, rootId, replyTo);
      await this.workAllowed(db, target, actor, true);
      // After replay, before any new pins or inserts. A closed question keeps
      // previous answers and allows replies, but cannot receive a new answer.
      if (target.type === "thread" && !rootId) {
        const row = await db.query(
          "SELECT 1 FROM community.threads WHERE id=$1 AND status='open' AND hidden_at IS NULL FOR SHARE",
          [target.id],
        );
        if (row.rowCount !== 1)
          throw new CommunityConflictError("thread_closed");
      }
      if (rootId) {
        await this.root(db, target, rootId, actor, true);
        if (
          replyTo &&
          (
            await db.query(
              `SELECT r.id ${replyFrom} AND r.id=$5 AND r.body_deleted_at IS NULL`,
              [target.type, target.id, actor, rootId, replyTo],
            )
          ).rowCount !== 1
        )
          throw new CommunityNotFoundError();
        const participants = (
          await db.query<{ author_id: string }>(
            "SELECT author_id FROM community.discussion_roots WHERE id=$1 UNION SELECT author_id FROM community.discussion_replies WHERE id=$2",
            [rootId, replyTo ?? null],
          )
        ).rows;
        for (const p of participants.sort((a, b) =>
          a.author_id.localeCompare(b.author_id),
        )) {
          await db.query(
            "SELECT pg_advisory_xact_lock(hashtextextended($1,0))",
            [[actor, p.author_id].sort().join(":")],
          );
          if (
            !(
              await db.query(
                "SELECT community.accounts_can_interact($1,$2) AS allowed",
                [actor, p.author_id],
              )
            ).rows[0]?.allowed
          )
            throw new CommunityNotFoundError();
        }
      }
      const policy = (
        await db.query(
          "SELECT policy FROM community.publication_setting WHERE id='publication' FOR SHARE",
        )
      ).rows[0]?.policy;
      const moderation =
          policy === "DIRECT_PUBLICATION" ? "visible" : "pending",
        id = opaque("comment");
      const tables = discussionTables(target.type);
      await pinCommentImages(db, actor, id, images);
      if (rootId)
        await db.query(
          `INSERT INTO ${tables.replies}(id,root_comment_id,author_id,text,moderation,reply_to_reply_id,was_public,mentions,image_refs) VALUES($1,$2,$3,$4,$5,$6,$7,$8::jsonb,$9::jsonb)`,
          [
            id,
            rootId,
            actor,
            text,
            moderation,
            replyTo ?? null,
            moderation === "visible",
            JSON.stringify(mentions),
            JSON.stringify(images),
          ],
        );
      else if (target.type === "thread")
        await db.query(
          "INSERT INTO community.thread_answers(id,thread_id,author_id,text,moderation,was_public,mentions,image_refs) VALUES($1,$2,$3,$4,$5,$6,$7::jsonb,$8::jsonb)",
          [
            id,
            target.id,
            actor,
            text,
            moderation,
            moderation === "visible",
            JSON.stringify(mentions),
            JSON.stringify(images),
          ],
        );
      else
        await db.query(
          "INSERT INTO community.catalog_comments(id,catalog_id,target_type,author_id,text,moderation,was_public,mentions,image_refs) VALUES($1,$2,$3,$4,$5,$6,$7,$8::jsonb,$9::jsonb)",
          [
            id,
            target.id,
            target.type,
            actor,
            text,
            moderation,
            moderation === "visible",
            JSON.stringify(mentions),
            JSON.stringify(images),
          ],
        );
      // The legacy notification target contract cannot represent Thread IDs.
      if (target.type !== "thread")
        await enqueueNotification(db, "comment", id, actor);
      await this.authorAudit(db, actor, "comment_sent", id);
      const author = (
        await db.query(
          "SELECT display_name,studio_name FROM community.public_users WHERE id=$1",
          [actor],
        )
      ).rows[0];
      const created = (
        await db.query(
          `SELECT created_at FROM ${rootId ? tables.replies : tables.roots} WHERE id=$1`,
          [id],
        )
      ).rows[0];
      const to = replyTo
        ? (
            await db.query(
              "SELECT u.id,u.display_name,u.studio_name,u.status FROM community.discussion_replies r JOIN community.public_users u ON u.id=r.author_id WHERE r.id=$1",
              [replyTo],
            )
          ).rows[0]
        : undefined;
      const resolvedImages =
        (
          await db.query<{ images: CommentImage[] }>(
            `SELECT ${commentImagesSql("s")} AS images FROM ${rootId ? tables.replies : tables.roots} s WHERE id=$1`,
            [id],
          )
        ).rows[0]?.images ?? [];
      const result = {
        id,
        rootId: rootId ?? id,
        awaitingApproval: moderation === "pending",
        item: (target.type === "thread" && !rootId
          ? threadAnswerItemSchema
          : discussionReplySchema
        ).parse({
          id,
          author: {
            id: actor,
            displayName: author?.display_name,
            studioName: author?.studio_name,
          },
          text,
          images: resolvedImages,
          createdAt: created?.created_at.toISOString(),
          likeCount: 0,
          liked: false,
          deleted: false,
          ...(to
            ? {
                replyTo: {
                  id: to.id,
                  displayName: to.display_name,
                  studioName: to.studio_name,
                  ...(to.status === "deleted" ? { deleted: true } : {}),
                },
              }
            : {}),
        }),
      };
      if (requestId)
        await db.query(
          "INSERT INTO community.discussion_command_receipts(actor_label,request_id,fingerprint,result) VALUES($1,$2,$3,$4::jsonb)",
          [
            actor,
            requestId,
            fingerprint,
            JSON.stringify({ id: result.id, rootId: result.rootId }),
          ],
        );
      return result;
    });
  }

  async resolveDiscussionImage(
    commentId: string,
    itemId: string,
    variant: "thumb" | "display" | "full",
    viewer: string | null,
    operator = false,
  ) {
    return this.run(false, async (db) => {
      const subjects = (
        await db.query<{
          root_id: string;
          target_type: ContentIdentity["type"];
          catalog_id: string;
          is_reply: boolean;
          subject_author_id: string;
        }>(
          `SELECT c.id AS root_id,c.target_type,c.catalog_id,FALSE AS is_reply,c.author_id AS subject_author_id FROM community.discussion_roots c WHERE c.id=$1
        UNION ALL SELECT c.id,c.target_type,c.catalog_id,TRUE,r.author_id FROM community.discussion_replies r JOIN community.discussion_roots c ON c.id=r.root_comment_id WHERE r.id=$1`,
          [commentId],
        )
      ).rows;
      if (subjects.length !== 1) return null;
      const subject = subjects[0]!;
      // Public media access ends on withdrawal/privacy even for an old owner
      // URL. The separate authenticated Owner review retains the same body
      // access as the existing moderation detail, including reversible removal.
      if (!operator) {
        const target = discussionTargetSchema.parse({
          type: subject.target_type,
          id: subject.catalog_id,
        });
        await this.workAllowed(db, target, null);
        if (viewer !== null) await this.workAllowed(db, target, viewer);
      }
      const audience = operator
        ? "($3::text IS NULL OR $3::text IS NOT NULL)"
        : `${rootEligible} AND c.moderation<>'hidden'${subject.is_reply ? ` AND ${replyAudience} AND r.moderation<>'hidden'` : ""}`;
      const alias = subject.is_reply ? "r" : "c";
      const allowed = (
        await db.query(
          `SELECT 1 FROM community.discussion_roots c JOIN community.public_users u ON u.id=c.author_id
        ${subject.is_reply ? "JOIN community.discussion_replies r ON r.root_comment_id=c.id JOIN community.public_users ru ON ru.id=r.author_id" : ""}
        WHERE c.target_type=$1 AND c.catalog_id=$2 AND ${alias}.id=$4 AND ${operator ? "TRUE" : "c.thread_removed_at IS NULL"} AND ${alias}.body_deleted_at IS NULL
        AND ${audience} AND EXISTS(SELECT 1 FROM jsonb_array_elements(${alias}.image_refs) v WHERE v->>'itemId'=$5)`,
          [subject.target_type, subject.catalog_id, viewer, commentId, itemId],
        )
      ).rowCount;
      if (!allowed) return null;
      return mediaReadTarget(
        (
          await db.query(
            `${derivativeReadSql} AND i.purpose='comment' AND i.owner_id=$4 AND i.kind='static' AND i.state='ready' AND i.cancelled_at IS NULL AND i.purged_at IS NULL AND d.content_type='image/webp' AND ${withinPublicPolicySql("d")}`,
            [itemId, variant, "base", subject.subject_author_id],
          )
        ).rows[0],
      );
    });
  }
  private async subject(db: PoolClient, id: string, lock = true) {
    const r = (
      await db.query<{
        id: string;
        root_id: string;
        author_id: string;
        target_type: ContentIdentity["type"];
        catalog_id: string;
        thread_removed_at: Date | null;
        author_deleted_at: Date | null;
        body_deleted_at: Date | null;
      }>(
        `SELECT c.id,c.id AS root_id,c.author_id,c.target_type,c.catalog_id,c.thread_removed_at,c.author_deleted_at,c.body_deleted_at FROM community.discussion_roots c WHERE c.id=$1
   UNION ALL SELECT r.id,c.id,r.author_id,c.target_type,c.catalog_id,c.thread_removed_at,COALESCE(r.author_deleted_at,c.author_deleted_at) AS author_deleted_at,r.body_deleted_at FROM community.discussion_replies r JOIN community.discussion_roots c ON c.id=r.root_comment_id WHERE r.id=$1`,
        [id],
      )
    ).rows[0];
    if (!r) throw new CommunityNotFoundError();
    if (lock)
      await db.query(
        `SELECT id FROM ${discussionTables(r.target_type).roots} WHERE id=$1 FOR UPDATE`,
        [r.root_id],
      );
    const current = (
      await db.query<{
        thread_removed_at: Date | null;
        author_deleted_at: Date | null;
        body_deleted_at: Date | null;
      }>(
        r.id === r.root_id
          ? "SELECT thread_removed_at,author_deleted_at,body_deleted_at FROM community.discussion_roots WHERE id=$1"
          : "SELECT c.thread_removed_at,COALESCE(r.author_deleted_at,c.author_deleted_at) AS author_deleted_at,r.body_deleted_at FROM community.discussion_replies r JOIN community.discussion_roots c ON c.id=r.root_comment_id WHERE r.id=$1",
        [r.id],
      )
    ).rows[0];
    if (!current || current.thread_removed_at)
      throw new CommunityNotFoundError();
    return {
      ...r,
      thread_removed_at: current.thread_removed_at,
      author_deleted_at: current.author_deleted_at,
      body_deleted_at: current.body_deleted_at,
    };
  }
  async discussionTarget(id: string): Promise<ContentIdentity> {
    return this.run(false, async (db) => {
      const s = await this.subject(db, id, false);
      if (s.author_deleted_at) throw new CommunityNotFoundError();
      return { type: s.target_type, id: s.catalog_id } as ContentIdentity;
    });
  }
  async setDiscussionLike(
    actor: string,
    id: string,
    enabled: boolean,
    request: string,
  ) {
    await this.run(true, async (db) => {
      await this.active(db, actor);
      // Article availability is current admission, including a receipt replay.
      // This identity lookup leaves existing Work/Catalog replay semantics intact.
      const articleSubject = (
        await db.query<{
          target_type: ContentIdentity["type"];
          catalog_id: string;
          root_id: string;
        }>(
          `SELECT target_type,catalog_id,id AS root_id FROM community.discussion_roots WHERE id=$1
          UNION ALL SELECT c.target_type,c.catalog_id,c.id FROM community.discussion_replies r
          JOIN community.discussion_roots c ON c.id=r.root_comment_id WHERE r.id=$1`,
          [id],
        )
      ).rows[0];
      if (articleSubject?.target_type === "thread") {
        await this.workAllowed(
          db,
          discussionTargetSchema.parse({
            type: "thread",
            id: articleSubject.catalog_id,
          }),
          actor,
          true,
        );
      }
      if (articleSubject?.target_type === "article") {
        const target: ContentIdentity = {
          type: "article",
          id: articleSubject.catalog_id as ArticleId,
        };
        await this.interactionLocks(
          db,
          target,
          actor,
          articleSubject.root_id,
          id === articleSubject.root_id ? undefined : id,
        );
        await this.articleAllowed(db, target.id, actor, true);
      }
      return this.receipt(
        db,
        actor,
        request,
        ["like", id, enabled],
        async () => {
          const s = await this.subject(db, id, false);
          if (s.author_deleted_at) throw new CommunityNotFoundError();
          const target = {
            type: s.target_type,
            id: s.catalog_id,
          } as ContentIdentity;
          await this.interactionLocks(
            db,
            target,
            actor,
            s.root_id,
            s.id === s.root_id ? undefined : s.id,
          );
          await this.root(db, target, s.root_id, actor, true);
          await db.query(
            "SELECT pg_advisory_xact_lock(hashtextextended($1,0))",
            [[actor, s.author_id].sort().join(":")],
          );
          const eligible =
            s.id === s.root_id
              ? await db.query(
                  `SELECT c.id ${rootFrom} AND c.id=$4 AND ${rootPublic} AND c.body_deleted_at IS NULL`,
                  [target.type, target.id, actor, id],
                )
              : await db.query(
                  `SELECT r.id ${replyFrom} AND r.id=$5 AND ${rootPublic} AND r.moderation='visible' AND r.body_deleted_at IS NULL`,
                  [target.type, target.id, actor, s.root_id, id],
                );
          if (eligible.rowCount !== 1) throw new CommunityNotFoundError();
          const changed = enabled
            ? await db.query(
                "INSERT INTO community.comment_likes(comment_id,user_id) VALUES($1,$2) ON CONFLICT DO NOTHING",
                [id, actor],
              )
            : await db.query(
                "DELETE FROM community.comment_likes WHERE comment_id=$1 AND user_id=$2",
                [id, actor],
              );
          if (changed.rowCount && target.type !== "thread")
            await enqueueNotification(db, "comment_like", id, actor);
          await this.authorAudit(
            db,
            actor,
            enabled ? "comment_liked" : "comment_unliked",
            id,
          );
        },
      );
    });
  }
  async deleteDiscussionBody(actor: string, id: string, request: string) {
    await this.run(true, async (db) => {
      await this.active(db, actor);
      return this.receipt(db, actor, request, ["delete_body", id], async () => {
        const s = await this.subject(db, id);
        if (s.author_id !== actor) throw new CommunityNotFoundError();
        if (s.author_deleted_at !== null || s.body_deleted_at !== null) return;
        const tables = discussionTables(s.target_type);
        const affectedIds: string[] = [];
        if (s.id === s.root_id) {
          await db.query(
            `UPDATE ${tables.roots}
             SET text=$2,
                 body_deleted_at=COALESCE(body_deleted_at,CURRENT_TIMESTAMP),
                 author_deleted_at=COALESCE(author_deleted_at,CURRENT_TIMESTAMP)
             WHERE id=$1`,
            [id, deletedText],
          );
          const replies = await db.query<{ id: string }>(
            `UPDATE ${tables.replies}
             SET text=$2,
                 body_deleted_at=COALESCE(body_deleted_at,CURRENT_TIMESTAMP),
                 author_deleted_at=COALESCE(author_deleted_at,CURRENT_TIMESTAMP)
             WHERE root_comment_id=$1 AND author_deleted_at IS NULL
             RETURNING id`,
            [id, deletedText],
          );
          affectedIds.push(id, ...replies.rows.map((row) => row.id));
        } else {
          const replies = await db.query<{ id: string }>(
            `WITH RECURSIVE cascade(id) AS (
               SELECT id
               FROM ${tables.replies}
               WHERE id=$1 AND root_comment_id=$2
               UNION
               SELECT r.id
               FROM ${tables.replies} r
               JOIN cascade c ON r.reply_to_reply_id=c.id
               WHERE r.root_comment_id=$2
             )
             UPDATE ${tables.replies} r
             SET text=$3,
                 body_deleted_at=COALESCE(r.body_deleted_at,CURRENT_TIMESTAMP),
                 author_deleted_at=COALESCE(r.author_deleted_at,CURRENT_TIMESTAMP)
             FROM cascade
             WHERE r.id=cascade.id AND r.author_deleted_at IS NULL
             RETURNING r.id`,
            [id, s.root_id, deletedText],
          );
          affectedIds.push(...replies.rows.map((row) => row.id));
        }
        if (affectedIds.length)
          await releaseCommentImages(db, affectedIds, new Date());
        await this.authorAudit(db, actor, "comment_body_deleted", id);
      });
    });
  }
  private async operatorAudit(
    db: PoolClient,
    operator: string,
    id: string,
    action: string,
    kind: string,
    detail: string,
  ) {
    await db.query(
      "INSERT INTO community.moderation_events(id,operator_label,action,subject_kind,subject_id,detail) VALUES($1,$2,$3,$4,$5,$6)",
      [opaque("moderation"), operator, action, kind, id, detail],
    );
  }
  async operatorDeleteBody(
    operator: string,
    id: string,
    request: string,
    reason?: string,
  ): Promise<"deleted" | "already_deleted" | "replayed"> {
    let replayed = false;
    const result = await this.run(true, async (db) => {
      await limitAiWrite(operator, (sql) => db.query(sql));
      return this.receipt<{ alreadyDeleted: true } | undefined>(
        db,
        `operator:${operator}`,
        request,
        ["delete_body", id, ...(reason === undefined ? [] : [reason])],
        async () => {
          const staff = await captureStaffSubject(
            db,
            { type: "comment", id },
            reason,
          );
          const s = await this.subject(db, id);
          if (staff) {
            const old = (
              await db.query<{ body_deleted_at: Date | null }>(
                `SELECT body_deleted_at FROM ${s.id === s.root_id ? discussionTables(s.target_type).roots : discussionTables(s.target_type).replies} WHERE id=$1`,
                [id],
              )
            ).rows[0];
            if (old?.body_deleted_at) return { alreadyDeleted: true };
            staff.snapshot = {
              rootId: s.root_id,
              authorId: s.author_id,
              post: { type: s.target_type, id: s.catalog_id },
              irreversible: true,
            };
            delete staff.restriction;
          }
          await db.query(
            `UPDATE ${s.id === s.root_id ? discussionTables(s.target_type).roots : discussionTables(s.target_type).replies} SET text=$2,body_deleted_at=COALESCE(body_deleted_at,CURRENT_TIMESTAMP) WHERE id=$1`,
            [id, deletedText],
          );
          await releaseCommentImages(db, [id], new Date());
          await this.operatorAudit(
            db,
            operator,
            id,
            "delete_body",
            s.id === s.root_id ? "comment" : "reply",
            "Body deleted; eligible replies retained",
          );
          await recordStaffModeration(
            db,
            staff,
            operator,
            "delete_body",
            new Date(),
            { kind: "irreversible" },
          );
          return undefined;
        },
        () => {
          replayed = true;
        },
      );
    });
    return result?.alreadyDeleted === true
      ? "already_deleted"
      : replayed
        ? "replayed"
        : "deleted";
  }
  async removeDiscussionThread(
    operator: string,
    rootId: string,
    request: string,
    expectedCount: number,
    reason?: string,
  ): Promise<{ removed: number }> {
    let replayed = false;
    const result = await this.run(true, async (db) => {
      await limitAiWrite(operator, (sql) => db.query(sql));
      return this.receipt(
        db,
        `operator:${operator}`,
        request,
        [
          "remove_thread",
          rootId,
          expectedCount,
          ...(reason === undefined ? [] : [reason]),
        ],
        async () => {
          const staff = await captureStaffThread(db, rootId, reason);
          const s = await this.subject(db, rootId);
          if (staff && s.thread_removed_at !== null)
            throw new CommunityConflictError("Thread is already removed");
          if (s.id !== s.root_id) throw new CommunityNotFoundError();
          const total =
            1 +
            Number(
              (
                await db.query(
                  "SELECT count(*) AS n FROM community.discussion_replies WHERE root_comment_id=$1",
                  [rootId],
                )
              ).rows[0]?.n ?? 0,
            );
          if (total !== expectedCount)
            throw new CommunityConflictError(
              `Thread now contains ${total} items; review the count before confirming`,
            );
          await db.query(
            `UPDATE ${discussionTables(s.target_type).roots} SET thread_removed_at=CURRENT_TIMESTAMP WHERE id=$1`,
            [rootId],
          );
          // Staff review may overturn thread removal. Keep every body's media
          // pins so restoration recovers the same ready images, even after grace.
          await this.operatorAudit(
            db,
            operator,
            rootId,
            "remove_thread",
            "comment",
            `Removed ${total} items`,
          );
          if (staff) {
            const authors = (
              await db.query<{ author_id: string }>(
                "SELECT $2::text AS author_id UNION SELECT author_id FROM community.discussion_replies WHERE root_comment_id=$1",
                [rootId, s.author_id],
              )
            ).rows;
            for (const author of authors)
              await recordStaffModeration(
                db,
                { ...staff, affectedUserId: author.author_id },
                operator,
                "remove_thread",
                new Date(),
              );
          }
          return { removed: total };
        },
        () => {
          replayed = true;
        },
      );
    });
    return replayed ? markForAiOperator(operator, result, "replayed") : result;
  }
  async ownComments(actor: string, q: DiscussionQuery) {
    return this.run(false, async (db) => {
      const own = `FROM (SELECT c.id,c.id AS root_id,c.author_id,c.text,c.created_at,c.body_deleted_at,c.author_deleted_at,c.target_type,c.catalog_id,c.thread_removed_at,c.author_id AS root_author,c.moderation AS root_moderation,${commentImagesSql("c")} AS images FROM community.discussion_roots c
   UNION ALL SELECT r.id,c.id,r.author_id,r.text,r.created_at,r.body_deleted_at,COALESCE(r.author_deleted_at,c.author_deleted_at),c.target_type,c.catalog_id,c.thread_removed_at,c.author_id,c.moderation,${commentImagesSql("r")} FROM community.discussion_replies r JOIN community.discussion_roots c ON c.id=r.root_comment_id) x
   WHERE x.author_id=$1 AND x.thread_removed_at IS NULL AND x.author_deleted_at IS NULL
     AND (x.target_type <> 'thread' OR (${q.includeAnswers ? "TRUE" : "FALSE"} AND EXISTS(
       SELECT 1 FROM community.threads t WHERE t.id=x.catalog_id AND t.hidden_at IS NULL)))`;
      const total = Number(
        (await db.query(`SELECT count(*) AS n ${own}`, [actor])).rows[0]?.n ??
          0,
      );
      const rows = (
        await db.query(
          `SELECT x.*, (root_moderation='visible' OR root_author=$1) AND community.accounts_can_interact($1,root_author) AND EXISTS(SELECT 1 FROM community.public_users WHERE id=root_author AND (root_moderation='visible' OR status='active')) AS context_available ${own} ORDER BY created_at DESC,id DESC LIMIT $2 OFFSET $3`,
          [actor, q.pageSize, (q.page - 1) * q.pageSize],
        )
      ).rows;
      // One statement answers work availability for the whole page; a work
      // the actor may not read leaves its retained record with a null target.
      const allowedWorks = await this.allowedWorks(
        db,
        rows.flatMap((r) =>
          r.context_available && r.target_type === "work" ? [r.catalog_id] : [],
        ),
        actor,
      );
      const allowedArticles = await this.allowedArticles(
        db,
        rows.flatMap((r) =>
          r.context_available && r.target_type === "article"
            ? [r.catalog_id]
            : [],
        ),
        actor,
      );
      const items = rows.map((r) => {
        const target: ContentIdentity | null =
          r.context_available &&
          (r.target_type !== "work" || allowedWorks.has(r.catalog_id)) &&
          (r.target_type !== "article" || allowedArticles.has(r.catalog_id))
            ? { type: r.target_type, id: r.catalog_id }
            : null;
        return (
          r.target_type === "thread" ? ownThreadAnswerSchema : ownCommentSchema
        ).parse({
          id: r.id,
          rootId: r.root_id,
          images: target === null || r.body_deleted_at ? [] : r.images,
          text: r.body_deleted_at ? deletedText : r.text,
          createdAt: r.created_at.toISOString(),
          deleted: !!r.body_deleted_at,
          target,
        });
      });
      return { items, ...pageMeta(total, q) };
    });
  }
  async locateDiscussion(
    target: ContentIdentity,
    id: string,
    viewer: string,
    q: DiscussionQuery,
  ) {
    return this.run(false, async (db) => {
      await this.workAllowed(db, target, viewer);
      const s = (
        await db.query<{ root_id: string }>(
          "SELECT id AS root_id FROM community.discussion_roots WHERE id=$1 UNION ALL SELECT root_comment_id FROM community.discussion_replies WHERE id=$1",
          [id],
        )
      ).rows[0];
      if (!s) throw new CommunityNotFoundError();
      await this.root(db, target, s.root_id, viewer);
      const pinned = await this.hotIds(db, target, viewer, q);
      const row = (
        await db.query<{ n: string }>(
          `SELECT n FROM (SELECT c.id,row_number() OVER(ORDER BY c.created_at DESC,c.id DESC) AS n ${rootFrom} AND c.id<>ALL($4::text[])) x WHERE id=$5`,
          [target.type, target.id, viewer, pinned, s.root_id],
        )
      ).rows[0];
      if (!row && !pinned.includes(s.root_id))
        throw new CommunityNotFoundError();
      let replyPage = 1;
      if (id !== s.root_id) {
        const reply = (
          await db.query<{ n: string }>(
            `SELECT n FROM (SELECT r.id,row_number() OVER(ORDER BY r.created_at,r.id) AS n ${replyFrom}) x WHERE id=$5`,
            [target.type, target.id, viewer, s.root_id, id],
          )
        ).rows[0];
        if (!reply) throw new CommunityNotFoundError();
        replyPage = Math.ceil(Number(reply.n) / q.pageSize);
      }
      return {
        rootId: s.root_id,
        page: row ? Math.ceil(Number(row.n) / q.pageSize) : 1,
        replyPage,
      };
    });
  }
}
