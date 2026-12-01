import type { DiscoverQueuePage, DiscoverQueueRequest } from "@moya/contracts";
import { authorClient, AuthorRequestError } from "./author-data";

export type Progress = { after: number; passed: number[] };
export const initialProgress = (): Progress => ({ after: 0, passed: [] });
type DeviceQueue = Progress & {
  queue: string;
  token: string;
  owner: string | null;
};
type Change = (old: DeviceQueue | null) => DeviceQueue | null;
const storageKey = "artvenn.discover.queue.v1";
let storage: Promise<IDBDatabase | null> | undefined;
let transient: DeviceQueue | null = null;
let storageWriteFailed = false;
function database() {
  return (storage ??= new Promise<IDBDatabase | null>((resolve) => {
    try {
      const open = indexedDB.open(storageKey, 1);
      open.onupgradeneeded = () => open.result.createObjectStore("device");
      open.onsuccess = () => resolve(open.result);
      open.onerror = open.onblocked = () => resolve(null);
    } catch {
      resolve(null);
    }
  }));
}
function decode(value: unknown): DeviceQueue | null {
  if (!value || typeof value !== "object") return null;
  const q = value as Partial<DeviceQueue>;
  if (
    typeof q.queue !== "string" ||
    typeof q.token !== "string" ||
    (q.owner !== null && typeof q.owner !== "string") ||
    !Number.isSafeInteger(q.after) ||
    !Array.isArray(q.passed) ||
    !q.passed.every(Number.isSafeInteger)
  )
    return null;
  return q as DeviceQueue;
}
/** The read and conditional replacement share an IndexedDB transaction across tabs. */
async function changeDevice(change: Change): Promise<DeviceQueue | null> {
  const db = await database();
  if (db) {
    try {
      return await new Promise<DeviceQueue | null>((resolve, reject) => {
        const tx = db.transaction("device", "readwrite"),
          store = tx.objectStore("device"),
          get = store.get("queue");
        let next: DeviceQueue | null = null;
        get.onsuccess = () => {
          const old = decode(get.result);
          next = change(old);
          if (next !== old) {
            if (next) store.put(next, "queue");
            else store.delete("queue");
          }
        };
        tx.oncomplete = () => {
          transient = next;
          resolve(next);
        };
        tx.onabort = tx.onerror = () => reject(tx.error);
      });
    } catch {
      /* Storage can be denied after opening. */
    }
  }
  const update = () => {
    if (storageWriteFailed) {
      transient = change(transient);
      return transient;
    }
    let old = transient;
    try {
      const raw = localStorage.getItem(storageKey);
      old = raw ? decode(JSON.parse(raw)) : null;
    } catch {
      /* Use memory for this document. */
    }
    const next = change(old);
    transient = next;
    try {
      if (next !== old) {
        if (next) localStorage.setItem(storageKey, JSON.stringify(next));
        else localStorage.removeItem(storageKey);
      }
    } catch {
      storageWriteFailed = true;
    }
    return next;
  };
  return typeof navigator !== "undefined" && navigator.locks
    ? navigator.locks.request(storageKey, update)
    : update();
}
export function mergePasses(old: Progress, ordinals: number[]): Progress {
  const set = new Set(
    [...old.passed, ...ordinals].filter(
      (n) => Number.isSafeInteger(n) && n > old.after,
    ),
  );
  let after = old.after;
  const sorted = [...set].sort((a, b) => a - b);
  if (sorted.length > 200) after = sorted[sorted.length - 201]!;
  for (const n of sorted) {
    if (n === after + 1) after = n;
  }
  return { after, passed: sorted.filter((n) => n > after) };
}
export async function savePassed(queue: string, ordinals: number[]) {
  return changeDevice((old) => {
    if (!old || old.queue !== queue) return old;
    const merged = mergePasses(old, ordinals);
    return merged.after === old.after &&
      merged.passed.length === old.passed.length &&
      merged.passed.every((n, i) => n === old.passed[i])
      ? old
      : { ...old, ...merged };
  });
}
export type ListStart = Progress & { queue: string };
export type LoadState = {
  page: DiscoverQueuePage;
  start: ListStart;
  replace: boolean;
  guestRecovery: boolean;
};
let recoveredGuestPage: LoadState | null = null;
export async function loadDiscoverPage(options: {
  owner: string | null;
  cursor: { queue: string; after: number } | null;
  start: ListStart | null;
  restore: boolean;
  reset: boolean;
  current: () => boolean;
  preferences: () => Pick<
    DiscoverQueueRequest,
    "personalization" | "interests"
  >;
}): Promise<LoadState> {
  const { owner, cursor, reset, current } = options;
  const before = await changeDevice((old) => old);
  if (
    owner === null &&
    !cursor &&
    !reset &&
    recoveredGuestPage?.page.queue === before?.queue &&
    recoveredGuestPage
  ) {
    const result = recoveredGuestPage;
    recoveredGuestPage = null;
    return result;
  }
  if (owner !== null || reset) recoveredGuestPage = null;
  let device =
    before &&
    (before.owner === owner || (before.owner === null && owner !== null))
      ? before
      : null;
  const continuing = Boolean(
    cursor && !reset && device?.queue === cursor.queue,
  );
  const existingStart =
    options.start && options.start.queue === device?.queue
      ? options.start
      : null;
  let start: Progress =
    reset || !device
      ? initialProgress()
      : (options.restore || continuing) && existingStart
        ? existingStart
        : { after: device.after, passed: device.passed };
  let replace = !continuing;
  if (reset) device = null;
  const call = (
    active: DeviceQueue | null,
    progress: Progress,
    after: number,
  ) =>
    authorClient.queuePage({
      ...options.preferences(),
      after,
      passed: progress.passed,
      pageSize: 12,
      ...(active ? { queue: active.queue, token: active.token } : {}),
    });
  let page: DiscoverQueuePage,
    guestRecovery = false;
  try {
    page = await call(device, start, continuing ? cursor!.after : start.after);
  } catch (error) {
    if (
      !current() ||
      !(error instanceof AuthorRequestError) ||
      error.reason === "account_changed"
    )
      throw error;
    if (error.status === 401) {
      guestRecovery = owner !== null;
      if (guestRecovery) {
        device = null;
        start = initialProgress();
        replace = true;
      }
      page = await call(
        device,
        start,
        device && continuing ? cursor!.after : start.after,
      );
    } else if (error.status === 409 && !continuing && device) {
      device = null;
      start = initialProgress();
      replace = true;
      page = await call(null, start, 0);
    } else throw error;
  }
  if (!current()) throw new Error("页面已切换");
  if (!continuing && device && !page.items.length && !page.hasMore) {
    start = initialProgress();
    replace = true;
    page = await call(null, start, 0);
  }
  if (!current()) throw new Error("页面已切换");
  const finalOwner = guestRecovery ? null : owner;
  const accepted = await changeDevice((old) => {
    if (!current()) return old;
    if (old && old.queue !== before?.queue && old.queue !== page.queue)
      return old;
    if (page.token)
      return {
        queue: page.queue,
        token: page.token,
        owner: finalOwner,
        ...initialProgress(),
      };
    return old?.queue === page.queue ? { ...old, owner: finalOwner } : old;
  });
  if (accepted?.queue !== page.queue) {
    if (!accepted || (accepted.owner !== null && accepted.owner !== finalOwner))
      throw new Error("发现列表已更新，请重试");
    // A second tab completed the same first load first. Resume its winning queue.
    start = { after: accepted.after, passed: accepted.passed };
    page = await call(accepted, start, start.after);
    replace = true;
  }
  const result = {
    page,
    start: { queue: page.queue, ...start },
    replace,
    guestRecovery,
  };
  if (guestRecovery) recoveredGuestPage = { ...result, guestRecovery: false };
  return result;
}
