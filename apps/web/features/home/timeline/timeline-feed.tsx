"use client";

import {
  useCallback,
  useEffect,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import { createPortal } from "react-dom";
import { Icon } from "@moya/ui";

import { useProductShell } from "../../product-shell/product-shell";
import { isWideLayout } from "../../shell/device-platform";
import { TimelineCardDeck, timelineDeckOpens } from "./timeline-card-deck";
import { useOpenPostEditor } from "./timeline-detail";
import { TimelineEntryCard } from "./timeline-entry-card";
import { TimelineEraSheet, TimelineLegendSheet } from "./timeline-era-sheet";
import { parseYearParam } from "./timeline-format";
import {
  TIMELINE_POSTS_COUNT_PAGE,
  readTimelinePosts,
} from "./timeline-posts-data";
import {
  TIMELINE_RAIL,
  TIMELINE_TEXT_SIZES,
  buildRailCells,
  buildTimelineIndex,
  buildTimelineRows,
  closedTimelineEras,
  estimateRowHeight,
  estimateTextWidth,
  measureByRuns,
  railCellIndexOfEra,
  railRowAt,
  rowIndexForEra,
  rowIndexForYear,
  rowIndexInEra,
  timelineColumns,
  timelineMarkerYear,
  timelinePositionAt,
} from "./timeline-model";
import { TimelineRail } from "./timeline-rail";
import { TimelineRowView } from "./timeline-rows";
import { TimelineSheet } from "./timeline-sheet";
import {
  TimelineWideChrome,
  WIDE_CHROME_HEIGHT,
  useTimelineWideFrame,
} from "./timeline-wide";
import { useTimelineWindow } from "./use-timeline-window";
import styles from "./timeline.module.css";

import type { CSSProperties, RefObject } from "react";
import type { TimelineEntry } from "@moya/contracts";
import type { AuthorDialogNavigationHandle } from "../../authors/author-dialog";
import type { PresentationPlatform } from "../../shell/device-platform";
import type { HomeFeedState } from "../home-feed";
import type { TimelineDeckActions } from "./timeline-card-deck";
import type {
  TimelineEra,
  TimelineGroupRow,
  TimelineRow,
  TimelineRowLayout,
  TimelineStart,
  TimelineTextMeasure,
} from "./timeline-model";
import type { TimelineEntryPostsActions } from "./timeline-entry-posts";
import type { TimelineRailDragHandlers } from "./timeline-rail";
import type { TimelineRowActions } from "./timeline-rows";

const MEDIA_RESUME_MS = 120;
const POSITION_BAR_HEIGHT = 36;
const TABLET_COLUMN_HEADS_HEIGHT = 28;
const RAIL_TOP = { phone: 15, tablet: 13 } as const;
const RAIL_CELL_MAX = { phone: 32, tablet: 40 } as const;
/** Room the fixed bottom navigation takes from the rail's or ruler's column. */
const DOCK_CLEARANCE = 76;
/** Frame P1 leaves this much under the 时代尺 where no dock stands there. */
const RULER_CLEARANCE = 24;
/** Twenty-two glyphs still end above the dock on a 320 by 480 page. */
const RAIL_CELL_MIN = 14;
const EMPTY_ENTRIES: readonly TimelineEntry[] = [];
const EMPTY_ROWS: readonly TimelineRow[] = [];
const NO_POST_COUNTS: ReadonlyMap<string, number> = new Map();

/** The year the address asks for, null for none or one the feed never writes. */
const readAddressYear = () =>
  parseYearParam(new URL(window.location.href).searchParams.get("year"));

/**
 * The entry a row should show as opening: its own, or one of an opened
 * group's members; null for every other row, so only they redraw.
 */
const rowOpening = (row: TimelineRow, openingId: string | null) =>
  openingId === null
    ? null
    : row.kind === "entry"
      ? row.entry.id === openingId
        ? openingId
        : null
      : row.kind === "group" &&
          row.expanded &&
          row.entries.some((entry) => entry.id === openingId)
        ? openingId
        : null;

/** PC, and a tablet that crossed the shell's wide width, use the wide layout. */
export const resolveTimelineLayout = (
  platform: PresentationPlatform,
  viewportWidth: number,
): TimelineRowLayout => {
  if (isWideLayout(platform, viewportWidth)) return "wide";
  return platform === "phone" ? "phone" : "tablet";
};

/**
 * Canvas width when it is available; the character estimate otherwise. A canvas
 * is slow on a phone, and every row is measured before the first paint, so it
 * is asked for the few widths the texts are made of (measureByRuns).
 */
export const createTextMeasure = (): TimelineTextMeasure => {
  if (typeof OffscreenCanvas === "undefined" || typeof document === "undefined")
    return estimateTextWidth;
  const context = new OffscreenCanvas(1, 1).getContext("2d");
  const tokens = getComputedStyle(document.documentElement);
  const editorial = tokens.getPropertyValue("--yoyi-font-editorial").trim();
  const face = tokens.getPropertyValue("--yoyi-font-interface").trim();
  if (context === null || editorial === "" || face === "")
    return estimateTextWidth;
  // The list title and metadata tokens grow on the wide layout.
  const size = (token: string, fallback: number) =>
    Number.parseFloat(tokens.getPropertyValue(token)) || fallback;
  const titleSize = size(
    "--yoyi-type-list-title-size",
    TIMELINE_TEXT_SIZES.title,
  );
  const metaSize = size("--yoyi-type-metadata-size", TIMELINE_TEXT_SIZES.meta);
  const fonts = {
    title: `500 ${titleSize}px ${editorial}`,
    groupTitle: `500 ${TIMELINE_TEXT_SIZES.groupTitle}px ${editorial}`,
    meta: `400 ${metaSize}px ${face}`,
    column: `400 ${TIMELINE_TEXT_SIZES.column}px ${face}`,
  } as const;
  return measureByRuns((text, style) => {
    context.font = fonts[style];
    return context.measureText(text).width;
  });
};

type TimelineSheetState =
  | { readonly kind: "era"; readonly opener: HTMLElement }
  | { readonly kind: "legend"; readonly opener: HTMLElement }
  | {
      readonly kind: "card" | "deck";
      readonly entry: TimelineEntry;
      readonly opener: HTMLElement;
    };

const CardSheet = ({
  actions,
  browseOnly,
  closeRequested,
  entry,
  onClose,
}: {
  readonly actions: TimelineEntryPostsActions;
  readonly browseOnly: boolean;
  readonly closeRequested: boolean;
  readonly entry: TimelineEntry;
  readonly onClose: () => void;
}) => {
  const navigationRef = useRef<AuthorDialogNavigationHandle>(null);
  return (
    <TimelineSheet
      closeRequested={closeRequested}
      navigationRef={navigationRef}
      onClose={onClose}
      title={entry.fullTitle}
    >
      <TimelineEntryCard
        actions={actions}
        browseOnly={browseOnly}
        entry={entry}
      />
    </TimelineSheet>
  );
};

export const TimelineFeed = ({
  active,
  beginning,
  feedRef,
  onMediaFailed,
  onPostsChanged,
  postCounts = NO_POST_COUNTS,
  postCountsLoaded = false,
  state,
}: {
  readonly active: boolean;
  /**
   * timeline-fast-load-v1: the list's first headings, which came with the
   * page. They stand here until `state` holds the whole list, which then
   * takes their place in one step, row for row.
   */
  readonly beginning?: TimelineStart | undefined;
  /** The feed's element, for a caller that has to see what covers it. */
  readonly feedRef?: RefObject<HTMLDivElement | null> | undefined;
  /** A row's image failed; its URL may have expired. */
  readonly onMediaFailed?: (() => void) | undefined;
  /**
   * timeline-posts-v1: an attachment from the card deck or a 词条卡 changed
   * an entry's posts.
   */
  readonly onPostsChanged?: (() => void) | undefined;
  /**
   * timeline-posts-v1: the viewer's post count per entry id, read after the
   * list. Only rows with posts are listed.
   */
  readonly postCounts?: ReadonlyMap<string, number>;
  /**
   * Issue #422: the counts were read for this account since the last change
   * of posts, so a row missing from them has none.
   */
  readonly postCountsLoaded?: boolean;
  readonly state: HomeFeedState<TimelineEntry>;
}) => {
  const {
    browseOnly,
    openContent,
    openProfile,
    platform,
    readActiveScrollTop,
    restoreActiveScrollTop,
  } = useProductShell();
  const openPostEditor = useOpenPostEditor();
  const ownRef = useRef<HTMLDivElement>(null);
  const rootRef = feedRef ?? ownRef;
  const listRef = useRef<HTMLDivElement>(null);

  // All panels mount and server-render: nothing is built until the feed has
  // been the active one, and the root stays one element across every state
  // because the pager observes `panel.firstElementChild` only once.
  const [activated, setActivated] = useState(false);
  // `?year=` and the era beside it are read once, when the rows first exist. An
  // address that still asks for a year goes there with the whole list, and the
  // beginning is not shown before it.
  const readUrlYear = useRef(false);
  const [yearAsked, setYearAsked] = useState(false);
  useEffect(() => {
    if (!active) return;
    setActivated(true);
    setYearAsked(!readUrlYear.current && readAddressYear() !== null);
  }, [active]);

  const whole = state.state === "populated";
  const start =
    whole || yearAsked || beginning?.entries.length === 0
      ? undefined
      : beginning;
  const entries = whole ? state.items : (start?.entries ?? EMPTY_ENTRIES);
  const ready = activated && entries.length > 0;
  const failed =
    state.state === "unavailable" ||
    state.state === "unexpected-error" ||
    state.state === "empty" ||
    (state.state === "populated" && entries.length === 0);

  /** Set while only the beginning is here: the headings it holds whole. */
  const closed = useMemo(
    () =>
      start === undefined ? undefined : closedTimelineEras(start.manifest),
    [start],
  );
  const index = useMemo(() => buildTimelineIndex(entries), [entries]);
  const [expanded, setExpanded] = useState<ReadonlySet<string>>(new Set());
  const rows = useMemo(
    () => (ready ? buildTimelineRows(index, expanded, closed) : EMPTY_ROWS),
    [closed, expanded, index, ready],
  );
  const cells = useMemo(
    () => buildRailCells(index, rows, closed),
    [closed, index, rows],
  );

  // A tablet keeps its platform across the wide width, so that width decides.
  // It is the viewport's: the wide list is narrower than the width it needs.
  const [viewportWidth, setViewportWidth] = useState(0);
  useLayoutEffect(() => {
    if (platform !== "tablet") return undefined;
    const read = () => setViewportWidth(window.innerWidth);
    read();
    window.addEventListener("resize", read);
    return () => window.removeEventListener("resize", read);
  }, [platform]);
  const layout = resolveTimelineLayout(platform, viewportWidth);
  const wide = layout === "wide";
  // Only the document scroller needs the portal; a wide tablet's panel sticks.
  const portaled = wide && platform === "pc";
  const frame = useTimelineWideFrame(rootRef, portaled);
  const fixedFrame = portaled && frame.surface !== null ? frame : null;
  const stickyTop = wide
    ? (fixedFrame?.top ?? 0) + WIDE_CHROME_HEIGHT
    : layout === "phone"
      ? POSITION_BAR_HEIGHT
      : POSITION_BAR_HEIGHT + TABLET_COLUMN_HEADS_HEIGHT;

  const measure = useMemo(createTextMeasure, [layout]);
  // Counts arrive after the rows; the window holds the reader's row while
  // the new estimates settle.
  const estimate = useCallback(
    (row: TimelineRow, listWidth: number) =>
      estimateRowHeight(row, { layout, listWidth, measure, postCounts }),
    [layout, measure, postCounts],
  );

  const latest = useRef({
    active,
    cells,
    index,
    position: null as ReturnType<typeof timelinePositionAt>,
    rows,
    whole,
  });
  const writeYearToUrl = useCallback(() => {
    const { active: isActive, position, rows: current } = latest.current;
    if (!isActive || position === null || position.year === null) return;
    // An inert root means Detail or another overlay owns the current entry; a
    // marked history state means one of the sheets does.
    if (rootRef.current?.closest("[inert]")) return;
    if (window.history.state?.phase4Dialog) return;
    const url = new URL(window.location.href);
    url.searchParams.set("feed", "timeline");
    url.searchParams.set("year", String(position.year));
    // Eras overlap (辽, 宋 and 金), so the era is named where the year alone
    // would open another one.
    if (current[rowIndexForYear(current, position.year)]?.era === position.era)
      url.searchParams.delete("era");
    else url.searchParams.set("era", position.era);
    window.history.replaceState(window.history.state, "", url);
  }, []);

  const view = useTimelineWindow({
    // Panels scroll alone, but the document's scroll belongs to the active feed.
    active,
    enabled: ready && (active || platform !== "pc"),
    estimate,
    listRef,
    onScrollSettled: writeYearToUrl,
    resetKey: `${platform}:${layout}`,
    rows,
    scrollTo: restoreActiveScrollTop,
    stickyTop,
  });
  const { scrollToIndex, scrollToIndexDuringDrag, scrollTopForIndex } = view;

  const position = useMemo(
    () => timelinePositionAt(rows, view.topIndex),
    [rows, view.topIndex],
  );
  latest.current = { active, cells, index, position, rows, whole };

  /** The reader has moved on: the feed has gone, or another layer is open. */
  const movedOn = useCallback(
    () =>
      !latest.current.active ||
      (rootRef.current?.closest("[inert]") ?? null) !== null ||
      document.querySelector("dialog[open]") !== null,
    [],
  );
  /*
   * timeline-fast-load-v1: a jump and the 纪年 sheet need the whole list. While
   * only its beginning is here the last one asked for waits, and is done as
   * soon as the list is whole. Opening an entry or leaving the feed forgets it.
   */
  const waiting = useRef<(() => void) | null>(null);
  const onWholeList = useCallback((act: () => void) => {
    if (latest.current.whole) act();
    else waiting.current = act;
  }, []);
  useEffect(() => {
    if (!whole || !ready) return;
    const act = waiting.current;
    waiting.current = null;
    if (act !== null && !movedOn()) act();
  }, [movedOn, ready, whole]);

  // Past the feed, the URL no longer describes what the reader is looking at.
  const wasActive = useRef(active);
  useEffect(() => {
    if (!active) waiting.current = null;
    if (wasActive.current && !active) {
      const url = new URL(window.location.href);
      const feed = url.searchParams.get("feed");
      const named = feed === "timeline" || feed === "nearby";
      if (named || url.searchParams.has("year")) {
        if (named) url.searchParams.delete("feed");
        url.searchParams.delete("year");
        url.searchParams.delete("era");
        window.history.replaceState(window.history.state, "", url);
      }
    }
    wasActive.current = active;
  }, [active]);

  useEffect(() => {
    if (!ready || !active || readUrlYear.current) return;
    readUrlYear.current = true;
    const year = readAddressYear();
    if (year === null) return;
    const named = new URL(window.location.href).searchParams.get("era");
    const era = [...index.counts.keys()].find((held) => held === named);
    scrollToIndex(
      era === undefined
        ? rowIndexForYear(rows, year)
        : rowIndexInEra(rows, era, year),
    );
  }, [active, index, ready, rows, scrollToIndex]);

  // Closing a group the reader scrolled deep into returns to its fold row.
  const collapseAnchor = useRef<string | null>(null);
  useLayoutEffect(() => {
    const key = collapseAnchor.current;
    if (key === null) return;
    collapseAnchor.current = null;
    const at = rows.findIndex((row) => row.key === key);
    if (at >= 0 && readActiveScrollTop() > scrollTopForIndex(at))
      scrollToIndex(at);
  }, [readActiveScrollTop, rows, scrollToIndex, scrollTopForIndex]);

  const [sheet, setSheet] = useState<TimelineSheetState | null>(null);
  const [sheetClosing, setSheetClosing] = useState(false);
  const afterClose = useRef<(() => void) | null>(null);
  const openSheet = useCallback((next: TimelineSheetState) => {
    waiting.current = null;
    afterClose.current = null;
    setSheetClosing(false);
    setSheet(next);
  }, []);
  const closeSheetThen = useCallback((action: () => void) => {
    afterClose.current = action;
    setSheetClosing(true);
  }, []);
  const handleSheetClosed = () => {
    const opener = sheet?.opener;
    const action = afterClose.current;
    afterClose.current = null;
    setSheet(null);
    setSheetClosing(false);
    action?.();
    // The native dialog returns focus when it can; a jump may have moved on.
    window.requestAnimationFrame(() => {
      if (opener?.isConnected && document.activeElement === document.body)
        opener.focus({ preventScroll: true });
    });
  };

  /*
   * timeline-posts-v1: a 词条卡's and a deck's actions close their sheet
   * first and act from the row that opened it, because the sheet's controls
   * leave with it. A card the deck opens takes the deck's upload button away.
   */
  const cardActions = useCallback(
    (entry: TimelineEntry, opener: HTMLElement): TimelineDeckActions => ({
      upload: () => closeSheetThen(() => openPostEditor(entry.id, opener)),
      openWork: (workId) =>
        closeSheetThen(() => openContent({ type: "work", id: workId }, opener)),
      openCatalog: (catalogId) =>
        closeSheetThen(() =>
          openContent({ type: "catalog", id: catalogId }, opener),
        ),
      signIn: () => closeSheetThen(() => openProfile(null, opener)),
      postsChanged: () => onPostsChanged?.(),
    }),
    [closeSheetThen, onPostsChanged, openContent, openPostEditor, openProfile],
  );

  // Read at the tap, so the counts' arrival does not redraw every row.
  const countsRef = useRef({ counts: postCounts, loaded: postCountsLoaded });
  countsRef.current = { counts: postCounts, loaded: postCountsLoaded };
  /*
   * Issue #422: a Catalog page or posts open the deck, else the 词条卡. The
   * counts list only rows with posts: once they are loaded, a row missing
   * from them has none and its 词条卡 opens at once. Only while they are
   * pending, failed or stale does a row without a Catalog page and without
   * a count read its own total first (one post's page); a failed read opens
   * the 词条卡. Meanwhile the row says it is busy, a second tap on it does
   * nothing, a tap on another row takes over, and an answer that comes after
   * the feed has gone, or after another layer has opened, opens nothing.
   */
  const pendingOpen = useRef<{
    readonly entryId: string;
    readonly controller: AbortController;
  } | null>(null);
  const [openingId, setOpeningId] = useState<string | null>(null);
  useEffect(
    () => () => {
      pendingOpen.current?.controller.abort();
      pendingOpen.current = null;
    },
    [],
  );
  const openEntry = useCallback(
    (entry: TimelineEntry, opener: HTMLElement) => {
      waiting.current = null;
      const { counts, loaded } = countsRef.current;
      const known = counts.get(entry.id);
      if (entry.catalogId !== null || known !== undefined || loaded) {
        pendingOpen.current?.controller.abort();
        pendingOpen.current = null;
        setOpeningId(null);
        openSheet({
          kind: timelineDeckOpens(entry, known ?? 0) ? "deck" : "card",
          entry,
          opener,
        });
        return;
      }
      if (pendingOpen.current?.entryId === entry.id) return;
      pendingOpen.current?.controller.abort();
      const controller = new AbortController();
      pendingOpen.current = { entryId: entry.id, controller };
      setOpeningId(entry.id);
      readTimelinePosts(
        entry.id,
        1,
        TIMELINE_POSTS_COUNT_PAGE,
        controller.signal,
      )
        .then(
          (page) => page.total,
          () => 0,
        )
        .then((total) => {
          if (controller.signal.aborted) return;
          pendingOpen.current = null;
          setOpeningId(null);
          if (movedOn() || !opener.isConnected) return;
          openSheet({
            kind: timelineDeckOpens(entry, total) ? "deck" : "card",
            entry,
            opener,
          });
        });
    },
    [movedOn, openSheet],
  );
  const actions = useMemo<TimelineRowActions>(
    () => ({
      mediaFailed: () => onMediaFailed?.(),
      openEntry,
      toggleGroup: (row: TimelineGroupRow) => {
        if (row.expanded) collapseAnchor.current = row.key;
        setExpanded((current) => {
          const next = new Set(current);
          if (!next.delete(row.groupKey)) next.add(row.groupKey);
          return next;
        });
      },
    }),
    [onMediaFailed, openEntry],
  );

  const [drag, setDrag] = useState<{
    readonly cellIndex: number;
    readonly rowIndex: number;
  } | null>(null);
  const [mediaHeld, setMediaHeld] = useState(false);
  const mediaTimer = useRef<number | null>(null);
  useEffect(
    () => () => {
      if (mediaTimer.current !== null) window.clearTimeout(mediaTimer.current);
    },
    [],
  );
  const selectEra = useCallback(
    (era: TimelineEra) =>
      onWholeList(() => {
        const { index: held, rows: current } = latest.current;
        // A heading that waited can turn out to have no rows.
        if (held.counts.has(era)) scrollToIndex(rowIndexForEra(current, era));
      }),
    [onWholeList, scrollToIndex],
  );
  const selectCell = useCallback(
    (cellIndex: number) =>
      onWholeList(() => {
        const { cells: current, index: held } = latest.current;
        const era = current[cellIndex]?.eras.find((candidate) =>
          held.counts.has(candidate),
        );
        if (era !== undefined) selectEra(era);
      }),
    [onWholeList, selectEra],
  );
  const fingerDown = useRef(false);
  const dragHandlers = useMemo<TimelineRailDragHandlers>(
    () => ({
      onDragStart: () => {
        if (mediaTimer.current !== null)
          window.clearTimeout(mediaTimer.current);
        mediaTimer.current = null;
        fingerDown.current = true;
        setMediaHeld(true);
      },
      onDragMove: (cellIndex, fraction) =>
        onWholeList(() => {
          const cell = latest.current.cells[cellIndex];
          if (cell === undefined) return;
          const rowIndex = railRowAt(cell, fraction);
          // A drag that waited may have ended: then only its place is kept.
          if (fingerDown.current)
            setDrag((current) =>
              current?.cellIndex === cellIndex && current.rowIndex === rowIndex
                ? current
                : { cellIndex, rowIndex },
            );
          scrollToIndexDuringDrag(rowIndex);
        }),
      onDragEnd: (tappedCell) => {
        fingerDown.current = false;
        setDrag(null);
        mediaTimer.current = window.setTimeout(() => {
          mediaTimer.current = null;
          setMediaHeld(false);
        }, MEDIA_RESUME_MS);
        if (tappedCell !== null) selectCell(tappedCell);
      },
    }),
    [onWholeList, scrollToIndexDuringDrag, selectCell],
  );
  const dragPosition = useMemo(
    () => (drag === null ? null : timelinePositionAt(rows, drag.rowIndex)),
    [drag, rows],
  );

  // Under a finger the rail marks the era it shows: a glyph without rows
  // passes the finger on to the next one.
  const shown = drag === null ? position : dragPosition;
  const currentCell = shown === null ? null : railCellIndexOfEra(shown.era);
  const railLayout = layout === "phone" ? "phone" : "tablet";
  const cellHeight = Math.max(
    RAIL_CELL_MIN,
    Math.min(
      RAIL_CELL_MAX[railLayout],
      Math.floor(
        (view.viewportHeight -
          stickyTop -
          RAIL_TOP[railLayout] -
          DOCK_CLEARANCE) /
          TIMELINE_RAIL.length,
      ),
    ),
  );

  const currentYear = timelineMarkerYear(rows, view.topIndex, position);
  // A PC's panel cannot keep the opened group's head sticky; the chrome does.
  const topRow = rows[view.topIndex];
  const pinnedGroup =
    portaled && topRow?.kind === "group" && topRow.expanded ? topRow : null;
  // The list is only measured once it holds rows; the heads need no reflow.
  const columns = timelineColumns(
    layout,
    ready ? view.width : Number.POSITIVE_INFINITY,
  );

  const barLabel = ready
    ? (position?.label ?? "")
    : failed
      ? "时间轴"
      : state.state === "loading"
        ? "正在载入"
        : "";
  // When the rest of the list fails to come the beginning keeps its rows, the
  // message stands under them, and the controls are idle as while loading.
  const usable = ready && !failed;
  const unavailable = failed && !ready;
  const openEra = (opener: HTMLElement) =>
    onWholeList(() => openSheet({ kind: "era", opener }));
  const rendered = [];
  for (let at = view.start; at < view.end; at += 1) {
    const row = rows[at]!;
    rendered.push(
      <TimelineRowView
        actions={actions}
        index={at}
        key={row.key}
        layout={layout}
        listWidth={view.width}
        mediaHeld={mediaHeld}
        observeRow={view.observeRow}
        openingId={rowOpening(row, openingId)}
        postCount={
          row.kind === "entry" ? (postCounts.get(row.entry.id) ?? 0) : 0
        }
        row={row}
        // -1 says the size is not known yet.
        rowCount={whole ? rows.length : -1}
        top={view.offsets[at]!}
      />,
    );
  }

  const wideChrome = wide ? (
    <TimelineWideChrome
      actions={actions}
      active={active}
      barLabel={barLabel}
      closed={closed}
      columns={columns}
      currentEra={position?.era ?? null}
      currentYear={currentYear}
      failed={unavailable}
      fixedFrame={fixedFrame}
      index={index}
      onJumpToYear={(year) =>
        onWholeList(() =>
          scrollToIndex(rowIndexForYear(latest.current.rows, year)),
        )
      }
      onOpenEra={openEra}
      onOpenLegend={(opener) => openSheet({ kind: "legend", opener })}
      onSelectEra={selectEra}
      pinnedGroup={pinnedGroup}
      ready={usable}
      rulerBottom={portaled || browseOnly ? RULER_CLEARANCE : DOCK_CLEARANCE}
      viewportHeight={view.viewportHeight}
    />
  ) : null;

  return (
    <div
      className={styles.root}
      data-timeline-counts={postCountsLoaded ? "loaded" : "pending"}
      data-timeline-feed=""
      data-timeline-layout={layout}
      data-timeline-platform={platform}
      data-timeline-state={state.state}
      ref={rootRef}
      style={
        wide
          ? ({
              "--timeline-col-place": `${columns.place}px`,
              "--timeline-col-holder": `${columns.holder}px`,
              ...(fixedFrame === null
                ? {}
                : {
                    "--timeline-panel-top": `${fixedFrame.panelTop}px`,
                    "--timeline-wide-drawer-end": `${fixedFrame.end}px`,
                  }),
            } as CSSProperties)
          : undefined
      }
    >
      {portaled
        ? active && frame.surface !== null
          ? createPortal(wideChrome, frame.surface)
          : null
        : wideChrome}
      {wide ? null : (
        <>
          <button
            aria-haspopup="dialog"
            className={styles.bar}
            data-timeline-position=""
            disabled={!usable}
            onClick={(event) => openEra(event.currentTarget)}
            type="button"
          >
            <span>{barLabel}</span>
            {usable ? (
              <Icon
                aria-hidden="true"
                className={styles.chevronDown}
                name="next"
              />
            ) : null}
          </button>
          {layout === "tablet" ? (
            <div aria-hidden="true" className={styles.columnHeads}>
              <span>年</span>
              <span />
              <span>名称</span>
              <span>地点</span>
              <span>保管</span>
            </div>
          ) : null}
          {unavailable ? null : (
            <div className={styles.railAnchor}>
              <TimelineRail
                bubble={
                  drag === null || dragPosition === null
                    ? null
                    : {
                        cellIndex: drag.cellIndex,
                        name: dragPosition.name,
                        yearText: dragPosition.yearText,
                      }
                }
                cellHeight={cellHeight}
                cells={cells}
                currentCell={ready ? currentCell : null}
                dragging={drag !== null}
                handlers={dragHandlers}
                onSelect={selectCell}
                ready={usable}
              />
            </div>
          )}
        </>
      )}
      <div
        className={styles.list}
        data-timeline-beginning={ready && !whole ? "" : undefined}
        data-timeline-list=""
        ref={listRef}
        role="list"
        style={ready ? { height: view.totalHeight } : undefined}
      >
        {rendered}
      </div>
      {ready && !whole && !failed ? (
        <p className={styles.more} data-timeline-more="" role="status">
          正在载入
        </p>
      ) : null}
      {failed ? (
        <section
          className={styles.failure}
          data-after-rows={ready ? "" : undefined}
          data-home-feed-state={
            state.state === "populated" ? "empty" : state.state
          }
          role="status"
        >
          <span aria-hidden="true" className={styles.failureMark}>
            !
          </span>
          <h2>时间轴暂时不可用</h2>
          <p>请稍后再试。</p>
        </section>
      ) : null}
      {sheet?.kind === "era" ? (
        <TimelineEraSheet
          closeRequested={sheetClosing}
          currentEra={position?.era ?? null}
          currentYear={currentYear}
          index={index}
          onClose={handleSheetClosed}
          onSelectRow={(rowIndex) =>
            closeSheetThen(() => scrollToIndex(rowIndex))
          }
          rows={rows}
        />
      ) : null}
      {sheet?.kind === "legend" ? (
        <TimelineLegendSheet
          closeRequested={sheetClosing}
          onClose={handleSheetClosed}
        />
      ) : null}
      {sheet?.kind === "card" ? (
        <CardSheet
          actions={cardActions(sheet.entry, sheet.opener)}
          browseOnly={browseOnly}
          closeRequested={sheetClosing}
          entry={sheet.entry}
          onClose={handleSheetClosed}
        />
      ) : null}
      {sheet?.kind === "deck" ? (
        <TimelineCardDeck
          actions={cardActions(sheet.entry, sheet.opener)}
          browseOnly={browseOnly}
          closeRequested={sheetClosing}
          entry={sheet.entry}
          layout={layout}
          onClose={handleSheetClosed}
        />
      ) : null}
    </div>
  );
};
