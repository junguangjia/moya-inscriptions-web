import type { StaffReportingDb } from "./staff-moderation-reporting.js";

/** Reads use the unified read-only projections. Writes and row locks always
 * select a fixed physical table, never an identifier from a caller. */
export const discussionTables = (type: string) =>
  type === "thread"
    ? {
        roots: "community.thread_answers",
        replies: "community.thread_answer_replies",
      }
    : {
        roots: "community.catalog_comments",
        replies: "community.catalog_comment_replies",
      };

/** A report restriction survives redaction of its original snapshot. Resolve
 * its physical location by identifier, including removed and hidden rows. */
export async function moderationTable(
  db: StaffReportingDb,
  id: string,
  kind: "comment" | "reply" | "comment_thread",
): Promise<string> {
  const reply = kind === "reply";
  const table = reply
    ? "community.thread_answer_replies"
    : "community.thread_answers";
  const found = await db.query(`SELECT id FROM ${table} WHERE id=$1`, [id]);
  return found.rows.length
    ? table
    : reply
      ? "community.catalog_comment_replies"
      : "community.catalog_comments";
}
