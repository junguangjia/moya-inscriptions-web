"use client";

/**
 * The Home feed the author is looking at (#390 r2 D2), for the dock's create
 * action and the editor's start screen, which offer 时间轴 only while Home shows
 * its 时间轴 feed.
 *
 * HomeScreen keeps its own feed state and reports the feed on mount and on
 * every commit through its existing `onFeedChange` seam; the author
 * composition writes that report into this external store. A feed switch
 * therefore re-renders only the components that read the store: never the
 * shell, the preview composition or HomeScreen itself. No URL, history entry,
 * editor target or contract changes.
 */

import { createContext, useContext, useSyncExternalStore } from "react";

import { useProductShell } from "../product-shell/product-shell";

import type { ReactNode } from "react";
import type { HomeFeed } from "./home-feed";

/** One store per author composition; `set` is safe to pass unbound. */
export interface ActiveHomeFeed {
  readonly get: () => HomeFeed;
  readonly set: (feed: HomeFeed) => void;
  readonly subscribe: (listener: () => void) => () => void;
}

export const createActiveHomeFeed = (initial: HomeFeed): ActiveHomeFeed => {
  let feed = initial;
  const listeners = new Set<() => void>();
  return {
    get: () => feed,
    set: (next) => {
      if (next === feed) return;
      feed = next;
      // A copy, so a listener that unsubscribes while notified skips no one.
      for (const listener of [...listeners]) listener();
    },
    subscribe: (listener) => {
      listeners.add(listener);
      return () => {
        listeners.delete(listener);
      };
    },
  };
};

const ActiveHomeFeedContext = createContext<ActiveHomeFeed | null>(null);

export const ActiveHomeFeedProvider = ({
  value,
  children,
}: {
  readonly value: ActiveHomeFeed;
  readonly children: ReactNode;
}) => (
  <ActiveHomeFeedContext.Provider value={value}>
    {children}
  </ActiveHomeFeedContext.Provider>
);

// Stable module-level fallbacks: useSyncExternalStore resubscribes whenever
// `subscribe` changes identity.
const noSubscription = (): (() => void) => () => undefined;
const noFeed = (): HomeFeed | null => null;

/** The reported Home feed, or null outside an author composition. */
export const useActiveHomeFeed = (): HomeFeed | null => {
  const store = useContext(ActiveHomeFeedContext);
  return useSyncExternalStore<HomeFeed | null>(
    store?.subscribe ?? noSubscription,
    store?.get ?? noFeed,
    store?.get ?? noFeed,
  );
};

/**
 * True only while the Home destination shows its 时间轴 feed. The feed stays
 * 时间轴 under 讨论 and 用户, so the destination is checked too; strict equality
 * keeps a shell double without `activeDestination` on today's behaviour.
 */
export const useHomeTimelineActive = (): boolean => {
  const { activeDestination } = useProductShell();
  const feed = useActiveHomeFeed();
  return activeDestination === "home" && feed === "timeline";
};
