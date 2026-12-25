import { relayServerTimelineManifest } from "../../../../../lib/public-api/timeline-relay";

export const runtime = "nodejs";

/** timeline-fast-load-v1: the list's manifest, as the Backend sends it. */
export const GET = (request: Request): Promise<Response> =>
  relayServerTimelineManifest(request);
