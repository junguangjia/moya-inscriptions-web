"use client";
import {
  useCallback,
  useEffect,
  useReducer,
  useRef,
  useSyncExternalStore,
} from "react";
import type { AuthorBadge } from "@moya/contracts";
import { avatarThumbSrc } from "../media/profile-image";
import { useAuthors } from "./author-context";
import { authorClient } from "./author-data";

export type AuthorBadgeEntry = Pick<
  AuthorBadge,
  "displayName" | "studioName" | "following"
> & { readonly avatarSrc: string | null };
interface Stored {
  /** The list scope this entry answers; null retries on the next request. */
  readonly scope: string | null;
  readonly value: AuthorBadgeEntry | null;
}

/**
 * The one badge cache of this page: one read per distinct author and list
 * revision, shared by feed headers, the Detail author line and avatar
 * lists. A newer list revision or a session recheck keeps showing the
 * previous badge, so a refocus never blanks a header; a session error hides
 * it. It holds one viewer's reads and is emptied when the viewer changes.
 */
const store = {
  viewer: null as string | null,
  badges: new Map<string, Stored>(),
  pending: new Set<string>(),
  /** The newest read or local follow per author; older reads are dropped. */
  latest: new Map<string, number>(),
  sequence: 0,
  listeners: new Map<string, Set<() => void>>(),
};
const watch = (authorIds: readonly string[], listener: () => void) => {
  for (const id of authorIds) {
    const set = store.listeners.get(id) ?? new Set();
    set.add(listener);
    store.listeners.set(id, set);
  }
  return () => {
    for (const id of authorIds) {
      const set = store.listeners.get(id);
      set?.delete(listener);
      if (set?.size === 0) store.listeners.delete(id);
    }
  };
};
const changed = (authorId: string) => {
  for (const listener of [...(store.listeners.get(authorId) ?? [])]) listener();
};
const resetFor = (viewer: string | null) => {
  if (store.viewer === viewer) return;
  store.viewer = viewer;
  store.badges.clear();
  store.pending.clear();
  store.latest.clear();
};
/** Tests only: forget every read, as a new page would. */
export const resetAuthorBadges = () => {
  resetFor(null);
  queued.length = 0;
  reading = 0;
};
const read = (viewer: string, authorId: string) =>
  store.viewer === viewer ? store.badges.get(authorId) : undefined;
/** The badge this viewer already holds for an author, if any; never reads. */
export const peekAuthorBadge = (
  viewer: string,
  authorId: string,
): AuthorBadgeEntry | null => read(viewer, authorId)?.value ?? null;

/** Badges kept for authors nobody watches; older ones are read again. */
const BADGE_LIMIT = 300;
/** At most this many badge reads in flight; an avatar list of many authors queues the rest. */
const MAX_READS = 4;
let reading = 0;
const queued: Array<() => void> = [];
const limited = (start: () => Promise<unknown> | null) => {
  const run = () => {
    const started = start();
    if (!started) return next();
    reading++;
    void started.finally(() => {
      reading = Math.max(0, reading - 1);
      next();
    });
  };
  const next = () => {
    if (reading < MAX_READS) queued.shift()?.();
  };
  if (reading < MAX_READS) run();
  else queued.push(run);
};

const load = (viewer: string, scope: string, authorId: string) => {
  resetFor(viewer);
  if (store.badges.get(authorId)?.scope === scope) return;
  const key = `${scope}:${authorId}`;
  if (store.pending.has(key)) return;
  const sequence = ++store.sequence;
  store.latest.set(authorId, sequence);
  store.pending.add(key);
  limited(() => {
    // A queued read whose viewer changed, that a newer read overtook or that
    // nobody watches any more is skipped.
    if (
      store.viewer !== viewer ||
      store.latest.get(authorId) !== sequence ||
      !store.listeners.has(authorId)
    ) {
      store.pending.delete(key);
      return null;
    }
    return startRead(viewer, scope, key, authorId, sequence);
  });
};
const startRead = (
  viewer: string,
  scope: string,
  key: string,
  authorId: string,
  sequence: number,
) =>
  authorClient.badge(authorId).then(
    (badge) =>
      settle(viewer, key, authorId, sequence, {
        scope,
        value: {
          displayName: badge.displayName,
          studioName: badge.studioName,
          following: badge.following,
          avatarSrc: avatarThumbSrc(badge.avatar),
        },
      }),
    // A refusal removes the badge for this scope. A transient outage keeps
    // the previous one and reads again on the next request.
    (error: { status?: number; reason?: string | null }) =>
      settle(
        viewer,
        key,
        authorId,
        sequence,
        [403, 404].includes(error?.status ?? 0) ||
          (error?.status === 401 && error.reason !== "account_changed")
          ? { scope, value: null }
          : { scope: null, value: store.badges.get(authorId)?.value ?? null },
      ),
  );
const settle = (
  viewer: string,
  key: string,
  authorId: string,
  sequence: number,
  next: Stored,
) => {
  if (store.viewer !== viewer) return;
  store.pending.delete(key);
  // A read overtaken by a newer read or a local follow never overwrites it.
  if (store.latest.get(authorId) !== sequence) return;
  // The most recently read last; the oldest unwatched authors leave first.
  store.badges.delete(authorId);
  store.badges.set(authorId, next);
  for (const id of store.badges.keys()) {
    if (store.badges.size <= BADGE_LIMIT) break;
    if (store.listeners.has(id)) continue;
    // An author with a read in flight keeps its sequence, so the read can land.
    if ([...store.pending].some((key) => key.endsWith(`:${id}`))) continue;
    store.badges.delete(id);
    store.latest.delete(id);
  }
  changed(authorId);
};

/** Shows a confirmed follow at once in every badge of that author. */
export const setBadgeFollowing = (
  viewer: string,
  authorId: string,
  following: boolean,
) => {
  const entry = store.badges.get(authorId);
  if (store.viewer !== viewer || !entry?.value) return;
  store.latest.set(authorId, ++store.sequence);
  store.badges.set(authorId, {
    scope: entry.scope,
    value: { ...entry.value, following },
  });
  changed(authorId);
};

const useBadgeScope = () => {
  const author = useAuthors();
  const viewer = author.viewer?.id ?? "guest";
  return {
    viewer,
    // A passive same-reader check keeps listRevision; a real change bumps it.
    scope: `${viewer}:${author.listRevision}`,
    suspended: author.checking || author.sessionError,
    hidden: author.sessionError,
  };
};

/** One author's badge: undefined while loading, null when unavailable. */
export const useAuthorBadge = (
  authorId: string | null,
): AuthorBadgeEntry | null | undefined => {
  const { viewer, scope, suspended, hidden } = useBadgeScope();
  const subscribe = useCallback(
    (listener: () => void) => watch(authorId ? [authorId] : [], listener),
    [authorId],
  );
  const snapshot = () => (authorId ? read(viewer, authorId) : undefined);
  const stored = useSyncExternalStore(subscribe, snapshot, snapshot);
  useEffect(() => {
    if (authorId && !suspended) load(viewer, scope, authorId);
  }, [authorId, scope, suspended, viewer]);
  return hidden ? undefined : stored?.value;
};

/** Badges of many authors, for avatar lists: a getter by author id. */
export const useAuthorBadges = (authorIds: readonly string[]) => {
  const { viewer, scope, suspended, hidden } = useBadgeScope();
  const ids = JSON.stringify([...new Set(authorIds)].sort());
  const [, rerender] = useReducer((n: number) => n + 1, 0);
  // What this render showed: a badge that settles before the effect subscribes still repaints.
  const shown = (JSON.parse(ids) as string[]).map((id) => read(viewer, id));
  const rendered = useRef(shown);
  rendered.current = shown;
  useEffect(() => {
    const list = JSON.parse(ids) as string[];
    const stop = watch(list, rerender);
    if (list.some((id, index) => read(viewer, id) !== rendered.current[index]))
      rerender();
    if (!suspended) for (const id of list) load(viewer, scope, id);
    return stop;
  }, [ids, scope, suspended, viewer]);
  return (authorId: string) =>
    hidden ? undefined : read(viewer, authorId)?.value;
};
