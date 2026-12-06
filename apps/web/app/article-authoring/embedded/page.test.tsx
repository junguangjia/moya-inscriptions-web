import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  EmbeddedArticle,
  EmbeddedArticleUnavailable,
} from "../../../features/editorial-content/article-authoring/article-embedded";
import EmbeddedArticlePage from "./page";
import { GET } from "./exit/route";

const { readVisitorAccess } = vi.hoisted(() => ({
  readVisitorAccess: vi.fn(),
}));
vi.mock("next/navigation", () => ({
  notFound: () => {
    throw new Error("NEXT_NOT_FOUND");
  },
}));
vi.mock("../../product-access", () => ({ readVisitorAccess }));
vi.mock("../../formal-request-context", () => ({
  readFormalRequestContext: vi.fn(async () => ({ initialPlatform: "phone" })),
}));
vi.mock(
  "../../../features/editorial-content/article-authoring/article-embedded",
  () => ({
    EmbeddedArticle: () => null,
    EmbeddedArticleUnavailable: () => null,
  }),
);

const open = (query: Record<string, string | string[]> = {}) =>
  EmbeddedArticlePage({ searchParams: Promise.resolve(query) });

beforeEach(() => {
  vi.stubEnv("NODE_ENV", "development");
  readVisitorAccess.mockReset();
  readVisitorAccess.mockResolvedValue({
    state: "granted",
    closedBeta: false,
    token: "synthetic-server-only-session",
  });
});
afterEach(() => vi.unstubAllEnvs());

describe("embedded Article Development route", () => {
  it("selects each supported entry and passes only presentation state to the client", async () => {
    for (const [query, mode] of [
      [{}, "drafts"],
      [{ mode: "new" }, "new"],
      [{ mode: "connections" }, "connections"],
    ] as const) {
      const result = await open(query);
      expect(result.type).toBe(EmbeddedArticle);
      expect(result.props).toEqual({ mode, platform: "phone" });
    }
  });

  it("never reads or exposes article data for guest, restricted, or unavailable sessions", async () => {
    for (const access of [
      { state: "granted", closedBeta: false, token: undefined },
      { state: "sign_in_required" },
      { state: "restricted" },
      { state: "unavailable" },
    ]) {
      readVisitorAccess.mockResolvedValue(access);
      const result = await open({ mode: "new" });
      expect(result.type).toBe(EmbeddedArticleUnavailable);
      expect(result.props).toEqual({ message: expect.any(String) });
    }
  });

  it("rejects ambiguous modes and private draft IDs in the URL", async () => {
    await expect(open({ mode: ["new", "new"] })).rejects.toThrow(
      "NEXT_NOT_FOUND",
    );
    await expect(open({ mode: "foreign" })).rejects.toThrow("NEXT_NOT_FOUND");
    await expect(
      open({ article: `article-${"a".repeat(32)}` }),
    ).rejects.toThrow("NEXT_NOT_FOUND");
    expect(readVisitorAccess).not.toHaveBeenCalled();
  });

  it("keeps the page and its non-cacheable exit sentinel scoped to Development", async () => {
    expect(GET().status).toBe(204);
    expect(GET().headers.get("cache-control")).toBe("no-store");
    vi.stubEnv("NODE_ENV", "production");
    await expect(open()).rejects.toThrow("NEXT_NOT_FOUND");
    expect(readVisitorAccess).not.toHaveBeenCalled();
    expect(GET().status).toBe(404);
  });
});
