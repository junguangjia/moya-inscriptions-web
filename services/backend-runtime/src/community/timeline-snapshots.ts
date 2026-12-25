import { createHash } from "node:crypto";
import { promisify } from "node:util";
import { brotliCompress, constants, gzip } from "node:zlib";

import { strongEntityTag } from "../http/entity-tag.js";

import type { EncodedJson } from "../http/encoded-json.js";
import type { AssembledTimeline, TimelineImages } from "@moya/api";
import type {
  Timeline,
  TimelineEntry,
  TimelineManifest,
} from "@moya/contracts";

/*
 * timeline-fast-load-v1: the Home timeline is assembled from every stored row
 * and every linked record's image, so it is finished once and kept in memory.
 * Readers get the kept answers; a build runs behind them when the list may
 * have changed (docs/development/home-timeline-v1.md, "The kept list").
 */

/** So long, and with no write since, the kept list is answered as it is. */
const FRESH_MS = 60_000;
/** After this it is not answered any more: a reader waits for a build. */
const KEPT_MS = 600_000;
/** Builds behind the readers start at most this often. */
const START_GAP_MS = 1_000;
/** And no sooner than this after one failed: a lasting fault is no loop. */
const RETRY_GAP_MS = 10_000;
/** A reader waits this long for a build, and then gets a failure. */
const WAIT_LIMIT_MS = 60_000;
/** A build that hangs this long is given up, so it cannot hold up every later one. */
const BUILD_LIMIT_MS = 300_000;
const WARM_UP_LIMIT_MS = 5_000;

const PART_ROWS = 300;
/** Holds every year of the contract, and halves down to single years. */
const FIRST_YEAR = -4096;
const END_YEAR = 4096;

/** One finished list: each answer agrees with the others. */
export interface TimelineSnapshot {
  readonly version: string;
  readonly list: EncodedJson;
  readonly manifest: EncodedJson;
  /** By the id the manifest gives a part. */
  readonly parts: ReadonlyMap<string, EncodedJson>;
}

interface TimelineCut {
  readonly fromYear: number;
  readonly entries: readonly TimelineEntry[];
}

/**
 * Cuts the list, which is in the order of its start years, into ranges of
 * years. A range of more than PART_ROWS rows is halved at its middle year
 * while it spans more than one year, so every cut stands at a fixed year and a
 * changed row changes only the part its year falls in.
 */
const cutTimeline = (
  entries: readonly TimelineEntry[],
  fromYear = FIRST_YEAR,
  toYear = END_YEAR,
): readonly TimelineCut[] => {
  if (entries.length === 0) return [];
  if (entries.length <= PART_ROWS || toYear - fromYear === 1)
    return [{ fromYear, entries }];
  const middle = (fromYear + toYear) / 2;
  const later = entries.findIndex(({ startYear }) => startYear >= middle);
  const at = later === -1 ? entries.length : later;
  return [
    ...cutTimeline(entries.slice(0, at), fromYear, middle),
    ...cutTimeline(entries.slice(at), middle, toYear),
  ];
};

const nameOf = (text: string): string =>
  createHash("sha256").update(text).digest("hex").slice(0, 32);

const toBrotli = promisify(brotliCompress);
const toGzip = promisify(gzip);
/** 9 takes milliseconds; 11 is a little smaller and takes a hundred times as long. */
const BROTLI = { params: { [constants.BROTLI_PARAM_QUALITY]: 9 } };
const encode = async (json: string, name: string): Promise<EncodedJson> => {
  const bytes = Buffer.from(json);
  const [br, gz] = await Promise.all([toBrotli(bytes, BROTLI), toGzip(bytes)]);
  return { etag: strongEntityTag(name), json: bytes, br, gzip: gz };
};

/**
 * The answers of a list. Everything is named by its content alone, so the same
 * rows give the same names in any process, and what `previous` already holds is
 * taken from there instead of compressed again.
 */
const encodeTimeline = async (
  timeline: Timeline,
  previous: TimelineSnapshot | undefined,
): Promise<TimelineSnapshot> => {
  const parts = new Map<string, EncodedJson>();
  const listed: TimelineManifest["parts"] = [];
  for (const { fromYear, entries } of cutTimeline(timeline.entries)) {
    const json = JSON.stringify({ entries });
    const id = nameOf(json);
    parts.set(id, previous?.parts.get(id) ?? (await encode(json, id)));
    listed.push({ id, fromYear, entries: entries.length });
  }
  const version = nameOf(listed.map(({ id }) => id).join(""));
  if (version === previous?.version) return previous;
  const manifest: TimelineManifest = { version, parts: listed };
  return {
    version,
    list: await encode(JSON.stringify(timeline), version),
    manifest: await encode(JSON.stringify(manifest), version),
    parts,
  };
};

/** `work`, or a failure once it has taken `limitMs`. */
const within = async <T>(limitMs: number, work: Promise<T>): Promise<T> => {
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    return await Promise.race([
      work,
      new Promise<never>((_resolve, reject) => {
        timer = setTimeout(
          () => reject(new Error("The timeline took too long")),
          limitMs,
        );
      }),
    ]);
  } finally {
    clearTimeout(timer);
  }
};

interface KeptTimeline {
  readonly snapshot: TimelineSnapshot;
  /** Lent to the next build, where one of them does not resolve. */
  readonly images: TimelineImages;
  /** When its build began to read, and how many writes were stored by then. */
  readonly readAt: number;
  readonly writes: number;
  /** From then on it is not answered any more, and lends no image. */
  readonly until: number;
  readonly complete: boolean;
  /** The next read tries again: the first list that lacks an image by a fault. */
  readonly retry: boolean;
}

/**
 * Owns the finished list. One build runs at a time, and a finished one takes
 * the place of the kept list in one assignment, so no reader sees the manifest
 * of one list with the parts of another.
 */
export class TimelineSnapshots {
  private build: ((kept: TimelineImages) => Promise<AssembledTimeline>) | null =
    null;
  private kept: KeptTimeline | null = null;
  /** The running build, as a reader waits for it. */
  private building: Promise<TimelineSnapshot> | null = null;
  /** No build starts behind the readers before this. */
  private nextAt = Number.NEGATIVE_INFINITY;
  private timer: ReturnType<typeof setTimeout> | null = null;
  /** Writes of rows stored so far; a list holds those made before its build. */
  private writes = 0;
  private failing = false;

  /** Milliseconds of a clock that never goes back. */
  constructor(private readonly now: () => number = () => performance.now()) {}

  /**
   * What assembles the list, given the images of the one still answered. The
   * application says so before anything reads.
   */
  buildWith(build: (kept: TimelineImages) => Promise<AssembledTimeline>): this {
    this.build = build;
    return this;
  }

  /** The kept list while it may be answered; else the next build's, or its error. */
  async read(): Promise<TimelineSnapshot> {
    const kept = this.answered();
    if (kept === null) return this.start();
    if (this.outdated(kept)) this.startBehind();
    return kept.snapshot;
  }

  /** A write of rows is stored: a build starts at once, and nobody waits for it. */
  changed(): void {
    this.writes += 1;
    this.startBehind();
  }

  /**
   * The first build, awaited before the listener opens: at most 5 s, and never
   * a reason not to start. Without it the first reader waits for a build.
   */
  async warmUp(): Promise<void> {
    try {
      await within(WARM_UP_LIMIT_MS, this.start());
    } catch {
      console.warn("[timeline] not_ready_at_start");
    }
  }

  /** The kept list, while it may be answered. */
  private answered(): KeptTimeline | null {
    return this.kept !== null && this.now() < this.kept.until
      ? this.kept
      : null;
  }

  private outdated(kept: KeptTimeline): boolean {
    return (
      kept.retry ||
      kept.writes !== this.writes ||
      this.now() - kept.readAt >= FRESH_MS
    );
  }

  /**
   * The running build, or a new one. A reader waits a minute for it at most.
   * It keeps its turn until it ends all the same, so that no second one runs
   * beside it on a slow database, and its list is still taken.
   */
  private start(): Promise<TimelineSnapshot> {
    if (this.building !== null) return this.building;
    const readAt = this.now();
    const writes = this.writes;
    this.nextAt = readAt + START_GAP_MS;
    const run = this.run(readAt, writes);
    const building = within(WAIT_LIMIT_MS, run);
    this.building = building;
    building.catch(() => {
      if (!this.failing) console.warn("[timeline] build_failed");
      this.failing = true;
    });
    const end = () => {
      this.building = null;
      // A write stored after this build began to read may not be in it.
      if (this.writes !== writes) this.startBehind();
    };
    run.then(
      () => {
        this.failing = false;
        end();
      },
      () => {
        this.nextAt = this.now() + RETRY_GAP_MS;
        end();
      },
    );
    return building;
  }

  /** Starts a build no reader waits for; a running one is followed by its end. */
  private startBehind(): void {
    if (this.building !== null || this.timer !== null) return;
    const wait = this.nextAt - this.now();
    if (wait <= 0) {
      // Its failure is logged once, and the next read tries again.
      this.start().catch(() => undefined);
      return;
    }
    this.timer = setTimeout(() => {
      this.timer = null;
      if (this.kept === null || this.outdated(this.kept)) this.startBehind();
    }, wait);
    this.timer.unref();
  }

  private async run(readAt: number, writes: number): Promise<TimelineSnapshot> {
    if (this.build === null) throw new Error("The timeline has no build");
    const last = this.kept;
    const kept = this.answered();
    const { timeline, images, fellBack, complete, urlTtlSeconds } =
      await within(BUILD_LIMIT_MS, this.build(kept?.images ?? new Map()));
    const snapshot = await encodeTimeline(timeline, last?.snapshot);
    this.kept = {
      snapshot,
      images,
      readAt,
      writes,
      until: Math.min(
        readAt + KEPT_MS,
        // Its last reader has half the life of the signed URLs in it left.
        readAt + ((urlTtlSeconds ?? Infinity) * 1_000) / 2,
        // A borrowed image holds no longer than in the list it came from.
        fellBack && kept !== null ? kept.until : Infinity,
      ),
      complete,
      // Lost again, the image is at fault, not the moment: the usual minute.
      retry: !complete && last?.complete !== false,
    };
    return snapshot;
  }
}
