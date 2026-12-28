import {
  ContentTargetRef,
  DiscoverInterestOption,
  DiscoverInterestSelection,
  DiscoverItem,
  DiscoverQueueResponse,
  DiscoverTargetType,
  DiscussionComment,
  EMPTY_INTEREST_SELECTION,
  InterestDimension,
  PublishedWorkItem,
  countDiscoverInterests,
  generateRequestUuid
} from '@artvenn/core-model';
import {
  CommunityAuthProfileClient,
  CommunityInteractionClient,
  PublicApiClient
} from '@artvenn/core-network';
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

export interface DiscoverFavoriteToggleResult {
  readonly ok: boolean;
  readonly enabled: boolean;
  readonly isGuest: boolean;
  readonly errorMessage?: string;
}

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
  @Trace previewRevision: number = 0;

  private queueId: string | undefined = undefined;
  private resumeToken: string | undefined = undefined;
  private readonly api: PublicApiClient;
  private readonly prefs: DevicePreferencesStore;
  private readonly cache: ReadingCacheStore;
  private readonly onSessionUnauthorized: (() => boolean) | undefined;
  private qaCommunityWorksProvider: (() => ReadonlyArray<PublishedWorkItem>) | undefined = undefined;
  private interactionClient: CommunityInteractionClient | undefined = undefined;
  private communityClient: CommunityAuthProfileClient | undefined = undefined;
  private activeAccountProvider: (() => string | undefined) | undefined = undefined;
  private readonly previewColophonsMap: Map<string, DiscussionComment[]> = new Map<string, DiscussionComment[]>();
  private readonly previewColophonTotals: Map<string, number> = new Map<string, number>();
  private readonly likedByKey: Map<string, boolean> = new Map<string, boolean>();
  private readonly likeCountByKey: Map<string, number> = new Map<string, number>();
  private readonly favoritedByKey: Map<string, boolean> = new Map<string, boolean>();
  private readonly followedAuthors: Map<string, boolean> = new Map<string, boolean>();
  private readonly loadedPreviewKeys: Set<string> = new Set<string>();
  private readonly inFlightLikeKeys: Set<string> = new Set<string>();
  private readonly inFlightFavoriteKeys: Set<string> = new Set<string>();
  private readonly inFlightFollowAuthors: Set<string> = new Set<string>();
  private queueGeneration: number = 0;
  private previewGeneration: number = 0;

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

  attachSocialPreviewClients(
    interactionClient: CommunityInteractionClient,
    communityClient: CommunityAuthProfileClient,
    activeAccountProvider: () => string | undefined
  ): void {
    this.interactionClient = interactionClient;
    this.communityClient = communityClient;
    this.activeAccountProvider = activeAccountProvider;
  }

  private itemContentKey(item: DiscoverItem): string {
    return `${item.target.type}:${item.target.id}`;
  }

  clearSocialPreviewCaches(): void {
    this.previewGeneration += 1;
    this.previewColophonsMap.clear();
    this.previewColophonTotals.clear();
    this.likedByKey.clear();
    this.likeCountByKey.clear();
    this.favoritedByKey.clear();
    this.followedAuthors.clear();
    this.loadedPreviewKeys.clear();
    this.inFlightLikeKeys.clear();
    this.inFlightFavoriteKeys.clear();
    this.inFlightFollowAuthors.clear();
    this.previewRevision += 1;
  }

  refreshItemPreview(type: DiscoverTargetType, id: string): void {
    const key = `${type}:${id}`;
    this.loadedPreviewKeys.delete(key);
    this.previewRevision += 1;
  }

  ensureItemPreviewLoaded(item: DiscoverItem): void {
    const key = this.itemContentKey(item);
    if (this.loadedPreviewKeys.has(key)) {
      return;
    }
    this.loadedPreviewKeys.add(key);
    const pGen = this.previewGeneration;
    const inter = this.interactionClient;
    const comm = this.communityClient;
    let discussionDone = inter === undefined;
    let discussionOk = inter === undefined;
    const acctId = this.activeAccountProvider !== undefined ? this.activeAccountProvider() : undefined;
    const querySocial = comm !== undefined && acctId !== undefined && acctId.length > 0;
    let socialDone = !querySocial;
    let socialOk = !querySocial;

    const releaseKeyIfBothFailed = (): void => {
      if (pGen === this.previewGeneration && discussionDone && socialDone && !discussionOk && !socialOk) {
        this.loadedPreviewKeys.delete(key);
      }
    };

    if (inter !== undefined) {
      inter.readDiscussion(item.target.type, item.target.id, { page: 1, pageSize: 3 }).then((res) => {
        discussionDone = true;
        if (pGen !== this.previewGeneration) {
          return;
        }
        if (res.ok && res.data !== undefined) {
          discussionOk = true;
          this.previewColophonsMap.set(key, res.data.items.slice(0, 3));
          this.previewColophonTotals.set(key, res.data.visibleTotal);
          this.previewRevision += 1;
        } else {
          releaseKeyIfBothFailed();
        }
      });
    }
    if (querySocial && comm !== undefined) {
      comm.readOwnContentState(item.target.type, item.target.id).then((res) => {
        socialDone = true;
        if (pGen !== this.previewGeneration) {
          return;
        }
        if (res.ok && res.data !== undefined) {
          socialOk = true;
          if (!this.inFlightLikeKeys.has(key)) {
            this.likedByKey.set(key, res.data.liked);
            this.likeCountByKey.set(key, res.data.likeCount);
          }
          if (!this.inFlightFavoriteKeys.has(key)) {
            this.favoritedByKey.set(key, res.data.favorite);
          }
          if (!this.previewColophonTotals.has(key)) {
            this.previewColophonTotals.set(key, res.data.commentCount);
          }
          this.previewRevision += 1;
        } else {
          releaseKeyIfBothFailed();
        }
      });
    }
  }

  previewColophonsFor(item: DiscoverItem): ReadonlyArray<DiscussionComment> {
    const _rev = this.previewRevision;
    return this.previewColophonsMap.get(this.itemContentKey(item)) ?? [];
  }

  previewColophonTotalFor(item: DiscoverItem): number {
    const _rev = this.previewRevision;
    const key = this.itemContentKey(item);
    return this.previewColophonTotals.get(key) ?? (this.previewColophonsMap.get(key)?.length ?? 0);
  }

  isItemLiked(item: DiscoverItem): boolean {
    const _rev = this.previewRevision;
    return this.likedByKey.get(this.itemContentKey(item)) ?? false;
  }

  likeCountFor(item: DiscoverItem): number {
    const _rev = this.previewRevision;
    return this.likeCountByKey.get(this.itemContentKey(item)) ?? 0;
  }

  isItemFavorited(item: DiscoverItem): boolean {
    const _rev = this.previewRevision;
    const key = this.itemContentKey(item);
    const acctId = this.activeAccountProvider !== undefined ? this.activeAccountProvider() : undefined;
    if (acctId === undefined || acctId.length === 0) {
      return this.prefs.isGuestFavorite(key);
    }
    return this.favoritedByKey.get(key) ?? false;
  }

  markOptimisticFavoriteToggle(item: DiscoverItem): void {
    const key = this.itemContentKey(item);
    const prev = this.isItemFavorited(item);
    this.favoritedByKey.set(key, !prev);
    this.previewRevision += 1;
  }

  setOptimisticFavoriteState(type: DiscoverTargetType, id: string, enabled: boolean): void {
    this.favoritedByKey.set(`${type}:${id}`, enabled);
    this.previewRevision += 1;
  }

  async toggleItemFavorite(item: DiscoverItem): Promise<DiscoverFavoriteToggleResult> {
    const key = this.itemContentKey(item);
    const acctId = this.activeAccountProvider !== undefined ? this.activeAccountProvider() : undefined;
    if (acctId === undefined || acctId.length === 0 || this.communityClient === undefined) {
      const next = this.prefs.toggleGuestFavorite(key);
      this.favoritedByKey.delete(key);
      this.previewRevision += 1;
      return { ok: true, enabled: next, isGuest: true };
    }
    if (this.inFlightFavoriteKeys.has(key)) {
      return { ok: false, enabled: this.isItemFavorited(item), isGuest: false };
    }
    const pGen = this.previewGeneration;
    const prev = this.favoritedByKey.get(key) ?? false;
    const next = !prev;
    this.inFlightFavoriteKeys.add(key);
    this.favoritedByKey.set(key, next);
    this.previewRevision += 1;
    try {
      const targetRef: ContentTargetRef = { type: item.target.type, id: item.target.id };
      const res = await this.communityClient.setContentFavorite(targetRef, next, generateRequestUuid());
      if (pGen !== this.previewGeneration) {
        return { ok: res.ok, enabled: next, isGuest: false, errorMessage: res.errorMessage };
      }
      if (!res.ok) {
        this.favoritedByKey.set(key, prev);
        this.previewRevision += 1;
        return { ok: false, enabled: prev, isGuest: false, errorMessage: res.errorMessage };
      }
      return { ok: true, enabled: next, isGuest: false };
    } finally {
      if (pGen === this.previewGeneration) {
        this.inFlightFavoriteKeys.delete(key);
      }
    }
  }

  async toggleItemLike(item: DiscoverItem): Promise<boolean> {
    const acctId = this.activeAccountProvider !== undefined ? this.activeAccountProvider() : undefined;
    if (acctId === undefined || acctId.length === 0 || this.communityClient === undefined) {
      return false;
    }
    const key = this.itemContentKey(item);
    if (this.inFlightLikeKeys.has(key)) {
      return false;
    }
    const pGen = this.previewGeneration;
    const prevLiked = this.likedByKey.get(key) ?? false;
    const prevCount = this.likeCountByKey.get(key) ?? 0;
    const nextLiked = !prevLiked;
    this.inFlightLikeKeys.add(key);
    this.likedByKey.set(key, nextLiked);
    this.likeCountByKey.set(key, Math.max(0, prevCount + (nextLiked ? 1 : -1)));
    this.previewRevision += 1;

    try {
      const targetRef: ContentTargetRef = { type: item.target.type, id: item.target.id };
      const res = await this.communityClient.setContentLike(targetRef, nextLiked, generateRequestUuid());
      if (pGen !== this.previewGeneration) {
        return res.ok;
      }
      if (!res.ok) {
        this.likedByKey.set(key, prevLiked);
        this.likeCountByKey.set(key, prevCount);
        this.previewRevision += 1;
        return false;
      }
      return true;
    } finally {
      if (pGen === this.previewGeneration) {
        this.inFlightLikeKeys.delete(key);
      }
    }
  }

  isAuthorFollowed(authorId: string | undefined): boolean {
    const _rev = this.previewRevision;
    if (authorId === undefined || authorId.length === 0) {
      return false;
    }
    return this.followedAuthors.get(authorId) ?? false;
  }

  async toggleAuthorFollow(authorId: string): Promise<boolean> {
    const acctId = this.activeAccountProvider !== undefined ? this.activeAccountProvider() : undefined;
    if (acctId === undefined || acctId.length === 0 || this.communityClient === undefined) {
      return false;
    }
    if (this.inFlightFollowAuthors.has(authorId)) {
      return false;
    }
    const pGen = this.previewGeneration;
    const prev = this.followedAuthors.get(authorId) ?? false;
    const next = !prev;
    this.inFlightFollowAuthors.add(authorId);
    this.followedAuthors.set(authorId, next);
    this.previewRevision += 1;
    try {
      const res = await this.communityClient.setFollowing(authorId, next, generateRequestUuid());
      if (pGen !== this.previewGeneration) {
        return res.ok;
      }
      if (!res.ok) {
        this.followedAuthors.set(authorId, prev);
        this.previewRevision += 1;
        return false;
      }
      return true;
    } finally {
      if (pGen === this.previewGeneration) {
        this.inFlightFollowAuthors.delete(authorId);
      }
    }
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
    this.queueGeneration += 1;
    this.queueId = undefined;
    this.resumeToken = undefined;
    this.exhaustionConfirmed = false;
    this.queueRefusedInSession = false;
    this.loadingMore = false;
    this.cache.resetPassedOrdinals();
    this.cache.clearDiscoverSnapshot();
  }

  /** Clears displayed items and queue state when switching accounts, signing out, or recovering from 401. */
  clearItemsAndResetForAccountChange(): void {
    this.items = [];
    this.ordinals = [];
    this.loadState = 'idle';
    this.errorMessage = '';
    this.clearSocialPreviewCaches();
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
    if (forceRefresh) {
      this.clearSocialPreviewCaches();
    }
    if (this.qaScenario !== 'live_backend' && isQaEnabledForEnvironment(this.api.getConfig().environment)) {
      this.queueGeneration += 1;
      this.applyQaScenario();
      return;
    }
    if (forceRefresh) {
      this.refreshing = true;
      this.resetQueueStateForFreshStart();
    } else {
      this.queueGeneration += 1;
      if (this.items.length === 0) {
        this.loadState = 'loading';
      }
    }
    const qGen = this.queueGeneration;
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
    if (qGen !== this.queueGeneration) {
      return;
    }

    this.refreshing = false;
    if (res.statusCode === 401 && this.onSessionUnauthorized !== undefined) {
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
      const rebuildGen = this.queueGeneration;
      const rebuilt = await this.api.serveDiscoverQueue({
        after: 0,
        pageSize: DISCOVER_PAGE_SIZE,
        passed: [],
        queue: undefined,
        token: undefined,
        interests: this.effectiveInterestsForRequest(),
        personalizationOff: this.prefs.isPersonalizationOff()
      });
      if (rebuildGen !== this.queueGeneration) {
        return;
      }
      this.applyQueueResponse(rebuilt.ok, rebuilt.data, rebuilt.errorMessage, false);
      return;
    }

    // behavior-discover-queue-exhaustion: at load, restart an exhausted stored queue ONCE;
    // keep the honest empty state if the fresh queue is also empty.
    if (resumingStoredQueue && res.ok && res.data !== undefined && res.data.items.length === 0 && !res.data.hasMore) {
      this.resetQueueStateForFreshStart();
      const freshGen = this.queueGeneration;
      const fresh = await this.api.serveDiscoverQueue({
        after: 0,
        pageSize: DISCOVER_PAGE_SIZE,
        passed: [],
        queue: undefined,
        token: undefined,
        interests: this.effectiveInterestsForRequest(),
        personalizationOff: this.prefs.isPersonalizationOff()
      });
      if (freshGen !== this.queueGeneration) {
        return;
      }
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

    const qGen = this.queueGeneration;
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
    if (qGen !== this.queueGeneration) {
      return;
    }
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
    const qGen = this.queueGeneration;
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
    if (qGen !== this.queueGeneration) {
      return;
    }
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
