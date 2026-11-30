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
  within,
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

  it("announces the whole pager status, never only the number that moved", async () => {
    runtime.call.mockImplementation(
      async (name: string, input: { page: number; origin?: string }) => {
        if (name !== "read-threads")
          throw new Error(`Unexpected test operation ${name}`);
        return input.origin === "user"
          ? pageOf([thread("7", "User thread", proposer(live, "active"))], 7)
          : pageOf(
              [thread(String(input.page), `Thread on page ${input.page}`)],
              120,
              input.page,
            );
      },
    );
    const { container } = render(createElement(ThreadsView, props));
    await screen.findByText("Thread on page 1");
    const region = () => {
      const regions = container.querySelectorAll(
        "[data-threads-pager] [aria-live]",
      );
      expect(regions).toHaveLength(1);
      return regions[0]!;
    };
    expect(region().getAttribute("aria-live")).toBe("polite");
    expect(region().getAttribute("aria-atomic")).toBe("true");
    // One text node, so an update replaces the whole status at once.
    const status = () => [...region().childNodes].map((node) => node.nodeValue);
    expect(status()).toEqual(["共 120 项 · 第 1 / 3 页"]);
    fireEvent.click(screen.getByRole("button", { name: "下一页" }));
    await screen.findByText("Thread on page 2");
    expect(status()).toEqual(["共 120 项 · 第 2 / 3 页"]);
    expect(region().getAttribute("aria-atomic")).toBe("true");
    fireEvent.change(screen.getByLabelText("来源"), {
      target: { value: "user" },
    });
    await screen.findByText("User thread");
    expect(status()).toEqual(["共 7 项 · 第 1 / 1 页"]);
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

  it("puts 来源 back on the list shown when a filtered read fails", async () => {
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
    const origin = screen.getByLabelText("来源") as HTMLSelectElement;
    fireEvent.change(origin, { target: { value: "user" } });
    const alert = await screen.findByRole("alert");
    expect(alert.textContent).toContain(
      "未能读取所选的话题列表，下方仍是之前的结果。",
    );
    // The heading, the rows and 来源 all describe the unfiltered list.
    expect(
      screen.getByRole("heading", { level: 2, name: "全部话题（120）" }),
    ).toBeTruthy();
    expect(screen.getByText("Some thread")).toBeTruthy();
    expect(origin.value).toBe("all");
    // Nothing re-reads behind the alert, so it stays until the next choice.
    await act(async () => {
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
    expect(readInputs()).toHaveLength(2);
    expect(screen.getByRole("alert")).toBeTruthy();
    // Choosing 用户发起 again retries it.
    fireEvent.change(origin, { target: { value: "user" } });
    await waitFor(() => expect(readInputs()).toHaveLength(3));
    expect(readInputs()[2]).toEqual({
      page: 1,
      pageSize: 50,
      includeHidden: true,
      origin: "user",
    });
  });

  it("drops the 发起人 chip when its read fails, so 下一页 keeps every filter on screen", async () => {
    runtime.call.mockImplementation(
      async (
        name: string,
        input: { page: number; origin?: string; proposerId?: string },
      ) => {
        if (name !== "read-threads")
          throw new Error(`Unexpected test operation ${name}`);
        if (input.proposerId !== undefined) throw new Error("Synthetic outage");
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
    const { container } = render(createElement(ThreadsView, props));
    await screen.findByText("Proposal on page 1");
    const origin = screen.getByLabelText("来源") as HTMLSelectElement;
    fireEvent.change(origin, { target: { value: "user" } });
    await screen.findByRole("heading", { level: 2, name: "筛选结果（120）" });
    fireEvent.click(
      screen.getByRole("button", {
        name: "Synthetic proposer（@live-proposer）",
      }),
    );
    const alert = await screen.findByRole("alert");
    expect(alert.textContent).toContain(
      "未能读取所选的话题列表，下方仍是之前的结果。",
    );
    expect(readInputs().at(-1)).toEqual({
      page: 1,
      pageSize: 50,
      includeHidden: true,
      origin: "user",
      proposerId: live,
    });
    // No chip claims 仅显示发起人 over rows that are not narrowed to them;
    // the 来源 shown, which did load, stays.
    await waitFor(() =>
      expect(
        container.querySelector("[data-threads-proposer-filter]"),
      ).toBeNull(),
    );
    expect(container.textContent).not.toContain("仅显示发起人");
    expect(origin.value).toBe("user");
    expect(
      screen.getByRole("heading", { level: 2, name: "筛选结果（120）" }),
    ).toBeTruthy();
    expect(screen.getByText("Proposal on page 1")).toBeTruthy();
    // 下一页 steps through exactly what the controls show.
    fireEvent.click(screen.getByRole("button", { name: "下一页" }));
    await screen.findByText("Proposal on page 2");
    expect(readInputs().at(-1)).toEqual({
      page: 2,
      pageSize: 50,
      includeHidden: true,
      origin: "user",
    });
    expect(origin.value).toBe("user");
    expect(screen.queryByRole("alert")).toBeNull();
  });

  it("keeps a 发起人 whose read failed out of the reload after a write", async () => {
    let outage = true;
    runtime.call.mockImplementation(
      async (name: string, input: { page: number; proposerId?: string }) => {
        if (name === "update-thread") {
          // The outage is over by the time the Owner acts on a row.
          outage = false;
          return thread("1", "Operator thread on page 1");
        }
        if (name !== "read-threads")
          throw new Error(`Unexpected test operation ${name}`);
        if (input.proposerId !== undefined) {
          if (outage) throw new Error("Synthetic outage");
          return pageOf([
            thread("2", "Only the proposer's thread", proposer(live, "active")),
          ]);
        }
        return pageOf(
          [
            thread("1", `Operator thread on page ${input.page}`),
            thread(
              "2",
              `Proposal on page ${input.page}`,
              proposer(live, "active"),
            ),
          ],
          120,
          input.page,
        );
      },
    );
    const { container } = render(createElement(ThreadsView, props));
    await screen.findByText("Operator thread on page 1");
    fireEvent.click(
      screen.getByRole("button", {
        name: "Synthetic proposer（@live-proposer）",
      }),
    );
    const alert = await screen.findByRole("alert");
    expect(alert.textContent).toContain(
      "未能读取所选的话题列表，下方仍是之前的结果。",
    );
    expect(readInputs().at(-1)).toHaveProperty("proposerId", live);
    await waitFor(() =>
      expect(
        container.querySelector("[data-threads-proposer-filter]"),
      ).toBeNull(),
    );
    const operatorRow = container.querySelector<HTMLElement>(
      `[data-thread-row="thread-${"1".repeat(32)}"]`,
    )!;
    fireEvent.click(within(operatorRow).getByRole("button", { name: "隐藏" }));
    await screen.findByText("隐藏话题已完成。");
    await waitFor(() => expect(readInputs()).toHaveLength(3));
    // The reload repeats the list on screen, not the proposer that failed.
    expect(readInputs()[2]).toEqual({
      page: 1,
      pageSize: 50,
      includeHidden: true,
    });
    await waitFor(() => expect(screen.queryByRole("alert")).toBeNull());
    expect(
      container.querySelector("[data-threads-proposer-filter]"),
    ).toBeNull();
    expect(
      screen.getByRole("heading", { level: 2, name: "全部话题（120）" }),
    ).toBeTruthy();
    expect(screen.getByText("Operator thread on page 1")).toBeTruthy();
    expect(screen.queryByText("Only the proposer's thread")).toBeNull();
    // 下一页 still steps through the whole list.
    const next = () =>
      screen.getByRole("button", { name: "下一页" }) as HTMLButtonElement;
    await waitFor(() => expect(next().disabled).toBe(false));
    fireEvent.click(next());
    await screen.findByText("Operator thread on page 2");
    expect(readInputs().at(-1)).toEqual({
      page: 2,
      pageSize: 50,
      includeHidden: true,
    });
  });

  it("keeps the controls when the reload after a write fails", async () => {
    let outage = false;
    runtime.call.mockImplementation(
      async (name: string, input: { origin?: string }) => {
        if (name === "update-thread") {
          outage = true;
          return thread("2", "User thread", proposer(live, "active"));
        }
        if (name !== "read-threads")
          throw new Error(`Unexpected test operation ${name}`);
        if (outage) throw new Error("Synthetic outage");
        return input.origin === "user"
          ? pageOf([thread("2", "User thread", proposer(live, "active"))], 7)
          : pageOf([thread("1", "Some thread")], 120);
      },
    );
    render(createElement(ThreadsView, props));
    await screen.findByText("Some thread");
    const origin = screen.getByLabelText("来源") as HTMLSelectElement;
    fireEvent.change(origin, { target: { value: "user" } });
    await screen.findByText("User thread");
    fireEvent.click(screen.getByRole("button", { name: "隐藏" }));
    await screen.findByText("隐藏话题已完成。");
    const alert = await screen.findByRole("alert");
    // The list on screen is still the one the controls chose.
    expect(alert.textContent).not.toContain("下方仍是之前的结果");
    expect(origin.value).toBe("user");
    expect(
      screen.getByRole("heading", { level: 2, name: "筛选结果（7）" }),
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

  it("never lets a slow earlier read that fails put 来源 back or raise an alert", async () => {
    const pending = new Map<
      string,
      {
        readonly resolve: (page: OperatorThreadPage) => void;
        readonly reject: (failure: Error) => void;
      }
    >();
    runtime.call.mockImplementation(
      async (name: string, input: { origin?: string }) => {
        if (name !== "read-threads")
          throw new Error(`Unexpected test operation ${name}`);
        if (input.origin === undefined)
          return pageOf([thread("1", "Every thread")], 120);
        return new Promise<OperatorThreadPage>((resolve, reject) => {
          pending.set(input.origin!, { resolve, reject });
        });
      },
    );
    const { container } = render(createElement(ThreadsView, props));
    await screen.findByText("Every thread");
    const origin = screen.getByLabelText("来源") as HTMLSelectElement;
    fireEvent.change(origin, { target: { value: "user" } });
    await waitFor(() => expect(pending.has("user")).toBe(true));
    fireEvent.change(origin, { target: { value: "operator" } });
    await waitFor(() => expect(pending.has("operator")).toBe(true));
    // 用户发起 fails after 运营创建 was asked; nothing waits for its answer.
    await act(async () => {
      pending.get("user")!.reject(new Error("Synthetic outage"));
      await new Promise((resolve) => setTimeout(resolve, 0));
    });
    expect(origin.value).toBe("operator");
    expect(screen.queryByRole("alert")).toBeNull();
    // The 运营创建 read is still the one in flight.
    expect(
      container.querySelector("[data-threads-list]")?.getAttribute("aria-busy"),
    ).toBe("true");
    pending.get("operator")!.resolve(pageOf([thread("3", "Operator thread")]));
    await screen.findByText("Operator thread");
    // The select, the heading and the rows all describe 运营创建.
    expect(origin.value).toBe("operator");
    expect(screen.queryByRole("alert")).toBeNull();
    expect(
      screen.getByRole("heading", { level: 2, name: "筛选结果（1）" }),
    ).toBeTruthy();
    expect(screen.queryByText("Every thread")).toBeNull();
  });
});
