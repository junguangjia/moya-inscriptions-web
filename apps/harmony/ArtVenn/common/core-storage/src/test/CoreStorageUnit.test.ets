import { describe, it, expect } from '@ohos/hypium';
import { CatalogDetail, countDiscoverInterests } from '@artvenn/core-model';
import {
  DevicePreferencesStore,
  MemoryKeyValueDriver,
  ReadingCacheStore
} from '../../Index';

function makeDetail(id: string): CatalogDetail {
  return {
    id,
    kind: 'inscription',
    title: `碑刻 ${id}`,
    aliases: [],
    contributors: [],
    periodLabel: undefined,
    dynasty: '汉',
    dateText: undefined,
    province: '陕西',
    prefecture: undefined,
    county: undefined,
    currentLocation: undefined,
    currentCustodian: undefined,
    scriptStyle: '隶书',
    summary: undefined,
    description: undefined,
    transcription: undefined,
    historicalContext: undefined,
    scholarlyResearch: undefined,
    sourceCitations: [],
    representativeMedia: undefined,
    media: []
  };
}

export default function coreStorageUnitTest() {
  describe('CoreStorageUnitTest', () => {
    it('defaults_theme_to_light_and_layout_to_calligraphy_and_caps_interests_at_12', 0, () => {
      const driver = new MemoryKeyValueDriver();
      const prefs = new DevicePreferencesStore(driver);

      expect(prefs.getTheme()).assertEqual('light');
      expect(prefs.getFeedLayout()).assertEqual('calligraphy');

      prefs.setTheme('dark');
      prefs.setFeedLayout('normal');
      expect(prefs.getTheme()).assertEqual('dark');
      expect(prefs.getFeedLayout()).assertEqual('normal');

      for (let i = 1; i <= 15; i++) {
        prefs.toggleDiscoverInterest('script', `style_${i}`);
      }
      expect(countDiscoverInterests(prefs.getDiscoverInterests())).assertEqual(12);

      // Toggling an existing selection removes it.
      prefs.toggleDiscoverInterest('script', 'style_1');
      expect(countDiscoverInterests(prefs.getDiscoverInterests())).assertEqual(11);
    });

    it('persists_guest_favorites_on_device_and_toggles_cleanly', 0, () => {
      const prefs = new DevicePreferencesStore(new MemoryKeyValueDriver());
      expect(prefs.isGuestFavorite('catalog:cat-1')).assertFalse();
      expect(prefs.toggleGuestFavorite('catalog:cat-1')).assertTrue();
      expect(prefs.isGuestFavorite('catalog:cat-1')).assertTrue();
      expect(prefs.getGuestFavorites().length).assertEqual(1);
      expect(prefs.toggleGuestFavorite('catalog:cat-1')).assertFalse();
      expect(prefs.getGuestFavorites().length).assertEqual(0);
    });

    it('merges_passed_ordinals_monotonically_and_bounds_detail_lru_to_60', 0, () => {
      const cache = new ReadingCacheStore(new MemoryKeyValueDriver());
      expect(cache.readDiscoverSnapshot()).assertUndefined();

      cache.recordPassedOrdinals([3, 1, 2]);
      const firstState = cache.readPassedState();
      expect(firstState.passedPrefix).assertEqual(3);
      expect(firstState.passed.length).assertEqual(0);

      const sparseState = cache.recordPassedOrdinals([5, 6]);
      expect(sparseState.passedPrefix).assertEqual(3);
      expect(sparseState.passed.length).assertEqual(2);
      expect(sparseState.passed[0]).assertEqual(5);

      const foldedState = cache.recordPassedOrdinals([4]);
      expect(foldedState.passedPrefix).assertEqual(6);
      expect(foldedState.passed.length).assertEqual(0);

      for (let i = 1; i <= 65; i++) {
        cache.putCatalogDetail(makeDetail(`cat-${i}`));
      }
      expect(cache.detailCacheSize()).assertEqual(60);
      expect(cache.getCatalogDetail('cat-1')).assertUndefined();
      expect(cache.getCatalogDetail('cat-65')?.title).assertEqual('碑刻 cat-65');

      cache.saveScrollAnchor('discover', 420);
      expect(cache.readScrollAnchor('discover')).assertEqual(420);
    });
  });
}
