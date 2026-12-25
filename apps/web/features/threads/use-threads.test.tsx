// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type { Root } from "react-dom/client";

/*
 * contextual-publish-entry-v1 (#390 r2): a member's confirmed Thread proposal
 * announces THREADS_CHANGED_EVENT, and a mounted 话题 list re-reads its first
 * page at a fresh anchor.
 */
const client = vi.hoisted(() => ({ list: vi.fn() }));
vi.mock("./thread-data", () => ({
  authorClient: { threads: client },
  AuthorRequestError: class extends Error {},
}));
vi.mock("../authors/author-context", () => ({
  useAuthors: () => ({ viewer: null, revision: 0 }),
}));

import { announceThreadsChanged, THREADS_CHANGED_EVENT } from "./thread-events";
import { useThreads } from "./use-threads";

(
  globalThis as typeof globalThis & { IS_REACT_ACT_ENVIRONMENT: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const page = (anchor: string) => ({
  items: [
    {
      id: `thread-${"1".repeat(32)}`,
      title: "示例话题",
      description: "",
      tags: [],
      status: "open",
      heat: 0,
      postCount: 0,
      latestActivityAt: null,
      createdAt: "2026-11-29T00:00:00.000Z",
      unread: null,
    },
  ],
  total: 30,
  page: 1,
  pageSize: 22,
  totalPages: 2,
  anchor,
});

let root: Root | null = null;
const probe: { current: ReturnType<typeof useThreads> | null } = {
  current: null,
};
const Probe = () => {
  probe.current = useThreads();
  return null;
};
const render = async () => {
  const container = document.createElement("div");
  document.body.append(container);
  root = createRoot(container);
  await act(async () => root!.render(<Probe />));
};

beforeEach(() => {
  client.list
    .mockReset()
    .mockResolvedValueOnce(page("2026-11-29T00:00:00.000Z"))
    .mockResolvedValue(page("2026-11-29T00:05:00.000Z"));
});
afterEach(async () => {
  await act(async () => root?.unmount());
  root = null;
  document.body.replaceChildren();
});

describe("useThreads after a member proposes a Thread", () => {
  it("re-reads the first page without an anchor when the event arrives", async () => {
    await render();
    expect(client.list).toHaveBeenCalledTimes(1);
    // Page 2 of the first sequence carries its anchor.
    await act(async () => probe.current!.loadMore());
    expect(client.list).toHaveBeenLastCalledWith({
      page: 2,
      pageSize: 22,
      anchor: "2026-11-29T00:00:00.000Z",
    });
    await act(async () => announceThreadsChanged());
    expect(client.list).toHaveBeenCalledTimes(3);
    expect(client.list).toHaveBeenLastCalledWith({ page: 1, pageSize: 22 });
    expect(probe.current!.state).toMatchObject({
      state: "populated",
      anchor: "2026-11-29T00:05:00.000Z",
    });
  });

  it("stops listening once unmounted", async () => {
    await render();
    expect(client.list).toHaveBeenCalledTimes(1);
    await act(async () => root!.unmount());
    root = null;
    window.dispatchEvent(new Event(THREADS_CHANGED_EVENT));
    expect(client.list).toHaveBeenCalledTimes(1);
  });
});
