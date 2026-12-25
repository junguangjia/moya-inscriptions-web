import { describe, it, expect } from '@ohos/hypium';
import { CatalogMediaItem } from '@artvenn/core-model';
import {
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport,
  PublicApiClient
} from '@artvenn/core-network';
import {
  DevicePreferencesStore,
  MemoryKeyValueDriver,
  ReadingCacheStore
} from '@artvenn/core-storage';
import { WorkPageStateStore } from '../../Index';

const ZOOM_TEST_MEDIA: CatalogMediaItem = {
  id: 'wm-1',
  src: 'https://cdn.example.invalid/catalog/wm-full.jpg',
  alt: '兰亭序全卷',
  width: 3000,
  height: 2000,
  placeholderColor: '#EFEADF',
  renditions: [
    { src: 'https://cdn.example.invalid/catalog/wm-display.webp', width: 960, height: 640, contentType: 'image/webp' },
    { src: 'https://cdn.example.invalid/catalog/wm-viewer.webp', width: 1800, height: 1200, contentType: 'image/webp' }
  ],
  zoom: undefined,
  feed: undefined,
  live: false
};

export default function workPageUnitTest() {
  describe('WorkPageStateStoreTest', () => {
    it('serves_warm_detail_opens_from_lru_cache_for_hp3_and_promotes_full_only_on_zoom_for_hp4', 0, async () => {
      const mock = new InMemoryMockTransport();
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/catalog/cat-wp-1',
        statusCode: 200,
        bodyText: '{"id":"cat-wp-1","kind":"calligraphy","title":"寒食帖","periodLabel":"北宋 · 元丰五年","transcription":"自我来黄州，已过三寒食。","media":[{"id":"m1","kind":"image","src":"https://cdn.example.invalid/1.jpg","alt":"图1","width":1000,"height":1000},{"id":"m2","kind":"image","src":"https://cdn.example.invalid/2.jpg","alt":"图2","width":1000,"height":1000}]}'
      });
      const driver = new MemoryKeyValueDriver();
      const api = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const prefs = new DevicePreferencesStore(driver);
      const cache = new ReadingCacheStore(driver);

      const store = new WorkPageStateStore(api, prefs, cache);
      await store.openCatalog('cat-wp-1', '寒食帖');
      expect(store.detail?.title).assertEqual('寒食帖');
      expect(mock.recordedRequests.length).assertEqual(1);

      // Warm revisit hits LRU cache with zero network calls (HP3).
      await store.openCatalog('cat-wp-1', '寒食帖');
      expect(mock.recordedRequests.length).assertEqual(1);

      // HP4: fitted viewer stays on non-full rendition; zoom > 1.15x promotes to full.
      expect(store.selectMediaRendition(ZOOM_TEST_MEDIA, 1080)?.isFullOriginal).assertFalse();
      store.updateZoomScale(2.2);
      expect(store.selectMediaRendition(ZOOM_TEST_MEDIA, 1080)?.isFullOriginal).assertTrue();

      // Local guest favorite persistence.
      expect(store.toggleGuestFavorite()).assertTrue();
      expect(prefs.isGuestFavorite('catalog:cat-wp-1')).assertTrue();

      // Chrome toggle & index jump clamp.
      store.toggleChrome();
      expect(store.chromeVisible).assertFalse();
      store.jumpToMedia(99);
      expect(store.currentMediaIndex).assertEqual(1);
    });
  });
}
