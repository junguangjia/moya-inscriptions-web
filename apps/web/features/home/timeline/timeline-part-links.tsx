import type { TimelineStart } from "./timeline-model";

/**
 * timeline-fast-load-v1: a page that opens on the timeline, as a reload of it
 * does, needs every part. The browser asks for them as soon as it reads these,
 * not once the page's scripts have run, and keeps them in its own cache, where
 * the feed finds them. The scripts go first.
 */
export const TimelinePartLinks = ({
  start,
}: {
  readonly start: TimelineStart | undefined;
}) =>
  start?.manifest.parts.map(({ id }) => (
    <link
      as="fetch"
      crossOrigin="anonymous"
      fetchPriority="low"
      href={`/api/community/timeline/parts/${id}`}
      key={id}
      rel="preload"
    />
  ));
