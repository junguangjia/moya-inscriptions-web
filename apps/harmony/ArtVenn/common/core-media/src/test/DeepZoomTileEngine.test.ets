import { describe, expect, it } from '@ohos/hypium';
import { CatalogZoomBlocks } from '@artvenn/core-model';
import {
  DeepZoomTileCoordinator,
  MAX_ACTIVE_ZOOM_TILES,
  MAX_CONCURRENT_ZOOM_FETCHES,
  buildDeepZoomGrid,
  computeContainedFitBox,
  computeZoomNormalizedViewport,
  selectVisibleZoomTiles
} from '../main/ets/zoom/DeepZoomTileEngine';

export default function deepZoomTileUnitTest(): void {
  describe('CoreMediaDeepZoomSuite', () => {
    it('applies right-and-bottom 2px overlap only, contained fitBox geometry, and 3-failure breaker', 0, async () => {
      // 6000 x 6000 -> 6 x 6 = 36 blocks (> MAX_ACTIVE_ZOOM_TILES = 24)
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
      // Right-and-bottom overlap ONLY (matching packages/contracts/src/media-delivery.ts & zoom-blocks.ts)
      expect(grid.tiles[0].x).assertEqual(0);
      expect(grid.tiles[0].y).assertEqual(0);
      expect(grid.tiles[0].width).assertEqual(1026);
      expect(grid.tiles[0].height).assertEqual(1026);
      expect(grid.tiles[1].x).assertEqual(1024);
      expect(grid.tiles[1].width).assertEqual(1026);
      // Right-most column clamps cleanly at frame width (6000 - 5120 = 880)
      expect(grid.tiles[5].x).assertEqual(5120);
      expect(grid.tiles[5].width).assertEqual(880);

      // Tall portrait artwork (1200x4800) contained inside 390x640 stage -> exact 160x640 box
      const fitBox = computeContainedFitBox(1200, 4800, 390, 640);
      expect(Math.round(fitBox.fitWidth)).assertEqual(160);
      expect(Math.round(fitBox.fitHeight)).assertEqual(640);

      const fullViewport = computeZoomNormalizedViewport(1.0, 0, 0, 390, 640, 390, 390);
      const bounded = selectVisibleZoomTiles(grid, fullViewport);
      expect(bounded.length <= MAX_ACTIVE_ZOOM_TILES).assertEqual(true);

      const zoomedViewport = computeZoomNormalizedViewport(3.5, 0, 0, 390, 640, 390, 390);
      const focused = selectVisibleZoomTiles(grid, zoomedViewport);
      expect(focused.length > 0 && focused.length <= MAX_ACTIVE_ZOOM_TILES).assertEqual(true);

      // Coordinator bounds cold fetches to MAX_CONCURRENT_ZOOM_FETCHES and trips at 3 failures
      const coord = new DeepZoomTileCoordinator();
      const admitted = coord.admitVisibleTiles(focused);
      expect(admitted.length <= MAX_CONCURRENT_ZOOM_FETCHES).assertEqual(true);
      coord.cancelPending();
      expect(coord.activeFetchCount()).assertEqual(0);

      let fetchCount = 0;
      const fetched = await coord.scheduleTiles(focused.slice(0, 3), async () => {
        fetchCount += 1;
        return true;
      });
      expect(fetched).assertEqual(3);
      expect(fetchCount).assertEqual(3);

      expect(coord.recordFailure()).assertEqual(false);
      expect(coord.recordFailure()).assertEqual(false);
      expect(coord.recordFailure()).assertEqual(true);
      expect(coord.isSessionBroken()).assertEqual(true);
      expect(coord.admitVisibleTiles(focused).length).assertEqual(0);
    });
  });
}
