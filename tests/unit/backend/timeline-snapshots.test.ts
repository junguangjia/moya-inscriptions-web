import { createHash } from "node:crypto";
import { brotliDecompressSync, gunzipSync } from "node:zlib";

import { TimelineSnapshots } from "@moya/backend-runtime";
import {
  timelineManifestSchema,
  timelinePartSchema,
  timelineSchema,
} from "@moya/contracts/schemas";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type { AssembledTimeline, TimelineImages } from "@moya/api";
import type { TimelineEntry } from "@moya/contracts";

/*
 * timeline-fast-load-v1: the finished Home timeline in memory, over a stand-in
 * assembly and a clock the test turns. Only timers are faked: compression runs
 * for real, so a build that nobody waits for is awaited with `until`. Rows are
 * fictional.
 */

type Snapshot = Awaited<ReturnType<TimelineSnapshots["read"]>>;

const entry = (
  id: string,
  startYear: number,
  title = `虚构${id}`,
): TimelineEntry => ({
  id,
  title,
  fullTitle: `虚构朝虚构${id}`,
  startYear,
  endYear: startYear,
  precision: "year",
  dateLabel: null,
  onAxis: true,
  chapter: "唐",
  polity: null,
  disputed: false,
  groupId: null,
  groupTitle: null,
  province: null,
  holder: null,
  catalogId: null,
  media: null,
});
const listOf = (
  entries: readonly TimelineEntry[],
  assembled: Partial<AssembledTimeline> = {},
): AssembledTimeline => ({
  timeline: { entries: [...entries] },
  images: new Map(),
  fellBack: false,
  complete: true,
  urlTtlSeconds: undefined,
  ...assembled,
});
/** `count` rows of one start year, in the list's order. */
const year = (startYear: number, count: number) =>
  Array.from({ length: count }, (_, at) =>
    entry(`y${startYear}-${at}`, startYear),
  );

const json = (answer: Snapshot["list"]) => answer.json.toString("utf8");
const manifestOf = ({ manifest }: Snapshot) =>
  timelineManifestSchema.parse(JSON.parse(json(manifest)));
/** The ids of the rows a snapshot's parts hold, in the manifest's order. */
const rowsOf = (snapshot: Snapshot) =>
  manifestOf(snapshot).parts.map(({ id }) =>
    timelinePartSchema
      .parse(JSON.parse(json(snapshot.parts.get(id)!)))
      .entries.map((row) => row.id),
  );
const nameOf = (text: string) =>
  createHash("sha256").update(text).digest("hex").slice(0, 32);

/** Turns the real event loop until work that no reader waits for is done. */
const until = async (done: () => boolean | Promise<boolean>) => {
  while (!(await done()))
    await new Promise<void>((resolve) => setImmediate(resolve));
};
const turns = async (count: number) => {
  for (let at = 0; at < count; at += 1)
    await new Promise<void>((resolve) => setImmediate(resolve));
};

const setUp = (first: AssembledTimeline | Error) => {
  let time = 5_000;
  let answer: () => Promise<AssembledTimeline> = async () => {
    if (first instanceof Error) throw first;
    return first;
  };
  const build = vi.fn((kept: TimelineImages) => {
    void kept;
    return answer();
  });
  const snapshots = new TimelineSnapshots(() => time).buildWith(build);
  return {
    snapshots,
    build,
    now: () => time,
    /** What the next builds give. */
    next: (value: AssembledTimeline | Error | Promise<AssembledTimeline>) => {
      answer = async () => {
        if (value instanceof Error) throw value;
        return value;
      };
    },
    advance: async (ms: number) => {
      time += ms;
      await vi.advanceTimersByTimeAsync(ms);
    },
    /** The titles a reader gets now. */
    titles: async () =>
      timelineSchema
        .parse(JSON.parse(json((await snapshots.read()).list)))
        .entries.map(({ title }) => title),
  };
};
const deferred = () => {
  let resolve!: (value: AssembledTimeline) => void;
  const promise = new Promise<AssembledTimeline>((settle) => {
    resolve = settle;
  });
  return { promise, resolve };
};

const warn = vi.spyOn(console, "warn");
beforeEach(() => {
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout"] });
  warn.mockReset().mockImplementation(() => undefined);
});
afterEach(() => {
  vi.useRealTimers();
});
const warnings = () => warn.mock.calls.map(([message]) => String(message));

describe("the finished answers", () => {
  // 700 rows, unevenly spread; one year alone holds 320 of them.
  const rows = [
    ...year(-1000, 3),
    ...year(-221, 40),
    ...year(600, 150),
    ...year(618, 320),
    ...year(700, 100),
    ...year(701, 87),
  ];

  it("cut the list at fixed years, at most 300 rows a part unless one year holds more", async () => {
    const snapshot = await setUp(listOf(rows)).snapshots.read();
    const manifest = manifestOf(snapshot);
    expect(
      manifest.parts.map(({ fromYear, entries }) => [fromYear, entries]),
    ).toEqual([
      [-4096, 43],
      [576, 150],
      [618, 320],
      [640, 187],
    ]);
    // Every part's rows start inside its range, and nothing is lost or moved.
    expect(rowsOf(snapshot).flat()).toEqual(rows.map(({ id }) => id));
    expect(snapshot.parts.size).toBe(manifest.parts.length);
  });

  it("cut a range only past 300 rows, and leave out one without rows", async () => {
    const cut = async (count: number) =>
      manifestOf(
        await setUp(
          listOf([...year(700, count - 1), ...year(1900, 1)]),
        ).snapshots.read(),
      ).parts.map(({ fromYear, entries }) => [fromYear, entries]);
    expect(await cut(300)).toEqual([[-4096, 300]]);
    // Halved until 700 and 1900 part; no part for the years before 0.
    expect(await cut(301)).toEqual([
      [0, 300],
      [1024, 1],
    ]);
  });

  it("name every answer by its content, and hold it plain and compressed", async () => {
    const snapshot = await setUp(listOf(rows)).snapshots.read();
    const { version, parts } = manifestOf(snapshot);
    for (const { id } of parts) {
      const part = snapshot.parts.get(id)!;
      expect(id).toBe(nameOf(json(part)));
      expect(part.etag).toBe(`"${id}"`);
    }
    expect(version).toBe(nameOf(parts.map(({ id }) => id).join("")));
    expect(snapshot.manifest.etag).toBe(`"${version}"`);
    // Installed apps read what JSON.stringify always gave them.
    expect(json(snapshot.list)).toBe(JSON.stringify({ entries: rows }));
    expect(snapshot.list.etag).toBe(`"${version}"`);
    for (const answer of [
      snapshot.list,
      snapshot.manifest,
      ...snapshot.parts.values(),
    ]) {
      expect(gunzipSync(answer.gzip).equals(answer.json)).toBe(true);
      expect(brotliDecompressSync(answer.br).equals(answer.json)).toBe(true);
    }
  });

  it("are the same bytes in any process, whenever they are built", async () => {
    const first = await setUp(listOf(rows)).snapshots.read();
    const other = setUp(listOf(rows.map((row) => ({ ...row }))));
    await other.advance(86_400_000);
    const second = await other.snapshots.read();
    expect(json(second.manifest)).toBe(json(first.manifest));
    expect([...second.parts].map(([id, part]) => [id, json(part)])).toEqual(
      [...first.parts].map(([id, part]) => [id, json(part)]),
    );
  });

  it("keep every part but the one a changed row falls in", async () => {
    const { snapshots, next, advance } = setUp(listOf(rows));
    const before = await snapshots.read();
    next(
      listOf(
        rows.map((row) =>
          row.id === "y700-3" ? { ...row, title: "虚构改题" } : row,
        ),
      ),
    );
    snapshots.changed();
    await advance(1_000);
    await until(async () => (await snapshots.read()) !== before);
    const after = await snapshots.read();
    const kept = [...after.parts].filter(
      // The same object: it was not compressed again.
      ([id, part]) => before.parts.get(id) === part,
    );
    expect(kept.map(([id]) => id)).toEqual(
      manifestOf(before)
        .parts.slice(0, 3)
        .map(({ id }) => id),
    );
    expect(after.parts.size).toBe(4);
    expect(after.version).not.toBe(before.version);
    // The replaced part is gone: a reader must ask for the manifest again.
    expect(after.parts.has(manifestOf(before).parts[3]!.id)).toBe(false);
  });

  it("stay the same objects when a build finds the same rows", async () => {
    const { snapshots, build, next, advance } = setUp(listOf(rows));
    const before = await snapshots.read();
    next(listOf(rows.map((row) => ({ ...row }))));
    await advance(60_000);
    await snapshots.read();
    await turns(50);
    expect(build).toHaveBeenCalledTimes(2);
    expect(await snapshots.read()).toBe(before);
    // And the minute starts again: the build did take its place.
    await advance(59_999);
    await snapshots.read();
    expect(build).toHaveBeenCalledTimes(2);
  });

  it("are an empty list and a manifest without parts for an empty timeline", async () => {
    const snapshot = await setUp(listOf([])).snapshots.read();
    expect(json(snapshot.list)).toBe('{"entries":[]}');
    expect(manifestOf(snapshot).parts).toEqual([]);
    expect(snapshot.parts.size).toBe(0);
  });
});

describe("when the kept list is built again", () => {
  const old = listOf([entry("row", 618, "旧")]);
  const fresh = listOf([entry("row", 618, "新")]);

  it("answers every reader who comes before the first build ends from that one build", async () => {
    const { snapshots, build, next } = setUp(old);
    const running = deferred();
    next(running.promise);
    const readers = [snapshots.read(), snapshots.read(), snapshots.read()];
    running.resolve(old);
    const [first, second, third] = await Promise.all(readers);
    expect(second).toBe(first);
    expect(third).toBe(first);
    expect(build).toHaveBeenCalledOnce();
  });

  it("answers from memory for a minute, then goes on answering while one build runs behind", async () => {
    const { snapshots, build, next, advance, titles } = setUp(old);
    await snapshots.read();
    await advance(59_999);
    expect(await titles()).toEqual(["旧"]);
    expect(build).toHaveBeenCalledOnce();

    const running = deferred();
    next(running.promise);
    await advance(1);
    // Nobody waits for the build, and it runs once for all of them.
    expect(await titles()).toEqual(["旧"]);
    expect(await titles()).toEqual(["旧"]);
    expect(build).toHaveBeenCalledTimes(2);
    running.resolve(fresh);
    await until(async () => (await titles())[0] === "新");
    expect(build).toHaveBeenCalledTimes(2);
  });

  it("starts a build at once after a stored write, which waits for none", async () => {
    const { snapshots, build, next, advance, titles } = setUp(old);
    await snapshots.read();
    await advance(1_000);
    next(fresh);
    expect(snapshots.changed()).toBeUndefined();
    expect(build).toHaveBeenCalledTimes(2);
    await until(async () => (await titles())[0] === "新");
  });

  it("builds once more for a write stored after a running build began to read", async () => {
    const { snapshots, build, next, advance, titles } = setUp(old);
    await snapshots.read();
    await advance(1_000);
    const running = deferred();
    next(running.promise);
    snapshots.changed();
    // The row changes again while that build is reading.
    snapshots.changed();
    snapshots.changed();
    next(fresh);
    running.resolve(old);
    await turns(20);
    expect(build).toHaveBeenCalledTimes(2);
    await advance(999);
    expect(build).toHaveBeenCalledTimes(2);
    // One build a second at most, and one for all the writes together.
    await advance(1);
    expect(build).toHaveBeenCalledTimes(3);
    await until(async () => (await titles())[0] === "新");
    await advance(30_000);
    expect(build).toHaveBeenCalledTimes(3);
  });

  it("starts at most one build a second through a burst of writes", async () => {
    const { snapshots, build, advance } = setUp(old);
    await snapshots.read();
    for (let at = 0; at < 50; at += 1) {
      snapshots.changed();
      await advance(100);
      await turns(5);
    }
    expect(build.mock.calls.length).toBeGreaterThanOrEqual(5);
    expect(build.mock.calls.length).toBeLessThanOrEqual(6);
  });

  it("keeps the last good list ten minutes while builds fail, then fails as a build does", async () => {
    const { snapshots, build, next, advance, titles } = setUp(old);
    await snapshots.read();
    const fault = new Error("虚构的故障");
    next(fault);
    await advance(60_000);
    expect(await titles()).toEqual(["旧"]);
    await until(() => warnings().length > 0);
    await advance(539_999);
    expect(await titles()).toEqual(["旧"]);
    await turns(5);
    await advance(1);
    await expect(snapshots.read()).rejects.toBe(fault);
    // Said once, without the error's own words, until a build succeeds again.
    expect(warnings()).toEqual(["[timeline] build_failed"]);
    next(fresh);
    expect(await titles()).toEqual(["新"]);
    expect(build.mock.calls.length).toBeGreaterThanOrEqual(4);
  });

  it("tries a failed build again at the next read, with the write still waiting", async () => {
    const { snapshots, build, next, advance, titles } = setUp(old);
    await snapshots.read();
    await advance(1_000);
    next(new Error("虚构的故障"));
    snapshots.changed();
    await until(() => warnings().length > 0);
    await turns(5);
    // Nobody reads: a failing build does not go round by itself.
    await advance(30_000);
    expect(build).toHaveBeenCalledTimes(2);
    next(fresh);
    expect(await titles()).toEqual(["旧"]);
    expect(build).toHaveBeenCalledTimes(3);
    await until(async () => (await titles())[0] === "新");
  });

  it("tries at most every ten seconds while a fault lasts, however many read", async () => {
    const { snapshots, build, next, advance, titles } = setUp(old);
    await snapshots.read();
    next(new Error("虚构的故障"));
    await advance(60_000);
    for (let second = 0; second < 60; second += 1) {
      expect(await titles()).toEqual(["旧"]);
      await advance(1_000);
      await turns(5);
    }
    expect(build.mock.calls.length).toBeGreaterThanOrEqual(6);
    expect(build.mock.calls.length).toBeLessThanOrEqual(8);
    // Once it is over, a write is again built within a second.
    next(fresh);
    await advance(10_000);
    await until(async () => (await titles())[0] === "新");
    const built = build.mock.calls.length;
    snapshots.changed();
    await advance(1_000);
    expect(build).toHaveBeenCalledTimes(built + 1);
  });

  it("fails the reader when nothing is kept, and builds again for the next one", async () => {
    const fault = new Error("虚构的故障");
    const { snapshots, next, titles } = setUp(fault);
    await expect(snapshots.read()).rejects.toBe(fault);
    next(old);
    expect(await titles()).toEqual(["旧"]);
  });

  it("fails a reader after a minute, and still takes the list when it comes", async () => {
    const { snapshots, build, next, advance, titles } = setUp(old);
    const running = deferred();
    next(running.promise);
    const waiting = expect(snapshots.read()).rejects.toThrow("took too long");
    await advance(60_000);
    await waiting;
    expect(warnings()).toEqual(["[timeline] build_failed"]);
    // Whoever comes while it still runs is told at once, and starts no other.
    await expect(snapshots.read()).rejects.toThrow("took too long");
    expect(build).toHaveBeenCalledOnce();
    running.resolve(old);
    await until(() =>
      titles().then(
        (now) => now[0] === "旧",
        () => false,
      ),
    );
    expect(warnings()).toHaveLength(1);
  });

  it.each([
    [65, 10],
    [200, 3],
  ])(
    "runs one build at a time when each takes %s seconds, and takes every list",
    async (seconds, lists) => {
      const { snapshots, build, advance, titles } = setUp(old);
      await snapshots.read();
      let running = 0;
      let most = 0;
      let finished = 0;
      build.mockImplementation(async () => {
        running += 1;
        most = Math.max(most, running);
        await new Promise((resolve) => setTimeout(resolve, seconds * 1_000));
        running -= 1;
        finished += 1;
        return listOf([entry("row", 618, `第${finished}份`)]);
      });
      // A reader every second and a write every ten, for 700 seconds.
      for (let second = 1; second <= 700; second += 1) {
        await advance(1_000);
        // Compressing takes real time, which this clock does not count.
        if (running === 0 && finished > 0)
          await until(async () => (await titles())[0] === `第${finished}份`);
        if (second % 10 === 0) snapshots.changed();
        await titles();
      }
      expect(most).toBe(1);
      expect(finished).toBe(lists);
    },
  );

  it("gives up a build that hangs for five minutes, so the next one can start", async () => {
    const { snapshots, build, next, advance, titles } = setUp(old);
    next(new Promise<never>(() => undefined));
    const waiting = expect(snapshots.read()).rejects.toThrow("took too long");
    await advance(60_000);
    await waiting;
    next(old);
    await advance(239_999);
    await expect(snapshots.read()).rejects.toThrow("took too long");
    expect(build).toHaveBeenCalledOnce();
    await advance(1);
    expect(await titles()).toEqual(["旧"]);
    expect(build).toHaveBeenCalledTimes(2);
  });

  it("waits ten seconds from a failure, however long the build took to fail", async () => {
    const { snapshots, build, now, advance, titles } = setUp(old);
    await snapshots.read();
    const begun = now();
    const starts: number[] = [];
    build.mockImplementation(async () => {
      starts.push((now() - begun) / 1_000);
      await new Promise((resolve) => setTimeout(resolve, 12_000));
      throw new Error("虚构的故障");
    });
    for (let second = 0; second < 130; second += 1) {
      await advance(1_000);
      expect(await titles()).toEqual(["旧"]);
    }
    expect(starts).toEqual([60, 82, 104, 126]);
  });
});

describe("a list in which an image did not resolve", () => {
  const whole = listOf([entry("row", 618, "整")]);
  const partial = (title: string) =>
    listOf([entry("row", 618, title)], { complete: false });

  it("takes the place of a whole one at once, so it holds no write back", async () => {
    const { snapshots, build, next, advance, titles } = setUp(whole);
    await snapshots.read();
    await advance(5_000);
    next(partial("缺"));
    snapshots.changed();
    await until(async () => (await titles())[0] === "缺");
    expect(build).toHaveBeenCalledTimes(2);
    expect(warnings()).toEqual([]);
    // It asks for the image once more at once, and then every minute.
    next(whole);
    await advance(1_000);
    await until(async () => (await titles())[0] === "整");
    expect(build).toHaveBeenCalledTimes(3);
  });

  it("borrows from the list that may still be answered, never from an older one", async () => {
    const images: TimelineImages = new Map([
      [
        "source",
        {
          id: "media-one",
          width: 1200,
          height: 800,
          src: "https://media.example.invalid/one.webp",
        },
      ],
    ]);
    const { snapshots, build, advance } = setUp(
      listOf([entry("row", 618)], { images }),
    );
    const lent = () => build.mock.calls.at(-1)![0];
    await snapshots.read();
    expect(lent().size).toBe(0);
    await advance(60_000);
    await snapshots.read();
    expect(build).toHaveBeenCalledTimes(2);
    expect(lent()).toBe(images);
    await turns(20);
    await advance(600_000);
    await snapshots.read();
    expect(build).toHaveBeenCalledTimes(3);
    expect(lent().size).toBe(0);
  });

  it("ends with the list it borrowed from, ten minutes after the image last resolved", async () => {
    const { snapshots, build, next, advance, titles } = setUp(whole);
    await snapshots.read();
    next(listOf([entry("row", 618, "借")], { fellBack: true }));
    // Built again every minute, each time from the images of the one before.
    for (let minute = 1; minute < 10; minute += 1) {
      await advance(60_000);
      await titles();
      await turns(20);
    }
    await advance(59_999);
    expect(await titles()).toEqual(["借"]);
    next(partial("缺"));
    await advance(1);
    // This reader waits, for a build that has nothing to borrow.
    expect(await titles()).toEqual(["缺"]);
    expect(build.mock.calls.at(-1)![0].size).toBe(0);
  });

  it("is answered when nothing is kept, and the next read tries again", async () => {
    const { snapshots, build, next, advance, titles } = setUp(partial("缺"));
    expect(await titles()).toEqual(["缺"]);
    await advance(1_000);
    next(whole);
    expect(await titles()).toEqual(["缺"]);
    expect(build).toHaveBeenCalledTimes(2);
    await until(async () => (await titles())[0] === "整");
    await snapshots.read();
    expect(build).toHaveBeenCalledTimes(2);
  });

  it("is tried again once a minute when the fault stays", async () => {
    const { build, next, advance, titles } = setUp(partial("缺一"));
    await titles();
    await advance(1_000);
    next(partial("缺二"));
    await until(async () => (await titles())[0] === "缺二");
    // A second one in a row: the fault is in the data, not in the moment.
    await advance(59_000);
    await titles();
    expect(build).toHaveBeenCalledTimes(2);
    await advance(1_000);
    await titles();
    expect(build).toHaveBeenCalledTimes(3);
  });
});

describe("a list with signed image URLs", () => {
  it.each([
    [60, 30_000],
    [300, 150_000],
    [600, 300_000],
  ])(
    "is answered for half of the %s seconds they answer; then a reader waits for a build",
    async (urlTtlSeconds, half) => {
      const signed = (title: string) =>
        listOf([entry("row", 618, title)], { urlTtlSeconds });
      /** What the first reader after a quiet stretch gets. */
      const after = async (quiet: number) => {
        const { next, advance, titles } = setUp(signed("旧签"));
        await titles();
        next(signed("新签"));
        await advance(quiet);
        return titles();
      };
      expect(await after(half - 1)).toEqual(["旧签"]);
      expect(await after(half)).toEqual(["新签"]);
    },
  );
});

describe("the first build before the listener opens", () => {
  const list = listOf([entry("row", 618, "首")]);

  it("leaves the list ready", async () => {
    const { snapshots, build, titles } = setUp(list);
    await snapshots.warmUp();
    expect(await titles()).toEqual(["首"]);
    expect(build).toHaveBeenCalledOnce();
    expect(warnings()).toEqual([]);
  });

  it("holds the start back for five seconds at most; a visitor then shares the build", async () => {
    const { snapshots, build, next, advance, titles } = setUp(list);
    const running = deferred();
    next(running.promise);
    let started = false;
    const start = snapshots.warmUp().then(() => {
      started = true;
    });
    await advance(4_999);
    expect(started).toBe(false);
    await advance(1);
    await start;
    expect(warnings()).toEqual(["[timeline] not_ready_at_start"]);
    const visitor = titles();
    running.resolve(list);
    expect(await visitor).toEqual(["首"]);
    expect(build).toHaveBeenCalledOnce();
  });

  it("does not stop the start when it fails, and says so without content", async () => {
    const { snapshots, next, titles } = setUp(new Error("虚构的内容"));
    await expect(snapshots.warmUp()).resolves.toBeUndefined();
    expect(warnings()).toEqual([
      "[timeline] build_failed",
      "[timeline] not_ready_at_start",
    ]);
    next(list);
    expect(await titles()).toEqual(["首"]);
  });
});
