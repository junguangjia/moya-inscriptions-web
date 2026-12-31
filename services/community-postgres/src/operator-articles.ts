import {
  operatorArticleSchema,
  type OperatorArticle,
} from "@moya/contracts/internal/community-operator";
import type { QueryResultRow } from "pg";

/**
 * Members' submitted Articles as an operator reads them (admin-mcp-full-control-v1).
 * One source for the list, its count, the search, the exact read and the write, so none
 * of them can show what another holds back: the title and the document are always a
 * submitted revision's, and the author's working copy is never selected here.
 */

/**
 * The document `a`, its author `u` and the one revision `r` an operator reads: the
 * public one, else the candidate that waits, else the last submitted. An Article never
 * submitted has no revision, and a deleted account's are gone for everyone.
 */
export const operatorArticleFrom = `FROM community.article_documents a
  JOIN community.public_users u ON u.id=a.owner_id AND u.status<>'deleted'
  JOIN community.article_revisions r ON r.article_id=a.id AND r.version=COALESCE(
    a.published_version,a.pending_version,
    (SELECT max(x.version) FROM community.article_revisions x WHERE x.article_id=a.id))`;

/**
 * Public, waiting or withdrawn. One its author took back into a draft is private again,
 * and so is one whose draft was deleted, unless a public revision still stands.
 */
export const operatorArticleSubmitted = `(a.published_version IS NOT NULL
  OR (a.deleted_at IS NULL AND (a.pending_version IS NOT NULL OR a.status='withdrawn')))`;

/** `status` follows the author's editing, so the public pointer decides first. */
export const operatorArticleState = `CASE
  WHEN a.published_version IS NOT NULL AND a.reporting_hidden THEN 'hidden'
  WHEN a.published_version IS NOT NULL THEN 'published'
  WHEN a.pending_version IS NOT NULL THEN 'pending'
  ELSE 'withdrawn' END`;

/** Newest publication first, or submission where nothing is public. */
export const operatorArticleOrder =
  "COALESCE(a.published_at,r.created_at) DESC,a.id DESC";

export const operatorArticleColumns = `a.id,r.title,a.owner_id,u.handle,u.display_name,u.status AS owner_status,
  ${operatorArticleState} AS state,
  a.published_version IS NOT NULL AND NOT a.reporting_hidden AND u.status='active' AS publicly_visible,
  a.version,a.published_version,
  CASE WHEN a.deleted_at IS NULL AND u.status='active' THEN a.pending_version END AS candidate_version,
  a.reporting_hidden AND EXISTS(SELECT 1 FROM community.report_decisions held
    JOIN community.report_cases held_case ON held_case.id=held.case_id
    WHERE held.restriction_key='article:'||a.id AND held.reversed_at IS NULL
      AND held_case.kind<>'moderation') AS held_by_report,
  a.deleted_at IS NOT NULL AS draft_deleted,
  a.first_published_at,a.published_at,a.updated_at`;

export interface OperatorArticleRow extends QueryResultRow {
  id: string;
  title: string;
  owner_id: string;
  handle: string;
  display_name: string;
  owner_status: OperatorArticle["ownerStatus"];
  state: OperatorArticle["state"];
  publicly_visible: boolean;
  version: number;
  published_version: number | null;
  candidate_version: number | null;
  held_by_report: boolean;
  draft_deleted: boolean;
  first_published_at: Date | null;
  published_at: Date | null;
  updated_at: Date;
}

export const operatorArticleOf = (row: OperatorArticleRow): OperatorArticle =>
  operatorArticleSchema.parse({
    id: row.id,
    title: row.title,
    ownerId: row.owner_id,
    ownerHandle: row.handle,
    ownerName: row.display_name,
    ownerStatus: row.owner_status,
    state: row.state,
    publiclyVisible: row.publicly_visible,
    version: row.version,
    publicVersion: row.published_version,
    candidateVersion: row.candidate_version,
    heldByReport: row.held_by_report,
    draftDeleted: row.draft_deleted,
    firstPublishedAt: row.first_published_at?.toISOString() ?? null,
    publishedAt: row.published_at?.toISOString() ?? null,
    updatedAt: row.updated_at.toISOString(),
  });
