import { CatalogSummaryItem } from '@artvenn/core-model';

export interface SteleWallCell {
  readonly item: CatalogSummaryItem;
  readonly widthVp: number;
  readonly heightVp: number;
  readonly naturalAspectRatio: number;
}

export interface SteleWallRow {
  readonly rowIndex: number;
  readonly heightVp: number;
  readonly cells: ReadonlyArray<SteleWallCell>;
}

const STELE_WALL_TALLEST_VP: number = 320;
const STELE_WALL_NARROWEST_VP: number = 76;
const STELE_WALL_MIN_HEIGHT_VP: number = 52;
const STELE_WALL_WIDE_RATIO: number = 2.4;
const STELE_WALL_LOOKAHEAD: number = 5;

function itemAspectRatio(item: CatalogSummaryItem): number {
  const media = item.representativeMedia;
  if (media === undefined || media.width <= 0 || media.height <= 0) {
    // Image-less catalog records render as a 3:4 traditional vertical TitleSlip.
    return 0.75;
  }
  const raw = media.width / media.height;
  return Math.max(0.35, Math.min(4.2, raw));
}

interface SolvedCandidateRow {
  readonly count: number;
  readonly rowHeightVp: number;
  readonly widthsVp: ReadonlyArray<number>;
  readonly heightsVp: ReadonlyArray<number>;
  readonly cost: number;
}

function solveCandidatePrefix(
  ratios: ReadonlyArray<number>,
  safeWidth: number,
  gapVp: number,
  wantedHeightVp: number,
  tallestVp: number,
  candidateIndex: number
): SolvedCandidateRow {
  const k = ratios.length;
  const availW = Math.max(STELE_WALL_NARROWEST_VP, safeWidth - gapVp * (k - 1));

  // Initial justified height h = availW / sum(ratios)
  let ratioSum = 0;
  for (let i = 0; i < k; i++) {
    ratioSum += ratios[i];
  }
  let rawH = availW / Math.max(0.1, ratioSum);

  // Clamp any item narrower than 76vp to 76vp and re-solve remaining items so 2-line captions stay readable.
  const lockedWidth: Array<number | null> = [];
  let lockedWidthSum = 0;
  let unlockedRatioSum = 0;
  for (let i = 0; i < k; i++) {
    if (k > 1 && rawH * ratios[i] < STELE_WALL_NARROWEST_VP) {
      lockedWidth.push(STELE_WALL_NARROWEST_VP);
      lockedWidthSum += STELE_WALL_NARROWEST_VP;
    } else {
      lockedWidth.push(null);
      unlockedRatioSum += ratios[i];
    }
  }
  if (lockedWidthSum > 0 && unlockedRatioSum > 0.05 && availW > lockedWidthSum + 40) {
    rawH = (availW - lockedWidthSum) / unlockedRatioSum;
  }

  const clampedRowH = Math.max(
    STELE_WALL_MIN_HEIGHT_VP,
    Math.min(tallestVp, Math.round(rawH))
  );

  const widths: number[] = [];
  const heights: number[] = [];
  let hasUnder100 = false;

  for (let i = 0; i < k; i++) {
    const ar = ratios[i];
    let cellW: number;
    if (k === 1) {
      cellW = Math.min(availW, Math.max(STELE_WALL_NARROWEST_VP, Math.round(clampedRowH * ar)));
    } else if (lockedWidth[i] !== null) {
      cellW = lockedWidth[i]!;
    } else {
      cellW = Math.max(STELE_WALL_NARROWEST_VP, Math.round(clampedRowH * ar));
    }
    if (cellW < 100) {
      hasUnder100 = true;
    }
    const cellH = Math.max(44, Math.round(cellW / ar));
    widths.push(cellW);
    heights.push(cellH);
  }

  // Ensure multi-item rows never overflow narrow high-DPI containers (e.g. 345.6vp phones)
  // while strictly preserving each artwork's natural aspect ratio.
  if (k > 1) {
    let totalW = 0;
    for (let i = 0; i < widths.length; i++) {
      totalW += widths[i];
    }
    const maxAvail = Math.floor(availW);
    if (totalW > maxAvail && totalW > 0) {
      const scale = maxAvail / totalW;
      for (let i = 0; i < widths.length; i++) {
        const scaledW = Math.max(52, Math.floor(widths[i] * scale));
        widths[i] = scaledW;
        heights[i] = Math.max(36, Math.round(scaledW / ratios[i]));
      }
    }
  }

  // Exact WallPlan cost function:
  // |h - wanted| + (any w < 100 ? 500 : 0) + (h > tallest ? 300 : 0) + 0.5 * candidateIndex
  const cost =
    Math.abs(rawH - wantedHeightVp) +
    (hasUnder100 ? 500 : 0) +
    (rawH > tallestVp ? 300 : 0) +
    0.5 * candidateIndex;

  return {
    count: k,
    rowHeightVp: clampedRowH,
    widthsVp: widths,
    heightsVp: heights,
    cost
  };
}

/**
 * Computes balanced uncropped Stele-Wall (`碑墙`) justified rows (`WallPlan` lookahead-5 solver):
 * - Every stele, rubbing, and handscroll stands 100% uncropped at its exact natural aspect ratio on `Color.paper`.
 * - Wide handscrolls (`ratio >= 2.4`) stand on their own solo full-width row.
 * - Lookahead inspects up to 5 upcoming non-wide items and picks the minimum-cost 1..maxPerRow row packing.
 */
export function computeSteleWallRows(
  items: ReadonlyArray<CatalogSummaryItem>,
  containerWidthVp: number,
  gapVp: number = 12,
  targetRowHeightVp: number = 240
): SteleWallRow[] {
  const safeWidth = Math.max(240, containerWidthVp);
  const maxItemsPerRow = safeWidth >= 860 ? 5 : (safeWidth >= 560 ? 4 : 3);
  const tallestVp = Math.max(STELE_WALL_TALLEST_VP, Math.round(targetRowHeightVp * 1.35));
  const rows: SteleWallRow[] = [];
  let cursor = 0;
  let rowIndex = 0;

  while (cursor < items.length) {
    const firstItem = items[cursor];
    const firstRatio = itemAspectRatio(firstItem);

    // 1. Wide horizontal handscroll -> solo full-width row
    if (firstRatio >= STELE_WALL_WIDE_RATIO) {
      const soloW = safeWidth;
      const soloH = Math.max(
        STELE_WALL_MIN_HEIGHT_VP,
        Math.min(tallestVp, Math.round(soloW / firstRatio))
      );
      const exactW = Math.min(soloW, Math.round(soloH * firstRatio));
      const exactH = Math.max(44, Math.round(exactW / firstRatio));
      rows.push({
        rowIndex,
        heightVp: exactH,
        cells: [
          {
            item: firstItem,
            widthVp: exactW,
            heightVp: exactH,
            naturalAspectRatio: firstRatio
          }
        ]
      });
      cursor += 1;
      rowIndex += 1;
      continue;
    }

    // 2. Collect up to `STELE_WALL_LOOKAHEAD` non-wide ratios ahead, evaluated up to `maxItemsPerRow`
    const windowItems: CatalogSummaryItem[] = [];
    const windowRatios: number[] = [];
    const limit = Math.min(items.length, cursor + STELE_WALL_LOOKAHEAD);
    for (let idx = cursor; idx < limit; idx++) {
      const ar = itemAspectRatio(items[idx]);
      if (idx > cursor && ar >= STELE_WALL_WIDE_RATIO) {
        break;
      }
      windowItems.push(items[idx]);
      windowRatios.push(ar);
    }

    const maxK = Math.min(maxItemsPerRow, windowItems.length);
    let best: SolvedCandidateRow | undefined = undefined;
    for (let k = 1; k <= maxK; k++) {
      const candidate = solveCandidatePrefix(
        windowRatios.slice(0, k),
        safeWidth,
        gapVp,
        targetRowHeightVp,
        tallestVp,
        k - 1
      );
      if (best === undefined || candidate.cost < best.cost) {
        best = candidate;
      }
    }

    const chosen = best!;
    const cells: SteleWallCell[] = [];
    let rowMaxH = STELE_WALL_MIN_HEIGHT_VP;
    for (let i = 0; i < chosen.count; i++) {
      if (chosen.heightsVp[i] > rowMaxH) {
        rowMaxH = chosen.heightsVp[i];
      }
      cells.push({
        item: windowItems[i],
        widthVp: chosen.widthsVp[i],
        heightVp: chosen.heightsVp[i],
        naturalAspectRatio: windowRatios[i]
      });
    }

    rows.push({
      rowIndex,
      heightVp: rowMaxH,
      cells
    });
    cursor += chosen.count;
    rowIndex += 1;
  }

  return rows;
}
