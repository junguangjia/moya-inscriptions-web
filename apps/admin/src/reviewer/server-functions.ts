import type { ServerFunction } from "payload";

import { isReviewerAccount } from "../editorial/access";

/**
 * Payload's Admin server functions run for anyone the panel admits, and two of
 * them write without collection access checks: form-state creates and refreshes
 * document locks, and schedule-publish queues and deletes jobs. A reviewer reads
 * the same form state with no lock, and schedules nothing (Issue #441). Every other
 * server function honours collection access, which already refuses a reviewer's
 * writes.
 *
 * The layout passes Payload's own handlers in; the result replaces them by name
 * (@payloadcms/next handleServerFunctions prefers these over its base set).
 */
export const reviewerServerFunctions = ({
  formState,
  schedulePublish,
}: {
  readonly formState: ServerFunction;
  readonly schedulePublish: ServerFunction;
}): Record<"form-state" | "schedule-publish", ServerFunction> => ({
  "form-state": (args) =>
    formState(
      isReviewerAccount(args.req)
        ? { ...args, returnLockStatus: false, updateLastEdited: false }
        : args,
    ),
  "schedule-publish": (args) => {
    if (isReviewerAccount(args.req)) throw new Error("REVIEWER_READ_ONLY");
    return schedulePublish(args);
  },
});
