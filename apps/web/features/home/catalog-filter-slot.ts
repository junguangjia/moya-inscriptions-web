"use client";

import { createContext } from "react";

// Home supplies a stable header target. The active list still owns its own
// applied criteria and dialog, even while the other pager panels stay mounted.
export const CatalogFilterSlot = createContext<HTMLElement | null | undefined>(
  undefined,
);
