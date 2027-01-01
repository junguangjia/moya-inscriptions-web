import {
  captureStaffArticle,
  captureStaffSubject,
  closeStaffRestrictions,
  recordStaffModeration,
  staffAuditCommand,
} from "./staff-moderation-reporting.js";
import {
  beginArticlePublicationSync,
  beginWorkPublicationSync,
  syncWorkHolds,
  type PublicationSyncOptions,
} from "./publishing/publication-sync.js";
import {
  effectiveFeatured,
  INHERITED_FEATURED_POSITION,
} from "./featured-content.js";
import { limitAiWrite } from "./ai-write-limit.js";
import { asCommunityOperationError } from "./availability.js";
import {
  operatorArticleColumns,
  operatorArticleFrom,
  operatorArticleOf,
  operatorArticleOrder,
  operatorArticleSubmitted,
} from "./operator-articles.js";
import type { OperatorArticleRow } from "./operator-articles.js";
import { OPERATOR_SOURCES, slotAfter } from "./operator-filters.js";
import {
  isSelfOnlyWorkSql,
  reportIsSelfOnlySql,
  workIsSelfOnlySql,
} from "./self-only.js";
import { createHash, randomUUID } from "node:crypto";
import {
  CommunityConflictError,
  CommunityIdempotencyConflictError,
  CommunityNotFoundError,
} from "@moya/api";
import type { CommunityContentOperatorPort, PublicUserStatus } from "@moya/api";
import {
  markForAiOperator,
  moderateArticleResultSchema,
  operatorArticleDetailSchema,
  operatorArticlePageSchema,
  operatorWorkSchema,
  operatorWorkPageSchema,
  featuredPageSchema,
  operatorUserAiPageSchema,
  operatorUserPageSchema,
} from "@moya/contracts/internal/community-operator";
import { articleAuthoringDocumentSchema } from "@moya/contracts/schemas";
import type {
  ModerateArticleCommand,
  ModerateArticleResult,
  OperatorArticleDetail,
  OperatorArticlePage,
  OperatorArticlesQuery,
  OperatorReadScope,
  OperatorWorksQuery,
  OperatorFeaturedQuery,
  OperatorUsersQuery,
  OperatorUserPage,
  RecommendUserCommand,
  ModeratedWork,
  OperatorWork,
  OperatorWorkPage,
  ModerateWorkCommand,
  FeaturedMutation,
  FeaturedSettingsMutation,
  FeaturedPage,
} from "@moya/contracts/internal/community-operator";
import type { Pool, PoolClient, QueryResultRow } from "pg";
interface WorkRow extends QueryResultRow {
  id: string;
  title: string;
  text: string;
  author_id: string;
  display_name: string;
  author_status: PublicUserStatus;
  operator_state: "visible" | "hidden" | "removed";
  deleted_at: Date | null;
  version: number;
  first_published_at: Date | null;
  public_revision_id: string | null;
  latest_submission: OperatorWork["latestSubmission"];
  publicly_visible: boolean;
  recommendation: OperatorWork["recommendation"];
}
const workProjection = `SELECT w.*,u.display_name,u.status AS author_status,
  json_build_object('enabled',COALESCE(f.enabled,fu.enabled,FALSE),
    'version',COALESCE(f.version,0),'position',COALESCE(f.position,${INHERITED_FEATURED_POSITION}::bigint),
    'source',CASE WHEN f.content_id IS NOT NULL THEN 'work' WHEN fu.enabled THEN 'user' ELSE 'none' END) AS recommendation,
  community.work_is_public(w) AND u.status='active' AS publicly_visible,
  (SELECT json_build_object('revisionId',r.id,'title',r.title,'disposition',r.disposition)
   FROM community.work_revisions r WHERE r.work_id=w.id
   AND r.disposition<>'not_required' AND w.deleted_at IS NULL
   ORDER BY r.sequence DESC LIMIT 1) AS latest_submission
  FROM community.works w JOIN community.public_users u ON u.id=w.author_id
  LEFT JOIN community.featured_content f ON f.content_type='work' AND f.content_id=w.id
  LEFT JOIN community.featured_users fu ON fu.user_id=w.author_id`;
const workDto = (w: WorkRow): OperatorWork =>
  operatorWorkSchema.parse({
    id: w.id,
    title: w.title,
    text: w.text,
    authorId: w.author_id,
    authorName: w.display_name,
    authorStatus: w.author_status,
    state: w.operator_state,
    authorDeleted: w.deleted_at !== null,
    version: w.version,
    firstPublishedAt: w.first_published_at?.toISOString() ?? null,
    latestSubmission: w.latest_submission,
    publicRevisionId: w.deleted_at === null ? w.public_revision_id : null,
    publiclyVisible: w.publicly_visible,
    recommendation: w.recommendation,
  });
/** Text this release cannot read answers as none, so its Article can still be hidden. */
const articleTextOf = (value: unknown) => {
  const document = articleAuthoringDocumentSchema.safeParse(value);
  return document.success ? document.data : null;
};
/** No title and no name: the stored receipt and audit row hold this as it stands. */
const moderatedArticle = (
  row: OperatorArticleRow,
  closedCases: readonly string[],
): ModerateArticleResult =>
  moderateArticleResultSchema.parse({
    id: row.id,
    state: row.state,
    version: row.version,
    publiclyVisible: row.publicly_visible,
    closedCases: [...closedCases],
  });
/** The canonical fingerprint of one operator command; the receipt is keyed by it. */
const commandFingerprint = (
  action: string,
  target: { type: string; id: string } | null,
  input: unknown,
): string =>
  createHash("sha256")
    .update(JSON.stringify([action, target, input]))
    .digest("hex");

export class PostgresCommunityContentOperatorAdapter implements CommunityContentOperatorPort {
  constructor(
    private readonly pool: Pool,
    private readonly options: {
      readonly publication?: PublicationSyncOptions;
    } = {},
  ) {}
  private async transaction<T>(
    run: (db: PoolClient) => Promise<T>,
    read = false,
  ): Promise<T> {
    const db = await this.pool.connect().catch((error) => {
      throw asCommunityOperationError(error, "connect");
    });
    try {
      await db.query(
        read ? "BEGIN ISOLATION LEVEL REPEATABLE READ READ ONLY" : "BEGIN",
      );
      const result = await run(db);
      await db.query("COMMIT");
      return result;
    } catch (error) {
      await db.query("ROLLBACK").catch(() => undefined);
      throw asCommunityOperationError(error, "query");
    } finally {
      db.release();
    }
  }
  private mutate<T>(
    operator: string,
    requestId: string,
    action: string,
    target: { type: string; id: string } | null,
    input: unknown,
    /** `unchanged()` tells the audit that the command found nothing to change; the receipt is still kept. */
    change: (db: PoolClient, unchanged: () => void) => Promise<T>,
  ): Promise<T> {
    return this.transaction(async (db) => {
      await limitAiWrite(operator, (sql) => db.query(sql));
      await db.query(
        "SELECT pg_advisory_xact_lock(hashtextextended('phase4-content-operator',0))",
      );
      const fingerprint = commandFingerprint(action, target, input);
      const old = await db.query(
        "SELECT fingerprint,result FROM community.content_operator_receipts WHERE operator_label=$1 AND request_id=$2",
        [operator, requestId],
      );
      // The replay comes first, after the lock wait: returning a receipt
      // creates no effect, so a repeated identical command reads back what it
      // already committed instead of being reported as a conflict.
      if (old.rows[0]) {
        if (old.rows[0].fingerprint !== fingerprint)
          throw new CommunityIdempotencyConflictError(
            "Request identity already used",
          );
        if (old.rows[0].result?.permanentlyDeleted === true)
          throw new CommunityNotFoundError();
        return markForAiOperator(operator, old.rows[0].result as T, "replayed");
      }
      let audit = true;
      const result = await change(db, () => {
        audit = false;
      });
      if (audit)
        await db.query(
          "INSERT INTO community.content_operator_events(id,operator_label,action,content_type,content_id,detail) VALUES($1,$2,$3,$4,$5,$6)",
          [
            randomUUID(),
            operator,
            action,
            target?.type ?? null,
            target?.id ?? null,
            JSON.stringify({
              command: staffAuditCommand(action, input),
              result,
            }),
          ],
        );
      await db.query(
        "INSERT INTO community.content_operator_receipts(operator_label,request_id,fingerprint,result) VALUES($1,$2,$3,$4)",
        [operator, requestId, fingerprint, JSON.stringify(result)],
      );
      return audit
        ? result
        : markForAiOperator(operator, result, "alreadyInPlace");
    });
  }
  async readWorkTitle(id: string): Promise<string | null> {
    return (
      (
        await this.pool
          .query("SELECT title FROM community.works WHERE id=$1", [id])
          .catch((error) => {
            throw asCommunityOperationError(error, "query");
          })
      ).rows[0]?.title ?? null
    );
  }
  /**
   * Works newest first by first publication, else first submission. Search
   * covers the public text and, for a pending or never-public work, the text
   * of the author's current revision when it requested public visibility
   * (content operators already see in the submission queue); self-only
   * content stays unsearchable.
   */
  async readWorks(
    query: OperatorWorksQuery,
    scope?: OperatorReadScope,
  ): Promise<OperatorWorkPage> {
    const works = OPERATOR_SOURCES.works;
    const filters = works.values(query, scope);
    return this.transaction(async (db) => {
      const total = await db.query(
        `SELECT COUNT(*)::integer AS total ${works.from} ${works.where()}`,
        filters,
      );
      const rows = await db.query<WorkRow>(
        `${workProjection} ${works.where()} ORDER BY COALESCE(w.first_published_at,w.first_submitted_at,w.updated_at) DESC,w.id LIMIT ${slotAfter(filters, 1)} OFFSET ${slotAfter(filters, 2)}`,
        [...filters, query.pageSize, (query.page - 1) * query.pageSize],
      );
      return operatorWorkPageSchema.parse({
        items: rows.rows.map(workDto),
        total: total.rows[0].total,
        page: query.page,
        pageSize: query.pageSize,
      });
    }, true);
  }
  async readUsers(
    query: OperatorUsersQuery,
    scope?: OperatorReadScope,
  ): Promise<OperatorUserPage> {
    const withhold = scope?.withholdSelfOnly === true;
    const users = OPERATOR_SOURCES.users;
    return this.transaction(async (db) => {
      const args = users.values(query);
      const total = (
        await db.query(
          `SELECT COUNT(*)::integer AS total ${users.from} ${users.where()}`,
          args,
        )
      ).rows[0].total;
      // A report on a withheld work names its author only to the Owner, so a count
      // here cannot say which user that is.
      const counts = withhold
        ? `,(SELECT COUNT(*)::integer FROM community.catalog_comments c WHERE c.author_id=u.id AND NOT (c.target_type='work' AND ${workIsSelfOnlySql("c.catalog_id")}))
          +(SELECT COUNT(*)::integer FROM community.catalog_comment_replies r JOIN community.catalog_comments c ON c.id=r.root_comment_id WHERE r.author_id=u.id AND NOT (c.target_type='work' AND ${workIsSelfOnlySql("c.catalog_id")})) AS comment_count,
        (SELECT COUNT(*)::integer FROM community.report_cases rc WHERE rc.affected_user_id=u.id AND NOT ${reportIsSelfOnlySql("rc")}) AS report_count`
        : "";
      const rows = await db.query(
        `SELECT u.id,u.handle,u.display_name,u.bio,u.status,u.created_at,
        COALESCE(f.enabled,FALSE) AS recommended,COALESCE(f.version,0) AS recommendation_version,
        (SELECT COUNT(*)::integer FROM community.works w WHERE w.author_id=u.id AND w.deleted_at IS NULL
          AND NOT (${slotAfter(args, 3)}::boolean AND ${isSelfOnlyWorkSql("w")})
          AND EXISTS(SELECT 1 FROM community.work_revisions r WHERE r.work_id=w.id AND r.disposition<>'not_required')) AS submitted_works${counts}
        FROM community.public_users u LEFT JOIN community.featured_users f ON f.user_id=u.id ${users.where()}
        ORDER BY u.created_at DESC,u.id LIMIT ${slotAfter(args, 1)} OFFSET ${slotAfter(args, 2)}`,
        [...args, query.pageSize, (query.page - 1) * query.pageSize, withhold],
      );
      return (
        withhold ? operatorUserAiPageSchema : operatorUserPageSchema
      ).parse({
        items: rows.rows.map((r) => ({
          id: r.id,
          handle: r.handle,
          displayName: r.display_name,
          bio: r.bio,
          status: r.status,
          createdAt: r.created_at.toISOString(),
          submittedWorks: r.submitted_works,
          recommended: r.recommended,
          recommendationVersion: r.recommendation_version,
          ...(withhold
            ? { commentCount: r.comment_count, reportCount: r.report_count }
            : {}),
        })),
        total,
        page: query.page,
        pageSize: query.pageSize,
      });
    }, true);
  }
  recommendUser(
    operator: string,
    input: RecommendUserCommand,
  ): Promise<{ version: number }> {
    return this.mutate(
      operator,
      input.requestId,
      "user.recommendation",
      { type: "user", id: input.id },
      input,
      async (db) => {
        const user = (
          await db.query<{ status: PublicUserStatus }>(
            // FOR KEY SHARE waits for an account deletion in progress (its
            // row lock is FOR UPDATE), so an enable can never land after the
            // deletion disabled the row, yet the operator lock held here
            // never queues behind the user's own commands (FOR NO KEY UPDATE).
            "SELECT status FROM community.public_users WHERE id=$1 FOR KEY SHARE",
            [input.id],
          )
        ).rows[0];
        if (user === undefined) throw new CommunityNotFoundError();
        // A deleted account (account-deletion-v1) is never recommended again;
        // withdrawing an earlier recommendation stays possible.
        if (input.enabled && user.status === "deleted")
          throw new CommunityConflictError(
            "A deleted account is not recommended",
          );
        const row = (
          await db.query(
            "SELECT version FROM community.featured_users WHERE user_id=$1 FOR UPDATE",
            [input.id],
          )
        ).rows[0];
        if ((row?.version ?? 0) !== input.expectedVersion)
          throw new CommunityConflictError("User recommendation changed");
        const updated = await db.query(
          `INSERT INTO community.featured_users(user_id,enabled) VALUES($1,$2)
        ON CONFLICT(user_id) DO UPDATE SET enabled=EXCLUDED.enabled,version=community.featured_users.version+1 RETURNING version`,
          [input.id, input.enabled],
        );
        return { version: updated.rows[0].version };
      },
    );
  }
  async moderateWork(
    id: string,
    operator: string,
    input: ModerateWorkCommand,
  ): Promise<ModeratedWork> {
    return this.mutate<ModeratedWork>(
      operator,
      input.requestId,
      "work.moderate",
      { type: "work", id },
      input,
      async (db, unchanged) => {
        // Without a lock: whether there is a hide whose staff cases to close first.
        const hidden =
          input.state === "visible" &&
          (
            await db.query<{ at: Date }>(
              `SELECT statement_timestamp() AS at FROM community.works
               WHERE id=$1 AND operator_state<>'visible' AND deleted_at IS NULL`,
              [id],
            )
          ).rows[0];
        const closedCases = hidden
          ? await closeStaffRestrictions(
              db,
              "work",
              id,
              operator,
              input.reason,
              hidden.at,
            )
          : [];
        if (closedCases === null)
          throw new CommunityConflictError("Work changed");
        const staff = await captureStaffSubject(
          db,
          { type: "work", id },
          input.reason,
        );
        const before = (
          await db.query<WorkRow>(
            `${workProjection} WHERE w.id=$1 FOR UPDATE OF w`,
            [id],
          )
        ).rows[0];
        if (!before) throw new CommunityNotFoundError();
        if (before.deleted_at || before.version !== input.expectedVersion)
          throw new CommunityConflictError("Work changed or author deleted it");
        // Already in the requested state: no version bump and no audit event.
        if (before.operator_state === input.state) {
          // Closed for a hide someone else has lifted meanwhile: none of it commits.
          if (closedCases.length > 0)
            throw new CommunityConflictError("Work changed");
          unchanged();
          return workDto(before);
        }
        const at = (
          await db.query<{ at: Date }>("SELECT statement_timestamp() AS at")
        ).rows[0]!.at;
        const publicationSync = await beginWorkPublicationSync(
          db,
          id,
          this.options.publication,
        );
        const heldItems = await syncWorkHolds(
          db,
          id,
          input.state === "removed",
          at,
        );
        await db.query(
          "UPDATE community.works SET operator_state=$2,version=version+1,updated_at=statement_timestamp() WHERE id=$1",
          [id, input.state],
        );
        await publicationSync.finish(
          at,
          heldItems,
          input.state === "removed" ? "withdraw" : "publish",
        );
        // A restore that closed the hide's own cases has said so there.
        if (closedCases.length === 0)
          await recordStaffModeration(
            db,
            staff,
            operator,
            input.state === "visible" ? "restore" : "hide",
            at,
          );
        return {
          ...workDto(
            (await db.query<WorkRow>(`${workProjection} WHERE w.id=$1`, [id]))
              .rows[0]!,
          ),
          ...(closedCases.length === 0 ? {} : { closedCases }),
        };
      },
    );
  }
  /** Members' submitted Articles, newest first, by the filter their count answers to. */
  async readArticles(
    query: OperatorArticlesQuery,
  ): Promise<OperatorArticlePage> {
    const articles = OPERATOR_SOURCES.articles;
    const filters = articles.values(query);
    return this.transaction(async (db) => {
      const total = await db.query(
        `SELECT COUNT(*)::integer AS total ${articles.from} ${articles.where()}`,
        filters,
      );
      const rows = await db.query<OperatorArticleRow>(
        `SELECT ${operatorArticleColumns} ${articles.from} ${articles.where()}
         ORDER BY ${operatorArticleOrder} LIMIT ${slotAfter(filters, 1)} OFFSET ${slotAfter(filters, 2)}`,
        [...filters, query.pageSize, (query.page - 1) * query.pageSize],
      );
      return operatorArticlePageSchema.parse({
        items: rows.rows.map(operatorArticleOf),
        total: total.rows[0].total,
        page: query.page,
        pageSize: query.pageSize,
      });
    }, true);
  }
  /**
   * One submitted Article with the text it was submitted with, hidden or not. What its
   * author withdrew answers its facts alone, and what they are still writing is not here.
   */
  async readArticle(id: string): Promise<OperatorArticleDetail> {
    return this.transaction(async (db) => {
      const row = (
        await db.query<
          OperatorArticleRow & {
            fingerprint: string;
            cover_ref_id: string | null;
            document: unknown;
            candidate_fingerprint: string | null;
            candidate_title: string | null;
            candidate_document: unknown;
          }
        >(
          `SELECT ${operatorArticleColumns},r.fingerprint,r.cover_ref_id,r.document,
            p.fingerprint AS candidate_fingerprint,p.title AS candidate_title,p.document AS candidate_document
           ${operatorArticleFrom}
           LEFT JOIN community.article_revisions p ON p.article_id=a.id AND p.version=a.pending_version
           WHERE ${operatorArticleSubmitted} AND a.id=$1`,
          [id],
        )
      ).rows[0];
      if (!row) throw new CommunityNotFoundError();
      const restrictions = (
        await db.query<{ case_id: string; kind: string; created_at: Date }>(
          `SELECT d.case_id,c.kind,d.created_at FROM community.report_decisions d
           JOIN community.report_cases c ON c.id=d.case_id
           WHERE d.restriction_key='article:'||$1::text AND d.reversed_at IS NULL
           ORDER BY d.created_at,d.id`,
          [id],
        )
      ).rows;
      const readable = row.state !== "withdrawn";
      const waits = row.candidate_version !== null;
      const beside = waits && row.published_version !== null;
      return operatorArticleDetailSchema.parse({
        ...operatorArticleOf(row),
        documentOf: !readable
          ? null
          : row.published_version === null
            ? "candidate"
            : "public",
        fingerprint: readable ? row.fingerprint : null,
        coverRefId: readable ? row.cover_ref_id : null,
        document: readable ? articleTextOf(row.document) : null,
        candidateFingerprint: waits ? row.candidate_fingerprint : null,
        candidateTitle: beside ? row.candidate_title : null,
        candidateDocument: beside
          ? articleTextOf(row.candidate_document)
          : null,
        restrictions: restrictions.map((decision) => ({
          caseId: decision.case_id,
          kind: decision.kind,
          createdAt: decision.created_at.toISOString(),
        })),
      });
    }, true);
  }
  /**
   * Hides a public Article or brings it back, by the flag a report's decision on it
   * sets, so the public view, the discussion entry and the media follow it as they do
   * then. The author's draft, the revisions and the public pointer are never written.
   */
  async moderateArticle(
    id: string,
    operator: string,
    input: ModerateArticleCommand,
  ): Promise<ModerateArticleResult> {
    const hide = input.state === "hidden";
    return this.mutate(
      operator,
      input.requestId,
      "article.moderate",
      { type: "article", id },
      input,
      async (db, unchanged) => {
        const at = (
          await db.query<{ at: Date }>("SELECT statement_timestamp() AS at")
        ).rows[0]!.at;
        const read = async (lock = "") =>
          (
            await db.query<OperatorArticleRow>(
              `SELECT ${operatorArticleColumns} ${operatorArticleFrom}
               WHERE ${operatorArticleSubmitted} AND a.id=$1${lock}`,
              [id],
            )
          ).rows[0];
        // Without a lock: whose account to lock, and whether there are cases to close.
        const seen = await read();
        if (!seen) throw new CommunityNotFoundError();
        // The order an author's own write takes: the account, then its Article.
        await db.query(
          "SELECT id FROM community.public_users WHERE id=$1 FOR NO KEY UPDATE",
          [seen.owner_id],
        );
        const closedCases =
          !hide && seen.state === "hidden"
            ? await closeStaffRestrictions(
                db,
                "article",
                id,
                operator,
                input.reason,
                at,
              )
            : [];
        if (closedCases === null)
          throw new CommunityConflictError("Article changed");
        const staff = await captureStaffArticle(db, id, input.reason);
        const before = await read(" FOR UPDATE OF a");
        if (!before || before.version !== input.expectedVersion)
          throw new CommunityConflictError("Article changed");
        if (before.published_version === null)
          throw new CommunityConflictError("Article is not public");
        // Already in the requested state: no version step, case or message.
        if ((before.state === "hidden") === hide) {
          unchanged();
          return moderatedArticle(before, []);
        }
        const publicationSync = await beginArticlePublicationSync(
          db,
          id,
          this.options.publication,
        );
        await db.query(
          "UPDATE community.article_documents SET reporting_hidden=$2,version=version+1,updated_at=$3::timestamptz WHERE id=$1",
          [id, hide, at.toISOString()],
        );
        await publicationSync.finish(at);
        // A restore that closed the hide's own cases has said so there.
        if (closedCases.length === 0)
          await recordStaffModeration(
            db,
            staff,
            operator,
            hide ? "hide" : "restore",
            at,
          );
        return moderatedArticle((await read())!, closedCases);
      },
    );
  }
  async readFeatured(
    query: OperatorFeaturedQuery,
    scope?: OperatorReadScope,
  ): Promise<FeaturedPage> {
    return this.transaction(async (db) => {
      const from = `FROM effective_featured f LEFT JOIN catalog_discovery c ON f.content_type='catalog' AND c.catalog_id=f.content_id LEFT JOIN community.works w ON f.content_type='work' AND w.id=f.content_id LEFT JOIN community.public_users u ON u.id=w.author_id`;
      const eligible =
        "CASE WHEN f.content_type='catalog' THEN c.catalog_id IS NOT NULL ELSE w.id IS NOT NULL AND community.work_is_public(w) AND u.status='active' END";
      const where =
        " WHERE ($1='' OR position(lower($1) in lower(COALESCE(c.title,w.title,f.content_id)))>0)" +
        ` AND ($2::text='all' OR (f.enabled AND ${eligible}))` +
        (scope?.withholdSelfOnly === true
          ? ` AND NOT (f.content_type='work' AND ${isSelfOnlyWorkSql("w")} IS TRUE)`
          : "");
      const total = (
        await db.query(
          `WITH ${effectiveFeatured} SELECT COUNT(*)::integer AS total ${from}${where}`,
          [query.search, query.filter ?? "all"],
        )
      ).rows[0].total;
      const rows = await db.query(
        `WITH ${effectiveFeatured} SELECT f.*,COALESCE(c.title,w.title) AS title,${eligible} AS eligible ${from}${where} ORDER BY f.position,f.content_type,f.content_id LIMIT $3 OFFSET $4`,
        [
          query.search,
          query.filter ?? "all",
          query.pageSize,
          (query.page - 1) * query.pageSize,
        ],
      );
      const settings = (
        await db.query(
          "SELECT enabled_quantity,version FROM community.featured_settings WHERE id=TRUE",
        )
      ).rows[0];
      return featuredPageSchema.parse({
        items: rows.rows.map((r) => ({
          target: { type: r.content_type, id: r.content_id },
          title: r.title,
          eligible: r.eligible,
          enabled: r.enabled,
          position: Number(r.position),
          version: r.version,
        })),
        total,
        page: query.page,
        pageSize: query.pageSize,
        enabledQuantity:
          settings.enabled_quantity === null
            ? null
            : Number(settings.enabled_quantity),
        settingsVersion: settings.version,
      });
    }, true);
  }
  async setFeatured(
    operator: string,
    input: FeaturedMutation,
  ): Promise<{ version: number }> {
    return this.mutate(
      operator,
      input.requestId,
      "featured.set",
      input.target,
      input,
      async (db) => {
        const row = (
          await db.query(
            "SELECT version FROM community.featured_content WHERE content_type=$1 AND content_id=$2 FOR UPDATE",
            [input.target.type, input.target.id],
          )
        ).rows[0];
        if ((row?.version ?? 0) !== input.expectedVersion)
          throw new CommunityConflictError("Featured membership changed");
        if (!row) {
          const exists = await db.query(
            input.target.type === "catalog"
              ? "SELECT catalog_id FROM catalog_discovery WHERE catalog_id=$1"
              : "SELECT id FROM community.works WHERE id=$1",
            [input.target.id],
          );
          if (!exists.rows.length) throw new CommunityNotFoundError();
        }
        // Featuring is a public exposure: a work that is not effectively
        // public (self-only, pending first submission, trashed, hidden,
        // removed or by an inactive author) cannot be enabled.
        if (
          input.target.type === "work" &&
          input.enabled &&
          (
            await db.query(
              "SELECT 1 FROM community.works w JOIN community.public_users u ON u.id=w.author_id WHERE w.id=$1 AND community.work_is_public(w) AND u.status='active' FOR SHARE OF w",
              [input.target.id],
            )
          ).rowCount !== 1
        )
          throw new CommunityConflictError(
            "Only a public work can be featured",
          );
        const updated = await db.query(
          "INSERT INTO community.featured_content(content_type,content_id,enabled,position) VALUES($1,$2,$3,$4) ON CONFLICT(content_type,content_id) DO UPDATE SET enabled=EXCLUDED.enabled,position=EXCLUDED.position,version=community.featured_content.version+1 RETURNING version",
          [input.target.type, input.target.id, input.enabled, input.position],
        );
        return { version: updated.rows[0].version };
      },
    );
  }
  async setFeaturedQuantity(
    operator: string,
    input: FeaturedSettingsMutation,
  ): Promise<{ version: number }> {
    return this.mutate(
      operator,
      input.requestId,
      "featured.quantity",
      null,
      input,
      async (db) => {
        const row = (
          await db.query(
            "SELECT version FROM community.featured_settings WHERE id=TRUE FOR UPDATE",
          )
        ).rows[0];
        if (row.version !== input.expectedVersion)
          throw new CommunityConflictError("Featured settings changed");
        const updated = await db.query(
          "UPDATE community.featured_settings SET enabled_quantity=$1,version=version+1 WHERE id=TRUE RETURNING version",
          [input.enabledQuantity],
        );
        return { version: updated.rows[0].version };
      },
    );
  }
}
