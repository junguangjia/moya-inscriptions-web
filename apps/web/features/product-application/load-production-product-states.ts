import { createRuntimeCalligraphyCategorySurface } from "../calligraphy/calligraphy-category";
import {
  loadHomeCatalogState,
  visitorCatalogSource,
} from "../home/load-home-catalog";
import { loadTimelineStart } from "../home/timeline/load-timeline-start";
import {
  loadDiscoverFeed,
  unavailableTopicsSource,
} from "../../sources/home/home-sources";

import type { T02pDevelopmentCatalogDestinationStates } from "../product-preview/catalog-scenarios";

/**
 * timeline-fast-load-v1: the page goes out with its own reads and does not wait
 * for the timeline's beginning, which mostly comes before them. Only should
 * they answer sooner does it have until here, counted from their start.
 */
const TIMELINE_START_WAIT_MS = 50;

export const loadProductionProductStates = async (
  /** The visitor's session; the Backend decides product access with it. */
  token?: string,
): Promise<T02pDevelopmentCatalogDestinationStates> => {
  const source = token === undefined ? undefined : visitorCatalogSource(token);
  const start = loadTimelineStart(token).catch(() => null);
  const reads = Promise.all([
    loadDiscoverFeed(source),
    unavailableTopicsSource(),
    loadHomeCatalogState(
      { kind: "inscription", page: "1", pageSize: "24" },
      source,
    ),
    loadHomeCatalogState(
      { kind: "calligraphy", page: "1", pageSize: "24" },
      source,
    ),
  ]);
  const wait = new Promise((resolve) => {
    setTimeout(resolve, TIMELINE_START_WAIT_MS);
  });
  const brought = await Promise.race([
    start,
    Promise.all([reads, wait]).then(() => null),
  ]);
  const [discover, topics, inscriptions, calligraphy] = await reads;

  return {
    calligraphy: createRuntimeCalligraphyCategorySurface(calligraphy),
    home: {
      discover,
      // The timeline loads its rows in the client when its feed first opens.
      timeline: { state: "loading" },
      ...(brought === null ? {} : { timelineStart: brought }),
      topics,
    },
    inscriptions,
  };
};
