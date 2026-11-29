// @vitest-environment jsdom
import { createElement } from "react";
import type { ReactNode } from "react";
import {
  act,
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

  it("steps from the page on screen after a page read fails", async () => {
    let outage = true;
    runtime.call.mockImplementation(
      async (name: string, input: { page: number }) => {
        if (name !== "read-threads")
          throw new Error(`Unexpected test operation ${name}`);
        if (input.page === 2 && outage) {
          outage = false;
          throw new Error("Synthetic outage");
        }
        return pageOf(
          [thread(String(input.page), `Thread on page ${input.page}`)],
          120,
          input.page,
        );
      },
    );
    const { container } = render(createElement(ThreadsView, props));
    await screen.findByText("Thread on page 1");
    const next = () =>
      screen.getByRole("button", { name: "下一页" }) as HTMLButtonElement;
    fireEvent.click(next());
    await screen.findByRole("alert");
    // The rows, the heading and the pager still describe page 1.
    expect(screen.getByText("Thread on page 1")).toBeTruthy();
    expect(
      container.querySelector("[data-threads-pager]")?.textContent,
    ).toContain("第 1 / 3 页");
    expect(
      screen.getByRole("heading", { level: 2, name: "全部话题（120）" }),
    ).toBeTruthy();
    await waitFor(() => expect(next().disabled).toBe(false));
    fireEvent.click(next());
    await screen.findByText("Thread on page 2");
    // The retry asks for page 2 again; page 3 would skip page 2.
    expect(readInputs().map((input) => input.page)).toEqual([1, 2, 2]);
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("keeps the heading on the list shown when a filtered read fails", async () => {
    runtime.call.mockImplementation(
      async (name: string, input: { origin?: string }) => {
        if (name !== "read-threads")
          throw new Error(`Unexpected test operation ${name}`);
        if (input.origin === "user") throw new Error("Synthetic outage");
        return pageOf([thread("1", "Some thread")], 120);
      },
    );
    render(createElement(ThreadsView, props));
    await screen.findByText("Some thread");
    fireEvent.change(screen.getByLabelText("来源"), {
      target: { value: "user" },
    });
    await screen.findByRole("alert");
    expect(
      screen.getByRole("heading", { level: 2, name: "全部话题（120）" }),
    ).toBeTruthy();
  });

  it("goes back to page 1 when 来源, a 发起人 or 清除 changes the filter on page 2", async () => {
    runtime.call.mockImplementation(
      async (name: string, input: { page: number }) => {
        if (name !== "read-threads")
          throw new Error(`Unexpected test operation ${name}`);
        return pageOf(
          [
            thread(
              String(input.page),
              `Proposal on page ${input.page}`,
              proposer(live, "active"),
            ),
          ],
          120,
          input.page,
        );
      },
    );
    render(createElement(ThreadsView, props));
    await screen.findByText("Proposal on page 1");
    const toPageTwo = async () => {
      fireEvent.click(screen.getByRole("button", { name: "下一页" }));
      await screen.findByText("Proposal on page 2");
      expect(readInputs().at(-1)?.page).toBe(2);
    };
    const origin = screen.getByLabelText("来源") as HTMLSelectElement;

    await toPageTwo();
    fireEvent.change(origin, { target: { value: "user" } });
    await screen.findByText("Proposal on page 1");
    expect(readInputs().at(-1)).toEqual({
      page: 1,
      pageSize: 50,
      includeHidden: true,
      origin: "user",
    });

    await toPageTwo();
    fireEvent.click(
      screen.getByRole("button", {
        name: "Synthetic proposer（@live-proposer）",
      }),
    );
    await screen.findByText("Proposal on page 1");
    expect(readInputs().at(-1)).toEqual({
      page: 1,
      pageSize: 50,
      includeHidden: true,
      origin: "user",
      proposerId: live,
    });

    await toPageTwo();
    const clear = screen.getByRole("button", { name: "清除" });
    clear.focus();
    fireEvent.click(clear);
    // The chip leaves with its 清除 button; focus stays in the filters.
    expect(document.activeElement).toBe(origin);
    await screen.findByText("Proposal on page 1");
    expect(readInputs().at(-1)).toEqual({
      page: 1,
      pageSize: 50,
      includeHidden: true,
      origin: "user",
    });
    expect(document.activeElement).toBe(origin);
  });

  it("holds the filters and pager during a write, then reloads the page on screen", async () => {
    let finishWrite: (thread: OperatorThread) => void = () => undefined;
    runtime.call.mockImplementation(
      async (name: string, input: { page: number }) => {
        if (name === "update-thread")
          return new Promise<OperatorThread>((resolve) => {
            finishWrite = resolve;
          });
        if (name !== "read-threads")
          throw new Error(`Unexpected test operation ${name}`);
        return pageOf(
          [
            thread(
              String(input.page),
              `Proposal on page ${input.page}`,
              proposer(live, "active"),
            ),
          ],
          120,
          input.page,
        );
      },
    );
    render(createElement(ThreadsView, props));
    await screen.findByText("Proposal on page 1");
    fireEvent.click(screen.getByRole("button", { name: "下一页" }));
    await screen.findByText("Proposal on page 2");
    fireEvent.click(screen.getByRole("button", { name: "隐藏" }));
    await waitFor(() =>
      expect(
        (screen.getByLabelText("来源") as HTMLSelectElement).disabled,
      ).toBe(true),
    );
    for (const name of [
      "上一页",
      "下一页",
      "Synthetic proposer（@live-proposer）",
    ])
      expect(
        (screen.getByRole("button", { name }) as HTMLButtonElement).disabled,
      ).toBe(true);
    finishWrite(thread("2", "Proposal on page 2", proposer(live, "active")));
    await screen.findByText("隐藏话题已完成。");
    await waitFor(() => expect(readInputs()).toHaveLength(3));
    expect(readInputs()[2]).toEqual({
      page: 2,
      pageSize: 50,
      includeHidden: true,
    });
    await waitFor(() =>
      expect(
        (screen.getByLabelText("来源") as HTMLSelectElement).disabled,
      ).toBe(false),
    );
  });

  it("never lets a slow earlier read replace a newer filter's answer", async () => {
    const pending = new Map<string, (page: OperatorThreadPage) => void>();
    runtime.call.mockImplementation(
      async (name: string, input: { origin?: string }) => {
        if (name !== "read-threads")
          throw new Error(`Unexpected test operation ${name}`);
        if (input.origin === undefined)
          return pageOf([thread("1", "Every thread")]);
        return new Promise<OperatorThreadPage>((resolve) => {
          pending.set(input.origin!, resolve);
        });
      },
    );
    render(createElement(ThreadsView, props));
    await screen.findByText("Every thread");
    const origin = screen.getByLabelText("来源");
    fireEvent.change(origin, { target: { value: "user" } });
    await waitFor(() => expect(pending.has("user")).toBe(true));
    fireEvent.change(origin, { target: { value: "operator" } });
    await waitFor(() => expect(pending.has("operator")).toBe(true));
    pending.get("operator")!(pageOf([thread("3", "Operator thread")]));
    await screen.findByText("Operator thread");
    await act(async () => {
      pending.get("user")!(
        pageOf([thread("2", "User thread", proposer(live, "active"))]),
      );
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
    expect(screen.queryByText("User thread")).toBeNull();
    expect(screen.getByText("Operator thread")).toBeTruthy();
    expect(
      screen.getByRole("heading", { level: 2, name: "筛选结果（1）" }),
    ).toBeTruthy();
  });
});
