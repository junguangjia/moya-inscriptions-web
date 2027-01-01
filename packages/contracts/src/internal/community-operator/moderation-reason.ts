import { z } from "zod";

/** Human moderation reasons are required at the Owner HTTP/Admin boundary. */
export const operatorModerationReasonSchema = z
  .string()
  .trim()
  .min(1)
  .max(2000);

/**
 * A restore refused because a decision on a member's report, or a rights notice, still
 * holds its subject: that case's review lifts it, and nothing else does. The subject did
 * not move, so reading it again would not help.
 */
export const HELD_BY_REPORT = "HELD_BY_REPORT";
