import type { Access, Plugin } from "payload";

import { isReviewerAccount } from "../editorial/access";

const LOCKS = "payload-locked-documents";

/**
 * A reviewer never takes, moves or drops a document lock (Issue #441). Catalog and
 * Article writes keep overrideLock false, so a reviewer's lock would refuse the
 * Owner's saves for five minutes.
 *
 * Payload adds this collection itself, after every plugin has run, with access open
 * to any signed-in account, so the rule can only be set once Payload has started.
 * The Admin's own lock path (the form-state server function) writes without access
 * checks; ./server-functions.ts closes that one.
 */
export const reviewerLockGuard = (): Plugin => (config) => ({
  ...config,
  onInit: async (payload) => {
    await config.onInit?.(payload);
    const locks = payload.collections[LOCKS]?.config;
    if (!locks) return;
    const refuseReviewer =
      (rule: Access | undefined): Access =>
      (args) =>
        isReviewerAccount(args.req)
          ? false
          : rule
            ? rule(args)
            : Boolean(args.req.user);
    locks.access = {
      ...locks.access,
      create: refuseReviewer(locks.access.create),
      update: refuseReviewer(locks.access.update),
      delete: refuseReviewer(locks.access.delete),
    };
  },
});
