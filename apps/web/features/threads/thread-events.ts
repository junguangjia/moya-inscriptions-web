/**
 * contextual-publish-entry-v1 (#390 r2): dispatched on `window` once a
 * member's Thread proposal is confirmed, so a mounted 话题 list re-reads its
 * first page at a fresh anchor. A module of its own, so tests that mock
 * `use-threads` still announce and listen through the real event.
 */
export const THREADS_CHANGED_EVENT = "yoyi:threads-changed";

export const announceThreadsChanged = (): void => {
  globalThis.dispatchEvent?.(new Event(THREADS_CHANGED_EVENT));
};
