import { DefaultTemplate } from "@payloadcms/next/templates";
import type { AdminViewServerProps } from "payload";

import { canViewAdmin, isOwner } from "../editorial/access";
import { ReadOnlyProvider } from "../workspace/read-only";
import { OwnerWorkflowClient } from "./client";

export const OwnerWorkflowView = (props: AdminViewServerProps) => {
  const { req, visibleEntities } = props.initPageResult;
  return (
    <DefaultTemplate {...props} req={req} visibleEntities={visibleEntities}>
      {canViewAdmin(req) ? (
        <ReadOnlyProvider readOnly={!isOwner(req)}>
          <OwnerWorkflowClient />
        </ReadOnlyProvider>
      ) : (
        <p role="alert">此工作区仅限 Owner 和审核员。</p>
      )}
    </DefaultTemplate>
  );
};
