import { DefaultTemplate } from "@payloadcms/next/templates";
import { SetStepNav } from "@payloadcms/ui";
import type { AdminViewServerProps } from "payload";

import { canViewAdmin, isHumanReviewer, isOwner } from "../editorial/access";
import { ReadOnlyProvider } from "../workspace/read-only";
import { CommunityDashboardCard } from "./DashboardCard";
import {
  ArticleSubmissionsQueueClient,
  AccountCapacityClient,
  AgentOperationsClient,
  CommunityContentClient,
  CommunityHistoryClient,
  CommunityFeedbackClient,
  PublishingJobsClient,
  CommunityQueueClient,
  CommunityReportsClient,
  ThreadsClient,
  DmModerationClient,
  CommunitySettingsClient,
  WorkSubmissionsQueueClient,
} from "./lazy-clients";

/**
 * The Community views inside the standard Admin shell: the review queue (the
 * primary working surface), the publication setting and the operation
 * history, plus the content and work publishing views (work
 * submissions, account capacity, publishing jobs). Each is the Owner's;
 * `automation` never moderates. A reviewer sees them read-only (Issue #441),
 * except where `ownerOnly` keeps a page the Owner's alone.
 */
const OwnerOnly = ({
  children,
  props,
  ownerOnly = false,
}: {
  readonly children: React.ReactNode;
  readonly props: AdminViewServerProps;
  readonly ownerOnly?: boolean;
}) => {
  const { req, visibleEntities } = props.initPageResult;
  const visible = ownerOnly ? isOwner(req) : canViewAdmin(req);
  return (
    <DefaultTemplate {...props} req={req} visibleEntities={visibleEntities}>
      <div className="archive-view">
        {visible ? (
          <ReadOnlyProvider readOnly={!isOwner(req) && isHumanReviewer(req)}>
            {children}
          </ReadOnlyProvider>
        ) : (
          <p role="alert">
            {ownerOnly
              ? "此工作区仅限 Owner。"
              : "此工作区仅限 Owner 和审核员。"}
          </p>
        )}
      </div>
    </DefaultTemplate>
  );
};

export const CommunityModerationView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <CommunityQueueClient phase4Enabled />
  </OwnerOnly>
);

export const CommunitySettingsView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <CommunitySettingsClient workPublishing />
  </OwnerOnly>
);

export const CommunityHistoryView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <CommunityHistoryClient />
  </OwnerOnly>
);

export const CommunityFeedbackView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <CommunityFeedbackClient />
  </OwnerOnly>
);

export const CommunityContentView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <CommunityContentClient />
  </OwnerOnly>
);

export const WorkSubmissionsView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <WorkSubmissionsQueueClient />
  </OwnerOnly>
);

export const AccountCapacityView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <AccountCapacityClient />
  </OwnerOnly>
);

export const PublishingJobsView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <PublishingJobsClient />
  </OwnerOnly>
);

/** Agent Administration V1 (Development): Owner-only registry, delegations and approvals. */
export const AgentOperationsView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props} ownerOnly>
    {process.env.NODE_ENV === "development" ? (
      <AgentOperationsClient />
    ) : (
      <p role="alert">代理操作仅在开发环境可用。</p>
    )}
  </OwnerOnly>
);

// content-community-completion-v1: operator-managed Threads.
export const ThreadsView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <ThreadsClient />
  </OwnerOnly>
);

// content-community-completion-v1: narrow Owner-only DM moderation.
export const DmModerationView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <DmModerationClient />
  </OwnerOnly>
);

/** Authored Article submissions, separate from Payload editorial Articles. */
export const ArticleSubmissionsView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <ArticleSubmissionsQueueClient />
  </OwnerOnly>
);

export const CommunityReportsView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <CommunityReportsClient />
  </OwnerOnly>
);

export const CommunityAppealsView = (props: AdminViewServerProps) => (
  <OwnerOnly props={props}>
    <CommunityReportsClient appealsOnly />
  </OwnerOnly>
);

/** Payload wraps the dashboard in its native default template. */
export const WorkspaceDashboard = (props: AdminViewServerProps) => {
  const { req } = props.initPageResult;
  return (
    <>
      <SetStepNav nav={[]} />
      {canViewAdmin(req) && req.user ? (
        <CommunityDashboardCard {...props} user={req.user} />
      ) : (
        <p role="alert">此工作区仅限管理员。</p>
      )}
    </>
  );
};
