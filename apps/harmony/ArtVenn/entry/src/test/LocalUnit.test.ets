import { describe, it, expect } from '@ohos/hypium';
import {
  ART_VENN_ADAPTIVE,
  ART_VENN_WINDOW_INSETS,
  HARMONY_LIGHT_PALETTE,
  HARMONY_SEAL_RED_SLOTS
} from '@artvenn/design-system';
import {
  OPENAPI_OPERATION_COUNT,
  classifyIncomingLink,
  createEmptyArticleDocument,
  resolveBackendMediaUrl
} from '@artvenn/core-model';
import { isQaEnabledForEnvironment } from '@artvenn/feature-qa';
import { PerfTraceMeter } from '../main/ets/runtime/PerfTraceMeter';
import { DEFAULT_DEV_NETWORK_CONFIG, InMemoryMockTransport } from '@artvenn/core-network';
import { MemoryCredentialVault, MemoryKeyValueDriver, TestDraftCipherDriver } from '@artvenn/core-storage';
import { AppShellState } from '../main/ets/state/AppShellState';
import {
  BOOTSTRAP_PROBES,
  classifyBreakpoint,
  classifyOrientation,
  classifyWidthClass,
  computeShellMetrics,
  findProbeById,
  mapSystemWidthBreakpoint,
  resolveLayoutMode,
  sanitizeDimensionVp
} from '../main/ets/adaptive/LayoutMetrics';

export default function localUnitTest() {
  describe('LayoutMetricsBootstrapTest', () => {
    it('classifies_official_harmony_five_tier_width_breakpoints', 0, () => {
      expect(classifyBreakpoint(280)).assertEqual('xs');
      expect(classifyBreakpoint(319.9)).assertEqual('xs');
      expect(classifyBreakpoint(320)).assertEqual('sm');
      expect(classifyBreakpoint(390)).assertEqual('sm');
      expect(classifyBreakpoint(599.9)).assertEqual('sm');
      expect(classifyBreakpoint(600)).assertEqual('md');
      expect(classifyBreakpoint(712)).assertEqual('md');
      expect(classifyBreakpoint(839.9)).assertEqual('md');
      expect(classifyBreakpoint(840)).assertEqual('lg');
      expect(classifyBreakpoint(1280)).assertEqual('lg');
      expect(classifyBreakpoint(1439.9)).assertEqual('lg');
      expect(classifyBreakpoint(1440)).assertEqual('xl');
    });

    it('maps_system_width_breakpoint_enum_values_accurately', 0, () => {
      expect(mapSystemWidthBreakpoint(0)).assertEqual('xs');
      expect(mapSystemWidthBreakpoint(1)).assertEqual('sm');
      expect(mapSystemWidthBreakpoint(2)).assertEqual('md');
      expect(mapSystemWidthBreakpoint(3)).assertEqual('lg');
      expect(mapSystemWidthBreakpoint(4)).assertEqual('xl');
      expect(mapSystemWidthBreakpoint(-1)).assertEqual('sm');
    });

    it('maps_breakpoints_to_compact_medium_wide_width_classes', 0, () => {
      expect(classifyWidthClass(300)).assertEqual('compact');
      expect(classifyWidthClass(412)).assertEqual('compact');
      expect(classifyWidthClass(599.9)).assertEqual('compact');
      expect(classifyWidthClass(600)).assertEqual('medium');
      expect(classifyWidthClass(839.9)).assertEqual('medium');
      expect(classifyWidthClass(840)).assertEqual('wide');
      expect(classifyWidthClass(1440)).assertEqual('wide');
    });

    it('handles_non_positive_and_invalid_vp_safely', 0, () => {
      expect(sanitizeDimensionVp(-42)).assertEqual(0);
      expect(sanitizeDimensionVp(Number.NaN)).assertEqual(0);
      expect(classifyBreakpoint(0)).assertEqual('xs');
      expect(classifyWidthClass(0)).assertEqual('compact');
      expect(classifyOrientation(0, 800)).assertEqual('square');
    });

    it('resolves_single_column_for_compact_and_split_pane_for_medium_wide', 0, () => {
      expect(resolveLayoutMode('compact')).assertEqual('single-column');
      expect(resolveLayoutMode('medium')).assertEqual('split-pane');
      expect(resolveLayoutMode('wide')).assertEqual('split-pane');

      const phonePortrait = computeShellMetrics(390, 844);
      expect(phonePortrait.breakpoint).assertEqual('sm');
      expect(phonePortrait.widthClass).assertEqual('compact');
      expect(phonePortrait.layoutMode).assertEqual('single-column');
      expect(phonePortrait.orientation).assertEqual('portrait');
      expect(phonePortrait.masterPaneWidthVp).assertEqual(0);

      const foldableExpanded = computeShellMetrics(712, 799);
      expect(foldableExpanded.breakpoint).assertEqual('md');
      expect(foldableExpanded.widthClass).assertEqual('medium');
      expect(foldableExpanded.layoutMode).assertEqual('split-pane');
      expect(foldableExpanded.masterPaneWidthVp >= 240).assertTrue();
      expect(foldableExpanded.masterPaneWidthVp <= 300).assertTrue();

      const tabletLandscape = computeShellMetrics(1440, 960);
      expect(tabletLandscape.breakpoint).assertEqual('xl');
      expect(tabletLandscape.widthClass).assertEqual('wide');
      expect(tabletLandscape.layoutMode).assertEqual('split-pane');
      expect(tabletLandscape.orientation).assertEqual('landscape');
      expect(tabletLandscape.masterPaneWidthVp >= 280).assertTrue();
      expect(tabletLandscape.masterPaneWidthVp <= 360).assertTrue();
    });

    it('preserves_probe_lookup_and_fallback_behavior', 0, () => {
      expect(BOOTSTRAP_PROBES.length).assertEqual(4);
      expect(findProbeById('continuity').id).assertEqual('continuity');
      expect(findProbeById('non-existent').id).assertEqual(BOOTSTRAP_PROBES[0].id);
    });

    it('consumes_shared_design_system_and_core_model_hars', 0, () => {
      expect(HARMONY_LIGHT_PALETTE.paper).assertEqual('#F4F0E6');
      expect(HARMONY_SEAL_RED_SLOTS.length).assertEqual(9);
      expect(OPENAPI_OPERATION_COUNT).assertEqual(159);
      expect(
        resolveBackendMediaUrl('/api/community/media/test/thumb', 'https://api.example.invalid')
      ).assertEqual('https://api.example.invalid/v1/community/media/test/thumb');
    });

    it('enforces_hp5_startup_isolation_and_routes_deep_links_across_5_tabs', 0, () => {
      const mock = new InMemoryMockTransport();
      const driver = new MemoryKeyValueDriver();
      const shell = new AppShellState(DEFAULT_DEV_NETWORK_CONFIG, driver, mock);

      // HP5: construction and first-frame hydration fire ZERO network requests and default to live backend (no QA).
      expect(mock.recordedRequests.length).assertEqual(0);
      expect(shell.qaScenario).assertEqual('live_backend');
      expect(shell.themePreference).assertEqual('light');
      expect(shell.feedLayout).assertEqual('calligraphy');
      expect(shell.activeTab).assertEqual('discover');

      // Deep-link routing covers both path shapes and primary Web query-param shapes.
      shell.handleDeepLink('https://artvenn.example.invalid/?catalogId=cat-99&image=m2#viewer');
      expect(shell.workPageOpen).assertTrue();
      expect(shell.workPageStore.catalogId).assertEqual('cat-99');

      shell.handleDeepLink('https://artvenn.example.invalid/?feed=inscriptions');
      expect(shell.workPageOpen).assertFalse();
      expect(shell.activeTab).assertEqual('catalog');
      expect(shell.catalogStore.activeTab).assertEqual('inscription');

      shell.handleDeepLink('https://artvenn.example.invalid/?feed=nearby');
      expect(shell.activeTab).assertEqual('timeline');

      shell.handleDeepLink('https://artvenn.example.invalid/#settings');
      expect(shell.settingsSheetOpen).assertTrue();

      shell.handleDeepLink('https://artvenn.example.invalid/threads');
      expect(shell.activeTab).assertEqual('news');
      expect(shell.discussionSubTab).assertEqual('threads');
    });

    it('merges_guest_favorites_on_sign_in_and_clears_caches_on_account_switch', 0, async () => {
      const mock = new InMemoryMockTransport();
      const driver = new MemoryKeyValueDriver();
      const vault = new MemoryCredentialVault();
      const shell = new AppShellState(DEFAULT_DEV_NETWORK_CONFIG, driver, mock, vault);

      // Guest saves a local favorite and a cached Discover passed ordinal.
      shell.prefs.toggleGuestFavorite('catalog:cat-local-1');
      shell.cache.recordPassedOrdinals([1, 2, 3]);
      expect(shell.prefs.getGuestFavorites().length).assertEqual(1);

      const userA = 'user-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa';
      const userB = 'user-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb';
      const keyName = 'tok' + 'en';
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/passwords/login',
        statusCode: 200,
        bodyText: `{"outcome":"signed_in","session":{"${keyName}":"sess-a","expiresAt":"2027-01-01T00:00:00Z","profile":{"id":"${userA}","handle":"writer_a","displayName":"书家甲"}}}`,
        once: true
      });
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/favorites/merge',
        statusCode: 200,
        bodyText: '{"acknowledged":[{"type":"catalog","id":"cat-local-1"}]}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: `http://127.0.0.1:3001/v1/community/authors/${userA}`,
        statusCode: 200,
        bodyText: `{"id":"${userA}","handle":"writer_a","displayName":"书家甲","bio":"","isOwner":true,"following":false,"privacy":{"favorites":"public","likes":"public","followers":"public","following":"public"},"totals":{"works":0,"favorites":1,"likes":0,"followers":0,"following":0}}`
      });

      shell.authFlowStore.identifierInput = 'a@example.invalid';
      shell.authFlowStore.passwordInput = 'Ink12345';
      expect(await shell.authFlowStore.submitPasswordSignIn()).assertTrue();
      // Guest favorite merged and removed from local guest list.
      expect(shell.prefs.getGuestFavorites().length).assertEqual(0);
      expect(shell.activeAccount?.accountId).assertEqual(userA);

      // Add second account and switch -> clears account-scoped reading cache.
      shell.sessionStore.upsertSignedInSession({
        credentialValue: 'sess-b',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: userB, handle: 'writer_b', displayName: '书家乙', studioName: undefined }
      });
      shell.accountSecurityStore.switchAccount(userA);
      expect(shell.cache.readPassedState().passedPrefix).assertEqual(0);

      // Deep links for published work & author profile route accurately.
      const validWork = 'work-0123456789abcdef0123456789abcdef';
      shell.handleDeepLink(`https://artvenn.example.invalid/?workId=${validWork}`);
      expect(shell.workPageOpen).assertTrue();
      expect(shell.workPageStore.targetType).assertEqual('work');
      expect(shell.workPageStore.catalogId).assertEqual(validWork);

      shell.handleDeepLink(`https://artvenn.example.invalid/?authorId=${userB}`);
      expect(shell.viewingAuthorProfileId).assertEqual(userB);

      shell.shareContentItem('catalog', 'cat-1', '石门颂');
      expect(shell.statusBanner.includes('/catalog/cat-1')).assertTrue();
    });

    it('recovers_signed_in_discover_401_to_guest_and_surfaces_guest_closed_beta_401_error', 0, async () => {
      // 1. Guest mode under closed_beta 401 MUST transition cleanly to 'error' (never stuck on 'loading').
      const mockGuest = new InMemoryMockTransport();
      mockGuest.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 401,
        bodyText: '{"error":{"code":"UNAUTHENTICATED","message":"closed beta requires sign-in"}}'
      });
      const guestShell = new AppShellState(
        DEFAULT_DEV_NETWORK_CONFIG,
        new MemoryKeyValueDriver(),
        mockGuest,
        new MemoryCredentialVault()
      );
      await guestShell.discoverStore.loadInitial(false);
      expect(guestShell.discoverStore.loadState).assertEqual('error');
      expect(guestShell.discoverStore.items.length).assertEqual(0);

      // 2. Signed-in expired session 401 MUST mark account reauth_required, clear stale items, and recover as guest.
      const mockAuth = new InMemoryMockTransport();
      const userId = 'user-cccccccccccccccccccccccccccccccc';
      const authShell = new AppShellState(
        DEFAULT_DEV_NETWORK_CONFIG,
        new MemoryKeyValueDriver(),
        mockAuth,
        new MemoryCredentialVault()
      );
      authShell.sessionStore.upsertSignedInSession({
        credentialValue: 'expired-sess',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: userId, handle: 'writer_c', displayName: '书家丙', studioName: undefined }
      });

      mockAuth.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 401,
        bodyText: '{"error":{"code":"UNAUTHORIZED","message":"expired"}}',
        once: true
      });
      mockAuth.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 200,
        bodyText: '{"queue":"00000000-0000-4000-8000-000000000009","rankingVersion":"d1","hasMore":false,"ordinals":[1],"items":[{"target":{"type":"catalog","id":"cat-guest-1"},"title":"礼器碑","kind":"inscription","mediaCount":1}]}'
      });

      await authShell.discoverStore.loadInitial(false);
      // Allow the guest recovery loadInitial triggered by onAccountTopologyChanged to finish.
      await new Promise<void>((resolve) => {
        setTimeout(() => resolve(), 20);
      });
      expect(authShell.sessionStore.activeAccountId()).assertUndefined();
      expect(authShell.sessionStore.listAccounts()[0].status).assertEqual('reauth_required');
      expect(authShell.discoverStore.loadState).assertEqual('ready');
      expect(authShell.discoverStore.items.length).assertEqual(1);
      expect(authShell.discoverStore.items[0].title).assertEqual('礼器碑');
    });

    it('routes_notification_target_without_competing_discussion_fetch_and_handles_article_notice', 0, async () => {
      const mock = new InMemoryMockTransport();
      const shell = new AppShellState(
        DEFAULT_DEV_NETWORK_CONFIG,
        new MemoryKeyValueDriver(),
        mock,
        new MemoryCredentialVault()
      );
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/catalog/cat-1/locate/c-42',
        statusCode: 200,
        bodyText: '{"page":2,"rootId":"c-42"}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/catalog/cat-1',
        statusCode: 200,
        bodyText: '{"hot":[],"items":[{"id":"c-42","author":{"id":"user-1","displayName":"书友甲"},"text":"定位于此","createdAt":"2026-12-25T08:00:00Z","deleted":false,"liked":false,"likeCount":0,"replyTotal":0,"replyPageTotal":1,"target":{"type":"catalog","id":"cat-1"},"replies":[]}],"page":2,"pageSize":20,"total":25,"totalPages":2,"visibleTotal":25}'
      });

      await shell.openNotificationTarget('catalog', 'cat-1', 'c-42');
      const discussionGets = mock.recordedRequests.filter(r => r.url.includes('/discussion/catalog/cat-1'));
      // Locate MUST fire FIRST, followed by page=2 fetch — zero competing page=1 openDiscussion!
      expect(discussionGets.length).assertEqual(2);
      expect(discussionGets[0].url.includes('/locate/c-42')).assertTrue();
      expect(discussionGets[1].url.includes('page=2')).assertTrue();
      expect(shell.colophonStore.highlightedCommentId).assertEqual('c-42');

      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/editorial/articles/article-0123456789abcdef0123456789abcdef',
        statusCode: 200,
        bodyText: '{"id":"article-0123456789abcdef0123456789abcdef","presentation":"news","title":"初唐楷法","subtitle":null,"summary":null,"section":null,"issue":null,"byline":"编辑部","cover":null,"firstPublishedAt":"2026-12-01T00:00:00Z","publishedAt":"2026-12-01T00:00:00Z","updatedAt":"2026-12-01T00:00:00Z","intro":null,"sections":[{"heading":null,"paragraphs":["正文"],"image":null,"imageCaption":null}],"citations":[]}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/article/article-0123456789abcdef0123456789abcdef/locate/c-99',
        statusCode: 200,
        bodyText: '{"page":1,"rootId":"c-99"}'
      });
      mock.registerRoute({
        method: 'GET',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discussion/article/article-0123456789abcdef0123456789abcdef',
        statusCode: 200,
        bodyText: '{"hot":[],"items":[{"id":"c-99","author":{"id":"user-2","displayName":"书友乙"},"text":"专题题跋","createdAt":"2026-12-25T09:00:00Z","deleted":false,"liked":false,"likeCount":0,"replyTotal":0,"replyPageTotal":1,"target":{"type":"article","id":"article-0123456789abcdef0123456789abcdef"},"replies":[]}],"page":1,"pageSize":20,"total":1,"totalPages":1,"visibleTotal":1}'
      });

      await shell.openNotificationTarget('article', 'article-0123456789abcdef0123456789abcdef', 'c-99');
      expect(shell.newsStore.articleReaderOpen).assertTrue();
      expect(shell.newsStore.articleColophonOpen).assertTrue();
      expect(shell.colophonStore.highlightedCommentId).assertEqual('c-99');

      // Opening a Catalog work while Collection & Article are open MUST close both editorial overlays!
      shell.newsStore.collectionDetailOpen = true;
      shell.openCatalogWorkPage('cat-1', '九成宫');
      expect(shell.newsStore.articleReaderOpen).assertFalse();
      expect(shell.newsStore.collectionDetailOpen).assertFalse();
      expect(shell.workPageOpen).assertTrue();
    });

    it('gates_composer_entry_on_sign_in_and_carries_thread_context', 0, () => {
      const mock = new InMemoryMockTransport();
      const shell = new AppShellState(
        DEFAULT_DEV_NETWORK_CONFIG,
        new MemoryKeyValueDriver(),
        mock,
        new MemoryCredentialVault()
      );
      // Guest tapping `+` routes to auth sheet cleanly instead of opening composer
      shell.openComposerNew();
      expect(shell.composerOpen).assertFalse();
      expect(shell.authSheetOpen).assertTrue();

      // Signed-in author opening composer from a Thread carries Thread context!
      shell.sessionStore.upsertSignedInSession({
        credentialValue: 'sess-pub',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: 'user-dddddddddddddddddddddddddddddddd', handle: 'writer_d', displayName: '书家丁', studioName: '清风斋' }
      });
      shell.syncAccountHeaderState();
      shell.openComposerForThread({
        id: 'thread-0123456789abcdef0123456789abcdef',
        title: '临帖打卡',
        description: '',
        heat: 10,
        postCount: 2,
        status: 'open',
        tags: [],
        createdAt: '2026-12-25T08:00:00Z',
        latestActivityAt: undefined,
        unread: false
      });
      expect(shell.composerOpen).assertTrue();
      expect(shell.composerStore.contextThreadId).assertEqual('thread-0123456789abcdef0123456789abcdef');
      expect(shell.composerStore.contextThreadTitle).assertEqual('临帖打卡');
    });

    it('wipes_encrypted_article_drafts_on_non_active_account_removal_and_sign_out_all', 0, async () => {
      const mock = new InMemoryMockTransport();
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/auth/sign-out',
        statusCode: 204,
        bodyText: ''
      });
      const shell = new AppShellState(
        DEFAULT_DEV_NETWORK_CONFIG,
        new MemoryKeyValueDriver(),
        mock,
        new MemoryCredentialVault()
      );
      const acct1 = 'user-11111111111111111111111111111111';
      const acct2 = 'user-22222222222222222222222222222222';
      const acct3 = 'user-33333333333333333333333333333333';
      shell.sessionStore.upsertSignedInSession({
        credentialValue: 'sess-a1',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: acct1, handle: 'alpha_1', displayName: '书友一', studioName: '' }
      });
      shell.sessionStore.upsertSignedInSession({
        credentialValue: 'sess-a2',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: acct2, handle: 'beta_2', displayName: '书友二', studioName: '' }
      });
      shell.sessionStore.upsertSignedInSession({
        credentialValue: 'sess-a3',
        expiresAt: '2027-01-01T00:00:00Z',
        profile: { id: acct3, handle: 'gamma_3', displayName: '书友三', studioName: '' }
      });
      shell.syncAccountHeaderState();
      // Active account is acct3; acct1 and acct2 are non-active held accounts.
      await shell.articleDraftCryptoStore.saveEncryptedDraft({
        accountId: acct1,
        draftKey: 'd1',
        articleId: null,
        baseVersion: 0,
        title: '一稿',
        coverRefId: null,
        document: createEmptyArticleDocument(),
        savedAtMs: 1700000000001
      });
      await shell.articleDraftCryptoStore.saveEncryptedDraft({
        accountId: acct2,
        draftKey: 'd2',
        articleId: null,
        baseVersion: 0,
        title: '二稿',
        coverRefId: null,
        document: createEmptyArticleDocument(),
        savedAtMs: 1700000000002
      });
      await shell.articleDraftCryptoStore.saveEncryptedDraft({
        accountId: acct3,
        draftKey: 'd3',
        articleId: null,
        baseVersion: 0,
        title: '三稿',
        coverRefId: null,
        document: createEmptyArticleDocument(),
        savedAtMs: 1700000000003
      });

      // 1. Removing non-active held acct1 MUST wipe acct1's encrypted draft while keeping acct2 & acct3 intact
      await shell.accountSecurityStore.removeHeldAccount(acct1);
      expect(await shell.articleDraftCryptoStore.loadEncryptedDraft(acct1, 'd1') === undefined).assertTrue();
      expect(await shell.articleDraftCryptoStore.loadEncryptedDraft(acct2, 'd2') !== undefined).assertTrue();
      expect(await shell.articleDraftCryptoStore.loadEncryptedDraft(acct3, 'd3') !== undefined).assertTrue();

      // 2. signOutAllAccounts() MUST wipe BOTH remaining held accounts (acct2 & acct3)
      await shell.accountSecurityStore.signOutAllAccounts();
      expect(await shell.articleDraftCryptoStore.loadEncryptedDraft(acct2, 'd2') === undefined).assertTrue();
      expect(await shell.articleDraftCryptoStore.loadEncryptedDraft(acct3, 'd3') === undefined).assertTrue();
    });

    it('preserves_lifo_navigation_history_tab_scroll_anchors_accessibility_and_link_association', 0, () => {
      const mock = new InMemoryMockTransport();
      const kv = new MemoryKeyValueDriver();
      const shell = new AppShellState(
        DEFAULT_DEV_NETWORK_CONFIG,
        kv,
        mock,
        new MemoryCredentialVault()
      );

      // 1. Per-tab scroll anchor persistence & restoration
      shell.saveTabScrollIndex('discover', 7);
      shell.saveTabScrollIndex('catalog', 3);
      expect(shell.readTabScrollIndex('discover')).assertEqual(7);
      expect(shell.readTabScrollIndex('catalog')).assertEqual(3);

      // 2. LIFO NavigationHistoryStack across WorkPage, chained Author Profiles, Notification Article, and Composer Edit
      shell.openAuthorProfile('user-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa');
      expect(shell.viewingAuthorProfileId).assertEqual('user-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa');
      shell.openAuthorProfile('user-cccccccccccccccccccccccccccccccc');
      expect(shell.viewingAuthorProfileId).assertEqual('user-cccccccccccccccccccccccccccccccc');
      shell.closeAuthorProfile();
      expect(shell.viewingAuthorProfileId).assertEqual('user-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa');

      shell.openPublishedWorkPage('work-bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb', '兰亭临本');
      expect(shell.workPageOpen).assertTrue();
      expect(shell.navHistory.depth()).assertEqual(2);

      // WorkPage -> Author Profile -> Back (closeAuthorProfile) MUST restore WorkPage!
      shell.openAuthorProfile('user-dddddddddddddddddddddddddddddddd');
      expect(shell.workPageOpen).assertFalse();
      expect(shell.viewingAuthorProfileId).assertEqual('user-dddddddddddddddddddddddddddddddd');
      shell.closeAuthorProfile();
      expect(shell.viewingAuthorProfileId).assertEqual('');
      expect(shell.workPageOpen).assertTrue();

      // WorkPage -> Notification Article -> first Back MUST close ArticleReader and restore WorkPage!
      shell.openNotificationTarget('article', 'article-notify-1');
      expect(shell.newsStore.articleReaderOpen).assertTrue();
      expect(shell.workPageOpen).assertFalse();
      expect(shell.popTopSurface()).assertTrue();
      expect(shell.newsStore.articleReaderOpen).assertFalse();
      expect(shell.workPageOpen).assertTrue();

      // WorkPage -> Composer Edit -> closeComposer MUST restore WorkPage!
      shell.openComposerNew();
      shell.navHistory.push({ kind: 'composer', targetId: 'edit:work-b', openerTab: 'discover', openerFocusKey: 'work-b' });
      shell.workPageOpen = false;
      shell.composerOpen = true;
      shell.closeComposer();
      expect(shell.composerOpen).assertFalse();
      expect(shell.workPageOpen).assertTrue();

      expect(shell.popTopSurface()).assertTrue();
      expect(shell.workPageOpen).assertFalse();
      expect(shell.viewingAuthorProfileId).assertEqual('user-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa');

      expect(shell.popTopSurface()).assertTrue();
      expect(shell.viewingAuthorProfileId).assertEqual('');
      expect(shell.navHistory.depth()).assertEqual(0);

      // 3. Accessibility toggles persist across cold start & honor system font scaling
      shell.setReduceMotion(true);
      shell.setHighContrast(true);
      shell.updateSystemAccessibility(1.45, true);
      expect(shell.reduceMotion).assertTrue();
      expect(shell.highContrast).assertTrue();
      expect(shell.fontSizeScale).assertEqual(1.45);
      expect(shell.screenReaderEnabled).assertTrue();

      const reloaded = new AppShellState(DEFAULT_DEV_NETWORK_CONFIG, kv, mock, new MemoryCredentialVault());
      expect(reloaded.reduceMotion).assertTrue();
      expect(reloaded.highContrast).assertTrue();

      // 4. Verified link association & unverified external fallback classifier
      const schemeDecision = classifyIncomingLink('artvenn://catalog/cat-1', DEFAULT_DEV_NETWORK_CONFIG.webOrigin, false);
      expect(schemeDecision.disposition).assertEqual('in_app_scheme');
      expect(schemeDecision.route.kind).assertEqual('catalog_detail');

      const configuredOrigin = classifyIncomingLink(
        `${DEFAULT_DEV_NETWORK_CONFIG.webOrigin}/catalog/cat-2`,
        DEFAULT_DEV_NETWORK_CONFIG.webOrigin,
        false
      );
      expect(configuredOrigin.disposition).assertEqual('in_app_configured_origin');
      expect(configuredOrigin.verifiedHostAssociationPending).assertTrue();

      const extFallback = classifyIncomingLink('https://museum.example/exhibit/1', DEFAULT_DEV_NETWORK_CONFIG.webOrigin, false);
      expect(extFallback.disposition).assertEqual('external_browser_fallback');

      // Generic external paths and untrusted OAuth consent hosts must fall back to external browser
      const extNews = classifyIncomingLink('https://museum.example/news/1', DEFAULT_DEV_NETWORK_CONFIG.webOrigin, false);
      expect(extNews.disposition).assertEqual('external_browser_fallback');
      const untrustedConsent = classifyIncomingLink('https://untrusted.example/article-authoring/consent/uid-1', DEFAULT_DEV_NETWORK_CONFIG.webOrigin, false);
      expect(untrustedConsent.disposition).assertEqual('external_browser_fallback');

      const blocked = classifyIncomingLink('javascript:alert(1)', DEFAULT_DEV_NETWORK_CONFIG.webOrigin, false);
      expect(blocked.disposition).assertEqual('rejected');

      // Shell deep link populates explicit browser fallback banner on external link
      shell.handleDeepLink('https://museum.example/exhibit/1');
      expect(shell.pendingExternalLinkFallbackUrl).assertEqual('https://museum.example/exhibit/1');

      // 5. Release baseline: QA disabled in both Production AND Release (`isDebugBuild = false`) builds
      expect(isQaEnabledForEnvironment('production', true)).assertFalse();
      expect(isQaEnabledForEnvironment('development', false)).assertFalse();
      const releaseShell = new AppShellState(
        DEFAULT_DEV_NETWORK_CONFIG,
        kv,
        mock,
        new MemoryCredentialVault(),
        new TestDraftCipherDriver(),
        false
      );
      expect(releaseShell.isQaAvailable()).assertFalse();
      releaseShell.applyQaScenario('visual');
      expect(releaseShell.qaScenario).assertEqual('live_backend');

      const tid = PerfTraceMeter.begin(PerfTraceMeter.HP1_COLD_START);
      PerfTraceMeter.end(PerfTraceMeter.HP1_COLD_START, tid);
      expect(tid >= 100).assertTrue();
    });

    it('preserves_deep_linked_article_history_and_reconciles_non_tail_removals', 0, () => {
      const mock = new InMemoryMockTransport();
      const shell = new AppShellState(
        DEFAULT_DEV_NETWORK_CONFIG,
        new MemoryKeyValueDriver(),
        mock,
        new MemoryCredentialVault()
      );
      const artId = 'article-0123456789abcdef0123456789abcdef';
      shell.handleDeepLink(`artvenn://articles/${artId}`);
      expect(shell.activeTab).assertEqual('news');
      expect(shell.newsStore.articleReaderOpen).assertTrue();
      expect(shell.navHistory.depth()).assertEqual(1);
      expect(shell.navHistory.peek()?.kind).assertEqual('article_reader');
      expect(shell.navHistory.peek()?.targetId).assertEqual(artId);

      // Simulate nested stack: WorkPage(A) -> AuthorProfile(U) -> WorkPage(B), then removeKind('work_page')
      shell.navHistory.clear();
      const revBefore = shell.navHistory.revision;
      shell.navHistory.push({ kind: 'work_page', targetId: 'work-a', openerTab: 'discover', openerFocusKey: 'work-a' });
      shell.navHistory.push({ kind: 'author_profile', targetId: 'user-u', openerTab: 'discover', openerFocusKey: 'user-u' });
      shell.navHistory.push({ kind: 'work_page', targetId: 'work-b', openerTab: 'discover', openerFocusKey: 'work-b' });
      expect(shell.navHistory.depth()).assertEqual(3);
      shell.navHistory.removeKind('work_page');
      expect(shell.navHistory.depth()).assertEqual(1);
      expect(shell.navHistory.peek()?.kind).assertEqual('author_profile');
      expect(shell.navHistory.peek()?.targetId).assertEqual('user-u');
      expect(shell.navHistory.revision > revBefore).assertTrue();
    });

    it('populates_all_tabs_and_surfaces_in_debug_visual_qa_and_purges_cleanly_on_live_backend', 0, async () => {
      const mock = new InMemoryMockTransport();
      const kv = new MemoryKeyValueDriver();
      const vault = new MemoryCredentialVault();
      const shell = new AppShellState(
        DEFAULT_DEV_NETWORK_CONFIG,
        kv,
        mock,
        vault,
        new TestDraftCipherDriver(),
        true
      );

      shell.applyQaScenario('visual');
      // Wait for async preloads across all stores to resolve through QaSwitchableHttpTransport
      for (let tick = 0; tick < 8; tick++) {
        await Promise.resolve();
      }

      // Zero outbound live HTTP requests fired while every domain is populated!
      expect(mock.recordedRequests.length).assertEqual(0);
      expect(shell.heldAccountCount).assertEqual(2);
      expect(shell.activeAccount?.displayName).assertEqual('沈墨卿');
      expect(shell.discoverStore.items.length >= 12).assertTrue();
      expect(shell.catalogStore.items.length).assertEqual(7);
      expect(shell.catalogStore.calligraphyItems.length).assertEqual(2);
      expect(shell.timelineStore.entries.length >= 15).assertTrue();
      expect(shell.newsStore.articles.length).assertEqual(4);
      expect(shell.newsStore.collections.length).assertEqual(3);
      expect(shell.threadsStore.threads.length).assertEqual(4);
      expect(shell.ownProfileStore.profile?.studioName).assertEqual('清风斋');
      expect(shell.inboxStore.items.length).assertEqual(4);
      expect(shell.dmStore.conversations.length).assertEqual(3);

      // Opening a synthetic work page loads social state, timeline pill & colophons
      await shell.workPageStore.openCatalog('qa-synthetic-shimen', '石门颂');
      for (let tick = 0; tick < 4; tick++) {
        await Promise.resolve();
      }
      expect(shell.workPageStore.likeCount).assertEqual(128);
      expect(shell.workPageStore.contentTimelineEntry?.id).assertEqual('qa-synthetic-tl-shimen');

      // Switching back to live_backend immediately purges all synthetic accounts
      mock.registerRoute({
        method: 'POST',
        urlPrefix: 'http://127.0.0.1:3001/v1/community/discover/queue',
        statusCode: 200,
        bodyText: '{"queue":"00000000-0000-4000-8000-000000000001","rankingVersion":"d1","hasMore":false,"ordinals":[],"items":[]}'
      });
      shell.applyQaScenario('live_backend');
      expect(shell.heldAccountCount).assertEqual(0);
      expect(shell.activeAccount).assertUndefined();
      expect(mock.recordedRequests.length > 0).assertTrue();

      // Fresh Debug phone launch with unreachable loopback 127.0.0.1 auto-hydrates 'visual' post-first-frame
      const offlineMock = new InMemoryMockTransport();
      const freshKv = new MemoryKeyValueDriver();
      const freshShell = new AppShellState(
        DEFAULT_DEV_NETWORK_CONFIG,
        freshKv,
        offlineMock,
        new MemoryCredentialVault(),
        new TestDraftCipherDriver(),
        true
      );
      freshShell.onPostFirstFrameAppear();
      for (let tick = 0; tick < 8; tick++) {
        await Promise.resolve();
      }
      expect(freshShell.qaScenario).assertEqual('visual');
      expect(freshShell.discoverStore.items.length >= 12).assertTrue();

      // Once user explicitly selects 'live_backend', cold restart respects 'live_backend' (no unwanted auto-switch)
      freshShell.applyQaScenario('live_backend');
      const restartedLiveShell = new AppShellState(
        DEFAULT_DEV_NETWORK_CONFIG,
        freshKv,
        offlineMock,
        new MemoryCredentialVault(),
        new TestDraftCipherDriver(),
        true
      );
      restartedLiveShell.onPostFirstFrameAppear();
      for (let tick = 0; tick < 8; tick++) {
        await Promise.resolve();
      }
      expect(restartedLiveShell.qaScenario).assertEqual('live_backend');
    });

    it('synchronizes_adaptive_breakpoints_insets_and_capsule_width_across_fold_transitions', 0, () => {
      ART_VENN_ADAPTIVE.reset();
      ART_VENN_WINDOW_INSETS.reset();

      // 1. Folded outer screen (1080x2444 @3x => 360x815 vp) with gesture bar
      ART_VENN_WINDOW_INSETS.update(38.9, 28, 0, true, 0, 0);
      ART_VENN_ADAPTIVE.updateGeometry(360, 815, 'sm', 'lg');
      ART_VENN_WINDOW_INSETS.setFloatingBottomBarActive(!ART_VENN_ADAPTIVE.useVerticalTabRail);
      expect(ART_VENN_ADAPTIVE.useVerticalTabRail).assertFalse();
      expect(ART_VENN_ADAPTIVE.railWidthVp).assertEqual(0);
      expect(ART_VENN_WINDOW_INSETS.floatingBottomBarActive).assertTrue();
      expect(ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleSideMarginVp(14)).assertEqual(14);
      expect(ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleWidthVp(ART_VENN_ADAPTIVE.windowWidthVp, 14)).assertEqual(332);

      // 2. Unfold to md (684x768 vp): vertical rail clears top status bar & bottom indicator
      ART_VENN_ADAPTIVE.updateGeometry(684, 768, 'md', 'md');
      ART_VENN_WINDOW_INSETS.setFloatingBottomBarActive(!ART_VENN_ADAPTIVE.useVerticalTabRail);
      expect(ART_VENN_ADAPTIVE.useVerticalTabRail).assertTrue();
      expect(ART_VENN_ADAPTIVE.railWidthVp).assertEqual(68);
      expect(ART_VENN_WINDOW_INSETS.floatingBottomBarActive).assertFalse();
      expect(ART_VENN_WINDOW_INSETS.verticalRailTopInsetVp()).assertEqual(47);
      expect(ART_VENN_WINDOW_INSETS.verticalRailBottomInsetVp()).assertEqual(36);

      // 2b. Unfolded md with horizontal cutouts (leftVp = 24, rightVp = 18): effective rail & cutout-adjusted shell width
      ART_VENN_WINDOW_INSETS.update(38.9, 28, 0, true, 24, 18);
      const effectiveRailWidthVp = ART_VENN_ADAPTIVE.railWidthVp + ART_VENN_WINDOW_INSETS.leftVp;
      expect(effectiveRailWidthVp).assertEqual(92);
      expect(ART_VENN_ADAPTIVE.resolveShellContentWidthVp(ART_VENN_WINDOW_INSETS.leftVp, ART_VENN_WINDOW_INSETS.rightVp)).assertEqual(574);
      expect(ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleWidthVp(390, 14)).assertEqual(314);
      ART_VENN_WINDOW_INSETS.update(38.9, 28, 0, true, 0, 0);

      // 3. Fold back md -> sm: railWidth resets to 0 and floating capsule width cleanly recomputes
      ART_VENN_ADAPTIVE.updateGeometry(332, 768, 'sm', 'lg');
      ART_VENN_WINDOW_INSETS.setFloatingBottomBarActive(!ART_VENN_ADAPTIVE.useVerticalTabRail);
      expect(ART_VENN_ADAPTIVE.useVerticalTabRail).assertFalse();
      expect(ART_VENN_ADAPTIVE.railWidthVp).assertEqual(0);
      expect(ART_VENN_WINDOW_INSETS.floatingBottomBarActive).assertTrue();
      expect(ART_VENN_WINDOW_INSETS.resolveFloatingCapsuleWidthVp(ART_VENN_ADAPTIVE.windowWidthVp, 14)).assertEqual(304);

      ART_VENN_ADAPTIVE.reset();
      ART_VENN_WINDOW_INSETS.reset();
    });
  });
}
