import { discussionTables, moderationTable } from "./discussion-tables.js";
import { randomUUID } from "node:crypto";
import {
  CommunityConflictError,
  CommunityInputError,
  CommunityNamedConflictError,
} from "@moya/api";
import { HELD_BY_REPORT } from "@moya/contracts/internal/community-operator";
import type {
  CommunityReportAction,
  CommunityReportTarget,
} from "@moya/contracts";
import type { QueryResultRow } from "pg";

export interface StaffReportingDb {
  query<Row extends QueryResultRow = QueryResultRow>(
    sql: string,
    values?: unknown[],
  ): Promise<{ rows: Row[] }>;
}
export type StaffReversal =
  | { kind: "informational" }
  | { kind: "restriction" }
  | { kind: "irreversible" }
  | {
      kind: "work_submission";
      workId: string;
      revisionId: string;
      contentSha256: string;
      revisionVersion: number;
      workVersion: number;
      authorRevisionId: string;
      visibility: string;
      publicRevisionId: string | null;
    }
  | {
      kind: "article_submission";
      articleId: string;
      candidateVersion: number;
      fingerprint: string;
      documentVersion: number;
      publicVersion: number | null;
    };
export interface StaffCapture {
  target: CommunityReportTarget;
  affectedUserId: string;
  canonicalPath: string;
  snapshot: Record<string, unknown>;
  reason: string;
  restriction?: {
    key: string;
    kind:
      | "comment"
      | "reply"
      | "user_status"
      | "work"
      | "comment_thread"
      | "article";
    table: string;
    column: string;
    prior: unknown;
    revision: string;
  };
}
export const staffModerationReason = (
  reason: string | undefined,
): string | null => {
  if (reason === undefined || reason.trim() === "") return null;
  const value = reason.trim();
  if (value.length > 2000)
    throw new CommunityInputError("Moderation reason is too long");
  return value;
};
/** Reason has its bounded canonical case retention; legacy audits keep identity/state only. */
export function staffAuditCommand(action: string, input: unknown): unknown {
  if (
    ![
      "work.moderate",
      "publishing.submission.moderate",
      "article.submission.moderate",
      "article.moderate",
    ].includes(action) ||
    typeof input !== "object" ||
    input === null ||
    Array.isArray(input)
  )
    return input;
  return Object.fromEntries(
    Object.entries(input).filter(([key]) => key !== "reason"),
  );
}
const opaque = (prefix: string) =>
  `${prefix}-${randomUUID().replaceAll("-", "")}`;
const pathFor = (type: string, id: string) =>
  type === "work"
    ? `/?workId=${encodeURIComponent(id)}#detail`
    : type === "catalog"
      ? `/?catalogId=${encodeURIComponent(id)}#detail`
      : type === "user"
        ? `/?authorId=${encodeURIComponent(id)}#profile`
        : `/?topic=${encodeURIComponent(id)}`;
/** Called before the native row lock, using the report path's same advisory order. */
export async function captureStaffSubject(
  db: StaffReportingDb,
  target: { type: "work" | "user" | "comment"; id: string },
  reason: string | undefined,
): Promise<StaffCapture | null> {
  const text = staffModerationReason(reason);
  if (text === null) return null;
  let kind: "work" | "user_status" | "comment" | "reply";
  let table: string;
  if (target.type === "comment") {
    // Resolve the lock key and its physical relation in a single lookup per
    // subject. The relation name comes only from the fixed table mapping.
    const located = (
      await db.query<{ kind: "comment" | "reply"; answer: boolean }>(
        `SELECT 'comment'::text AS kind, false AS answer FROM community.catalog_comments WHERE id=$1
         UNION ALL SELECT 'reply', false FROM community.catalog_comment_replies WHERE id=$1
         UNION ALL SELECT 'comment', true FROM community.thread_answers WHERE id=$1
         UNION ALL SELECT 'reply', true FROM community.thread_answer_replies WHERE id=$1`,
        [target.id],
      )
    ).rows[0];
    if (!located) return null;
    kind = located.kind;
    const tables = discussionTables(located.answer ? "thread" : "catalog");
    table = kind === "comment" ? tables.roots : tables.replies;
  } else {
    kind = target.type === "work" ? "work" : "user_status";
    table = kind === "work" ? "community.works" : "community.public_users";
  }
  const key = `${kind}:${target.id}`;
  await db.query("SELECT pg_advisory_xact_lock(hashtextextended($1,328))", [
    key,
  ]);
  const column =
    kind === "work"
      ? "operator_state"
      : kind === "user_status"
        ? "status"
        : "moderation";
  const row = (
    await db.query<{
      author_id: string;
      state: unknown;
      revision: string;
      title?: string;
      text?: string;
      display_name?: string;
      handle?: string;
      target_type?: string;
      catalog_id?: string;
      root_comment_id?: string;
    }>(
      `SELECT *${table === "community.thread_answers" ? ",thread_id AS catalog_id,'thread'::text AS target_type" : ""},${kind === "user_status" ? "id" : "author_id"} AS author_id,${column} AS state,reporting_revision::text AS revision FROM ${table} WHERE id=$1 FOR UPDATE`,
      [target.id],
    )
  ).rows[0];
  if (!row) return null;
  let canonicalPath = pathFor(target.type, target.id),
    snapshot: Record<string, unknown>;
  if (kind === "work")
    snapshot = { title: row.title, text: row.text, authorId: row.author_id };
  else if (kind === "user_status")
    snapshot = { displayName: row.display_name, handle: row.handle };
  else {
    const root =
      kind === "reply"
        ? (
            await db.query<{
              id: string;
              text: string;
              author_id: string;
              target_type: string;
              catalog_id: string;
            }>(
              "SELECT id,text,author_id,target_type,catalog_id FROM community.discussion_roots WHERE id=$1",
              [row.root_comment_id],
            )
          ).rows[0]
        : null;
    canonicalPath = pathFor(
      root?.target_type ?? row.target_type!,
      root?.catalog_id ?? row.catalog_id!,
    );
    snapshot = {
      text: row.text,
      authorId: row.author_id,
      rootId: root?.id ?? target.id,
      parent: root
        ? { id: root.id, text: root.text, authorId: root.author_id }
        : null,
      post: {
        type: root?.target_type ?? row.target_type,
        id: root?.catalog_id ?? row.catalog_id,
      },
    };
  }
  return {
    target,
    affectedUserId: row.author_id,
    canonicalPath,
    snapshot,
    reason: text,
    restriction: {
      key,
      kind,
      table,
      column,
      prior: row.state,
      revision: row.revision,
    },
  };
}
export async function captureStaffThread(
  db: StaffReportingDb,
  rootId: string,
  reason: string | undefined,
): Promise<StaffCapture | null> {
  const text = staffModerationReason(reason);
  if (text === null) return null;
  const key = `comment_thread:${rootId}`;
  await db.query("SELECT pg_advisory_xact_lock(hashtextextended($1,328))", [
    key,
  ]);
  const table = await moderationTable(db, rootId, "comment_thread");
  const root = (
    await db.query<{
      author_id: string;
      target_type: string;
      catalog_id: string;
      thread_removed_at: Date | null;
      revision: string;
    }>(
      `SELECT author_id,${table === "community.thread_answers" ? "'thread'::text AS target_type,thread_id AS catalog_id" : "target_type,catalog_id"},thread_removed_at,reporting_thread_revision::text AS revision FROM ${table} WHERE id=$1 FOR UPDATE`,
      [rootId],
    )
  ).rows[0];
  if (!root) return null;
  return {
    target: { type: "comment", id: rootId },
    affectedUserId: root.author_id,
    canonicalPath: pathFor(root.target_type, root.catalog_id),
    snapshot: {
      rootId,
      post: { type: root.target_type, id: root.catalog_id },
      thread: true,
    },
    reason: text,
    restriction: {
      key,
      kind: "comment_thread",
      table,
      column: "thread_removed_at",
      prior: root.thread_removed_at,
      revision: root.revision,
    },
  };
}
/**
 * A member's public Article (admin-mcp-full-control-v1), under the key a report's
 * decision on it uses. The snapshot keeps the public revision's title: the document's own
 * may be a private draft's.
 */
export async function captureStaffArticle(
  db: StaffReportingDb,
  id: string,
  reason: string | undefined,
): Promise<StaffCapture | null> {
  const text = staffModerationReason(reason);
  if (text === null) return null;
  const key = staffRestrictionKey("article", id);
  await db.query("SELECT pg_advisory_xact_lock(hashtextextended($1,328))", [
    key,
  ]);
  const row = (
    await db.query<{
      owner_id: string;
      reporting_hidden: boolean;
      revision: string;
      title: string;
    }>(
      `SELECT a.owner_id,a.reporting_hidden,a.reporting_revision::text AS revision,r.title
       FROM community.article_documents a
       JOIN community.article_revisions r ON r.article_id=a.id AND r.version=a.published_version
       WHERE a.id=$1 FOR UPDATE OF a`,
      [id],
    )
  ).rows[0];
  if (!row) return null;
  return {
    ...captureStaffCandidate(
      { type: "article", id },
      row.owner_id,
      row.title,
      text,
    )!,
    restriction: {
      key,
      kind: "article",
      table: "community.article_documents",
      column: "reporting_hidden",
      prior: row.reporting_hidden,
      revision: row.revision,
    },
  };
}
interface StandingDecision {
  id: string;
  case_id: string;
  case_kind: string;
}
const standingDecisions = async (
  db: StaffReportingDb,
  key: string,
  lock = "",
): Promise<StandingDecision[]> =>
  (
    await db.query<StandingDecision>(
      `SELECT d.id,d.case_id,c.kind AS case_kind FROM community.report_decisions d
       JOIN community.report_cases c ON c.id=d.case_id
       WHERE d.restriction_key=$1 AND d.reversed_at IS NULL ORDER BY d.case_id${lock}`,
      [key],
    )
  ).rows;
/** What a restore lifts, by the key its restriction and its decisions carry. */
export type StaffRestrictionSubject =
  "article" | "work" | "comment" | "reply" | "user_status";
export const staffRestrictionKey = (
  subject: StaffRestrictionSubject,
  id: string,
): string => `${subject}:${id}`;
/**
 * Closes the staff cases that alone keep a subject hidden or suspended, as a review that
 * overturns each would, and answers their ids; the caller then makes the transition,
 * which the database refuses while any decision stands. One a member's report or a
 * rights notice led to is never closed here: that is its own case's review, and nothing
 * is written. The caller's transaction must not commit if its transition fails.
 *
 * Cases are locked before the subject, the order a review takes, and read again under
 * the subject's lock, so a decision taken between the two is met and not lifted. Null
 * says they changed in between: someone else was faster, or this very command was, on an
 * earlier call whose receipt the caller then answers from. Nothing has been written.
 */
export async function closeStaffRestrictions(
  db: StaffReportingDb,
  subject: StaffRestrictionSubject,
  id: string,
  operator: string,
  reason: string | undefined,
  at: Date,
): Promise<string[] | null> {
  const text = staffModerationReason(reason) ?? "";
  const key = staffRestrictionKey(subject, id);
  const before = await standingDecisions(db, key, " FOR UPDATE OF c");
  await db.query("SELECT pg_advisory_xact_lock(hashtextextended($1,328))", [
    key,
  ]);
  const standing = await standingDecisions(db, key);
  if (standing.some(({ case_kind }) => case_kind !== "moderation"))
    // An Article's own read names the case, so its refusal stays the plain one (F1).
    throw subject === "article"
      ? new CommunityConflictError(
          "A decision on a report still restricts this Article",
        )
      : new CommunityNamedConflictError(
          HELD_BY_REPORT,
          "A decision on a report still restricts this subject",
        );
  if (
    standing.map(({ id: d }) => d).join() !==
    before.map(({ id: d }) => d).join()
  )
    return null;
  const time = at.toISOString();
  const restored = subject === "user_status" ? "账号恢复使用" : "内容恢复公开";
  for (const { id: decision, case_id: caseId } of standing) {
    await db.query(
      "UPDATE community.report_decisions SET reversed_at=$2::timestamptz,review_reason=$3,appeal_status=CASE WHEN appeal_text IS NULL THEN NULL ELSE 'overturned' END WHERE id=$1",
      [decision, time, text],
    );
    await db.query(
      "UPDATE community.report_cases SET status='resolved',closed_at=$2::timestamptz,version=version+1,updated_at=$2::timestamptz WHERE id=$1",
      [caseId, time],
    );
    await db.query(
      "INSERT INTO community.report_audit(id,case_id,operator_label,action,reason,occurred_at) VALUES($1,$2,$3,'overturn',$4,$5::timestamptz)",
      [opaque("report-audit"), caseId, operator, text, time],
    );
    await db.query(
      "INSERT INTO community.report_messages(id,case_id,recipient_id,kind,text,created_at) SELECT $1,c.id,c.affected_user_id,'result',$3,$4::timestamptz FROM community.report_cases c WHERE c.id=$2 AND c.affected_user_id IS NOT NULL",
      [
        opaque("report-message"),
        caseId,
        `处理已撤销，${restored}。理由：${text}`,
        time,
      ],
    );
  }
  await db.query(
    "DELETE FROM community.report_restriction_heads WHERE restriction_key=$1",
    [key],
  );
  return standing.map(({ case_id }) => case_id);
}
export function captureStaffCandidate(
  target: CommunityReportTarget,
  affectedUserId: string,
  title: string,
  reason: string | undefined,
): StaffCapture | null {
  const text = staffModerationReason(reason);
  return text === null
    ? null
    : {
        target,
        affectedUserId,
        canonicalPath: pathFor(target.type, target.id),
        snapshot: {
          title,
          authorId: affectedUserId,
          ...(target.type === "article"
            ? { source: "community", ownerId: affectedUserId }
            : {}),
        },
        reason: text,
      };
}
/** The caller owns the transaction, native decision fences, and all media/session effects. */
export async function recordStaffModeration(
  db: StaffReportingDb,
  capture: StaffCapture | null,
  operator: string,
  action: CommunityReportAction,
  at: Date,
  reversal?: StaffReversal,
): Promise<void> {
  if (capture === null) return;
  let restrictionKey: string | null = null;
  if (
    capture.restriction &&
    [
      "hide",
      "reject",
      "suspend",
      "restrict_comments",
      "remove_thread",
    ].includes(action)
  ) {
    const r = capture.restriction;
    const after = (
      await db.query<{ revision: string }>(
        `SELECT ${r.kind === "comment_thread" ? "reporting_thread_revision" : "reporting_revision"}::text AS revision FROM ${r.table} WHERE id=$1`,
        [capture.target.id],
      )
    ).rows[0];
    if (!after)
      throw new CommunityConflictError("Moderated subject disappeared");
    const head = (
      await db.query<{ applied_revision: string }>(
        "SELECT applied_revision::text FROM community.report_restriction_heads WHERE restriction_key=$1 FOR UPDATE",
        [r.key],
      )
    ).rows[0];
    if (!head)
      await db.query(
        "INSERT INTO community.report_restriction_heads(restriction_key,subject_kind,subject_id,prior_state,applied_revision) VALUES($1,$2,$3,$4::jsonb,$5)",
        [
          r.key,
          r.kind,
          capture.target.id,
          JSON.stringify({ value: r.prior }),
          after.revision,
        ],
      );
    else if (head.applied_revision === r.revision)
      await db.query(
        "UPDATE community.report_restriction_heads SET applied_revision=$2 WHERE restriction_key=$1",
        [r.key, after.revision],
      );
    restrictionKey = r.key;
  }
  const id = opaque("report"),
    decision = opaque("report-decision"),
    time = at.toISOString();
  const snapshot = {
    ...capture.snapshot,
    origin: "staff",
    staffReversal: reversal ?? {
      kind: restrictionKey ? "restriction" : "informational",
    },
  };
  await db.query(
    "INSERT INTO community.report_cases(id,reporter_id,target_type,target_id,canonical_path,affected_user_id,snapshot,kind,reason,description,status,decision_id,created_at,updated_at,closed_at) VALUES($1,NULL,$2,$3,$4,$5,$6::jsonb,'moderation',NULL,'','resolved',$7,$8::timestamptz,$8::timestamptz,$8::timestamptz)",
    [
      id,
      capture.target.type,
      capture.target.id,
      capture.canonicalPath,
      capture.affectedUserId,
      JSON.stringify(snapshot),
      decision,
      time,
    ],
  );
  await db.query(
    "INSERT INTO community.report_decisions(id,case_id,action,reason,operator_label,restriction_key,created_at) VALUES($1,$2,$3,$4,$5,$6,$7::timestamptz)",
    [decision, id, action, capture.reason, operator, restrictionKey, time],
  );
  await db.query(
    "INSERT INTO community.report_audit(id,case_id,operator_label,action,reason,occurred_at) VALUES($1,$2,$3,$4,$5,$6::timestamptz)",
    [opaque("report-audit"), id, operator, action, capture.reason, time],
  );
  await db.query(
    "INSERT INTO community.report_messages(id,case_id,recipient_id,kind,text,created_at) VALUES($1,$2,$3,'result',$4,$5::timestamptz)",
    [
      opaque("report-message"),
      id,
      capture.affectedUserId,
      `处理措施：${({ retain: "保留内容", hide: "隐藏内容", warn: "警告", restrict_comments: "限制评论", suspend: "停用账号", approve: "审核通过", reject: "审核未通过", restore: "恢复", delete_body: "删除正文（无法恢复）", remove_thread: "移除整串讨论" } satisfies Record<CommunityReportAction, string>)[action]}。理由：${capture.reason}。可在举报与申诉中申请复核。`,
      time,
    ],
  );
}
