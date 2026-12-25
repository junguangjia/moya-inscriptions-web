import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  createTimelineFixture,
  cutTimeline,
} from "../../../qa/home/timeline-fixture";

import type {
  TimelineEntry,
  TimelineManifest,
  TimelinePart,
} from "@moya/contracts";

const client = vi.hoisted(() => ({
  accountEpoch: vi.fn(() => 0),
  timeline: vi.fn(),
  timelineManifest: vi.fn(),
  timelinePart: vi.fn(),
}));
vi.mock("../../authors/author-data", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../../authors/author-data")>()),
  authorClient: client,
}));

const all = createTimelineFixture("http://localhost:3100");
/** The QA list in some ten parts, and the same with one row of 唐 renamed. */
const first = cutTimeline(all, 60);
const renamed = all.map((entry) =>
  entry.startYear === 720 ? { ...entry, title: `${entry.title}（改）` } : entry,
);
const second = cutTimeline(renamed, 60);

type Cut = ReturnType<typeof cutTimeline>;
const idsOf = ({ manifest }: Cut) => manifest.parts.map(({ id }) => id);
const changed = idsOf(second).filter((id) => !first.parts.has(id));

/** The list lives in the module: each case starts a page session of its own. */
const open = async () => {
  vi.resetModules();
  const { AuthorRequestError } = await import("../../authors/author-data");
  const session = await import("./timeline-session");
  return {
    ...session,
    status: (code: number) => new AuthorRequestError(code, String(code)),
  };
};
type Session = Awaited<ReturnType<typeof open>>;

/** A Backend that holds one list; an id of another one answers 404. */
const serve = (cut: Cut, { status }: Session) => {
  client.timelineManifest.mockImplementation(async () => cut.manifest);
  client.timelinePart.mockImplementation(async (id: string) => {
    const part = cut.parts.get(id);
    if (part === undefined) throw status(404);
    return part;
  });
};
const askedParts = () =>
  client.timelinePart.mock.calls.map(([id]) => id as string);
const startOf = (cut: Cut, entries: readonly TimelineEntry[] = []) => ({
  manifest: cut.manifest,
  entries,
});
const settle = async () => {
  for (let turn = 0; turn < 20; turn += 1) await Promise.resolve();
};

beforeEach(() => {
  vi.useFakeTimers({ toFake: ["Date"], now: 1_000_000 });
  client.accountEpoch.mockReturnValue(0);
  for (const read of [
    client.timeline,
    client.timelineManifest,
    client.timelinePart,
  ])
    read.mockReset();
});
afterEach(() => vi.useRealTimers());

describe("loadTimeline", () => {
  it("asks for every part at once and shows nobody a list before all are here", async () => {
    const session = await open();
    client.timelineManifest.mockResolvedValue(first.manifest);
    const answers = new Map<string, (part: TimelinePart) => void>();
    client.timelinePart.mockImplementation(
      (id: string) =>
        new Promise((resolve) => {
          answers.set(id, resolve);
        }),
    );
    let done = false;
    const loading = session.loadTimeline().then((entries) => {
      done = true;
      return entries;
    });
    await settle();
    expect(first.manifest.parts.length).toBeGreaterThan(5);
    expect(askedParts()).toEqual(idsOf(first));
    // The last part first: the order is the manifest's, not the arrival's.
    for (const id of [...idsOf(first)].reverse()) {
      expect(done).toBe(false);
      expect(session.cachedTimeline()).toBeNull();
      answers.get(id)!(first.parts.get(id)!);
      await settle();
    }
    expect(await loading).toEqual(all);
    expect(session.cachedTimeline()).toEqual(all);
    expect(session.timelineCameInParts()).toBe(true);
    expect(client.timeline).not.toHaveBeenCalled();
  });

  it("shares one load between overlapping callers", async () => {
    const session = await open();
    serve(first, session);
    const [a, b] = await Promise.all([
      session.loadTimeline(),
      session.loadTimeline(),
    ]);
    expect(a).toBe(b);
    expect(client.timelineManifest).toHaveBeenCalledOnce();
    expect(askedParts()).toEqual(idsOf(first));
  });

  it("does not mind the account changing: the list is the same for everybody", async () => {
    const session = await open();
    serve(first, session);
    const loading = session.loadTimeline();
    client.accountEpoch.mockReturnValue(1);
    expect(session.loadTimeline()).toBe(loading);
    expect(await loading).toEqual(all);
    expect(client.timelineManifest).toHaveBeenCalledOnce();
  });

  it("opens with the page's manifest while it is younger than 60 s", async () => {
    const session = await open();
    serve(first, session);
    session.takeTimelineStart(startOf(first));
    vi.setSystemTime(1_059_999);
    expect(await session.loadTimeline()).toEqual(all);
    expect(client.timelineManifest).not.toHaveBeenCalled();
    // The list is as old as the manifest it came from.
    expect(session.timelineFetchedAt()).toBe(1_000_000);

    client.timelinePart.mockClear();
    const later = await open();
    serve(second, later);
    vi.setSystemTime(2_000_000);
    const start = startOf(first);
    later.takeTimelineStart(start);
    vi.setSystemTime(2_059_000);
    // The same page again, as after a visit to another page: no younger.
    later.takeTimelineStart(start);
    vi.setSystemTime(2_060_000);
    expect(await later.loadTimeline()).toEqual(renamed);
    expect(client.timelineManifest).toHaveBeenCalledOnce();
    // Not one part of the page's own manifest was tried.
    expect(askedParts()).toEqual(idsOf(second));
    expect(later.timelineFetchedAt()).toBe(2_060_000);
  });

  it("asks again for a caller who already holds the page's list", async () => {
    const session = await open();
    serve(first, session);
    session.takeTimelineStart(startOf(first));
    await session.loadTimeline();
    serve(second, session);
    expect(await session.loadTimeline()).toEqual(renamed);
    expect(client.timelineManifest).toHaveBeenCalledOnce();
  });

  it("takes a newer page's manifest for what has changed since", async () => {
    const session = await open();
    serve(first, session);
    session.takeTimelineStart(startOf(first));
    const list = await session.loadTimeline();
    client.timelinePart.mockClear();
    // The reader comes back to the home page, which the server draws again.
    vi.setSystemTime(1_100_000);
    session.takeTimelineStart(startOf(first));
    expect(await session.loadTimeline()).toBe(list);
    expect(session.timelineFetchedAt()).toBe(1_100_000);
    expect(client.timelineManifest).not.toHaveBeenCalled();
    expect(client.timelinePart).not.toHaveBeenCalled();
  });

  it("does not open twice with a page's manifest that brought no list", async () => {
    const session = await open();
    session.takeTimelineStart(startOf(cutTimeline([])));
    expect(await session.loadTimeline()).toEqual([]);
    expect(client.timelineManifest).not.toHaveBeenCalled();
    serve(first, session);
    expect(await session.loadTimeline()).toEqual(all);
    expect(client.timelineManifest).toHaveBeenCalledOnce();
  });

  it("asks for no part that came with the page", async () => {
    const [head] = idsOf(first);
    const session = await open();
    serve(first, session);
    session.takeTimelineStart(startOf(first, first.parts.get(head!)!.entries));
    expect(await session.loadTimeline()).toEqual(all);
    expect(askedParts()).toEqual(idsOf(first).slice(1));

    // Only some of its rows came: the part is asked for.
    client.timelinePart.mockClear();
    const other = await open();
    serve(first, other);
    other.takeTimelineStart(
      startOf(first, first.parts.get(head!)!.entries.slice(0, 3)),
    );
    expect(await other.loadTimeline()).toEqual(all);
    expect(askedParts()).toEqual(idsOf(first));

    // One part in all came whole: nothing is left to ask for.
    client.timelinePart.mockClear();
    client.timelineManifest.mockClear();
    const small = cutTimeline(all.slice(0, 40));
    const third = await open();
    third.takeTimelineStart(startOf(small, all.slice(0, 40)));
    expect(await third.loadTimeline()).toEqual(all.slice(0, 40));
    expect(client.timelineManifest).not.toHaveBeenCalled();
    expect(client.timelinePart).not.toHaveBeenCalled();
  });

  it("changes nothing for the same version, and asks for no part", async () => {
    const session = await open();
    serve(first, session);
    const list = await session.loadTimeline();
    client.timelinePart.mockClear();
    vi.setSystemTime(1_090_000);
    expect(await session.loadTimeline()).toBe(list);
    expect(session.cachedTimeline()).toBe(list);
    expect(client.timelineManifest).toHaveBeenCalledTimes(2);
    expect(client.timelinePart).not.toHaveBeenCalled();
    expect(session.timelineFetchedAt()).toBe(1_090_000);
  });

  it("asks only for what changed, and replaces the list in one step", async () => {
    const session = await open();
    serve(first, session);
    const list = await session.loadTimeline();
    expect(changed).toHaveLength(1);
    client.timelinePart.mockReset();
    let arrive: (part: TimelinePart) => void = () => undefined;
    client.timelineManifest.mockResolvedValue(second.manifest);
    client.timelinePart.mockReturnValue(
      new Promise((resolve) => {
        arrive = resolve;
      }),
    );
    const loading = session.loadTimeline();
    await settle();
    expect(askedParts()).toEqual(changed);
    // Until then the held list stands as it was.
    expect(session.cachedTimeline()).toBe(list);
    arrive(second.parts.get(changed[0]!)!);
    const next = await loading;
    expect(next).toEqual(renamed);
    expect(session.cachedTimeline()).toBe(next);
    // A part that did not change keeps its very rows.
    expect(next.at(-1)).toBe(list.at(-1));
  });

  it("reads the manifest again when a part has just been replaced, keeping what it holds", async () => {
    const session = await open();
    serve(second, session);
    client.timelineManifest.mockResolvedValueOnce(first.manifest);
    expect(await session.loadTimeline()).toEqual(renamed);
    expect(client.timelineManifest).toHaveBeenCalledTimes(2);
    const old = idsOf(first).filter((id) => !second.parts.has(id));
    expect(old).toHaveLength(1);
    expect(askedParts()).toEqual([...idsOf(first), ...changed]);
  });

  it("goes three rounds at most", async () => {
    const session = await open();
    const gone = (seed: number): TimelineManifest => ({
      version: String(seed).repeat(32),
      parts: [
        ...first.manifest.parts.slice(0, -1),
        { ...first.manifest.parts.at(-1)!, id: String(seed).repeat(32) },
      ],
    });
    serve(first, session);
    client.timelineManifest
      .mockReset()
      .mockResolvedValueOnce(gone(1))
      .mockResolvedValueOnce(gone(2))
      .mockResolvedValueOnce(gone(3))
      .mockResolvedValue(first.manifest);
    await expect(session.loadTimeline()).rejects.toThrow();
    expect(client.timelineManifest).toHaveBeenCalledTimes(3);
    expect(session.cachedTimeline()).toBeNull();
    // Everything but the parts that went is still here for the next try.
    client.timelinePart.mockClear();
    expect(await session.loadTimeline()).toEqual(all);
    expect(askedParts()).toEqual(idsOf(first).slice(-1));
  });

  it("tries a failed part once more, past the browser's copy", async () => {
    const session = await open();
    serve(first, session);
    const [head, ...rest] = idsOf(first);
    client.timelinePart.mockRejectedValueOnce(new Error("offline"));
    expect(await session.loadTimeline()).toEqual(all);
    expect(client.timelinePart.mock.calls).toEqual([
      [head, false],
      ...rest.map((id) => [id, false]),
      [head, true],
    ]);
    expect(client.timelineManifest).toHaveBeenCalledOnce();
  });

  it("gives up on a part that fails twice, keeps the others and the list it holds", async () => {
    const session = await open();
    serve(first, session);
    const list = await session.loadTimeline();
    const bad = changed[0]!;
    serve(second, session);
    client.timelinePart
      .mockReset()
      .mockImplementation(async (id: string) =>
        id === bad ? Promise.reject(session.status(503)) : second.parts.get(id),
      );
    await expect(session.loadTimeline()).rejects.toMatchObject({ status: 503 });
    expect(askedParts()).toEqual([bad, bad]);
    expect(session.cachedTimeline()).toBe(list);
    expect(client.timeline).not.toHaveBeenCalled();
    serve(second, session);
    expect(await session.loadTimeline()).toEqual(renamed);
  });

  it("takes a 404 on the second try for a replaced part too", async () => {
    const session = await open();
    serve(second, session);
    const old = idsOf(first).find((id) => !second.parts.has(id))!;
    client.timelineManifest.mockResolvedValueOnce(first.manifest);
    let tries = 0;
    client.timelinePart.mockImplementation(async (id: string) => {
      if (id === old) throw session.status((tries += 1) === 1 ? 500 : 404);
      return second.parts.get(id);
    });
    expect(await session.loadTimeline()).toEqual(renamed);
    expect(tries).toBe(2);
  });

  it("fails with the manifest, and never falls back for anything but a 404", async () => {
    const session = await open();
    for (const status of [401, 403, 500, 503]) {
      client.timelineManifest.mockRejectedValueOnce(session.status(status));
      await expect(session.loadTimeline()).rejects.toMatchObject({ status });
    }
    client.timelineManifest.mockRejectedValueOnce(new Error("offline"));
    await expect(session.loadTimeline()).rejects.toThrow("offline");
    expect(client.timeline).not.toHaveBeenCalled();
    // The next caller reads again.
    serve(first, session);
    expect(await session.loadTimeline()).toEqual(all);
  });

  it("keeps nothing of an empty list, and an empty answer takes no list away", async () => {
    const session = await open();
    const empty = cutTimeline([]);
    expect(empty.manifest.parts).toEqual([]);
    serve(empty, session);
    expect(await session.loadTimeline()).toEqual([]);
    expect(session.cachedTimeline()).toBeNull();
    serve(first, session);
    const list = await session.loadTimeline();
    serve(empty, session);
    expect(await session.loadTimeline()).toEqual([]);
    expect(session.cachedTimeline()).toBe(list);
  });
});

describe("loadTimeline over a Backend without the manifest", () => {
  it("reads the whole list once the account check has ended", async () => {
    const session = await open();
    client.timelineManifest.mockRejectedValue(session.status(404));
    client.timeline.mockResolvedValue({ entries: all });
    let checked: () => void = () => undefined;
    const loading = session.loadTimeline(
      () =>
        new Promise((resolve) => {
          checked = resolve;
        }),
    );
    await settle();
    expect(client.timelineManifest).toHaveBeenCalledOnce();
    expect(client.timeline).not.toHaveBeenCalled();
    checked();
    expect(await loading).toBe(all);
    expect(session.cachedTimeline()).toBe(all);
    expect(session.timelineCameInParts()).toBe(false);
    expect(client.timelinePart).not.toHaveBeenCalled();
  });

  it("falls back when the Backend is replaced by an older one meanwhile", async () => {
    const session = await open();
    serve(first, session);
    const list = await session.loadTimeline();
    client.timelineManifest.mockRejectedValue(session.status(404));
    client.timeline.mockResolvedValue({ entries: renamed });
    expect(await session.loadTimeline()).toBe(renamed);
    expect(session.cachedTimeline()).not.toBe(list);
    // And back again, in parts, once the Backend knows them.
    serve(first, session);
    expect(await session.loadTimeline()).toEqual(all);
    expect(session.timelineCameInParts()).toBe(true);
  });

  it("falls back when the Backend was rolled back after the page came", async () => {
    const session = await open();
    session.takeTimelineStart(startOf(first));
    client.timelineManifest.mockRejectedValue(session.status(404));
    client.timelinePart.mockRejectedValue(session.status(404));
    client.timeline.mockResolvedValue({ entries: all });
    expect(await session.loadTimeline()).toBe(all);
    expect(askedParts()).toEqual(idsOf(first));
    expect(client.timelineManifest).toHaveBeenCalledOnce();
    expect(client.timeline).toHaveBeenCalledOnce();
  });

  it("does not join a whole read that began under another account", async () => {
    const session = await open();
    client.timelineManifest.mockRejectedValue(session.status(404));
    let refuse: (error: Error) => void = () => undefined;
    client.timeline.mockReturnValueOnce(
      new Promise((_, reject) => {
        refuse = reject;
      }),
    );
    const before = session.loadTimeline();
    await settle();
    // Overlapping callers of the same account share it.
    expect(session.loadTimeline()).toBe(before);
    client.accountEpoch.mockReturnValue(1);
    client.timeline.mockResolvedValue({ entries: all });
    const after = session.loadTimeline();
    expect(after).not.toBe(before);
    expect(await after).toBe(all);
    refuse(session.status(401));
    await expect(before).rejects.toMatchObject({ status: 401 });
    expect(session.cachedTimeline()).toBe(all);
  });
});
