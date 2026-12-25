import { beforeEach, describe, expect, it, vi } from "vitest";

const { loadHomeCatalogStateMock, loadTimelineStartMock } = vi.hoisted(() => ({
  loadHomeCatalogStateMock: vi.fn(),
  loadTimelineStartMock: vi.fn(),
}));

vi.mock("../home/load-home-catalog", () => ({
  loadHomeCatalogState: loadHomeCatalogStateMock,
  visitorCatalogSource: () => undefined,
}));
vi.mock("../home/timeline/load-timeline-start", () => ({
  loadTimelineStart: loadTimelineStartMock,
}));

import { loadProductionProductStates } from "./load-production-product-states";

import type { CatalogId, CatalogKind, CatalogPage } from "@moya/contracts";
import type { HomeCatalogState } from "../home/catalog-state";

type PopulatedHomeCatalogState = Extract<
  HomeCatalogState,
  { readonly state: "populated" }
>;

const page = (id: string, kind: CatalogKind): CatalogPage => ({
  items: [{ aliases: [], id: id as CatalogId, kind, title: id }],
  page: 1,
  pageSize: 24,
  total: 1,
  totalPages: 1,
});

const populated = (
  id: string,
  kind: CatalogKind,
): PopulatedHomeCatalogState => ({
  page: page(id, kind),
  state: "populated",
});

const empty = (): HomeCatalogState => ({
  page: {
    items: [],
    page: 1,
    pageSize: 24,
    total: 0,
    totalPages: 0,
  },
  state: "empty",
});

beforeEach(() => {
  loadHomeCatalogStateMock.mockReset();
  loadTimelineStartMock.mockReset();
  loadTimelineStartMock.mockResolvedValue(null);
});

describe("Production Product states", () => {
  it("loads the three frozen Catalog pages and composes truthful Production states", async () => {
    const discover = populated("runtime-discover", "inscription");
    const inscriptions = populated("runtime-inscription", "inscription");
    const calligraphy = populated("runtime-calligraphy", "calligraphy");
    loadHomeCatalogStateMock.mockImplementation(
      (query?: { readonly kind?: CatalogKind }) => {
        if (query?.kind === "inscription") {
          return Promise.resolve(inscriptions);
        }
        if (query?.kind === "calligraphy") {
          return Promise.resolve(calligraphy);
        }
        return Promise.resolve(discover);
      },
    );

    const states = await loadProductionProductStates();

    expect(loadHomeCatalogStateMock).toHaveBeenCalledTimes(3);
    expect(loadHomeCatalogStateMock.mock.calls.map(([query]) => query)).toEqual(
      [
        { page: "1", pageSize: "24" },
        { kind: "inscription", page: "1", pageSize: "24" },
        { kind: "calligraphy", page: "1", pageSize: "24" },
      ],
    );
    expect(states).toEqual({
      calligraphy: {
        categories: {
          all: calligraphy,
          ink: { state: "classification-unavailable" },
          rubbing: { state: "classification-unavailable" },
        },
        classificationSource: "runtime-unclassified",
      },
      home: {
        discover: {
          items: discover.page.items,
          state: "populated",
        },
        timeline: { state: "loading" },
        topics: { state: "unavailable" },
      },
      inscriptions,
    });
    expect(states.inscriptions).toBe(inscriptions);
    expect(states.calligraphy.categories.all).toBe(calligraphy);
  });

  it("preserves unavailable, error, and empty states without fallback records", async () => {
    const discover: HomeCatalogState = { state: "unavailable" };
    const inscriptions: HomeCatalogState = { state: "unexpected-error" };
    const calligraphy = empty();
    loadHomeCatalogStateMock.mockImplementation(
      (query?: { readonly kind?: CatalogKind }) => {
        if (query?.kind === "inscription") {
          return Promise.resolve(inscriptions);
        }
        if (query?.kind === "calligraphy") {
          return Promise.resolve(calligraphy);
        }
        return Promise.resolve(discover);
      },
    );

    await expect(loadProductionProductStates()).resolves.toEqual({
      calligraphy: {
        categories: {
          all: calligraphy,
          ink: { state: "classification-unavailable" },
          rubbing: { state: "classification-unavailable" },
        },
        classificationSource: "runtime-unclassified",
      },
      home: {
        discover: { state: "unavailable" },
        timeline: { state: "loading" },
        topics: { state: "unavailable" },
      },
      inscriptions,
    });
  });
});

describe("the timeline's beginning on the home page (timeline-fast-load-v1)", () => {
  const SYNTHETIC_SESSION = `synthetic_${"s".repeat(33)}`;
  const start = {
    manifest: { version: "f".repeat(32), parts: [] },
    entries: [],
  };
  const after = <T>(ms: number, value: T) =>
    new Promise<T>((resolve) => {
      setTimeout(() => resolve(value), ms);
    });
  /** The page's own reads, each taking this long. */
  const readsTake = (ms: number) =>
    loadHomeCatalogStateMock.mockImplementation(() =>
      ms === 0
        ? Promise.resolve({ state: "unavailable" })
        : after(ms, { state: "unavailable" }),
    );
  /** When the page's states were ready, on a clock the case moves itself. */
  const load = async (
    ...args: Parameters<typeof loadProductionProductStates>
  ) => {
    vi.useFakeTimers();
    try {
      const began = Date.now();
      let ready: number | null = null;
      const loading = loadProductionProductStates(...args).then((states) => {
        ready = Date.now() - began;
        return states;
      });
      await vi.advanceTimersByTimeAsync(0);
      while (ready === null && Date.now() - began < 1_000)
        await vi.advanceTimersByTimeAsync(1);
      expect(ready).not.toBeNull();
      return { home: (await loading).home, ready };
    } finally {
      vi.useRealTimers();
    }
  };

  beforeEach(() => {
    readsTake(0);
  });

  it("goes with the page, read with the visitor's session", async () => {
    loadTimelineStartMock.mockResolvedValue(start);
    const { home, ready } = await load(SYNTHETIC_SESSION);
    expect(home.timelineStart).toBe(start);
    expect(home.timeline).toEqual({ state: "loading" });
    expect(ready).toBe(0);
    expect(loadTimelineStartMock).toHaveBeenCalledExactlyOnceWith(
      SYNTHETIC_SESSION,
    );
  });

  it("leaves the page as it was when there is none, or its read breaks", async () => {
    const none = await load();
    expect(none.home).not.toHaveProperty("timelineStart");
    expect(none.ready).toBe(0);
    loadTimelineStartMock.mockRejectedValue(new Error("synthetic"));
    const broken = await load();
    expect(broken.home).not.toHaveProperty("timelineStart");
    expect(broken.ready).toBe(0);
  });

  it("never holds a page whose own reads took their time", async () => {
    loadTimelineStartMock.mockReturnValue(new Promise(() => undefined));
    readsTake(180);
    const { home, ready } = await load();
    expect(home).not.toHaveProperty("timelineStart");
    expect(ready).toBe(180);
  });

  it("gives up 50 ms from the start when those reads answered at once", async () => {
    loadTimelineStartMock.mockReturnValue(new Promise(() => undefined));
    const { home, ready } = await load();
    expect(home).not.toHaveProperty("timelineStart");
    expect(ready).toBe(50);
  });

  it.each([
    ["right after reads that answered at once", 30, 0, 30],
    ["before reads that take longer", 120, 180, 180],
  ])("is taken when it comes %s", async (_, startMs, readsMs, readyAt) => {
    loadTimelineStartMock.mockImplementation(() => after(startMs, start));
    readsTake(readsMs);
    const { home, ready } = await load();
    expect(home.timelineStart).toBe(start);
    expect(ready).toBe(readyAt);
  });
});
