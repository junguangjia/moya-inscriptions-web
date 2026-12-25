import {
  fetchServerTimelineManifest,
  fetchServerTimelinePart,
} from "../../../lib/public-api/server";
import { timelineStartOf } from "./timeline-model";

import type { TimelineEntry } from "@moya/contracts";
import type { TimelineStart } from "./timeline-model";

/** The most these reads may take, whatever the page itself waits for. */
const LIMIT_MS = 400;

/**
 * The last first part, by its id. An ordinary page asks only for the manifest,
 * and that request carries the visitor's admission.
 */
let firstPart: {
  readonly id: string;
  readonly entries: readonly TimelineEntry[];
} | null = null;

/**
 * timeline-fast-load-v1: the manifest and the beginning of the list, for the
 * home page. Null without a manifest in time; without the first part the
 * manifest goes alone and still saves the browser a round trip.
 */
export const loadTimelineStart = async (
  token?: string,
): Promise<TimelineStart | null> => {
  const signal = AbortSignal.timeout(LIMIT_MS);
  const manifest = await fetchServerTimelineManifest(token, signal);
  if (manifest === null) return null;
  const first = manifest.parts[0];
  if (first === undefined) return { manifest, entries: [] };
  let held = firstPart;
  if (held?.id !== first.id) {
    const part = await fetchServerTimelinePart(first.id, token, signal);
    if (part === null) return { manifest, entries: [] };
    held = { id: first.id, entries: part.entries };
    firstPart = held;
  }
  return timelineStartOf(manifest, held.entries);
};
