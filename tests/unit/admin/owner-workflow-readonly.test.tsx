// @vitest-environment jsdom
import { createElement, type ReactNode } from "react";
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";

const paths = await vi.hoisted(async () => {
  const { createRequire } = await import("node:module");
  const { realpathSync } = await import("node:fs");
  const { join } = await import("node:path");
  const req = createRequire(join(import.meta.dirname, "../../../apps/admin/"));
  return { ui: realpathSync(req.resolve("@payloadcms/ui")) };
});
vi.mock(paths.ui, () => ({
  SetStepNav: () => null,
  Gutter: ({ children }: { children: ReactNode }) => children,
  Button: ({
    children,
    buttonStyle,
    ...props
  }: {
    children: ReactNode;
    buttonStyle?: string;
  }) =>
    createElement(
      "button",
      { ...props, "data-button-style": buttonStyle },
      children,
    ),
}));
import { OwnerWorkflowClient } from "admin/owner-workflow-client";
import { ReadOnlyProvider } from "admin/workspace-read-only";

const page = {
  docs: [
    {
      id: 7,
      revision: 4,
      title: "Synthetic catalog",
      catalogId: "catalog-synthetic",
      status: "draft",
      changedFields: ["title"],
      missingFields: [],
    },
  ],
  page: 1,
  totalPages: 1,
  totalDocs: 1,
  automationUsers: [{ id: 11, label: "Synthetic executor" }],
};
const historyPage = {
  id: 7,
  currentRevision: 4,
  page: 1,
  totalPages: 1,
  docs: [
    {
      id: 21,
      revision: 2,
      title: "Earlier synthetic",
      status: "draft",
      createdAt: "2026-10-23T12:00:00Z",
    },
  ],
};
const response = (result: unknown) => ({
  ok: true,
  json: async () => ({ ok: true, result }),
});

/** Answers the two reads; any other name is a write and gets a refusal. */
const stubFetch = () => {
  const fetch = vi.fn(async (url: string) =>
    url.endsWith("/owner-drafts")
      ? response(page)
      : url.endsWith("/owner-history")
        ? response(historyPage)
        : {
            ok: false,
            status: 403,
            json: async () => ({
              ok: false,
              error: { code: "OWNER_WORKFLOW_ONLY", fields: [] },
            }),
          },
  );
  vi.stubGlobal("fetch", fetch);
  return fetch;
};
const calledNames = (fetch: ReturnType<typeof stubFetch>) =>
  [...new Set(fetch.mock.calls.map(([url]) => url.split("/").pop()))].sort();

const renderView = (readOnly: boolean | undefined) =>
  render(
    readOnly === undefined
      ? createElement(OwnerWorkflowClient)
      : createElement(ReadOnlyProvider, {
          readOnly,
          children: createElement(OwnerWorkflowClient),
        }),
  );

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

describe("Owner editorial workflow, reviewer read-only (Issue #441)", () => {
  it("shows the records but no approval controls to a reviewer", async () => {
    const fetch = stubFetch();
    renderView(true);
    const row = await screen.findByRole("link", { name: "Synthetic catalog" });
    expect(row.getAttribute("href")).toBe("/admin/collections/catalogs/7");
    expect(
      screen.getByRole("link", { name: "对比版本" }).getAttribute("href"),
    ).toBe("/admin/collections/catalogs/7/versions");
    expect(screen.getByText("版本 4")).toBeTruthy();
    expect(screen.getByText("共 1 条 · 第 1 / 1 页")).toBeTruthy();
    expect(screen.getByRole("note").textContent).toBe(
      "审核员只能查看，不能修改。",
    );
    expect(screen.getByText("查看记录变更与版本历史。")).toBeTruthy();
    expect(screen.getByRole("button", { name: "刷新" })).toBeTruthy();

    expect(screen.queryAllByRole("checkbox")).toHaveLength(0);
    expect(screen.queryByLabelText("选择本页全部可批准记录")).toBeNull();
    expect(screen.queryByLabelText("选择 Synthetic catalog")).toBeNull();
    expect(screen.queryByRole("group", { name: "批准所选版本" })).toBeNull();
    expect(screen.queryByLabelText("执行账号")).toBeNull();
    expect(screen.queryByText("Synthetic executor")).toBeNull();
    expect(screen.queryByRole("button", { name: "核对并批准…" })).toBeNull();
    expect(screen.queryByRole("button", { name: "确认批准" })).toBeNull();

    const refresh = screen.getByRole<HTMLButtonElement>("button", {
      name: "刷新",
    });
    fireEvent.click(refresh);
    await waitFor(() => {
      expect(fetch).toHaveBeenCalledTimes(2);
      expect(refresh.disabled).toBe(false);
    });
    expect(calledNames(fetch)).toEqual(["owner-drafts"]);
  });

  it("lists a record's versions to a reviewer without offering a restore, and only reads", async () => {
    const fetch = stubFetch();
    renderView(true);
    await screen.findByRole("link", { name: "Synthetic catalog" });
    expect(screen.queryByRole("tab", { name: "版本恢复" })).toBeNull();
    fireEvent.click(screen.getByRole("tab", { name: "版本历史" }));
    fireEvent.click(screen.getByRole("button", { name: "查看历史" }));
    const versions = await screen.findByRole("group", { name: "版本历史" });
    expect(versions.textContent).toContain("当前版本 4");
    expect(screen.getByRole("listitem").textContent).toContain(
      "版本 2 · Earlier synthetic · 草稿 · 2026-10-23T12:00:00Z",
    );
    expect(
      screen
        .getAllByRole("link", { name: "Synthetic catalog" })
        .every(
          (a) => a.getAttribute("href") === "/admin/collections/catalogs/7",
        ),
    ).toBe(true);

    expect(screen.queryByRole("button", { name: "恢复为新草稿" })).toBeNull();
    expect(screen.queryByRole("group", { name: "恢复为新草稿" })).toBeNull();
    expect(screen.queryAllByRole("combobox")).toHaveLength(0);
    expect(screen.queryAllByRole("checkbox")).toHaveLength(0);
    expect(
      screen.queryByText("恢复后生成新草稿，审核后可另行发布。"),
    ).toBeNull();

    expect(calledNames(fetch)).toEqual(["owner-drafts", "owner-history"]);
  });

  it.each([
    ["with readOnly false", false],
    ["without a provider", undefined],
  ] as const)(
    "still offers the Owner every write control (%s)",
    async (_label, readOnly) => {
      stubFetch();
      renderView(readOnly);
      await screen.findByRole("link", { name: "Synthetic catalog" });
      expect(screen.queryByRole("note")).toBeNull();
      expect(
        screen.getByText("核对记录变更，批准指定账号执行当前版本。"),
      ).toBeTruthy();

      expect(screen.getAllByRole("checkbox")).toHaveLength(2);
      expect(screen.getByLabelText("选择本页全部可批准记录")).toBeTruthy();
      fireEvent.click(screen.getByLabelText("选择 Synthetic catalog"));
      expect(screen.getByRole("group", { name: "批准所选版本" })).toBeTruthy();
      fireEvent.change(screen.getByLabelText("执行账号"), {
        target: { value: "11" },
      });
      fireEvent.click(screen.getByRole("button", { name: "核对并批准…" }));
      expect(screen.getByRole("button", { name: "确认批准" })).toBeTruthy();

      fireEvent.click(screen.getByRole("tab", { name: "版本恢复" }));
      fireEvent.click(screen.getByRole("button", { name: "查看历史" }));
      await screen.findByRole("group", { name: "恢复为新草稿" });
      expect(screen.getByLabelText("历史版本").tagName).toBe("SELECT");
      expect(screen.getByRole("button", { name: "恢复为新草稿" })).toBeTruthy();
    },
  );
});
