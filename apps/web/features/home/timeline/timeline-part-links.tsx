import type { TimelineStart } from "./timeline-model";

/**
 * timeline-fast-load-v1: a page that opens on the timeline, as a reload of it
 * does, needs every part. The browser asks for them as soon as it reads these,
 * not once the page's scripts have run; the scripts go first. The feed then asks
 * in the same way (`timelinePart` of the author client), because WebKit hands on
 * an answer that is still on its way only to a request of the same mode.
 */
export const TimelinePartLinks = ({
  start,
}: {
  readonly start: TimelineStart | undefined;
}) =>
  start?.manifest.parts.map(({ id }) => (
    <link
      as="fetch"
      fetchPriority="low"
      href={`/api/community/timeline/parts/${id}`}
      key={id}
      rel="preload"
    />
  ));
