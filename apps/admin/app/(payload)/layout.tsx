import config from "@payload-config";
import { RootLayout, handleServerFunctions } from "@payloadcms/next/layouts";
import { buildFormStateHandler } from "@payloadcms/ui/utilities/buildFormState";
import { schedulePublishHandler } from "@payloadcms/ui/utilities/schedulePublishHandler";
import type { ServerFunction, ServerFunctionClient } from "payload";
import type { ReactNode } from "react";
import { importMap } from "./admin/importMap";
import { reviewerServerFunctions } from "../../src/reviewer/server-functions";
import "@payloadcms/next/css";
import "@moya/ui/styles.css";
import "../../src/workspace/theme.css";
import "../../src/branding/login.css";
const serverFunctions = reviewerServerFunctions({
  formState: buildFormStateHandler as ServerFunction,
  schedulePublish: schedulePublishHandler as ServerFunction,
});
const serverFunction: ServerFunctionClient = async function (args) {
  "use server";
  return handleServerFunctions({
    ...args,
    config,
    importMap,
    serverFunctions,
  });
};
export default function Layout({ children }: { children: ReactNode }) {
  return (
    <RootLayout
      config={config}
      importMap={importMap}
      serverFunction={serverFunction}
      htmlProps={{ lang: "zh-CN" }}
    >
      {children}
    </RootLayout>
  );
}
