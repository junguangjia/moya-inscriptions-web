"use client";

import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useRef,
  useState,
} from "react";

import { useAuthors } from "../../authors/author-context";
import { authorClient } from "../../authors/author-data";
import { TimelineFeed } from "./timeline-feed";
import {
  cachedTimelinePostCounts,
  timelinePostCountsFresh,
  emptyTimelinePostCounts,
  invalidateTimelinePostCounts,
  loadTimelinePostCounts,
  subscribeTimelinePostCounts,
} from "./timeline-posts-data";
import {
  cachedTimeline,
  loadTimeline,
  markTimelineFetched,
  takeTimelineStart,
  timelineCameInParts,
  timelineFetchedAt,
} from "./timeline-session";

import type { RefObject } from "react";
import type { TimelineEntry } from "@moya/contracts";
import type { HomeFeedState } from "../home-feed";
import type { TimelineStart } from "./timeline-model";

/*
 * The list loads on the feed's first activation, not with the page: every
 * panel mounts and server-renders, and few visitors open them all. The page
 * brings only its beginning (timeline-fast-load-v1), which stands on screen
 * from the first moment until the whole list takes its place. The list stays
 * cached for the page session (timeline-session.ts, shared with the entry
 * pickers); a failure or an empty answer is retried on the next activation.
 *
 * An older list refreshes in place: when the feed comes back, or when an
 * image fails to load, because linked images can carry signed URLs that last
 * five minutes and load only when their row is reached. That asks for the
 * manifest, and an unchanged one changes nothing on screen but tries the
 * failed images again.
 *
 * timeline-posts-v1: the rows' post counts are the viewer's own read, made
 * after the list is on screen, so they never hold up its first paint; a
 * count of another account is never shown.
 */
const REFRESH_AFTER_MS = 60_000;
/** A list that came in one piece is all read again, so it is asked less. */
const WHOLE_REFRESH_AFTER_MS = 240_000;
const IMAGE_RETRY_AFTER_MS = 60_000;

const populated = (
  items: readonly TimelineEntry[],
): HomeFeedState<TimelineEntry> => ({ state: "populated", items });

interface CountsState {
  readonly epoch: number;
  /** The change of posts it was read after (countsRevision). */
  readonly revision: number;
  readonly counts: ReadonlyMap<string, number>;
}

/** Whether the feed is not in front, or its scroll is still being put back. */
const isCovered = (feed: HTMLElement | null): boolean =>
  (feed?.closest("[inert], [data-scroll-restoring]") ?? null) !== null ||
  document.querySelector("dialog[open]") !== null;

/**
 * Calls `act` once the feed is in front again and its scroll is back. The
 * shell marks a scroll it restores. A PC's page is also put back by the browser
 * itself, with the history entry of a dialog that closed: unmarked, and up to a
 * frame after the dialog has gone, so two frames have to pass.
 */
const whenUncovered = (
  feedRef: RefObject<HTMLElement | null>,
  act: () => void,
): (() => void) => {
  let frame: number | null = null;
  const look = () => {
    if (frame !== null || isCovered(feedRef.current)) return;
    frame = window.requestAnimationFrame(() => {
      frame = window.requestAnimationFrame(() => {
        frame = null;
        if (!isCovered(feedRef.current)) act();
      });
    });
  };
  const observer = new MutationObserver(look);
  observer.observe(document.documentElement, {
    attributeFilter: ["inert", "open", "data-scroll-restoring"],
    childList: true,
    subtree: true,
  });
  return () => {
    observer.disconnect();
    if (frame !== null) window.cancelAnimationFrame(frame);
  };
};

interface Drawn {
  readonly state: HomeFeedState<TimelineEntry>;
  readonly counts: CountsState | null;
}

/**
 * What the feed draws: the newest list and post counts, unless it is covered
 * (Detail, a dialog, another feed). The reader's place is then a scroll offset
 * that is put back later, and it names the same row only among the rows it was
 * read with. So those stay, and what came meanwhile follows once the feed is
 * in front, where the window holds the reader's row (use-timeline-window.ts).
 * The first list waits for nothing: no reader had a place in it, or only in
 * its beginning, whose rows it does not move.
 */
const useDrawn = (
  state: HomeFeedState<TimelineEntry>,
  counts: CountsState | null,
  feedRef: RefObject<HTMLElement | null>,
): Drawn => {
  const [drawn, setDrawn] = useState<Drawn>({ state, counts });
  useLayoutEffect(() => {
    if (drawn.state === state && drawn.counts === counts) return undefined;
    // Never flushed within the frame that calls it: a phone's pager would see
    // the list's new height before the window's scroll, and undo that scroll.
    const draw = () => setDrawn({ state, counts });
    if (drawn.state.state === "populated" && isCovered(feedRef.current))
      return whenUncovered(feedRef, draw);
    draw();
    return undefined;
  }, [counts, drawn, feedRef, state]);
  return drawn;
};

/**
 * Resolves when no account check is under way. Only the whole read of an
 * older Backend asks: overlapping the check, it is refused as it lands.
 */
const useAccountChecked = (checking: boolean): (() => Promise<void>) => {
  const latest = useRef(checking);
  latest.current = checking;
  const waiting = useRef<(() => void)[]>([]);
  useEffect(
    // The check's end and the feed's own both let the readers go on.
    () => () => {
      for (const go of waiting.current.splice(0)) go();
    },
    [checking],
  );
  return useCallback(
    () =>
      new Promise((resolve) => {
        if (latest.current) waiting.current.push(resolve);
        else resolve();
      }),
    [],
  );
};

export const LiveTimeline = ({
  active,
  start,
}: {
  readonly active: boolean;
  /** What the home page brought of the list, when it could. */
  readonly start?: TimelineStart | undefined;
}) => {
  const { checking, viewer } = useAuthors();
  const viewerId = viewer?.id ?? null;
  const accountChecked = useAccountChecked(checking);
  const [state, setState] = useState<HomeFeedState<TimelineEntry>>(() => {
    const entries = cachedTimeline();
    return entries === null ? { state: "loading" } : populated(entries);
  });
  const show = useCallback(
    (entries: readonly TimelineEntry[]) =>
      setState((current) =>
        current.state === "populated" && current.items === entries
          ? current
          : populated(entries),
      ),
    [],
  );
  useEffect(() => {
    if (start !== undefined) takeTimelineStart(start);
  }, [start]);
  /** An image has failed since the list on screen came. */
  const imageFailed = useRef(false);
  const refresh = useCallback(
    (minimumAgeMs: number) => {
      if (Date.now() - timelineFetchedAt() < minimumAgeMs) return;
      markTimelineFetched();
      // A failed refresh keeps the list on screen.
      loadTimeline(accountChecked).then(
        (entries) => {
          if (entries.length === 0) return;
          // A row tries its image again when its entry is a new object, and
          // rows that did not change come as the objects they were.
          show(
            imageFailed.current
              ? entries.map((entry) => ({ ...entry }))
              : entries,
          );
          imageFailed.current = false;
        },
        () => undefined,
      );
    },
    [accountChecked, show],
  );
  const refreshAfterImageFailure = useCallback(() => {
    imageFailed.current = true;
    refresh(IMAGE_RETRY_AFTER_MS);
  }, [refresh]);
  // `checking` is here for a page that gets the focus back: that checks the
  // account again, and the feed counts as come back.
  useEffect(() => {
    if (!active) return undefined;
    const cached = cachedTimeline();
    if (cached !== null) {
      show(cached);
      refresh(
        timelineCameInParts() ? REFRESH_AFTER_MS : WHOLE_REFRESH_AFTER_MS,
      );
      return undefined;
    }
    let stale = false;
    setState({ state: "loading" });
    loadTimeline(accountChecked).then(
      (entries) => {
        if (stale) return;
        if (entries.length === 0) setState({ state: "unavailable" });
        else show(entries);
      },
      () => {
        if (!stale) setState({ state: "unavailable" });
      },
    );
    return () => {
      stale = true;
    };
  }, [accountChecked, active, checking, refresh, show]);

  const [counts, setCounts] = useState<CountsState | null>(() => {
    const cached = cachedTimelinePostCounts();
    // Stale counts still draw the rows, but are not "loaded" (revision -1)
    // until the refresh answers, so a missing id is not taken for 0.
    return cached === null
      ? null
      : {
          epoch: authorClient.accountEpoch(),
          revision: timelinePostCountsFresh() ? 0 : -1,
          counts: cached,
        };
  });
  const [countsRevision, setCountsRevision] = useState(0);
  const listShown = state.state === "populated";
  useEffect(() => {
    if (!active || checking || !listShown) return undefined;
    let stale = false;
    const epoch = authorClient.accountEpoch();
    const revision = countsRevision;
    // A failed read keeps the rows as they are: a count is never required.
    loadTimelinePostCounts().then(
      (next) => {
        if (!stale && authorClient.accountEpoch() === epoch)
          setCounts({ epoch, revision, counts: next });
      },
      () => undefined,
    );
    return () => {
      stale = true;
    };
  }, [active, checking, countsRevision, listShown, viewerId]);
  // Any change of posts (an attachment from the card deck or a 词条卡, a
  // move on a work page, a published post) reads the counts again while the
  // feed is shown.
  useEffect(
    () =>
      subscribeTimelinePostCounts(() =>
        setCountsRevision((value) => value + 1),
      ),
    [],
  );
  const postsChanged = useCallback(() => invalidateTimelinePostCounts(), []);
  const feedRef = useRef<HTMLDivElement>(null);
  const drawn = useDrawn(state, counts, feedRef);
  const shown =
    drawn.counts?.epoch === authorClient.accountEpoch() ? drawn.counts : null;
  // Issue #422: loaded means read for this account since the last change of
  // posts; pending, failed or stale counts are not, and a row tap then reads
  // its own total before choosing the deck or the 词条卡.
  const countsLoaded = shown !== null && shown.revision === countsRevision;

  return (
    <TimelineFeed
      active={active}
      beginning={start}
      feedRef={feedRef}
      onMediaFailed={refreshAfterImageFailure}
      onPostsChanged={postsChanged}
      postCounts={shown?.counts ?? emptyTimelinePostCounts()}
      postCountsLoaded={countsLoaded}
      state={drawn.state}
    />
  );
};
