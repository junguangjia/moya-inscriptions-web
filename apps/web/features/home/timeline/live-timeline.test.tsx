// @vitest-environment jsdom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  createTimelineFixture,
  cutTimeline,
} from "../../../qa/home/timeline-fixture";
import { timelineStartOf } from "./timeline-model";

import type { TimelineEntry, TimelinePart } from "@moya/contracts";
import type { Root } from "react-dom/client";

(
  globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const client = vi.hoisted(() => ({
  accountEpoch: vi.fn(() => 0),
  timeline: vi.fn(),
  timelineManifest: vi.fn(),
  timelinePart: vi.fn(),
  timelinePostCounts: vi.fn(),
}));
const author = vi.hoisted(() => ({
  checking: false,
  viewer: null as { id: string } | null,
}));
vi.mock("../../authors/author-context", () => ({
  useAuthors: () => author,
  useOptionalAuthors: () => author,
}));
vi.mock("../../authors/author-data", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../../authors/author-data")>()),
  authorClient: client,
}));
vi.mock("../../product-shell/product-shell", () => ({
  useProductShell: () => ({
    openCatalog: vi.fn(),
    platform: "phone",
    readActiveScrollTop: () => 0,
    restoreActiveScrollTop: vi.fn(),
  }),
}));

const entries = [
  {
    id: "row-1",
    title: "虚构南寺碑",
    fullTitle: "唐虚构南寺碑",
    startYear: 700,
    endYear: 700,
    precision: "year",
    dateLabel: "虚元八年",
    onAxis: true,
    chapter: "唐",
    polity: "唐",
    disputed: false,
    groupId: null,
    groupTitle: null,
    province: "虚构西州",
    holder: "虚构碑林",
    catalogId: null,
    media: null,
  },
] as unknown as readonly TimelineEntry[];

let container: HTMLDivElement;
let root: Root;

/**
 * The session cache lives in the module, so each case imports it afresh. The
 * Backend here does not know the manifest: its whole read stands in.
 */
const load = async () => {
  const { AuthorRequestError } = await import("../../authors/author-data");
  client.timelineManifest.mockRejectedValue(
    new AuthorRequestError(404, "Not Found"),
  );
  return (await import("./live-timeline")).LiveTimeline;
};

const flush = async () => {
  await act(async () => {
    for (let turn = 0; turn < 20; turn += 1) await Promise.resolve();
  });
};

const feedState = () =>
  container
    .querySelector("[data-timeline-feed]")
    ?.getAttribute("data-timeline-state");

beforeEach(() => {
  vi.resetModules();
  author.checking = false;
  author.viewer = null;
  client.accountEpoch.mockReturnValue(0);
  client.timelineManifest.mockReset();
  client.timelinePart.mockReset();
  client.timeline.mockReset();
  client.timelinePostCounts.mockReset();
  client.timelinePostCounts.mockResolvedValue({ counts: {} });
  container = document.createElement("div");
  document.body.append(container);
  root = createRoot(container);
});

afterEach(() => {
  act(() => root.unmount());
  container.remove();
});

describe("LiveTimeline over a Backend without the manifest", () => {
  it("starts a new read when the account changed during the first one", async () => {
    let refuse: (reason: Error) => void = () => undefined;
    client.timeline.mockReturnValueOnce(
      new Promise((_, reject) => {
        refuse = reject;
      }),
    );
    const LiveTimeline = await load();
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timeline).toHaveBeenCalledOnce();
    author.checking = true;
    act(() => root.render(<LiveTimeline active />));
    client.accountEpoch.mockReturnValue(1);
    client.timeline.mockResolvedValue({ entries });
    author.checking = false;
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timeline).toHaveBeenCalledTimes(2);
    expect(feedState()).toBe("populated");
    await act(async () => refuse(new Error("account changed")));
    await flush();
    expect(feedState()).toBe("populated");
  });

  it("waits for the account check before its first read", async () => {
    author.checking = true;
    client.timeline.mockResolvedValue({ entries });
    const LiveTimeline = await load();
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timeline).not.toHaveBeenCalled();
    expect(feedState()).toBe("loading");
    author.checking = false;
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timeline).toHaveBeenCalledOnce();
    expect(feedState()).toBe("populated");
  });

  it("refreshes an aged list in place when the feed comes back", async () => {
    client.timeline.mockResolvedValue({ entries });
    const LiveTimeline = await load();
    await act(async () => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timeline).toHaveBeenCalledOnce();
    act(() => root.render(<LiveTimeline active={false} />));
    const now = Date.now();
    const clock = vi.spyOn(Date, "now").mockReturnValue(now + 300_000);
    // A failed refresh keeps what is on screen.
    client.timeline.mockRejectedValueOnce(new Error("offline"));
    await act(async () => root.render(<LiveTimeline active />));
    await flush();
    clock.mockRestore();
    expect(client.timeline).toHaveBeenCalledTimes(2);
    expect(feedState()).toBe("populated");
  });

  it("refreshes after an image fails, at most once a minute", async () => {
    const withSource = (src: string) =>
      ["row-1", "row-2", "row-3"].map((id, index) => ({
        ...entries[0],
        id,
        startYear: 700 + index,
        endYear: 700 + index,
        media: {
          id: `media-${id}`,
          kind: "image",
          src,
          alt: "虚构南寺碑",
          width: 1200,
          height: 800,
        },
      }));
    const expired = "https://media.example.invalid/expired.webp";
    const fresh = "https://media.example.invalid/fresh.webp";
    client.timeline.mockResolvedValue({ entries: withSource(expired) });
    const LiveTimeline = await load();
    await act(async () => root.render(<LiveTimeline active />));
    await flush();
    const failOne = async () => {
      const image = container.querySelector<HTMLImageElement>(
        `img[src="${expired}"]`,
      );
      expect(image).not.toBeNull();
      await act(async () => image!.dispatchEvent(new Event("error")));
      await flush();
    };
    // Seconds after the fetch, a failure says nothing about the URLs' age.
    await failOne();
    expect(client.timeline).toHaveBeenCalledOnce();
    const now = Date.now();
    const clock = vi.spyOn(Date, "now").mockReturnValue(now + 61_000);
    client.timeline.mockResolvedValue({ entries: withSource(fresh) });
    await failOne();
    clock.mockRestore();
    expect(client.timeline).toHaveBeenCalledTimes(2);
    // Every row takes its new URL, including the two that had failed.
    expect(container.querySelectorAll(`img[src="${fresh}"]`).length).toBe(3);
    expect(container.querySelector(`img[src="${expired}"]`)).toBeNull();
  });

  it("retries a failed image after a refresh even when its URL is the same", async () => {
    const stable = entries.map((entry) => ({
      ...entry,
      media: {
        id: "media-1",
        kind: "image",
        src: "https://media.example.invalid/stable.webp",
        alt: "虚构南寺碑",
        width: 1200,
        height: 800,
      },
    }));
    client.timeline.mockResolvedValue({ entries: stable });
    const LiveTimeline = await load();
    await act(async () => root.render(<LiveTimeline active />));
    await flush();
    const now = Date.now();
    const clock = vi.spyOn(Date, "now").mockReturnValue(now + 61_000);
    client.timeline.mockResolvedValue({
      entries: stable.map((entry) => ({ ...entry })),
    });
    const image = container.querySelector("img");
    await act(async () => image!.dispatchEvent(new Event("error")));
    await flush();
    clock.mockRestore();
    expect(client.timeline).toHaveBeenCalledTimes(2);
    expect(container.querySelector("img")).not.toBeNull();
  });

  it("never fetches before the feed is active", async () => {
    const LiveTimeline = await load();
    act(() => root.render(<LiveTimeline active={false} />));
    await flush();
    expect(client.timeline).not.toHaveBeenCalled();
    expect(feedState()).toBe("loading");
  });

  it("fetches on first activation and caches for the session", async () => {
    client.timeline.mockResolvedValue({ entries });
    const LiveTimeline = await load();
    act(() => root.render(<LiveTimeline active />));
    expect(feedState()).toBe("loading");
    await flush();
    expect(client.timeline).toHaveBeenCalledTimes(1);
    expect(feedState()).toBe("populated");
    act(() => root.render(<LiveTimeline active={false} />));
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timeline).toHaveBeenCalledTimes(1);
    expect(feedState()).toBe("populated");

    // A later mount in the same page session starts populated.
    act(() => root.unmount());
    root = createRoot(container);
    act(() => root.render(<LiveTimeline active={false} />));
    expect(feedState()).toBe("populated");
    expect(client.timeline).toHaveBeenCalledTimes(1);
  });

  it("retries a failure on the next activation", async () => {
    client.timeline.mockRejectedValueOnce(new Error("offline"));
    const LiveTimeline = await load();
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(feedState()).toBe("unavailable");
    expect(container.textContent).toContain("时间轴暂时不可用");

    client.timeline.mockResolvedValue({ entries });
    act(() => root.render(<LiveTimeline active={false} />));
    act(() => root.render(<LiveTimeline active />));
    expect(feedState()).toBe("loading");
    await flush();
    expect(client.timeline).toHaveBeenCalledTimes(2);
    expect(feedState()).toBe("populated");
  });

  it("counts an empty answer as unavailable and retries it", async () => {
    client.timeline.mockResolvedValueOnce({ entries: [] });
    const LiveTimeline = await load();
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(feedState()).toBe("unavailable");

    client.timeline.mockResolvedValue({ entries });
    act(() => root.render(<LiveTimeline active={false} />));
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timeline).toHaveBeenCalledTimes(2);
    expect(feedState()).toBe("populated");
  });

  it("uses an answer that arrives after the reader left", async () => {
    let answer: (value: {
      entries: readonly TimelineEntry[];
    }) => void = () => {};
    client.timeline.mockReturnValue(
      new Promise((resolve) => {
        answer = resolve;
      }),
    );
    const LiveTimeline = await load();
    act(() => root.render(<LiveTimeline active />));
    act(() => root.render(<LiveTimeline active={false} />));
    answer({ entries });
    await flush();
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timeline).toHaveBeenCalledTimes(1);
    expect(feedState()).toBe("populated");
  });

  it("reads the post counts only once the list is on screen, and prints them", async () => {
    let answer: (value: {
      entries: readonly TimelineEntry[];
    }) => void = () => {};
    client.timeline.mockReturnValue(
      new Promise((resolve) => {
        answer = resolve;
      }),
    );
    client.timelinePostCounts.mockResolvedValue({ counts: { "row-1": 3 } });
    const LiveTimeline = await load();
    act(() => root.render(<LiveTimeline active />));
    await flush();
    // The counts never hold up the list's first read.
    expect(client.timelinePostCounts).not.toHaveBeenCalled();
    answer({ entries });
    await flush();
    expect(client.timelinePostCounts).toHaveBeenCalledOnce();
    // The phone row ends on the count instead of 保管 (Figma C2).
    expect(container.textContent).toContain("虚元八年 · 虚构西州 · 3 篇帖子");
    expect(container.textContent).not.toContain("虚构碑林");
  });

  it("keeps the rows when the counts fail, and never shows another account's", async () => {
    client.timeline.mockResolvedValue({ entries });
    client.timelinePostCounts.mockRejectedValueOnce(new Error("offline"));
    const LiveTimeline = await load();
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(feedState()).toBe("populated");
    expect(container.textContent).toContain("虚构碑林");

    client.timelinePostCounts.mockResolvedValue({ counts: { "row-1": 2 } });
    author.viewer = { id: `user-${"a".repeat(32)}` };
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(container.textContent).toContain("2 篇帖子");

    // Another account: the earlier account's count leaves at once.
    client.accountEpoch.mockReturnValue(1);
    client.timelinePostCounts.mockReturnValue(new Promise(() => undefined));
    author.viewer = { id: `user-${"b".repeat(32)}` };
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(container.textContent).not.toContain("篇帖子");
    expect(container.textContent).toContain("虚构碑林");
  });

  it("reads the counts again when posts change elsewhere, while the feed is shown", async () => {
    client.timeline.mockResolvedValue({ entries });
    client.timelinePostCounts.mockResolvedValue({ counts: { "row-1": 1 } });
    const LiveTimeline = await load();
    const { invalidateTimelinePostCounts } =
      await import("./timeline-posts-data");
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(container.textContent).toContain("1 篇帖子");
    client.timelinePostCounts.mockResolvedValue({ counts: { "row-1": 2 } });
    // A work page or a published post changed them.
    act(() => invalidateTimelinePostCounts());
    await flush();
    expect(client.timelinePostCounts).toHaveBeenCalledTimes(2);
    expect(container.textContent).toContain("2 篇帖子");
    // A fresh copy answers a re-activation without a read.
    act(() => root.render(<LiveTimeline active={false} />));
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timelinePostCounts).toHaveBeenCalledTimes(2);
  });

  it("tells the feed its counts are loaded only once read since the last change", async () => {
    client.timeline.mockResolvedValue({ entries });
    client.timelinePostCounts.mockResolvedValue({ counts: {} });
    const LiveTimeline = await load();
    const { invalidateTimelinePostCounts } =
      await import("./timeline-posts-data");
    const counts = () =>
      container
        .querySelector("[data-timeline-feed]")
        ?.getAttribute("data-timeline-counts");
    act(() => root.render(<LiveTimeline active />));
    await flush();
    // An empty answer is loaded: no row has posts.
    expect(counts()).toBe("loaded");
    // A change is read again; until then the counts are stale.
    let answer: (value: { counts: Record<string, number> }) => void = () => {};
    client.timelinePostCounts.mockReturnValueOnce(
      new Promise((resolve) => {
        answer = resolve;
      }),
    );
    act(() => invalidateTimelinePostCounts());
    await flush();
    expect(counts()).toBe("pending");
    answer({ counts: { "row-1": 1 } });
    await flush();
    expect(counts()).toBe("loaded");
    // A failed read leaves them stale.
    client.timelinePostCounts.mockRejectedValueOnce(new Error("offline"));
    act(() => invalidateTimelinePostCounts());
    await flush();
    expect(counts()).toBe("pending");
    expect(container.textContent).toContain("1 篇帖子");
  });

  it("draws cached counts at once but takes them for loaded only while fresh", async () => {
    client.timeline.mockResolvedValue({ entries });
    client.timelinePostCounts.mockResolvedValue({ counts: { "row-1": 2 } });
    const LiveTimeline = await load();
    const counts = () =>
      container
        .querySelector("[data-timeline-feed]")
        ?.getAttribute("data-timeline-counts");
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(counts()).toBe("loaded");
    act(() => root.render(<></>));
    // Over a minute later the cache still draws the rows, but a missing id
    // is not taken for 0 until the refresh answers.
    const now = Date.now();
    const clock = vi.spyOn(Date, "now").mockReturnValue(now + 61_000);
    let answer: (value: { counts: Record<string, number> }) => void = () => {};
    client.timelinePostCounts.mockReturnValueOnce(
      new Promise((resolve) => {
        answer = resolve;
      }),
    );
    act(() => root.render(<LiveTimeline active />));
    expect(counts()).toBe("pending");
    await flush();
    expect(container.textContent).toContain("2 篇帖子");
    answer({ counts: { "row-1": 2 } });
    await flush();
    expect(counts()).toBe("loaded");
    clock.mockRestore();
  });

  it("reads the counts again when posts change during a read, and never keeps that older answer", async () => {
    client.timeline.mockResolvedValue({ entries });
    type Counts = { counts: Record<string, number> };
    let older: (value: Counts) => void = () => {};
    let newer: (value: Counts) => void = () => {};
    client.timelinePostCounts.mockReturnValueOnce(
      new Promise<Counts>((resolve) => {
        older = resolve;
      }),
    );
    const LiveTimeline = await load();
    const { invalidateTimelinePostCounts } =
      await import("./timeline-posts-data");
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timelinePostCounts).toHaveBeenCalledOnce();
    client.timelinePostCounts.mockReturnValueOnce(
      new Promise<Counts>((resolve) => {
        newer = resolve;
      }),
    );
    // A post was attached while the first read was on its way.
    act(() => invalidateTimelinePostCounts());
    await flush();
    expect(client.timelinePostCounts).toHaveBeenCalledTimes(2);
    newer({ counts: { "row-1": 2 } });
    await flush();
    expect(container.textContent).toContain("2 篇帖子");
    older({ counts: { "row-1": 1 } });
    await flush();
    expect(container.textContent).toContain("2 篇帖子");
    // The copy kept for a re-activation is the newer answer.
    act(() => root.render(<LiveTimeline active={false} />));
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timelinePostCounts).toHaveBeenCalledTimes(2);
    expect(container.textContent).toContain("2 篇帖子");
  });
});

describe("LiveTimeline in parts (timeline-fast-load-v1)", () => {
  const all = createTimelineFixture("http://localhost:3100");
  const first = cutTimeline(all, 60);
  const renamed = all.map((entry) =>
    entry.startYear < -300
      ? { ...entry, title: `${entry.title}（改）` }
      : entry,
  );
  const second = cutTimeline(renamed, 60);
  type Cut = ReturnType<typeof cutTimeline>;
  const startOf = ({ manifest, parts }: Cut) =>
    timelineStartOf(manifest, parts.get(manifest.parts[0]!.id)!.entries);

  /** A Backend that knows the manifest and holds this list. */
  const open = async (cut: Cut) => {
    const { AuthorRequestError } = await import("../../authors/author-data");
    const serve = ({ manifest, parts }: Cut) => {
      client.timelineManifest.mockImplementation(async () => manifest);
      client.timelinePart.mockImplementation(async (id: string) => {
        const part = parts.get(id);
        if (part === undefined) throw new AuthorRequestError(404, "Not Found");
        return part;
      });
    };
    serve(cut);
    return {
      LiveTimeline: (await import("./live-timeline")).LiveTimeline,
      serve,
    };
  };
  const rows = () => [
    ...container.querySelectorAll<HTMLElement>("[data-timeline-row]"),
  ];
  const shownText = () => container.textContent ?? "";

  it("stands on the beginning at once and asks for the parts without the account", async () => {
    author.checking = true;
    const { LiveTimeline } = await open(first);
    const arrivals: (() => void)[] = [];
    client.timelinePart.mockImplementation(
      (id: string) =>
        new Promise<TimelinePart>((resolve) => {
          arrivals.push(() => resolve(first.parts.get(id)!));
        }),
    );
    act(() =>
      root.render(<LiveTimeline active={false} start={startOf(first)} />),
    );
    await flush();
    // Nothing is asked for, or drawn, before the feed is opened.
    expect(client.timelinePart).not.toHaveBeenCalled();
    expect(rows()).toHaveLength(0);

    act(() => root.render(<LiveTimeline active start={startOf(first)} />));
    expect(rows().length).toBeGreaterThan(5);
    expect(shownText()).toContain("正在载入");
    expect(feedState()).toBe("loading");
    await flush();
    // The page's manifest opens the list, every part at once.
    expect(client.timelineManifest).not.toHaveBeenCalled();
    expect(client.timelinePart.mock.calls.map(([id]) => id)).toEqual(
      first.manifest.parts.map(({ id }) => id),
    );
    const before = rows();
    for (const arrive of arrivals.slice(1)) arrive();
    await flush();
    expect(feedState()).toBe("loading");
    expect(rows()).toEqual(before);
    arrivals[0]!();
    await flush();
    expect(feedState()).toBe("populated");
    expect(rows().slice(0, before.length)).toEqual(before);
    expect(shownText()).not.toContain("正在载入");
    expect(client.timeline).not.toHaveBeenCalled();
    // The counts are the viewer's, so they still wait for the account.
    expect(client.timelinePostCounts).not.toHaveBeenCalled();
    author.checking = false;
    act(() => root.render(<LiveTimeline active start={startOf(first)} />));
    await flush();
    expect(client.timelinePostCounts).toHaveBeenCalledOnce();
  });

  it("asks for the manifest itself when the page brought none", async () => {
    const { LiveTimeline } = await open(first);
    act(() => root.render(<LiveTimeline active />));
    expect(rows()).toHaveLength(0);
    await flush();
    expect(client.timelineManifest).toHaveBeenCalledOnce();
    expect(feedState()).toBe("populated");
  });

  it("asks for the manifest when the feed comes back after 60 s, and changes nothing for the same one", async () => {
    const { LiveTimeline } = await open(first);
    const now = Date.now();
    const clock = vi.spyOn(Date, "now").mockReturnValue(now);
    act(() => root.render(<LiveTimeline active />));
    await flush();
    const comeBack = async (at: number) => {
      act(() => root.render(<LiveTimeline active={false} />));
      clock.mockReturnValue(now + at);
      act(() => root.render(<LiveTimeline active />));
      await flush();
    };
    await comeBack(59_999);
    expect(client.timelineManifest).toHaveBeenCalledOnce();
    client.timelinePart.mockClear();
    const drawn = vi.fn();
    const observer = new MutationObserver(drawn);
    observer.observe(container, {
      attributes: true,
      characterData: true,
      childList: true,
      subtree: true,
    });
    await comeBack(60_000);
    expect(client.timelineManifest).toHaveBeenCalledTimes(2);
    expect(client.timelinePart).not.toHaveBeenCalled();
    expect(drawn).not.toHaveBeenCalled();
    observer.disconnect();
    clock.mockRestore();
  });

  it("puts a changed list in the old one's place in one step, asking for what changed", async () => {
    const { LiveTimeline, serve } = await open(first);
    const now = Date.now();
    const clock = vi.spyOn(Date, "now").mockReturnValue(now);
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(shownText()).not.toContain("（改）");
    client.timelinePart.mockClear();
    serve(second);
    clock.mockReturnValue(now + 60_000);
    // A window that gets the focus back checks the account again.
    author.checking = true;
    act(() => root.render(<LiveTimeline active />));
    author.checking = false;
    act(() => root.render(<LiveTimeline active />));
    await flush();
    clock.mockRestore();
    expect(client.timelineManifest).toHaveBeenCalledTimes(2);
    expect(client.timelinePart).toHaveBeenCalledOnce();
    expect(shownText()).toContain("（改）");
    expect(feedState()).toBe("populated");
  });

  it("tries failed images again once the manifest answers, though nothing changed", async () => {
    const src = "https://media.example.invalid/stable.webp";
    const { LiveTimeline } = await open(
      cutTimeline(
        ["row-1", "row-2", "row-3"].map((id) => ({
          ...entries[0]!,
          id: id as TimelineEntry["id"],
          media: {
            id: `media-${id}`,
            kind: "image",
            src,
            alt: "虚构南寺碑",
            width: 1200,
            height: 800,
          } as TimelineEntry["media"],
        })),
      ),
    );
    const now = Date.now();
    const clock = vi.spyOn(Date, "now").mockReturnValue(now);
    const images = () => [
      ...container.querySelectorAll<HTMLImageElement>(`img[src="${src}"]`),
    ];
    const failFirst = async () => {
      await act(async () => images()[0]!.dispatchEvent(new Event("error")));
      await flush();
    };
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(images()).toHaveLength(3);
    client.timelinePart.mockClear();
    // In the first minute a failure asks for nothing …
    await failFirst();
    expect(images()).toHaveLength(2);
    expect(client.timelineManifest).toHaveBeenCalledOnce();
    // … and the feed's next refresh tries that image again.
    act(() => root.render(<LiveTimeline active={false} />));
    clock.mockReturnValue(now + 60_000);
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timelineManifest).toHaveBeenCalledTimes(2);
    expect(images()).toHaveLength(3);
    // After that a failure asks by itself, once a minute.
    clock.mockReturnValue(now + 120_000);
    await failFirst();
    expect(client.timelineManifest).toHaveBeenCalledTimes(3);
    expect(images()).toHaveLength(3);
    await failFirst();
    expect(client.timelineManifest).toHaveBeenCalledTimes(3);
    expect(images()).toHaveLength(2);
    expect(client.timelinePart).not.toHaveBeenCalled();
    clock.mockRestore();
  });

  it("asks a list that came in one piece again after four minutes, not after one", async () => {
    client.timeline.mockResolvedValue({ entries });
    const LiveTimeline = await load();
    const now = Date.now();
    const clock = vi.spyOn(Date, "now").mockReturnValue(now);
    act(() => root.render(<LiveTimeline active />));
    await flush();
    for (const [at, reads] of [
      [61_000, 1],
      [240_000, 2],
    ] as const) {
      act(() => root.render(<LiveTimeline active={false} />));
      clock.mockReturnValue(now + at);
      act(() => root.render(<LiveTimeline active />));
      await flush();
      expect(client.timeline).toHaveBeenCalledTimes(reads);
    }
    clock.mockRestore();
  });

  it("keeps the beginning when the rest cannot come, and tries again on the next activation", async () => {
    const { LiveTimeline, serve } = await open(first);
    const { AuthorRequestError } = await import("../../authors/author-data");
    client.timelinePart.mockRejectedValue(new AuthorRequestError(503, "down"));
    const start = startOf(first);
    act(() => root.render(<LiveTimeline active start={start} />));
    await flush();
    expect(feedState()).toBe("unavailable");
    expect(rows().length).toBeGreaterThan(5);
    expect(shownText()).toContain("时间轴暂时不可用");
    serve(first);
    act(() => root.render(<LiveTimeline active={false} start={start} />));
    act(() => root.render(<LiveTimeline active start={start} />));
    expect(shownText()).not.toContain("时间轴暂时不可用");
    await flush();
    expect(feedState()).toBe("populated");
  });

  describe("while the feed is covered", () => {
    const row = entries[0]!;
    const counts = () =>
      container
        .querySelector("[data-timeline-feed]")
        ?.getAttribute("data-timeline-counts");
    /** Frames come when the case says so. */
    let frames: Map<number, FrameRequestCallback>;
    let nextId = 0;
    const frame = async () => {
      const due = [...frames.values()];
      frames.clear();
      await act(async () => {
        for (const callback of due) callback(0);
      });
      await flush();
    };
    beforeEach(() => {
      frames = new Map();
      vi.stubGlobal("requestAnimationFrame", (callback: () => void) => {
        nextId += 1;
        frames.set(nextId, callback);
        return nextId;
      });
      vi.stubGlobal("cancelAnimationFrame", (id: number) => {
        frames.delete(id);
      });
    });
    afterEach(() => {
      vi.unstubAllGlobals();
      document.querySelector("dialog")?.remove();
    });

    const openDialog = () => {
      const dialog = document.createElement("dialog");
      dialog.setAttribute("open", "");
      document.body.append(dialog);
    };
    const restoring = "data-scroll-restoring";
    /** What covers the feed, how it goes, and what says the scroll is back. */
    const layers = {
      "Detail or another feed": {
        cover: () => container.setAttribute("inert", ""),
        go: () => {
          container.setAttribute(restoring, "");
          container.removeAttribute("inert");
        },
        scrollIsBack: () => container.removeAttribute(restoring),
      },
      "a dialog that leaves the page": {
        cover: openDialog,
        go: () => undefined,
        scrollIsBack: () => document.querySelector("dialog")!.remove(),
      },
      "a dialog that only closes": {
        cover: openDialog,
        go: () => undefined,
        scrollIsBack: () =>
          document.querySelector("dialog")!.removeAttribute("open"),
      },
      "a scroll the shell is putting back": {
        cover: () => container.setAttribute(restoring, ""),
        go: () => undefined,
        scrollIsBack: () => container.removeAttribute(restoring),
      },
    };
    /** Uncovers it step by step; nothing may change before the last one. */
    const uncover = async (
      { go, scrollIsBack }: (typeof layers)[keyof typeof layers],
      unchanged: () => void,
    ) => {
      for (const step of [go, scrollIsBack]) {
        unchanged();
        step();
        await flush();
      }
      unchanged();
      await frame();
      unchanged();
      await frame();
    };

    describe("and another list comes", () => {
      let Live: Awaited<ReturnType<typeof open>>["LiveTimeline"];
      /** A window that gets the focus back asks again, a minute later. */
      const focus = async () => {
        for (const checking of [true, false]) {
          author.checking = checking;
          act(() => root.render(<Live active />));
        }
        await flush();
      };
      const old = () => expect(shownText()).not.toContain("（改）");
      const showOldUnder = async (cover: () => void) => {
        const { LiveTimeline, serve } = await open(first);
        Live = LiveTimeline;
        const now = Date.now();
        const clock = vi.spyOn(Date, "now").mockReturnValue(now);
        act(() => root.render(<Live active />));
        await flush();
        cover();
        serve(second);
        clock.mockReturnValue(now + 60_000);
        await focus();
        clock.mockRestore();
        const { cachedTimeline } = await import("./timeline-session");
        expect(cachedTimeline()?.[0]?.title).toContain("（改）");
      };

      it.each(Object.entries(layers))(
        "keeps the one the reader left under %s until the scroll is back",
        async (_, layer) => {
          await showOldUnder(layer.cover);
          // Each focus hands the new one over again.
          await focus();
          await uncover(layer, old);
          expect(shownText()).toContain("（改）");
        },
      );

      it("goes on keeping it when the next layer opens at once", async () => {
        const { cover } = layers["Detail or another feed"];
        await showOldUnder(cover);
        container.removeAttribute("inert");
        await flush();
        await frame();
        cover();
        await frame();
        await frame();
        old();
        container.removeAttribute("inert");
        await flush();
        await frame();
        old();
        await frame();
        expect(shownText()).toContain("（改）");
      });
    });

    it("draws at once a list in which no reader had a place", async () => {
      // An address with a Detail: the timeline was never in front.
      layers["Detail or another feed"].cover();
      const { LiveTimeline } = await open(first);
      act(() => root.render(<LiveTimeline active />));
      await flush();
      expect(feedState()).toBe("populated");
      act(() => root.unmount());

      // Or only its beginning was, whose rows the whole list does not move.
      vi.resetModules();
      container.removeAttribute("inert");
      root = createRoot(container);
      const again = await open(first);
      const arrivals: (() => void)[] = [];
      client.timelinePart.mockImplementation(
        (id: string) =>
          new Promise<TimelinePart>((resolve) => {
            arrivals.push(() => resolve(first.parts.get(id)!));
          }),
      );
      act(() =>
        root.render(<again.LiveTimeline active start={startOf(first)} />),
      );
      await flush();
      expect(feedState()).toBe("loading");
      openDialog();
      for (const arrive of arrivals) arrive();
      await flush();
      expect(feedState()).toBe("populated");
    });

    it("keeps the post counts as well, but never another account's", async () => {
      const layer = layers["Detail or another feed"];
      const { LiveTimeline } = await open(cutTimeline([row]));
      const { invalidateTimelinePostCounts } =
        await import("./timeline-posts-data");
      client.timelinePostCounts.mockResolvedValue({ counts: { "row-1": 1 } });
      act(() => root.render(<LiveTimeline active />));
      await flush();
      expect(shownText()).toContain("1 篇帖子");
      layer.cover();
      // A work page over the timeline attached another post.
      client.timelinePostCounts.mockResolvedValue({ counts: { "row-1": 2 } });
      act(() => invalidateTimelinePostCounts());
      await flush();
      expect(client.timelinePostCounts).toHaveBeenCalledTimes(2);
      await uncover(layer, () => {
        expect(shownText()).toContain("1 篇帖子");
        expect(counts()).toBe("pending");
      });
      expect(shownText()).toContain("2 篇帖子");
      expect(counts()).toBe("loaded");

      layer.cover();
      client.accountEpoch.mockReturnValue(1);
      client.timelinePostCounts.mockReturnValue(new Promise(() => undefined));
      author.viewer = { id: `user-${"b".repeat(32)}` };
      act(() => root.render(<LiveTimeline active />));
      await flush();
      expect(shownText()).not.toContain("篇帖子");
    });
  });

  it("goes on with an older Backend when the feed leaves during the account check", async () => {
    author.checking = true;
    client.timeline.mockResolvedValue({ entries });
    const LiveTimeline = await load();
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timeline).not.toHaveBeenCalled();
    act(() => root.render(<></>));
    author.checking = false;
    act(() => root.render(<LiveTimeline active />));
    await flush();
    expect(client.timeline).toHaveBeenCalledOnce();
    expect(feedState()).toBe("populated");
  });
});
