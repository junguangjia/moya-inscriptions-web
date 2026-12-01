// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from "vitest";
import { authorClient, AuthorRequestError } from "./author-data";
import {
  loadDiscoverPage,
  mergePasses,
  savePassed,
} from "./discover-queue-state";
import type { DiscoverQueuePage, DiscoverQueueRequest } from "@moya/contracts";
const makeFixtureResumeToken = () =>
  btoa(String.fromCharCode(...crypto.getRandomValues(new Uint8Array(32))))
    .replaceAll("+", "-")
    .replaceAll("/", "_")
    .replace(/=+$/u, "");
const id = "6f8d8a7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f";
let total = 13;
let generation = 0;
const load = {
  owner: null,
  cursor: null,
  start: null,
  restore: false,
  reset: false,
  current: () => true,
  preferences: () => ({}),
};
const serve = (q: DiscoverQueueRequest): DiscoverQueuePage => {
  if (!q.queue) generation++;
  const rows = Array.from({ length: total }, (_, i) => i + 1).filter(
    (n) => n > q.after && !q.passed.includes(n),
  );
  const page = rows.slice(0, q.pageSize);
  return {
    queue: q.queue ?? id,
    ...(q.queue ? {} : { token: makeFixtureResumeToken() }),
    ordinals: page,
    items: page.map((n) => ({
      target: { type: "catalog", id: "fixture-" + n },
      aliases: [],
      authorId: null,
      firstPublishedAt: null,
      kind: "inscription",
      media: null,
      title: "测试" + n,
    })),
    hasMore: rows.length > page.length,
    rankingVersion: "d1:open",
  };
};
beforeEach(() => {
  vi.restoreAllMocks();
  localStorage.clear();
  total = 13;
  generation = 0;
  vi.spyOn(authorClient, "queuePage").mockImplementation(async (q) => serve(q));
});
describe("Discover list starts and shared passes", () => {
  it("keeps a sparse pass across pages, tabs and reloads", async () => {
    total = 30;
    const first = await loadDiscoverPage(load);
    await Promise.all([
      savePassed(first.page.queue, [1, 3]),
      savePassed(first.page.queue, [20]),
    ]);
    const resume = await loadDiscoverPage(load);
    expect(resume.page.ordinals).toEqual([
      2, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14,
    ]);
    const next = await loadDiscoverPage({
      ...load,
      start: resume.start,
      cursor: { queue: id, after: 14 },
    });
    expect(next.page.ordinals).toEqual([
      15, 16, 17, 18, 19, 21, 22, 23, 24, 25, 26, 27,
    ]);
    const restore = await loadDiscoverPage({
      ...load,
      owner: "viewer-A",
      restore: true,
      start: first.start,
    });
    expect(restore.page.ordinals).toEqual(first.page.ordinals);
    await loadDiscoverPage(load);
    expect(generation).toBe(2);
  });
  it("resumes the last unseen card and only confirms an empty tail", async () => {
    const first = await loadDiscoverPage(load);
    await savePassed(id, first.page.ordinals);
    const last = await loadDiscoverPage(load);
    expect(last.page.ordinals).toEqual([13]);
    expect(last.page.hasMore).toBe(false);
    const end = await loadDiscoverPage({
      ...load,
      start: last.start,
      cursor: { queue: id, after: 13 },
    });
    expect(end.page.ordinals).toEqual([]);
    expect(generation).toBe(1);
    await savePassed(id, [13]);
    const round = await loadDiscoverPage(load);
    expect(round.page.ordinals[0]).toBe(1);
    expect(generation).toBe(2);
  });
  it("starts at most one new round on a refused or exhausted first load", async () => {
    total = 0;
    expect((await loadDiscoverPage(load)).page.items).toHaveLength(0);
    expect(generation).toBe(1);
    vi.mocked(authorClient.queuePage).mockRejectedValueOnce(
      new AuthorRequestError(409, "测试"),
    );
    expect((await loadDiscoverPage(load)).page.items).toHaveLength(0);
    expect(generation).toBe(2);
  });
  it("bounds sparse passes and never lowers the prefix", () => {
    const p = mergePasses(
      { after: 0, passed: [] },
      Array.from({ length: 220 }, (_, i) => 2 * i + 2),
    );
    expect(p.passed).toHaveLength(200);
    expect(p.after).toBe(40);
    expect(mergePasses(p, [1, 2]).after).toBe(40);
  });
  it("keeps paginating in memory if a readable storage refuses writes", async () => {
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new DOMException("Storage full", "QuotaExceededError");
    });
    const first = await loadDiscoverPage(load);
    const next = await loadDiscoverPage({
      ...load,
      start: first.start,
      cursor: { queue: first.page.queue, after: 12 },
    });
    expect(next.page.ordinals).toEqual([13]);
    expect(next.replace).toBe(false);
    expect(generation).toBe(1);
  });
});
