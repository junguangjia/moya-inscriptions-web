import {
  CATALOG_ZOOM_BLOCK_EDGE,
  CATALOG_ZOOM_BLOCK_OVERLAP,
  CatalogZoomBlocks,
  mediaCacheIdentity,
  resolveBackendMediaUrl
} from '@artvenn/core-model';

/** Zoom scale threshold above which deep-zoom tiles activate on Catalog media. */
export const DEEP_ZOOM_ACTIVATION_SCALE: number = 1.8;
/** Maximum tiles retained in the active decode/render set per viewport frame (matches Web budget 24). */
export const MAX_ACTIVE_ZOOM_TILES: number = 24;
/** Maximum simultaneous network fetches for deep-zoom blocks. */
export const MAX_CONCURRENT_ZOOM_FETCHES: number = 4;
/** Counted tile failures that switch deep-zoom off for the session (matches Web ZOOM_BLOCK_FAILURE_LIMIT). */
export const ZOOM_BLOCK_FAILURE_LIMIT: number = 3;
/** Highest zoom scale allowed for tiled Catalog images (matches Web ZOOM_BLOCK_SCALE_CAP). */
export const ZOOM_BLOCK_SCALE_CAP: number = 40;

export interface DeepZoomTileRect {
  readonly index: number;
  readonly col: number;
  readonly row: number;
  /** Origin X in full image pixel space (`col * edge`, right/bottom overlap only). */
  readonly x: number;
  /** Origin Y in full image pixel space (`row * edge`, right/bottom overlap only). */
  readonly y: number;
  /** Width in full image pixel space (`Math.min(edge + overlap, frameWidth - x)`). */
  readonly width: number;
  /** Height in full image pixel space (`Math.min(edge + overlap, frameHeight - y)`). */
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

export interface ContainedFitBox {
  readonly fitWidth: number;
  readonly fitHeight: number;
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
 * Computes the exact `ImageFit.Contain` fitted box `(fitWidth, fitHeight)` centered
 * inside `(stageWidthVp, stageHeightVp)` at zoom scale 1.0.
 */
export function computeContainedFitBox(
  imageWidth: number,
  imageHeight: number,
  stageWidthVp: number,
  stageHeightVp: number
): ContainedFitBox {
  const sw = Math.max(1, stageWidthVp);
  const sh = Math.max(1, stageHeightVp);
  if (imageWidth <= 0 || imageHeight <= 0) {
    return { fitWidth: sw, fitHeight: sh };
  }
  const imageAspect = imageWidth / imageHeight;
  const stageAspect = sw / sh;
  if (imageAspect >= stageAspect) {
    return { fitWidth: sw, fitHeight: sw / imageAspect };
  }
  return { fitWidth: sh * imageAspect, fitHeight: sh };
}

/**
 * Derives exact row-major 1024 px tile rectangles from a published `CatalogZoomBlocks`
 * manifest with right-and-bottom 2 px overlap ONLY (matching `packages/contracts/src/media-delivery.ts`,
 * `catalog-zoom-blocks.ts`, and `apps/web/features/detail/zoom-blocks.ts`).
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
      const x = c * edge;
      const y = r * edge;
      const width = Math.max(1, Math.min(edge + overlap, blocks.width - x));
      const height = Math.max(1, Math.min(edge + overlap, blocks.height - y));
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
 * Computes the stage's visible normalized [0..1] viewport rectangle against the
 * image's contained fitted box `(fitWidth, fitHeight)` centered in `(stageWidthVp, stageHeightVp)`
 * under `(zoomScale, panOffsetX, panOffsetY)` (matching Web `visibleFrameRect`).
 */
export function computeZoomNormalizedViewport(
  zoomScale: number,
  panOffsetX: number,
  panOffsetY: number,
  stageWidthVp: number,
  stageHeightVp: number,
  fitWidthVp?: number,
  fitHeightVp?: number
): NormalizedViewportRect {
  const scale = Math.max(1.0, zoomScale);
  const sw = Math.max(1, stageWidthVp);
  const sh = Math.max(1, stageHeightVp);
  const fw = Math.max(1, fitWidthVp ?? sw);
  const fh = Math.max(1, fitHeightVp ?? sh);
  const drawnW = fw * scale;
  const drawnH = fh * scale;
  const originX = sw / 2 + panOffsetX - drawnW / 2;
  const originY = sh / 2 + panOffsetY - drawnH / 2;
  const left = Math.max(0, Math.min(1, (0 - originX) / drawnW));
  const top = Math.max(0, Math.min(1, (0 - originY) / drawnH));
  const right = Math.max(left, Math.min(1, (sw - originX) / drawnW));
  const bottom = Math.max(top, Math.min(1, (sh - originY) / drawnH));
  return { left, top, right, bottom };
}

/**
 * Selects visible deep-zoom tiles plus an adjacent ring of prefetch tiles, strictly
 * bounded by `maxTiles` (`MAX_ACTIVE_ZOOM_TILES = 24`) and ordered by proximity
 * to the viewport center so off-screen tiles are never over-decoded.
 */
export function selectVisibleZoomTiles(
  grid: DeepZoomGrid,
  viewport: NormalizedViewportRect,
  maxTiles: number = MAX_ACTIVE_ZOOM_TILES
): DeepZoomTileRect[] {
  if (grid.tiles.length === 0 || maxTiles <= 0 || viewport.right <= viewport.left || viewport.bottom <= viewport.top) {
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
    return a.distanceSq - b.distanceSq || a.tile.index - b.tile.index;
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
 * - session-scoped 3-failure circuit breaker (`ZOOM_BLOCK_FAILURE_LIMIT`),
 * - LRU-bounded warm cache (max 64 decoded tile keys).
 */
export class DeepZoomTileCoordinator {
  private readonly loadedKeys: Map<string, string> = new Map<string, string>();
  private readonly activeKeys: Set<string> = new Set<string>();
  private generation: number = 0;
  private sessionFailures: number = 0;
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

  recordFailure(): boolean {
    this.sessionFailures += 1;
    return this.isSessionBroken();
  }

  isSessionBroken(): boolean {
    return this.sessionFailures >= ZOOM_BLOCK_FAILURE_LIMIT;
  }

  resetSessionFailures(): void {
    this.sessionFailures = 0;
  }

  cancelPending(): void {
    this.generation += 1;
    this.activeKeys.clear();
  }

  /**
   * Prunes any in-flight `activeKeys` no longer present in `requested` (unmounted by UI),
   * then admits already-warm/still-active tiles plus up to `MAX_CONCURRENT_ZOOM_FETCHES`
   * cold tiles so panning or zooming out never leaks concurrency slots.
   */
  admitVisibleTiles(requested: ReadonlyArray<DeepZoomTileRect>): DeepZoomTileRect[] {
    if (this.isSessionBroken()) {
      this.activeKeys.clear();
      return [];
    }
    const requestedKeys = new Set<string>();
    for (let i = 0; i < requested.length; i++) {
      requestedKeys.add(requested[i].cacheKey);
    }
    const staleKeys: string[] = [];
    this.activeKeys.forEach((key: string) => {
      if (!requestedKeys.has(key)) {
        staleKeys.push(key);
      }
    });
    for (let i = 0; i < staleKeys.length; i++) {
      this.activeKeys.delete(staleKeys[i]);
    }

    const admitted: DeepZoomTileRect[] = [];
    let coldBudget = Math.max(0, MAX_CONCURRENT_ZOOM_FETCHES - this.activeKeys.size);
    for (let i = 0; i < requested.length; i++) {
      const tile = requested[i];
      if (this.loadedKeys.has(tile.cacheKey) || this.activeKeys.has(tile.cacheKey)) {
        admitted.push(tile);
      } else if (coldBudget > 0) {
        this.activeKeys.add(tile.cacheKey);
        coldBudget -= 1;
        admitted.push(tile);
      }
    }
    return admitted;
  }

  markTileLoaded(tile: DeepZoomTileRect): void {
    this.activeKeys.delete(tile.cacheKey);
    this.loadedKeys.delete(tile.cacheKey);
    this.loadedKeys.set(tile.cacheKey, tile.resolvedUrl);
    if (this.loadedKeys.size > this.maxWarmKeys) {
      const oldest = this.loadedKeys.keys().next();
      if (!oldest.done) {
        this.loadedKeys.delete(oldest.value);
      }
    }
  }

  /**
   * Records a tile failure ONLY when the tile is still in `activeKeys` (not already
   * evicted, unmounted, or cancelled — matching `apps/web/features/detail/zoom-blocks.ts`).
   */
  markTileFailed(tile: DeepZoomTileRect): boolean {
    if (!this.activeKeys.delete(tile.cacheKey)) {
      return this.isSessionBroken();
    }
    return this.recordFailure();
  }

  async scheduleTiles(
    tiles: ReadonlyArray<DeepZoomTileRect>,
    fetcher: (tile: DeepZoomTileRect) => Promise<boolean>
  ): Promise<number> {
    if (this.isSessionBroken()) {
      return 0;
    }
    const myGen = this.generation;
    let completed = 0;
    for (let i = 0; i < tiles.length; i++) {
      if (this.generation !== myGen || this.isSessionBroken()) {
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
          this.markTileLoaded(tile);
          completed += 1;
        } else {
          this.markTileFailed(tile);
        }
      } finally {
        if (this.generation === myGen) {
          this.activeKeys.delete(tile.cacheKey);
        }
      }
    }
    return completed;
  }
}
