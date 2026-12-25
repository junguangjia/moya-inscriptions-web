// @vitest-environment jsdom
import { createElement } from "react";
import type { ReactNode } from "react";
import {
  cleanup,
  fireEvent,
  render,
  screen,
  within,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type {
  OperatorComment,
  OperatorCommentDetail,
} from "@moya/contracts/internal/community-operator";

const runtime = await vi.hoisted(async () => {
  const { createRequire } = await import("node:module");
  const { realpathSync } = await import("node:fs");
  const { join } = await import("node:path");
  const require = createRequire(
    join(import.meta.dirname, "../../../apps/admin/"),
  );
  return {
    ui: realpathSync(require.resolve("@payloadcms/ui")),
    navigation: realpathSync(require.resolve("next/navigation")),
    link: realpathSync(require.resolve("next/link")),
    call: vi.fn(),
    modals: new Set<string>(),
    params: new URLSearchParams(),
  };
});
vi.mock(runtime.ui, () => ({
  SetStepNav: () => null,
  useModal: () => ({ openModal: vi.fn(), closeModal: vi.fn() }),
  // Records which write dialogs the page mounts; none of them opens here.
  ConfirmationModal: ({ modalSlug }: { modalSlug: string }) => {
    runtime.modals.add(modalSlug);
    return null;
  },
}));
vi.mock(runtime.navigation, () => ({
  usePathname: () => "/admin/community-moderation",
  useSearchParams: () => runtime.params,
  useRouter: () => ({ replace: vi.fn(), push: vi.fn() }),
}));
vi.mock(runtime.link, () => ({
  default: ({ children, ...props }: { children: ReactNode; href: string }) =>
    createElement("a", props, children),
}));
vi.mock("admin/community-api", async (original) => ({
  ...(await original<object>()),
  call: runtime.call,
}));
import { ReadOnlyProvider } from "admin/workspace-read-only";
import { CommunityQueueClient } from "admin/community-queue-client";

const author = (handle: string, status: "active" | "suspended") => ({
  id: `user-${handle.padEnd(32, "0").slice(0, 32)}`,
  handle,
  displayName: `Synthetic ${handle}`,
  status,
});
const pending = {
  id: `comment-${"a".repeat(32)}`,
  kind: "comment",
  catalogId: null,
  target: { type: "work", id: `work-${"b".repeat(32)}` },
  contentTitle: "Synthetic work",
  catalogTitle: null,
  author: author("pending_author", "active"),
  text: "Synthetic pending comment",
  createdAt: "2026-11-01T12:00:00.000Z",
  moderation: "pending",
  threadAffectedCount: 2,
} as unknown as OperatorComment;
const visible = {
  ...pending,
  id: `comment-${"c".repeat(32)}`,
  author: author("visible_author", "active"),
  text: "Synthetic visible comment",
  moderation: "visible",
} as unknown as OperatorComment;
const hidden = {
  ...pending,
  id: `comment-${"d".repeat(32)}`,
  kind: "reply",
  author: author("suspended_author", "suspended"),
  text: "Synthetic hidden reply",
  moderation: "hidden",
  threadAffectedCount: undefined,
} as unknown as OperatorComment;
const items = [pending, visible, hidden];
const detail = {
  item: pending,
  root: null,
  replyTo: null,
  parentRestriction: "none",
  history: [],
  analysis: { status: "not_connected" },
} as unknown as OperatorCommentDetail;

const READS = ["read-comments", "read-policy", "read-comment"];
const WRITE_LABELS = [
  "通过并公开",
  "拒绝（不公开）",
  "隐藏",
  "恢复公开",
  "更多",
  "删除正文…",
  "移除整帖…",
  "停用账号…",
  "恢复账号",
  "执行批量操作…",
];
const REASON = "评论与账号处置理由（必填）";

const renderQueue = async (readOnly: boolean) => {
  const view = render(
    createElement(ReadOnlyProvider, {
      readOnly,
      children: createElement(CommunityQueueClient, { phase4Enabled: true }),
    }),
  );
  await screen.findByText("Synthetic visible comment");
  await screen.findByText("操作历史");
  await screen.findByText("直接发布");
  const row = (item: OperatorComment) =>
    view.container.querySelector<HTMLElement>(`[data-queue-row="${item.id}"]`)!;
  const panel = view.container.querySelector<HTMLElement>(
    "[data-queue-detail]",
  )!;
  return { ...view, row, panel };
};

beforeEach(() => {
  HTMLElement.prototype.scrollIntoView = vi.fn();
  runtime.modals.clear();
  runtime.params = new URLSearchParams(`item=${pending.id}`);
  runtime.call.mockReset();
  runtime.call.mockImplementation(async (name: string) => {
    if (name === "read-comments")
      return {
        items,
        counts: { pending: 1, visible: 1, hidden: 1, all: 3 },
        total: 3,
        page: 1,
        pageSize: 20,
        totalPages: 1,
      };
    if (name === "read-policy") return { policy: "DIRECT_PUBLICATION" };
    if (name === "read-comment") return detail;
    throw new Error(`Unexpected test operation ${name}`);
  });
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe("community queue for a reviewer (Issue #441)", () => {
  it("shows the rows and the detail with no write control and only reads", async () => {
    const { container, row, panel } = await renderQueue(true);
    expect(screen.getByRole("note").textContent).toBe(
      "审核员只能查看，不能修改。",
    );
    expect(container.querySelectorAll("[data-queue-row]")).toHaveLength(3);
    for (const item of items) {
      expect(row(item).textContent).toContain(item.author.displayName);
      expect(
        within(row(item)).getByRole("button", { name: "查看详情" }),
      ).toBeTruthy();
    }
    expect(screen.getByText("共 3 条 · 第 1 / 1 页")).toBeTruthy();
    expect(within(panel).getByText("Synthetic pending comment")).toBeTruthy();
    expect(
      within(panel)
        .getByRole("link", { name: "在作品管理中查看" })
        .getAttribute("href"),
    ).toBe(`/admin/community-moderation/content?q=work-${"b".repeat(32)}`);

    for (const label of WRITE_LABELS)
      expect(screen.queryByText(label), label).toBeNull();
    expect(screen.queryAllByRole("checkbox")).toHaveLength(0);
    expect(screen.queryByLabelText("选择本页全部")).toBeNull();
    expect(screen.queryByLabelText(REASON)).toBeNull();
    expect(container.querySelector("textarea")).toBeNull();
    expect(container.querySelector("[data-bulk-bar]")).toBeNull();
    expect(container.querySelector("[data-queue-table] details")).toBeNull();
    expect(
      within(panel).queryByRole("heading", { level: 3, name: "操作" }),
    ).toBeNull();
    expect([...runtime.modals]).toEqual([]);

    const names = runtime.call.mock.calls.map(([name]) => name as string);
    expect(new Set(names)).toEqual(new Set(READS));
  });

  it("keeps every write control for the Owner on the same fixture", async () => {
    const { container, row, panel } = await renderQueue(false);
    expect(screen.queryByRole("note")).toBeNull();
    const rowButtons = (item: OperatorComment) =>
      [...row(item).querySelectorAll("button")].map(
        (button) => button.textContent,
      );
    expect(rowButtons(pending)).toEqual(
      expect.arrayContaining([
        "通过并公开",
        "拒绝（不公开）",
        "删除正文…",
        "移除整帖…",
        "查看详情",
        "停用账号…",
      ]),
    );
    expect(rowButtons(visible)).toEqual(
      expect.arrayContaining(["隐藏", "删除正文…", "停用账号…"]),
    );
    expect(rowButtons(hidden)).toEqual(
      expect.arrayContaining(["恢复公开", "删除正文…", "恢复账号"]),
    );
    expect(rowButtons(hidden)).not.toContain("移除整帖…");
    for (const item of items)
      expect(within(row(item)).getByText("更多").tagName).toBe("SUMMARY");

    expect(screen.getAllByRole("checkbox")).toHaveLength(4);
    expect(screen.getByLabelText(REASON).tagName).toBe("TEXTAREA");
    expect(container.querySelector("[data-bulk-bar]")).toBeNull();
    fireEvent.click(screen.getByLabelText("选择本页全部"));
    expect(container.querySelector("[data-bulk-bar]")).not.toBeNull();
    expect(screen.getByText("执行批量操作…")).toBeTruthy();

    expect(
      within(panel).getByRole("heading", { level: 3, name: "操作" }),
    ).toBeTruthy();
    expect(within(panel).getByText("通过并公开")).toBeTruthy();
    expect([...runtime.modals].sort()).toEqual([
      "community-bulk-confirm",
      "community-comment-confirm",
      "community-delete-confirm",
      "community-suspend-confirm",
    ]);
  });
});
