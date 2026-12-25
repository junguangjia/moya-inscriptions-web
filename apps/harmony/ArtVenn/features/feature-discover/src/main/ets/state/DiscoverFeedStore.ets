import {
  DiscoverInterestOption,
  DiscoverInterestSelection,
  DiscoverItem,
  DiscoverQueueResponse,
  EMPTY_INTEREST_SELECTION,
  InterestDimension,
  countDiscoverInterests
} from '@artvenn/core-model';
import { PublicApiClient } from '@artvenn/core-network';
import {
  CachedDiscoverSnapshot,
  DevicePreferencesStore,
  ReadingCacheStore
} from '@artvenn/core-storage';
import {
  QaScenarioId,
  buildQaDiscoverItems,
  buildQaInterestOptions,
  isQaEnabledForEnvironment
} from '@artvenn/feature-qa';

export type DiscoverLoadState =
  | 'idle'
  | 'loading'
  | 'ready'
  | 'empty'
  | 'error';

const DISCOVER_PAGE_SIZE: number = 12;
export const INTEREST_CARD_AFTER_INDEX: number = 5;

/**
 * Discover d1 queue state store (HM04 & HP5):
 * - `hydrateFromCache()` reads local cache synchronously for instant cold start
 *   with zero network or QA execution before first frame (HP1/HP5).
 * - Maintains monotonic `passed` prefix, handles HTTP 409 silent queue rebuild,
 *   supports end-of-queue `再看一轮`, and shows the interest card after card 6.
 */
@ObservedV2
export class DiscoverFeedStore {
  @Trace items: DiscoverItem[] = [];
  @Trace ordinals: number[] = [];
  @Trace loadState: DiscoverLoadState = 'idle';
  @Trace loadingMore: boolean = false;
  @Trace refreshing: boolean = false;
  @Trace hasMore: boolean = true;
  @Trace errorMessage: string = '';
  @Trace interestOptions: DiscoverInterestOption[] = [];
  @Trace selectedInterests: DiscoverInterestSelection = EMPTY_INTEREST_SELECTION;
  @Trace interestCardVisible: boolean = false;
  @Trace qaScenario: QaScenarioId = 'live_backend';

  private queueId: string | undefined = undefined;
  private resumeToken: string | undefined = undefined;
  private readonly api: PublicApiClient;
  private readonly prefs: DevicePreferencesStore;
  private readonly cache: ReadingCacheStore;

  constructor(
    api: PublicApiClient,
    prefs: DevicePreferencesStore,
    cache: ReadingCacheStore
  ) {
    this.api = api;
    this.prefs = prefs;
    this.cache = cache;
    this.selectedInterests = prefs.getDiscoverInterests();
  }

  /** Synchronous cache-first startup read (HP5: zero network, zero QA). */
  hydrateFromCache(): boolean {
    const cached: CachedDiscoverSnapshot | undefined = this.cache.readDiscoverSnapshot();
    if (cached === undefined || cached.items.length === 0) {
      return false;
    }
    this.items = cached.items.slice();
    this.ordinals = cached.ordinals.slice();
    this.queueId = cached.queue;
    this.resumeToken = cached.token;
    this.hasMore = cached.hasMore;
    this.loadState = 'ready';
    this.updateInterestCardVisibility();
    return true;
  }

  setQaScenario(scenario: QaScenarioId): void {
    if (!isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.qaScenario = 'live_backend';
      return;
    }
    this.qaScenario = scenario;
  }

  private effectiveInterestsForRequest(): DiscoverInterestSelection | undefined {
    // behavior-discover-recommendation-settings: stop sending interests when personalization is off.
    if (this.prefs.isPersonalizationOff()) {
      return undefined;
    }
    return countDiscoverInterests(this.selectedInterests) > 0 ? this.selectedInterests : undefined;
  }

  private updateInterestCardVisibility(): void {
    // behavior-discover-interest-card: show after card 6 with personalization enabled,
    // >= 4 eligible options, and no prior choice or dismissal.
    this.interestCardVisible =
      !this.prefs.isPersonalizationOff() &&
      !this.prefs.isInterestCardDismissed() &&
      countDiscoverInterests(this.selectedInterests) === 0 &&
      this.interestOptions.length >= 4 &&
      this.items.length > INTEREST_CARD_AFTER_INDEX;
  }

  async loadInitial(forceRefresh: boolean = false): Promise<void> {
    if (this.qaScenario !== 'live_backend' && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.applyQaScenario();
      return;
    }
    if (forceRefresh) {
      this.refreshing = true;
      this.queueId = undefined;
      this.resumeToken = undefined;
    } else if (this.items.length === 0) {
      this.loadState = 'loading';
    }
    this.errorMessage = '';

    const passed = this.cache.readPassedOrdinals();
    const res = await this.api.serveDiscoverQueue({
      after: 0,
      pageSize: DISCOVER_PAGE_SIZE,
      passed,
      queue: this.queueId,
      token: this.resumeToken,
      interests: this.effectiveInterestsForRequest(),
      personalizationOff: this.prefs.isPersonalizationOff()
    });

    this.refreshing = false;
    if (res.statusCode === 409) {
      // Silent 409 stale-queue rebuild once (HM04).
      this.queueId = undefined;
      this.resumeToken = undefined;
      const rebuilt = await this.api.serveDiscoverQueue({
        after: 0,
        pageSize: DISCOVER_PAGE_SIZE,
        passed,
        queue: undefined,
        token: undefined,
        interests: this.effectiveInterestsForRequest(),
        personalizationOff: this.prefs.isPersonalizationOff()
      });
      this.applyQueueResponse(rebuilt.ok, rebuilt.data, rebuilt.errorMessage, false);
      return;
    }

    this.applyQueueResponse(res.ok, res.data, res.errorMessage, false);
  }

  async loadNextPage(): Promise<void> {
    if (this.loadingMore || !this.hasMore || this.loadState !== 'ready') {
      return;
    }
    if (this.qaScenario !== 'live_backend') {
      this.hasMore = false;
      return;
    }
    this.loadingMore = true;
    const passed = this.cache.recordPassedOrdinals(this.ordinals);
    const res = await this.api.serveDiscoverQueue({
      after: this.items.length,
      pageSize: DISCOVER_PAGE_SIZE,
      passed,
      queue: this.queueId,
      token: this.resumeToken,
      interests: this.effectiveInterestsForRequest(),
      personalizationOff: this.prefs.isPersonalizationOff()
    });
    this.loadingMore = false;

    if (res.statusCode === 409) {
      await this.loadInitial(true);
      return;
    }
    this.applyQueueResponse(res.ok, res.data, res.errorMessage, true);
  }

  async restartRound(): Promise<void> {
    this.cache.resetPassedOrdinals();
    this.queueId = undefined;
    this.resumeToken = undefined;
    await this.loadInitial(true);
  }

  async ensureInterestOptionsLoaded(): Promise<void> {
    if (this.interestOptions.length > 0) {
      this.updateInterestCardVisibility();
      return;
    }
    if (this.qaScenario !== 'live_backend' && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.interestOptions = buildQaInterestOptions();
      this.updateInterestCardVisibility();
      return;
    }
    const res = await this.api.getDiscoverInterestOptions();
    if (res.ok && res.data !== undefined) {
      this.interestOptions = res.data;
      this.updateInterestCardVisibility();
    }
  }

  toggleInterest(dimension: InterestDimension, value: string): void {
    this.selectedInterests = this.prefs.toggleDiscoverInterest(dimension, value);
  }

  clearInterests(): void {
    this.prefs.clearDiscoverInterests();
    this.selectedInterests = EMPTY_INTEREST_SELECTION;
    this.updateInterestCardVisibility();
  }

  dismissInterestCard(): void {
    this.prefs.setInterestCardDismissed(true);
    this.interestCardVisible = false;
  }

  private applyQueueResponse(
    ok: boolean,
    data: DiscoverQueueResponse | undefined,
    errorMsg: string | undefined,
    append: boolean
  ): void {
    if (!ok || data === undefined) {
      this.errorMessage = errorMsg ?? '暂时无法载入发现内容，请检查网络后重试。';
      if (this.items.length === 0) {
        this.loadState = 'error';
      }
      return;
    }

    this.queueId = data.queue;
    this.resumeToken = data.token;
    this.hasMore = data.hasMore;
    this.errorMessage = '';

    if (append) {
      const nextItems = this.items.slice();
      for (let i = 0; i < data.items.length; i++) {
        nextItems.push(data.items[i]);
      }
      const nextOrdinals = this.ordinals.slice();
      for (let i = 0; i < data.ordinals.length; i++) {
        nextOrdinals.push(data.ordinals[i]);
      }
      this.items = nextItems;
      this.ordinals = nextOrdinals;
    } else {
      this.items = data.items.slice();
      this.ordinals = data.ordinals.slice();
      this.cache.saveDiscoverSnapshot({
        items: this.items,
        ordinals: this.ordinals,
        queue: data.queue,
        token: data.token,
        rankingVersion: data.rankingVersion,
        hasMore: data.hasMore,
        savedAtMs: Date.now()
      });
    }

    if (data.ordinals.length > 0) {
      this.cache.recordPassedOrdinals(data.ordinals);
    }
    this.loadState = this.items.length > 0 ? 'ready' : 'empty';
    this.updateInterestCardVisibility();
  }

  private applyQaScenario(): void {
    this.refreshing = false;
    this.loadingMore = false;
    if (this.qaScenario === 'unavailable') {
      this.items = [];
      this.errorMessage = '网络连接不可用，请检查网络后重试。';
      this.loadState = 'error';
      this.hasMore = false;
      return;
    }
    if (this.qaScenario === 'unexpected_error') {
      this.items = [];
      this.errorMessage = '服务暂时异常，请稍后再试。';
      this.loadState = 'error';
      this.hasMore = false;
      return;
    }
    const synthetic = buildQaDiscoverItems(this.qaScenario);
    this.items = synthetic;
    this.ordinals = synthetic.map((_item: DiscoverItem, idx: number) => idx + 1);
    this.hasMore = false;
    this.errorMessage = '';
    this.loadState = synthetic.length > 0 ? 'ready' : 'empty';
    this.interestOptions = buildQaInterestOptions();
    this.updateInterestCardVisibility();
  }
}
