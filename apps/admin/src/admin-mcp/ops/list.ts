import {
  ADMIN_RELATION_PAGE_MAX,
  adminCommentListInputSchema,
  adminRelationListDataSchema,
  adminRelationListInputSchema,
  adminRunListDataSchema,
  adminRunListInputSchema,
  adminWorkListInputSchema,
} from "@moya/contracts/internal/admin-mcp";
import type { AdminOpName } from "@moya/contracts/internal/admin-mcp";

import { listRunsRun } from "../runs/ops";
import { communityOps } from "./community";
import { appealQueueRun } from "./community-reads";
import { example, readOp, type AdminOpEntry } from "./define";
import { editorialOps } from "./editorial";
import { LIST_SOURCES, runListSource } from "./list-sources";
import type { ListSource } from "./list-sources";
import { RELATION_LIST_UNTRUSTED, listRelations } from "./relations";

type ListOpName = Extract<AdminOpName, `list.${string}`>;

/** A queue read on the operation its page already uses. */
const on = (
  source: AdminOpEntry,
  summary: string,
  facts: Partial<AdminOpEntry> = {},
): AdminOpEntry => ({ ...source, summary, ...facts });

const communityOnly = { credential: "community" } as const;

/** A CMS source: built here, with the filter its row and count both answer to. */
const ofSource = (
  source: ListSource,
  example: Readonly<Record<string, unknown>>,
): Partial<AdminOpEntry> => ({
  input: source.input,
  run: runListSource(source),
  paging: "keyset",
  example,
});

/** One read per queue or page. Filters beyond the page's own arrive with the op. */
export const listOps: Readonly<Record<ListOpName, AdminOpEntry>> = {
  "list.comments": on(
    communityOps["community.read-comments"],
    "Comment queue.",
    { input: adminCommentListInputSchema },
  ),
  "list.works": on(communityOps["community.read-works"], "Works page.", {
    input: adminWorkListInputSchema,
  }),
  "list.users": on(communityOps["community.read-users"], "Website users page."),
  "list.threads": on(communityOps["community.read-threads"], "Threads page."),
  "list.featured": on(
    communityOps["community.read-featured"],
    "Featured page.",
  ),
  "list.feature_catalogs": on(
    communityOps["community.read-feature-catalogs"],
    "Catalogs that can be featured.",
  ),
  "list.reports": on(communityOps["community.read-reports"], "Report queue."),
  "list.appeals": on(communityOps["community.read-reports"], "Appeal queue.", {
    example: { urgent: "true" },
    run: appealQueueRun,
  }),
  "list.work_submissions": on(
    communityOps["community.read-work-submissions"],
    "Work submission queue.",
  ),
  "list.article_submissions": on(
    communityOps["community.read-article-submissions"],
    "Article submission queue.",
  ),
  "list.member_articles": on(
    communityOps["community.read-articles"],
    "Members' Articles: published, hidden, pending or withdrawn.",
  ),
  "list.jobs": on(
    communityOps["community.read-publishing-jobs"],
    "Publishing jobs.",
  ),
  "list.feedback": on(
    communityOps["community.read-feedback"],
    "Feedback page.",
  ),
  "list.events": on(
    communityOps["community.read-events"],
    "Community history.",
  ),
  "list.policy": on(communityOps["community.read-policy"], "Comment policy."),
  "list.work_settings": on(
    communityOps["community.read-work-publishing-settings"],
    "Work publishing settings.",
  ),
  "list.overview": on(
    communityOps["community.read-summary"],
    "Workbench counts.",
  ),
  "list.catalogs": readOp(
    "Catalog rows, drafts unless asked, with filters.",
    ofSource(LIST_SOURCES.catalogs, {
      filter: { missing: ["transcription"] },
    }),
  ),
  "list.review_page": on(
    editorialOps["editorial.owner-drafts"],
    "Batch review page.",
  ),
  "list.approvals": readOp(
    "Catalog approval batches.",
    ofSource(LIST_SOURCES.approvals, { filter: { status: "active" } }),
  ),
  "list.article_approvals": readOp(
    "Article approval batches.",
    ofSource(LIST_SOURCES.article_approvals, { filter: { status: "active" } }),
  ),
  "list.receipts": readOp(
    "Batch execution receipts.",
    ofSource(LIST_SOURCES.receipts, { filter: { status: "rejected" } }),
  ),
  "list.articles": readOp(
    "Editorial Articles.",
    ofSource(LIST_SOURCES.articles, { filter: { status: "draft" } }),
  ),
  "list.collections": readOp(
    "Article collections.",
    ofSource(LIST_SOURCES.collections, { filter: { status: "draft" } }),
  ),
  "list.media": readOp(
    "Media rows, with filters.",
    ofSource(LIST_SOURCES.media, {
      filter: { catalogId: "synthetic-catalog" },
    }),
  ),
  "list.render_backlog": on(
    editorialOps["editorial.catalog-render-backlog"],
    "Render backlog counts.",
  ),
  "list.invitations": readOp(
    "Registration invitations; no plain code.",
    communityOnly,
  ),
  "list.masters": readOp("Deep zoom masters.", { credential: "base" }),
  "list.runs": readOp("This credential's preview and bulk runs.", {
    input: adminRunListInputSchema,
    output: { ai: adminRunListDataSchema },
    run: listRunsRun,
    paging: "keyset",
    untrusted: ["/data/about/reason"],
    example: { runId: example.run },
  }),
  // catalog-intake-upload-v1 (#454): the Owner and the operator AI only.
  "list.relations": readOp(
    "One Catalog record's relations, both ways, naming the other record.",
    {
      input: adminRelationListInputSchema,
      output: { ai: adminRelationListDataSchema },
      run: listRelations,
      paging: "numbered",
      pageMax: ADMIN_RELATION_PAGE_MAX,
      untrusted: [...RELATION_LIST_UNTRUSTED],
      example: { catalogId: "synthetic-catalog", page: 1, pageSize: 20 },
    },
  ),
};
