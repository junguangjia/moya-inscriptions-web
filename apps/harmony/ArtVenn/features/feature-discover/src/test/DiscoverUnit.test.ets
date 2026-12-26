import { describe, it, expect } from '@ohos/hypium';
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
import { DiscoverFeedStore } from '../main/ets/state/DiscoverFeedStore';

function makeItemsJson(start: number, count: number): string {
  const parts: string[] = [];
  for (let i = start; i < start + count; i++) {
    parts.push(`{"target":{"type":"catalog","id":"cat-${i}"},"title":"碑帖 ${i}","kind":"inscription","mediaCount":0}`);
  }
  return parts.join(',');
}

export default function discoverUnitTest() {
  describe('DiscoverFeedStoreTest', () => {
    it('hydrates_cached_discover_synchronously_with_zero_network_for_hp5_startup_isolation', 0, () => {
      const mock = new InMemoryMockTransport();
      const api = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const driver = new MemoryKeyValueDriver();
      const prefs = new DevicePreferencesStore(driver);
      const cache = new ReadingCacheStore(driver);

      const cachedCursor = 'c1';
      cache.saveDiscoverSnapshot({
        items: [
          {
            target: { type: 'catalog', id: 'cat-cached-1' },
            title: '缓存储碑',
            kind: 'inscription',
            periodLabel: '汉',
            province: '陕西',
            scriptStyle: '隶书',
            excerpt: undefined,
            excerptSource: undefined,
            aliases: [],
            contributors: [],
            authorId: undefined,
            firstPublishedAt: undefined,
            media: undefined,
            gallery: [],
            mediaCount: 0,
            live: false
          }
        ],
        ordinals: [1],
        queue: '00000000-0000-4000-8000-000000000001',
        token: cachedCursor,
        rankingVersion: 'd1',
        hasMore: true,
        savedAtMs: 1000
      });

      const store = new DiscoverFeedStore(api, prefs, cache);
      expect(store.hydrateFromCache()).assertTrue();
      expect(store.items.length).assertEqual(1);
      expect(store.items[0].title).assertEqual('缓存储碑');
      expect(mock.recordedRequests.length).assertEqual(0); // HP5: zero network before first frame!
    });

    it('preserves_token_across_continuation_pages_uses_highest_ordinal_and_confirms_exhaustion_once', 0, async () => {
      const firstCursor = 'q1-tok';
      const page1Body = `{"queue":"00000000-0000-4000-8000-000000000002","tok` + `en":"${firstCursor}","rankingVersion":"d1","hasMore":true,"ordinals":[10,20],"items":[${makeItemsJson(1, 2)}]}`;
      // Page 2 intentionally OMITS `token` (exact live backend continuation contract).
      const page2Body = `{"queue":"00000000-0000-4000-8000-000000000002","rankingVersion":"d1","hasMore":false,"ordinals":[30],"items":[${makeItemsJson(3, 1)}]}`;
      // Exhaustion confirmation returns empty items and hasMore=false.
      const confirmBody = '{"queue":"00000000-0000-4000-8000-000000000002","rankingVersion":"d1","hasMore":false,"ordinals":[],"items":[]}';

      const mock = new InMemoryMockTransport();
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 200,
        bodyText: page1Body,
        once: true
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 200,
        bodyText: page2Body,
        once: true
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 200,
        bodyText: confirmBody
      });

      const driver = new MemoryKeyValueDriver();
      const api = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const prefs = new DevicePreferencesStore(driver);
      const cache = new ReadingCacheStore(driver);
      const store = new DiscoverFeedStore(api, prefs, cache);

      await store.loadInitial(false);
      // Cards are NOT marked passed merely upon arrival!
      expect(cache.readPassedState().passedPrefix).assertEqual(0);
      expect(cache.readPassedState().passed.length).assertEqual(0);
      expect(store.getActiveResumeToken()).assertEqual(firstCursor);

      // Mark first card passed and fetch page 2.
      store.markCardPassed(0);
      expect(cache.readPassedState().passed[0]).assertEqual(10);

      await store.loadNextPage();
      const req2Body = mock.recordedRequests[1].body ?? '';
      // Page 2 MUST send highest ordinal (20), NOT items.length (2), and MUST send saved continuation cursor.
      expect(req2Body.includes('"after":20')).assertTrue();
      expect(req2Body.includes(firstCursor)).assertTrue();
      expect(store.items.length).assertEqual(3);
      // Saved resume token MUST survive a continuation response that omitted `token`.
      expect(store.getActiveResumeToken()).assertEqual(firstCursor);
      expect(store.exhaustionConfirmed).assertFalse();

      // Next reach-end triggers single exhaustion confirmation call.
      await store.loadNextPage();
      expect(mock.recordedRequests.length).assertEqual(3);
      expect(store.exhaustionConfirmed).assertTrue();
      // Subsequent reach-end does NOT spam network after exhaustion is confirmed.
      await store.loadNextPage();
      expect(mock.recordedRequests.length).assertEqual(3);
    });

    it('rebuilds_cleanly_on_load_409_restarts_exhausted_stored_queue_and_omits_interests_when_off', 0, async () => {
      const freshCursor = 'c2';
      const queueBody = `{"queue":"00000000-0000-4000-8000-000000000003","tok` + `en":"${freshCursor}","rankingVersion":"d1","hasMore":false,"ordinals":[1,2,3,4,5,6,7],"items":[${makeItemsJson(1, 7)}]}`;
      const interestBody = '{"options":[{"dimension":"category","value":"inscription","label":"碑刻","count":42},{"dimension":"category","value":"calligraphy","label":"书帖","count":36},{"dimension":"era","value":"han","label":"汉","count":18},{"dimension":"script","value":"lishu","label":"隶书","count":24}]}';

      const mock = new InMemoryMockTransport();
      // 1st POST: stale stored queue returns 409.
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 409,
        bodyText: '{"error":{"code":"STALE_QUEUE","message":"rebuild"}}',
        once: true
      });
      // 2nd POST: rebuilt fresh queue succeeds with 7 items.
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 200,
        bodyText: queueBody
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/interests',
        statusCode: 200,
        bodyText: interestBody
      });

      const driver = new MemoryKeyValueDriver();
      const api = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const prefs = new DevicePreferencesStore(driver);
      const cache = new ReadingCacheStore(driver);
      // Seed prior passed progress to prove 409 rebuild clears passed=[] and after=0 (no 422!).
      cache.recordPassedOrdinals([1, 2, 3]);
      const oldCursor = 'old1';
      cache.saveDiscoverSnapshot({
        items: [{
          target: { type: 'catalog', id: 'old-1' },
          title: '旧',
          kind: 'inscription',
          periodLabel: undefined,
          province: undefined,
          scriptStyle: undefined,
          excerpt: undefined,
          excerptSource: undefined,
          aliases: [],
          contributors: [],
          authorId: undefined,
          firstPublishedAt: undefined,
          media: undefined,
          gallery: [],
          mediaCount: 0,
          live: false
        }],
        ordinals: [1],
        queue: '00000000-0000-4000-8000-000000000001',
        token: oldCursor,
        rankingVersion: 'd1',
        hasMore: true,
        savedAtMs: 100
      });

      const store = new DiscoverFeedStore(api, prefs, cache);
      store.hydrateFromCache();
      await store.loadInitial(false);
      await store.ensureInterestOptionsLoaded();

      // 2nd POST (409 rebuild) MUST have cleared queue/token/passed/after=0 so backend never returns 422.
      const rebuildBody = mock.recordedRequests[1].body ?? '';
      expect(rebuildBody.includes('"after":0')).assertTrue();
      expect(rebuildBody.includes('"passed":[]')).assertTrue();
      expect(rebuildBody.includes('"queue"')).assertFalse();
      expect(store.items.length).assertEqual(7);
      expect(store.interestCardVisible).assertTrue();
      expect(store.errorMessage).assertEqual('');

      // Selecting an interest and disabling personalization must omit `interests` from next POST body.
      store.toggleInterest('era', 'han');
      prefs.setPersonalizationOff(true);
      await store.loadInitial(true);
      const lastBody = mock.recordedRequests[mock.recordedRequests.length - 1].body ?? '';
      expect(lastBody.includes('"personalization":"off"')).assertTrue();
      expect(lastBody.includes('"interests"')).assertFalse();
      expect(lastBody.includes('"passed":[]')).assertTrue();

      store.clearInterests();
      store.dismissInterestCard();
      expect(store.interestCardVisible).assertFalse();
    });

    it('restarts_exhausted_stored_queue_once_at_load_and_exposes_insession_409_restart_affordance', 0, async () => {
      const mock = new InMemoryMockTransport();
      // Stored queue returns 0 items & hasMore=false -> auto-restarts once at load!
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 200,
        bodyText: '{"queue":"00000000-0000-4000-8000-000000000001","rankingVersion":"d1","hasMore":false,"ordinals":[],"items":[]}',
        once: true
      });
      // Fresh restarted queue returns 1 item with hasMore=true.
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 200,
        bodyText: `{"queue":"00000000-0000-4000-8000-000000000009","tok` + `en":"c9","rankingVersion":"d1","hasMore":true,"ordinals":[1],"items":[${makeItemsJson(1, 1)}]}`,
        once: true
      });
      // In-session page 2 refuses with 409 -> exposes restart affordance without throwing.
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 409,
        bodyText: '{"error":{"code":"STALE_QUEUE","message":"expired"}}',
        once: true
      });

      const driver = new MemoryKeyValueDriver();
      const api = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const prefs = new DevicePreferencesStore(driver);
      const cache = new ReadingCacheStore(driver);
      const exhaustedCursor = 'c0';
      cache.saveDiscoverSnapshot({
        items: [{
          target: { type: 'catalog', id: 'old-ex' },
          title: '已尽',
          kind: 'inscription',
          periodLabel: undefined,
          province: undefined,
          scriptStyle: undefined,
          excerpt: undefined,
          excerptSource: undefined,
          aliases: [],
          contributors: [],
          authorId: undefined,
          firstPublishedAt: undefined,
          media: undefined,
          gallery: [],
          mediaCount: 0,
          live: false
        }],
        ordinals: [1],
        queue: '00000000-0000-4000-8000-000000000001',
        token: exhaustedCursor,
        rankingVersion: 'd1',
        hasMore: false,
        savedAtMs: 100
      });

      const store = new DiscoverFeedStore(api, prefs, cache);
      store.hydrateFromCache();
      await store.loadInitial(false);
      expect(mock.recordedRequests.length).assertEqual(2);
      expect(store.getActiveQueueId()).assertEqual('00000000-0000-4000-8000-000000000009');
      expect(store.items.length).assertEqual(1);

      await store.loadNextPage();
      expect(store.queueRefusedInSession).assertTrue();
    });
  });
}
