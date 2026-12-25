import { useEffect, useState } from "react";

import { AuthorRequestError, authorClient } from "../../authors/author-data";

import type { TimelineEntry, TimelineManifest } from "@moya/contracts";
import type { TimelineStart } from "./timeline-model";

/*
 * The Home timeline as this page session holds it, shared by the feed and the
 * entry pickers (发布作品 and the work page's 关联词条): one whole list, read on
 * the feed's first activation or by the first picker that needs it, never
 * with the page.
 *
 * timeline-fast-load-v1: it travels as a small manifest and parts named by
 * their content. The browser keeps the parts, so a later visit asks for the
 * manifest and for the parts that changed. They are put together only when all
 * are here, so nobody sees half a list or a mix of two. A failure or an empty
 * answer changes nothing, and the next caller reads again. The list is public
 * and the same for every account; only the whole read of a Backend that does
 * not know the manifest is still refused when it overlaps an account change.
 */

/** The manifest that came with the page stands for a read this long. */
const PAGE_MANIFEST_MS = 60_000;
/** Manifests one load goes through: a part replaced meanwhile needs the next. */
const MANIFEST_ROUNDS = 3;

let sessionEntries: readonly TimelineEntry[] | null = null;
/** The manifest that list was put together from; null for a whole read. */
let sessionVersion: string | null = null;
let sessionFetchedAt = 0;
/** Parts by id: the list's own, and those that came for the next one. */
let parts = new Map<string, readonly TimelineEntry[]>();
/** What the home page brought; its manifest opens one load. */
let page: {
  readonly start: TimelineStart;
  readonly at: number;
  used: boolean;
} | null = null;
let pending: {
  readonly read: Promise<readonly TimelineEntry[]>;
  /** The account a whole read answers for, once it has begun. */
  readonly wholeRead: { epoch: number | null };
} | null = null;

/** The list this page session holds, or null before a read succeeded. */
export const cachedTimeline = (): readonly TimelineEntry[] | null =>
  sessionEntries;

/** When the last read was started or its manifest was asked (0 before any). */
export const timelineFetchedAt = (): number => sessionFetchedAt;

/** Marks a refresh as started, so callers that check the age wait. */
export const markTimelineFetched = (): void => {
  sessionFetchedAt = Date.now();
};

/** Whether asking for the list again costs its manifest, not all of it. */
export const timelineCameInParts = (): boolean => sessionVersion !== null;

/** What the home page brought of the list; the same object is not news. */
export const takeTimelineStart = (start: TimelineStart): void => {
  if (page?.start === start) return;
  page = { start, at: Date.now(), used: false };
  // A first part whose every row came with the page need not be asked for.
  const first = start.manifest.parts[0];
  if (first !== undefined && first.entries === start.entries.length)
    parts.set(first.id, start.entries);
};

const isNotFound = (error: unknown): boolean =>
  error instanceof AuthorRequestError && error.status === 404;

/** Once, and while it is young: who asks again asks what has changed since. */
const pageManifest = () => {
  if (page === null || page.used || Date.now() - page.at >= PAGE_MANIFEST_MS)
    return null;
  page.used = true;
  return { manifest: page.start.manifest, at: page.at };
};

const readManifest = async () => {
  const at = Date.now();
  return { manifest: await authorClient.timelineManifest(), at };
};

/** Whether the part is here now; false says it has just been replaced. */
const readPart = async (id: string, again = false): Promise<boolean> => {
  try {
    const { entries } = await authorClient.timelinePart(id, again);
    parts.set(id, entries);
    return true;
  } catch (error) {
    if (isNotFound(error)) return false;
    if (again) throw error;
    return readPart(id, true);
  }
};

/** Every part is here: the one place a list in parts becomes the session's. */
const putTogether = (
  manifest: TimelineManifest,
  at: number,
): readonly TimelineEntry[] => {
  const held = new Map(
    manifest.parts.map(({ id }) => [id, parts.get(id)!] as const),
  );
  const entries = [...held.values()].flat();
  sessionFetchedAt = at;
  if (entries.length > 0) {
    parts = held;
    sessionEntries = entries;
    sessionVersion = manifest.version;
  }
  return entries;
};

const readInParts = async (): Promise<readonly TimelineEntry[]> => {
  let { manifest, at } = pageManifest() ?? (await readManifest());
  for (let round = 1; ; round += 1) {
    if (sessionEntries !== null && manifest.version === sessionVersion) {
      sessionFetchedAt = at;
      return sessionEntries;
    }
    const missing = manifest.parts.filter(({ id }) => !parts.has(id));
    const here = await Promise.all(missing.map(({ id }) => readPart(id)));
    if (!here.includes(false)) return putTogether(manifest, at);
    if (round === MANIFEST_ROUNDS)
      throw new Error("The timeline kept changing while it was read");
    ({ manifest, at } = await readManifest());
  }
};

/** The read before timeline-fast-load-v1: one answer, bound to the account. */
const readWhole = async (): Promise<readonly TimelineEntry[]> => {
  const { entries } = await authorClient.timeline();
  if (entries.length > 0) {
    sessionEntries = entries;
    sessionVersion = null;
  }
  sessionFetchedAt = Date.now();
  return entries;
};

/**
 * The newest list. One load at a time, shared by overlapping callers; a whole
 * read that began under another account is not joined. `accountChecked`
 * resolves when no account check is under way: only the whole read waits.
 */
export const loadTimeline = (
  accountChecked: () => Promise<void> = () => Promise.resolve(),
): Promise<readonly TimelineEntry[]> => {
  if (
    pending !== null &&
    (pending.wholeRead.epoch === null ||
      pending.wholeRead.epoch === authorClient.accountEpoch())
  )
    return pending.read;
  const wholeRead: { epoch: number | null } = { epoch: null };
  const read: Promise<readonly TimelineEntry[]> = readInParts()
    .catch(async (error: unknown) => {
      // Parts say so themselves: a 404 here is a Backend without a manifest.
      if (!isNotFound(error)) throw error;
      await accountChecked();
      wholeRead.epoch = authorClient.accountEpoch();
      return readWhole();
    })
    .finally(() => {
      if (pending?.read === read) pending = null;
    });
  pending = { read, wholeRead };
  return read;
};

export type TimelineEntriesState =
  | { readonly state: "idle" }
  | { readonly state: "loading" }
  | { readonly state: "ready"; readonly entries: readonly TimelineEntry[] }
  | { readonly state: "failed" };

/**
 * The shared list for a picker: what the session holds at once, else a read
 * started only while `wanted` (the picker is open, or a chosen entry needs
 * its name). `retry` reads again after a failure.
 */
export const useTimelineEntries = (
  wanted: boolean,
): { readonly entries: TimelineEntriesState; readonly retry: () => void } => {
  const [attempt, setAttempt] = useState(0);
  const [state, setState] = useState<TimelineEntriesState>(() =>
    sessionEntries === null
      ? { state: "idle" }
      : { state: "ready", entries: sessionEntries },
  );
  useEffect(() => {
    if (sessionEntries !== null) {
      const entries = sessionEntries;
      setState((current) =>
        current.state === "ready" && current.entries === entries
          ? current
          : { state: "ready", entries },
      );
      return undefined;
    }
    if (!wanted) return undefined;
    let stale = false;
    setState({ state: "loading" });
    loadTimeline().then(
      (entries) => {
        if (!stale)
          setState(
            entries.length === 0
              ? { state: "failed" }
              : { state: "ready", entries },
          );
      },
      () => {
        if (!stale) setState({ state: "failed" });
      },
    );
    return () => {
      stale = true;
    };
  }, [attempt, wanted]);
  return { entries: state, retry: () => setAttempt((value) => value + 1) };
};

/*
 * Full titles learned without the list (Catalog Detail and the work page
 * read their entry's title), so 关联词条 can name an entry it was opened
 * with before, or without, reading the list. Titles are public.
 */
const knownNames = new Map<string, string>();

export const rememberTimelineEntryName = (
  id: string,
  fullTitle: string,
): void => {
  knownNames.set(id, fullTitle);
};

export type TimelineEntryName =
  | { readonly state: "none" }
  | { readonly state: "loading" }
  | { readonly state: "named"; readonly name: string }
  /** The list holds no such entry (it was hidden since it was chosen). */
  | { readonly state: "missing" }
  | { readonly state: "failed" };

/**
 * The full title of a chosen entry (with its dynasty, as the picker and the
 * 词条卡 name it): what was learned or the session's list names, else a
 * read of the list, started only because a name is needed.
 */
export const useTimelineEntryName = (
  id: string | null,
): { readonly name: TimelineEntryName; readonly retry: () => void } => {
  const cachedEntry =
    id === null ? undefined : sessionEntries?.find((entry) => entry.id === id);
  const known =
    id === null ? undefined : (cachedEntry?.fullTitle ?? knownNames.get(id));
  const { entries, retry } = useTimelineEntries(
    id !== null && known === undefined,
  );
  if (id === null) return { name: { state: "none" }, retry };
  if (known !== undefined)
    return { name: { state: "named", name: known }, retry };
  if (entries.state === "ready") {
    const entry = entries.entries.find((candidate) => candidate.id === id);
    return {
      name:
        entry === undefined
          ? { state: "missing" }
          : { state: "named", name: entry.fullTitle },
      retry,
    };
  }
  return {
    name:
      entries.state === "failed" ? { state: "failed" } : { state: "loading" },
    retry,
  };
};
