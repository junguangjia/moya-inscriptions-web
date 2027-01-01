import { AppStorageV2 } from '@kit.ArkUI';
import BuildProfile from 'BuildProfile';
import {
  AccountSessionSlot,
  AppDeepLinkRoute,
  ArticleApprovalCandidate,
  AuthSessionPayload,
  CatalogSummaryItem,
  ContentTargetRef,
  DiscoverItem,
  DiscussionTargetType,
  IncomingLinkDecision,
  MediaComponentDeclaration,
  PublishingHolder,
  PublishingMediaMimeType,
  RegisterMediaItemCommand,
  ReportTargetType,
  ThreadSummary,
  WorkVisibility,
  classifyIncomingLink,
  generateRequestUuid
} from '@artvenn/core-model';
import {
  DEFAULT_PHOTO_EDIT_RECIPE,
  PhotoRgbaFrame,
  exportStandardImageV1
} from '@artvenn/photo-edit';
import {
  ArticleAuthoringClient,
  CommunityAuthProfileClient,
  CommunityInteractionClient,
  DEFAULT_DEV_NETWORK_CONFIG,
  HttpTransport,
  NetworkConfig,
  PublicApiClient,
  PublishingClient,
  RcpHttpTransport,
  TimelineEditorialClient
} from '@artvenn/core-network';
import {
  ArticleDraftCryptoStore,
  DevicePreferencesStore,
  DraftCipherDriver,
  FeedLayoutPreference,
  KeyValueDriver,
  MemoryCredentialVault,
  MemoryKeyValueDriver,
  MultiAccountSessionStore,
  PublishingRecoveryStore,
  ReadingCacheStore,
  SecureCredentialVault,
  TestDraftCipherDriver,
  ThemePreference,
  TimelinePartCacheStore
} from '@artvenn/core-storage';
import {
  QaScenarioId,
  QaSimulatedBackend,
  buildQaDemoAccountSessions,
  isQaEnabledForEnvironment,
  isQaSyntheticAccountId
} from '@artvenn/feature-qa';
import { DiscoverFeedStore } from '@artvenn/feature-discover';
import { CatalogBrowseStore } from '@artvenn/feature-catalog';
import { WorkPageSheetMode, WorkPageStateStore } from '@artvenn/feature-workpage';
import { AccountSecurityStore, AuthFlowStore } from '@artvenn/feature-auth';
import {
  AvatarEditorStore,
  CoverEditorStore,
  ProfileStore
} from '@artvenn/feature-profile';
import { ColophonStore } from '@artvenn/feature-colophon';
import { ThreadsStore } from '@artvenn/feature-threads';
import {
  DirectMessagesStore,
  FeedbackStore,
  InboxStore
} from '@artvenn/feature-messages';
import {
  AccountDeletionStore,
  AppealSessionStore,
  ModerationStore
} from '@artvenn/feature-moderation';
import { ComposerStore } from '@artvenn/feature-publish';
import { TimelineStore } from '@artvenn/feature-timeline';
import { NewsStore } from '@artvenn/feature-news';
import {
  AgentOAuthStore,
  ArticleAuthoringStore
} from '@artvenn/feature-article-editor';
import { clampReadableFontScale } from '@artvenn/design-system';
import { BreakpointName, sanitizeDimensionVp } from '../adaptive/LayoutMetrics';
import { NavigationHistoryStack } from './NavigationHistoryStack';
import { QaSwitchableHttpTransport } from './QaSwitchableHttpTransport';
import { PerfTraceMeter } from '../runtime/PerfTraceMeter';

export type PrimaryTabId = 'discover' | 'news' | 'catalog' | 'timeline' | 'me';
export type DiscussionSubTab = 'news' | 'threads' | 'articles';

export const APP_SHELL_STORAGE_KEY: string = 'artvenn_harmony_shell_state_v1';
const DEBUG_QA_SCENARIO_PREF_KEY: string = 'artvenn.debug.qa_scenario_v1';

const VALID_QA_SCENARIOS: ReadonlyArray<QaScenarioId> = [
  'live_backend',
  'visual',
  'small_populated',
  'empty',
  'unavailable',
  'unexpected_error',
  'calligraphy_ink_empty',
  'calligraphy_rubbing_empty'
];

function parsePersistedQaScenario(raw: string | undefined): QaScenarioId | undefined {
  if (raw === undefined || raw.length === 0) {
    return undefined;
  }
  for (let i = 0; i < VALID_QA_SCENARIOS.length; i++) {
    if (VALID_QA_SCENARIOS[i] === raw) {
      return VALID_QA_SCENARIOS[i];
    }
  }
  return undefined;
}

/**
 * Root AppStorageV2 shell controller (H1 + H2, HM01–HM10, HM15, HP5):
 * - Preserves active tab, WorkPage, Profile, Auth, 3-account vault, preferences,
 *   and window geometry continuously across rotation, split-screen, and foldable changes.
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
  @Trace reduceMotion: boolean = false;
  @Trace highContrast: boolean = false;
  @Trace screenReaderEnabled: boolean = false;
  @Trace fontSizeScale: number = 1.0;
  @Trace guestFavoriteKeys: string[] = [];
  @Trace qaScenario: QaScenarioId = 'live_backend';
  @Trace pendingExternalLinkFallbackUrl: string = '';

  // Active account & overlay states (H2)
  @Trace activeAccount: AccountSessionSlot | undefined = undefined;
  @Trace heldAccountCount: number = 0;
  @Trace workPageOpen: boolean = false;
  @Trace viewingAuthorProfileId: string = '';
  @Trace settingsSheetOpen: boolean = false;
  @Trace authSheetOpen: boolean = false;
  @Trace accountSecuritySheetOpen: boolean = false;
  @Trace avatarEditorOpen: boolean = false;
  @Trace coverEditorOpen: boolean = false;
  @Trace messagesSheetOpen: boolean = false;
  @Trace feedbackSheetOpen: boolean = false;
  @Trace moderationSheetOpen: boolean = false;
  @Trace reportSheetOpen: boolean = false;
  @Trace appealSignInSheetOpen: boolean = false;
  @Trace accountDeletionSheetOpen: boolean = false;
  @Trace composerOpen: boolean = false;
  @Trace articleEditorOpen: boolean = false;
  @Trace agentOAuthSheetOpen: boolean = false;
  @Trace statusBanner: string = '';

  readonly config: NetworkConfig;
  readonly isDebugBuild: boolean;
  readonly api: PublicApiClient;
  readonly communityClient: CommunityAuthProfileClient;
  readonly interactionClient: CommunityInteractionClient;
  readonly publishingClient: PublishingClient;
  readonly timelineEditorialClient: TimelineEditorialClient;
  readonly articleAuthoringClient: ArticleAuthoringClient;
  readonly prefs: DevicePreferencesStore;
  readonly cache: ReadingCacheStore;
  readonly timelineCache: TimelinePartCacheStore;
  readonly publishingRecovery: PublishingRecoveryStore;
  readonly articleDraftCryptoStore: ArticleDraftCryptoStore;
  readonly sessionStore: MultiAccountSessionStore;
  readonly discoverStore: DiscoverFeedStore;
  readonly catalogStore: CatalogBrowseStore;
  readonly workPageStore: WorkPageStateStore;
  readonly authFlowStore: AuthFlowStore;
  readonly accountSecurityStore: AccountSecurityStore;
  readonly ownProfileStore: ProfileStore;
  readonly viewedAuthorProfileStore: ProfileStore;
  readonly avatarEditorStore: AvatarEditorStore;
  readonly coverEditorStore: CoverEditorStore;
  readonly colophonStore: ColophonStore;
  readonly threadsStore: ThreadsStore;
  readonly inboxStore: InboxStore;
  readonly dmStore: DirectMessagesStore;
  readonly feedbackStore: FeedbackStore;
  readonly appealSessionStore: AppealSessionStore;
  readonly moderationStore: ModerationStore;
  readonly accountDeletionStore: AccountDeletionStore;
  readonly composerStore: ComposerStore;
  readonly timelineStore: TimelineStore;
  readonly newsStore: NewsStore;
  readonly articleAuthoringStore: ArticleAuthoringStore;
  readonly agentOAuthStore: AgentOAuthStore;
  @Trace navHistory: NavigationHistoryStack = new NavigationHistoryStack();

  private readonly rawDriver: KeyValueDriver;
  private readonly qaBackend: QaSimulatedBackend | undefined;
  private postFirstFrameStarted: boolean = false;
  private catalogLoadedOnce: boolean = false;
  private threadsLoadedOnce: boolean = false;
  private timelineLoadedOnce: boolean = false;
  private newsArticlesLoadedOnce: boolean = false;
  private collectionsLoadedOnce: boolean = false;
  private ownProfileLoadedForAccount: string = '';

  constructor(
    config: NetworkConfig = DEFAULT_DEV_NETWORK_CONFIG,
    driver: KeyValueDriver = new MemoryKeyValueDriver(),
    transport: HttpTransport = new RcpHttpTransport(),
    vault: SecureCredentialVault = new MemoryCredentialVault(),
    draftCipher: DraftCipherDriver = new TestDraftCipherDriver(),
    isDebugBuild: boolean = BuildProfile.DEBUG
  ) {
    this.config = config;
    this.isDebugBuild = isDebugBuild;
    this.rawDriver = driver;
    this.prefs = new DevicePreferencesStore(driver);
    this.cache = new ReadingCacheStore(driver);
    this.timelineCache = new TimelinePartCacheStore(driver);
    this.publishingRecovery = new PublishingRecoveryStore(driver);
    this.articleDraftCryptoStore = new ArticleDraftCryptoStore(driver, draftCipher);
    this.sessionStore = new MultiAccountSessionStore(driver, vault);

    const qaAllowed = isDebugBuild && isQaEnabledForEnvironment(config.environment, isDebugBuild);
    this.qaBackend = qaAllowed ? new QaSimulatedBackend() : undefined;
    const effectiveTransport: HttpTransport = qaAllowed && this.qaBackend !== undefined
      ? new QaSwitchableHttpTransport(
          transport,
          this.qaBackend,
          () => (this.isQaAvailable() ? this.qaScenario : 'live_backend'),
          isDebugBuild
        )
      : transport;

    const sessionProvider = () => this.sessionStore.activeSessionCredential();
    this.api = new PublicApiClient(config, effectiveTransport, sessionProvider);
    this.communityClient = new CommunityAuthProfileClient(config, effectiveTransport, sessionProvider);
    this.interactionClient = new CommunityInteractionClient(config, effectiveTransport, sessionProvider);
    this.publishingClient = new PublishingClient(config, effectiveTransport, sessionProvider);
    this.timelineEditorialClient = new TimelineEditorialClient(config, effectiveTransport, sessionProvider);
    this.articleAuthoringClient = new ArticleAuthoringClient(config, effectiveTransport, sessionProvider);

    this.discoverStore = new DiscoverFeedStore(this.api, this.prefs, this.cache, (): boolean => {
      const activeId = this.sessionStore.activeAccountId();
      if (activeId !== undefined) {
        this.sessionStore.markReauthRequired(activeId);
        this.onAccountTopologyChanged('reauth');
        return true;
      }
      return false;
    });
    if (qaAllowed && this.qaBackend !== undefined) {
      const backendRef = this.qaBackend;
      this.discoverStore.attachQaCommunityWorksProvider(() => backendRef.listPublicCommunityWorks(this.isDebugBuild));
    }
    this.discoverStore.attachSocialPreviewClients(
      this.interactionClient,
      this.communityClient,
      () => this.sessionStore.activeAccountId()
    );
    this.catalogStore = new CatalogBrowseStore(this.api);
    this.workPageStore = new WorkPageStateStore(
      this.api,
      this.prefs,
      this.cache,
      this.communityClient,
      () => this.isSignedIn(),
      this.timelineEditorialClient
    );
    this.authFlowStore = new AuthFlowStore(
      this.communityClient,
      this.sessionStore,
      async (payload: AuthSessionPayload) => {
        await this.onAccountSignedIn(payload);
      }
    );
    this.accountSecurityStore = new AccountSecurityStore(
      this.communityClient,
      this.sessionStore,
      (reason: 'switch' | 'sign_out' | 'reauth') => {
        this.onAccountTopologyChanged(reason);
      },
      (removedAccountIds: ReadonlyArray<string>) => {
        for (let i = 0; i < removedAccountIds.length; i++) {
          const removedId = removedAccountIds[i];
          this.publishingRecovery.clearAccountRecovery(removedId);
          this.articleDraftCryptoStore.clearAccountDrafts(removedId);
        }
      }
    );
    this.ownProfileStore = new ProfileStore(this.communityClient);
    this.viewedAuthorProfileStore = new ProfileStore(this.communityClient);
    this.avatarEditorStore = new AvatarEditorStore(this.communityClient);
    this.coverEditorStore = new CoverEditorStore(this.communityClient);
    this.colophonStore = new ColophonStore(this.interactionClient);
    this.threadsStore = new ThreadsStore(this.interactionClient);
    this.threadsStore.attachSocialClient(this.communityClient);
    this.inboxStore = new InboxStore(this.interactionClient);
    this.dmStore = new DirectMessagesStore(this.interactionClient);
    this.feedbackStore = new FeedbackStore(this.interactionClient);
    this.appealSessionStore = new AppealSessionStore(this.interactionClient);
    this.moderationStore = new ModerationStore(
      this.interactionClient,
      () => this.appealSessionStore.getActiveAppealCredential()
    );
    this.accountDeletionStore = new AccountDeletionStore(
      this.communityClient,
      this.interactionClient,
      this.sessionStore,
      (deletedAccountId: string) => {
        // Erase ONLY the deleted account's bound Discover queue, caches, upload checkpoints & HUKS article drafts,
        // and cleanly reset every account-scoped runtime store & overlay.
        this.publishingRecovery.clearAccountRecovery(deletedAccountId);
        this.articleDraftCryptoStore.clearAccountDrafts(deletedAccountId);
        this.cache.clearAllAccountScopedCaches();
        this.syncAccountHeaderState();
        const nextAcct = this.sessionStore.activeAccountSlot();
        // Preserve Step-6 deletion receipt sheet (secrets already scrubbed in AccountDeletionStore) until user taps 完成/dismisses.
        this.resetAllAccountScopedRuntimeState(nextAcct?.accountId ?? '', true);
        this.discoverStore.loadInitial(true);
        this.timelineStore.refreshPostCounts();
        if (nextAcct !== undefined && nextAcct.status === 'active') {
          this.ownProfileLoadedForAccount = nextAcct.accountId;
          this.ownProfileStore.openAuthor(nextAcct.accountId);
          this.composerStore.loadDrafts(1);
        }
      }
    );
    this.composerStore = new ComposerStore(
      this.publishingClient,
      this.interactionClient,
      this.publishingRecovery
    );
    this.timelineStore = new TimelineStore(this.timelineEditorialClient, this.timelineCache);
    this.newsStore = new NewsStore(this.timelineEditorialClient);
    this.articleAuthoringStore = new ArticleAuthoringStore(this.articleAuthoringClient, this.articleDraftCryptoStore);
    this.agentOAuthStore = new AgentOAuthStore(this.articleAuthoringClient, [config.backendOrigin, config.webOrigin]);

    // HP5 synchronous cold-start hydration (zero network, zero QA).
    this.hydrateFirstFrame();
  }

  isSignedIn(): boolean {
    return this.sessionStore.activeSessionCredential() !== undefined;
  }

  private resetAllAccountScopedRuntimeState(
    nextAccountId: string,
    preserveDeletionConfirmation: boolean = false
  ): void {
    this.inboxStore.resetForAccountChange();
    this.dmStore.resetForAccountChange();
    this.ownProfileStore.resetForAccountChange();
    this.viewedAuthorProfileStore.resetForAccountChange();
    this.avatarEditorStore.resetForAccountChange(nextAccountId);
    this.coverEditorStore.resetForAccountChange();
    this.composerStore.resetForAccountChange();
    this.moderationStore.resetForAccountChange();
    this.appealSessionStore.resetForAccountChange();
    if (!preserveDeletionConfirmation) {
      this.accountDeletionStore.reset();
    }
    this.feedbackStore.resetForAccountChange();
    this.colophonStore.resetForAccountChange();
    this.threadsStore.resetForAccountChange(nextAccountId.length > 0 ? nextAccountId : 'guest');
    this.workPageStore.resetForAccountChange();
    this.releaseArticleUploadSession();
    this.articleAuthoringStore.resetForAccountChange();
    this.agentOAuthStore.reset();
    this.discoverStore.clearSocialPreviewCaches();
    this.discoverStore.clearItemsAndResetForAccountChange();

    this.composerOpen = false;
    this.messagesSheetOpen = false;
    this.feedbackSheetOpen = false;
    this.moderationSheetOpen = false;
    this.reportSheetOpen = false;
    this.appealSignInSheetOpen = false;
    this.avatarEditorOpen = false;
    this.coverEditorOpen = false;
    if (!preserveDeletionConfirmation) {
      this.accountDeletionSheetOpen = false;
    }
    this.articleEditorOpen = false;
    this.agentOAuthSheetOpen = false;
    this.workPageOpen = false;
    this.viewingAuthorProfileId = '';
    this.ownProfileLoadedForAccount = '';
    this.closeEditorialOverlays();
    this.navHistory.clear();
  }

  private closeAllModalSheets(): void {
    this.settingsSheetOpen = false;
    this.authSheetOpen = false;
    this.accountSecuritySheetOpen = false;
    this.avatarEditorOpen = false;
    this.coverEditorOpen = false;
    this.messagesSheetOpen = false;
    this.feedbackSheetOpen = false;
    this.moderationSheetOpen = false;
    this.reportSheetOpen = false;
    this.appealSignInSheetOpen = false;
    this.accountDeletionSheetOpen = false;
    this.agentOAuthSheetOpen = false;
  }

  hydrateFirstFrame(): void {
    this.themePreference = this.prefs.getTheme();
    this.feedLayout = this.prefs.getFeedLayout();
    this.personalizationOff = this.prefs.isPersonalizationOff();
    this.reduceMotion = this.prefs.isReduceMotionEnabled();
    this.highContrast = this.prefs.isHighContrastEnabled();
    this.guestFavoriteKeys = this.prefs.getGuestFavorites();
    this.sessionStore.reconcileActiveSlotsWithVault();
    if (!this.isQaAvailable()) {
      // Strictly strip any leftover Debug QA state when running in Release builds.
      this.purgeQaDemoAccounts();
      this.rawDriver.deleteKey(DEBUG_QA_SCENARIO_PREF_KEY);
    }
    this.syncAccountHeaderState();
    this.discoverStore.hydrateFromCache();
    if (!this.isQaAvailable()) {
      const hasSyntheticDiscover = this.discoverStore.items.some((it: DiscoverItem) => it.target.id.startsWith('qa-synthetic-'));
      if (hasSyntheticDiscover) {
        this.cache.clearAllAccountScopedCaches();
        this.discoverStore.clearItemsAndResetForAccountChange();
      }
    }
    this.timelineStore.hydrateFromCache();
  }

  setReduceMotion(enabled: boolean): void {
    this.reduceMotion = enabled;
    this.prefs.setReduceMotionEnabled(enabled);
  }

  setHighContrast(enabled: boolean): void {
    this.highContrast = enabled;
    this.prefs.setHighContrastEnabled(enabled);
  }

  updateSystemAccessibility(fontScale: number, screenReader: boolean): void {
    this.fontSizeScale = clampReadableFontScale(fontScale);
    this.screenReaderEnabled = screenReader;
  }

  saveTabScrollIndex(tabKey: string, index: number): void {
    this.cache.saveScrollAnchor(`tab:${tabKey}`, Math.max(0, Math.floor(index)));
  }

  readTabScrollIndex(tabKey: string): number {
    return Math.floor(this.cache.readScrollAnchor(`tab:${tabKey}`));
  }

  syncAccountHeaderState(): void {
    this.activeAccount = this.sessionStore.activeAccountSlot();
    this.heldAccountCount = this.sessionStore.listAccounts().length;
    this.colophonStore.setCurrentAccountId(this.activeAccount?.accountId);
    this.avatarEditorStore.setActiveAccountId(this.activeAccount?.accountId ?? '');
    this.accountSecurityStore.syncFromVault();
  }

  /** Called strictly AFTER the first frame appears (HP5). */
  onPostFirstFrameAppear(): void {
    if (this.postFirstFrameStarted) {
      return;
    }
    this.postFirstFrameStarted = true;
    const traceId = PerfTraceMeter.begin(PerfTraceMeter.HP5_POST_FIRST_FRAME);
    if (this.isQaAvailable() && this.qaScenario === 'live_backend') {
      const savedQa = parsePersistedQaScenario(this.rawDriver.getString(DEBUG_QA_SCENARIO_PREF_KEY));
      if (savedQa !== undefined && savedQa !== 'live_backend') {
        this.applyQaScenario(savedQa, true);
        PerfTraceMeter.end(PerfTraceMeter.HP5_POST_FIRST_FRAME, traceId);
        return;
      }
      if (savedQa === undefined && this.config.backendOrigin.includes('127.0.0.1')) {
        this.discoverStore.loadInitial(false).then(() => {
          if (
            this.isQaAvailable() &&
            this.qaScenario === 'live_backend' &&
            this.discoverStore.loadState === 'error' &&
            this.discoverStore.items.length === 0
          ) {
            this.applyQaScenario('visual', true);
          }
        });
        this.discoverStore.ensureInterestOptionsLoaded();
        PerfTraceMeter.end(PerfTraceMeter.HP5_POST_FIRST_FRAME, traceId);
        return;
      }
    }
    this.discoverStore.loadInitial(false);
    this.discoverStore.ensureInterestOptionsLoaded();
    PerfTraceMeter.end(PerfTraceMeter.HP5_POST_FIRST_FRAME, traceId);
  }

  /** Resumes any pending background avatar save and pending sign-out revocations on foreground (HM09 / HD4). */
  onForegroundResume(): void {
    const activeAcctId = this.activeAccount?.accountId;
    if (this.avatarEditorStore.hasPendingResumableSave(activeAcctId)) {
      this.avatarEditorStore.resumePendingSave(activeAcctId).then((ok: boolean) => {
        if (ok) {
          this.refreshOwnProfile();
        }
      });
    }
    if (this.sessionStore.listPendingSignOutAccountIds().length > 0) {
      this.accountSecurityStore.retryPendingSignOuts();
    }
    if (this.isSignedIn()) {
      this.inboxStore.syncWithForegroundStream();
      this.dmStore.refreshUnreadCount();
    }
  }

  /** Tears down long-lived SSE notification stream when ability enters background. */
  onBackgroundSuspend(): void {
    this.inboxStore.stopForegroundStream();
  }

  private async onAccountSignedIn(payload: AuthSessionPayload): Promise<void> {
    const prevAccount = this.activeAccount?.accountId;
    this.syncAccountHeaderState();
    this.authSheetOpen = false;

    // HM07 / behavior-favorites-including-guest-merge: merge local guest favorites into signed-in account.
    await this.mergeLocalGuestFavoritesIntoAccount(payload.profile.id);

    // HM07 / behavior-discover-account-queue:
    // Continue eligible guest queue on guest -> signed-in; start fresh and reset all account-scoped stores on owner change.
    if (prevAccount !== undefined && prevAccount !== payload.profile.id) {
      this.cache.clearAllAccountScopedCaches();
      this.resetAllAccountScopedRuntimeState(payload.profile.id);
      this.discoverStore.loadInitial(true);
    } else {
      this.discoverStore.loadInitial(false);
    }
    this.ownProfileLoadedForAccount = payload.profile.id;
    this.ownProfileStore.openAuthor(payload.profile.id);
    this.composerStore.loadDrafts(1);
    this.timelineStore.refreshPostCounts();
    this.statusBanner = `已登录：${payload.profile.displayName}`;
  }

  async mergeLocalGuestFavoritesIntoAccount(accountId: string): Promise<number> {
    const rawKeys = this.prefs.getGuestFavorites();
    if (rawKeys.length === 0) {
      return 0;
    }
    const refs: ContentTargetRef[] = [];
    for (let i = 0; i < rawKeys.length; i++) {
      const key = rawKeys[i];
      if (key.startsWith('catalog:')) {
        refs.push({ type: 'catalog', id: key.slice('catalog:'.length) });
      } else if (key.startsWith('work:')) {
        refs.push({ type: 'work', id: key.slice('work:'.length) });
      }
    }
    if (refs.length === 0) {
      return 0;
    }
    let totalMerged = 0;
    const batchSize = 100;
    for (let offset = 0; offset < refs.length; offset += batchSize) {
      const batch = refs.slice(offset, Math.min(refs.length, offset + batchSize));
      const res = await this.communityClient.mergeGuestFavorites(accountId, batch, generateRequestUuid());
      if (!res.ok || res.data === undefined) {
        break;
      }
      for (let i = 0; i < res.data.length; i++) {
        const ackKey = `${res.data[i].type}:${res.data[i].id}`;
        if (this.prefs.isGuestFavorite(ackKey)) {
          this.prefs.toggleGuestFavorite(ackKey);
        }
      }
      totalMerged += res.data.length;
    }
    this.guestFavoriteKeys = this.prefs.getGuestFavorites();
    return totalMerged;
  }

  private onAccountTopologyChanged(reason: 'switch' | 'sign_out' | 'reauth'): void {
    if (reason === 'reauth') {
      // Recover Discover as guest when active session expires.
      this.sessionStore.enterGuestMode();
    }
    this.syncAccountHeaderState();
    // HM07 / behavior-account-bounded-media-cache: clear account-scoped caches on switch or sign-out.
    // Note: `AccountSecurityStore.onAccountsRemoved` already cleared `articleDraftCryptoStore` & `publishingRecovery` for removed accounts.
    this.cache.clearAllAccountScopedCaches();
    const nextAcct = this.sessionStore.activeAccountSlot();
    this.resetAllAccountScopedRuntimeState(nextAcct?.accountId ?? '');
    this.discoverStore.loadInitial(true);
    this.timelineStore.refreshPostCounts();
    if (nextAcct !== undefined && nextAcct.status === 'active') {
      this.ownProfileLoadedForAccount = nextAcct.accountId;
      this.ownProfileStore.openAuthor(nextAcct.accountId);
      this.composerStore.loadDrafts(1);
    }
  }

  refreshOwnProfile(): void {
    const acct = this.sessionStore.activeAccountSlot();
    if (acct !== undefined && acct.status === 'active') {
      this.ownProfileLoadedForAccount = acct.accountId;
      this.ownProfileStore.openAuthor(acct.accountId);
    }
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
    const traceId = PerfTraceMeter.begin(PerfTraceMeter.HP2_TAB_SWITCH);
    this.activeTab = tab;
    this.workPageOpen = false;
    this.composerOpen = false;
    this.articleEditorOpen = false;
    this.closeEditorialOverlays();
    this.viewingAuthorProfileId = '';
    this.navHistory.clear();
    if (tab === 'catalog' && !this.catalogLoadedOnce) {
      this.catalogLoadedOnce = true;
      this.catalogStore.loadCatalog(true);
    } else if (tab === 'timeline' && !this.timelineLoadedOnce) {
      this.timelineLoadedOnce = true;
      this.timelineStore.loadTimeline(false);
    } else if (tab === 'news') {
      if (this.discussionSubTab === 'news' && !this.newsArticlesLoadedOnce) {
        this.newsArticlesLoadedOnce = true;
        this.newsStore.loadArticles(true);
      } else if (this.discussionSubTab === 'threads' && !this.threadsLoadedOnce) {
        this.threadsLoadedOnce = true;
        this.threadsStore.loadThreads(true);
      } else if (this.discussionSubTab === 'articles' && !this.collectionsLoadedOnce) {
        this.collectionsLoadedOnce = true;
        this.newsStore.loadCollections(true);
      }
    } else if (tab === 'me') {
      this.guestFavoriteKeys = this.prefs.getGuestFavorites();
      this.syncAccountHeaderState();
      const acct = this.sessionStore.activeAccountSlot();
      if (acct !== undefined && acct.status === 'active') {
        if (this.ownProfileLoadedForAccount !== acct.accountId) {
          this.ownProfileLoadedForAccount = acct.accountId;
          this.ownProfileStore.openAuthor(acct.accountId);
        }
        if (this.composerStore.drafts.length === 0) {
          this.composerStore.loadDrafts(1);
        }
      }
    }
    PerfTraceMeter.end(PerfTraceMeter.HP2_TAB_SWITCH, traceId);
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
    this.syncAccountHeaderState();
    this.settingsSheetOpen = true;
    this.discoverStore.ensureInterestOptionsLoaded();
  }

  openAuthFlow(): void {
    this.settingsSheetOpen = false;
    this.authFlowStore.resetFlow('choose_method');
    this.authSheetOpen = true;
    this.authFlowStore.loadAccessAndCapabilities();
  }

  openAccountSecurity(): void {
    this.settingsSheetOpen = false;
    this.accountSecuritySheetOpen = true;
    this.accountSecurityStore.loadSecurityFactors();
  }

  selectDiscussionSubTab(sub: DiscussionSubTab): void {
    this.discussionSubTab = sub;
    if (sub === 'news' && !this.newsArticlesLoadedOnce) {
      this.newsArticlesLoadedOnce = true;
      this.newsStore.loadArticles(true);
    } else if (sub === 'threads' && !this.threadsLoadedOnce) {
      this.threadsLoadedOnce = true;
      this.threadsStore.loadThreads(true);
    } else if (sub === 'articles' && !this.collectionsLoadedOnce) {
      this.collectionsLoadedOnce = true;
      this.newsStore.loadCollections(true);
    }
  }

  closeEditorialOverlays(): void {
    this.newsStore.closeArticleReader();
    this.newsStore.closeCollectionDetail();
  }

  openArticleColophon(articleId: string, title: string): void {
    this.colophonStore.openDiscussion('article', articleId, title);
  }

  async openTimelineEntryFromContent(entryId: string): Promise<void> {
    this.workPageOpen = false;
    this.closeEditorialOverlays();
    this.activeTab = 'timeline';
    this.viewingAuthorProfileId = '';
    this.navHistory.clear();
    if (!this.timelineLoadedOnce || this.timelineStore.entries.length === 0 || !this.timelineStore.openCardDeckForEntry(entryId)) {
      this.timelineLoadedOnce = true;
      await this.timelineStore.loadTimeline(false);
      this.timelineStore.openCardDeckForEntry(entryId);
    }
  }

  openMessagesHub(): void {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    this.settingsSheetOpen = false;
    this.messagesSheetOpen = true;
    this.inboxStore.loadNotifications(true);
    this.dmStore.loadConversations(true);
  }

  openFeedbackSheet(): void {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    this.settingsSheetOpen = false;
    this.feedbackStore.prepareOpen();
    this.feedbackSheetOpen = true;
  }

  openModerationCenter(forAppealSession: boolean = false): void {
    this.settingsSheetOpen = false;
    this.messagesSheetOpen = false;
    if (forAppealSession) {
      this.moderationStore.enterAppealMode();
    } else if (!this.appealSessionStore.isSignedInForAppeal()) {
      this.moderationStore.exitAppealMode();
    }
    this.moderationSheetOpen = true;
    this.moderationStore.loadModerationOverview();
  }

  openReportSheet(targetType: ReportTargetType, targetId: string): void {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    this.moderationStore.prepareReport(targetType, targetId);
    this.reportSheetOpen = true;
  }

  openAppealSignIn(): void {
    this.moderationSheetOpen = false;
    this.settingsSheetOpen = false;
    this.appealSignInSheetOpen = true;
  }

  openAccountDeletion(): void {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    this.settingsSheetOpen = false;
    this.accountDeletionStore.reset();
    this.accountDeletionSheetOpen = true;
  }

  openComposerNew(): void {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    const acctId = this.activeAccount?.accountId ?? '';
    this.composerStore.openNew(acctId, false).then(() => {
      if (this.activeAccount?.accountId === acctId) {
        this.composerStore.hydratePendingRecovery(acctId);
      }
    });
    this.composerOpen = true;
    this.navHistory.push({ kind: 'composer', targetId: 'new', openerTab: this.activeTab, openerFocusKey: '' });
  }

  openComposerForThread(thread: ThreadSummary): void {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    const acctId = this.activeAccount?.accountId ?? '';
    this.composerStore.openForThread(acctId, thread.id, thread.title);
    this.composerOpen = true;
    this.navHistory.push({ kind: 'composer', targetId: `thread:${thread.id}`, openerTab: this.activeTab, openerFocusKey: thread.id });
  }

  openComposerForTimelineEntry(entryId: string, entryTitle: string): void {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    const acctId = this.activeAccount?.accountId ?? '';
    this.composerStore.openForTimelineEntry(acctId, entryId, entryTitle);
    this.composerOpen = true;
    this.navHistory.push({ kind: 'composer', targetId: `timeline:${entryId}`, openerTab: this.activeTab, openerFocusKey: entryId });
  }

  async openComposerToEditWork(workId: string): Promise<void> {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    const acctId = this.activeAccount?.accountId ?? '';
    this.workPageOpen = false;
    this.composerOpen = true;
    this.navHistory.push({ kind: 'composer', targetId: `edit:${workId}`, openerTab: this.activeTab, openerFocusKey: workId });
    await this.composerStore.openForEditingWork(acctId, workId, true);
  }

  async toggleOwnedWorkVisibility(workId: string, nextVisibility: WorkVisibility): Promise<void> {
    const ok = await this.composerStore.changeWorkVisibility(workId, nextVisibility);
    if (ok) {
      this.statusBanner = nextVisibility === 'public' ? '作品已转为公开可见' : '作品已设为仅自己可见';
      this.workPageStore.openWork(workId, this.workPageStore.titleHint);
      this.refreshOwnProfile();
    } else if (this.composerStore.errorMessage.length > 0) {
      this.statusBanner = this.composerStore.errorMessage;
    }
  }

  async deleteOwnedWork(workId: string): Promise<void> {
    const ok = await this.composerStore.permanentlyDeleteWork(workId);
    if (ok) {
      this.workPageOpen = false;
      this.navHistory.removeKind('composer');
      this.navHistory.removeKind('work_page');
      this.statusBanner = '作品已永久删除';
      this.refreshOwnProfile();
      this.discoverStore.loadInitial(true);
    } else if (this.composerStore.errorMessage.length > 0) {
      this.statusBanner = this.composerStore.errorMessage;
    }
  }

  closeComposer(): void {
    this.popTopSurface();
  }

  openArticleEditor(): void {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    const traceId = PerfTraceMeter.begin(PerfTraceMeter.HP6_EDITOR_SAVE);
    const acctId = this.activeAccount?.accountId ?? '';
    this.settingsSheetOpen = false;
    this.closeEditorialOverlays();
    this.workPageOpen = false;
    this.articleEditorOpen = true;
    this.navHistory.push({ kind: 'article_editor', targetId: 'draft', openerTab: this.activeTab, openerFocusKey: '' });
    this.articleAuthoringStore.openNewDraft(acctId);
    PerfTraceMeter.end(PerfTraceMeter.HP6_EDITOR_SAVE, traceId);
  }

  private articleUploadSessionId: string = '';

  private releaseArticleUploadSession(): void {
    const sessId = this.articleUploadSessionId;
    this.articleUploadSessionId = '';
    if (sessId.length > 0 && this.isSignedIn()) {
      this.publishingClient.discardPublishingSession(sessId, generateRequestUuid());
    }
  }

  closeArticleEditor(): void {
    this.releaseArticleUploadSession();
    this.popTopSurface();
  }

  /** Live catalog search backing the Article Editor's real inscription citation picker. */
  async searchCatalogForArticle(rawQuery: string): Promise<ReadonlyArray<CatalogSummaryItem>> {
    const trimmed = rawQuery.trim();
    if (trimmed.length > 0) {
      const res = await this.api.searchCatalog(trimmed, undefined, 1, 16);
      if (res.ok && res.data !== undefined) {
        const mapped: CatalogSummaryItem[] = [];
        for (let i = 0; i < res.data.items.length; i++) {
          mapped.push(res.data.items[i].summary);
        }
        return mapped;
      }
      return [];
    }
    const listRes = await this.api.listCatalog(undefined, 1, 16);
    if (listRes.ok && listRes.data !== undefined) {
      return listRes.data.items;
    }
    return [];
  }

  /**
   * Uploads a local album photo directly from the Article Editor through the
   * standard Publishing Media contract (`leased session -> register -> upload -> ready`),
   * keeping the session alive until the Article Editor closes so uploads stay valid for save/publish.
   */
  async uploadLocalPhotoForArticle(
    frame: PhotoRgbaFrame,
    rawBytes: Uint8Array | undefined,
    mime: PublishingMediaMimeType,
    forCover: boolean
  ): Promise<boolean> {
    if (!this.isSignedIn() || this.articleAuthoringStore.uploadingMedia) {
      return false;
    }
    this.articleAuthoringStore.uploadingMedia = true;
    this.articleAuthoringStore.errorMessage = '';
    try {
      const exported = exportStandardImageV1(frame, DEFAULT_PHOTO_EDIT_RECIPE, rawBytes, mime);
      if (!exported.ok || exported.pngBytes === undefined) {
        this.articleAuthoringStore.errorMessage = exported.errorMessage || '图片处理失败，请更换照片重试。';
        return false;
      }
      const uploadMime: PublishingMediaMimeType = exported.standardOutcome === 'retained' ? mime : 'image/png';
      if (this.articleUploadSessionId.length === 0) {
        const sessRes = await this.publishingClient.createPublishingSession(generateRequestUuid(), null);
        if (!sessRes.ok || sessRes.data === undefined) {
          this.articleAuthoringStore.errorMessage = sessRes.errorMessage ?? '无法建立图片上传会话。';
          return false;
        }
        this.articleUploadSessionId = sessRes.data.id;
      }
      const decl: MediaComponentDeclaration = {
        role: 'still',
        byteSize: exported.pngBytes.byteLength,
        contentType: uploadMime,
        standardOutcome: exported.standardOutcome
      };
      const holder: PublishingHolder = { sessionId: this.articleUploadSessionId };
      const regCmd: RegisterMediaItemCommand = {
        requestId: generateRequestUuid(),
        holder,
        purpose: 'content',
        kind: 'static',
        qualityMode: 'standard',
        processingProfile: 'standard-image-v1',
        components: [decl]
      };
      const regRes = await this.publishingClient.registerMediaItem(regCmd);
      if (!regRes.ok || regRes.data === undefined || regRes.data.components.length === 0) {
        this.articleAuthoringStore.errorMessage = regRes.errorMessage ?? '无法登记图片素材。';
        return false;
      }
      const compId = regRes.data.components[0].id;
      const upRes = await this.publishingClient.uploadMediaComponent(
        compId,
        generateRequestUuid(),
        exported.pngBytes
      );
      if (!upRes.ok || upRes.data === undefined) {
        this.articleAuthoringStore.errorMessage = upRes.errorMessage ?? '图片上传失败，请稍后重试。';
        return false;
      }
      let readyItem = upRes.data.item;
      for (let poll = 0; poll < 6 && readyItem.state !== 'ready' && readyItem.state !== 'failed'; poll++) {
        await new Promise<void>((resolve) => setTimeout(resolve, 400));
        const check = await this.publishingClient.readMediaItem(readyItem.id);
        if (check.ok && check.data !== undefined) {
          readyItem = check.data;
        }
      }
      if (readyItem.state === 'failed') {
        this.articleAuthoringStore.errorMessage = '图片处理未通过，请尝试其他清晰照片。';
        return false;
      }
      this.articleAuthoringStore.registerUploadedMediaItem(readyItem, forCover, frame.sourceUri);
      this.articleAuthoringStore.activeToolbarPanel = 'none';
      this.articleAuthoringStore.statusMessage = forCover ? '已上传并设为专题封面' : '已上传并插入正文';
      return true;
    } catch {
      this.articleAuthoringStore.errorMessage = '本地照片上传失败，请重试。';
      return false;
    } finally {
      this.articleAuthoringStore.uploadingMedia = false;
    }
  }

  openArticleReaderWithHistory(articleId: string, openColophon: boolean = false): void {
    const traceId = PerfTraceMeter.begin(PerfTraceMeter.HP4_ARTICLE_OPEN);
    this.navHistory.push({ kind: 'article_reader', targetId: articleId, openerTab: this.activeTab, openerFocusKey: articleId });
    this.newsStore.openArticle(articleId, openColophon);
    PerfTraceMeter.end(PerfTraceMeter.HP4_ARTICLE_OPEN, traceId);
  }

  openCollectionWithHistory(collectionId: string): void {
    this.navHistory.push({ kind: 'collection_detail', targetId: collectionId, openerTab: this.activeTab, openerFocusKey: collectionId });
    this.newsStore.openCollection(collectionId);
  }

  private visibleTopSurfaceKind(): string {
    if (this.articleEditorOpen) {
      return 'article_editor';
    }
    if (this.composerOpen) {
      return 'composer';
    }
    if (this.newsStore.articleReaderOpen) {
      return 'article_reader';
    }
    if (this.newsStore.collectionDetailOpen) {
      return 'collection_detail';
    }
    if (this.workPageOpen) {
      return 'work_page';
    }
    if (this.viewingAuthorProfileId.length > 0) {
      return 'author_profile';
    }
    return '';
  }

  private dismissSurfaceKind(kind: string): void {
    if (kind === 'article_editor') {
      this.articleEditorOpen = false;
    } else if (kind === 'composer') {
      this.composerOpen = false;
    } else if (kind === 'article_reader') {
      this.colophonStore.cancelComposer();
      this.newsStore.closeArticleReader();
    } else if (kind === 'collection_detail') {
      this.newsStore.closeCollectionDetail();
    } else if (kind === 'work_page') {
      this.colophonStore.cancelComposer();
      this.workPageOpen = false;
      this.guestFavoriteKeys = this.prefs.getGuestFavorites();
      if (this.workPageStore.catalogId.length > 0) {
        this.discoverStore.refreshItemPreview(this.workPageStore.targetType, this.workPageStore.catalogId);
      }
    } else if (kind === 'author_profile') {
      this.viewingAuthorProfileId = '';
    }
  }

  /** Pops the top pushed surface in strict LIFO order, restoring prior WorkPage / Author Profile / Collection / Article / Tab cleanly. */
  popTopSurface(): boolean {
    const visibleKind = this.visibleTopSurfaceKind();
    const peeked = this.navHistory.peek();
    if (peeked === undefined) {
      if (visibleKind.length === 0) {
        return false;
      }
      this.dismissSurfaceKind(visibleKind);
      return true;
    }

    if (visibleKind.length > 0 && visibleKind !== peeked.kind) {
      // Defensive sync: always dismiss the currently visible top surface on first Back press.
      this.dismissSurfaceKind(visibleKind);
    } else {
      const popped = this.navHistory.pop();
      if (popped !== undefined) {
        this.dismissSurfaceKind(popped.kind);
      }
    }

    // Re-activate prior surface if one remains on the stack (e.g. WorkPage -> Author Profile -> Back -> WorkPage).
    const nextTop = this.navHistory.peek();
    if (nextTop !== undefined) {
      if (nextTop.kind === 'work_page') {
        this.workPageOpen = true;
        if (nextTop.targetId.startsWith('catalog:')) {
          const catId = nextTop.targetId.slice('catalog:'.length);
          if (this.workPageStore.targetType !== 'catalog' || this.workPageStore.catalogId !== catId) {
            this.workPageStore.openCatalog(catId, '');
          }
        } else if (nextTop.targetId.startsWith('work:')) {
          const workId = nextTop.targetId.slice('work:'.length);
          if (this.workPageStore.targetType !== 'work' || this.workPageStore.catalogId !== workId) {
            this.workPageStore.openWork(workId, '');
          }
        }
      } else if (nextTop.kind === 'author_profile') {
        this.viewingAuthorProfileId = nextTop.targetId;
        if (this.viewedAuthorProfileStore.targetAuthorId !== nextTop.targetId) {
          this.viewedAuthorProfileStore.openAuthor(nextTop.targetId);
        }
      } else if (nextTop.kind === 'collection_detail') {
        this.newsStore.collectionDetailOpen = true;
        if (this.newsStore.activeCollectionId !== nextTop.targetId) {
          this.newsStore.openCollection(nextTop.targetId);
        }
      } else if (nextTop.kind === 'article_reader') {
        this.newsStore.articleReaderOpen = true;
        if (this.newsStore.activeArticleId !== nextTop.targetId) {
          this.newsStore.openArticle(nextTop.targetId, false);
        }
      }
    }
    return true;
  }

  openAgentOAuthConnections(): void {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    this.settingsSheetOpen = false;
    this.agentOAuthSheetOpen = true;
    this.agentOAuthStore.loadConnections();
  }

  openAgentOAuthConsent(uid: string): void {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    this.settingsSheetOpen = false;
    this.agentOAuthSheetOpen = true;
    this.agentOAuthStore.openConsentReview(uid);
  }

  openAgentOAuthApproval(candidate: ArticleApprovalCandidate): void {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    this.settingsSheetOpen = false;
    this.agentOAuthSheetOpen = true;
    this.agentOAuthStore.openCandidateApprovalReview(candidate);
  }

  openColophonForCurrentWork(): void {
    const title = this.workPageStore.detail?.title ?? this.workPageStore.publishedWork?.title ?? this.workPageStore.titleHint;
    this.colophonStore.openDiscussion(this.workPageStore.targetType, this.workPageStore.catalogId, title);
  }

  async openNotificationTarget(type: DiscussionTargetType, id: string, commentId?: string): Promise<void> {
    this.messagesSheetOpen = false;
    const locating = commentId !== undefined && commentId.length > 0;
    if (type === 'article') {
      this.workPageOpen = false;
      this.newsStore.closeCollectionDetail();
      this.openArticleReaderWithHistory(id, locating);
      if (locating && commentId !== undefined) {
        await this.colophonStore.locateComment('article', id, commentId);
      }
      return;
    }
    this.closeEditorialOverlays();
    if (type === 'catalog') {
      // Skip initial page-1 openDiscussion when locating a specific comment so locateComment is sole owner!
      this.openCatalogWorkPage(id, '', locating ? 'colophon' : 'none', undefined, locating);
    } else if (type === 'work') {
      this.openPublishedWorkPage(id, '', locating ? 'colophon' : 'none', locating);
    }
    if (locating && commentId !== undefined) {
      await this.colophonStore.locateComment(type, id, commentId);
    }
  }

  openAuthorProfile(authorId: string): void {
    this.closeEditorialOverlays();
    if (this.activeAccount !== undefined && this.activeAccount.accountId === authorId) {
      this.selectTab('me');
      return;
    }
    this.workPageOpen = false;
    this.viewingAuthorProfileId = authorId;
    this.navHistory.push({ kind: 'author_profile', targetId: authorId, openerTab: this.activeTab, openerFocusKey: authorId });
    this.viewedAuthorProfileStore.openAuthor(authorId);
  }

  closeAuthorProfile(): void {
    this.popTopSurface();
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
    this.pendingExternalLinkFallbackUrl = '';
  }

  isQaAvailable(): boolean {
    return this.isDebugBuild && isQaEnabledForEnvironment(this.config.environment, this.isDebugBuild);
  }

  private seedQaDemoAccountsIfEligible(): void {
    if (!this.isQaAvailable()) {
      return;
    }
    const existing = this.sessionStore.listAccounts();
    for (let i = 0; i < existing.length; i++) {
      if (!isQaSyntheticAccountId(existing[i].accountId)) {
        // Respect any real non-QA account already signed in on the device.
        return;
      }
    }
    const demoSessions = buildQaDemoAccountSessions(this.isDebugBuild);
    for (let i = 0; i < demoSessions.length; i++) {
      this.sessionStore.upsertSignedInSession(demoSessions[i]);
    }
    this.syncAccountHeaderState();
  }

  private purgeQaDemoAccounts(): void {
    const existing = this.sessionStore.listAccounts();
    let removedAny = false;
    for (let i = 0; i < existing.length; i++) {
      const acctId = existing[i].accountId;
      if (isQaSyntheticAccountId(acctId)) {
        this.sessionStore.removeAccount(acctId);
        this.publishingRecovery.clearAccountRecovery(acctId);
        this.articleDraftCryptoStore.clearAccountDrafts(acctId);
        removedAny = true;
      }
    }
    if (removedAny) {
      this.ownProfileLoadedForAccount = '';
      this.syncAccountHeaderState();
    }
  }

  applyQaScenario(scenario: QaScenarioId, silent: boolean = false): void {
    if (!this.isQaAvailable()) {
      return;
    }
    this.inboxStore.stopForegroundStream();
    this.qaScenario = scenario;
    if (scenario === 'live_backend') {
      this.rawDriver.putString(DEBUG_QA_SCENARIO_PREF_KEY, 'live_backend');
      this.purgeQaDemoAccounts();
    } else {
      this.rawDriver.putString(DEBUG_QA_SCENARIO_PREF_KEY, scenario);
      if (scenario === 'visual' || scenario === 'small_populated') {
        this.seedQaDemoAccountsIfEligible();
      }
    }

    this.cache.clearAllAccountScopedCaches();
    this.timelineCache.clearAll();
    this.discoverStore.clearSocialPreviewCaches();
    this.discoverStore.setQaScenario(scenario);
    this.catalogStore.setQaScenario(scenario);
    this.discoverStore.loadInitial(true);
    this.discoverStore.ensureInterestOptionsLoaded(true);

    // Preload / refresh all 5 tabs and signed-in hubs so every section is immediately testable!
    this.catalogLoadedOnce = true;
    this.catalogStore.loadCatalog(true);

    this.timelineLoadedOnce = true;
    this.timelineStore.loadTimeline(true);

    this.newsArticlesLoadedOnce = true;
    this.newsStore.loadArticles(true);

    this.collectionsLoadedOnce = true;
    this.newsStore.loadCollections(true);

    this.threadsLoadedOnce = true;
    this.threadsStore.loadThreads(true);

    const activeSlot = this.sessionStore.activeAccountSlot();
    if (activeSlot !== undefined && activeSlot.status === 'active') {
      this.ownProfileLoadedForAccount = activeSlot.accountId;
      this.ownProfileStore.openAuthor(activeSlot.accountId);
      this.inboxStore.loadNotifications(true);
      this.dmStore.loadConversations(true);
      this.dmStore.refreshUnreadCount();
      this.composerStore.loadDrafts(1);
    }

    if (!silent) {
      if (scenario === 'visual') {
        this.statusBanner = '已开启全量模拟内容';
      } else if (scenario === 'live_backend') {
        this.statusBanner = '已切回实时开发后端（127.0.0.1:3001），模拟账号已清理';
      }
    }
  }

  openDiscoverItem(item: DiscoverItem, openColophon: boolean, startInscribe: boolean = false): void {
    if (startInscribe && !this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    const sheet: WorkPageSheetMode = (openColophon || startInscribe) ? 'colophon' : 'none';
    if (item.target.type === 'catalog') {
      this.openCatalogWorkPage(item.target.id, item.title, sheet);
    } else {
      this.openPublishedWorkPage(item.target.id, item.title, sheet);
    }
    if (startInscribe) {
      this.colophonStore.beginInscribe();
    }
  }

  openCatalogSearchFromFeed(): void {
    this.workPageOpen = false;
    this.closeEditorialOverlays();
    this.selectTab('catalog');
    this.catalogStore.searchOpen = true;
  }

  async openDirectMessageToAuthor(authorId: string): Promise<void> {
    if (!this.isSignedIn()) {
      this.openAuthFlow();
      return;
    }
    this.settingsSheetOpen = false;
    this.messagesSheetOpen = true;
    this.inboxStore.loadNotifications(true);
    await this.dmStore.loadConversations(true);
    await this.dmStore.openConversationWithAuthor(authorId);
  }

  async quickToggleFavoriteFromFeed(item: DiscoverItem): Promise<void> {
    const res = await this.discoverStore.toggleItemFavorite(item);
    this.guestFavoriteKeys = this.prefs.getGuestFavorites();
    if (!res.ok) {
      this.statusBanner = res.errorMessage ?? '收藏操作失败';
      return;
    }
    if (res.isGuest) {
      this.statusBanner = res.enabled ? `已收藏「${item.title}」到本机` : `已取消本机收藏「${item.title}」`;
    } else {
      this.statusBanner = res.enabled ? `已收藏「${item.title}」` : `已取消收藏「${item.title}」`;
    }
  }

  shareContentItem(type: 'catalog' | 'work', id: string, title: string): void {
    const shareUrl = type === 'catalog'
      ? `${this.config.webOrigin}/catalog/${encodeURIComponent(id)}`
      : `${this.config.webOrigin}/?workId=${encodeURIComponent(id)}#detail`;
    this.statusBanner = `已准备分享「${title}」（${shareUrl}）`;
  }

  openCatalogWorkPage(
    catalogId: string,
    titleHint: string = '',
    initialSheet: WorkPageSheetMode = 'none',
    initialMediaId: string | undefined = undefined,
    skipInitialColophonLoad: boolean = false
  ): void {
    const traceId = PerfTraceMeter.begin(PerfTraceMeter.HP3_WORKPAGE_OPEN);
    this.closeEditorialOverlays();
    this.workPageOpen = true;
    this.navHistory.push({ kind: 'work_page', targetId: `catalog:${catalogId}`, openerTab: this.activeTab, openerFocusKey: catalogId });
    this.workPageStore.openCatalog(catalogId, titleHint, initialSheet, initialMediaId);
    if (initialSheet === 'colophon' && !skipInitialColophonLoad) {
      this.colophonStore.openDiscussion('catalog', catalogId, titleHint);
    }
    PerfTraceMeter.end(PerfTraceMeter.HP3_WORKPAGE_OPEN, traceId);
  }

  openPublishedWorkPage(
    workId: string,
    titleHint: string = '',
    initialSheet: WorkPageSheetMode = 'none',
    skipInitialColophonLoad: boolean = false
  ): void {
    const traceId = PerfTraceMeter.begin(PerfTraceMeter.HP3_WORKPAGE_OPEN);
    this.closeEditorialOverlays();
    this.workPageOpen = true;
    this.navHistory.push({ kind: 'work_page', targetId: `work:${workId}`, openerTab: this.activeTab, openerFocusKey: workId });
    this.workPageStore.openWork(workId, titleHint, initialSheet);
    if (initialSheet === 'colophon' && !skipInitialColophonLoad) {
      this.colophonStore.openDiscussion('work', workId, titleHint);
    }
    PerfTraceMeter.end(PerfTraceMeter.HP3_WORKPAGE_OPEN, traceId);
  }

  closeWorkPage(): void {
    this.popTopSurface();
  }

  handleDeepLink(rawUrl: string): AppDeepLinkRoute {
    const decision: IncomingLinkDecision = classifyIncomingLink(rawUrl, this.config.webOrigin, false);
    const route: AppDeepLinkRoute = decision.route;
    if (decision.disposition === 'external_browser_fallback') {
      this.pendingExternalLinkFallbackUrl = decision.normalizedUrl;
      this.statusBanner = decision.fallbackGuidance;
      return route;
    }
    if (decision.disposition === 'rejected') {
      this.pendingExternalLinkFallbackUrl = '';
      if (decision.fallbackGuidance.length > 0) {
        this.statusBanner = decision.fallbackGuidance;
      }
      return route;
    }
    this.pendingExternalLinkFallbackUrl = '';
    if (route.kind !== 'unknown') {
      this.closeAllModalSheets();
      this.closeEditorialOverlays();
    }
    switch (route.kind) {
      case 'discover':
        this.workPageOpen = false;
        this.selectTab('discover');
        break;
      case 'catalog_all':
        this.workPageOpen = false;
        this.selectTab('catalog');
        this.catalogStore.selectTab('inscription');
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
        if (route.targetId !== undefined) {
          this.openPublishedWorkPage(route.targetId);
        }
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
        if (route.targetId !== undefined && route.targetId.length > 0) {
          this.openTimelineEntryFromContent(route.targetId);
        } else {
          this.workPageOpen = false;
          this.selectTab('timeline');
          if (route.timelineYear !== undefined) {
            const targetYear = route.timelineYear;
            const applyJump = () => {
              this.timelineStore.yearInputBce = targetYear < 0;
              this.timelineStore.updateYearInput(String(Math.abs(targetYear)));
              this.timelineStore.submitYearJump();
            };
            if (this.timelineStore.rows.length > 0) {
              applyJump();
            } else {
              this.timelineLoadedOnce = true;
              this.timelineStore.loadTimeline(false).then(() => {
                applyJump();
              });
            }
          }
        }
        break;
      case 'news':
        this.workPageOpen = false;
        this.discussionSubTab = 'news';
        this.selectTab('news');
        if (route.targetId !== undefined && route.targetId.length > 0) {
          this.openArticleReaderWithHistory(route.targetId, false);
        }
        break;
      case 'threads':
        this.workPageOpen = false;
        this.discussionSubTab = 'threads';
        this.selectTab('news');
        if (route.targetId !== undefined && route.targetId.length > 0) {
          this.threadsStore.openThread(route.targetId, this.isSignedIn(), true);
        }
        break;
      case 'articles':
        this.workPageOpen = false;
        this.discussionSubTab = 'articles';
        this.selectTab('news');
        if (route.targetId !== undefined && route.targetId.length > 0) {
          if (route.targetId.startsWith('collection-')) {
            this.openCollectionWithHistory(route.targetId);
          } else {
            this.openArticleReaderWithHistory(route.targetId, false);
          }
        }
        break;
      case 'article_agent_consent':
        this.workPageOpen = false;
        if (route.targetId !== undefined && route.targetId.length > 0) {
          this.openAgentOAuthConsent(route.targetId);
        }
        break;
      case 'article_agent_approval':
        this.workPageOpen = false;
        if (route.approvalCandidate !== undefined) {
          this.openAgentOAuthApproval(route.approvalCandidate);
        }
        break;
      case 'profile':
        this.workPageOpen = false;
        if (route.targetId !== undefined && route.targetId.length > 0) {
          this.openAuthorProfile(route.targetId);
        } else {
          this.selectTab('me');
        }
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
    this.inboxStore.stopForegroundStream();
    this.api.close();
  }
}

let activeDriver: KeyValueDriver = new MemoryKeyValueDriver();
let activeVault: SecureCredentialVault = new MemoryCredentialVault();
let activeDraftCipher: DraftCipherDriver = new TestDraftCipherDriver();

export function configureAppShellStorageDriver(driver: KeyValueDriver): void {
  activeDriver = driver;
}

export function configureAppShellCredentialVault(vault: SecureCredentialVault): void {
  activeVault = vault;
}

export function configureAppShellDraftCipherDriver(cipher: DraftCipherDriver): void {
  activeDraftCipher = cipher;
}

export function connectAppShellState(): AppShellState {
  const connected = AppStorageV2.connect(
    AppShellState,
    APP_SHELL_STORAGE_KEY,
    () => new AppShellState(
      DEFAULT_DEV_NETWORK_CONFIG,
      activeDriver,
      new RcpHttpTransport(),
      activeVault,
      activeDraftCipher
    )
  );
  return connected !== undefined
    ? connected
    : new AppShellState(
      DEFAULT_DEV_NETWORK_CONFIG,
      activeDriver,
      new RcpHttpTransport(),
      activeVault,
      activeDraftCipher
    );
}
