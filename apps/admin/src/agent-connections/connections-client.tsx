"use client";

import { useEffect, useState } from "react";
import { SetStepNav } from "@payloadcms/ui";
import { workspacePageLabel } from "../workspace/routes";

import styles from "./connections.module.css";

/**
 * The AI connections page's shared pieces: its breadcrumb, which `View.tsx` sets on
 * every branch, and two small parts the login door's page uses. The Development
 * read-only page that lived here was retired by the 2026-11-29 Admin MCP
 * consolidation amendment.
 *
 * What this page calls itself in the Admin breadcrumb, in one place.
 */
const PAGE_LABEL = workspacePageLabel("/admin/agent-connections");
const PAGE_NAV = [
  { label: "发布工具", url: "/admin/editorial-workflow" },
  { label: PAGE_LABEL },
];

/** The breadcrumb alone, for a branch that renders no connections UI. */
export const ConnectionsStepNav = () => <SetStepNav nav={PAGE_NAV} />;

/** A timestamp a person can read, with the exact value kept in `title`. */
export const whenText = (value: string | null): string => {
  if (value === null) return "—";
  const at = Date.parse(value);
  if (Number.isNaN(at)) return value;
  const seconds = Math.round((Date.now() - at) / 1000);
  if (seconds < 60) return "刚刚";
  if (seconds < 3600) return `${Math.floor(seconds / 60)} 分钟前`;
  if (seconds < 86_400) return `${Math.floor(seconds / 3600)} 小时前`;
  if (seconds < 2_592_000) return `${Math.floor(seconds / 86_400)} 天前`;
  return new Date(at).toLocaleDateString();
};

export const CopyValue = ({
  label,
  value,
}: {
  readonly label: string;
  readonly value: string;
}) => {
  const [copied, setCopied] = useState(false);
  // The confirmation is a moment, not a state. Without this the button says
  // 已复制 for the rest of the session and a second copy looks like a no-op.
  useEffect(() => {
    if (!copied) return undefined;
    const timer = setTimeout(() => setCopied(false), 1500);
    return () => clearTimeout(timer);
  }, [copied]);
  return (
    <>
      <span className={styles.mono}>{value}</span>
      <button
        className={styles.copy}
        onClick={() => {
          void navigator.clipboard
            ?.writeText(value)
            .then(() => setCopied(true))
            .catch(() => setCopied(false));
        }}
        title={`复制${label}`}
        type="button"
      >
        {copied ? "已复制" : "复制"}
      </button>
    </>
  );
};
