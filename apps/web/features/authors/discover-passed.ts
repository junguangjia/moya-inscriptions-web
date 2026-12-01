import { useEffect } from "react";

/** Visibility is measured immediately, including fast scrolls past a card. */
export function useDiscoverPassed(
  root: React.RefObject<HTMLElement | null>,
  active: boolean,
  content: unknown,
  onPassed: (values: number[]) => void,
) {
  useEffect(() => {
    const feed = root.current;
    if (!active || !feed) return;
    const seen = new Set<number>();
    let frame = 0;
    const measure = () => {
      frame = 0;
      if (
        document.visibilityState === "hidden" ||
        feed.closest('[inert], [hidden], [aria-hidden="true"]')
      )
        return;
      const values: number[] = [];
      for (const wrap of feed.querySelectorAll<HTMLElement>(
        "[data-discover-ordinal]",
      )) {
        const ordinal = Number(wrap.dataset.discoverOrdinal);
        if (seen.has(ordinal)) continue;
        const node = wrap.firstElementChild ?? wrap,
          box = node.getBoundingClientRect();
        if (!box.width || !box.height) continue;
        const visible =
          Math.max(0, Math.min(box.right, innerWidth) - Math.max(box.left, 0)) *
          Math.max(0, Math.min(box.bottom, innerHeight) - Math.max(box.top, 0));
        if (box.bottom <= 0 || visible >= (box.width * box.height) / 2) {
          seen.add(ordinal);
          values.push(ordinal);
        }
      }
      if (values.length) onPassed(values);
    };
    const schedule = () => {
      if (!frame) frame = requestAnimationFrame(measure);
    };
    measure();
    window.addEventListener("scroll", schedule, true);
    window.addEventListener("resize", schedule);
    document.addEventListener("visibilitychange", schedule);
    const observer =
      typeof ResizeObserver === "undefined"
        ? undefined
        : new ResizeObserver(schedule);
    observer?.observe(feed);
    return () => {
      if (frame) cancelAnimationFrame(frame);
      window.removeEventListener("scroll", schedule, true);
      window.removeEventListener("resize", schedule);
      document.removeEventListener("visibilitychange", schedule);
      observer?.disconnect();
    };
  }, [root, active, content, onPassed]);
}
