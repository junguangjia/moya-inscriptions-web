import {
  CATALOG_ZOOM_BLOCK_EDGE,
  CATALOG_ZOOM_BLOCK_OVERLAP,
  CatalogZoomBlocks,
  mediaCacheIdentity,
  resolveBackendMediaUrl
} from '@artvenn/core-model';

/** Zoom scale threshold above which deep-zoom tiles activate on Catalog media. */
export const DEEP_ZOOM_ACTIVATION_SCALE: number = 1.8;
/** Maximum tiles retained in the active decode/render set per viewport frame. */
export const MAX_ACTIVE_ZOOM_TILES: number = 16;
/** Maximum simultaneous network fetches for deep-zoom blocks. */
export const MAX_CONCURRENT_ZOOM_FETCHES: number = 4;

export interface DeepZoomTileRect {
  readonly index: number;
  readonly col: number;
  readonly row: number;
  /** Origin X in full image pixel space (including overlap shift when col > 0). */
  readonly x: number;
  /** Origin Y in full image pixel space (including overlap shift when row > 0). */
  readonly y: number;
  /** Width in full image pixel space. */
  readonly width: number;
  /** Height in full image pixel space. */
  readonly height: number;
  /** Normalized frame coordinates [0..1] for layout positioning. */
  readonly normX: number;
  readonly normY: number;
  readonly normWidth: number;
  readonly normHeight: number;
  readonly resolvedUrl: string;
  readonly cacheKey: string;
}

export interface DeepZoomGrid {
  readonly width: number;
  readonly height: number;
  readonly cols: number;
  readonly rows: number;
  readonly edge: number;
  readonly overlap: number;
  readonly tiles: ReadonlyArray<DeepZoomTileRect>;
}

export interface NormalizedViewportRect {
  readonly left: number;
  readonly top: number;
  readonly right: number;
  readonly bottom: number;
}

interface ScoredTile {
  readonly tile: DeepZoomTileRect;
  readonly visible: boolean;
  readonly distanceSq: number;
}

/**
 * Derives exact row-major 1024 px (`overlap: 2`) tile rectangles from a published
 * `CatalogZoomBlocks` manifest without ever composing block URLs on the client.
 */
export function buildDeepZoomGrid(
  blocks: CatalogZoomBlocks,
  backendOrigin: string,
  allowLoopbackHttp: boolean
): DeepZoomGrid {
  const edge = blocks.edge > 0 ? blocks.edge : CATALOG_ZOOM_BLOCK_EDGE;
  const overlap = blocks.overlap >= 0 ? blocks.overlap : CATALOG_ZOOM_BLOCK_OVERLAP;
  const cols = Math.max(1, Math.ceil(blocks.width / edge));
  const rows = Math.max(1, Math.ceil(blocks.height / edge));
  const tiles: DeepZoomTileRect[] = [];

  for (let r = 0; r < rows; r++) {
    for (let c = 0; c < cols; c++) {
      const index = r * cols + c;
      if (index >= blocks.srcs.length) {
        break;
      }
      const rawUrl = blocks.srcs[index];
      const resolvedUrl = resolveBackendMediaUrl(rawUrl, backendOrigin, allowLoopbackHttp);
      if (resolvedUrl === null) {
        continue;
      }
      const baseLeft = c * edge;
      const baseTop = r * edge;
      const x = Math.max(0, baseLeft - (c > 0 ? overlap : 0));
      const y = Math.max(0, baseTop - (r > 0 ? overlap : 0));
      const right = Math.min(blocks.width, (c + 1) * edge + (c + 1 < cols ? overlap : 0));
      const bottom = Math.min(blocks.height, (r + 1) * edge + (r + 1 < rows ? overlap : 0));
      const width = Math.max(1, right - x);
      const height = Math.max(1, bottom - y);
      tiles.push({
        index,
        col: c,
        row: r,
        x,
        y,
        width,
        height,
        normX: x / blocks.width,
        normY: y / blocks.height,
        normWidth: width / blocks.width,
        normHeight: height / blocks.height,
        resolvedUrl,
        cacheKey: mediaCacheIdentity(resolvedUrl)
      });
    }
  }

  return {
    width: blocks.width,
    height: blocks.height,
    cols,
    rows,
    edge,
    overlap,
    tiles
  };
}

/**
 * Computes the normalized [0..1] viewport rectangle on an image stage given
 * `zoomScale` (>= 1.0) and pan offsets in vp relative to stage dimensions.
 */
export function computeZoomNormalizedViewport(
  zoomScale: number,
  panOffsetX: number,
  panOffsetY: number,
  stageWidthVp: number,
  stageHeightVp: number
): NormalizedViewportRect {
  const scale = Math.max(1.0, zoomScale);
  const w = Math.max(1, stageWidthVp);
  const h = Math.max(1, stageHeightVp);
  const viewNormW = 1 / scale;
  const viewNormH = 1 / scale;
  const centerX = 0.5 - panOffsetX / (w * scale);
  const centerY = 0.5 - panOffsetY / (h * scale);
  const left = Math.max(0, Math.min(1 - viewNormW, centerX - viewNormW / 2));
  const top = Math.max(0, Math.min(1 - viewNormH, centerY - viewNormH / 2));
  return {
    left,
    top,
    right: Math.min(1, left + viewNormW),
    bottom: Math.min(1, top + viewNormH)
  };
}

/**
 * Selects visible deep-zoom tiles plus an adjacent ring of prefetch tiles, strictly
 * bounded by `maxTiles` (`MAX_ACTIVE_ZOOM_TILES = 16`) and ordered by proximity
 * to the viewport center so off-screen tiles are never over-decoded.
 */
export function selectVisibleZoomTiles(
  grid: DeepZoomGrid,
  viewport: NormalizedViewportRect,
  maxTiles: number = MAX_ACTIVE_ZOOM_TILES
): DeepZoomTileRect[] {
  if (grid.tiles.length === 0 || maxTiles <= 0) {
    return [];
  }
  const marginX = 0.12 / Math.max(1, grid.cols);
  const marginY = 0.12 / Math.max(1, grid.rows);
  const vcx = (viewport.left + viewport.right) / 2;
  const vcy = (viewport.top + viewport.bottom) / 2;

  const candidates: ScoredTile[] = [];
  for (let i = 0; i < grid.tiles.length; i++) {
    const t = grid.tiles[i];
    const tRight = t.normX + t.normWidth;
    const tBottom = t.normY + t.normHeight;
    const visible =
      tRight >= viewport.left &&
      t.normX <= viewport.right &&
      tBottom >= viewport.top &&
      t.normY <= viewport.bottom;
    const nearRing =
      visible ||
      (tRight >= viewport.left - marginX &&
        t.normX <= viewport.right + marginX &&
        tBottom >= viewport.top - marginY &&
        t.normY <= viewport.bottom + marginY);
    if (!nearRing) {
      continue;
    }
    const tcx = t.normX + t.normWidth / 2;
    const tcy = t.normY + t.normHeight / 2;
    const dx = tcx - vcx;
    const dy = tcy - vcy;
    candidates.push({
      tile: t,
      visible,
      distanceSq: dx * dx + dy * dy
    });
  }

  candidates.sort((a: ScoredTile, b: ScoredTile) => {
    if (a.visible !== b.visible) {
      return a.visible ? -1 : 1;
    }
    return a.distanceSq - b.distanceSq;
  });

  const limit = Math.min(maxTiles, candidates.length);
  const result: DeepZoomTileRect[] = [];
  for (let i = 0; i < limit; i++) {
    result.push(candidates[i].tile);
  }
  return result;
}

/**
 * Bounded single-flight deep-zoom tile coordinator enforcing:
 * - max 4 concurrent network requests (`MAX_CONCURRENT_ZOOM_FETCHES`),
 * - generation-based cancellation when switching media or zooming out,
 * - LRU-bounded warm cache (max 64 decoded tile keys).
 */
export class DeepZoomTileCoordinator {
  private readonly loadedKeys: Map<string, string> = new Map<string, string>();
  private readonly activeKeys: Set<string> = new Set<string>();
  private generation: number = 0;
  private readonly maxWarmKeys: number = 64;

  isTileReady(cacheKey: string): boolean {
    return this.loadedKeys.has(cacheKey);
  }

  activeFetchCount(): number {
    return this.activeKeys.size;
  }

  warmCacheSize(): number {
    return this.loadedKeys.size;
  }

  cancelPending(): void {
    this.generation += 1;
    this.activeKeys.clear();
  }

  async scheduleTiles(
    tiles: ReadonlyArray<DeepZoomTileRect>,
    fetcher: (tile: DeepZoomTileRect) => Promise<boolean>
  ): Promise<number> {
    const myGen = this.generation;
    let completed = 0;
    for (let i = 0; i < tiles.length; i++) {
      if (this.generation !== myGen) {
        return completed;
      }
      const tile = tiles[i];
      if (this.loadedKeys.has(tile.cacheKey) || this.activeKeys.has(tile.cacheKey)) {
        continue;
      }
      if (this.activeKeys.size >= MAX_CONCURRENT_ZOOM_FETCHES) {
        break;
      }
      this.activeKeys.add(tile.cacheKey);
      try {
        const ok = await fetcher(tile);
        if (this.generation !== myGen) {
          return completed;
        }
        if (ok) {
          this.loadedKeys.delete(tile.cacheKey);
          this.loadedKeys.set(tile.cacheKey, tile.resolvedUrl);
          if (this.loadedKeys.size > this.maxWarmKeys) {
            const oldest = this.loadedKeys.keys().next();
            if (!oldest.done) {
              this.loadedKeys.delete(oldest.value);
            }
          }
          completed += 1;
        }
      } finally {
        this.activeKeys.delete(tile.cacheKey);
      }
    }
    return completed;
  }
}
