import { describe, it, expect } from '@ohos/hypium';
import { CatalogMediaItem } from '@artvenn/core-model';
import {
  SLOW_NETWORK_DEGRADE_THRESHOLD_MS,
  SLOW_NETWORK_UPGRADE_SETTLE_MS,
  SingleFlightMediaManager,
  SlowNetworkController,
  clampDiscoverStageAspectRatio,
  pickRenditionForSlot
} from '../../Index';

const SAMPLE_MEDIA: CatalogMediaItem = {
  id: 'm-1',
  src: 'https://cdn.example.invalid/catalog/m-1-full.jpg?sig=1',
  alt: '石门颂全拓',
  width: 3200,
  height: 4000,
  placeholderColor: '#EFEADF',
  renditions: [
    { src: 'https://cdn.example.invalid/catalog/m-1-thumb.webp?sig=1', width: 320, height: 400, contentType: 'image/webp' },
    { src: 'https://cdn.example.invalid/catalog/m-1-display.webp?sig=1', width: 960, height: 1200, contentType: 'image/webp' },
    { src: 'https://cdn.example.invalid/catalog/m-1-viewer.webp?sig=1', width: 1800, height: 2250, contentType: 'image/webp' }
  ],
  zoom: { width: 3200, height: 4000 },
  feed: undefined,
  live: false
};

export default function coreMediaUnitTest() {
  describe('CoreMediaUnitTest', () => {
    it('enforces_hp4_one_request_per_slot_zero_on_warm_revisit_and_full_only_on_zoom', 0, async () => {
      const manager = new SingleFlightMediaManager();

      const stage = pickRenditionForSlot(SAMPLE_MEDIA, 780, 'feed_stage', false, 'https://api.example.invalid', false);
      expect(stage !== null).assertTrue();
      expect(stage?.width).assertEqual(960);
      expect(stage?.isFullOriginal).assertFalse();

      if (stage !== null) {
        const first = await manager.requestSlot(stage, async () => true);
        expect(first.fromCache).assertFalse();
        expect(manager.getNetworkRequestCount()).assertEqual(1);
        expect(manager.getFullOriginalRequestCount()).assertEqual(0);

        // Warm revisit with rotated signature query still hits cache with 0 new requests!
        const rotated = pickRenditionForSlot(
          {
            id: SAMPLE_MEDIA.id,
            src: SAMPLE_MEDIA.src,
            alt: SAMPLE_MEDIA.alt,
            width: SAMPLE_MEDIA.width,
            height: SAMPLE_MEDIA.height,
            placeholderColor: SAMPLE_MEDIA.placeholderColor,
            renditions: [
              { src: 'https://cdn.example.invalid/catalog/m-1-display.webp?sig=rotated-2', width: 960, height: 1200, contentType: 'image/webp' }
            ],
            zoom: SAMPLE_MEDIA.zoom,
            feed: undefined,
            live: false
          },
          780,
          'feed_stage',
          false,
          'https://api.example.invalid',
          false
        );
        expect(rotated !== null).assertTrue();
        if (rotated !== null) {
          const second = await manager.requestSlot(rotated, async () => true);
          expect(second.fromCache).assertTrue();
          expect(manager.getNetworkRequestCount()).assertEqual(1);
        }
      }

      // Zoom promotes to full original exactly once.
      const zoom = pickRenditionForSlot(SAMPLE_MEDIA, 2400, 'viewer_zoom', false, 'https://api.example.invalid', false);
      expect(zoom !== null).assertTrue();
      expect(zoom?.isFullOriginal).assertTrue();
      if (zoom !== null) {
        await manager.requestSlot(zoom, async () => true);
        expect(manager.getFullOriginalRequestCount()).assertEqual(1);
      }
    });

    it('degrades_on_slow_network_1200ms_and_upgrades_after_1000ms_settle', 0, () => {
      const slow = new SlowNetworkController();
      expect(slow.isDegraded()).assertFalse();

      slow.recordLoadDuration(SLOW_NETWORK_DEGRADE_THRESHOLD_MS, 5000);
      expect(slow.isDegraded()).assertTrue();

      const degradedPick = pickRenditionForSlot(SAMPLE_MEDIA, 780, 'feed_stage', true, 'https://api.example.invalid', false);
      expect(degradedPick?.width).assertEqual(320);

      expect(slow.evaluateSettleUpgrade(5500)).assertTrue();
      expect(slow.evaluateSettleUpgrade(5000 + SLOW_NETWORK_UPGRADE_SETTLE_MS)).assertFalse();
    });

    it('clamps_discover_calligraphy_stage_ratio_between_1_and_1_25', 0, () => {
      expect(clampDiscoverStageAspectRatio(1600, 900)).assertEqual(1.0);
      expect(clampDiscoverStageAspectRatio(1000, 1150)).assertEqual(1.15);
      expect(clampDiscoverStageAspectRatio(800, 3200)).assertEqual(1.25);
    });
  });
}
