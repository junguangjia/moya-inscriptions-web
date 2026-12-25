import { AppStorageV2 } from '@kit.ArkUI';
import {
  AppDeepLinkRoute,
  DiscoverItem,
  parseAppDeepLink
} from '@artvenn/core-model';
import {
  DEFAULT_DEV_NETWORK_CONFIG,
  HttpTransport,
  NetworkConfig,
  PublicApiClient,
  RcpHttpTransport
} from '@artvenn/core-network';
import {
  DevicePreferencesStore,
  FeedLayoutPreference,
  KeyValueDriver,
  MemoryKeyValueDriver,
  ReadingCacheStore,
  ThemePreference
} from '@artvenn/core-storage';
import {
  QaScenarioId,
  isQaEnabledForEnvironment
} from '@artvenn/feature-qa';
import { DiscoverFeedStore } from '@artvenn/feature-discover';
import { CatalogBrowseStore } from '@artvenn/feature-catalog';
import { WorkPageSheetMode, WorkPageStateStore } from '@artvenn/feature-workpage';
import { BreakpointName, sanitizeDimensionVp } from '../adaptive/LayoutMetrics';

export type PrimaryTabId = 'discover' | 'news' | 'catalog' | 'timeline' | 'me';
export type DiscussionSubTab = 'news' | 'threads' | 'articles';

export const APP_SHELL_STORAGE_KEY: string = 'artvenn_harmony_shell_state_v1';

/**
 * Root AppStorageV2 shell controller (HM01–HM06, HM15, HP5):
 * - Preserves active tab, WorkPage state, preferences, and window geometry
 *   continuously across rotation, split-screen, and foldable transitions.
 * - First frame runs strictly synchronous cache/preference hydration with
 *   ZERO network requests and ZERO QA fixture creation (HP5).
 */
@ObservedV2
export class AppShellState {
  @Trace activeTab: PrimaryTabId = 'discover';
  @Trace discussionSubTab: DiscussionSubTab = 'news';
  @Trace windowWidthVp: number = 390;
  @Trace windowHeightVp: number = 844;
  @Trace systemWidthBreakpoint: BreakpointName = 'sm';
  @Trace foldPosture: string = 'non-foldable';
  @Trace systemIsDark: boolean = false;

  @Trace themePreference: ThemePreference = 'light';
  @Trace feedLayout: FeedLayoutPreference = 'calligraphy';
  @Trace personalizationOff: boolean = false;
  @Trace guestFavoriteKeys: string[] = [];
  @Trace qaScenario: QaScenarioId = 'live_backend';

  @Trace workPageOpen: boolean = false;
  @Trace settingsSheetOpen: boolean = false;
  @Trace statusBanner: string = '';

  readonly config: NetworkConfig;
  readonly api: PublicApiClient;
  readonly prefs: DevicePreferencesStore;
  readonly cache: ReadingCacheStore;
  readonly discoverStore: DiscoverFeedStore;
  readonly catalogStore: CatalogBrowseStore;
  readonly workPageStore: WorkPageStateStore;

  private postFirstFrameStarted: boolean = false;
  private catalogLoadedOnce: boolean = false;

  constructor(
    config: NetworkConfig = DEFAULT_DEV_NETWORK_CONFIG,
    driver: KeyValueDriver = new MemoryKeyValueDriver(),
    transport: HttpTransport = new RcpHttpTransport()
  ) {
    this.config = config;
    this.api = new PublicApiClient(config, transport);
    this.prefs = new DevicePreferencesStore(driver);
    this.cache = new ReadingCacheStore(driver);
    this.discoverStore = new DiscoverFeedStore(this.api, this.prefs, this.cache);
    this.catalogStore = new CatalogBrowseStore(this.api);
    this.workPageStore = new WorkPageStateStore(this.api, this.prefs, this.cache);

    // HP5 synchronous cold-start hydration (zero network, zero HUKS, zero QA).
    this.hydrateFirstFrame();
  }

  hydrateFirstFrame(): void {
    this.themePreference = this.prefs.getTheme();
    this.feedLayout = this.prefs.getFeedLayout();
    this.personalizationOff = this.prefs.isPersonalizationOff();
    this.guestFavoriteKeys = this.prefs.getGuestFavorites();
    this.discoverStore.hydrateFromCache();
  }

  /** Called strictly AFTER the first frame appears (HP5). */
  onPostFirstFrameAppear(): void {
    if (this.postFirstFrameStarted) {
      return;
    }
    this.postFirstFrameStarted = true;
    this.discoverStore.loadInitial(false);
    this.discoverStore.ensureInterestOptionsLoaded();
  }

  isEffectiveDark(): boolean {
    if (this.themePreference === 'dark') {
      return true;
    }
    if (this.themePreference === 'light') {
      return false;
    }
    return this.systemIsDark;
  }

  isHalfFolded(): boolean {
    return this.foldPosture === 'half-folded';
  }

  selectTab(tab: PrimaryTabId): void {
    this.activeTab = tab;
    if (tab === 'catalog' && !this.catalogLoadedOnce) {
      this.catalogLoadedOnce = true;
      this.catalogStore.loadCatalog(true);
    } else if (tab === 'me') {
      this.guestFavoriteKeys = this.prefs.getGuestFavorites();
    }
  }

  setTheme(theme: ThemePreference): void {
    this.themePreference = theme;
    this.prefs.setTheme(theme);
  }

  setFeedLayout(layout: FeedLayoutPreference): void {
    this.feedLayout = layout;
    this.prefs.setFeedLayout(layout);
  }

  toggleFeedLayout(): void {
    this.setFeedLayout(this.feedLayout === 'calligraphy' ? 'normal' : 'calligraphy');
  }

  openSettings(): void {
    this.settingsSheetOpen = true;
    this.discoverStore.ensureInterestOptionsLoaded();
  }

  setPersonalizationOff(off: boolean): void {
    this.personalizationOff = off;
    this.prefs.setPersonalizationOff(off);
    this.discoverStore.loadInitial(true);
  }

  toggleDiscoverInterestAndRefresh(dimension: 'category' | 'era' | 'script', value: string): void {
    this.discoverStore.toggleInterest(dimension, value);
    if (!this.personalizationOff) {
      this.discoverStore.loadInitial(true);
    }
  }

  clearDiscoverInterests(): void {
    this.discoverStore.clearInterests();
    this.discoverStore.loadInitial(true);
  }

  dismissStatusBanner(): void {
    this.statusBanner = '';
  }

  applyQaScenario(scenario: QaScenarioId): void {
    if (!isQaEnabledForEnvironment(this.config.environment)) {
      return;
    }
    this.qaScenario = scenario;
    this.discoverStore.setQaScenario(scenario);
    this.catalogStore.setQaScenario(scenario);
    this.discoverStore.loadInitial(true);
    if (this.catalogLoadedOnce || this.activeTab === 'catalog') {
      this.catalogLoadedOnce = true;
      this.catalogStore.loadCatalog(true);
    }
  }

  openDiscoverItem(item: DiscoverItem, openColophon: boolean): void {
    if (item.target.type === 'catalog') {
      const sheet: WorkPageSheetMode = openColophon ? 'colophon' : 'none';
      this.openCatalogWorkPage(item.target.id, item.title, sheet);
      return;
    }
    // Work posts open in WorkPage detail flow once H2/H4 work endpoints land.
    this.statusBanner = '个人作品页将在 H2 完整开放。';
  }

  openCatalogWorkPage(
    catalogId: string,
    titleHint: string = '',
    initialSheet: WorkPageSheetMode = 'none',
    initialMediaId: string | undefined = undefined
  ): void {
    this.workPageOpen = true;
    this.workPageStore.openCatalog(catalogId, titleHint, initialSheet, initialMediaId);
  }

  closeWorkPage(): void {
    this.workPageOpen = false;
    this.guestFavoriteKeys = this.prefs.getGuestFavorites();
  }

  handleDeepLink(rawUrl: string): AppDeepLinkRoute {
    const route: AppDeepLinkRoute = parseAppDeepLink(rawUrl);
    switch (route.kind) {
      case 'discover':
        this.workPageOpen = false;
        this.selectTab('discover');
        break;
      case 'catalog_all':
        this.workPageOpen = false;
        this.selectTab('catalog');
        this.catalogStore.selectTab('all');
        break;
      case 'catalog_inscriptions':
        this.workPageOpen = false;
        this.selectTab('catalog');
        this.catalogStore.selectTab('inscription');
        break;
      case 'catalog_calligraphy':
        this.workPageOpen = false;
        this.selectTab('catalog');
        this.catalogStore.selectTab('calligraphy');
        break;
      case 'catalog_detail':
        if (route.targetId !== undefined) {
          this.openCatalogWorkPage(route.targetId, '', 'none', route.mediaId);
        }
        break;
      case 'work_detail':
        this.workPageOpen = false;
        this.statusBanner = '个人作品页将在 H2 完整开放。';
        break;
      case 'settings':
        this.workPageOpen = false;
        this.openSettings();
        break;
      case 'search':
        this.workPageOpen = false;
        this.selectTab('catalog');
        this.catalogStore.searchOpen = true;
        if (route.searchQuery !== undefined && route.searchQuery.length > 0) {
          this.catalogStore.updateSearchInput(route.searchQuery);
          this.catalogStore.submitSearch();
        }
        break;
      case 'timeline':
        this.workPageOpen = false;
        this.selectTab('timeline');
        break;
      case 'news':
        this.workPageOpen = false;
        this.discussionSubTab = 'news';
        this.selectTab('news');
        break;
      case 'threads':
        this.workPageOpen = false;
        this.discussionSubTab = 'threads';
        this.selectTab('news');
        break;
      case 'articles':
        this.workPageOpen = false;
        this.discussionSubTab = 'articles';
        this.selectTab('news');
        break;
      case 'profile':
        this.workPageOpen = false;
        this.selectTab('me');
        break;
      default:
        break;
    }
    return route;
  }

  updateWindowGeometry(widthVp: number, heightVp: number, bp: BreakpointName): void {
    const nextW = sanitizeDimensionVp(widthVp);
    const nextH = sanitizeDimensionVp(heightVp);
    if (nextW > 0) {
      this.windowWidthVp = nextW;
    }
    if (nextH > 0) {
      this.windowHeightVp = nextH;
    }
    this.systemWidthBreakpoint = bp;
  }

  updateFoldPosture(posture: string): void {
    this.foldPosture = posture;
  }

  close(): void {
    this.api.close();
  }
}

let activeDriver: KeyValueDriver = new MemoryKeyValueDriver();

export function configureAppShellStorageDriver(driver: KeyValueDriver): void {
  activeDriver = driver;
}

export function connectAppShellState(): AppShellState {
  const connected = AppStorageV2.connect(
    AppShellState,
    APP_SHELL_STORAGE_KEY,
    () => new AppShellState(DEFAULT_DEV_NETWORK_CONFIG, activeDriver, new RcpHttpTransport())
  );
  return connected !== undefined
    ? connected
    : new AppShellState(DEFAULT_DEV_NETWORK_CONFIG, activeDriver, new RcpHttpTransport());
}
