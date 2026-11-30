// Plain re-export boundary so "use client" files never import lib/public-api.
export {
  authorClient,
  AuthorRequestError,
  // contextual-publish-entry-v1 (#390 r2): the Thread proposal text rule.
  THREAD_DESCRIPTION_MAXIMUM,
  THREAD_TITLE_MAXIMUM,
  checkProposedThreadText,
  proposedThreadDescriptionRule,
  proposedThreadTitleRule,
} from "../../lib/public-api/author-community-client";
export type {
  ProposedThreadTextCheck,
  ProposedThreadTextIssue,
  ProposedThreadTextRule,
} from "../../lib/public-api/author-community-client";
