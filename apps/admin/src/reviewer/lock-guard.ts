import type { Access, SanitizedConfig } from "payload";

import { isReviewerAccount } from "../editorial/access";

const LOCKS = "payload-locked-documents";
const PREFERENCES = "payload-preferences";

/**
 * Payload adds these two collections itself, after every plugin has run, with
 * create and update open to any signed-in account (Issue #441):
 *
 * - A reviewer never takes, moves or drops a document lock. Catalog and Article
 *   writes keep overrideLock false, so a reviewer's lock would refuse the Owner's
 *   saves for five minutes. The Admin's own lock path (the form-state server
 *   function) writes without access checks; ./server-functions.ts closes that one.
 * - A reviewer changes only its own interface preferences, never another
 *   account's. Payload's own preference saving runs without access checks and is
 *   unaffected.
 *
 * The rules are set on the sanitized config, which every Payload build and every
 * Development reload reads, so nothing has to run again after start-up.
 */
export const guardReviewerWrites = (
  config: SanitizedConfig,
): SanitizedConfig => {
  const refuse =
    (rule: Access | undefined): Access =>
    (args) =>
      isReviewerAccount(args.req)
        ? false
        : rule
          ? rule(args)
          : Boolean(args.req.user);
  const ownRows =
    (rule: Access | undefined): Access =>
    (args) =>
      isReviewerAccount(args.req)
        ? {
            and: [
              { "user.value": { equals: args.req.user!.id } },
              { "user.relationTo": { equals: "users" } },
            ],
          }
        : rule
          ? rule(args)
          : Boolean(args.req.user);
  for (const collection of config.collections) {
    if (collection.slug === LOCKS)
      collection.access = {
        ...collection.access,
        create: refuse(collection.access.create),
        update: refuse(collection.access.update),
        delete: refuse(collection.access.delete),
      };
    if (collection.slug === PREFERENCES)
      collection.access = {
        ...collection.access,
        update: ownRows(collection.access.update),
      };
  }
  return config;
};
