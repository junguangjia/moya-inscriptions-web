// @vitest-environment jsdom
import { act, useCallback, useRef } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { useTimelineWindow } from "./use-timeline-window";

import type { Root } from "react-dom/client";
import type { TimelineWindow } from "./use-timeline-window";

(
  globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean }
).IS_REACT_ACT_ENVIRONMENT = true;

const ROW_HEIGHT = 100;
const allRows = Array.from({ length: 100 }, (_, at) => ({ key: `row-${at}` }));

let observed: { callback: ResizeObserverCallback; elements: Set<Element> }[];
let container: HTMLDivElement;
let root: Root;
let listTop: number;
let listWidth: number;
let scrollerHeight: number;
let current: TimelineWindow;
const scrollTo = vi.fn();
const settled = vi.fn();

interface HarnessProps {
  readonly active?: boolean;
  readonly enabled?: boolean;
  readonly resetKey?: string;
  /** A layout's row height, which rebuilds the offsets with the layout. */
  readonly rowHeight?: number;
  /** A PC: no scroll surface around the list, so the document scrolls. */
  readonly documentScroller?: boolean;
  readonly rows?: readonly { readonly key: string }[];
}

const Harness = ({
  active = true,
  documentScroller = false,
  enabled = true,
  resetKey = "phone",
  rowHeight = ROW_HEIGHT,
  rows = allRows,
}: HarnessProps) => {
  const listRef = useRef<HTMLDivElement>(null);
  const estimateRow = useCallback(() => rowHeight, [rowHeight]);
  const view = useTimelineWindow({
    active,
    enabled,
    estimate: estimateRow,
    listRef,
    onScrollSettled: settled,
    resetKey,
    rows,
    scrollTo,
    stickyTop: 36,
  });
  current = view;
  const rendered = [];
  for (let at = view.start; at < view.end; at += 1)
    rendered.push(
      <div
        data-timeline-row-size={rows[at]!.key}
        key={rows[at]!.key}
        ref={view.observeRow}
      />,
    );
  return (
    <div {...(documentScroller ? {} : { "data-home-feed-scroll-surface": "" })}>
      <div data-list="" ref={listRef}>
        {rendered}
      </div>
    </div>
  );
};

const render = (props: HarnessProps = {}) => {
  act(() => {
    root.render(<Harness {...props} />);
  });
};

const scroller = () =>
  container.querySelector<HTMLElement>("[data-home-feed-scroll-surface]")!;

const fireScroll = () => {
  act(() => {
    scroller().dispatchEvent(new Event("scroll"));
  });
};

const rowElement = (key: string) =>
  container.querySelector<HTMLElement>(`[data-timeline-row-size='${key}']`)!;

const report = (key: string, height: number) => {
  const element = rowElement(key);
  Object.defineProperty(element, "offsetHeight", {
    configurable: true,
    value: height,
  });
  const owner = observed.find(({ elements }) => elements.has(element));
  act(() => {
    owner?.callback(
      [{ target: element } as unknown as ResizeObserverEntry],
      {} as ResizeObserver,
    );
  });
};

beforeEach(() => {
  observed = [];
  listTop = 53;
  listWidth = 390;
  scrollerHeight = 800;
  scrollTo.mockClear();
  settled.mockClear();
  vi.stubGlobal(
    "ResizeObserver",
    class {
      private readonly record;
      constructor(callback: ResizeObserverCallback) {
        this.record = { callback, elements: new Set<Element>() };
        observed.push(this.record);
      }
      observe(element: Element) {
        this.record.elements.add(element);
      }
      unobserve(element: Element) {
        this.record.elements.delete(element);
      }
      disconnect() {
        this.record.elements.clear();
      }
    },
  );
  const original = HTMLElement.prototype.getBoundingClientRect;
  vi.spyOn(HTMLElement.prototype, "getBoundingClientRect").mockImplementation(
    function mock(this: HTMLElement) {
      if (this.hasAttribute("data-list"))
        return { top: listTop, width: listWidth } as DOMRect;
      if (this.hasAttribute("data-home-feed-scroll-surface"))
        return { top: 53, width: listWidth } as DOMRect;
      return original.call(this);
    },
  );
  vi.spyOn(HTMLElement.prototype, "clientHeight", "get").mockImplementation(
    function mock(this: HTMLElement) {
      return this.hasAttribute("data-home-feed-scroll-surface")
        ? scrollerHeight
        : 0;
    },
  );
  container = document.createElement("div");
  document.body.append(container);
  root = createRoot(container);
});

afterEach(() => {
  act(() => root.unmount());
  container.remove();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe("useTimelineWindow", () => {
  it("renders the viewport plus an overscan of about 600 px", () => {
    render();
    expect(current.start).toBe(0);
    expect(current.end).toBe(15);
    expect(current.totalHeight).toBe(10_000);
    expect(current.offsets[50]).toBe(5_000);
  });

  it("moves the window as the list scrolls and reports the row under the bar", () => {
    render();
    listTop = 53 - 3_000;
    fireScroll();
    expect(current.start).toBeLessThanOrEqual(24);
    expect(current.start).toBeGreaterThanOrEqual(23);
    expect(current.end).toBeGreaterThanOrEqual(44);
    expect(current.topIndex).toBe(30);
  });

  it("names the row a jump put under the bar, though it stands a fraction lower", () => {
    render();
    // Row 30 begins at 3,000 px, under a bar of 36.
    listTop = 53 - (3_000 - 36) + 0.1;
    fireScroll();
    expect(current.topIndex).toBe(30);
    listTop += 1;
    fireScroll();
    expect(current.topIndex).toBe(29);
  });

  it("keeps the window while the scroll stays well inside it", () => {
    render();
    listTop = 53 - 3_000;
    fireScroll();
    const start = current.start;
    listTop = 53 - 3_100;
    fireScroll();
    expect(current.start).toBe(start);
    expect(current.topIndex).toBe(31);
  });

  it("ignores zero sizes while hidden", () => {
    render();
    listTop = 53 - 2_000;
    fireScroll();
    const { start, topIndex, width } = current;
    listWidth = 0;
    listTop = 53;
    fireScroll();
    expect(current.start).toBe(start);
    expect(current.topIndex).toBe(topIndex);
    expect(current.width).toBe(width);
    listWidth = 390;
    scrollerHeight = 0;
    fireScroll();
    expect(current.start).toBe(start);
  });

  it("does not subscribe until enabled", () => {
    render({ enabled: false });
    listTop = 53 - 3_000;
    fireScroll();
    expect(current.topIndex).toBe(0);
    render();
    expect(current.topIndex).toBe(30);
  });

  it("corrects a rendered row's height and the offsets after it", () => {
    render();
    report("row-5", 150);
    expect(current.offsets[5]).toBe(500);
    expect(current.offsets[6]).toBe(650);
    expect(current.totalHeight).toBe(10_050);
    report("row-5", 150);
    expect(current.totalHeight).toBe(10_050);
    // A hidden or unmeasured row reports 0, and its estimate stands.
    report("row-6", 0);
    expect(current.offsets[7]).toBe(750);
  });

  it("holds the reader's place when a row above the viewport changes", () => {
    render();
    listTop = 53 - 2_000;
    fireScroll();
    scroller().scrollTop = 2_000;
    const row = `row-${current.start}`;
    report(row, 130);
    expect(scroller().scrollTop).toBe(2_030);
  });

  it("holds it for the row right above, though the reader's stands a fraction lower", () => {
    render();
    listTop = 53 - (2_000 - 36) + 0.1;
    fireScroll();
    expect(current.topIndex).toBe(20);
    scroller().scrollTop = 1_963.9;
    report("row-19", 130);
    expect(scroller().scrollTop).toBeCloseTo(1_993.9);
  });

  it("does not move the reader for a row at or below the line", () => {
    render();
    listTop = 53 - 2_000;
    fireScroll();
    scroller().scrollTop = 2_000;
    report("row-25", 130);
    expect(scroller().scrollTop).toBe(2_000);
  });

  it("jumps through the shell under the sticky chrome", () => {
    render();
    listTop = 89;
    current.scrollToIndex(20);
    expect(scrollTo).toHaveBeenCalledWith(2_000);
    expect(current.scrollTopForIndex(0)).toBe(0);
  });

  it("rate-limits drag jumps and always lands the last target", () => {
    vi.useFakeTimers();
    render();
    listTop = 89;
    current.scrollToIndexDuringDrag(10);
    current.scrollToIndexDuringDrag(11);
    current.scrollToIndexDuringDrag(12);
    expect(scrollTo).toHaveBeenCalledTimes(1);
    expect(scrollTo).toHaveBeenLastCalledWith(1_000);
    vi.advanceTimersByTime(64);
    expect(scrollTo).toHaveBeenCalledTimes(2);
    expect(scrollTo).toHaveBeenLastCalledWith(1_200);
    vi.advanceTimersByTime(64);
    expect(scrollTo).toHaveBeenCalledTimes(2);
    current.scrollToIndexDuringDrag(13);
    expect(scrollTo).toHaveBeenCalledTimes(3);
  });

  it("reports a settled scroll after 300 ms of quiet", () => {
    vi.useFakeTimers();
    render();
    fireScroll();
    act(() => {
      vi.advanceTimersByTime(299);
    });
    fireScroll();
    act(() => {
      vi.advanceTimersByTime(299);
    });
    expect(settled).not.toHaveBeenCalled();
    act(() => {
      vi.advanceTimersByTime(1);
    });
    expect(settled).toHaveBeenCalledTimes(1);
  });

  describe("with the document as the scroller", () => {
    const fireWindowScroll = () => {
      act(() => {
        window.dispatchEvent(new Event("scroll"));
      });
    };

    it("reads the window's scroll relative to the list's top", () => {
      vi.stubGlobal("innerHeight", 900);
      render({ documentScroller: true });
      expect(current.viewportHeight).toBe(900);
      listTop = 164 - 5_000;
      fireWindowScroll();
      expect(current.start).toBeGreaterThan(40);
      // The line is the sticky 36 under the viewport's top.
      expect(current.topIndex).toBe(Math.floor((5_000 - 164 + 36) / 100));
    });

    it("jumps in document coordinates under the sticky chrome", () => {
      vi.stubGlobal("scrollY", 5_000);
      render({ documentScroller: true });
      listTop = 164 - 5_000;
      current.scrollToIndex(20);
      expect(scrollTo).toHaveBeenCalledWith(164 + 2_000 - 36);
    });

    it("holds the reader's place through the window", () => {
      const scrollBy = vi.fn();
      vi.stubGlobal("scrollBy", scrollBy);
      render({ documentScroller: true });
      listTop = 164 - 2_000;
      fireWindowScroll();
      report(`row-${current.start}`, 130);
      expect(scrollBy).toHaveBeenCalledWith(0, 30);
    });

    it("leaves the document alone once disabled", () => {
      const scrollBy = vi.fn();
      vi.stubGlobal("scrollBy", scrollBy);
      render({ documentScroller: true });
      listTop = 164 - 2_000;
      fireWindowScroll();
      const { start } = current;
      render({ documentScroller: true, enabled: false });
      listTop = 164 - 9_000;
      fireWindowScroll();
      expect(current.start).toBe(start);
      report(`row-${start}`, 130);
      expect(current.totalHeight).toBe(10_030);
      expect(scrollBy).not.toHaveBeenCalled();
    });
  });

  it("holds the row under the chrome when the visible feed changes width", () => {
    render();
    listTop = -983;
    fireScroll();
    scrollTo.mockClear();
    listWidth = 430;
    act(() => {
      window.dispatchEvent(new Event("resize"));
    });
    expect(scrollTo).toHaveBeenCalled();
  });

  it("never scrolls for a width change while another feed is on screen", () => {
    render({ active: false });
    listTop = -983;
    fireScroll();
    scrollTo.mockClear();
    listWidth = 430;
    act(() => {
      window.dispatchEvent(new Event("resize"));
    });
    expect(current.width).toBe(430);
    expect(scrollTo).not.toHaveBeenCalled();
  });

  it("does not hold a row on the first read after being re-enabled", () => {
    render();
    listTop = -983;
    fireScroll();
    render({ enabled: false });
    scrollTo.mockClear();
    listWidth = 430;
    render({ enabled: true });
    expect(current.width).toBe(430);
    expect(scrollTo).not.toHaveBeenCalled();
  });

  it("holds the reader's row when a width change also changes the layout", () => {
    render({ resetKey: "tablet:tablet" });
    listTop = -983;
    fireScroll();
    const reading = current.topIndex;
    expect(reading).toBeGreaterThan(0);
    scrollTo.mockClear();
    listWidth = 1100;
    render({ resetKey: "tablet:wide" });
    expect(scrollTo).toHaveBeenCalled();
    expect(scrollTo.mock.calls.at(-1)?.[0]).toBe(
      current.scrollTopForIndex(reading),
    );
  });

  it("holds the reader's row when the new layout's rows have another height", () => {
    render({ resetKey: "phone:phone", rowHeight: 100 });
    listTop = -983;
    fireScroll();
    const reading = current.topIndex;
    expect(reading).toBeGreaterThan(0);
    const before = current.scrollTopForIndex(reading);
    scrollTo.mockClear();
    // The shell commits the layout before this hook's own resize listener runs.
    listWidth = 744;
    render({ resetKey: "tablet:tablet", rowHeight: 200 });
    expect(scrollTo.mock.calls.at(-1)?.[0]).toBe(
      current.scrollTopForIndex(reading),
    );
    expect(current.scrollTopForIndex(reading)).toBeGreaterThan(before);
  });

  it("does not hold a row for a layout change while another feed is on screen", () => {
    render({ active: false, resetKey: "tablet:tablet" });
    listTop = -983;
    fireScroll();
    scrollTo.mockClear();
    listWidth = 1100;
    render({ active: false, resetKey: "tablet:wide" });
    expect(scrollTo).not.toHaveBeenCalled();
  });

  it("drops measured heights when the width changes", () => {
    render();
    report("row-5", 150);
    expect(current.totalHeight).toBe(10_050);
    listWidth = 430;
    fireScroll();
    expect(current.totalHeight).toBe(10_000);
    expect(current.width).toBe(430);
  });

  it("holds the reader's row when new estimates arrive (post counts)", () => {
    render({ rowHeight: 100 });
    listTop = -983;
    fireScroll();
    // The chrome ends inside row 10.
    expect(current.topIndex).toBe(10);
    scroller().scrollTop = 1_036;
    scrollTo.mockClear();
    // Same layout and width: only the estimate changed.
    render({ rowHeight: 120 });
    expect(current.offsets[10]).toBe(1_200);
    // The row stays exactly where the reader has it.
    expect(scroller().scrollTop).toBe(1_236);
    expect(scrollTo).not.toHaveBeenCalled();
  });

  it("does not hold a row for new estimates at the top or off screen", () => {
    render({ rowHeight: 100 });
    scrollTo.mockClear();
    render({ rowHeight: 120 });
    expect(scroller().scrollTop).toBe(0);
    render({ active: false, rowHeight: 120 });
    listTop = -983;
    fireScroll();
    scroller().scrollTop = 1_036;
    render({ active: false, rowHeight: 140 });
    expect(scroller().scrollTop).toBe(1_036);
    expect(scrollTo).not.toHaveBeenCalled();
  });

  describe("when the list is replaced (timeline-fast-load-v1)", () => {
    const added = (count: number) =>
      Array.from({ length: count }, (_, at) => ({ key: `new-${at}` }));
    /** The reader is at row 20: the line is the sticky 36 under the top. */
    const readRow20 = (props: HarnessProps = {}) => {
      render(props);
      listTop = 53 - 2_000;
      fireScroll();
      scroller().scrollTop = 2_000;
      expect(current.topIndex).toBe(20);
      scrollTo.mockClear();
    };

    it.each([
      ["came", [...added(3), ...allRows], 2_300],
      ["went", allRows.slice(4), 1_600],
    ])(
      "keeps the reader's row where it is when rows above it %s",
      (_, rows, scrollTop) => {
        readRow20();
        render({ rows });
        expect(scroller().scrollTop).toBe(scrollTop);
        expect(scrollTo).not.toHaveBeenCalled();
      },
    );

    it("moves nothing for rows below the reader, or for the same rows again", () => {
      readRow20();
      render({ rows: [...allRows.slice(0, 30), ...added(5)] });
      render({ rows: [...allRows] });
      expect(scroller().scrollTop).toBe(2_000);
      expect(current.totalHeight).toBe(10_000);
    });

    it("holds the next row when the reader's own has left the list", () => {
      readRow20();
      // Row 21 now stands two rows higher, and stays where it was on screen.
      render({
        rows: allRows.filter((_, at) => at !== 3 && at !== 20),
      });
      expect(scroller().scrollTop).toBe(1_800);
    });

    it("lands a jump on the row it was made for", () => {
      render();
      listTop = 89;
      current.scrollToIndex(40);
      expect(scrollTo).toHaveBeenLastCalledWith(4_000);
      render({ rows: [...added(2), ...allRows] });
      expect(scrollTo).toHaveBeenLastCalledWith(4_200);
    });

    it("leaves the scroll alone at the top, and while another feed is shown", () => {
      render();
      render({ rows: [...added(3), ...allRows] });
      expect(scroller().scrollTop).toBe(0);
      render();
      readRow20({ active: false });
      render({ active: false, rows: [...added(3), ...allRows] });
      expect(scroller().scrollTop).toBe(2_000);
    });

    it.each([
      ["on a PC", 9_000, []],
      // The pager sets the page's height, and does so some frames later.
      ["on a PC whose page is as short as the old list yet", 2_100, [[2_300]]],
    ])("holds the row through the window %s", (_, end, landed) => {
      vi.stubGlobal("scrollY", 2_000);
      const scrollBy = vi.fn((_left: number, by: number) => {
        vi.stubGlobal("scrollY", Math.min(end, window.scrollY + by));
      });
      vi.stubGlobal("scrollBy", scrollBy);
      render({ documentScroller: true });
      listTop = 164 - 2_000;
      act(() => {
        window.dispatchEvent(new Event("scroll"));
      });
      render({ documentScroller: true, rows: [...added(3), ...allRows] });
      expect(scrollBy.mock.calls).toEqual([[0, 300]]);
      // The shell goes the rest of the way as soon as there is room.
      expect(scrollTo.mock.calls).toEqual(landed);
    });
  });
});
