// @vitest-environment jsdom
import { createElement } from "react";
import type { ReactNode } from "react";
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { AdminViewServerProps } from "payload";
import type {
  OperatorThread,
  OperatorThreadPage,
  OperatorThreadProposer,
} from "@moya/contracts/internal/community-operator";

/*
 * contextual-publish-entry-v1 (Issue #390 r2): Admin 话题管理 names the
 * member who proposed a Thread, filters by origin and by one proposer, and
 * pages through every Thread. Every account and Thread here is synthetic.
 */

const runtime = await vi.hoisted(async () => {
  const { createRequire } = await import("node:module");
  const { realpathSync } = await import("node:fs");
  const { join } = await import("node:path");
  const require = createRequire(
    join(import.meta.dirname, "../../../apps/admin/"),
  );
  return {
    ui: realpathSync(require.resolve("@payloadcms/ui")),
    templates: realpathSync(require.resolve("@payloadcms/next/templates")),
    call: vi.fn(),
  };
});
vi.mock(runtime.ui, () => ({ SetStepNav: () => null }));
vi.mock(runtime.templates, () => ({
  DefaultTemplate: ({ children }: { children: ReactNode }) => children,
}));
vi.mock("admin/community-api", async (original) => ({
  ...(await original<object>()),
  call: runtime.call,
}));
import { ThreadsView } from "admin/community-views";

const props = {
  initPageResult: {
    req: { user: { collection: "users", role: "owner" } },
    visibleEntities: {},
  },
} as unknown as AdminViewServerProps;

const live = `user-${"a".repeat(32)}`;
const gone = `user-${"d".repeat(32)}`;
const proposer = (
  id: string,
  status: OperatorThreadProposer["status"],
): OperatorThreadProposer => ({
  id,
  handle: status === "deleted" ? "deleted-proposer" : "live-proposer",
  displayName: status === "deleted" ? "已注销用户" : "Synthetic proposer",
  status,
});
const thread = (
  n: string,
  title: string,
  by?: OperatorThreadProposer,
): OperatorThread => ({
  id: `thread-${n.repeat(32)}`,
  title,
  description: "",
  tags: [],
  status: "open",
  hidden: false,
  position: 0,
  version: 1,
  postCount: 0,
  createdBy: by === undefined ? "owner" : "user",
  createdAt: "2026-11-29T00:00:00.000Z",
  updatedAt: "2026-11-29T00:00:00.000Z",
  ...(by === undefined ? {} : { proposer: by }),
});
const pageOf = (
  items: OperatorThread[],
  total = items.length,
  page = 1,
): OperatorThreadPage => ({ items, total, page, pageSize: 50 });

/** Every read-threads input the page sent, in order. */
const readInputs = () =>
  runtime.call.mock.calls
    .filter(([name]) => name === "read-threads")
    .map(([, input]) => input as Record<string, unknown>);

beforeEach(() => {
  runtime.call.mockReset();
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe("Admin 话题管理 and proposed Threads", () => {
  it("names a proposer on a member's Thread only, and says when the account is gone", async () => {
    runtime.call.mockImplementation(async (name: string) => {
      if (name === "read-threads")
        return pageOf([
          thread("1", "Operator thread"),
          thread("2", "Live proposal", proposer(live, "active")),
          thread("3", "Orphan proposal", proposer(gone, "deleted")),
        ]);
      throw new Error(`Unexpected test operation ${name}`);
    });
    const { container } = render(createElement(ThreadsView, props));
    await screen.findByText("Orphan proposal");
    const lines = [...container.querySelectorAll("[data-thread-proposer]")];
    expect(
      lines.map((line) => line.getAttribute("data-thread-proposer")),
    ).toEqual([live, gone]);
    expect(lines[0]!.textContent).toBe(
      "发起人 Synthetic proposer（@live-proposer）",
    );
    expect(lines[1]!.textContent).toBe(
      "发起人 已注销用户（@deleted-proposer） · 已注销",
    );
    const operatorRow = container.querySelector(
      `[data-thread-row="thread-${"1".repeat(32)}"]`,
    );
    expect(operatorRow?.querySelector("[data-thread-proposer]")).toBeNull();
    // The first read is the whole list, every Thread hidden or not.
    expect(readInputs()).toEqual([
      { page: 1, pageSize: 50, includeHidden: true },
    ]);
  });

  it("filters by 来源, and 全部 sends no origin", async () => {
    runtime.call.mockImplementation(async (name: string) => {
      if (name === "read-threads") return pageOf([thread("1", "Some thread")]);
      throw new Error(`Unexpected test operation ${name}`);
    });
    render(createElement(ThreadsView, props));
    await screen.findByText("Some thread");
    const origin = screen.getByLabelText("来源");
    expect(
      [...(origin as HTMLSelectElement).options].map((option) => option.text),
    ).toEqual(["全部", "用户发起", "运营创建"]);
    fireEvent.change(origin, { target: { value: "user" } });
    await waitFor(() => expect(readInputs()).toHaveLength(2));
    fireEvent.change(origin, { target: { value: "operator" } });
    await waitFor(() => expect(readInputs()).toHaveLength(3));
    fireEvent.change(origin, { target: { value: "all" } });
    await waitFor(() => expect(readInputs()).toHaveLength(4));
    expect(readInputs()).toEqual([
      { page: 1, pageSize: 50, includeHidden: true },
      { page: 1, pageSize: 50, includeHidden: true, origin: "user" },
      { page: 1, pageSize: 50, includeHidden: true, origin: "operator" },
      { page: 1, pageSize: 50, includeHidden: true },
    ]);
  });

  it("narrows the list to one proposer from the 发起人 line, and clears it", async () => {
    runtime.call.mockImplementation(async (name: string) => {
      if (name === "read-threads")
        return pageOf([thread("2", "Live proposal", proposer(live, "active"))]);
      throw new Error(`Unexpected test operation ${name}`);
    });
    const { container } = render(createElement(ThreadsView, props));
    await screen.findByText("Live proposal");
    expect(
      screen.getByRole("heading", { level: 2, name: "全部话题（1）" }),
    ).toBeTruthy();
    fireEvent.click(
      screen.getByRole("button", {
        name: "Synthetic proposer（@live-proposer）",
      }),
    );
    await waitFor(() => expect(readInputs()).toHaveLength(2));
    expect(readInputs()[1]).toEqual({
      page: 1,
      pageSize: 50,
      includeHidden: true,
      proposerId: live,
    });
    const chip = container.querySelector("[data-threads-proposer-filter]");
    expect(chip?.getAttribute("data-threads-proposer-filter")).toBe(live);
    expect(chip?.textContent).toContain(
      "仅显示发起人 Synthetic proposer（@live-proposer）",
    );
    await screen.findByRole("heading", { level: 2, name: "筛选结果（1）" });
    // A proposer and an origin narrow together.
    fireEvent.change(screen.getByLabelText("来源"), {
      target: { value: "user" },
    });
    await waitFor(() => expect(readInputs()).toHaveLength(3));
    expect(readInputs()[2]).toEqual({
      page: 1,
      pageSize: 50,
      includeHidden: true,
      origin: "user",
      proposerId: live,
    });
    fireEvent.click(screen.getByRole("button", { name: "清除" }));
    await waitFor(() => expect(readInputs()).toHaveLength(4));
    expect(readInputs()[3]).toEqual({
      page: 1,
      pageSize: 50,
      includeHidden: true,
      origin: "user",
    });
    expect(
      container.querySelector("[data-threads-proposer-filter]"),
    ).toBeNull();
  });

  it("pages past the first 50 Threads and back", async () => {
    runtime.call.mockImplementation(
      async (name: string, input: { page: number }) => {
        if (name === "read-threads")
          return pageOf(
            [thread(String(input.page), `Thread on page ${input.page}`)],
            120,
            input.page,
          );
        throw new Error(`Unexpected test operation ${name}`);
      },
    );
    const { container } = render(createElement(ThreadsView, props));
    await screen.findByText("Thread on page 1");
    const pager = () =>
      container.querySelector("[data-threads-pager]")?.textContent ?? "";
    expect(pager()).toContain("共 120 项 · 第 1 / 3 页");
    const previous = () => screen.getByRole("button", { name: "上一页" });
    const next = () => screen.getByRole("button", { name: "下一页" });
    expect((previous() as HTMLButtonElement).disabled).toBe(true);
    fireEvent.click(next());
    await screen.findByText("Thread on page 2");
    expect(readInputs()[1]).toEqual({
      page: 2,
      pageSize: 50,
      includeHidden: true,
    });
    expect(pager()).toContain("第 2 / 3 页");
    fireEvent.click(previous());
    await screen.findByText("Thread on page 1");
    expect(readInputs()[2]).toEqual({
      page: 1,
      pageSize: 50,
      includeHidden: true,
    });
  });

  it("stops at the last page", async () => {
    runtime.call.mockImplementation(
      async (name: string, input: { page: number }) => {
        if (name === "read-threads")
          return pageOf(
            [thread(String(input.page), `Thread on page ${input.page}`)],
            120,
            input.page,
          );
        throw new Error(`Unexpected test operation ${name}`);
      },
    );
    render(createElement(ThreadsView, props));
    await screen.findByText("Thread on page 1");
    fireEvent.click(screen.getByRole("button", { name: "下一页" }));
    await screen.findByText("Thread on page 2");
    fireEvent.click(screen.getByRole("button", { name: "下一页" }));
    await screen.findByText("Thread on page 3");
    expect(
      (screen.getByRole("button", { name: "下一页" }) as HTMLButtonElement)
        .disabled,
    ).toBe(true);
  });
});
