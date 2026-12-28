import { describe, it, expect } from '@ohos/hypium';
import { CatalogDetail, countDiscoverInterests } from '@artvenn/core-model';
import {
  DevicePreferencesStore,
  MemoryCredentialVault,
  MemoryKeyValueDriver,
  MultiAccountSessionStore,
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

      // Folding sparse passed list exceeding 200 entries into passedPrefix
      const sparseNums: number[] = [];
      for (let n = 20; n < 240; n += 2) {
        sparseNums.push(n);
      }
      for (let n = 241; n < 480; n += 2) {
        sparseNums.push(n);
      }
      const bounded = cache.recordPassedOrdinals(sparseNums);
      expect(bounded.passed.length <= 200).assertTrue();
      expect(bounded.passedPrefix > 6).assertTrue();

      // Account-scoped cache clearing removes Discover snapshot and passed state
      cache.clearAllAccountScopedCaches();
      expect(cache.readDiscoverSnapshot()).assertUndefined();
      expect(cache.readPassedState().passedPrefix).assertEqual(0);
    });

    it('manages_three_vaulted_accounts_with_epoch_isolation_and_reauth_state', 0, () => {
      const vault = new MemoryCredentialVault();
      const store = new MultiAccountSessionStore(new MemoryKeyValueDriver(), vault);

      for (let i = 1; i <= 3; i++) {
        const res = store.upsertSignedInSession({
          credentialValue: `opaque-sess-${i}`,
          expiresAt: '2027-01-01T00:00:00Z',
          profile: { id: `user-${i}`, handle: `h_${i}`, displayName: `名 ${i}`, studioName: undefined }
        });
        expect(res.ok).assertTrue();
      }
      expect(store.listAccounts().length).assertEqual(3);
      expect(vault.size()).assertEqual(3);

      const fourth = store.upsertSignedInSession({
        credentialValue: 'opaque-sess-4',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: 'user-4', handle: 'h_4', displayName: '名 4', studioName: undefined }
      });
      expect(fourth.ok).assertFalse();
      expect(fourth.reason).assertEqual('limit_reached');

      const epoch1 = store.currentEpoch();
      expect(store.switchAccount('user-1')).assertTrue();
      expect(store.currentEpoch() > epoch1).assertTrue();
      expect(store.activeSessionCredential()?.accountId).assertEqual('user-1');

      store.markReauthRequired('user-1');
      expect(store.activeAccountSlot()?.status).assertEqual('reauth_required');
      expect(store.activeSessionCredential()).assertUndefined();

      store.removeAccount('user-1');
      // Removing the active account returns to guest (undefined), never auto-switching to user-2!
      expect(store.activeAccountId()).assertUndefined();
      expect(store.listAccounts().length).assertEqual(2);

      // Pending sign-out retains vaulted secret until confirmed.
      store.switchAccount('user-2');
      store.markPendingSignOut('user-2');
      expect(store.activeAccountId()).assertUndefined();
      expect(store.listPendingSignOutAccountIds().length).assertEqual(1);
      expect(store.readSessionCredential('user-2') !== undefined).assertTrue();
      store.confirmPendingSignOut('user-2');
      expect(store.listPendingSignOutAccountIds().length).assertEqual(0);
      expect(store.readSessionCredential('user-2')).assertUndefined();

      store.switchAccount('user-3');
      store.enterGuestMode();
      expect(store.activeAccountId()).assertUndefined();
      expect(store.listAccounts().length).assertEqual(1);

      store.clearAllAccounts();
      expect(store.listAccounts().length).assertEqual(0);
      expect(vault.size()).assertEqual(0);
    });

    it('isolates_pending_sign_out_credential_across_resign_in_and_reconciles_missing_vault_entries', 0, () => {
      const vault = new MemoryCredentialVault();
      const kv = new MemoryKeyValueDriver();
      const store = new MultiAccountSessionStore(kv, vault);

      const first = store.upsertSignedInSession({
        credentialValue: 'old-opaque-sess-1',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: 'user-re', handle: 'h_re', displayName: '重登测试', studioName: undefined }
      });
      expect(first.ok).assertTrue();

      store.markPendingSignOut('user-re');
      expect((store.readPendingSignOutCredential('user-re')?.authorizationHeaderValue() ?? '').endsWith('old-opaque-sess-1')).assertTrue();

      // Re-signing into the SAME account before pending sign-out confirmation must keep BOTH isolated!
      const second = store.upsertSignedInSession({
        credentialValue: 'new-opaque-sess-2',
        expiresAt: '2027-02-01T00:00:00Z',
        profile: { id: 'user-re', handle: 'h_re', displayName: '重登测试', studioName: undefined }
      });
      expect(second.ok).assertTrue();
      expect((store.activeSessionCredential()?.authorizationHeaderValue() ?? '').endsWith('new-opaque-sess-2')).assertTrue();
      expect((store.readPendingSignOutCredential('user-re')?.authorizationHeaderValue() ?? '').endsWith('old-opaque-sess-1')).assertTrue();

      // Confirming the old pending sign-out deletes ONLY the old pending secret, never the new live session!
      store.confirmPendingSignOut('user-re');
      expect(store.readPendingSignOutCredential('user-re')).assertUndefined();
      expect((store.activeSessionCredential()?.authorizationHeaderValue() ?? '').endsWith('new-opaque-sess-2')).assertTrue();

      // If the underlying vault entry vanishes (e.g. restore/wipe), reconcile marks slot reauth_required!
      vault.deleteSecret('artvenn_acct_sess_user-re');
      const degraded = store.reconcileActiveSlotsWithVault();
      expect(degraded).assertTrue();
      expect(store.activeSessionCredential()).assertUndefined();
      expect(store.activeAccountSlot()?.status).assertEqual('reauth_required');
    });
  });
}
