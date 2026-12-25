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

function itemAspectRatio(item: CatalogSummaryItem): number {
  const media = item.representativeMedia;
  if (media === undefined || media.width <= 0 || media.height <= 0) {
    return 0.85;
  }
  const raw = media.width / media.height;
  // Preserve whole artwork proportions without extreme sliver distortion.
  return Math.max(0.35, Math.min(2.6, raw));
}

/**
 * Computes balanced uncropped Stele-Wall rows (HD2 / HM05):
 * Every artwork stands whole at its exact aspect ratio with zero crop,
 * packing 1–3 items per row according to container width (`sm`/`md`/`lg`).
 */
export function computeSteleWallRows(
  items: ReadonlyArray<CatalogSummaryItem>,
  containerWidthVp: number,
  gapVp: number = 12,
  targetRowHeightVp: number = 196
): SteleWallRow[] {
  const safeWidth = Math.max(240, containerWidthVp);
  const maxItemsPerRow = safeWidth >= 840 ? 4 : (safeWidth >= 600 ? 3 : 2);
  const rows: SteleWallRow[] = [];
  let cursor = 0;
  let rowIndex = 0;

  while (cursor < items.length) {
    const batch: CatalogSummaryItem[] = [];
    const ratios: number[] = [];
    let ratioSum = 0;

    while (cursor < items.length && batch.length < maxItemsPerRow) {
      const candidate = items[cursor];
      const ar = itemAspectRatio(candidate);
      batch.push(candidate);
      ratios.push(ar);
      ratioSum += ar;
      cursor += 1;

      const availableWidth = safeWidth - gapVp * (batch.length - 1);
      const projectedHeight = availableWidth / Math.max(0.1, ratioSum);
      if (projectedHeight <= targetRowHeightVp * 1.15) {
        break;
      }
    }

    const availableWidth = safeWidth - gapVp * (batch.length - 1);
    const computedHeight = Math.max(
      128,
      Math.min(targetRowHeightVp * 1.35, Math.round(availableWidth / Math.max(0.1, ratioSum)))
    );

    const cells: SteleWallCell[] = [];
    for (let i = 0; i < batch.length; i++) {
      const ar = ratios[i];
      const cellW = batch.length === 1
        ? Math.min(availableWidth, Math.round(computedHeight * ar))
        : Math.max(80, Math.round(computedHeight * ar));
      const cellH = Math.max(80, Math.round(cellW / ar));
      cells.push({
        item: batch[i],
        widthVp: cellW,
        heightVp: cellH,
        naturalAspectRatio: ar
      });
    }

    rows.push({ rowIndex, heightVp: computedHeight, cells });
    rowIndex += 1;
  }

  return rows;
}
