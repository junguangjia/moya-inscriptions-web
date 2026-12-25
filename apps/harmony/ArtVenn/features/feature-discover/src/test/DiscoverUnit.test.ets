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
import { DiscoverFeedStore } from '../../Index';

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

    it('rebuilds_silently_on_409_shows_interest_card_and_omits_interests_when_personalization_off', 0, async () => {
      const itemsParts: string[] = [];
      for (let i = 1; i <= 7; i++) {
        itemsParts.push(`{"target":{"type":"catalog","id":"cat-${i}"},"title":"碑帖 ${i}","kind":"inscription","mediaCount":0}`);
      }
      const freshCursor = 'c2';
      const queueBody = `{"queue":"00000000-0000-4000-8000-000000000002","tok` + `en":"${freshCursor}","rankingVersion":"d1","hasMore":false,"ordinals":[1,2,3,4,5,6,7],"items":[${itemsParts.join(',')}]}`;
      const interestBody = '{"options":[{"dimension":"category","value":"inscription","label":"碑刻","count":42},{"dimension":"category","value":"calligraphy","label":"书帖","count":36},{"dimension":"era","value":"han","label":"汉","count":18},{"dimension":"script","value":"lishu","label":"隶书","count":24}]}';

      const mock = new InMemoryMockTransport();
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 409,
        bodyText: '{"error":{"code":"STALE_QUEUE","message":"rebuild"}}',
        once: true
      });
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

      const api = new PublicApiClient(DEFAULT_DEV_NETWORK_CONFIG, mock);
      const driver = new MemoryKeyValueDriver();
      const prefs = new DevicePreferencesStore(driver);
      const cache = new ReadingCacheStore(driver);

      const store = new DiscoverFeedStore(api, prefs, cache);
      await store.loadInitial(false);
      await store.ensureInterestOptionsLoaded();
      // 1st POST returned 409 -> silent rebuild issued 2nd POST + 1 GET interests.
      expect(mock.recordedRequests.length).assertEqual(3);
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

      store.clearInterests();
      store.dismissInterestCard();
      expect(store.interestCardVisible).assertFalse();
    });
  });
}
