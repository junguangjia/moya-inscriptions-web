import {
  DiscoverInterestOption,
  DiscoverInterestSelection,
  DiscoverItem,
  DiscoverQueueResponse,
  EMPTY_INTEREST_SELECTION,
  InterestDimension,
  PublishedWorkItem,
  countDiscoverInterests
} from '@artvenn/core-model';
import { PublicApiClient } from '@artvenn/core-network';
import {
  CachedDiscoverSnapshot,
  DevicePreferencesStore,
  DiscoverPassedState,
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
 * - Preserves queue continuation token across token-omitting continuation pages.
 * - Enforces backend Zod invariant: new/rebuilt/restarted queues always send
 *   `after: 0`, `passed: []`, and omit `queue`/`token` (never 422).
 * - Marks card ordinals as passed ONLY when cards are passed (`markCardPassed`),
 *   tracking monotonic `passedPrefix` + sparse `passed <= 200`.
 * - Handles 409 silent rebuild at load, in-session 409 restart affordance,
 *   once-at-load restart of an exhausted stored queue, and once-per-round
 *   exhaustion confirmation.
 */
@ObservedV2
export class DiscoverFeedStore {
  @Trace items: DiscoverItem[] = [];
  @Trace ordinals: number[] = [];
  @Trace loadState: DiscoverLoadState = 'idle';
  @Trace loadingMore: boolean = false;
  @Trace refreshing: boolean = false;
  @Trace hasMore: boolean = true;
  @Trace exhaustionConfirmed: boolean = false;
  @Trace queueRefusedInSession: boolean = false;
  @Trace errorMessage: string = '';
  @Trace interestOptions: DiscoverInterestOption[] = [];
  @Trace interestOptionsLoading: boolean = false;
  @Trace interestOptionsError: string = '';
  @Trace selectedInterests: DiscoverInterestSelection = EMPTY_INTEREST_SELECTION;
  @Trace interestCardVisible: boolean = false;
  @Trace qaScenario: QaScenarioId = 'live_backend';

  private queueId: string | undefined = undefined;
  private resumeToken: string | undefined = undefined;
  private readonly api: PublicApiClient;
  private readonly prefs: DevicePreferencesStore;
  private readonly cache: ReadingCacheStore;
  private readonly onSessionUnauthorized: (() => boolean) | undefined;
  private qaCommunityWorksProvider: (() => ReadonlyArray<PublishedWorkItem>) | undefined = undefined;

  constructor(
    api: PublicApiClient,
    prefs: DevicePreferencesStore,
    cache: ReadingCacheStore,
    onSessionUnauthorized?: () => boolean
  ) {
    this.api = api;
    this.prefs = prefs;
    this.cache = cache;
    this.onSessionUnauthorized = onSessionUnauthorized;
    this.selectedInterests = prefs.getDiscoverInterests();
  }

  attachQaCommunityWorksProvider(provider: (() => ReadonlyArray<PublishedWorkItem>) | undefined): void {
    this.qaCommunityWorksProvider = provider;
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

  getActiveQueueId(): string | undefined {
    return this.queueId;
  }

  getActiveResumeToken(): string | undefined {
    return this.resumeToken;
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

  private resetQueueStateForFreshStart(): void {
    this.queueId = undefined;
    this.resumeToken = undefined;
    this.exhaustionConfirmed = false;
    this.queueRefusedInSession = false;
    this.cache.resetPassedOrdinals();
    this.cache.clearDiscoverSnapshot();
  }

  /** Clears displayed items and queue state when switching accounts, signing out, or recovering from 401. */
  clearItemsAndResetForAccountChange(): void {
    this.items = [];
    this.ordinals = [];
    this.loadState = 'idle';
    this.errorMessage = '';
    this.resetQueueStateForFreshStart();
  }

  /** Records that the user has passed the card at `index` (never called on fetch arrival). */
  markCardPassed(index: number): void {
    if (index < 0 || index >= this.ordinals.length) {
      return;
    }
    const ord = this.ordinals[index];
    if (Number.isInteger(ord) && ord > 0) {
      this.cache.recordPassedOrdinals([ord]);
    }
  }

  async loadInitial(forceRefresh: boolean = false): Promise<void> {
    if (this.qaScenario !== 'live_backend' && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.applyQaScenario();
      return;
    }
    if (forceRefresh) {
      this.refreshing = true;
      this.resetQueueStateForFreshStart();
    } else if (this.items.length === 0) {
      this.loadState = 'loading';
    }
    this.errorMessage = '';
    this.queueRefusedInSession = false;

    const resumingStoredQueue = !forceRefresh && this.queueId !== undefined && this.queueId.length > 0;
    const emptyPassed: DiscoverPassedState = { passedPrefix: 0, passed: [] };
    const passedState: DiscoverPassedState = resumingStoredQueue
      ? this.cache.readPassedState()
      : emptyPassed;

    const res = await this.api.serveDiscoverQueue({
      after: resumingStoredQueue ? passedState.passedPrefix : 0,
      pageSize: DISCOVER_PAGE_SIZE,
      passed: resumingStoredQueue ? passedState.passed : [],
      queue: resumingStoredQueue ? this.queueId : undefined,
      token: resumingStoredQueue ? this.resumeToken : undefined,
      interests: this.effectiveInterestsForRequest(),
      personalizationOff: this.prefs.isPersonalizationOff()
    });

    this.refreshing = false;
    if (res.statusCode === 401 && this.onSessionUnauthorized !== undefined) {
      // behavior-discover-account-queue: if an active session expired, mark it
      // `reauth_required` and recover as guest (returning true). If already in
      // guest mode (e.g. closed_beta 401), callback returns false -> fall through
      // to `applyQueueResponse` so UI transitions cleanly to `'error'`.
      this.clearItemsAndResetForAccountChange();
      if (this.onSessionUnauthorized()) {
        return;
      }
      this.applyQueueResponse(false, undefined, res.errorMessage, false);
      return;
    }
    if (res.statusCode === 409) {
      // Silent 409 stale-queue rebuild once at load: MUST reset queue, token, after=0, passed=[] (no 422).
      this.resetQueueStateForFreshStart();
      const rebuilt = await this.api.serveDiscoverQueue({
        after: 0,
        pageSize: DISCOVER_PAGE_SIZE,
        passed: [],
        queue: undefined,
        token: undefined,
        interests: this.effectiveInterestsForRequest(),
        personalizationOff: this.prefs.isPersonalizationOff()
      });
      this.applyQueueResponse(rebuilt.ok, rebuilt.data, rebuilt.errorMessage, false);
      return;
    }

    // behavior-discover-queue-exhaustion: at load, restart an exhausted stored queue ONCE;
    // keep the honest empty state if the fresh queue is also empty.
    if (resumingStoredQueue && res.ok && res.data !== undefined && res.data.items.length === 0 && !res.data.hasMore) {
      this.resetQueueStateForFreshStart();
      const fresh = await this.api.serveDiscoverQueue({
        after: 0,
        pageSize: DISCOVER_PAGE_SIZE,
        passed: [],
        queue: undefined,
        token: undefined,
        interests: this.effectiveInterestsForRequest(),
        personalizationOff: this.prefs.isPersonalizationOff()
      });
      this.applyQueueResponse(fresh.ok, fresh.data, fresh.errorMessage, false);
      return;
    }

    this.applyQueueResponse(res.ok, res.data, res.errorMessage, false);
  }

  async loadNextPage(): Promise<void> {
    if (this.loadingMore || this.loadState !== 'ready' || this.queueRefusedInSession) {
      return;
    }
    if (this.qaScenario !== 'live_backend') {
      this.hasMore = false;
      this.exhaustionConfirmed = true;
      return;
    }
    // behavior-discover-queue-exhaustion: confirm exhaustion once after the last cards pass.
    if (!this.hasMore) {
      if (this.exhaustionConfirmed || this.queueId === undefined) {
        return;
      }
      await this.confirmExhaustionOnce();
      return;
    }

    this.loadingMore = true;
    const passedState = this.cache.readPassedState();
    const highestDelivered = this.ordinals.length > 0
      ? this.ordinals[this.ordinals.length - 1]
      : passedState.passedPrefix;
    const afterOrdinal = Math.max(highestDelivered, passedState.passedPrefix);

    const res = await this.api.serveDiscoverQueue({
      after: afterOrdinal,
      pageSize: DISCOVER_PAGE_SIZE,
      passed: passedState.passed,
      queue: this.queueId,
      token: this.resumeToken,
      interests: this.effectiveInterestsForRequest(),
      personalizationOff: this.prefs.isPersonalizationOff()
    });
    this.loadingMore = false;

    if (res.statusCode === 401 && this.onSessionUnauthorized !== undefined) {
      this.clearItemsAndResetForAccountChange();
      if (this.onSessionUnauthorized()) {
        return;
      }
      this.applyQueueResponse(false, undefined, res.errorMessage, false);
      return;
    }
    if (res.statusCode === 409) {
      // behavior-discover-queue-recovery: offer restart affordance on an in-session queue refusal.
      this.queueRefusedInSession = true;
      this.errorMessage = '当前发现顺序已过期，可点击「再看一轮」重新开始。';
      return;
    }
    this.applyQueueResponse(res.ok, res.data, res.errorMessage, true);
  }

  private async confirmExhaustionOnce(): Promise<void> {
    this.loadingMore = true;
    const passedState = this.cache.readPassedState();
    const highestDelivered = this.ordinals.length > 0
      ? this.ordinals[this.ordinals.length - 1]
      : passedState.passedPrefix;
    const afterOrdinal = Math.max(highestDelivered, passedState.passedPrefix);

    const res = await this.api.serveDiscoverQueue({
      after: afterOrdinal,
      pageSize: DISCOVER_PAGE_SIZE,
      passed: passedState.passed,
      queue: this.queueId,
      token: this.resumeToken,
      interests: this.effectiveInterestsForRequest(),
      personalizationOff: this.prefs.isPersonalizationOff()
    });
    this.loadingMore = false;

    if (res.statusCode === 401 && this.onSessionUnauthorized !== undefined) {
      this.clearItemsAndResetForAccountChange();
      if (this.onSessionUnauthorized()) {
        return;
      }
      this.applyQueueResponse(false, undefined, res.errorMessage, false);
      return;
    }
    if (res.statusCode === 409) {
      this.queueRefusedInSession = true;
      this.errorMessage = '当前发现顺序已过期，可点击「再看一轮」重新开始。';
      return;
    }
    if (res.ok && res.data !== undefined && res.data.items.length > 0) {
      this.applyQueueResponse(true, res.data, undefined, true);
      return;
    }
    if (res.ok) {
      this.hasMore = false;
      this.exhaustionConfirmed = true;
    }
  }

  async restartRound(): Promise<void> {
    this.resetQueueStateForFreshStart();
    await this.loadInitial(true);
  }

  async ensureInterestOptionsLoaded(forceRetry: boolean = false): Promise<void> {
    if (!forceRetry && this.interestOptions.length > 0) {
      this.updateInterestCardVisibility();
      return;
    }
    if (this.qaScenario !== 'live_backend' && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.interestOptions = buildQaInterestOptions();
      this.interestOptionsError = '';
      this.interestOptionsLoading = false;
      this.updateInterestCardVisibility();
      return;
    }
    this.interestOptionsLoading = true;
    this.interestOptionsError = '';
    const res = await this.api.getDiscoverInterestOptions();
    this.interestOptionsLoading = false;
    if (res.ok && res.data !== undefined) {
      this.interestOptions = res.data;
      this.interestOptionsError = '';
      this.updateInterestCardVisibility();
    } else {
      this.interestOptionsError = res.errorMessage ?? '暂时无法获取推荐偏好项，请重试。';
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
    // OpenAPI: `token` is only emitted once when creating a queue; preserve existing token on continuation pages.
    if (data.token !== undefined && data.token.length > 0) {
      this.resumeToken = data.token;
    }
    this.hasMore = data.hasMore;
    this.queueRefusedInSession = false;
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
      if (!data.hasMore && data.items.length === 0) {
        this.exhaustionConfirmed = true;
      }
    } else {
      this.items = data.items.slice();
      this.ordinals = data.ordinals.slice();
      this.exhaustionConfirmed = false;
      this.cache.saveDiscoverSnapshot({
        items: this.items,
        ordinals: this.ordinals,
        queue: data.queue,
        token: this.resumeToken,
        rankingVersion: data.rankingVersion,
        hasMore: data.hasMore,
        savedAtMs: Date.now()
      });
    }

    this.loadState = this.items.length > 0 ? 'ready' : 'empty';
    this.updateInterestCardVisibility();
  }

  private applyQaScenario(): void {
    this.refreshing = false;
    this.loadingMore = false;
    this.queueRefusedInSession = false;
    if (this.qaScenario === 'unavailable') {
      this.items = [];
      this.ordinals = [];
      this.errorMessage = '网络连接不可用，请检查网络后重试。';
      this.loadState = 'error';
      this.hasMore = false;
      return;
    }
    if (this.qaScenario === 'unexpected_error') {
      this.items = [];
      this.ordinals = [];
      this.errorMessage = '服务暂时异常，请稍后再试。';
      this.loadState = 'error';
      this.hasMore = false;
      return;
    }
    const extraWorks = this.qaCommunityWorksProvider !== undefined ? this.qaCommunityWorksProvider() : [];
    const synthetic = buildQaDiscoverItems(this.qaScenario, undefined, extraWorks);
    this.items = synthetic;
    this.ordinals = synthetic.map((_item: DiscoverItem, idx: number) => idx + 1);
    this.hasMore = false;
    this.exhaustionConfirmed = true;
    this.errorMessage = '';
    this.loadState = synthetic.length > 0 ? 'ready' : 'empty';
    this.interestOptions = buildQaInterestOptions();
    this.interestOptionsError = '';
    this.updateInterestCardVisibility();
  }
}
