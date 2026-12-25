// @vitest-environment jsdom
import { createElement, type ReactElement } from "react";
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { OperatorReport } from "@moya/contracts/internal/community-operator";

const runtime = await vi.hoisted(async () => {
  const { createRequire } = await import("node:module");
  const { realpathSync } = await import("node:fs");
  const { join } = await import("node:path");
  const req = createRequire(join(import.meta.dirname, "../../../apps/admin/"));
  return {
    ui: realpathSync(req.resolve("@payloadcms/ui")),
    navigation: realpathSync(req.resolve("next/navigation")),
    replace: vi.fn(),
    call: vi.fn(),
  };
});
vi.mock(runtime.ui, () => ({ SetStepNav: () => null }));
vi.mock(runtime.navigation, () => ({
  usePathname: () => "/admin/community-moderation/reports",
  useRouter: () => ({ replace: runtime.replace }),
  useSearchParams: () => new URLSearchParams("case=case-a"),
}));
vi.mock("admin/community-api", async (original) => ({
  ...(await original<object>()),
  call: runtime.call,
}));
import {
  CommunityReportsClient,
  ReportDetail,
} from "admin/community-reports-client";
import { ReadOnlyProvider } from "admin/workspace-read-only";

/** An open rights notice: every metadata, decision and forwarding control applies. */
const openCase = (patch: Partial<OperatorReport> = {}): OperatorReport => ({
  id: "case-a",
  target: { type: "comment", id: "comment-synthetic" },
  canonicalPath: "/work/work-synthetic",
  kind: "rights_notice",
  reason: "copyright",
  description: "Synthetic description",
  status: "open",
  urgent: false,
  version: 2,
  createdAt: "2026-10-23T12:00:00.000Z",
  updatedAt: "2026-10-23T12:00:00.000Z",
  decision: null,
  appeal: null,
  messages: [],
  evidence: [
    {
      id: "evidence-synthetic",
      fileName: "Synthetic evidence.pdf",
      mimeType: "application/pdf",
      size: 100,
      sensitive: true,
      createdAt: "2026-10-23T12:00:00.000Z",
      downloadPath: "https://untrusted.invalid/ignored",
    },
  ],
  reporterId: "user-reporter",
  affectedUserId: "user-author",
  legalHold: false,
  snapshot: { title: "Synthetic title", text: "Synthetic comment" },
  claimant: {
    name: "Synthetic claimant",
    contact: "private-contact",
    rightsBasis: "Private source",
  },
  materials: [],
  history: [
    {
      id: "audit",
      action: "metadata",
      operator: "synthetic-owner",
      reason: "Synthetic history",
      occurredAt: "2026-10-23T12:05:00.000Z",
    },
  ],
  notificationFailures: 0,
  allowedActions: ["retain", "hide"],
  ...patch,
});
/** A decided case: the review form ("核对复核决定") applies instead. */
const decidedCase = (): OperatorReport =>
  openCase({
    status: "resolved",
    decision: {
      id: "decision",
      action: "hide",
      reason: "Prior decision",
      createdAt: "2026-10-23T12:10:00.000Z",
      reversedAt: null,
      reviewReason: null,
    },
  });

const writeButtons = [
  "标记紧急",
  "保全并暂停清理",
  "开始审查",
  "核对处置决定",
  "核对复核决定",
  "预览转送副本",
];
const detailElement = (): HTMLElement => {
  const element = document.querySelector<HTMLElement>("[data-report-detail]");
  if (element === null) throw new Error("report detail is not rendered");
  return element;
};
const renderDetail = (report: OperatorReport, readOnly: boolean | null) => {
  const onMutation = vi.fn(async () => undefined);
  const detail = createElement(ReportDetail, {
    report,
    busy: false,
    onMutation,
    onClose: vi.fn(),
  });
  render(
    readOnly === null
      ? detail
      : createElement(ReadOnlyProvider, { readOnly, children: detail }),
  );
  return onMutation;
};
const expectReadContent = () => {
  const detail = within(detailElement());
  expect(detail.getByText("Synthetic comment")).toBeTruthy();
  expect(detail.getByText("Synthetic claimant")).toBeTruthy();
  expect(
    detail
      .getByRole("link", { name: "Synthetic evidence.pdf" })
      .getAttribute("href"),
  ).toBe("/api/community-moderation/report-evidence/case-a/evidence-synthetic");
  expect(detail.getByRole("link", { name: "打开内容页面" })).toBeTruthy();
  expect(detail.getByRole("link", { name: "查看社区操作历史" })).toBeTruthy();
  expect(detail.getByLabelText("案件操作历史").textContent).toContain(
    "synthetic-owner",
  );
};

beforeEach(() => {
  runtime.replace.mockReset();
  runtime.call.mockReset();
  runtime.call.mockImplementation(async (name: string) => {
    if (name === "read-reports")
      return { items: [openCase()], total: 1, page: 1, pageSize: 20 };
    return openCase();
  });
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe("reviewer read-only report case detail (Issue #441)", () => {
  it.each([
    ["open", openCase],
    ["decided", decidedCase],
  ] as const)(
    "shows the %s case without any write control or form",
    (_label, report) => {
      const onMutation = renderDetail(report(), true);
      expect(screen.getByRole("note").textContent).toBe(
        "审核员只能查看，不能修改。",
      );
      for (const name of writeButtons)
        expect(screen.queryByRole("button", { name })).toBeNull();
      expect(screen.queryByRole("button", { name: "取消紧急标记" })).toBeNull();
      expect(screen.queryByRole("button", { name: "解除保全" })).toBeNull();
      expect(screen.queryByRole("region", { name: "人工决定" })).toBeNull();
      expect(screen.queryByRole("region", { name: "权利通知转送" })).toBeNull();
      expect(
        detailElement().querySelector("form, textarea, select, input"),
      ).toBeNull();
      const privateMaterial = screen.getByRole("region", { name: "私有材料" });
      expect(
        within(privateMaterial).getByRole("heading", { level: 3 }).textContent,
      ).toBe("私有材料");
      expect(detailElement().textContent).not.toContain("仅限 Owner");
      expectReadContent();
      expect(screen.getByRole("button", { name: "返回列表" })).toBeTruthy();
      expect(onMutation).not.toHaveBeenCalled();
    },
  );

  it.each([
    ["readOnly false", false],
    ["no provider", null],
  ] as const)("keeps every Owner write control with %s", (_label, readOnly) => {
    renderDetail(openCase(), readOnly);
    expect(screen.queryByRole("note")).toBeNull();
    for (const name of writeButtons.filter((n) => n !== "核对复核决定"))
      expect(screen.getByRole("button", { name })).toBeTruthy();
    expect(screen.getByRole("region", { name: "人工决定" })).toBeTruthy();
    expect(screen.getByRole("region", { name: "权利通知转送" })).toBeTruthy();
    expect(
      within(screen.getByRole("region", { name: "私有材料" })).getByRole(
        "heading",
        { level: 3 },
      ).textContent,
    ).toBe("私有材料 · 仅限 Owner");
    expectReadContent();
    cleanup();
    renderDetail(decidedCase(), readOnly);
    expect(screen.getByRole("button", { name: "核对复核决定" })).toBeTruthy();
  });
});

describe("reviewer read-only reports client (Issue #441)", () => {
  const renderClient = (readOnly: boolean): void => {
    const client: ReactElement = createElement(CommunityReportsClient);
    render(createElement(ReadOnlyProvider, { readOnly, children: client }));
  };

  it("lists and opens a case while calling only read operations", async () => {
    renderClient(true);
    await screen.findByRole("link", { name: "Synthetic evidence.pdf" });
    const list = screen.getByRole("region", { name: "举报案件列表" });
    expect(
      within(list).getByRole("button", { name: "Synthetic title" }),
    ).toBeTruthy();
    expect(screen.getByLabelText("案件状态")).toBeTruthy();
    expect(screen.getByRole("button", { name: "刷新列表" })).toBeTruthy();
    for (const name of writeButtons)
      expect(screen.queryByRole("button", { name })).toBeNull();
    expect(detailElement().querySelector("form")).toBeNull();
    expectReadContent();
    const names = runtime.call.mock.calls.map(([name]) => name as string);
    expect(new Set(names)).toEqual(new Set(["read-reports", "read-report"]));
  });

  it("gives the Owner the write controls, whose use reaches a write operation", async () => {
    renderClient(false);
    const urgent = await screen.findByRole("button", { name: "标记紧急" });
    for (const name of writeButtons.filter((n) => n !== "核对复核决定"))
      expect(screen.getByRole("button", { name })).toBeTruthy();
    fireEvent.click(urgent);
    await waitFor(() =>
      expect(runtime.call).toHaveBeenCalledWith("set-report-metadata", {
        id: "case-a",
        expectedVersion: 2,
        urgent: true,
      }),
    );
  });
});
