import { describe, expect, it } from '@ohos/hypium';
import { CatalogZoomBlocks } from '@artvenn/core-model';
import {
  DeepZoomTileCoordinator,
  MAX_ACTIVE_ZOOM_TILES,
  buildDeepZoomGrid,
  computeZoomNormalizedViewport,
  selectVisibleZoomTiles
} from '../main/ets/zoom/DeepZoomTileEngine';

export default function deepZoomTileUnitTest(): void {
  describe('CoreMediaDeepZoomSuite', () => {
    it('derives row-major 1024px overlap-2 rectangles and enforces MAX_ACTIVE_ZOOM_TILES viewport budget', 0, async () => {
      // 6000 x 6000 -> 6 x 6 = 36 blocks (> MAX_ACTIVE_ZOOM_TILES = 16)
      const srcs: string[] = [];
      for (let i = 0; i < 36; i++) {
        srcs.push(`https://media.example.org/zoom/block-${i}.webp?sig=abc`);
      }
      const blocks: CatalogZoomBlocks = {
        width: 6000,
        height: 6000,
        edge: 1024,
        overlap: 2,
        srcs
      };
      const grid = buildDeepZoomGrid(blocks, 'https://api.example.org', false);
      expect(grid.cols).assertEqual(6);
      expect(grid.rows).assertEqual(6);
      expect(grid.tiles.length).assertEqual(36);
      // Verify col 0 starts at 0, col 1 starts at 1024 - 2 = 1022
      expect(grid.tiles[0].x).assertEqual(0);
      expect(grid.tiles[0].width).assertEqual(1026);
      expect(grid.tiles[1].x).assertEqual(1022);

      // Even at wide viewport, selection is strictly bounded by MAX_ACTIVE_ZOOM_TILES
      const fullViewport = computeZoomNormalizedViewport(1.0, 0, 0, 400, 600);
      const bounded = selectVisibleZoomTiles(grid, fullViewport);
      expect(bounded.length <= MAX_ACTIVE_ZOOM_TILES).assertEqual(true);

      // Deep zoom at 3.5x centers around middle tiles
      const zoomedViewport = computeZoomNormalizedViewport(3.5, 0, 0, 400, 600);
      const focused = selectVisibleZoomTiles(grid, zoomedViewport);
      expect(focused.length > 0 && focused.length <= MAX_ACTIVE_ZOOM_TILES).assertEqual(true);

      // Coordinator deduplicates warm tiles and cancels stale generations cleanly
      const coord = new DeepZoomTileCoordinator();
      let fetchCount = 0;
      const fetched = await coord.scheduleTiles(focused.slice(0, 3), async () => {
        fetchCount += 1;
        return true;
      });
      expect(fetched).assertEqual(3);
      expect(fetchCount).assertEqual(3);
      const again = await coord.scheduleTiles(focused.slice(0, 3), async () => {
        fetchCount += 1;
        return true;
      });
      expect(again).assertEqual(0);
      expect(fetchCount).assertEqual(3);
      coord.cancelPending();
      expect(coord.activeFetchCount()).assertEqual(0);
    });
  });
}
