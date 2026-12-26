import { describe, it, expect } from '@ohos/hypium';
import { CatalogMediaItem, SessionCredential } from '@artvenn/core-model';
import {
  CommunityAuthProfileClient,
  DEFAULT_DEV_NETWORK_CONFIG,
  InMemoryMockTransport,
  PublicApiClient,
  TimelineEditorialClient
} from '@artvenn/core-network';
import {
  DevicePreferencesStore,
  MemoryKeyValueDriver,
  ReadingCacheStore
} from '@artvenn/core-storage';
import { WorkPageStateStore } from '../main/ets/state/WorkPageStateStore';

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

    it('reads_published_work_and_applies_optimistic_like_and_favorite_with_rollback', 0, async () => {
      const mock = new InMemoryMockTransport();
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/works/work-1',
        statusCode: 200,
        bodyText: '{"id":"work-1","authorId":"user-a","authorName":"书生","authorStudioName":"半山堂","title":"临圣教序","text":"秋夜试笔","available":true,"canEdit":false,"version":1,"firstPublishedAt":"2026-12-22T00:00:00Z","authorship":{"kind":"copy_practice","originalAuthor":"王羲之","referenceTitle":"怀仁集圣教序"},"media":[{"id":"wm1","kind":"image","src":"https://cdn.example.invalid/w1.jpg","width":1200,"height":1600}]}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/content/work/work-1/state',
        statusCode: 200,
        bodyText: '{"liked":false,"favorite":false,"likeCount":3,"favoriteCount":1,"commentCount":2}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/content/like',
        statusCode: 200,
        bodyText: '{"saved":true}'
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/content/favorite',
        statusCode: 503,
        bodyText: '{"error":{"code":"UNAVAILABLE","message":"busy"}}'
      });

      const sess = new SessionCredential('user-viewer', 'sess-w1');
      const driver = new MemoryKeyValueDriver();
      const api = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);
      const community = new CommunityAuthProfileClient(DEFAULT_DEV_NETWORK_CONFIG, mock, () => sess);
      const store = new WorkPageStateStore(
        api,
        new DevicePreferencesStore(driver),
        new ReadingCacheStore(driver),
        community,
        () => true
      );

      await store.openWork('work-1', '临圣教序');
      expect(store.publishedWork?.authorName).assertEqual('书生');
      expect(store.publishedWork?.authorship?.kind).assertEqual('copy_practice');
      expect(store.likeCount).assertEqual(3);
      expect(store.commentCount).assertEqual(2);

      expect(await store.toggleLike()).assertTrue();
      expect(store.liked).assertTrue();
      expect(store.likeCount).assertEqual(4);

      // Failed favorite mutation rolls back cleanly.
      expect(await store.toggleFavorite()).assertFalse();
      expect(store.favorited).assertFalse();
      expect(store.favoriteCount).assertEqual(1);
    });

    it('loads_content_timeline_entry_and_activates_bounded_1024px_deep_zoom_tiles', 0, async () => {
      const mock = new InMemoryMockTransport();
      const origin = DEFAULT_DEV_NETWORK_CONFIG.backendOrigin;
      mock.registerRoute({
        method: 'GET',
        urlPrefix: `${origin}/v1/catalog/cat-dz-1/media/m-dz/zoom-blocks`,
        statusCode: 200,
        bodyText: '{"width":2048,"height":2048,"edge":1024,"overlap":2,"srcs":["https://cdn.example.invalid/dz/0.webp","https://cdn.example.invalid/dz/1.webp","https://cdn.example.invalid/dz/2.webp","https://cdn.example.invalid/dz/3.webp"]}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: `${origin}/v1/catalog/cat-dz-1`,
        statusCode: 200,
        bodyText: '{"id":"cat-dz-1","kind":"inscription","title":"九成宫醴泉铭","media":[{"id":"m-dz","kind":"image","src":"https://cdn.example.invalid/jcg.jpg","alt":"九成宫","width":2048,"height":2048,"zoom":{"width":2048,"height":2048}}]}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: `${origin}/v1/community/content/catalog/cat-dz-1/timeline-entry`,
        statusCode: 200,
        bodyText: '{"entry":{"id":"tang-jcg","title":"九成宫醴泉铭","fullTitle":"唐九成宫醴泉铭"}}'
      });

      const driver = new MemoryKeyValueDriver();
      const api = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const tlClient = new TimelineEditorialClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const store = new WorkPageStateStore(
        api,
        new DevicePreferencesStore(driver),
        new ReadingCacheStore(driver),
        undefined,
        () => false,
        tlClient
      );

      await store.openCatalog('cat-dz-1', '九成宫醴泉铭');
      // Wait one microtask tick for content timeline entry resolution
      await Promise.resolve();
      expect(store.contentTimelineEntry?.id).assertEqual('tang-jcg');
      expect(store.deepZoomActive).assertFalse();

      // Zoom past 1.8x triggers 1024px zoom-block manifest load & tile activation
      store.updateStageMetrics(390, 640);
      expect(store.effectiveMaxZoom()).assertEqual(40);
      store.updateZoomScale(2.4);
      expect(await store.ensureDeepZoomBlocksLoaded('cat-dz-1', 'm-dz')).assertTrue();
      expect(store.deepZoomActive).assertTrue();
      expect(store.visibleZoomTiles.length > 0 && store.visibleZoomTiles.length <= 4).assertTrue();

      // Zooming out cancels active tile slots so re-zooming never deadlocks!
      const staleTile = store.visibleZoomTiles[0];
      store.updateZoomScale(1.0);
      expect(store.deepZoomActive).assertFalse();
      store.onDeepZoomTileFailed(staleTile);
      store.onDeepZoomTileFailed(staleTile);
      store.onDeepZoomTileFailed(staleTile);
      expect(store.deepZoomBrokenForSession).assertFalse();

      // Re-zooming admits fresh tiles cleanly, and 3 real active tile failures trip session breaker
      store.updateZoomScale(2.4);
      expect(store.deepZoomActive).assertTrue();
      expect(store.visibleZoomTiles.length > 0).assertTrue();
      const firstTile = store.visibleZoomTiles[0];
      store.onDeepZoomTileFailed(firstTile);
      store.onDeepZoomTileFailed(firstTile);
      expect(store.deepZoomBrokenForSession).assertFalse();
      store.onDeepZoomTileFailed(firstTile);
      expect(store.deepZoomBrokenForSession).assertTrue();
      expect(store.deepZoomActive).assertFalse();
      expect(store.visibleZoomTiles.length).assertEqual(0);
    });
  });
}
